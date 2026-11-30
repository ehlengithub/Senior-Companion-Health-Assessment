package org.company.nianglin.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 接单大厅的运营侧配置（ADR-0025 · D8）。
 *
 * <p>一期把「高额」阈值写死在前端（{@code views/companion/hall.vue} 的
 * {@code HIGH_FEE = 150}）。上了服务 SKU 之后，同一个数字在不同 SKU 下含义完全不同
 * （全程陪诊的高额与代取药的高额没有可比性），阈值会随定价策略漂移 ——
 * 放在前端常量里必然变成一句谎话。</p>
 *
 * <p>阈值现在落在 {@code sys_dict} 的 {@code OPS_PARAM: hall.high-fee-threshold}，
 * 管理端可在线调整、热生效；前端从这里取，不再自己持有数字。</p>
 *
 * <p><b>「高额」只过滤当前页</b>，不改变分页语义 —— 这是既有口径，不在本次调整范围。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025
 */
@Data
@Accessors(chain = true)
@Schema(description = "接单大厅的运营侧配置")
public class HallConfigVO {

    @Schema(description = "「高额」筛选的金额下限（元）", example = "150")
    private Integer highFeeThreshold;
}
