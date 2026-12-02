# 03 陪诊订单

> 覆盖模块：**M4 陪诊订单与状态机**
> 负责人：B（后端主力）+ A（前端主力）
> 归属迭代：迭代二 · W5–W7（**W7 竞讲交付 v1.0**）
> 前置依赖：M3 用户与档案　全局约定见 [README.md](./README.md)
> 状态：**后端已实现并实测通过**（2026-09-15，单元测试 99 条 + 矩阵 51 条 + 端到端 78 条）

> ⚠️ **M4 是全局瓶颈模块**：M5 / M7 / M9 / M10 都依赖它。延期会连带拖垮后半程。

---

## 〇、本模块的安全边界（先读这一段）

M4 和 M3 一样，权限不是一个注解就能说完的，而是**三段式**：

| 层 | 由谁承担 | 回答的问题 | 失败码 |
|---|---|---|---|
| ① 认证 | `JwtAuthenticationFilter` | 你有没有登录 | HTTP `401` |
| ② 角色 | `@PreAuthorize` | 你是什么角色 | HTTP `403` |
| ③ **归属** | `OrderService.requireInvolved` 及各写方法内部判断 | **这一单跟不跟你有关** | `3004` / `4003` |

第 ③ 层是本模块真正的安全边界。`hasRole('FAMILY')` 对家属 A 和家属 B 一视同仁，
**在原理上无法表达**「这份订单是不是你的」，所以归属校验只能落在 Service 里。

> 📌 复用约定：M5（打卡 / 轨迹）、M7（评价）都要判断「这一单跟我有没有关系」，
> **一律复用 `OrderService#requireInvolved`**，不要各写一套 ——
> 三套归属判断里最松的那一套就是漏洞。

---

## 一、数据模型

### 1.1 状态枚举（`OrderStatus`）

| 传值 | 中文 | 排序 | 终态 |
|---|---|---|---|
| `PENDING` | 待接单 | 1 | |
| `ACCEPTED` | 已接单 | 2 | |
| `IN_SERVICE` | 服务中 | 3 | |
| `COMPLETED` | 已完成 | 4 | |
| `REVIEWED` | 已评价 | 5 | ✓ |
| `CANCELLED` | 已取消 | 9 | ✓ |

### 1.2 结算枚举（`PaymentStatus`）—— 一期不做在线支付

| 传值 | 中文 |
|---|---|
| `UNPAID` | 未结算 |
| `SETTLED` | 已结算 |

> 平台只做「线上记账 + 线下结算」，所以 `COMPLETED` + `UNPAID` 同时出现是**正常状态**，
> 不是 bug。**没有任何接口会因为 `UNPAID` 阻止后续流程**（例如评价）——
> 平台不碰钱，就不该拿钱当流程闸门。置为 `SETTLED` 的入口在 M9/M10。

### 1.3 OrderVO —— 三套口径，不是一个「字段齐全」的对象

| 字段 | 类型 | 我的订单 `ofList` | 大厅 `ofHall` | 详情 `ofDetail` |
|---|---|:--:|:--:|:--:|
| `id` | Long | ✓ | ✓ | ✓ |
| `orderNo` | String | ✓ | ✓ | ✓ |
| `elderName` | String | 脱敏 `张*海` | 脱敏 | **全名** |
| `elderAge` | Integer | ✓ | ✓ | ✓ |
| `hospital` / `department` | String | ✓ | ✓ | ✓ |
| `serviceType` / `serviceTypeLabel` | String | ✓ | ✓ | ✓ |
| `visitTime` | String | ✓ | ✓ | ✓ |
| `status` / `statusLabel` | String | ✓ | ✓ | ✓ |
| `fee` | String（两位小数） | ✓ | ✓ | ✓ |
| `createTime` | String | ✓ | ✓ | ✓ |
| `companionName` | String | 脱敏 | 脱敏 | **全名** |
| `address` | String | — | **✓** | ✓ |
| `remark` | String | — | — | ✓ |
| `elderId` / `familyId` / `companionId` | Long | — | — | ✓ |
| `paymentStatus` / `paymentStatusLabel` | String | — | — | ✓ |
| `actualFee` | BigDecimal | — | — | ✓ |
| `serviceSummary` | String | — | — | ✓ |
| `servicePhotos` | Array | — | — | ✓ |
| `acceptTime` / `startTime` / `finishTime` | String | — | — | ✓ |
| `cancelTime` / `cancelReason` | String | — | — | ✓ |
| `fulfillmentRisk` / `fulfillmentRiskLabel` | String | ✓ | ✓ | ✓ |
| `waitMinutes` | Integer | ✓ | ✓ | ✓ |
| `urgeCount` | Integer | ✓ | ✓ | ✓ |
| `canUrge` | Boolean | ✓ | ✓ | ✓ |
| ~~`version`~~ | Integer | **任何出口都不返回** | | |

**为什么大厅反而要返回地址**：陪诊员接单前必须知道「去哪儿」，否则列表对他毫无决策价值。
地址是**医院**地址而不是老人住址，本就是公开信息。
反观「我的订单」列表：家属在手机上划自己的订单，姓名全显没有必要，一屏就能被旁边的人看走。

**为什么详情页 `ofDetail` 反而给全名**（这一条是刻意为之，不是漏脱敏，改动前请先读完）：
能拿到详情的调用方必须已通过 `OrderService#requireInvolved` —— 即本人是该订单的家属 / 陪诊员 / 管理员，
否则直接 `3004`。对一个已经确认身份的相关方再脱敏，页面只会变成「张\*海 的订单」「李\*军的排班」，
该看的人看不到该看的信息；陪诊员上门对接、家属核对就诊人也会失去依据。
**脱敏的边界是「不相关的第三方」与「列表这类可能被旁人一眼扫到的场景」，不是「凡出现姓名就打码」。**
新增订单相关出口时按同一把尺子选口径：列表 / 大厅脱敏，详情（已过归属校验）给全名。

**V3.1 新增的五个履约字段为什么三套口径都返回**：它们描述的是「这笔单现在等得怎么样」，
家属在列表页和详情页必须看到同一个结论，大厅里的陪诊员看到的也必须一致。
三套口径各写一遍必然分叉。

⚠️ **它们只在「待接单」时有意义**，因此 `OrderVO` 在装配时强制收敛：

- 非 `PENDING` 时 `fulfillmentRisk` 恒为 `NORMAL`、`waitMinutes` 恒为 `0`、`canUrge` 恒为 `false`；
- 已被接走或已取消的订单继续挂一条「等待时间较长 / 需要人工介入」，是在提示一件已经结束的事；
- `waitMinutes` **不落库**，每次装配现算，钳制规则见 `TimeUtil.elapsedMinutes`；
- `canUrge` 只表达「此刻点了会不会被拒」，冷却期与次数上限在服务端判定，
  所以前端拿不到也不需要 —— **前端隐藏按钮不是安全边界**。

**为什么 `version` 不返回**：它是乐观锁内部字段。对外暴露只会诱导客户端自己传一个版本来「保证」接单成功，
而正确做法是让服务端读当前版本。数据库里 `version` 的变化由端到端脚本直接查库验证，不经过接口。

**为什么 `fee` 是字符串**：JS 的 `Number` 表示 `128.00` 会变成 `128`，
前端再格式化就有出现浮点误差的机会 —— 而对账场景下「差一分钱」是要被追问的。

**`serviceType` 三套口径都返回（ADR-0025）**：它决定「这单是什么服务」，
家属在列表上要区分「代取药」与「陪诊」，陪诊员在大厅要判断这单自己接不接。
它是 code（如 `PICKUP_MEDICINE`）而不是中文，`serviceTypeLabel` 给中文；
两个字段都**不含任何隐私信息**，所以不存在脱敏问题。
`department` 对代办类是 `NULL`，前端不得渲染成「科室：null」。

---

## 二、状态机（本模块的核心）

```
   PENDING ──①──► ACCEPTED ──②──► IN_SERVICE ──③──► COMPLETED ──④──► REVIEWED
   待接单          已接单            服务中             已完成           已评价
      │              │                 │                 │              │
      │              │                 │                 │        （终态锁死）
      └──────────────┴─────────────────┴─────────────────┘
                              │ ⑤ 仅 ADMIN 纠纷处理（M9）
                              ▼
                          CANCELLED
                           已取消
```

| 编号 | 流转 | 触发接口 | 允许角色 | M4 状态 |
|---|---|---|---|---|
| ① | 待接单 → 已接单 | `POST /api/order/{id}/accept` | COMPANION（资质 APPROVED） | ✅ 已实现 |
| ② | 已接单 → 服务中 | `POST /api/order/{id}/start` | COMPANION（须为本单陪诊员） | ✅ 已实现 |
| ③ | 服务中 → 已完成 | `POST /api/order/{id}/complete` | COMPANION（须为本单陪诊员） | ✅ 已实现 |
| ④ | 已完成 → 已评价 | `POST /api/review` | FAMILY（须为本单下单人） | M7 |
| ⑤ | 待接单 / 已接单 / 服务中 / 已完成 → 已取消 **或** 已完成 | `POST /api/admin/order/{id}/arbitrate` | **仅 ADMIN** | M9 |
| 取消 | 待接单 → 已取消 | `PUT /api/order/{id}/cancel` | FAMILY（须为本单下单人） | ✅ 已实现 |

> ⑤ 的起点是 **`PENDING` / `ACCEPTED` / `IN_SERVICE` / `COMPLETED`**（即"任意非终态"），
> **不含** `已评价` / `已取消`——这两者为终态，调用 `arbitrate` 返回 `3002`。
> 终点可为 `CANCELLED` 或 `COMPLETED`（对应 `OrderStatus.isAdminForceable()`）。详见 `docs/api/08-admin.md` §9。

### 铁律（违反即返回 `3002`）

1. **禁止跳级**：`待接单` 不能直接变 `已完成`。
2. **禁止回退**：`已接单` 不能退回 `待接单`。
3. **终态锁死**：`已评价` / `已取消` 之后不可再变更——该锁对**管理员强制路径同样生效**（`OrderStatus.isTerminal()` 直接拒绝）。
4. **家属取消与管理员强制是两条不同路径**：家属只能取消 `待接单`；`已接单` 之后的取消只能由 ADMIN 走纠纷处理。
5. 每次流转写入 `order_status_log`，异常时整体回滚（`@Transactional(rollbackFor = Exception.class)`）。

> 状态判断**必须使用后端 `OrderStatus` 枚举**（`org.company.nianglin.constant`），禁止硬编码状态字符串。
> 正向流转走 `canTransitTo(...)`；**管理员强制终态是明确豁免的独立路径**
> （`forceTerminal()` + `isAdminForceable()` + `isTerminal()`），其边**不进入** `TRANSITIONS`。

### ⚠️ 判断顺序：先状态、后身份（改动前必读）

每个流转方法都是「**先判状态（`3002`）→ 再判身份（`4003` / `3004`）**」。

反过来写的话，对一张 `PENDING` 的单子调用「完成服务」会得到「您不是该订单的陪诊员」——
而待接单的订单根本没有陪诊员，这句话既没有信息量，
也把验收标准里的「跳级调用返回 3002」悄悄变成了 4003。
端到端用例 `D2` 专门锁死了这一点。

### 并发下的两种写入策略（验收项）

| 场景 | 写法 | 失败码 | 为什么 |
|---|---|---|---|
| **接单** | `updateById(entity)`，实体带 `@Version` | `3003` | 失败要区分「被谁抢先」 |
| 取消 / 开始 / 完成 | `UPDATE ... WHERE id=? AND status=期望状态 [AND companion_id=?]` | `3002` | 失败统一就是「状态不对」 |

两者都是**原子的**，都**不允许**退化成「先 SELECT 判断、再按 id 无条件 UPDATE」——
那在并发下必然写出错误状态。

> 注意：只有**接单**会给 `version` +1。开始服务 / 完成服务走条件更新，**不碰 `version`**。
> 所以一张完整走完的单子 `version` 停在 `1`（不是 3）。两种写法都安全，区别只在于要不要区分被谁抢先。

---

## 二·补、费用明细（ADR-0009）

订单完成时随状态变更同事务生成服务费明细；服务中/完成后陪诊员可补记代垫。
`fee` / `actual_fee` 降级为明细的汇总缓存，**读取时与明细不一致以明细为准**；
明细里还没有 `SERVICE` 项时服务费回落订单申报 `fee`（见「查询明细」的 `serviceTotal` 口径）。
历史订单允许明细为空且仅 `actual_fee` 有值（兜底提示，不静默伪造明细）。

### 录入明细

`POST /api/order/{id}/fee-items`　权限：COMPANION（须为本单陪诊员；订单须 IN_SERVICE / COMPLETED）

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| itemType | string | 是 | `ADVANCE`-代垫 / `SERVICE`-服务费 |
| itemName | string | 是 | ≤64 字，如「心内科挂号费」 |
| amount | string | 是 | 两位小数字符串，如 `"35.50"` |
| occurredAt | string | 是 | `yyyy-MM-dd HH:mm:ss` |

成功：`data` 为 `OrderFeeItemVO`（含 `itemTypeLabel` 中文）。完成态订单录入会同步重算 `actual_fee`。
错误：3001 订单不存在 · 3002 状态不允许 · 4003 非本单陪诊员 · 400 参数不合法

### 查询明细

`GET /api/order/{id}/fee-items`　权限：相关方（下单家属 / 就诊老人 / 本单陪诊员 / ADMIN）

`data`：`{ items[], advanceTotal, serviceTotal, total, hasItems, fallbackNotice }`，
金额均为字符串两位小数；`items` 为空且该单已有申报 `actual_fee` 时 `fallbackNotice = "该订单无明细记录"`。
**`serviceTotal` 口径（v1.1.0，v1.1.2 修订）**：明细里**存在** `SERVICE` 项时取明细求和（明细是真源，`0.00` 也是有效明细）；
没有 `SERVICE` 项时才回落到订单申报服务费 `fee`，保证汇总区与订单详情「服务费」展示一致。
**`total` 与 `actual_fee` 同源（v1.1.2）**：两者由同一处口径算出（代垫 + 上述服务费），
所以同一单不会在收入页「账单行」（取 `actual_fee`）与「展开面板」（取 `total`）显示成两个数。
错误：3001 订单不存在 · 3004 无权操作该订单

---

## 二·补二、服务 SKU 与报价（ADR-0025）

平台提供 **6 种服务商品**（`service_sku`），一单一 SKU，**不做组合套餐**。
`service_sku` 是价格与履约规则的唯一真源；订单只存三个快照字段（`service_skuId` / `serviceType` / 落库的 `fee`）。

### 一期 SKU 清单

| `skuCode` | 名称 | 基础价 | 夜间/周末加价 | 参考时长 | 必填打卡节点 | 需科室 | 需医院 | 打卡距离阈值 |
|---|---|---|---|---|---|---|---|---|
| `ESCORT` | 全程陪诊 | 128.00 | 30.00 | 240 分钟 | `出发,到院,就诊中,取药,离院,完成` | 是 | 是 | 2000 m |
| `HALF` | 半程陪同 | 98.00 | 30.00 | 120 分钟 | `出发,到院,就诊中,离院,完成` | 是 | 是 | 2000 m |
| `SHORT` | 短时陪诊 | 78.00 | 30.00 | 120 分钟 | `出发,到院,就诊中,完成` | 是 | 是 | 2000 m |
| `PICKUP_REPORT` | 代取报告 | 68.00 | 0.00 | 90 分钟 | `出发,到院,完成` | 否 | 是 | 5000 m |
| `PICKUP_MEDICINE` | 代取药 | 88.00 | 0.00 | 90 分钟 | `出发,到院,完成` | 否 | 是 | 5000 m |
| `DELIVER_DOC` | 代送资料 | 58.00 | 0.00 | 60 分钟 | `出发,到院,完成` | 否 | **否** | 5000 m |

> 代办类（`PICKUP_*` / `DELIVER_DOC`）的 `offHoursExtra = 0`：跑腿服务夜间或周末不额外加价。
> 代办类不要求科室（`requiresDepartment = false`）—— 代取药没有「就诊科室」这一说；
> `DELIVER_DOC` 连医院都不要求（`requiresHospital = false`），其余 5 个 SKU 都要填医院。
>
> **不做代问诊、手术陪同**：前者交付价值天然是「转述医生结论」，与「不做诊断」红线冲突；
> 后者时长不可预估且无责任划分依据。决策与完整理由见
> [ADR-0025](../adr/0025-service-sku-packaging.md) §不在范围。

### 1. 服务商品列表

`GET /api/order/skus`　权限：已登录（FAMILY / COMPANION / ADMIN / ELDER 均可读：价格是公开信息）

请求参数：`onlyEnabled`（Boolean，默认 `true`）。

`data`：`ServiceSkuVO[]`

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | Long | SKU ID，下单时传 `serviceSkuId` |
| `skuCode` | String | 如 `PICKUP_MEDICINE` |
| `name` | String | 展示名 |
| `basePrice` | String | 基础价，两位小数字符串 |
| `offHoursExtra` | String | 夜间/周末加价 |
| `durationMinutes` | Integer | 参考时长 |
| `requiredNodes` | String[] | 必填打卡节点枚举名 |
| `requiresDepartment` / `requiresHospital` | Boolean | 下单是否必填科室 / 医院 |
| `checkinMaxDistanceMeters` | Integer | 打卡距离阈值 |
| `sortNo` | Integer | 展示排序 |

### 2. 下单前报价

`GET /api/order/quote`　权限：**FAMILY**

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `serviceSkuId` | Long | ✓ | SKU ID |
| `visitTime` | String | ✓ | `yyyy-MM-dd HH:mm:ss` |

`data`：`OrderQuoteVO`

| 字段 | 类型 | 说明 |
|---|---|---|
| `serviceSkuId` / `skuCode` / `skuName` | Long / String / String | 回显 |
| `basePrice` | String | 该 SKU 基础价 |
| `offHoursExtra` | String | 该 SKU 加价额 |
| `offHoursApplied` | Boolean | 本次是否触发加价 |
| `offHoursReason` | String | 触发原因（`WEEKEND` / `NIGHT` / `NONE`） |
| `finalFee` | String | **最终服务费** = `basePrice + (offHoursApplied ? offHoursExtra : 0)` |

**口径与下单完全同源**：报价接口与 `POST /api/order` 共用 `ServiceSkuService#quote`，
不会出现「页面显示 88、入库 98」。

> ⚠️ 报价接口只做**金额计算**，不校验 `visitTime` 是否早于当前时间 ——
> 用户在选择页反复调时间时，因为「时间已过」而整块报价报错是噪音。
> 时间合法性由 `POST /api/order` 的 `3005` 兜底。

错误：3013 SKU 不存在或已停用 · 400 参数不合法

### 4. 大厅运营配置

`GET /api/order/hall/config`　权限：**COMPANION**

`data`：`{ "highFeeThreshold": 150 }`

- 阈值来自运营参数 `hall.high-fee-threshold`（管理端可在线调整、热生效，
  见 [08-admin.md](./08-admin.md) §28.2）。
- **为什么不让前端写死**：上服务 SKU 之后，同一个金额在不同服务类型下含义完全不同
  （全程陪诊的高额与代取药的高额没有可比性），阈值会随定价策略漂移。
- **不改分页语义**：「高额」仍只过滤当前页，页面文案已显式说明。

### 3. 下单快照与前端职责

- 下单请求传 `serviceSkuId`，**不传 `fee`**；`fee` 由后端按上面公式算出并写入订单。
- `fee` 是**下单瞬间的快照**：管理员日后改 `service_sku.base_price`，历史订单金额不变。
- 前端**不持有任何价格公式**（`frontend/src/constants/hospitals.js` 的 `estimateFee` 已删除），
  只展示后端给的数。

---

## 三、接口列表

| # | 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|---|
| 1 | POST | `/api/order` | FAMILY | 创建订单 |
| 2 | GET | `/api/order` | 已登录 | 我的订单列表（按角色自动区分范围） |
| 3 | GET | `/api/order/hall` | COMPANION | 待接单订单大厅（需资质 `APPROVED`；可选 `sortBy`，V3.4 开放 `RECOMMEND` / `DISTANCE` / `TIME_MATCH`） |
| 4 | GET | `/api/order/{id}` | 已登录（须为相关方） | 订单详情 |
| 5 | PUT | `/api/order/{id}/cancel` | FAMILY（本单下单人） | 取消订单 |
| 6 | POST | `/api/order/{id}/accept` | COMPANION（资质 `APPROVED`） | 接单（乐观锁防超卖） |
| 7 | POST | `/api/order/{id}/reject` | COMPANION（资质 `APPROVED`） | 拒单 |
| 8 | POST | `/api/order/{id}/start` | COMPANION（本单陪诊员） | 开始服务 |
| 9 | POST | `/api/order/{id}/complete` | COMPANION（本单陪诊员） | 完成服务（含合规校验） |
| 10 | GET | `/api/order/{id}/timeline` | 已登录（须为相关方） | 状态流转时间线 |
| 11 | POST | `/api/order/{id}/fee-items` | COMPANION（本单陪诊员） | 录入费用明细（ADR-0009） |
| 12 | GET | `/api/order/{id}/fee-items` | 已登录（须为相关方） | 费用明细与分组合计（ADR-0009） |
| 13 | POST | `/api/order/{id}/urge` | FAMILY（本单下单人） | 催促接单（V3.1） |
| 14 | GET | `/api/order/{id}/fulfillment` | 已登录（须为相关方） | 履约详情：风险等级 + 事件流水（V3.1） |
| 15 | GET | `/api/order/skus` | 已登录 | 服务商品列表（ADR-0025） |
| 16 | GET | `/api/order/quote` | FAMILY | 下单前报价（ADR-0025） |
| 17 | GET | `/api/order/hall/config` | COMPANION | 大厅运营配置：「高额」阈值（ADR-0025） |

> **路径顺序**：`/hall`、`/hall/config`、`/skus`、`/quote` 必须注册在 `/{id}` 之前，否则会被当成订单 ID 解析。

---

## 1. 创建订单

`POST /api/order`　权限：**FAMILY**（ELDER / COMPANION / ADMIN 调用返回 403）

### 请求体

| 字段 | 类型 | 必填 | 约束 | 说明 |
|---|---|---|---|---|
| `serviceSkuId` | Long | ✓ | 必须是**启用**的 SKU（否则 `3013`） | 服务商品（ADR-0025）。一期 6 个：全程陪诊 / 半程陪同 / 短时陪诊 / 代取报告 / 代取药 / 代送资料 |
| `elderId` | Long | ✓ | **须为当前家属绑定的老人**（`elder_profile.id`，不是 `user_id`） | 就诊老人 |
| `hospital` | String | 条件 | ≤ 100 字符；`requiresHospital = true` 的 SKU 必填，`DELIVER_DOC` 可不传 | 医院名称 |
| `department` | String | 条件 | ≤ 50 字符；`requiresDepartment = true` 的 SKU 必填，代办类不传（库内为 `NULL`） | 科室 |
| `visitTime` | String | ✓ | `yyyy-MM-dd HH:mm:ss`，**必须晚于当前时间** | 预约时间（代办类即取送时间） |
| `address` | String | ✓ | ≤ 200 字符 | **服务地址**：陪诊类填医院地址；代办类填取送地点 |
| `longitude` / `latitude` | BigDecimal | 建议 ✓ | 成对出现，只传一个视为未传 | 服务地址坐标。**不传则该单打卡 `4001` 永不触发**（距离校验被静默跳过），代办类尤其建议必传 |
| `remark` | String | 否 | ≤ 500 字符 | 备注 |
| `fee` | BigDecimal | 否 | ≥ 0，最多两位小数 | 服务费。**一期前端不传**，由后端按 SKU 快照价计算；传了就按传的算（历史兼容） |

**`hospital` / `department` 由「DTO 上 @NotBlank」改为「服务端按 SKU 判定」**：
代办类没有科室、`DELIVER_DOC` 没有医院。若继续在 DTO 上要求非空，家属只能瞎选一个假科室，
库里就会攒下「代取药的科室是心血管内科」这种没人能解释的数据。

**刻意没有 `familyId`，也没有 `status`**：下单人一律取自令牌，初始状态由服务端写死为 `PENDING`。
把「谁是下单人」交给前端决定，等于允许家属以别人名义下单；
把「初始状态」交给前端决定，等于允许直接下一笔「已完成」的订单去刷单。

```json
{
  "serviceSkuId": 1,
  "elderId": 401,
  "hospital": "海南省人民医院",
  "department": "心血管内科",
  "visitTime": "2026-09-20 09:30:00",
  "address": "海南省海口市秀英区秀华路19号 门诊大楼3楼",
  "longitude": 110.311200,
  "latitude": 20.021500,
  "remark": "老人听力不好，请大声沟通；需协助取药"
}
}
```

### 响应

```json
{
  "code": 200,
  "message": "下单成功，正在为您匹配陪诊员",
  "data": {
    "orderId": 1065,
    "orderNo": "NL20260915000001",
    "status": "PENDING",
    "statusLabel": "待接单"
  }
}
```

> 只回 4 个字段：前端下单成功后要做的只是「把订单号告诉用户 + 跳详情」。
> 也刻意不回陪诊员信息 —— 刚下单时本来就没有人接单，
> 返回一个 `null` 字段不如让它直接不存在。

### 错误场景

| code | 场景 |
|---|---|
| 400 | 参数校验失败（缺老人 / 时间 / 地址；或该 SKU 必填的医院 / 科室未填） |
| 2001 | `elderId` 对应的档案不存在 |
| 2006 | 该老人不在当前家属名下（**归属校验**） |
| 3005 | 就诊时间早于当前时间 |
| 3013 | `serviceSkuId` 不存在或已停用 |
| 403 | 非 FAMILY 角色 / ELDER 老人只读拦截 |

### 实现要点

- **订单号**：`NL` + `yyyyMMdd` + 6 位当日序列（如 `NL20260915000001`）。
  用 Redis `INCR` 而不是「查当天最大订单号 + 1」：后者在并发下两个请求会读到同一个最大值，
  然后一起撞上 `uk_order_no` 唯一索引 —— 下单接口在高峰期随机失败，且失败原因对用户完全不可理解。
  序列 key `order:seq:{yyyyMMdd}` 按天分桶并设 2 天 TTL，跨零点自动从 1 重新开始，不需要清理任务。
- **服务费规则**（`fee` 不传时）：按订单所属 SKU 计算 ——
  `fee = sku.base_price + (夜间或周末 ? sku.off_hours_extra : 0)`，见 §二·补二 的 SKU 表。
  夜间 = `hour >= 18 || hour < 8`，周末 = 周六 / 周日。
  规则写在后端而不是前端：价格若由前端决定，改价就得等前端发版，而且用户改一个请求体就能改价。
  > 一期接入 SKU 前只有一种服务，公式等价于「工作日白天 `128.00`、夜间或周末 `158.00`」，
  > 与历史订单口径一致；`V19` 迁移把存量订单的 `service_type` 统一回填为 `ESCORT`。
- **`service_type` 与 `service_sku_id` 双写**：前者是 code 快照（永远答得出「当时是什么服务」），
  后者是关联（便于统计与配置追溯）。SKU 停用或被改价都不影响已下单的订单。
- 初始 `version = 0`，`payment_status = 'UNPAID'`，`arbitrate_flag = 0`。
- 创建成功写一条 `order_status_log`（`null → PENDING`，备注「下单成功」）。
- **未实现**：向陪诊员推送站内信属于 M8，M4 不含。

---

## 2. 我的订单列表

`GET /api/order`　权限：已登录

### 请求参数

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `page` / `size` | Long | 否 | 分页，默认 1 / 10，`size` 上限 100 |
| `status` | String | 否 | 状态枚举名，可多值逗号分隔，如 `PENDING,ACCEPTED` |
| `startDate` / `endDate` | String | 否 | **下单日期**（`create_time`）闭区间，`yyyy-MM-dd` |
| `elderId` | Long | 否 | 按老人筛选，**仅在当前用户可见范围内缩小结果集** |
| `keyword` | String | 否 | 订单号 / 医院名称模糊搜索 |
| `sortField` | String | 否 | 白名单：`visit_time` / `fee` / `status` / `id` |
| `sortOrder` | String | 否 | `asc` / `desc`，默认 `desc` |

> **按角色自动区分数据范围**：
> - FAMILY → 自己下的单（`family_id = 当前用户`）
> - COMPANION → 自己接的单（`companion_id = 当前用户`）
> - ELDER → 自己作为就诊人的订单（经 `elder_profile.user_id` 关联，**只读**）
> - ADMIN → 全部订单（但建议用 M9 的 `/api/admin/order`）
>
> 参数里**没有** `familyId` / `companionId`：「查谁的订单」由令牌决定，传了也不认。
> `elderId` 是例外 —— 它是**范围内筛选**而不是范围本身：去掉它，结果依然是安全的。

**`status` 取值非法直接 400，而不是忽略**：前端传了 `PENDING` 拼错成 `PENDNG`
却拿到全量列表，会以为筛选生效了，然后拿这份数据做出错误的产品判断。

**排序字段不在白名单内不报错、直接回落默认排序**：这里控制的是「列表怎么排」，
不是「能不能拿到数据」，为此让整个列表 400 对用户是莫名其妙的失败。

### 响应（`ofList` 口径：无地址、无备注、姓名脱敏）

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "total": 12,
    "page": 1,
    "size": 10,
    "pages": 2,
    "records": [
      {
        "id": 1065,
        "orderNo": "NL20260915000001",
        "elderName": "张*海",
        "elderAge": 78,
        "hospital": "海南省人民医院",
        "department": "心血管内科",
        "visitTime": "2026-09-17 10:00:00",
        "status": "PENDING",
        "statusLabel": "待接单",
        "fee": "128.00",
        "createTime": "2026-09-15 23:26:53"
      }
    ]
  }
}
```

### 错误场景

| code | 场景 |
|---|---|
| 400 | `status` 取值非法 / 日期格式非法 / 开始日期晚于结束日期 |
| 401 | 未登录 |

---

## 3. 待接单订单大厅

`GET /api/order/hall`　权限：**COMPANION**（且 `companion_profile.audit_status = 'APPROVED'` **且 `work_status = 'AVAILABLE'`**）

> **收口 B · P0-2**：接单开关在服务端真实生效。切到「休息中 / 离线」后本接口返回 `2013`，
> 不再返回空列表 —— 空列表会让人误以为「今天真的没单」，而真相是自己关了接单。
> 想再看大厅，切回「可接单」即可。已接的订单不受影响，仍可打卡与完成。
>
> **收口 A · P0-1：指派单不进公共大厅**。管理员改派成功后订单的 `companion_id` 非空，
> 本接口只返回 `companion_id IS NULL` 的待接单订单 —— 「平台已安排好的人」这句话
> 不再会被一个不知情的抢单推翻。**已知空窗（刻意保留）**：被指派人当前只能通过
> 站内信（`ORDER_REASSIGNED`）进入订单详情页接单，大厅里看不到这张单；
> 若不可接受，后续工单可给本接口加 `assignedToMe` 筛选参数。

### 请求参数

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `page` / `size` | Long | 否 | 分页 |
| `area` | String | 否 | **对医院地址文本做模糊匹配**（不是行政区划筛选） |
| `hospital` | String | 否 | 医院关键字模糊匹配 |
| `startDate` / `endDate` | String | 否 | **就诊日期**（`visit_time`）区间，`yyyy-MM-dd` |
| `sortBy` | String | 否 | 排序维度，**白名单**。V3.4 开放 `RECOMMEND`（五维加权）/ `DISTANCE`（距离最近）/ `TIME_MATCH`（时间匹配）；`INCOME` 仍不开放。缺省取配置 `nianglin.fulfillment.hall-default-sort`（缺省 `RECOMMEND`） |

### 响应

结构同「我的订单」，但 `records` 中**额外返回 `address`**（陪诊员必须先知道去哪儿）。

> **响应结构零变更**：排序只影响 `records` 的**顺序**，字段、字段含义、脱敏口径与
> `GET /api/order` 完全一致（`OrderVO` 本版不加字段）。

### 错误场景

| code | 场景 |
|---|---|
| 2003 | 陪诊员资质尚未通过审核（含「没有资质快照行」的情况） |
| 2011 | 健康证已过期（V5 · C1；未补录到期日的档案放行） |
| 2013 | 接单状态为「休息中 / 离线」（收口 B · P0-2）；切回「可接单」后即可恢复。判定先于排序维度校验 |
| 400 | `sortBy` 不在白名单内 —— 含仍不开放的 `INCOME`，以及任何其它字面量。**错误消息中回显传进来的取值**；`INCOME` 单独给一句人话「收益优先需要真实结算金额口径，本版未开放」 |
| 403 | 非 COMPANION 角色调用 |

> **为什么非法值要报错而不是悄悄回落推荐序**：静默降级会让调用方以为拿到了
> 「按距离排」的结果，实际上拿到的是推荐序。与其让人在错误的假设上做决策，
> 不如当场拒绝。（对比：分页 `sortField` 控制的是「怎么排」而非「能不能拿到数据」，
> 那里回落、这里拒绝，是两种不同的失败代价。）
>
> **配置值同样受白名单约束**：`hall-default-sort` 若被改成未开放维度，大厅
> 一并返回 `400`，不会带着一个拿不到实现的排序键继续跑。

### 实现要点

- **双重拦截**：角色为 COMPANION 由注解保证，**资质已审核只能在 Service 里查**
  （`@PreAuthorize` 表达不了「查库确认资质状态」）。两者缺一不可。
  资质校验**先于**排序维度校验，两者同时不合法时返回 `2003`。
- 只返回 `status = 'PENDING'` **且 `visit_time > now()`** 且 **`companion_id IS NULL`**
  （收口 A · P0-1：指派单不进大厅）的订单 ——
  就诊时间已过的单子不再挂在大厅上：家属没取消，但陪诊员也接不了了。
- **排除自己已拒过的单**（`not in (select order_id from order_reject_log where companion_id = 我)`）。
- **排序（V3.1 · T8）**：白名单校验通过后按下述**三级**排序键排序 ——
  ① `visit_time asc` 就诊时间临近优先；② 服务区域匹配者优先；③ `id asc` 兜底。
  兜底键不是冗余：同一就诊时间下若没有它，同一批数据在两页之间可能重排。
- **区域匹配口径**：订单表**没有**独立的「服务区域」字段，所以匹配以
  **医院名 + 地址**与陪诊员 `service_area` / `available_time` 做**包含式**匹配
  （`LOCATE(档案文本, 医院名) > 0 OR LOCATE(档案文本, 地址) > 0`，两个档案字段共四个条件），
  任一命中即算匹配，**四个都不命中按未匹配处理，排在匹配者之后**。
  - 档案两栏都为空白时**不产出**该排序键 —— 空文本不能被当成「匹配一切」，
    那正是「不做推断」的具体含义。
  - **不做任何推断或猜测**：不解析地址里的行政区划、不解析「周一至周五 08:00-18:00」
    与 `visit_time` 的时间关系、不做距离估算。`service_area` / `available_time`
    当前是自由文本，这种包含式匹配只在「家属填的地址恰好含服务区域字样」时才成立，
    局限性记在 spec 待解项 U3，结构化改造在 V3.4 评估。

### 排序实现（V3.4 · 五维加权 → V3.9 · 六维加权）

排序**不再由 SQL 的 `ORDER BY` 决定**，而是由匹配引擎在 Java 侧算分后排序：

| 维度 | 权重（配置化 `nianglin.matching.*.weight`） | 得分 |
|---|---|---|
| 区域 | 30% | 区域码相等 = 1.0；同市不同区 = 0.5；跨市 = 0；缺区域码时回退自由文本包含式 |
| 时间 | 25% | 就诊时间落在可服务时段内 = 1.0；同日但时段外 = 0.5；其它 = 0 |
| 距离 | 20% | `1 − Haversine距离 / 满量程`；**陪诊员无坐标时记 0 并标注「未填写坐标」，绝不按 (0,0) 推断** |
| 服务能力 | 10% | 该陪诊员在该科室的已完成单数 / 满量程 |
| 评分 | 5% | 平均评分 / 5 |
| **熟识**（`affinity`） | **10%** | 指定为专属 = 1.0；收藏为常用 = 0.7；未收藏但服务过该老人 N 单 = `min(1, N / affinity-max-orders) × 0.5`；都没有 = 0 |

- **权重之和必须等于 1**，否则应用启动失败（`MatchingProperties#validate`）——
  错误的权重不会报错，只会让排序悄悄变得不合理。
- **V3.9 的权重调整**：`skill` 0.15 → 0.10、`rating` 0.10 → 0.05，腾出 0.10 给新增的 `affinity`；
  区域 / 时间 / 距离三个「履约可行性」维度**不让位**。理由：`affinity` 与 `rating` 都在回答
  「这个人靠不靠谱」，但前者是**这一家**的实测复购意愿、后者是全网平均且样本噪声大，
  当削弱后者；`skill` 是本项目唯一由真实业务数据驱动的维度，不能被砍成无足轻重的权重。
  详见 [ADR-0026](../adr/0026-favorite-companion-affinity.md)。
- **`affinity` 的数据源是两张表**：收藏关系读 `family_elder_favorite_companion`，
  「服务过几单」**现算** `companion_order`（与 §13 的 `servedThisElderCount` 同一口径，不落第二份真源）。
- **两个方向同分**：大厅（陪诊员端）与候选推荐（家属端）**共用同一引擎**，
  同一个 `(订单, 陪诊员)` 对在两边得到的总分必须一致；但是大厅列表没有任何维度分字段，
  所以 `affinity` 只影响排序，**不新增回显**（也就不会让陪诊员推断出「这家收藏了我」）。
- 同分时的兜底键：**就诊时间升序 → ID 升序**（保证分页不重不漏）。
- **响应结构零变更**：`total` / `page` / `size` / `pages` / `records` 的结构与语义都不变，
  `total` 仍是「满足大厅筛选条件的待接单订单数」；变的只有「哪几条排在前面」。
- 候选集整批加载后**内存分页**，上限由 `nianglin.matching.hall-candidate-limit`（默认 500）控制，
  超限时服务端记 warn 日志（**不静默截断**）。
- `DISTANCE` 在**没有陪诊员填坐标**时所有候选距离分并列 → 回落就诊时间升序。
  这是如实反映「现在没有距离数据」，等陪诊员开始填坐标即自动生效，不需要改代码。

> 详见 [ADR-0016](../adr/0016-matching-structured-and-explainable.md)。


---

## 4. 订单详情

`GET /api/order/{id}`　权限：已登录，且须为该订单的**相关方**

### 相关方判定逻辑（`requireInvolved`）

```
当前角色 == ADMIN                              → 允许
当前用户 ID == order.familyId（下单家属）        → 允许
当前用户 ID == order.companionId（接单陪诊员）    → 允许
当前角色 == ELDER 且 order.elderId 的档案 owner 是当前用户 → 允许（只读）
其余                                           → 3004
```

> ⚠️ 常见误解：老人的判定**不是**比较 `order.elderId == 当前用户 ID`。
> `order.elderId` 是 `elder_profile.id`（如 401），而登录用户 ID 是 `sys_user.id`（如 201）。
> 必须先由档案取 `elder_profile.user_id` 再比较。

### 响应（`ofDetail` 口径：全名、地址、备注、结算、服务记录、各节点时间）

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "id": 1065,
    "orderNo": "NL20260915000001",
    "elderId": 401,
    "elderName": "张德海",
    "elderAge": 78,
    "familyId": 101,
    "hospital": "海南省人民医院",
    "department": "心血管内科",
    "visitTime": "2026-09-17 10:00:00",
    "address": "海南省海口市秀英区秀华路19号",
    "status": "PENDING",
    "statusLabel": "待接单",
    "fee": "128.00",
    "paymentStatus": "UNPAID",
    "paymentStatusLabel": "未结算",
    "createTime": "2026-09-15 23:26:53"
  }
}
```

未接单时 `companionId` / `companionName` 等字段**直接消失**（全局 Jackson `non_null` 策略）。

### 错误场景

| code | 场景 |
|---|---|
| 3001 | 订单不存在 |
| 3004 | 无权操作该订单（不是任何意义上的相关方） |

---

## 5. 取消订单

`PUT /api/order/{id}/cancel`　权限：FAMILY（须为本单下单人）

### 请求体

| 字段 | 类型 | 必填 | 约束 | 说明 |
|---|---|---|---|---|
| `reason` | String | ✓ | ≤ 200 字符 | 取消原因 |

> 取消原因**必填**：这是唯一一处家属可以单方面终止订单的入口，
> 原因会写进取消记录并出现在双方可见的时间线里。留空的话，
> 陪诊员只看到「订单被取消了」却不知道为什么，纠纷处理时也没有依据。

### 响应

```json
{ "code": 200, "message": "订单已取消", "data": null }
```

### 错误场景

| code | 场景 |
|---|---|
| 3001 | 订单不存在 |
| 3004 | 不是本单下单家属 |
| 3006 | 当前状态不允许取消（仅「待接单」可取消） |
| 400 | `reason` 留空 |

### 实现要点

- 只有 `PENDING` 可取消。已接单的订单需取消必须走 ADMIN 纠纷处理（M9）——
  陪诊员可能已经在路上，单方面取消会让人白跑。
- 实现用条件更新 `WHERE id=? AND status='PENDING'`，并发重复取消时只有一条能成功。
- 落库字段：`status='CANCELLED'`、`cancel_time`、`cancel_reason`、`cancel_by`。
- **未实现**：取消后站内信通知属于 M8。

---

## 6. 接单（乐观锁防超卖）—— **M4 最重要的验收点**

`POST /api/order/{id}/accept`　权限：COMPANION（且资质 `APPROVED`、接单状态 `AVAILABLE`）

> **收口 B · P0-2**：休息中 / 离线的陪诊员抢单返回 `2013`，且判定在查询订单之前 ——
> 不会让人拿着「订单不存在（3001）」的错误前提去排查。
>
> **收口 A · P0-1**：订单已被管理员指派给<b>其他</b>陪诊员时（`companion_id` 非空且 ≠ 当前用户），
> 本接口返回 `3003`，message 为「该订单已被管理员指派给其他陪诊员」—— 改派结果不可被
> 不知情的抢单推翻。指派给<b>本人</b>的单正常接（被指派人正是从这里接单的）。

### 请求参数

无（陪诊员 ID 从令牌取）。

### 响应（成功）

```json
{
  "code": 200,
  "message": "接单成功",
  "data": {
    "orderId": 1065,
    "status": "ACCEPTED",
    "statusLabel": "已接单",
    "acceptTime": "2026-09-15 23:26:53"
  }
}
```

### 响应（被抢单）

```json
{
  "code": 3003,
  "message": "手慢了，该订单已被其他陪诊员接单",
  "data": null
}
```

### 错误场景

| code | 场景 |
|---|---|
| 3001 | 订单不存在 |
| 3002 | 当前状态不是 `PENDING`（可能已被别人接走） |
| 3003 | 乐观锁未命中（读到了 `PENDING`，但写的时候 `version` 已变）；或该单已被管理员指派给其他陪诊员（收口 A · P0-1，message 会指明原因） |
| 2003 | 陪诊员资质未通过审核 |
| 2011 | 健康证已过期（V5 · C1） |
| 2013 | 接单状态为「休息中 / 离线」（收口 B · P0-2），切回「可接单」后再抢 |
| 403 | 非 COMPANION 角色 |

### 实现要点

实体上标注 `@Version`（`MybatisPlusConfig` 已注册 `OptimisticLockerInnerInterceptor`），
调 `updateById(entity)`，MyBatis-Plus 生成：

```sql
UPDATE companion_order
SET status = 'ACCEPTED',
    companion_id = ?,
    accept_time = ?,
    version = version + 1
WHERE id = ?
  AND version = ?;      -- 读取时的旧版本号
-- affectedRows == 0 → 说明被抢先，返回 3003
```

- **不要用「先 SELECT 再 UPDATE」的写法**，那样在并发下必然超卖。
- 整个方法加 `@Transactional(rollbackFor = Exception.class)`。
- **实测结论**：50 个并发请求抢同一订单 →
  仅 1 条成功，其余返回 `3002`（读到时已非 PENDING）或 `3003`（乐观锁未命中），
  数据库 `version` 恰好为 `1`，`ACCEPTED` 状态日志恰好 1 条。

---

## 7. 拒单

`POST /api/order/{id}/reject`　权限：COMPANION（且资质 `APPROVED`）

### 请求体

| 字段 | 类型 | 必填 | 约束 | 说明 |
|---|---|---|---|---|
| `reason` | String | ✓ | ≤ 200 字符 | 拒单原因 |

### 响应

```json
{ "code": 200, "message": "已拒单", "data": null }
```

### 错误场景

| code | 场景 |
|---|---|
| 3001 | 订单不存在 |
| 3002 | 订单不是 `PENDING`（已被接走或已取消，拒单没有意义） |
| 409 | 该陪诊员已经拒过这一单 |
| 2003 | 资质未通过 |
| 2011 | 健康证已过期（V5 · C1） |
| 400 | `reason` 留空 |

### 实现要点

- 拒单**不改变订单状态**（仍是 `PENDING`），只是记录一条 `order_reject_log`，
  让该订单不再出现在**这位**陪诊员的大厅里，其他陪诊员照常可见。
- **刻意不写 `order_status_log`**：拒单没有改变订单状态，
  往状态日志里塞一条「状态没变」的记录会把时间线搞乱。
- `order_reject_log` 上有唯一索引 `uk_order_companion`；先查一次是为了给出
  「您已经拒过该订单了」这样的人话提示，而不是让用户看到一个数据库约束异常。
- 一期**没有**「拒单次数上限」或「拒单率风控」的自动处置，只记录数据供运营观察（M9）。

---

## 8. 开始服务

`POST /api/order/{id}/start`　权限：COMPANION（须为本单陪诊员）

### 响应

```json
{
  "code": 200,
  "message": "已开始服务",
  "data": { "status": "IN_SERVICE", "statusLabel": "服务中", "startTime": "2026-09-17 09:10:00" }
}
```

### 错误场景

| code | 场景 |
|---|---|
| 3001 | 订单不存在 |
| 3002 | 当前状态不是 `ACCEPTED` |
| 4003 | 您不是该订单的陪诊员 |
| 2003 | 资质未通过 |
| 2011 | 健康证已过期（V5 · C1） |

### 实现要点

- 条件更新 `WHERE id=? AND status='ACCEPTED' AND companion_id=?`，原子生效。
- **不修改 `version`**（条件更新已保证原子性，且这里的失败不需要区分「被谁抢先」）。
- **未实现**：文档早期设想的「先打过 `DEPART`/`ARRIVE` 打卡才允许开始服务」属于 M5，
  M4 刻意不依赖 M5，以免把两个模块的交付绑死。

---

## 9. 完成服务

`POST /api/order/{id}/complete`　权限：COMPANION（须为本单陪诊员）

### 请求体

| 字段 | 类型 | 必填 | 约束 | 说明 |
|---|---|---|---|---|
| `summary` | String | 否 | ≤ 500 字符 | 服务小结（**只记录过程，不含诊断与用药建议**） |
| `photos` | Array | 否 | ≤ 6 个，每项须为合法 URL | 取药凭证 / 现场照片 URL 列表 |
| `fee` | BigDecimal | 否 | ≥ 0，最多两位小数 | 实际结算服务费（线下结算记录） |

三个字段都可空：陪诊员可能只想先把订单走完、事后补填记录。但一旦填写，就必须合法。

### 合规红线（`3007`）

`summary` 命中「诊断 / 处方 / 用药建议」类表述时**直接拒绝入库**，并把命中的词回给用户：

```
服务小结不能包含「建议服用」这类诊断或用药建议，请改为记录过程
```

词表分三类：诊断结论（`诊断` `确诊` `疑似` `病情判断`）、
开药动作（`处方` `开具` `开药` `配药` `建议服用` `建议使用`）、
用药调整（`换药` `停药` `加量` `减量` `剂量` `服用方法` `用药方案`）。

- 刻意**不含**「药」「医院」「治疗」这类过于宽泛的词 —— 「已协助取药」是完全合法的过程记录。
- 是「命中即拒」而不是「打码后放行」：打码会把「建议服用阿司匹林」变成「建议**阿司匹林」，
  读者仍能猜出原意，拦不住风险却增加维护成本。
- 词表**宁可误拒**：被拒时用户能看到具体命中的词，改写成本很低；
  而漏放一条「建议加量」的代价无法挽回。M7 的评价内容校验应**复用同一个词表**，不要另起一份。

### 响应

```json
{
  "code": 200,
  "message": "服务已完成",
  "data": {
    "status": "COMPLETED",
    "statusLabel": "已完成",
    "finishTime": "2026-09-17 12:05:00",
    "paymentStatus": "UNPAID",
    "paymentStatusLabel": "未结算"
  }
}
```

### 错误场景

| code | 场景 |
|---|---|
| 3001 | 订单不存在 |
| 3002 | 当前状态不是 `IN_SERVICE` |
| 3007 | 服务小结命中诊断 / 用药建议词 |
| 3012 | **本单没有任何「到院」或「完成」打卡**（closure-2026-11 · P0-3），提示「请先完成「到院」打卡再结束服务」 |
| 4003 | 您不是该订单的陪诊员 |
| 400 | 参数校验失败（照片超 6 张 / 金额为负 / 照片 URL 非法） |

### 实现要点

- 完成后**不自动变成 `REVIEWED`**，需家属提交评价后由 M7 触发 `COMPLETED → REVIEWED`。
- 完成后**不自动变成 `SETTLED`**：一期线下结算，`paymentStatus` 如实读库返回，
  不写死 `UNPAID` —— 否则 M9 支持线下回填后写死就是一句谎话。
- `photos` 为空列表时按「没填」处理，存 `null` 而不是 `[]`。
- 完成后家属可调用 `POST /api/medication/plan/from-order/{orderId}` 生成用药计划草稿；
  订单进入 `REVIEWED`（已评价）后**仍可调用**，`CANCELLED` 等服务未完成状态不可
  （见 [05-medication.md §10](./05-medication.md#10-从订单转入用药计划草稿v4--p1-2)）；本接口不改变订单状态。
- **未实现**：完成后的站内信 / WebSocket 推送属于 M8 / M5。
- **留痕前置（closure-2026-11 · P0-3）**：完成服务前必须存在至少一条 `ARRIVE`（到院）
  或 `FINISH`（完成）打卡，否则回 `3012`。**「出发」打卡不算** —— 它证明不了到院，
  凭证链不能断在关键节点。理由：订单一旦完成就<b>再也补不了打卡</b>（打卡要求订单处于
  「已接单」或「服务中」），事后要证明「确实到院了、确实取药了」将没有任何证据。
  校验顺序在**状态预检 → 身份校验 → 合规校验之后、状态写入之前**：
  一张 `PENDING` 单仍然回 `3002`、他人调用仍然回 `4003`、小结含用药建议仍然先回 `3007`。
- **开关**：`nianglin.execution.require-checkin-on-complete`（默认 `true`）。
  关闭时跳过该检查，仅用于历史数据回填与极端场景应急。
  刻意<b>不</b>做「自动补一条 `FINISH` 打卡」：自动补录等于让系统替陪诊员声称他完成了服务，
  与「留痕 = 陪诊员真实动作」的语义冲突 —— 宁可拒绝，也不伪造证据。

---

## 10. 状态流转时间线

`GET /api/order/{id}/timeline`　权限：已登录，且须为该订单相关方

### 响应

```json
{
  "code": 200,
  "message": "操作成功",
  "data": [
    {
      "status": "PENDING",
      "statusLabel": "待接单",
      "operatorName": "张伟",
      "operatorRole": "FAMILY",
      "remark": "下单成功",
      "operateTime": "2026-09-15 23:26:53"
    },
    {
      "status": "ACCEPTED",
      "statusLabel": "已接单",
      "operatorName": "李建军",
      "operatorRole": "COMPANION",
      "remark": "已接单",
      "operateTime": "2026-09-15 23:26:53"
    }
  ]
}
```

### 实现要点

- 数据来源 `order_status_log`，按 `operate_time asc, id asc` 排序。
- **`operatorName` 是写入时定格的快照**，不是实时 JOIN `sys_user`。
  实时查询有两个问题：一是「老婆改过昵称之后，三个月前那笔订单的操作人变成了新昵称」，
  历史记录就不成其为历史；二是操作人账号被删（或陪诊员资质被清）之后，时间线上会出现空白节点。
  陪诊员取资质快照里的真实姓名，其余取昵称，都没有再退到用户名。
- **`fromStatus` 刻意不下发**：前端渲染时间线只需要「这一步是什么状态、谁在什么时候做的、备注是什么」，
  上一步是什么状态是由上一条记录表达出来的。多下发一个字段就等于多一个前端可能渲染错的地方。
- 打卡节点（M5）计划合并进时间线，前端统一渲染。

---

## 11. 家属催单（V3.1 · T3）

`POST /api/order/{id}/urge`　权限：`FAMILY`，且须为**本单下单人**

### 请求体

| 字段 | 类型 | 必填 | 说明 |
|---|---|:--:|---|
| `remark` | String | 否 | 催单备注。写入前过 `ComplianceCheckUtil` 词表（与服务小结同一份，命中返回 `6003`）；留空记默认文案 |

### 响应

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "orderId": 1001,
    "urgeCount": 1,
    "lastUrgeAt": "2026-10-17 10:20:00",
    "nextUrgeAvailableAt": "2026-10-17 10:30:00"
  }
}
```

`nextUrgeAvailableAt` 在「已达次数上限」时为 `null`，前端据此不再显示按钮。

### 错误场景

| code | 触发条件 |
|---|---|
| 3001 | 订单不存在 |
| 3004 | 不是本单下单人（在状态 / 风险判定**之前**返回，且不触碰写库） |
| 6003 | 备注命中医疗建议词表（`CONTENT_SENSITIVE`，与服务小结 `3007` 同一份词表、不同错误码） |
| 3008 | 非 `PENDING`，或履约风险未达「较高（`URGENT`）」 |
| 3009 | 条件更新返回 0 行 —— 冷却期内 / 已达 `urge-max-times` / 并发下已被抢先 |

### 实现要点

- **资格判定与计数自增合并为同一条条件 UPDATE**（`.eq(status, PENDING).ge(risk, URGENT).lt(urge_count, max)` 加上冷却期条件），
  不做「先查后写」。先查后写在两个家属同时点下会双双通过校验、计数只自增一次，
  冷却期形同虚设。
- **`rows = 0` 统一报 3009**，不对外区分「被抢 / 冷却 / 超限」——
  这三种情况对家属是同一件事（现在还催不了），区分开只会泄露并发细节却帮不上忙。
- 只广播给 `auditStatus = APPROVED` **且** `workStatus = AVAILABLE` 的陪诊员：
  推给休息中或离线的人，他接不了单又被打扰，只会更快地关掉接单开关。
- 无可接收人时**不报错、不留半截状态**：订单风险事实已经落库，
  站内信发不出去只影响触达，不影响计数。

---

## 12. 履约详情（V3.1 · T4）

`GET /api/order/{id}/fulfillment`　权限：已登录，且须为该订单相关方

可见性与订单详情**完全一致**（下单家属 / 接单陪诊员 / 就诊老人 / 管理员，其余 `3004`）。
不为履约另写一套可见性规则：同一笔订单出现两套权限规则，迟早会有人在其中一套上漏掉边界。

### 响应

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "orderId": 1001,
    "orderNo": "NL20261017000001",
    "status": "PENDING",
    "statusLabel": "待接单",
    "fulfillmentRisk": "URGENT",
    "fulfillmentRiskLabel": "履约风险较高",
    "waitMinutes": 45,
    "urgeCount": 1,
    "canUrge": true,
    "nextUrgeAvailableAt": "2026-10-17 10:30:00",
    "events": [
      { "eventType": "ORDER_CREATED", "eventLabel": "订单创建", "toRisk": "NORMAL", "toRiskLabel": "正常等待",
        "triggerSource": "SYSTEM", "operatorRole": "SYSTEM", "operateTime": "2026-10-17 09:30:00" },
      { "eventType": "FULFILLMENT_URGENT", "eventLabel": "履约风险升高",
        "fromRisk": "WARNING", "fromRiskLabel": "等待时间较长",
        "toRisk": "URGENT", "toRiskLabel": "履约风险较高",
        "triggerSource": "SYSTEM", "operatorRole": "SYSTEM", "operateTime": "2026-10-17 10:00:00" }
    ]
  }
}
```

### 错误场景

| code | 触发条件 |
|---|---|
| 3001 | 订单不存在 |
| 3004 | 不是该订单的相关方 |

### 实现要点

- **事件流按 `operate_time asc, id asc` 升序**，从「订单创建」到当前。
  排序由两处共同保证：SQL 的 `ORDER BY` 走索引，装配层的 `sorted` 兜住「升序属于这个 VO 的契约」——
  将来有人改了查询条件，时间线的因果顺序不会跟着失效。同秒事件以 `id` 兜底，顺序不跳动。
- **无事件时返回空数组，不返回 `null`**：前端直接 `.length` 即可，不必判空。
- `nextUrgeAvailableAt` 为 `null` 的三种情况：不可催（非待接单 / 风险不足）、
  已达次数上限、**从未催过单**（没有冷却窗口）。
- 中文文案全部由枚举翻译（`FulfillmentRisk#getLabel` / `FulfillmentEventType#labelOf`），装配处不拼串。
- 履约服务本身**不做鉴权**：鉴权归 `OrderService#requireInvolved`。
  这是为了避开循环依赖 —— `OrderService` 建单时要请履约服务登记事件，履约服务不能反过来依赖订单服务。
- **超时也会写事件**（closure-2026-11 · P1-1）：订单超时扫描会写两种新事件 ——
  `ORDER_TIMEOUT`（待接单超时）与 `ORDER_IN_SERVICE_TIMEOUT`（服务中超时），
  两者的 `from_risk` / `to_risk` 都要填（它们确实伴随风险等级变化）。
- **强制完成也会写费用明细**（closure-2026-11 · P0-6）：管理员强制完成时同样调用
  `orderFeeItemService.applyOnComplete(orderId, null)`，把申报服务费落成费用明细并重算 `actual_fee`。
  结算金额取 `COALESCE(actual_fee, fee)`，若强制完成不汇总，陪诊员代垫的挂号费、药费就不进结算 ——
  系统一声不响，陪诊员少收钱。传 `null` 表示「陪诊员可能没申报服务费」，此时不凭空造 0 元明细。

---

## 13. 候选陪诊员推荐（V3.4 · 智能调度 / V3.9 · 六维）

`GET /api/order/{id}/recommend-companions`　权限：**FAMILY**（仅下单家属）

### 请求参数

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `id` | Long | 是 | 订单 ID（路径参数） |
| `limit` | Integer | 否 | 返回条数，默认 10，上限 20；非法值（< 1）落到默认值 |

### 响应

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "orderId": 1001,
    "total": 12,
    "candidates": [
      {
        "companionId": 301,
        "companionName": "李*军",
        "totalScore": 86,
        "regionScore": 100,
        "timeScore": 100,
        "distanceScore": 0,
        "skillScore": 60,
        "ratingScore": 96,
        "affinityScore": 100,
        "reasons": ["同服务区域", "就诊时间在可服务时段内", "服务过该科室 12 单", "您为该老人指定的专属陪诊员"],
        "mismatches": ["超出服务半径"],
        "notes": ["未填写坐标，距离维度记 0"]
      }
    ]
  }
}
```

| 字段 | 说明 |
|---|---|
| `total` | **通过过滤链的候选总数**（不只是返回的 Top N） |
| `candidates` | Top N 候选，按 `totalScore` 降序，同分按 `companionId` 升序 |
| `companionName` | **脱敏姓名**（`李建军` → `李*军`）；**不返回**手机号 / 身份证号 |
| `totalScore` | 加权总分（0–100 整数） |
| `regionScore` / `timeScore` / `distanceScore` / `skillScore` / `ratingScore` / `affinityScore` | 各维度得分（0–100 整数）。`affinityScore` 是 V3.9 新增的**熟识度**：指定为专属 100 / 收藏为常用 70 / 未收藏但服务过该老人 `min(1, N/3)×50` / 都没有 0 |
| `reasons` | **命中理由**（面向人）：只收**得分大于 0**的维度；不允许出现「没有理由的分数」 |
| `mismatches` | **未命中说明**：该维度**得了 0 分**的原因（跨城市 / 超出服务半径 / 未服务过该科室），没有则为空数组 |
| `notes` | **降级说明**（因数据缺失而没算出来的维度），没有则为空数组 |

> **三段不可混**：`reasons` 是加分项，`mismatches` 是「这一维没中」，
> `notes` 是「这一维没法算」。把 `mismatches` 混进 `reasons`，
> 家属会在「推荐理由」里读到「跨城市」—— 那不是理由，是淘汰理由。

### 过滤链（顺序固定、逐级短路）

```
1. 工作状态 = AVAILABLE
2. 资质 = APPROVED
3. 区域匹配（区域码 ∩；缺区域码时回退自由文本包含式）
4. 时段可服务（就诊时间落在可服务时段内；未登记时段 → 降级放行，不淘汰）
5. 档期冲突（该时段已有在手订单）
```

> 「缺资料」与「不匹配」是分开的：只是没填区域码 / 没登记时段的候选人会被**放行并降级**，
> 而不是被淘汰 —— 淘汰一个只是没填资料的人，等于让「资料填得全」变成接单的前提。

### 错误码

| 码 | 含义 | 触发条件 |
|---|---|---|
| 400 | 请求参数错误 | `limit` 非法（落到默认值，不报错）—— 实际不触发 |
| 401 | 未登录 | 无令牌 |
| 403 | 无权限 | 角色不是 `FAMILY` |
| 3001 | 订单不存在 | — |
| 3004 | 无权操作该订单 | **不是自己下的单**（即使是家属角色） |

> ⚠️ **推荐 ≠ 派单**：本接口**不产生任何订单状态变更**，接单权始终在陪诊员手里
> （roadmap 决策 4.4）。界面必须明确标注「推荐仅供参考，最终由陪诊员本人确认接单」。

---

## 四、验收标准（M4）

> 这是 M4 的竞讲交付清单（W7），逐条必须可复现。

| # | 验收项 | 状态 | 验证方式 |
|---|---|:--:|---|
| 1 | **50 并发同时接同一订单 → 只有 1 条成功，`version` 仅 +1** | ✅ | `e2e_order.py` §H（实测 ok=1，`version=1`，接单日志 1 条） |
| 2 | 跳级调用「待接单 → 已完成」→ `3002`，数据库状态不变 | ✅ | `e2e_order.py` D2 / `OrderAccessMatrixTest` 「跳级」用例 |
| 3 | 「已接单」的订单再次调用接单 → `3002` | ✅ | `e2e_order.py` E3 / 矩阵「终态不可回退」 |
| 4 | 非订单归属陪诊员调用「开始服务」→ `4003` | ✅ | `e2e_order.py` E4 / 矩阵 `notAssignedCompanionStartShouldReturn4003` |
| 5 | 分页查询 `page=1&size=10&status=PENDING` 条数与手工核对一致 | ✅ | `e2e_order.py` B12（返回值逐条校验状态） |
| 6 | 状态变更接口抛异常时事务回滚，订单状态与 `order_status_log` 保持一致 | ✅ | `e2e_order.py` E7（合规拒绝后状态仍为 `IN_SERVICE`）、G2（越权取消未落库） |
| 7 | FAMILY 下单 → COMPANION 接单 → 开始 → 完成，全流程可跑通 | ✅ | `e2e_order.py` A1 → E1 → E5 → E8，E13 校验 4 段状态日志 |
| 8 | ELDER 账号调用创建订单接口 → `403` | ✅ | `e2e_order.py` I1 / 矩阵「老人只读」参数化用例 |
| 9 | `/doc.html` 中订单模块 10 个接口齐全，含请求 / 响应示例 | ✅ | `OrderController` 10 个方法均带 `@Operation` |
| 10 | 就诊时间早于当前时间 → `3005` | ✅ | `e2e_order.py` A7 / 矩阵 `createWithPastVisitTimeShouldReturn3005` |
| 11 | 服务小结含诊断 / 用药建议 → `3007`，且状态不变 | ✅ | `e2e_order.py` E6 + E7 |
| 12 | 拒单不改变订单状态，且不再出现在该陪诊员的大厅 | ✅ | `e2e_order.py` F2 / F5 / F6 |
| 13 | 非相关方读详情 / 时间线 → `3004` | ✅ | `e2e_order.py` B5 / B6 / B8 / B12 / B15 |
| 14 | 列表不泄露地址、备注与内部 ID | ✅ | `e2e_order.py` B11 |

### 实测记录（2026-09-15）

| 层 | 命令 | 结果 |
|---|---|---|
| 单元测试（Mockito） | `mvn test -Dtest=OrderServiceTest` | **48/48** |
| 全量测试 | `mvn test` | **243/243，BUILD SUCCESS** |
| 归属 / 状态机矩阵 | `OrderAccessMatrixTest`（真实 JWT + 真库） | **51/51** |
| 端到端（真实 HTTP 打 8080） | `python backend/sql/tools/e2e_order.py` | **78/78** |
| 回归 · M2 | `python backend/sql/tools/e2e_auth.py` | **40/40** |
| 回归 · M3 | `python backend/sql/tools/e2e_user_profile.py` | **86/86** |

---

## 五、已知限制

> 本节分两段：**仍成立的限制**（当前系统边界）与**已解决的限制**（保留标注，便于读者看到演进）。
> 引用规模数字前先跑 `python tools/repo_metrics.py` 现取，不要手抄。

### 5.1 仍成立的限制

| # | 限制 | 影响 | 后续计划 |
|---|---|---|---|
| 1 | 大厅的 `area` 是地址文本模糊匹配，不是地理筛选 | 「美兰区」能否筛到取决于家属写全了地址 | 一期用文字地址替代地图导航的直接后果，不计划改为地理筛选（ADR-0022 只放开渲染，未放开检索） |
| 2 | 拒单无风控：不限制次数、不计算拒单率，只记录 | 陪诊员可以无限拒单 | 未排期 |
| 3 | 取消 / 纠纷原因只做长度校验，不做内容合规校验 | 合规词表目前只用在服务小结上 | 未排期 |
| 4 | 大厅支持 `RECOMMEND` / `DISTANCE` / `TIME_MATCH`，`INCOME` 仍返回 `400` | 无真实结算金额口径前的刻意限制（错误消息有专门人话提示） | 待结算口径稳定后评估 |

### 5.2 订单超时闭环（P1-1，自动取消默认关闭）

定时任务每 10 分钟扫一轮（`OrderTimeoutScheduler`，Redis 锁粒度 = 本轮）：

- `PENDING` 单的就诊时间过去超过 `nianglin.order.pending-timeout-hours`（默认 2 小时）
  仍无人接单 → **只标记**：风险升到「需要人工介入」、写事件 `ORDER_TIMEOUT`、通知家属；
- `IN_SERVICE` 单进入服务中超过 `nianglin.order.in-service-timeout-hours`（默认 12 小时）
  仍未完成 → 风险升到 `URGENT`、写事件 `ORDER_IN_SERVICE_TIMEOUT`、通知家属，
  **不改订单状态**（医院排队也可能超时，系统无权替人判断服务是否结束）；
- **自动取消是独立开关** `nianglin.order.pending-auto-cancel`（默认 `false`）：
  打开后 `PENDING` 超时单会被强制取消，取消原因写明「就诊时间已过且无人接单，系统自动取消」。
  默认关闭是刻意的 —— 误伤「家属其实还想等服务」的订单，代价高于「多挂一会儿」。

⚠️ **已知冲突**：履约风险中心的候选集只含 `PENDING`（V3.1 口径），所以**服务中超时**的单虽然升了风险，
却不会出现在风险中心列表里，管理员只能从履约事件与家属反馈看到它。

### 5.3 取消不清理任何下游数据（ADR-0023）

订单进入 `CANCELLED` 后，打卡记录、轨迹点、聊天消息、附件、站内信**一律保留**，
数据库也不引入 `ON DELETE CASCADE`。取消常常是纠纷的结果或起点 ——
删掉过程数据等于让管理员在没有证据的情况下仲裁；陪诊员已到院打卡的记录是他的劳动凭证。
将来若要「真删」，必须走独立的数据生命周期策略（归档）并另立 ADR。

### 5.4 下单幂等键需前端配合（P2-4）

服务端已支持 `POST /api/order` 的可选请求头 `X-Idempotency-Key`（≤ 64 字符）：
同一个键重复提交返回**同一笔订单**（Redis `SET NX` + 结果缓存，TTL 10 分钟），
抢不到锁且结果未就绪时回 `409`（第一次还在处理中）。
**不传 = 不做幂等**（老客户端行为不变）；Redis 不可用时**放行**（缓存故障不该阻断下单）。
前端自动生成幂等键的工单尚未开工（规格 Out of Scope）。

### 5.5 已解决的限制（保留标注）

| 原限制 | 状态 | 解决位置 |
|---|---|---|
| 管理员强制改终态未实现（M9） | ✅ 已解决 | `AdminServiceImpl#arbitrate` + `OrderTransitionServiceImpl#forceTerminal`，见 §12 与 [08-admin.md](./08-admin.md) 仲裁一节 |
| 站内信 / WebSocket 推送未实现（M8 / M5） | ✅ 已解决 | `MessageService` 模板消息 + `MessageSseHub` SSE + STOMP 进度通道，见 [07-message.md](./07-message.md)（SSE 不补投，断线靠客户端调 `unread-count` 对齐） |
| `version` 只在接单时递增 | ✅ 已解决 | 状态流转统一走 `OrderTransitionService#transition`（`updateById` + `@Version`），见 [ADR-0010](../adr/0010-order-state-transition-single-entry.md) |
| 订单没有超时闭环 | ✅ 已解决 | 见本节 §5.2（P1-1）；自动取消默认关闭 |

---

## 六、变更记录

| 版本 | 日期 | 变更内容 | 变更人 |
|---|---|---|---|
| v0.1.0 | 2026-09-15 | 骨架阶段初版：接口与状态机设计 | — |
| v1.0.0 | 2026-09-15 | 按 M4 实测口径重写：三套 VO 口径表、安全边界三段式、判断顺序说明、两种并发写入策略、`version` 不对外返回、拒单单列一节、已知限制汇总、验收打勾与实测记录 | — |
| v1.1.0 | 2026-09-28 | 新增「费用明细」（ADR-0009）：`POST/GET /api/order/{id}/fee-items`，`actual_fee` 降级为明细 SUM 的汇总缓存 | — |
| v1.1.1 | 2026-09-29 | `serviceTotal` 口径修订（E2E 审计 P2-1）：无 SERVICE 明细时回落到订单申报服务费，与详情页服务费展示一致 | — |
| v1.1.2 | 2026-10-15 | 汇总口径收口（评审 P2）：`serviceTotal` 判据由「SERVICE 求和是否为 0」改为「是否存在 SERVICE 明细」（`0.00` 明细不再被误判成未录入）；`total` 与 `actual_fee` 统一由同一处口径算出，消除同一单两个总价 | — |
| v1.2.0 | 2026-10-20 | V3.4 智能调度：新增「§13 候选陪诊员推荐」（`GET /api/order/{id}/recommend-companions`，仅下单家属，他人 `3004`）；大厅排序开放 `DISTANCE` / `TIME_MATCH`（`INCOME` 仍 `400`） | — |
| v1.3.0 | 2026-10-21 | 候选可解释性拆三段（评审发现）：新增 `mismatches` 字段承载「该维度得 0 分」的原因（跨城市 / 超出服务半径），`reasons` 收窄为「得分大于 0 的命中理由」；`notes`（降级说明）语义不变 | — |
| v1.7.0 | 2026-11-28 | **closure-2026-11 · P2-5 取消保留下游**（澄清单，不改业务逻辑）：在 `OrderServiceImpl#cancel` 与 `OrderTransitionServiceImpl#forceTerminal` 补「取消不清理下游：见 ADR-0023」注释；新增 `CancelRetainsDownstreamTest` 锁住「取消后打卡记录仍可查」「取消不删除任何打卡记录」；文档补明取消后打卡 / 轨迹 / 聊天 / 附件 / 站内信一律保留 | — |
| v1.6.0 | 2026-11-28 | **closure-2026-11 · P2-4 幂等键**：`POST /api/order` 支持可选请求头 `X-Idempotency-Key`（≤ 64 字符），同键重复提交返回同一笔订单（Redis `SET NX` + 结果缓存，TTL 10 分钟；抢不到锁且结果未就绪回 409）；Redis 不可用时放行；不传键则行为不变。聊天侧 `clientMsgId`（≤ 64 字符）+ 唯一键 `uk_order_sender_client_msg`（V17 迁移），重复提交回查已存在那条并原样返回 | — |
| v1.5.0 | 2026-11-28 | **closure-2026-11 · P1-1 订单超时闭环**：新增定时任务 `OrderTimeoutScheduler`（每 10 分钟一轮，Redis 锁粒度 = 本轮，异常自接住）；`PENDING` 超时**只标记**（风险升 `MANUAL_REQUIRED` + 事件 `ORDER_TIMEOUT` + 通知家属），自动取消是独立开关 `nianglin.order.pending-auto-cancel` 且默认关闭；`IN_SERVICE` 超时只升风险到 `URGENT`（事件 `ORDER_IN_SERVICE_TIMEOUT`），**不改订单状态**。新增站内信类型 `ORDER_TIMEOUT`；订单状态机新增「系统身份强制终态」入口（操作人记 `SYSTEM`，不冒充管理员） | — |
| v1.4.0 | 2026-11-28 | **closure-2026-11 · P0-1 改派语义**：拒单后**清空接单人**（§7）——被指派人拒单后该单回到「无指派」，可再次改派，不再出现「这张单永远改派不了、且一直挂在他名下」；改派前置条件放宽为「仍是 `PENDING`」、改派时递增 `version`、事件备注留「从谁改到谁」。详见 [08-admin.md §16](./08-admin.md)。同批还改了 §9 完成服务（新增 `3012` 打卡留痕前置）与 §12 履约详情（强制完成也写费用明细） | — |
| v1.8.0 | 2026-12-01 | **V3.9 熟识度第六维**：匹配引擎由五维升为六维，新增 `affinity`（权重 0.10，`skill` 0.15→0.10、`rating` 0.10→0.05，区域/时间/距离不让位）；候选响应新增 `affinityScore`；「排序实现」权重表与「权重之和必须等于 1」同步改六项。数据源 = 收藏表 + 现算的订单历史（不落第二份真源）；两个方向共用同一引擎、同一对主体必须同分，但大厅侧不回显。详见 [ADR-0026](../adr/0026-favorite-companion-affinity.md) 与 [02-elder-family.md §14](./02-elder-family.md) | — |