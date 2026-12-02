# 0014 · 用药三桶口径的唯一真源

| | |
|---|---|
| 状态 | 已接受 (Accepted) |
| 日期 | 2026-10-20 |
| 决策者 | 项目负责人 |
| 关联模块 | M6 用药管理 / M10 数据统计 / V3.2 老人健康协同中心 |
| 关联文档 | `docs/api/05-medication.md` · `docs/api/12-elder-health.md` · `docs/spec/metric-dictionary.md` |
| 相关 ADR | 0003（M10 统计缓存）· 0009（费用明细模型）· 0010（订单状态流转收口） |

---

## 背景

V3.2 设计时发现：仓库里「漏服」这件事有**两套判定**，而且**两处注释都宣称「与服药日历口径一致」——那两句话是错的**。

| 位置 | 漏服判定 | 三桶是否闭合 |
|---|---|---|
| M6 `MedicationCalendarVO.of` | `was_missed = 1` **或** `status = 'MISSED'` | ✅ `taken + missed + pending == total` |
| M10 `StatisticsMapper.selectDailyMedicationCounts` | 只有 `was_missed = 1` | ❌ |

### 为什么会漂移

漏服扫描任务（`MedicationServiceImpl#scanMissedTasks`）**只写 `status = 'MISSED'`，从不写 `was_missed`**。
`was_missed = 1` 只在「漏服之后补记」的路径上被写（补记后 `status` 已变成 `TAKEN`，只有 `was_missed` 还留着痕迹）。

于是 M10 那套判定：

- 真实漏服（`status='MISSED'` 且 `was_missed=0`）——**占绝大多数**——一条都不进统计；
- 补记过的任务（`status='TAKEN'` 且 `was_missed=1`）——**taken 与 missed 双重计入**。

### 实测（2026-10-20，本机种子库）

```
status   was_missed   条数
MISSED   0             179      ← 既不 taken 也不 missed
MISSED   1              55
TAKEN    0             342
```

M10 旧口径下：`taken = 342`、`missed = 55`、`total = 576` → **342 + 55 = 397 ≠ 576**。
179 条真实漏服**整批消失**。

而 M6 服药日历因为判定正确，一直是对的 —— 同一个指标，两个页面给出不同的数。

### 为什么「注释写着一致」不管用

`StatisticsMapper` 的 javadoc 与 `StatisticsController` 的 `@Operation` 都说「与服药日历口径一致」。
**注释不会在改动时报警**。它是给人读的，而读它的人（未来的我）会默认它成立。

---

## 决策

### 1. 判定规则只写一份

新增 `constant/MedicationBucket`（枚举）与 `constant/MedicationBucketSql`（SQL 表达式常量）：

```
bucket = MISSED   当 was_missed = 1 或 status = 'MISSED'
bucket = PENDING  否则当 status = 'PENDING'
bucket = TAKEN    其余
```

- **Java 侧**：`MedicationBucket.of(status, wasMissed)`
- **SQL 侧**：`MedicationBucketSql.CASE_BUCKET`（编译期常量，可直接注入 `@Select` 注解）

### 2. 一条 SQL 里只出现一次判定

`selectDailyMedicationCounts` 改成「内层子查询算 `bucket`，外层从同一个 `bucket` 派生三个计数」：

```sql
SELECT d, COUNT(*) AS total,
       SUM(CASE WHEN bucket = 'TAKEN' THEN 1 ELSE 0 END) AS taken,
       SUM(CASE WHEN bucket = 'MISSED' THEN 1 ELSE 0 END) AS missed,
       SUM(CASE WHEN bucket = 'PENDING' THEN 1 ELSE 0 END) AS pending
FROM (
  SELECT DATE_FORMAT(plan_time, '%Y-%m-%d') AS d, <CASE_BUCKET> AS bucket
  FROM medication_task WHERE ...
) t GROUP BY d
```

判定文本全 SQL **只出现一次**，三个桶不可能彼此打架。

### 3. 用测试锁住，而不是用注释

| 测试 | 层 | 锁住什么 |
|---|---|---|
| `MedicationBucketTest` | 纯函数 | 每一种状态组合的落桶；脏值兜底 |
| `MedicationBucketParityTest` | 结构 | 反射读出**真正下发的 SQL 文本**：共享表达式恰好出现一次；三个计数都从 `bucket` 派生；旧写法已清除 |
| `StatisticsMapperMedicationFixTest` | 真库 | SQL 聚合 == Java 逐条分桶；`三桶之和 == 总数` |

> ⚠️ 2026-12-02 复查发现：本 ADR 声称的「SQL 侧也只有一处」当时**只对了一半**。
> 详见文末「SQL 侧落地缺口」。

### 4. 口径变更的规矩

改口径 = 改公式 + 升 `caliberVersion` + 在指标字典的变更记录留一行，**不改写历史数据**。

---

## 被否决的方案

| 方案 | 否决理由 |
|---|---|
| **只改注释，不动代码** | 注释不报警。M10 的统计仍然是错的，只是错得「有据可查」 |
| **以 M10 为准，改服药日历** | M10 那套本身有漏计（179 条）；而服药日历是 M6 已交付的功能，改它影响面更大。**等于把 bug 固化成标准** |
| **V3.2 另建第三套口径** | 矛盾从两处变成三处，直接违反 roadmap 决策 6.2「禁止同一指标在不同角色端出现不同口径」 |
| **在业务代码里手写判定分支** | 就是现在 M6 VO 的做法 —— 分支散在每一处，每多一处就多一次漂移的机会 |

---

## 影响

| 项 | 影响 |
|---|---|
| M6 服药日历 | **行为不变**（它本来就是对的），只是判定改为调用 `MedicationBucket` |
| M10 漏服统计 | **数值变化**：漏服数上升、已服数下降，总数不变。这是修正，不是回归 |
| V3.2 健康中心 | 用药三桶直接复用，天然与 M6 / M10 一致 |
| 数据库 | **零迁移** —— 判定逻辑在代码与 SQL 文本里，不在表结构里 |

---

## 验证

**反向验证**（roadmap §5.4，防假绿）：

| 改坏什么 | 期望 |
|---|---|
| 删掉 `MedicationBucket.of` 的 MISSED 分支 | `MedicationBucketTest` 5 条 + `StatisticsMapperMedicationFixTest` 1 条变红，报 `expected: <576> but was: <342>` |
| 把 SQL 的 `CASE_BUCKET` 换回旧写法 | `MedicationBucketParityTest` 变红（共享表达式不再出现 / 旧写法检出） |

实测：删分支后真库 parity 测试报 **`expected: <576> but was: <342>`** —— 正是那 234 条（179 + 55）漏服行。闸门是真的。

---

## 2026-12-02 · SQL 侧落地缺口

### 背景：ADR 说「只写一份」，代码里写了五份

上文的「一条 SQL 里只出现一次判定」描述的是**单条 SQL 内部**的结构：
内层算 `bucket`，外层从同一个 `bucket` 派生三个计数。这一点是成立的。

但 ADR 没回答另一个问题：**这种「内层子查询 + 外层派生」的写法要重复多少次？**
复查答案是 **5 段**：

| 位置 | 用途 |
|---|---|
| `StatisticsMapper#selectDailyMedicationCounts` | M10 漏服日趋势 |
| `OperationsMapper#selectDailyMedicationTrend` | 运营驾驶舱用药趋势 |
| `OperationsMapper#selectMissedMedicationCount` | 异常中心漏服数 |
| `OperationsMapper#selectRecentMissedOrders` | 漏服处理入口定位 |
| `OperationsMapper#selectMedicationAggregates` | 用药任务数 / 漏服率聚合 |
| `ElderHealthReadMapper#selectMedicationBucketsByElder` × 2 | 老人健康区间 / 今日 |

每段都手写了外层派生：

```sql
SUM(CASE WHEN bucket = 'TAKEN' THEN 1 ELSE 0 END) AS taken,
SUM(CASE WHEN bucket IN ('MISSED', 'LATE_TAKEN') THEN 1 ELSE 0 END) AS missed,   ← 手写 5 遍
SUM(CASE WHEN bucket = 'PENDING' THEN 1 ELSE 0 END) AS pending
```

`bucket IN ('MISSED','LATE_TAKEN')` —— 「补记也算漏过」这个唯一契约 —— 在 5 处被**重新键入**了 5 遍。

### 为什么当时没被发现

`MedicationBucketParityTest` 只反射读了 `StatisticsMapper#selectDailyMedicationCounts` **一个方法**。
另外 4 段怎么漂都不会让测试变红。

这是与 ADR-0010 同一类错误：**验证标准只盖住了样例，没盖住面**。
一条断言「共享表达式恰好出现一次」写在**一个方法**上时，它保证的只是那个方法。

### 决策：把派生片段也变成共享常量

`MedicationBucketSql` 新增：

| 常量 | 内容 |
|---|---|
| `PREDICATE_MISSED` | `bucket IN ('MISSED','LATE_TAKEN')` —— 谓词形式，供 `WHERE` 与 `CASE WHEN` 共用 |
| `COUNT_TAKEN` / `COUNT_MISSED` / `COUNT_MISSED_ONLY` / `COUNT_LATE_TAKEN` / `COUNT_PENDING` | 五个单桶计数列 |
| `SELECT_BUCKET_COLUMNS` | 三桶列组（补记计入 missed），运营口径 |
| `SELECT_BUCKET_COLUMNS_SPLIT` | 四列组（`lateTaken` 单独一列），老人口径 |
| `SELECT_BUCKET_COLUMNS_COALESCED` | 三桶列组 + `COALESCE`，聚合到大盘用 |

七处 SQL 改为引用常量，手写谓词归零。

### 为什么提供「列组」而不是只提供单列

Java 文本块的开引号后面**必须换行**，所以在行中间插一个常量会直接造成语法错误。
把整行作为**一个**常量提供，调用点只需在行首插入一次：

```java
@Select("""
        SELECT d, COUNT(*) AS total,
               """ + MedicationBucketSql.SELECT_BUCKET_COLUMNS + """
        FROM (
          SELECT DATE_FORMAT(plan_time, '%Y-%m-%d') AS d,
        """ + MedicationBucketSql.CASE_BUCKET + """
          AS bucket FROM medication_task ...
        ) t GROUP BY d
        """)
```

同时常量末尾带 `\n` —— 否则文本块会拼出 `... AS pendingFROM (` 这种非法 SQL
（这个坑在本次重构中真踩了一次，被真库测试 `ElderHealthReadMapperTest` 担下）。

### 验证标准（补齐后）

`MedicationBucketParityTest` 从「测 1 个方法」扩到「测 7 个方法」：

- [x] 全部 7 处：共享 `CASE_BUCKET` 各恰好出现一次
- [x] 全部 7 处：**剔除共享常量后**不再含手写的 `bucket IN (...)` / `bucket = 'TAKEN'` / `bucket = 'LATE_TAKEN'`
      （剔除这一步必不可少 —— 否则会把共享常量本身误判成手写）
- [x] 原 M10 三条断言保留（其中两条改为断言列组常量已注入）

### 遗留取舍

**老人口径保留了独立的 `lateTaken` 列**，运营口径把它并入 `missed`。
两者不是矛盾而是两种问题：

- 家属要分清「补了」与「一直没服」 → 必须分开；
- 漏服率要的是「曾经漏过」的总量 → 必须合一。

关键是两者**都从同一个 `bucket` 派生**（`SELECT_BUCKET_COLUMNS_SPLIT` 与
`SELECT_BUCKET_COLUMNS` 共用 `COUNT_*`），所以不会互相矛盾。

**前端同样收口**：四桶判定原先在两个 `.vue` 里各写一遍（另有一个触达等级又把它重编码一次），
现统一到 `frontend/src/utils/medicationBucket.js`，`MedicationBucket` 的判定顺序在那里有第二份实现
——这是**有意的重复**：前后端是两个进程，无法共享代码，只能靠两侧测试对齐。
