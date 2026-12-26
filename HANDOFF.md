# HANDOFF — 读全文再开始干活

生成时间: 2026-12-26T11:18:00+08:00 · Git HEAD: `3eb113c`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `3eb113c` (2026-12-26T11:18:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `3eb113c`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0be6977` `[V]`（工作区干净）
- 本地忽略子仓 `references/NPatch`（分支 `builtin-alamobile`，基于 `691a3b8b`）: 含定制与 `bypass_sig.cpp` + `NPatch.java` 工作区改动 `[V]`
- 待重探的 `[?]`: `MEIZU_20` 上 `1.0.7 Beta 2`（EULA v3 / 热解锁 / 默认开启解锁 / 局部位置保双踏板）实测反馈；内测群对 `Ala Mobile Tool 1.0.7 Beta 2` + `Ala Mobile Pro 8.1.0 Fix 7`（含 Android 10 远端真机 `vivo V2020A` / `HONOR KKG-AN00`）的实测反馈；上游 `7723mod/NPatch#179` 进度（截至 2026-12-26 10:43 经 `gh issue view` 核实仍 `OPEN` / 0 评论 `[V]`）；`ResilientHttp` 弱网/久置自愈命中率；`OPD2413` 平板装机；已有存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`app/build.gradle.kts`、`docs/BETA_ANNOUNCEMENT.md`（`.gitignore` 本地文件）、`app/src/main/kotlin/tools/alamobile/mod/util/EnvInfo.kt`

## 1. 当前目标
将模块升级至 `1.0.7 Beta 2`（`versionCode = 107220`），按 `Beta 1 → Beta 2` 单版增量更新内测群公告，完成 Release 构建、APK 产物实证、同步 `安装包/` 顶层并装机至 `MEIZU_20`。

## 2. 已验证状态 — 工作实际停在哪
- **仓库工作区（提交 HANDOFF 前）干净**，本会话工作切片已提交并推送至 `origin/main` `[V]`：
  - `3eb113c` `chore(version): 升级模块版本号至 1.0.7 Beta 2 (107220)`（仅改 `app/build.gradle.kts` 的 `versionCode = 107220` 与 `versionName = "1.0.7 Beta 2"`；遵循 `test-builds-not-public` 未改动 `README.md`）。
- **内测群公告（本地 `.gitignore` 忽略，不进 Git）** `[V]`：
  - `docs/BETA_ANNOUNCEMENT.md` 已更新为 2026/12/26 10 行纯文本公告（双更新：`Ala Mobile Tool 1.0.7 Beta 2` + `Ala Mobile Pro 8.1.0 Fix 7`；仅含 `Beta 1` 公告定稿后的增量：Fix 7 免缓存直启与 Android 9/10 修复、默认开启解锁与热解锁/用户协议更新、`ResilientHttp` 防刷新卡死、新安装默认国家中国与局部位置保双踏板修复）。
- **Release 成品、顶层同步与装机实证** `[V]`：
  - `安装包/Ala Mobile Tool 1.0.7 Beta 2.apk`：`5.0 MB`（`5,228,749 B`），SHA-256 `d549a6d20b3c354ad46c9aa08044ed7eb52b78a0774d332805ca98ce471289e0`（顶层旧 `Beta 1` 已清理）。
  - `aapt2 dump badging` 实证：`name='tools.alamobile.mod' versionCode='107220' versionName='1.0.7 Beta 2'`；APK 符号实证 3/3 全绿（`dex:versionName PASS` / `dex:hot_forceUnlockNow PASS` / `so:unlock_force_now_reset PASS`）。
  - 配套游戏包 `安装包/Ala Mobile Pro 8.1.0 Fix 7.apk`（`783 MB`，匹配 `SUPPORTED_COEX_FIX = 7`）保持在位未改动 `[V]`。
  - 已装机至 `MEIZU_20`（`192.168.50.142:5555`）：`adb -s 192.168.50.142:5555 install -r --no-streaming` → `Success`（`0.291s`），`dumpsys package` 实证机内版本为 `107220 / 1.0.7 Beta 2`；未触碰 `emulator-5554`。
- **复盘固化与 `docs/` 说明** `[V]`：本会话为纯升版/公告/构建/装机，无用户纠正或新逆向结论，按 `CLAUDE.md` L8 豁免 `docs/` 更新，且复盘无可固化项。

### 测试/build 输出（本次交接真实输出，含退出码）
```
# ./gradlew :app:assembleRelease --console=plain && ./gradlew --stop (exit 0, cold daemon)
> Task :app:lintVitalReportRelease: Lint found no errors or warnings
BUILD SUCCESSFUL in 2m 25s (54 actionable tasks: 23 executed, 31 up-to-date; 1 Daemon stopped)
aapt2: package: name='tools.alamobile.mod' versionCode='107220' versionName='1.0.7 Beta 2'
VERIFY: dex:versionName PASS / dex:hot_forceUnlockNow PASS / so:unlock_force_now_reset PASS

# adb -s 192.168.50.142:5555 install -r --no-streaming (exit 0)
Success (5228749 bytes in 0.291s); dumpsys: versionCode=107220 / versionName=1.0.7 Beta 2
```

## 3. 决策与理由
- **升级至 `1.0.7 Beta 2`（`107220`）且不动 `README.md`** `[V]`——用户明确下达升版指令；内测版不公开发布（见项目记忆 `test-builds-not-public`），且自单轨内置 NPatch 后 `app/build.gradle.kts` 为唯一版本真源（仓库无 `module.prop`）。
- **内测群公告列「模块、游戏双更新」且严格单版增量** `[V]`——经核查旧 `docs/BETA_ANNOUNCEMENT.md`（12/25 仅更新模块 `Beta 1`）、`安装包/游戏/` 时间戳（`Fix 7` 打包于 12/26 02:11）与 `VersionGate.SUPPORTED_COEX_FIX = 7`，必须同时要求更新 `Ala Mobile Pro 8.1.0 Fix 7`，且仅列 `Beta 1` 公告定稿之后的 4 组增量变更（见项目记忆 `qq-group-announcement-style`）。
- **前序已拍板决策（继承，详证见 `.handoffs/20261226111745-handoff.md` 与 `.handoffs/20261226025500-handoff.md`）** `[?]`：`DEFAULT_ENABLE_UNLOCK = true` 与 `EULA_VERSION = 3`、`安装包/` 整目录加入 `.gitignore`、`Fix 7` Lv0 + `--injectdex` 零 `origin.apk` 直启并移除 `:npatch_splash`、保留本地 `bypass_sig.cpp` `__NR_newfstatat` 修复、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`DirectTAA v1`、`PADDOCK_VERSION_CODE = 200151`。

## 4. 失败的尝试 — 不要再试
- **R8 在 `transforms/.../runtime-runtime.jar:SlotTable.class` 报 `ArrayIndexOutOfBoundsException` 时仅清理 `app/build/intermediates/dex/release`** → 依然稳定复现同一越界崩溃 `[?]`（继承）——根因是 Gradle transform 缓存 JAR 本身 `bad CRC 8c323caf` 损坏，必须 `unzip -t` 验 CRC 并删除对应 `~/.gradle/caches/.../transforms/<hash>` 目录重生成（见全局记忆 `gradle-r8-corrupted-transform-jar`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261226025500-handoff.md` 与 `.handoffs/20261226021800-handoff.md`）** `[?]`：单传 `-l 0` 不传 `--injectdex` 致 `ClassNotFoundException`；`-l 0 --injectdex` 强制 `.so` `STORED` 致包体虚胖 53 MB；`x86_64` 模拟器直装 820 MB ARM64 游戏包 OOM/ABI 不匹配；仅靠 `connectionPool.evictAll()` 救 HTTP/2 黑洞 `[X]`；历史 UI/构建/涂装/照相/TAA/NPatch 死路。不要再试。

## 5. 已知坑
- **`EnvInfo.kt` 将 `ro.vivo.os.version` 硬编码拼接为 `"OriginOS "` 前缀** `[V]`（本会话已读 `app/src/main/kotlin/tools/alamobile/mod/util/EnvInfo.kt:190` 确认）——旧款 vivo Android 10 Funtouch OS 会被误记为 `OriginOS 13.0`。
- **`LiveryModerationScreen.kt`（L522）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 异常时可能误删** `[?]`（继承）。

## 6. 下一步（有序）
1. 收集 `MEIZU_20` 与内测群对 `Ala Mobile Tool 1.0.7 Beta 2` + `Ala Mobile Pro 8.1.0 Fix 7` 的实测反馈（重点关注 EULA v3、默认/热解锁、局部位置保存、Android 9/10 启动与存储兼容、`ResilientHttp` 自愈）。
2. 按用户排期处理遗留问题与点验项（修复 `EnvInfo.kt` vivo 前缀、`OPD2413` 平板装机、按需清理本机模拟器/历史临时文件，以及处理 §5 已知坑）。

## 7. 留给用户的开放问题
- 是否需要顺手修复 `EnvInfo.kt` 里把旧 vivo Funtouch OS 拼成 `OriginOS` 的显示前缀？
- 需要同时给 `OPD2413` 平板装上 `1.0.7 Beta 2` 吗？
