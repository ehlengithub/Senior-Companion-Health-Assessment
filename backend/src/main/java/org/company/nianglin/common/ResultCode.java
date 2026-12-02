package org.company.nianglin.common;

import lombok.Getter;

/**
 * 全局响应码。
 *
 * <p>约定：</p>
 * <ul>
 *   <li>{@code 2xx / 4xx / 5xx} —— 与 HTTP 语义对齐的通用码</li>
 *   <li>{@code 1xxx} —— 认证与账号</li>
 *   <li>{@code 2xxx} —— 用户与档案</li>
 *   <li>{@code 3xxx} —— 陪诊订单</li>
 *   <li>{@code 4xxx} —— 陪诊执行与打卡</li>
 *   <li>{@code 5xxx} —— 用药管理</li>
 *   <li>{@code 6xxx} —— 评价与投诉</li>
 *   <li>{@code 7xxx} —— 站内信与订单聊天（M13）</li>
 *   <li>{@code 8xxx} —— 管理后台</li>
 *   <li>{@code 9xxx} —— 数据统计与导出</li>
 *   <li>{@code 10xxx} —— 家属智能助手（M14 · V3.7）</li>
 *   <li>{@code 11xxx} —— 账号注销与数据导出（V4 · P0-1）、用药计划草稿（V4 · P1-2）</li>
 * </ul>
 *
 * <p>⚠️ 本枚举是接口文档 {@code docs/api/README.md} 中错误码表的唯一来源，新增码值必须同步更新文档。</p>
 *
 * @author 银龄伴诊团队
 */
@Getter
public enum ResultCode {

    /* ==================== 通用 ==================== */
    SUCCESS(200, "操作成功"),
    PARAM_ERROR(400, "请求参数错误"),
    UNAUTHORIZED(401, "未登录或登录已失效"),
    FORBIDDEN(403, "没有操作权限"),
    NOT_FOUND(404, "请求的资源不存在"),
    METHOD_NOT_ALLOWED(405, "请求方法不支持"),
    CONFLICT(409, "当前状态不允许该操作"),
    TOO_MANY_REQUESTS(429, "操作过于频繁，请稍后再试"),
    SYSTEM_ERROR(500, "服务器开小差了，请稍后再试"),
    NOT_IMPLEMENTED(501, "功能开发中"),

    /* ==================== 1xxx 认证与账号 ==================== */
    LOGIN_FAILED(1001, "账号或密码错误"),
    ACCOUNT_DISABLED(1002, "账号已被封禁，请联系管理员"),
    CAPTCHA_ERROR(1003, "验证码错误或已过期"),
    LOGIN_LOCKED(1004, "登录失败次数过多，请稍后再试"),
    TOKEN_INVALID(1005, "登录状态已失效，请重新登录"),
    OLD_PASSWORD_ERROR(1006, "原密码不正确"),
    PHONE_ALREADY_EXISTS(1007, "该手机号已被注册"),
    /**
     * 找回密码短信验证码不可用（V4 · P1-1）。
     *
     * <p>四种情形共用一个码：验证码不存在（未发送 / 已过期）、与输入不匹配、
     * 已被使用过（一次性）、连续错满 5 次后键已被删除。
     * 对外不细分原因 —— 用户能做的事完全一样：重新获取验证码。</p>
     *
     * <p>⚠️ 选号说明：{@code 1007} 已被 {@link #PHONE_ALREADY_EXISTS} 占用，
     * 本码顺延使用 {@code 1008}，<b>不复用 1007</b>，避免同一码同时表达
     * 「手机号已存在」与「验证码错误」两类语义。</p>
     */
    SMS_CODE_INVALID(1008, "验证码错误或已过期，请重新获取"),
    /**
     * 短信验证码频控超限（V4 · P1-1）。
     *
     * <p>三个窗口共用一个码：同手机号 60 秒 1 次、同手机号每天 10 次、
     * 同 IP 每小时 20 次。与 {@link #TOO_MANY_REQUESTS} 分开，是为了让前端
     * 能精确跳到「获取验证码」按钮的倒计时提示。</p>
     */
    SMS_CODE_TOO_FREQUENT(1009, "操作过于频繁，请稍后再试"),

    /* ==================== 2xxx 用户与档案 ==================== */
    ELDER_NOT_FOUND(2001, "老人档案不存在"),
    /**
     * 该老人已被其他家属绑定。
     *
     * <p>⚠️ <b>预留槽位，当前不会被任何接口抛出。</b>
     * {@code ElderService#bind} 出于防手机号枚举的考虑，把
     * 「账号不存在 / 已被封禁 / 未建档 / 已被他人绑定」四种情况统一回 {@link #ELDER_NOT_FOUND}
     * —— 否则攻击者可以靠 {@code 2001 / 2002} 的差异枚举出哪些手机号对应已注册的老人账号。</p>
     *
     * <p>保留这个常量是为了不改动已对外发布的错误码表（前端可以照常处理，只是收不到）。
     * 详见 {@code docs/api/02-elder-family.md §11}。</p>
     */
    ELDER_ALREADY_BOUND(2002, "该老人已被其他家属绑定"),
    COMPANION_NOT_AUDITED(2003, "陪诊员资质尚未通过审核"),
    USER_DISABLED(2004, "用户已被封禁"),
    RELATION_NOT_FOUND(2005, "绑定关系不存在"),
    NO_PERMISSION_FOR_ELDER(2006, "无权操作该老人档案"),
    COMPANION_NOT_FOUND(2007, "陪诊员不存在"),
    /**
     * 同一老人、同一类型、同一分钟的体征记录已存在（V4 · P2-2）。
     *
     * <p>由 {@code vital_sign_record} 的唯一键 {@code uk_vital_dedup} 兜底。
     * 撤回后唯一键槽位释放，同一分钟可重新录入。</p>
     */
    VITAL_SIGN_DUPLICATED(2008, "同一时间的同类体征记录已存在"),
    /** 体征记录不存在或已撤回（V4 · P2-2） */
    VITAL_SIGN_NOT_FOUND(2009, "体征记录不存在或已撤回"),
    /** 该体征记录不可撤回：来源为陪诊员代录，或不是本人录入（V4 · P2-2） */
    VITAL_SIGN_NOT_WITHDRAWABLE(2010, "该体征记录不可撤回"),
    /**
     * 健康证已过期（V5 · C1）。
     *
     * <p>{@code companion_profile.health_cert_expire} 早于今天时抛出，拦在
     * 大厅 / 接单 / 拒单 / 开始 / 完成与管理端改派的资格校验处 ——
     * 与 {@link #COMPANION_NOT_AUDITED} 走同一入口（{@code requireApprovedCompanion}）：
     * 「审过了」不等于「证还有效」。到期日为空的存量档案放行（尚未补录），
     * 补录入口在陪诊员入驻申请表单（V5 · C1）。</p>
     */
    HEALTH_CERT_EXPIRED(2011, "健康证已过期，请更新证件后重新提交资质申请"),
    /**
     * 封禁陪诊员时其名下有在手订单（closure-2026-11 · P0-4）。
     *
     * <p>「一键封禁 + 留下无主订单」是本码存在的唯一理由：被封的陪诊员打不了卡、
     * 完不成订单，家属也取消不了，订单永远停在「服务中」，而后台没有任何告警。
     * 必须先处置（放回大厅 / 强制取消）才能封禁。</p>
     */
    COMPANION_HAS_ACTIVE_ORDER(2012, "该陪诊员名下有在途订单，请先处置后再封禁"),
    /**
     * 陪诊员接单状态为 REST / OFFLINE 时不可进大厅、不可抢单（收口 B · P0-2）。
     *
     * <p>与 {@link #COMPANION_NOT_AUDITED} 同属「接单资格」校验链，但语义不同：
     * 2003 是「资质没过」，本码是「资质过了但当前没开接单」。
     * 原计划用 2004，但 2004 已被 {@link #USER_DISABLED} 占用、2012 预留给 A 批，
     * 故顺延为 2013；详见收口规格 P0-2 与 docs/api/README.md §4.3。</p>
     */
    COMPANION_NOT_ACCEPTING(2013, "当前处于休息中或离线，暂不可接单，请切回可接单"),

    /**
     * 常用陪诊员已达上限（V3.9）。
     *
     * <p>{@code nianglin.matching.favorite-max-per-elder}（默认 5）已满时抛出。
     * <b>仅当目标不在名单里才可能抛</b> —— 已收藏的人改等级不受上限影响：
     * 上限放在「是否已在名单」之后判断，否则「把一位老顾客从常用升为专属」
     * 会因为名单满了而被拒。</p>
     *
     * <p>与它同一组但<b>不单独建码</b>的情形：「已收藏」与「收藏不存在」都按
     * <b>幂等成功</b>处理，不报 {@code 409} ——
     * {@code POST} / {@code DELETE} 是<b>集合操作</b>（加入名单 / 移出名单），
     * 不是「创建记录」；报冲突会让前端弱网重试无法安全重发
     * （同族纪律：下单 {@code X-Idempotency-Key}、聊天 {@code clientMsgId}）。</p>
     */
    FAVORITE_COMPANION_LIMIT(2014, "该老人的常用陪诊员已达上限"),

    /* ==================== 3xxx 陪诊订单 ==================== */
    ORDER_NOT_FOUND(3001, "订单不存在"),
    ORDER_STATUS_ILLEGAL(3002, "当前订单状态不允许该操作"),
    ORDER_ALREADY_TAKEN(3003, "手慢了，该订单已被其他陪诊员接单"),
    ORDER_NO_PERMISSION(3004, "无权操作该订单"),
    ORDER_TIME_INVALID(3005, "就诊时间不能早于当前时间"),
    ORDER_CANNOT_CANCEL(3006, "当前状态不允许取消订单"),
    /**
     * 服务小结命中「诊断 / 处方 / 用药建议」类表述。
     *
     * <p>这是本项目的合规红线（不做诊断、不开药方）在代码层的落点：
     * 陪诊员填写的服务小结只允许记录过程（几点到院、是否取药、老人精神状态），
     * 一旦出现「建议服用」「剂量」「确诊」这类词就直接拒绝入库，
     * 不让平台被动地成为医疗建议的载体。</p>
     */
    ORDER_SUMMARY_ILLEGAL(3007, "服务小结不能包含诊断、处方或用药建议"),

    /**
     * 当前订单不允许催单（V3.1）。
     *
     * <p>三种情形共用一个码：订单不在 {@code PENDING}、下单风险未达「履约风险较高」、
     * 或者不是本单下单人之前就已被 {@code 3004} 拦下。
     * 把它们合成一个码，是因为对外区分「你不能催」和「现在还不用催」没有意义 ——
     * 家属需要的反馈都是同一个：现在催不了。</p>
     */
    ORDER_URGE_NOT_ALLOWED(3008, "当前订单状态不允许催单"),

    /**
     * 催促过于频繁（V3.1）。
     *
     * <p>冷却期内、或累计次数已达上限都走这个码。<b>它同时也是并发穿透的出口</b>：
     * 条件更新影响 0 行时无法区分「被别人抢先」「在冷却期」「已超限」三种原因，
     * 对外一律报「过于频繁」，避免泄漏他人操作时序。</p>
     */
    ORDER_URGE_TOO_FREQUENT(3009, "催促过于频繁，请稍后再试"),

    /**
     * 订单当前不可改派（V3.1 · T7）。
     *
     * <p>六种前置不满足共用一个码：非「待接单」、已有接单人、目标陪诊员不存在资质之外的
     * 休息 / 离线状态、目标曾拒过该单，以及与陪诊员抢单竞争时条件更新失败。
     * 对外不细分原因：管理员需要的反馈都是同一句「这一单现在改派不了」，
     * 细分只会把并发时序这类内部事实暴露出去，却帮不上忙。</p>
     */
    ORDER_NOT_REASSIGNABLE(3010, "当前订单不可改派"),
    /**
     * 已结算订单不可强制取消（closure-2026-11 · P0-5）。
     *
     * <p>结算台账只收「已完成 / 已评价」的订单。把一张已结算的单改成 {@code CANCELLED}，
     * 它就从台账与导出里凭空消失 —— 而线下已经把钱付出去了，对账时这笔差额无法解释。
     * 管理员必须先在结算侧做冲正（本期未实现）才能改订单状态。</p>
     */
    ORDER_SETTLED_CANNOT_CANCEL(3011, "该订单已结算，请先做结算冲正再变更订单状态"),
    /**
     * 完成服务前须有打卡留痕（closure-2026-11 · P0-3）。
     *
     * <p>订单一旦完成就再也补不了打卡，事后要证明「确实到院了」系统里没有任何证据。
     * 这里直接拒绝而不是自动补一条打卡 —— 自动补录等于让系统替陪诊员声称他完成了服务。</p>
     *
     * <p><b>ADR-0025 起按 SKU 的 {@code required_nodes} 判定</b>，不同服务类型要的节点不同
     * （全程陪诊要 6 个、代办类只要「出发/到达/完成」），因此默认文案写成通用句，
     * 具体缺哪几个节点由 {@code BusinessException} 的死文指明。</p>
     */
    ORDER_CHECKIN_REQUIRED(3012, "完成服务前须完成该服务类型的必填打卡节点"),
    /**
     * 服务商品（SKU）不存在或已停用（ADR-0025）。
     *
     * <p>下单时必须传一个启用中的 {@code serviceSkuId}。已停用的 SKU 不让下单，
     * 但已经被历史订单引用的 SKU 仍然可查（不停用 = 不删行，只改 {@code status}）。</p>
     */
    SERVICE_SKU_NOT_FOUND(3013, "服务商品不存在或已停用"),

    /* ==================== 4xxx 陪诊执行与打卡 ==================== */
    NOT_IN_CHECKIN_RANGE(4001, "未到达陪诊地点，打卡无效"),
    CHECKIN_DUPLICATED(4002, "该节点已打卡，请勿重复提交"),
    NOT_ORDER_COMPANION(4003, "您不是该订单的陪诊员"),
    /**
     * 位置上报过于频繁（ADR-0022）。
     *
     * <p>前端 30 秒一次，后端用 {@code nianglin.tracking.min-report-interval-seconds}
     * （默认 10 秒）兜住重复提交与连点。<b>刻意不静默忽略</b>：静默会让
     * 「为何位置不动」变成无法排查的问题，与仓库「静默截断一律禁」的既有风格相反。</p>
     */
    LOCATION_REPORT_TOO_FREQUENT(4004, "位置上报过于频繁，请稍后再试"),
    /**
     * 位置共享已关闭（ADR-0022）。
     *
     * <p>陪诊员主动暂停后仍在上报时返回。暂停态存 Redis {@code track:share:{orderId}}，
     * 由 {@code PUT /api/execution/{orderId}/location-sharing} 开关。</p>
     */
    LOCATION_SHARING_DISABLED(4005, "位置共享已关闭"),

    /* ==================== 5xxx 用药管理 ==================== */
    MEDICINE_NOT_FOUND(5001, "药品不存在"),
    MEDICATION_PLAN_INVALID(5002, "用药计划时间区间不合法"),
    MEDICATION_TASK_CONFIRMED(5003, "该服药任务已确认"),

    /* ==================== 6xxx 评价与投诉 ==================== */
    ORDER_NOT_COMPLETED(6001, "订单尚未完成，不能评价"),
    ORDER_ALREADY_REVIEWED(6002, "该订单已评价"),
    CONTENT_SENSITIVE(6003, "内容包含敏感词，请修改后重试"),
    COMPLAINT_NOT_FOUND(6004, "投诉记录不存在"),
    /**
     * 评价不存在（含 {@code deleted=1}）。
     *
     * <p>与 {@link #COMPLAINT_NOT_FOUND} 同样的语义：把「真的没了」与「不给我看」
     * 合成同一个码会让排障无从下手，因此为评价侧单独留一个码。</p>
     */
    REVIEW_NOT_FOUND(6005, "评价不存在"),
    /**
     * 该评价已由陪诊员回复，不能重复回复。
     *
     * <p>「一评一回复」是产品决策（详见 {@code docs/spec/E4-review-credibility.md} §七）：
     * 落库即定稿，不接受编辑也不接受删除。重复提交会被 {@code isNull(companion_reply)}
     * 乐观条件翻译成此码，与并发穿透走同一出口。</p>
     */
    REVIEW_ALREADY_REPLIED(6006, "该评价已回复，不能重复回复"),

    /* ==================== 7xxx 站内信与订单聊天 ==================== */
    MESSAGE_NOT_FOUND(7001, "消息不存在"),
    MESSAGE_NO_PERMISSION(7002, "无权查看该消息"),

    /* ---------- 7xxx 订单聊天（M13，ADR-0011） ---------- */
    /**
     * 会话尚未建立：订单 {@code companion_id} 为空（PENDING 未接单），
     * 没有会话对方，聊天无从谈起。接单后即开放。
     */
    CHAT_NOT_AVAILABLE(7003, "会话尚未建立，陪诊员接单后开放聊天"),
    /**
     * 聊天内容为空 / 超过 1000 字 / 命中合规词表（与 3007 同源口径）：
     * 聊天不是绕过「不做诊断、不开药方」红线的旁路。
     */
    CHAT_CONTENT_ILLEGAL(7004, "消息内容为空、超过 1000 字或包含违规表述"),
    CHAT_FILE_REQUIRED(7005, "图片 / 视频消息必须携带已上传的 fileId"),
    /**
     * 附件不合法：不存在、{@code biz_type} 不是 CHAT、或不属于当前发送人
     * （防止引用他人附件充当自己的消息媒体）。
     */
    CHAT_FILE_NOT_OWNED(7006, "附件不存在或不属于当前发送人"),
    CHAT_FILE_TYPE_MISMATCH(7007, "附件类型与消息类型不符（图片仅 jpg/png/webp，视频仅 mp4）"),
    /**
     * 无发言权限：会话双方以外一律只读。
     * ELDER 走 {@code ElderReadOnlyInterceptor} 通常已被 403 拦截，此处兜底；
     * ADMIN 仲裁只读是刻意设计（ADR-0011），不是遗漏。
     */
    CHAT_READ_ONLY(7008, "您在当前会话中只有查看权限"),
    /**
     * 聊天附件超过 50MB 上限。
     * 仅限 {@code bizType=CHAT}；非聊天业务超限走通用 {@code PARAM_ERROR(400)}，
     * 不得借用本码（7xxx 段位纪律，AGENTS.md §2.7）。
     */
    CHAT_FILE_TOO_LARGE(7009, "聊天附件超过 50MB 上限"),

    /* ==================== 8xxx 管理后台 ==================== */
    AUDIT_STATUS_ILLEGAL(8001, "资质审核状态不合法"),
    CANNOT_DISABLE_ADMIN(8002, "不能封禁管理员账号"),
    AUDIT_REASON_REQUIRED(8003, "驳回时必须填写原因"),
    SETTLEMENT_STATUS_ILLEGAL(8004, "当前订单状态不可结算核对"),

    /* ==================== 9xxx 数据统计与导出 ==================== */
    EXPORT_LIMIT_EXCEEDED(9001, "导出数据量超过上限，请缩小筛选范围"),
    STAT_RANGE_INVALID(9002, "统计时间区间不合法"),

    /* ==================== 10xxx 家属智能助手（M14 · V3.7） ==================== */
    /**
     * 提问过于频繁。
     *
     * <p>限流不是安全边界，是成本保护措施 —— 所以文案只说「过于频繁」，
     * 不泄漏具体阈值与计数，避免被反向试探。</p>
     */
    ASSISTANT_RATE_LIMITED(10001, "提问过于频繁，请稍后再试"),
    /**
     * 智能助手服务不可用。
     *
     * <p>触发条件：Python 助手服务不可达，<b>且</b>本地 FAQ 兜底也读不到。
     * 正常情况下 Python 挂了会先走本地兜底，只有兜底也失效才报这个码。</p>
     */
    ASSISTANT_UNAVAILABLE(10002, "智能助手暂时不可用，请稍后再试"),
    /**
     * 问题内容包含违规表述（辱骂 / 违规引流）。
     *
     * <p>与 {@code 6003 CONTENT_SENSITIVE}、{@code 7004 CHAT_CONTENT_ILLEGAL}
     * 是**不同的表**，不可合并：
     * 本码拦的是<b>辱骂 / 违规引流</b>（与 {@code SensitiveWordUtil} 同源）。</p>
     *
     * <p>⚠️ {@code 6003} 实际<b>两种语义兼用</b>：评价 / 投诉内容走
     * {@code SensitiveWordUtil}（辱骂），而催单备注 / 改派理由走
     * {@code ComplianceCheckUtil}（医疗建议类表述）。
     * 读 {@code 6003} 的错误消息时不要默认它只拦一种东西。</p>
     */
    ASSISTANT_QUESTION_ILLEGAL(10003, "问题内容包含违规表述，请重新描述"),

    /* ==================== 11xxx 账号注销与数据导出（V4 · P0-1） ==================== */
    /**
     * 注销账号时存在进行中订单。
     *
     * <p>触发条件：注销请求人作为<b>下单家属</b>（{@code family_id}）或
     * <b>接单陪诊员</b>（{@code companion_id}），名下仍有
     * {@code PENDING} / {@code ACCEPTED} / {@code IN_SERVICE} 订单。
     * 进行中的订单关联着老人行程安排与陪诊劳动报酬，账号一注销
     * （手机号、姓名去标识化）双方就失联了，必须先走完或取消这些订单。</p>
     *
     * <p>本码的 {@code data} 携带 {@code { "pendingOrderCount": n }}，
     * 让前端能如实告诉用户「还有几单没走完」，而不是一句干巴巴的拒绝。
     * 这是 {@code BusinessException} 首个携带 {@code data} 的用例
     * （V4 新增的扩展，见该类的 javadoc）。</p>
     */
    DEACTIVATE_HAS_ACTIVE_ORDER(11001, "存在进行中的订单，请先完成或取消后再注销"),

    /* ==================== 11xxx 用药计划草稿（V4 · P1-2） ==================== */
    /**
     * 同一订单 30 分钟内重复转入用药计划草稿。
     *
     * <p>一单一转的去重键为 Redis {@code medication:draft:from-order:{orderId}}（SET NX + TTL 30 分钟）。
     * 与通用 {@link #CONFLICT} 分开，是为了让前端能把「已转过」与「订单状态不允许」
     * 区分开——前者应引导家属直接去用药计划页继续填写，后者提示稍后/联系客服。</p>
     *
     * <p>刻意不落库、不新增迁移：草稿是会话级产物，TTL 过期后允许重新生成；
     * Redis 故障时该闸门放行（草稿不是核心写路径）。</p>
     */
    MEDICATION_DRAFT_DUPLICATED(11002, "该订单已生成过用药计划草稿，请到用药计划页继续填写"),

    /* ==================== 12xxx 产品反馈（V6） ==================== */
    /**
     * 反馈记录不存在，<b>或不属于当前用户</b>。
     *
     * <p>两种情况刻意合并成同一个码：反馈详情只有「提交人本人 / 管理员」可见，
     * 若「存在但不属于你」返回另一个码，等于把「这个 ID 上真的有一条别人的反馈」
     * 告诉了一个本来无权知道的人 —— 可以拿来按 ID 枚举。与 {@code 2001} 老人档案
     * 「未建档 / 不属于你」统一回同一码是同一取舍。</p>
     */
    FEEDBACK_NOT_FOUND(12001, "反馈记录不存在"),
    ;

    private final Integer code;
    private final String message;

    ResultCode(Integer code, String message) {
        this.code = code;
        this.message = message;
    }
}
