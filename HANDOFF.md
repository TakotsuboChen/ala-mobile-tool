# HANDOFF — 读全文再开始干活

生成时间: 2026-12-26T14:38:30+08:00 · Git HEAD: `dd1f86a`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `dd1f86a`（最近发版 Tag `v1.0.7-Fix-1` @ `c95d9c0`，2026-12-26T14:38:30+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `dd1f86a`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0be6977` `[V]`，**工作区含未提交改动**：`M service/cdn_warmup.go` 与 `?? service/cdn_warmup_test.go` `[V]`（本会话未触碰，为跨会话在途改动）
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b`，含 `bypass_sig.cpp` + `NPatch.java` 等定制工作区改动 `[V]`
- 待重探的 `[?]`: 玩家群对 `Ala Mobile Tool 1.0.7 Fix 1` 零配额损坏自愈与头盔互换修复的实测反馈；`MEIZU 20` 目视验收上传/编辑与审核预览主动空力 T 架双行标题；`../ala-mobile-paddock` 未提交 CDN 预热重构的测试/提交/部署排期；上游 `7723mod/NPatch#179` 进度；`ResilientHttp` 弱网/久置自愈命中率；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`README.md`、`RELEASE_NOTES.md`、`docs/RELEASE_ANNOUNCEMENT.md`（`.gitignore` 本地文件）、`docs/design/LIVERY_DESIGN.md`、`app/src/main/kotlin/tools/alamobile/mod/util/EnvInfo.kt`

## 1. 当前目标
定位并根治 `1.0.7` 玩家反馈的涂装头盔错乱/双车手同盔事故，落地不占用月度下载流量的损坏 `.aliv` 自动自愈，按要求为主动空力车型上传/编辑与审核预览页增加 T 架颜色双行标题，升版并全链路发布 `Ala Mobile Tool 1.0.7 Fix 1`（`107301`、`v1.0.7-Fix-1`）及更新正式版群公告。

## 2. 已验证状态 — 工作实际停在哪
- **本会话全部工作、发布与固化提交已推送至 `origin/main`（提交 HANDOFF 前工作区仅剩归档与 HANDOFF 自身）** `[V]`：
  - `4238ea1` `fix(livery): 修复头盔互换增量复用覆写、跨版本元数据错位与免流量自愈`（`CrossPkgMailbox.kt`、`LiveryClient.kt`、`LiveryStore.kt`、`App.kt`、`LiverySwapReuseAndMetaTest.kt`）
  - `ccb0df4` `feat(livery): 上传编辑与审核预览主动空力头盔增加 T 架颜色双行标题`（`LiveryModels.kt`、`LiveryComponents.kt`、`LiveryUploadScreen.kt`、`LiveryModerationScreen.kt`）
  - `c95d9c0` `chore(release): v1.0.7-Fix-1`（`app/build.gradle.kts` `107301 / 1.0.7 Fix 1`、`README.md`、`RELEASE_NOTES.md`），Annotated Tag `v1.0.7-Fix-1` 已推送。
  - `dd1f86a` `docs: 固化涂装互换复用红线、免流量自愈与主动空力 T 架提示（1.0.7 Fix 1）`（`docs/design/LIVERY_DESIGN.md`）。
- **生产库与游戏侧取证确认清白** `[V]`：
  - VPS `paddock-postgres-1` 实查 `2026 常规涂装`（`v16`）迈凯伦 `1:15:helmet_1`（皮亚斯特里 `sha=641424157d9c56e6`, `753007B`）与 `1:15:helmet_2`（诺里斯 `sha=9612bbe52db0ddfb`, `187194B`）完全正确互异；`DriversUpdater.UpdateDriversMaterials`（`0x1878248`）与 `applyCustomHelmet`（`0x1877f98`）反汇编确认按 `team*2+seat` 正常加载。
- **GitHub Actions CI、源 Release、LSPosed 镜像仓、顶层包与实机装机验收全部通过** `[V]`：
  - CI Run `51909112152`：`build`（`8m17s`）+ `sync-lsposed / sync`（`13s`）均 `success`。
  - 源 Release `v1.0.7-Fix-1`：`isPrerelease=false`、`isDraft=false`、资产 `Ala.Mobile.Tool.v1.0.7.Fix.1.apk`（`5,228,745 B`）、正文为手工 `RELEASE_NOTES.md`。
  - 镜像 Release `107301-1.0.7_Fix_1`（`Xposed-Modules-Repo/tools.alamobile.mod`）：`isPrerelease=false`、`isDraft=false`、资产与正文一致；镜像 `README.md` 已同步 `1.0.7 Fix 1` 并保留 `Source URL`。
  - 顶层拿取区已同步 CI 官方签名 APK：`安装包/Ala Mobile Tool 1.0.7 Fix 1.apk`（`5.0 MB`，SHA-256 `2769e1a1a4a33be767ce50553925e6e67afe341eaffd6abe4b7bbdedbf3db760`）+ `安装包/Ala Mobile Pro 8.1.0 Fix 7.apk`（`783 MB`）。
  - 已续装至 `MEIZU 20`（`192.168.50.142:5555`）：`0.218s Success`，`dumpsys package` 实证 `versionCode=107301 / versionName=1.0.7 Fix 1`。
  - `docs/RELEASE_ANNOUNCEMENT.md`（本地 `.gitignore` 忽略，9 行纯文本零 Markdown）已更新为 `1.0.7 Fix 1` 仅更新模块公告。
- **复盘固化结果** `[V]`：新增项目记忆 `livery-swap-reuse-and-zero-quota-repair`、更新项目记忆 `livery-mod-preview-and-short-name`、同步更新 `docs/design/LIVERY_DESIGN.md`。

### 测试/build 输出（本会话真实输出，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --console=plain && ./gradlew --stop (exit 0)
Lint found 57 warnings, 5 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 4m 54s (87 actionable tasks: 42 executed, 45 up-to-date; 1 Daemon stopped)
# DEX + aapt2 验证: versionCode='107301' versionName='1.0.7 Fix 1'; repairCorruptedBlobs / stagedCommit= / 黄色 T 架 / 黑色 T 架 全 FOUND

# gh run watch 51909112152 --exit-status (exit 0)
✓ build in 8m17s / ✓ sync-lsposed / sync in 13s / completed with 'success'

# adb -s 192.168.50.142:5555 install -r --no-streaming (exit 0)
Success (5228745 bytes in 0.218s); dumpsys: versionCode=107301 / versionName=1.0.7 Fix 1
```

## 3. 决策与理由
- **用现有免配额直连端点 `GET /v1/liveries/blobs/:itemId/:ver` 实现损坏密文自愈（零后端改动）** `[V]`——用户要求「修复并不占用下载流量」；线上该端点不走 `/download`，零配额消耗、零下载量增加且支持 302 EdgeOne CDN + `?proxy=1` 回落，避免动到 `../ala-mobile-paddock` 未提交在途改动。详见 memory `livery-swap-reuse-and-zero-quota-repair`。
- **增量复用改为两阶段 `.stage` 暂存 + 实盘 SHA-256 校验，`syncPackMeta` 按 `blobSha256` 门控** `[V]`——根治 `helmet_1 <-> helmet_2` 互换环覆写与未更新时名盔反转，单测 `LiverySwapReuseAndMetaTest` 5 项锁死。
- **主动空力 T 架颜色双行标题仅限上传/编辑与审核预览两页** `[V]`——按用户明确指令：上传/编辑页保持「一号/二号车手头盔」固定标题 + T 架副标题，审核预览页保留车手短名 + T 架副标题，其他页面不动。详见 memory `livery-mod-preview-and-short-name`。
- **前序已拍板决策（继承，详证见 `.handoffs/20261226143819-handoff.md` 与 `.handoffs/20261226025500-handoff.md`）** `[?]`：`README.md` 现状陈述、`DEFAULT_ENABLE_UNLOCK = true` 与 `EULA_VERSION = 3`、`Fix 7` Lv0 + `--injectdex`、`bypass_sig.cpp` `__NR_newfstatat`、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`DirectTAA v1`、`PADDOCK_VERSION_CODE = 200151`。

## 4. 失败的尝试 — 不要再试
- **增量更新时循环就地 `CrossPkgMailbox.copyLocal(src, target)` 复用 `.aliv` 且只比对 `fileLength`** → 互换头盔（同 `itemId`）时把 `helmet_1` 覆写成 `helmet_2` 后又将其拷回 `helmet_2`，导致双车手同盔并污染 `GameMirror` `[V]`——详见 memory `livery-swap-reuse-and-zero-quota-repair` 与 `docs/design/LIVERY_DESIGN.md` §4。不要再试。
- **`syncPackMeta` / `syncPackDriverMeta` 不验 `blobSha256` 直接拿服务端最新版元数据覆写本地槽位** → 未更新 `.aliv` 时车手名提前变新致名盔反转 `[V]`——详见同上。不要再试。
- **R8 在 `transforms/.../runtime-runtime.jar:SlotTable.class` 报越界时仅清理 `app/build/intermediates/dex/release`** → 依然复现 `[?]`（继承）——必须 `unzip -t` 验 CRC 删除损坏 transform 缓存（见全局记忆 `gradle-r8-corrupted-transform-jar`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261226025500-handoff.md` 与 `.handoffs/20261226021800-handoff.md`）** `[?]`：单传 `-l 0` 不传 `--injectdex` 致 `ClassNotFoundException`；`-l 0 --injectdex` 强制 `.so` `STORED` 致包体虚胖 53 MB；`x86_64` 模拟器直装 820 MB ARM64 游戏包 OOM/ABI 不匹配；仅靠 `connectionPool.evictAll()` 救 HTTP/2 黑洞 `[X]`；历史 UI/构建/涂装/照相/TAA/NPatch 死路。不要再试。

## 5. 已知坑
- **`EnvInfo.kt` 将 `ro.vivo.os.version` 硬编码拼接为 `"OriginOS "` 前缀** `[V]`（本会话已读 `app/src/main/kotlin/tools/alamobile/mod/util/EnvInfo.kt:186-195` 确认）——旧款 vivo Android 10 Funtouch OS 会被误记为 `OriginOS 13.0`。
- **`LiveryModerationScreen.kt`（L522、L1817）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 异常时可能误删** `[?]`（继承）。
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` Draft 状态** `[?]`（继承；`107300-1.0.7` 与 `107301-1.0.7_Fix_1` 均已正常发布非 Draft `[V]`）。

## 6. 下一步（有序）
1. 跟进玩家群对 `Ala Mobile Tool 1.0.7 Fix 1` 损坏涂装免流量自动修复与头盔互换的实测反馈，并在实机目视确认上传/编辑与审核预览的主动空力 T 架双行标题效果。
2. 与用户确认姊妹仓 `../ala-mobile-paddock` 未提交的 `service/cdn_warmup.go` + `service/cdn_warmup_test.go` 后续验证、提交与 VPS 部署计划。
3. 按用户排期处理遗留问题与点验项（修复 `EnvInfo.kt` vivo 前缀、`OPD2413` 平板装机、处理 §5 其余已知坑）。

## 7. 留给用户的开放问题
- 姊妹仓 `../ala-mobile-paddock` 工作区里的 `service/cdn_warmup.go` 与 `service/cdn_warmup_test.go` 是否准备在下一会话验证、提交并部署到 VPS？
- 是否需要修复 `EnvInfo.kt` 把旧 vivo Funtouch OS 拼成 `OriginOS` 的显示前缀，以及给 `OPD2413` 平板同步安装 `1.0.7 Fix 1`？
