# 云端涂装系统与本地涂装装配设计契约

> 状态：**活跃（已上线并通过真机与 R2+EdgeOne 全链路压测）** · 最后编纂：2026-12-06
> 一句话结论：在「配置 → 涂装」交付双端联动的涂装市场与本地编辑生态（市场 / 我的下载 / 上传草稿 / 双向反馈中心 / 审核试用，以及涂装编辑本地图片直读），以 **R2 私有桶 + EdgeOne Core Shield 重叠预热 CDN + 客户端 `6` 并发/本地 Garage `3 GiB` 断流应急热备** 实现全链路高速分发，遵循游戏原生「每队 1 车贴 + 1 赛车服 + 2 头盔」槽位模型，以 **`256×256` 预览 + 全链路 `ALIV1` AES-256-GCM 密文与游戏内 `Texture2D` 纯内存注入** 保护云端创作。
> **相关文档**：[`LIVERY_CDN_RESEARCH.md`](LIVERY_CDN_RESEARCH.md)、[`PADDOCK_PLAN.md`](PADDOCK_PLAN.md)、[`AVATAR_OSS.md`](AVATAR_OSS.md)、[`../notes/CAR_IDENTIFICATION.md`](../notes/CAR_IDENTIFICATION.md)
> **证据图例**：`[V]` 源码 / 实测 / 命令实证 · `[?]` 窄分支待观察 · `[X]` 已证伪或被取代方案

---

## 1. 结论（最终落定架构与交互规范）

### 1.1 入口与总体导航 `[V]`

1. **配置页入口**：[`ConfigurePagerMiuix.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/configure/ConfigurePagerMiuix.kt) 在「响应曲线」与「杂项」之间设「涂装」卡片（[`PaintingIcon`](../../app/src/main/kotlin/tools/alamobile/mod/ui/CustomIcons.kt)）；对审核员外溢待办红点（同时汇总到「配置」底栏图标）。
2. **主二级页 `Route.Livery`**（[`LiveryMainScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryMainScreen.kt)）：内设 `NavigationBar` + `HorizontalPager` 两个 Tab——「市场」与「我的」，并在首次进入时弹出带滑动到底门控的《免责声明与创作规范》（`LiveryGuideDialog`，标题无冗余副标题）。
3. **车队统一命名**：全盘（市场、上传、审核、客户端与服务端展示名）统一使用 **`红牛二队`**（不再区分「赛牛」与「阿尔法托利」）；服务端检索 `Aliases` 仍保留旧名以兼容历史关键词搜索。

---

### 1.2 「市场」与「我的」页体系 `[V]`

1. **市场页**：
   - 顶部搜索框（「搜索涂装」）+ 右侧筛选按钮（排序：`相关性`/`更新时间`/`下载量`，默认无词按下载量、有词自动切相关性；类型：`全部`/`套装`/`车贴`/`头盔`/`赛车服`，包含语义；时代：`全部`/`主动空力车型`/`地面效应车型`）；支持 `PullToRefresh` 下拉刷新与 60s 默认首页 SWR 缓存。
   - 双列卡片：顶部 `1:1`（`256×256`）缩略图（右下/下边缘无圆角贴合标题区），右上角类型胶囊（蓝「现实涂装」/粉「虚构涂装」），左下角半透明下载量胶囊，下方居中标题（最多 2 行，`TextOverflow.Ellipsis`）。
   - **涂装详情 `Route.LiveryDetail`**（[`LiveryDetailScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryDetailScreen.kt)）：展示标题、下载次数、更新时间、简介、贡献者列表、按时代/车队分组的**仅包含槽位预览**（不填满则不显示缺失项）、详情 `ETag`/`304` 缓存与增量更新；下载完成后无需退页即刻切换为双按钮（「反馈问题 / 处理涂装 / 编辑涂装」与「一键应用」）；审核员查看他人原创虚构涂装时右侧对应入口为「处理涂装」（「向作者反馈」/「审核裁决」直接下架并可选处罚）。
2. **我的页**（去除小标题、独立卡片分隔，卡片按业务带数字红点）：
   - **涂装编辑**（[`LiveryEditScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryEditScreen.kt)）：区分「主动空力车型」（11 队 · 44 槽）与「地面效应车型」（10 队 · 40 槽）；每队 2×2 四宫格展示（车贴 / 赛车服 / 一号车手头盔 / 二号车手头盔，原厂默认槽位由 `assets/livery_stock/*.webp` 共 45 张图展示，预览图不可点击，仅底部下拉条目打开选择器）。
     - 槽位选择器列表自上而下依次为：**「选择本地图片」**（打开非 GMS 自绘选择器 `LiveryPngPickerHost`，**不做分辨率/比例/体积/PNG 限制校验**）→ **「`（本地）文件名`」**（仅当前槽位装配了本地图片时显示，单行 `TextOverflow.Ellipsis` 省略；再次选新本地图直接覆盖旧图；切回「原厂默认」或市场涂装后该项立即消失并清理本地文件）→ **「原厂默认」** → **已下载市场涂装列表**。
   - **我的下载**（[`LiveryDownloadsScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryDownloadsScreen.kt)）：「已缓存 N 套涂装」，支持下拉刷新；卡片展示标题、`xx 张    xxMB`（无版本号）、垂直居中删除按钮、横向可滚 `LazyRow` 缩略图、全宽「下载更新」或等宽「涂装详情」+「一键应用」。
   - **上传涂装**（[`LiveryUploadScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryUploadScreen.kt)）：顶部状态筛选下拉（全部 / 草稿 / 审核中 / 已上架 / 打回待编辑 / 违规删除等），保留全量提交历史（非同一套仅显最新）；仅「待审核/审核中」及「已上架且为当前市场最新版本」展示缩略图；待审支持左灰「撤回删除」与右蓝「重新编辑」，被认领审验中锁定无按钮。
     - 每次增删改实时自动防抖/串行保存草稿；编辑既有草稿/打回项走 `begin-edit` 快照，退出弹窗提示左灰「不保存」（`revert-edit`/`?discard=1`）右蓝「保存草稿」（`commit-edit`）；若目标市场涂装在架期间发生变更或删除，关联草稿自动置为 `draft_expired`（「草稿已失效」胶囊，无缩略图与操作按钮）。
   - **反馈中心**（[`LiveryFeedbackScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryFeedbackScreen.kt)）：底栏分「提交的反馈」与「收到的反馈」（空态「暂未收到用户和审核的反馈」），原创作者可在「收到的反馈」对用户/审核员转交的问题答复「核实并已处理」或「不予受理」。
   - **涂装审核与反馈处理**（[`LiveryModerationScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryModerationScreen.kt)，仅审核员可见）：动态跟随底栏切换顶栏标题；卡片展示「待认领」（红）/「其他审核已认领」（黄）/「我已认领」（蓝）、「全新上传」/「更新请求」与上传者/反馈人红字违规历史。审核详情默认开启「仅显示包含的涂装内容 / 仅显示变更内容」，变更槽位右上角带「新增」「替换 | 长按进行对比」「移除 | 长按进行对比」「改材质 | 长按进行对比」胶囊；底部三等宽按钮「重载」「释放」「裁决」（裁决弹窗不含冗余涂装名称；处理反馈弹窗不含涂装名称与反馈人）。

---

### 1.3 分类、赛历、校验与加密规范 `[V]`

| 项目 | 最终定案规则 | 实现入口 |
|---|---|---|
| **官方赛历** | 内置 **1950–2026** 全 F1 大奖赛 + 「季前涂装」（中英文数字间距自动规范化）；支持管理台在线热维护 | `LiveryCalendarCatalog.kt`、`0018`–`0021` SQL |
| **分类与标题** | **现实涂装**：常规 `{年份} 常规涂装`、特殊 `{年份} {大奖赛}特殊涂装`，取消「全套」门槛允许部分槽位；**虚构涂装**：套装/单张，作者自定义标题；同包同时仅允许 **1** 条活跃更新请求 | `constant/livery.go`、`uq_livery_active_update_pack` |
| **原创证明** | 仅「虚构原创」**全新上传**必传 1–6 张工程文件截图；**编辑更新**隐藏且服务端拒绝更新单上传证明 | `LiveryUploadScreen.kt`、`mobile_liveries.go` |
| **PNG 自动规范** | 硬性拒绝非 PNG、非 `1:1`、`＜256`、`＞8192`、`＞32MB`；统一 `≤1024→1024×1024`、`＞1024→2048×2048`；分级有损/PNG-8/降档压缩至 `≤2MB` | `LiveryPngProcessor.kt`、`service/livery_png.go` |
| **预览图与缓存** | 前后端统一 **`256×256` JPEG**；客户端 SHA-256 磁盘缓存（`livery_previews_256` 100MB LRU + `livery_proofs_full` 64MB）+ 并发去重；`.aliv` 采用 **`6` 并发**下载按 `(blob_sha256, blob_size)` 增量复用，CDN 仅在 `5s / 100 KB/s`（预览 `4s`）真断流时带 `?proxy=1` 走 VPS 有界 `3 GiB` 本地热备 | `LiveryClient.kt`、`LiveryStore.kt` |
| **审核裁决与上架分发** | 认领租约 **1 小时**、每审核员限领 **1 单**、后台 1 分钟定时释放超时认领；上传暂存留 VPS 本地 Garage，审批 `Approve` 开启 **16 并发 Fail-Closed 写 R2 + 重叠 `CoreShieldWarmSession` 预热** 后提交可见，随后后台 25-VIP 扩温；所有冷却默认 **3 天** | `controller/mobile_liveries.go`、`service/cdn_warmup.go`、`livery_feedbacks.go`、`livery_violations.go` |

---

## 2. 依据（游戏原生链与架构实证）

- **游戏原生加载链 `[V]`**：基于 `v8.1.0` `dump.cs` 与 `libil2cpp.so` 反汇编确认：车贴走 `CustomizedLiveries.GetLivery(teamId)` + `SaveLoadManager.loadSetLivery(teamId, out paint, out finish)`；头盔走 `PlayerPrefs("helmet" + driverId)` + `SaveLoadManager.loadCustomHelmet(driverId)`；赛车服走 `PlayerPrefs("suit" + teamId)` + `SaveLoadManager.loadCustomSuit(teamId)`（见 `OffsetTable.kt` 与 `CAR_IDENTIFICATION.md`）。`AssignCorrectMaterials` 会对车贴调用 `Texture2D.GetPixels32()`，故 `ImageConversion.LoadImage` 传入 `markNonReadable = false`。
- **端到端防提取与双轨注入 `[V]`**：云端涂装全链路以 `AES-256-GCM` 密文容器 `ALIV1` 落盘（`.aliv`），`livery_hook.c` 仅在内存中解密并调用 IL2CPP `Texture2D..ctor(2,2)` + `ImageConversion.LoadImage` 构建纹理后即擦除明文字节；同时拦截 `importExportCustomLiveries.ExportLivery` 防止游戏内导出相册。本地自选图写入 `liveries/local/`，仅允许在 `active_equipped.json` 加载（`trial_override.json` 恒设 `allow_raw = false`）。

---

## 3. 实现（核心文件映射）

- **客户端（`ala-mobile-tool`）**：
  - 核心模型/网络/缓存/图片处理：`app/src/main/kotlin/tools/alamobile/mod/livery/{LiveryModels,LiveryCalendarCatalog,LiveryPngProcessor,LiveryStockPreviews,LiveryClient,LiveryStore}.kt`
  - Compose Miuix 页面：`app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/{LiveryMainScreen,LiveryDetailScreen,LiveryDownloadsScreen,LiveryEditScreen,LiveryUploadScreen,LiveryFeedbackScreen,LiveryModerationScreen,LiveryComponents}.kt`
  - 原生 C 注入：`native/src/{livery_hook.c,livery_hook.h,aliv_crypto.c,aliv_crypto.h}`
  - 原厂预览资产：`app/src/main/assets/livery_stock/{livery_0..20,suit_*,helmet_*}.webp`
- **服务端与 Web 控制台（`../ala-mobile-paddock`）**：
  - 迁移：`migrations/{0018_liveries,0019_livery_catalog_1950_2017,0020_livery_preseason_rename,0021_livery_gp_spacing,0022_livery_feedbacks,0023_livery_v2,0024_livery_v3,0025_livery_r2_backend}.sql`
  - 后端服务与控制器：`constant/livery.go`、`model/livery.go`、`service/{r2,cdn_auth,cdn_warmup,livery_*}.go`、`controller/{mobile_liveries,livery_draft_helpers,livery_feedbacks,livery_violations,admin_liveries,admin_livery_storage}.go`
  - Web 控制台：`web/src/features/liveries/admin-liveries-page.tsx`、`web/src/routes/_authenticated/liveries-manage.tsx`、`web/src/features/system-settings/livery-storage.tsx`、`web/src/routes/_authenticated/system-settings/livery-storage.tsx`

---

## 4. 已否决的方案（保留记录，不要再试）

- **`[X]` 按 20/22 车手粒度拆分全套与赛车服（40/44 头盔）**：游戏原生每队仅 1 车贴、1 赛车服、2 头盔，`GameDatabase` 与 `sharedMaterialsManager` 无多余载体。
- **`[X]` 将云端涂装解密后的 `.tga` / `.png` 落盘走原生 `LoadTGA`**：无法防 Root 文件提取；云端市场/试用必须维持 `ALIV1` 内存解密（**注**：仅用户主动从手机挑选的无版权保护本地个人图片可走 `liveries/local/` 明文直读）。
- **`[X]` 早期定案「禁止涂装编辑导入本地图片」**（2026-12-03 定案 → **2026-12-05 被用户推翻取代**）：用户于 2026-12-05 明确要求在「涂装编辑」顶部增加「选择本地图片」直通选择器且不做校验；现以「`trial_override` 禁止明文 + `ALIV1` 密钥不进 DEX + `liveries/local/` 仅服务用户个人本地装配」维持云端资源防提取边界。
- **`[X]` 暴露 `512×512` 预览或原尺寸大图在市场预览**：统一收口为 `256×256` 有损 JPEG 预览；按槽位死板要求仅收严格 `2048`/`1024`（拒绝其它 1:1 PNG）也已被自动规范化流程取代。
- **`[X]` 在 Postgres `SELECT ... LEFT JOIN ...` 上写裸 `FOR UPDATE`**：真库报 SQLSTATE `0A000`，必须明确 `FOR UPDATE OF <主表别名>`。
- **`[X]` 把 `.aliv` 对称加密分片放进 Kotlin/Java 代码**：会在 DEX 中以明文或常量数组暴露给反编译工具。

- **`[X]` 在 `r2` 模式下通过预热标记屏蔽 `cdn_url`、把刚上架下载流暂导回 VPS**：轻量 VPS 出站带宽仅 ~54 Mbps，集中下载必打满限速；必须始终直指 CDN 并靠 `Approve` 重叠 `CoreShieldWarmSession` 提前点亮 EdgeOne 共享上层缓存，详情见 [`LIVERY_CDN_RESEARCH.md`](LIVERY_CDN_RESEARCH.md)。

---

## 5. 结论验收与待观察项

- **已验证 `[V]`**：前后端编译、`ala-mobile-paddock` 全套 PostgreSQL 17 串行集成测试、`:app:test`（`7/7`）/ `:app:lint` / `app-release.apk` DEX 验证；`paddock-api:2.0.0-liveries16` 与 R2 + EdgeOne `t=0s` 跨运营商压测通过，新版 Release APK 已安装至 `MEIZU_20`。
- **窄分支待观察 `[?]`**：EdgeOne 免费版在数百 GB/月纯图片 `.aliv` 负载下的长期风控表现与多审高并发现场；部分冷门格式（如 HEIC）在低版本 Android 上的 `BitmapFactory`/`ImageDecoder` 兼容性；长期运行后 `livery_local_previews` 空间巡检。
