# HANDOFF — 读全文再开始干活

生成时间: 2026-12-27T16:27:47+08:00 · Git HEAD: `190b71f`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `190b71f`（最近发版 Tag `v1.0.7-Fix-3` @ `a4949a5`，2026-12-27T16:27:47+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `190b71f`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5` 与 `git -C ../ala-mobile-paddock status --short`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `d85bb72` `[V]`，**工作区干净**，与 `origin/main` 同步（VPS 线上运行镜像 `paddock-api:2.0.0-trial-cdn1` `[?]` 继承）
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[?]`（继承）
- 待重探的 `[?]`: 远端国内无梯子网络下 `UpdateDownloader` 真实测速日志与低速切源表现；模块检出新版本后游戏冷启是否稳定命中 `cached latest version hit (mailbox)`；远端 `vivo V2312A`（iQOO Z8x 5G / SD6 Gen 1）复测第 2 圈弯道顿挫与 `vivo V1981A`（Adreno 650）复测 `DirectTAA v1r2` 黑屏；玩家群对 `1.0.7 Fix 3` 反馈；审核员实测 `paddock-api:2.0.0-trial-cdn1` 与客户端审核试用体验；`cdn-smooth1` 北京时间 `03:00–06:59` 夜间静默窗口线上日志；`MEIZU_20` 目视复核主动空力 T 架双行标题；`unity_log_hook` 真实 C# 异常落盘格式；上游 `7723mod/NPatch#179` 进度；`ResilientHttp` 弱网自愈命中率；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/notes/UPDATE_AND_DOWNLOAD.md`、`docs/notes/LIVERY_FAST_LOAD.md`

## 1. 当前目标
定位 `1.0.7 Fix 1` 漏检 `Fix 2` 且不强更的根因，加固跨进程版本门控缓存/日志/检查源，实现先并发真字节测速再从最快源下载（支持低速自动切源），并完成 `1.0.7 Fix 3 (107303)` 的构建装机、`/readme`、`/release` 发布及正式版群公告更新。全部目标已完成并验证。

## 2. 已验证状态 — 工作实际停在哪
- **工作、发版与固化提交均已推送至 `origin/main`（提交 HANDOFF 前工作区仅剩 `.handoffs/20261227162747-handoff.md` 与 `HANDOFF.md` 自身，姊妹仓工作区干净）** `[V]`：
  - 工作切片 `596b906`：`fix(update): 加固跨进程版本门控缓存与日志并实现多源并发测速下载`（`CrossPkgMailbox.kt`、`ResilientHttp.kt`、`ForceUpdateGate.kt`、`UpdateChecker.kt`、`UpdateDownloader.kt`、`UpdateDialog.kt`、`OverviewPagerMiuix.kt`、`UpdateCheckerTest.kt`、`UpdateDownloaderTest.kt`）
  - 发版切片 `a4949a5`（Tag `v1.0.7-Fix-3`）：`chore(release): v1.0.7 Fix 3`（`app/build.gradle.kts`、`README.md`、`RELEASE_NOTES.md`）
  - 固化切片 `190b71f`：`docs: 固化更新检查跨进程缓存与多源测速下载架构（1.0.7 Fix 3）`（`CLAUDE.md`、`docs/README.md`、`docs/notes/UPDATE_AND_DOWNLOAD.md`）
- **构建、实证、装机与双仓发布全绿** `[V]`：
  - 串行运行 `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease` 全绿（0 未基线错误）；
  - APK（5.1 MB，`5264377` 字节，SHA-256 `e2a15ee7...`）DEX 实证含 `Ala Mobile Tool v1.0.7 Fix 3 (107303)`、`update_latest.json`、`edgeone.gh-proxy.com`、`download order:`；已同步顶层 `安装包/Ala Mobile Tool 1.0.7 Fix 3.apk`（清理旧 Fix 2）并无线装机至手机 `MEIZU_20`（`192.168.50.142:5555`，`0.259s Success`，`dumpsys` 确认 `107303 / 1.0.7 Fix 3`）；
  - CI Run `52080095337`（`build` + `sync-lsposed / sync`）`success`；源仓 Release `v1.0.7-Fix-3`、镜像仓 Release `107303-1.0.7_Fix_3`（均 `isPrerelease=false`、`5264377` 字节、手工 `RELEASE_NOTES.md`）与镜像仓 `README.md` 均核验一致；
  - 本地 QQ 群正式版公告 `docs/RELEASE_ANNOUNCEMENT.md`（`.gitignore` 忽略，10 行纯文本零 Markdown）已更新为 `1.0.7 Fix 3`。
- **复盘固化结果** `[V]`：增量更新项目记忆 `release-notes-fidelity`（含 `MEMORY.md` 索引），新增工程笔记 `docs/notes/UPDATE_AND_DOWNLOAD.md` 并同步 `docs/README.md` §5 与 `CLAUDE.md`。

### 测试/build 输出（本会话真实输出，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease (exit 0, 4m 17s)
BUILD SUCCESSFUL in 4m 17s (87 actionable tasks: 42 executed, 45 up-to-date)
Lint found 57 warnings, 5 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
APK: 5.1M (5264377B) sha256=e2a15ee7... | DEX strings: Ala Mobile Tool v1.0.7 Fix 3 (107303), update_latest.json, edgeone.gh-proxy.com, download order:
adb -s 192.168.50.142:5555 install -r --no-streaming: Success (0.259s) | dumpsys: versionCode=107303, versionName=1.0.7 Fix 3
gh run watch 52080095337 --exit-status (exit 0): build + sync-lsposed/sync success | source v1.0.7-Fix-3 & mirror 107303-1.0.7_Fix_3 & mirror README verified
```

## 3. 决策与理由
- **存量 `1.0.7 Fix 1` 留待未来升主/次/修订号（如 `1.0.8`）自然拉起，不改乱 tag 规范；当前同步补齐跨进程缓存 `update_latest.json` 与诊断日志** `[V]`——`Fix 1` 旧解析器固定把 `v1.0.7-Fix-N` 算成 `107300 <= 107301`，代码不可热更（详见 `docs/notes/UPDATE_AND_DOWNLOAD.md`）。否决方案：改为非标准 6 位数字 tag 强行兼容（破坏 CI 与新版严格 `^\d{6}$`）。
- **APK 下载采用并发 256KB `Range` 真字节测速 + `PK\x03\x04` 魔数验真 + 快源 500ms 宽限收口 + 持续 5s `< 30 KB/s` 低速切源，弹窗保持极简文案（`正在测速...` / `正在下载... XX%`）** `[V]`——用户确认方案 A2 + A3；实测 `gh-proxy.org` TTFB 0.44s 但 0B 卡死、直连不断流限速几十 KB/s（详见 `docs/notes/UPDATE_AND_DOWNLOAD.md`）。否决方案：HEAD/TTFB 测速、串行直连排第一、仅断流切源。
- **前序已拍板决策（继承，详证见 `.handoffs/20261227162747-handoff.md`）** `[?]`：涂装热路径零 FUSE 系统调用与日志 16KB 批写、`DirectTAA v1r2` SPIR-V 门禁与 `Graphics.Blit` 回写、审核试用原包 CDN 302 + 本地复用 + 断点续传保活、`/handoff` 强制双仓同步提交、`cdn-smooth1` 冷热分层保活、`LiveryUploadSlotLogic` 三层槽位遮盖与断网补传、主动空力一号黑 T / 二号黄 T、`unity_log_hook`、免配额 blobs 自愈、`Fix 7` Lv0 + `--injectdex`、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`PADDOCK_VERSION_CODE = 200151`。

## 4. 失败的尝试 — 不要再试
- **串行尝试且 GitHub 直连排第一，或仅用 `HEAD`/TTFB 测速选 APK 镜像，或把任意 HTTP 404 当 `NoUpdate`** → 直连国内常不断流但限速几十 KB/s 永不切源；`gh-proxy.org`/`v4.gh-proxy.org` 返回 206 且 TTFB 0.44s 后 0B 卡死；`fastgit.cc` 对 API 返回 HTML 404 误导竞速判无更新 `[X]`——已改为并发 256KB `Range` 真字节 + `PK\x03\x04` 验真 + 低速切源 + JSON 404 校验（详证见 `docs/notes/UPDATE_AND_DOWNLOAD.md`）。不要再试。
- **面向用户文档沿用旧 README 里的失真词（如把涂装审核「临时试用」写成「试穿」）** → 被用户直接打回（`“试穿”？什么傻逼词汇`）`[X]`——已全量修正并固化进 memory `release-notes-fidelity`。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261227162747-handoff.md`）** `[?]`：热路径执行 `stat()`/`open()` 或把可读性缓存塞进 `memcmp` 结构体；把第 2 圈卡顿归因于画质/LTPO/胎印；`glslc -O`/保留 `CullDistance`/`OpSwitch`/`OpIsNan`/`beautify` `CopyTexture`；审核试用全走 VPS/误删 `trial_blobs`/读体零重试；`/handoff` 漏检姊妹仓；编辑页穿透 `inherited`；仅 hook `DebugLogHandler`；就地 `copyLocal` 与 `syncPackMeta` 不验 SHA；R8 `transforms` JAR 损坏仅清 `dex/release`；单传 `-l 0` 不传 `--injectdex`；强制 `.so` `STORED`；仅 `evictAll()` 救 HTTP/2 黑洞。不要再试。

## 5. 已知坑
- **`NativeBridge.kt` L997 与 `CrossPkgMailbox.kt` L165 `runCatching { ... }` 触发 2 条 Kotlin 2.5 编译警告（Unused return value）** `[V]`（本会话编译输出实证，不影响运行与 Lint，后续触碰时顺手改 `try/catch`）。
- **存量 `1.0.7 Fix 1` 客户端因旧版 `parseVersionCode` 不认 `Fix` 后缀，无法通过 `v1.0.7-Fix-3` 自动强更** `[V]`——需群文件手动更新或待后续升至 `1.0.8` 时自动拉起。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`LiveryStore.reconcileMissingBlobs`（L315–347）异常与真实缺失未细分** `[?]`（继承）。
- **`LiveryModerationScreen.kt`（L523、L1818）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L272–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` 仍为 `Draft` 状态** `[?]`（继承）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。

## 6. 下一步（有序）
1. 收集玩家群对 `1.0.7 Fix 3` 的实机反馈：重点跟踪 `vivo V2312A`（第 2 圈弯道卡顿）、`vivo V1981A`（Adreno 650 `DirectTAA v1r2` 黑屏）、审核员对 `paddock-api:2.0.0-trial-cdn1` 与审核试用下载的体验，以及后续升级时 `UpdateDownloader` 真实测速日志与 `mailbox` 0ms 强更日志。
2. 抽查 VPS `paddock-app-1` 日志，实证 `cdn-smooth1` 北京时间 `03:00–06:59` 夜间静默窗口工作正常。
3. 按用户排期推进 §5 遗留项或 `OPD2413` 平板装机；若后续需要自动拉起仍停留在 `1.0.7 Fix 1` 的存量用户，下次发版可由用户决定升至 `1.0.8`。

## 7. 留给用户的开放问题
- 群文件上传 `安装包/Ala Mobile Tool 1.0.7 Fix 3.apk` 与发送 `docs/RELEASE_ANNOUNCEMENT.md` 公告后，收集到的用户反馈优先处理哪项？
- §5 遗留项及 `OPD2413` 平板装机是否安排在后续会话处理？
