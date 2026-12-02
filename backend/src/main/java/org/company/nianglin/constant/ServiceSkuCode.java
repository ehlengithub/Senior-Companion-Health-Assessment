package org.company.nianglin.constant;

import lombok.Getter;

/**
 * 服务商品编码（ADR-0025）。
 *
 * <h3>本枚举是「码表」，不是「真源」</h3>
 *
 * <p>价格、必填打卡节点、距离阈值、两个必填开关的唯一真源是
 * <b>{@code service_sku} 表</b>（由 {@code V19__service_sku.sql} 种下 6 行）。
 * 本枚举只承担三件表做不到或做得更麻烦的事：</p>
 *
 * <ol>
 *   <li><b>中文名回落</b>：历史订单的 SKU 行若被停用/整改，{@code service_type_label}
 *       仍然要答得出来。</li>
 *   <li><b>编译期白名单</b>：让「写入了一个表里不存在的 code」在单测里就能被发现。</li>
 *   <li><b>未知值原样返回</b>：与 {@link OrderStatus#labelOf} 同口径 ——
 *       展示层不该因为库里有一条脏 code 就整个接口 500。</li>
 * </ol>
 *
 * <p><b>不要在 Java 里再放一份价格常量。</b>标题里的「两档定价」就是这么演变成
 * 一个前端镜像 + 一个后端常量的：两份数必然有一份先过期，而对账场景下「差一分钱」
 * 是要被追问的。报价一律走 {@code ServiceSkuService#quote}。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025
 */
@Getter
public enum ServiceSkuCode {

    /** 全程陪诊：现有标准服务，必填 5 个节点（「取药」不在必填集） */
    ESCORT("全程陪诊"),

    /** 半程陪同：跳过「取药」 */
    HALF("半程陪同"),

    /** 短时陪诊：跳过「取药」「离院」 */
    SHORT("短时陪诊"),

    /** 代取报告：代办类，无科室 */
    PICKUP_REPORT("代取报告"),

    /** 代取药：代办类，无科室 */
    PICKUP_MEDICINE("代取药"),

    /** 代送资料：代办类，无科室、且不要求医院 */
    DELIVER_DOC("代送资料"),
    ;

    /** 中文展示名（与 {@code service_sku.name} 种子一致） */
    private final String label;

    ServiceSkuCode(String label) {
        this.label = label;
    }

    /** 按编码反查（忽略大小写），非法值返回 {@code null} 由调用方决定抛什么错 */
    public static ServiceSkuCode of(String code) {
        if (code == null) {
            return null;
        }
        for (ServiceSkuCode sku : values()) {
            if (sku.name().equalsIgnoreCase(code)) {
                return sku;
            }
        }
        return null;
    }

    /**
     * 中文展示名；入参为空或非法时<b>原样返回</b>。
     *
     * <p>非法值不抛异常：VO 装配用，展示层不该因为库里有一条脏 code 就整个接口 500。
     * 与 {@link OrderStatus#labelOf(String)} 同一取舍。</p>
     */
    public static String labelOf(String code) {
        ServiceSkuCode sku = of(code);
        return sku == null ? code : sku.getLabel();
    }
}
