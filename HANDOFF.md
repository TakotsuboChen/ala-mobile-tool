# HANDOFF — 读全文再开始干活

生成时间: 2026-12-26T17:07:09+08:00 · Git HEAD: `3a3eede`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `3a3eede`（最近发版 Tag `v1.0.7-Fix-1` @ `c95d9c0`，2026-12-26T17:07:09+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `3a3eede`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0be6977` `[V]`，**工作区含未提交改动**：`M service/cdn_warmup.go` 与 `?? service/cdn_warmup_test.go` `[V]`（本会话未触碰，为跨会话在途改动）
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[?]`（继承，本会话未触碰）
- 待重探的 `[?]`: `unity_log_hook` 在真实 C# 异常发生时的 `unity[EXC]: ... | ...` 端到端落盘格式；玩家群对 `1.0.7 Fix 1` 涂装自愈与头盔互换的实测反馈；`MEIZU 20` 目视验收上传/编辑与审核预览主动空力 T 架双行标题；`../ala-mobile-paddock` 未提交 CDN 预热重构的测试/提交/部署排期；上游 `7723mod/NPatch#179` 进度；`ResilientHttp` 弱网/久置自愈命中率；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/notes/UNITY_LOG_HOOK.md`、`app/src/main/kotlin/tools/alamobile/mod/update/ForceUpdateGate.kt`、`app/src/main/kotlin/tools/alamobile/mod/update/UpdateChecker.kt`

## 1. 当前目标
完成两位玩家线上反馈定位（华为 `ANG-AN00` 重登不重启游戏被门控锁死；vivo `V1981A` 升级覆盖旧缓存致空车库、清数据恢复），并落地四项工程修复与诊断增强：`UpdateChecker` `Fix N` 解析与逆向格式化、`ForceUpdateGate` 信箱登录态动态探测与全量「QQ 群文件 + 具体版本 + Fix 后缀强提醒」文案收口、`EnvInfo` vivo ROM 识别修正、以及 `unity_log_hook` C# 异常/错误只读捕手；本会话已完成单测、lint、Release 构建、产物验证与 `MEIZU 20` 实机挂载验证（版本号保持 `1.0.7 Fix 1` / `107301` 未升版）。

## 2. 已验证状态 — 工作实际停在哪
- **本会话全部工作与固化提交已推送至 `origin/main`（提交 HANDOFF 前工作区仅剩归档与 HANDOFF 自身）** `[V]`：
  - `4d7324b` `feat(native): 新增 Unity C# 异常/错误只读捕手并落盘至 native 日志`（`native/src/unity_log_hook.{h,c}`、`CMakeLists.txt`、`ala_core.c`、`OffsetTable.kt`、`NativeBridge.kt`、`AlaMobileModule.kt`）
  - `866aa98` `fix(update): 修复 Fix 版本解析与 vivo ROM 识别，完善门控重启及 QQ 群文件提示`（`UpdateChecker.kt`、`ForceUpdateGate.kt`、`VersionGate.kt`、`EnvInfo.kt`、`OverviewPagerMiuix.kt`、`UpdateCheckerTest.kt`、`EnvInfoRomTest.kt`）
  - `3a3eede` `docs: 固化 Unity 异常捕手笔记与门控/版本解析/ROM 识别约定`（`CLAUDE.md`、`docs/README.md`、`docs/notes/UNITY_LOG_HOOK.md`）
- **本地 Release APK 与 `MEIZU 20` 实机验收通过** `[V]`：
  - `app/build/outputs/apk/release/app-release.apk`（`5.0M`，`versionCode=107301` / `versionName=1.0.7 Fix 1`，签名 SHA-256 与原发布包一致，已同步拷至 `安装包/Ala Mobile Tool 1.0.7 Fix 1.apk`）。
  - `MEIZU 20`（`192.168.50.142:5555`）实机装机并冷启 `Ala Mobile Pro`（`pid=25712`）：`ala_tool_native.log` 实证 `unity_log_hook installed: HasLogCallback=0x72f862cf78 CallLogCallback=0x72f862cffc`，`ala_tool.log` 实证 `Early unity-log hook installed (ready=true)`，全程零崩溃、零新增错误、无误报刷屏，后台 `UpdateCheck` 拉回 `v1.0.7-Fix-1` 按新逻辑解析为 `107301 == current` 未误报。
- **复盘固化结果** `[V]`：更新项目记忆 `user-facing-ala-mobile-pro-naming`（补充「QQ 群文件 + 完整版本号 + Fix 后缀强提醒」硬规范）；新增工程笔记 `docs/notes/UNITY_LOG_HOOK.md` 并同步 `docs/README.md` 与 `CLAUDE.md`。

### 测试/build 输出（本会话真实输出，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --console=plain && ./gradlew --stop (exit 0)
Lint found 57 warnings, 5 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 3m 21s (87 actionable tasks: 25 executed, 62 up-to-date; 1 Daemon stopped)
UnitTests: total=40 failures=0 errors=0
# DEX/SO 实证: 5 条新「QQ 群文件 / Fix」提示串全部 True; libala-core.so 含 initUnityLogHook / unity_log_hook installed

# adb -s 192.168.50.142:5555 install -r --no-streaming (exit 0, 0.239s)
Success; dumpsys: versionCode=107301 / versionName=1.0.7 Fix 1 / lastUpdateTime=2026-12-26 17:02:51
# 实机日志 (pid=25712): unity_log_hook installed: HasLogCallback=0x72f862cf78 CallLogCallback=0x72f862cffc
```

## 3. 决策与理由
- **Unity 异常捕手挂 `Application.HasLogCallback` + `CallLogCallback` 而非 `DebugLogHandler`** `[V]`——Unity 2022.3 `libunity.so` 不含 `SetLogCallbackDefined`，统一走托管 `HasLogCallback`/`CallLogCallback`；反汇编实证无委托时 `CallLogCallback` 判空直返，可覆盖含未捕获回调在内的全量异常，详见 `docs/notes/UNITY_LOG_HOOK.md`。
- **不自动清理游戏私有 `com.unity.addressables/` 目录** `[V]`——vivo 玩家清数据即恢复但无坏态目录实证，贸然删除游戏私有目录有伤档风险；改为装上 `unity_log_hook` 确保后续复现可直接拿到 C# 异常现场。
- **全量下载/更新引导统一到「QQ 群文件 + 当前/目标完整版本 + Fix 提醒」** `[V]`——用户明确指出仅写「QQ 群」与「最新版」会让玩家忽视 Fix 后缀；全部动态取自 `SUPPORTED_GAME_DISPLAY_VERSION` / `installedVersionName` / `UpdateChecker.formatVersionCode`。详见 memory `user-facing-ala-mobile-pro-naming`。
- **前序已拍板决策（继承，详证见 `.handoffs/20261226170709-handoff.md` 与 `.handoffs/20261226143819-handoff.md`）** `[?]`：免配额 blobs 端点自愈、两阶段 `.stage` 增量复用与 `blobSha256` 门控、主动空力 T 架双行标题范围、`Fix 7` Lv0 + `--injectdex`、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`DirectTAA v1`、`PADDOCK_VERSION_CODE = 200151`。

## 4. 失败的尝试 — 不要再试
- **仅 hook `DebugLogHandler.Internal_Log` / `Internal_LogException`（`0x3322888` / `0x33228E4`）捕获 Unity C# 异常** → 覆盖不全 `[X]`——`LogFormat`/`LogException` 内联缓存 ICall 指针，且 Unity 原生回调未捕获异常直走 `Scripting::LogException` → `Application.CallLogCallback` 绕过 `DebugLogHandler`（详见 `docs/notes/UNITY_LOG_HOOK.md` §4）。不要再试。
- **增量更新时循环就地 `CrossPkgMailbox.copyLocal(src, target)` 复用 `.aliv` 且只比对 `fileLength`** → 互换头盔（同 `itemId`）时把 `helmet_1` 覆写成 `helmet_2` 后又将其拷回 `helmet_2`，导致双车手同盔并污染 `GameMirror` `[?]`（继承）——详见 memory `livery-swap-reuse-and-zero-quota-repair`。不要再试。
- **`syncPackMeta` / `syncPackDriverMeta` 不验 `blobSha256` 直接拿服务端最新版元数据覆写本地槽位** → 未更新 `.aliv` 时车手名提前变新致名盔反转 `[?]`（继承）。不要再试。
- **R8 在 `transforms/.../runtime-runtime.jar:SlotTable.class` 报越界时仅清理 `app/build/intermediates/dex/release`** → 依然复现 `[?]`（继承）——必须 `unzip -t` 验 CRC 删除损坏 transform 缓存（见全局记忆 `gradle-r8-corrupted-transform-jar`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261226170709-handoff.md` 与 `.handoffs/20261226025500-handoff.md`）** `[?]`：单传 `-l 0` 不传 `--injectdex` 致 `ClassNotFoundException`；`-l 0 --injectdex` 强制 `.so` `STORED` 致包体虚胖 53 MB；`x86_64` 模拟器直装 820 MB ARM64 游戏包 OOM/ABI 不匹配；仅靠 `connectionPool.evictAll()` 救 HTTP/2 黑洞 `[X]`；历史 UI/构建/涂装/照相/TAA/NPatch 死路。不要再试。

## 5. 已知坑
- **`LiveryModerationScreen.kt`（L522、L1817）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 异常时可能误删** `[?]`（继承）。
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` Draft 状态** `[?]`（继承）。
- （已核销：`EnvInfo.kt` vivo 硬编码 `"OriginOS "` 前缀已于 `866aa98` 修复并通过 `EnvInfoRomTest` `[V]`，不再搬运。）

## 6. 下一步（有序）
1. 等待用户按需决定后续改动方向（本次改动尚未升版/发版，遵守版本红线与不主动提议发版原则）。
2. 与用户确认姊妹仓 `../ala-mobile-paddock` 未提交的 `service/cdn_warmup.go` + `service/cdn_warmup_test.go` 后续验证、提交与 VPS 部署排期。
3. 按用户排期处理遗留问题与点验项（`OPD2413` 平板装机、处理 §5 其余已知坑、持续关注玩家导出日志中是否出现 `unity[EXC]` 现场）。

## 7. 留给用户的开放问题
- 姊妹仓 `../ala-mobile-paddock` 工作区里的 `service/cdn_warmup.go` 与 `service/cdn_warmup_test.go` 是否准备在下一会话验证、提交并部署到 VPS？
- `OPD2413` 平板是否需要同步装机，以及 §5 中的遗留已知坑（如 `feedback-author` 后端校验或顶栏 `innerPadding`）是否需要优先处理？
