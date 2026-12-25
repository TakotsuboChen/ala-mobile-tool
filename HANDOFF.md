# HANDOFF — 读全文再开始干活

生成时间: 2026-12-26T02:18:30+08:00 · Git HEAD: `16d2ef1`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `16d2ef1` (2026-12-26T02:18:30+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `16d2ef1`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0be6977` `[V]`（工作区干净）
- 本地忽略子仓 `references/NPatch`（分支 `builtin-alamobile`，基于 `691a3b8b`）: 含定制与本次 `bypass_sig.cpp` + `NPatch.java` 工作区改动（未 commit，产物 `out/release/jar-v1.1.0-875-release.jar` 已编译同步）`[V]`
- 待重探的 `[?]`: Android 10 真机远端用户（`vivo V2020A` / `HONOR KKG-AN00`）复测 `8.1.0 Fix 7` + 新版 `Tool`；上游 `7723mod/NPatch#179` 进度；`ResilientHttp` 弱网/切网/久置自愈命中率；`MEIZU_20` 余项点验与 `OPD2413` 平板装机；已有存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §19、`docs/design/BUILTIN_NPATCH_DESIGN.md`、`.claude/skills/coex-apk-builder/SKILL.md`

## 1. 当前目标
根治 Android 10（API 29）用户开屏秒崩且零日志问题，打通 WSL2 宿主机 Android 模拟器与 `mobile-mcp` 复现环境，将 `Ala Mobile Pro 8.1.0 Fix 7` 切换至 `sigBypassLevel=0`（Lv0 None）+ `--injectdex` 零 `origin.apk` 缓存直启架构，并完成模块 Android 10 兼容修复与双端（模拟器 + `MEIZU_20`）全链路实机验证。

## 2. 已验证状态 — 工作实际停在哪
- **仓库工作区（提交 HANDOFF 前）干净**，最近 3 个提交均已推送至 `origin/main` `[V]`：
  - `b491aa9` fix(compat): Android 10 `requestLegacyExternalStorage="true"` + `AllFilesPermission`/`PermissionGateScreen` 运行时存储权限门控 + `Logger.init` 先调 `externalMediaDirs` 自建媒体目录 + `LogExporter` 游戏/NPatch 日志缺失诊断段。
  - `82f69d7` chore(gate): `VersionGate.SUPPORTED_COEX_FIX = 7`（模块版本保持 `1.0.7 Beta 1 / 107210` 未升版）。
  - `16d2ef1` docs: 固化 `docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §19、`docs/design/BUILTIN_NPATCH_DESIGN.md`、`docs/README.md`、`.claude/skills/coex-apk-builder/SKILL.md` 与 `CLAUDE.md`；同步更新项目记忆 `npatch-workflow-and-signing` 与全局 `~/.claude/CLAUDE.md`（WSL2 宿主 `adb` 包装、模拟器与 `mobile-mcp`）。
- **NPatch 修复与上游反馈** `[V]`：
  - `references/NPatch` `bypass_sig.cpp` 将 `query_redirected_statx()` 改为 `syscall(__NR_newfstatat, ...)`，并已提报 [`7723mod/NPatch#179`](https://github.com/7723mod/NPatch/issues/179)（用户确认无需再更新 Issue）。
  - `references/NPatch` `NPatch.java` 在 `-l 0 --injectdex` 下跳过嵌入 `origin.apk` 且 `copyEntry` 保留源 `.so` 压缩；共存底包 `build/v8.1.0-release-coex-dec/AndroidManifest.xml` 移除 `:npatch_splash` 中转，入口直达 `UnityPlayerActivity`。
- **成品与装机实证（均在 `安装包/`，未入 Git）** `[V]`：
  - `安装包/Ala Mobile Pro 8.1.0 Fix 7.apk`（同步 `安装包/游戏/`）：`783 MB`（`820,002,470 B`），SHA-256 `3e775519...558bd`，V2+V3 签名 `b3720382...3a57`，`sigBypassLevel=0`、无 `origin.apk`、`lib/*.so` 维持 `Defl`、启动入口 `UnityPlayerActivity`。
  - `安装包/Ala Mobile Tool 1.0.7 Beta 1.apk`：SHA-256 `a07ea5b7...9620a`，`:app:lint` 0 错误、`:app:testDebugUnitTest` 通过。
  - 双设备验证：`Android10_API29` 模拟器 Lv3（修 `__NR_statx`）与 Lv0（`--injectdex`）均 0 崩溃且自动生成 `Android/media/.../ala_tool.log`；`MEIZU_20` 覆盖安装 + 清数据冷启 + 终版 783 MB 包均全绿，`cache/` 从 ~780 MB 降至 **`863 KB`**、`NPatch bootstrap` 仅 **`150 ms`**。
- **本机新增环境（已固化至全局 `~/.claude/CLAUDE.md`）** `[V]`：
  - `~/.local/bin/adb` 透传宿主 `/mnt/c/Android/platform-tools/adb.exe`；宿主 AVD `Android10_API29`（API 29 `x86_64`）；`@mobilenext/mobile-mcp@latest` 双端 MCP 已接通（注意当前同时连着 `emulator-5554` 与 `192.168.50.142:5555`，任何 `adb` 命令必须显式带 `-s`）。

### 测试/build 输出（本次交接真实输出，含退出码）
```
# ./gradlew :app:testDebugUnitTest --console=plain && ./gradlew --stop (exit 0)
BUILD SUCCESSFUL in 15s (27 actionable tasks: 27 up-to-date; 1 Daemon stopped)

# MEIZU_20 终版 Lv0 Fix 7 装机与运行实证 (exit 0)
adb -s 192.168.50.142:5555 install -r --no-streaming -> Success (48s, 820002470 bytes)
du -sh /data/data/com.Takotsubo.AlamobileFormula/cache -> 863K (code_cache 516K, 零 origin.apk)
npatch/log/20261226.log: 02:12:39.401 Loaded patch config -> 02:12:39.551 NPatch bootstrap completed (150ms)
```

## 3. 决策与理由
- **Ala Mobile Pro `8.1.0 Fix 7` 切至 `sigBypassLevel=0` + `--injectdex` + 无 `origin.apk` + 移除 `:npatch_splash`** `[V]`——实机证伪「必须 Lv3 去签兜底」的旧假设，一举省掉 ~780 MB `code_cache` 空间、解压进度条及全部 native 去签 hook 风险（详见 `docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §19 与 memory `npatch-workflow-and-signing`）。否决方案：仅修 `__NR_statx` 继续沿用 Lv3。
- **保留本地 `bypass_sig.cpp` `__NR_newfstatat` 修复且不再追加更新 GitHub Issue #179** `[V]`——用户确认 #179 反映的是上游全档位通用 bug，无需添噪声。
- 前序已拍板决策 `[?]`（继承，见 `.handoffs/20261226021800-handoff.md`）：新装默认国家 `SelFlag=cn`（零 RVA `il2cpp_runtime_invoke`）、`ResilientHttp` 原子轮换池统一网络层、Bot 新人提醒按 `MatchesAnyBotCommand` 分流、`.aliv` 放行 PNG+JPEG、`GameMirror` 镜像恢复、`DirectTAA v1` 照相直取 `taaRT`、`PADDOCK_VERSION_CODE=200151`。

## 4. 失败的尝试 — 不要再试
- **单传 `-l 0` 而不传 `--injectdex`** → 外层 APK 丢失游戏原版 `classes*.dex`，Lv0 又不解压 `origin.apk` 致 `ClassNotFoundException` `[V]`——见 `NPATCH_CACHE_CRASH_NOTES.md` §19.4。不要再试。
- **`-l 0 --injectdex` 下保留 `copyEntry` 对 `.so` 强制 `STORED`** → `extractNativeLibs=true` 源包的 `libil2cpp.so`/`libunity.so` 被强行解压令包体虚胖 53 MB（834 MB vs 783 MB）`[V]`——已改回保留源压缩方式。不要再试。
- **在 `x86_64` 模拟器直接安装 820 MB ARM64 完整游戏 APK** → `INSTALL_FAILED_NO_MATCHING_ABIS` / `defcontainer` 16 MB heap OOM `[V]`——模拟器复现 NPatch native 崩溃应剥离 `lib/` 与大资产打轻量 scratch 包（`libnpatch.so` 自带 `x86_64`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261226021800-handoff.md` 与 `.handoffs/20261225140045-handoff.md` §4）** `[?]`：`lastRotateAtMs` 初始设 `0L` 致单测误判防抖；仅靠 `connectionPool.evictAll()` 救 HTTP/2 黑洞 `[X]`；向已发公告追补条目；历史 UI/构建/涂装/照相/TAA/NPatch 死路。不要再试。

## 5. 已知坑
- **`EnvInfo.kt` 将 `ro.vivo.os.version` 硬编码拼接为 `"OriginOS "` 前缀** `[V]`——旧款 vivo Android 10 Funtouch OS（如 `V2020A`，`ro.vivo.os.version=13.0`）会被误记为 `OriginOS 13.0`（本会话被用户当场指出，尚未修改代码，待决定是否顺手修正）。
- **`LiveryModerationScreen.kt`（L522）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 异常时可能误删** `[?]`（继承）。
- ~~`NPatch-Sweep` 与 `libc.__openat` 并发竞态~~：已由 `Fix 7` 切至 Lv0（无 `libc.__openat` inline hook）从结构上消除 `[V]`，不再搬运。

## 6. 下一步（有序）
1. 将最新一对成品（`安装包/Ala Mobile Pro 8.1.0 Fix 7.apk` + `安装包/Ala Mobile Tool 1.0.7 Beta 1.apk`）分发给报崩的 Android 10 用户（`vivo V2020A` / `HONOR KKG-AN00`）或内测群，收集真机实测与日志反馈。
2. 如需顺手修复 `EnvInfo.kt` 的 vivo `OriginOS` / `Funtouch OS` 识别前缀，或清理本会话的模拟器/临时 scratch 包（`~/.gemini/.../scratch/`），按用户指示处理。
3. 视反馈与用户排期推进后续工作（`MEIZU_20` 余项点验与 `OPD2413` 平板装机、决定是否发下一版内测及收尾遗留项）。

## 7. 留给用户的开放问题
- 是否需要顺手修复 `EnvInfo.kt` 里把旧 vivo Funtouch OS 拼成 `OriginOS` 的显示前缀？
- 需要为这版 `Ala Mobile Pro 8.1.0 Fix 7` + `Ala Mobile Tool` 生成一份内测群公告吗？
