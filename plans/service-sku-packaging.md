# 计划 · 多场景服务 SKU / 套餐化（代办类轻量服务）

> 状态：**设计树已走完（第一–六轮全部定案）** · 等待评审确认后进入实施
> 落地遵循：先 `docs/api/03-order.md` 正式契约 → 后端 → 前端 → 文档（`docs/agents/api-first.md`）。
> 决策记录将落 `docs/adr/0025-service-sku-packaging.md`（编号已核为空闲，F18）。

---

## Context

现状只有「标准陪诊 + 两档定价」，且定价规则写在后端常量里：

- `OrderServiceImpl.java:151-158`：`BASE_FEE=128.00` / `OFF_HOURS_EXTRA=30.00` / `NIGHT_START_HOUR=18` / `NIGHT_END_HOUR=8`
- `OrderServiceImpl#resolveFee(given, visitTime)`（`:1532`）：周末或夜间 +30
- 前端镜像 `frontend/src/constants/hospitals.js:156-168` 的 `estimateFee()` —— 文件注释自己标了 P1：「一致靠人肉维持」
- 订单表**没有任何服务类型字段**（`backend/sql/V1__init_schema.sql:294-336`）

目标：把「代办类」做成可独立下单的轻量服务，复用现有订单状态机（6 态不改）。

## 第一轮定案（已确认）

| # | 决策 | 结论 |
|---|---|---|
| D1 | 范围 | **演示级最小闭环**：2~3 个代办 SKU 可下单；但**数据模型按完整商品化形状**建表（价格 / 时长 / 必填节点集可配），管理端配置页推迟 |
| D2 | SKU 清单 | **6 个**：全程陪诊 `ESCORT` / 半程陪同 `HALF` / 短时陪诊 `SHORT` / 代取报告 `PICKUP_REPORT` / 代取药 `PICKUP_MEDICINE` / 代送资料 `DELIVER_DOC`。**明确不做「代问诊」「手术陪同」**（红线 1 + 无结算口径），并把「不做及原因」写进 README 与 PRD |
| D3 | 履约模型 | **SKU 自带「必填节点集」**：`requireCheckinProof` 从硬编码 `ARRIVE+FINISH`（`OrderServiceImpl.java:952-971`）改为读 SKU 的 `required_nodes`；`ProgressVO` 百分比按节点集算。**不新增打卡节点**（6 个都发生在院内，`ARRIVE` 文案在代办场景依旧成立），`order_checkin` 表不动 |
| D4 | 数据模型 | 新表 `service_sku`（`sku_code / name / base_price / off_hours_extra / duration_minutes / required_nodes / requires_department / status / sort_no`）+ `companion_order` 加 `service_sku_id` 与冗余快照列 `service_type`。**下单瞬间把价格快照进 `fee`**，管理员改价不影响历史订单 |
| D5 | 计价 | `fee = sku.base_price + (周末或夜间 ? sku.off_hours_extra : 0)`；`off_hours_extra` 可配 0（代办类）。**新增后端报价接口**，前端 `estimateFee` 删除，改只显示后端给的数 |
| D6 | 套餐化 | **本期不做一单多 SKU**。加项走已有费用明细（ADR-0009 的 `ADVANCE`/`SERVICE`），组合套餐进二期，理由写明「与单一主状态机冲突」 |

## 第二轮定案（已确认）

| # | 决策 | 结论 |
|---|---|---|
| D7 | `department` | `V19` 把列改为可空；`requires_department` 由 SKU 决定，代办类写**真 `NULL`**（不写 `''`，避免「没填」与「填了空」在 SQL 里合一） |
| D8 | 大厅「高额」阈值 | 搬到 `OperationParam` + `sys_dict.OPS_PARAM`（已有机制、管理端可调、热生效），前端不再持有数字 |
| D9 | SKU 资质门槛 | **不区分**：所有 APPROVED + 健康证有效 + 可接单的陪诊员都能接所有 SKU；将来若需区分，落点在 `SkillMatchRule` 而非新增准入闸门 |
| D10 | `required_nodes` 形状 | **逗号分隔 `VARCHAR(100)`**，如 `DEPART,ARRIVE,FINISH`；解析失败天然抛业务异常，与 `OrderServiceImpl#parseStatuses` 同构。不用 JSON 列（实体里是 String，取出来还得再解一次并处理解析失败） |
| D11 | 存量回填 | `V19` 里全量 `UPDATE companion_order SET service_type='ESCORT'`（事实依据：一期只有标准陪诊），不留 NULL 让代码猜 |
| D12 | 短时陪诊计价 | `SHORT` 固定价（`78.00`），**不做超时自动加价**；超时补偿走 `order_fee_item.SERVICE` 明细（ADR-0009 已支持），页面加一句「超时部分按费用明细另记，线下结算」 |

## 第三轮定案（已确认）

| # | 决策 | 结论 |
|---|---|---|
| D13 | 指标口径 | 不新增按 SKU 分组的 key。`elder.visit.order_count` 公式不变（全部 SKU 都算一次服务），**中文名从「就医次数」改为「服务次数」**；不升 `caliberVersion`（公式未变，与 v1.5 先例一致）。按 SKU 分组指标等管理端 SKU 筛选落地再加 |
| D14 | E2E 落点 | 新建 `frontend/e2e/specs/27-service-sku.spec.js`（横跨家属下单 / 陪诊员打卡 / 大厅筛选三个角色面）；在 `FRONTEND_CONTRACT.md` §13.2 的 spec 清单加一行 |
| D15 | 改价联动 | **先删数字再做门禁**：README / landing / FAQ 里的 `128/158` 改为「以下单页实时报价为准」；仅在 `@Schema example` 与代码注释这类必须写数字的地方，用 `gate_check.py --only price-parity` 守住「文档/示例价格 ⊆ 后端 SKU 价格集合」 |
| D16 | ADR 形状 | 一份 `docs/adr/0025-service-sku-packaging.md`，正文分「§决策一 商品化模型」「§决策二 必填节点集」两节；「后果」里写明「若节点集要按订单单独配置而非按 SKU，需另开 ADR」 |

## 第四轮定案（已确认）

| # | 决策 | 结论 |
|---|---|---|
| D17 | SKU 终稿（6 个，直接进 `V19` 种子） | 见下表。名称与价格即契约，后续调价走新迁移 + `service_sku` 行更新（不重写 `V19`） |
| D18 | 旧 `sys_dict.SERVICE_TYPE` 处置 | 三条旧种子（`ESCORT`/`HALF`/`GUIDE`）**保留但停用**（`status=0`），`GUIDE` 并入 `HALF` 语义、不再单独开 SKU；理由是 `gen_seed.py:332` 是 `V2` 生成器的字面量清单，而 `V2` 已被 checksum 冻结（F17） |

## 第五轮定案（已确认）

| # | 决策 | 结论 |
|---|---|---|
| D19 | SKU 选择位置 | 放 **step1**（「选择就诊人与服务类型」）；`NlStepHeader` 默认文案同步改；**不新增路由与页面编号**，`page-codes` 门禁零改动 |
| D20 | 代办类「目的地」 | 复用 `address`（说明改为「服务地址」），坐标仍必填，**距离阈值按 SKU 配**：`service_sku.checkin_max_distance_meters`（陪诊类 2000 / 代办类 5000），替代 `ExecutionServiceImpl` 的全局 `@Value` |
| D21 | `hospital` 必填 | 新增 `requires_hospital`：`DELIVER_DOC` 可空，`PICKUP_REPORT`/`PICKUP_MEDICINE` 必填（取报告/取药天然需要知道是哪个医院）；`V19` 把 `hospital` 改可空 |

## 第六轮定案（已确认）

| # | 决策 | 结论 |
|---|---|---|
| D22 | `service_sku` 的删除语义 | **不加 `deleted` 列（不继承 `BaseEntity`）**，停用统一走 `status`（0/1）。理由：`BaseEntity` 的 `@TableLogic` + 全局 `logic-delete-field: deleted` 会让「已停用」和「已删除」成为两个入口，而 SKU 一旦被历史订单引用就**不能**被逻辑删除（快照虽在，但 `service_sku_id` 关联会指向一条查不到的行）。`service_sku` 改用自带审计列（`create_time`/`update_time`），在类注释里写明「本表刻意不使用逻辑删除」；与 `sys_dict` 的 `status` 口径同构 |
| D23 | `V19` DDL 清单 | 共 **1 新建表 + 6 处变更**：① 新建 `service_sku`（9 列 + `uk_sku_code`）；② `companion_order` 加 `service_sku_id BIGINT NULL`；③ 加 `service_type VARCHAR(20) NOT NULL DEFAULT 'ESCORT'`（回填同值）；④ `idx_service_sku` 索引；⑤ `department` 改 `NULL`；⑥ `hospital` 改 `NULL`；⑦ 6 条 SKU 种子 + 停用 3 条旧字典 + 存量订单回填 `service_type='ESCORT'` |
| D24 | `gen_seed.py` 同步 | 停用旧 `SERVICE_TYPE` 字典项**必须同时改生成器**（`gen_seed.py:332` 的字面量清单）并在 `V19` 里执行一次；只改库不改生成器 = 重跑 `gen_seed.py` 就复发 |

#### D17 · SKU 终稿

| `sku_code` | 中文名 | `base_price` | `off_hours_extra` | `duration_minutes` | `required_nodes` | `requires_department` |
|---|---|---|---|---|---|---|
| `ESCORT` | 全程陪诊 | 128.00 | 30.00 | 240 | `DEPART,ARRIVE,IN_CONSULT,TAKE_MEDICINE,LEAVE,FINISH` | 1 |
| `HALF` | 半程陪同 | 98.00 | 30.00 | 120 | `DEPART,ARRIVE,IN_CONSULT,LEAVE,FINISH` | 1 |
| `SHORT` | 短时陪诊 | 78.00 | 30.00 | 120 | `DEPART,ARRIVE,IN_CONSULT,FINISH` | 1 |
| `PICKUP_REPORT` | 代取报告 | 68.00 | 0.00 | 90 | `DEPART,ARRIVE,FINISH` | 0 |
| `PICKUP_MEDICINE` | 代取药 | 88.00 | 0.00 | 90 | `DEPART,ARRIVE,FINISH` | 0 |
| `DELIVER_DOC` | 代送资料 | 58.00 | 0.00 | 60 | `DEPART,ARRIVE,FINISH` | 0 |

另两列（D20 / D21 引入，不在上表以便对齐）：

| 列 | 类型 | 取值 |
|---|---|---|
| `checkin_max_distance_meters` | INT | 陪诊类 2000 / 代办类 5000 |
| `requires_hospital` | TINYINT | 仅 `DELIVER_DOC` = 0，其余 1 |

> 代办类 `off_hours_extra = 0`：本质是「跑腿服务」，夜间或周末不额外加价；`IN_CONSULT` 不出现在代办节点集（代办本就不存在就诊行为）。

---

### 关键设计取舍（D3 的语义，落地时别改错）

`required_nodes` 是**必须集，不是白名单**：

- 「必填」= 完结订单前这几个节点必须存在（替代现在硬编码的 `ARRIVE`+`FINISH`）
- 6 个节点依旧都能打（`ExecutionServiceImpl` 的「不回退」规则 `:180-190` 一行不改），只是不必都打
- 对照 SKU：`ESCORT` = 全 6 个；`HALF`/`SHORT` = 跳 `TAKE_MEDICINE`；代办类 = `DEPART+ARRIVE+FINISH`

## 已核实的事实（出处，供复核）

| # | 事实 | 出处 |
|---|---|---|
| F1 | `sys_dict` 已有 `SERVICE_TYPE` 且种了 `ESCORT/HALF/GUIDE`，**但全库没有一行代码读它** | `backend/sql/V2__seed_data.sql:221-223`；`grep -rn SERVICE_TYPE backend/src/main` 仅命中 `entity/SysDict.java` 的 Javadoc |
| F2 | **不存在字典查询接口**；前端医院/科室是硬编码镜像 | `frontend/src/views/family/order-step2.vue:17` |
| F3 | 状态机 6 态固定，`CANCELLED` 仅管理员强制 | `constant/OrderStatus.java:39-80` |
| F4 | 打卡 6 节点，顺序值落库 `node_sort`，禁止回退；跳过某节点本来就被允许 | `constant/CheckinNode.java:27-38`；`ExecutionServiceImpl.java:180-190` |
| F5 | 完成服务强制要求 `ARRIVE`+`FINISH` 打卡（开关默认开） | `OrderServiceImpl.java:952-971` |
| F6 | `department` 与 `address` 在 DTO 都是 `@NotBlank`，DB 列 `department ... NOT NULL` | `dto/OrderCreateDTO.java:58-73`；`V1__init_schema.sql:301` |
| F7 | 「服务能力」维度按 `department` 统计；科室为空时**降级记 0 不淘汰** | `service/support/matching/SkillMatchRule.java:40-52`；`MatchingMapper.java:81-87` 已过滤 `department <> ''` |
| F8 | 大厅「高额 ≥150」写死在前端，按 `fee` 过滤 | `frontend/src/views/companion/hall.vue:56-59,150-160` |
| F9 | 运营参数已有可在线调参机制（`sys_dict.OPS_PARAM` + 管理端接口 + 热生效） | `constant/OperationParam.java`；`controller/admin/OperationParamController.java` |
| F10 | 费用明细 `ADVANCE`/`SERVICE` 分账，`fee`/`actual_fee` 是汇总缓存 | ADR-0009；`backend/sql/V4__order_fee_item.sql` |
| F11 | 库级 CHECK 只覆盖「被代码按枚举分支处理」的列，**刻意不覆盖自由字典列** | `backend/sql/V14__check_constraints.sql:1-30` 口径说明 |
| F12 | 打卡节点在**前端也硬编码一份**（含中文文案） | `frontend/src/views/companion/execute.vue:47-54` |
| F13 | 价格数字散布 5 处文案/知识库：`README.md:36`、`landing/index.html:15,386,456-457`、`ai-service/knowledge/faq.json:24-25`、`OrderCreateDTO:90`、`AssistantChatVO:29` | 见各文件 |
| F14 | 指标字典有「人读面 ↔ 机器面」CI 门禁，比 key 集合与「数据来源」列 | `tools/check_metric_dict_parity.py`（头部注释写明为什么不做逐字相等） |
| F15 | 页面编号门禁：`routes.js` 的 `meta.code` ↔ `docs/design/design.md` 双向 | `tools/ai_flow/gate_check.py --only page-codes` |
| F16 | `docs/db/*` 由 `backend/sql/tools/gen_db_docs.py` 从 DDL 生成，禁止手改 | `docs/db/README.md` 首段 |
| F17 | 迁移已到 `V18`，V1–V3 冻结（checksum 校验） | `backend/sql/` + AGENTS §0.2 |
| F18 | **ADR 编号 0025 空闲**：`docs/adr/` 最大为 `0024-oss-file-storage.md`，全库 grep 无 `0025` 引用 | 已核（2026-11-28） |
| F19 | 新建带 `@TableName` 的实体必须在 `test/.../support/MybatisLambdaCache.ENTITY_CLASSES` 登记，否则**纯 Mockito 单测单独跑红、全量跑绿** | `docs/agents/testing.md` §6.2b |
| F20 | E2E 常量里的打卡节点也有一份，注释写「可跳过」 | `frontend/e2e/helpers/constants.js:14-15` |
| F21 | 现有 E2E **没有**任何「费用数字」断言（`04-family-order` / `15-fulfillment` 全无 fee 断言）—— 改价不会让现有用例红 | `grep -rn "128\|158\|fee" frontend/e2e/specs/*.spec.js` |
| F22 | 指标字典的 key 双向校验依赖 `backend/src/main/resources/metrics/metric-dictionary.yml`（机器面）+ `MetricCalculatorRegistry`；新增 key 要三处联动 | `tools/check_metric_dict_parity.py` 头部注释 |

## Approach

一单一 SKU 的轻量商品化：`service_sku` 表是真源，订单只存**快照**（`service_sku_id` + `service_type` + 落库的 `fee`），
报价由后端算，前端不再持有任何价格公式。

```
下单：选 SKU → 后端 quote（base_price + 时段加价）→ 提交（不传 fee）→ doCreate 快照 price 进 fee
履约：SKU.required_nodes 决定「完结前必须打哪些卡」；6 节点仍可全打
计价：fee = sku.base_price + (周末||夜间 ? sku.off_hours_extra : 0)
```

## Files to modify

**数据库**
- `backend/sql/V19__service_sku.sql`（新，D23 清单）：
  1. 建 `service_sku`（`id / sku_code / name / base_price / off_hours_extra / duration_minutes / required_nodes / requires_department / requires_hospital / checkin_max_distance_meters / status / sort_no / create_time / update_time`，**无 `deleted`**，D22）
  2. `companion_order` + `service_sku_id BIGINT NULL`、+ `service_type VARCHAR(20) NOT NULL DEFAULT 'ESCORT'`
  3. `companion_order` + `KEY idx_service_sku (service_sku_id)`
  4. `companion_order.department` → `NULL`；`companion_order.hospital` → `NULL`
  5. 6 条 SKU 种子（D17 表）+ 停用 `sys_dict.SERVICE_TYPE` 三条旧项（D18）
  6. `UPDATE companion_order SET service_type='ESCORT'`（D11）
- `backend/sql/tools/gen_seed.py:332`：同步停用旧 `SERVICE_TYPE` 清单（D24），否则重生成即复发

**后端**
- `entity/ServiceSku.java`、`mapper/ServiceSkuMapper.java`（走 `gen_entity.py`，**实体不 extends `BaseEntity`**，D22）
- `constant/ServiceSkuCode.java`（新）：6 个 SKU 的 code / 默认节点集 / 是否需科室 / 是否需医院
- `service/ServiceSkuService.java` + `impl/ServiceSkuServiceImpl.java`（列表 + 报价 + `requiredNodes` 解析）
- `controller/order/OrderController.java`：+ `GET /api/order/skus`、`GET /api/order/quote`
- `dto/OrderCreateDTO.java`：+ `serviceSkuId`；`department` / `hospital` 的 `@NotBlank` 改为**服务端按 SKU 判定**（D7 / D21）
- `dto/OrderQuoteQuery.java`、`vo/ServiceSkuVO.java`、`vo/OrderQuoteVO.java`（新）
- `service/impl/OrderServiceImpl.java`：`doCreate` 快照 SKU 与价格；`resolveFee` 改按 SKU（保留 128/158 族兜底）；`requireCheckinProof` 读 `required_nodes`
- `service/impl/ExecutionServiceImpl.java`：距离阈值从全局 `@Value`（`:134`）改为**读订单 SKU 的 `checkin_max_distance_meters`**（D20）
- `vo/OrderVO.java`：+ `serviceType` / `serviceTypeLabel`；`vo/ProgressVO.java`：百分比按节点集
- `constant/OperationParam.java` + `OperationParamServiceImpl`：新增「大厅高额阈值」参数项（D8）
- `common/ResultCode.java`：仅 SKU 不存在新增一个（`3013`），其余复用 `3012`
- `test/.../support/MybatisLambdaCache.ENTITY_CLASSES`：登记 `ServiceSku`（F19，漏了会假绿）

**前端**
- `api/order.js`：+ `listServiceSku()` / `quoteOrder()`
- `constants/hospitals.js`：**删除** `FEE_BASE` / `FEE_OFF_HOURS_EXTRA` / `NIGHT_*` / `estimateFee`（D5）
- `components/NlStepHeader.vue`：默认 steps 文案改为「选择就诊人与服务类型 / 选择医院·时间 / 确认订单」（D19）
- `views/family/order-step1.vue`：加服务类型选择卡（D19）；`order-step2.vue`：科室按 SKU 条件显示 + 报价走后端；`order-step3.vue`：展示 SKU 与后端报价 + 超时口径说明（D12）
- `store/modules/orderDraft.js`：草稿存 SKU
- `views/companion/execute.vue`：节点集驱动（`NODE_KEYS` 改为后端给的节点集）
- `views/companion/hall.vue`：高额阈值来源改后端（D8）；卡片显示服务类型
- `views/family/order-detail.vue` / `order-list.vue` / `companion/order-list.vue`：显示服务类型 chip
- `e2e/helpers/constants.js:14-15`：节点集注释与 `27-service-sku.spec.js` 对齐

**文档与数据**
- `docs/api/03-order.md`（端点表 + §1 请求体 + 新增两节）、`docs/api/README.md`（新错误码 `3013`）
- `docs/adr/0025-service-sku-packaging.md`（D16：§决策一 商品化模型 / §决策二 必填节点集）
- `docs/db/{README,01-ER图,02-数据字典,03-索引设计与EXPLAIN,04-种子数据说明}.md`（跑 `gen_db_docs.py`，不手改，F16）
- `docs/design/design.md`：M-07 描述（加服务类型）；**不新增页面编号**（D19）
- `docs/spec/metric-dictionary.md`：`elder.visit.order_count` 中文名「就医次数」→「服务次数」+ 一段口径说明（D13）；同步 `backend/src/main/resources/metrics/metric-dictionary.yml` 的 `name`
- 删除具体价格数字：`README.md:36`、`frontend/public/landing/index.html:15,386,456-457`、`ai-service/knowledge/faq.json:24-25`（改指报价接口，锚点仍指向 `03-order.md` 真实小节）
- `tools/ai_flow/gate_check.py`：新增 `--only price-parity`（D15）
- `docs/agents/FRONTEND_CONTRACT.md` §13.2：spec 清单加 `27-service-sku`（D14）
- `GLOSSARY.md`（「服务 SKU」「代办服务」词条）、`CHANGELOG.md`

## Reuse

| 复用 | 位置 |
|---|---|
| 状态流转唯一入口 | `OrderTransitionService`（ADR-0010）—— 本改动**不碰**它 |
| 归属校验 | `OrderService#requireInvolved` |
| 定价收口点 | `OrderServiceImpl#resolveFee`（唯一，改这里不影响别处） |
| 费用分账 | `OrderFeeItemService#totalsOf`（ADR-0009，读/写同源） |
| 在线调参 | `OperationParam` + `sys_dict.OPS_PARAM`（大厅阈值可走这条） |
| 实体/文档生成 | `backend/sql/tools/gen_entity.py`、`gen_db_docs.py` |
| 报价归一 | `BigDecimal#setScale(2, HALF_UP)`（与 `resolveFee` 现状一致） |

## Steps

- [x] 1. `docs/adr/0025-service-sku-packaging.md`（D16 形状）+ `docs/api/03-order.md` 契约（先文档，`docs/agents/api-first.md`）
- [x] 2. `V19__service_sku.sql`（D23 六项）+ `gen_seed.py:332` 同步（D24）
- [x] 3. `gen_entity.py` 生成 `ServiceSku` / `ServiceSkuMapper`（**不 extends `BaseEntity`**）+ `MybatisLambdaCache.ENTITY_CLASSES` 登记（F19）+ `gen_db_docs.py`
- [x] 4. `ServiceSkuCode` / `ServiceSkuService` / `GET /api/order/skus` / `GET /api/order/quote`
- [x] 5. `resolveFee` 改按 SKU；`doCreate` 快照 `service_sku_id` / `service_type` / `fee`
- [x] 6. `requireCheckinProof` 读 `required_nodes`；`ProgressVO` 按节点集算百分比；`ExecutionServiceImpl` 距离阈值按 SKU（D20）
- [x] 7. `department` / `hospital` 改为服务端按 SKU 校验（D7 / D21）；`OrderVO` 三套口径补 `serviceType`
- [x] 8. 大厅高额阈值进 `OperationParam`（D8）
- [x] 9. 前端：`NlStepHeader` 文案、step1 服务类型卡、删 `estimateFee`、step2/step3 接报价、`execute.vue` 节点集、`hall.vue` 阈值、三处列表 chip
- [x] 10. 指标字典中文名（D13）；删除文档/landing/FAQ 里的价格数字（D15）
- [x] 11. `gate_check.py --only price-parity`（D15）+ `FRONTEND_CONTRACT.md` §13.2 加 `27-service-sku`（D14）
- [x] 12. 新建 `frontend/e2e/specs/27-service-sku.spec.js`（下单 / 打卡节点集 / 大厅筛选三面）
- [x] 13. 静态门禁 + 测试（见 Verification）

## Verification

- `python tools/ai_flow/gate_check.py`（八项全跑）—— 重点 `error-codes` / `page-codes` / `metric-dict` / `faq`
- `python tools/scan_bad_chars.py`；`python -m unittest tools.test_scan_bad_chars`
- `cd backend && mvn -B verify`
- `cd frontend && pnpm run lint:check && pnpm run test`
- `python tools/check_faq_anchors.py`（改了 faq.json）
- `cd frontend && pnpm exec playwright test e2e/specs/04-family-order.spec.js e2e/specs/05-companion.spec.js e2e/specs/27-service-sku.spec.js`（D14）
- `python tools/ai_flow/gate_check.py --only price-parity`（D15 新门禁自跑）
- 手工验证路径：
  1. 家属选「代取药」→ 报价 88.00 → 下单 → 落库 `fee=88.00`、`service_type=PICKUP_MEDICINE`
  2. 管理员改 SKU 价格 → 历史订单 `fee` 不变（快照生效）
  3. 陪诊员对「代取药」单只打 `出发/到达/完成` → 可完成订单；对「全程陪诊」单缺 `到院` → `3012`
  4. 周末夜间下单：全程陪诊 158.00（128+30）、代取报告 68.00（`off_hours_extra=0`，不加价）
  5. 代办单（代送资料）在离目的地 4000 米处打卡 → 通过（阈值 5000）；同一位置打全程陪诊单 → `4001`（阈值 2000）

---

## 风险与已知陷阱（落地时逐条对）

| # | 陷阱 | 应对 |
|---|---|---|
| R1 | `ResultCode.ORDER_CHECKIN_REQUIRED(3012)` 的**文案写死了**「请先完成『到院』打卡再结束服务」（`ResultCode.java:189`），而各 SKU 必填节点集不同 | 改为在 `BusinessException` 里拼动态文案（指出缺哪几个节点），`ResultCode` 的默认 message 降为通用句；`docs/api/README.md` 错误码总表的含义文字同步改（`--strict-text` 也算绿） |
| R2 | `gen_seed.py` 重跑会覆盖 `V2__seed_data.sql`，把 `SERVICE_TYPE` 停用状态抹掉 | D24：生成器与 `V19` 同时改 |
| R3 | 打卡节点在三处硬编码：后端枚举、`execute.vue:47-54`、`e2e/helpers/constants.js:14-15` | 节点**枚举本身不改**（6 个都在），只新增「必填集」概念；三处需同步的是「哪些是必填」的文案 |
| R4 | 订单无坐标时距离校验被**静默跳过**（`ExecutionServiceImpl:186-193` 仅 WARN） | 代办类目的地更可能无坐标 → 不修则「代送资料」的距离校验实际从不生效；本改动的 D20 只解决阈值，**坐标必填**需写进 `03-order.md` 契约 |
| R5 | `SkillMatchRule` 按 `department` 算能力分，代办类科室是 `NULL` → 该维度恒 0 | 这是**已有的「缺数据降级不淘汰」口径**（`MatchingServiceImpl` 类注释），不是新缺陷；ADR 里明确写「代办单不靠服务能力维度排序」 |
| R6 | 大厅「高额」筛选只作用于**当前页**（`hall.vue:150-160` 的已知口径） | D8 只换阈值来源，**不动分页语义**；两者是正交的 |
| R7 | `landing/` 是纯静态页，改文案无构建步骤也无 E2E 覆盖（除 `26-landing.spec.js` 的导航断言） | D15 删数字后需手测一次 landing 页面渲染 |

---

## 设计树状态

**设计树已无未访分支。** 六轮共 24 条决策（D1–D24）全部定案，7 条风险已登记。

### 明确排除在范围外（不是遗漏，是刻意不做）

| 事项 | 为何不做 | 何时再做 |
|---|---|---|
| 组合套餐（一单多 SKU） | 与单一主状态机冲突（D6） | 二期，需先定「部分完成」语义 |
| 管理端 SKU 配置页 | D1：演示级最小闭环，数据模型已就绪 | 有待配需求时，直接接 `service_sku` 表 |
| 按 SKU 分组的统计指标 | 没有出口的 key 只会让机器面变胖（D13） | 管理端 SKU 筛选落地时 |
| 大厅按服务类型筛选 | 与 D8 的高额阈值是两条并行需求，一次只改一个变量 | 下一轮产品迭代 |
| SKU 资质白名单 | 新陪诊员会接不到单（D9） | 若真要区分，落点 `SkillMatchRule` |
| 代问诊 / 手术陪同 | 红线 1 + 无结算口径与责任划分（D2） | 不在项目范围 |
| 退款 / 超时自动加价 | 一期线上记账线下结算，无资金流可退（D12） | 开放在线支付时 |

### 实施前必须确认的三件事（不属于设计，但会卡住提交）

1. **开分支**：`feature/order-service-sku`（AGENTS §0.2，`main` 上 commit 会被 `tools/hooks/pre-commit` 拒）。
2. **Flyway 已执行态**：`V19` 之前先确认本地 `flyway_schema_history` 最高版本是 V18，否则编号要顺延（参照 `V18` 头部那段「父指令原本分配 V16，故顺延为 V18」的处置方式）。
3. **`mvn verify` 前置**：`ServiceSku` 实体不 extends `BaseEntity` 时，`gen_entity.py` 生成的代码要手工改掉继承——生成器默认按 `BaseEntity` 出。
