# 固定专属陪诊员 / 收藏常用陪诊员 + 匹配「熟识度」第六维

> **状态**：计划已收敛，待评审。
> **分支**：`feature/matching-favorite-companion`（尚未创建；不得在 `main` / `develop` 上提交）
> **需求原文**：允许家属收藏 / 指定常用陪诊员，并在匹配权重中给「历史服务过本老人」加分，强化长期信任关系。

---

## 1. Context（为什么做）

现在是「一次性撮合」：家属每次下单都要重新从候选人里挑，系统也只按五个**静态**维度打分
（区域 30% / 时间 25% / 距离 20% / 服务能力 15% / 评分 10%）。
**「这位师傅上次陪过我爸、家属觉得好」这件事在排序里完全不存在** ——
每一次下单都从零开始，长期信任关系沉淀不下来。

目标两件事：

1. 家属能收藏 / 指定常用陪诊员，形成可管理的名单；
2. 匹配引擎新增第六维 `affinity`，把「历史服务过本老人」变成排序信号，且**必须可解释**。

---

## 2. 现状事实（已核实，含文件定位）

### 2.1 匹配引擎

| 事实 | 位置 |
|---|---|
| 五维权重，**和必须为 1，否则启动失败** | `config/MatchingProperties.java#validate()` |
| `MatchingWeights` 是**5 参数 record** + `DIMENSIONS` 常量列表（决定理由输出顺序） | `service/support/matching/MatchingWeights.java` |
| 规则是**纯函数**，签名统一为 `evaluate(MatchingCandidate, MatchTarget)` | `service/support/matching/MatchingRule.java` + 5 个 `*MatchRule` |
| 打分与过滤链 | `service/impl/MatchingServiceImpl.java`（`recommendCompanions` / `scoreOrders` / `score`） |
| 候选取数（原生 `@Select`，`deleted = 0` 手写） | `mapper/MatchingMapper.java` |
| 家属端候选端点 | `GET /api/order/{id}/recommend-companions` → `OrderServiceImpl#recommendCompanions` |
| 大厅排序复用同一引擎 | `OrderServiceImpl#sortByMatch` + `HALL_SORTS` |
| 前端候选卡 | `frontend/src/views/family/order-detail.vue`（`SCORE_DIMS`）+ `__tests__/matching.test.js` |
| 配置 | `backend/src/main/resources/application.yml` → `nianglin.matching.*` |
| 契约 | `docs/api/03-order.md` §13 + 「排序实现（V3.4 · 五维加权）」 |
| 决策记录 | `docs/adr/0016-matching-structured-and-explainable.md` |

### 2.2 不可违反的口径

- **推荐 ≠ 派单**（ADR-0016 决策 4）：禁止「已指派 / 已分配 / 自动派单 / 系统已锁定」。
- **不允许出现没有理由的分数**：新维度必须自带 `reason`；缺数据必须 `degraded + note`。
- 「缺数据」与「不匹配」分开：`notes` vs `mismatches`。
- 权重之和 = 1 是**启动期硬校验**，加第六维必须同步改校验、yml、文档、前端标签、单测。
- 已执行的 Flyway 脚本**不得修改**：新表走 `V20__*.sql`。

### 2.3 可复用的现成能力（不要重写）

| 能力 | 位置 |
|---|---|
| 「已完成」口径 = `COMPLETED` + `REVIEWED` | `MatchingMapper#selectDepartmentOrderCounts` |
| 批量取数避免 N+1 | `MatchingServiceImpl#loadSlots / loadDepartmentCounts / loadInFlightOrders` |
| 姓名 / 手机号脱敏 | `util/MaskUtil.java`（`name` / `phone`） |
| 家属-老人归属校验 | `ElderService#requireAccessible`（`ElderService` 类注释明写「直接复用，不要另写一套」） |
| 陪诊员公开资料字段集合 | `GET /api/user/companion/{id}`（`docs/api/02-elder-family.md` §5） |
| 唯一改变订单归属的路径 | `AdminService#reassign`（**不新增第二条**） |
| 站内信模板 | `MessageType` + `MessageService` |
| 「不继承 BaseEntity」的表先例 | `entity/ServiceSku.java`（明确写了没有 `deleted` 列的两条理由） |

---

## 3. Approach

**一句话**：把「收藏」做成一张只被读来参与打分的偏好表，把「历史服务过本老人」做成匹配引擎的第六维 `affinity`；
两者都只影响**候选排序与解释**，不改订单归属、不改状态机、不新增派单路径。

### 3.1 软偏好，不碰「推荐 ≠ 派单」

收藏只做两件事：① 候选卡给这位陪诊员加分并标「您的常用陪诊员」；② 提供「只看常用」筛选。
**不写 `companion_order.companion_id`**、不产生状态变更、不新增第二条改变归属的路径。

理由：硬指派会同时踩三处 —— ADR-0016 决策 4 的文案红线、`OrderServiceImpl#hall` 的
「指派单不进大厅」语义、`AdminServiceImpl#reassign` 的单一入口纪律；且要新增
「被指定人休息中 / 资质过期 / 档期冲突 / 拒单」四个失败分支，收益（少一次等待）与成本不成正比。

### 3.2 收藏粒度 = (家属, 老人, 陪诊员)

唯一键 `uk_family_elder_companion(family_id, elder_id, companion_id)`。

理由：需求原文「历史服务过**本老人**」已把老人当作关系的一极。按 (家属, 陪诊员) 存会让
给妈妈指定的师傅同时出现在爸爸的推荐里 —— 那是错的。以老人为中心存（多子女共享）则把
「谁能解除收藏」变成多家属协商问题，与单家属主导模型不符。

### 3.3 陪诊员侧完全不可见

不新增「我被他家收藏了」端点与通知。收藏是家属侧排序信号；让陪诊员知道
「哪家收藏了我」既无业务必要，也与「隐私最小化」口径冲突，还会引出
「陪诊员主动拒绝某家庭」的新权限模型。

### 3.4 表里只存人的决定，历史单数实时算

`affinity` 取值（**不新增第三档列**）：

| 情形 | 分数 | `reasons` 文案 |
|---|---|---|
| 指定为专属（`level = PRIMARY`） | 1.0 | 您为该老人指定的专属陪诊员 |
| 收藏为常用（`level = FAVORITE`） | 0.7 | 您收藏的常用陪诊员 |
| 服务过本老人 N 单（未收藏） | `min(1, N / affinity-max-orders) × 0.5` | 服务过该老人 N 单 |
| 都没中 | 0 | 「未服务过该老人，也未收藏」→ 进 `mismatches` |

理由：「历史服务过本老人」本就是 `companion_order` 算出来的事实，落表就成了第二份真源 ——
ADR-0016 的区域码解析器就为同一个理由拒绝复制词表。

### 3.5 第六维权重 0.10，从 `skill` 与 `rating` 各切一半

| 维度 | 旧 | 新 |
|---|---|---|
| `region` | 0.30 | **0.30** |
| `time` | 0.25 | **0.25** |
| `distance` | 0.20 | **0.20** |
| `skill` | 0.15 | **0.10** |
| `rating` | 0.10 | **0.05** |
| `affinity` | — | **0.10** |

`affinity` 与 `rating` 信息高度重叠（都答「这个人靠不靠谱」），但后者是全网平均、样本噪声大，
前者是「这一家」的实测复购意愿，应当削弱前者。`skill` 是本项目唯一由真实业务数据驱动的维度
（`selectDepartmentOrderCounts` 的类注释特别强调过），不能砍成无足轻重的权重。
区域 / 时间 / 距离是履约可行性，不让位。

> 不是等比压缩（×0.9）：那等于是说「长期信任和全网平均分一样重要」—— 正是要反对的。

### 3.6 大厅方向同样生效，但只在计算侧

同一个 `(订单, 陪诊员)` 对，两个方向必须得到**同一个总分**（`docs/api/03-order.md` 明写两条路径共用同一引擎）。
所以 `affinity` 在 `scoreOrders` 里也算；但陪诊员大厅列表（`OrderVO`）本来就没有任何维度分字段，
因此**只影响排序，不新增回显**，也就不存在「让陪诊员看到这家人收藏了我」的推断。

### 3.7 前端：首页卡片 + 候选卡开关，**不新增路由**

- `family/home.vue` 加一块「我的常用陪诊员」横向卡（组件，非页面）
- `order-detail.vue` 候选卡每项加收藏开关 + 「只看常用」筛选
- **零新增路由** → `tools/ai_flow/gate_check.py` 的页面编号门禁（路由 `meta.code` ↔ `docs/design/design.md` 双向一致）不用改

### 3.8 失效收藏「保留但标注」，绝不自动清理

读路径 join 陪诊员档案状态，返回 `available` / `unavailableReason`；界面灰显「该陪诊员当前无法接单」。
**删除只能由用户显式动作触发** —— 陪诊员休息中随时会切回可接单，资质过期也是临时状态（`HEALTH_CERT_EXPIRED` 注释写着「补录后即可恢复」）。
自动删掉等于用户第二天回来发现名单空了。与 ADR-0023「取消不清理下游」同一取舍。

### 3.9 收藏上限 5 位 / 老人

不设上限时「把所有人都收藏一遍」会让 `affinity` 对每个人恒为 0.7，**信号被自己稀释成噪音**，界面也渲染不下。
配成 `nianglin.matching.favorite-max-per-elder: 5`，进 `validate()`。

---

## 4. 两处必须写明的取舍（核实后修正）

### 4.1 ❌ 作废：`MatchTarget` 不新增 `elderId` / `familyId`

初版设想给 `MatchTarget` 补两个字段。核实后发现**不必要**：需要 `elderId` 的地方是
「加载收藏等级与历史单数」，两条调用链都能直接从订单拿到
（`recommendCompanions` 有 `order.getElderId()`，`scoreOrders` 的每个 `order` 也有）。
不加字段 → `MatchTarget` 的 `record` 签名不变 → `MatchingRuleTest` 里的 `new MatchTarget(...)` 不用改。

### 4.2 ⚠️ `MatchingCandidate` 的 `affinity` 字段必须按订单重建

`affinity` 本质是「**(老人, 陪诊员) 对**」的属性，不属于 candidat 也不属于 target 任一侧快照。
而规则签名固定为 `evaluate(candidate, target)`。

- `recommendCompanions`：每个候选都对着**同一个** target，天然是 per-对；candidate 构建一次即可。
- `scoreOrders`：**一个** candidate 对着 **N 个** order，每个 order 的 `elderId` 不同 ——
  复用同一个 candidate 会让 affinity 张冠李戴。

**处置**：`MatchingCandidate` 增加两个字段 `favoriteLevel`（`null` / `PRIMARY` / `FAVORITE`）与
`servedElderOrderCount`；`scoreOrders` 改为**按订单重建 candidate**（slots / departmentCounts 已加载的 Map 复用，只换这两个字段，重建对象很便宜）。
`MatchingCandidate` 的 Javadoc 必须补一句：「这两项是**相对于 target 老人的**，大厅方向必须按订单重建」。

> 不选「改 `MatchingRule` 接口加第三个上下文参数」：那要动 5 个已有的纯函数规则与其全部单测，
> 收益只是让签名更「正确」，而按订单重建 candidate 的代价可以忽略。

---

## 5. 文件清单

### 5.1 数据库（1 个新文件）

**`backend/sql/V20__favorite_companion.sql`**（新建）

```sql
-- =============================================================================
-- V20 · 常用陪诊员收藏（family_elder_favorite_companion）
-- ...
-- 为什么**不继承** BaseEntity、**没有 deleted 列**：
--   取消收藏后允许立刻重新收藏（业务需求，不是误操作）。若带 deleted 且唯一键
--   只含三列 → 删后同键插不进去；若把 deleted 塞进唯一键 → 约束失去约束力
--   （deleted=1 的行可无限重复），而读取路径全靠过滤，重复行会污染查询。
--   判据见 docs/agents/database.md §5.1 的三问。同先例：service_sku。
--   取消收藏 = 物理 DELETE：收藏是用户偏好，不是审计数据（审计诉求在订单与资金上）。
-- =============================================================================

CREATE TABLE IF NOT EXISTS `family_elder_favorite_companion` (
  `id`           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  `family_id`    BIGINT      NOT NULL COMMENT '操作家属的用户 ID（谁收藏的）',
  `elder_id`     BIGINT      NOT NULL COMMENT '老人档案 ID（关系的一极）',
  `companion_id` BIGINT      NOT NULL COMMENT '陪诊员用户 ID',
  `level`        VARCHAR(16) NOT NULL DEFAULT 'FAVORITE'
                             COMMENT '关系等级：PRIMARY-指定为专属 / FAVORITE-收藏为常用；一位老人至多一位 PRIMARY（应用层保证）',
  `create_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_family_elder_companion` (`family_id`, `elder_id`, `companion_id`),
  KEY `idx_elder_level` (`elder_id`, `level`),
  KEY `idx_elder_companion` (`elder_id`, `companion_id`),
  CONSTRAINT `ck_favorite_level` CHECK (`level` IN ('PRIMARY', 'FAVORITE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
  COMMENT='家属为某老人收藏 / 指定的常用陪诊员';

-- 回滚：DROP TABLE IF EXISTS `family_elder_favorite_companion`;
```

> CHECK 约束按 `docs/agents/database.md` §5.2：枚举列要加 CHECK，命名 `ck_<表>_<列>`。
> 「一位老人至多一位 `PRIMARY`」**不能**靠唯一键表达（MySQL 无部分索引），由应用层在同一事务内
> 「先把该老人所有 `PRIMARY` 降为 `FAVORITE`，再设新的」保证。

### 5.2 后端（新增）

| 文件 | 说明 |
|---|---|
| `entity/FamilyElderFavoriteCompanion.java` | **不继承 `BaseEntity`**（照 `ServiceSku` 先例自己声明 `createTime` / `updateTime`），无 `deleted` |
| `constant/FavoriteLevel.java` | 枚举 `PRIMARY("指定为专属")` / `FAVORITE("收藏为常用")` + `labelOf` |
| `mapper/FamilyElderFavoriteCompanionMapper.java` | `BaseMapper` |
| `service/FavoriteCompanionService.java` | 接口：`list / add / remove` |
| `service/impl/FavoriteCompanionServiceImpl.java` | 归属校验走 `ElderService#requireAccessible`；上限与 PRIMARY 降级在同一事务 |
| `dto/FavoriteCompanionDTO.java` | `companionId`（`@NotNull`）、`level`（可空，默认 `FAVORITE`） |
| `vo/FavoriteCompanionVO.java` | 见下 |
| `service/support/matching/AffinityMatchRule.java` | 第六维纯函数 |

`FavoriteCompanionVO` 字段（**与 `GET /api/user/companion/{id}` 同口径，零新增泄露面**）：

| 字段 | 来源 | 脱敏 |
|---|---|---|
| `companionId` | `companion_profile.user_id` | — |
| `companionName` | `real_name` | **`MaskUtil.name`** |
| `serviceArea` | `companion_profile.service_area` | 明文（公开资料已有） |
| `score` | `companion_profile.score` | — |
| `orderCount` | 订单聚合 | — |
| `servedThisElderCount` | 本老人完成单数（排除 `arbitrate_flag = 1`） | — |
| `level` / `levelLabel` | 收藏表 | — |
| `available` | 资质 + 工作状态 + 健康证 + 账号状态 | — |
| `unavailableReason` | 同上，人话 | — |

> **不返回手机号、身份证号、证件 URL** —— 与 `docs/api/02-elder-family.md` §5 的口径逐字一致
> （该节明确写「本接口不返回……联系电话」）。
> **不改 `docs/agents/business-rules.md` §4.6 台账**：这里没有任何「返回全名」的位置，姓名依旧脱敏。

### 5.3 后端（修改）

| 文件 | 改动 |
|---|---|
| `service/support/matching/MatchingWeights.java` | record 加 `affinity`（6 参数）、`DIMENSION_AFFINITY`、`DIMENSIONS` 加一项、`weightOf` 加 case、`sum()` / `asMap()` |
| `service/support/matching/MatchingCandidate.java` | 加 `FavoriteLevel favoriteLevel` + `int servedElderOrderCount`，Javadoc 写明「相对于 target 老人」 |
| `config/MatchingProperties.java` | `affinityWeight = 0.10`；`skillWeight` 0.15→0.10；`ratingWeight` 0.10→0.05；新增 `affinityMaxOrders = 3`、`favoriteMaxPerElder = 5`；`validate()` 的 sum 加一项、负数校验加一项、量程校验加两条、日志加「熟识」 |
| `service/impl/MatchingServiceImpl.java` | `construct`：`new MatchingWeights(6 参数)`、`rules` 加 `AffinityMatchRule`；新增 `loadFavoriteLevels` / `loadElderOrderCounts`；`buildCandidate` 两个重载各加两个字段；**`scoreOrders` 改为按订单重建 candidate**；`toVO` 加 `.setAffinityScore(...)` |
| `mapper/MatchingMapper.java` | 新增 `selectFavoriteLevels(familyId, elderId, companionIds)` 与 `selectElderOrderCounts(elderId, companionIds)`，`deleted = 0` 手写 |
| `vo/CompanionMatchVO.java` | 加 `affinityScore`（0–100） |
| `common/ResultCode.java` | 加 `FAVORITE_COMPANION_LIMIT(2014, "该老人的常用陪诊员已达上限")` |
| `controller/user/ElderController.java` | 三个端点（见 §5.4） |

### 5.4 接口清单（先改文档、再改代码）

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| `GET` | `/api/user/elder/{elderId}/favorite-companions` | FAMILY | 收藏名单 + 每人「服务过本老人 N 单」+ 可用性标注 |
| `POST` | `/api/user/elder/{elderId}/favorite-companions` | FAMILY | **幂等集合语义**：已收藏再 POST 视为成功；`level=PRIMARY` 时自动把原 PRIMARY 降为 FAVORITE |
| `DELETE` | `/api/user/elder/{elderId}/favorite-companions/{companionId}` | FAMILY | 幂等：不存在也返回成功 |

**为什么只开 1 个新错误码**：`POST` / `DELETE` 是集合操作（「加入名单」/「移出名单」），不是「创建记录」。
报 `409` 会让前端弱网重试无法安全重发，与仓库既有幂等纪律（`X-Idempotency-Key`、聊天 `clientMsgId`）不一致。
所以只有「上限已满」需要报错：`2014`。「设为专属自动降级上一位」优先于报错 —— 专属天然唯一，
让用户手动取消再设置是多余摩擦，而**降级为收藏**比静默删除更尊重用户数据。

**错误码表**：

| 码 | 情形 |
|---|---|
| 2001 | 老人档案不存在 |
| 2006 | 无权访问该老人档案（非绑定家属） |
| 2007 | 陪诊员不存在或未通过审核 |
| 2014 | 该老人的常用陪诊员已达上限（5 位） |
| 403 | 非 FAMILY 角色 |

### 5.5 前端

| 文件 | 改动 |
|---|---|
| `frontend/src/api/user.js` | `listFavoriteCompanions` / `addFavoriteCompanion` / `removeFavoriteCompanion` |
| `frontend/src/components/FavoriteCompanionCard.vue` | 新建：横向卡，展示脱敏名 + 服务区域 + 评分 + 「服务过本老人 N 单」+ 取消收藏 |
| `frontend/src/views/family/home.vue` | 加「我的常用陪诊员」卡片（移动端与桌面端两套壳各一处，与现有 `quickEntries` 写法同构） |
| `frontend/src/views/family/order-detail.vue` | `SCORE_DIMS` 加 `{ key: 'affinityScore', label: '熟识' }`；候选卡加收藏开关 +「只看常用」筛选；按钮需 loading/disabled 三态 |

**消歧手段（不涉及手机号）**：脱敏名 + `serviceArea` + `score` + 完成单数 + 「服务过本老人 N 单」。
两位同姓名师傅靠区域与单数几乎必然分开；极端重合时 `companionId` 已是 `key`，无交互歧义。

### 5.6 文档

| 文件 | 改动 |
|---|---|
| `docs/api/02-elder-family.md` | 新增 **§14 常用陪诊员收藏**（请求/响应/错误码/幂等语义）；导航表加一行 |
| `docs/api/03-order.md` | §13 响应示例与字段表加 `affinityScore`；「排序实现（V3.4 · 五维加权）」表改六维并更新权重；「权重之和必须等于 1」那句改成六项 |
| `docs/api/README.md` | §4.3 加 `2014` 一行 |
| `docs/adr/0026-favorite-companion-affinity.md` | **新建**：① 为什么软偏好而非硬指派（与 0016 决策 4 的关系）；② 为什么表只存人的决定、历史单数实时算；③ 为什么失效收藏不自动清理（与 0023 同取舍）；④ 为什么第六维从 `skill` + `rating` 各切一半 |
| `docs/adr/0016-...md` | 第九节末尾加一行指针 → 0026 |
| `docs/design/design.md` | `M-16` 描述行补「常用陪诊员收藏」；**不新增编号** |
| `GLOSSARY.md` | 加「常用陪诊员」「专属陪诊员」「熟识度（affinity）」三个术语 |
| `CHANGELOG.md` | 按仓库现有格式追加 |
| `docs/db/*` | ⚠️ **不手改**，重跑 `python backend/sql/tools/gen_db_docs.py` |
| `docs/agents/modules.md` | 加一行：常用陪诊员收藏（复用方：匹配引擎 `affinity` 维度） |

### 5.7 不改清单（明确不动）

- `docs/agents/business-rules.md` §4.6 脱敏台账 —— 无新增「返回全名」位置
- `frontend/src/router/routes.js` 与 `docs/design/design.md` 的编号集合 —— 无新页面
- `OrderStatus` / `OrderTransitionService` / `AdminService#reassign` —— 不碰状态机与派单路径
- 已有 Flyway `V1`–`V19` —— 不改已执行脚本
- `docs/api/02-elder-family.md` §5「陪诊员公开资料」的「不返回联系电话」口径 —— 保持

---

## 6. 步骤

- [x] **0. 开分支**：`git switch -c feature/matching-favorite-companion`（从最新 `develop`）
- [x] **1. 契约先行**：改 `docs/api/02-elder-family.md`（§14 + 导航）、`docs/api/03-order.md`（六维表 + `affinityScore` + 示例）；`docs/api/README.md` 加 `2014`
- [x] **2. 迁移**：写 `backend/sql/V20__favorite_companion.sql`；本地起库确认 `flyway` 迁移通过，`EXPLAIN` 两个索引不是 `ALL`
- [x] **3. 实体与枚举**：`FamilyElderFavoriteCompanion`（不继承 BaseEntity）、`FavoriteLevel`、`Mapper`
- [x] **4. 匹配引擎六维化**（**先做纯函数，后接取数**）
  - [x] `MatchingWeights` 6 参数 + `DIMENSION_AFFINITY` + `DIMENSIONS`
  - [x] `MatchingProperties`：三个权重值 + 两个新量程 + `validate()` + 日志
  - [x] `application.yml`：改三值、注释「五个」→「六个」、加 `affinity-max-orders: 3` 与 `favorite-max-per-elder: 5`
  - [x] `AffinityMatchRule`（四档 + `mismatches` / `notes` 文案）
  - [x] `MatchingCandidate` 加两字段 + Javadoc + `forElder(...)`
- [x] **5. 接取数**：`MatchingMapper` 两个新查询；`MatchingServiceImpl` 两个 loader、`buildCandidate` 两重载、`rules` 加规则、`toVO` 加 `affinityScore`、**`scoreOrders` 按订单重建 candidate**
- [x] **6. 收藏服务**：`FavoriteCompanionService` + Impl（归属校验、上限 5、PRIMARY 降级、失效标注）
- [x] **7. 控制器**：`ElderController` 三端点 + `@Operation` 说明（幂等语义必须写进注解）
- [x] **8. 前端**：`api/user.js` → `FavoriteCompanionCard.vue` → `home.vue` 两套壳 → `order-detail.vue`（`SCORE_DIMS` + 收藏开关 + 只看常用）
- [x] **9. 测试**：见 §7
- [x] **10. 文档收尾**：ADR-0026、0016 指针、`design.md` M-16、`GLOSSARY.md`、`CHANGELOG.md`、`modules.md`；重跑 `gen_db_docs.py`
- [x] **11. 验收**：见 §8（全部通过）
- [x] **12. e2e**：`backend/sql/tools/e2e_favorite_companion.py`，真实 HTTP 打 8080，**45/45 通过**

### 6.1 实测结果（2026-12-02）

| 层 | 命令 | 结果 |
|---|---|---|
| 后端全量 | `mvn -B verify` | **1909 tests, 0 failures, BUILD SUCCESS** |
| 前端 lint | `pnpm run lint:check` | 0 error / 0 warning |
| 前端 test | `pnpm run test` | **423 tests（37 files）全过** |
| 前端 build | `pnpm run build` | built in 8.27s |
| 静态门禁 | `gate_check.py --all-md` | **PASS**（213 个 md） |
| 坏字符 | `scan_bad_chars.py` | 0 处（2974 文件） |
| AI 服务 | `pytest ai-service/tests -q` | 192 passed, 4 skipped |
| e2e | `e2e_favorite_companion.py` | **PASS 45 / FAIL 0** |
| 迁移真库 | `mysql < V20` | 表建成；`EXPLAIN` 两个索引 `type=ref`；CHECK 与唯一键实测拦截 |

### 6.2 执行中的偏离（全部必要，已改完并验证）

执行中被全量测试拉出 **5 处计划未列的必需改动**，均已修复：

1. `MatchingServiceTest` 的两个硬编码期望总分：五维 94/85 → 六维 86/80（熟识度 0 时）与 80/59。
2. `MybatisLambdaCache.ENTITY_CLASSES` 必须登记新实体 —— 漏补会「单独跑红、全量跑绿」。
3. 指标字典三处同时登记：`metric-dictionary.yml`（机器面）、`docs/spec/metric-dictionary.md`（人读面）、`metrics/endpoints.yml`（端点反查）。
4. FAQ 两条 anchor 因改动了 `03-order.md` 的两个标题而失效，已同步。
5. `MatchingServiceTest#stubCandidates` 需为两个新查询加桩 —— Mockito 对未桩的 `List` 返 `null`，不桩会让 loader 直接 NPE。

另外一处**计划本身的小错**已修正：`elder_profile` 的姓名列是 `name`（不是 `real_name`），
且 `gender` / `birth_date` 为 NOT NULL —— e2e 首次因建数据失败红了 26 项，改正后 45/45。

### 6.3 刻意的偏差（不改）

- **`MatchingRuleTest` 的 `dimensions()` 加第六维**：计划未提，但不加会让「权重和为 1」类断言失真。
- **e2e 自造数据而非用种子**：计划写的是「不碰种子账号」，实现为 id 段 9901+（远离种子区间）全量自建 + `finally` 物理清理。
- **`home.vue` 的新卡片带 `v-if="currentElder?.id"`**：收藏名单按老人存，没有当前就诊人就没有名单可显。
- **老人模式触控区用 `--nl-touch-min` 令牌**而非写死 44px：写死会与全站触控口径分叉。


---

## 7. 测试清单

### 7.1 后端单测（纯函数，毫秒级）

`backend/src/test/java/org/company/nianglin/service/support/matching/MatchingRuleTest.java` 加一个 `@Nested`：

- [x] `PRIMARY` → 1.0，`reason` 含「专属」
- [x] `FAVORITE` → 0.7，`reason` 含「收藏」
- [x] 未收藏 + 服务 1 / 3 / 5 单 → `0.5/3`、`0.5`、`0.5`（**封顶**，不允许超过 0.5）
- [x] 未收藏 + 0 单 → 0 分，进 `mismatches` 而非 `reasons`
- [x] `favoriteLevel` 为 `null` 且单数为 0 → 仍是 0 分 + `mismatches`（**不是 `degraded`**：没有数据 ≠ 数据缺失，这里是「确实没收藏、确实没服务过」）
- [x] 反向验证：把 `FAVORITE` 分改成 1.0 → 上表第一条断言必须变红

`backend/src/test/java/org/company/nianglin/config/MatchingWeightConfigTest.java`（**必改，否则编译不过**）：

- [x] 全部 `new MatchingWeights(...)` 5 参数 → 6 参数
- [x] `assertEquals(5, weights.asMap().size())` → `6`
- [x] 默认值断言加 `affinityWeight = 0.10`，`skill = 0.10`、`rating = 0.05`
- [x] 权重和校验的错误消息断言仍含「权重之和必须等于 1」
- [x] 新增：`affinityMaxOrders <= 0` 与 `favoriteMaxPerElder <= 0` 各自启动失败，消息含对应配置键名

### 7.2 真库测试

`backend/src/test/java/org/company/nianglin/service/MatchingRealDbTest.java`：

- [x] 同一条待接单订单，在「收藏某人」前后各跑一次 `recommendCompanions`，断言该人的**排名不下降**且 `affinityScore` 从 0 变正
- [x] 断言该人 `reasons` 里出现「收藏」或「服务过该老人」
- [x] 保留既有的「每条候选都有理由」「姓名必须脱敏」断言

### 7.3 前端

- [x] `frontend/src/__tests__/matching.test.js`：`SCORE_DIMS` 六项渲染、「只看常用」筛选、收藏开关三态（loading / 成功 / 失败回滚）
- [x] 新建 `frontend/src/components/__tests__/favorite-companion.test.js`：列表空态、上限 2014 提示、失效灰显文案

### 7.4 e2e（交付最后一步，可延后）

`backend/sql/tools/（新增 e2e_favorite_companion.py）`：
「收藏 → 候选分上升 → 取消收藏 → 分数回落」全链路，真实 HTTP 打 8080；
按 `e2e_admin.py` 的纪律：**不碰种子账号**，自造专属测试账号，跑完按 id 物理清理。

> 为什么 e2e 不能省：正确性全压在「同一个 (订单, 陪诊员) 对，收藏前后总分发生可观测变化」，
> 而它跨越规则 → 加权 → 排序 → VO 装配四层。真库测试依赖「种子里恰好有该老人 + 该陪诊员的已完成订单」，
> 一旦种子变了就变成空跑 —— **空跑的测试比没有测试更危险**。

---

## 8. Verification（逐条命令）

| 范围 | 命令 | 判据 |
|---|---|---|
| 后端 | `cd backend && mvn -B verify` | 全绿，含 `MatchingWeightConfigTest` 新用例与 jacoco |
| 前端 lint | `cd frontend && pnpm run lint:check` | 0 error |
| 前端 test | `cd frontend && pnpm run test` | 全绿 |
| 前端 build | `cd frontend && pnpm run build` | 涉及新组件，需跑 |
| 静态门禁 | `python tools/ai_flow/gate_check.py` | 全过（重点：错误码 ↔ `docs/api/README.md`、页面编号） |
| 坏字符 | `python tools/scan_bad_chars.py` | 0 |
| DB 文档 | `python backend/sql/tools/gen_db_docs.py` | `docs/db/` 与 `V20` 一致 |
| e2e | `python backend/sql/tools/（新增 e2e_favorite_companion.py）` | 全过 + 清理干净 |
| 一键全量 | `tools/verify_all.ps1` | 交付前 |

### 人工判断项

- [x] 改动文件清单已列明，且全在 `feature/matching-favorite-companion` 分支上
- [x] `docs/api` 与 Knife4j 注解已同步；`2014` 在 `ResultCode.java` 与 `docs/api/README.md` 两处一致
- [x] 合规文案自查：候选卡与收藏卡**不出现**「已指派 / 已分配 / 自动派单 / 系统已锁定」；
      收藏卡写明「收藏只影响推荐排序，最终由陪诊员本人确认接单」
- [x] 收藏列表响应**不含**手机号 / 身份证号 / 证件 URL
- [x] 老人模式（`<html class="elderly-mode">`）下首页新卡片字号与触控区域符合预期；ELDER 角色看不到该卡片
- [x] 权重六项之和为 1，且 `application.yml` 与 `MatchingProperties` 默认值一致

---

## 9. 风险与已知限制（写进 ADR-0026 与 §13 已知限制）

1. **`affinity` 只在有历史单时才有信号**。新老人、新陪诊员恒为 0 分，
   10% 权重对他们是「结构性失分」。这是如实的（没有关系就是没有关系），
   但需在文档写明：**初期这个维度对绝大多数候选等于 0，排序改善要等复购发生**。
2. **`scoreOrders` 从「一次构建」改为「每单一构建」**，大厅候选集上限 500，
   即每页最多 500 次轻量对象构造（slots / departmentCounts 的 Map 复用，不重复查库）。可接受，但要在实现里注释清楚。
3. **`PRIMARY` 的唯一性只在应用层保证**。并发两次设不同人为专属时，事务隔离下可能都成功 —— 
   处置：在同一事务内先 `UPDATE ... SET level='FAVORITE' WHERE elder_id=? AND level='PRIMARY'` 再插入/更新，
   利用 InnoDB 行锁；并在单测里覆盖并发场景（或明确记为已知限制）。
4. **收藏上限 5** 是拍出来的数字，不是数据推出来的。若真实复用率更高，改配置即可，不改代码。
