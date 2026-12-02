# Changelog

本文件记录每个版本的变更。格式遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，
版本号对齐 `docs/plan/iteration-plan.md` 的 Vx.y 里程碑（**不是 Git 标签**）。

> **Git 标签 vs 本文件：**两者**是两套口径**，且历史上已经 off-by-one——
> `git v4.0` = `[V3.7]`、`git v5.0` = `[V4.0]`、`git v6.0` = `[V5.0]`。
> 完整映射表与口径声明在 [`docs/agents/git-workflow.md`](docs/agents/git-workflow.md) §7.4.4：
> Git 标签是**代码快照锚点**，本文件是**产品版本口径**，两者**不要求同号**；
> 引用版本数字时必须注明是哪一种口径（「Git 标签 v6.0」 vs 「CHANGELOG V5.0」）。
> 自 2026-11-18 起 Git 标签改为**双层**：`vX.0` 里程碑 + `vX.Y`（Y ≥ 1）功能单元，从 `v6.1` 开始。

> 与 `docs/api/README.md §变更记录` 的分工：那边只记**接口契约**的变更（端点、错误码、字段），
> 本文件记**全部**变更，包括内部重构、测试与文档。两者可交叉引用，但本文件不替代接口变更记录。

## [Unreleased]

### Added

- **backend/**：**常用陪诊员收藏 + 匹配「熟识度」第六维（ADR-0026）**。匹配引擎从五维升为六维，新增 `affinity`（权重 0.10，`skill` 0.15→0.10 与 `rating` 0.10→0.05 各切一半，区域/时间/距离不让位）。新表 `family_elder_favorite_companion`（V20，唯一键 `(family_id, elder_id, companion_id)`，**无 `deleted` 列**——取消收藏后必须能立刻重收藏，同先例 `service_sku`）；新增三个端点 `GET/POST/DELETE /api/user/elder/{elderId}/favorite-companions`（仅 FAMILY + `requireAccessible` 归属校验，`POST`/`DELETE` 均**幂等集合语义**，设新专属自动把原专属降级为收藏）；新增错误码 `2014`（上限 5 位/老人）。候选响应新增 `affinityScore`；`MatchTarget` 签名**不变**，`MatchingCandidate` 加 `favoriteLevel` / `servedElderOrderCount` 并在 `scoreOrders` 中**按订单重建**（熟识度是「(老人, 陪诊员) 对」的属性，跨订单复用会张冠李戴）。**不碰订单状态机、不新增派单路径、不改脱敏台账**：收藏只改排序，`companion_order.companion_id` 仍只由管理员改派写入。详见 `docs/adr/0026-favorite-companion-affinity.md`、`docs/api/02-elder-family.md` §14、`docs/api/03-order.md` §13。
- **frontend/**：新增 `components/FavoriteCompanionCard.vue`（首页「我的常用陪诊员」卡片，移动端与桌面端两套壳各一处，**零新增路由**）；订单详情候选卡新增「收藏为常用 / 已收藏·取消」开关与「只看我的常用陪诊员」筛选，`SCORE_DIMS` 补第六项「熟识」。收藏只影响推荐排序，界面上不出现「已指派 / 已分配 / 自动派单」，并写明「最终仍由陪诊员本人确认接单」。

- **backend/**：**服务 SKU 商品化（ADR-0025）**。平台从「标准陪诊 + 两档定价」升级为可配置的服务商品：新增 `service_sku` 表（价格 / 夜间加价 / 参考时长 / 必填打卡节点 / 是否必填科室与医院 / 打卡距离阈值 / 排序，共 6 行种子）、`companion_order` 增 `service_sku_id` 与 `service_type`（下单快照，管理员日后调价不影响历史账单）。新增两个端点：`GET /api/order/skus`（已登录，6 个 SKU）与 `GET /api/order/quote`（仅 FAMILY，报价与下单共用 `ServiceSkuService#quote`）；新增 `GET /api/order/hall/config`（COMPANION，「高额」阈值改由运营参数 `hall.high-fee-threshold` 给，前端不再持有 150）。完结校验从硬编码 `ARRIVE+FINISH` 改为读订单所属 SKU 的 `required_nodes`（代办类只要「出发/到达/完成」，「取药」按 `CheckinNode` 的「可跳过」语义**不在任何 SKU 的必填集内**）；打卡距离阈值按 SKU 走（陪诊 2000 m / 代办 5000 m）。新增错误码 `3013`（SKU 不存在或已停用），`3012` 文案改为「该服务类型的必填打卡节点」并由 `BusinessException` 拼出实际缺失节点。`department` / `hospital` 放宽为可空，必填性上移到服务端按 SKU 判定。详见 `docs/adr/0025-service-sku-packaging.md`、`docs/api/03-order.md` §二·补二。
- **tools/**：新增静态门禁 `gate_check.py --only price-parity`（ADR-0025 · D15）：文档 / landing / FAQ 里出现的**带单位金额**必须落在 `V19__service_sku.sql` 的 `base_price` / `off_hours_extra` 集合内，已接进 CI 的 static-gates job，并带 5 条自测（含「故意塞 999 元必须 FAIL」「读不到真源必须 FAIL 而不是 PASS」）。

- **backend/**：附件存储改可切换（ADR-0024）。新增 `service/storage/ObjectStore` 抽象 + `OssObjectStore`（阿里云 OSS）/ `LocalObjectStore`（本地磁盘）两个实现，由 `nianglin.file.provider` 选择，**默认 `oss`**（漏配 AK/SK 即启动失败，不静默回落本地磁盘）；单测 / CI 由 `pom.xml` 的 surefire 固定回 `local`。对外 URL **形状不变**（仍是 `/uploads/{yyyyMM}/{uuid}.{ext}`），因此前端、E2E、已落库的历史数据零改动。OSS 模式下对象一律 `private`（含头像 / 打卡照片 / 聊天媒体），`/uploads/**` 由新增的 `UploadRedirectController` 302 到短期签名地址（`signed-url-ttl-seconds`，默认 600s）；受控证件端点 `GET /api/file/cert` 改为服务端转发字节流（不回 302）。`FileStorageService.CertContent` 的 `Path` 换成 `InputStream` + `length`（存储介质无关）。新增依赖（已获批准）：`aliyun-sdk-oss:3.17.4` + `jaxb-api:2.3.1` + `jaxb-runtime:2.3.9`（JDK 21 必须补 JAXB）。详见 `docs/adr/0024-oss-file-storage.md`、`docs/api/10-file-upload.md`、`docs/deployment.md` §3.2.1。
- **landing/**：新增产品主页（极简口径 · 家属视角）。hero 为 centred 发牌（复刻家属端订单详情：6 节点打卡时间线 + 实时动态），下接怎么运作（三步 + 流转时间线图）、核心能力 4 卡（全程可视 / 用药协同 / 家属智能助手 / 老人模式）、定位陈述（word-highlight，README 原句）、信任与边界（资质审核记录卡 + 费用规则行：工作日 128 元 · 夜间或周末 158 元 · 线上记账线下结算）、footer-statement 收尾。文案全部取自 README/PRD/产品实现事实，免责声明沿用登录页原文；纯静态页面（`index.html` + 静态资源），零 npm 依赖。tasteskill 完成门禁 PASS（4 条 waiver 逐条留档于本机 `landing/.taste-skill/`，未入库）。
- **landing 融合部署**：产品主页由仓库根目录整体迁入 `frontend/public/landing/`（Vite 静态目录，dev 与生产 dist 同域自动成立，页面内 `/login` `/register` `/legal/*` 链接随之生效），页面内容零改动。路由守卫新增根路径分流：未登录访问 `/` 整页跳出至 `/landing/index.html`（`router/index.js` 新增 `LANDING_PAGE` 常量；已登录仍直进角色主页）。`/legal/service`、`/legal/privacy` 改为 `meta.public`（去掉 `roles` / `mobileOnly`，游客与桌面端均可读——注册前应能读到协议，产品主页 footer 直链此两页），页面编号 M-23 / M-24 不变。新增 e2e `26-landing.spec.js`（游客根路径跳转 / 导航登录入口 / footer 法律直链）。

### Fixed

- **tools/**：`check_secrets.py` 手机号白名单收口两条误报族——① taste-skill 照片包 `photos.json` 的 Wikimedia 图片源行（文件 ID 常为 1 开头的 11 位数字，撞 `1[3-9]xxxxxxxxx` 手机号正则，豁免「本行含 `commons.wikimedia.org`」）；② landing WebGL effect 的圆周率常量 `3.14159265359`（豁免前缀 `3.1415926`）。main 的 CI 自 landing 入库（`3b3926f`）起连续两跑红在 secrets job 的「③ 疑似真实手机号」，本地同因——本修复同时把 main 的 secrets job 拉回绿。

### Changed

- **frontend/**：**删除价格镜像并改由后端报价（ADR-0025）**。`constants/hospitals.js` 的 `FEE_BASE` / `FEE_OFF_HOURS_EXTRA` / `NIGHT_START_HOUR` / `NIGHT_END_HOUR` / `estimateFee` 整套删除（该文件的注释此前已把这份镜像记成 P1：「一致靠人肉维持」；6 个 SKU × 两个时段之后，人肉维持一致性已不可接受）。下单三步改为：step1 增加服务类型单选（`NlStepHeader` 默认文案同步为「选择就诊人与服务类型」，**不新增页面编号**）、step2 按 SKU 决定是否渲染科室 / 医院（代办类没有科室，`DELIVER_DOC` 连医院都没有，改用手填服务地址 + 可选定位）、step2/step3 的服务费一律取 `GET /api/order/quote`（下单仍不传 `fee`）。派发页 `execute.vue` 的节点文案按 `progress.serviceType` 覆盖（代办单把「到达医院」显示成「到达服务地点」）并标出非必填节点；大厅 `hall.vue` 的「高额」阈值改取 `hall/config`，拉不到就只显示「全部」而不是显示 `≥null`；家属/陪诊员/老人三端的订单卡片在 `hospital` 为空的代办单上退化为服务类型标签。
- **frontend/**：登录相关三页（登录 M-01 / 注册 M-02 / 找回密码 M-03）响应式重构，统一同一套视觉语言。登录页桌面 ≥768px 改为左右分栏（左 = 品牌叙事渐变面板 + 三条价值点，右 = 表单卡），消灭超宽屏（2000px+）两侧大面积空白——此前 420px 卡片居中且全文件无 ≥768px 媒体查询；移动端单列堆叠，角色卡 4 列改 2×2（390px 下每卡触控面翻倍）。三页共用品牌块抽为新组件 `NlAuthBrand`（心形渐变 logo 单一来源；默认标题用 `<p>`，页面级 h1 留给壳顶栏 / 登录页插槽）。桌面面板渐变用 `--nl-primary-dark → --nl-primary` 加深版并配纯白文字（官方渐变 `#3d7ede` 浅端压不住 13–16px 文字的 4.5:1）；未选中的角色卡补浅边框修边界；桌面免责文案放宽到一行。e2e 依赖的类名（`.login__title` / `.login__rolecard` ×4 / `.login__captcha-img` / `.login__submit` / `.login__row` / `.login__footer-tip`）与三个 placeholder 全部保留，`01-auth` / `25-elderly-buttons` / `auth.setup` 零改动实跑 30 用例通过。断点与 `useDevice` 的 `MOBILE_QUERY`（max-width: 767px）、`NlDesktopShell` 激活点同源（768px）。

---

## [V6.0] · 2026-11-27 · 产品反馈通道 / 评价公信力收口 / 健壮性加固

> **口径说明（先读这一段再读版本号）**：本节是**产品版本** `V6.0`，覆盖 Git 标签
> **`v6.1` – `v6.7`** 的功能单元窗口（映射规则见
> [`docs/agents/git-workflow.md`](docs/agents/git-workflow.md) §7.4.4 —— Git 标签是代码快照锚点，
> 本文件是产品版本口径，两者不要求同号）。
> 此前本段挂在 `[Unreleased]` 下，导致「代码走了 7 个功能标签、变更记录停在 V5.0」，
> 现在按 §7.4.4 的约定整体落成一个 `[V6.0]` 章节，**不为每个功能标签虚构一个产品版本号**。

### 标签窗口速览（Git 标签 → 落地内容）

| Git 标签 | 落地内容 | 详见本节 |
|---|---|---|
| `v6.1` | 前端依赖升级（axios 1.21 / plugin-vue 6 / vitest 5.1）、Node 下限对齐 22.12、静态门禁「悬空路径」改问 git | § Changed · 前端依赖升级 / § Fixed · Node 下限 / § Fixed · 静态门禁误判 |
| `v6.2` | 移动端触控区 ≥44px、管理端窄屏溢出修复（PR #37） | § Fixed · 移动端触控区与管理端窄屏溢出 |
| `v6.3` | UI 走查三项待决项定案（N1 / N2 / N3） | § Changed · UI 走查三项待决项定案 |
| `v6.4` | E4 评价公信力闭环：管理端两个裁定入口 + 跨进程 e2e 脚本 + 文档悬空引用清零 | § Added · E4 两段 / § Fixed · 文档路径对账 |
| `v6.5` | V3.4 区域维度对新数据失效修复（区域码改为写入时解析）+ AGENTS 过期说法修正 | § Fixed · V3.4 区域维度 |
| `v6.6` | 产品反馈通道（客户端提建议 → 管理端处理闭环）+ 坏字符扫描接 CI | § Added · 产品反馈渠道 / § Fixed · 坏字符扫描 |
| `v6.7` | 健壮性与性能修复：Redis 与事务解耦、幂等键释放、无界查询收敛、抄送失败不再重发主提醒 | 见本节末「V6.7 健壮性加固」 |

### Added · 家属端实时位置地图（ADR-0022 · 百度地图可视化定位）

**背景**：一期把定位压到「只做距离校验」—— `companion_track` 只会在打卡那一刻写一条，
家属在「陪诊员已接单、人还在路上」这段最焦虑的时间里，只能看到时间线上「出发 08:20」一行；
陪诊员打卡前也不知道自己是不是已经进了 2000 米阈值，只能盲点提交再被 `4001` 打回。

**这是对「一期不做地图导航」红线的最小范围扩围**（先例：ADR-0011 放开 IM 聊天），
决策与坐标系 / 隐私边界全部记录在 [`docs/adr/0022-map-live-tracking.md`](docs/adr/0022-map-live-tracking.md)。

**范围（刻意收窄）**：只有 **FAMILY 订单详情（M-16）** 与 **COMPANION 打卡页（M-11）** 渲染地图；
ELDER / ADMIN 不渲染。**只显示直线距离**（`GeoUtil` Haversine，与打卡 `4001` 同口径），
**不做路线规划 / ETA / 导航**。

**接口**（契约见 [`docs/api/04-companion-execution.md`](docs/api/04-companion-execution.md) §7–§9）

| # | 方法 | 路径 | 权限 |
|---|---|---|---|
| 7 | POST | `/api/execution/{orderId}/location` | COMPANION（本单） |
| 8 | GET | `/api/execution/{orderId}/location` | **仅本单 FAMILY + COMPANION**（ELDER / ADMIN 回 `3004`） |
| 9 | PUT | `/api/execution/{orderId}/location-sharing` | COMPANION（本单） |

**关键决策**

1. **坐标系：库里统一 WGS84，渲染前前端转 BD09**。反向做（落库改 BD09）会让 `4001` 的 2000 米阈值
   凭空多出约 500 米偏差，且存量数据无坐标系标记、无法区分新旧口径 —— 渲染层偏移错了肉眼能看见，
   判定层偏移错了只有纠纷时才被翻出来。
2. **位置流三视图**：Redis 最新点（TTL 300s，每次上报都刷）/ `companion_track` 抽稀轨迹
   （位移 ≥ 50m **或** 间隔 ≥ 120s 才落库，单均 ~360 条 → ~50 条）/ 打卡节点（`node` 非空，**永不抽稀**）。
3. **`LOCATION` 事件只推 FAMILY + COMPANION**（`OrderProgressHub#publishTo` 按会话 role 过滤）；
   `ORDER_PROGRESS` 行为零变更。原则：**能收到推送的才能查询，能查询的才能收到推送**。
4. **暂停共享是可解释的空白**：`PUT /location-sharing` 落 Redis（无 TTL，与订单同寿）
   并推 `LOCATION_PAUSED`。冻住的点会被家属读成「出事了」，所以暂停必须主动告知。
   暂停**不影响打卡** —— 共享决定「是否给家属看实时位置」，不决定「是否记录履约证据」。
5. **三级降级**：无 AK → 「未配置地图 AK」；加载失败 / 8 秒超时 → 「地图暂不可用，已切换为文字模式」；
   成功 → 地图。降级卡片仍给出「直线距离 + 多久前更新」—— **地图可以没有，信息不能没有**。

**新增错误码**

| code | 含义 |
|---|---|
| `4004` | 位置上报过于频繁（同一订单小于 `min-report-interval-seconds`，默认 10 秒） |
| `4005` | 位置共享已关闭（陪诊员已暂停） |

**依赖例外（已批准）**：`frontend` 新增生产依赖 `@baidumap/jsapi-loader`（MIT，官方 author `Baidu Maps`）。
理由与回退方案见 ADR-0022 D6 —— 百度 JSAPI 不支持本地打包，必须从 `api.map.baidu.com` 动态加载。

**环境变量**：`VITE_BAIDU_MAP_AK`。占位写 `frontend/.env.development`（空值 + 申请指引），
真值写 `frontend/.env.development.local`（`.gitignore` 的 `*.local` 已忽略）。
未配置时地图自动降级，不影响其它任何功能。

**涉及的坑（都写进了代码注释）**

- `BMap.Symbol` 当 Marker 图标在 JSAPI 4.0 下会抛 `Cannot set properties of null (setting 'id')`，
  控制台报错且点根本不画 → 改用 `BMap.Circle`（半径按米算，缩放自适应）+ `BMap.Label` 文字标签。
- 隐藏状态（`display:none`）下 `new BMap.Map(...)` 拿到 0 尺寸容器会静默不渲染 → 先 `state='ready'`
  让容器可见，`nextTick` 后再建实例，且容器用 `v-if` 而不是 `v-show`。
- **AK 被百度拒绝时 JSAPI 不报错、只是不干活**：脚本 HTTP 200、`load()` 正常 resolve，
  随后抛一堆异步的 `Cannot read properties of null (reading 'logCbk…')`，`try/catch` 一个也接不住，
  页面留下一个**空灰框**不降级（假 AK 实测踩到）→ 新增 **4 秒渲染看门狗**：
  轮询容器里是否出现了 `canvas` / `.BMap_cpyCtrl`，未出现则拆掉半成品实例并降级为文字卡片。
  实测：假 AK 下 5.4~5.6 秒内稳定降级，距离与更新时间仍在。
- `NlCard` 的 `extra` 插槽在内容为空时会回落到 prop 默认值 `false`，把布尔渲染成文字「false」→
  角标改用 computed 返回空串。

**测试**

- 后端 `mvn -B verify`：**1689 个用例全绿**（新增 `TrackingPropertiesTest` / `ExecutionLocationTest` /
  `OrderProgressHubRoleFilterTest` 共 28 条）。
- 前端 `pnpm run test`：**296 个用例全绿**（新增 `coordConvert.test.mjs` / `NlMapPanel.test.mjs` /
  `useLocationReporter.test.mjs`）。
- e2e 全量：**288 passed / 1 skipped**（skip 是「失效 AK 手工脚本」，常规环境不该跑）。
  与地图相关的 6 个 spec：

  | spec | 覆盖 |
  |---|---|
  | `23-map` | 降级路径 / `PENDING` 不渲染 / 共享开关 / `4004`·`4005` / 角色 `3004` / 真实地图渲染 |
  | `23b-map-ws-role` | **线路级**角色过滤：ELDER / ADMIN 订阅同一订单收不到 `LOCATION` 帧 |
  | `23c-map-distance-parity` | `/location.distanceMeters` 与 `/checkin.distance` **完全相等**；文案写「距医院」不写「距老人」 |
  | `23d-map-resilience` | 断网 12 秒再恢复自动接上（不重复渲染）/ 老人端无地图入口 / `LOCATION` 负载字段白名单 |
  | `verify-map-ak` | 真实 AK 双端联动手工实测（打印事实 + 截图，无断言） |
  | `verify-map-invalid-ak` | 失效 AK 降级实测（需先把 AK 改成 `INVALID_AK…`，默认 skip） |

- 真实 AK 双端联动实测：距医院 1.5 公里 → 564 米，家属端**不刷新页面**更新，
  上报→界面延迟 8 ms；暂停共享后家属端显示「已暂停位置共享」。
  截图存 `reports/playwright/assets/s14-*.png`。

**顺手修的一处回归**：`order-detail.vue` 里 `/location` 与 `/track` 改为**不 await**。
之前把它们放在 `loadAll()` 末尾会推迟 `openSocket()`，让「刚进页面那一两秒内发生打卡」的
`ORDER_PROGRESS` 推送落在未订阅窗口里 —— `11-realtime` 的 WS 用例当场拍到了（偶发假红）。
位置是额外信息，不该挡住进度推送这条主链路。

### Added · 产品反馈渠道：客户端提建议 → 管理端处理闭环（V6）

**背景**：此前两条反馈渠道（评价 / 投诉）**都绑死在订单上**（`uk_order_review(order_id)`、
`complaint.order_id NOT NULL`）。用户想提的是**产品本身**（“订单页按钮太小”、“希望支持多老人一键下单”），
走投诉会被当成服务纠纷走仲裁、写进陪诊员的违规记录；走评价会污染评分聚合。新增第三条**与订单完全解耦**的通道。

**接口**（契约见 [`docs/api/15-product-feedback.md`](docs/api/15-product-feedback.md)）

| # | 方法 | 路径 | 权限 |
|---|---|---|---|
| 1 | POST | `/api/feedback` | FAMILY / COMPANION |
| 2 | GET | `/api/feedback/mine` | FAMILY / COMPANION（只看自己） |
| 3 | GET | `/api/feedback/{id}` | 提交人本人 / ADMIN（其余 `12001`） |
| 4 | GET | `/api/admin/feedback` | ADMIN |
| 5 | POST | `/api/admin/feedback/{id}/handle` | ADMIN |

**三条刻意的不对称（都被测试钉住）**

1. **入参松、出参紧**：用户正文**只过敏感词** —— 提「希望用药页能提醒别吃错」是正当建议，
   套医疗红线词表会被误杀；而管理员写的处理说明会经站内信**原样推给用户**，
   属于平台产出口径，故要过**敏感词 + 医疗红线两套**词表（命中 `6003`）。
2. **处理说明每次流转都写，但只在终态下发**：中间态那段是工作草稿，
   渲染给用户会让人以为建议已有结论（与 `ComplaintVO` 同款）。
3. **只有终态发站内信**（`FEEDBACK_HANDLED`）：`PROCESSING` 也发的话，
   用户会收到一条「已处理完成」，而实际处理还在进行。

**数据与枚举**

- 新表 `product_feedback`（`V13__product_feedback.sql`，无种子数据），
  同时更新 `sys_file.biz_type` 列注释纳入 `FEEDBACK`。
- `FileBizType` 新增 `FEEDBACK`（**不复用 `COMPLAINT`**：`sys_file.biz_type` 是文件用途的唯一记录，
  标错会让后续的清理 / 受控读取判断误判）：与投诉证据同档，jpg/png/webp、≤10MB、可 `<img>` 直连。
- `MessageType.FEEDBACK_HANDLED` + `MessageBizType.FEEDBACK`；`OperType.HANDLE_FEEDBACK` + `OperTargetType.FEEDBACK`
  （管理端写操作必须留痕）。
- `FeedbackStatus` 四态（`PENDING → PROCESSING → RESOLVED / REJECTED`，不可回退、不可跳级）；
  `FeedbackType` 四分类（`FEATURE` / `EXPERIENCE` / `DEFECT` / `OTHER`）。
- 新错误码 `12001`（反馈不存在**或不属于当前用户**，刻意同码以避免按 ID 枚举）——
  `docs/api/README.md` 错误码表与 `ResultCode` 双向一致（静态门禁 `error-codes` 校验）。

**前端**

- 新页 `M-34 /feedback`（提交 + 我的反馈）、`W-15 /admin/feedback`（列表 + 处理弹窗，
  骨架照拄 `admin/complaint.vue`）；入口在「我的」页新增的「帮助与反馈」分组。
- `NlStatusChip` 新增 `scope="feedback"`：反馈终态是「已采纳 / 未采纳」，
  **不是**投诉的「已结案 / 已驳回」—— 合并会让用户在反馈页上看到“被审判”的措辞。
- 敏感词 / 医疗红线命中（`6003`）的错误**落在字段下方**而不是只弹顶部 toast。

**没做的事（刻意）**

- 不做限流：正常用户一辈子提不了 5 条，低价值复杂度留给真正有流量的地方。
- 不支持撤回 / 编辑：提交成本极低，重提一条更简单。
- 不采集任何设备 / 版本指纹：隐私最小化红线（AGENTS.md §0.1-2）。
- 不给老人开入口：不改 `@AllowElderWrite` 白名单，ELDER 写请求仍由只读拦截器 403。

**测试**

- `FeedbackStatusTest`（10 条）：四态矩阵 + 分类枚举。
- `FeedbackServiceTest`（23 条）：登录态取身份 / 入参松出参紧 / 中间态不发信 / 12001 语义 / 并发条件更新。
- `FeedbackAccessMatrixTest`（18 条，真实 HTTP + 真实令牌）：四角色门槛、老人只读、归属 `12001`、参数层四类拒绝。
- `AdminAccessMatrixTest` 增补 5 条：非管理员读 / 处理反馈 403、未登录 401、管理员读 200、不存在 12001。
- `MybatisLambdaCache` 登记新实体（漏登记会让纯 Mockito 单测报“can not find lambda cache”）。

### Fixed · 坏字符扫描接 CI + e2e 回滚状态机两个缺陷（真机实跑暴露）

**`tools/scan_bad_chars.py` 接入 CI 并补退出码**

- 旧版本**打印完就 exit 0**，而 CI 又从来没跑过它 —— 结果「脚本存在」本身成了假信号：
  仓库里 6 处坏字符（U+FFFD + 一处韩文字符）从 11 月初一路躺到 11-25 被评审翻出来。
  现在命中 ≥ 1 处即 **exit 1**，并接入 `static-gates` job（与它的自测一起）。
- 新增第二条规则：**混进来的韩文 / 日文假名 / 西里尔字母**。只查 U+FFFD 抓不到那个韩文字形，
  而本项目是中文 + 英文，这些文字块没有正当用途。全角标点 / 箭号 / 框线不误伤。
- 文件清单改取 `git ls-files --cached --others --exclude-standard`：既扫已入库的，
  也能扫「刚写完还没 add」的新文件（否则反馈循环变长），但仍跳过 `.gitignore` 里的产物。
- 逐行豁免标记 `bad-chars-allow <理由>`（显式、逐行、带理由，不做目录级豁免）。
- 新增 `tools/test_scan_bad_chars.py`（13 例）：锁住「命中必须 exit 1」、两条规则、逐行豁免、
  后缀过滤，以及**仓库自身当前干净**。顺手修掉 `fixture_credentials.py` 里一处遗留 U+FFFD。

**`tools/e2e/fixture.py` 两个实际踩到的缺陷**（e2e 全流程真机实跑时暴露）

| 缺陷 | 旧行为 | 修法 |
|---|---|---|
| `verify` 拿错基线 | `src = DONE if exists(DONE) else STATE` —— 磁盘上残留上一轮的 `state.done.json` 时，新跑一轮的 verify 拿**上一轮水位**比，把当天正常的 5 行数据报成「行数 75 != 基线 70」 | 改为 `STATE` 优先（`choose_state_source`） |
| `verify` 抹掉 restore 的输入 | 比对完无条件 `DROP` 影子表；先 verify 后 restore 是很常见的顺序，随后 restore 报 `Table '_e2e_bak_xxx' doesn't exist` 并以退出码 2 中止 | 只在「比的就是 done」时删（`shadows_can_drop`） |

新增 `tools/e2e/test_fixture_state_source.py`（5 例，纯 stdlib 不连库）并接入 CI。

**真机实操结果**（本机 MySQL 8.0.42 / Redis / 后端 8080 dev）

- `l0_identity_gate.py` → **10/10**（为此起了 ai-service 8081 与 vite 5141）
- `e2e_review_appeal.py`（dry-run）→ 只读前置通过，打印写库计划，**零写入**，exit 0
- `e2e_review_appeal.py --execute --yes` → **五条断言全绿**（站内信 0.01s / score 与手工 SQL 一致 /
  公开列表 2→1 且家属侧 `isValid=false` / 越权 `3004` / 违禁词 0 处），exit 0
- `fixture.py snapshot → verify → restore → verify` → **全部回到基线**，影子表 0 残留
- 跑完 `stop-services.ps1` + 停掉 ai-service / vite，8080 / 8081 / 5141 均不再监听

### Fixed · E4 收口后的两轴代码评审整改（字段名 / 写库闸门 / 重复实现）

对 `v6.3...HEAD`（E4 收口那 18 个提交）跑了两轴评审（规范 + 规格），整改的实质问题：

**契约层（文档 ↔ 代码 ↔ 前端三处对齐）**

- `docs/api/08-admin.md` §29 响应表把有效性字段写成 `valid`、匿名字段写成 `anonymous`，
  而 VO 实际输出的是 `isValid` / `isAnonymous`（`docs/api/README.md` §七：布尔字段用 `is` 前缀，
  且两者需与 `ReviewVO` 同构）。照文档接的客户端会拿到 `undefined`。**三处一起改**。
- `vo/AdminReviewVO.anonymous` → `isAnonymous`，`AdminServiceReviewListTest` 同步。

**e2e 脚本（`tools/e2e/e2e_review_appeal.py`）**

- 补 `--execute` 闸门：默认 **dry-run**，不登录、不插夹具、不改评分快照，
  只做只读前置（口令 / `/health` / 四个种子账号 / 夹具订单）并打印写库计划；
  `--execute --yes` 才能跳过二次确认。此前它是「跑起来就写库」的。
- `MYSQL_PASSWORD` 缺失时改为 `exit 1`（`tools/e2e/README.md` 红线 2 原文要求，
  此前一律 exit 2，红线写下的码从未生效）。
- `assert3_ruling_visible` 删掉两个从头到尾没用过的形参；未使用的 `admin_id` 不再赋值。

**重复实现收敛**

- 新增 `service/support/ReviewTagCodec`：评价标签 JSON 的解析/序列化只此一份。
  此前 `ReviewServiceImpl#parseTags` 与 `AdminServiceImpl#parseReviewTags` 是逐字副本，
  靠注释「与对方同口径」维持一致 —— 漂移的表现是「同一条评价在两个页面上标签一个有一个没有」。
- `RegionCodeResolver.cityOf` 改为直接委托 `RegionMatchRule.cityOf`（此前是第二份实现，
  只靠一条「两份要相等」的测试维持）；补注释说明 `REQUIRED_CODES` 是映射表的**已知内容列表**
  而非匹配规则副本，不违反 ADR-0016「不另抄一份 Java 词表」。
- 新增前端 `composables/useReviewRuling`：两个裁定入口（投诉申诉 / 巡查页）共用的
  「可见性 / 目标评价 / 反查 loading / 已裁定拦截 / 成功后刷新」三件套。
  此前两处逐字各写一份，差别只在「评价对象从哪来」。

**前端**

- `ReviewRulingDialog.vue` 的用户可见文案去掉字面 Markdown（`**不可撤销**`），
  管理员不会再看到裸星号。

**测试与文档**

- `AdminAccessMatrixTest` 纳入 `GET /api/admin/review`（3 角色 403 / 未登录 401 / 管理员 200）
  与评分越界 400 四例 —— 契约 §29 的「错误场景」此前一条都没测。
- `RegionCodeResolverTest` 方法名改为 `docs/agents/testing.md` §6.1 要求的
  `methodNameShouldXxx` 形式。
- `docs/spec/E4-review-credibility.md` §一 Frontend 行从「未建 / 未接」改为「已交付」
  （与同文件 §10.1 对齐，此前一个文件自打两套说法）。
- `GLOSSARY.md` 的 `PhoneLayout` / `MobileLayout` 改名方向写反了（ADR-0007 是旧→新），已订正。
- 文档里的自指计数（`140 份 .md` / 门禁自测 `15 / 15`）改为「以脚本输出为准」，
  只保留带日期的快照口径 —— AGENTS.md §11 禁止跨文档手抄规模数字。
- `tools/scan_bad_chars.py` 此前就有 6 处 U+FFFD 未被拦住，本轮清零（`scan_bad_chars`
  **未接入 CI**，这是它漏到现在的原因；待接）。

### Added · E4 评价公信力闭环：跨进程 e2e 脚本交付（PRD §13.3 五条断言）

上一轮做文档路径对账时如实标注了第二个功能缺口：
`tools/e2e/` 下承诺的 e2e 脚本**从未交付**，现有覆盖只有三个**进程内**的后端测试类
（`ReviewRulingServiceTest` / `AdminControllerReviewTest` / `ReviewAccessMatrixTest`）——
鉴权、事务、通知、越权全是 Mock 的，尤其「回复 → 家属端 ≤ 3 秒收到站内信」这条**根本测不到**。

本轮补上 `tools/e2e/` 下的 e2e 脚本（**跨进程 + 真 HTTP + 真 MySQL + 真 Redis**），
覆盖 PRD §13.3 的五条演示断言。

**五条断言与实际判据**

| # | PRD 原文 | 脚本判据 |
|---|---|---|
| 1 | 回复 → 家属端 ≤ 3 秒收到站内信 | 家属令牌轮询 `GET /api/message?type=REVIEW_REPLIED`，命中 `bizId=订单 ID` 的那条且耗时 ≤3s（实测 **0.04s**）|
| 2 | 裁定 → 立即查 score 与手工 SQL 一致 | 接口 `averageScore` / `totalCount` 逐字同构对手工 SQL（口径 `is_valid=1 AND deleted=0`）|
| 3 | 裁定后公开列表 −1、家属订单详情带标注 | 列表 `total` 减 1；`GET /api/review/order/{id}` 的 `isValid=false` |
| 4 | 陪诊员 A 用 B 的评价 ID 回复 → `3004` | **业务码**必须是 `3004`（不是 HTTP 状态码 —— 后端对这类越权返 HTTP 200 + 信封里的业务码）|
| 5 | 全站 grep 违禁词 → 空 | 扫描面限定 + 显式文件级 allowlist（口径见下）|

> ⚠️ **第 5 条的口径与 PRD 原文不同（PRD 已同步补注）**：词表本体、守卫器、反面断言用例
> **本身就含这些词** —— 逐字按「全站 grep → 空」实现必然假红。
> 故改为「限定业务扫描面（`backend/src/main` + `frontend/src` + `ai-service/app`）
> + 显式文件级 allowlist（每条注明为何合法）」。
> allowlist 是**文件清单**而非「按目录跳过」：新增词表文件却忘了加进去，脚本会红并指路；
> 隐式豁免会让这条断言悄悄失效 —— 而它恰是防「医疗建议表述漏进产品」的最后一道网。

**夹具与自清**：脚本**自己造夹具**（往 `order_review` 插一条「未回复 + 属于某陪诊员」的评价，
挂在一条 COMPLETED 且尚无评价的订单上），跑完把这条及其副作用**全部删掉**
（夹具评价行 / 站内信 / 审计日志 / `companion_profile` 评分快照 / Redis 评分与未读缓存 /
本次登录产生的 `sys_login_log` 行）。**不依赖种子数据的当前状态** ——
种子评价早已被回复过，拿种子行当「未回复」用，第二次跑就会撞上 `6006 已回复`。

**验证**：`l0_identity_gate.py` 身份闸门 **10/10** 全绿 → 脚本 **5 条断言全绿、退出码 0**
→ `fixture.py restore` + `verify` **全部回到基线**（成对性 `REVIEWED 订单 31 == order_review 31`）。

**文档同步**：`docs/spec/E4-review-credibility.md` §9.3、`docs/spec/E4-tickets.md` T7、
`docs/prd/PRD-E4-评价公信力闭环.md` §13.3 第 5 条补注、`tools/e2e/README.md` 索引行 + 细节小节。

### Added · E4 评价公信力闭环：管理端两个裁定入口落地

上一轮做文档路径对账时如实标注了一个功能缺口：后端 `POST /api/admin/review/{id}/validity`
（评价有效性裁定）早已上线，`frontend/src/api/admin.js` 也封了 `rulingReview`，
但**全仓没有任何 .vue 调用它** —— 管理员看得见评价，却没有一个入口说「这条评价不算数」。
本轮把它补成端到端可用。

**新增后端端点 · `GET /api/admin/review`（评价巡查列表）**

- `docs/api/08-admin.md` §29 · 权限 ADMIN · 只读不写操作日志 · **零迁移**
- **为什么要新端点**：`GET /api/review/companion/{id}` 是「公开口碑」链路，
  硬编码只返回**有效**评价，管理员用它**永远看不到已被裁定无效的** ——
  而「裁完就从列表里消失」的评价等于从来没被巡查过。
  该端点不在 `/api/admin/**` 下，**不能**改它（`SecurityConfig` 只对 `/api/admin/**`
  做 `hasRole(ADMIN)`，改了会扩大公众可见性边界）
- `isValid` 三态：不传 = 全部 / `true` = 只看有效 / `false` = 只看已被裁定无效。
  「只看有效」的口径是 `is_valid = 1` **或** `is_valid IS NULL`，与 `ReviewVO.of` 的老数据兜底一致
- 新增 `AdminReviewQuery` / `AdminReviewVO`；`AdminReviewVO` 字段名与 `ReviewVO` 刻意对齐
  （两个入口把评价对象喂给同一个对话框组件，字段名分叉就得写两套取值判断）
- 姓名一律脱敏 —— 订单详情那条「全名豁免」只对详情页成立

**新增前端 · 两个裁定入口，共用一个对话框组件**

- `frontend/src/components/admin/ReviewRulingDialog.vue` —— 共用组件
  （口径 / 10–200 字校验 / in-flight 锁 / 单向裁定提示只此一份）
- `frontend/src/views/admin/complaint.vue` —— `REVIEW_APPEAL` 行加「裁定无效」按钮。
  评价 ID 的来源：`complaint` 表**没有** `review_id` 列（E4 零迁移），
  用 `complaint.orderId` 反查 —— `GET /api/review/order/{orderId}` 的归属校验
  `requireInvolved` 对 ADMIN 直接放行
- `frontend/src/views/admin/review-audit.vue` —— 评价巡查页（陪诊员 / 评分 / 有效性 / 时间四类筛选）
- `frontend/src/router/routes.js` —— `admin/review-audit` 一条（`W-14`）

**测试**

- 后端 `AdminServiceReviewListTest`（12 例）+ `AdminControllerReviewListTest`（2 例）；
  `AdminServiceImpl` 新增构造器参数，4 个既有测试类同步适配
- 前端 `ReviewRulingDialog.test.js`（7 例）
- `mvn -B verify` → **1564 例 / 0 失败**；`pnpm run lint:check` → 0 警告；
  `pnpm run test` → **27 文件 / 269 例全绿**

**文档同步**

- `docs/api/08-admin.md` §二 端点表 +1 行、新增 §29
- `docs/spec/E4-review-credibility.md` §2.5（新增端点契约）、§8.3（端点签名）、
  §10.1 / §10.2（前端交付状态）、§十的「未交付」警示块改为「已补齐」
- `docs/spec/E4-tickets.md` T5 → ✅ 已交付
- `docs/prd/功能拓展规划.md` 附录 A · RTM R-E4 → 标注管理端两个入口已交付
- `docs/agents/interaction-checklist.md` §2.7 / §2.8 / §4.10 三条新陷阱
  （多入口口径收敛 / 单向操作不给反向选项 / Boolean 筛选的「不限」怎么传）
### Fixed · V3.4 区域维度对新数据失效：区域码在写入时解析

**症状**：通过接口新下的订单、新提交的陪诊员资质，`service_region_code` 恒为 `NULL`。

**根因**：V7 迁移的 backfill 是**一次性的** —— 它只处理
`WHERE service_region_code IS NULL AND <文本列> LIKE '%<区县名>%'`，
也就是「迁移执行那一刻库里已有的行」。此后经 `OrderServiceImpl#create` /
`CompanionServiceImpl#upsertProfile` 写入的新数据<b>没人给它算区域码</b>。

后果不是报错，而是**区域维度静默退化**：只剩 `RegionMatchRule` 的自由文本回退，
它只有「命中 1.0 / 不命中 0」两档，**算不出 ADR-0016 决策 1 设计的「同市不同区 = 0.5」**。
更具体的失效场景：陪诊员填 `海口市美兰区`、订单地址写 `海口美兰区…` 时，
`address.contains(serviceArea)` 直接不命中 —— 同一个区，区域分从 1.0 掉到 0。

**修复**：新增 `util/RegionCodeResolver`，把解析搬到**写入时**。

| 写入点 | 输入 |
|---|---|
| `OrderServiceImpl#create` | `dto.getAddress()`（医院地址）|
| `CompanionServiceImpl#upsertProfile`（insert 与 update **两处**）| `dto.getServiceArea()`（服务区域）|

四条设计决定：

1. **单一真源，不另抄一份 Java 词表** —— 读的是迁移用的同一份
   `backend/sql/tools/region_code_mapping.json`，由 `pom.xml` 新增的
   `sql/tools → matching/` 资源段复制进 classpath（`<includes>` 精确到该文件名，
   不会把 `gen_*.py` / `.md` 一起搬进 jar）。
   两份词表的必然结果是「谁先过期」——而先过期的那份恰好是 `gen_region_codes.py`
   拿来生成回填的依据时，同一张表里就会出现两套映射口径。
2. **匹配语义与 V7 backfill 逐字同构** —— V7 是顺序执行的
   `UPDATE ... WHERE service_region_code IS NULL`，`IS NULL` 意味着<b>先执行的赢</b>。
   所以解析器按**映射文件顺序**返回第一个命中的区域码，
   而不是「最长关键词」或「最后一个」——否则回填出来的老数据与新写入的数据
   会在同一份地址上得出不同区域码。
3. **解析不出就留 `null`**（地址里没有任何区县名）—— 与 V7「映射不上的留空」同口径，
   绝不猜。留空时该维度仍走回退分支，行为与改造前一致。
4. **读不到就启动失败** —— 资源缺失 / JSON 解析失败 / 区域码重复 / 格式不合
   `<CITY>_<DISTRICT>`，一律抛 `IllegalStateException`。
   静默降级成「全部返回 null」会让区域维度悄悄退回「0 或 1 的赌博」且看起来一切正常
   —— 同 `ComplianceCheckUtil` / `SensitiveWordUtil` 的 fail-fast 纪律。

**实现形态**：静态工具类（同 `ComplianceCheckUtil` 范式），
**不新增注入依赖** → `OrderServiceImpl` / `CompanionServiceImpl` 的构造器未变，
5 个既有测试类（`OrderServiceTest` / `CompanionServiceTest` / `CompanionWorkStatusTest` /
`HallSortTest` / `AdminArbitrateTest`）零改动。

**测试**：新增 `RegionCodeResolverTest`（**18 例**）—— 八个区县名的典型地址形态 / 
只填区名的短形态 / null 与空白 / 无命中返回 null / 
**多区县名同时出现时按文件顺序取第一个**（钉住与 V7 的同构语义）/ 
映射表恰好 8 条且顺序固定 / `cityOf` 与 `RegionMatchRule.cityOf` 两处口径一致。

**验证**：`mvn -B verify` → **1568 例 / 0 失败**（1564 → +4 个参数化展开）。

**文档同步**：ADR-0016 新增「回填只覆盖存量 —— 运行期写入点」小节；
`docs/spec/V3.4-tickets.md` 新增偏差 `D-3.4-5`；
`backend/sql/tools/README.md` 修正「不参与运行时」的说法（新增例外说明）。

### Fixed · 文档路径对账：10 处悬空引用清零 + 门禁改全量

一次性清掉仓库里 10 处「文档引用已删除 / 改名 / 从未落地的文件」。它们都是历史遗账，
不在任何 diff 里，因此增量口径的 CI 永远碰不到 —— 单独一轮处理。

**A 类 · 真漂移（改引用，指向现在的位置）**

- `docs/plan/README.md` —— 「原 `plans/迭代计划.md`」「原 `plans/ui-rework.md`」两处括注：
  `plans/` 下这两个文件在文档收敛（`4d6b4f0`）时删除，说法改为「前身是迭代计划」而不裸引路径
- `docs/prd/功能拓展规划.md` §6.3 —— 交付物「新增 `docs/api/10-settlement.md`」从未落地：
  结算接口最终**并入既有文件**（`08-admin.md` §25–§27 + `09-statistics-export.md` §9），
  `10-` 编号后来给了 `10-file-upload.md`，文档已改正
- `docs/spec/desktop-adapt-v2.md` §4.1 —— `NlDialog.vue` 计划里写了却**最终没建**：
  改用 EP 原生 `el-dialog` + `useResponsive().isXs` 逐页绑 `:fullscreen`，表格里如实标注
- `tools/ai_flow/README.md` —— 补充「为什么 CI 改全量」的理由与两处目录级豁免

**B 类 · 历史快照（不动原文，改为目录级豁免）**

- `docs/plan/archive/2026-09-28-convergence-iteration.md`（3 处）—— 计划存档里
  `git rm PermissionProbeController.java` 的**执行步骤原文**；探针确实在 `038723a` 删了
- `docs/review/2026-09-17-m2-auth.md`（1 处）—— 评审记录引用被评审那天的代码位置

> 判据与既有的 `CHANGELOG.md` 豁免同源：快照类文档引用的是「当时」的路径，
> 让它随今天改名而失效等于篡改历史。**正确做法是新文档指向现在的位置。**

**C 类 · 功能缺口（文档如实标注，代码留待立项）**

- `docs/spec/E4-review-credibility.md` + `E4-tickets.md` —— 后端
  `POST /api/admin/review/{id}/validity` 已上线、`api/admin.js` 也封了 `rulingReview`，
  但**全仓没有任何 .vue 调用它**：`admin/review-audit.vue` 从未存在（`git log --all` 零命中），
  `admin/complaint.vue` 也无裁定入口 —— 「管理员裁定」当前只有 API 可达，管理端 UI 为零
- 同一处标注 `tools/e2e/e2e_review_appeal.py` **未交付**（spec T7 承诺的 5 条断言）；
  现有覆盖靠 `ReviewRulingServiceTest` / `AdminControllerReviewTest` / `ReviewAccessMatrixTest`，
  缺的恰是「真 HTTP + 跨进程」那层
- `docs/plan/gap-closure-2026-11.md` —— 四条链活动图**本轮不交付**（用户裁定，
  `CHANGELOG` 早有记录），原文按「新文档」列着却从未产出，已改为划线 + 决策说明

**门禁：增量 → 全量**

- `tools/ai_flow/gate_check.py` —— 新增 `PATH_CHECK_EXEMPT_DIRS = ("docs/plan/archive/", "docs/review/")`
  与 `path_check_exempt()`；**只豁免路径判定，围栏检查照旧**。`CHANGELOG.md` 的单文件豁免并入同一函数
- `.github/workflows/ci.yml` 的 `static-gates` job —— 文档校验从
  `--only md --base "$BASE..HEAD"` 改为 **`--only md --all-md`**；连带删掉
  「`base.sha` → `before` → `HEAD~1` 三级兜底」那段（它容易静默走 `exit 0`，
  表现是「门禁看着绿其实什么都没验」）与 `fetch-depth: 0`。全量 md 扫描在该轮实测 **~1.5s**
  （**份数不写进文档**：每加一篇 .md 就过期一次，要看就跑脚本，见 AGENTS.md §11）
- `tools/ai_flow/test_gate_check.py` —— 新增 `PathCheckExemptTest`（6 例）：
  存档 / 评审目录豁免、`CHANGELOG.md` 旧豁免不被误伤、普通文档不豁免、
  `docs/reviewsomething/` 不被前缀咒语命中、端到端确认存档文件的悬空不进结果。
  回归测试 **9 → 15 例**
- 门禁现状（**该轮口径**）：全量 md 扫描「悬空 0 处 / 围栏 0 处不闭合」· 门禁自测 **15 / 15**
  —— 后续 T7 又 +3 例（`docs/reports/` 被扫到 / 根 `reports/` 被跳过 / 构建产物任意层级都跳）
  → **18 例**，见 `plans/e4-handoff-completion.md` §T7。份数与用例数以脚本实测为准，此处不抄。

> 遗留（本轮不动，待立项）：E4 裁定入口的前端落点、`tools/e2e/` 的跨进程 e2e 脚本。

### Changed · UI 走查三项待决项定案（N1 / N2 / N3）

- **N1 触控区取 44px（普通形态）** —— 44px 是 WCAG 2.2 / Apple HIG 的通行下限；
  48px 会把列表每行再撑高 24px，与 VISUAL_DENSITY=6 冲突。
  **老人模式的 ≥48px（主按钮 56px）是另一条硬约束，不变。**
  规范同步到 [`docs/design/design.md`](docs/design/design.md) v1.3 与
  [`docs/agents/frontend-conventions.md`](docs/agents/frontend-conventions.md)
- **N2 表格操作列点击区** —— 窄屏 <768px 提到 **44px**（`NlAdminTable` 卡片操作区）；
  桌面 ≥1280 **维持 EP 默认 24px**：想在不改行高的前提下提到 32px 做不到
  （`.el-table .cell` 的 `overflow: hidden` 会把外扩的命中区一起裁掉），
  真要 32px 只能让 13 个管理端页面的表格整体行高 +8px，密度代价过大
- **N3 管理端在手机形态的定位** —— **桌面优先 + 窄屏兜底不破版 + 一次性提示**，
  不硬拦截、不做移动端专用重排：管理员在门诊现场用手机处理投诉 / 仲裁是真实路径，
  拦截会直接堵死业务。窄屏提示条已落地（可关闭，localStorage 记忆）
- 落地文件：`frontend/src/components/NlAdminTable.vue` ·
  `frontend/src/layouts/AdminLayout.vue` · `frontend/src/utils/auth.js`
- 新增单测：`frontend/src/utils/__tests__/auth.test.js`（4 例，提示条关闭状态读写）
- 门禁：`pnpm run lint:check` 0 警告 · vitest **262 / 262** 全绿（26 个文件）

### Fixed · 移动端触控区与管理端窄屏溢出（PR #37）

- 管理端顶栏在 390px 下撑出视口（13 个页面全中，溢出 +10~17px）→ 无溢出；
  窄屏隐藏老人模式开关与用户昵称 / 角色标签，页面标题超长省略
- 老人档案卡「解绑 / 删除」由 24px 竖排小按钮改为卡片底部整行 44px 等分操作栏
- 家属 / 陪诊员订单列表筛选项 31px → 44px，补右侧渐隐提示；陪诊员端补 `overflow-x`
- 全局移动端规则补 `.el-button--small` 的 44px 兜底 —— 原规则刻意豁免 `--small`，
  列表里的「删除 / 查看 / 抢单」普遍只有 24px
- 走查记录：[`docs/reports/UI快速走查与修复记录-2026-11-23.md`](docs/reports/UI快速走查与修复记录-2026-11-23.md)
  （51 路由 × 2 视口 = 102 快照）

### Changed · 前端依赖升级

- `axios` 1.20.0 → **1.21.1**（PR #32）
- `vitest` 5.0.1 → **5.1.0**（PR #30）
- `@vitejs/plugin-vue` 5.2.4 → **6.0.11**（PR #31）

三项均由 Dependabot 提 PR，经人工审查后合并：改动只落在 `frontend/package.json`
与 `frontend/pnpm-lock.yaml`，不触碰任何业务代码。合并后按合并后的 lockfile 实跑
CI 同款命令：`lint:check` 0 警告 · vitest **258 / 258** 全绿 · `build` 成功。

### Fixed · Node 下限声明与依赖实况对齐

- `frontend/package.json` 的 `engines.node`：**22.10.0 → 22.12.0**
- README 前置条件表与 `docs/deployment.md` §1 环境要求表同步为 **22.12+**
- 原因：`@vitejs/plugin-vue@6.0.11` 要求 `^20.19.0 || >=22.12.0`，
  `vitest@5.1.0` 要求 `^22.12.0 || ^24.0.0 || >=26.0.0` —— **22.12 是两者的共同下限**。
  原声明 22.10 会让 22.10 / 22.11 的本地环境装上跑不起来的组合；CI 跑 Node 24 所以一直是绿的，
  问题只在本地装依赖后运行时才暴露
- 同步点见 [README 快速开始](README.md#快速开始) 与 [部署文档](docs/deployment.md)

### Fixed · 静态门禁「悬空路径」误判（本地绿 / CI 红）

- `tools/ai_flow/gate_check.py` —— 删掉手抄 `.gitignore` 的白名单
  （`GITIGNORED_PATH_PREFIXES`），改为 `git check-ignore` **问 git 本身**；
  同一路径多次引用只报一次
- 连带修掉一个只会在 Windows 复现的隐蔽坑：`git check-ignore --stdin` 的输入若带 CRLF，
  git 会把行尾 `\r` 当成路径的一部分导致匹配失败 —— 而 Python 的 `text=True`
  恰好在 Windows 上把 `\n` 翻成 `\r\n`。实现改走**字节**输入
- **影响面**：README 引用 `ai-service/.env`（按红线刻意不入库）此前会被判成「悬空路径」，
  于是**任何改动 README 的 PR 都在 CI 上红、而本地绿**
- **新增** `tools/ai_flow/test_gate_check.py` —— 门禁脚本自己的回归测试（9 例，纯 stdlib）：
  被忽略的文件不算悬空 / 真·不存在的路径仍然要报 / Windows 换行不能吃掉匹配
- `.github/workflows/ci.yml` 的 `static-gates` job 在跑完原有两项**之后**跑该回归测试 ——
  门禁自己有 bug 时门禁自己也会放行，顺序必须是「先验证门禁本身可信，再让它去验仓库」
- 规则本体仍然只有一处（就是 `.gitignore`），CI 与本地共用同一份脚本

### Docs · 版本标签规范落地

- `docs/agents/git-workflow.md` §7.4 —— 双层标签（`vX.0` 里程碑 + `vX.Y` 功能单元）
  + 触发判据 + message 模板 + 编号映射表
- `plans/git-tagging-plan.md` —— 标签方案的执行计划

### 门禁与规模

- 静态门禁全绿：密钥体检（1144 个入库文件）· 指标字典 parity（64 条）· 错误码双向一致（72 个码值）·
  文档三项校验 · **门禁脚本自测 9 / 9**
- 前端 vitest **262 / 262**（26 个文件）+ lint 0 警告 + build 成功
- 后端 surefire 实跑 **1550** 条全绿；AI 助手 pytest 全绿
- 规模数字取数：`python tools/repo_metrics.py --base v6.0`（基线 ref = **v6.0**）——
  端点 **138** / 表 **29** / Controller **25** / 后端主代码 **484** / 前端路由 **54** /
  E2E 用例实跑 **272**（23 个文件）
- ⚠️ **上面的数字是 `--base v6.0` 那次的实跑结果，不是当前值**。要引用当前规模就现跑
  `python tools/repo_metrics.py`，不要照抄本段（`AGENTS.md` §11 末条）。

### Fixed · V6.7 健壮性加固（Git 标签 `v6.7`）

- **Redis 与数据库事务解耦**：计数 / 幂等键的 Redis 写入不再跟着数据库事务回滚，
  避免「事务回滚了但 Redis 里已经扣掉配额」这类只在异常路径出现的静默偏差。
- **幂等键泄漏**：命中幂等后未释放的键补上释放路径，否则同一键会永久占用配额。
- **无界查询收敛**：几处没有上限的列表 / 聚合查询补上边界，避免数据量增长后单次请求拖垮连接池。
- **抄送失败不再重发主提醒**：主提醒已发出、抄送失败时只重试抄送，
  不再把整条提醒重发一遍（收件人会收到两条同样的消息）。
- **确定性闸门**：给 agent 环境补 5 道可复跑的确定性检查（`tools/ai_flow/gate_check.py` 扩展）。
- 新增 4 组行为测试：`CompanionCertReminderTest` / `MessageServiceTest` / `MessageSseHubTest` /
  `MybatisLambdaCacheCompletenessTest`。

---

## [V4.0] · 2026-11-13 · 作品集化迭代：九项能力落地

把 V3.x 时代被「禁止引入外部依赖」阻塞的三件事 —— **找回密码**、**站外提醒**、**注销与数据导出** —— 解开，
并补上工程底色：测试欠账清零、漏服触达闭环、结算与体征、运营参数可调化。
规划见 [V4 迭代规划](docs/plan/iteration-plan-v4.md)；本段按**实际落地**记，不按草案记。

> 本段对应提交窗口 `v4.0..817a7c5`（131 个提交，2026-10-21 → 2026-11-13）。

### Added · P0-1 账号注销与个人数据导出

- `POST /api/user/deactivate` —— 家属 / 陪诊员；需**当前密码复验** + `confirmText` 固定串二次确认
- `GET /api/user/data-export` —— EasyExcel 流式导出（资料 / 绑定老人 / 订单 / 评价 / 消息），全过 `MaskUtil`；
  **仅本人**，userId 取自令牌，**禁止入参指定**
- **有进行中订单时拒绝注销** —— 新错误码 `11001`，`data` 带 `pendingOrderCount`
- 注销副作用：`sys_user.deleted=1` + `status=DISABLED`、`pwd:version` 递增（**旧 token 立即 401**）、
  姓名 / 手机号 / 身份证去标识化、家属绑定关系逻辑删除（老人档案保留）
- **实导实核**（2026-11-12）：`fam001` 导出 7202 字节 xlsx，解包全 XML 扫描 —— 完整手机号 **0**、
  身份证号 **0**、BCrypt 哈希 **0**；正向对照脱敏手机号 `138****0001`、脱敏姓名 `张*海` 存在

### Added · P0-2 漏服提醒触达闭环（E1a）

- 抽 `ReminderDispatcher` 策略接口，`InternalMessageReminderDispatcher` 为默认实现（站内信）
- `notifyFamily` 拆出 `notifyOnDutyCompanion` —— 当天有 `ACCEPTED / IN_SERVICE` 订单时，
  漏服提醒**同时**投递该单陪诊员；无陪诊订单时行为与现状一致
- 新消息类型 `MEDICATION_MISSED`，`link_url` 指向订单详情
- 30 分钟扫描节奏与 Redis 锁粒度**不变**（既有压测结论不失效）；提醒文案过合规词表（禁含剂量）

### Added · P0-3 测试欠账清零

- 新增 `MedicationSchedulerTest` 补 `task` 包覆盖 —— 2026-11-12 实测 `task` LINE **76.60%**、
  `service` LINE **79.10%**（门禁 60%）
- e2e 脚本统一清理收尾 —— 修 `internal_message` 残留导致**连跑第 2 遍假失败**（BUG_LIST **L1**）
- E10 乐观锁 `version` 断言口径漂移订正（BUG_LIST **L7** → 已修复 #14）

### Added · P1-1 自助找回密码（短信通道接入）

- `POST /api/auth/sms-code` + `POST /api/auth/forgot-password`
- 新错误码 `1008`（验证码错误或已过期）/ `1009`（操作过于频繁）
- 验证码存 Redis、**5 分钟过期**、连错 **5 次**作废；手机号不存在与存在**同响应**（防枚举）
- 重置成功 → `pwd:version` 递增，旧 token 全失效
- 通道抽象 `SmsSender`（`AliyunSmsSender` / `MockSmsSender`）+ `SmsTemplateRouter` 按场景路由；
  `SmsProperties` **启动期校验**，模板配错即启动失败（不静默降级）

### Added · P1-2 陪诊 → 用药贯通（就诊小结转用药计划草稿）

- `POST /api/medication/plan/from-order/{orderId}` —— 仅本单下单家属（他人 `3004`）
- 草稿**不含剂量**（红线-1）：只带药品名 + 频次 + 计划时间，剂量由家属在正式计划页手工录入
- 草稿**不落 `medication_plan` 正式表**（复用前端 `orderDraft`），家属确认后才调 `POST /api/medication/plan`
- 重复转入改用专用错误码 `11002` + Redis **30 分钟**判重（草稿不落库，故未做永久性一单一转）
- 放开 `REVIEWED` 订单转入；小结含合规词时仍由 `3007` 拦截

### Added · P1-3 站外提醒（短信）

- `V8__sms_notification.sql` —— 偏好 / 发送回执 / 幂等 / 死信四表
- 提醒开关落在**按用户**的 `notification_preference`（`GET` / `PUT /api/message/notification-preference`）——
  经 2026-11-12 复核，粒度定为**按用户全局开关**，不实现按计划逐条配置与语音外呼
- 短信编排：幂等键（含 userId）/ 静默时段 / 指数退避 / 死信 / 日频控；
  **站内信发送失败不阻断站外短信**
- 静默时段同时尊重家属个人开关（与全局开关取**与**）；`SmsRetryScheduler` 负责退避重试
- 用药任务删除时作废未发送回执，频控只计有效任务

### Added · P2-1 结算闭环收口

- `GET /api/admin/settlement`（核对台账）· `POST /api/admin/settlement/{orderId}/confirm`（单条核定）·
  `POST /api/admin/settlement/batch-confirm`（批量逐项）· `GET /api/settlement/export`（结算单导出）
- 新错误码 `8004`（订单状态不可结算核对）；核定写 `admin_oper_log`（新增操作类型）
- 导出列不含敏感字段；文案无「提现 / 支付」字样（**在线支付红线**不变）
- 金额口径 `actual_fee` 缺失时回退 `fee`（已写进接口文档）
- spec：[V4-P2-1 结算闭环](docs/spec/V4-P2-1-settlement-spec.md)

### Added · P2-2 健康档案结构化（体征记录）

- `V9__vital_sign_record.sql` —— 1 张表 + 去重唯一键
- 家属 4 端点：`GET` / `POST /api/family/elder/{elderId}/vitals`、
  `GET /api/family/elder/{elderId}/vitals/trend`、`DELETE /api/family/vitals/{recordId}`
- 老人 2 端点（**只读**）：`GET /api/elder/vitals`、`GET /api/elder/vitals/trend`
- 陪诊员 3 端点：`GET` / `POST /api/execution/{orderId}/vitals`、
  `DELETE /api/execution/{orderId}/vitals/{recordId}`
- 权限口径：ELDER 写请求 **403**、未映射写方法 **405**；
  归属校验下沉 Service（家属 A 不能录家属 B 的老人）
- **只做记录 + 趋势展示，无任何评估 / 预警文案**（红线-1）
- 前端：`components/health/{VitalSignForm,VitalTimeline,VitalTrendChart}.vue` + 家属 / 老人 / 陪诊员三端入口；
  静态设计稿 [p2-2-vitals-design](docs/design/p2-2-vitals-design.html) + 浏览器验收截图
- spec：[V4-P2-2 体征](docs/spec/V4-P2-2-vitals-spec.md)

### Added · P2-3 运营参数可调化

- `V10__operation_param.sql` —— 只写 `sys_dict` 种子行，**不改表结构**（`ON DUPLICATE KEY` 幂等）
- `GET /api/admin/operation-param` · `PUT /api/admin/operation-param/{code}` ·
  `GET /api/admin/operation-param/logs`（留痕分页）
- `OperationParamCache` 缓存 TTL **≤ 60s** 热生效；**优先于 `application.yml` 与环境变量**
- 迁字典 **4 项**：漏服阈值 / 催单限频 / 导出上限 / 短信日频控
- 只搬运营阈值，不搬技术配置（数据库连接等）；字典变更留审计

### Changed · V3.7 之后的工程基建轮（2026-10-21 – 10-25）

> 助手侧（`ai-service`）的评审修复与 FAQ 问法池已并入上方 **[V3.7]** 段落，此处不重复记账。

- **UX 交互审计轮** —— 真实「记住我」、共享校验与二次确认助手（`utils/validation.js` / `confirm.js`）、
  路由守卫与 keep-alive key + 导航徽标、家属下单流程、陪诊员大厅 / 执行 / 工作台、老人页三态与空态、
  管理端列表分页与空态逻辑抽共享（`composables/usePagedList.js` / `utils/pagination.js`）；配套 Playwright 回归守卫
- **e2e 工具化** —— L0 服务身份闸门、A-2 可达性脚本、A-1 越权矩阵探针、探针令牌过期识别、
  ws 归因前置探测、captcha 竞态容忍
- **`tools/repo_metrics.py`** —— 仓库规模指标一键取数（引用规模数字前先现取，勿手抄）
- **`AGENTS.md` 拆分** —— 根目录只留红线 / 导航 / 底线 / 验收清单，细则落到 `docs/agents/`（11 份主题文件）
- **安全修正** —— 管理员用户列表姓名脱敏（`AdminUserVO`）；密码重置结果如实回显（`ResetPasswordResultVO`），不吞失败

### Changed · 根目录文档收敛（2026-11-12）

- **根目录只保留四个文件**：`README.md` · `AGENTS.md` · `GLOSSARY.md` · `CHANGELOG.md`。其余文档收敛进 `docs/`：
  `银龄伴诊项目计划书.md`（含 `_files/` 配图）→ `docs/plan/`、`验收报告.md` → `docs/reports/`、
  `PLAN.md` → `docs/plan/gap-closure-2026-11.md`、`script.md`（本地汇报脚本）→ `docs/reports/script.md`。
- 同步修正引用与索引：`AGENTS.md` / `README.md` 目录树、`docs/README.md`、`docs/plan/plan.md`、
  `docs/deployment.md`、验收报告自引用、`presentation/` 本地脚本引用。

### Fixed · 代码欠账收口（2026-11-12 · `feature/plan-gap-closure`）

- **BUG_LIST L2**：陪诊员评分快照改为**单条原子 `UPDATE`**（新增 `CompanionScoreSnapshotMapper`，
  `AVG`/`COUNT` 子查询与写入同语句，口径 `is_valid=1 AND deleted=0`），消除「先读后写」丢失更新窗口；
  评价三个测试类断言同步迁移（commit `7889b68`）。
- **BUG_LIST L3**：`application.yml` 显式声明 `nianglin.export.max-rows: 10000`，与三处 `@Value` 回落值对齐
  并注明 OPS_PARAM 在线优先（commit `13ba01f`）。
- **BUG_LIST L6**：解除 —— 2026-11-12 实测 `service/**` LINE **79.10%**、`task` **76.60%**（门禁 60%）。

### Added · 计划书交付物（缺口轮）

- **`docs/user-guide.md`** —— 用户手册：家属 / 陪诊员 / 老人 / 管理员四角色操作步骤 + 现有截图，
  含合规声明与 FAQ（计划书迭代三/五交付物，此前全仓缺失）。
- **`docs/deployment.md`** —— 部署文档：本机 dev 五进程启动 / prod fail-closed 配置 / 备份恢复 / 排障表
  （计划书迭代五交付物）；Docker 一键部署经确认**不交付**，如实列为二期展望。

### Changed · 文档状态与验收收口（2026-11-12）

- `docs/prd/功能拓展规划.md` 附录 A RTM 逐条对代码核验：**8 条全部已落地**（v1.1，含 G4/G7 解锁）。
- `docs/plan/iteration-plan-v4.md` §7、`V4-P2-1` / `V4-P2-2` spec 验收清单逐项核验勾选（证据入注）。
- `docs/spec/desktop-adapt-v2.md` 三个待跑 playwright spec 实跑勾选；人工手测项如实标注未做。
- `.github/workflows/ci.yml` 注释口径对齐当前实测（surefire **1520** / vitest **251·23 文件** /
  `@SpringBootTest` **29 处** / **113** 个 `*Test.java`）。
- 验收报告（当时在根目录，现 `docs/reports/验收报告.md`）刷新复核轮：硬门禁全绿（L0 10/10、Playwright 272、越权矩阵 100 次 0 违规、
  导出文件敏感字段扫描 0 命中），结论升为**通过**（影片/PPT 相关项标注范围外）。
- `docs/README.md` 索引新增 user-guide / deployment 两行。

> 注：计划书迭代一交付物「活动图」经用户裁定**本轮不交付**，不计入缺口。

把散落在仓库各处的文档收敛到 **根目录三入口 + `docs/` 分区** 的结构。

### Changed · 文档归档

- **根目录只保留三个入口**：`README.md`（对外基线）· `AGENTS.md`（AI 协作规范）· `GLOSSARY.md`（领域词汇表）。
  `CHANGELOG.md` 按通用惯例留在根目录。
- **`docs/plan/plan.md`** —— 原根目录 `plan.md`（模块拆分 + 验收标准），与 PRD 同层归入工程计划区。
- **`docs/design/design.md`** —— 原根目录 `design.md`（前端设计规范，视觉唯一真源）。
- **`docs/reports/`** —— 原根目录 `TEST_REPORT.md` + 原 `docs/agents/reports/`（21 份测试 / 基线 / 压测报告）合并为单一报告区。
- **`docs/plan/iteration-plan.md`** —— 原 `plans/迭代计划.md`（V3.x 迭代规划）。
- **`docs/plan/ui-rework.md`** —— 原 `plans/ui-rework.md`（R4 / R5 / R6 UI 重构计划）。
- **`docs/plan/archive/`** —— 原 `docs/superpowers/plans/`（已执行完毕的收敛迭代实施计划存档）。
- **`docs/README.md`** —— 新增：文档总索引（分区表 + 阅读路径 + 命名约定 + 维护约定）。

### Changed · 术语表唯一真源

- **`GLOSSARY.md` 现在是术语表正文**，原 `CONTEXT.md` 的全部术语内容已并入，**`CONTEXT.md` 予以删除**。
- 原因：本机安装的工程技能（`/domain-modeling` 写入方与 `/tdd`、`/diagnosing-bugs`、`/improve-codebase-architecture`、`/wait-what`、`/pr`、`/codebase-design` 读取方）**读写两端都硬编码 `GLOSSARY.md`**。原先「`CONTEXT.md` 为正文、`GLOSSARY.md` 为别名指针」的安排已与实际技能契约漂移 —— 读取方拿到的是指针而非术语。
- `docs/agents/domain.md` 与 `AGENTS.md` §Agent skills 同步改为「唯一真源，无别名文件」。

### Fixed · 引用一致性

- 全仓文档引用随文件移动同步重写（Markdown 链接按相对位置几何重算，非字符串替换）。
- 顺带修好 14 处历史断链（原指向 `plans/迭代计划.md`、`docs/agents/reports/` 的失效链接）。
- `backend/sql/tools/`、`frontend/`、`ai-service/` 中指向文档的注释与路径字面量同步更新。

> ⚠️ **未改动**：`docs/api/**`、`docs/spec/metric-dictionary.md`（CI 门禁真源）、`docs/db/**`（脚本生成物）——
> 这三处被 CI 与后端工具硬编码引用，迁移会静默失效。

---

## [V5.0] · 2026-11-16 · 三阶段提醒闭环与工程工具链

在 V4 的九项能力之上补三条**主动触达**链路 —— 漏服多级升级 / 检查准备提醒 / 健康证到期 ——
并把「找回密码去短信化」这条 ADR 决策落地，最后接上 AI 日常工作流工具层与静态门禁。

> 本段对应提交窗口 `817a7c5..d1d7f43`（37 个提交）。

### Added · 阶段 A · F2 漏服多级升级（V5 · A1-A4）

- `V11__medication_notify_level.sql` —— `medication_task` 增 `notify_level` 列
- **三级阶梯**：30 分钟 → 家属 · 2 小时 → 陪诊员 · 24 小时 → 管理员
- 新消息类型 `MEDICATION_ESCALATED`；升级级别从 Java 侧解析，**不开新列**
- 短信**按级去重**：`dedup_key = medication-missed:{taskId}:{level}:{userId}:{yyyy-MM-dd}`
- 每级日上限默认 **3**（每级各一份）；运营参数启用时**优先于**代码默认值
- 门禁全绿 **1540 / 1540**

### Added · 阶段 B · F1 检查准备提醒（V5 · B）

- `V12__exam_prep_dict.sql` —— `EXAM_PREP` 静态字典种子 **6** 条
- `GET /api/exam-prep` —— 契约见 [14-exam-prep](docs/api/14-exam-prep.md)
- 新消息类型 `ORDER_EXAM_PREP`；就诊**前一天**站内信提醒（`ExamPrepScheduler`）
- FAQ 补 **3** 条、问法池补 **15** 条（确定性检索验收全绿）
- 评审修复轮：LIMIT 下推、失败释放幂等键、每小时重扫、按受众文案
- 门禁全绿 **1550 / 1550**

### Added · 阶段 C · F3 健康证到期校验与提醒（V5 · C1）

- 新错误码 `2011`（健康证已过期）；陪诊员申请可录入到期日 `healthCertExpire`
- 新消息类型 `HEALTH_CERT_EXPIRING` + `CompanionCertExpireScheduler` 到期前站内信提醒

### Changed · 找回密码去短信化（ADR-0021）

- 验证码由**后端直接回传**、前端自动填充 —— 流程不再依赖真实短信通道
- 删除 `SmsScene.VERIFICATION` 与 `ALIYUN_SMS_TEMPLATE_CODE_VERIFICATION` 两处短信依赖
- 验证码 TTL **5 分钟**、连错 **5 次**作废
- 频控三层：同手机号 **60 秒 1 次** / 同 IP **1 小时 20 次** / 同手机号 **1 自然日 10 次**
- 决策记录：[ADR-0021](docs/adr/0021-forgot-password-code-direct-return.md)（已接受 · 2026-11-13）
- 门禁全绿 **1550 / 1550** + e2e **16 / 16**

### Fixed · V4 + V5 联调三缺陷

- **undefined 请求** · **注销笔数缺失** · **401 弹窗堆叠** —— 逐条修复并复验
- ego-browser 实测 **11 项全通过**，3 缺陷记录在案：
  [联调测试报告](docs/reports/intl-test-v4v5-2026-11-14.md)
- 门禁全绿 **258 / 258** + lint + build

### Added · 两份测试方案文档

- [UI 测试方案](docs/reports/UI测试方案.md) · [功能测试方案](docs/reports/功能测试方案.md)

### Added · AI 日常工作流工具层与 static-gates CI job

- `tools/ai_flow/` —— `gate_check.py`（静态门禁）· `handoff.py`（交接）· `impact_map.py`（影响面）
  + [README](tools/ai_flow/README.md)
- `.github/workflows/ci.yml` 新增 `static-gates` job —— 错误码双向一致（`ResultCode` ↔ 接口文档总表）
  + 文档三项校验（代码围栏成对 / 引用路径真实存在）
- **规则本体只有一处**：CI 与本地跑的是**同一份** `tools/ai_flow/gate_check.py`
- `restore_clean_baseline` 水位定案 **40075 / 48572** + 对账文案收口 + 回归测试
- 种子口令白名单补 **2** 条

### Changed · 依赖升级

- `vue` 3.5.42 → **3.5.44**
- `@playwright/test` 1.63.0 → **1.64.1**
- `echarts` 5.6.0 → **6.1.0**
- `actions/setup-python` 5 → **7**

### Docs · 文档同步

- 新增 `docs/api/14-exam-prep.md`；`docs/api/` 01 / 02 / 03 / 05 / 07 / 08 与 `README.md` 同步
- 新增 [ADR-0021](docs/adr/0021-forgot-password-code-direct-return.md) 与
  [AI 日常工作流契约](docs/agents/daily-ai-workflow.md)
- `docs/db/**` 按真实库重新生成

### 门禁与规模

- 后端 surefire 实跑 **1550** 条全绿；前端 vitest **258** 条全绿 + lint + build
- `python tools/check_secrets.py` · `python tools/check_metric_dict_parity.py` ·
  `python tools/ai_flow/gate_check.py` 全绿
- 规模数字取数：`python tools/repo_metrics.py --base v3.0`（基线 ref = **v3.0**）——
  端点 **138** / 表 **29** / Controller **25** / 后端主代码 **484** / 前端路由 **54** /
  E2E 用例实跑 **272**（23 个文件）

### Known · 遗留（本轮未改）

- `.github/workflows/ci.yml` 文件头注释仍写「1520 条后端测试 / 251 条前端单测 / 113 个 `*Test.java` /
  28 处 `@SpringBootTest`」，而 V5 阶段实测已到 surefire **1550**、vitest **258**、
  `*Test.java` **117**、`@SpringBootTest` **29**
  （取数 `python tools/repo_metrics.py --base v3.0`）—— **CI 注释与真实口径漂移**，
  属 CI 配置文件，本轮改动范围未含，留待单独一轮处理
- `check_seed_password` 仍只在本地总闸门，**CI 未覆盖**

---

## [V3.7] · 2026-10-21 · 家属智能助手

让家属**用自然语言**问到平台规则，并看懂「为什么推荐这位陪诊员」。
产品与工程契约见 [PRD](docs/prd/PRD-V3.7-家属智能助手.md) /
[spec](docs/spec/V3.7-assistant-spec.md) /
[ADR-0020](docs/adr/0020-assistant-boundary-and-recommendation-guardrail.md)。

### Added · 新增

**独立 `ai-service`（Python 3.12 + FastAPI + LangChain）**

- `ai-service/app/` —— FastAPI 应用（`main` / `intents` / `knowledge` / `guard` / `llm` / `prompts` / `actions` / `service`）
- 端口 **8081**，**只监听 `127.0.0.1`**；浏览器只与 `/api` 说话
- **不配置 LLM 也能跑**：未配置 `LLM_BASE_URL` 时降级为**基础模式**，回答直接给 FAQ 标准答案原文（`degraded=true`）
- 决策链**写死在代码里**（输入护栏 → 意图分类 → FAQ 检索 → 事实装配 → 叙述 → 输出护栏），**不使用自主 Agent**

**后端门面**

- `POST /api/assistant/chat` —— **仅 `FAMILY`**（ELDER / COMPANION / ADMIN → 403）
- 新开 **10xxx** 错误码段：`10001` 提问过于频繁 / `10002` 智能助手暂时不可用 / `10003` 问题内容包含违规表述
- `config/AssistantProperties` —— 配置化 + **启动期校验**（配错即启动失败）

**共享合规词表抽出**

- `backend/src/main/resources/compliance/medical-advice-words.txt` —— 禁用词从 `ComplianceCheckUtil` 硬编码抽出为**共享资源文件**
- Java 与 Python **读同一份**，两侧都**启动期 fail-fast**（读不到 / 词数过少 → 启动失败）
- **命中即拒，不打码后放行**

**FAQ 知识库**

- `ai-service/knowledge/faq.json` —— **30 条**，每条带 `source` + `anchor` 指向 `docs/api` 真实锚点
- `tools/check_faq_anchors.py` —— 校验条目格式、锚点是否仍存在、答案是否含禁用词（**FAQ 过期会静默失真，这道闸门是硬失败**）

**前端**

- `views/family/assistant.vue` + `api/assistant.js` —— 家属端 `/family/assistant` 页面
- 路由 `module: M14` / `code: M-33` / `elderlyHidden: true`
- 助手**只填下单草稿**，**永不自动建单**；推荐叙述**只转述** `reasons` / `mismatches` / `notes` 三段

**CI**

- `.github/workflows/ci.yml` 新增 `ai-service` job（`setup-python` + pip 缓存 + `pytest tests -q`）

### Fixed · 评审收口（2026-10-21 第二轮）

> 详见 [评审报告](docs/review/2026-10-21-v3.7-assistant.md)。两轴共 **9 项确认缺陷**，全部已修并被测试锁住。

- ★ **LLM 路径从未真正跑过** —— `app/llm.py` 从 `langchain.prompts` 导入，而 **LangChain 1.x 已移除该模块**
  （模板类搬到 `langchain_core.prompts`），导入失败被兜底逻辑吞成 `NullProvider`：
  模型配得好好的，回答却永远是 FAQ 原文，且**所有测试都绿、所有日志都说「已启用」**
- **`UNKNOWN` 不经大模型** —— 此前模型会拿着「没命中任何 FAQ」的事实**硬编一个答案**
  （实测编出五步下单流程，且 `sources` 为空）。改为固定澄清话术
- **推荐无候选不走模型** —— 此前模型会生成「**命中理由** - 现有事实中未提供具体陪诊员的画像…」这种三段空壳
- **输出护栏新增距离措辞拦截** —— 「离得近 / 就在附近 / 距离近」→ 纠正为「距离维度无法计算（陪诊员尚未填写坐标）」。
  该纪律原先只写在 prompt 里，**代码层零兜底**；而把「算不出来」说成「很近」会让**正在挑陪诊员的家属**据此做决定
- **草稿只在真的抽到就诊信息时产出** —— `elderId` 是会话上下文自动补的，不算「抽到」
- **草稿不再凭空补 `09:00:00`** —— 只找到日期没找到时刻时留空，让家属在确认页自己补
- **回答统一去除 Markdown 标记** —— 前端是纯文本渲染，不解析 Markdown
- **Java 本地兜底路径同样过派单措辞护栏** —— 此前只做医疗词表整段替换，契约要求的护栏只兑现了一半
- **限流提示显示后端给的真实原因** —— 统一显示「助手暂时没有响应」会让用户以为服务挂了
- **`check_faq_anchors.py` 改为读共享合规词表** —— 原先内嵌一份副本，违反「不要另抄一份词表」；
  且真源加词时这道门禁**不会红**

### Added · FAQ 关键词覆盖

- `ai-service/knowledge/faq-question-pool.json` —— **179 条**模拟问法（30 条 FAQ × 6 条，剔除 1 条医疗意图问法）
- `tools/gen_faq_questions.py` —— 生成与回填工具（**默认不联网、不写文件**）
- `ai-service/tests/test_faq_coverage.py` —— 覆盖门禁（召回 / 不抢占 / 无医疗意图 / 关键词上限 / 易混对）
- 关键词回填后，问法池召回率 **34.4% → 97.2%**，抢占 **0**
- ⚠️ 问法是**大模型生成的模拟问法，不是真实用户数据** ——
  PRD 风险表第 5 条「FAQ 覆盖面未经真实用户验证」**保持未关闭**，
  只能靠上线后的未命中问题回流关闭

---

## [V3.3 – V3.6 评审收口] · 2026-10-21 · 代码评审发现项修复

对 `c735693..de994b3`（V3.3 – V3.6 四版）做 Standards / Spec 两轴评审后的收口。
**零新增错误码**，全部复用既有段位。

### Fixed · 评审发现项

**匹配可解释性拆三段**（`CompanionMatchVO` 新增 `mismatches`）

- `MatchingScore#reasons()` 收窄为「**得分大于 0** 的命中理由」——
  原来 0 分且非降级的维度（「跨城市」「超出服务半径」「未服务过该科室」）
  会被当成「推荐理由」渲染给家属，**淘汰理由被说成了推荐理由**
- 新增 `MatchingScore#mismatches()` 承载「该维度得 0 分的原因」，
  `CompanionMatchVO.mismatches` + 前端 `order-detail.vue` 分行渲染
- `notes`（降级说明，因数据缺失没算出来的维度）语义**不变** ——
  「没法算」与「没命中」这两件不同的事仍然是分开的

**指标字典口径精度**

- `operations.gap.available_companion_count` / `operations.gap.companions_without_slots`
  的「统计范围」措辞与实现对齐：universe 明确为**资质通过（APPROVED）且当前在线（AVAILABLE）**
  的陪诊员（`OperationsMapper` 的过滤本就是有意为之：休息 / 离线的人不接新单）
- **口径值未变**（`caliberVersion` 保持 1）：原措辞「全部陪诊员中」比实现**宽**，
  是文档写得比实现松，不是实现算错了
- 人读面 §2.7 表格由 `tools/gen_metric_dict_human_v36.py` 重新生成，两面逐条一致

**其它**

- 大厅 `total` 改为截断**前**的真实总数（`paginate` 增加 `trueTotal` 参数）
- `recommendCompanions` 的归属校验与条数归一化从 Controller 下沉到 Service（G4）
- `MatchingServiceImpl` 的 NPE 守卫移到解引用**之前**
- `OperationsMapper.todayCount` 改用独立子查询（不再被区间 `WHERE` 套住）
- 履约率 / 完成率(按时) / 投诉率 / 平均评分 / 平均接单时间收敛到 `MetricFormulas`
  **唯一一份实现**（ADR-0017 决策 2）

### Added · 评审补漏

- **`GET /api/admin/metrics`** —— 指标字典只读导出（仅 ADMIN）。
  兑现 `V3.6-data-loop-spec.md` §二 的合同级预写（此前 spec 有、实现无、tickets 无删减留痕）。
  导出的是**口径定义**而非统计值，故不进 `metrics/endpoints.yml`
- `tools/_metric_dict_reader.py` —— 指标字典机器面的**零依赖**读取器（CI 不承诺装 PyYAML）
- `tools/fix_line_endings.py` —— 本地辅助脚本：检查 / 统一工作区行尾为 CRLF
  （Windows 上 `core.autocrlf=true`，用编辑器新建的文件默认写成 LF）。
  **本地工具，不是 CI 门禁**
- `tools/check_metric_dict_parity.py` 升级为**字段级**矛盾检测（原来只比 key 集合）
- `.github/workflows/ci.yml` 新增 `metric-dict` job；`secrets` job 改为调 `tools/check_secrets.py`
  （**单一真源**，不在 workflow 里抄第二份规则）
- **ADR-0018**（V3.3 陪诊员工作台：口径必须自带区间、字段名必须自带口径）
- **ADR-0019**（V3.5 平台运营驾驶舱：不给合成分、异常必须复用而不是另建）
  —— 补齐 roadmap G9「每版收口同步六处文档」里的 ADR 项

### Docs · 文档收口

- `docs/api/08-admin.md` §18 补「请求参数」小节（异常中心实际接收 `DateRangeQuery`）；
  §17 `todayOrderCount` 补「不随统计区间浮动」；新增 §24（指标字典导出）
- `docs/api/03-order.md` §13 补 `mismatches` 字段与三段语义说明；
  修正 v1.2.0 变更行误置于文件首行（标题之前）的排版缺陷
- `docs/spec/metric-dictionary.md` v1.4 → v1.5
- **V3.1 / V3.3 / V3.4 / V3.5 / V3.6 五份 spec 的状态头勘误** ——
  此前仍写着「待评审 / 未开工」，而四版早已交付
- `docs/db/*` 按真实库**重新生成**（25 表，字段数 / 索引数逐表零差异）
- `docs/agents/FRONTEND_CONTRACT.md`：`/admin/*` 9 页 → **11 页**；
  运营端 6 个端点从 `@/api/statistics` 迁到 `@/api/admin`（AGENTS.md §3.10）

### 门禁

- mvn -B verify（基线 1230 条测试 + 本轮新增）
- pnpm lint:check / vitest / build
- `python tools/check_secrets.py` · `python tools/check_metric_dict_parity.py`

---

## [V3.6] · 2026-10-20 · 数据闭环

让平台**通过数据持续提高服务质量**，而不是「统计完了就放着」。
产品与工程契约见 [PRD](docs/prd/PRD-V3.6-数据闭环.md) /
[spec](docs/spec/V3.6-data-loop-spec.md) /
[tickets](docs/spec/V3.6-tickets.md) /
[ADR-0017](docs/adr/0017-metric-endpoint-machine-contract.md)。

### Added · 新增

**端点 ↔ 指标机器面**

- `backend/src/main/resources/metrics/endpoints.yml` —— 声明「哪个端点返回了哪些指标」
- `util/MetricEndpointRegistry` —— 加载器
- `MetricEndpointContractTest` —— **三条双向校验**：
  ① yml 里的端点必须真实存在（反射扫描所有 `@RestController`）
  ② yml 里的指标必须在指标字典里
  ③ 指标字典里每条指标的端点必须在 yml 里出现
- `tools/check_metric_dict_parity.py` —— 指标字典**人读面 ↔ 机器面**逐条一致性校验

**指标计算器注册表**

- `service/support/metrics/MetricCalculator` + `MetricCalculatorRegistry`
  —— **同一个指标 key 只能有一个实现**；未注册的指标在效果对比里返回 400

**两个新端点**

- `GET /api/admin/operations/gap` —— 供给时段缺口分析（「周内第几天 × 小时」分桶）
- `GET /api/admin/operations/effect` —— 干预效果对比（同一指标两期值 + 差值）

### 口径决策

- **桶的粒度固定为「周内第几天 × 小时」**，与区间长度无关 ——
  只有这样「这周和上周的同一时段」才可比（迭代计划 §47 的闭环数据基础）
- **供给数按「可服务时段」分桶**，不是按「当前 AVAILABLE 总人数」——
  后者每个桶都一样，指标没有信息量；
  没能解析时段的陪诊员不进任何桶，并由 `companionsWithoutSlots` **如实披露**
- **效果对比两侧走同一个计算器** —— 用两个公式对比，比出来的是公式差异
- **同一指标跨端共用一份实现**（决策 6.2）—— 物理上只有一份，就不可能漂移

### 门禁

- mvn -B verify（基线 1162 + 新增）
- pnpm lint:check / vitest / build
- playwright 全量

---

## [V3.5] · 2026-10-20 · 平台运营驾驶舱

让管理员**在 30 秒内发现平台异常，并且能直接去处理**。
产品与工程契约见 [PRD](docs/prd/PRD-V3.5-平台运营驾驶舱.md) /
[spec](docs/spec/V3.5-operations-cockpit-spec.md) /
[tickets](docs/spec/V3.5-tickets.md)。

### Added · 新增

**四个驾驶舱端点**

- `GET /api/admin/operations/overview` —— 平台概览八项指标
- `GET /api/admin/operations/exceptions` —— **异常中心**（四类异常，每类带 `linkUrl`）
- `GET /api/admin/operations/trend` —— 六条趋势（订单 / 陪诊员活跃 / 履约率 / 投诉 / 评价 / 用药任务）
  × 四个区间（今日 / 近 7 天 / 近 30 天 / 自定义）
- `GET /api/admin/operations/health` —— **平台健康度 = 六个客观指标，不给合成分**
- `config/OperationsProperties`（阈值配置化，启动期校验）+ `mapper/OperationsMapper`
  + `service/OperationsService(+Impl)` + 5 个 VO + `controller/admin/OperationsController`

**前端**

- `views/admin/operations.vue` —— 驾驶舱首页（概览 / 异常中心 / 趋势 / 健康度四块**独立三态**）
- 异常卡片的「去处理」**直接用后端下发的 `linkUrl`** 跳转，前端不拼路由
- 组件单测 + 20 例；E2E + 8 例（含「四类异常卡片逐个点开，落地页必须可达」）

### 口径决策

- **异常中心聚合 V3.1 风险中心，不另建一套风险判定**（决策 5.1）——
  `manualRequired` 与 `warning + urgent` 与 `/api/admin/fulfillment/summary` **同源**，
  由 `OperationsExceptionParityTest` 锁死
- **平台健康度是六个并列指标，不合成总分**（决策 5.2）——
  禁止「AI 平台健康指数 96」这类无法解释的数
- **履约率 ≠ 完成率（按时）**（偏差 D-3.5-1）：
  履约率看「最终有没有履约完」，完成率看「完成得及不及时」；
  两个名字一个数同样是口径分裂
- **每张异常卡片的 `linkUrl` 必须可达**（决策 5.4）——
  「看到了但处理不了」是本版最典型的假绿，E2E 逐个点开验证

### 门禁

- mvn -B verify（基线 1101 + 新增）
- pnpm lint:check / vitest 191/191（基线 171，+20）/ build
- playwright 全量（基线 229 + 新增 8）

---

## [V3.4] · 2026-10-20 · 智能调度

让平台**自动找到更合适的陪诊员**，并且每一条推荐都能说出「为什么是他」。
产品与工程契约见 [PRD](docs/prd/PRD-V3.4-智能调度.md) /
[spec](docs/spec/V3.4-matching-spec.md) /
[tickets](docs/spec/V3.4-tickets.md) /
[ADR-0016](docs/adr/0016-matching-structured-and-explainable.md)。

### Added · 新增

**结构化改造（V7 迁移）**

- `backend/sql/V7__matching_structured.sql`：`companion_profile` 增坐标 + 服务区域码；
  `companion_order` 增服务区域码；新表 `companion_available_slot`（可服务时段）
- backfill：自由文本 → 区域码（8 个区县 / 4 个市，**映射不上的留空**）
- `backend/sql/tools/gen_region_codes.py` + `region_code_mapping.json` —— 映射生成器与校验器
  （`--check` 机械核对「迁移里手写的 CASE」与「生成器产出」逐字一致）

**匹配三件套（纯函数，无 Spring 上下文）**

- `service/support/matching/`：`MatchingRule` / `MatchingScore` / `MatchingCandidate` / `MatchTarget`
  + 五条规则（区域 / 时间 / 距离 / 服务能力 / 评分）+ `LegacySlotParser`（自由文本时段回退）
- `config/MatchingProperties` —— 五个权重配置化，**启动期校验权重之和 = 1**（不等于就启动失败）
- `service/MatchingService(+Impl)` + `mapper/MatchingMapper` —— 过滤链（工作状态 → 资质 → 区域 → 时段 → 档期冲突）

**接口**

- `GET /api/order/{id}/recommend-companions` —— 家属端候选推荐（Top N + 可解释性）
- `GET /api/order/hall?sortBy=` —— 开放 `DISTANCE` / `TIME_MATCH`；`RECOMMEND` 换成五维加权

### Changed · 变更

- `OrderServiceImpl#hall`：从 SQL 三级键改为 **Java 侧五维打分 + 内存分页**
  （响应结构与 `total` 语义**零变更**，变的只有「哪几条排在前面」）
- 指标字典登记 6 条匹配指标（v1.0 → v1.2）
- `docs/api/03-order.md` —— 补排序语义与候选推荐端点
- `docs/adr/0016-*.md` —— 新 ADR：为什么必须先做结构化改造 + 为什么每条推荐都必须可解释
- 前端：大厅加排序选择器；家属端订单详情加候选展示（标注「推荐 ≠ 派单」）

### 口径决策

- **区域码两级**（`<CITY>_<DISTRICT>`）：码相等 = 1.0；同市不同区 = 0.5；跨市 = 0
- **「缺数据」与「不匹配」分开**：没填坐标 / 没登记时段 → 放行 + 降级标注，**不淘汰**
- **`INCOME` 排序仍不开放**：缺真实结算金额口径（决策 D8）
- **推荐 ≠ 派单**：端点不产生任何订单状态变更，接单权始终在陪诊员手里

---

## [V3.3] · 2026-10-20 · 陪诊员工作台

把陪诊员端散落的「接单大厅 / 订单列表 / 订单执行 / 收入 / 评价」收成**一个工作台**，
并把**收入页的前端自算搬回后端**。
产品与工程契约见 [PRD](docs/prd/PRD-V3.3-陪诊员工作台.md) /
[spec](docs/spec/V3.3-companion-workbench-spec.md) /
[tickets](docs/spec/V3.3-tickets.md) /
[指标字典](docs/spec/metric-dictionary.md#24-陪诊员工作台v33)。

### Added · 新增

**陪诊员自助统计（T2–T3）**

- `GET /api/statistics/companion/me` —— 区间经营概览（完成单数 / 服务时长 / 完成率 / 平均评分 / 区间收入）
- `GET /api/statistics/companion/me/trend` —— 趋势（维度 `ORDER` / `INCOME` / `RATING` × 粒度 `DAY` / `WEEK` / `MONTH`）
- `GET /api/statistics/companion/me/profile` —— 服务画像（**累计口径**：累计完成单数 / 服务老人数 / 准时率 / 累计完成率 / 累计服务时长 / 擅长服务标签）
- `GET /api/statistics/companion/me/income` —— 收入中心（订单金额 / 实际收入 / 待结算 / 已结算 / 代垫合计 / 服务费合计）
- `controller/statistics/CompanionStatisticsController` —— **独立 Controller 类**（类级 `@PreAuthorize("hasRole('COMPANION')")`）；
  不挂在 `StatisticsController`（类级 ADMIN）下面，避免「靠方法级注解覆盖类级注解」这种漏一个就泄露的写法
- `mapper/CompanionStatisticsMapper` + `service/CompanionStatisticsService(+Impl)` + 5 个 VO + `dto/CompanionTrendQuery`
- `constant/CompanionTrendDimension` —— 趋势维度枚举（与 `CompanionRankMetric` 同范式）
- **四个端点都不接收 `companionId` 入参**：陪诊员身份从登录态取，
  请求里带 `?companionId=别人的ID` 会被完全忽略（不是靠 if 挡住，是压根没有读它的地方）

**指标字典登记（T4）**

- 登记 **18 条** V3.3 指标（区间 11 条 + 累计 7 条）到 `metrics/metric-dictionary.yml`（机器面）
  与 `docs/spec/metric-dictionary.md`（人读面，v1.0 → v1.1）
- `MetricDictionaryTest` 扩展 3 条断言：覆盖 V3.3 的六个 VO / 四个端点都登记过 /
  同一指标的多个出口共用一条公式

**前端（T6–T9）**

- `views/companion/workbench.vue` —— **陪诊员工作台首页**（经营指标 / 趋势图 / 服务画像 / 收入摘要四块）
  - 四块用 `Promise.allSettled` 并行拉取，**单块失败只降级该块**，不拖垮整页
  - 趋势图的配色**运行时读 `--nl-*` 设计令牌**（canvas 不解析 CSS 变量，JS 里不留硬编码色值）
- `views/companion/income.vue` —— **去 `reduce()` 化**：KPI 改吃 `/me/income`，
  文案「累计收入」→「区间收入」，页面明示统计区间；账单明细列表保留
- `api/statistics.js` —— 4 个工作台 API 封装
- `router/routes.js` —— 新增 `companion/workbench`（`code: M-32`；`M-22` 已被「我的」占用）
- `__tests__/companion-workbench.test.js` —— **16 例**（静态扫描 6 例 + 组件渲染 10 例），
  含 3 条**扫描器自证用例**（防止静态扫描变成恒过的空转）

### Changed · 变更

- `docs/api/09-statistics-export.md` —— 新增 §8「陪诊员工作台统计（COMPANION）」，
  含请求 / 响应 / 口径表 / 错误码表；接口列表补 4 行
- `docs/api/README.md` —— 访问矩阵把 `/api/statistics/**` 拆成 ADMIN 段与 COMPANION 段两行
- `docs/spec/metric-dictionary.md` —— v1.1：新增 §2.4 陪诊员工作台（区间 11 条 + 累计 7 条）
- `docs/spec/V3.3-tickets.md` —— **新建**：开工复核结论 + 10 张工单

### Fixed · 修复

- **「累计完成单数」不再读 `companion_profile.order_count`**：
  该字段只在建档时置 0（`CompanionServiceImpl`），**运行期没有任何代码维护它**，
  只有种子脚本 `V3__seed_boundary.sql` 手工同步过 —— 读它会得到一个永远是 0 的数。
  改为从 `companion_order` 现算。
  （`companion_profile.score` 不一样：它在评价提交时于事务内刷新，是维护得住的，所以沿用。）
- **评分趋势在周 / 月粒度下按评价条数加权**：日均值不能直接平均成周均值
  （5 条 5 星 + 1 条 1 星 → 日均值的平均是 3.00，真实周均值是 4.33）

### 口径决策 · 开工复核的三处偏差

| # | 偏差 | 理由 |
|---|---|---|
| D-3.3-1 | 「本月」措辞改为「统计区间」 | 决策 3.5 要求沿用 M10 的区间约定（默认 30 天）；「本月」是固定日历月，与可传参的区间不是一回事 |
| D-3.3-2 | 概览（区间）与画像（累计）用**不同字段名** | 两边都有「完成率」，同名就是接口层面的口径分裂。字段名自带口径（`total` 前缀 = 累计） |
| D-3.3-3 | 收入页「累计收入」→「区间收入」 | 决策 3.4 要求两页口径一致、G8 要求前端零自算；旧页的「累计」是拉全量订单 `reduce()` 算的 |

### 验证 · 本版门禁结果

| 检查 | 结果 |
|---|---|
| `mvn -B verify` | ✅ **1032** 条全绿（基线 992 → 新增 40） |
| `pnpm run lint:check` | ✅ 0 error / 0 warning |
| `pnpm run test` | ✅ 16 个文件 / **155** 条全绿（基线 139 → 新增 16） |
| `pnpm run build` | ✅ 生产构建成功 |
| 越权矩阵 | ✅ ELDER / FAMILY / ADMIN 访问 4 端点一律 403；未登录 401；陪诊员本人 200 |
| 跨账号隔离 | ✅ `?companionId=别人` 返回的数据逐字不变 |
| 真库一致性 | ✅ 聚合 SQL 与逐条 Java 统计一致（完成单数 / 时长 / 收入 / 完成率 / 结算拆分） |
| 拒单不入分母 | ✅ 真库验证：种子里 301 拒过 6 单，分母不含它们 |

## [V3.2] · 2026-10-20 · 老人健康协同中心

把「订单 / 陪诊 / 用药 / 消息」四类散落的信息，合成**一位老人一个视图**。
产品与工程契约见 [PRD](docs/prd/PRD-V3.2-老人健康协同中心.md) /
[spec](docs/spec/V3.2-elder-health-spec.md) / [tickets](docs/spec/V3.2-tickets.md)。

### Added · 新增

**指标字典（跨版本地基，T0）**

- `docs/spec/metric-dictionary.md`（人读）+ `backend/src/main/resources/metrics/metric-dictionary.yml`（机器面）
- `util/MetricDictionary` 加载器 + `MetricDictionaryTest`：**字典 ↔ VO 双向校验** —— 字典里写的字段必须真的存在，VO 里的字段必须真的登记过
- `common/DateRange` + `dto/DateRangeQuery`：跨版本共享统计区间（默认 30 天 / 上限 366 天 / 闭区间），**M10 一并改用**
- 首批登记 **12 条**指标（就医 / 陪诊 / 用药 / 待处理）

**用药三桶口径统一（T1）**

- `constant/MedicationBucket`（唯一真源）+ `constant/MedicationBucketSql`（共享 CASE 表达式）
- **修 M10 的历史漂移**：`StatisticsMapper.selectDailyMedicationCounts` 原先只认 `was_missed=1`，
  而漏服扫描只写 `status='MISSED'` 从不写 `was_missed` —— 本机种子里 **179 条真实漏服既不 taken 也不 missed**，
  `taken+missed ≠ total`。现改为「内层算 bucket、外层派生三个计数」，判定全 SQL 只出现一次
- 同步修正 `StatisticsMapper` javadoc 与 `StatisticsController` `@Operation` 里**错误的**「与服药日历一致」宣称
- 详见 [ADR-0014](docs/adr/0014-medication-bucket-single-source.md)

**健康协同五个端点（T2–T5）**

- `GET /api/family/health/summary` —— 家庭健康协同首页摘要（每位老人一栏）
- `GET /api/family/elder/{elderId}/health/overview` —— 某位老人的健康概览（六项客观指标 + 待处理事项）
- `GET /api/family/elder/{elderId}/health/timeline` —— 健康时间线（订单 / 打卡 / 用药 / 提醒四类，游标翻页）
- `GET /api/elder/health/overview` · `GET /api/elder/health/timeline` —— 老人端，**不接受任何 `elderId` 入参**
- 新增 `ElderHealthReadMapper`（聚合只读查询，手写不落生成器产物）+ `ElderHealthService(Impl)` + 4 个 VO
- **零迁移、零新增错误码**（全部复用 2001 / 2006 / 9002 / 400）—— 见 [ADR-0015](docs/adr/0015-elder-health-aggregation-no-new-table.md)

**前端（T6–T8）**

- `api/elderHealth.js`（**不叫 `health.js`** —— 已被 `/health` 健康检查占用）+ `utils/elderHealth.js`（分类 → 视觉的唯一映射表）
- 三页：`views/family/health.vue`（家庭健康首页）· `views/family/elder-health.vue`（某老人健康中心）· `views/elder/health.vue`（老人端）
- 路由 M-29 / M-30 / M-31；入口落在**既有分组**内，底部 TabBar 不加项
- 老人端大字版：56px 主数字、概览只留 4 项、时间线只显示「图标 + 一句话 + 时间」

### Fixed · 修复

- `UploadAccessGuardFilter`（安全加固引入）把**种子给全体用户填的占位头像** `/uploads/avatar/default.png`
  当成证件挡掉 —— 老人端与「我的」页稳定产生一条 403 console error，把 **6 条既有 E2E 打成红的**。
  该路径根本不是上传产物（上传一律写进 `/uploads/{yyyyMM}/{uuid}.{ext}`），收窄守卫范围到落盘布局后
  **证件保护一点没弱化**，6 条 E2E 复绿

**code-review（Standards + Spec 双轴）后的修正**：

- 老人端「今日已服药 / 还有 N 次没吃」原先用的是**统计区间**口径（30 天的数字被说成「今天」）→
  新增 `MedicationTodayVO`（当天口径三桶），概览增 `todayMedication` 字段
- 指标字典的「双向校验」对**未登记的新 VO 失效**（`vos` 段是人工维护的清单）→ 增加第三层
  「可达性」校验：从已登记的 VO 沿字段类型走，凡被接口带出去的 VO 必须登记
- 时间线**订单类未受 200 条上限约束**（200 单能产出 1000 条事件）且响应无截断标记 →
  改按事件条数封顶，新增 `truncated` 标志，前端如实提示「记录较多，仅显示最近部分」
- 三页的内容型文字用 `--nl-text-3`（白底 2.62:1，低于 4.5:1）与 caption / micro 档
  （老人模式 15px / 12.5px，低于 18px 基线）→ 分别提到 `--nl-text-2` 与 `--nl-font-body`
- 上传落盘布局被写了两遍（落盘服务与守卫各一份）→ 新增 `constant/UploadPathLayout` 作单一真源
- 新增测试的方法名不符合 `methodNameShouldXxx` → 15 处订正
- **E2E 条数订正**：本版新增实为 **13 条**（此前写的 20 条把 `auth.setup` 的 7 条登录用例也算进去了）

### Changed · 变更

- `StatisticsQuery` 改为继承 `DateRangeQuery`（区间判定只写一份）；`DateRangeQuery` **不用链式 setter**
  —— 链式会让继承来的 setter 返回父类型，既有调用点签名会变
- `MedicationCalendarVO.of` 改为调用 `MedicationBucket.of(...)`（**行为不变**，它本来就是对的）

### 文档

- ADR-0014 用药三桶唯一真源 · ADR-0015 老人健康聚合零迁移
- `docs/prd/PRD-V3.2-老人健康协同中心.md`（独立版本 PRD，遵守 ADR-0006 版本锁，不动 `PRD.md`）
- `docs/spec/V3.2-elder-health-spec.md` · `docs/spec/V3.2-tickets.md` · `docs/spec/metric-dictionary.md`
- API 契约：新增 `docs/api/12-elder-health.md`，更新 `README.md` 目录与 2xxx 段说明 · `05-medication.md` 口径说明
- `docs/spec/V3.x-roadmap-spec.md` 回写 V3.2 落地后的偏差

### 测试

- 后端新增 **86 条**用例（902 → 988，全量 **988 / 988** 全绿）
- 前端新增 **17 条**单元测试（122 → 139，全量 **139 / 139** 全绿）
- Playwright：新增 **13 条**（`e2e/specs/16-elder-health.spec.js`），全量 **210 / 210** 全绿，夹具回滚校验通过
- 反向验证：删掉 `MedicationBucket.of` 的 MISSED 分支 → 真库 parity 测试报 `expected: <576> but was: <342>` 后复绿

### Compliance · 合规

- 健康中心全部文案为**事实陈述**，不出现任何结论式判断；禁词表由前端单测与全仓扫描共用
- 老人姓名脱敏；老人端不返回费用 / 催单 / 履约风险 / 家属姓名
- **订单聊天内容不进健康时间线**（时间线只读 `internal_message`，不读 `chat_message`）

---

## [V3.1] · 2026-10-17 · 履约保障中心

把「下了单一直没人接」这段空白期变成**有反馈、有节奏、有人兜底**的时间。
产品与工程契约见 [PRD](docs/prd/PRD-V3.1-履约保障中心.md) /
[spec](docs/spec/V3.1-fulfillment-spec.md) / [tickets](docs/spec/V3.1-tickets.md)。

### Added · 新增

**陪诊员接单状态自助控制（T0）**

- `WorkStatus` 增加 `OFFLINE`，与 `REST` 区分「主动暂停」与「被动离线」
- `PUT /api/user/companion/work-status`：只写 `work_status` 一列，**不触碰在手订单**
- 陪诊员大厅新增接单状态开关（移动 + 桌面两个形态）

**履约风险模型与扫描（T1 / T2）**

- `companion_order` 增三列：`fulfillment_risk` / `urge_count` / `last_urge_at`（`V6__order_fulfillment.sql`，`information_schema` 守卫幂等）
- 新表 `order_fulfillment_event`：履约事件流水，只增不改
- 索引 `idx_risk_status_time (fulfillment_risk, status, create_time)`
- `FulfillmentRisk` / `FulfillmentEventType` / `TriggerSource` 枚举
- `FulfillmentRiskEvaluator`：**唯一测试接缝**，纯函数、无 Spring、无时钟依赖
- `FulfillmentProperties`：阈值配置化（`nianglin.fulfillment.*`），启动期校验严格递增
- `FulfillmentScheduler`：5 分钟一次，Redis 锁 TTL 4min，异常自接住

**家属催单（T3）**

- `POST /api/order/{id}/urge`：冷却 10 分钟、累计上限 3 次（均配置化）
- 资格判定与计数自增**合并为同一条条件更新**，不做「先查后写」

**履约读口径（T4 / T5）**

- `OrderVO` 五个只读字段：`fulfillmentRisk` / `fulfillmentRiskLabel` / `waitMinutes` / `urgeCount` / `canUrge`
- `GET /api/order/{id}/fulfillment`：风险等级 + 事件流水（升序）
- `TimeUtil.elapsedMinutes`：等待时长的**唯一钳制规则**，扫描 / 出参 / 详情三方共用
- 家属端风险状态条 + 订单列表轻量标记
- `frontend/src/utils/fulfillment.js`：等级 → 视觉的**唯一映射表**

**管理员风险中心与改派（T6 / T7）**

- `GET /api/admin/fulfillment/summary`：四档计数，恒定全返，为 0 时返回 0
- `GET /api/admin/fulfillment/risk-list`：固定「等级降序 → 等待时长降序 → id 降序」，姓名与订单号脱敏
- `POST /api/admin/order/{id}/reassign`：仅处理未接单订单，**不改变 `status`**
- 管理端新页 `履约风险`（W-10）：四档计数卡 + 等级筛选 + 列表 + 详情 / 改派弹窗
- `OperType.REASSIGN_ORDER` 操作审计类型

**大厅排序（T8）**

- `GET /api/order/hall` 新增可选参数 `sortBy`，白名单只放行 `RECOMMEND`，非法值 `400` 不静默降级
- 推荐序为三级稳定排序：`visit_time ASC` → 区域匹配优先 → `id ASC`

### Changed · 变更

- `MessageTemplateUtil`：新增 `ORDER_REASSIGNED` 模板（三类接收方靠 `audience` 占位符区分措辞）
- `backend/sql/tools/gen_entity.py`：新增 `parse_alters()`，修复增量列被静默丢弃的问题（顺手修复，超出本版范围但已验证）
- `OrderVO.ofList` / `ofHall` / `ofDetail` 三套口径共用 `base()` 装配，非 `PENDING` 时履约字段统一收敛

### Fixed · 修复

- `AdminArbitrateTest` 中一处既有损坏字符

### 文档

- ADR-0012 履约风险与订单状态分离 · ADR-0013 大厅单一推荐序
- `docs/prd/PRD-V3.1-履约保障中心.md`（独立版本 PRD，遵守 ADR-0006 版本锁，不动 `PRD.md`）
- API 契约：`02-elder-family.md` §13 · `03-order.md` §11/§12/§3 · `08-admin.md` §14–§16 · `07-message.md` 类型表补全 · `README.md` 错误码 `3008`/`3009`/`3010`
- 数据字典：`companion_order` 三列 + `order_fulfillment_event` 表

### 测试

- 后端新增 **210 条**用例（680 → 890，全量 890 / 890 全绿）
- 前端新增 **22 条**单元测试（67 → 89，全量 89 / 89 全绿）
- Playwright：基线 176 条零修改通过 + 新增 16 条（2e/specs/15-fulfillment.spec.js），合计 192 条全绿
- code-review（Standards + Spec 双轴）：契约偏差已修（离开 PENDING 的库层风险回落、SQL 侧催单自增、工作状态越权矩阵）
- 反向验证：改坏阈值 → 2 条测试变红；删除状态机转移边 → 3 条测试变红，还原后复绿

### Compliance · 合规

- 催单备注与改派理由过 `ComplianceCheckUtil` 词表（与服务小结 `3007` 同一份，命中返回 `6003`）
- 新增文案无「建议服用 / 剂量 / 诊断」类表述
- 风险列表姓名与订单号脱敏；详情的全名豁免仅对已过归属校验的详情生效
