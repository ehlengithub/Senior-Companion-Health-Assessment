package org.company.nianglin.service;

import org.company.nianglin.entity.ServiceSku;
import org.company.nianglin.vo.OrderQuoteVO;
import org.company.nianglin.vo.ServiceSkuVO;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 服务商品（SKU）查询与报价（ADR-0025）。
 *
 * <h3>报价与下单必须同源</h3>
 *
 * <p>{@link #quote} 既被 {@code GET /api/order/quote} 调用，也被
 * {@code OrderServiceImpl#doCreate} 调用。<b>不要在下单路径里另写一套公式</b> ——
 * 一期「前端镜像 estimateFee」的 P1 隐患就是那么来的，SKU 从 1 种变 6 种之后
 * 靠人肉维持一致性已经完全不可接受。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025
 */
public interface ServiceSkuService {

    /**
     * 服务商品列表。
     *
     * @param onlyEnabled {@code true} 只返回启用的（下单页用）；
     *                    {@code false} 含已停用（管理端 / 历史订单回显用）
     */
    List<ServiceSkuVO> list(boolean onlyEnabled);

    /**
     * 按 ID 取<b>启用中</b>的 SKU；不存在或已停用一律
     * {@link org.company.nianglin.common.ResultCode#SERVICE_SKU_NOT_FOUND}。
     *
     * <p>这是下单路径的唯一入口 —— 停用的 SKU 不能再被下单，但历史订单仍能查到它。</p>
     */
    ServiceSku requireEnabled(Long serviceSkuId);

    /**
     * 报价：{@code fee = base_price + (夜间或周末 ? off_hours_extra : 0)}。
     *
     * <p><b>不校验 {@code visitTime} 是否早于当前时间</b>：用户在选择页反复调时间时，
     * 因为「时间已过」而整块报价报错是噪音。时间合法性由
     * {@code POST /api/order} 的 {@code 3005} 兜底。</p>
     */
    OrderQuoteVO quote(Long serviceSkuId, LocalDateTime visitTime);

    /**
     * 只算金额（不查库时的纯函数入口）。
     *
     * <p>单测直接用它验证「周末或夜间加价」的四个象限，不必起容器。</p>
     */
    java.math.BigDecimal calcFee(ServiceSku sku, LocalDateTime visitTime);

    /** 是否触发夜间/周末加价：{@code WEEKEND} / {@code NIGHT} / {@code NONE} */
    String offHoursReason(LocalDateTime visitTime);
}
