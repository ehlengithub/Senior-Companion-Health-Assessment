# 10 · 通用文件上传

> **负责模块**：M5（打卡照片）/ M9（资质证件、投诉证据、头像）
> **对应代码**：`controller/common/FileController`、`service/impl/FileStorageServiceImpl`、`constant/FileBizType`、`vo/FileUploadVO`
> **全局约定**：`docs/api/README.md` §九「文件上传约定」（上限 / 允许类型 / 存储路径 / magic bytes 要求）

---

## 〇、本模块的安全边界（先读这一段）

1. **不接收 `bizId`**。客户端传来的 `bizId` 服务端无从校验真伪，直接写进 `sys_file.biz_id`
   就是脏数据（例如把别人的订单 id 填进来）。业务关联由**业务侧自己持有**本接口返回的 `url` 完成
   （如 `certificates[].url`、`complaint.evidence[]`）。本端点只负责「存」。
2. **`bizType` 是白名单**，不是自由字符串。白名单外的取值一律 `400`，并把允许取值列表回给调用方。
3. **文件类型只认文件头（magic bytes）**，不信任前端传来的 `Content-Type` 与文件扩展名
   —— 把 `Content-Type` 写成 `image/jpeg` 是 `curl` 一行的事。
4. **文件名一律 UUID 重命名**。原名回显在 `originName` 列（仅入库、不外泄），落盘名与对外 URL 都用 UUID，
   避免路径穿越与同名覆盖。
5. **老人账号（ELDER）不能上传**：本端点是写接口，`ElderReadOnlyInterceptor` 对 `/api/**` 的非 GET 请求
   默认拒绝 ELDER。因此**不需要**再写一道 ELDER 专属拦截。
6. **证件类原始 URL 禁止直连**：`bizType=COMPANION_CERT` 的 `/uploads` 原始 URL 已被
   服务端守卫（`UploadAccessGuardFilter`）禁止直连，预览 / 下载改走受控端点
   `GET /api/file/cert`（见 §2）。照片 / 头像 / 聊天媒体不受影响，仍可 `<img>` 直连。

---

## 一、业务类型白名单（`FileBizType`）

| 传值 | 中文 | 典型调用方 | 归属校验 |
|---|---|---|---|
| `COMPANION_CERT` | 资质证件 | 陪诊员申请资质 | 由业务侧持 `url` 关联，见 [02-elder-family.md](./02-elder-family.md) |
| `COMPLAINT` | 投诉证据 | 家属 / 陪诊员提交投诉 | 由业务侧持 `url` 关联，见 [06-review-complaint.md](./06-review-complaint.md) |
| `AVATAR` | 用户头像 | 全部角色 | 由业务侧持 `url` 关联 |
| `CHAT` | 订单聊天媒体 | 家属 / 陪诊员（**ADMIN 被拒**） | 由 `ChatService` 校验 `uploader_id`，见 [11-order-chat.md](./11-order-chat.md) |
| `FEEDBACK` | 产品反馈截图 | 家属 / 陪诊员（V6） | 由业务侧持 `url` 关联，见 [15-product-feedback.md](./15-product-feedback.md)。**类型收窄为 jpg/png/webp**（pdf 被类型闸门拒绝） |

### 为什么 `CHECKIN` 与 `REVIEW` **不放行**

`sys_file.biz_type` 列注释定义的取值里，本通用端点**刻意不放行其中 2 个**
（其余全部放行；`CHAT` 为 M13 追加、`FEEDBACK` 为 V6 追加）：

| 未放行的取值 | 原因 |
|---|---|
| `CHECKIN`（打卡照片） | 打卡照片有**专属入口** `POST /api/execution/{orderId}/photo`，那里会校验「须为本单陪诊员」，否则返回 `4003`。若通用端点也收 `CHECKIN`，任何人都能往任意订单塞打卡照片，**直接绕过归属校验**。 |
| `REVIEW`（评价图片） | 一期评价无图片字段，放开等于凭空造出一条无法关联的业务数据。 |

> 结论：**需要归属校验的文件走专属端点；没有归属校验需求的（证件 / 投诉证据 / 头像 / 聊天媒体 / 产品反馈截图）才走本通用端点。**

---

## 二、接口列表

| # | 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|---|
| 1 | POST | `/api/file/upload` | FAMILY / COMPANION / ADMIN | 通用文件上传（multipart） |
| 2 | GET | `/api/file/cert` | 上传人本人 / ADMIN | 受控读取资质证件（原始 URL 已禁直连） |

---

## 1. 上传文件

`POST /api/file/upload`　权限：**FAMILY / COMPANION / ADMIN**（ELDER 被只读拦截器拒绝）

### 请求

`Content-Type: multipart/form-data`

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `file` | File | ✓ | 文件本体。**字段名固定为 `file`**（`@RequestParam("file")`）。**不接收 `bizId`** |
| `bizType` | String | ✓ | 业务类型，白名单见 §一 |

```bash
curl -X POST http://127.0.0.1:8080/api/file/upload \
  -H "Authorization: Bearer <accessToken>" \
  -F "file=@cert.jpg" \
  -F "bizType=COMPANION_CERT"
```

### 响应

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "fileId": "f_3b9c1d4e7a2f5081",
    "url": "/uploads/202609/9f8e7d6c5b4a39281706fedcba987654.jpg",
    "size": 204800
  }
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `fileId` | String | 文件标识（`f_` + 16 位十六进制），业务表引用它 |
| `url` | String | 可访问 URL，前端可直接预览；业务侧保存它完成关联 |
| `size` | Long | 字节数 |

> 为什么只回这三个字段：`storedName` / `storePath` 是服务端落盘细节，
> 暴露出去等于把目录结构告诉别人。

### 错误场景

| code | HTTP | 场景 |
|---|---|---|
| `400` | 200 | 未选择文件（`file` 为空）；`bizType` 不在白名单（响应会列出允许取值）；文件类型不允许（仅支持 jpg / png / webp / pdf；**`bizType=FEEDBACK` 额外只收 jpg / png / webp**；mp4 仅限 `bizType=CHAT`）；文件读取失败 |
| `400` | 200 | 文件超过 **10 MB** 单文件上限（`MaxUploadSizeExceededException` 经 `GlobalExceptionHandler` 翻译） |
| `500` | 200 | 写入对象存储失败（`SYSTEM_ERROR`）。OSS 模式下包括「凭证失效 / 网络不可达 / SDK 报错」——错误码与 RequestId 只进日志，不回前端 |
| `403` | 403 | ELDER 调用（只读拦截器）；或未登录 / token 失效 |
| `400` | 200 | `multipart/form-data` 缺 `file` 部分（`MissingServletRequestPartException`）。⚠️ 该异常在**参数解析阶段**抛出，**早于 `@PreAuthorize`**，所以用「不带文件的上传请求」去断言 403 会得到 200 而误判 |

### 实现要点

- 上限与允许类型写在配置与全局约定里（`spring.servlet.multipart.max-file-size`、
  `max-request-size`），**不要在 Service 里重复写死阈值**。
- 写入流程：**校验文件头 → UUID 重命名 → 写入对象存储 → 落 `sys_file` 表**。
  识别 WebP 需要看到第 12 字节（`MIN_HEADER_BYTES = 12`）。
- 存储后端由 `nianglin.file.provider` 控制（`oss` 默认 / `local`），按 `{yyyyMM}` 分段，
  避免单目录 / 单前缀文件数膨胀。另两个实现类在 `service/storage/`：
  `OssObjectStore`、`LocalObjectStore`。
- 上传成功后 `log.info` 只打 `bizType` / `uploaderId` / `fileId`，**不打原始文件名**
  （原名可能含真实姓名等个人信息）。

#### 存储后端（ADR-0024）

| provider | 字节去哪 | `/uploads/**` 怎么读 | 适用范围 |
|---|---|---|---|
| `oss`（默认） | 阿里云 OSS，**对象 ACL = private** | 后端 302 → 短期签名地址（`signed-url-ttl-seconds`，默认 600s） | 生产 / 本机联调 |
| `local` | `nianglin.file.upload-dir`（默认 `./uploads`） | `WebMvcConfig` 静态映射直出 | 单测 / CI / 无 AK 的开发机 |

**3 条必须记住的约定：**

1. **对外 URL 不变**：两种后端都返回 `/uploads/{yyyyMM}/{uuid}.{ext}`（`UploadPathLayout` 唯一真源）。
   对象键 = URL 去掉 `/uploads/` 前缀。所以切后端不改前端、不改历史数据、不改 E2E。
2. **对象一律 private**，包括头像 / 打卡照片 / 聊天媒体（它们同样含姓名、住址、身体状态）。
   Bucket 在控制台是「公共读」也不能依赖 —— 代码里每个对象写入后显式 `setObjectAcl(..., Private)`。
3. **签名地址会过期**。需要长期可访问的引用（导出物料、对外分享）必须走业务接口重新取 URL，
   不要把 `/uploads/...` 当作永久直链写进任何对外的产物。

**切到 OSS 前要做的三件事**（详见 `docs/deployment.md` §3.3）：

- 注入 `OSS_ACCESS_KEY_ID` / `OSS_ACCESS_KEY_SECRET`（缺失即启动失败，不静默回落本地磁盘）；
- AK 用 RAM 子账号 + 最小权限（该 Bucket 的 PutObject / GetObject / DeleteObject / *Acl），不要用主账号；
- 把历史文件一次性搬到桶里（`sys_file` 行不用改：读取时优先用 URL + `stored_name` 还原对象键）。

---

## 2. 读取资质证件（受控）

`GET /api/file/cert?url=/uploads/202609/xxx.jpg`　权限：**上传人本人 或 管理员**（其余 403）

资质证件（`bizType=COMPANION_CERT`）含身份证等强 PII，其 `/uploads` 原始 URL 已被
服务端守卫（`UploadAccessGuardFilter`）**禁止直连**：未认证或非本人直连原始 URL 一律 `403`。
证件预览 / 下载必须经本端点读取二进制流。

### 请求

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `url` | String | ✓ | 上传接口返回的证件原始 URL（形如 `/uploads/202609/xxx.jpg`） |

### 响应

成功时直接返回文件二进制流，响应头：

| 头 | 值 | 说明 |
|---|---|---|
| `Content-Type` | 落库的真实 MIME | 非法值兜底为 `application/octet-stream` |
| `Content-Disposition` | `inline; filename="原名"` | 原名按 UTF-8 编码 |
| `X-Content-Type-Options` | `nosniff` | 禁止浏览器 MIME 嗅探 |

### 错误场景

| code | HTTP | 场景 |
|---|---|---|
| `400` | 200 | `url` 缺失 / 不以 `/uploads/` 开头 |
| `403` | 200 | 文件不属于受控证件（头像 / 打卡照片 / 聊天媒体）；或调用者既非上传人也非管理员 |
| `404` | 200 | 该 URL 无 `sys_file` 登记，或证件文件已不在磁盘 |
| `401` / `403` | 401 / 403 | 未登录 / 未认证（`@PreAuthorize("isAuthenticated()")` 由 Spring Security 直接返回） |

> ⚠️ **失败关闭（deny-by-default）**：`UploadAccessGuardFilter` 对 `/uploads/**` 的 `GET/HEAD`
> 采用失败关闭 —— **查不到 `sys_file` 登记（未登记 / 记录被逻辑删除）的文件同样 `403`**，
> 避免「删掉登记即可让证件重新公开直连」。因此**所有需要公开直连的文件都必须经上传接口登记**，
> 不要手工往 `uploads/` 目录拷文件。

---

## 三、验收标准

- [ ] 用 `COMPANION_CERT` 上传一张 jpg → 返回 `fileId` / `url` / `size`，对象存储（OSS 或本地磁盘）与 `sys_file` 均有记录
- [ ] OSS 模式下浏览器直开 `/uploads/202611/xxx.png` → `302` 到 `aliyuncs.com` 带 `Signature` 的地址，图片正常显示
- [ ] OSS 模式下把签名参数去掉直打源站 → `403`（证对象确为 private）
- [ ] `nianglin.file.provider=oss` 但未注入 AK/SK → **启动失败**（不静默降级为本地磁盘）
- [ ] `bizType` 传 `CHECKIN` 或 `CHECKOUT` 等白名单外取值 → `400`，且响应列出允许取值
- [ ] 把 `.txt` 改名为 `.jpg` 后上传 → `400`（magic bytes 判定失败）
- [ ] 上传 11 MB 文件 → `400`「文件超过 10 MB 上限」
- [ ] ELDER 账号调用 → `403`
- [ ] 文件大小 / 类型 / 上传人写入 `sys_file`，`url` 可直接访问
- [ ] 未认证直连证件原始 URL → `403`；经 `GET /api/file/cert`（本人 / 管理员）→ `200` 二进制流
- [ ] 他人经 `GET /api/file/cert` 读取不属于自己的证件 → `403`
- [ ] 头像 / 打卡照片 / 聊天媒体 `<img>` 直连不受影响（`200`）

---

## 四、变更记录

| 版本 | 日期 | 变更内容 |
|---|---|---|
| v0.1.0 | 2026-09-17 | 首版：补录已实现但此前未进 `docs/api/` 的通用上传端点（端点、`bizType` 白名单、错误场景、验收标准） |
| v0.2.0 | 2026-11-30 | 存储改可切换（ADR-0024）：新增 `nianglin.file.provider=oss|local`，OSS 模式对象一律 private、`/uploads/**` 302 到短期签名地址；对外 URL 形状不变，验收标准新增 4 条 |
| v0.2.0 | 2026-10-18 | 新增 `GET /api/file/cert` 受控证件读取端点（§2）；补「证件类原始 URL 禁止直连」与「失败关闭」安全边界 |
| v0.3.0 | 2026-11-20 | `bizType` 白名单新增 `FEEDBACK`（产品反馈截图，V6；与 `COMPLAINT` 同档的 ≤10MB 上限，类型收窄为 jpg/png/webp、可 `<img>` 直连），见 [15-product-feedback.md](./15-product-feedback.md)。**不复用 `COMPLAINT`**：`sys_file.biz_type` 是文件用途的唯一记录，标错会让后续的清理 / 受控读取判断误判 |
