package org.company.nianglin.constant;

/**
 * 用药三桶的 SQL 判定表达式 —— 与 {@link MedicationBucket} 配套的<b>唯一真源</b>（V3.2 · T-0）。
 *
 * <h3>为什么要把 SQL 文本也抽成常量</h3>
 *
 * <p>如果每处聚合 SQL 各写各的 {@code CASE WHEN}，判定规则就会随 SQL 的数量增长而漂移 ——
 * 这正是 M10 与 M6 曾经各写一套、最后对不上的原因。</p>
 *
 * <p>现在<b>整条 SQL 里只出现一次</b>判定：先在内层子查询算出 {@code bucket}，
 * 外层再用 {@code bucket} 派生 taken / missed / pending 三个计数。
 * 于是 SQL 侧也只有<b>一个</b>分类点，taken / missed / pending 不可能彼此打架。</p>
 *
 * <h3>为什么是编译期常量</h3>
 *
 * <p>MyBatis 的 {@code @Select} 注解值必须是编译期常量表达式，
 * 而 {@code Enum.name()} 不是常量 —— 所以这里的字面量必须写成
 * {@code static final String}，由 {@link MedicationBucket} 引用同一份。
 * {@code MedicationBucketParityTest} 断言「枚举名 == 这里的字面量」，
 * 一旦有人改了枚举名而忘了改这里，测试立刻变红。</p>
 *
 * <h3>引用方式</h3>
 *
 * <pre>{@code
 * @Select("SELECT d, COUNT(*) AS total, "
 *       + "SUM(CASE WHEN bucket = 'TAKEN' THEN 1 ELSE 0 END) AS taken, ... "
 *       + "FROM (SELECT ..., " + MedicationBucketSql.CASE_BUCKET + " AS bucket FROM medication_task ...) t "
 *       + "GROUP BY d")
 * }</pre>
 *
 * @author 银龄伴诊团队
 * @since V3.2
 */
public final class MedicationBucketSql {

    /** 已服桶的字面量（与 {@code medication_task.status} 的取值一致） */
    public static final String CODE_TAKEN = "TAKEN";

    /** 漏服桶的字面量 */
    public static final String CODE_MISSED = "MISSED";

    /** 待服桶的字面量 */
    public static final String CODE_PENDING = "PENDING";

    /** 补记桶的字面量（收口 B · P0-8：曾判漏服、之后又被确认） */
    public static final String CODE_LATE_TAKEN = "LATE_TAKEN";

    /**
     * 三桶判定的 SQL 表达式。
     *
     * <p>引用的列名固定为 {@code was_missed} 与 {@code status}，
     * 因此只能用在 {@code medication_task} 的查询里（或别名等价的子查询）。</p>
     *
     * <p>判定顺序与 {@link MedicationBucket#of(String, Boolean)} 一致（收口 B · P0-8）：
     * 先判 {@code status = MISSED}，再判「{@code was_missed = 1} 且 {@code status = TAKEN}」
     * 为补记，其次待服，其余已服。顺序反了会把补记算成漏服或已服。</p>
     */
    public static final String CASE_BUCKET =
            "CASE WHEN status = '" + CODE_MISSED + "' THEN '" + CODE_MISSED + "' "
                    + "WHEN was_missed = 1 AND status = '" + CODE_TAKEN + "' THEN '" + CODE_LATE_TAKEN + "' "
                    + "WHEN status = '" + CODE_PENDING + "' THEN '" + CODE_PENDING + "' "
                    + "ELSE '" + CODE_TAKEN + "' END";

    /* ------------------------------------------------------------------ */
    /* 派生计数：外层一律从已算好的 bucket 取值                             */
    /* ------------------------------------------------------------------ */

    /**
     * 「补记也算漏过」这个契约的唯一写法。
     *
     * <p>它曾经在 5 段聚合 SQL 里被手写 5 遍（{@code OperationsMapper} 4 处 +
     * {@code StatisticsMapper} 1 处），而一致性门只盯着其中 1 处 ——
     * 剩下 4 处怎么漂都不会有人发现。现在只有这一份。</p>
     *
     * <p>用<b>谓词</b>形式而不是 {@code SUM(CASE ...)} 形式，是因为外层有时要计数、
     * 有时要 {@code WHERE} 过滤，两种情况只能共用一个「什么算漏服」的表达式。</p>
     */
    public static final String PREDICATE_MISSED = "bucket IN ('" + CODE_MISSED + "', '" + CODE_LATE_TAKEN + "')";
    /** 已服计数列（外层从 {@code bucket} 派生） */
    public static final String COUNT_TAKEN =
            "SUM(CASE WHEN bucket = '" + CODE_TAKEN + "' THEN 1 ELSE 0 END)";

    /** 漏服计数列：含补记（{@link #PREDICATE_MISSED}） */
    public static final String COUNT_MISSED =
            "SUM(CASE WHEN " + PREDICATE_MISSED + " THEN 1 ELSE 0 END)";

    /** 漏服计数列（补记为 0）：只计真正没补记的漏服 */
    public static final String COUNT_MISSED_ONLY =
            "SUM(CASE WHEN bucket = '" + CODE_MISSED + "' THEN 1 ELSE 0 END)";

    /** 补记计数列：单独暴露补记桶时用（老人口径要区分「补了」与「一直没服」） */
    public static final String COUNT_LATE_TAKEN =
            "SUM(CASE WHEN bucket = '" + CODE_LATE_TAKEN + "' THEN 1 ELSE 0 END)";

    /** 待服计数列 */
    public static final String COUNT_PENDING =
            "SUM(CASE WHEN bucket = '" + CODE_PENDING + "' THEN 1 ELSE 0 END)";

    /* ------------------------------------------------------------------ */
    /* 现成的 SELECT 列组                                                   */
    /* ------------------------------------------------------------------ */

    /**
     * 三桶标准列组：{@code taken / missed / pending}（补记计入 missed）。
     *
     * <p>整行作为<b>一个</b>常量提供，是为了让各处 SQL 能在行首插一次而不是
     * 在三个列表项中间插三次（Java 文本块的开引号后面必须换行，
     * 插在行中会变成语法错误）。</p>
     */
    public static final String SELECT_BUCKET_COLUMNS =
            COUNT_TAKEN + " AS taken, "
                    + COUNT_MISSED + " AS missed, "
                    + COUNT_PENDING + " AS pending\n";

    /**
     * 老人口径的列组：{@code lateTaken} 单独一列。
     *
     * <p>老人健康视图要让家属分清「补了」与「一直没服」，所以这里不能把补记
     * 并进 {@code missed}；而运营端的漏服率要的就是「曾经漏过」的总量。
     * 两种口径都存在，但都从同一个 {@code bucket} 派生，所以不会互相矛盾。</p>
     */
    public static final String SELECT_BUCKET_COLUMNS_SPLIT =
            COUNT_TAKEN + " AS taken, "
                    + COUNT_LATE_TAKEN + " AS lateTaken, "
                    + COUNT_MISSED_ONLY + " AS missed, "
                    + COUNT_PENDING + " AS pending\n";

    /** 三桶列组的 {@code COALESCE} 变体（聚合到大盘，空区间要回 0 而不是 null） */
    public static final String SELECT_BUCKET_COLUMNS_COALESCED =
            "COALESCE(" + COUNT_TAKEN + ", 0) AS taken, "
                    + "COALESCE(" + COUNT_MISSED + ", 0) AS missed, "
                    + "COALESCE(" + COUNT_PENDING + ", 0) AS pending\n";

    private MedicationBucketSql() {
        throw new UnsupportedOperationException("常量类不允许实例化");
    }
}
