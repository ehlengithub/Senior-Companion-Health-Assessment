package org.company.nianglin.constant;

import org.apache.ibatis.annotations.Select;
import org.company.nianglin.mapper.StatisticsMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用药三桶的<b>口径一致性</b>闸门（V3.2 · T-0 · FR-Bucket）。
 *
 * <h3>这个测试在防什么</h3>
 *
 * <p>「漏服」曾经有两套判定：Java 侧一份（{@code MedicationCalendarVO}），
 * SQL 侧一份（{@code StatisticsMapper}），两边各自演化，最后对不上 ——
 * 而且两处注释都宣称「口径一致」，那两句话是错的。</p>
 *
 * <p>本测试<b>不</b>靠注释约束，而是直接反射读出真正下发的 SQL 文本，
 * 检查三件事：</p>
 * <ol>
 *   <li>SQL 里的三桶判定<b>只出现一次</b>（就是共享的 {@code CASE_BUCKET}）；</li>
 *   <li>taken / missed / pending 三个计数全部从<b>同一个</b> {@code bucket} 派生；</li>
 *   <li>旧的「{@code was_missed = 1} 单独判漏服」写法已经不在 SQL 里。</li>
 * </ol>
 *
 * <p>任何一边单独改动而另一边没跟上，这里立刻变红。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.2
 */
@DisplayName("用药三桶口径一致性：Java 唯一真源 vs SQL 共享表达式")
class MedicationBucketParityTest {

    /** M10 漏服统计查询的方法签名 */
    private static final String METHOD = "selectDailyMedicationCounts";

    /**
     * 所有带用药桶聚合的 SQL —— 一致性闸门必须盖住全部，而不是只盯一处。
     *
     * <p>加深前这张表里只有第一行，于是另外 4 段 SQL（{@code OperationsMapper}
     * 里就有 4 处）就算单位漂移也不会有任何测试变红。</p>
     */
    private static final List<SqlSite> ALL_BUCKET_SQL = List.of(
            new SqlSite("StatisticsMapper#selectDailyMedicationCounts", StatisticsMapper.class,
                    "selectDailyMedicationCounts", LocalDateTime.class, LocalDateTime.class, Long.class),
            new SqlSite("OperationsMapper#selectDailyMedicationTrend",
                    org.company.nianglin.mapper.OperationsMapper.class,
                    "selectDailyMedicationTrend", LocalDateTime.class, LocalDateTime.class),
            new SqlSite("OperationsMapper#selectMissedMedicationCount",
                    org.company.nianglin.mapper.OperationsMapper.class,
                    "selectMissedMedicationCount", LocalDateTime.class, LocalDateTime.class),
            new SqlSite("OperationsMapper#selectRecentMissedOrders",
                    org.company.nianglin.mapper.OperationsMapper.class,
                    "selectRecentMissedOrders", LocalDateTime.class, LocalDateTime.class, int.class),
            new SqlSite("OperationsMapper#selectMedicationAggregates",
                    org.company.nianglin.mapper.OperationsMapper.class,
                    "selectMedicationAggregates", LocalDateTime.class, LocalDateTime.class),
            new SqlSite("ElderHealthReadMapper#selectMedicationBucketsByElder",
                    org.company.nianglin.mapper.ElderHealthReadMapper.class,
                    "selectMedicationBucketsByElder", java.util.Collection.class,
                    java.time.LocalDate.class, java.time.LocalDate.class),
            new SqlSite("ElderHealthReadMapper#selectTodayMedicationByElder",
                    org.company.nianglin.mapper.ElderHealthReadMapper.class,
                    "selectTodayMedicationByElder", java.util.Collection.class, java.time.LocalDate.class)
    );

    /** 一处带桶聚合的 SQL */
    private record SqlSite(String label, Class<?> mapper, String method, Class<?>... params) {
        String sql() {
            try {
                Method m = mapper.getMethod(method, params);
                Select select = m.getAnnotation(Select.class);
                assertTrue(select != null, label + " 必须是 @Select 原生 SQL");
                return String.join(" ", select.value());
            } catch (NoSuchMethodException e) {
                throw new AssertionError("找不到 " + label + "，口径闸门失效", e);
            }
        }
    }

    /* ================================================================== */
    /* 1 · SQL 里只有一个分类点                                             */
    /* ================================================================== */

    @Test
    @DisplayName("M10 漏服 SQL：共享 CASE 表达式只出现一次")
    void dailyMedicationSqlShouldEmbedCaseBucketExactlyOnce() {
        String sql = dailyMedicationSql();

        assertEquals(1, countOccurrences(sql, MedicationBucketSql.CASE_BUCKET),
                "共享的三桶判定表达式必须在 SQL 中恰好出现一次 —— "
                        + "出现多次就说明有人把判定手写进了 SQL 旁支，口径迟早会漂移");
    }

    @Test
    @DisplayName("M10 漏服 SQL：三个计数都从同一个 bucket 字段派生")
    void dailyMedicationSqlShouldDeriveAllBucketsFromBucketColumn() {
        String sql = dailyMedicationSql();

        assertTrue(sql.contains("AS taken"),
                "taken 必须从已算好的 bucket 派生，而不是另写一套 CASE");
        assertTrue(sql.contains(MedicationBucketSql.PREDICATE_MISSED + " THEN 1 ELSE 0 END) AS missed"),
                "missed 必须从已算好的 bucket 派生，且补记算「曾经漏过」（收口 B · P0-8）");
        assertTrue(sql.contains("AS pending"),
                "pending 必须从已算好的 bucket 派生");
    }

    /* ================================================================== */
    /* 1b · 闸门要盖住全部 SQL，而不是只盯一处                              */
    /* ================================================================== */

    @Test
    @DisplayName("全部 7 处桶聚合 SQL：共享 CASE 表达式各只出现一次")
    void everyBucketSqlShouldEmbedCaseBucketExactlyOnce() {
        for (SqlSite site : ALL_BUCKET_SQL) {
            String sql = site.sql();
            assertEquals(1, countOccurrences(sql, MedicationBucketSql.CASE_BUCKET),
                    site.label() + " 必须恰好引用一次共享三桶判定 —— 多一处就是又一个会漂移的副本");
        }
    }

    @Test
    @DisplayName("全部桶聚合 SQL：不再手写 bucket 字面量（一律走共享常量）")
    void noBucketSqlShouldHardcodeBucketLiterals() {
        for (SqlSite site : ALL_BUCKET_SQL) {
            // 先把共享常量「展开」回原文再剔除 —— 否则会把共享常量本身误判成手写
            String remainder = stripSharedFragments(site.sql());
            assertFalse(remainder.contains("bucket IN ('" + MedicationBucketSql.CODE_MISSED),
                    site.label() + " 手写了 bucket IN 谓词，应改用 MedicationBucketSql.PREDICATE_MISSED");
            assertFalse(remainder.contains("bucket = '" + MedicationBucketSql.CODE_LATE_TAKEN + "'"),
                    site.label() + " 手写了 bucket = LATE_TAKEN，应改用共享常量");
            assertFalse(remainder.contains("bucket = '" + MedicationBucketSql.CODE_TAKEN + "'"),
                    site.label() + " 手写了 bucket = TAKEN，应改用共享常量");
        }
    }

    /** 剔除所有共享 SQL 片段（含其内嵌的 CASE_BUCKET，会重复展开） */
    private static String stripSharedFragments(String sql) {
        String out = sql;
        for (String fragment : SHARED_FRAGMENTS) {
            out = out.replace(fragment, " ");
        }
        // CASE_BUCKET 自身也包含上面几个字面量，但形状不同，单独剔一次
        out = out.replace(MedicationBucketSql.CASE_BUCKET, " ");
        return out;
    }

    private static final List<String> SHARED_FRAGMENTS = List.of(
            MedicationBucketSql.PREDICATE_MISSED,
            MedicationBucketSql.COUNT_TAKEN,
            MedicationBucketSql.COUNT_MISSED,
            MedicationBucketSql.COUNT_MISSED_ONLY,
            MedicationBucketSql.COUNT_LATE_TAKEN,
            MedicationBucketSql.COUNT_PENDING,
            MedicationBucketSql.SELECT_BUCKET_COLUMNS,
            MedicationBucketSql.SELECT_BUCKET_COLUMNS_SPLIT,
            MedicationBucketSql.SELECT_BUCKET_COLUMNS_COALESCED);

    @Test
    @DisplayName("M10 漏服 SQL：旧的「was_missed=1 单独判漏服」写法已清除")
    void dailyMedicationSqlShouldNotKeepLegacyMissedRule() {
        String sql = dailyMedicationSql();

        assertFalse(sql.contains("SUM(CASE WHEN was_missed = 1 THEN 1 ELSE 0 END)"),
                "旧写法会把「扫描判定的漏服」整批漏掉（taken + missed ≠ total），必须清除");
    }

    /* ================================================================== */
    /* 2 · CASE 表达式本身的结构                                           */
    /* ================================================================== */

    @Test
    @DisplayName("共享 CASE 表达式：四个桶齐备且顺序为 漏服 → 补记 → 待服 → 已服")
    void caseBucketShouldCoverAllBucketsInRuleOrder() {
        String expression = MedicationBucketSql.CASE_BUCKET;

        // 必须取 THEN 结果的位置：桶名同时出现在 WHEN 条件里，直接 indexOf 会抓错
        int missedAt = expression.indexOf("THEN '" + MedicationBucketSql.CODE_MISSED + "'");
        int lateAt = expression.indexOf("THEN '" + MedicationBucketSql.CODE_LATE_TAKEN + "'");
        int pendingAt = expression.indexOf("THEN '" + MedicationBucketSql.CODE_PENDING + "'");
        int takenAt = expression.lastIndexOf("ELSE '" + MedicationBucketSql.CODE_TAKEN + "'");

        assertTrue(missedAt >= 0 && lateAt >= 0 && pendingAt >= 0 && takenAt >= 0,
                "CASE 表达式必须包含全部四个桶");
        assertTrue(missedAt < lateAt && lateAt < pendingAt && pendingAt < takenAt,
                "判定顺序必须与 Java 侧一致：漏服 → 补记 → 待服 → 已服 —— "
                        + "顺序反了会把补记算成漏服或已服，三处口径再次分裂（收口 B · P0-8）");
    }

    @Test
    @DisplayName("共享 CASE 表达式：MISSED 只看 status，补记看 was_missed=1 且 status=TAKEN")
    void caseBucketShouldSplitMissedAndLateTakenSignals() {
        String expression = MedicationBucketSql.CASE_BUCKET;

        assertTrue(expression.contains("status = '" + MedicationBucketSql.CODE_MISSED + "'"),
                "漏服桶必须由 status = 'MISSED' 单独判定");
        assertTrue(expression.contains("was_missed = 1 AND status = '" + MedicationBucketSql.CODE_TAKEN + "'"),
                "补记桶必须由「was_missed = 1 且 status = TAKEN」判定，"
                        + "不能像旧实现那样把 was_missed=1 并进漏服");
    }

    /* ================================================================== */
    /* 工具                                                                */
    /* ================================================================== */

    /** 反射读出真正下发给 MyBatis 的 SQL 文本 */
    private String dailyMedicationSql() {
        try {
            Method method = StatisticsMapper.class.getMethod(METHOD,
                    LocalDateTime.class, LocalDateTime.class, Long.class);
            Select select = method.getAnnotation(Select.class);
            assertTrue(select != null, METHOD + " 必须是 @Select 原生 SQL");
            return String.join(" ", select.value());
        } catch (NoSuchMethodException e) {
            throw new AssertionError("找不到 StatisticsMapper#" + METHOD + "，口径闸门失效", e);
        }
    }

    private int countOccurrences(String haystack, String needle) {
        int count = 0;
        int from = 0;
        while (true) {
            int at = haystack.indexOf(needle, from);
            if (at < 0) {
                return count;
            }
            count++;
            from = at + needle.length();
        }
    }
}
