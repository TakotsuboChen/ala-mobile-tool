# HANDOFF — 读全文再开始干活

生成时间: 2026-12-20T01:17:41+08:00 · Git HEAD（参考最近提交）: `b326649`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `b326649` (2026-12-20T01:17:41+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `b326649`（HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA）；同时跑 `git status --porcelain`、`git branch -vv` 与 `git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `dabfabd`（与 `origin/main` 同步）`[V]`
- 内置框架 `references/NPatch`: 本地 vendored 仓 `builtin-alamobile` @ `691a3b8b`（含本地定制未提交改动，`.gitignore` 已忽略，**远端为上游公开仓，严禁 push**）`[V]`
- 待重探的 `[?]`: 见 §2 / §5 / §6（`MEIZU_20` 清缓存重建复测耗时、四宫格审核预览实机目视、`feat/engine-sound` 与 `feat/camera-adjust` 两本地分支）
- 先读: `CLAUDE.md`（按索引）、`docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §16、`docs/design/LIVERY_DESIGN.md`

## 1. 当前目标
完成 `1.0.6 Beta 2 (106220)` + `Ala Mobile Pro 8.1.0 Fix 2 (200153)` + `paddock-api:2.0.0-liveries28` 的收尾交付与验证。本轮开发、构建、部署、安装 `MEIZU_20` 及内测公告更新均已完成，仅余实机目视/计时复核与是否同步平板的待确认项。

## 2. 已验证状态 — 工作实际停在哪
- **`ala-mobile-tool` 实际工作提交并已推送 `origin/main`** `[V]`: `b83df76`（涂装市场推荐筛选/历年车队车手/审核历史对比与四宫格对齐/红点外溢底栏配置）+ `63c17a6`（开屏音频迁入游戏包/切换 2 群 `595019043`/注册仅复制/`1.0.6 Beta 2 / 106220`）+ `b326649`（`docs/` 固化）。
- **`../ala-mobile-paddock` 实际工作提交并已推送 `origin/main`** `[V]`: `2f314fb`（推荐排序/1950–2026 历史名录/120MB 流量下调与清零/审核新旧对比）+ `dabfabd`（新人提醒/待审半小时播报/`group_member_num`/密钥框防 autofill）。
- **模块 Release 产物** `[V]`: `app/build/outputs/apk/release/app-release.apk`（`4.6M`，`1.0.6 Beta 2` / `106220`），dex 实证 `'涂装车队变更：'`/`'车手：'` 为 `0`、`' → '` 为 `10`；已覆盖安装至 `MEIZU_20`（`192.168.50.142:5555`，`4,805,263 bytes in 0.257s` `Success`）。
- **共存版游戏包产物** `[V]`: `安装包/Ala Mobile Pro 8.1.0 Fix 2.apk`（`826M`，`Takotsubo.jks` 指纹 `b3720382...3a57`，`useManager=false`，`builtinExternalModule=true`，`VERSION_CODE=875`，`sigBypassLevel=3`）；`classes.dex` 含 `.npatch_patch_stamp`/`NPatch-StampSync`/`NPatchSplashActivity`/`instantiateApplication`；`assets/` 中仅 4 个 `.dat`、`config.json`、`loader.bin` 为 Deflate（`origin.apk`、三项音频及全部 `.bundle` 均为 Stored）；已覆盖安装至 `MEIZU_20`（`865,378,073 bytes in 34.448s` `Success`）。
- **线上服务端** `[?]`: 继承自前窗部署状态，`paddock-app-1` 运行 `paddock-api:2.0.0-liveries28`（VPS `8.134.50.222:4142`，迁移 `0029`–`0032` 已应用，`1 群=495`/`2 群=124`，`bot_app_secret` 已从备份恢复并加 `autoComplete='new-password'`，需用时复核 `/v1/health`）。
- **内测公告** `[V]`: `docs/BETA_ANNOUNCEMENT.md`（gitignored）已更新为 `2026/12/20` 10 行纯文本版。
- **本地分支** `[?]`: `feat/engine-sound` 与 `feat/camera-adjust` 独立保存在本地未 push（继承自旧 `.handoffs/20261220011741-handoff.md`，合并注意事项见 §5）。
- **设备状态** `[V]`/`[?]`: `MEIZU_20`（`192.168.50.142:5555`）已装最新 `1.0.6 Beta 2` 与 `8.1.0 Fix 2` `[V]`；平板 `OPD2413`（`e98a35cb`）**未碰**（仍停留在旧版 `[?]`，未经明确指定严禁操作）。
- **工作区**: 提交本文件后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均应 clean（`references/NPatch` 保留本地定制改动不提交上游）。

### 测试/build 输出（本次交接前实跑，含退出码）
```
# ala-mobile-tool: ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease
Command exited with code 0 (3m17s, 86 actionable tasks: 24 executed, 62 up-to-date)
Lint found 67 warnings, 5 hints (0 new errors; baseline filtered 2 errors and 14 warnings)

# references/NPatch: ./gradlew -p references/NPatch :jar:buildRelease --no-daemon
Command exited with code 0 (1m42s, 173 actionable tasks: 167 executed, 6 from cache)
metaloader.bin len: 36344 (.npatch_patch_stamp / NPatch-StampSync / NPatchSplashActivity / instantiateApplication = True)

# ala-mobile-paddock: go test -count=1 ./...
Command exited with code 0 (13s)
ok common(0.222s) / controller(0.348s) / model(0.006s) / service(9.857s)
```

## 3. 决策与理由
- **开屏音频移入游戏包** `[V]`——`f1_music.mp3`/`f1_v10_sound.mp3` 放游戏 `assets/`（`Stored 0%`），显著减小模块体积。
- **单轨 `NPatchSplashActivity` 同步 `.npatch_patch_stamp`** `[V]`——修复清缓存/升级后主进程 `CacheCleaner.handlePatchUpgrade()` 误删刚解压 `origin.apk` 造成的二次解压黑屏，见 `docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §16。
- **审核 `updated_flags` 与 `updated_meta` 分离，变更文案放图片正下方并去前缀** `[V]`——避免元数据编辑污染图片，解决四宫格左右顶底不齐平问题。
- **测试版不改 README 徽章** `[V]`——遵循 memory `test-builds-not-public`。

## 4. 失败的尝试 — 不要再试
- `NPatchSplashActivity` 只解压 `origin.apk` + `.verified` 而不同步 `cache/.npatch_patch_stamp` → 进度条跑完后主进程 `CacheCleaner.wipeAll()` 删掉刚解压的 824 MiB 文件，黑屏重解压 14–15s `[V]`——已修复（同步写 `.npatch_patch_stamp`）。不要再试。
- `:npatch_splash` 进程跳过 bootstrap 但未覆写 `LSPAppComponentFactoryStub.instantiateApplication()` → `ClassNotFoundException: com.pairip.application.Application` 开屏直接闪退 `[V]`——已修复。不要再试。
- `NPatch` CLI `-o <apk文件路径>` → 把路径当成目录创建 `[V]`——必须传临时目录再 `mv`。不要再试。
- `LiveryModerationScreen` 在 `derivedStateOf` 里放 `!loadingMore` → `LaunchedEffect` 启动即被自取消，底部圆圈卡死且抖动 `[V]`——已移出并改用 `scope.launch` + `try/finally`（见 memory `coroutine-flag-needs-try-finally`）。不要再试。
- `LiveryPreviewSlotGridCell` 把 `subtitle` 放在标题与图片之间 → 同行四宫格图片不对齐 `[V]`——已移到图片正下方。不要再试。
- `QQ Bot` 读取群信息 `member_count` 字段 → 人数恒显示 `0` `[V]`——正确字段名是 `group_member_num`（见 memory `qq-bot-member-count-and-autofill`）。不要再试。
- 管理端 `PasswordInput` 不设 `autoComplete='new-password'` → 浏览器自动填充静默覆写 `bot_app_secret` 触发全站 `401 invalid Ed25519` `[V]`——已修复（见 memory `qq-bot-member-count-and-autofill`）。不要再试。
- `zipfile.ZipFile.open("assets/npatch/origin.apk")`（Python）→ 报 `Overlapped entries` `[V]`——因 `origin.apk` 为 Stored 嵌套 ZIP 且含 `PK\x03\x04`，验包改用 `unzip -t`（实证 OK）。不要再试。
- 未询问目标设备默认装平板 `OPD2413` → 被用户严厉纠正 `[V]`——多设备并存时必须先问装哪台（见 memory `no-autonomous-device-control`）。不要再试。

## 5. 已知坑
- **`MEMORY.md` 索引逼近上限** `[V]`：`dual-cli-sync` 提示项目 `MEMORY.md` 已达 `150 行 / 25612 B`（超过 25 KB 截断线，超限尾部条目下次可能不加载），下轮需优先精简/合并旧钩子。
- **两分支合并回 `main` 时需去重 hook** `[?]`: 若同时合入 `feat/engine-sound` 与 `feat/camera-adjust`，因 `ShadowHook` 为 `UNIQUE` 模式，须将 `engine_sound_hook.c` 的视角读取切回共享 `hud_hide_get_cam_view_state()` 并去掉重复 `IRDSCarCamera` hook（继承自 `.handoffs/20261220011741-handoff.md`）。
- **WSL2 并发 Gradle daemon 易 OOM** `[V]`: 切换 `ala-mobile-tool` 与 `references/NPatch` 构建前务必先 `./gradlew --stop`。
- **`Takotsubo.jks` 签名口令严禁落盘** `[V]`: 每次重签共存版 APK 向用户当轮索取。
- **服务端认领 SQL 排序 `NULLS FIRST`** `[?]`: `mobile_liveries.go`/`livery_feedbacks.go` 仍有客户端 `sortMod*ForDisplay` 兜底（见 `docs/design/LIVERY_DESIGN.md` §5）。
- **归档参考**: 旧交接在 `.handoffs/20261220011741-handoff.md` 与 `.handoffs/20261216234454-handoff.md`。

## 6. 下一步（有序）
1. 等用户回报 **`MEIZU_20` 实机验证结果**：① `8.1.0 Fix 2` 清除缓存重建后进度条结束是否直接进游戏加载（无二次黑屏）；② `1.0.6 Beta 2` 审核预览四宫格对齐、去前缀文案与 `updated_meta`/`updated_flags` 对比效果。
2. 如用户要求同步安装平板 `OPD2413`（`e98a35cb`），确认后再装 `1.0.6 Beta 2` 与新版 `8.1.0 Fix 2`（不要擅自动手）。
3. 抽空精简项目 `MEMORY.md` 索引至 `< 25 KB`（合并历史过期钩子，避免 Antigravity/Claude 截断）。
4. 按用户节奏决定何时验收/合入 `feat/engine-sound` 与 `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 新版 `8.1.0 Fix 2` 在 `MEIZU_20` 清缓存重建后，进度条结束后的黑屏是否已完全消除？是否需要拉取一次启动时间戳日志核对？
- 是否需要将新版 `1.0.6 Beta 2` 与 `8.1.0 Fix 2` 也同步安装到平板 `OPD2413`？
- `docs/BETA_ANNOUNCEMENT.md` 文案是否可以直接发群，或需要微调？
