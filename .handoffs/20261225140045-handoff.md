# HANDOFF — 读全文再开始干活

生成时间: 2026-12-25T12:50:00+08:00 · Git HEAD: `f45b178`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `f45b178` (2026-12-25T12:50:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `f45b178`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0be6977` `[V]`（工作区干净，与上会话一致）；线上 `paddock.takotsubo.cloud` 经手机 `curl` 与 VPS `access.log` 确认健康 `[V]`
- 待重探的 `[?]`: `ResilientHttp` 在弱网 / Wi-Fi↔5G 切换 / 息屏久置切回实机自愈命中率；内测群 `1.0.7 Beta 1` 与新版 Bot 实测反馈；`MEIZU_20` 其余点验项与 `OPD2413` 平板装机；已有存档升级不触发默认设置确认；`ConfigProvider` 被拦机型恢复路径；`NPatch-Sweep` 竞态
- 先读: `CLAUDE.md`（按索引）、`docs/notes/RESILIENT_HTTP_NOTES.md`、`docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`

## 1. 当前目标
完成两项任务：① 按 `1.0.7 Alpha 4 → 1.0.7 Beta 1` 单版增量定稿 `docs/BETA_ANNOUNCEMENT.md`（10 行纯文本，不进 Git）；② 实机定位并全局根治模块各网络入口偶发“刷新卡死转圈”问题，新增统一抗黑洞网络层 `ResilientHttp` 接入全模块并完成单测、lint、release 构建实证、同步 `安装包/` 与装机 `MEIZU_20`（不升版，留待下个内测版随包发布）。

## 2. 已验证状态 — 工作实际停在哪
- **仓库工作区（提交 HANDOFF 前）干净**，最近提交 `ddb90af`（实际工作）与 `f45b178`（固化产物）均已推送至 `origin/main` `[V]`：
  - `ddb90af` fix(net): 新增 `app/src/main/kotlin/tools/alamobile/mod/net/ResilientHttp.kt`（40s 短保活 + 15s HTTP/2 PING + 分级超时 `api`/`transfer`/`cdnBlob`/`cdnPreview`/`updateCheck`/`updateDownload` + 超时/IO 异常防抖原子轮换 `ConnectionPool` + 幂等单次透明重试 + `ConnectivityManager.registerDefaultNetworkCallback` 与后台 >20s `ON_RESUME` 清池）与 `ACCESS_NETWORK_STATE`；全量接入 `LiveryClient`、`PaddockClient`（替换原 `HttpURLConnection`）、`UpdateChecker`、`UpdateDownloader`、`App`、`ConfigActivity`；加固 `LiveryMainScreen.loadInitial` 与 `LeaderboardViewModel.reloadBoard` 的 `try/finally` 复位；新增 `ResilientHttpTest.kt`（3 项黑洞超时恢复/非幂等不重试/防抖单测）。
  - `f45b178` docs: 新增 `docs/notes/RESILIENT_HTTP_NOTES.md` 并同步 `docs/README.md` §5、`CLAUDE.md`；同步更新项目记忆 `qq-group-announcement-style.md`（规则 9/10）与新增 `resilient-http-blackhole-recovery.md`。
- **本地未追踪/忽略产物** `[V]`：
  - `docs/BETA_ANNOUNCEMENT.md`（`.gitignore` 忽略）：已定稿 `1.0.7 Beta 1` 10 行纯文本公告（不含本次新修的 `ResilientHttp`，留给下次内测）。
  - `安装包/Ala Mobile Tool 1.0.7 Beta 1.apk`（5.0M）：已同步为含 `ResilientHttp` 的最新 release 包，并已 `adb install -r --no-streaming` 装机 `MEIZU_20`（`Success`，1.64s）。
- **APK 实证** `[V]`：`classes*.dex` 命中 `rotated connection pool` / `retrying on fresh pool` / `default network callback installed`；`aapt2` 命中 `1.0.7 Beta 1 (107210)` 与 `ACCESS_NETWORK_STATE`。

### 测试/build 输出（本次会话真实输出，含退出码）
```
# ./gradlew :app:testDebugUnitTest --console=plain (exit 0)
BUILD SUCCESSFUL in 5s (24 tests passed, 0 failed)

# ./gradlew :app:lint --console=plain (exit 0)
Lint found 57 warnings, 5 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 2m 11s

# ./gradlew :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease --console=plain (exit 0)
BUILD SUCCESSFUL in 1m 58s
adb -s 192.168.50.142:5555 install -r --no-streaming -> Success (1.635s)
```

## 3. 决策与理由
- **用原子轮换 `ConnectionPool` + 15s HTTP/2 PING + 40s 短保活 + 幂等单次重试取代单靠 `evictAll()`** `[V]`——OkHttp HTTP/2 单流超时只写 `RST_STREAM` 不关死连接，且 `evictAll()` 只清 `calls.isEmpty()` 的空闲连接；原子切换新池保证后续重试与新刷新 100% 走全新 TCP。详见 `docs/notes/RESILIENT_HTTP_NOTES.md`。
- **`PaddockClient` 从 `HttpURLConnection` 统一迁入 `ResilientHttp`** `[V]`——Android `HttpURLConnection` 固定 5 分钟池且不可驱逐/配心跳；模块已正式依赖 `okhttp 4.12.0`（游戏进程同 dex 可用）。
- **非幂等写请求（上传/发圈速/提交/审核等）遇错只轮换池、绝不盲重试** `[V]`——防重复写库；下一次用户重试自动走新连接。
- **`ResilientHttp` 修复不追补进已发的 `1.0.7 Beta 1` 内测公告** `[V]`——用户明确留待下个内测版（见 memory `qq-group-announcement-style` 规则 10）。
- 前序已拍板决策 `[?]`（继承，见 `.handoffs/20261225124950-handoff.md`）：Bot 新人提醒按 `MatchesAnyBotCommand` 分流；`.aliv` 放行 PNG+JPEG；去首次 Sign in 调原生 `firstConnNo`；`JoystickIcon` 裁切 `21×21`；`GameMirror` 镜像恢复；`DirectTAA v1` 照相直取 `taaRT`；`PADDOCK_VERSION_CODE=200151`。

## 4. 失败的尝试 — 不要再试
- **`lastRotateAtMs` 初始值设 `0L` 且仅靠 `try/catch` 判 `SystemClock.elapsedRealtime()`** → Android JVM 单测（`returnDefaultValues=true`）下静默返回 `0L` 导致首次 `rotatePool` 被误判防抖失败 `[V]`——改用 `Long.MIN_VALUE` 哨兵且 `rt > 0L` 才采信，否则回落 `System.nanoTime() / 1_000_000L`。不要再试。
- **在内测公告里把首次上线功能的单项开发补齐括出（如「（含关闭实时阴影）」），或提议往已发内测公告追补后续新修复** → 均被用户直接否决 `[V]`——见 memory `qq-group-announcement-style` 规则 9/10。不要再试。
- **仅靠 `connectionPool.evictAll()` 恢复 HTTP/2 黑洞连接** → 无法关闭挂着在途流的死连接 `[X]`——详见 `docs/notes/RESILIENT_HTTP_NOTES.md` §4。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261225124950-handoff.md` §4）** `[?]`：手写 SVG 摇杆未明示手绘；直接套 Material Symbols 24×24 不裁光学留白；用户提出新改动还等过时后台构建；同 Gradle 进程连跑 `:app:lint :app:assembleRelease` 触发 Full GC 卡死；以及游戏/涂装/照相/TAA/NPatch 历史死路。不要再试。

## 5. 已知坑
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[V]`（本会话初始化已核实源码，待决定是否收紧）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层顶部 padding** `[?]`（继承）。
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 在权限异常只清一半时可能误删** `[?]`（继承）。

## 6. 下一步（有序）
1. 在 `MEIZU_20` 实测含 `ResilientHttp` 的当前装机包：重点观察息屏久置切回、Wi-Fi↔5G 切换及围场/涂装频繁刷新是否还会卡死转圈（可检查模块日志 `ResilientHttp` 自愈指纹）。
2. 跟进群内 `1.0.7 Beta 1` 与新版 Bot（`paddock-api:2.0.0-welcome-cmd`）实测反馈；完成 `MEIZU_20` 余项点验与 `OPD2413` 平板装机。
3. 待用户拍板下个内测版（如 `1.0.7 Beta 2`）发版时机与下一阶段优先级（清理 `feat/aa-override` / 收紧后端 `feedback-author` / 下线 `sync-lsposed-mirror.yml` / `DirectTAA v2` / `feat/engine-sound` 或 `feat/camera-adjust`）。

## 7. 留给用户的开放问题
- 实机体验 `ResilientHttp` 刷新自愈效果如何？是否需要调短或调长 `api` 读超时（当前 `10s`）？
- 下一步优先收尾遗留项、跟进内测反馈还是推进新功能分支？
