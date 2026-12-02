package org.company.nianglin.constant;

import lombok.Getter;

/**
 * 常用陪诊员的关系等级（{@code family_elder_favorite_companion.level}）。
 *
 * <h3>为什么只有两档，而不是三档</h3>
 *
 * <p>家属对一位陪诊员可能有三种「关系」：<b>指定为专属</b>、<b>收藏为常用</b>、
 * <b>只是服务过但没收藏</b>。第三种<b>不落在本枚举里</b> —— 它是从
 * {@code companion_order} 现算出来的事实（服务过几单），不是人做出的决定。</p>
 *
 * <p>把第三档也落表，就等于给「服务过几单」建了第二份真源，而它必然与订单表漂移
 * （退单、仲裁、数据修正都会改订单，不会去改收藏表）。ADR-0016 的区域码解析器
 * 为同一个理由拒绝复制词表。</p>
 *
 * <p>所以：<b>本表只存人做出的决定</b>，{@code AffinityMatchRule} 再把
 * 「表里的决定」与「订单表的事实」合成一个分数。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.9
 */
@Getter
public enum FavoriteLevel {

    /**
     * 指定为专属：这位陪诊员是家属为「这位老人」挑定的第一人选。
     *
     * <p><b>一位老人至多一位 {@code PRIMARY}</b>，由
     * {@code FavoriteCompanionServiceImpl#add} 在同一事务内保证
     * （先把该老人名下所有 {@code PRIMARY} 降为 {@link #FAVORITE}，再写目标行）。
     * MySQL 没有部分唯一索引，这条唯一性表达不了在库层 ——
     * 写成 {@code UNIQUE(elder_id, level)} 会把 {@code FAVORITE} 也一起限制成每人一条，
     * 那会砸掉「一位老人可收藏 5 位常用」这条产品口径。</p>
     *
     * <p>⚠️ 这是「推荐优先级」而不是「派单承诺」：见 ADR-0016 决策 4 与 ADR-0026。</p>
     */
    PRIMARY("指定为专属"),

    /** 收藏为常用：家属希望优先考虑，但排不上也无所谓 */
    FAVORITE("收藏为常用"),
    ;

    private final String label;

    FavoriteLevel(String label) {
        this.label = label;
    }

    /**
     * 按枚举名反查（忽略大小写）。
     *
     * <p>非法值返回 {@code null} 由调用方决定抛什么错 —— 与
     * {@link WorkStatus#of} / {@link AuditStatus#of} 同构，不在这里抛异常。</p>
     */
    public static FavoriteLevel of(String name) {
        if (name == null) {
            return null;
        }
        for (FavoriteLevel level : values()) {
            if (level.name().equalsIgnoreCase(name)) {
                return level;
            }
        }
        return null;
    }
}
