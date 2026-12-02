# AGENTS.md — 银龄伴诊 · AI 编码工具协作规范

> 给在本仓库里读写代码的 AI 工具看的总纲：红线在哪、细则在哪、动手前先读哪一份。
>
> 细则按需加载，索引见 §0.3。改后端读 `docs/agents/backend-conventions.md`，
> 改前端读 `docs/agents/frontend-conventions.md`，
> 改订单 / 打卡 / 老人账号 / 脱敏读 `docs/agents/business-rules.md`。

---

## 0 · 适用范围

| 项 | 约定 |
|---|---|
| 适用对象 | 在本仓库目录（`F:/test/Senior Companion Health Assessment/` 及子目录）下生成、修改、补全、审查代码的 AI 工具 |
| 项目性质 | 软件工程课程设计：老年人就医陪诊与用药协同管理 |
| 技术栈 | 不在本文件维护，以清单文件为准：后端 `backend/pom.xml`、前端 `frontend/package.json`、AI 助手服务 `ai-service/requirements.txt` |
| 包名 / 入口 | 后端 `org.company.nianglin`；前端 `@/...` 指向 `frontend/src`（见 `frontend/vite.config.js` 的 alias） |
| 接口前缀 | 后端所有接口统一 `/api` |
| 前端包管理器 | pnpm；lockfile 只允许出现在 `frontend/pnpm-lock.yaml`，不要在仓库根或其它目录生成 lockfile，也不要引入 `package-lock.json` |

## 0.1 合规红线（不可逾越）

这三条来自 `docs/plan/plan.md` 的「合规与隐私说明」，改动需要产品侧确认。

1. 不做诊断、不开药方。药品字典只返回通用信息（名称、规格、通用说明），接口与页面必须有免责声明。
   文案里不得出现「建议服用」「推荐剂量」「诊断为」「可能是 XX 病」。
2. 隐私最小化。密码 BCrypt 存储；接口返回时手机号 `138****8888`、身份证号 `110101********4567`、姓名按场景脱敏；
   localStorage 不得写入密码、身份证号、完整手机号。
   「按场景脱敏」有一张豁免台账，记录哪些位置允许返回全名、谁能看到、为什么，见
   `docs/agents/business-rules.md` §4.6。要新增「返回全名」的位置，先在台账里登记一行，再改代码。
3. 一期不做在线支付、地图导航、IM 聊天，各自的替代形态与二期放开状态：

| 领域 | 一期口径 | 二期状态 | 依据 |
|---|---|---|---|
| 在线支付 | 线上记账 + 线下结算 | 未放开 | — |
| 地图导航 | 文字地址 + 签到坐标 | 仅 FAMILY 订单详情与 COMPANION 打卡页渲染百度地图，只显示直线距离；不做路线规划 / ETA / 语音导航，ELDER 与 ADMIN 不渲染 | [ADR-0022](docs/adr/0022-map-live-tracking.md) |
| IM 聊天 | 站内信 | 仅按陪诊订单的家属 ↔ 陪诊员双向聊天；ELDER 只读、ADMIN 仲裁只读 | [ADR-0011](docs/adr/) · 契约 `docs/api/11-order-chat.md` |

   涉及未放开的部分仍然要主动拒绝或改写。地图的放开不放宽任何隐私约束：坐标不进日志，
   位置事件不含姓名 / 手机号 / 身份证，库里仍存 WGS84 坐标。

**两个已批准的技术栈例外。** `ai-service/` 是独立 Python 进程（只监听 `127.0.0.1`），
其依赖清单 `ai-service/requirements.txt` 经人工逐项批准并冻结，越出清单需重新报批
（[ADR-0020](docs/adr/0020-assistant-boundary-and-recommendation-guardrail.md)）；
前端另有已批准的生产依赖 `@baidumap/jsapi-loader`（见 ADR-0022 D6）。这两条不适用于其它任何新增依赖。

## 0.2 AI 自我约束

- 改动落地前先说明思路与改动文件清单。
- 新增功能或编写代码在独立分支上完成：`feature/<module>-<name>`、`bugfix/<module>-<name>`、`docs/<name>`；
  不在 `main` / `develop` 上编写或提交。仓库有机械闸门 `tools/hooks/pre-commit`（每个 clone 装一次，装法见
  `tools/hooks/README.md`），确需在受保护分支提交时用 `git commit --no-verify` 明确绕开。
  分支模型见 `docs/agents/git-workflow.md`。
- 不删除 `docs/plan/plan.md`、`README.md`、`docs/api/`、`.gitignore`、`pom.xml`、`package.json`、根目录 `.workbuddy/`。
- 不执行破坏性命令：`rm -rf`、对受保护分支强推、直接 drop database，以及 Maven 里跳过测试的组合
  （`clean install -DskipTests` 这类）。`git commit` / `git push` / `git reset` / `git clean`、
  重启服务、删容器前先确认。
- 仓库里不留明文密码、真实手机号、真实身份证号；示例数据用占位串（如 `13800000000`、`110101199001010001`）。
- 不引入 `backend/pom.xml`、`frontend/package.json`、`ai-service/requirements.txt` 之外的新依赖；
  确需新增时在回复里说明理由，等人工确认后再写。
- 不确定就问，不要瞎猜；宁可少写，不要乱写。

### 改完各跑什么

| 改动范围 | 命令 |
|---|---|
| `backend/` | `mvn -B verify`（含单测与 jacoco） |
| `frontend/` | `pnpm run lint:check` 与 `pnpm run test`；改动涉及构建产物或依赖时再跑 `pnpm run build` |
| `ai-service/` | `python -m pytest ai-service/tests -q` |
| `ai-service/knowledge/faq.json` | `python tools/check_faq_anchors.py` |
| 静态门禁（密钥 / 指标字典 / FAQ 锚点 / 错误码 / 页面编号 / 角色集合 / 状态色表 / 文档） | `python tools/ai_flow/gate_check.py`；分段跑用 `--only <id>`，可选值见 `--help` |
| 坏字符扫描 | `python tools/scan_bad_chars.py`（不在 gate_check 里，单独跑） |

CI 定义在 `.github/workflows/ci.yml`，与上表同源。新增检查项时改 `tools/ai_flow/gate_check.py` 并同步 workflow，
不要在 workflow 里另抄一份规则 —— 抄两份必然漂移。
本地全量一键跑：`tools/verify_all.ps1`。交付前完整自检步骤见 [`docs/agents/verify-checklist.md`](docs/agents/verify-checklist.md)。

## 0.3 细则索引

根文件只留红线、导航、底线与验收清单，细则按需加载。§2–§9 的小节编号与拆分前一致，
仓库其它文档里的 `AGENTS.md §N.N` 引用仍然对得上（例：`AGENTS.md §4.1` → `docs/agents/business-rules.md` 的 §4.1）。

| 原章节 | 内容现位置 | 什么时候读 |
|---|---|---|
| §2 后端编码规范 | `docs/agents/backend-conventions.md` | 改 `backend/` 任何 Java 代码前 |
| §3 前端编码规范 | `docs/agents/frontend-conventions.md` | 改 `frontend/` 前端代码前 |
| §4 业务规则 | `docs/agents/business-rules.md` | 改订单状态机 / 打卡 / 老人账号 / 脱敏台账 / 上传前 |
| §5 数据库 / Flyway / 数据初始化 | `docs/agents/database.md` | 改 `backend/sql/` 迁移脚本或数据初始化前 |
| §6 测试与质量 | `docs/agents/testing.md` | 写或改测试前 |
| §7 Git 与协作 | `docs/agents/git-workflow.md` | 开分支、提交、合并、打标签前 |
| §8 接口先行 | `docs/agents/api-first.md` | 新增或改动任何 HTTP 接口前 |
| §9 文档同步清单 | `docs/agents/doc-sync.md` | 改完代码收尾时 |
| —（流程，非章节拆分） | `docs/agents/daily-ai-workflow.md` | 判断某个重复活该不该交给我、怎么下指令 |
| —（前端交互自查） | `docs/agents/interaction-checklist.md` | 改前端交互（跳转 / 表单 / 空态 / 反馈）前 |
| —（共享模块索引） | `docs/agents/modules.md` | 要新增一个「看起来应该已有人做过」的能力前 |
| —（前后端联调契约） | `docs/agents/FRONTEND_CONTRACT.md` | 前端页面接真实接口前 |

`docs/agents/README.md` 是这一区的总索引。

## 1 · 代码放在哪

```text
backend/          Java 后端，controller / service / mapper / vo 分层见 backend-conventions.md
  sql/            Flyway 脚本唯一真源（pom 构建时复制到 classpath db/migration）
frontend/         Vue 前端
  src/api/        一个后端模块一个文件，文件头写明对应的 docs/api 文档
  src/views/      页面
  src/components/ 通用组件
ai-service/       Python 助手服务，独立进程，依赖清单冻结
tools/            仓库脚本：静态门禁、种子数据生成器、E2E 夹具、git hooks
docs/api/         接口契约（先于代码改）
docs/agents/      AI 协作契约与细则
docs/adr/         架构决策记录
plans/            专项实施计划，一个特性一份
```

放置细则：Service 不写进 `controller/`；Entity 不直接当 VO 返回；前端接口调用走 `@/api/<module>.js`，
组件内不直接 import axios。

## 10 · 底线（Do / Don't）

这几条不可协商，其余细则在 `docs/agents/` 对应文件里：

- 先读本文件与对应细则文档，再动手。接口改动先文档、后后端、再前端（细则见 `docs/agents/api-first.md`）。
- 业务失败抛 `BusinessException(ResultCode.X)`；不在 Controller 里吞异常，不绕过 `GlobalExceptionHandler` 返回 `Result.fail(...)`。
- 脱敏先调 `MaskUtil` 再拼字符串；日志与 localStorage 不出现手机号 / 身份证号 / 密码。
- 订单状态流转走 `OrderStatus.canTransitTo(...)`，不硬编码状态字符串。
- SQL 用 `LambdaQueryWrapper` 或参数绑定，不拼接用户输入。
- 不在 `main` / `develop` 上直接 commit / push。

## 11 · 验收

交付前按 [`docs/agents/verify-checklist.md`](docs/agents/verify-checklist.md) 的顺序自检：静态门禁 → 坏字符扫描 →
前端 lint / test / build → 后端 `mvn -B verify` → AI 服务 pytest，再逐条核对清单里的「人工判断项」。
该清单覆盖 §0.2 表里的全部命令与判据。

需要人工判断的三条：

- 改动文件清单已列明，且落在 `feature/...` / `bugfix/...` / `docs/...` 分支上（只改文档且经确认可免开分支）。
- 接口改动已同步 `docs/api/<module>.md` 与 Knife4j 注解；错误码改动已同步 `ResultCode.java` 与 `docs/api/README.md` 错误码总表。
- 老人模式（`<html class="elderly-mode">`）下的字号、触控区域、菜单隐藏行为符合预期。

引用仓库规模数字（提交 / 文件 / 测试 / 端点数）前先跑 `python tools/repo_metrics.py` 现取并注明基线 ref，
不要手抄上一份文档里的数字。

## 12 · 反馈与更新

- 规范改动先在群里讨论，再改本文件并提交。
- 本文件与现实代码冲突时以代码为准，并在回复里指出冲突，不要擅自改代码。

---

## Agent skills

- Issue 管理：走 GitHub Issues，约定见 `docs/agents/issue-tracker.md`。
- 分诊标签：五个规范角色 `needs-triage` / `needs-info` / `ready-for-agent` / `ready-for-human` / `wontfix`，见 `docs/agents/triage-labels.md`。
- 领域文档：`GLOSSARY.md` 是术语唯一真源，决策记在 `docs/adr/`，规则见 `docs/agents/domain.md`。
