# HANDOFF — 读全文再开始干活

生成时间: 2026-12-25T14:01:00+08:00 · Git HEAD: `0199bd0`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `0199bd0` (2026-12-25T14:01:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `0199bd0`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0be6977` `[V]`（工作区干净，本会话初始化核实）
- 待重探的 `[?]`: `ResilientHttp` 在弱网 / Wi-Fi↔5G 切换 / 息屏久置切回实机自愈命中率；内测群 `1.0.7 Beta 1` 与新版 Bot 实测反馈；`MEIZU_20` 其余点验项与 `OPD2413` 平板装机；已有存档升级不触发默认设置与默认国家确认；`ConfigProvider` 被拦机型恢复路径；`NPatch-Sweep` 竞态
- 先读: `CLAUDE.md`（按索引）、`docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`、`docs/notes/RESILIENT_HTTP_NOTES.md`

## 1. 当前目标
完成「新安装时游戏内国家默认选择中国，免除首次进赛道弹国家选择窗」的 8.1.0 正式版逆向、`settings_defaults_hook` native 实现、Release 构建产物实证、自动同步 `安装包/` 与 `MEIZU_20` 实机清数据验证（不升版）。

## 2. 已验证状态 — 工作实际停在哪
- **仓库工作区（提交 HANDOFF 前）干净**，最近提交 `d6ae64c`（实际工作）与 `0199bd0`（固化产物）均已推送至 `origin/main` `[V]`：
  - `d6ae64c` feat(native): 在 `native/src/settings_defaults_hook.c`（`apply_defaults()` 末尾，仅无存档新装调用 `initializeSettingValuesForOpenGl/Vulkan` 触发）新增 `apply_default_country()`，经 ELF 导出 + `il2cpp_runtime_invoke` 调 `UnityEngine.PlayerPrefs.HasKey(1)` / `SetString(2)` / `Save(0)`（零新增 RVA），仅在 `!HasKey("SelFlag")` 时写入全小写 `"cn"`（中国）并落盘；同步更新 `settings_defaults_hook.h` 注释。
  - `0199bd0` docs: 更新 `docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md`、`docs/README.md` §5、`CLAUDE.md` L225；同步更新项目共享记忆 `new-install-settings-defaults.md` 与 `MEMORY.md` 索引。
- **APK 实证与装机** `[V]`：
  - `app/build/outputs/apk/release/app-release.apk`（5.0M，SHA-256 `0b9ad19e...e549`）内 `lib/arm64-v8a/libala-core.so` 命中 `applied default country SelFlag=cn`、`PlayerPrefs methods resolved`、`SelFlag already set` 各 1 次。
  - 已同步到 `安装包/Ala Mobile Tool 1.0.7 Beta 1.apk`（SHA-256 一致），并已 `adb install -r --no-streaming` 装机 `MEIZU_20`（`Success`，1.13s）。
  - 实机清数据测试（`MEIZU_20` `pid=4405`）日志命中 `PlayerPrefs methods resolved` + `applied default country SelFlag=cn` + `suppressed first-time Sign in popup (status=2)`，用户确认首次进赛道跳过国家选择窗、行为正常。
- **忽略产物（未入 Git）** `[V]`：`docs/BETA_ANNOUNCEMENT.md`（已定稿 `1.0.7 Beta 1` 公告，不含 `ResilientHttp` 与本次默认国家）、`安装包/Ala Mobile Tool 1.0.7 Beta 1.apk`（最新 release 包）。

### 测试/build 输出（本次会话真实输出，含退出码）
```
# ./gradlew :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease --console=plain (exit 0)
BUILD SUCCESSFUL in 1m 32s (50 actionable tasks: 16 executed, 34 up-to-date; settings_defaults_hook.c 0 warnings)

# APK 特征串实证 (exit 0)
unzip -p app/build/outputs/apk/release/app-release.apk lib/arm64-v8a/libala-core.so | grep -ac "applied default country SelFlag=cn" -> 1

# 实机安装与日志验证 (MEIZU_20, exit 0)
adb -s 192.168.50.142:5555 install -r --no-streaming -> Success (1.134s)
ala_tool_native.log (pid=4405):
  [13:57:36.013] settings_defaults: PlayerPrefs methods resolved (hasKey=0x729374ad80 setString=0x729374ac78 save=0x729374ae30)
  [13:57:36.013] settings_defaults: applied default country SelFlag=cn
```

## 3. 决策与理由
- **仅挂在 `initializeSettingValuesForOpenGl/Vulkan`（新装无存档入口）且内置默认生效、不新增 UI 开关** `[V]`——用户确认仅新安装触发、已有存档完全不触碰；复用已有 hook 且加 `!PlayerPrefs.HasKey("SelFlag")` 保护（避免存档丢失但 PlayerPrefs 仍在时覆盖原国家）。否决方案：同时挂 `ProcessAuthentication` 补齐未选老档、新增独立开关。
- **走 ELF 导出 + `il2cpp_runtime_invoke` 调用 `UnityEngine.PlayerPrefs`，零新增 RVA** `[V]`——遵循项目 `il2cpp-native-call-patterns` 规范，免除游戏升版维护 `PlayerPrefs` RVA；详见 `docs/notes/SETTINGS_DEFAULTS_AND_GAME_MIRROR.md` 与 memory `new-install-settings-defaults`。
- 前序已拍板决策 `[?]`（继承，见 `.handoffs/20261225140045-handoff.md`）：`ResilientHttp` 原子轮换池 + 15s PING + 40s 短保活统一全模块网络（非幂等写操作不盲重试，不追补进已发 `1.0.7 Beta 1` 公告）；Bot 新人提醒按 `MatchesAnyBotCommand` 分流；`.aliv` 放行 PNG+JPEG；去首次 Sign in 调原生 `firstConnNo`；`GameMirror` 镜像恢复；`DirectTAA v1` 照相直取 `taaRT`；`PADDOCK_VERSION_CODE=200151`。

## 4. 失败的尝试 — 不要再试
- **前序死路（继承，详证见 `.handoffs/20261225140045-handoff.md` 与 `.handoffs/20261225124950-handoff.md` §4）** `[?]`：
  - `lastRotateAtMs` 初始设 `0L` 且仅靠 `try/catch` 判 `SystemClock.elapsedRealtime()` → Android JVM 单测返回 `0L` 误判防抖失败（须用 `Long.MIN_VALUE` + `rt > 0L` 判据）。不要再试。
  - 仅靠 `connectionPool.evictAll()` 恢复 HTTP/2 黑洞连接 `[X]` → 无法关闭挂着在途流的死连接（见 `docs/notes/RESILIENT_HTTP_NOTES.md` §4）。不要再试。
  - 在内测公告里把首次上线功能的单项开发补齐括出或追补已发公告 → 被用户否决（见 memory `qq-group-announcement-style` 规则 9/10）。不要再试。
  - 历史死路（手写未声明 SVG / 未裁 Material Symbols 留白 / 等过时后台构建 / 同进程连跑 `lint` + `assembleRelease` Full GC / 游戏与涂装/照相/TAA/NPatch 历史死路）。不要再试。

## 5. 已知坑
- **`LiveryModerationScreen.kt`（L522）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[V]`（本会话初始化已用 `rg` 复核源码；`LiveryUploadScreen.kt` 细节待确认）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承，待决定是否收紧）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 在权限异常只清一半时可能误删** `[?]`（继承）。

## 6. 下一步（有序）
1. 在 `MEIZU_20` 继续实测含 `ResilientHttp` + 默认国家中国（`SelFlag=cn`）的当前装机包：重点观察息屏久置切回、Wi-Fi↔5G 切换及围场/涂装频繁刷新自愈情况（查模块日志 `ResilientHttp` 指纹），以及多人/排行榜国旗显示。
2. 跟进群内 `1.0.7 Beta 1` 与新版 Bot（`paddock-api:2.0.0-welcome-cmd`）实测反馈；完成 `MEIZU_20` 余项点验与 `OPD2413` 平板装机。
3. 待用户拍板下个内测版（如 `1.0.7 Beta 2`）发版时机与下一阶段优先级（清理 `feat/aa-override` / 收紧后端 `feedback-author` / 下线 `sync-lsposed-mirror.yml` / `DirectTAA v2` / `feat/engine-sound` 或 `feat/camera-adjust`）。

## 7. 留给用户的开放问题
- 实机体验 `ResilientHttp` 刷新自愈效果如何？`api` 读超时（当前 `10s`）是否需要调整？
- 下一步优先收尾遗留项、跟进内测反馈还是推进新功能分支？
