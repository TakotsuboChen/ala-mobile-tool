# HANDOFF — 读全文再开始干活

生成时间: 2026-12-26T02:56:00+08:00 · Git HEAD: `841c31b`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `841c31b` (2026-12-26T02:56:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `841c31b`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0be6977` `[V]`（工作区干净）
- 本地忽略子仓 `references/NPatch`（分支 `builtin-alamobile`，基于 `691a3b8b`）: 含定制与 `bypass_sig.cpp` + `NPatch.java` 工作区改动 `[V]`
- 待重探的 `[?]`: `MEIZU_20` 新版 EULA v3 弹窗与热解锁/默认开启实测反馈；Android 10 远端真机（`vivo V2020A` / `HONOR KKG-AN00`）复测 `8.1.0 Fix 7` + 新版 `Tool`；上游 `7723mod/NPatch#179` 进度（截至 2026-12-26 02:20 为 `OPEN`/0 评论）；`ResilientHttp` 弱网/久置自愈命中率；`OPD2413` 平板装机；已有存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`app/src/main/kotlin/tools/alamobile/mod/config/ModConfig.kt`、`app/src/main/kotlin/tools/alamobile/mod/EulaManager.kt`、`native/src/unlock_hook.c`

## 1. 当前目标
完成 `安装包/` 目录出 git 忽略、排查用户“解锁不生效”日志并修复连带暴露的局部位置 JSON 退回单踏板与解锁热生效缺陷、将「解锁付费内容」默认改为开启并升级用户协议至 v3，同时构建验证并装机至 `MEIZU_20`。

## 2. 已验证状态 — 工作实际停在哪
- **仓库工作区（提交 HANDOFF 前）干净**，本会话 2 个原子工作提交均已推送至 `origin/main` `[V]`：
  - `bbfd7fa` `chore(git): 将安装包目录加入 .gitignore 并移出 Git 追踪`（`.gitignore` 新增 `/安装包/`，`git rm -r --cached` 移除 `安装包/游戏/README.md`，本地磁盘全部文件保留）。
  - `841c31b` `fix(unlock,config): 修复局部位置 JSON 退回单踏板、支持热解锁、默认开启解锁并更新用户协议 v3`：
    - 排查用户日志（`HONOR BVL-AN00` Android 14 无 GMS，模块 `1.0.6 / 69a37d6`）实证：用户未打开「解锁付费内容」开关（模块日志零 `Config written`，两次启动均 `enableUnlock=false` 跳过 native 解锁；8.1.0 正式版 `BillingManager` 偏移经 `il2cpp-dumps/v8.1.0-release/dump.cs` 核对无误）。
    - `ModConfig.kt` 修复 `migratePedalMode()` 仅在 `json.has(KEY_LEGACY_ENABLE_CONTROL_REPLACEMENT)` 时走旧迁移，消除“拖动悬浮球写局部位置 JSON 导致默认 `DUAL` 退回 `SINGLE`”；新增 `DEFAULT_ENABLE_UNLOCK = true` 单一事实源并统一 `AlaMobileModule` / `ConfigReceiver` / `PedalOverlayView`。
    - `BillingHook.kt` 增加 `unlockEnabled` 门控；`AlaMobileModule.runDelayedMainInit` 从 `liveSettings` 重读 `enableUnlock`；`ConfigReceiver` 支持运行中热触发 `NativeBridge.forceUnlockNow()`（进程级幂等）；`unlock_hook.c` 增加字段偏移非零兜底并对 preserve 预设的 `IsUnlocked=true` 在未解锁过时复位 `false` 后调 `SetUnlocked(true)`。
    - `EulaManager.kt` 升至 `EULA_VERSION = 3`，新增第 2 条「付费内容解锁说明（未购正版体验后 24 小时内前往『配置 → 常规』手动关闭）」并同步更新第 8 条「隐私声明」。
    - 新增 `ModConfigTest.kt`（4 个单元测试覆盖局部 JSON 保 `DUAL`、默认 `enableUnlock=true`、显式 `false` 与旧键迁移）。
- **成品与装机实证（版本保持 `1.0.7 Beta 1 / 107210` 未升版）** `[V]`：
  - `安装包/Ala Mobile Tool 1.0.7 Beta 1.apk`：`5.0 MB`（`5,228,749 B`），SHA-256 `5e2b6f008802fcd48e9f5d13e87cb1e416e358a1f38b446931c9475bf6d95757`；APK 产物实证 4/4 全绿（`libala-core.so` 含 `resetting pre-set IsUnlocked=true -> false`，`classes*.dex` 含 `ConfigReceiver: hot forceUnlockNow returned`、新版 EULA 24h 文案与新版隐私声明）。
  - 已装机至 `MEIZU_20`（`192.168.50.142:5555`）：`install -r --no-streaming` → `Success`（0.265s），未触碰 `emulator-5554`。
  - 配套游戏包 `安装包/Ala Mobile Pro 8.1.0 Fix 7.apk`（`783 MB`）保持在位未改动 `[V]`。
- **经验固化（不进 Git，已写共享记忆）** `[V]`：新增全局记忆 `gradle-r8-corrupted-transform-jar.md`，更新项目记忆 `modconfig-add-field-sync.md` 与 `unlock-popup-preserve-mode.md`。

### 测试/build 输出（本次交接真实输出，含退出码）
```
# ./gradlew :app:testDebugUnitTest --console=plain && ./gradlew --stop (exit 0)
BUILD SUCCESSFUL in 25s (27 actionable tasks: 4 executed, 23 up-to-date; 1 Daemon stopped)

# ./gradlew :app:assembleRelease --console=plain && ./gradlew --stop (exit 0, cold daemon)
BUILD SUCCESSFUL in 1m 30s (54 actionable tasks: 7 executed, 1 from cache, 46 up-to-date)
VERIFY so:unlock_force_now_reset: PASS / dex:hot_forceUnlockNow: PASS / dex:eula_24h_close: PASS / dex:eula_privacy: PASS

# 此前同批源码 ./gradlew :app:lint (exit 0, 0 errors; 后续仅改 EulaManager 一行中文字符串)
```

## 3. 决策与理由
- **「解锁付费内容」默认值改为开启（`DEFAULT_ENABLE_UNLOCK = true`），并同步升级 `EULA_VERSION = 3`** `[V]`——用户定案降低新手首次上手门槛，同时在协议第 2 条明确未购正版用户须在 24 小时内手动关闭，并顺带更新过时的第 8 条隐私声明（由老用户重签确认）。否决方案：保持默认关闭或仅改条款不递增 `EULA_VERSION`。
- **`安装包/` 整目录加入 `.gitignore` 并移出 Git 追踪** `[V]`——此前 `安装包/游戏/README.md` 留在索引中，整目录剔除后彻底避免大体积构建产物与本地归档污染仓库。
- **本次无新增游戏逆向结论，按 `CLAUDE.md` L8 豁免更新 `docs/`** `[V]`——`BillingManager` 8.1.0 偏移此前已验证，本轮仅为业务配置/热解锁修复与协议更新。
- 前序已拍板决策 `[?]`（继承，详证见 `.handoffs/20261226025500-handoff.md`）：`Ala Mobile Pro 8.1.0 Fix 7` Lv0 + `--injectdex` 零 `origin.apk` 直启并移除 `:npatch_splash`、保留本地 `bypass_sig.cpp` `__NR_newfstatat` 修复且不追更 #179、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`DirectTAA v1`、`PADDOCK_VERSION_CODE=200151`。

## 4. 失败的尝试 — 不要再试
- **R8 在 `transforms/.../runtime-runtime.jar:SlotTable.class` 报 `ArrayIndexOutOfBoundsException` 时仅清理 `app/build/intermediates/dex/release`** → 依然稳定复现同一越界崩溃 `[V]`——根因是 Gradle transform 缓存 JAR 本身 `bad CRC 8c323caf` 损坏，必须 `unzip -t` 验 CRC 并删除对应 `~/.gradle/caches/.../transforms/<hash>` 目录重生成（见全局记忆 `gradle-r8-corrupted-transform-jar`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261226025500-handoff.md` 与 `.handoffs/20261226021800-handoff.md`）** `[?]`：单传 `-l 0` 不传 `--injectdex` 致 `ClassNotFoundException`；`-l 0 --injectdex` 强制 `.so` `STORED` 致包体虚胖 53 MB；`x86_64` 模拟器直装 820 MB ARM64 游戏包 OOM/ABI 不匹配；仅靠 `connectionPool.evictAll()` 救 HTTP/2 黑洞 `[X]`；历史 UI/构建/涂装/照相/TAA/NPatch 死路。不要再试。

## 5. 已知坑
- **`EnvInfo.kt` 将 `ro.vivo.os.version` 硬编码拼接为 `"OriginOS "` 前缀** `[?]`（继承）——旧款 vivo Android 10 Funtouch OS 会被误记为 `OriginOS 13.0`。
- **`LiveryModerationScreen.kt`（L522）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 异常时可能误删** `[?]`（继承）。

## 6. 下一步（有序）
1. 等待用户在 `MEIZU_20` 上点验新版 EULA v3 弹窗、热解锁与局部位置保存不再退回单踏板的结果，或将最新一对成品（`安装包/Ala Mobile Pro 8.1.0 Fix 7.apk` + `安装包/Ala Mobile Tool 1.0.7 Beta 1.apk`）发给反馈用户/内测群收集实测反馈。
2. 按用户排期处理开放问题与遗留点验（`EnvInfo.kt` vivo 前缀修复、`OPD2413` 平板装机、决定是否生成内测群公告或清理本机模拟器/临时 scratch 包）。

## 7. 留给用户的开放问题
- 是否需要顺手修复 `EnvInfo.kt` 里把旧 vivo Funtouch OS 拼成 `OriginOS` 的显示前缀？
- 需要为这版 `Ala Mobile Pro 8.1.0 Fix 7` + 最新 `Ala Mobile Tool 1.0.7 Beta 1` 生成一份内测群公告吗？
