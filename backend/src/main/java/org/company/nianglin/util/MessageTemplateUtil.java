package org.company.nianglin.util;

import org.company.nianglin.constant.MessageBizType;
import org.company.nianglin.constant.MessageType;

import java.util.Map;

/**
 * 站内信文案模板（后端唯一真源）。
 *
 * <p>{@code docs/api/07-message.md} §三 明确要求：「统一在后端维护，<b>禁止前端拼文案</b>」。
 * 理由不只是省事 —— 文案里要嵌业务字段（订单号、老人姓名、药名），
 * 如果由前端拼，那么<b>脱敏就必须在前端做</b>，
 * 而脱敏规则一旦两边各写一份，就一定会有一份先过期，泄露的往往是更旧的那一份。</p>
 *
 * <h3>长度必须截断</h3>
 *
 * <p>数据库是 {@code title VARCHAR(50)} / {@code content VARCHAR(500)}。
 * 模板里的占位符（尤其是 {@code remark}、{@code handleResult} 这类用户输入）
 * 长度不受本类控制，拼接后超长会让 {@code INSERT} 直接抛
 * 「Data too long for column」，而消息发送通常发生在<b>业务事务内部</b>：
 * 一条超长文案会把「完成服务」这种主流程一起回滚掉。
 * 所以出口统一截断，宁可消息尾巴少几个字，也不能让主业务失败。</p>
 *
 * @author 银龄伴诊团队
 * @since M8
 */
public final class MessageTemplateUtil {

    /** 与 {@code internal_message.title} 的列宽一致 */
    public static final int MAX_TITLE_LENGTH = 50;

    /** 与 {@code internal_message.content} 的列宽一致 */
    public static final int MAX_CONTENT_LENGTH = 500;

    /** 取值缺失时的占位串 */
    private static final String UNKNOWN = "—";

    private MessageTemplateUtil() {
    }

    /** 标题模板：固定短语，不带占位符 */
    public static String title(MessageType type) {
        return switch (type) {
            case ORDER_CREATED -> "新陪诊订单";
            case ORDER_ACCEPTED -> "订单已接单";
            case ORDER_PROGRESS -> "陪诊进度更新";
            case ORDER_COMPLETED -> "服务已完成";
            case ORDER_CANCELLED -> "订单已取消";
            case ORDER_TIMEOUT -> "订单超时提醒";
            case AUDIT_RESULT -> "资质审核结果";
            case MEDICATION_REMIND -> "用药提醒";
            case MEDICATION_MISSED -> "漏服提醒";
            case MEDICATION_ESCALATED -> "漏服升级提醒";
            case COMPLAINT_SUBMITTED -> "新投诉待处理";
            case COMPLAINT_HANDLED -> "投诉处理结果";
            case COMPLAINT_TIMEOUT -> "投诉处理超时";
            case FEEDBACK_TIMEOUT -> "反馈处理超时";
            case REVIEW_REPLIED -> "评价被回复";
            case REVIEW_APPEAL_SUBMITTED -> "收到评价申诉";
            case REVIEW_INVALIDATED -> "评价被裁定无效";
            case FULFILLMENT_WARNING -> "订单匹配时间较长";
            case FULFILLMENT_URGENT -> "订单需要尽快安排陪诊员";
            case ORDER_URGED -> "有订单在等待陪诊员";
            case ORDER_REASSIGNED -> "订单已改派陪诊员";
            case ORDER_EXAM_PREP -> "检查准备提醒";
            case HEALTH_CERT_EXPIRING -> "健康证到期提醒";
            case FEEDBACK_HANDLED -> "反馈处理结果";
            case ELDER_SOS -> "老人紧急求助";
            case SYSTEM_NOTICE -> "系统公告";
        };
    }

    /**
     * 正文模板。占位符由调用方通过 {@code params} 填充。
     *
     * <p>缺失的占位符渲染成「—」而不是 {@code null}：一条写着
     * 「陪诊员 null 已接下订单 NL2026…」的通知，用户只会当成系统坏了。</p>
     */
    public static String content(MessageType type, Map<String, ?> params) {
        Map<String, ?> p = params == null ? Map.of() : params;
        return switch (type) {
            case ORDER_CREATED -> "有一笔新订单 %s（%s %s），请及时接单。".formatted(
                    value(p, "orderNo"), value(p, "visitTime"), value(p, "hospital"));
            case ORDER_ACCEPTED -> "陪诊员 %s 已接下订单 %s。".formatted(
                    value(p, "companionName"), value(p, "orderNo"));
            case ORDER_PROGRESS -> {
                // remark 是可选占位符：打卡不写备注是常态（6 个节点里通常只有一两个会填），
                // 若沿用其他模板的「缺失渲染成 —」规则，家属看到的会是
                // 「出发：—（订单 NL2026…）」—— 一个破折号当正文。
                // 因此这里改用带备注 / 不带备注两套句式，而不是套缺省占位符。
                String nodeLabel = value(p, "nodeLabel");
                String orderNo = value(p, "orderNo");
                String remark = emptyIfMissing(p, "remark");
                yield remark.isEmpty()
                        ? "陪诊员已完成「%s」打卡（订单 %s）。".formatted(nodeLabel, orderNo)
                        : "陪诊员已完成「%s」打卡：%s（订单 %s）。".formatted(nodeLabel, remark, orderNo);
            }
            case ORDER_COMPLETED -> {
                // reason 是可选占位符：只有 M9 仲裁强制完成的路径会传（仲裁说明），
                // 正常完成不带 —— 与 ORDER_PROGRESS 同一套「可选句式」规则，
                // 缺失时不渲染「仲裁说明：—」这种破折号正文
                String orderNo = value(p, "orderNo");
                String reason = emptyIfMissing(p, "reason");
                yield reason.isEmpty()
                        ? "订单 %s 已完成，感谢您的信任，欢迎评价。".formatted(orderNo)
                        : "订单 %s 已由平台仲裁完成（仲裁说明：%s）。感谢您的信任，欢迎评价。".formatted(orderNo, reason);
            }
            case ORDER_CANCELLED -> "订单 %s 已取消，原因：%s。".formatted(
                    value(p, "orderNo"), value(p, "reason"));
            // P1-1：两类超时共用一个类型，用 state 占位符区分口径。
            // 只陈述事实与下一步动作，不含诊断、不含金额建议（合规红线-1）。
            case ORDER_TIMEOUT -> {
                String orderNo = value(p, "orderNo");
                String state = value(p, "state");
                yield switch (state) {
                    case "CANCELLED" ->
                            "订单 %s 已过就诊时间且无人接单，系统已自动取消，建议您重新下单。".formatted(orderNo);
                    case "IN_SERVICE" ->
                            "订单 %s 的陪诊服务已超过 %s 小时仍未完成，我们已通知平台核实，请留意后续进展。".formatted(
                                    orderNo, value(p, "hours"));
                    default ->
                            "订单 %s 已过就诊时间且无人接单，建议您取消后重新下单。".formatted(orderNo);
                };
            }
            case AUDIT_RESULT -> "您的陪诊员资质申请%s。%s".formatted(
                    value(p, "result"), emptyIfMissing(p, "rejectReason"));
            case MEDICATION_REMIND -> "%s 的「%s」在 %s 未确认服用，请及时关注。".formatted(
                    value(p, "elderName"), value(p, "medicineName"), value(p, "planTime"));
            case MEDICATION_MISSED -> "您正在陪诊的 %s 在 %s 未确认服用「%s」，请留意。".formatted(
                    value(p, "elderName"), value(p, "planTime"), value(p, "medicineName"));
            // L3 的事实陈述：只说「24 小时无人确认」，不做任何判断或建议（红线-1）
            case MEDICATION_ESCALATED -> "%s 的「%s」在 %s 已超过 24 小时未确认服用，请关注。".formatted(
                    value(p, "elderName"), value(p, "medicineName"), value(p, "planTime"));
            case COMPLAINT_SUBMITTED -> "%s 就订单 %s 提交了投诉（%s），请及时处理。".formatted(
                    value(p, "submitterName"), value(p, "orderNo"), value(p, "typeLabel"));
            case COMPLAINT_TIMEOUT ->
                    "投诉 %s 仍在处理中，已超过 %s 天未结案，请尽快处理。".formatted(
                    value(p, "orderNo"), value(p, "overdueDays"));
            // 反馈没有订单号，用反馈 ID 定位（管理员后台列表按 ID 可查）；
            // 与投诉链同一句式，只陈述「卡了多久」，不含任何处置建议
            case FEEDBACK_TIMEOUT ->
                    "产品反馈 %s 仍在处理中，已超过 %s 天未结案，请尽快处理。".formatted(
                    value(p, "feedbackId"), value(p, "overdueDays"));
            case COMPLAINT_HANDLED -> "您提交的投诉（%s）已处理完成：%s".formatted(
                    value(p, "orderNo"), value(p, "handleResult"));
            case REVIEW_REPLIED -> {
                // replyDigest 由调用方预先截断到 30 字以内（含省略号），
                // 这里不再二次截断：模板只负责拼接，避免重复逻辑散在两处
                String orderNo = value(p, "orderNo");
                String digest = emptyIfMissing(p, "replyDigest");
                yield digest.isEmpty()
                        ? "陪诊员回复了您对订单 %s 的评价，点击查看。".formatted(orderNo)
                        : "陪诊员回复了您对订单 %s 的评价（%s），点击查看完整回复。".formatted(orderNo, digest);
            }
            case REVIEW_APPEAL_SUBMITTED -> "陪诊员 %s 就订单 %s 发起评价申诉（%s），请及时处理。".formatted(
                    value(p, "submitterName"), value(p, "orderNo"), value(p, "typeLabel"));
            case REVIEW_INVALIDATED -> {
                // reasonDigest 由 ReviewService.reviewValidity 截到 30 字以内（含省略号）
                String orderNo = value(p, "orderNo");
                String reason = emptyIfMissing(p, "reasonDigest");
                String base = reason.isEmpty()
                        ? "平台裁定订单 %s 中的一条评价为无效，评分已重算。".formatted(orderNo)
                        : "平台裁定订单 %s 中的一条评价为无效（%s），评分已重算。".formatted(orderNo, reason);
                // P1-2：只有家属能重评，陪诊员那边不需要（也不该）看到这句 ——
                // 否则被裁定无效的陪诊员会收到一条「您可以重新评价本单」，语义错位。
                boolean familyCanReReview = "FAMILY".equals(value(p, "audience"))
                        && truthy(p, "canReReview");
                yield familyCanReReview ? base + "您可以重新评价本单。" : base;
            }
            case FULFILLMENT_WARNING ->
                    "订单 %s 还在等待陪诊员接单，系统正在为您扩大匹配范围。".formatted(value(p, "orderNo"));
            case FULFILLMENT_URGENT ->
                    "订单 %s 等待陪诊员的时间较久，平台正在协调安排。".formatted(value(p, "orderNo"));
            case ORDER_URGED ->
                    "有一笔订单正在等待陪诊员，您可以前往订单大厅查看。";
            case ORDER_REASSIGNED -> {
                // audience 由调用方区分：FAMILY / COMPANION / FORMER_COMPANION
                String audience = value(p, "audience");
                String orderNo = value(p, "orderNo");
                yield switch (audience) {
                    case "COMPANION" -> "订单 %s 已指派给您，请尽快前往订单大厅查看。".formatted(orderNo);
                    case "FORMER_COMPANION" ->
                            "订单 %s 已改派给其他陪诊员，感谢您的关注。".formatted(orderNo);
                    default -> "订单 %s 已由平台安排陪诊员，请留意。".formatted(orderNo);
                };
            }
            // V5 · B：只陈述「明天有就诊安排」这个事实；准备要求本身去查静态字典 / FAQ，
            // 不在消息里生成任何医疗内容（红线-1）。按 audience 分流：
            // 家属侧可以去助手查（助手仅 FAMILY 可用）；老人侧没有助手入口，
            // 指引落到「以就诊医院要求为准」，不给进不去的入口
            case ORDER_EXAM_PREP -> {
                String visitDate = value(p, "visitDate");
                String hospital = value(p, "hospital");
                String department = emptyIfMissing(p, "department");
                String head = department.isEmpty()
                        ? "明天（%s）%s有就诊安排".formatted(visitDate, hospital)
                        : "明天（%s）%s（%s）有就诊安排".formatted(visitDate, hospital, department);
                String audience = value(p, "audience");
                yield head + ("ELDER".equals(audience)
                        ? "。出门前请按医院检查须知核对空腹、携带材料等准备，具体以就诊医院要求为准。"
                        : "。出门前请按医院检查须知核对空腹、携带材料等准备，可在智能助手中查询「检查准备」。");
            }
            case SYSTEM_NOTICE -> value(p, "content");
            case FEEDBACK_HANDLED ->
                    // handleResult 已由 FeedbackServiceImpl 截到 100 字以内（含省略号），
                    // 模板不再二次截断 —— 与 REVIEW_REPLIED 的 replyDigest 同款约定
                    "您提交的产品反馈已处理：%s".formatted(value(p, "handleResult"));
            case HEALTH_CERT_EXPIRING -> {
                // audience 区分两侧：本人看到的是「你该怎么办」，
                // 管理员看到的是「谁的证到期了」（姓名已由调用方脱敏）
                String audience = value(p, "audience");
                String expireDate = value(p, "expireDate");
                yield "ADMIN".equals(audience)
                        ? "陪诊员 %s 的健康证有效期至 %s，请关注其证件更新情况。"
                                .formatted(value(p, "companionName"), expireDate)
                        : "您的健康证有效期至 %s，到期后将无法接单，请及时更新证件并重新提交资质材料。"
                                .formatted(expireDate);
            }
            case ELDER_SOS -> "您正在服务的老人 %s 发起了紧急求助（订单 %s），请立即联系或前往现场协助。".formatted(
                    value(p, "elderName"), value(p, "orderNo"));
        };
    }

    /**
     * 消息点击后的前端跳转路径。
     *
     * <p>路径由后端给出而不是前端按 {@code bizType} 拼：路由结构是前端的事，
     * 但「这条消息指向哪笔订单」是后端才知道的事实。
     * 让前端拿 {@code bizType + bizId} 自己拼，等于把两边的映射表各维护一份。</p>
     *
     * @param bizId 关联业务主键，可为 {@code null}
     */
    public static String linkUrl(MessageType type, Long bizId) {
        if (bizId == null) {
            return null;
        }
        return switch (type) {
            case ORDER_CREATED, ORDER_ACCEPTED, ORDER_PROGRESS, ORDER_COMPLETED, ORDER_CANCELLED,
                    ORDER_TIMEOUT, REVIEW_REPLIED, REVIEW_INVALIDATED ->
                    "/family?orderId=" + bizId;
            // 履约类消息统一指向**路由表里真实存在**的跳点，不新增路由：
            // 家属侧的等级通知落在订单详情（family/order/:id），
            // 陪诊员侧没有订单详情路由，退到他自己的订单列表（companion/order）。
            // ⚠️ 此前这里写的是 "/order/" + bizId，而 routes.js 里根本没有 /order/:id
            // （订单详情是 family/order/:id），点进去只会落到 404。
            // 已知简化：ORDER_REASSIGNED 有家属 / 目标陪诊员 / 原陪诊员三类接收方，
            // 单一静态路径无法按接收方分流，此处按「家属是主要责任方」取订单详情；
            // 陪诊员侧目前从消息中心进入（message.vue 统一走 MessageDetail，
            // 不按 linkUrl 导航），详见该文件 openItem 的注释。
            case FULFILLMENT_WARNING, FULFILLMENT_URGENT, ORDER_REASSIGNED, ORDER_EXAM_PREP ->
                    "/family/order/" + bizId;
            case ORDER_URGED -> "/companion/order";
            case AUDIT_RESULT -> "/profile/companion";
            case MEDICATION_REMIND -> "/family?elderId=" + bizId;
            // MEDICATION_MISSED / ELDER_SOS 的 bizId 是 orderId，指向陪诊员侧真实存在的
            // 订单执行路由（routes.js: companion/execute/:id，M5）
            case MEDICATION_MISSED, ELDER_SOS -> "/companion/execute/" + bizId;
            case COMPLAINT_SUBMITTED, REVIEW_APPEAL_SUBMITTED, COMPLAINT_TIMEOUT ->
                    "/admin?complaintId=" + bizId;
            // 反馈超时提醒的管理员落点：与投诉同款「后台 + 业务 ID」拼法，
            // 管理页当前不消费该参数时落在后台首页，与投诉链行为一致
            case FEEDBACK_TIMEOUT -> "/admin?feedbackId=" + bizId;
            // 到期提醒的两侧接收方统一落在陪诊员资质页（AUDIT_RESULT 同一路由）：
            // 本人在该页重新提交材料，管理员从消息中心进入（MessageDetail 不走 linkUrl）
            case HEALTH_CERT_EXPIRING -> "/profile/companion";
            case COMPLAINT_HANDLED -> "/complaint/" + bizId;
            // 产品反馈（V6）：处理结果回客户端反馈页——该页同时承载「提交」与「我的反馈」，
            // 提交人点进来就能看到刚刚被采纳 / 未采纳的那条与处理说明。
            // 不拼 bizId：页面上是一个列表，没有 /feedback/:id 详情路由。
            case FEEDBACK_HANDLED -> "/feedback";
            case SYSTEM_NOTICE, MEDICATION_ESCALATED -> null;
        };
    }

    /** 消息类型是否属于某个业务域，供按域筛选时使用 */
    public static boolean inBiz(String type, String bizType) {
        MessageType messageType = MessageType.of(type);
        return messageType != null && messageType.getBizType().equals(bizType)
                || MessageBizType.SYSTEM.equals(bizType) && MessageType.SYSTEM_NOTICE.name().equals(type);
    }

    /** 按数据库列宽截断 */
    public static String truncate(String text, int maxLength) {
        if (text == null) {
            return null;
        }
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }

    private static String value(Map<String, ?> params, String key) {
        Object raw = params.get(key);
        if (raw == null) {
            return UNKNOWN;
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? UNKNOWN : text;
    }

    /** 布尔占位符：缺失、非布尔、非真值一律当 false */
    private static boolean truthy(Map<String, ?> p, String key) {
        Object raw = p.get(key);
        if (raw instanceof Boolean b) {
            return b;
        }
        return raw != null && "true".equalsIgnoreCase(String.valueOf(raw).trim());
    }

    /** 可选占位符：缺失时返回空串（例如驳回原因在「通过」时本就不该出现） */
    private static String emptyIfMissing(Map<String, ?> params, String key) {
        Object raw = params.get(key);
        return raw == null ? "" : String.valueOf(raw).trim();
    }
}
