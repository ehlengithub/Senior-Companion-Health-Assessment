package org.company.nianglin.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 下单前报价（ADR-0025，{@code docs/api/03-order.md} §二·补二）。
 *
 * <h3>为什么要有这个 VO，而不是让前端自己算</h3>
 *
 * <p>一期只有两种价格，前端维护一份 {@code estimateFee} 镜像勉强能对上；
 * 6 个 SKU × 两个时段 = 12 种组合之后，镜像漂移的后果从「一个数字不对」变成
 * 「六套价格各自漂移」。报价与下单**共用同一个 {@code ServiceSkuService#quote}**，
 * 因此不可能出现「页面显示 88、入库 98」。</p>
 *
 * <p>{@code offHoursReason} 单独给出而不是让前端从时间自行推断：
 * 「为什么这单贵了 30」是用户会直接问客服的问题，答案必须在响应里。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025
 */
@Data
@Accessors(chain = true)
@Schema(description = "下单前报价")
public class OrderQuoteVO {

    @Schema(description = "SKU ID", example = "5")
    private Long serviceSkuId;

    @Schema(description = "SKU 编码", example = "PICKUP_MEDICINE")
    private String skuCode;

    @Schema(description = "SKU 展示名", example = "代取药")
    private String skuName;

    @Schema(description = "基础价（两位小数字符串）", example = "88.00")
    private String basePrice;

    @Schema(description = "夜间或周末加价（两位小数字符串）", example = "0.00")
    private String offHoursExtra;

    @Schema(description = "本次是否触发夜间/周末加价", example = "false")
    private Boolean offHoursApplied;

    @Schema(description = "触发原因：WEEKEND-周末 / NIGHT-夜间 / NONE-未触发", example = "NONE")
    private String offHoursReason;

    @Schema(description = "最终服务费（两位小数字符串）= basePrice + (offHoursApplied ? offHoursExtra : 0)",
            example = "88.00")
    private String finalFee;

    /** 回显用：本报价对应的预约时间，避免前端把两次请求的结果错配 */
    @Schema(description = "报价对应的预约时间", example = "2026-09-20 09:30:00")
    private LocalDateTime visitTime;
}
