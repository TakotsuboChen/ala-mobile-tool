# 云端涂装系统与本地涂装装配设计契约

> **状态**：活跃（已上线并通过本地原生 C 加速、v4 全流程、`liveries19` 25-VIP 高强压测、`1.0.6 Beta 1` 双端真机实时切换、`1.0.7 Alpha 1` 四态默认不修改与现实涂装元数据/官方色、`1.0.7 Fix 2` 上传分层与 `paddock-api:2.0.0-trial-cdn1` 审核试用 CDN/续传全链路验收） · 最后编纂：2026-12-26
> 一句话结论：在「配置 → 涂装」交付双端联动的涂装市场与本地编辑生态（市场 / 我的下载 / 上传草稿 / 双向反馈中心 / 审核试用，以及涂装编辑本地图片直读），以 **R2 私有桶 + 异步 `publishing` 全网 25-VIP 预热闸门 CDN + 客户端 `6` 并发/本地 Garage `3 GiB` 断流应急热备** 实现全链路高速分发与月度下载流量配额体系，遵循游戏原生「每队 1 车贴 + 1 赛车服 + 2 头盔」槽位模型，以 **`256×256` 预览 + 原生 C `liblivery-png.so` + 全链路 `ALIV1` AES-256-GCM 密文与游戏内 `Texture2D` 纯内存注入** 保护云端创作。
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
   - 卡片网格自适应列数（平板横屏 **6 列** / 竖屏 **4 列**，手机端恒保持 **2 列**；[`WindowSize.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/util/WindowSize.kt) 通过 `smallestScreenWidthDp >= 600` 与 `widthDp >= 560f` 双重门控隔离手机与窄分屏）：顶部 `1:1`（`256×256`）缩略图（右下/下边缘无圆角贴合标题区），右上角类型胶囊（蓝「现实涂装」/粉「虚构涂装」），左下角半透明下载量胶囊，下方居中标题（最多 2 行，`TextOverflow.Ellipsis`）。
   - **涂装详情 `Route.LiveryDetail`**（[`LiveryDetailScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryDetailScreen.kt)）：展示标题、下载次数、更新时间、简介、贡献者列表、按时代/车队分组的**仅包含槽位预览**（不填满则不显示缺失项）、详情 `ETag`/`304` 缓存与增量更新；下载完成后无需退页即刻切换为双按钮（「反馈问题 / 处理涂装 / 编辑涂装 / 撤回下架」与「一键应用」）；审核员查看他人涂装时，「向作者反馈」仅限原创虚构涂装，所有非原创涂装均提供「编辑涂装」（仅 1 位其他贡献者配「审核裁决」含撤回/处罚，多位或仅本人配「撤回下架」；`mod_removed` 仅原创或单贡献者包允许连带处罚，其余下架不牵连处罚）；查看大图支持社交媒体式下拉手势缩回。
2. **我的页**（去除小标题、独立卡片分隔，卡片按业务带数字红点）：
   - **涂装编辑**（[`LiveryEditScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryEditScreen.kt)）：区分「主动空力车型」（11 队 · 44 槽）与「地面效应车型」（10 队 · 40 槽）；与市场详情、审核预览、上传编辑/预览共 5 处统一复用 `LiveryDynamicSlotGridCard` 渲染每队「车贴 / 赛车服 / 一号车手头盔 / 二号车手头盔」（平板一行 **4 格**直排，手机保持 **2×2 田字格**；原厂默认槽位由 `assets/livery_stock/*.webp` 共 45 张图展示，预览图不可点击，仅底部下拉条目打开选择器）。
     - 槽位选择器列表自上而下依次为（四态模型，2026-12-22 定案）：**「选择本地图片」**（打开非 GMS 自绘选择器 `LiveryPngPickerHost`，**不做分辨率/比例/体积/PNG 限制校验**）→ **「`（本地）文件名`」**（仅当前槽位装配了本地图片时显示，单行 `TextOverflow.Ellipsis` 省略；再次选新本地图直接覆盖旧图；切回其他模式后立即消失并清理本地文件）→ **「不修改（保留你原本在游戏内自行配置的涂装）」**（**默认态**，下拉框外仅显示「**不修改**」，点开下拉显示完整文案；完全保留并可随时无损恢复用户在游戏内置涂装编辑器里的贴图与车队/车手/引擎/国籍/颜色配置）→ **「原厂默认」**（`isStockOverride = true` / `mode: "stock"`；强制将贴图与车队/车手名称、引擎、国籍、颜色一并切回游戏原厂且不改写用户存档）→ **已下载市场涂装列表**。
     - **现实涂装元数据与 F1 官方色自动注入（2026-12-22 定案）**：内置 `assets/f1_history_meta.json`（覆盖 1950–2026 全部 187 车队与 863 车手、按赛季具体型号引擎、266 国旗 ISO2 国籍、FastF1 + 历史官方主副色）。当车贴装配现实涂装（常规/特殊）时自动应用官方英文队名、当季具体引擎型号、车队国籍与官方主副色（压过贴图 4px 色标）；当头盔装配现实涂装时自动应用车手纯英文姓名、官方 3 字母简写与国籍（`Zhou Guanyu` 特例全名显示 `Zhou Guanyu`、选车手按钮显示 `Zhou`、简写 `ZHO`）；所有注入字符串强制 **100% 纯可打印 ASCII（`0x20..0x7E`）** 且车手姓名严格两段 `FirstName LastName`（去 `Jr.`/`Sr.`、多词以连字符连接，单测 `LiveryHistoryMetaTest` 锁死）。虚构涂装、本地图片或缺失元数据自动回落用户游戏内配置；存量已下载市场包通过 `MAILBOX_ACTIVE_SCHEMA_VERSION = 4` + `App.syncMailboxAsync` 本地回填与静默无配额 `fetchPackDetail` 自动生效，无需在「我的下载」重新下载。
   - **我的下载**（[`LiveryDownloadsScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryDownloadsScreen.kt)）：使用文件夹图标入口；展示「已缓存 N 套涂装」与月度可用流量卡片（支持打开详情 / 赞助提额流），支持下拉刷新；卡片展示标题、`xx 张    xxMB`（无版本号）、垂直居中删除按钮、横向可滚 `LazyRow` 缩略图、全宽「下载更新」或等宽「涂装详情」+「一键应用」。
   - **上传涂装**（[`LiveryUploadScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryUploadScreen.kt)）：顶部状态筛选下拉（全部 / 草稿 / 审核中 / 审核通过，正在缓存 `publishing` / 已上架 / 打回待编辑 / 违规删除 / 审核撤回等），保留全量提交历史并**全链路显示审核员备注 `review_note`**；仅「待审核/审核中/正在缓存」及「已上架且为当前市场最新版本」展示缩略图；待审支持左灰「撤回删除」与右蓝「重新编辑」，被认领审验中及缓存上架中锁定无按钮。退出试用时清理全部试用槽且「退出试用」按钮占满宽度。
     - 每次增删改实时自动防抖/串行保存草稿；编辑既有草稿/打回项走 `begin-edit` 快照，退出弹窗提示左灰「不保存」（`revert-edit`/`?discard=1`）右蓝「保存草稿」（`commit-edit`）；若目标市场涂装在架期间发生变更或删除，关联草稿自动置为 `draft_expired`（「草稿已失效」胶囊，无缩略图与操作按钮）。
   - **反馈中心**（[`LiveryFeedbackScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryFeedbackScreen.kt)）：底栏分「提交的反馈」与「收到的反馈」（空态「暂未收到用户和审核的反馈」），统筹包问题反馈与赞助提额证明（`feedback_type='sponsor_proof'`），并展示核验备注 `handle_note`；原创作者可在「收到的反馈」对用户/审核员转交的问题答复「核实并已处理」或「不予受理」。
   - **涂装审核与反馈处理**（[`LiveryModerationScreen.kt`](../../app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryModerationScreen.kt)，仅审核员可见）：审核队列与反馈处理统一胶囊状态语义；审核列表卡片与审核预览页作品说明统一以「**简介：**」为前缀（对齐详情页/上传页/Web 后台）；审核详情默认开启「仅显示包含的涂装内容 / 仅显示变更内容」，反馈处理亦支持单审核员 `1h` 互斥认领/释放及赞助截图核验与永久提额结算。本人认领项在队列/反馈列表恒置顶（客户端 `sortModQueueForDisplay`/`sortModFeedbacksForDisplay` 确定性重排 + `animateItem()` 动效 + 顶部锚点保护与 `LiveryStore` 快照直驱，消除认领与返页闪现）。全部 `OverlayDialog` 统一为正文/表单区 `weight(1f, fill = false).verticalScroll(...)` 防止键盘弹起挤压按钮，输入框标签简洁，且**所有审核与处理反馈操作弹窗内严禁展示目标详情、反馈正文、用户备注或截图**（全部详情留在外层卡片/详情页）。全涂装 6 个二级页（广场/上传/下载/反馈中心/审核/详情）统一使用 `NavEntry` 级 `ViewModel` + `rememberSaveable` `scrollResetSeq` + `LiveryStore` epoch 增量校准，子页返回保留滚动与分页状态无闪现回顶。

---

### 1.3 分类、赛历、校验与加密规范 `[V]`

| 项目 | 最终定案规则 | 实现入口 |
|---|---|---|
| **官方赛历** | 内置 **1950–2026** 全 F1 大奖赛 + 「季前涂装」（中英文数字间距自动规范化）；支持管理台在线热维护 | `LiveryCalendarCatalog.kt`、`0018`–`0021` SQL |
| **分类与标题** | **现实涂装**：常规 `{年份} 常规涂装`、特殊 `{年份} {大奖赛}特殊涂装`（同年份/分站若同时存在地效与空力两套则自动追加 `（地效）` / `（空力）` 后缀并同步历史套装），取消「全套」门槛允许部分槽位；**虚构涂装**：套装/单张，作者自定义规范化同名互斥标题；全流程支持编辑会话锁（`/v1/liveries/locks/*`，90s TTL）与审核态互斥（`uq_livery_submissions_active_lock_key`） | `constant/livery.go`、`controller/livery_locks.go`、`0027`–`0028` SQL |
| **原创证明** | 仅「虚构原创」**全新上传**必传 1–6 张工程文件截图；**编辑更新**、作者主动撤回草稿与审核员仅撤回下架退回重编（`mod_removed` + `skip_proof_requirement`）豁免重传；违规删除按更新/原包粒度区分不误删已在架包 | `LiveryUploadScreen.kt`、`mobile_liveries.go`、`livery_feedbacks.go` |
| **图片自动规范与 C 加速** | 原生保留 **PNG / JPG** 编码（JPG 按 `[95..55]` 质量阶梯压缩 `≤2MB`，`ImageConversion.LoadImage` 双格式原生解码）；本地极速预检（`quickInspectBytes`）合格直通；PNG 走 `liblivery-png.so` 6-bit 与 Median-Cut 256 色 PNG-8 压缩 | `LiveryPngProcessor.kt`、`native/src/livery_png_fast.c`、`service/livery_png.go` |
| **下载配额与赞助提额** | 每月 **200 MB** 基础 + 每贡献过审涂装 **+20 MB/月** + 赞助每元 **+20 MB/月**永久加成（精确到分四舍五入，北京时间每月 1 日 00:00 重置，审核员无限）；违规或取消按比例核减 | `0026_livery_v4_quota_async_claims.sql`、`service/livery_quota.go`、`LiveryQuotaDialogs.kt` |
| **预览图、下载计数与缓存** | 前后端统一 **`256×256` JPEG**；双线程节流预取避免首页抢占主加载；下载次数按实际下载与更新同步累计；最近更新说明（`last_update_note`）随检查更新与详情页展示；`.aliv` **`6` 并发**增量复用（`(blob_sha256, blob_size)`） | `LiveryClient.kt`、`LiveryStore.kt`、`0027` SQL |
| **审核裁决与全网缓存上架** | 审核与反馈认领租约各 **1 小时**、每审核员各自限领 **1 单**、后台 1 分钟定时释放；上传暂存留 VPS 本地 Garage，审批通过后先进入异步 **`publishing`（「审核通过，正在缓存」，对市场不可见）**，16 并发 Fail-Closed 写 R2 并流水线推进 **`NationwidePublishWarmSession`** 扫完全国 ~25 个三网单播 VIP（含健康种子切换与 `deadVIPStrikeThreshold=3` 死节点熔断）后切换 `'approved'` 上架，所有冷却默认 **3 天** | `controller/mobile_liveries.go`、`service/cdn_warmup.go`、`livery_feedbacks.go`、`livery_violations.go` |

---

## 2. 依据（游戏原生链与架构实证）

- **游戏原生加载链 `[V]`**：基于 `v8.1.0` `dump.cs` 与 `libil2cpp.so` 反汇编确认：车贴走 `CustomizedLiveries.GetLivery(teamId)` + `SaveLoadManager.loadSetLivery(teamId, out paint, out finish)`；头盔走 `PlayerPrefs("helmet" + driverId)` + `SaveLoadManager.loadCustomHelmet(driverId)`；赛车服走 `PlayerPrefs("suit" + teamId)` + `SaveLoadManager.loadCustomSuit(teamId)`（见 `OffsetTable.kt` 与 `CAR_IDENTIFICATION.md`）。`AssignCorrectMaterials` 会对车贴调用 `Texture2D.GetPixels32()`，故 `ImageConversion.LoadImage` 传入 `markNonReadable = false`。
- **端到端防提取与双轨注入 `[V]`**：云端涂装全链路以 `AES-256-GCM` 密文容器 `ALIV1` 落盘（`.aliv`），`livery_hook.c` 仅在内存中解密并经 `AImageDecoder` + `LoadRawTextureData`（回退 `ImageConversion.LoadImage`）构建纹理后即擦除明文字节；同时拦截 `importExportCustomLiveries.ExportLivery` 防止游戏内导出相册。本地自选图以非媒体扩展名 **`.aloc`** 写入 `liveries/local/`（避免 Android 16+/17 `MediaProvider` `isOwnedPhotosEnabled` 对 `.jpg`/`.png` 媒体后缀跨包 FUSE 返回 `EACCES` 并防止系统相册扫出副本；仅允许 `active_equipped.json` 加载，`trial_override.json` 恒设 `allow_raw = false`），并在 `proxy_get_livery` / `match_player_prefs_slot` / `is_driver_helmet_custom` 声明自定义槽位前经 `slot_blob_is_readable()`（GPU 池命中直过，否则 `open(O_RDONLY)` 实测可读）防白模兜底。
- **跨进程即时切换与 `UnityMain` 运行期场景刷新 `[V]`**：`LiveryStore` 在 `saveEquippedMapLocked`、`installTrialOverride` 及有活跃试用时的 `clearTrialOverride` 后发送 `tools.alamobile.mod.LIVERY_UPDATE` 定向广播，游戏侧 `ConfigReceiver` 经 `NativeBridge.notifyLiveryLiveUpdate()` 触发重同步与 `UnityMain` 刷新；后台切回前台由 `Rewired.InputManager_Base.OnApplicationFocus`（`0x2C70F88`）复检文件指纹（含 `st_ino`）并交 `EventSystem.Update`（`0x3563C48`）按需调度刷新车库/发车格/赛中 7 类组件（详见 [`TECHNICAL_ANALYSIS.md`](../TECHNICAL_ANALYSIS.md) §6），禁止在 `UnityMain` 高频轮询 FUSE `stat()`。

---

## 3. 实现（核心文件映射）

- **客户端（`ala-mobile-tool`）**：
  - 核心模型/网络/缓存/图片处理：`app/src/main/kotlin/tools/alamobile/mod/livery/{LiveryModels,LiveryCalendarCatalog,LiveryHistoryCatalog,LiveryPngProcessor,LiveryNativePng,LiveryStockPreviews,LiveryClient,LiveryStore}.kt`、`app/src/test/kotlin/tools/alamobile/mod/livery/{LiveryHistoryMetaTest,LiverySwapReuseAndMetaTest}.kt`
  - Compose Miuix 页面：`ui/util/WindowSize.kt`、`app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/{LiveryMainScreen,LiveryDetailScreen,LiveryDownloadsScreen,LiveryEditScreen,LiveryUploadScreen,LiveryFeedbackScreen,LiveryModerationScreen,LiveryComponents,LiveryQuotaDialogs}.kt`
  - 原生 C 注入与压缩：`native/src/{livery_hook.c,livery_hook.h,aliv_crypto.c,aliv_crypto.h,livery_png_fast.c}`
  - 原厂预览与历史元数据资产：`app/src/main/assets/livery_stock/{livery_0..20,suit_*,helmet_*}.webp`、`app/src/main/assets/f1_history_meta.json`
- **服务端与 Web 控制台（`../ala-mobile-paddock`）**：
  - 迁移：`migrations/{0018_liveries,0019_livery_catalog_1950_2017,0020_livery_preseason_rename,0021_livery_gp_spacing,0022_livery_feedbacks,0023_livery_v2,0024_livery_v3,0025_livery_r2_backend,0026_livery_v4_quota_async_claims}.sql`
  - 后端服务与控制器：`constant/livery.go`、`model/livery.go`、`service/{r2,cdn_auth,cdn_warmup,livery_*}.go`、`controller/{mobile_liveries,livery_draft_helpers,livery_feedbacks,livery_violations,admin_liveries,admin_livery_storage,livery_v4_integration_test,livery_highload_stress_test}.go`
  - Web 控制台：`web/src/features/liveries/admin-liveries-page.tsx`、`web/src/routes/_authenticated/liveries-manage.tsx`、`web/src/features/system-settings/livery-storage.tsx`、`web/src/routes/_authenticated/system-settings/livery-storage.tsx`

---

## 4. 已否决的方案（保留记录，不要再试）

- **`[X]` 按 20/22 车手粒度拆分全套与赛车服（40/44 头盔）**：游戏原生每队仅 1 车贴、1 赛车服、2 头盔，`GameDatabase` 与 `sharedMaterialsManager` 无多余载体。
- **`[X]` 将云端涂装解密后的 `.tga` / `.png` 落盘走原生 `LoadTGA`**：无法防 Root 文件提取；云端市场/试用必须维持 `ALIV1` 内存解密（**注**：仅用户主动从手机挑选的无版权保护本地个人图片可走 `liveries/local/` 明文直读）。
- **`[X]` 早期定案「禁止涂装编辑导入本地图片」**（2026-12-03 定案 → **2026-12-05 被用户推翻取代**）：用户于 2026-12-05 明确要求在「涂装编辑」顶部增加「选择本地图片」直通选择器且不做校验；现以「`trial_override` 禁止明文 + `ALIV1` 密钥不进 DEX + `liveries/local/` 仅服务用户个人本地装配」维持云端资源防提取边界。
- **`[X]` 暴露 `512×512` 预览或原尺寸大图在市场预览**：统一收口为 `256×256` 有损 JPEG 预览；按槽位死板要求仅收严格 `2048`/`1024`（拒绝其它 1:1 PNG）也已被自动规范化流程取代。
- **`[X]` 在 Postgres `SELECT ... LEFT JOIN ...` 上写裸 `FOR UPDATE`**：真库报 SQLSTATE `0A000`，必须明确 `FOR UPDATE OF <主表别名>`。
- **`[X]` 把 `.aliv` 对称加密分片放进 Kotlin/Java 代码**：会在 DEX 中以明文或常量数组暴露给反编译工具。

- **`[X]` 在 `r2` 模式下通过预热标记屏蔽 `cdn_url`、把刚上架下载流暂导回 VPS**：轻量 VPS 出站带宽仅 ~54 Mbps，集中下载必打满限速；必须始终直指 CDN 并靠 `publishing` 状态完成 `NationwidePublishWarmSession` 全网 25-VIP 预热后再切 `'approved'` 对外上架，详情见 [`LIVERY_CDN_RESEARCH.md`](LIVERY_CDN_RESEARCH.md)。
- **`[X]` 在持有 `pgxpool` 事务 `tx` 期间调用需另借 `pool` 连接的辅助函数**：`model/db.go` `MaxConns=12`，12 并发 `POST /packs/:id/download` 会引发全池自死锁直到 120s context 超时 `500`；已将该类读取移至 `tx.Commit()` 之后。
- **`[X]` 在运行期刷新车贴时清空 `_MainTex` 或不还原 `carModifier.Start` 头盔快照直接切回原厂**：游戏实际读取 `"_MainTex1"` + `"_BumpMap1"`（GOT 实证 `0x3735650`/`0x3739ff8`），清空 `_MainTex` 会继续命中 `sharedMaterialsManager` 早期跳过分支；赛中原厂头盔资产在替换后即被丢弃，不提前以 `GCHandle` 固定快照就无法运行期还原。
- **`[X]` 不比对 `st_ino` 或在 `UnityMain` 每帧轮询 FUSE `stat()`**：原子替换写若碰巧秒级同 `mtime`+同长度会漏刷新，加 `st_ino` 并配合 `ACTION_LIVERY_UPDATE` 广播 + 单次切前台焦点复检即可兼顾零漏检与零卡顿。
- **`[X]` 在 `isApprovedHistory == true` 时拿更新后的 `liveItems` 当 `old_preview_url` 对比，或审核通过合并时直接删除旧 `preview_key`**：会导致有 `flag_overrides` 的新增槽位（如 `2026 美国特涂` `01a28f71`）与自己撞车误标「替换 | 长按进行对比」且长按无画面变化，或无 `flag_overrides` 的替换槽位（如 `2026 常规涂装` `01a28f70`）误标「新增」并永久丢失历史对比能力。正确做法：仅删大体积旧 `.aliv` `blob_key`，永久保留旧 `256×256` `preview_key` 并固化快照（详见 §5）。
- **`[X]` 在 `LiveryDownloadsScreen` 更新完单卡后立即按 `hasUpdate` 重排列表**：`LazyListState` 会锚定 `firstVisibleItemKey` 跟随刚更新完的卡片瞬间滚到列表底部；须冻结 `displayOrder`（仅首次加载与下拉刷新重排）。
- **`[X]` 在 `Android/media/<game_pkg>/liveries/local/` 下以 `.jpg` / `.png` 媒体后缀落盘本地涂装且 `proxy_get_livery` 不校验文件可读性**（2026-12-22 OnePlus PKG110 / Android 17 / ColorOS V17 实证）：AOSP Android 16+ `MediaProvider.shouldBypassFuseRestrictions()` 引入 `isOwnedPhotosEnabled` 照片隔离，模块进程创建的媒体后缀文件即使落在游戏自有 `Android/media/<game_pkg>/` 下，也会因 `MEDIA_TYPE_IMAGE` + `owner_package_name != 游戏包名` 且游戏无 `READ_MEDIA_IMAGES` 被 FUSE 直接返回 `EACCES`；未做可读校验的 `proxy_get_livery` 提前返回 `"ala_*_custom"` 后 `loadSetLivery` 拿不到纹理直接导致全白模与 `SetLivery` 托管异常。现已统一改用非媒体后缀 `.aloc` + `App.syncMailboxAsync` 启动/恢复自动 `copyLocal` 迁移旧图 + `slot_blob_is_readable()` 防白模兜底。
- **`[X]` 为姓前名后车手（`Zhou Guanyu`）仅在 `CarsMenuHandler.ChangeCar` / `RefreshCarName` 交换 `firstName`/`lastName` 而不拦截 `ShowTheDriversInSelection`**（2026-12-22 `MEIZU_20` 实机复现）：全名正确拼出 `Zhou Guanyu`，但同一方法随后把已被替换成 `"Guanyu"` 的 `rdd.lastName` 传给 `CarsMenuHandler.ShowTheDriversInSelection(drvOne, drvTwo)`，致选车手按钮显示 `"Guanyu"`。现已同步 hook `ShowTheDriversInSelection`（`0x17C962C`）把 `driver_first` 映回 `driver_last`（`"Zhou"`）。
- **`[X]` 向游戏注入含非 ASCII 变音拉丁字母（如 `Pérez`、`Hülkenberg`、`Räikkönen`）或超过两段/含 `Jr.`/`Sr.` 的车手姓名**（2026-12-22 `MEIZU_20` 实机反馈）：Ala Mobile 内置 TMP 字体图集对非 ASCII 字母渲染适配极差，多段姓名亦破坏游戏 UI 分段；现已全量规范为纯可打印 ASCII（`0x20..0x7E`）与严格两段 `FirstName LastName`（如 `Carlos Sainz`、`Nyck De-Vries`）并以单测锁死。
- **`[X]` 增量更新时逐项就地 `CrossPkgMailbox.copyLocal(src, dst)` 复用 `.aliv` 且仅按 `fileLength` 判定完好**（2026-12-26 `1.0.7` 线上迈凯伦头盔事故实证）：服务端 `ON CONFLICT (pack_id, era, team_id, slot_type) DO UPDATE` 互换头盔后保留原 `itemId` 且按 `helmet_1` → `helmet_2` 排序，就地复制第一步把 `helmet_1` 覆写成 `helmet_2` 后，第二步又把刚被污染的 `helmet_1` 拷回 `helmet_2`，导致双车手同盔并同步污染 `GameMirror`。现已改为两阶段 `.stage` 暂存 + 实盘 SHA-256 校验后再统一原子提交（`LiveryClient.executeTwoPhaseLocalReuse`）。
- **`[X]` `LiveryStore.syncPackMeta` / `syncPackDriverMeta` 不校验 `blobSha256` 直接拿远端最新版车手元数据覆写本地旧版槽位**（2026-12-26 同起事故前半段）：会导致本地尚未更新 `.aliv` 时车手名先被换新、游戏内名盔反转。现已通过 `shouldSyncSlotMeta` 锁死同 `blobSha256`（或版本不落后）方可同步槽位级元数据。
- **`[X]` 审核试用更新单将原包已上架 R2 槽位全部经 VPS 代理串流（`allowRedirect=false` 且不下发 `cdn_url`）、且客户端不复用本地市场 `.aliv`**（2026-12-26 小米 `elish` 44 槽更新单 `01a2b1f3` 实证）：仅改 7 槽却从 VPS 串流全部 44 槽（~39.4 MB）耗时 ~80s，极易被系统切后台/省电断网打断。现已改为服务端 `trial-manifest` 下发原包 `cdn_url`、`trial-blob` 原包槽位按 `proxy!=1` 放行 `302` 跳 EdgeOne CDN（`Cache-Control: no-store`），客户端优先本地市场两阶段 0 流量复用再走 CDN→`?proxy=1` 回退。
- **`[X]` `purgeExpiredTrialIfLocalExpired()` 在 `readActiveTrialInfo() == null` 时无条件 `pruneUnreferencedTrialBlobs(emptySet())`**（2026-12-26 同起事故实证）：试用下载全量完成后才写 `trial_override.json`，中途断网刷新页面后把刚下好的 20–30 个 `.aliv` 全部清空，彻底摧毁按 SHA 命名的断点续传，导致每次「重载」从 0/44 重头来。现已改为仅在 `reconcileTrialOverride` 确认无活跃认领且无在途下载（`trialDownloadInFlight == 0`）时清理孤儿文件。
- **`[X]` 二进制下载仅对建连/拿响应头做 0ms 重试、读 `resp.body?.bytes()` 抛 `SocketException` 直接失败并取消整批 44 槽**（2026-12-26 同起事故实证）：HyperOS 后台瞬断报 `Software caused connection abort` 紧跟 `UnknownHostException`（8ms 内即二次失败）导致单槽失败即全批中止。现已将读正文纳入 3 次退避重试（`400ms / 1200ms` + `rotatePool`，4xx 快失败），并接入 `onProgress` 实时展示下载进度。

---

## 5. 结论验收与待观察项

- **已验证 `[V]`**：前后端编译（`bun run typecheck && bun run lint && bun run build` 0 errors）、`ala-mobile-paddock` 全套 PostgreSQL 17 串行集成/高强压测（`go vet ./... && go test -p 1 -count=1 ./...` 及 `-race` 全绿，`TestLiveryHighLoadEndToEndNationwideSimulation` `768/768` 预览 `HIT` + `128/128` 下载 `HIT`）、`:app:test`（`11/11 LiveryOptimizationTest`）/ `:app:lint` / `:app:assembleRelease` 通过；`paddock-api:2.0.0-liveries19` 线上 4 作者 12 槽实测 20 个国内单播 VIP `240/240` `t=0s` 预览 `HIT`、`125/126` `.aliv` `HIT`（`0` 库表/R2 残留），`1.0.6 Beta 1 (106210)` Release APK（含游戏内实时切换涂装、自定义↔原厂头盔与车贴可逆刷新及审核列表/预览页「简介：」文案对齐）已双端安装至 `MEIZU_20` 与 `OPD2413`（一加平板 2 Pro）实测通过并清理回空市场初始态。
- **窄分支待观察 `[?]`**：EdgeOne 免费版在数百 GB/月纯图片 `.aliv` 负载下的长期风控表现及 `43.174.*` Anycast 节点的公网路由稳定性；服务端 [`mobile_liveries.go`](../../../ala-mobile-paddock/controller/mobile_liveries.go) / [`livery_feedbacks.go`](../../../ala-mobile-paddock/controller/livery_feedbacks.go) PostgreSQL `ORDER BY (claimed_by = $1) DESC` 在 `claimed_by IS NULL` 时因 `NULLS FIRST` 仍将未认领排在自己认领前的 SQL 排序待后续随服务端发版修正（客户端已通过 `sortModQueueForDisplay` / `sortModFeedbacksForDisplay` 兜底置顶）；部分冷门格式（如 HEIC）在低版本 Android 上的 `BitmapFactory`/`ImageDecoder` 兼容性；长期运行后 `livery_local_previews` 空间巡检。
- **`2026-12-20` 增量演进（`1.0.6 Beta 2 / 106220` + `paddock-api:2.0.0-liveries28`） `[V]`**：
  - **迁移 `0029`–`0032`**：个性化推荐排序信号与算法（无搜索默认「推荐 / 下载量 / 更新时间」，有搜索默认「相关性 / 下载量 / 更新时间」）、Bot 新人提醒与待审半小时定时播报、1950–2026 官方中文涂装车队与车手名录（`f1_history_zh.json` 双端同源）、每月免费基础流量 `200MB → 120MB` 并一次性清零 `user_livery_quota_usage.used_bytes`（保留 `user_livery_sponsor_grants` 与 `+20MB` 机制）。
  - **模型/涂装车队与头盔车手规则**：除 2026/2023 外分离模型车队与涂装车队（已配对涂装车队在其他车队隐藏）；有图的头盔槽位图片正下方显示原生 `LiveryCompactSlotDropdown` 必填车手（空槽位或未选涂装车队时完全隐藏），预览直显车手头盔名。
  - **审核历史与变更展示**：审核与反馈均支持切换「待处理 / 历史记录」并分行展示时间、人员；`change_status` 拆分为 `updated_flags`（真实材质变更才开长按对比并刷新左下角材质）与 `updated_meta`（仅改车队/车手元数据，不在图片上叠角标），旧→新内容直接显示在对应字段处（车队副标题与头盔图正下方省略冗余前缀并保持四宫格齐平）；全部红点通过 `totalMine` 外溢至底栏「配置」。
  - **`2026-12-20` 下午演进（`paddock-api:2.0.0-liveries31` + `1.0.6 Beta 2` 增量构建） `[V]`**：
  - **审核历史快照与旧预览图永久保留**：`model.StagedSubmissionItem` 新增 `change_status`、`approved_preview_key`/`backend`、`old_preview_key`/`backend`、`old_paint_metallic`/`old_finish_matte`、`old_display_team_name`/`old_driver_name`；`DeletedSlotSnapshot` 记录被删槽位元数据与 `preview_key`/`backend`。审核通过合并仅删除旧 `.aliv` `blob_key`、保留 `256×256` 旧 `preview_key`（独立 `removedPrevKeys` 集合维持封面回退判断），并在 `staged` 分支统一输出 `old_driver_name`/`driver_changed` 与 `old_display_team_name`/`display_team_changed`；`MobileLiverySubmissionPreviewGet` 与 `buildModMergedSlots` 在历史已通过单优先锁定 `approved_preview_key`。
  - **存量历史回填**：已核实 CDN 四张旧图 `01a24ae5-*_1.jpg` 均 `HTTP 200` 且与 `_3.jpg` SHA-256 互换，精确回填 `01a28f70`（`2026 常规涂装` 马丁/迈凯伦四头盔 `replaced` + 旧图 + 旧车手名）与 `01a28f71`（`2026 美国特涂` 两新增 `helmet_2` `added` + `approved_preview_key`；被删 `1:15:helmet_1` / `1:19:helmet_1` 旧图已被旧代码删掉，显示红色「移除」占位）。
  - **「涂装编辑」与下载车手名同步**：`/v1/liveries/packs/:id/download` 及本地 `DownloadedSlotRecord`/`EquippedSlotRecord` 补齐 `driver_id`/`driver_name`；`LiveryEditScreen.kt`（底栏「涂装编辑」）槽位卡片与弹窗标题改为 `slotDisplayLabel(slotType, driverName)`，缺车手名时按 `packId` 自动 `fetchPackDetail` → `syncPackDriverMeta` 补写本地缓存免重下。
  - **「我的下载」与历史文案**：`LiveryDownloadsScreen.kt` 冻结 `displayOrder` 防重排闪现、补充卡片过渡动画与顶部蓝色满宽「全部更新」；审核/问题历史卡片及详情统一为 `上传者/反馈者 → 提交时间 → 审核人/处理人 → 审核时间/处理时间 → 简介/问题描述/审核备注`；入群欢迎语更新且收到 `"我知道了"` 后直接引用用户该条 `msgID` 回复 `"新人提醒已消除。"`；账号设置 `AccountSettingsScreen.kt` 修正 `daysText` 拼接多余空格。
  - **待验证 `[?]`**：`MEIZU_20` 新装 APK 上目视复核「我的下载」全部更新动画、`LiveryEditScreen` 车手头盔标题、`01a28f70` 四头盔长按对比与 `旧车手 → 新车手`、`01a28f71` 两新增两移除、群内新人欢迎语及 `"新人提醒已消除。"`。
- **`2026-12-22` 本地涂装 `.aloc` 非媒体后缀与防白模兜底（`1.0.7 Alpha 1 / 107110`） `[V]`**：
  - 针对 Android 17（OnePlus PKG110 / ColorOS V17）本地选图变全白模问题，已定位为 AOSP Android 16+ `MediaProvider` `isOwnedPhotosEnabled` FUSE 拦截跨包创建的 `.jpg`/`.png` 媒体文件（返回 `EACCES`）。`LiveryStore.equipLocalSlot` 改为落盘 `.aloc`，`App.syncMailboxAsync` 接入 `migrateLegacyLocalExtensions()` 原地新建 `.aloc` 迁移存量，`livery_hook.c` 放行 `.aloc`（兼容旧后缀）、`fopen` 补打 `errno` 并加 `slot_blob_is_readable()` 防白模兜底。`MEIZU_20` 实机验收通过（`1_10_livery_*.aloc` `125ms` 极速解码刷新零报错）；待 Android 17 反馈用户复测确认 `[?]`。
- **`2026-12-22` 涂装编辑默认不修改与现实涂装元数据/官方色自动注入（`1.0.7 Alpha 1 / 107110`） `[V]`**：
  - 涂装编辑改为默认「不修改（保留你原本在游戏内自行配置的涂装）」（框外仅显示「不修改」），独立区分「原厂默认」（`FORCE_STOCK` 全量原厂贴图 + 名称/引擎/国籍/颜色，不改用户存档），切回「不修改」即时无损恢复用户游戏内配置。
  - 新增 `assets/f1_history_meta.json`（1950–2026 187 车队 / 863 车手 / 按赛季具体引擎型号 / ISO2 国籍 / 官方主副色，100% 纯 ASCII + 严格两段姓名，`LiveryHistoryMetaTest` 锁死）与 9 个 8.1.0 Release (`200155`) native hooks（`GetResolvedTeam`、`SetTeamColors`、`ShowTheDriversInSelection`、`ChangeCar`、`RefreshCarName` 等），存量已下载现实涂装经 `schema_ver = 4` + 静默 `fetchPackDetail` 免重下生效。`./gradlew :app:testDebugUnitTest :app:assembleRelease :app:lint` 全绿，APK 产物实证通过，`MEIZU_20` 实机用户验收通过。
- **`2026-12-26` 互换头盔两阶段增量复用、免月度流量配额自愈与主动空力 T 架提示（`1.0.7 Fix 1 / 107301`） `[V]`**：
  - `LiveryClient.executeTwoPhaseLocalReuse` + `CrossPkgMailbox.{sha256Hex,copyLocalToStageAndSha256,commitStagedFile}` 根治头盔互换/置换环就地覆写；`LiveryStore.shouldSyncSlotMeta` 阻断跨版本元数据错写；`App.syncMailboxAsync` 接入 `LiveryClient.repairCorruptedBlobs`（`GameMirror` → 本地完好副本 → 免配额 `GET /v1/liveries/blobs/:itemId/:ver` 302 CDN + `?proxy=1` 兜底，带轻量指纹缓存）自动修复受损密文并热刷新游戏。
  - 仅在上传/编辑（`LiveryUploadScreen`）与审核预览（`LiveryModerationScreen`）选到主动空力车型（`era == 1`）时，为头盔槽位增加第二行 `黑色 T 架`（一号）/ `黄色 T 架`（二号）（上传/编辑页第一行保持「一号/二号车手头盔」，审核预览页保留车手短名；其他页面不变）。
  - `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease`（含 `LiverySwapReuseAndMetaTest` 5 项单测）全绿，CI Run `51909112152` 源仓 `v1.0.7-Fix-1` 与镜像仓 `107301-1.0.7_Fix_1` 验收通过，已装机至 `MEIZU_20`。
- **`2026-12-26` 编辑涂装头盔车手状态分层、断网补传与主动空力 T 架顺序修正（`1.0.7 Fix 2 / 107302`） `[V]`**：
  - 复盘线上反馈（荣耀 `ALI-AN00` 44 槽套装反复报「请为二号车手头盔选择对应的车手」且无法选回同一车手）：新增纯逻辑事实源 `LiveryUploadSlotLogic.kt`，统一 `picked > staged > inherited` 分层车手解析（杜绝穿透 `inherited` 制造假象并被 `drv.id == curDriverId` 锁死）、替换头盔图自动继承原车手/涂装车队（先删后选置空）、`dirtyStagedFlagKeys` + `syncStagedSlotFlags`/`flushDirtyStagedSlotFlags` 防止切网 `PATCH` 静默丢同步及预传在途竞态、`findMissingHelmetDrivers`/`findMissingDisplayTeams` 覆盖 `inheritedFlagOverrides` 并在 Toast 标明车队名与`（另有 N 处未选）`同时自动切队。
  - 修正 `LiveryConstants.activeAeroHelmetTCamLabel` 标反问题：主动空力一号车手为 `黑色 T 架`、二号车手为 `黄色 T 架`。
  - `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease`（`45/45` 单测含 `LiveryUploadSlotLogicTest` 全绿）、APK DEX 实证、`MEIZU_20` 装机及 CI Run `51929252151`（源仓 `v1.0.7-Fix-2` + 镜像仓 `107302-1.0.7_Fix_2` + 镜像 README）全部验收通过。
- **`2026-12-26` 审核试用槽位下载全链路加速、断点续传保活与读流重试（`paddock-api:2.0.0-trial-cdn1` + `ala-mobile-tool`） `[V]`**：
  - 服务端（`d85bb72`）：`MobileLiveryModTrialManifest` 对更新单原包继承槽位附带 `cdn_url`（`staged` 槽位不暴露）；`MobileLiveryModTrialBlob` 对原包继承槽位默认 `302 Found` 跳转 EdgeOne CDN（`Cache-Control: no-store`，`?proxy=1` 走 VPS 本地热备兜底），已通过真库集成测试 `TestLiveryModTrial_InheritedSlotUsesCDNAndProxyFallback` 并上线广州 VPS（现网老版审核客户端即刻受益）。
  - 客户端（`e4c9dac`）：`LiveryStore` 移除 `purgeExpiredTrialIfLocalExpired()` 对 `trial_blobs/` 的无条件清空，改由 `reconcileTrialOverride` 在无活跃认领且 `trialDownloadInFlight == 0` 时清理；`LiveryClient.downloadTrialToSandbox` 增加本地市场 `buildVerifiedLocalBlobIndex` 两阶段 0 流量复用 + 原包 `downloadBlobWithFallback(cdnUrl, trialBlobUrl)` + `expectedSize` 校验；`downloadBinaryWithStallGuard` 将读响应体纳入 3 次退避重试（`400ms/1200ms` + `rotatePool`）；`LiveryModerationScreen` 认领/重载按钮接入 `onProgress` 展示 `载入中 X/Y` / `重载 X/Y`。
  - 验收：`LiveryOptimizationTest` 新增 2 项单测（模拟 `DISCONNECT_DURING_RESPONSE_BODY` + 502 恢复与孤儿清理门控），`:app:testDebugUnitTest :app:lint :app:assembleRelease` 全绿，DEX 实证通过并已装机至 `MEIZU_20`。
