# 0024. 附件改存阿里云 OSS（对象一律 private + `/uploads/**` 302 签名地址）

| | |
|---|---|
| 状态 | 已接受 (Accepted) |
| 日期 | 2026-11-30 |
| 决策者 | 项目负责人（本次由用户明确指示：改用阿里云 OSS 存图片对象，AK/SK 从环境变量读取） |
| 关联模块 | M5 打卡照片 / M9 资质证件 · 投诉证据 · 头像 / M13 订单聊天媒体 / V6 产品反馈截图 |
| 关联文档 | `docs/api/10-file-upload.md` · `docs/agents/business-rules.md` §4.5 · `docs/api/README.md` §九 · `docs/deployment.md` §3 |
| 相关 ADR | 0011（聊天媒体扩围，同类先例）· 0022（地图扩围，同类先例）· 0021（凭证只走环境变量） |

---

## 背景

附件（打卡照片、资质证件、投诉证据、头像、聊天媒体、产品反馈截图）从 M5 起一律落
**本机磁盘** `./uploads/{yyyyMM}/{uuid}.{ext}`，由 `WebMvcConfig#addResourceHandlers`
映射成 `/uploads/**` 静态直出，`sys_file` 表登记 URL。

三个现实问题逼着改：

1. **容器 / 多实例部署会丢文件**。磁盘在容器里是临时的，重新部署即清空；
   扩容到两台实例后，A 实例上传的照片在 B 实例上直接 404。
2. **备份口径变成「数据库 + 一堆文件」**。`docs/deployment.md` 的备份一节不得不写
   「`mysqldump` 全库 + `UPLOAD_DIR` 附件目录」，两套东西必然有人只备一半。
3. **本机磁盘上的证件与照片混放**，`UploadAccessGuardFilter` 只能靠
   「读文件名反查 `sys_file`」来判断是不是证件 —— 能用，但把「安全策略」和
   「磁盘布局」绑在了一起。

阿里云 OSS 是课程环境下能拿到的最简方案（同一个账号已有 Dysmsapi 与百度地图的先例），
Bucket `yinlinbanzhen`（华北2 北京 · `oss-cn-beijing.aliyuncs.com`）已创建。

---

## 决策

**字节存阿里云 OSS，URL 形状不变，对象一律 private，读取走一次 302 到短期签名地址。**

### D1 · 对外 URL 不变：仍然是 `/uploads/{yyyyMM}/{uuid}.{ext}`

这是整个改造的地基。`sys_file.url`、`certificates[].url`、`complaint.evidence[]`、
`feedback.images[]`、`order.service_photos`、`chat_message.file_url` 里存的全是这个形状，
前端 `<img :src>`、E2E 断言（`/\/uploads\//`）、`chatMediaUrl()` 的正则也全都按它写。

改成直接返回 `https://yinlinbanzhen.oss-cn-beijing.aliyuncs.com/...` 会同时动：
所有 `/uploads/` 前缀校验、`UploadAccessGuardFilter` 的判据、受控证件端点、
前端正则、6 处 E2E、以及**已经落库的历史数据**。收益只是省一跳，不划算。

**所以：对象键 = URL 去掉 `/uploads/` 前缀**，两种存储后端共用（`UploadPathLayout` 仍是唯一真源）。

### D2 · `nianglin.file.provider` 默认 `oss`，测试钉死 `local`

生产默认 OSS 是**刻意的 fail-fast**：漏配 `OSS_ACCESS_KEY_ID/SECRET` 直接启动失败，
而不是安静地回落到容器磁盘（那种漏配要到「重建后照片全丢」才被发现）。

单测与 CI 由 `pom.xml` 的 surefire 显式注入 `nianglin.file.provider=local`：
它们不该依赖外网、不该往真桶里写、也不该让「测试通过」跟 AK 有效期绑定。
这与「dev profile 给开发密钥兜底、prod 必须显式注入」是同一套思路。

### D3 · 对象一律 `Private`，读取经后端 302

Bucket 在控制台是「公共读」，但**代码里每个对象写入后都 `setObjectAcl(..., Private)`**。
理由：头像、打卡照片、聊天媒体里同样有姓名、住址、身体状态；公共读等于把它们
变成永久可枚举的 CDN 链接（转发一次就永久泄露，且无法回收），这与
「隐私最小化」红线直接冲突。

代价是每张图片多一跳 302。为此：

- 控制器返回 `Cache-Control: private, max-age=300`，同页面重复出现的头像不会重复跳；
- 签名有效期 `signed-url-ttl-seconds`（默认 600 秒）= 一个泄露链接的存活上限；
- **受控证件端点 `GET /api/file/cert` 不回 302，而是服务端转发字节流** ——
  证件这一层不能出现「可以被转发出去的 URL」，哪怕有有效期。

### D4 · 新增依赖（已获用户批准）

`com.aliyun.oss:aliyun-sdk-oss:3.17.4` + `javax.xml.bind:jaxb-api:2.3.1`
+ `org.glassfish.jaxb:jaxb-runtime:2.3.9`。

后两个是 JDK 11+ 的硬要求：SDK 内部用 `javax.xml.bind` 解析 XML 响应，
而该包已从 JDK 移除（细节见[官方文档](https://help.aliyun.com/zh/oss/developer-reference/oss-java-sdk/)）。
**这是 §0.2「不得擅自新增依赖」的唯一例外记录**，其余依赖不变。

> 曾经考虑过的替代方案：手写 OSS V1 签名（与 `AliyunSmsSender` 手写 RPC 签名同风格），
> 零新依赖。放弃原因：PutObject 需要处理 `Content-MD5` / `x-oss-*` 规范头 /
> 分片 / 重试，自己写等于重写半个 SDK，且签名错一次就是线上 403 —— 由用户拍板引入官方 SDK。

### D5 · `LoadCert` 的返回类型从 `Path` 改成 `InputStream`

`FileStorageService.CertContent` 原来是 `(Path, contentType, originName)`。
OSS 上没有「磁盘路径」这个中间表示，硬凑一个（先下载到临时文件再读）会多一份
磁盘 IO 与清理责任。改成 `(InputStream, contentType, length, originName)`，
控制器用 `InputStreamResource` 直接转发，本地实现也能自然满足。

### D6 · 历史数据：不迁移也能读

`store_path` 列语义放宽：**新行存对象键（`202611/x.jpg`），历史行仍是磁盘路径
（`./uploads/202611/x.jpg`）**。`FileStorageServiceImpl#objectKeyOf` 优先用
URL + `stored_name` 拼键，只在 URL 形状不可解析时才回退到 `store_path` 的最后两段。
因此**不需要 Flyway 数据迁移**；真正要把旧文件搬上云时按 `docs/deployment.md` §3.3 做一次性搬迁。

---

## 后果

### 正面

- 多实例 / 容器重部署不再丢附件；备份只需 `mysqldump` + OSS 生命周期策略。
- 对象 ACL 从「谁能猜到 URL」变成「谁能拿到 10 分钟内的签名」，证件额外再叠一层
  `UploadAccessGuardFilter` + 受控端点。
- 存储后端可切换（`provider=local|oss`），本地开发、单测、E2E 仍是纯本地，不依赖网络。

### 负面 / 已接受的代价

- 每张图片多一跳 302（`Cache-Control` 已缓解）。
- 上传链路依赖 OSS 可用性：OSS 故障时上传返回 `500`（不静默落本地 —— 那会造成
  「一半在云、一半在盘」的分裂状态）。E2E / 演示环境用 `provider=local` 规避。
- 新增 3 个 Maven 依赖（SDK + JAXB 两件）。
- 走 OSS 时 `GET /api/file/cert` 由后端转发字节流，证件流量过一遍应用进程
  （证件是小文件、低频，可接受；照片 / 视频走 302 不占应用带宽）。

### 需要在运维侧配合的事

1. 给 AK 绑定**最小权限**（该 Bucket 的 `oss:PutObject` / `oss:GetObject` /
   `oss:DeleteObject` / `oss:GetObjectAcl` / `oss:PutObjectAcl`），不要用主账号 AK。
2. Bucket 的「公共读」**建议改回私有**：代码已对每个对象设 private，Bucket 再公共读
   只是把「对象 ACL 写错就泄露」的风险留在那儿。
3. 配置 OSS 生命周期规则（如 90 天转低频 / 删除测试前缀）。

---

## 验收（已完成）

| 项 | 结论 |
|---|---|
| `mvn -B verify` | 1824 例通过（另 2 例真库时序用例在改动前同样红，见下） |
| 新增单测 | `FileStoragePropertiesTest`(6) · `OssObjectStoreTest`(7) · `FileStorageChatTest` 扩到 18 |
| Jacoco Service 覆盖率门禁 ≥60% | `All coverage checks have been met.` |
| 静态门禁 `python tools/ai_flow/gate_check.py` | PASS（含密钥体检：AK/SK 只来自环境变量） |
| 真实桶连通性 | ✅ 已跑通（2026-11-30，AK 重新启用后）：真实启动 `java -jar`（profile=dev + 真实 AK）→ 启动日志 `provider=oss \| endpoint=… \| bucket=yinlinbanzhen` → 登录 → `POST /api/file/upload` 返回 `/uploads/202611/…png` → `GET /uploads/…` 得到 `302` + 带 `Signature` 的 `aliyuncs.com` 地址 → 签名地址 `200`（字节数一致）→ 裸链接 `403 AccessDenied`（对象确为 private）→ **本地磁盘无新文件** → 证件：`GET /uploads/…` 仍 `403`、`GET /api/file/cert` `200` 且由服务端转发、非证件走 cert 端点 `403`。临时冒烟测试与测试数据已清理（`sys_file` 两行 + OSS `smoke/` 前缀对象） |

> 已知与本次改动无关的红：`ElderHealthReadMapperTest#pendingCountsShouldBeIndependent`
> 与 `OperationsRealDbTest#exceptionsShouldBeParityWithFulfillmentRiskCenter`
> 是**真库时序用例**（种子 PENDING 订单会被 `FulfillmentScheduler` 每 5 分钟升级风险档位）。
> 已在 `git stash` 掉本次全部改动后复跑确认同样红，属既有环境问题。
