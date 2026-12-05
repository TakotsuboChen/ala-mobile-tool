# HANDOFF — 读全文再开始干活

生成时间: 2026-12-05T22:43:14+08:00 · Git HEAD（参考最近提交）: `2c9b9ba`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `2c9b9ba`（2026-12-05；工作切片 `e115b15`、固化切片 `2c9b9ba`、上一归档 `.handoffs/20261205224314-handoff.md`；联动姐妹仓 `../ala-mobile-paddock` 工作 `f5c2fba` → 固化 `3ffcc33` → 交接 `cb21239`）[V]
- 漂移检查: `git rev-parse --short HEAD~1` 是否仍 = `2c9b9ba`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §4 与 §5
- 先读: [CLAUDE.md](CLAUDE.md)（按需读行段）、[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)、`../ala-mobile-paddock/HANDOFF.md`

## 1. 当前目标
在 `1.0.6 Alpha 1 (106110)` + 共存版 `8.1.0 Fix 1` 单轨架构下交付云端涂装市场（`256×256` 预览 + SHA-256/`ETag` 缓存 + `.aliv` 增量复用）、涂装编辑本地无校验选图直读、自动保存草稿事务、双向反馈中心、审核员 `1h` 单认领试用与游戏内原生注入；经构建产物校验与 `MEIZU_20` 实机联调确认「涂装市场功能基本测试通过」。

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片** `e115b15`（80 files：`app/src/main/kotlin/.../livery/`、`ui/screen/livery/`、`native/src/{livery_hook,aliv_crypto}.{c,h}`、`assets/livery_stock/*.webp`、`CarCatalog.kt`、`docs/notes/CAR_IDENTIFICATION.md` 等）已推送 `origin/main`。
- [V] **固化切片** `2c9b9ba`（[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)、[docs/README.md](docs/README.md)、[CLAUDE.md](CLAUDE.md)）已推送 `origin/main`；同步更新项目记忆 `ui-use-miuix-component-not-handwritten-imitation` 与新增 `livery-dual-path-aliv-and-local`（`MEMORY.md` 145 行 / 25,097 B）。按 `test-builds-not-public` 保留 [README.md](README.md) 不动。
- [V] **姐妹仓同步** `../ala-mobile-paddock` 已三切片提交推送（`f5c2fba` / `3ffcc33` / `cb21239`），VPS 在跑 `paddock-api:2.0.0-liveries7`（含 `0018`–`0024` 迁移）。
- [V] **构建、Lint、产物与实机**：Release APK（`12,363,018 B`）通过 `:app:lint`（改动文件新增 0 项）、DEX/`libala-core.so` 串核验及 `MEIZU_20` 安装，用户实测反馈基本通过。
- **工作区**：除待随本切片提交的 `.handoffs/20261205224314-handoff.md` 与本 `HANDOFF.md` 外干净（仅保留 `.gitignore` 忽略的 `docs/BETA_ANNOUNCEMENT.md`）。

### 测试/build 与产物实证输出（定稿后运行，exit 0）
```text
$ ./gradlew :app:lint :app:assembleRelease
BUILD SUCCESSFUL in 4m 20s (0 Kotlin warnings; touched file SARIF findings: 0)

$ python3 verify_apk.py  # app/build/outputs/apk/release/app-release.apk (12,363,018 B)
classes.dex: contains ' 套涂装', ' 张', ' 张 (', '提交的反馈', '暂未收到用户和审核的反馈', '选择本地图片', '（本地）'
lib/arm64-v8a/libala-core.so: contains 'liveries/local/', 'injected local raw texture'

$ timeout 30 adb -s 192.168.50.123:5555 install -r --no-streaming "$(wslpath -w app/build/outputs/apk/release/app-release.apk)" </dev/null
Performing Push Install -> Success (0.424s)
```

## 3. 决策与理由
- **云端 `.aliv` 密文与本地选图 `liveries/local/` 双轨隔离** [V] —— 契约与选型见 [LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md) 与 memory `livery-dual-path-aliv-and-local`：密钥绝不进 DEX，`trial_override.json` 严格只收 `.aliv`，仅用户本地自选槽位放行 `liveries/local/` 明文并在切换时自动清理。
- **Miuix `BasicComponent` 自定义 `content` lambda 实现单行省略** [V] —— 详情见 memory `ui-use-miuix-component-not-handwritten-imitation`。

## 4. 失败的尝试 — 不要再试
- 用 `BasicComponent(title = ...)` 展示长本地文件名或调 `BasicComponentColors.color(true)` → 无 `Ellipsis` 省略 / `internal` 方法编译失败 [V]——改用 `BasicComponent(..., endActions = ...) { Text(..., color = colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis) }`。不要再试。
- `Navigator.setResult(key, value)` 后再调 `navigator.pop()` → 一次弹出两层页面 [V]——`setResult` 内部已 `pop()`。不要再试。
- 把 `.aliv` 加密密钥放入 Kotlin/Java 或允许 `trial_override.json` 读取明文图片 [X]——破坏防提取边界。不要再试。
- （继承自 `.handoffs/20261205224314-handoff.md` §4，未在本会话复测均标 `[?]`）：
  - 仅接 `NPatch-Remote-API` v1.0.1 / SDK `cmake/3.22.1` 编 `NPatch` / 浅克隆 `NPatch` 或硬编码 `BKS` [?]；`--embed` 进底包或静态嵌 `:patch` [X]；相机窄限幅 / 静态白名单隐箭头 / `ACTION_CANCEL` 踩踏板 / `SetActive(false)` / `1` 参 `GetComponent` [?]；`schedule(360)` 等 CI / `LANCZOS` 量化 / 4 赛道 DLC 白名单 / WSL2 `adb` 省 `</dev/null` 或 `--no-streaming` / `MobileDriverDetail` 限版本号 / `LoadSequence` 单点挡 8.1.0 DLC / Linux 跑 `Il2CppDumper` [?]。不要再试。

## 5. 已知坑
- ⚠️ **涂装本地图冷门格式与审核高并发待观察** [?]：非 PNG/JPG 图片在 Android 8.0–8.1（低于 API 28）无 `ImageDecoder`，仅依赖 `BitmapFactory`；多审核员高并发抢单与 `1h` 超时释放、长期缓存空间清理待持续观察。
- ⚠️ **继承未闭环项 [?]**：内置免管理器 NPatch 三个异常分支（缺模块 `2500ms` 延迟 Toast、假签名拒绝、仅 `.dev` 兜底）；`New Layout2..3`、2026 空力车 `OdometerClusterActiveAero` 与多人 `CarSync` 动态箭头；[README.md](README.md) 仍保留 `1.0.5` 文案与旧动图（待 `1.0.6` 正式发版时全量走查更新）；8.1.0 其余 3 条 DLC 赛道重开与弱网 10s 超时。

## 6. 下一步（有序）
1. 在日常或内测群试跑中持续观察涂装市场、草稿恢复、`1h` 审核认领释放与本地图片装配稳定性，按用户反馈微调细节。
2. 待用户决定面向公测/正式发版 `1.0.6` 时，补充异常分支与 `New Layout2..3`/DLC 赛道覆盖测试，录制新版界面动图并按 `release` skill 与 [README.md](README.md) 规范准备发版。

## 7. 留给用户的开放问题
- 内测期间涂装系统是否需要针对审核并发、图片兼容性或特定车型槽位再做专项测试或文案微调？
- 后续何时安排 `1.0.6` 正式发版全页 UI 走查与 [README.md](README.md) 动图/指南更新？
