# HANDOFF — 读全文再开始干活

生成时间: 2026-12-26T21:14:44+08:00 · Git HEAD: `1da33a4`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `1da33a4`（最近发版 Tag `v1.0.7-Fix-2` @ `b9de3e6`，2026-12-26T21:14:44+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `1da33a4`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5` 与 `git -C ../ala-mobile-paddock status --short`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `d85bb72` `[V]`，**工作区干净**，与 `origin/main` 同步（VPS 线上运行镜像 `paddock-api:2.0.0-trial-cdn1` `[?]` 继承）
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[V]`
- 待重探的 `[?]`: 远端 `vivo V1981A`（SD865 / Adreno 650 / Android 12）用户复测 `DirectTAA v1r2` 是否根治黑屏；审核员实测 `paddock-api:2.0.0-trial-cdn1` 与客户端审核试用体验；`cdn-smooth1` 北京时间 `03:00–06:59` 夜间静默窗口线上日志实证（次日晨间抽查）；玩家群对 `1.0.7 Fix 2` 反馈；`MEIZU_20` 目视复核主动空力 T 架双行标题；`unity_log_hook` 真实 C# 异常落盘格式；上游 `7723mod/NPatch#179` 进度；`ResilientHttp` 弱网自愈命中率；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`docs/design/LIVERY_DESIGN.md`

## 1. 当前目标
定位并修复远端用户 `vivo V1981A`（SD865 / Adreno 650 / Android 12 Vulkan 1.1）反馈的 `DirectTAA` 黑屏问题，重构 `DirectTAA v1r2` 着色器与 `aa_hook` 拷贝路径、构建验证 Release APK 并经 `MEIZU_20` 实机验收。全部目标已完成并验证。

## 2. 已验证状态 — 工作实际停在哪
- **工作与固化提交均已推送至 `origin/main`（提交 HANDOFF 前工作区仅剩 `.handoffs/20261226211444-handoff.md` 与 `HANDOFF.md` 自身，姊妹仓工作区干净）** `[V]`：
  - 工作切片 `95c0db7`：`fix(aa): 加固 DirectTAA v1r2 SPIR-V 与 Blit 拷贝以修复 Adreno 650 黑屏`（`app/src/main/assets/ala_taa_modern.bundle`、`NativeBridge.kt`、`native/src/aa_hook.c`）
  - 固化切片 `1da33a4`：`docs: 固化 DirectTAA v1r2 Adreno 650 黑屏根因与 SPIR-V/Blit 门禁`（`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`docs/README.md`）
- **SPIR-V 静态验收与本地构建/装机全绿** `[V]`：
  - 本地脚本 `.tools/build_taa_bundle_v1.py`（本地忽略目录，配套 `.tools/smolv_cli`）以 `glslc --target-env=vulkan1.0 -O0` 重编 `ala_taa_modern.bundle`（32,547 B，`CAB-ala0direct0taa0v1r200000000000`），`spirv-val` 往返全绿且 `OpSwitch/OpUndef/OpIsNan/OpIsInf/CullDistance/OpFunctionCall` 均为 0。
  - 当前版本号原样 `1.0.7 Fix 2` 构建 Release APK（5.1 MB），`unzip -p` 验 `.so`（`DirectTAA v1r2 ... copyTex=0`）、`.dex`（`ala_taa_direct_v1_r2.bundle`）与 bundle SHA-256（`2f3ab4f2...`）一致，已自动拷贝至 `安装包/Ala Mobile Tool 1.0.7 Fix 2.apk` 并无线装机至 `MEIZU_20`（`0.220s Success`）。
- **`MEIZU_20` 实机验收全绿** `[V]`：`pid=21792` 日志确认加载 `ala_taa_direct_v1_r2.bundle`、`DirectTAA v1r2 active[beautify] (2400x1080 fmt=22 pass=0 depthReproj=1 copyTex=0)`，车库实跑 `115.6–120.2 FPS`（`dTaa=927/pc=928`），两次热切 `-1→2→-1` 正常释放 RT，用户目视确认无问题、零报错。
- **复盘固化结果** `[V]`：更新项目记忆 `render-resolution-and-aa-findings`（及 `MEMORY.md` 索引），同步更新 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` 与 `docs/README.md` §5。

### 测试/build 输出（本会话真实输出，含退出码）
```
# python3 .tools/build_taa_bundle_v1.py (exit 0)
direct_taa_v1r2.vert: spv=1856B smolv=475B RelaxedPrecision=0 (0 forbidden ops)
direct_taa_v1r2_p0.frag: spv=44144B smolv=12207B RelaxedPrecision=626 (0 forbidden ops)
direct_taa_v1r2_p1.frag: spv=38728B smolv=10613B RelaxedPrecision=574 (0 forbidden ops)
Wrote app/src/main/assets/ala_taa_modern.bundle (32547 bytes)

# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease (exit 0, 热/冷混合 daemon)
BUILD SUCCESSFUL in 4m 8s (87 actionable tasks: 36 executed, 51 up-to-date)
Lint found 57 warnings, 5 hints (0 unbaselined errors)
SO/DEX/Asset verify: DirectTAA v1r2 / ala_taa_direct_v1_r2.bundle / sha256=2f3ab4f2...
adb install -r --no-streaming (MEIZU_20 192.168.50.142:5555): Success (5247997 bytes in 0.220s)
```

## 3. 决策与理由
- **一次性清零 Adreno 650 / Vulkan 1.1 四类 SPIR-V 高危差异并把 `beautify` 回写改走 `Graphics.Blit`（`DirectTAA v1r2`）** `[V]`——`V1981A` 日志证实 `mode=0`（200% `fmt=22`）正常、`mode=2` 车库 `beautifyActive=1` 必黑屏；比对 18 个 Unity 原生 Vulkan Shader 后定位到 `glslc -O`（`spirv-opt` 冗余消除与 `--merge-return` 空壳 `OpSwitch`/`OpUndef`）、`mediump` `OpIsNan`/`OpIsInf`、隐式 `CullDistance` 与 `Graphics.CopyTexture` 兼容隐患，全部根除并升缓存名防旧 PSO 碰撞（详见 memory `render-resolution-and-aa-findings` 与 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`）。否决方案：先仅让远端用户切 100% 或单点试错（来回多轮耗时且四类隐患本就违背 Unity 原生 Vulkan Shader 规范）。
- **前序已拍板决策（继承，详证见 `.handoffs/20261226211444-handoff.md` 与 `.handoffs/20261226204304-handoff.md`）** `[?]`：审核试用原包 CDN 302 + 本地复用 + 断点续传保活、`/handoff` 强制双仓同步提交、`cdn-smooth1` 冷热分层保活、`LiveryUploadSlotLogic` 三层槽位遮盖与断网补传、主动空力一号黑 T / 二号黄 T、`unity_log_hook`、免配额 blobs 自愈、两阶段 `.stage` 复用、`Fix 7` Lv0 + `--injectdex`、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`DirectTAA v1`、`PADDOCK_VERSION_CODE = 200151`。

## 4. 失败的尝试 — 不要再试
- **用 `glslc -O` 编译自注入 Vulkan Shader、保留隐式 `BuiltIn CullDistance` / 早 `return` 展开的 0-case `OpSwitch` / `mediump` `OpIsNan`/`OpIsInf`，且 `beautify` 路径用 `Graphics.CopyTexture(hist_write, dst)` 回写** → 在 Adreno 740 与 `spirv-val` 上全绿，但在 `vivo V1981A`（Adreno 650 / Vulkan 1.1）车库 100% 黑屏 `[X]`——已改为 `glslc -O0` + 显式 `gl_PerVertex` + 全内联无早 `return` + `highp` 范围判定 + `Graphics.Blit`（详见 memory `render-resolution-and-aa-findings`）。不要再试。
- **审核试用更新单全走 VPS 代理（`allowRedirect=false`）、无本地复用、`purgeExpiredTrialIfLocalExpired()` 误删 `trial_blobs/`、读体零重试** `[?]`（继承，已修复，见 memory `livery-trial-download-resume-and-cdn`）。不要再试。
- **在 `ala-mobile-tool` 执行 `/handoff` 时跳过 `../ala-mobile-paddock` 脏工作区 / 查看运行状况时不按最近部署时间切窗口** `[?]`（继承，已固化至 `CLAUDE.md` 与 memory `post-deploy-status-window`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261226204304-handoff.md` 与 `.handoffs/20261226182534-handoff.md`）** `[?]`：编辑页穿透 `inherited` 读车手与丢 `PATCH`；仅 hook `DebugLogHandler` 捕 Unity 异常；就地 `copyLocal` 复用与 `syncPackMeta` 不验 SHA；R8 `transforms` JAR 损坏仅清 `dex/release`；单传 `-l 0` 不传 `--injectdex`；强制 `.so` `STORED`；仅 `evictAll()` 救 HTTP/2 黑洞。不要再试。

## 5. 已知坑
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`LiveryStore.reconcileMissingBlobs`（L315–347）直接按 `blobExistsInGameOrMirror` 过滤删除，异常与真实缺失未细分** `[V]`（本会话开头读码重探确认）。
- **`NativeBridge.kt` L997 `runCatching { File(cacheBase, "ala_taa_direct_v1.bundle").delete() }` 触发 1 条 Kotlin 2.5 编译警告（Unused return value）** `[V]`（本次编译输出实证，不影响运行与 Lint，下次触碰 `NativeBridge.kt` 时可顺手改为 `try/catch`）。
- **`LiveryModerationScreen.kt`（L523、L1818）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L272–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` 仍为 `Draft` 状态** `[?]`（继承）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。

## 6. 下一步（有序）
1. 将 `安装包/Ala Mobile Tool 1.0.7 Fix 2.apk` 发给 `vivo V1981A`（Adreno 650）用户复测 `DirectTAA v1r2`，确认黑屏已修复（日志应含 `DirectTAA v1r2` 与 `copyTex=0`）；同时收集审核员对 `paddock-api:2.0.0-trial-cdn1` 与新版审核试用下载体验的反馈，决定是否发客户端补丁版。
2. 次日晨间（经过 `03:00–06:59 CST` 后）抽查 VPS `paddock-app-1` 日志，实证 `cdn-smooth1` 夜间静默窗口工作正常。
3. 按用户排期处理 §5 遗留项（后端 `feedback-author` 校验收紧、顶栏 `innerPadding` 清理、镜像仓 `106300-1.0.6` Draft 处理、`reconcileMissingBlobs` 异常区分）或 `OPD2413` 平板装机。

## 7. 留给用户的开放问题
- `vivo V1981A` 用户复测 `DirectTAA v1r2` 与审核试用下载体验收集完成后，是否单独发客户端补丁版（如 `1.0.7 Fix 3`），或合并后续改动一起发版？
- §5 遗留项及 `OPD2413` 平板装机是否安排在后续会话处理？
