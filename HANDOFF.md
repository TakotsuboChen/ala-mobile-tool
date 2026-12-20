# HANDOFF — 读全文再开始干活

生成时间: 2026-12-20T16:50:46+08:00 · Git HEAD: `d09047f`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `d09047f` (2026-12-20T16:50:46+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `d09047f`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `f8bdbe0`（已推送，clean；线上 VPS 运行 `paddock-api:2.0.0-liveries31`）`[V]`
- 内置框架 `references/NPatch`: 本地 vendored 仓 `builtin-alamobile` @ `691a3b8b`（含定制未提交改动，`.gitignore` 已忽略，**远端为上游公开仓，严禁 push**）`[V]`
- 待重探的 `[?]`: 本轮新装 `MEIZU_20` 目视验收项、群内欢迎语与 `"新人提醒已消除。"` 实发验证、反馈用户（Xiaomi `M2105K81AC` / Android 17）升 `Fix 3` 复核、线上 `core-canary-get` 指标、华东电信 `61.170.82.52` 锚点、平板 `OPD2413` 状态
- 先读: `CLAUDE.md`（按索引）、`docs/design/LIVERY_DESIGN.md`、`docs/design/BUILTIN_NPATCH_DESIGN.md`

## 1. 当前目标
完成 9 项用户体验与服务端修复：入群欢迎语及 `"我知道了"` 回复、我的下载防跳位动画与顶部蓝色「全部更新」、审核历史快照/旧预览图永久保留与车手差值、存量历史单 `01a28f70`/`01a28f71` 回填、「涂装编辑」页车手头盔标题与下载同步 `driver_name`、审核/问题历史字段顺序与文案、账号设置空格修正，并完成双仓构建推送、VPS 上线 `liveries31`、`安装包/` 顶层自动更新与 `MEIZU_20` 装机。余下为实机目视验收、远端用户反馈与特性分支规划。

## 2. 已验证状态 — 工作实际停在哪
- **`ala-mobile-tool` 工作切片已提交并推送 `origin/main`** `[V]`: `5a123b5`（`LiveryDownloadsScreen.kt` 冻结 `displayOrder` + 卡片动画 + 顶部「全部更新」；`LiveryEditScreen.kt` + `LiveryModels/Client/Store.kt` 车手头盔标题与 `driver_id`/`driver_name` 同步及 `syncPackDriverMeta`；`LiveryModerationScreen.kt` 三处历史字段统一；`AccountSettingsScreen.kt` 去除 `daysText` 多余空格；`LiveryUploadScreen.kt` 已完全回滚无改动）。
- **`ala-mobile-tool` 固化切片已提交并推送 `origin/main`** `[V]`: `d09047f`（`docs/design/LIVERY_DESIGN.md`、`docs/README.md`）。
- **`ala-mobile-paddock` 工作切片已提交并推送 `origin/main`** `[V]`: `f8bdbe0`（`service/bot_welcome.go` / `qq_bot.go` / `bot_welcome_audit_test.go`、`model/livery.go`、`controller/mobile_liveries.go`、`controller/mod_slots_test.go`）。
- **共享记忆已更新** `[V]`: 更新 `installers-dir-layout.md`（及 `MEMORY.md` 钩子：构建完直接拷，禁问）；新增 `livery-edit-vs-upload-screen.md`（`MEMORY.md` 现 `151 行 / 20,727 B`）。
- **最新模块 APK 与 `安装包/` 顶层同步** `[V]`: `app/build/outputs/apk/release/app-release.apk`（`1.0.6 Beta 2 / 106220`，`4,820,802 B`，sha256 `376bebee112269f7aa131fb7f8681da4695b0da6d38f847a8506d8a38ba1e13a`，zip 内 `xposed`/`npatch` 条目为 `0`）已自动覆盖 `安装包/Ala Mobile Tool 1.0.6 Beta 2.apk`（sha256 一致）。
- **`MEIZU_20`（`192.168.50.142:5555`）已覆盖安装新模块** `[V]`: `install -r --no-streaming` → `Success`（`0.187s`）。
- **VPS 上线 `paddock-api:2.0.0-liveries31`** `[V]`:
  - 部署前 Postgres 已备份至 `~/paddock/backups/paddock-pre-liveries30-20261220162808.dump`（`2.7M`）；
  - `docker-compose.vps.yml` 与仓库 `diff` 无输出（仅改 `~/paddock/.env` `PADDOCK_IMAGE`）；
  - `/v1/health` → `{"status":"ok","version":"2.0.0"}`，容器日志真实客户端 `/v1/me` 与排行榜请求均为 `200`；
  - 已精确回填 `01a28f70`（`2026 常规涂装` 4 个互换头盔：`replaced` + CDN 已验 HTTP 200 且 SHA-256 互换的 `_1.jpg`/`_3.jpg` + `old_driver_name`）与 `01a28f71`（`2026 美国特涂` 2 个新增 `helmet_2`：`added` + `approved_preview_key`）。
- **继承状态** `[?]`: 瘦身共存版 `安装包/Ala Mobile Pro 8.1.0 Fix 3.apk`（`667M`，未改动）；本地未推送分支 `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）；平板 `OPD2413` 未动。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `ala-mobile-paddock` 均 clean（`references/NPatch` 按预期保留本地未提交定制改动）。

### 测试/build 输出（本次实跑，含退出码）
```
# cd ../ala-mobile-paddock && go test ./service/... ./controller/... -run 'TestFormatWelcomeMessage|TestFormatLiveryAuditDigest|TestBuildModMergedSlotsApprovedHistory' -v && go vet ./...
Command exited with code 0
service: 2/2 PASS (cached); controller: 5/5 PASS (0.007s); go vet: clean

# ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease && ./gradlew --stop
Command exited with code 0 (3m 26s)
lintReportDebug: 0 new errors, 69 warnings, 5 hints (baseline filtered 2 errors, 14 warnings)
1 Daemon stopped

# docker build --network=host -t paddock-api:2.0.0-liveries31 -f Dockerfile .
Command exited with code 0 (9.9s -> 18M tar.gz -> deployed)
```

## 3. 决策与理由
- **审核通过合并仅删旧 `.aliv` `blob_key`，永久保留 `256×256` 旧 `preview_key`** `[V]`——缩略图体积小，保留后审核历史「替换」与「移除」永久支持长按新旧对比；用独立 `removedPrevKeys` 集合维持封面回退判断。详见 `docs/design/LIVERY_DESIGN.md`。
- **「我的下载」冻结 `displayOrder` 防重排跳动** `[V]`——仅首次加载与下拉刷新重排，更新时原地播放卡片与顶部「全部更新」按钮动画。
- **构建完自动更新 `安装包/` 顶层禁问** `[V]`——详见 memory `installers-dir-layout`。
- **零清单直载 `8.1.0 Fix 3` 暂移 `f1_pu_banks.aeng` 瘦身、`EdgeOne` 6 锚点双轨保活** `[?]`（继承）。

## 4. 失败的尝试 — 不要再试
- 误将「涂装编辑」当成 `LiveryUploadScreen.kt` 改动 → 用户斥责「谁让你改上传/编辑这个了」`[V]`——已回滚并改回 `LiveryEditScreen.kt`（见 memory `livery-edit-vs-upload-screen`）。不要再试。
- 在 `isApprovedHistory == true` 时把 `liveItems` 预览图填作 `old_preview_url`，或直接清空全部历史 `old_preview_url` → 前者让 `01a28f71` 新增头盔误标「替换」且对比到自己，后者抹掉 `01a28f70` 四张仍存活的互换旧图对比 `[V]`——必须按快照与旧 `preview_key` 保留机制处理。不要再试。
- 构建完成后询问用户「是否同步到 `安装包/` 顶层」→ 违背已落盘的 `installers-dir-layout` 自动约定 `[V]`——构建完直接拷贝。不要再试。
- `ssh` 内层未转义 `jsonb_path_query` 的 `$[*]` → `bash: *: syntax error` `[V]`。不要再试。
- 保留 `META-INF/xposed/*` 仅靠运行时屏蔽弹窗 / 仅判断 `context.packageName` 拦截外置框架 `[?]`（继承）。不要再试。
- 用 `HEAD` 探测跳过 `HIT` 或刷 L2 / 旧 `cdn-keepwarm` 短超时 / `43.174.*` 纳为核心锚点 `[?]`（继承）。不要再试。
- `docker save | gzip | ssh ... 'bash -s' <<'EOF'` / VPS 直接跑 `docker ps` `[?]`（继承）。不要再试。
- `NPatchSplashActivity` 不同步 `.npatch_patch_stamp` / 未覆写 `instantiateApplication()` / CLI `-o <apk>` 当目录 `[?]`（继承）。不要再试。
- `LiveryModerationScreen` 在 `derivedStateOf` 里放 `!loadingMore` / `LiveryPreviewSlotGridCell` 将 `subtitle` 放标题与图片间 / `QQ Bot` 读 `member_count` / 管理端 `PasswordInput` 未设 `autoComplete='new-password'` / Python `ZipFile.open("origin.apk")` / 未问设备默认装平板 `[?]`（继承）。不要再试。

## 5. 已知坑
- **新模块 APK 与 `8.1.0 Fix 3` 强配套** `[?]`（继承：旧 `Fix 2` 写死只读 `META-INF/xposed/*`）。
- **`01a28f71` 被删除的 `1:15:helmet_1` / `1:19:helmet_1` 旧图已被旧版代码清除** `[V]`：仅显示红色「移除」占位，无旧图长按对比；自 `liveries31` 起新删除/替换都会保留旧 `preview_key`。
- **`LiveryEditScreen` 老缓存补全 `driverName` 依赖单次联网 `fetchPackDetail`** `[V]`：补齐后写入 `downloads.json` 与 `equipped.json`，后续零请求。
- **Shell `rm -rf .../cache/*` 会漏删隐藏文件 `.npatch_patch_stamp`** `[?]`（继承）。
- **反馈用户 Xiaomi `M2105K81AC` / Android 17 尚未升 `Fix 3` 复核** `[?]`（继承）。
- **6 锚点偏华北/山东，`61.170.82.52` 未进前 6；R2 `GetObject` 去重尚未实测** `[?]`（继承）。
- **合入 `feat/engine-sound` 与 `feat/camera-adjust` 时需切回共享 `hud_hide_get_cam_view_state()` 去重 hook** `[?]`（继承）。
- **WSL2 并发 Gradle daemon 易 OOM；`Takotsubo.jks` 口令严禁落盘；服务端认领 SQL `NULLS FIRST`** `[?]`（继承）。
- **`CLAUDE.md` L21/L23 仍写旧的 `SUPPORTED_COEX_FIX = 2`（代码已为 `3`）** `[V]`：本轮未碰 `CLAUDE.md` 大段，下次修文档时顺手对齐。
- **归档参考**: `.handoffs/20261220165046-handoff.md`、`.handoffs/20261220025611-handoff.md`。

## 6. 下一步（有序）
1. 在 `MEIZU_20` 目视验收本轮改动：「我的下载」单卡更新与顶部蓝色「全部更新」防跳动画、「涂装编辑」页车手头盔标题、审核历史 `01a28f70` 四头盔长按对比与 `旧车手 → 新车手`、`01a28f71` 两新增两移除、审核/问题历史字段顺序、账号设置空格。
2. 群内实测新人入群欢迎语及发送 `"我知道了"` 后直接引用回复 `"新人提醒已消除。"`。
3. 跟进外部 LSPosed 共存设备（如 `M2105K81AC`）换用 `1.0.6 Beta 2` + `8.1.0 Fix 3` 后的反馈。
4. 观察线上 `paddock-app-1` `core-canary-get`/`core-full-get` 指标与 R2 `GetObject` 计数，并视用户指令决定是否同步装机平板 `OPD2413` 或推进 `feat/engine-sound` / `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 本轮已上线功能在 `MEIZU_20` 验收后，是否需要同步安装至平板 `OPD2413`？
- `CLAUDE.md` L21/L23 的 `SUPPORTED_COEX_FIX = 2` 与 `VersionGate.kt` 的 `Fix 3` 注释是否下次顺手同步？
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否考虑切向多吉云「国内云存储 + 融合 CDN」？
