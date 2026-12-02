# 银龄伴诊 · 接口设计文档

> 老年人就医陪诊与用药协同管理平台 —— 后端 REST API 设计说明
>
> 版本：v0.2.0（M2 认证鉴权 + M3 用户与档案 已交付）　最后更新：2026-09-15
>
> 在线文档（后端启动后）：`http://localhost:8080/doc.html`

---

## 目录

| 文档 | 覆盖模块 | 负责模块编号 |
|---|---|---|
| **README.md**（本文） | 全局约定、错误码、权限矩阵 | — |
| [01-auth-user.md](./01-auth-user.md) | 认证、登录、当前用户 | M2 |
| [02-elder-family.md](./02-elder-family.md) | 老人档案、家属绑定、陪诊员资质 | M3 |
| [03-order.md](./03-order.md) | 陪诊订单与状态机 | M4 |
| [04-companion-execution.md](./04-companion-execution.md) | 陪诊打卡、轨迹、实时进度 | M5 |
| [05-medication.md](./05-medication.md) | 药品字典、用药计划、服药任务 | M6 |
| [06-review-complaint.md](./06-review-complaint.md) | 评价与投诉 | M7 |
| [07-message.md](./07-message.md) | 站内信与通知 | M8 |
| [08-admin.md](./08-admin.md) | 管理后台（审核 / 用户 / 订单 / 日志） | M9 |
| [09-statistics-export.md](./09-statistics-export.md) | 数据统计、可视化、Excel 导出 | M10 |
| [10-file-upload.md](./10-file-upload.md) | 通用文件上传（资质证件 / 投诉证据 / 头像） | M5 / M9 |
| [11-order-chat.md](./11-order-chat.md) | 订单聊天：家属↔陪诊员（ELDER 只读 / ADMIN 仲裁只读） | M13（二期） |
| [12-elder-health.md](./12-elder-health.md) | 老人健康协同：家庭健康首页 / 健康概览 / 健康时间线 / 老人端 | M3（V3.2） |
| [13-assistant.md](./13-assistant.md) | 家属智能助手（问答 / 推荐解释 / 下单草稿回填） | M14 |
| [14-exam-prep.md](./14-exam-prep.md) | 检查准备提醒（静态字典 + 就诊前一天站内信） | V5 · B |
| [15-product-feedback.md](./15-product-feedback.md) | 产品反馈（客户端建议 → 管理端处理） | M2 / M9（V6） |

> **接口先行约定**：后端先按本文档出接口与 Mock 数据，前端用 Mock 开发，不等后端写完。
> 接口一旦变更，必须在群内提前通知前端，并同步更新本文档与 Knife4j 注解。

---

## 一、通用约定

### 1.1 基础信息

| 项目 | 约定 |
|---|---|
| 基础路径 | `/api` |
| 协议 | HTTP/1.1（生产环境 HTTPS 终止由反向代理层负责） |
| 请求编码 | UTF-8 |
| 请求内容类型 | `application/json;charset=UTF-8`（文件上传用 `multipart/form-data`） |
| 响应内容类型 | `application/json;charset=UTF-8`（文件下载用 `application/octet-stream`） |
| 时间格式 | 字符串 `yyyy-MM-dd HH:mm:ss`；仅日期用 `yyyy-MM-dd`（由 `config/JacksonConfig.java` 强制，`spring.jackson.date-format` 对 `LocalDateTime` **无效**） |
| 时区 | `Asia/Shanghai`（GMT+8） |
| 金额格式 | 字符串，两位小数，单位元，如 `"128.00"`（避免 JS 浮点误差） |
| 主键类型 | `Long`，JSON 中为数字 |

### 1.2 请求头

| 请求头 | 是否必填 | 说明 |
|---|---|---|
| `Authorization` | 需鉴权接口必填 | `Bearer <accessToken>`，注意 `Bearer` 与 token 之间有且只有一个空格 |
| `Content-Type` | POST/PUT 必填 | `application/json;charset=UTF-8` |
| `X-Request-Id` | 否 | 前端生成的请求追踪 ID，便于定位问题（可选） |

---

## 二、鉴权

### 2.1 流程

```
① 前端 GET  /api/auth/captcha            → 拿到 captchaKey + captchaImage(base64)
② 前端 POST /api/auth/login              → 提交 username / password / captchaKey / captchaCode
③ 后端返回 accessToken + refreshToken    → 前端存入 localStorage
④ 后续请求带 Authorization: Bearer <accessToken>
⑤ accessToken 过期（HTTP 401 或 code=401）→ 前端用 refreshToken 调 /api/auth/refresh
⑥ 刷新成功 → 重放原请求；刷新失败 → 清空登录态并跳登录页
```

### 2.2 Token 规格

| 项目 | 约定 |
|---|---|
| 类型 | JWT（HS256） |
| `accessToken` 有效期 | 120 分钟 |
| `refreshToken` 有效期 | 7 天 |
| 载荷字段 | `sub`（用户 ID）、`role`（角色）、`jti`（令牌唯一标识）、`ver`（密码版本）、`iat`、`exp` |
| 登出 | 把当前请求携带的 `accessToken` 与 `refreshToken` 的 `jti` 写入 Redis 黑名单直至自然过期；**按设备登出**，该账号其它设备已签发的令牌不受影响 |

> ⚠️ **登出 = 按设备下线**：登出只拉黑当前设备那一对 `jti`，同一账号在手机 / 网页 / 桌面端并发登录时，其它设备手里的令牌**仍然有效**（HTTP 200）。
> 若需要「一键踢全部」（如账号被盗处置），走**修改密码**或 `AdminService#disableUser` —— **只有这两条路径**才递增密码版本、作废该账号全部令牌。

> **`ver` 必须等于 Redis 的 `pwd:version:{userId}`**，否则认证过滤器直接判为无效令牌（HTTP 401）。
> 该键**没有 TTL**：首次登录时由 `ensurePasswordVersion` 显式写入 `0`（防止「Redis 被清空后旧 `ver=0` 令牌复活」），**修改密码 / 管理员封禁**时 `+1`（登出**不**动它）。
> 因此**写测试或调试脚本时必须读取实时版本号再签令牌**，不能臆测它是 `0` —— 见 `test/support/TestTokens.java` 与下方「测试约定」。

### 2.3 无状态与越权防护

- 服务端不使用 Session，`SessionCreationPolicy.STATELESS`。
- **所有权限判断必须在服务端完成**。前端隐藏按钮只提升体验，不构成安全边界。
- 涉及资源归属的接口（订单、老人档案、站内信），除角色校验外还必须校验**资源归属关系**。
- 角色鉴权统一使用 `@PreAuthorize("hasRole('FAMILY')")`（`hasRole` 会自动补 `ROLE_` 前缀）。
  单个方法需要限定时在注解里列出多个角色，如 `@PreAuthorize("hasAnyRole('FAMILY','ADMIN')")`。
- 「老人账号只读」**不靠 `@PreAuthorize` 表达**（它只能判断角色对不对，表达不了"这个角色只能读"）。
  由 `ElderReadOnlyInterceptor` 统一拦截：所有非 GET 请求对 ELDER 一律 403，
  仅显式标注 `@AllowElderWrite("原因")` 的接口放行（如登出、修改自己的密码）。
  > 这样新增接口默认是安全的，不会因为漏写一行角色限制就把老人账号变成可写。

### 2.4 老人账号（ELDER）只读规则

> **这是一条不可逾越的产品规则**：老人不做任何写操作，全部由家属代操作。

| 场景 | 允许角色 |
|---|---|
| 查询类接口（GET） | ELDER 可访问自己名下的数据 |
| 写操作（POST/PUT/DELETE） | **ELDER 一律拒绝（403）**，仅 FAMILY / COMPANION / ADMIN 按各自规则放行 |

实现要求：服务端拦截，不能只靠前端隐藏入口。

### 2.5 参数校验与角色校验的时序（F-05 口径澄清）

`/api/admin/**` 以外的业务接口，角色判定走 Spring AOP 的 `@PreAuthorize`，
**晚于参数解析**。这与 `/api/admin/**` 在过滤链上做角色预检的策略不同，
原因与后果如下。

| 路径 | 角色判定时机 | 越权 + 非法体的响应 |
|---|---|---|
| `/api/admin/**` | `SecurityConfig` 过滤链（早于参数解析） | 一律 403，**看不到请求体的错误信息** |
| `/api/order/**`、`/api/execution/**`、`/api/medication/**` 等业务接口 | `@PreAuthorize` AOP（晚于参数解析） | **参数校验业务错误先返**（HTTP 200 + `code=400` `PARAM_ERROR`，如缺少必填请求体），角色不匹配要等合法体才看得到 403 |
| 同上的业务接口，但调用者是 **ELDER** | `ElderReadOnlyInterceptor`（`WebMvcConfig` 注册于 `/api/**`，同样早于参数解析） | **一律 403**，与请求体是否合法无关 |

**为什么这样设计**：

- `/api/admin/**` 越权者可能用「非法体探针」探测权限边界，必须在看不到请求体的前提下拒接，
  所以角色判定下沉到过滤链。
- 业务接口越权者是「错误角色但有合法意图」（如 COMPANION 想用 `/api/order` 下单），
  让参数校验先返业务错误更有指导性，告诉对方「这不是你的接口」之外的额外信息
  （如订单必填项缺什么）。**不构成越权数据泄露** —— 业务错误不返回任何越权才能看到的数据。

**越权矩阵测试侧的要求**（参 `docs/reports/e2e-report.md §F-05`）：

- 断言「角色不匹配 → 403」时，**必须用合法请求体**，否则会拿到参数校验业务错误而非 403。
- 现有 `security/*MatrixTest` 已遵守：`ExecutionAccessMatrixTest#jpeg()`
  与 `AdminAccessMatrixTest` 的 JSON body 都构造了合法字段。

---

## 三、统一响应结构

### 3.1 成功

```json
{
  "code": 200,
  "message": "操作成功",
  "data": { }
}
```

### 3.2 失败

```json
{
  "code": 3003,
  "message": "手慢了，该订单已被其他陪诊员接单",
  "data": null
}
```

> **重要**：除「未登录（HTTP 401）」「无权限（HTTP 403）」「路由不存在（HTTP 404）」等由 Spring Security / 容器直接返回的场景外，
> **业务错误一律返回 HTTP 200，通过 `code` 区分**。
> 这样做的好处是前端拦截器只需处理一层判断，避免业务错误与网络错误混在一起。

> ⚠️ 关于 401 / 403 的实现细节：这两个码是由服务端返回的**真实 HTTP 状态码**，且响应体仍是
> 统一结构 `{ code: 401|403, message, data }`。前端拦截器靠 HTTP 状态码决定
> 「去刷新令牌」还是「提示无权限」，靠 `message` 决定展示什么文案。
> 若把它们也做成 HTTP 200，前端就只能猜，容易漏判。

### 3.3 分页响应

`data` 结构固定为：

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "total": 137,
    "page": 1,
    "size": 10,
    "pages": 14,
    "records": [ ]
  }
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `total` | Long | 总记录数 |
| `page` | Long | 当前页码，从 **1** 开始 |
| `size` | Long | 每页条数 |
| `pages` | Long | 总页数 |
| `records` | Array | 当前页数据，无数据时为 `[]`（不是 `null`） |

### 3.4 分页请求参数

所有列表接口统一支持以下 query 参数：

| 参数 | 类型 | 默认 | 约束 | 说明 |
|---|---|---|---|---|
| `page` | Integer | 1 | ≥ 1 | 页码 |
| `size` | Integer | 10 | 1–100 | 每页条数，**超过 100 会被截断到 100** |
| `sortField` | String | — | 白名单字段 | 排序字段（下划线命名，如 `create_time`） |
| `sortOrder` | String | desc | `asc` / `desc` | 排序方向 |

> `sortField` 只接受白名单字段，防止 SQL 注入与索引失效。白名单由各模块在 Service 层声明。

---

## 四、错误码总表

> 本表是后端 `org.company.nianglin.common.ResultCode` 枚举的镜像，**两处必须保持一致**。

### 4.1 通用（2xx / 4xx / 5xx）

| code | 含义 | 前端建议处理 |
|---|---|---|
| 200 | 成功 | 正常取 `data` |
| 400 | 请求参数错误 | 展示 `message`，定位到具体表单项 |
| 401 | 未登录或登录已失效 | 尝试刷新 token，失败则跳登录页 |
| 403 | 没有操作权限 | 提示无权操作，返回上一页 |
| 404 | 资源不存在 | 展示空状态 |
| 405 | 请求方法不支持 | 前端 bug，报错给开发 |
| 409 | 当前状态不允许该操作 | 展示 `message`，刷新数据 |
| 429 | 操作过于频繁 | 提示稍后重试 |
| 500 | 服务器内部错误 | 通用错误提示 + 联系管理员 |
| 501 | 功能开发中 | 骨架阶段占位接口会返回此码 |

### 4.2 1xxx 认证与账号（M2）

| code | 含义 |
|---|---|
| 1001 | 账号或密码错误 |
| 1002 | 账号已被封禁，请联系管理员 |
| 1003 | 验证码错误或已过期 |
| 1004 | 登录失败次数过多，请稍后再试 |
| 1005 | 登录状态已失效，请重新登录 |
| 1006 | 原密码不正确 |
| 1007 | 该手机号已被注册 |
| 1008 | 找回密码验证码错误、已过期或已使用（V4 · P1-1；连续错 5 次即作废，之后一律返回本码） |
| 1009 | 找回密码验证码获取过于频繁（V4 · P1-1：同手机号 60 秒 1 次 / 每天 10 次；同 IP 每小时 20 次） |

> **V4 · P1-1 选号说明**：`1007` 已被「该手机号已被注册」占用，找回密码所需的
> 「验证码错误」与「操作过于频繁」顺延为 `1008` / `1009`，**不复用 `1007`**，
> 以免同一错误码同时表达「手机号已存在」与「验证码错误」两类语义。
> 详见 [01-auth-user.md §10 – §11](./01-auth-user.md)。

### 4.3 2xxx 用户与档案（M3）

| code | 含义 |
|---|---|
| 2001 | 老人档案不存在 |
| 2002 | 该老人已被其他家属绑定（**预留槽位，当前不会返回**；绑定流程出于防手机号枚举统一回 `2001`，见 [02-elder-family.md §11](./02-elder-family.md)） |
| 2003 | 陪诊员资质尚未通过审核 |
| 2004 | 用户已被封禁 |
| 2005 | 绑定关系不存在 |
| 2006 | 无权操作该老人档案 |
| 2007 | 陪诊员不存在（含尚未通过审核） |
| 2008 | 同一时间的同类体征记录已存在（收口 B · P2-2：老人 + 类型 + 分钟 + 录入人唯一；不同录入人互不冲突） |
| 2009 | 体征记录不存在或已撤回（V4 · P2-2） |
| 2010 | 该体征记录不可撤回（V4 · P2-2：非本人代录） |
| 2011 | 健康证已过期（V5 · C1：`health_cert_expire` 早于今天；未补录到期日的档案放行） |
| 2012 | 该陪诊员名下有在途订单，请先处置后再封禁（closure-2026-11 · P0-4：封禁陪诊员时其名下有「已接单 / 服务中」的订单，须先放回大厅或强制取消；`data.activeOrderCount` 给出张数） |
| 2013 | 陪诊员当前处于休息中 / 离线，暂不可进大厅或抢单（收口 B · P0-2；切回「可接单」即可恢复）。原计划用 `2004`，但 `2004` 已被「用户已被封禁」占用、`2012` 预留给 A 批，故顺延为 `2013` |
| 2014 | 该老人的常用陪诊员已达上限（V3.9：`nianglin.matching.favorite-max-per-elder` 默认 5 位）。**仅当目标不在名单里时**才可能抛出 —— 已收藏的人改等级不受上限影响。见 [02-elder-family.md §14](./02-elder-family.md) |

> **V3.2 老人健康协同（[12-elder-health.md](./12-elder-health.md)）零新增错误码**：
> 全部复用 `2001`（老人档案不存在 / 未建档）、`2006`（无权访问该老人）、
> `9002`（统计区间不合法）、`400`（参数不合法），以及 `401` / `403`。
> **V4 · P2-2 体征记录新增 `2008 / 2009 / 2010`**，其余仍复用上表与 `3xxx`
>（陪诊员代录链路复用 `3001 / 3002 / 3004`）。

### 4.4 3xxx 陪诊订单（M4）

| code | 含义 |
|---|---|
| 3001 | 订单不存在 |
| 3002 | 当前订单状态不允许该操作 |
| 3003 | 手慢了，该订单已被其他陪诊员接单 |
| 3004 | 无权操作该订单 |
| 3005 | 就诊时间不能早于当前时间 |
| 3006 | 当前状态不允许取消订单 |
| 3007 | 服务小结不能包含诊断、处方或用药建议（**合规红线**，词表见 [03-order.md §9](./03-order.md)） |
| 3008 | 当前订单不可催促接单（非「待接单」，或履约风险未达「较高」，V3.1） |
| 3009 | 催促接单过于频繁（冷却期内 / 已达次数上限 / 并发下已被抢先，V3.1） |
| 3010 | 订单当前不可改派（非待接单 / 已有接单人 / 目标休息离线或拒过该单 / 并发竞争失败，V3.1） |
| 3011 | 该订单已结算，请先做结算冲正再变更订单状态（closure-2026-11 · P0-5：已结算的订单不可强制取消，否则它会从结算台账里凭空消失） |
| 3012 | 完成服务前须完成该服务类型的必填打卡节点（closure-2026-11 · P0-3；ADR-0025 起按订单所属 SKU 的 `required_nodes` 判定，实际缺失节点由响应 `message` 指明） |
| 3013 | 服务商品（SKU）不存在或已停用（ADR-0025） |

### 4.5 4xxx 陪诊执行与打卡（M5）

| code | 含义 |
|---|---|
| 4001 | 未到达陪诊地点，打卡无效 |
| 4002 | 该节点已打卡，请勿重复提交 |
| 4003 | 您不是该订单的陪诊员 |
| 4004 | 位置上报过于频繁（同一订单小于 `min-report-interval-seconds`，默认 10 秒；ADR-0022） |
| 4005 | 位置共享已关闭（陪诊员已暂停，ADR-0022） |

### 4.6 5xxx 用药管理（M6）

| code | 含义 |
|---|---|
| 5001 | 药品不存在 |
| 5002 | 用药计划时间区间不合法 |
| 5003 | 该服药任务已确认 |

### 4.7 6xxx 评价与投诉（M7）

| code | 含义 |
|---|---|
| 6001 | 订单尚未完成，不能评价 |
| 6002 | 该订单已评价 |
| 6003 | 内容包含敏感词，请修改后重试 |
| 6004 | 投诉记录不存在 |
| 6005 | 评价不存在 |
| 6006 | 该评价已回复，不能重复回复 |

### 4.8 7xxx 站内信与订单聊天（M8 / M13）

| code | 含义 |
|---|---|
| 7001 | 消息不存在 |
| 7002 | 无权查看该消息 |
| 7003 | 会话尚未建立（陪诊员接单后开放聊天） |
| 7004 | 聊天内容为空、超过 1000 字或命中合规词表 |
| 7005 | 媒体消息必须携带已上传的 fileId |
| 7006 | 附件不存在、不属于聊天类型或不属于当前发送人 |
| 7007 | 附件类型与消息类型不符（图片仅 jpg/png/webp，视频仅 mp4） |
| 7008 | 无发言权限（会话双方以外只读，如管理员/老人） |
| 7009 | 聊天附件超过 50MB 上限（仅 `bizType=CHAT`；非聊天业务超限走通用 `400`） |

### 4.9 8xxx 管理后台（M9）

| code | 含义 |
|---|---|
| 8001 | 资质审核状态不合法 |
| 8002 | 不能封禁管理员账号 |
| 8003 | 驳回时必须填写原因 |
| 8004 | 当前订单状态不可结算核对（P2-1；仅 `COMPLETED` / `REVIEWED` 可核定） |

### 4.10 9xxx 数据统计与导出（M10）

| code | 含义 |
|---|---|
| 9001 | 导出数据量超过上限，请缩小筛选范围 |
| 9002 | 统计时间区间不合法 |

### 4.11 10xxx 智能助手（M14）

| code | 含义 | 触发条件 |
|---|---|---|
| 10001 | 提问过于频繁，请稍后再试 | 同一用户单位时间内提问次数超过配置上限（`nianglin.assistant.rate-limit-per-minute`，默认 10 次/分钟） |
| 10002 | 智能助手暂时不可用，请稍后再试 | Python 助手服务不可用**且**本地 FAQ 兜底也失败 |
| 10003 | 问题内容包含违规表述，请重新描述 | 输入命中辱骂 / 违规引流词 |

> 1xxx–9xxx 已用满，9xxx 语义固定为统计导出，故新开 **10xxx** 段（AGENTS.md §2.7 段位纪律）。
> 通用 `400` / `401` / `403` / `3004` / `2006` 复用既有语义。

### 4.12 11xxx 账号注销 / 数据导出 / 用药计划草稿（V4）

| code | 含义 | 触发条件 |
|---|---|---|
| 11002 | 该订单已生成过用药计划草稿 | 同一订单 30 分钟内重复调用 `POST /api/medication/plan/from-order/{orderId}`（Redis `SET NX` 判重）；前端应引导家属直接去用药计划页继续填写，见 [05-medication.md §10](./05-medication.md#10-从订单转入用药计划草稿v4--p1-2) |
| 11001 | 存在进行中订单，暂不能注销账号 | 注销账号时，存在 `PENDING` / `ACCEPTED` / `IN_SERVICE` 订单（作为下单家属**或**接单陪诊员均计入）；`data` 返回 `{ "pendingOrderCount": n }`，见 [01-auth-user.md §8](./01-auth-user.md) |

> 10xxx 已固定为智能助手语义，V4 新开 **11xxx** 段（同段位纪律）：`11001` 账号注销闸门（P0-1）、
> `11002` 用药计划草稿判重（P1-2）。
> 注销 / 导出的其余错误复用既有码：`400`（确认文本不匹配 / 缺参）、`1006`（密码复验失败）、
> `401`（未登录）、`403`（ELDER / ADMIN 调用）。

### 4.13 12xxx 产品反馈（V6）

| code | 含义 | 触发条件 |
|---|---|---|
| 12001 | 反馈记录不存在 | `GET /api/feedback/{id}` 的记录不存在，**或不属于当前用户**（刻意不区分，避免按 ID 枚举他人反馈）；`POST /api/admin/feedback/{id}/handle` 记录不存在。见 [15-product-feedback.md](./15-product-feedback.md) |

> 11xxx 已被 V4 占用（注销 / 导出 / 用药草稿判重），V6 顺延新开 **12xxx** 段。
> 反馈的其余错误复用既有码：`400`（分类 / 状态取值非法、长度不合规、截图超过 3 张）、
> `409`（状态不可流转 / 已处于该状态）、`6003`（正文命中敏感词，或处理说明命中敏感词 / 医疗红线词表）、
> `403`（ELDER 调用写接口）。

---

## 五、角色与权限矩阵

| 接口分组 | ELDER | FAMILY | COMPANION | ADMIN |
|---|:--:|:--:|:--:|:--:|
| 认证 `/api/auth/**` | ○ | ○ | ○ | ○ |
| 个人资料 `/api/user/profile` | 读 | 读写 | 读写 | 读写 |
| 老人档案 `/api/user/elder/**` | 读（**仅自己档案的详情**，列表 403） | 读写（**仅绑定到自己名下的**） | — | 读（任意档案，**不可写**） |
| 陪诊员资质 `/api/user/companion/**` | 读（查自己的申请） | 读写（申请 / 查状态） | 读写 | 审核（M9） |
| 订单 `/api/order/**` | 读（自己） | 下单 / 取消 / 读 | 接单 / 流转 / 读 | 读 / 强制终态 |
| 陪诊执行 `/api/execution/**` | 读 | 读 | 打卡 / 上传 | 读 |
| 体征记录 `/api/family/elder/{id}/vitals`、`/api/elder/vitals`、`/api/execution/{orderId}/vitals` | 读（**仅自己档案，无写入口**） | 读写（**仅绑定老人；撤回仅本人代录**） | 读写（**须为本单陪诊员；写 / 撤回仅服务中，读可至已完成 / 已评价**） | — |
| 用药管理 `/api/medication/**` | 读 | 读写 / 确认 | 确认 | 读 |
| 评价与投诉 `/api/review`、`/api/complaint` | 读 | 写 | 读 | 读 / 处理 |
| 产品反馈 `/api/feedback` | **—（写接口被只读拦截器拒；路由 roles 不含 ELDER）** | 读写（**仅本人提交的**） | 读写（**仅本人提交的**） | 读详情（`GET /api/feedback/{id}`）+ 读全量列表与处理（`/api/admin/feedback/**`） |
| 站内信 `/api/message/**` | ○ | ○ | ○ | ○ |
| 订单聊天 `/api/chat/**` | 读（**自己订单**，只读） | 读写（**须为本单下单人**） | 读写（**须为本单陪诊员**） | 读（仲裁，**不可写**，7008） |
| 通用文件上传 `/api/file/**` | **—（写接口被只读拦截器拒；证件读取仅上传人本人 / 管理员，ELDER 无自有证件）** | 上传 · 证件读取（**本人**） | 上传 · 证件读取（**本人**） | 上传 · 证件读取（全部）（`bizType=CHAT` **拒绝**，见 [11-order-chat.md](./11-order-chat.md)） |
| 管理后台 `/api/admin/**` | — | — | — | 全部 |
| 数据统计 `/api/statistics/**`（ADMIN 段） | — | — | — | 全部 |
| 陪诊员工作台统计 `/api/statistics/companion/**` | — | — | **读（仅本人，companionId 入参被忽略）** | — |
| 候选陪诊员推荐 `/api/order/{id}/recommend-companions` | — | **读（仅本单下单家属；他人 3004）** | — | — |
| 家属智能助手 `/api/assistant/**` | — | 读写（**仅下单家属可用问答**） | — | — |
| 注销账号 `POST /api/user/deactivate` | **—**（写接口被只读拦截器拒，403） | 写（**仅本人**，11001 进行中订单闸门） | 写（**仅本人**，11001 进行中订单闸门） | **—**（403，走后台封禁另一路径） |
| 个人数据导出 `GET /api/user/data-export` | **—**（403） | 读（**仅本人**，userId 从令牌取） | 读（**仅本人**，userId 从令牌取） | **—**（403） |
| 运营驾驶舱 `/api/admin/operations/**` | — | — | — | 全部（概览 / 异常中心 / 趋势 / 健康度 / 供给缺口 / 干预效果） |
| 指标字典导出 `/api/admin/metrics` | — | — | — | 全部（**只读**，导出的是口径定义而非统计值） |
| 运营参数 `/api/admin/operation-param/**` | — | — | — | 全部（**读写**，改完热生效并写 `admin_oper_log`，见 [08-admin.md §28](./08-admin.md#28-运营参数配置p2-3)） |

图例：○ = 全部权限；读 = 仅 GET；读写 = 全部；— = 无权限。

> **用药管理 ELDER 列（收口 B · DOC-2）**：ELDER 只读、**不可确认服药**。
> 代码四处一致：`MedicationController#confirm` 的 `@PreAuthorize("hasAnyRole('FAMILY','COMPANION')")`、
> 类注释与 `@Operation`、前端 `elder/medication.vue` 不渲染确认按钮、`05-medication.md` §9 权限说明。
> 原矩阵的「读 / 确认」是孤立错误。见 §2.4 老人账号只读规则。

> **本表只表达「角色」这一层。** 加粗的限定语（如「仅绑定到自己名下的」、「须为本单陪诊员」）
> 是 `@PreAuthorize` **无法表达**的部分，由 Service 层的归属校验承担：
> 家属 A 与家属 B 角色完全相同，靠注解分不开，必须查 `family_elder_relation`
> 才知道档案归谁；陪诊员 A 与陪诊员 B 同理，必须比对 `companion_order.companion_id`。
> 详见 [02-elder-family.md §〇](./02-elder-family.md) 与 [03-order.md §〇](./03-order.md)。

### 权限测试要求（M12）

必须覆盖 **4 角色 × 3 类接口（只读 / 写 / 管理）= 12 条越权用例**，全部通过才算 M2 / M12 完成。

M2 已交付该测试并全部通过：

| 用例层 | 位置 | 覆盖 |
|---|---|---|
| 权限矩阵（12 条 + 4 条认证补充） | `backend/src/test/java/.../security/PermissionMatrixTest.java` | 用**真实签发的 JWT** 走完整过滤器链，而非 `@WithMockUser` |
| 老人只读规则 | `.../security/ElderReadOnlyInterceptorTest.java` | GET 放行 / POST·PUT·DELETE 拦截 / `@AllowElderWrite` 放行 |
| 端到端 | `backend/sql/tools/e2e_auth.py` | 真实 HTTP 打 8080，40 项断言 |

M3 补齐了**角色矩阵管不到的另一半** —— 同一角色内部的数据归属：

| 用例层 | 位置 | 覆盖 |
|---|---|---|
| 归属校验矩阵 | `.../security/ElderOwnershipMatrixTest.java` | 38 条：越权 2006 / 角色 403 / 老人只读 403 / 订单闸门 409 / 脱敏出口 / 陪诊员 2007 / 绑定 2001·501 |
| 时间格式 | `.../config/JacksonDateTimeFormatTest.java` | 7 条：`LocalDateTime` 必须是 `yyyy-MM-dd HH:mm:ss` |
| 端到端 | `backend/sql/tools/e2e_user_profile.py` | 真实 HTTP 打 8080，**86 项断言**，脚本自带数据清理 |

M4 继续追加**订单状态机与相关方边界**：

| 用例层 | 位置 | 覆盖 |
|---|---|---|
| 订单归属与状态机矩阵 | `.../security/OrderAccessMatrixTest.java` | 51 条：角色门槛 403 / 资质双层拦截 2003 / 相关方 3004 / 跳级 3002 / 非本单陪诊员 4003 / 老人只读 403 / 三套脱敏口径 / 参数校验 |
| 订单服务单测 | `.../service/OrderServiceTest.java` | 48 条：费用规则、订单号生成、状态机流转、合规词表 |
| 端到端 | `backend/sql/tools/e2e_order.py` | 真实 HTTP 打 8080，**78 项断言**（含 50 线程并发抢单），脚本自带清理 |

> `mvn test` 当前 **243/243 全绿**。跑端到端前先按 `application-dev.yml` 起好
> MySQL 3306 与 Redis 6379，再把后端起在 **8080**。

### 测试约定（踩过坑，务必遵守）

1. **令牌必须用「实时密码版本」签发**，不要写死 `ver=0`。
   改密 / 管理员封禁会把 `pwd:version:{userId}` 递增且**永不过期**（登出**不会** —— F-01 起登出只按 `jti` 拉黑）；
   只要库里跑过一次改密 / 封禁，任何硬编码 `ver=0` 的用例都会拿到 **401（验票失败）而不是预期的 403**，现象极具迷惑性。
   统一走 `test/support/TestTokens.java`。
2. **纯 Mockito 单测须预热 MyBatis-Plus 的 lambda 缓存**（`test/support/MybatisLambdaCache.warmUp()`），
   否则 `LambdaUpdateWrapper.set(...)` 会抛 `can not find lambda cache for this entity`。
   这个问题只在「单独跑某一个纯单测类」时暴露，混在全量里跑会因为前面已有 `@SpringBootTest`
   建好缓存而**假绿**。判定方式：`mvn test -Dtest=A,B,C -DreuseForks=false -DforkCount=1`。
3. **端到端脚本必须清理它碰过的共享状态**（MySQL 行 + Redis 键）。
   MySQL 与 Redis 由端到端和集成测试共用，残留会让另一侧的用例无辜变红。

> M2 阶段业务接口尚未落地，因此提供了一组**只有角色门槛、没有业务逻辑**的探针接口
> `/api/common/perm-probe/**` 作为测试靶子；各业务模块完成后该控制器可整体删除。

---

## 六、核心业务规则

### 6.1 陪诊订单状态机（最重要）

```
待接单 PENDING ──► 已接单 ACCEPTED ──► 服务中 IN_SERVICE ──► 已完成 COMPLETED ──► 已评价 REVIEWED
     │                  │                   │                    │
     └──────────────────┴───────────────────┴────────────────────┘──► 已取消 CANCELLED
                                                                      （仅管理员纠纷处理可进入）

取消的两条路径（互不相同）：
  家属取消：仅 PENDING → CANCELLED
  管理员强制：PENDING / ACCEPTED / IN_SERVICE / COMPLETED → CANCELLED（M9 纠纷处理）
              PENDING / ACCEPTED / IN_SERVICE → COMPLETED（M9 纠纷处理）
  REVIEWED 为终态，无任何出边（管理员强制同样不可）。
```

**铁律：**

1. **禁止跳级**：`待接单` 不能直接变 `已完成`（返回 3002）。
2. **禁止回退**：`已接单` 不能退回 `待接单`（返回 3002）。
3. **终态不可再流转**：`已评价` / `已取消` 之后无法再变更（管理员强制终态除外）。
4. **仅管理员可强制改变终态**，且必须写 `admin_oper_log` 并通知双方。
5. 每次状态变更写入状态流转日志，异常时整体回滚。

状态取值（JSON 中传字符串枚举名）：

| 接口传值 | 中文 | 排序 |
|---|---|---|
| `PENDING` | 待接单 | 1 |
| `ACCEPTED` | 已接单 | 2 |
| `IN_SERVICE` | 服务中 | 3 |
| `COMPLETED` | 已完成 | 4 |
| `REVIEWED` | 已评价 | 5 |
| `CANCELLED` | 已取消 | 9 |

### 6.2 打卡节点

| 传值 | 中文 | 说明 |
|---|---|---|
| `DEPART` | 出发 | 陪诊员前往医院 |
| `ARRIVE` | 到院 | 到达医院 |
| `IN_CONSULT` | 就诊中 | 陪同就诊 |
| `TAKE_MEDICINE` | 取药 | 取药 / 缴费 |
| `LEAVE` | 离院 | 离开医院 |
| `FINISH` | 完成 | 送达并交接完成 |

约束：节点顺序不可逆（可跳过，不可回退）；同一订单同一节点只能打一次（4002）；坐标偏离订单地址超过阈值判为无效（4001）。

### 6.3 合规红线（所有接口共同遵守）

1. **不做诊断、不开药方**：药品字典只返回通用信息（名称、规格、通用说明），必须携带免责声明字段；接口文档与文案中禁止出现「建议服用」「推荐剂量」等表述。
2. **隐私最小化**：接口只返回必要字段。手机号返回脱敏串（`138****8888`）；身份证号返回脱敏串（`110101********4567`）；密码任何情况下不返回。
3. **日志脱敏**：服务端日志禁止打印身份证号、密码、完整手机号、完整地址门牌号。
4. **一期不做**：在线支付（改线上记账 + 线下结算）、地图导航（改文字地址 + 签到坐标）、IM 聊天（改站内信）。
   > **二期变更（2026-10-16）**：IM 聊天已按 [ADR-0011](../adr/0011-order-chat.md) 以「**按订单**的家属↔陪诊员聊天」形态放开（M13）——ELDER 只读、ADMIN 仲裁只读，仍不做自由加好友式 IM；在线支付与地图导航红线不变。聊天同样不做诊断、不开药方，合规词表照常拦截。

---

## 七、字段命名与数据约定

| 约定项 | 规则 | 示例 |
|---|---|---|
| 路径命名 | 全部小写，多单词用连字符；资源名用复数不用动词 | `/api/order/hall`、`/api/medication/plan` |
| 字段命名 | JSON 用 **小驼峰**，数据库用下划线 | `createTime` ↔ `create_time` |
| 枚举 | 传字符串大写枚举名，同时返回 `xxxLabel` 中文 | `"status": "PENDING"`, `"statusLabel": "待接单"` |
| 布尔字段 | 用 `is` / `has` 前缀 | `isAnonymous`、`hasComplaint` |
| 空值 | `null` 字段可省略（Jackson `non_null` 策略） | — |
| ID 传参 | 路径变量用 `{id}`，查询用 query，批量用 body 数组 | `/api/order/1001` |
| 日期区间查询 | `startDate` / `endDate`，闭区间 | `?startDate=2026-09-01&endDate=2026-09-30` |

### 通用分页查询字段命名

| 场景 | 参数名 |
|---|---|
| 按时间范围 | `startTime` / `endTime`（精确到秒）或 `startDate` / `endDate`（精确到天） |
| 按状态 | `status`（枚举名） |
| 按关键字 | `keyword`（模糊匹配姓名 / 手机号 / 订单号） |
| 按用户 | `elderId`、`familyId`、`companionId` |

---

## 八、通用接口

### 8.1 健康检查

`GET /api/health`　权限：**公开**

**响应**

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "application": "nianglin",
    "profiles": "dev",
    "javaVersion": "21.0.7",
    "serverTime": "2026-09-15 16:40:00",
    "status": "UP"
  }
}
```

**用途**：前端探活、健康检查。

---

## 九、文件上传约定

| 项目 | 约定 |
|---|---|
| 请求类型 | `multipart/form-data` |
| 字段名 | 统一 `file` |
| 单文件上限 | 10 MB（**`bizType=CHAT` 为 50 MB**，servlet 全局上限 50 MB，非聊天类型由代码层守住 10 MB 防线） |
| 单请求上限 | 52 MB |
| 允许类型 | `image/jpeg`、`image/png`、`image/webp`、`application/pdf`；**`bizType=CHAT` 另允许 `video/mp4`** |
| 返回 | `{ "fileId": "...", "url": "/uploads/xxx.jpg", "size": 102400 }` |
| 存储 | V3.8 起可切换（ADR-0024）：`oss`（默认，阿里云 OSS，对象一律 private）或 `local`（本地磁盘 `./uploads/{yyyyMM}/{uuid}.{ext}`）。**两种后端的对外 URL 形状完全一致**，历史数据无需迁移 |

⚠️ 上传接口必须校验文件类型与大小，禁止信任前端传来的 `Content-Type`，需读取文件头（magic bytes）二次确认。
⚠️ `bizType=CHAT` 仅 FAMILY / COMPANION 可用（聊天媒体消息专用，50MB）；ADMIN 调用返回 403（仲裁只读不因通用端点破防）。
⚠️ **OSS 模式下 `/uploads/**` 不再直接返回字节**：后端 302 到短期签名地址（`signed-url-ttl-seconds`，默认 600 秒）。
  前端与业务代码无感（仍拿 `/uploads/...` 渲染），但**不能把该 URL 当作永久直链**（写进对外物料 / 分享出去会过期）。
  需长期可访问的请走受控端点或业务接口重新获取。

---

## 十、部署与环境变量（安全基线）

> 2026-10 安全加固（`SEC-2026-10-18-001`，见 [安全评估报告](../security/安全评估报告-2026-10-18.md)）后，
> 以下变量在生产环境**必须显式注入**；缺失时应用**启动失败**，而不是静默回落到仓库内的开发默认值。
> 这是刻意取舍：宁可起不来，也不能带着「公开在仓库里的签名密钥 / AES 密钥 / 默认口令」跑起来。

| 环境变量 | 用途 | 缺失时 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | 激活配置 profile，生产设为 `prod` | 无 profile，生产数据源（MySQL/Redis）不加载 → 启动失败 |
| `JWT_SECRET` | JWT（HS256）签名密钥，≥ 32 字节 | 启动失败 |
| `ID_CARD_AES_KEY` | 身份证号 AES-256 派生密钥（≥ 16 字符，建议 ≥ 32 字节随机串） | 启动失败 |
| `DEFAULT_RESET_PASSWORD` | 管理员「重置密码」置入的默认口令 | 启动失败 |
| `MYSQL_PASSWORD` | 数据库口令 | 启动失败 |
| `REDIS_PASSWORD` | Redis 口令（生产不得留空） | 启动失败 |

- 共享配置 `application.yml` 对这些项**不留默认值**；开发 / 测试的兜底值只写在 `application-dev.yml`，
  且只有**显式激活 `dev`** 时才生效。
- 配套的接口契约变更见 [08-admin.md](./08-admin.md) §7（重置密码响应**不再回传**默认口令）。

---

## 十一、变更记录

| 版本 | 日期 | 变更内容 | 变更人 |
|---|---|---|---|
| v0.1.0 | 2026-09-15 | 骨架阶段初版：全局约定、错误码、10 份模块文档 | — |
| v0.2.0 | 2026-09-15 | M2（认证与多角色鉴权）、M3（用户与档案）落地：新增错误码 `2007`；权限矩阵补充「归属校验」层说明与实测结果；明确时间格式由 `JacksonConfig` 强制 | — |
| v0.3.0 | 2026-09-15 | M4（陪诊订单与状态机）落地：新增错误码 `3007`；权限矩阵细化订单行并标注「须为本单下单人 / 陪诊员」；补充 M4 测试落点、并发接单实测结论、纯单测 lambda 缓存预热约定 | — |
| v0.3.1 | 2026-09-15 | 修正 `2002` 说明（绑定冲突统一回 `2001` 防枚举，`2002` 为预留槽位）；补全 Token 载荷字段（`jti` / `ver`）与**登出会递增密码版本**这一行为（**已于 v0.3.2 变更**）；新增三条测试约定（实时密码版本 / lambda 缓存预热 / 端到端自清理） | — |
| v0.3.2 | 2026-09-19 | 登出语义由「按用户递增密码版本、全端下线」改为**按设备（`jti`）拉黑**（`AuthServiceImpl#logout`）；同步 §2.2 Token 规格、§2.5 参数 / 角色校验时序（补 ELDER 例外与正确错误码）、测试约定第 1 条与 `01-auth-user.md`；`pwd:version` 递增收敛为改密 / 管理员封禁 | — |
| v0.4.0 | 2026-10-16 | **M13 订单聊天（二期扩围，[ADR-0011](../adr/0011-order-chat.md)）**：新增 [11-order-chat.md](./11-order-chat.md)；7xxx 段扩至 7003-7009；权限矩阵加「订单聊天」行；§九上传约定加 `CHAT` 类型（50MB / mp4 / 仅 FAMILY·COMPANION）；§6.3 标注 IM 红线二期变更 | — |
| v0.5.0 | 2026-10-17 | **V3.1 履约保障**：新增错误码 `3008`（不可催单）/ `3009`（催单过于频繁）/ `3010`（不可改派）；`02-elder-family.md` §13 接单状态自助控制；`03-order.md` §11 催单、§12 履约详情、§3 大厅 `sortBy`；`08-admin.md` §14 风险计数、§15 风险列表、§16 改派；`07-message.md` 消息类型表补全（含 E4 三个遗漏项）；`OrderVO` 增五个履约只读字段 | — |
| v0.6.0 | 2026-10-18 | **安全加固（SEC-2026-10-18-001）**：生产 profile 与密钥类配置改为「无默认值、缺失即启动失败」（`SPRING_PROFILES_ACTIVE` / `JWT_SECRET` / `ID_CARD_AES_KEY` / `DEFAULT_RESET_PASSWORD` / `REDIS_PASSWORD`，见 §十）；`08-admin.md` §7 重置密码响应**不再回传**默认口令 | — |
| v0.7.0 | 2026-10-20 | **V3.3 – V3.6 四版迭代**（[总报告](../reports/V3.3-V3.6-iteration-summary.md)）：<br>· **V3.3 陪诊员工作台** —— 新增 `GET /api/statistics/companion/me`、`/me/trend`、`/me/profile`、`/me/income`（仅 `COMPANION`，仅本人；`companionId` 入参被忽略）；`09-statistics-export.md` 新增 §8<br>· **V3.4 智能调度** —— 新增 `GET /api/order/{id}/recommend-companions`（仅下单家属，他人 `3004`）；`GET /api/order/hall?sortBy=` 开放 `DISTANCE` / `TIME_MATCH`（`INCOME` 仍 `400`）；`03-order.md` 新增 §13<br>· **V3.5 运营驾驶舱** —— 新增 `GET /api/admin/operations/overview`、`/exceptions`、`/trend`、`/health`（仅 `ADMIN`）；`08-admin.md` 新增 §17 – §20<br>· **V3.6 数据闭环** —— 新增 `GET /api/admin/operations/gap`、`/effect`（仅 `ADMIN`）；`08-admin.md` 新增 §21 – §23；新增端点↔指标机器面 `metrics/endpoints.yml` 与双向校验<br>**四版均零新增错误码**（复用 `200` / `400` / `401` / `403` / `3004` / `9002`） | — |
| v0.8.0 | 2026-10-21 | **评审收口补漏**：<br>· **V3.6 兑现预写 spec** —— 实现 `GET /api/admin/metrics`（指标字典只读导出，仅 `ADMIN`；`08-admin.md` 新增 §24）<br>· **候选可解释性拆三段** —— `CompanionMatchVO` 新增 `mismatches`（该维度得 0 分的原因，如「超出服务半径」），`reasons` 收窄为「得分大于 0 的命中理由」，`notes`（降级说明）语义不变（`03-order.md` §13）<br>· 供给缺口 2 条指标的「统计范围」措辞与实现对齐（universe 明确为 `APPROVED + AVAILABLE`），口径值未变<br>**零新增错误码** | — |
| v0.9.0 | 2026-10-21 | **V3.7 家属智能助手**（[ADR-0020](../adr/0020-assistant-boundary-and-recommendation-guardrail.md)）：新增 `POST /api/assistant/chat`（仅 FAMILY）；新开 10xxx 错误码段（10001 / 10002 / 10003）；新增 `ai-service` 独立 Python 服务（LangChain + FastAPI，8081 端口） | — |
| v0.10.0 | 2026-11-02 | **V4 · P0-1 账号注销 + 个人数据导出**（[iteration-plan-v4.md](../plan/iteration-plan-v4.md) §6.1 / §6.2）：新增 `POST /api/user/deactivate`、`GET /api/user/data-export`（仅 FAMILY / COMPANION，仅本人）；新开 11xxx 错误码段（`11001` 存在进行中订单，`data` 带 `pendingOrderCount`）；权限矩阵补「注销 / 导出」两行；`BusinessException` 支持携带 `data` | — |
| v0.11.0 | 2026-11-03 | **V4 · P1-1 自助找回密码（阿里云短信通道）**：新增 `POST /api/auth/sms-code`、`POST /api/auth/forgot-password`（公开，`@AllowElderWrite`）；新增错误码 `1008`（验证码错误 / 过期 / 已使用）/ `1009`（频控超限）；`01-auth-user.md` 新增 §10 – §11；防枚举口径、频控窗口、验证码规则与 `pwd:version` 踢全端行为已写入契约 | — |
| v0.12.0 | 2026-11-13 | **找回密码去短信化**（[ADR-0021](../adr/0021-forgot-password-code-direct-return.md)）：`POST /api/auth/sms-code` 不再经短信通道下发，6 位验证码改为在 `data` 中明文回传（前端自动填充）；删除短信场景 `SmsScene.VERIFICATION` 与 `ALIYUN_SMS_TEMPLATE_CODE_VERIFICATION` 环境变量（漏服提醒 `missed-dose` 不变）；`01-auth-user.md` §10 响应体 / 同构口径 / 实现要点重写；错误码 `1008` / `1009` 语义与频控窗口不变 | — |
| v0.13.0 | 2026-11-28 | **服务 SKU 商品化**（[ADR-0025](../adr/0025-service-sku-packaging.md)）：新增 `GET /api/order/skus`（已登录）、`GET /api/order/quote`（仅 FAMILY）与 `GET /api/order/hall/config`（COMPANION）；`03-order.md` 新增 §二·补二；`POST /api/order` 请求体新增 `serviceSkuId`，`hospital` / `department` 由 `@NotBlank` 改为**服务端按 SKU 判定**（代办类无科室、`DELIVER_DOC` 无医院）；`OrderVO` 三套口径新增 `serviceType` / `serviceTypeLabel`；新增错误码 `3013`（SKU 不存在或已停用）；`3012` 文案由「到院 / 完成两个节点」改为「该 SKU 的必填节点集」，含义变宽但码值不变 | — |
