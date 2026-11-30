# 0025. 服务 SKU 商品化（多场景服务类型 + 必填节点集）

| | |
|---|---|
| 状态 | 已接受 (Accepted) |
| 日期 | 2026-11-28 |
| 决策者 | 项目负责人 |
| 关联模块 | M4 陪诊订单 / M5 陪诊执行与打卡 / M-07·M-08·M-09 下单三步 / M-10 接单大厅 / M-11 陪诊员打卡页 |
| 关联文档 | `docs/api/03-order.md` §1 / §2·补 · `docs/api/04-companion-execution.md` §1 · `docs/plan/plan.md` §M4 · `docs/spec/metric-dictionary.md` §2.1 |
| 相关 ADR | 0009（费用明细分账）· 0010（订单流转单一入口）· 0016（匹配结构化）· 0023（取消保留下游数据） |

---

## 背景

平台从 V1.0 起只有**一种服务**：标准陪诊。价格也只有两档，写死在
`OrderServiceImpl` 的类常量里（`BASE_FEE = 128.00` / `OFF_HOURS_EXTRA = 30.00`，
夜间或周末加价，见 `resolveFee`）。前端为了「下单前预览」，又在
`frontend/src/constants/hospitals.js` 里维护了一份逐字镜像 `estimateFee`，文件注释自己把这条
标成了 P1 隐患 ——「一致靠人肉维持」。

同期存在的三处**互相矛盾的现状**，是这次决策的直接动因：

1. `sys_dict` 里早就种了三条 `SERVICE_TYPE`（`ESCORT 全程陪诊` / `HALF 半程陪同` / `GUIDE 院内引导`），
   但**全库没有一行代码读它们**（`grep -rn SERVICE_TYPE backend/src/main` 只命中 `SysDict` 的 Javadoc）。
   字典里写着三种服务，系统里只有一种，谁也没在用。
2. `companion_order` 表**没有任何服务类型字段**，因此「这一单是什么服务」在库里根本不存在，
   统计、结算、归因都只能按「陪诊」这一个口径算。
3. 打卡完结的前置校验把节点写死了：`OrderServiceImpl#requireCheckinProof` 硬编码要求
   `ARRIVE` + `FINISH` 两个节点（`OrderServiceImpl.java:952-971`）。这条规则对陪诊成立，
   对「代取报告」这种根本不存在「就诊中」的服务则不成立。

真实产品侧的需求是明确的：同类平台普遍把服务拆成全程陪诊 / 半天 / 短时 / 代取报告 / 代取药 /
代送资料 / 代问诊 / 住院出院协助 / 手术陪同。其中「代办类」是**轻量、可单独下单**的，
不陪诊、只跑腿。

**本项目明确不做其中两项**，原因写在下面的「不在范围」。

---

## 决策一 · 商品化模型：`service_sku` 是真源，订单存快照

**新建 `service_sku` 表作为服务商品的唯一真源；`companion_order` 只存三个快照字段
（`service_sku_id` / `service_type` / 落库的 `fee`），下单瞬间固化价格。**

### 表结构

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO | |
| `sku_code` | VARCHAR(32) | 唯一，如 `ESCORT` / `PICKUP_MEDICINE` |
| `name` | VARCHAR(50) | 展示名，如「代取药」 |
| `base_price` | DECIMAL(10,2) | 基础价 |
| `off_hours_extra` | DECIMAL(10,2) | 夜间/周末加价，可配 `0.00` |
| `duration_minutes` | INT | 参考时长（文案用，不参与计价） |
| `required_nodes` | VARCHAR(100) | 必填打卡节点，逗号分隔 |
| `requires_department` | TINYINT | 是否必填科室 |
| `requires_hospital` | TINYINT | 是否必填医院 |
| `checkin_max_distance_meters` | INT | 打卡距离阈值 |
| `status` | TINYINT | 0-停用 1-启用 |
| `sort_no` | INT | 展示排序 |
| `create_time` / `update_time` | DATETIME | **无 `deleted`**，见下 |

### 一期的 6 个 SKU

| `sku_code` | 中文名 | `base_price` | `off_hours_extra` | `required_nodes` | 科室 | 医院 |
|---|---|---|---|---|---|---|
| `ESCORT` | 全程陪诊 | 128.00 | 30.00 | `DEPART,ARRIVE,IN_CONSULT,TAKE_MEDICINE,LEAVE,FINISH` | 必填 | 必填 |
| `HALF` | 半程陪同 | 98.00 | 30.00 | `DEPART,ARRIVE,IN_CONSULT,LEAVE,FINISH` | 必填 | 必填 |
| `SHORT` | 短时陪诊 | 78.00 | 30.00 | `DEPART,ARRIVE,IN_CONSULT,FINISH` | 必填 | 必填 |
| `PICKUP_REPORT` | 代取报告 | 68.00 | 0.00 | `DEPART,ARRIVE,FINISH` | **不填** | 必填 |
| `PICKUP_MEDICINE` | 代取药 | 88.00 | 0.00 | `DEPART,ARRIVE,FINISH` | **不填** | 必填 |
| `DELIVER_DOC` | 代送资料 | 58.00 | 0.00 | `DEPART,ARRIVE,FINISH` | **不填** | **可空** |

### 三条口径约定

1. **价格是快照，不是引用。** `fee` 在下单事务里由 `sku.base_price + (周末或夜间 ? sku.off_hours_extra : 0)`
   算出来写死进订单。管理员日后改 SKU 价格，**历史订单的账单不变** ——
   这是「线上记账 + 线下结算」下唯一能接受的语义：账单是承诺，不是现值。
2. **`service_type` 冗余存 code 而不是只存外键。** 外键会随 SKU 停用/删除而失效，
   而订单上「这一单当时是什么服务」必须永远答得出来。冗余 code 是快照的一部分。
3. **`service_sku` 不继承 `BaseEntity`，不加 `deleted` 列。** 逻辑删除与 `status`
   并存会让「停用」和「删除」成为两个入口，而 SKU 一旦被历史订单引用就**不能**被删除
   （`service_sku_id` 会指向一条查不到的行）。停用统一走 `status`，与 `sys_dict` 同构。
   本表的审计列由自己声明（`create_time` / `update_time`），语义与 `BaseEntity` 一致。

### 旧 `sys_dict.SERVICE_TYPE` 的处置

**保留但停用**（`status = 0`），`GUIDE 院内引导` 并入 `HALF` 语义、不再单独开 SKU。

理由：`V2__seed_data.sql` 是 `backend/sql/tools/gen_seed.py` 生成的（生成器直接 `open(OUT,'w')` 覆写），
而 `V2` 已被 Flyway checksum 冻结。因此**必须同时改生成器的字面量清单**
（`gen_seed.py:332`）与 `V19` 迁移，否则任何人重跑生成器都会把停用状态抹回去。

### 计价收口

前端**不再持有任何价格公式**。`GET /api/order/quote?serviceSkuId=&visitTime=` 返回
`{ basePrice, offHoursExtra, finalFee, offHoursApplied, nightOrWeekend }`，
下单时前端**不传 `fee`**（现状已经如此），由后端在 `doCreate` 里按 SKU 算。
`constants/hospitals.js` 的 `estimateFee` / `FEE_BASE` / `NIGHT_*` 全部删除。

这样做的原因不是洁癖：`docs/api/03-order.md` 已经写明「价格若由前端决定，改价就得等前端发版，
而且用户改一个请求体就能改价」。SKU 从 1 种变 6 种之后，镜像漂移的后果从「一个数字不对」
变成「六套价格各自漂移」，靠人肉维持已经不可接受。

---

## 决策二 · 必填节点集：`required_nodes` 是必须集，不是白名单

**完结订单前的节点校验从硬编码的 `ARRIVE + FINISH` 改为读订单所属 SKU 的 `required_nodes`。
打卡节点枚举本身一个不加、一个不减。**

### 语义

- **必填 = 完结前这些节点必须存在**。`required_nodes` 之外的动作是允许的，不是禁止的。
- 6 个节点（`DEPART` / `ARRIVE` / `IN_CONSULT` / `TAKE_MEDICINE` / `LEAVE` / `FINISH`）
  **仍然都能打**，`ExecutionServiceImpl` 的「打卡顺序不能回退」规则一行不改。
  「跳过某节点」本来就是既有行为（不打卡就不会有记录），这次只是补上「哪些不能跳」。
- `ProgressVO.progressPercent` 从「节点序号 / 6」改为「已完成必填节点数 / 必填节点总数」，
  否则代办单打完 3 个必填节点后进度条永远停在 50%，看起来像卡住了。

### 为什么不新增「代办专用节点」

代办服务的动作确实发生在院外（去取报告、去取药、去送资料），字面上「到达医院」不准确。
但新增节点（如 `PICKUP` / `DELIVER`）会连带改三处：

| 位置 | 现状 |
|---|---|
| `constant/CheckinNode.java` | 6 个枚举 + `sort` 落库 `node_sort` |
| `frontend/src/views/companion/execute.vue:47-54` | 前端硬编码一份节点名与中文文案 |
| `frontend/e2e/helpers/constants.js:14-15` | E2E 又硬编码一份 |
| `order_checkin` 表 | `node` + `node_sort` 唯一索引 `uk_order_node` |

而新增节点的收益是「文案更准确一句」，代价是四处同步 + 历史数据 `node_sort` 语义分叉。
**选择把 `ARRIVE` 的中文提示按 SKU 覆盖**（代办场景显示「到达服务地点」），
节点枚举不动。这是「不动数据形状，只动展示文案」的典型取舍。

### 距离阈值按 SKU 配

`ExecutionServiceImpl` 的距离阈值原本是全局 `@Value("${nianglin.order.checkin-max-distance-meters:2000}")`。
代办类目的地更分散（药房、检验楼、患者家），2000 米会把正常的代办打卡全部打回 `4001`。
因此阈值改为 `service_sku.checkin_max_distance_meters`（陪诊 2000 / 代办 5000），
全局配置降级为「订单没有 SKU 时的兜底」。

> ⚠️ **这条不解决 R4**：订单坐标为 `NULL` 时距离校验仍被静默跳过（只留 WARN 日志）。
> 代办类更可能发生「家属随手填地址、前端没取到坐标」，因此
> `docs/api/03-order.md` 的契约里必须写明「代办类建议必传坐标」，并把
> 「超阈值 → `4001`」的验收用例同时覆盖到 SKU 场景（E2E `27-service-sku`）。

---

## 不在范围（刻意不做，不是遗漏）

| 事项 | 为何不做 |
|---|---|
| **代问诊** | 交付价值天然是「替家属把医生的话带回来」，落成结构化记录即触 `AGENTS.md` §0.1 红线 1（不做诊断、不开药方）。若勉强做成「陪同听诊 + 原文照录」，它与全程陪诊无区别，不值得单开 SKU |
| **手术陪同** | 时长不可预估（无法定价）、医疗场景责任划分无依据（课程项目答不出「出事了谁负责」）、且与红线 1 邻接 |
| **组合套餐（一单多 SKU）** | 与**单一主状态**直接冲突：组合单里「代取药完成、陪诊未完成」时订单是什么状态？在 6 态状态机里没有答案。现有 `order_fee_item`（ADR-0009）的 `ADVANCE`/`SERVICE` 明细已能表达「加项」，够用 |
| **管理端 SKU 配置页** | 数据模型已按完整商品化形状建好，配置入口等真有运营需求再开 |
| **按 SKU 分组的统计指标** | 没有出口的 key 只会让指标机器面变胖（`docs/spec/metric-dictionary.md` + CI 双向校验）。等管理端支持按 SKU 筛选时再加 |
| **超时自动加价** | `fee` 的语义是「下单承诺价」（`OrderVO` 的 Javadoc 明确它要用于对账）。超时补偿走 `order_fee_item.SERVICE` 明细，不动 `fee` |
| **SKU 级资质白名单** | 现有准入（APPROVED + 健康证有效 + 可接单）对所有 SKU 一视同仁。加一层白名单会让新陪诊员在大厅里看不到单子。若将来真要区分能力，落点是已有的 `SkillMatchRule` 维度，而非新增准入闸门 |

---

## 后果

### 正面

- 「这一单是什么服务」第一次成为**库里的事实**，而不是靠人记。
- 价格公式收口到后端一处，前端镜像删除 —— P1 隐患（`constants/hospitals.js` 提到的「一致靠人肉维持」）消除。
- 完结校验从「一刀切的 `ARRIVE+FINISH`」变成「按服务该做什么就查什么」，
  代办单不再被要求打「就诊中」这种假动作。
- 旧 `sys_dict.SERVICE_TYPE` 的三条死种子得到处置（停用 + 生成器同步），不再是与现实矛盾的第二个真源。
- 统计口径问题被显式回答：`elder.visit.order_count` 的中文名从「就医次数」改为「**服务次数**」
  （公式不变，故不升 `caliberVersion`）。代取药确实不是「就医」，但家属确实找平台办了一件事。

### 负面 / 代价

- **新增一张表 + 两个端点 + 一次迁移（V19）**，订单侧多两个列。
- `companion_order.department` 与 `hospital` 改可空：**这是一次真实的约束放宽**。
  缓解措施是把必填性上移到服务端按 SKU 判定（`requires_department` / `requires_hospital`），
  并写进 `docs/api/03-order.md`。DBA 视角的代价是「库里不能保证陪诊单一定有科室」，
  应用层视角的收益是「代办单不必填一个假科室」。
- `ResultCode.ORDER_CHECKIN_REQUIRED(3012)` 的既有文案写死了「到院」，
  各 SKU 必填集不同之后必须改成动态拼装（指出缺哪几个节点），
  `docs/api/README.md` 错误码总表的含义文字需同步（静态门禁 `--strict-text` 会检查）。
- 打卡节点优先级文案按 SKU 覆盖后，三处硬编码（后端枚举 / `execute.vue` / E2E 常量）
  从「一份数据三处抄」变成「一份数据 + 一份展示覆盖表」，后者仍需要人维护。

### 对未来的约束

1. **调价走新迁移**：`V19` 一旦执行就冻结（checksum），改价只能新增 `V20__*.sql` 更新 `service_sku` 行。
2. **下单必须快照价格**：任何新增的下单入口（后台代客下单、批量导入）都必须走 `ServiceSkuService` 的报价口径，
   不得自己算 `fee`。
3. **若将来节点集要按订单单独配置（而非按 SKU），需另开 ADR** ——
   那意味着「履约计划」成为独立实体，与现在「SKU 携带模板」是两种模型。
4. **新增 SKU 必须同时给 `required_nodes` 与 `checkin_max_distance_meters`**，
   两列都没有「缺省回落」以外的保护，漏填会让完结校验形同虚设。

---

## 相关

- [ADR-0009](0009-order-fee-item-model.md) · 费用明细分账（代垫 / 服务费），本 ADR 的 `fee` 快照与它同源
- [ADR-0010](0010-order-status-single-entry.md) · 订单状态流转单一入口（本 ADR **不改**状态机）
- [ADR-0016](0016-matching-structured-and-explainable.md) · 匹配结构化（`SkillMatchRule` 的科室维度）
- [ADR-0023](0023-cancel-keeps-downstream-data.md) · 取消保留下游数据
- `docs/api/03-order.md` §1 创建订单 / §2·补 费用明细 / 新增 §0·补 服务 SKU 与报价
- `docs/api/04-companion-execution.md` §1 打卡（必填节点集与距离阈值）
- `docs/spec/metric-dictionary.md` §2.1 就医（`elder.visit.order_count` 中文名调整）
