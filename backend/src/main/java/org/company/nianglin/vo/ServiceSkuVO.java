package org.company.nianglin.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;
import org.company.nianglin.entity.ServiceSku;
import org.company.nianglin.service.support.sku.ServiceSkuTerms;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 服务商品（SKU）出参（ADR-0025，{@code docs/api/03-order.md} §二·补二）。
 *
 * <p><b>金额一律字符串两位小数</b>，与 {@link OrderVO#getFee()} 同口径：
 * JS 的 {@code Number} 表示 {@code 88.00} 会变成 {@code 88}，前端再格式化就有
 * 出现浮点误差的机会 —— 而对账场景下「差一分钱」是要被追问的。</p>
 *
 * <p>{@code requiredNodes} 出参是数组而不是逗号串：前端要拿它渲染节点清单，
 * 让每个前端各自 {@code split(',')} 等于把解析规则抄 N 遍。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025
 */
@Data
@Accessors(chain = true)
@Schema(description = "服务商品（SKU）")
public class ServiceSkuVO {

    @Schema(description = "SKU ID，下单时传 serviceSkuId", example = "5")
    private Long id;

    @Schema(description = "SKU 编码", example = "PICKUP_MEDICINE")
    private String skuCode;

    @Schema(description = "展示名", example = "代取药")
    private String name;

    @Schema(description = "基础价（两位小数字符串）", example = "88.00")
    private String basePrice;

    @Schema(description = "夜间或周末加价（两位小数字符串）", example = "0.00")
    private String offHoursExtra;

    @Schema(description = "参考时长（分钟）", example = "90")
    private Integer durationMinutes;

    @Schema(description = "完结前必须齐备的打卡节点枚举名", example = "[\"DEPART\",\"ARRIVE\",\"FINISH\"]")
    private List<String> requiredNodes;

    @Schema(description = "下单是否必填科室", example = "false")
    private Boolean requiresDepartment;

    @Schema(description = "下单是否必填医院", example = "true")
    private Boolean requiresHospital;

    @Schema(description = "打卡允许偏离服务地址的最大距离（米）", example = "5000")
    private Integer checkinMaxDistanceMeters;

    @Schema(description = "展示排序号", example = "5")
    private Integer sortNo;

    /** 实体 → VO；金额转字符串是唯一的显示口径收口点 */
    public static ServiceSkuVO of(ServiceSku sku) {
        if (sku == null) {
            return null;
        }
        return new ServiceSkuVO()
                .setId(sku.getId())
                .setSkuCode(sku.getSkuCode())
                .setName(sku.getName())
                .setBasePrice(money(sku.getBasePrice()))
                .setOffHoursExtra(money(sku.getOffHoursExtra()))
                .setDurationMinutes(sku.getDurationMinutes())
                .setRequiredNodes(splitNodes(sku.getRequiredNodes(), sku.getSkuCode()))
                .setRequiresDepartment(isTrue(sku.getRequiresDepartment()))
                .setRequiresHospital(isTrue(sku.getRequiresHospital()))
                .setCheckinMaxDistanceMeters(sku.getCheckinMaxDistanceMeters())
                .setSortNo(sku.getSortNo());
    }

    /** 金额转两位小数字符串；{@code null} 原样返回 {@code null}（不伪造 0.00） */
    public static String money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * {@code "A,B,C"} → {@code ["A","B","C"]}；空串 / null → 空数组（不返回 null）。
     *
     * <p>与履约侧穿过<b>同一份解析</b>（{@code ServiceSkuTerms.parse}）：
     * 展示层如果自己再切一遍、并且不丢非法值，就会出现
     * 「配置页显示三个必填节点、完结时只要求两个」这种对不上的情况。</p>
     */
    public static List<String> splitNodes(String raw, String skuCode) {
        return ServiceSkuTerms.nodeNames(raw, skuCode);
    }

    /** 兼容旧调用：不知道 SKU 编码时也能解析 */
    public static List<String> splitNodes(String raw) {
        return splitNodes(raw, null);
    }

    private static Boolean isTrue(Integer flag) {
        return flag != null && flag == 1;
    }
}
