# 共享模块索引（backend + frontend）

> **什么时候读这份**：你要改动的东西可能已经有一个模块在做同一件事。
> 这份文件回答「这个能力该问谁」——先查表，再决定是复用还是新写。
>
> 对应 `AGENTS.md` §0.3 的细则索引；`docs/agents/README.md` 是本区的总目录。

---

## 为什么需要这份索引

仓库里有若干**跨模块复用**的能力（发订单号、读订单成 VO、解析 SKU 的履约口径、
判断用药桶、渲染状态文案），它们原先各自长在某个 Service / 某个 `.vue` 里，
于是下一个改同一件事的人**看不到它**，只能再写一遍 —— 而「再写一遍」
就是本仓库历史上所有口径漂移的起点（见 ADR-0010 · ADR-0014）。

索引的目的不是「列文件」，而是**让重复写在 code review 里显得显眼**：
新增一个「把订单转成列表项」的私有方法时，reviewer 可以直接问
「为什么不用 `OrderView`」。

---

## 后端共享模块

位置统一在 `backend/src/main/java/org/company/nianglin/service/support/`。

| 模块 | 一句话职责 | 不许在别处重复做的事 | ADR |
|---|---|---|---|
| `sku/ServiceSkuTerms` | 「一行 SKU 到底要求什么」 | 解析 `service_sku.required_nodes`、决定打卡距离阈值、判定科室/医院是否必填、读不到配置时回落什么 | [0025](../adr/0025-service-sku-packaging.md) |
| `order/OrderView` | 「这批订单该显示成什么」 | 批量取老人档案、算年龄、脱敏姓名、金额两位小数、订单号打码 | —（[`business-rules.md` §4.6](business-rules.md)） |
| `order/OrderNoGenerator` | 「发一个订单号」 | Redis `INCR` + 库内唯一性兜底 + 计数器被清空后的自救 | —（下文「为什么不给发号器写 ADR」） |
| `OrderTransitionService` | 「谁能把订单改成什么状态」 | 合法流转判定、角色门禁、乐观锁落库、流转日志双写、风险回落 | [0010](../adr/0010-order-state-transition-single-entry.md) |
| `metrics/Ratios` | 「这个比率的分母是什么」 | 六种完成率 / 漏服率 / 取消率的算术与渲染 | [0017](../adr/0017-metric-endpoint-machine-contract.md) |
| `metrics/MetricFormulas` | 「指标字典里那条公式」 | 指标字典 `operations.*` 的公式本体 | [0017](../adr/0017-metric-endpoint-machine-contract.md) |
| `UserNameResolver` | 「这个 userId 该显示成什么名字」 | 操作人 / 参与方显示名的取值优先级（陪诊员优先用资质档案 `real_name`） | —（M7 引入） |
| `FulfillmentRiskEvaluator` | 「这单该不该升级履约风险」 | 纯函数的升级判定 | [0012](../adr/0012-fulfillment-risk-not-order-status.md) |
| `medication/ReminderLevelPolicy` | 「漏服提醒升到第几级」 | 三级触达的阈值 | —（M6 引入） |
| `matching/**`（含 `AffinityMatchRule`） | 「这对 (订单, 陪诊员) 该得多少分」 | 六维得分的计算、`reasons` / `mismatches` / `notes` 三段归属、「熟识度」四档取值与「事实封顶 0.5」的比例 | [0016](../adr/0016-matching-structured-and-explainable.md) · [0026](../adr/0026-favorite-companion-affinity.md) |
| `FavoriteCompanionService` | 「这家人把谁收藏了」 | 收藏上限、`PRIMARY` 唯一性与自动降级、失效收藏的可用性标注 | [0026](../adr/0026-favorite-companion-affinity.md) |

### 常量／口径（非 support 包，但同类）

| 位置 | 职责 | ADR |
|---|---|---|
| `constant/MedicationBucket` | 用药四桶的 **Java 侧**判定 | [0014](../adr/0014-medication-bucket-single-source.md) |
| `constant/MedicationBucketSql` | 用药四桶的 **SQL 侧**判定 + 派生计数片段 | [0014](../adr/0014-medication-bucket-single-source.md) |
| `constant/OrderStatus` | 状态机转移表 `TRANSITIONS` | [0010](../adr/0010-order-state-transition-single-entry.md) |
| `common/ResultCode` | 错误码唯一真源 | —（`docs/api/README.md` 有总表） |
| `util/MaskUtil` | 脱敏的唯一实现 | —（[`business-rules.md` §4.6](business-rules.md)） |

---

## 前端共享模块

| 模块 | 一句话职责 | 不许在别处重复做的事 |
|---|---|---|
| `utils/labels.js` | 「这个枚举该显示成什么字」 | 订单状态 / 打卡节点 / 结算 / 用餐关系 / 性别 / 行动能力 / 关系的文案；打卡节点按场景分支；脱敏值识别 `isMasked` |
| `utils/medicationBucket.js` | 用药四桶的**前端**判定 | `bucketOf` / `countBuckets` / `bucketFlags` / `bucketText` / `countsAsMissed` |
| `utils/format.js` | 时间与金额的显示口径 | 时间格式、`formatMoney`（BigDecimal 字符串，不经 JS `Number`） |
| `composables/useOrderGuard.js` | 「我还能对当前展示的这单下手吗」 | 路由复用时的订单一致性守卫、陈旧响应丢弃 `isStaleResponse` |
| `composables/useOrderInfo.js` | 「订单 + 进度 + 打卡 + 陪诊员」的读取装配 | 分块降级、代际号竞态防护、进度 socket 生命周期 |
| `composables/usePagedList.js` | 后台列表的分页 / 筛选 / 加载态 | 管理端 10 个页面的列表骨架 |
| `components/NlStatusChip.vue` | 枚举 → 色调 + 文案 | **色调的唯一真源**：`gate_check.py` 直接解析它的 `SCOPES` 与 `docs/design/design.md` §2.2 逐行比对，**不要迁移这张表** |
| `utils/fulfillment.js` | 履约风险 → 色调键 | 风险等级的视觉映射 |

### `NlStatusChip` 与 `labels.js` 的分工

容易混，所以单列：

| 问题 | 问谁 |
|---|---|
| 这个状态该是什么**颜色 / 图标** | `NlStatusChip.vue` 的 `SCOPES` |
| 这个枚举在下拉框 / tab / 时间轴里该显示**什么字** | `utils/labels.js` |
| 后端已经下发了 `statusLabel` 怎么办 | 一律**用后端的**，`labels.js` 只是兜底 |

---

## 新增一个共享模块前，先过这四条

1. **它跨 ≥2 个调用点吗？** 只有一个调用点的「模块」是把复杂度搬家，不是消除它。
2. **删掉它，复杂度会集中还是扩散？** 会扩散到 N 个调用点 = 它在挣自己的位置；
   会直接消失 = 它是个 pass-through，不该存在。
3. **它对应 `GLOSSARY.md` 里的词吗？** 对应 → 用那个词命名；
   不对应但确实是个新概念 → 先加术语，再写代码。
4. **它需要一份 ADR 吗？** 见下。

### 什么时候该写 ADR，什么时候不用

| 情形 | 写 ADR？ |
|---|---|
| 引入一条**新的不变量**（如「状态变更只有一个入口」） | **要** —— 否则下一个人不知道这条约束存在 |
| 在两个都合理的方案之间做了**取舍**（如 用 Redis `INCR` 而不是「查最大 + 1」） | **要** |
| 只是把散落的代码**收拢到一处**，语义没变 | 不写 ADR，**写进本索引的一行就够了** |
| 为一件事**新增了一个模块**，但决策本身已在别的 ADR 里 | 不写新 ADR，在**原 ADR 里补一节** |

**为什么不给发号器写 ADR**：`OrderNoGenerator` 属于第三类 ——
它是把 `OrderServiceImpl` 里一段 40 行的既有逻辑搬出来，语义一字未改，
决策（Redis `INCR` + 兜底重发）在代码注释里已经写得很完整。
给它单独开一份 ADR 会让 `docs/adr/` 看起来比实际决策更多。

反例：ADR-0010 与 ADR-0014 都在 2026-12-02 **补了一节**，
而不是新开 ADR-0026/0027 —— 因为它们各自的决策没变，
变的是「落地时漏了一块」。补在原处，读的人才知道这条约束有历史。

---

## 相关

- [`domain.md`](domain.md)：探索代码前先读哪些文件、术语表在哪
- [`business-rules.md` §4.6](business-rules.md)：允许返回全名的位置台账
- [`../adr/`](../adr/)：架构决策记录
- `GLOSSARY.md`（仓库根）：术语唯一真源
