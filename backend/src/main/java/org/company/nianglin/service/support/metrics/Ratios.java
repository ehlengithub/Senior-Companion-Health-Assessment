package org.company.nianglin.service.support.metrics;

import org.company.nianglin.vo.ChartDataVO;

/**
 * 「完成率」类比率的<b>唯一实现处</b>——每个名字自带分母。
 *
 * <h3>为什么需要这一层</h3>
 *
 * <p>仓库里叫「完成率」的字段有六个，分母互不相同，而<b>三对</b>名字完全一样：</p>
 *
 * <center>
 * <table border="1">
 *   <caption>加深前的六个分母</caption>
 *   <tr><th>字段</th><th>实际分母</th><th>原实现位置</th></tr>
 *   <tr><td>{@code elder.medication.completionRate}</td><td>全部用药任务</td>
 *       <td>{@code ElderHealthServiceImpl}</td></tr>
 *   <tr><td>{@code companion.workbench.completionRate}</td><td>完成 + 取消</td>
 *       <td>{@code CompanionStatisticsServiceImpl}</td></tr>
 *   <tr><td>{@code companion.profile.totalCompletionRate}</td><td>完成 + 取消（<b>另一个类里又写一遍</b>）</td>
 *       <td>{@code CompanionStatisticsServiceImpl}</td></tr>
 *   <tr><td>{@code operations.completionRate}</td><td><b>已完成</b>（按时占比）</td>
 *       <td>{@code MetricFormulas}</td></tr>
 *   <tr><td>{@code operations.fulfillmentRate}</td><td>完成 + 取消</td>
 *       <td>{@code MetricFormulas}</td></tr>
 *   <tr><td>{@code statistics.completedRate}</td><td><b>区间全部订单，含已取消</b></td>
 *       <td>{@code StatisticsServiceImpl}</td></tr>
 * </table>
 * </center>
 *
 * <p>六个数的条形长度在文档里看起来一样长，真按同一批单跑却互不相等；
 * 而读代码的人只能靠逐处点开 {@code ChartDataVO.percent(a, b + c)} 去猜
 * {@code b + c} 到底是什么。口径改动要改 4 个文件，且漏掉一处不会有任何测试变红。</p>
 *
 * <h3>本模块的契约</h3>
 *
 * <ul>
 *   <li><b>方法名 = 分母</b>。{@code doneOfDonePlusCancelled} 读出来就知道分母是什么，
 *       不需要点进实现；</li>
 *   <li><b>算术不在调用点</b>。调用方只提供原始计数，
 *       {@code done + cancelled} 这类拼接留在本模块内 —— 这正是原先各处手写、最容易写错的部分；</li>
 *   <li><b>渲染只有一条规则</b>。一律走 {@link ChartDataVO#percent}（两位小数、分母为 0 回
 *       {@code "0.00%"}），不再出现「日历自己算 BigDecimal」这种特例。</li>
 * </ul>
 *
 * <h3>刻意不做的事</h3>
 *
 * <p>不把六个字段统一改名。它们是三个不同角色页面上的既有契约，
 * 改名要同步 {@code docs/api/}、前端与指标字典，而收益只是「名字好看一点」。
 * 真正的问题是分母不可见，解决它不需要动字段名。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0017 口径收口
 */
public final class Ratios {

    /* ================================================================== */
    /* 订单域                                                              */
    /* ================================================================== */

    /**
     * 履约率 = 完成 ÷（完成 + 取消）。
     *
     * <p>出口：{@code operations.fulfillment_rate} 与
     * {@code companion.workbench.completion_rate}（同名不同出口，公式确实是同一个）。
     * 被拒的单从未进入履约，因此<b>不在分母里</b>。</p>
     */
    public static String doneOfDonePlusCancelled(long done, long cancelled) {
        return ChartDataVO.percent(done, done + cancelled);
    }

    /**
     * 完成率（按时）= 按时完成 ÷ 已完成。
     *
     * <p>出口：{@code operations.completion_rate}。⚠️ 与
     * {@link #doneOfDonePlusCancelled} <b>不是同一个指标</b>：那个的分母含取消单，
     * 这个的分母只有已完成单。</p>
     */
    public static String onTimeOfDone(long onTime, long done) {
        return ChartDataVO.percent(onTime, done);
    }

    /**
     * 完成占比 = 完成 ÷ 区间<b>全部</b>订单（含已取消）。
     *
     * <p>出口：{@code statistics.completedRate}。它回答的是「这一批单里有多少做成了」，
     * 而履约率回答的是「进入履约的单里有多少做成了」—— 两张报表因此不会给出同一个数，
     * 这是设计使然，不是缺陷。</p>
     */
    public static String doneOfAllOrders(long done, long totalOrders) {
        return ChartDataVO.percent(done, totalOrders);
    }

    /** 取消率 = 取消 ÷ 区间全部订单 */
    public static String cancelledOfAllOrders(long cancelled, long totalOrders) {
        return ChartDataVO.percent(cancelled, totalOrders);
    }

    /* ================================================================== */
    /* 用药域                                                              */
    /* ================================================================== */

    /**
     * 用药完成率 = 已服任务 ÷ 全部任务。
     *
     * <p>⚠️ 这里只数「按时已服」，<b>不含补记</b>：完成率衡量的是准时性。
     * 「实际吃了几次」要用 {@link #medicationTakenIncludingLate}。</p>
     */
    public static String medicationTaken(long taken, long totalTasks) {
        return ChartDataVO.percent(taken, totalTasks);
    }

    /**
     * 实际服药占比 = （已服 + 补记）÷ 全部任务。
     *
     * <p>给家属 / 老人看的「今天实际吃了几次」用这个：补记之后数字变小反而更困惑，
     * 而按准时性统计的完成率会变小 —— 两个问题要两个口径，混用哪一边都会说谎。</p>
     */
    public static String medicationTakenIncludingLate(long taken, long lateTaken, long totalTasks) {
        return ChartDataVO.percent(taken + lateTaken, totalTasks);
    }

    /**
     * 漏服率 = 曾漏服任务（<b>含补记</b>）÷ 全部任务。
     *
     * <p>补记算「曾经漏过」—— 这是 {@code MedicationBucketSql.PREDICATE_MISSED} 的口径，
     * 与 {@code operations.medication_missed_rate} 一致。不在这里再判一次
     * {@code status == 'MISSED'}：那正是六个分母分叉的起点。</p>
     */
    public static String medicationMissed(long missed, long totalTasks) {
        return ChartDataVO.percent(missed, totalTasks);
    }

    private Ratios() {
    }
}
