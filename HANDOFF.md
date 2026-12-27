# HANDOFF — 读全文再开始干活

生成时间: 2026-12-27T15:57:58+08:00 · Git HEAD: `cb6dbf3`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `cb6dbf3`（最近发版 Tag `v1.0.7-Fix-2` @ `b9de3e6`，2026-12-27T15:57:58+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `cb6dbf3`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5` 与 `git -C ../ala-mobile-paddock status --short`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `d85bb72` `[V]`，**工作区干净**，与 `origin/main` 同步（VPS 线上运行镜像 `paddock-api:2.0.0-trial-cdn1` `[?]` 继承）
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[?]`（继承）
- 待重探的 `[?]`: 远端 `vivo V2312A`（iQOO Z8x 5G / SD6 Gen 1 / 44 槽自定义涂装）用户复测第 2 圈弯道与实时排名刷新顿挫是否根治；远端 `vivo V1981A`（SD865 / Adreno 650 / Android 12）用户复测 `DirectTAA v1r2` 是否根治黑屏；审核员实测 `paddock-api:2.0.0-trial-cdn1` 与客户端审核试用体验；`cdn-smooth1` 北京时间 `03:00–06:59` 夜间静默窗口线上日志实证；玩家群对 `1.0.7 Fix 2` 反馈；`MEIZU_20` 目视复核主动空力 T 架双行标题；`unity_log_hook` 真实 C# 异常落盘格式；上游 `7723mod/NPatch#179` 进度；`ResilientHttp` 弱网自愈命中率；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/notes/LIVERY_FAST_LOAD.md`、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`

## 1. 当前目标
定位并修复远端用户 `vivo V2312A`（SD6 Gen 1 / 44 槽自定义涂装）反馈的「一到第 2 圈在弯道一卡一卡的，调低画质/关 120 帧无效，原版无此现象」问题，完成涂装热路径零 FUSE 系统调用改造、后台日志批量写盘与 CPU 探针 `tid` 差分修复、构建实证并经 `MEIZU_20` 实机验收。全部目标已完成并验证。

## 2. 已验证状态 — 工作实际停在哪
- **工作与固化提交均已推送至 `origin/main`（提交 HANDOFF 前工作区仅剩 `.handoffs/20261227155758-handoff.md` 与 `HANDOFF.md` 自身，姊妹仓工作区干净）** `[V]`：
  - 工作切片 `87a0920`：`fix(livery): 消除涂装热路径 FUSE 同步调用并优化日志批写与 CPU 探针`（`native/src/livery_hook.c`、`native/src/native_log.c`、`app/src/main/kotlin/tools/alamobile/mod/util/ThreadCpuProbe.kt`）
  - 固化切片 `cb6dbf3`：`docs: 固化涂装热路径零 FUSE 系统调用架构与第 2 圈过弯卡顿根因`（`docs/notes/LIVERY_FAST_LOAD.md`、`docs/README.md`）
- **构建与二进制产物实证全绿** `[V]`：
  - 当前版本号原样 `1.0.7 Fix 2` 串行运行 `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease` 全绿（0 未基线错误）；
  - 未剥离 `libala-core.so`（`2r2c361w`）反汇编实证：`find_slot_state` 仅在 `g_force_reload != 0` 时分支调 `sync_configs_locked`，`slot_blob_is_readable` 零 `stat@plt` 并命中有代次校验的 `g_trial_readable`/`g_equip_readable`，`logq_writer` 启用 16 KB `batch_buf` 单批写入；APK 内 `libala-core.so` SHA-256（`7893f2f8...`）与 strip 产物一致，`classes.dex` 含 `elapsedRealtime` 与 `CPUprobe cores=`；
  - 已自动同步安装包 `安装包/Ala Mobile Tool 1.0.7 Fix 2.apk`（SHA-256 `14193b88...`）并无线装机至手机 `MEIZU_20`（`192.168.50.142:5555`，`0.251s Success`）。
- **`MEIZU_20` 实机验收全绿（`pid=22248`，`15:48:11–15:52:19`，满载 84 槽自定义涂装、多圈 + Auto DRS）** `[V]`：
  - 进赛道后零冗余配置同步、零 `unreadable` 回退/警告，`AssignCorrectMaterials done in 88ms (gpu_hits=20 ... pool=84)`；
  - 435 个 `ABSdiag` 500ms 步进窗口：`min=476.0ms / p50=499.0ms / p95=508.0ms / p99=511.0ms / max=527.0ms`，`>540ms` 毛刺 **0 次**；
  - `CPUprobe` `lamobileFormula` 由修前虚假 `128.8–143.6` 回落至真实 `1.1–5.6`（`UnityMain=7.1–7.9`）；`native_log` 写入 8,633 行 **0 丢行**。
- **复盘固化结果** `[V]`：增量更新项目记忆 `livery-fast-load-gpu-pool` 与 `native-log-must-be-async`（及 `MEMORY.md` 索引），同步更新 `docs/notes/LIVERY_FAST_LOAD.md`（v3.4）与 `docs/README.md` §5。

### 测试/build 输出（本会话真实输出，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease (exit 0, 冷 daemon 启动)
BUILD SUCCESSFUL in 3m 36s (87 actionable tasks: 34 executed, 53 up-to-date)
Lint found 57 warnings, 5 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
SO/DEX verify: libala-core.so sha256=7893f2f8... (find_slot_state tbnz g_force_reload, slot_blob_is_readable 0 stat@plt, logq_writer.batch_buf) | APK sha256=14193b88...
adb -s 192.168.50.142:5555 install -r --no-streaming: Success (5247997 bytes in 0.251s)
MEIZU_20 pid=22248: 435 ABSdiag windows p50=499.0ms p99=511.0ms max=527.0ms (0 >540ms), 0 lines dropped
```

## 3. 决策与理由
- **热路径彻底零 FUSE syscall（独立代次可读性缓存 + 仅低频边界同步配置），并顺带修复日志批写与 `ThreadCpuProbe` 同名线程错减** `[V]`——反汇编实证游戏第 2 圈起经 `SendMicrosectorsGapToUI` / `UpdateTimesUI` 单帧调用 `GetResolvedTeam()` 20–30 次，旧实现每次 9 次同步 FUSE `stat()` 在中端机造成单帧冻结 60–344ms；将可读性缓存独立于 `livery_table_t`（避免破坏 `sync_configs_locked` 的 `memcmp` 变更判定）+ 代次校验 `g_readable_cache_gen`，在保持切前台/实时换装 100% 灵敏的前提下将跑圈热路径降至 0 syscall（详见 memory `livery-fast-load-gpu-pool` 与 `docs/notes/LIVERY_FAST_LOAD.md` v3.4）。否决方案：将 `blob_readable_state` 字段直接放入 `livery_slot_t`（会破坏 `memcmp` 致每次同步误判表变化并触发全场景刷新）。
- **前序已拍板决策（继承，详证见 `.handoffs/20261227155758-handoff.md` 与 `.handoffs/20261226211444-handoff.md`）** `[?]`：`DirectTAA v1r2` SPIR-V 门禁与 `Graphics.Blit` 回写、审核试用原包 CDN 302 + 本地复用 + 断点续传保活、`/handoff` 强制双仓同步提交、`cdn-smooth1` 冷热分层保活、`LiveryUploadSlotLogic` 三层槽位遮盖与断网补传、主动空力一号黑 T / 二号黄 T、`unity_log_hook`、免配额 blobs 自愈、`Fix 7` Lv0 + `--injectdex`、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`PADDOCK_VERSION_CODE = 200151`。

## 4. 失败的尝试 — 不要再试
- **在 `find_slot_state()` / `slot_blob_is_readable()` 等跑圈热路径执行无条件 `stat()`/`open()`，或将可读性缓存字段塞进参与 `memcmp` 的 `livery_slot_t`** → 第 2 圈弯道/排名刷新单帧 200+ 次 FUSE 往返，在中端机（SD6 Gen 1）阻塞 `UnityMain` 60–344ms（旗舰机 UFS 4.0 会掩盖该 bug）；塞进 `livery_slot_t` 则破坏 `memcmp` `[X]`——已改为热路径纯内存查找 + 独立代次缓存 `g_trial_readable`/`g_equip_readable`（详见 memory `livery-fast-load-gpu-pool`）。不要再试。
- **把第 2 圈弯道卡顿归因于画质/GPU、120Hz 热降频、LTPO 刷屏或 `IRDSSkidmarks.LateUpdate` 胎印随圈数膨胀** → `vivo V2312A`（IPS LCD 120Hz 非 LTPO）`pid=6858` 在 `force120=false` + 零踏板下帧间仍稳 50–60 FPS 却每 1–5s 单帧卡 60–187ms，且反汇编 `0x179E258` 证伪胎印数组增长（恒固定 `maxMarks=1024`）`[X]`——真实根因已锁死为 `proxy_get_resolved_team` 同步 FUSE 风暴。不要再试。
- **用 `glslc -O` 编译自注入 Vulkan Shader、保留 `CullDistance`/`OpSwitch`/`OpIsNan` 及 `beautify` `CopyTexture`** `[?]`（继承，已修复为 `DirectTAA v1r2`，详见 `.handoffs/20261227155758-handoff.md`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261227155758-handoff.md` 与 `.handoffs/20261226204304-handoff.md`）** `[?]`：审核试用全走 VPS 代理/无复用/误删 `trial_blobs`/读体零重试；`/handoff` 漏检姊妹仓；编辑页穿透 `inherited`；仅 hook `DebugLogHandler`；就地 `copyLocal` 与 `syncPackMeta` 不验 SHA；R8 `transforms` JAR 损坏仅清 `dex/release`；单传 `-l 0` 不传 `--injectdex`；强制 `.so` `STORED`；仅 `evictAll()` 救 HTTP/2 黑洞。不要再试。

## 5. 已知坑
- **`NativeBridge.kt` L997 `runCatching { File(cacheBase, "ala_taa_direct_v1.bundle").delete() }` 触发 1 条 Kotlin 2.5 编译警告（Unused return value）** `[V]`（本会话编译输出再次复现，不影响运行与 Lint，下次触碰 `NativeBridge.kt` 时可顺手改为 `try/catch`）。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`LiveryStore.reconcileMissingBlobs`（L315–347）直接按 `blobExistsInGameOrMirror` 过滤删除，异常与真实缺失未细分** `[?]`（继承）。
- **`LiveryModerationScreen.kt`（L523、L1818）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L272–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` 仍为 `Draft` 状态** `[?]`（继承）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。

## 6. 下一步（有序）
1. 将 `安装包/Ala Mobile Tool 1.0.7 Fix 2.apk` 发给 `vivo V2312A`（iQOO Z8x 5G）用户复测第 2 圈过弯与实时排名刷新顿挫，并同步跟踪 `vivo V1981A`（Adreno 650）用户的 `DirectTAA v1r2` 复测及审核员对 `paddock-api:2.0.0-trial-cdn1` 的反馈。
2. 抽查 VPS `paddock-app-1` 日志，实证 `cdn-smooth1` 北京时间 `03:00–06:59` 夜间静默窗口工作正常。
3. 按用户排期决定是否将 `DirectTAA v1r2` 与本次涂装热路径零 FUSE 修复打包发版，或推进 §5 遗留项与 `OPD2413` 平板装机。

## 7. 留给用户的开放问题
- 待 `vivo V2312A` 与 `vivo V1981A` 两位远端用户复测完成后，是否合并发一版客户端补丁（如 `1.0.7 Fix 3`）？
- §5 遗留项及 `OPD2413` 平板装机是否安排在后续会话处理？
