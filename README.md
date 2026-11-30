# 银龄伴诊 — 老年人就医陪诊与用药协同管理平台

> 让不会用手机的老人，也能有人陪着把病看好。

软件工程课程设计项目 · 4 人团队 · 17 周 6 迭代

---

## 项目定位

**一句话定位**：让不会用手机的老人，也能有人陪着把病看好。

**产品形态**：面向老年人就医场景的**多角色协同服务平台**，不是「陪诊员预约黄页」。
平台把 **老人（ELDER）/ 家属（FAMILY）/ 陪诊员（COMPANION）/ 平台管理员（ADMIN）** 四类角色，
围绕「一次完整的就医过程」用一套轻量状态机 + 数据契约接起来：

```
有人陪   → 陪诊服务：下单 → 接单 → 打卡 → 完成 → 评价
有人知   → 家属协同：实时进度 + 位置共享 + 站内信 / 订单聊天 + 智能助手
有人管   → 履约治理：风险分级 + 催单 + 改派 + 审核 / 仲裁 / 结算核对 / 操作日志
持续优化 → 用药协同 + 健康档案 + 数据看板 + 智能调度 + 运营驾驶舱
```

**四类角色各一句话价值**

| 角色 | 一句话价值 | 在平台里能做什么 |
|---|---|---|
| 老人 | 不用学新东西也能把病看好 | **只读**：我的健康 / 用药计划 / 消息 / 就诊进度；写操作全部由家属代做（服务端 403 强校验，不是藏按钮） |
| 家属 | 出差也能看到父母今天挂了什么号、医生说了什么、药有没有吃 | 绑老人 / 下单 / 看进度与位置 / 代管用药 / 家庭健康协同 / 评价投诉 / 订单聊天 / 智能助手 |
| 陪诊员 | 接单稳定、凭证齐全、评价公正、纠纷可申诉 | 资质入驻 / 接单大厅 / 打卡与位置上报 / 结算收入 / 被评价 / 申诉 |
| 平台 | 数据可看、纠纷可调、过程可追溯 | 资质审核 / 用户管理 / 订单仲裁与改派 / 投诉与反馈处理 / 履约风险 / 运营驾驶舱 / 数据导出 / 参数配置 / 操作日志 |

**刻意不做的事（产品边界，不是没做完）**

- **不做诊断、不开药方**：药品字典只给通用信息（名称 / 规格 / 通用说明）+ 免责声明；助手命中医疗建议一律拒答。
- **不做在线支付**：线上记账 + 线下结算。费用由后端按**服务类型 + 预约时段**判定并以报价接口实时给出（见 [ADR-0025](docs/adr/0025-service-sku-packaging.md)），页面不写死金额。
- **不做自由加好友式 IM**：只有**按订单**的家属↔陪诊员聊天（[ADR-0011](docs/adr/0011-order-chat.md)），老人只读、管理员仲裁只读。
- **不做路线导航**：家属订单详情与陪诊员打卡页渲染地图，但**只显示直线距离**，无路线规划 / 无 ETA / 无语音导航（[ADR-0022](docs/adr/0022-map-live-tracking.md)）。
- **不做大字号皮肤**：老人模式是一整套字号 / 触控 / 对比度 / 菜单 / 文案的横切体系（M11），不是换一套 CSS 变量。

**技术形态（三进程，同域对外只暴露 `/api`）**

| 进程 | 技术 | 端口 | 说明 |
|---|---|---|---|
| 前端 SPA | Vue 3.5 + Vite 6 + Element Plus + Pinia | 5141（dev） | 单应用内按角色分流 + 老人模式一键切换；产品主页 `frontend/public/landing/` 同域静态挂载 |
| 后端 API | Spring Boot 3.3.5（JDK 21）+ MyBatis-Plus + Security/JWT + Redis + Flyway | 8080 | 15 份模块接口契约（`docs/api/01`–`15`）+ 全局约定；统一 `/api` 前缀、统一响应与错误码段 |
| AI 助手服务 | Python 3.12 + FastAPI + LangChain | 8081（仅 `127.0.0.1`） | 决策链**写死在代码里**（护栏 → 意图 → 检索 → 装配 → 叙述 → 护栏），不配 LLM 也能跑（基础模式） |

> 规模数字一律现取，不手抄：`python tools/repo_metrics.py`（当前基线 HEAD：后端 **149** 个端点 / **26** 个 Controller / **30** 张表，
> 前端 **57** 条路由，JUnit **surefire 实跑 1837**、Playwright **`--list` 实跑 299**）。

---

## 已实现的功能点

> 模块编号（M0–M14）对应 [`docs/plan/plan.md`](docs/plan/plan.md) 的模块拆分；
> 接口契约见 [`docs/api/`](docs/api/README.md)，前端页面编号（M-xx / W-xx）见 [`docs/design/design.md`](docs/design/design.md)。

### 一、账号、档案与权限

- **多角色认证与鉴权（M2）**：图形验证码登录、JWT access + refresh 双令牌、登录日志与失败计数、密码 BCrypt 存储；
  路由守卫（前端）+ 注解与拦截器（后端）双重鉴权；`ELDER / FAMILY / COMPANION / ADMIN` 四角色权限矩阵有
  真实 HTTP + 真实令牌的矩阵测试（各模块 `*AccessMatrixTest`）。
- **老人账号服务端只读（M2）**：老人 token 调任何写接口直接 403，豁免走显式 `@AllowElderWrite` 白名单——**不是**只在前端隐藏按钮。
- **注册 / 找回密码 / 注销（M2 · V4）**：注册绑定角色与手机号；找回密码走验证码（[ADR-0021](docs/adr/0021-forgot-password-code-direct-return.md) 去短信化）；账号注销 + 个人数据导出。
- **老人档案与家属绑定（M3）**：档案增删改查、身份证 AES 加密存储 + 脱敏展示、家属绑定 / 解绑；
  可见面由 `requireAccessible` 守卫（本人 / 绑定家属 / 管理员），越界返回 `2006` / `3004`。
- **陪诊员资质入驻（M3）**：证件上传（受控读取端点 `GET /api/file/cert`，服务端转发字节流不回 302）、资质待审 / 通过 / 驳回。

### 二、陪诊主流程（下单 → 履约 → 评价）

- **下单三步（M4）**：选就诊人 → 选医院与时间 → 确认订单；费用由后端按就诊时间判定，**线上记账 + 线下结算**。
- **订单状态机（M4）**：`待接单 → 已接单 → 服务中 → 已完成 → 已评价`，**禁止跳级、禁止回退**，
  唯一入口 `OrderStatus.canTransitTo(...)`（[ADR-0010](docs/adr/0010-order-state-transition-single-entry.md)），状态流转由 `OrderStatusTest` 全矩阵锁住。
- **接单大厅与智能调度（M4 / V3.4）**：大厅推荐排序 + 报名 / 接单；匹配规则引擎按
  **区域 30% / 时间 25% / 距离 20% / 服务能力 15% / 评分 10%** 加权，**权重之和不为 1 即启动失败**；档期冲突按 180 分钟时间窗判定。
- **陪诊执行与打卡（M5）**：6 个节点（出发 / 到院 / 就诊中 / 取药 / 离院 / 完成）顺序不可逆、同节点幂等（重复打卡 `4002`）、
  坐标偏离订单地址超过 2000 米判无效（`4001`）——打卡照片 + 坐标构成可追溯凭证。
- **实时位置共享（M5 · [ADR-0022](docs/adr/0022-map-live-tracking.md)）**：陪诊员位置上报 → 抽稀落库（位移 ≥ 50 米或 ≥ 120 秒）→ Redis 最新点（TTL 300 秒）；
  家属端订单详情与陪诊员打卡页渲染百度地图，**只画直线距离**；位置事件**只推** FAMILY + COMPANION，陪诊员可随时暂停共享。
- **评价与公信力（M7 · E4）**：一单一评（`uk_order_review`）、评分聚合；管理端**评价巡查 + 申诉裁定**两个入口，违规评价置为无效并回写聚合。
- **投诉与仲裁（M7 / M9）**：投诉提交（证据附件）→ 管理员处理 → **终态才发站内信**；订单纠纷仲裁、改派（改派只改归属、不改订单状态）。

### 三、用药协同与健康档案

- **用药管理（M6）**：药品字典（仅通用信息 + 免责声明）、用药计划、按日生成服药任务；老人端只读、家属端代操作。
- **漏服提醒闭环（M6 · V5 · E1a）**：多级升级提醒（站内信 + 站外短信），短信频次与日额度可配；
  删除 / 停用任务会**归还**当日额度（未发送回执置 `VOIDED`），抄送失败**不重发**主提醒。
- **陪诊 → 用药贯通（V4 · P1-2）**：就诊小结可一键转成用药计划草稿，家属确认后才落库（不自动建计划）。
- **健康协同中心（V3.2）**：家庭健康首页摘要、单老人健康概览、健康时间线与**体征记录**结构化；
  用药三桶只认一个真源（[ADR-0014](docs/adr/0014-medication-bucket-single-source.md)），聚合不新增表（[ADR-0015](docs/adr/0015-elder-health-aggregation-no-new-table.md)）。
- **检查准备提醒（V5 · B）**：检查准备须知静态字典（`EXAM_PREP`）+ 就诊前一天站内信提醒；**陪诊员健康证到期校验与提醒**（V5 · C1）。

### 四、沟通与治理

- **站内信（M8）**：分类通知、已读未读、按业务对象跳转；消息模板随业务事件自动生成（改派 / 提醒 / 裁定 / 反馈处理）。
- **订单聊天（M13 · [ADR-0011](docs/adr/0011-order-chat.md)）**：仅限**按陪诊订单**的家属↔陪诊员双向聊天，WebSocket 实时推送；
  ELDER 只读、ADMIN 仲裁只读；**不做**自由加好友式 IM；聊天同样过合规词表与脱敏。
- **管理后台（M9）**：资质审核 / 用户管理（封禁）/ 订单管理 / 纠纷仲裁 / 投诉处理 / 操作日志——**全部写操作留痕**。
- **产品反馈通道（V6）**：与订单**完全解耦**的第三条通道（`PENDING → PROCESSING → RESOLVED / REJECTED` 四态不可回退），
  入参只过敏感词（建议不该被医疗词表误杀）、管理端处理说明过双词表、**只有终态下发站内信**。

### 五、数据、调度与运营

- **数据看板与导出（M10）**：订单 / 履约 / 服务 / 陪诊员 / 健康协同五组指标 + ECharts 可视化；
  指标字典**人读面↔机器面一致性**是 CI 硬门禁（[ADR-0017](docs/adr/0017-metric-endpoint-machine-contract.md)）；EasyExcel 导出带行数硬顶（默认 10000，可配）。
- **履约保障中心（V3.1）**：风险分级 **预警 10 / 紧急 30 / 人工介入 120 分钟**（纯函数评估 + 阈值必须严格递增，否则启动失败）；
  家属催单（冷却 10 分钟、上限 3 次）与管理员改派；风险是**独立维度**，不污染订单状态（[ADR-0012](docs/adr/0012-fulfillment-risk-not-order-status.md)）。
- **运营驾驶舱（V3.5）**：历史缺口的真实口径聚合，**不编造合成评分**（[ADR-0019](docs/adr/0019-operations-cockpit-no-synthetic-score.md)）；结算核对与运营参数配置在线生效（`sys_dict.dict_type='OPS_PARAM'` 优先于配置文件）。
- **定时任务（M6 / V3.1 / V5）**：接单后 60 分钟未开始服务自动取消、履约风险扫描（5 分钟一轮、Redis 分布式锁）、健康证到期提醒、就诊前一天提醒。

### 六、智能化与工程底座

- **家属智能助手（M14 · V3.7）**：自然语言问平台规则 + 解释「为什么推荐这位陪诊员」+ 生成**下单草稿**（永不自动建单）。
  独立 `ai-service` 进程、决策链固定、输入 / 输出双向护栏、38 条 FAQ 每条带 `source` + `anchor` 锚点、不配 LLM 自动降级为基础模式。
- **工程底座（M0 / M1 / M12）**：Flyway 迁移（30 张表，`backend/sql/` 唯一真源）、统一响应与 13 段错误码、Knife4j 接口文档、
  Redis 缓存与分布式锁、对象存储可切换（[ADR-0024](docs/adr/0024-oss-file-storage.md)：默认阿里云 OSS，可切本地磁盘、对外 URL 形状不变）、
  JUnit（surefire 实跑 1837）+ Vitest + Playwright（`--list` 实跑 299）+ pytest 三层测试，静态门禁 8 项接 CI。

---

## 特色功能

1. **老人账号服务端只读（不是前端藏按钮）** —— ELDER 调任何写接口服务端 403，代操作全部由家属完成，
   豁免必须显式标注 `@AllowElderWrite`。
2. **适老化是一套横切体系（M11）** —— 老人模式（`<html class="elderly-mode">`）统一放大字号 / 触控区 ≥ 48px / 提高对比度（WCAG AA）/ 隐藏非核心菜单；
   核心流程点击次数 ≤ 3 次，视觉令牌单一来源（`variables.scss` + `--nl-*`）。
3. **合规是可执行的代码，不是文档里的口号** —— 医疗建议禁用词表 Java 与 Python **读同一份**、读不到即启动失败；
   输入护栏 + 输出护栏双向拦截（含「离得近」这类会被用来做决定的措辞）；FAQ 锚点过期即 CI 红。
4. **推荐可解释（[ADR-0016](docs/adr/0016-matching-structured-and-explainable.md)）** —— 每一单推荐都给出 `reasons / mismatches / notes` 三段事实，
   助手只**转述**这些事实，不自己编理由（无候选时固定澄清话术，不硬编答案）。
5. **不假在线、不假智能的诚实 UI** —— 位置超时如实标注「位置已 x 分钟未更新」；运营驾驶舱不做合成评分；
   助手不可用时降级为基础模式（回答给 FAQ 标准答案原文并标记 `degraded=true`），而不是装作一切正常。
6. **配置错了就起不来（fail-fast）** —— 匹配权重之和、履约阈值递增、位置追踪参数、助手参数、密钥类环境变量
   全部**启动期校验**；因为这类错误不会报错，只会让系统「安静地不对」。
7. **隐私最小化有台账** —— 手机号 / 身份证 / 姓名按场景脱敏（[AGENTS.md §0.1](AGENTS.md) 逐条录音豁免位置与守卫点）；
   坐标不进日志、位置事件不含姓名 / 手机号 / 身份证；`localStorage` 不写密码与证件号。
8. **状态机与风险是两个维度** —— 订单状态只有一条正向链路，履约风险单独评估、单独回溯；
   取消订单**保留**下游数据（[ADR-0023](docs/adr/0023-cancel-keeps-downstream-data.md)），日志与账务可追溯。
9. **跨进程可回归的工程门禁** —— 错误码双向一致、页面编号双向一致、角色集合三处一致、状态色表↔组件映射一致、
   文档引用路径存在、坏字符扫描、FAQ 锚点、密钥体检共 8 项静态门禁，本地与 CI **共用同一份脚本**；
   另有真实 HTTP + 真实令牌的多角色矩阵测试与跨进程 E2E 脚本（`tools/e2e/`）。
10. **AI 助手是受限的第二技术栈** —— 独立进程、只监听 `127.0.0.1`、依赖清单人工批准并冻结、决策链不走自主 Agent；
    它只回答平台规则与推荐解释，**不做诊断、不给医疗建议、不自动改数据**。

---

## 目录结构

```
Senior Companion Health Assessment/
├── README.md                        # 项目基线（本文件 · 对外入口）
├── AGENTS.md                        # AI 编码工具协作规范（机读版项目宪法）
├── GLOSSARY.md                      # 领域词汇表（唯一真源）
├── CHANGELOG.md                     # 版本变更记录
├── docs/
│   ├── api/                         # 接口契约（全局约定 + 15 个模块，编号 01–15）
│   ├── prd/                         # 产品需求（PRD 逐版 + 功能拓展规划）
│   ├── spec/                        # 工程规格 + 工单 + 指标字典
│   ├── adr/                         # 架构决策记录（0020 止）
│   ├── db/                          # ER 图 / 数据字典 / 索引 / 种子说明（脚本生成）
│   ├── design/                      # 前端设计规范（视觉与交互唯一真源）
│   ├── plan/                        # 课程原始计划书 + 模块拆分计划 + 迭代计划 + 存档
│   ├── agents/                      # AI 协作契约（前后端契约 / 领域文档规则）
│   ├── review/                      # 评审记录
│   ├── security/                    # 安全评估报告
│   └── reports/                     # 测试报告 / 验收报告 / 压测记录
├── backend/                         # Spring Boot 3.x 后端工程
│   ├── pom.xml
│   └── src/main/java/org/company/nianglin/
│       ├── NianglinApplication.java
│       ├── common/             # 统一响应、分页、基础实体
│       ├── exception/          # 业务异常 + 全局异常处理
│       ├── config/             # Knife4j / MyBatis-Plus / CORS / Security
│       ├── constant/           # 角色、订单状态等常量与枚举
│       ├── controller/         # 接口层（按模块分子包）
│       ├── service/            # 业务层
│       ├── mapper/             # 持久层
│       ├── entity/             # 数据库实体
│       ├── dto/ vo/            # 入参 / 出参对象
│       ├── security/           # JWT 签发解析、认证过滤器、鉴权注解与拦截器（M2 已交付）
│       ├── task/               # 定时任务（M6）
│       ├── websocket/          # 实时推送（M5 / M8）
│       └── util/               # 工具类
├── frontend/                        # Vue 3 + Vite 前端工程
│   ├── package.json
│   ├── vite.config.js
│   └── src/
│       ├── main.js  App.vue
│       ├── api/                # 按模块拆分的接口封装
│       ├── router/             # 路由 + 多角色守卫（AUTH_ENABLED 已置 true）
│       ├── store/              # Pinia：用户登录态、适老化模式
│       ├── utils/              # Axios 封装、token 工具
│       ├── styles/             # 全局样式 + 适老化变量
│       ├── layouts/            # 布局组件
│       └── views/              # 页面（login / elder / family / companion / admin）
├── ai-service/                     # V3.7 AI 助手服务（独立 Python 进程，8081）
│   ├── app/                    # FastAPI 应用（护栏 / 意图 / 检索 / 叙述）
│   ├── knowledge/faq.json      # FAQ 知识库（每条带文档锚点）
│   ├── tests/                  # pytest 单测
│   └── requirements.txt        # 依赖清单（经人工逐项批准并冻结）
```

---

## 技术栈

| 层次 | 技术 |
|---|---|
| 前端框架 | Vue 3 + Vite |
| UI 组件 | Element Plus（骨架阶段全量引入，M11 可改按需引入）+ 适老化主题 |
| 前端路由 / 状态 | Vue Router 4（多角色守卫）+ Pinia |
| HTTP | Axios（统一拦截、Token 携带与刷新） |
| 可视化 | ECharts + 百度地图 JSAPI（仅 FAMILY 订单详情 / COMPANION 打卡页，ADR-0022） |
| 后端框架 | Spring Boot 3.3.x（JDK 21） |
| 持久层 | MyBatis-Plus 3.5+（分页插件、乐观锁、逻辑删除） |
| 数据库 | MySQL 8.0（utf8mb4） |
| 缓存 | Redis（验证码 / 字典缓存 / 限流 / 分布式锁） |
| 安全 | Spring Security + JWT |
| 接口文档 | Knife4j（OpenAPI 3）→ `http://localhost:8080/doc.html` |
| 报表导出 | EasyExcel |
| 对象存储 | 阿里云 OSS（附件默认后端，`aliyun-sdk-oss`；ADR-0024，可切回本地磁盘 `FILE_STORAGE_PROVIDER=local`） |
| 构建 | Maven / Vite |
| 端到端测试 | Playwright（`@playwright/test`，套件在 `frontend/e2e/`，见 `docs/agents/FRONTEND_CONTRACT.md` §13） |
| AI 助手服务 | Python 3.12 + FastAPI + LangChain（独立进程，8081） |

---

## 快速开始

### 前置条件

| 组件 | 版本要求 | 本机状态 |
|---|---|---|
| JDK | 21（Spring Boot 3.x 要求 17+） | 21.0.7 ✅ |
| Maven | 3.6+ | 3.9.15 ✅ |
| Node.js | 22.12+ | 22.22.2 ✅ |
| MySQL | 8.0 | 8.0.42 ✅（服务 MySQL80） |
| Redis | 5+ | 8.8.0 ✅（服务 Redis） |

> 首次使用请先确认 `C:\Users\wang\.m2\settings.xml` 已配置阿里云镜像，否则依赖下载极慢。
> Node 下限以 `frontend/package.json` 的 `engines.node` 为准（当前 22.12+，是 `@vitejs/plugin-vue@6` 与
> `vitest@5.1` 的共同下限）：低于它 pnpm 直接拒绝安装；Node 18 上 `jsdom` / `undici` 依赖的
> `markAsUncloneable` 还不存在，vitest 会在启动期崩掉。

### 数据库准备

```bash
# 建库（utf8mb4 是硬约束，见 AGENTS.md §2.5）
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS nianglin DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;"
```

表结构与种子数据由 Flyway 自动执行（`backend/sql/` 是唯一真源，启动时迁移到
`classpath:db/migration`），无需手动导入 SQL。

### 配置数据库口令（必做，否则启动即 `Access denied`）

`application-dev.yml` 里写的是 `password: ${MYSQL_PASSWORD:CHANGE_ME}` —— `CHANGE_ME`
只是占位串，**不是合法口令**。三选一：

**方式 1 · 环境变量（PowerShell，仅当前窗口有效）**

```powershell
$env:MYSQL_USERNAME = 'root'
$env:MYSQL_PASSWORD = '你的口令'
```

**方式 2 · 本地私有配置文件（跨窗口有效，推荐日常开发）**

```powershell
cd backend/src/main/resources
Copy-Item application-local.yml.example application-local.yml
# 然后编辑 application-local.yml 填入真实口令
```

`application-local.yml` 已被 `.gitignore` 排除（规则 `**/application-local.yml`），
不会误提交；`.example` 是模板，可以放心入库。

**方式 3 · IDEA**

Run/Debug Configurations → Environment variables：
`MYSQL_USERNAME=root;MYSQL_PASSWORD=你的口令`

> ⚠️ 真实口令只放环境变量或 `application-local.yml`。
> **不要**写进 `application-dev.yml` / `application-prod.yml` / README —— 那些是仓库内文件，会被提交。

### 后端

```bash
cd backend
mvn clean compile                                   # 编译
# ⚠️ 必须先激活 profile：密钥类配置在共享配置里无默认值，不激活会「缺失即启动失败」
#   PowerShell：  $env:SPRING_PROFILES_ACTIVE = 'dev'
#   IDEA：        Run 配置 → Environment variables → SPRING_PROFILES_ACTIVE=dev
mvn -Dspring-boot.run.profiles=dev spring-boot:run  # 启动，默认 8080
```

- 健康检查：`GET http://localhost:8080/api/health`
- 接口文档：`http://localhost:8080/doc.html`
- 生产部署：必须显式 `SPRING_PROFILES_ACTIVE=prod` 并注入 `JWT_SECRET` / `ID_CARD_AES_KEY` / `DEFAULT_RESET_PASSWORD` / `REDIS_PASSWORD`，缺失即启动失败（见 `docs/security/`）
- **运营参数优先（排查必读）**：`sys_dict` 中 `dict_type='OPS_PARAM'` 且 `status=1` 的值
  **优先于** `application.yml`、启动参数与环境变量。字典里一旦有值且启用，同名环境变量
  （如 `NIANGLIN_SMS_FREQUENCY_MISSEDDOSEDAILYCAP`、`NIANGLIN_EXPORT_MAXROWS`）**不再生效**；
  只有把该字典行 `status=0` 停用后环境变量才兜底。配错时先查
  `SELECT dict_code, dict_value, status FROM sys_dict WHERE dict_type='OPS_PARAM';`，
  不要先怀疑配置文件。详见 `docs/api/08-admin.md` §28.4。
- **短信额度行为**：删除 / 停用用药任务会**归还**当日漏服短信额度（对应未发送回执置
  `VOIDED`），这是刻意行为不是漏发；存量孤儿回执用
  `backend/sql/tools/cleanup_orphan_sms_logs.sql` 清理。

### 前端

```bash
cd frontend
pnpm install                      # 包管理器：pnpm（lockfile 为 pnpm-lock.yaml）
pnpm dev                          # 启动，默认 5141，/api 自动代理到 8080
pnpm build                        # 生产构建，产物在 dist/
pnpm lint                         # ESLint 检查并自动修复
pnpm format                       # Prettier 格式化
pnpm exec playwright test         # E2E（前置：MySQL/Redis + 后端 8080 + tools/e2e/ 夹具，见契约 §13.1）
```

> 若环境只有 npm，可临时用 `npm install` / `npm run dev`，但 lockfile 以 `pnpm-lock.yaml` 为准。

> 启动前端前请先启动后端，否则首页的「前后端链路连通性」会提示未连通（不影响页面浏览）。

### AI 助手服务（V3.7 · 可选启动）

```bash
cd ai-service
pip install -r requirements.txt
python -m app.selfcheck      # 演示前自检：合规词表 / FAQ / LLM 配置一键体检（--llm 实测连通）
python -m uvicorn app.main:app --host 127.0.0.1 --port 8081
```

- **不配置 LLM 也能跑**：不设 `LLM_BASE_URL` / `LLM_MODEL` 时助手进入**基础模式**，回答直接给 FAQ 条目的**标准答案原文**（`degraded=true`），功能完整可用。
- 该服务**只监听 `127.0.0.1`**，不直接对浏览器开放；浏览器只与 `/api` 说话。
- 后端通过 `AI_SERVICE_URL` 找它（默认 `http://127.0.0.1:8081`）。**不启动它时后端会兜底**，本地 FAQ 也读不到才返回 `10002`。

### 本机演示数据与跑测顺序（汇报前必读）

仓库带一个**演示造数脚本** `presentation/scripts/seed-hall-demo.py`（`presentation/` 目录已被
`.gitignore` 排除，仅存在于本机）：它把 6 条 PENDING 订单的 `visit_time` 移到未来，让陪诊大厅、
履约风险条有内容可演示。**它只动 `visit_time` 一列**，可原样回滚：

```powershell
cd presentation
$env:MYSQL_PASSWORD = '<本机 root 口令>'
python scripts/seed-hall-demo.py            # 应用演示态
python scripts/seed-hall-demo.py --rollback # 回滚到种子基线
```

⚠️ **跑 `mvn -B verify` 前必须先 `--rollback`**：两条真实库测试
（`OrderAccessMatrixTest.timeShouldUseDocumentedFormat`、
`OperationsGapRealDbTest.seedDataShouldActuallyContainPendingOrders`）断言的是**种子基线**的
`visit_time`，演示态会把它们移出断言窗口 → BUILD FAILURE（2 红）。这不是测试不稳，恰恰是测试
在锁真数据。

**演示前 10 分钟自检顺序**：

1. `python tools/e2e/l0_identity_gate.py` → 必须 **10/10**（确认 5 个进程在线且 8080/8081/5141 上是本项目进程）。
2. 重新应用 `seed-hall-demo.py`（若此前跑过测试回滚了造数）。
3. 浏览器预登录 4 个角色（`admin` / `fam001` / `comp009` / `elder001`），确认 `/api/health` 返回 `UP`。

**两个踩过的坑**：

1. **Redis 服务壳显示 Running 但进程不存在**。Windows 服务状态不可信，以 `redis-cli ping` 返回 `PONG` 为准；
   对不上时直接起进程：`D:\develop\Redis-8.8.0\redis-server.exe --port 6379 --appendonly no`（后台常驻即可）。
   否则所有 `@SpringBootTest` 会以 `Unable to connect to Redis` 失败，看起来像代码问题。
2. **不要手工 `mysql < V*.sql` 之后又手工 DROP 表**。应用启动时 Flyway 发现迁移表里已记录该版本，
   `CREATE TABLE IF NOT EXISTS` 会空转；此时若手工删表，就出现「历史说有、实物没有」，
   测试报 `Table 'xxx' doesn't exist`。正确做法是**重新执行同一份迁移脚本**补回结构，
   不要改 `flyway_schema_history`、也不要手工删表。

**日志轮转与清理指引**：`logback-spring.xml` 已配置滚动（按天 + 50MB 分卷，全量日志保留 30 天 /
错误日志 60 天 / 总量上限 2GB），不需要手工轮转。`backend/logs/` 偶发膨胀的主因是 **surefire
fork 与应用共写相对路径 `./logs`**（测试栈帧混进 `nianglin-error.log`，属已知现象、非产品缺陷）。
演示前若要展示日志目录，可手动清空 `backend/logs/`（**属删除操作，请自行确认后执行**）。
另外跑测会在 `sys_login_log` / `sys_file` 两张只增审计表留痕，如需绝对干净可用
`python tools/e2e/restore_clean_baseline.py` 按种子水位复位——同样是删除操作，执行前先看它的输出计划。

---

## 端口规划

| 用途 | 端口 |
|---|---|
| MySQL | 3306 |
| Redis | 6379 |
| 后端 Spring Boot | 8080 |
| AI 助手服务 | 8081 |
| 前端 Vite Dev | 5141 |

---

## 环境变量

V3.7 智能助手涉及的环境变量（**全部可留空**，留空不是错误状态；LLM 两项留空即进入基础模式）：

| 变量 | 归属 | 占位值示例 | 说明 |
|---|---|---|---|
| `AI_SERVICE_URL` | Java 后端 | `http://127.0.0.1:8081` | Python 助手服务地址；后端连不上时会兜底，最终返回 `10002` |
| `LLM_BASE_URL` | ai-service | `https://<your-endpoint>/v1` | OpenAI 兼容端点；**留空 = 基础模式**（回答直接给标准答案原文） |
| `LLM_API_KEY` | ai-service | `CHANGE_ME` | 模型服务 key；本地 Ollama 填任意占位串即可。**不要写真实 key** |
| `LLM_MODEL` | ai-service | `CHANGE_ME` | 模型名；**刻意不给代码默认值**，留空即走基础模式 |
| `NIANGLIN_COMPLIANCE_WORDS_PATH` | ai-service | `../backend/src/main/resources/compliance/medical-advice-words.txt` | 共享**医疗建议禁用词**路径（Java 与 Python 读同一份）；**读不到即启动失败** |
| `NIANGLIN_SENSITIVE_WORDS_PATH` | ai-service | `../backend/src/main/resources/compliance/sensitive-words.txt` | 共享**辱骂 / 违规引流词**路径（同上） |
| `NIANGLIN_REFUSAL_TEMPLATE_PATH` | ai-service | `../backend/src/main/resources/compliance/refusal-template.txt` | 共享**固定拒答模板**路径（同上） |

> ⚠️ 真实 key / 口令只放环境变量或本地未入库文件，**不要**写进本文件或任何入库文件。
>
> 📌 路径类变量写在 `ai-service/.env` 里**同样有效**（经 pydantic-settings 读取，
> `.env` 与环境变量都会被读）—— 但写 `.env` 只对本机有效，生产仍应走环境变量。

---

## 接口约定速查

- 统一前缀：`/api`
- 鉴权：请求头 `Authorization: Bearer <token>`
- 统一响应结构：`{ "code": 200, "message": "success", "data": ... }`
- 分页响应：`{ "code": 200, "data": { "total": 0, "page": 1, "size": 10, "records": [] } }`
- 角色：`ELDER` / `FAMILY` / `COMPANION` / `ADMIN`
- 订单状态机：`待接单 → 已接单 → 服务中 → 已完成 → 已评价`（禁止跳级、禁止回退）

完整约定与全部接口见 [`docs/api/README.md`](docs/api/README.md)。

---

## 合规约束（不可逾越）

1. 不做诊断、不开药方；药品信息仅为通用资料，页面必须展示免责声明。
2. 密码 BCrypt 加密；手机号脱敏展示；接口最小化返回；日志禁止打印身份证号。
3. 一期不做在线支付、地图导航、IM 聊天（分别用线上记账 + 线下结算、文字地址 + 签到坐标、站内信替代）。
   **二期变更（2026-10-16）**：IM 聊天已按 ADR-0011 以「按订单的家属↔陪诊员聊天」放开（M13，老人只读、管理员仲裁只读）；在线支付与地图导航红线不变。
   **二期变更（2026-11-27）**：地图已按 ADR-0022 有限放开——仅 **家属端订单详情 + 陪诊员打卡页** 渲染百度地图，
   **只显示直线距离，不做路线规划与导航**；老人端 / 管理端不渲染，位置事件只推 FAMILY + COMPANION；**在线支付红线不变**。

---

## 开发规范

- **分支模型**：`main`（保护）← `develop` ← `feature/xxx`，每周五合并到 `develop`。
- **提交信息**：`feat|fix|docs|refactor|test|chore(模块): 描述`。
- **代码规范**：前端 ESLint + Prettier；后端 Alibaba Java 规范插件，不通过不允许提交。
- **接口先行**：后端先出接口文档与 Mock 数据，前端用 Mock 开发，不等后端写完。
- ~~**站会**：每晚 22:00 群内同步「今天做了什么 / 遇到什么问题 / 明天计划做什么」。~~ — ⏸️ 现阶段按个人节奏推进，不需要每日站会节奏。

---

## 文档索引

> 三个入口：**本文件**（对外基线）· [`AGENTS.md`](AGENTS.md)（AI 协作规范）· [`GLOSSARY.md`](GLOSSARY.md)（领域词汇表）。
> 其余文档按用途归入 `docs/` 下的子目录（2026-11 文档收敛：原根目录的《银龄伴诊项目计划书》与《验收报告》已分别移入 `docs/plan/` 与 `docs/reports/`）。

| 目录 | 视角 | 内容 |
|---|---|---|
| [`docs/prd/`](docs/prd/PRD.md) | 产品 | PRD 逐版（V3.1 – V3.7 + E4）+ 功能拓展规划。顶层入口 [`PRD.md`](docs/prd/PRD.md) |
| [`docs/plan/`](docs/plan/plan.md) | 工程 | 课程原始计划书 [`银龄伴诊项目计划书.md`](docs/plan/银龄伴诊项目计划书.md) · [`plan.md`](docs/plan/plan.md) 模块拆分与验收标准 · [`iteration-plan.md`](docs/plan/iteration-plan.md) V3.x 迭代规划 · 目录适配 / 收敛迭代存档 |
| [`docs/api/`](docs/api/README.md) | 接口 | 全局约定 + 错误码 + 15 个模块接口明细（编号 01–15；`13` = V3.7 家属智能助手，`14` 检查准备、`15` 产品反馈） |
| [`docs/spec/`](docs/spec/V3.x-roadmap-spec.md) | 契约 | 各版工程规格 + 工单 + [`metric-dictionary.md`](docs/spec/metric-dictionary.md) 指标字典（人读面） |
| [`docs/adr/`](docs/adr/) | 架构 | 架构决策记录（0020 止），每条含背景 / 决策 / 后果 |
| [`docs/design/`](docs/design/design.md) | 视觉 | 前端设计规范（设计令牌 / 组件 / 交互，视觉唯一真源） |
| [`docs/db/`](docs/db/README.md) | 数据 | ER 图 / 数据字典 / 索引与 EXPLAIN / 种子说明（**由 `backend/sql/tools/gen_db_docs.py` 生成**） |
| [`docs/agents/`](docs/agents/FRONTEND_CONTRACT.md) | 协作 | 前后端联调契约 + AI 领域文档消费规则 + 遗留 Bug 清单 |
| [`docs/reports/`](docs/reports/) | 验证 | 验收报告 [`验收报告.md`](docs/reports/验收报告.md) · 联调全功能测试报告 · 各迭代测试报告 · 验收基线 / 收尾复核 · 压测记录 |
| [`docs/review/`](docs/review/) | 评审 | 逐版本评审记录 |
| [`docs/security/`](docs/security/) | 安全 | 安全评估报告（脱敏 / 越权 / 上传 / 配置） |

> PRD 与 `docs/plan/plan.md` 的分层关系：PRD 是产品视角的顶层入口，`plan.md` 是工程实施细节。
> 两文档通过散跳链互引，详见 [ADR-0005](docs/adr/0005-prd-planmd-layers.md)。
