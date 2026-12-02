# 02 用户与档案

> 覆盖模块：**M3 用户与档案管理**
> 负责人：B（后端）+ D（数据库）
> 归属迭代：W2–W5 开发，W13 补资质审核
> 实现状态：**后端已交付并通过实测**（144 条单元/集成测试 + 86 项端到端断言全绿）
> 全局约定见 [README.md](./README.md)

---

## 〇、本模块的安全边界：角色管不到的那一层

M2 解决的是「**你是什么角色**」，本模块真正要解决的是「**这份数据是不是你的**」。

家属 A 和家属 B 的角色完全相同，都是 `FAMILY`，`@PreAuthorize("hasRole('FAMILY')")`
对两人一视同仁。如果只加角色注解，家属 A 拿自己的令牌请求 `/api/user/elder/402`
（家属 B 的老人）就会被放行 —— 这是一个**角色注解在原理上无法表达**的漏洞。

因此本模块的安全链条是三段式，缺一段都不成立：

| 层 | 承担者 | 回答的问题 | 失败返回 |
|---|---|---|---|
| 认证 | `JwtAuthenticationFilter` | 有没有身份 | HTTP 401 |
| 角色 | `@PreAuthorize` + `SecurityConfig` | 是不是家属 / 陪诊员 / 管理员 | HTTP 403 |
| **归属** | **`ElderService.requireAccessible` / `requireOwnedByFamily`** | **这份档案是不是你的** | **2006** |

**准入规则（写死在 Service，不看注解）：**

| 角色 | 读档案 | 写档案 |
|---|---|---|
| FAMILY | 仅**有效绑定**（`status=BOUND`）到自己名下的 | 仅**有效绑定**到自己名下的 |
| ELDER | 仅 `user_id` 等于自己用户 ID 的那条 | 一律拒绝 |
| ADMIN | **任意档案**（纠纷处理需要） | **不通过本模块接口写**（走 M9 后台并留 `admin_oper_log`） |
| COMPANION | 拒绝（403） | 拒绝（403） |

> ⚠️ 写操作的归属校验**特意不给 ADMIN 开后门**。管理员要改档案走管理后台，
> 那里有操作日志；让管理员借用家属接口改数据，等于把「谁改的」这条审计线索抹掉。

---

## 一、数据模型

### 1.1 ElderVO（老人档案）

**同一个 VO，列表与详情是两套口径**（`ElderVO.ofList` / `ElderVO.ofDetail`）：

| 字段 | 类型 | 列表 | 详情 | 说明 |
|---|:--:|:--:|:--:|---|
| `id` | Long | ✓ | ✓ | 档案 ID |
| `name` | String | `张*海` | **全名** `张德海` | 列表脱敏，详情给全名 |
| `gender` | String | ✓ | ✓ | `MALE` / `FEMALE` |
| `genderLabel` | String | ✓ | ✓ | 中文，如「男」 |
| `age` | Integer | ✓ | ✓ | **由出生日期实时计算，不落库**（避免跨年失效） |
| `birthDate` | String | ✓ | ✓ | `yyyy-MM-dd` |
| `idCard` | String | ✗ | ✓ | 脱敏串 `460101********0011`，**永不返回密文或明文** |
| `phone` | String | `139****0001` | 同左 | 脱敏 |
| `address` | String | ✗ | ✓ | 门牌号打码为 `***` |
| `emergencyContact` | String | ✓ | ✓ | 紧急联系人姓名 |
| `emergencyPhone` | String | ✗ | ✓ | 脱敏 |
| `medicalHistory` | String | ✗ | ✓ | 病史备注（**仅记录，不做诊断、不给用药建议**） |
| `allergyHistory` | String | ✗ | ✓ | 过敏史备注（仅记录） |
| `mobilityLevel` | String | ✗ | ✓ | `SELF` / `ASSIST` / `WHEELCHAIR` |
| `mobilityLevelLabel` | String | ✗ | ✓ | 中文，如「需搀扶」 |
| `favoriteHospital` | String | ✓ | ✓ | 常去医院 |
| `bindStatus` | String | ✓ | ✓ | `BOUND` / `UNBOUND` |
| `bindStatusLabel` | String | ✓ | ✓ | 中文，如「已绑定」 |
| `relation` | String | ✗ | ✓ | **当前登录家属**与该老人的关系中文，如「儿子」 |
| `createTime` | String | ✓ | ✓ | `yyyy-MM-dd HH:mm:ss` |

> **为什么列表和详情口径必须不一样**：列表页一次展示十几个老人，姓名被旁边人扫到是常态；
> 而详情页是家属主动点开自己家人的档案，「张*海」和「张*河」分不清会让页面直接没法用。
> 所以不是「越严越好」，而是**按场景给到刚刚够用的信息**。
>
> **未赋值的字段不是返回 `null`，而是整个消失**（全局 Jackson `non_null` 策略）。
> 前端按「字段不存在」判断即可，不需要区分「没权限看」和「本来就没填」。

### 1.2 CompanionProfileVO（陪诊员资料）

| 字段 | 类型 | 公开资料是否返回 | 说明 |
|---|:--:|:--:|---|
| `id` | Long | ✓ | **陪诊员用户 ID**（见下方警告） |
| `realName` | String | ✓ | **脱敏**，如「李*军」 |
| `serviceArea` | String | ✓ | 服务区域 |
| `availableTime` | String | ✓ | 可服务时段 |
| `auditStatus` | String | ✓ | 仅 `APPROVED` 的资料才会被返回 |
| `auditStatusLabel` | String | ✓ | 中文 |
| `workStatus` | String | ✓ | `AVAILABLE` / `REST` |
| `workStatusLabel` | String | ✓ | 中文，如「可接单」 |
| `score` | String | ✓ | **两位小数字符串**（`"4.00"`），避免 JS 浮点误差；无评分为 `null` 而非 `"0.00"` |
| `orderCount` | Integer | ✓ | 累计已完成订单数 |
| `idCard` | String | ✗ | 不返回 |
| `phone` | String | ✗ | 不返回 |
| `certificates` | Array | ✗ | 不返回（仅审核流程内部使用） |
| `rejectReason` | String | ✗ | 不返回（见 §5） |

> ⚠️ **`id` 是「用户 ID」，不是 `companion_profile` 表的主键。**
> 库里实测：`companion_profile.id` 是 601~630，`user_id` 是 301~330，两者不相等。
> 业务上真正被引用的键是 **用户 ID** —— `companion_order.companion_id`、评价、站内信
> 全部指向 `sys_user.id`。所以公开资料接口取的是 `userId`；
> 若用主键（601）当参数查，会得到 `2007`（这正是期望的失败方式）。

### 1.3 CompanionApplicationVO（我的申请状态）

| 字段 | 类型 | 说明 |
|---|---|---|
| `applicationId` | Long | `companion_audit_record.id` |
| `auditStatus` | String | `PENDING` / `APPROVED` / `REJECTED` |
| `auditStatusLabel` | String | 中文 |
| `rejectReason` | String | **仅 `REJECTED` 时返回**；其余状态即使库里有残留原因也不下发 |
| `submitTime` | String | `yyyy-MM-dd HH:mm:ss` |
| `auditTime` | String | 未审核时为 `null`（字段消失） |

### 1.4 枚举取值总表

| 枚举 | 取值 | 中文 |
|---|---|---|
| 性别 | `MALE` / `FEMALE` | 男 / 女 |
| 绑定状态 | `BOUND` / `UNBOUND` | 已绑定 / 未绑定 |
| 关系 | `SON` / `DAUGHTER` / `RELATIVE` / `OTHER` | 儿子 / 女儿 / 亲属 / 其他 |
| 绑定方式 | `PHONE` / `INVITE_CODE` / `CREATE` | 手机号 / 邀请码 / 家属代建档 |
| 行动能力 | `SELF` / `ASSIST` / `WHEELCHAIR` | 自理 / 需搀扶 / 轮椅 |
| 审核状态 | `PENDING` / `APPROVED` / `REJECTED` | 待审核 / 已通过 / 已驳回 |
| 接单状态 | `AVAILABLE` / `REST` | 可接单 / 休息中 |

> **枚举一律只接受大写枚举名**，传 `"male"` 返回 `400`（`normalizeEnum` 不做大小写宽容）。
> `CREATE` 只出现在数据库列里，**不能作为入参** —— 它由「家属代建档」流程内部写入。

---

## 二、接口列表

| # | 方法 | 路径 | 权限（除角色外还要过归属校验） | 说明 |
|---|---|---|---|---|
| 1 | GET | `/api/user/profile` | 已登录 | 获取当前用户资料 |
| 2 | PUT | `/api/user/profile` | 已登录（**ELDER → 403**） | 更新当前用户资料 |
| 3 | POST | `/api/user/companion/apply` | 已登录（**ELDER → 403**） | 提交陪诊员资质申请 |
| 4 | GET | `/api/user/companion/application` | 已登录 | 查询自己的资质申请状态 |
| 5 | GET | `/api/user/companion/{id}` | 已登录 | 陪诊员公开资料（`{id}` 传**用户 ID**） |
| 6 | GET | `/api/user/elder` | **FAMILY** | 老人档案列表 |
| 7 | POST | `/api/user/elder` | **FAMILY** | 新增老人档案（建档即绑定） |
| 8 | GET | `/api/user/elder/{id}` | FAMILY（绑定人）/ ADMIN / ELDER（本人） | 老人档案详情 |
| 9 | PUT | `/api/user/elder/{id}` | FAMILY（绑定人） | 修改老人档案（局部更新） |
| 10 | DELETE | `/api/user/elder/{id}` | FAMILY（绑定人） | 删除老人档案（逻辑删除） |
| 11 | POST | `/api/user/elder/bind` | **FAMILY** | 绑定已存在的老人账号 |
| 12 | DELETE | `/api/user/elder/{id}/bind` | FAMILY（绑定人） | 解绑 |
| 13 | PUT | `/api/user/companion/work-status` | **COMPANION** | 切换接单状态（V3.1 · T0） |
| 14 | GET | `/api/user/elder/{elderId}/favorite-companions` | FAMILY（绑定人） | 常用陪诊员名单（V3.9 · `affinity` 维度的数据源） |
| 15 | POST | `/api/user/elder/{elderId}/favorite-companions` | FAMILY（绑定人） | 收藏 / 指定常用陪诊员（幂等） |
| 16 | DELETE | `/api/user/elder/{elderId}/favorite-companions/{companionId}` | FAMILY（绑定人） | 取消收藏（幂等） |

> 「**ELDER → 403**」不是角色注解拦的，而是 `ElderReadOnlyInterceptor` ——
> 老人账号只读规则对所有非 GET 请求一律生效，写新接口时**不需要**为它单独加判断。

---

## 1. 获取当前用户资料

`GET /api/user/profile`　权限：已登录

### 响应

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "id": 101,
    "username": "fam001",
    "nickname": "家属01",
    "role": "FAMILY",
    "roleLabel": "家属",
    "phone": "138****0001",
    "avatar": null,
    "createTime": "2026-08-20 09:00:00"
  }
}
```

> 密码与身份证号**不在返回范围内**（端到端断言直接检查响应原文里不含这两个字段名）。

---

## 2. 更新当前用户资料

`PUT /api/user/profile`　权限：已登录

### 请求体

| 字段 | 类型 | 必填 | 约束 | 说明 |
|---|---|---|---|---|
| `nickname` | String | 否 | 2–20 字符 | 昵称 |
| `avatar` | String | 否 | URL | 头像地址 |

> 手机号、密码不通过本接口修改（手机号走绑定流程，密码走 `/api/auth/password`）。

### 响应

```json
{ "code": 200, "message": "保存成功", "data": null }
```

### 错误场景

| HTTP | code | 场景 |
|---|---|---|
| 403 | 403 | 老人账号（ELDER）调用 —— 「老人账号为只读模式，该操作请由家属代为完成」 |

### 实现要点

- 日志**只记录用户 ID 与被修改的字段名**，不记录昵称等具体值。
- Service 方法签名不接收 `userId` 参数，从 `SecurityUtils.currentUser()` 取，
  从根上杜绝「前端传 userId 越权改别人资料」。

---

## 3. 提交陪诊员资质申请

`POST /api/user/companion/apply`　权限：已登录（任意角色均可申请）

### 请求体

| 字段 | 类型 | 必填 | 约束 | 说明 |
|---|---|---|---|---|
| `realName` | String | ✓ | 2–20 字符 | 真实姓名 |
| `idCard` | String | ✓ | 18 位 | 身份证号（**AES-256-GCM 加密存储**） |
| `serviceArea` | String | ✓ | ≤ 100 字符 | 服务区域 |
| `availableTime` | String | ✓ | ≤ 100 字符 | 可服务时段 |
| `certificates` | Array | ✓ | **至少 1 项，每项 `name` 与 `url` 均校验** | 证件材料 `[{ name, url }]` |
| `healthCertExpire` | String | 否 | 日期 `YYYY-MM-DD`，不得早于今天（`@FutureOrPresent`） | 健康证有效期（V5 · C1）：过期后接单链路返回 `2011`；留空表示未补录，校验对空值放行 |
| `remark` | String | 否 | ≤ 200 字符 | 补充说明 |

### 响应

```json
{
  "code": 200,
  "message": "提交成功，请等待管理员审核",
  "data": { "applicationId": 501, "auditStatus": "PENDING", "auditStatusLabel": "待审核" }
}
```

### 错误场景

| code | 场景 |
|---|---|
| 400 | 证件材料为空或某一项缺少 `name` / `url` |
| 400 | 身份证号格式不正确 |
| 400 | **已有待审核申请**（不允许重复提交） |
| 400 | **已通过审核**（无需再申请） |
| 403 | 老人账号调用 |

### 实现要点

- **一次申请写两张表，同一事务**：
  - `companion_audit_record` —— 申请**流水**，每次提交新增一条，保留完整历史；
  - `companion_profile` —— 当前**快照**，一个账号一行（`audit_status` + `work_status`），
    列表/公开资料读它，避免每次 JOIN 流水表找最新一条。
- 提交后 `companion_profile.work_status` 置为 `REST` —— **未通过审核不解锁接单**。
- 被驳回后再次提交：**复用快照行**并清空上一轮的 `reject_reason`，不堆垃圾行。
- 提交申请**不改变 `sys_user.role`**，只有审核通过才升级为 `COMPANION`。
- 证件清单以 **JSON 列**写入（`JSON_VALID` 实测为 1），序列化异常时**不把证件内容写进异常信息**。

---

## 4. 查询自己的资质申请状态

`GET /api/user/companion/application`　权限：已登录

### 响应（已驳回）

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "applicationId": 501,
    "auditStatus": "REJECTED",
    "auditStatusLabel": "已驳回",
    "rejectReason": "身份证照片不清晰，请重新上传",
    "submitTime": "2026-09-10 09:00:00",
    "auditTime": "2026-09-11 14:30:00"
  }
}
```

无申请记录时 `data` 为 `null`（不是空对象）—— 前端判空更省事。

> 该账号从未申请过时，`data` 为 `null` 而不是 `{"auditStatus": null}`，
> 前端用一次 `if (!data)` 就能区分「没申请过」和「申请中」。

---

## 5. 陪诊员公开资料

`GET /api/user/companion/{id}`　权限：已登录

> `{id}` 是**陪诊员用户 ID**（如 301），不是 `companion_profile` 主键（601）。

### 响应

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "id": 301,
    "realName": "李*军",
    "serviceArea": "海口市美兰区",
    "availableTime": "周一至周五 08:00-18:00",
    "auditStatus": "APPROVED",
    "auditStatusLabel": "已通过",
    "workStatus": "AVAILABLE",
    "workStatusLabel": "可接单",
    "score": "4.00",
    "orderCount": 37
  }
}
```

### 错误场景

| code | 场景 |
|---|---|
| 2007 | 陪诊员不存在**或尚未通过审核** |

> ⚠️ 本接口**不返回**身份证号、联系电话、证件图片 URL、驳回原因。
>
> **驳回原因为什么不返回**：它是给申请人的私人反馈，通过 §4 给本人看就够了。
> 挂到「任意登录用户都能访问」的公开资料上属于信息泄露。
> 虽然 §1.2 的字段表里列了 `rejectReason`（描述 VO 的容量），但公开接口的实现
> 从不给它赋值 —— **字段表描述的是 VO 能装什么，不是每个接口都会装满**。
>
> **未通过审核的陪诊员一律 2007**：不区分「不存在」与「没通过」，
> 避免用错误码反查询某人的审核结果。

---

## 6. 老人档案列表

`GET /api/user/elder`　权限：**FAMILY**（陪诊员与老人均 403）

### 请求参数（分页 + 筛选）

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `page` / `size` | Integer | 否 | 分页，见全局约定 |
| `keyword` | String | 否 | 按**姓名**模糊搜索 |
| `bindStatus` | String | 否 | `BOUND` / `UNBOUND`（见下方已知限制） |

### 响应

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "total": 1,
    "page": 1,
    "size": 10,
    "pages": 1,
    "records": [
      {
        "id": 401,
        "name": "张*海",
        "gender": "MALE",
        "genderLabel": "男",
        "age": 88,
        "birthDate": "1938-01-01",
        "phone": "139****0001",
        "emergencyContact": "张四",
        "favoriteHospital": "海南省人民医院",
        "bindStatus": "BOUND",
        "bindStatusLabel": "已绑定",
        "createTime": "2026-08-20 09:00:00"
      }
    ]
  }
}
```

### 实现要点

- **只返回当前登录家属有效绑定的老人**：先按 `family_id` 查 `family_elder_relation`
  取出 `status=BOUND` 的 `elder_id` 集合，再用 `IN` 查档案。
  绑定集合为空时**提前返回空页**，不拼 `IN ()`（那是语法错误）。
- 列表**不返回** `idCard` / `address` / `medicalHistory` / `allergyHistory` / `mobilityLevel` / `relation`。
- 列表**不接收 `familyId` 参数** —— 传了也不认，家属 ID 一律取自登录态。

### 已知限制（一期）

> `bindStatus=UNBOUND` 在本接口**筛不出任何数据**，恒定返回空集
> （实测 `total=0`）。原因是列表的数据源本身就是「已绑定关系」，
> 未绑定的老人在这个家属名下不存在对应关系行，自然不会被查出来。
>
> 这个参数保留是为了**接口契约稳定**（二期「我的解绑记录」会用到），
> 前端一期**不要**把它渲染成筛选项。真正想「找回已解绑的老人」，
> 走 §11 重新绑定即可。

---

## 7. 新增老人档案

`POST /api/user/elder`　权限：**FAMILY**

### 请求体

| 字段 | 类型 | 必填 | 约束 | 说明 |
|---|---|---|---|---|
| `name` | String | ✓ | 2–20 字符 | 姓名 |
| `gender` | String | ✓ | `MALE` / `FEMALE` | 性别 |
| `birthDate` | String | ✓ | `yyyy-MM-dd`，**必须早于今天** | 出生日期（不接收 `age`） |
| `idCard` | String | 否 | 18 位 | 身份证号，**加密存储** |
| `phone` | String | 否 | `1[3-9]` 开头 11 位 | 手机号 |
| `address` | String | 否 | ≤ 200 字符 | 常用地址 |
| `emergencyContact` | String | 否 | ≤ 20 字符 | 紧急联系人 |
| `emergencyPhone` | String | 否 | 11 位 | 紧急联系人电话 |
| `medicalHistory` | String | 否 | ≤ 500 字符 | 病史备注（**仅记录**） |
| `allergyHistory` | String | 否 | ≤ 500 字符 | 过敏史备注（**仅记录**） |
| `mobilityLevel` | String | 否 | `SELF` / `ASSIST` / `WHEELCHAIR` | 行动能力 |
| `favoriteHospital` | String | 否 | ≤ 100 字符 | 常去医院 |
| `remark` | String | 否 | ≤ 255 字符 | 备注 |

> **不接收 `userId`**：家属代建档时老人可以没有登录账号（`elder_profile.user_id` 允许为 NULL）。
> 把已有账号挂在档案上走的是「注册 + 绑定」流程，不是建档接口。

### 响应

```json
{ "code": 200, "message": "添加成功", "data": { "elderId": 433 } }
```

### 错误场景

| code | 场景 |
|---|---|
| 400 | 姓名为空 / 出生日期晚于今天 / 手机号格式非法 / 行动能力枚举非法 |
| 403 | 老人账号或陪诊员调用 |

### 实现要点（**建档即绑定**）

一次建档做三件事，缺一不可：

1. 插 `elder_profile`，`bind_status` 直接写 `BOUND`，`create_by` 记当前家属 ID；
2. 插 `family_elder_relation`，`bind_type=CREATE`（家属代建档）、`status=BOUND`、
   `is_default=1`（建档人是主要联系人）；
3. 身份证号 AES-256-GCM 加密后入库（实测密文长度 **64 字符**，为 Base64 编码的
   `IV(12) + 密文(18) + 认证标签(16)`）。

**建完立刻能在列表里看到**，家属不需要再去点一次「绑定」——
这是端到端脚本专门验证的一条（建档后列表 `total` 从 1 变 2）。

---

## 8. 老人档案详情

`GET /api/user/elder/{id}`　权限：FAMILY（须为绑定人）/ ADMIN / ELDER（须为本人）

### 响应

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "id": 401,
    "name": "张德海",
    "gender": "MALE",
    "genderLabel": "男",
    "age": 88,
    "birthDate": "1938-01-01",
    "idCard": "460106********4321",
    "phone": "139****0001",
    "address": "海口市美兰区春晖小区***",
    "emergencyContact": "张四",
    "emergencyPhone": "138****0001",
    "medicalHistory": "高血压、2型糖尿病，长期服药",
    "allergyHistory": "青霉素过敏",
    "mobilityLevel": "ASSIST",
    "mobilityLevelLabel": "需搀扶",
    "favoriteHospital": "海南省人民医院",
    "bindStatus": "BOUND",
    "bindStatusLabel": "已绑定",
    "relation": "儿子",
    "createTime": "2026-08-20 09:00:00"
  }
}
```

### 错误场景

| code | 场景 |
|---|---|
| 2001 | 老人档案不存在（含已逻辑删除） |
| 2006 | 无权查看该档案（该老人未绑定到当前家属 / 老人查的不是自己） |
| 403 | 陪诊员调用 |

### 实现要点

- **身份证号的处理链路**：库里是密文 → Service 取出后立刻 `AesUtil.decrypt` 得到明文
  → **就地 `MaskUtil.idCard` 脱敏** → 只把脱敏串传给 VO。
  明文**从不作为返回值离开 Service 方法**（VO 的入参是 `maskedIdCard`，
  不接收密钥、不接收明文），因此不会被 `toString()` 或日志带走。
- 地址走 `MaskUtil.address`：遇到**第一个数字**即认为到门牌号，其后替换为 `***`。
- `age` 用 `Period.between(birthDate, today)` 实时算；`birthDate` 为空返回 `null`
  而不是 `0`（0 岁是个错误答案，不是「不知道」）。
- `relation` 是**当前登录家属与该老人的关系**，管理员/老人读时为 `null`（字段消失）。
- **已逻辑删除的档案查不到**：`deleted=1` 的档案在详情返回 2001（`@TableLogic` 自动过滤），
  但物理行仍在库里（历史订单还要 JOIN 它）。

---

## 9. 修改老人档案

`PUT /api/user/elder/{id}`　权限：FAMILY（须为绑定人）

请求体字段同 §7，**全部字段可选**。

### 局部更新语义（重要）

| 传值 | 行为 |
|---|---|
| 字段**不传**（`null`） | **不修改**，保持原值 |
| 字段传**空串** `""` | **清空**该字段（库里置为 `NULL`） |
| 字段传新值 | 覆盖 |
| `name` / `gender` / `birthDate` 传空串 | `400`（库里是 `NOT NULL` 列，清空没有意义） |

> **为什么必须区分「不传」与「空串」**：前端编辑表单里「用户没动这个字段」
> 和「用户把这段文字删干净了」是两件事。如果统一按 `null` 跳过，
> 用户就永远删不掉一个填错的地址。
>
> **实现上不能用 `updateById`** —— 它会跳过所有 `null` 字段，做不到「置为 NULL」。
> 必须用 `update(null, wrapper).set(column, null)` 显式指定要清空的列。
> 这条行为由端到端脚本 H2/H3 两条断言锁死（H3 直接查库确认 `address IS NULL`）。

### 响应

```json
{ "code": 200, "message": "保存成功", "data": null }
```

### 错误场景

| code | 场景 |
|---|---|
| 2001 | 档案不存在 |
| 2006 | 无权修改（非绑定人） |
| 400 | 姓名空串 / 枚举小写 / 手机号格式非法 |

### 实现要点

- 传入新的身份证号时**重新加密**再落库（同一明文两次加密结果不同是预期行为，
  AES-GCM 每次用随机 IV —— 这也意味着**不能用等值查询匹配密文**）。
- 每次修改前先跑一遍归属校验，**校验不通过时不产生任何 SQL**（端到端脚本 D2/D4 验证
  越权修改后库里地址原封不动）。

---

## 10. 删除老人档案

`DELETE /api/user/elder/{id}`　权限：FAMILY（须为绑定人）

### 响应

```json
{ "code": 200, "message": "已删除", "data": null }
```

### 错误场景

| code | 场景 |
|---|---|
| 2001 | 档案不存在 |
| 2006 | 无权删除 |
| **409** | **该老人存在进行中的陪诊订单**，请先处理完再操作 |

### 实现要点

- **逻辑删除**（`deleted=1`），**物理行必须保留** —— 历史订单、用药记录、评价都要 JOIN 它。
  实测：删除后 `deleted=1` 且物理行仍存在。
- 删除时**同步把绑定关系置为 `UNBOUND`** 并写 `unbind_time`，
  否则会留下一条「指向已删除档案的 BOUND 关系」，列表页会查出幽灵数据。
- **进行中订单闸门**：状态属于 `PENDING` / `ACCEPTED` / `IN_SERVICE` 时拒绝删除。
  拒绝必须发生在**任何写操作之前** —— 端到端脚本 F3 专门确认「被拒的删除没有留下任何痕迹」
  （`bind_status` 仍是 `BOUND`、`deleted` 仍是 `0`）。

---

## 11. 绑定老人账号

`POST /api/user/elder/bind`　权限：**FAMILY**

### 请求体

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `bindType` | String | ✓ | `PHONE`（按手机号）/ `INVITE_CODE`（按邀请码，**一期返回 501**） |
| `bindValue` | String | ✓ | 手机号或邀请码 |
| `relation` | String | ✓ | 与老人关系：`SON` / `DAUGHTER` / `RELATIVE` / `OTHER` |

### 响应

```json
{ "code": 200, "message": "绑定成功", "data": { "elderId": 434 } }
```

### 错误场景

| code | 场景 |
|---|---|
| 400 | 手机号格式不正确 / 关系枚举非法 |
| 403 | 老人账号或陪诊员调用 |
| 2001 | 该手机号没有对应的老人账号；**也包括「老人已被其他家属绑定」**（见下方说明） |
| **409** | 该老人**已经绑定到你自己**名下（不重复建关系） |
| **501** | `bindType=INVITE_CODE` |

> ⚠️ **「已被其他家属绑定」返回的是 `2001` 而不是 `2002`，这是有意的。**
>
> 该手机号「不存在老人账号」「账号被封禁」「还没建档」「已被别人绑定」四种情况，
> 对外**统一**回同一条文案「未找到可绑定的老人账号」。原因是：如果「已被别人绑定」
> 单独回 `2002`，攻击者就能拿一批手机号去试探，靠 `2001 / 2002` 的差异
> **枚举出哪些号码对应已注册的老人账号** —— 这是典型的账号枚举侧信道。
>
> 代价是家属 B 想绑一位已被家属 A 绑定的老人时，看到的提示不够精确。
> 这是一个**有意的取舍**：隐私优先，精确引导交给线下客服。
>
> 因此 `ResultCode.ELDER_ALREADY_BOUND(2002)` 目前**不会被任何接口抛出**，
> 仅作为错误码槽位保留（前端可以照常处理，只是收不到）。

### 实现要点

- **一个老人只允许被一位主要家属绑定**（避免操作权纠纷），
  多人协助走二期规划。
- **关系行按「家属 + 老人」复用，不堆垃圾行**（收口 B · DOC-4 订正）：
  `upsertBoundRelation` 先查该家属与该老人的关系行（**不限状态**）——
  **查得到就 `UPDATE` 原行**（例如同一家属解绑后重绑），
  **查不到就 `INSERT` 新行**（例如换一个家属来绑；原家属的 `UNBOUND` 行保留作历史）。
  因此反复「绑 → 解 → 换个家属绑」之后，库里该老人的关系行是
  **家属 A 的 `UNBOUND` 行 + 家属 B 的 `BOUND` 行**（有效 `BOUND` 仅 1 行），
  而不是把家属 B 的记录覆盖到家属 A 那一行上。
  DDL 有 `uk_family_elder(family_id, elder_id)`，同一对组合不会堆出多行。
- 查询关系行时用 `selectList` + `orderByAsc(id)` 取首行，**不用 `selectOne`** ——
  历史数据万一有两行会让 `selectOne` 抛 `TooManyResultsException`，
  把一个数据问题升级成 500。
- **被封禁账号不可绑定**（`sys_user.status` 为 `DISABLED` 时返回 2004）。

### 为什么 `INVITE_CODE` 返回 501 而不是先假装支持

`elder_profile` 与 `sys_user` 两张表里**都没有邀请码字段**（已实查 DDL）。
要真做就得新增 Flyway 迁移 `V4__add_invite_code.sql`，
而 M1 的表结构是「Entity 由 `gen_entity.py` 从 V1 生成」的生成物链条 ——
为了一个一期用不到的功能去动 V1/V4，会让 M1 已验收的 Entity 与表结构产生漂移。
所以一期**明确返回 501**（「邀请码绑定暂未开放，请改用手机号绑定」），
把接口契约先占住，实现留到二期。

---

## 12. 解绑

`DELETE /api/user/elder/{id}/bind`　权限：FAMILY（须为绑定人）

### 响应

```json
{ "code": 200, "message": "已解绑", "data": null }
```

### 错误场景

| code | 场景 |
|---|---|
| 2001 | 档案不存在 |
| 2005 | 绑定关系不存在（本来就没绑，或绑的是**别的家属**） |
| 2006 | 无权解绑（该老人不在你名下） |
| **409** | 该老人存在进行中的订单，暂不能解绑 |

### 实现要点

- 解绑写三处：关系行 `status=UNBOUND` + `unbind_time`，档案 `bind_status=UNBOUND`。
- **解绑 + 重新绑定不会丢数据**：档案本身（含病史）保留，
  换家属绑上之后新家属立刻能看到完整档案。

---

## 13. 切换陪诊员接单状态（V3.1 · T0）

PUT /api/user/companion/work-status　权限：**COMPANION**

> **边界（务必读完再实现调用方）**：本接口**只影响新订单的匹配**，**不影响已接订单**。已 ACCEPTED / IN_SERVICE 的订单继续按订单状态机推进，不会因为陪诊员切到「休息中」而被中断或取消。「自主控制接单」不得被实现成「自主放弃在手服务」。

### 请求体

| 字段 | 类型 | 必填 | 约束 | 说明 |
|---|---|---|---|---|
| `workStatus` | String | 是 | 非空，取值见下 | 接单状态 |

取值（大小写不敏感，首尾空白会被忽略）：

| 值 | 含义 | 是否接受新订单 |
|---|---|---|
| `AVAILABLE` | 接单中 | 是 |
| `REST` | 休息中（主动暂停） | 否 |
| `OFFLINE` | 离线 | 否 |

> `OFFLINE` 与 `REST` 在「是否接单」上完全一致，区别只在于语义：前者是「我现在没在上线」，后者是「我今天排满了」。**一期不做在线状态展示，也不会按在线状态路由消息** —— 不要把它当成推送开关。

### 成功响应

返回 CompanionProfileVO（与 GET /api/user/companion/{id} 同结构），前端可就地回填开关状态，无需再发一次查询。

| 字段 | 类型 | 说明 |
|---|---|---|
| `workStatus` | String | 切换后的接单状态 |
| `workStatusLabel` | String | 中文（可接单 / 休息中 / 离线） |
| `realName` | String | 脱敏姓名 |
| `auditStatus` / `auditStatusLabel` | String | 资质状态 |
| `score` / `orderCount` / `serviceArea` / `availableTime` | — | 其余字段同公开资料 |

### 错误码

| 码 | 场景 |
|---|---|
| `400` | 状态字面量非法（消息中会列出全部合法取值） |
| `2003` | 资质未通过审核 |
| `2007` | 当前账号没有陪诊员档案 |
| `401` / `403` | 未登录 / 非陪诊员角色（注解拦截） |

> **判定顺序**：先校验状态值合法性，再校验资质。一个资质已通过的陪诊员把状态写成 BUSY 时，报的是 400 而不是 2003 —— 他此刻要改的显然是那个错字。

### 示例

请求：

```json
{ "workStatus": "REST" }
```

响应：

```json
{
  "code": 200,
  "message": "接单状态已更新",
  "data": {
    "id": 301,
    "realName": "李*军",
    "serviceArea": "海口市美兰区",
    "availableTime": "周一至周五 08:00-18:00",
    "auditStatus": "APPROVED",
    "auditStatusLabel": "已通过",
    "score": "4.80",
    "orderCount": 12,
    "workStatus": "REST",
    "workStatusLabel": "休息中"
  }
}
```

---
## 三、验收标准（M3）

### 3.1 计划书验收项

- [x] 家属绑定 1 位老人后，可在下单页选择该老人
      （列表只返回有效绑定老人，`total` 与订单页选人范围一致）
- [x] 老人档案身份证字段在数据库中为密文（不可直视）
      —— 实测 `CHAR_LENGTH(id_card)=64`，且 `id_card = 明文` 比较结果为 `0`
- [x] 接口返回的身份证号与手机号为脱敏串
      —— 身份证 `460106********4321`，手机 `139****0001`
- [x] 绑定关系不存在时返回 `2005`
- [x] 无权操作他人绑定的老人时返回 `2006`（越权测试用例）
- [x] 删除老人档案后，普通查询不可见，但历史订单仍可正常查看
      —— 逻辑删除，物理行保留
- [ ] 未审核陪诊员（`auditStatus = PENDING`）无法接单 —— **归 M4**（订单模块接单时校验）
      ；M3 已完成的**前置条件**：申请提交后 `work_status` 置为 `REST`，公开资料返回 2007
- [ ] 审核通过后同一账号立即可以接单，无需重新登录 —— **归 M9**（管理员审核入口）
      ；M3 已完成的**前置条件**：`companion_profile` 快照与流水同事务写入
- [ ] 驳回时未填原因返回 `8003` —— **归 M9**（管理员审核入口）

### 3.2 本模块额外锁定（代码层面已强制）

- [x] 家属 A 无法读/改/删家属 B 的老人（`2006`），且**越权请求不产生任何 SQL**
- [x] 老人账号只能读自己的档案（读别人的 → `2006`），且所有写操作 `403`
- [x] 陪诊员无法通过家属接口访问任何老人档案（`403`）
- [x] 管理员可读任意档案，但**不能通过家属接口写入**（归属校验不放行 ADMIN）
- [x] 进行中订单拦截删除与解绑（`409`），且被拒后库里状态未被改动
- [x] 列表不返回身份证 / 地址 / 病史 / 过敏史 / 行动能力
- [x] 建档即绑定（`bind_type=CREATE`、`is_bound=1`、`create_by=当前家属`）
- [x] 局部更新的「不传 = 不改、空串 = 清空」语义
- [x] `INVITE_CODE` 返回 `501`；`bindType=PHONE` 手机号不合法返回 `400`
- [x] 一老人一主要家属；解绑后换人绑不新增垃圾关系行
- [x] 时间字段统一 `yyyy-MM-dd HH:mm:ss`（由 `config/JacksonConfig.java` 强制）

### 3.3 实测记录（2026-09-15）

| 层 | 产物 | 结果 |
|---|---|---|
| 单元测试 | `service/ElderServiceTest.java` | 29/29 通过 |
| 单元测试 | `service/CompanionServiceTest.java` | 10/10 通过 |
| 集成测试 | `security/ElderOwnershipMatrixTest.java`（真实 JWT + 真实库） | 38/38 通过 |
| 集成测试 | `config/JacksonDateTimeFormatTest.java` | 7/7 通过 |
| 回归 | M2 的 `PermissionMatrixTest` / `ElderReadOnlyInterceptorTest` / `AuthServiceTest` | 全绿 |
| **合计** | `mvn test` | **144/144 通过，BUILD SUCCESS** |
| 端到端 | `backend/sql/tools/e2e_user_profile.py`（真实 HTTP 打 8080） | **86/86 通过** |

> 端到端脚本从登录拿真令牌开始，全程走 HTTP 接口，脚本末尾**物理清理**造出来的
> 测试账号/档案/绑定关系/资质申请，跑完种子数据与跑前一致，可反复执行。

### 3.4 已知限制汇总（一期）

| # | 限制 | 原因 | 影响 |
|---|---|---|---|
| 1 | `bindStatus=UNBOUND` 列表筛选恒为空 | 列表数据源本身是「已绑定关系」 | 前端一期不要渲染该筛选项 |
| 2 | `bindType=INVITE_CODE` 返回 `501` | 表结构无邀请码字段（见 §11） | 前端只放「手机号绑定」 |
| 3 | 一个老人只能被一位家属绑定 | 避免操作权纠纷（产品决策） | 多人协助走二期 |
| 4 | 管理员不能通过本模块接口改档案 | 审计需要（管理员操作走 M9 并留日志） | 无 |

---

## 14. 常用陪诊员收藏（V3.9 · `affinity` 维度）

> **模块归属说明**：收藏的本体是「家属为**某位老人**指定的常用陪诊员」，关系的一极是老人，
> 所以三个端点挂在 `/api/user/elder/**` 下，归属校验复用 `ElderService#requireAccessible`。
> 匹配侧的第六维 `affinity` 与候选响应的 `affinityScore` 见 [03-order.md §13](./03-order.md)。

### 权限与守卫

| 项 | 约定 |
|---|---|
| 角色 | **FAMILY**（`@PreAuthorize`），其余角色 `403`；ELDER 的写操作另由 `ElderReadOnlyInterceptor` 拦在前面 |
| 归属 | `ElderService#requireAccessible(elderId)` —— 老人不存在 `2001`，不是自己绑定的 `2006` |
| 数据可见范围 | 只返回**当前家属自己**为**该老人**建立的收藏行；不聚合其他家属 |

> ⚠️ **不返回手机号、身份证号、证件图片 URL**。本模块 §5「陪诊员公开资料」明确写了
> 该接口不返回联系电话，收藏列表采用**同一份字段口径**，不因为「是家属自己的名单」就放宽。
> 真正需要联系陪诊员时的通道是接单后的订单详情与站内聊天（[11-order-chat.md](./11-order-chat.md)）。

### 14.1 名单查询

`GET /api/user/elder/{elderId}/favorite-companions`　权限：**FAMILY**（仅绑定人）

无请求参数。按 `level` 降序（`PRIMARY` 在前）、再按 `createTime` 升序（先收藏的在前）返回。

```json
{
  "code": 200,
  "message": "操作成功",
  "data": [
    {
      "companionId": 301,
      "companionName": "李*军",
      "serviceArea": "海口市美兰区",
      "score": "4.80",
      "orderCount": 37,
      "servedThisElderCount": 4,
      "level": "PRIMARY",
      "levelLabel": "指定为专属",
      "available": true,
      "unavailableReason": null
    }
  ]
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `companionId` | Long | 陪诊员**用户 ID**（不是 `companion_profile` 主键） |
| `companionName` | String | **脱敏姓名**（`MaskUtil.name`）；不返回全名 |
| `serviceArea` | String | 服务区域（同 §5 公开资料口径） |
| `score` | String | 平均评分，两位小数 |
| `orderCount` | Integer | 该陪诊员累计完成单数 |
| `servedThisElderCount` | Integer | **服务过该老人几单**（口径见下） |
| `level` | String | `PRIMARY` 指定为专属 / `FAVORITE` 收藏为常用 |
| `levelLabel` | String | 中文标签 |
| `available` | Boolean | 当前是否可接单 |
| `unavailableReason` | String | 不可接单的人话原因；`available=true` 时为 `null` |

**`servedThisElderCount` 口径**（与 `affinity` 维度同源，不允许两处各算一套）：

```
companion_order 中 elder_id = 本老人
  AND status IN ('COMPLETED', 'REVIEWED')
  AND arbitrate_flag <> 1        -- 仲裁判陪诊员有责的单不算「服务过」
  AND deleted = 0
```

**`available` 与 `unavailableReason` 口径**（任一不满足即 `false`，按下列顺序取第一条原因）：

| 顺序 | 条件 | `unavailableReason` |
|---|---|---|
| 1 | 账号状态不是 `NORMAL` | 该陪诊员账号已停用 |
| 2 | `audit_status <> 'APPROVED'` | 该陪诊员资质未通过审核 |
| 3 | `health_cert_expire` 早于今天 | 该陪诊员健康证已过期 |
| 4 | `work_status` 不是 `AVAILABLE` | 该陪诊员当前休息中，暂不接单 |

> **不可接单的收藏行「保留但不删除」**：`available=false` 只在界面上灰显并给出原因，
> **绝不由服务端自动清理**。陪诊员休息中随时会切回可接单，健康证过期也是临时状态
> （补录后即可恢复，见 `ResultCode#HEALTH_CERT_EXPIRED`）——
> 自动删掉等于家属第二天回来发现名单空了。删除只能由用户显式调用 §14.3 触发。
> 同一取舍见 [ADR-0023](../adr/0023-cancel-keeps-downstream-data.md)（取消不清理下游）。

### 14.2 收藏 / 指定

`POST /api/user/elder/{elderId}/favorite-companions`　权限：**FAMILY**（仅绑定人）

```json
{ "companionId": 301, "level": "PRIMARY" }
```

| 字段 | 类型 | 必填 | 约束 | 说明 |
|---|---|---|---|---|
| `companionId` | Long | 是 | 必须是资质 `APPROVED` 的陪诊员 | 陪诊员**用户 ID** |
| `level` | String | 否 | `PRIMARY` / `FAVORITE`，大小写不敏感；不传默认 `FAVORITE` | 关系等级 |

成功响应：`Result<List<FavoriteCompanionVO>>`，**返回更新后的完整名单**，前端就地回填、无需再发一次查询
（与 §13「切换接单状态返回 CompanionProfileVO」同一口径）。

#### 语义（**必读，这是三个端点里最容易做错的一个**）

1. **集合语义，不是「创建记录」**：已经收藏过再把同一个 `companionId` POST 一次
   **视为成功**，不报 `409`。因此弱网重试可以安全重发。
   （同族纪律：`X-Idempotency-Key` 下单幂等、聊天 `clientMsgId` 去重。）
2. **`level=PRIMARY` 自动让上一位专属降级**：先在同一事务里把该老人名下所有 `PRIMARY`
   改写成 `FAVORITE`，再把目标行写成 `PRIMARY`。**不报错、不要求用户手动先取消** ——
   专属关系天然唯一，让用户两步操作只是多余的摩擦；而「降级为收藏」比静默删除更尊重用户数据。
3. **同一个人再次 POST 时可以改等级**：先收藏再指定为专属（或反过来）都是同一个端点，
   不需要「取消再收藏」。
4. **上限**：`nianglin.matching.favorite-max-per-elder`（默认 **5**，可配置）。
   已达上限且**目标不在名单里**时返回 `2014`；目标**已在名单里**时不做上限判断
   （改等级不受上限影响）。
5. **不接受「收藏自己」**：`companionId` 必须指向一个存在且资质通过的陪诊员档案，否则 `2007`。

> **判据顺序（固定）**：① 归属校验 `2001` / `2006` → ② 陪诊员存在且资质通过 `2007`
> → ③ 是否已在名单（在则跳过上限判断）→ ④ 上线判断 `2014` → ⑤ 降级 + 写入。
> 上限放在「是否已在名单」之后：「已收藏的人改等级」不该因为名单满了而被拒。

### 14.3 取消收藏

`DELETE /api/user/elder/{elderId}/favorite-companions/{companionId}`　权限：**FAMILY**（仅绑定人）

成功响应：`Result<List<FavoriteCompanionVO>>`，同样返回更新后的完整名单。

- **幂等**：该行不存在时**也返回成功**（不报 `2007` / `404`）—— 「移出名单」对不在名单里的人本来就是成功。
- **物理删除**，不是逻辑删除。收藏是用户偏好、不是审计数据；审计诉求在订单与资金上。
  代价是「取消后立刻重新收藏」这条路径必须通畅 —— 表上**没有** `deleted` 列，
  唯一键只含 `(family_id, elder_id, companion_id)` 三列（判据见 `docs/agents/database.md` §5.1 三问）。
- 取消的是 `PRIMARY` 行时，**不会**自动把某位 `FAVORITE` 提升为 `PRIMARY` ——
  系统不替用户决定「谁顶上」，此后该老人处于「无专属」状态。

### 错误码

| 码 | 场景 |
|---|---|
| `400` | `companionId` 缺失，或 `level` 字面量非法（消息中列出全部合法取值） |
| `401` / `403` | 未登录 / 非 FAMILY 角色 |
| `2001` | 老人档案不存在 |
| `2006` | 不是当前家属绑定的老人 |
| `2007` | 陪诊员不存在，或资质未通过审核 |
| `2014` | 该老人的常用陪诊员已达上限（默认 5 位，`nianglin.matching.favorite-max-per-elder`） |
| `2003` | 陪诊员资质尚未通过审核（**可以收藏的前提是他是合格陪诊员**；与 `GET /api/user/companion/{id}` 的「未过审一律 2007」不同 —— 那边是匿名者反查审核结果，这里是家属在对已经看到的候选人做动作，告诉他「资质未过」不会泄露任何信息，反而比一句“不存在”有用） |

### 与匹配引擎的关系（**推荐 ≠ 派单**）

收藏**只影响候选推荐的排序与解释**（`affinity` 维度），**不产生任何订单归属变更**：

- 不写 `companion_order.companion_id`，订单仍是普通 `PENDING` 单进大厅；
- 「改变订单归属」的唯一路径仍是管理员改派 `POST /api/admin/order/{id}/reassign`；
- 界面上**不得**出现「已指派」「已分配」「自动派单」「系统已为您锁定该陪诊员」
  （[ADR-0016](../adr/0016-matching-structured-and-explainable.md) 决策 4）。

专设决策记录见 [ADR-0026](../adr/0026-favorite-companion-affinity.md)。

---

## 四、变更记录

| 版本 | 日期 | 变更内容 |
|---|---|---|
| v0.1.0 | 2026-09-15 | M0 骨架阶段初版 |
| v0.2.0 | 2026-09-15 | **M3 实现落地**：补齐 `allergyHistory` / `mobilityLevel` / `remark` 字段；修正 `CompanionProfileVO.id` 语义为用户 ID；`INVITE_CODE` 改为 `501`；错误码 `2001 → 2007`（陪诊员不存在）；补充列表/详情两套脱敏口径、局部更新语义、归属校验三层说明与实测记录 |
| v0.3.0 | 2026-12-01 | **V3.9 常用陪诊员收藏**：新增 §14（`GET/POST/DELETE /api/user/elder/{elderId}/favorite-companions`，三个端点，FAMILY + 归属校验）；新增错误码 `2014`（上限）；明确「幂等集合语义」「`PRIMARY` 自动降级」「不可接单保留不删」「不返回手机号」四条口径；ADR-0026 |
