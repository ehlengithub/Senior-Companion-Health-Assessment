package org.company.nianglin.vo;

import org.company.nianglin.service.support.metrics.Ratios;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;
import org.company.nianglin.constant.MedicationBucket;
import org.company.nianglin.util.MaskUtil;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服药日历（对外唯一出口）。
 *
 * <p>对应 {@code docs/api/05-medication.md} §7。响应结构是
 * 「区间元信息 + 汇总 + 按天分组」，而不是一个扁平的任务数组 ——
 * 日历 UI 需要知道「哪几天一条任务都没有」，
 * 平坦数组里缺的那天会被默认渲染成「无数据」还是「无任务」，
 * 前端必须再自己补一次日期轴。分组在服务端做一次，前端只负责渲染。</p>
 *
 * <h3>汇总口径必须与逐条记录对得上</h3>
 *
 * <p>{@code totalCount} 一定等于所有 {@code days[].tasks} 的长度之和，
 * 且 {@code takenCount + lateTakenCount + missedCount + pendingCount == totalCount} ——
 * 四个桶必须构成一个<b>划分</b>，每条任务恰好落进一个桶（收口 B · P0-8）。</p>
 *
 * <p>划分规则由 {@link MedicationBucket#of(String, Boolean)} 定义，
 * 本类只负责计数，不自带判定分支。SQL 侧复用
 * {@code MedicationBucketSql.CASE_BUCKET}，两侧由
 * {@code MedicationBucketParityTest} 锁死。</p>
 *
 * <p>规则（顺序不能调）：</p>
 * <ol>
 *   <li>{@code status = MISSED} → <b>漏服</b>（一直没补记）</li>
 *   <li>{@code was_missed = 1} 且 {@code status = TAKEN} → <b>补记</b>（收口 B · P0-8）
 *       —— 补记后 {@code status} 已变成 {@code TAKEN}，只有 {@code was_missed} 留着痕迹；
 *       它计入漏服率，但不再被叫作「已服」。</li>
 *   <li>{@code status = PENDING} → <b>待服</b></li>
 *   <li>其余（{@code TAKEN} 且从未漏过）→ <b>已服</b></li>
 * </ol>
 *
 * <p>⚠️ 这里以前写的是「{@code missedCount} 只取 {@code was_missed = 1}」，
 * 想表达「补记过的也算漏服」。方向对但做法错了 ——
 * 漏服扫描只把 {@code status} 置成 {@code MISSED}，从不写 {@code was_missed}，
 * 于是真实漏服（占绝大多数）一条都不进统计，反而只有补记的那几条被算成漏服，
 * 统计口径与事实正好相反；更直接的症状是
 * {@code taken + missed + pending < total}，数字自己就对不上账。
 * 现在两个条件取并集，划分重新闭合（V3.2 起该规则收进 {@link MedicationBucket}）。</p>
 *
 * @author 银龄伴诊团队
 * @since M6
 */
@Data
@Accessors(chain = true)
@Schema(description = "服药日历")
public class MedicationCalendarVO {

    @Schema(description = "老人档案 ID", example = "301")
    private Long elderId;

    @Schema(description = "老人姓名（脱敏）", example = "张*三")
    private String elderName;

    @Schema(description = "区间开始日期", example = "2026-09-14")
    private LocalDate startDate;

    @Schema(description = "区间结束日期", example = "2026-09-20")
    private LocalDate endDate;

    @Schema(description = "汇总")
    private Summary summary;

    @Schema(description = "按天分组，只包含区间内实际有任务的日期，按日期升序")
    private List<Day> days = new ArrayList<>();

    /** 区间汇总 */
    @Data
    @Accessors(chain = true)
    @Schema(description = "服药日历汇总")
    public static class Summary {

        @Schema(description = "区间内任务总数", example = "7")
        private Integer totalCount;

        @Schema(description = "按时已服数量（不含补记）", example = "5")
        private Integer takenCount;

        @Schema(description = "补记数量（收口 B · P0-8；计入漏服率、不计入按时完成率）", example = "1")
        private Integer lateTakenCount;

        @Schema(description = "漏服数量（不含补记）", example = "1")
        private Integer missedCount;

        @Schema(description = "待服数量", example = "1")
        private Integer pendingCount;

        @Schema(description = "漏服率，两位小数百分比；总数为 0 时返回 0.00%", example = "14.29%")
        private String missedRate;
    }

    /** 某一天的任务集合 */
    @Data
    @Accessors(chain = true)
    @Schema(description = "服药日历中的一天")
    public static class Day {

        @Schema(description = "日期", example = "2026-09-15")
        private LocalDate date;

        @Schema(description = "当天的服药任务，按计划时间升序")
        private List<MedicationTaskVO> tasks = new ArrayList<>();
    }

    /**
     * 按 {@code planDate} 分组并计算汇总。
     *
     * @param tasks 区间内的任务（已按 planTime 升序），允许为空
     */
    public static MedicationCalendarVO of(Long elderId, String elderName,
                                          LocalDate startDate, LocalDate endDate,
                                          List<MedicationTaskVO> tasks) {
        List<MedicationTaskVO> list = tasks == null ? List.of() : tasks;

        Map<LocalDate, Day> grouped = new LinkedHashMap<>();
        int total = 0;
        int taken = 0;
        int lateTaken = 0;
        int missed = 0;
        int pending = 0;
        for (MedicationTaskVO task : list) {
            total++;
            // 三桶判定交给 MedicationBucket（唯一真源），这里不再自带判定分支 ——
            // 曾经两边各写一套，导致 M10 的统计与本页口径对不上（V3.2 修正）。
            switch (MedicationBucket.of(task.getStatus(), task.getWasMissed())) {
                case MISSED -> missed++;
                case LATE_TAKEN -> lateTaken++;
                case PENDING -> pending++;
                case TAKEN -> taken++;
            }
            if (task.getPlanTime() != null) {
                LocalDate date = task.getPlanTime().toLocalDate();
                // 不能写成 Day::new —— Lombok 生成的是无参构造器，日期要显式回填
                grouped.computeIfAbsent(date, d -> new Day().setDate(d))
                        .getTasks().add(task);
            }
        }

        List<Day> days = new ArrayList<>(grouped.values());
        days.sort(Comparator.comparing(Day::getDate));

        Summary summary = new Summary()
                .setTotalCount(total)
                .setTakenCount(taken)
                .setLateTakenCount(lateTaken)
                .setMissedCount(missed)
                .setPendingCount(pending)
                // 补记算「曾经漏过」——与 MedicationBucketSql.PREDICATE_MISSED 同一口径，
                // 渲染也不再自算 BigDecimal（原先本处 % 算法与 ChartDataVO.percent 并列存在）
                .setMissedRate(Ratios.medicationMissed(missed + lateTaken, total));

        return new MedicationCalendarVO()
                .setElderId(elderId)
                .setElderName(MaskUtil.name(elderName))
                .setStartDate(startDate)
                .setEndDate(endDate)
                .setSummary(summary)
                .setDays(days);
    }

    /**
     * 漏服率 = 漏服数 / 总数，保留两位小数百分比。
     *
     * <p>总数为 0 时返回 {@code "0.00%"} 而不是 {@code "NaN%"} 或 {@code null}：
     * 新加的计划在区间内可能一条任务都没有，这是正常状态而非异常，
     * 接口不该让前端为它写特例。</p>
     */
    private static String rate(int missed, int total) {
        return Ratios.medicationMissed(missed, total);
    }
}
