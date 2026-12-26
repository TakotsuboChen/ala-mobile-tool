# HANDOFF — 读全文再开始干活

生成时间: 2026-12-26T17:48:06+08:00 · Git HEAD: `a7c6967`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `a7c6967`（最近发版 Tag `v1.0.7-Fix-2` @ `b9de3e6`，2026-12-26T17:48:06+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `a7c6967`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0be6977` `[V]`，**工作区含未提交改动**：`M service/cdn_warmup.go` 与 `?? service/cdn_warmup_test.go` `[V]`（跨会话在途改动，本会话未触碰）
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[V]`（本会话初始化重探确认）
- 待重探的 `[?]`: 玩家群对 `1.0.7 Fix 2` 涂装编辑车手修复与 `1.0.7 Fix 1` 涂装自愈的实测反馈；`MEIZU 20` 目视复核修正后的主动空力 T 架双行标题（一号黑色/二号黄色 T 架）；`unity_log_hook` 真实 C# 异常落盘格式；`../ala-mobile-paddock` 未提交 CDN 预热重构的验证/提交/部署排期；上游 `7723mod/NPatch#179` 进度；`ResilientHttp` 弱网自愈命中率；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`app/src/main/kotlin/tools/alamobile/mod/livery/LiveryUploadSlotLogic.kt`、`docs/design/LIVERY_DESIGN.md`

## 1. 当前目标
定位并修复玩家反馈的「编辑涂装」头盔车手状态错位/锁死无法重选 Bug（荣耀 `ALI-AN00` 44 槽现实套装），顺带修正主动空力头盔 T 架颜色标反，完成单元测试、Lint、Release 构建、实机装机 `MEIZU 20`、更新 `README.md`/`RELEASE_NOTES.md`/QQ 群正式版公告，并正式发布 `1.0.7 Fix 2`（`versionCode 107302` / Tag `v1.0.7-Fix-2`）至源仓与镜像仓。全部目标已完成并验收通过。

## 2. 已验证状态 — 工作实际停在哪
- **本会话全部工作、发版与固化提交已推送至 `origin/main`（提交 HANDOFF 前工作区仅剩归档与 HANDOFF 自身）** `[V]`：
  - `c6d4a5d` `fix(livery): 修复编辑涂装头盔车手状态错位与断网丢同步，修正主动空力 T 架标反`（`LiveryUploadSlotLogic.kt`、`LiveryUploadScreen.kt`、`LiveryModels.kt`、`LiveryUploadSlotLogicTest.kt`、`LiverySwapReuseAndMetaTest.kt`、`docs/design/LIVERY_DESIGN.md`）
  - `b9de3e6` `chore(release): v1.0.7 Fix 2` + Tag `v1.0.7-Fix-2`（`app/build.gradle.kts` 升至 `107302` / `1.0.7 Fix 2`，同步 `README.md` 与 `RELEASE_NOTES.md`；本地不进 Git 的 `docs/RELEASE_ANNOUNCEMENT.md` 已同步为 10 行正式版公告）
  - `a7c6967` `docs: 固化涂装上传三层槽位遮盖与断网补传规范（1.0.7 Fix 2）`（`CLAUDE.md`、`docs/design/LIVERY_DESIGN.md`）
- **本地 Release APK、顶层安装包与 `MEIZU 20` 装机验收通过** `[V]`：
  - `app/build/outputs/apk/release/app-release.apk`（`5.1M` / `5,245,133` B）DEX 实证 7 条特征串全部命中，已同步至 `安装包/Ala Mobile Tool 1.0.7 Fix 2.apk` 并清理顶层旧 `Fix 1`。
  - `MEIZU 20`（`192.168.50.142:5555`）装机成功，`dumpsys` 实证 `versionCode=107302` / `versionName=1.0.7 Fix 2`。
- **双仓正式发版与镜像同步验收通过** `[V]`：
  - CI Run `51929252151` 全绿（`build` 6m41s + `sync-lsposed / sync` 17s）；源仓 `v1.0.7-Fix-2` 与镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` `107302-1.0.7_Fix_2` 均为 `isPrerelease: false`，资产 `Ala.Mobile.Tool.v1.0.7.Fix.2.apk`（`5,245,133` B）、手工 Release Notes 与镜像仓 `README.md` 均已正确同步。
- **复盘固化结果** `[V]`：新增项目记忆 `livery-upload-slot-layering-and-tcam`（见 `~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/livery-upload-slot-layering-and-tcam.md`），同步更新 `docs/design/LIVERY_DESIGN.md` 与 `CLAUDE.md` 指针。

### 测试/build 输出（本会话真实输出，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --console=plain && ./gradlew --stop (exit 0)
Lint found 57 warnings, 5 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 4m 44s (87 actionable tasks: 41 executed, 46 up-to-date; 1 Daemon stopped)
UnitTests: total=45 failures=0 errors=0
# DEX check (7/7 True): 黑色 T 架 / 黄色 T 架 / 保存槽位属性失败： / 同步槽位属性失败： / syncStagedSlotFlags deferred for retry / 选择对应的车手 / 处未选）

# adb -s 192.168.50.142:5555 install -r --no-streaming (exit 0, 0.271s)
Success; dumpsys: versionCode=107302 / versionName=1.0.7 Fix 2 / lastUpdateTime=2026-12-26 17:37:10

# gh run watch 51929252151 --exit-status (exit 0, 7m06s)
# gh release view v1.0.7-Fix-2 & 107302-1.0.7_Fix_2 (exit 0): isPrerelease=false, size=5245133, body & mirror README verified
```

## 3. 决策与理由
- **上传/编辑页三层槽位采用严格分层遮盖（单一事实源 `LiveryUploadSlotLogic`）** `[V]`——`picked > staged > inherited` 是覆盖关系而非属性合并，统一 UI 下拉框与校验解析可彻底消除假显示已选与锁死点选；详见 memory `livery-upload-slot-layering-and-tcam`。
- **多处缺失校验采用“按固定顺序自动切到首个缺失车队 + Toast 标明车队名与`（另有 N 处未选）`”** `[V]`——用户拍板，兼顾 11 队 44 槽下的即时定位与不堆砌超长提示。
- **主动空力 T 架颜色修正为一号「黑色 T 架」、二号「黄色 T 架」** `[V]`——用户确认 `1.0.7 Fix 1` 标反，统一收敛在 `LiveryConstants.activeAeroHelmetTCamLabel`。
- **前序已拍板决策（继承，详证见 `.handoffs/20261226174806-handoff.md` 与 `.handoffs/20261226170709-handoff.md`）** `[?]`：`unity_log_hook` 挂 `Application.HasLogCallback`/`CallLogCallback`、不自动删游戏私有 Addressables 目录、全量 QQ 群文件 + Fix 后缀强提醒、免配额 blobs 自愈、两阶段 `.stage` 复用、`Fix 7` Lv0 + `--injectdex`、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`DirectTAA v1`、`PADDOCK_VERSION_CODE = 200151`。

## 4. 失败的尝试 — 不要再试
- **编辑页头盔车手下拉框用 `picked?.driverId?.takeIf { it.isNotBlank() } ?: staged?.driverId?... ?: inherited?.driverId` 穿透读取** → 替换头盔图或断网 `staged.driverId` 为空时 UI 伪装已选，且点击同一车手被 `if (drv.id == curDriverId) return` 锁死，点击校验持续报错 `[X]`——`picked`/`staged` 覆盖 `inherited` 后绝不可穿透，已收敛至 `LiveryUploadSlotLogic.resolveEffectiveSlotDriverId`。不要再试。
- **`LiveryClient.updateDraftSlotFlags` 发完不检查返回值、且后台预传 `uploadDraftSlotPng` 完成后不核对上传途中字段变更** → 切网导致 `PATCH .../files/1:10:helmet_2` 静默丢失，重启恢复草稿后服务端 `driverId` 退回空串 `[X]`——必须走 `markStagedFlagsDirty`/`syncStagedSlotFlags`/`flushDirtyStagedSlotFlags` 并在预传后核对 `hasSlotFlagsChangedDuringUpload`。不要再试。
- **仅 hook `DebugLogHandler.Internal_Log` / `Internal_LogException` 捕获 Unity C# 异常** → 覆盖不全 `[?]`（继承，详证见 `docs/notes/UNITY_LOG_HOOK.md` §4）。不要再试。
- **增量更新循环就地 `copyLocal` 复用 `.aliv` 且只比对 `fileLength` / `syncPackMeta` 不验 `blobSha256` 覆写元数据** → 互换头盔双车手同盔或名盔反转 `[?]`（继承，见 memory `livery-swap-reuse-and-zero-quota-repair`）。不要再试。
- **R8 在 `transforms/.../runtime-runtime.jar:SlotTable.class` 报越界时仅清 `intermediates/dex/release`** → 仍复现 `[?]`（继承，见全局记忆 `gradle-r8-corrupted-transform-jar`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261226174806-handoff.md` 与 `.handoffs/20261226025500-handoff.md`）** `[?]`：单传 `-l 0` 不传 `--injectdex`；强制 `.so` `STORED` 虚胖 53 MB；`x86_64` 模拟器直装 ARM64 游戏包；仅靠 `connectionPool.evictAll()` 救 HTTP/2 黑洞；历史 UI/构建/涂装/照相/TAA/NPatch 死路。不要再试。

## 5. 已知坑
- **`LiveryModerationScreen.kt`（L523、L1818）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[V]`（本会话初始化重探确认）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271–290 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[V]`（本会话初始化重探确认）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 异常时可能误删** `[?]`（继承）。
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` Draft 状态** `[?]`（继承）。

## 6. 下一步（有序）
1. 等待用户反馈 `1.0.7 Fix 2` 实机与玩家群使用情况，决定下一阶段任务。
2. 与用户确认姊妹仓 `../ala-mobile-paddock` 工作区未提交的 `service/cdn_warmup.go` + `service/cdn_warmup_test.go` 验证、提交与 VPS 部署排期。
3. 按用户排期处理 §5 已确认的遗留已知坑（`feedback-author` 后端校验、顶栏 `innerPadding`）或 `OPD2413` 平板装机。

## 7. 留给用户的开放问题
- 姊妹仓 `../ala-mobile-paddock` 未提交的 `service/cdn_warmup.go` 与 `service/cdn_warmup_test.go` 是否安排在下一会话验证、提交并部署到 VPS？
- §5 已重探确认的两项遗留问题（后端 `feedback-author` 校验收紧、顶栏 `innerPadding` 清理）及 `OPD2413` 平板装机是否需要优先处理？
