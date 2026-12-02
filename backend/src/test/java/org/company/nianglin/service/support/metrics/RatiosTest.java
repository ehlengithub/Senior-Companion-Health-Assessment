package org.company.nianglin.service.support.metrics;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 比率口径测试 —— 「完成率」类指标的分母必须可区分。
 *
 * <p>本类要钉死的与其说是算术，不如说是<b>同一批数字在不同分母下给出不同结果</b>：
 * 如果哪天有人把这些方法合并成一个 {@code rate(a, b)}，下面那几条
 * {@code assertNotEquals} 会立刻变红 —— 那正是六个分母重新塌成一个的信号。</p>
 */
@DisplayName("比率口径：方法名即分母")
class RatiosTest {

    /* ------------------------------------------------------------------ */
    /* 订单域：三个分母互不相同                                              */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("履约率分母 = 完成 + 取消（被拒的单从未进入履约，不进分母）")
    void fulfillmentShouldUseDonePlusCancelled() {
        // 80 完成 / 20 取消 / 另有 100 待接单：待接单不该影响履约率
        assertEquals("80.00%", Ratios.doneOfDonePlusCancelled(80, 20));
        // 全取消时是 0 而不是 NaN
        assertEquals("0.00%", Ratios.doneOfDonePlusCancelled(0, 20));
    }

    @Test
    @DisplayName("完成率（按时）分母 = 已完成，与履约率不是同一个指标")
    void onTimeRateShouldUseDoneAsDenominator() {
        // 80 完成里 60 按时
        assertEquals("75.00%", Ratios.onTimeOfDone(60, 80));
    }

    @Test
    @DisplayName("完成占比分母 = 区间全部订单（含取消），因此比履约率低")
    void completionShareShouldUseAllOrders() {
        // 同一批单：100 单里 80 完成、20 取消
        assertEquals("80.00%", Ratios.doneOfAllOrders(80, 100));
        // 履约率同批是 80/100 —— 数值巧合相同，但分母含义不同；
        // 一旦待接单也纳入「全部订单」，两者立刻分开
        assertEquals("80.00%", Ratios.doneOfDonePlusCancelled(80, 20));
        assertEquals("53.33%", Ratios.doneOfAllOrders(80, 150),
                "全部订单含待接单时，完成占比被摊薄 —— 履约率不会");
        assertEquals("80.00%", Ratios.doneOfDonePlusCancelled(80, 20),
                "履约率不看待接单");
        assertNotEquals(Ratios.doneOfAllOrders(80, 150), Ratios.doneOfDonePlusCancelled(80, 20),
                "两个口径在待接单存在时必须给出不同的数");
    }

    @Test
    @DisplayName("取消率分母 = 区间全部订单")
    void cancelledShareShouldUseAllOrders() {
        assertEquals("13.33%", Ratios.cancelledOfAllOrders(20, 150));
    }

    /* ------------------------------------------------------------------ */
    /* 用药域：准时性与「实际吃了几次」是两个问题                            */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("用药完成率只看按时已服，补记不计入")
    void medicationCompletionShouldExcludeLateTaken() {
        // 10 个任务：6 按时、2 补记、1 漏服、1 待服
        assertEquals("60.00%", Ratios.medicationTaken(6, 10));
    }

    @Test
    @DisplayName("实际服药占比把补记加回来（给家属看的「今天吃了几次」）")
    void medicationActualIntakeShouldIncludeLateTaken() {
        assertEquals("80.00%", Ratios.medicationTakenIncludingLate(6, 2, 10));
        assertNotEquals(Ratios.medicationTaken(6, 10), Ratios.medicationTakenIncludingLate(6, 2, 10),
                "补记之后「准时率」会降、「实际吃了几次」会升 —— 混用哪一边都会说谎");
    }

    @Test
    @DisplayName("漏服率含补记（与 MedicationBucketSql.PREDICATE_MISSED 同口径）")
    void missedRateShouldIncludeLateTaken() {
        // 1 漏服 + 2 补记 = 曾漏过 3 次
        assertEquals("30.00%", Ratios.medicationMissed(1 + 2, 10));
    }

    /* ------------------------------------------------------------------ */
    /* 渲染规则统一                                                          */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("分母为 0 一律回 0.00%，不返回 NaN / null（空区间是正常状态）")
    void zeroDenominatorShouldRenderZero() {
        assertEquals("0.00%", Ratios.doneOfDonePlusCancelled(0, 0));
        assertEquals("0.00%", Ratios.onTimeOfDone(0, 0));
        assertEquals("0.00%", Ratios.doneOfAllOrders(0, 0));
        assertEquals("0.00%", Ratios.cancelledOfAllOrders(0, 0));
        assertEquals("0.00%", Ratios.medicationTaken(0, 0));
        assertEquals("0.00%", Ratios.medicationTakenIncludingLate(0, 0, 0));
        assertEquals("0.00%", Ratios.medicationMissed(0, 0));
    }

    @Test
    @DisplayName("两位小数、HALF_UP、带百分号 —— 与 ChartDataVO.percent 逐字同源")
    void renderingShouldMatchChartDataVo() {
        assertEquals(org.company.nianglin.vo.ChartDataVO.percent(2, 3), Ratios.doneOfAllOrders(2, 3));
        assertEquals("66.67%", Ratios.doneOfAllOrders(2, 3));
        assertEquals("100.00%", Ratios.doneOfAllOrders(3, 3));
    }
}
