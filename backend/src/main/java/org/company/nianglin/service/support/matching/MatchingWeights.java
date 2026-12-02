package org.company.nianglin.service.support.matching;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 匹配权重（V3.4 · FR-Config / V3.9 · 六维）。
 *
 * <h3>它是「配置」与「纯函数」之间的桥</h3>
 *
 * <p>{@link org.company.nianglin.config.MatchingProperties} 是 Spring 的配置绑定对象，
 * 而规则与加权计算必须能在没有 Spring 上下文的情况下被测试。所以这里把六个权重抽成一个
 * 不可变值对象，由 Service 层从配置构造出来，再喂给纯函数。</p>
 *
 * <p>「权重之和 = 1」由 {@code MatchingProperties} 在<b>启动期</b>校验 ——
 * 这里再校验一次是为了让纯函数在测试里被单独使用时也守得住底线。</p>
 *
 * <h3>V3.9 为什么加第六维而不是等比压缩</h3>
 *
 * <p>新增的 {@code affinity}（熟识度）权重 0.10 来自 {@code skill} 与 {@code rating}
 * 各切一半（0.15→0.10、0.10→0.05），而不是把五个权重整体 ×0.9。</p>
 *
 * <p>等比压缩等于是说「长期信任和全网平均分一样重要」—— 那正是要反对的：
 * {@code affinity} 与 {@code rating} 都在回答「这个人靠不靠谱」，但前者是
 * <b>这一家</b>的实测复购意愿，后者是全网平均且样本噪声大，应当削弱后者。
 * {@code skill} 是本项目唯一由真实业务数据驱动的维度，不能被砍成无足轻重；
 * 区域 / 时间 / 距离是<b>履约可行性</b>，更不该让位。</p>
 *
 * @param region   区域匹配权重
 * @param time     时间匹配权重
 * @param distance 距离权重
 * @param skill    服务能力权重
 * @param rating   评分权重
 * @param affinity 熟识度权重（V3.9：指定 / 收藏 / 服务过本老人）
 * @author 银龄伴诊团队
 * @since V3.4
 */
public record MatchingWeights(double region, double time, double distance,
                              double skill, double rating, double affinity) {

    /** 维度名常量（与 {@link MatchingRule#dimension()} 对应） */
    public static final String DIMENSION_REGION = "region";
    public static final String DIMENSION_TIME = "time";
    public static final String DIMENSION_DISTANCE = "distance";
    public static final String DIMENSION_SKILL = "skill";
    public static final String DIMENSION_RATING = "rating";

    /**
     * 熟识度维度名（V3.9）。
     *
     * <p>名为 {@code affinity} 而不是 {@code favorite}：这一维不只看「收藏」，
     * 还看「服务过本老人几单」—— 后者是订单表的事实，不是收藏关系。
     * 叫 {@code favorite} 会让人以为「没收藏就是 0 分」，而实际上历史单数也在计分。</p>
     */
    public static final String DIMENSION_AFFINITY = "affinity";

    /** 权重之和的容差（浮点累加不可能精确等于 1） */
    private static final double SUM_TOLERANCE = 1e-6D;

    /** 六个维度名，顺序即打分顺序（保证解释文案顺序稳定） */
    public static final java.util.List<String> DIMENSIONS = java.util.List.of(
            DIMENSION_REGION, DIMENSION_TIME, DIMENSION_DISTANCE,
            DIMENSION_SKILL, DIMENSION_RATING, DIMENSION_AFFINITY);

    /**
     * 取某个维度的权重。
     *
     * @param dimension 维度名
     * @return 权重；**未知维度返回 0**（而不是抛异常）——
     *         多一条规则不会让整个匹配崩掉，只会是不参与加权
     */
    public double weightOf(String dimension) {
        return switch (dimension) {
            case DIMENSION_REGION -> region;
            case DIMENSION_TIME -> time;
            case DIMENSION_DISTANCE -> distance;
            case DIMENSION_SKILL -> skill;
            case DIMENSION_RATING -> rating;
            case DIMENSION_AFFINITY -> affinity;
            default -> 0D;
        };
    }

    /** 权重之和 */
    public double sum() {
        return region + time + distance + skill + rating + affinity;
    }

    /**
     * 权重之和是否等于 1。
     *
     * @return true 表示权重配置合法
     */
    public boolean isNormalized() {
        return Math.abs(sum() - 1.0D) <= SUM_TOLERANCE;
    }

    /** 权重表（按维度名索引），用于调试与日志 */
    public Map<String, Double> asMap() {
        Map<String, Double> map = new LinkedHashMap<>();
        for (String dimension : DIMENSIONS) {
            map.put(dimension, weightOf(dimension));
        }
        return map;
    }
}
