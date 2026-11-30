# 13 家属智能助手

> 覆盖模块：**M14 家属智能助手**
> 负责人：B（后端主力）+ A（前端主力）
> 归属迭代：V3.7（2026-10-21 开工）
> 前置依赖：M4 陪诊订单与状态机（候选推荐）　M3 用户与档案（老人绑定）　全局约定见 [README.md](./README.md)
> 状态：**后端 + Python 服务 + 前端页面已实现**（Java 单测 50 条 · Python 196 条（pytest 实跑口径）· 前端 19 条（assistant 两个测试文件静态 it 口径））
> 决策依据：[ADR-0020](../adr/0020-assistant-boundary-and-recommendation-guardrail.md) · 工程契约：[V3.7-assistant-spec.md](../spec/V3.7-assistant-spec.md)

> ⚠️ **本模块是项目里第一个也是唯一一个 AI 能力模块**。
> 它的能力边界不是「产品口味」，而是**合规要求** ——
> `docs/plan/iteration-plan.md` §60「AI 使用边界」把「订单智能推荐 / 陪诊员匹配」列在**谨慎使用**档，
> 把「疾病诊断 / 疾病预测 / 治疗建议 / 药物推荐 / 药物剂量调整 / 医疗风险诊断」列在**禁止**档。
> 本模块落在谨慎使用档，**不触碰**禁止档。

---

## 〇、本模块的安全边界（先读这一段）

### 0.1 三段式权限

| 层 | 由谁承担 | 回答的问题 | 失败码 |
|---|---|---|---|
| ① 认证 | `JwtAuthenticationFilter` | 你有没有登录 | HTTP `401` |
| ② 角色 | `@PreAuthorize("hasRole('FAMILY')")` | 你是什么角色 | HTTP `403` |
| ③ **归属** | `OrderService#detail` / `ElderService#detail` | **这一单 / 这个老人跟你有没有关系** | `3004` / `2006` |

第 ③ 层由**被复用的既有服务**承担，不另写一套：
`orderId` 传了但不是本人下的 → `OrderService#detail` 抛 `3004`；
`elderId` 传了但不是本人绑定的 → `ElderService#detail` 抛 `2006`。

> 📌 老人账号（ELDER）**完全没有**本模块的入口：
> 路由 `meta.roles: ['FAMILY']` + 服务端 `@PreAuthorize` + `meta.elderlyHidden: true` 三处一致。
> 老人只读是项目硬规则，助手是家属代问的工具。

### 0.2 能力边界：能答什么、必须拒答什么

| 类别 | 例子 | 行为 |
|---|---|---|
| ✅ 平台服务规则 | 下单流程、费用口径、取消规则、陪诊员资质与接单机制、评价与投诉入口、订单状态 | 正常回答，**必须给依据引用**（`sources`） |
| ✅ 解释推荐结果 | 「这几位陪诊员为什么合适」 | 只转述规则引擎已算好的 `reasons` / `mismatches` / `notes`，**不改排序、不改分** |
| ⛔ 医疗判断 | 诊断、病情严重程度、该吃什么药、剂量、疗效、要不要停药 | **固定拒答** + 引导线下就医（服务端拦截，不经大模型） |
| ⛔ 违规内容 | 辱骂、平台外交易 / 私下联系 | `10003` |

**为什么拒答在服务端做**：前端做就等于「前端隐藏按钮」那一类 —— 换个客户端（脚本、篡改过的 App）照样能拿到医疗建议。合规红线必须在**服务端**拦。

**输入护栏扫的不只是当前问句**：`history` 里的 **user 轮**同样逐条过输入护栏 —— 医疗意图命中即整体拒答（防止把医疗内容挪进历史、问句只写「继续」来绕过拒答），辱骂 / 引流词命中返回 `10003`。assistant 轮不扫（那是助手自己的输出，已经过输出护栏）。

### 0.3 三条硬边界

| # | 边界 | 违反后果 |
|---|---|---|
| B1 | **不改排序**：不得重排候选、不得改分、不得补充 `CompanionMatchVO` 之外的事实 | 违反 ADR-0016「不允许出现没有理由的分数」 |
| B2 | **不建订单**：只回填前端下单草稿，提交由用户在下单流程确认 | `PENDING` 订单会出现在陪诊员大厅，污染真实供给 |
| B3 | **不碰医疗** | 违反 `AGENTS.md` §0.1-1 与 `docs/plan/iteration-plan.md` §61.3 |

### 0.4 令牌与数据流向

```
浏览器 ──Bearer JWT──► Java 门面 ──自包含 payload──► Python 服务
                          │                            │
                          │                            └─ 不查库、不调 Java、
                          │                               不持有任何令牌
                          └─ Redis 限流计数
```

- **Python 服务不持有用户令牌**：门面把令牌解析成 `userId` / 上下文后，只传业务字段过去。
  避免令牌在第二个服务里二次流转（隐私最小化）。
- **对话历史不落库**：历史由浏览器 `sessionStorage` 保存，随请求带上；后端不建会话表、不落库。
  本版**无数据库迁移**。

---

### 0.5 三份共享合规资产

合规红线在代码层只有一个落点，且**Java 与 Python 读同一份文件**：

| 文件 | 内容 | Java 侧 | Python 侧 |
|---|---|---|---|
| `backend/src/main/resources/compliance/medical-advice-words.txt` | 医疗建议禁用词（17 词） | `ComplianceCheckUtil` | `app/paths.py` |
| `backend/src/main/resources/compliance/sensitive-words.txt` | 辱骂 / 违规引流词（14 词） | `SensitiveWordUtil` | `app/paths.py` |
| `backend/src/main/resources/compliance/refusal-template.txt` | 固定拒答模板 | `ComplianceCheckUtil#refusalTemplate()` | `app/guard.py` |

- **读不到 / 读空 / 读错 → 两侧都启动失败**（词表读空 = 护栏静默失效 = 所有医疗回答放行）。
- 拒答模板也共享，是因为**它本身不得含任何禁用词** —— 两侧各写一份，早晚有一侧把自己拦下。
- 生产部署时把**同一份文件**挂给两个服务。

---

## 一、数据模型

### 1.1 请求（`AssistantChatDTO`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `question` | String | ✓ | 家属的问题，最长 500 字符 |
| `history` | List\<AssistantHistoryTurn\> | | 历史消息，最多 **12 条**（1 轮 = user 1 条 + assistant 1 条 = 2 条；6 轮 = 12 条） |
| `orderId` | Long | | 当前订单 ID；给了则装配该单上下文与候选陪诊员 |
| `elderId` | Long | | 就诊老人档案 ID；给了则校验归属。**预留字段**：当前前端不传（单老人场景由后端装配的老人列表自动补 `elderId`），传入时后端仅做归属校验 |

`AssistantHistoryTurn`：`role`（`user` / `assistant`，≤20 字符）、`content`（≤1000 字符）。

> ⚠️ **没有 `userId` 字段**：身份一律取自令牌。带 `userId` 等于允许家属以别人的名义提问，
> 而提问会带出该家属的老人列表与订单摘要。同一纪律见 `03-order.md` 的 `familyId` 说明。

### 1.2 响应（`AssistantChatVO`）

| 字段 | 类型 | 说明 |
|---|---|---|
| `answer` | String | 自然语言回答（**已过合规输出护栏**） |
| `intent` | String | 命中的意图，见下表 |
| `actions` | List\<AssistantActionVO\> | 结构化动作 |
| `sources` | List\<String\> | **答案的依据引用**，如 `docs/api/03-order.md §13` |
| `degraded` | Boolean | 是否走了降级路径（**给的是标准答案原文，而不是大模型生成的答案**）——见下方 §三 说明 |

`intent` 取值：

| 值 | 含义 |
|---|---|
| `FAQ_PLATFORM` | 命中平台规则问答 |
| `RECOMMEND_COMPANION` | 推荐陪诊员 / 解释候选 |
| `ORDER_STATUS` | 订单状态与进度 |
| `REFUSE_MEDICAL` | 医疗类提问，已固定拒答 |
| `UNKNOWN` | 没听懂，返回澄清话术 |

`AssistantActionVO`：

| 字段 | 类型 | 说明 |
|---|---|---|
| `type` | String | `FILL_ORDER_DRAFT` / `NAVIGATE` |
| `payload` | Object | 动作参数，**只含助手确实抽取到的字段** |

`FILL_ORDER_DRAFT` 的 payload 键：`elderId` / `elderName` / `hospital` / `department` / `visitTime`。
`elderId` **只在当前家属恰好只有一位绑定老人时**才带（多位时由用户选，猜错人比不填更糟）。

---

## 二、接口列表

| # | 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|---|
| 1 | `POST` | `/api/assistant/chat` | **FAMILY** | 智能助手问答 |

---

## 三、接口详情

### 3.1 智能助手问答

`POST /api/assistant/chat`　权限：**FAMILY**（ELDER / COMPANION / ADMIN 一律 `403`）

#### 请求参数

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `question` | String | 是 | 家属的问题，≤500 字符 |
| `history` | Array | 否 | 历史消息，≤**12 条**（6 轮）；只透传不落库 |
| `orderId` | Long | 否 | 当前订单 ID |
| `elderId` | Long | 否 | 就诊老人档案 ID。**预留字段**：当前前端不传，传入时仅做归属校验（非本人绑定老人 → `2006`） |

```json
{
  "question": "下周三去省人民医院心内科，帮我看看有没有合适的陪诊员",
  "history": [
    { "role": "user", "content": "陪诊费多少钱" },
    { "role": "assistant", "content": "服务费按服务类型基础价加时段加价算，下单页会实时报价。" }
  ],
  "orderId": 1001,
  "elderId": 401
}
```

#### 响应

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "answer": "按你的就诊信息，推荐了以下陪诊员（推荐仅供参考，最终由陪诊员本人确认接单）：\n\n1. 李*军 —— 匹配度 86 分\n   命中理由：同服务区域；服务过该科室 12 单\n   降级说明：未填写坐标，距离维度记 0",
    "intent": "RECOMMEND_COMPANION",
    "actions": [
      {
        "type": "FILL_ORDER_DRAFT",
        "payload": {
          "elderId": 401,
          "elderName": "张*",
          "hospital": "海南省人民医院",
          "department": "心血管内科",
          "visitTime": "2026-10-28 09:30:00"
        }
      },
      { "type": "NAVIGATE", "payload": { "path": "/family/order/step2" } }
    ],
    "sources": [
      "docs/api/03-order.md §13",
      "docs/api/03-order.md §1"
    ],
    "degraded": false
  }
}
```

| 字段 | 说明 |
|---|---|
| `answer` | 回答正文。`answer` 里的换行是有意义的（候选的三段式结构靠换行分段） |
| `sources` | **必须非空**（`FAQ_PLATFORM` / `RECOMMEND_COMPANION` / `ORDER_STATUS` 三类）。没有依据的回答在评审现场站不住 |
| `degraded` | `true` = 这条回答是**标准答案原文**，不是大模型生成的。**注意**：`REFUSE_MEDICAL` 与 `UNKNOWN` 的 `degraded` 是 `false` —— 拒答与澄清是**正确路径**，不是降级 |
| `actions` | 命中 `FILL_ORDER_DRAFT` 时前端展示「已为你填好下单信息」卡片；**用户点按钮后**才写草稿并跳转 |

#### `degraded` 的确切语义（v1.0.1 澄清）

`degraded` 描述的是**这条回答的来源**，不是**平台的状态**：

| `degraded` | 含义 | 两种成因 |
|---|---|---|
| `false` | 走了正常路径 | ① 大模型生成 ② `REFUSE_MEDICAL` 固定拒答 ③ `UNKNOWN` 固定澄清话术 ④ 推荐类无候选时的确定性引导 |
| `true` | 给的是**标准答案原文** | ① **未接入大模型**（`LLM_BASE_URL` / `LLM_MODEL` 没配） ② **大模型调用失败**（超时 / 报错） ③ **Python 助手服务不可用**，Java 门面走本地 FAQ 兜底 |

> ⚠️ **前端文案只描述事实、不描述原因**（「以下为平台标准答案原文」）。
> 原因写成「未接入大模型」会在**成因 ③**下说错 —— 家属看到的是「平台没接大模型」，
> 而真实情况是「助手服务暂时不可用」。这两种情况对家属的意义完全不同。

#### 错误场景

| code | 触发条件 |
|---|---|
| `400` | `question` 为空 / 超长；`history` 超 6 轮；历史项字段非法 |
| `401` | 未登录 |
| `403` | 非 FAMILY 角色（ELDER / COMPANION / ADMIN） |
| `10001` | 提问过于频繁（超过 `nianglin.assistant.rate-limit-per-minute`，默认每分钟 10 次） |
| `10002` | 助手服务不可用**且**本地 FAQ 兜底也失败 |
| `10003` | 问题内容命中辱骂 / 违规引流词 |
| `2006` | `elderId` 不是当前家属绑定的老人 |
| `3004` | `orderId` 不是当前家属下的订单 |

#### 实现要点

- **候选陪诊员原样取自** `GET /api/order/{id}/recommend-companions`（`OrderRecommendVO`），
  **零改造、零重算**。本模块**不重排、不改分、不补充**任何字段。
- **`notes` 必须原样转述**。陪诊员坐标目前全是空（ADR-0016「待观察」），
  所以距离维度对所有候选人恒为 0，`notes` 里会出现「未填写坐标，距离维度记 0」。
  把它说成「距离近」就是 ADR-0016 明令禁止的那类错误 —— 单测锁死了这条。
- **降级路径**：Python 服务不可用时，Java 门面本地读**同一份** FAQ 文件回答，
  `degraded = true`。**Python 挂了助手不会整体不可用。**
- **限流**：Redis 按分钟分桶计数。**Redis 不可用时放行** —— 限流是成本保护措施，
  不是安全边界；Redis 挂了不该让助手整体不可用。
- **`answer` 必须过输出护栏**：命中医疗建议类禁用词 → 整段替换为固定拒答模板；
  命中「已指派 / 已分配 / 自动派单」→ 词语级纠正并追加免责句。
  **本地兜底路径同样要过这道护栏**（Java 侧 `AssistantServiceImpl#guardAnswer`）——
  否则「Python 挂了就没人管」恰好成了绕过护栏的路径。

---

## 四、与前端页面的对应

| 前端 | 位置 | 说明 |
|---|---|---|
| API 封装 | `frontend/src/api/assistant.js` | `chatAssistant(payload)`，**按请求覆写超时 60s**（不改 `request.js` 的全局 15s） |
| 页面 | `frontend/src/views/family/assistant.vue` | 独立页面；顶部常驻免责声明，每条回答下方再带一行 |
| 路由 | `/family/assistant` | `roles: ['FAMILY']` · `module: 'M14'` · `code: 'M-33'` · `elderlyHidden: true` |
| 入口 1 | 家属工作台快捷入口 | 6 格中的第 6 格 |
| 入口 2 | 订单详情页「问助手」 | 带上 `?orderId=`，助手才能解释这一单的候选 |

**助手永不自动下单**：`FILL_ORDER_DRAFT` 只把值填进 `orderDraft` store，
提交由用户在下单三步流程里确认。

---

## 五、已知限制（一期）

1. **推荐是订单锚定的**。`MatchTarget` 的七个字段（`orderId` / `regionCode` / `address` /
   `visitTime` / `longitude` / `latitude` / `department`）全部来自订单 ——
   没有订单就没有科室、没有就诊时间、没有坐标、没有区域码，**五维里塌陷四维**。
   所以「还没下单就想看陪诊员」这件事，本版**不支持**，助手会引导用户先成单。
2. **家属端没有可浏览的陪诊员列表**。`/api/order/hall` 是陪诊员专属，
   家属能看到的陪诊员信息只有订单维度的 Top N 候选与单个公开资料页。
3. **距离维度当前恒为 0**。陪诊员坐标全是空（结构化列刚加，还没数据），
   这是**如实反映「现在没有距离数据」**，不是缺陷。等陪诊员开始填坐标，排序自动生效。
4. **FAQ 时效性靠人工维护**。FAQ 逐条标注了依据引用（`source` + `anchor`），
   并由 `tools/check_faq_anchors.py` 校验锚点真实存在 —— 但**只校验标题行**，
   标题下的正文数字（如服务费 128.00）不在校验范围内。
5. **限流阈值 10 次/分钟是拍板值**，无真实流量数据支撑。
6. **助手不查库**，工具数据是本次请求的快照。
7. **降级模式下回答是 FAQ 原文**，不做口语化润色 —— 读起来像文档而不是聊天。
8. **未接模型时不报错**。`LLM_BASE_URL` 没配是**正常模式**（基础模式），
   不是故障；但也意味着演示时看不到大模型的措辞能力。
9. **Java 本地兜底的检索弱于 Python 侧**：只做「关键词命中个数」的最大值比较
   （没有 2-gram 重叠），兜底命中的 `intent` 恒为 `FAQ_PLATFORM`（不区分
   订单 / 推荐类）。这是降级路径的有意取舍 —— 不引入第二套需要同步维护的检索逻辑。

---

## 六、变更记录

| 版本 | 日期 | 变更内容 | 变更人 |
|---|---|---|---|
| v1.0.3 | 2026-10-25 | **功能补全与工程收口**（审计收口第二批）：<br>· FAQ 扩至 **35 条**：新增 elder-health 5 条（健康概览 / 时间线 / 用药三桶 / 首页摘要 / 数据来源），问法池同步补 25 条手写问法（门禁全绿）<br>· 费用条目补追问关键词（周末 / 夜间 / 节假日 / 晚上）——「那周末呢？」不再掉 UNKNOWN。⚠️ 曾设计「UNKNOWN 时带上下文重试检索」，推演发现 keyword 权重（3.0）恒大于阈值（2.0）使重试路径数学上不可达，**改用关键词方案**（推演记录见 `app/service.py::_classify` docstring）<br>· 移动端补引导问题按钮（此前仅 Desktop 有）<br>· 新增演示前自检 `python -m app.selfcheck`（合规资产 / FAQ / LLM 配置；`--llm` 实测连通）<br>· Python 侧 `ChatRequest` 补长度上限（与 Java DTO 同口径）<br>· requirements.txt 标注测试依赖；README 快速开始补自检命令 | — |
| v1.0.2 | 2026-10-25 | **护栏加固与契约收口**（审计收口）：<br>· **输入护栏覆盖 history**：user 轮逐条过输入护栏，医疗意图命中即整体拒答、辱骂词命中 `10003` —— 堵住「医疗内容挪进历史绕过拒答」的绕过面<br>· `FILL_ORDER_DRAFT` payload 键清单与示例**删去 `address`**（抽取器从不产出该键，文档笔误）<br>· `elderId` 标注为**预留字段**（当前前端不传，传入仅做归属校验）<br>· 已知限制补第 9 条：Java 本地兜底检索弱于 Python 侧（纯关键词计数、`intent` 恒 `FAQ_PLATFORM`） | — |
| v1.0.1 | 2026-10-21 | **评审收口**（详见 [评审报告](../review/2026-10-21-v3.7-assistant.md)）：<br>· 澄清 `degraded` 语义 —— 它描述**回答来源**不是**平台状态**，并列出三种成因（前端文案同步改为只描述事实）<br>· `UNKNOWN` **不经大模型**（固定澄清话术）、推荐类无候选**不走模型**（确定性引导）—— 此前模型会拿着「没命中任何 FAQ」的事实**硬编一个答案**（实测编出五步下单流程，且 `sources` 为空）<br>· 输出护栏新增**距离措辞**拦截：「离得近 / 就在附近 / 距离近」→ 纠正为「距离维度无法计算（陪诊员尚未填写坐标）」。此前该纪律只写在 prompt 里，**代码层零兜底** —— 模型偶尔不遵守就会把「算不出来」说成「很近」<br>· `FILL_ORDER_DRAFT` 只在问题里**真的抽到**医院 / 科室 / 就诊时间时产出（`elderId` 是会话上下文自动补的，不算）<br>· 草稿里的 `visitTime` **不再凭空补 `09:00:00`** —— 只找到日期没找到时刻时留空，让家属在确认页自己补（对齐「payload 只含助手确实抽取到的字段」）<br>· 回答统一去除 Markdown 标记（前端是纯文本渲染，不解析 Markdown）<br>· Java 本地兜底路径**同样过派单措辞护栏**（此前只做医疗词表整段替换）<br>· FAQ 关键词覆盖补齐：引入 179 条**大模型生成的模拟问法**池，召回率 34.4% → **97.2%**；⚠️ 问法是**模拟数据不是真实用户数据**，PRD 风险第 5 条据此**保持未关闭** | — |
| v1.0.0 | 2026-10-21 | V3.7 首版：新增 `POST /api/assistant/chat`（仅 FAMILY）；新开 10xxx 错误码段（`10001` / `10002` / `10003`）；独立 `ai-service` Python 服务（LangChain + FastAPI，8081）；合规词表抽出为 Java / Python 共享资源文件 | — |
