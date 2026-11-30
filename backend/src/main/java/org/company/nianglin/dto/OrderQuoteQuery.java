package org.company.nianglin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 下单前报价入参（ADR-0025，{@code docs/api/03-order.md} §二·补二）。
 *
 * <p>两个字段都必填：没有 SKU 就不知道基础价，没有预约时间就不知道
 * 是否触发夜间/周末加价 —— 缺任一都无法给出一个能对账的数。</p>
 *
 * <h3>为什么 {@code visitTime} 是 String 而不是 {@code LocalDateTime}</h3>
 *
 * <p>这是 {@code GET} 的查询参数，不是请求体：交给 Spring 做类型转换时，
 * 格式错误会走到 {@code MethodArgumentTypeMismatchException} 的通用文案
 * （实测返回的是「Failed to convert property value of type 'java.lang.String' to
 * required type 'java.time.LocalDateTime'…」这类给开发者看的英文），
 * 用户看到后不知道该改哪个参数。改成 String 由服务端自己解析，
 * 就能给出「visitTime 时间格式应为 yyyy-MM-dd HH:mm:ss」。
 * 同一取舍见 {@code OrderQuery} 的类注释（日期字段同样用 String）。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025
 */
@Data
@Schema(description = "下单前报价入参")
public class OrderQuoteQuery {

    @Schema(description = "服务商品 SKU ID", example = "5")
    @NotNull(message = "请选择服务类型")
    private Long serviceSkuId;

    @Schema(description = "预约时间，格式 yyyy-MM-dd HH:mm:ss", example = "2026-09-20 09:30:00")
    @NotBlank(message = "请选择预约时间")
    private String visitTime;
}
