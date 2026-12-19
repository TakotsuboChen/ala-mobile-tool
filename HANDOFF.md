# HANDOFF — 读全文再开始干活

生成时间: 2026-12-20T02:57:51+08:00 · Git HEAD: `27645e2`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `27645e2` (2026-12-20T02:57:51+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `27645e2`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `c2fd3fd`（本会话初复核 clean，未改动）`[?]`
- 内置框架 `references/NPatch`: 本地 vendored 仓 `builtin-alamobile` @ `691a3b8b`（含本轮零清单直载与 `:npatch_splash` `1s` 自退出未提交定制改动，`.gitignore` 已忽略，**远端为上游公开仓，严禁 push**）`[V]`
- 待重探的 `[?]`: 反馈用户（Xiaomi `M2105K81AC` / Android 17）升至 `Fix 3` 复核、`core-canary-get` 长期 `slow_miss`/`rescued=` 指标、华东电信 `61.170.82.52` 锚点校准、平板 `OPD2413` 状态
- 先读: `CLAUDE.md`（按索引）、`docs/design/BUILTIN_NPATCH_DESIGN.md`、`docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §16–§17

## 1. 当前目标
根治外置 LSPosed/Vector (`7954`) 注入 `:npatch_splash` 导致的死循环 Toast，彻底脱离标准 Xposed/LSPosed 协议（零清单直载、`8.1.0 Fix 3` 瘦身移除 `f1_pu_banks.aeng`、`:npatch_splash` 自退出），重组 `安装包/` 目录并在 `MEIZU_20` 完成含全清缓存重建在内的实机闭环验收。余下为远端用户反馈复核、线上 CDN 指标观察及双特性分支决策。

## 2. 已验证状态 — 工作实际停在哪
- **工作切片已提交并推送 `origin/main`** `[V]`: `750c249`（移除 `META-INF/xposed/*`、`xposed*` manifest、`res/values/arrays.xml`；`InstanceMode` 实例隔离与主进程守卫；`SUPPORTED_COEX_FIX = 3`；`NPatchVersionGateTest`；`安装包/README.md` 迁至 `安装包/游戏/README.md`）。
- **固化切片已提交并推送 `origin/main`** `[V]`: `27645e2`（`docs/design/BUILTIN_NPATCH_DESIGN.md`、`docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §16.5/§17、`docs/README.md`、`.claude/skills/coex-apk-builder/SKILL.md`）。
- **共享记忆已更新且索引已压至 25 KB 以下** `[V]`: 新增 `installers-dir-layout.md`，更新 `no-extra-apk-copies.md` 与 `npatch-workflow-and-signing.md`；项目 `MEMORY.md` 由 `150 行 / 25,792 B` 精简至 **`150 行 / 20,517 B`**（`150/150` 链接保留，详规见对应 memory 文件）。
- **零清单模块 APK (`1.0.6 Beta 2` / `106220`)** `[V]`: `app/build/outputs/apk/release/app-release.apk`（`4,804,418 B`，sha256 `a0c411c4...3d92`）——zip 内含 `xposed`/`npatch` 条目数 `0`；`AndroidManifest.xml`（UTF-16LE）无 `xposedmodule`/`xposedminversion`/`xposedscope`；`mapping.txt` 确认 `AlaMobileModule` 原名保留；签名 `e0bc20a5...e574` 与 `FixedExternalModuleService` 一致。
- **瘦身共存版 APK (`8.1.0 Fix 3` / `200153`)** `[V]`: `安装包/游戏/Ala Mobile Pro 8.1.0 Fix 3.apk`（`667M`，sha256 `9a97b5a5...3439`，已移除 `159M` `assets/f1_pu_banks.aeng`，备份仍在 `build/v8.1.0-official/v8.1.0-fix2-dec/`）——签名 `b3720382...3a57`、`versionName='8.1.0 Fix 3'`、`useManager=false`/`builtinExternalModule=true`/`VERSION_CODE=875`；`Defl` 仅 `*.dat`/`config.json`/`loader.bin`；`classes.dex` 与 `loader.bin` 均含零清单直载与 `:npatch_splash` 自退出标记。
- **`安装包/` 重组** `[V]`: `安装包/游戏/` 归档 `26` 项历史游戏包与 `README.md`；`安装包/` 顶层仅放最新一对 `Ala Mobile Tool 1.0.6 Beta 2.apk` 与 `Ala Mobile Pro 8.1.0 Fix 3.apk`（sha256 校验一致）。
- **`MEIZU_20`（`192.168.50.142:5555`）实机端到端验收** `[V]`:
  - 双包覆盖安装 `Success`（模块 `0.269s`，游戏 `26.378s`）；
  - 模块 `ConfigActivity`：`LsposedStatus.evaluate: builtinNPatchReady=true`；
  - 游戏冷启：`npatch gate pass: NPATCH 框架=875 (builtin=true)`、`进程名: com.Takotsubo.AlamobileFormula`、`BillingManager.Awake()` 解锁成功、`Overlay`/`MusicPlayer`（直读 `f1_music.mp3`）/`livery`/`PaddockUploader` 均正常、单 `tid=6818` 零双注入、`logcat -b crash` 空；
  - **全清缓存重建（连 `.npatch_patch_stamp` 一并清空，不碰存档）**：`NPatchSplashActivity` → `UnityPlayerActivity` **`5.32s`** → `GrantPermissionsActivity` **`1.53s`**（总计 **`6.85s`**，彻底消除旧版 `15.48s` 双解压黑屏）；重建文件 `1332483447.apk` 与 `libnpatch-5faee2b317ff5.so` 为 `400` 只读；`.npatch_patch_stamp = 1797706164172-698789580`；`:npatch_splash` 交接后已退出无残留；`02:55:32.614` `paddock startup greeting` 成功。
- **继承状态** `[?]`: 线上 `paddock-api:2.0.0-liveries29`（`c2fd3fd`）首轮 `boot-core-full-get` `3576/3576`、`failed=0`；平板 `OPD2413` 未动；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）（本会话初 `git branch -vv` 确认存在 `[V]`，未碰内容）。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` clean（`references/NPatch` 保留本地未提交定制改动）。

### 测试/build 输出（本次实跑，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease && ./gradlew --stop
Command exited with code 0 (4m 9s)
NPatchVersionGateTest: 4/4 pass; LiveryOptimizationTest: 12/12 pass
lintReportDebug: 0 new errors, 69 warnings, 5 hints (baseline filtered 2 errors, 14 warnings)
1 Daemon stopped

# cd references/NPatch && ./gradlew :jar:buildRelease && ./gradlew --stop
Command exited with code 0 (43s)
out/release/jar-v1.1.0-875-release.jar (9.5M)
1 Daemon stopped

# apktool b --use-aapt2 + zipalign + apksigner + NPatch CLI (--builtin-external -l 3)
Command exited with code 0 (33s) -> 安装包/游戏/Ala Mobile Pro 8.1.0 Fix 3.apk (667M)
```

## 3. 决策与理由
- **彻底脱离标准 Xposed/LSPosed 协议（零清单直载 + `InstanceMode` + `Fix 3`）** `[V]`——用户明确要求外部 NPatch/LSPosed 管理器彻底不可见且无论如何配置都不影响；保留 `META-INF/xposed/*` 无法阻止管理器发现与注入。详见 `docs/design/BUILTIN_NPATCH_DESIGN.md`。
- **暂移 `assets/f1_pu_banks.aeng`（`159M`）瘦身 `Fix 3`** `[V]`——`main` 已剥离真实 F1 引擎声浪功能，移除后游戏包 `826M → 667M`、冷缓存重建 `13.91s → 5.32s`；备份仍留于 `build/v8.1.0-official/v8.1.0-fix2-dec/`。
- **`安装包/` 顶层仅放最新一对、`安装包/游戏/` 归档历史** `[V]`——用户指令「以后都这样，你自动做」，已落盘 memory `installers-dir-layout` 与 `coex-apk-builder` skill。
- **上线全网预热 + 平时 `6` 个三网跨大区核心 L2 锚点纯完整 `GET` 双轨保活** `[?]`（继承自前轮，详见 `docs/design/LIVERY_CDN_RESEARCH.md`）。

## 4. 失败的尝试 — 不要再试
- 保留 `META-INF/xposed/*` 仅靠运行时屏蔽弹窗 → 外部 LSPosed/Vector/NPatch 管理器列表仍会发现并允许误勾模块，注入 `:npatch_splash` 与主进程 `[V]`——已彻底删除标准清单改零清单直载。不要再试。
- 仅在 `ForceUpdateGate` 判断 `context.packageName != GAME_PKG_COEX` → `:npatch_splash` 等子进程 `packageName` 同样等于游戏包名，挡不住空壳子进程起 `2.5s` Toast 循环 `[V]`——必须校验完整 `processName == COEXISTENCE_PKG`。不要再试。
- 用 `HEAD` 探测跳过 `HIT` 或刷 L2 → 只发 `HEAD` 后后续 `GET` 仍慢拉 `[?]`（继承）。不要再试。
- 旧 `cdn-keepwarm` 写死 `4m/8m` 超时 + `warmupBlobKeepWarmMax=240` + `ctx.Err()` 返回 `err=nil` → 腰斩且假报 `done` `[?]`（继承，已修复）。不要再试。
- 将 `43.174.*` 纳为核心 L2 锚点 → `HIT` TTFB 仍 `0.83–1.26s` `[?]`（继承）。不要再试。
- `docker save | gzip | ssh ... 'bash -s' <<'EOF'` → heredoc 抢占 stdin `[?]`（继承）。不要再试。
- VPS 直接跑 `docker ps` → `permission denied`（需 `sudo docker`）`[?]`（继承）。不要再试。
- `NPatchSplashActivity` 不同步 `.npatch_patch_stamp` → 主进程 `wipeAll()` 删刚解压 `origin.apk` 致二次黑屏 `[V]`（已于 `Fix 3` 全清缓存实机证实根治）。不要再试。
- `:npatch_splash` 未覆写 `instantiateApplication()` → `ClassNotFoundException: com.pairip.application.Application` `[?]`（继承，已修复）。不要再试。
- `NPatch` CLI `-o <apk路径>` → 当成目录创建 `[?]`（继承，已改传临时输出目录再 `mv`）。不要再试。
- `LiveryModerationScreen` 在 `derivedStateOf` 里放 `!loadingMore` → 自取消卡死 `[?]`（继承）。不要再试。
- `LiveryPreviewSlotGridCell` 将 `subtitle` 放标题与图片间 → 四宫格不齐平 `[?]`（继承）。不要再试。
- `QQ Bot` 读 `member_count` → 恒 `0`（应为 `group_member_num`）`[?]`（继承）。不要再试。
- 管理端 `PasswordInput` 未设 `autoComplete='new-password'` → autofill 覆写 `bot_app_secret` 触发 401 `[?]`（继承）。不要再试。
- Python `zipfile.ZipFile.open("assets/npatch/origin.apk")` → `Overlapped entries`（应使用 `unzip -t`）`[?]`（继承）。不要再试。
- 未询问目标设备默认装平板 `OPD2413` → 被用户纠正 `[?]`（继承，见 memory `no-autonomous-device-control`）。不要再试。

## 5. 已知坑
- **新模块 APK 与 `8.1.0 Fix 3` 强配套** `[V]`：旧 `8.1.0 Fix 2` 的内置 NPatch 写死只读 `META-INF/xposed/*`，无法再加载已彻底删除标准清单的新模块。
- **Shell `rm -rf .../cache/*` 会漏删隐藏文件 `.npatch_patch_stamp`** `[V]`：完整模拟系统「清除缓存」须加 `.../cache/.[!.]*`。
- **反馈用户（Xiaomi `M2105K81AC` / Android 17）尚未升至 `Fix 3` 复核** `[?]`：依赖新包分发后用户确认外部管理器列表已消失、无误弹窗及无主进程双注入。
- **6 锚点中 `123.6.40.77` 与 `123.125.246.68` 偏华北/山东** `[?]`：华东电信 `61.170.82.52` 未进前 6，且尚未用 Cloudflare R2 `GetObject` 计数实测 L2 父池去重（继承）。
- **两分支合并回 `main` 时需去重 hook** `[?]`：合入 `feat/engine-sound` 与 `feat/camera-adjust` 时须切回共享 `hud_hide_get_cam_view_state()` 去重 `IRDSCarCamera` hook（继承）。
- **WSL2 并发 Gradle daemon 易 OOM** `[?]`：切换 `ala-mobile-tool` 与 `references/NPatch` 构建前先 `./gradlew --stop`（本轮已严格执行）。
- **`Takotsubo.jks` 签名口令严禁落盘** `[?]`（继承，本轮未落盘）。
- **服务端认领 SQL `NULLS FIRST`** `[?]`：`mobile_liveries.go`/`livery_feedbacks.go` 仍有客户端排序兜底（继承）。
- **已解决（不再搬运）**: 项目 `MEMORY.md` 超 `25 KB` 截断线（已精简为 `20,517 B` `[V]`）；`8.1.0 Fix 2/3` 清缓存双解压黑屏（已全清缓存实测 `6.85s` 闭合 `[V]`）。
- **归档参考**: `.handoffs/20261220025611-handoff.md` 与 `.handoffs/20261220022558-handoff.md`。

## 6. 下一步（有序）
1. 跟进外部 LSPosed 共存设备（如反馈用户 Xiaomi `M2105K81AC`）换用 `1.0.6 Beta 2` + `8.1.0 Fix 3` 后的实机反馈（管理器列表消失、无误弹窗、无双注入）。
2. 观察线上 `paddock-app-1` 的 `core-canary-get`（`15m`）与 `core-full-get`（`6h`）`slow_miss`/`rescued=`，结合 R2 `GetObject` 计数决定是否纳入 `61.170.82.52`。
3. 视用户指令决定是否将新双包同步安装到平板 `OPD2413`（未经明确指定严禁碰设备）。
4. 按用户节奏验收/合入 `feat/engine-sound` 与 `feat/camera-adjust`（合入声浪时需重新按需打包 `f1_pu_banks.aeng`）。

## 7. 留给用户的开放问题
- 是否需要将 `Ala Mobile Tool 1.0.6 Beta 2.apk` 与 `Ala Mobile Pro 8.1.0 Fix 3.apk` 同步装到平板 `OPD2413`？
- `VersionGate.kt` 中 `Fix 3` 注释尚未注明「已移除 `f1_pu_banks.aeng`」（为避免重编模块），下次改代码时顺手补上还是暂保持？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
