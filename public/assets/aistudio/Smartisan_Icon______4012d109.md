# Smartisan Icon（IconHub）复刻完整方案

> 依据：对 `com.smartisan.iconhub-0.3.27_16`（v0.3.27，versionCode 30）的实机反编译（jadx 1.5.7，3190 个类）。本文只复述“它是怎么做的”，不包含原 App 的任何代码、资源或签名——复刻 = 自己重写实现相同功能。

---

## 0. 结论先行

- **这是什么**：一个“图标目录 + 共创投稿 + 桌面联动”的客户端。核心不是 UI，而是 **服务端（账号 / 审核 / 目录生成）+ 图标内容（5000+ 张图的来源与授权）**。
- **难度**：中等偏高。客户端 2–3 周可出可用版；服务端和内容是真正的长线工作。
- **最省事的起步**：先做 **纯本地版**（不登录、不投稿），**以本地为主**：图标库默认走本地（你自己的图标文件），在线镜像（GitHub/Gitee/IconHub API）保留为可选项——用户可以在设置里切换图源，或在本地没有某枚图标时回退到在线下载。等这条跑通，再上账号和投稿。
- **一句话提醒**：不要直接复制原 App 的代码、图片和签名证书；功能可以学，实现必须自己写；图标的版权要自己解决。

---

## 1. 原 App 拆解结果（实测）

### 1.1 基本信息

| 项目 | 实测值 |
|---|---|
| 包名 | `com.smartisan.iconhub` |
| 版本 | 0.3.27（versionCode 30，文件名里的 16 是旧号，以 Manifest 为准） |
| SDK | minSdk 26（Android 8.0），targetSdk 34，compileSdk 36 |
| 语言/框架 | Kotlin + Jetpack Compose，单 Activity（`MainActivity`），约 3190 个类 |
| 体积 | APK 6.1 MB，单 `classes.dex` 4.4 MB |
| 技术栈 | Compose、Retrofit + OkHttp、Coil、Gson、Room、WorkManager、DataStore、Kotlin 协程 |
| Native 代码 | 无自定义 so，只有 AndroidX 自带的两个库 |
| 权限 | INTERNET、ACCESS_NETWORK_STATE、REQUEST_INSTALL_PACKAGES、WAKE_LOCK、RECEIVE_BOOT_COMPLETED、FOREGROUND_SERVICE |

### 1.2 服务端与镜像

- **主 API**：`https://icon.fangbianmian.fun/`（写死在 `ApiClient` 里）
- **三个目录镜像**（`MirrorId`，按优先级回退）：
  1. `NAS`（IconHub API）：`https://icon.fangbianmian.fun/`
  2. `GITHUB`：`https://raw.githubusercontent.com/RANH-F/Smartisan-original-launcher/main/`
  3. `GITEE`：`https://gitee.com/RANH-F/Smartisan-original-launcher-download/raw/master/`
- **目录文件**（从镜像拉取）：`icons/catalog.json`、`icons/index.json`、`icons/search-index.json`、`icons/variants.json`、`icons/release.json`、`icons/releases/`、`icons/drawable/`（PNG 原图）

### 1.3 API 清单（53 个接口，全部实测）

**认证与用户**
- `v1/auth/login`、`v1/auth/register`、`v1/auth/email-code`（6 位邮箱验证码）、`v1/auth/refresh`（Token 刷新）、`v1/auth/me`、`v1/auth/logout`、`v1/auth/change-password`、`v1/auth/reset-password`
- `v1/users/me`、`v1/users/me/avatar`（头像上传）

**目录与图标**
- `v1/catalog`、`v1/catalog/revision`（目录版本号，用于增量同步）
- `v1/icons/search`、`v1/icons/categories`、`v1/icons/{source_id}`、`v1/icons/revoked`（已下架）

**投稿（Works）**
- `v1/works`、`v1/works/public`、`v1/works/public/{wid}`、`v1/works/{wid}`、`v1/works/{wid}/submit`、`v1/works/{wid}/versions`、`v1/works/{wid}/status`、`v1/works/{wid}/withdraw`、`v1/works/{wid}/apply-takedown`（申请下架）、`v1/works/{wid}/report`（举报）

**求图（Requests）**
- `v1/requests`、`v1/requests/mine`、`v1/requests/active-packages`、`v1/requests/ranking`、`v1/requests/{id}`、`v1/requests/{id}/resolve`（用图标解决请求）、`v1/requests/{id}/original-icon`、`v1/requests/{id}/votes`

**贡献者与排行**
- `v1/contributors/ranking`、`v1/contributors/{uid}`

**应用与更新**
- `v1/app/release`（最新版）、`v1/apps/autofill`（自动填充应用信息）、`v1/ping`

**管理员（`api/` 前缀）**
- `api/admin/works`、`api/admin/works/{wid}`、`api/admin/works/{wid}/approve`（通过并上架）、`api/admin/works/{wid}/reject`（退回）、`api/admin/works/{wid}/restore`（恢复上架）、`api/admin/works/{wid}/take-down`（下架）
- `api/admin/requests/{rid}/reject`
- `v1/admin/users`、`v1/admin/users/{uid}/role`（设角色）、`v1/admin/users/{uid}/status`（封禁/解封）、`v1/admin/icons/revoked`

### 1.4 Launcher 联动协议（最关键，最难绕开）

这是原版 README 说的“签名校验的本机接口”，实测如下：

**入口：ContentProvider**
- authority：`com.smartisan.iconhub.launcher.icons`，`exported=true`
- **签名校验**（`LauncherIconProvider.checkCaller()`，缺一不可）：
  - 调用方包名必须是 `com.smartisanos.launcher`
  - 且 `PackageManager.hasSigningCertificate("com.smartisanos.launcher", LAUNCHER_CERT, 1)` 必须通过
  - `LAUNCHER_CERT` 是 32 字节 SHA-256 指纹：`414a736325830c0357e6fc3977195ae0b0e42e48288624fbc2fc415df30566fa`
  - 校验失败抛 `SecurityException("Unsupported Launcher")`
- **重要**：这个指纹是原作者 Launcher 的签名。你复刻版要用**自己的证书**，桌面端也要改成信任你的指纹；直接用原版指纹是冒充签名，行不通也不该做。

**`call(method, arg, extras)` 的四个方法**
| 方法 | 作用 |
|---|---|
| `capabilities` | 返回 `Bundle{version=4}`（接口版本号，桌面端先握手） |
| `preferences` | 批量查偏好：入参 `packages`（字符串列表，最多 200 个），返回每个包的首选图标来源 |
| `setPreferredIcon` | 设置某个应用的首选图标 |
| `resolve` | 为指定包名/ Activity 解析最终要用的图标 |

**`openFile(Uri, mode)`**
- URI 形如 `content://com.smartisan.iconhub.launcher.icons/original/<sourceId>`（两段路径，第一段固定为 `original`，sourceId 限 `[A-Za-z0-9._~-]{1,255}`）
- 返回 PNG 的 `ParcelFileDescriptor`；本地没有就先从镜像下载原图（`RemoteIconSource.loadImage`），再返回
- 偏好变更后调用 `ContentResolver.notifyChange(content://com.smartisan.iconhub.launcher.icons)` 通知桌面刷新

**偏好存储**：`SharedPreferences("app_default_icon_prefs")`，按包名存首选图标来源。

**另外三个 Intent Action**（`MainActivity` 的 intent-filter，桌面端直接调起）：
- `com.smartisan.iconhub.action.PICK_ICON`（为某应用选图）
- `com.smartisan.iconhub.action.REQUEST_ADAPTATION`（为某应用求适配）
- `com.smartisan.iconhub.action.PREPARE_UPLOAD`（准备投稿/分享）
- 外加 `ACTION_SEND` + `image/png`（从别处分享一张 PNG 进来投稿）

**Manifest `queries` 里声明的**：`com.smartisanos.launcher`、`org.adw.launcher.THEMES`（标准图标包主题协议，可兼做第三方启动器的图标包）、`com.smartisan.iconhub.generated`。

### 1.5 数据模型（照着建表/建类）

**CatalogIcon（目录里的一枚图标）**：`sourceId`、`name`、`category`、`packages`（List<String>，可关联多个包）、`primary`、`file`（PNG 路径）、`sha256`、`publishedAt`、`declaredOrigin`、`terms`（授权说明）、`isPrimaryIconFlag`、`verifiedOfficialFlag`（官方认证）、`priorityTier`。

**CatalogFile（catalog.json）**：`apps`（包名→AppMeta）、`components`（组件→图标）、`identities`、`claimedSources`、`sharedSources`、`iconRefs`（计数）。

**IndexFile（index.json）**：`files`（路径→URL/相对路径）、`sha256`（路径→哈希，用于校验与增量更新）。

**CatalogData（内存里的目录快照）**：`icons`、`iconsByPackage`、`variantsByPackage`、`adaptedPackages`、`components`、`bySource`、`revision`、`snapshotId`、`mirror`、`checkedAt`、`stats`。

**WorkDto（投稿作品）**：`wid`、`name`、`packageName`、`activity`、`appLabel`、`category`、`style`、`license`、`notes`、`tags`、`iconUrl`、`source`、`status`（待审核/已上架/已退回/已下架）、`currentVersion`、`versions`（List<VersionDto>）、`rejectReason`、`submittedAt`、`publishedAt`、`createdAt`、`updatedAt`。

**其他关键类**：`ApiClient`（Retrofit 构建 + Token 自动刷新）、`IconHubRepo`（约 40 个仓库方法，与 ApiService 一一对应）、`IconCatalogRepository`（目录拉取/解析/缓存）、`MirrorFetcher` / `MirrorPolicy`（多镜像回退）、`CatalogParser` / `CatalogValidator`（解析与校验）、`IconDiskCache`（图标磁盘缓存）、`RemoteIconSource`（原图下载）、`AppUpdateManager` + `ApkSessionInstaller`（应用内更新，用 PackageInstaller 会话安装）、`CrashLogStore` / `DiagnosticReport`（崩溃与网络诊断）、`ChinesePinyin`（拼音搜索/排序）、`PngHeaderInspector`（PNG 头校验）、`SharedFlightCoordinator`（并发请求去重）。

### 1.6 UI 结构（底部 4 个 Tab）

| Tab | 内容 |
|---|---|
| 图标库（首页） | 分类筛选（全部分类 ▾）、搜索、图标网格、按数量显示（“全部图标 · N 枚”）、刷新、回顶部 |
| 应用 | 已安装应用列表、搜索、每个应用的图标状态（已适配/未适配）、点进单应用选图 |
| 排行榜 | 贡献者排行（月榜）、求图排行 |
| 我的 | 登录/注册、头像、昵称、改密码、我的投稿、我的请求、设置、关于、诊断 |

**主要流程**
- **图标详情**：大图预览、应用信息、来源、版本、作者、投票、举报（侵权/包名错误/尺寸异常/其他）、申请下架。
- **投稿**：选图（相册/分享进来的 PNG）→ 填包名、名称、分类、授权（license）→ 提交 → 状态跟踪（待审核/已退回可修改重传/已上架）。
- **求图**：为未适配应用创建请求 → 别人用图标“解决”它 → 投票。
- **管理员**：审核队列（待审核/已上架/已退回/已下架四个 Tab）、通过并上架（同步公开目录）、退回（必填原因，有预设：背景不透明/画质模糊/版权争议/包名不匹配）、下架、恢复上架并重建目录、用户管理（改角色、封禁）。
- **OTA**：检查 `v1/app/release` → 下载 APK → PackageInstaller 会话安装（`UpdateInstallReceiver` 收安装结果）。
- **登录**：邮箱 + 密码 + 6 位邮箱验证码；昵称可选；忘记密码走邮箱验证码重置；密码至少 8 位。

---

## 2. 复刻方案

### 2.1 总体架构（三件套）

```
┌──────────────────┐     HTTPS      ┌──────────────────┐
│  Android 客户端   │ ◄────────────► │  服务端 API       │
│  Kotlin+Compose  │  ContentProvider│  账号/投稿/求图/  │
│  单 Activity      │ ◄────────────► │  审核/排行榜     │
└──────┬───────────┘                └────────┬─────────┘
       │ 拉目录 JSON + PNG                  │ 生成目录
       ▼                                    ▼
┌──────────────────┐                ┌──────────────────┐
│  静态目录/镜像     │                │  对象存储 + 数据库 │
│  GitHub/Gitee/自有 │                │  PNG + 元数据     │
│  catalog.json 等  │                └──────────────────┘
└──────────────────┘
```

桌面联动是可选的：没有桌面端配合，客户端照样能当独立图标库 + 投稿工具用。

### 2.2 技术选型（建议与原版一致，资料最多）

| 层 | 选型 |
|---|---|
| Android | Kotlin + Jetpack Compose（单 Activity + Navigation）、Retrofit + OkHttp、Coil、Room（本地缓存）、DataStore（偏好）、Kotlin 协程 + Flow |
| 服务端 | Node.js（Fastify/Express）或 Go；先用一个即可。数据库 PostgreSQL（或先 SQLite 顶着）；对象存储放 PNG（S3/OSS/自建 MinIO） |
| 目录 | 沿用原版 JSON 文件格式（catalog.json / index.json / search-index.json / variants.json / release.json），客户端解析逻辑可直接复用思路 |
| 部署 | API 一台小 VPS 足够；静态目录直接放 GitHub/Gitee 仓库（免费、天然就是镜像） |

### 2.3 模块拆分与工作量（单人估算）

| 模块 | 内容 | 估算 |
|---|---|---|
| 目录拉取与解析 | MirrorFetcher（多镜像回退）、CatalogParser、IndexFile 校验（SHA-256）、磁盘缓存、增量更新（revision） | 3–4 天 |
| 图标库 UI | 分类、搜索（拼音）、网格、详情、刷新 | 3–4 天 |
| 应用列表 | 读已安装应用、匹配目录、未适配标记、单应用选图 | 2–3 天 |
| Launcher 联动 | ContentProvider（capabilities/preferences/setPreferredIcon/resolve/openFile）+ 签名校验 + 3 个 Intent Action | 3–4 天 |
| 账号 | 注册/登录/邮箱验证码/Token 刷新/头像/改密码 | 3–4 天 |
| 投稿 | 选图、PNG 校验、填表、上传、状态跟踪、修改重传 | 4–5 天 |
| 求图 | 创建请求、列表、解决、投票 | 3 天 |
| 排行榜 | 贡献者月榜、求图排行 | 1–2 天 |
| 管理员 | 审核队列、通过/退回/下架/恢复、用户管理 | 4–5 天 |
| OTA | 检查更新、下载、PackageInstaller 安装 | 2 天 |
| 服务端 | 上面全部接口 + 审核状态机 + 目录生成器（最关键） | 2–3 周 |
| **合计** | 客户端约 3–4 周；服务端约 2–3 周；可并行 | **约 4–6 周做到可用** |

### 2.4 分阶段路线图

**P0 — 纯本地版（第 1–2 周，先跑通主链路，以本地为主）**
1. 搭 Android 工程（Kotlin + Compose，minSdk 26）。
2. 本地图标库（默认图源）：把你的图标文件（PNG + 目录索引）放进 App 私有目录，或让用户选一个本地文件夹；本地解析目录（`index.json` / `catalog.json`，没有就从 `backup.xml` 的 `<icon>` / `<adaptation>` 生成），按 SHA-256 校验，磁盘缓存。**默认只读本地，不联网。**
3. 保留在线图源切换：在设置里留一个“图源”选项（本地 / GitHub / Gitee / IconHub API），沿用原版 `MirrorId` 的三镜像；用户切到在线时才走网络拉取 `index.json` + `catalog.json`；也可以设“本地缺图时自动回退在线下载”。
4. 图标库 UI：分类、搜索、网格、详情（图源切换入口放在图标库顶部或设置里）。
5. ContentProvider 联动：优先返回本地图标文件，本地没有且用户开了在线回退时再下载；先不做签名校验的桌面端，用自己的测试桌面或只验证 Provider 本身能被调通。
6. 目标：默认离线打开 App 就能看到你自己的图标、能搜、能选图；想联网时一键切图源。

**P1 — 账号与共创（第 3–4 周）**
6. 服务端上线：注册/登录/邮箱验证码/Token。
7. 投稿 + 求图 + 投票。
8. 排行榜。

**P2 — 管理与完善（第 5–6 周）**
9. 管理员审核（通过/退回/下架/恢复）+ 目录自动重建（审核通过后重新生成 catalog.json 并推送到镜像）。
10. OTA 更新、诊断上报、应用内反馈。

**P3 — 之后**
11. 画廊/壁纸、图标包导出（生成标准图标包 APK 供第三方启动器用，`org.adw.launcher.THEMES` 已预留）、多语言。

### 2.5 关键实现要点（照着抄思路，不抄代码）

1. **签名校验**：Provider 的 `checkCaller()` 先验包名再验 `hasSigningCertificate(..., SHA256, 1)`，失败直接抛 `SecurityException`。你的证书指纹自己生成，桌面端写死你的指纹。
2. **接口版本握手**：`capabilities` 返回版本号（如 `version=4`），桌面端先调它确认协议兼容，再调别的。
3. **批量偏好**：`preferences` 一次最多 200 个包，避免桌面逐个查询拖慢启动。
4. **原图回源**：`openFile` 本地没有就下载，下载完再返回文件描述符；下载要限流去重（`SharedFlightCoordinator` 的思路）。
5. **目录增量**：先拿 `v1/catalog/revision`（或 index.json 的 sha256），没变就不重新下载全量。
6. **图标校验**：上传时验 PNG 头、尺寸、透明通道、SHA-256，拒绝非透明底、模糊图（管理员退回预设就是按这个来的）。
7. **Token 刷新**：401 时用 refresh token 换新 access token 后重试一次（`ApiClient` 的做法），不要让用户反复登录。
8. **审核状态机**：投稿只有 `待审核 → 已上架 / 已退回 →（修改重传）→ 待审核`；下架是 `已上架 → 已下架 →（恢复）→ 已上架`；每次状态变迁都触发目录重建。
9. **目录生成器**：服务端审核通过后，把已上架作品重新生成 `catalog.json` / `index.json` / `search-index.json` / `variants.json`，推送到 GitHub/Gitee 镜像，客户端下次同步即生效。
10. **图源切换（本地为主，在线可选）**：抽象一个 `IconSource` 接口，本地源和三个在线镜像都实现它；`MirrorPolicy` 改成“本地优先 + 用户可选手顺序”：默认只读本地；用户在设置里选了在线图源后，该图源排到本地后面（或替代本地）；`preferences` / `resolve` / `openFile` 一律先查本地，本地缺失且在线可用时再回源。这样在线只是可选项，断网也不影响主流程。

### 2.6 风险与法律（先说清楚）

- **别直接复制**：原 App 的代码、图片、签名证书、后端数据都不要直接拿。功能可以学，实现自己写，否则是侵权。
- **图标版权是大头**：原库 5000+ 张图的来源和授权各不相同，有的有明确授权，有的只是社区投稿。你复刻时图标要自己画、自己约稿或用明确开源授权的图，不能把原库的图打包商用。
- **后端要自己养**：域名、服务器、对象存储、邮件发验证码都有成本；先用免费额度（GitHub/Gitee 做镜像、VPS 跑 API）能把成本压得很低。
- **桌面联动要两端配合**：只复刻 IconHub 这一端不够，桌面端也要认你的签名；如果你不打算自己写桌面，联动这部分可以先放一放，App 当独立图标库用。
- **不要冒充原作者**：包名、应用名、图标都别用原版的（`com.smartisan.iconhub` / Smartisan Icon），用你自己的，避免混淆和法律风险。

### 2.7 今天就能动手的第一步

1. 新建 Android 工程：Kotlin、Compose、minSdk 26、targetSdk 34。
2. 加依赖：Retrofit + OkHttp、Coil、Gson、Room、DataStore。
3. 先写死一个最小目录：照 `CatalogIcon` 的字段建一个本地 `catalog.json`，放 10 张测试 PNG。
4. 实现“拉取 → 解析 → 网格展示 → 点开详情”这一条线。
5. 再接 `ContentProvider`（先不验签名），用 `adb shell content call` 验证 `capabilities` 能返回版本号。
6. 这条线通了，再按 P0→P1→P2 往下加。

---

## 3. 附：反编译产物位置（都在你机器上）

- APK：`~/workspace/user/files/com.smartisan.iconhub-0.3.27_16_adgn.apk`（6.1 MB）
- 解包：`~/workspace/iconpack/iconhub/apk/`
- 反编译源码：`~/workspace/iconpack/iconhub/decompiled/sources/com/smartisan/iconhub/`（重点看 `data/ApiService.java`、`data/ApiClient.java`、`data/LauncherIconProvider.java`、`data/remote/`、`MainActivity.java`）
- 文案：`~/workspace/iconpack/iconhub/decompiled/resources/res/values/strings.xml`（755 条，中文，照着它能还原全部界面文案）
- 注意：反编译产物只供学习参考，不要直接复制到你的工程里。
