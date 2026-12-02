package org.company.nianglin.service.support.sku;

import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.constant.CheckinNode;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.entity.ServiceSku;
import org.company.nianglin.mapper.ServiceSkuMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 服务 SKU 的履约口径（ADR-0025）——「一行 {@code service_sku} 到底要求什么」的<b>唯一</b>解析处。
 *
 * <h3>本模块存在的理由</h3>
 *
 * <p>{@code required_nodes} 是一个逗号串，读它要回答四个问题：取哪一行 SKU、
 * 怎么切、非法值怎么办、读不到时回落到什么。这四件事原先写着三遍，
 * 而且三遍的答案<b>并不相同</b>：</p>
 *
 * <center>
 * <table border="1">
 *   <caption>加深前三处解析的行为差异</caption>
 *   <tr><th>调用点</th><th>返回类型</th><th>读库异常</th><th>读到空 / 未配</th></tr>
 *   <tr><td>{@code OrderServiceImpl#requiredNodesOf}</td><td>{@code List<CheckinNode>}</td>
 *       <td>抛出去</td><td>空列表 → 完结校验回落「到院 + 完成」</td></tr>
 *   <tr><td>{@code ExecutionServiceImpl#requiredNodesOf}</td><td>{@code List<String>}</td>
 *       <td>吞掉 + WARN</td><td>空列表 → 进度回落「序号 / 6」</td></tr>
 *   <tr><td>{@code ServiceSkuVO#splitNodes}</td><td>{@code List<String>}</td>
 *       <td>不读库</td><td>空数组，不做枚举校验</td></tr>
 * </table>
 * </center>
 *
 * <p>结果是同一张代办单上，进度条认为「一个必填节点都没有」，
 * 完结校验却要求「到院 + 完成」—— 陪诊员看到的进度和拦住他的规则对不上。
 * 现在三处都穿过本类，差异只剩「不同调用方要不同语义」这一层，
 * 而那一层由具名方法表达（{@link #of} 给配置值，{@link #completionRequiredNodes} 给最严口径）。</p>
 *
 * <h3>为什么不拆成接口 + 实现</h3>
 *
 * <p>只有一个 adapter（读 MySQL），接缝是假想的。等真的出现第二种来源
 * （比如配置中心的灰度口径）再抽接口 —— 一个 adapter 不构成接缝。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025 收口
 */
@Slf4j
@Component
public class ServiceSkuTerms {

    /**
     * 订单没有 SKU / SKU 读不到时，打卡距离的兜底阈值（米）。
     *
     * <p>V19 之前的历史订单没有 {@code service_sku_id}；删掉兜底等于让
     * 那批订单的距离校验静默失效，而「静默失效的校验」正是本类注释反复痛斥的缺陷。</p>
     */
    private static final int DEFAULT_CHECKIN_MAX_DISTANCE = 2000;

    /**
     * 完结校验的兜底必填节点（与一期口径一致）。
     *
     * <p>读到空配置时<b>宁可回到最严的旧规则</b>，也不能因为「读不到配置」
     * 变成「什么卡都不用打」—— 后者会让「完结订单」变成一次无留痕的点击。</p>
     */
    private static final List<CheckinNode> STRICT_FALLBACK_NODES =
            List.of(CheckinNode.ARRIVE, CheckinNode.FINISH);

    private final ServiceSkuMapper serviceSkuMapper;

    private final int fallbackMaxDistanceMeters;

    public ServiceSkuTerms(ServiceSkuMapper serviceSkuMapper,
                           @Value("${nianglin.order.checkin-max-distance-meters:2000}")
                           int fallbackMaxDistanceMeters) {
        this.serviceSkuMapper = serviceSkuMapper;
        this.fallbackMaxDistanceMeters = fallbackMaxDistanceMeters > 0
                ? fallbackMaxDistanceMeters
                : DEFAULT_CHECKIN_MAX_DISTANCE;
    }

    /* ================================================================== */
    /* 入口                                                                */
    /* ================================================================== */

    /**
     * 订单所属 SKU 的履约口径。
     *
     * <p>不抛异常：履约主流程不该因为一行配置脏了就 500，但也不静默放宽 ——
     * 所以回落 + WARN，行为可见且可排查。{@link Terms#degradedReason()} 非空即代表回落发生过。</p>
     */
    public Terms of(CompanionOrder order) {
        if (order == null || order.getServiceSkuId() == null) {
            return Terms.degraded(null, null, "订单未关联 SKU", fallbackMaxDistanceMeters);
        }
        ServiceSku sku;
        try {
            sku = serviceSkuMapper.selectById(order.getServiceSkuId());
        } catch (RuntimeException e) {
            log.warn("读 SKU 履约口径失败 | orderId={} | skuId={} | {}",
                    order.getId(), order.getServiceSkuId(), e.toString());
            return Terms.degraded(order.getServiceSkuId(), null, "读 SKU 失败", fallbackMaxDistanceMeters);
        }
        if (sku == null) {
            log.warn("订单所属 SKU 已不存在 | orderId={} | skuId={}",
                    order.getId(), order.getServiceSkuId());
            return Terms.degraded(order.getServiceSkuId(), null, "SKU 行不存在", fallbackMaxDistanceMeters);
        }
        return of(sku);
    }

    /** 已拿到 SKU 行时的口径（下单校验用，不必再查一次库）。 */
    public Terms of(ServiceSku sku) {
        return of(sku, null);
    }

    private Terms of(ServiceSku sku, Long orderIdForLog) {
        if (sku == null) {
            return Terms.degraded(null, null, "SKU 行不存在", fallbackMaxDistanceMeters);
        }
        ParseResult parsed = parse(sku.getRequiredNodes(), sku.getSkuCode());
        String degraded = null;
        if (parsed.nodes().isEmpty()) {
            degraded = sku.getRequiredNodes() == null || sku.getRequiredNodes().isBlank()
                    ? "SKU 未配必填节点"
                    : "必填节点配置全部非法";
            log.warn("订单所属 SKU 无可用必填节点，完结校验将回落最严口径 | orderId={} | skuCode={} | {}",
                    orderIdForLog, sku.getSkuCode(), degraded);
        }
        int maxDistance = sku.getCheckinMaxDistanceMeters() != null
                && sku.getCheckinMaxDistanceMeters() > 0
                ? sku.getCheckinMaxDistanceMeters()
                : fallbackMaxDistanceMeters;
        if (maxDistance == fallbackMaxDistanceMeters
                && (sku.getCheckinMaxDistanceMeters() == null || sku.getCheckinMaxDistanceMeters() <= 0)) {
            log.warn("订单所属 SKU 未配打卡阈值，回落全局配置 | orderId={} | skuCode={} | fallback={}",
                    orderIdForLog, sku.getSkuCode(), maxDistance);
        }
        return new Terms(sku.getId(), sku.getSkuCode(), parsed.nodes(), maxDistance,
                isOn(sku.getRequiresDepartment()), isOn(sku.getRequiresHospital()),
                parsed.illegalValues(), degraded);
    }

    /**
     * 完结订单前必须齐备的节点集（P0-3 留痕校验）。
     *
     * <p>与 {@link #of} 的区别只有一条：<b>永不返回空集</b>。读不到配置时回落到
     * 「到院 + 完成」，因为这里的错误方向不对称 —— 放宽会放过一次无留痕的完结，
     * 收紧只会让配置坏掉的 SKU 暂时拦几句，而配置坏了本来就该被拦下来。</p>
     */
    public List<CheckinNode> completionRequiredNodes(CompanionOrder order) {
        List<CheckinNode> configured = of(order).requiredNodes();
        return configured.isEmpty() ? STRICT_FALLBACK_NODES : configured;
    }

    /* ================================================================== */
    /* 解析                                                                */
    /* ================================================================== */

    /**
     * 解析逗号串为节点枚举（ADR-0025）。
     *
     * <p>非法值<b>跳过并 WARN</b>，不抛异常：配置脏了应该被看见、被修，
     * 而不是让打不完的卡把陪诊员锁在订单里。跳过而不是整个作废，
     * 是因为一个拼错的值不该连带作废其余正确的节点。</p>
     *
     * <p>{@code skuCode} 只用于日志，允许为 {@code null}。</p>
     */
    public static ParseResult parse(String raw, String skuCode) {
        if (raw == null || raw.isBlank()) {
            return new ParseResult(List.of(), List.of());
        }
        List<CheckinNode> nodes = new ArrayList<>();
        List<String> illegal = new ArrayList<>();
        for (String part : raw.split(",")) {
            String value = part.trim();
            if (value.isEmpty()) {
                continue;
            }
            CheckinNode node = CheckinNode.of(value);
            if (node == null) {
                if (illegal.isEmpty()) {
                    log.warn("SKU 必填节点配置含非法值，已忽略 | skuCode={} | node={}", skuCode, value);
                }
                illegal.add(value);
                continue;
            }
            if (!nodes.contains(node)) {
                nodes.add(node);
            }
        }
        if (illegal.size() > 1) {
            log.warn("SKU 必填节点配置含多个非法值，已忽略 | skuCode={} | values={}", skuCode, illegal);
        }
        return new ParseResult(List.copyOf(nodes), List.copyOf(illegal));
    }

    /** 逗号串 → 校验过的节点名列表；供展示层（{@code ServiceSkuVO}）复用同一份解析。 */
    public static List<String> nodeNames(String raw, String skuCode) {
        return parse(raw, skuCode).nodes().stream().map(CheckinNode::name).toList();
    }

    private static boolean isOn(Integer flag) {
        return flag != null && flag == 1;
    }

    /* ================================================================== */
    /* 出参                                                                */
    /* ================================================================== */

    /**
     * 一行 SKU 的履约口径。
     *
     * @param skuId                     SKU 主键；无 SKU 时为 {@code null}
     * @param skuCode                   SKU 编码；无 SKU 时为 {@code null}
     * @param requiredNodes             配置的必填节点集（可能为空，调用方决定回落）
     * @param checkinMaxDistanceMeters  打卡阈值（米），恒 &gt; 0
     * @param requiresDepartment        下单是否必填科室
     * @param requiresHospital          下单是否必填医院
     * @param illegalNodeValues         配置里被忽略的非法值（空 = 配置干净）
     * @param degradedReason            发生回落的原因；{@code null} = 正常读到配置
     */
    public record Terms(Long skuId,
                        String skuCode,
                        List<CheckinNode> requiredNodes,
                        int checkinMaxDistanceMeters,
                        boolean requiresDepartment,
                        boolean requiresHospital,
                        List<String> illegalNodeValues,
                        String degradedReason) {

        static Terms degraded(Long skuId, String skuCode, String reason, int fallbackMaxDistance) {
            return new Terms(skuId, skuCode, List.of(), fallbackMaxDistance,
                    false, false, List.of(), reason);
        }

        /** 必填节点枚举名（进度接口出参用）。 */
        public List<String> requiredNodeNames() {
            return requiredNodes.stream().map(CheckinNode::name).toList();
        }

        /** 是否发生过回落 —— 展示层据此决定要不要提示口径不全。 */
        public boolean degraded() {
            return degradedReason != null;
        }
    }

    /**
     * 一次解析的结果。
     *
     * @param nodes         校验通过的节点（保持配置顺序、已去重）
     * @param illegalValues 被忽略的非法值
     */
    public record ParseResult(List<CheckinNode> nodes, List<String> illegalValues) {
    }
}
