# HANDOFF — 读全文再开始干活

生成时间: 2026-12-25T11:45:00+08:00 · Git HEAD: `9325588`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `9325588` (2026-12-25T11:45:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `9325588`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -6`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0be6977` `[V]`（工作区干净，已推送）；线上镜像 `paddock-api:2.0.0-welcome-cmd` `[V]`（2026-12-25 已上线并验收 `/v1/health`、`/api/status`、`/v1/leaderboard/points`）
- 待重探的 `[?]`: 内测群 `1.0.7 Beta 1` 实测反馈（JPG 涂装试用/下载、实时阴影默认关、去除首次 Sign in 弹窗、配置页列表与叠层折叠、`DirectTAA v1`）；已有存档用户升级后默认设置不生效确认；`OPD2413` 平板装机验收；`ConfigProvider` 被拦机型清数据恢复路径；`NPatch-Sweep` 竞态
- 先读: `CLAUDE.md`（按索引）、`docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`

## 1. 当前目标
完成 5 项用户问题修复与 2 项顺带收尾并升级模块版本至 `1.0.7 Beta 1 (107210)`：① 围场 Bot 仅对指令附加「无法使用任何指令」前缀（已部署广州 VPS）；② 修复 `.aliv` 封装 JPG 涂装白模；③ 配置页改回统一单列列表、换用用户提供的 Material Symbols `Arcade Joystick.svg`（裁切 `21×21` 撑满 `24dp`）并修复线性踏板关闭时外观样式未折叠；④ 新安装默认设置补齐 `_graphicsShadow = 0`（实时阴影关）；⑤ 去除新安装主界面首次 Sign in 弹窗。全部已提交推送、同步 `安装包/` 并装机 `MEIZU_20`。

## 2. 已验证状态 — 工作实际停在哪
- **双仓工作区干净**，`ala-mobile-tool` @ `9325588`（4 个工作切片 + 1 个固化切片已推送），`../ala-mobile-paddock` @ `0be6977`（1 个工作切片已推送）`[V]`：
  - `../ala-mobile-paddock` `0be6977` fix(bot): `bot_core.go` 新增只读 `MatchesAnyBotCommand`；`bot_welcome.go` / `qq_bot.go` / `telegram_bot.go` 仅命中启用中 `reply` 规则时附「您尚未对新人提醒作出回应，无法使用任何指令。」前缀，普通聊天发原普通提醒；`bot_welcome_audit_test.go` 补测。
  - `acd2e33` fix(livery): `native/src/aliv_crypto.c` 解密校验后同时放行 PNG（`89 50 4E 47 0D 0A 1A 0A`）与 JPEG（`FF D8 FF`）魔数，修复 `.aliv` 封装 JPG 报 `AES-GCM decrypt/verify failed` 白模。
  - `a374236` fix(settings): `settings_defaults_hook.c/.h` 补 `OFF_GRAPHICS_SHADOW = 0x24 -> 0`；新增 `OffsetTable.MENU_UI_ANIMATOR_PROCESS_AUTHENTICATION` (`0x1A8D670`) / `MENU_UI_ANIMATOR_FIRST_CONN_NO` (`0x1A8D530`)，`NativeBridge.initSettingsDefaults` 扩为 4 参，`status != 0` 时先调原生 `firstConnNo` 置位 `PlayerPrefs("firstConn")=1` 再放行 orig 直走 `ClearAccountUI()`。
  - `ab68959` refactor(configure): `ConfigurePagerMiuix.kt` 手机/平板统一恢复单列 6 张 `ConfigureHubCard`（`ArrowPreference`）；`CustomIcons.kt` 导入 `D:\Downloads\Arcade Joystick.svg` 为 `JoystickIcon`（裁切 `21×21` + `origin(1.5, 1)`）；`ConfigureOverlayScreen` 外观样式三项包进 `AnimatedVisibility(uiState.pedalMode != OFF)`。
  - `3ce6cd8` chore(version): `app/build.gradle.kts` 升至 `1.0.7 Beta 1` / `107210`。
  - `9325588` docs: 更新 `CLAUDE.md`、`docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`、`docs/README.md`；并同步更新全局记忆 `fix-slow-operations-not-wait.md` 及项目记忆 `new-install-settings-defaults.md`、`livery-dual-path-aliv-and-local.md`。
- **服务端测试与上线（广州 VPS `8.134.50.222`）** `[V]`：
  - `go test ./service/...` 全部 PASS（11.511s，含新增 `TestBuildNewMemberFollowUpReplyCommandVsChatter`）。
  - 备份 Postgres `backups/paddock_20261225_104534.dump`（2.7M）→ 本地构建并部署 `paddock-api:2.0.0-welcome-cmd`（仅改 `.env` 的 `PADDOCK_IMAGE`）→ `/v1/health` 返回 `{"status":"ok","version":"2.0.0"}`，`/api/status` 与 `/v1/leaderboard/points` 200 OK。
- **模块构建、实证、同步与装机（`MEIZU_20`）** `[V]`：
  - 独立 `:app:lint` 退出码 0（57 warnings / 5 hints 同基线，0 新增 error）；`:app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease` 退出码 0（1m12s）。
  - APK 实证：`aapt2` 与 dex 命中 `1.0.7 Beta 1 (107210)` 及 `Arcade Joystick.svg` 原 path；`libala-core.so` 命中 `MenuUIAnimator.ProcessAuthentication` 与 `settings_defaults: suppressed first-time Sign in popup (status=%d)`。
  - 已同步最新包至 `安装包/Ala Mobile Tool 1.0.7 Beta 1.apk`（5.0M，旧 `Alpha 4` 已清理）并 `adb install -r --no-streaming` 装机 `MEIZU_20`（`Success`，0.225s）；用户已验收最新列表/摇杆图标效果并回复「好了」。

### 测试/build 输出（本次交接前真实输出，含退出码）
```
# paddock: go test ./service/... (exit 0)
PASS: TestFormatLiveryAuditDigest / TestFormatWelcomeMessage / TestFormatWelcomeBlockedMessage / TestBuildNewMemberFollowUpReplyCommandVsChatter
ok github.com/TakotsuboChen/ala-mobile-paddock/service 11.511s

# tool: ./gradlew :app:lint (exit 0)
Lint found 57 warnings, 5 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 2m

# tool: ./gradlew :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease (exit 0)
BUILD SUCCESSFUL in 1m 12s
adb -s 192.168.50.142:5555 install -r --no-streaming -> Success (0.225s)
```

## 3. 决策与理由
- **围场 Bot 新人提醒前缀按「是否命中启用中 `reply` 规则」分流** `[V]`——抽纯只读 `MatchesAnyBotCommand` 复用 `matchRule`，避免写库/扣码副作用；仅发指令才附「无法使用任何指令」前缀，普通发言保持原提醒文案。
- **`.aliv` 解密魔数放行 PNG + JPEG** `[V]`——服务端 `livery_png.go` 本就支持 JPG 密封进 `.aliv`，下游 `AImageDecoder` / `ImageConversion.LoadImage` 原生支持 JPEG，无需重编码。
- **去首次 Sign in 弹窗 hook `MenuUIAnimator.ProcessAuthentication` 并先调原生 `firstConnNo`** `[V]`——免构造 IL2CPP 字符串、只在未登录态拦截、自动走原版 `ClearAccountUI()` 保持主界面账号 UI 干净。
- **`JoystickIcon` 按实测 bbox `(3,1)-(21,22)` 裁切为 `21×21`（`origin 1.5, 1`）** `[V]`——对齐同页满框 `24dp` 图标高度且维持 `24dp` 宽不偏左。
- 前序已拍板决策 `[?]`（继承，见 `.handoffs/20261225114433-handoff.md`）：`GameMirror` 私有镜像 + 信箱恢复 + 3s 节流 + `reconcileMissingBlobs`；装真机一律 release；`>100%` 照相直取 `taaRT`/`superResRT` + GPU sRGB；涂装 GPU 池 128 槽；`Fix 6` `FLUSHER_ALLOWED`；`PADDOCK_VERSION_CODE=200151`。

## 4. 失败的尝试 — 不要再试
- **手写 SVG path 自绘街机摇杆替代原生图标且征询时未明示为手绘** `[X]`——两版手绘均被用户否决（「太丑了」「换个原生的啊，你又没说你是自己画的还是找的原生的」），最终采用用户提供的 Material Symbols `Arcade Joystick.svg`。见 `CLAUDE.md` `CustomIcons.kt`。不要再试。
- **直接原样套用 Material Symbols `viewBox="0 0 24 24"` 不裁光学留白** `[X]`——像素外接盒仅 `18×21`，比同页满框自定义图标小一圈；必须测 bbox 并经 `viewportOriginX/Y` 裁满 `24dp`。不要再试。
- **后台已有构建在跑、用户提出新改动时仍“等上一版编完再改”** `[X]`——被用户训斥；有新改动必须立即 `manage_task(kill)` 取消过时构建。见全局记忆 `fix-slow-operations-not-wait`。不要再试。
- **同 Gradle 进程连跑 `:app:lint :app:assembleRelease`（尤其刚取消旧任务后复用同 daemon）** `[X]`——旧 daemon 4GB 堆堆积触发 421% CPU Full GC 抖动卡死 >300s；改用干净 daemon 且 `:app:assembleRelease` 与 `:app:lint` 分开跑。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261225114433-handoff.md` §4 与引用的 docs）** `[?]`：装真机用 `app-dev.apk`；每帧 ping 同步镜像；仅 `ACTION_UP` 写位置；模块直写游戏 `Android/data`；hook `loadPlayerSettings`/写持久化字段改默认设置；批量替换用非唯一锚点截断文件；以及照相模式/渲染分辨率/DirectTAA/涂装/NPatch/音频/开屏死路。不要再试。

## 5. 已知坑
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承，`MEIZU_20` 实机日志）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层顶部 padding** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 在权限异常只清一半时可能误删** `[?]`（继承，见 `game-data-clear-mirror-recovery`）。

## 6. 下一步（有序）
1. 在 `MEIZU_20` 实机点验 `1.0.7 Beta 1` 其余 3 项：清一次游戏数据冷启核对「实时阴影 = 关」且主界面不再弹首次 Sign in 窗口；测试 JPG 涂装审核试用/市场下载不再白模；「叠加层」页切换线性踏板关闭确认外观样式卡片折叠。
2. 跟进群内 `1.0.7 Beta 1` 与新版 Bot（`paddock-api:2.0.0-welcome-cmd`）实测反馈；`OPD2413` 平板同步装机验收。
3. 待用户决定下一阶段优先级（候选：清理已合并 `feat/aa-override`、收紧后端 `feedback-author`、下线 `sync-lsposed-mirror.yml`、`DirectTAA v2`、`feat/engine-sound` / `feat/camera-adjust`）。

## 7. 留给用户的开放问题
- 下一步优先哪项（内测反馈修复 / 遗留收尾 / 新功能分支）？
- 是否需要为 `reconcileMissingBlobs` 增加“密文缺失但下载索引存在”时的用户提示（当前直接静默清索引）？
