# HANDOFF — 读全文再开始干活

生成时间: 2026-12-26T12:32:30+08:00 · Git HEAD: `fe93bf2`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `fe93bf2`（tag `v1.0.7`，2026-12-26T12:32:30+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `fe93bf2`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0be6977` `[V]`，**工作区含未提交改动**：`M service/cdn_warmup.go`（`+850/-74`，后台 CDN 预热限速/冷热分层/静默窗口/死 VIP 冷却重构）与 `?? service/cdn_warmup_test.go`（294 行）`[V]`（本会话未触碰，为跨会话在途改动）
- 本地忽略子仓 `references/NPatch`（分支 `builtin-alamobile`，基于 `691a3b8b`）: 含定制与 `bypass_sig.cpp` + `NPatch.java` 工作区改动 `[?]`（继承）
- 待重探的 `[?]`: `MEIZU 20` 与玩家群对 `Ala Mobile Tool 1.0.7` + `Ala Mobile Pro 8.1.0 Fix 7` 正式版的实测反馈；`../ala-mobile-paddock` 未提交 CDN 预热重构的测试/提交/部署排期；上游 `7723mod/NPatch#179` 进度；`ResilientHttp` 弱网/久置自愈命中率；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`README.md`、`RELEASE_NOTES.md`、`docs/RELEASE_ANNOUNCEMENT.md`（`.gitignore` 本地文件）、`app/src/main/kotlin/tools/alamobile/mod/util/EnvInfo.kt`

## 1. 当前目标
完成 `Ala Mobile Tool 1.0.7` 正式版（`versionCode = 107300`，Tag `v1.0.7`）全链路发布：更新 `README.md`、生成 `RELEASE_NOTES.md` 与 QQ 群正式版公告 `docs/RELEASE_ANNOUNCEMENT.md`、纳入 `LiveryClient.kt` 下载调优、升版验证并推送触发 CI 发布（含源仓与 LSPosed 镜像仓验收）、同步 `安装包/` 顶层并装机至 `MEIZU 20`。

## 2. 已验证状态 — 工作实际停在哪
- **仓库工作区（提交 HANDOFF 前）干净**，本会话两笔工作提交与 Tag 已推送至 `origin/main` `[V]`：
  - `6a36f77` `fix(livery): 降低涂装下载并发至 3 并从响应头起算吞吐避免误回落`（`LiveryClient.kt`）
  - `fe93bf2` `chore(release): v1.0.7`（`app/build.gradle.kts` `107300 / 1.0.7`、`RELEASE_NOTES.md`、`README.md`），Annotated Tag `v1.0.7` 已推送。
- **GitHub Actions CI、源 Release 与镜像仓验收全部通过** `[V]`：
  - CI Run `51895044862`：`build`（8m17s）+ `sync-lsposed / sync`（17s）均 `success`。
  - 源 Release `v1.0.7`（`https://github.com/TakotsuboChen/ala-mobile-tool/releases/tag/v1.0.7`）：`isPrerelease=false`、`isDraft=false`、资产 `Ala.Mobile.Tool.v1.0.7.apk`（`5,228,741 B`）、正文为手工 `RELEASE_NOTES.md`。
  - 镜像 Release `107300-1.0.7`（`https://github.com/Xposed-Modules-Repo/tools.alamobile.mod/releases/tag/107300-1.0.7`）：`isPrerelease=false`、`isDraft=false`、资产与正文一致；镜像 `README.md` 已同步 `1.0.7` / `Fix 7` 并保留 `Source URL`。
- **群发素材与实机装机实证** `[V]`：
  - `docs/RELEASE_ANNOUNCEMENT.md`（本地 `.gitignore` 忽略，12 行纯文本零 Markdown，含游戏端 Fix 7 与模块 1.0.7 核心更新及 Release Notes 截图提示）已落盘。
  - 顶层拿取区已同步最新成对正式包（旧 `Beta 2` 已清理）：`安装包/Ala Mobile Tool 1.0.7.apk`（`5.0 MB`，SHA-256 `b1a118d745b039a2c8d94ce21efd96ca01d852c86ea16de25976a2fc034a19c9`，`aapt2` 实证 `versionCode='107300' versionName='1.0.7'`，与 GitHub Release 字节一致）+ `安装包/Ala Mobile Pro 8.1.0 Fix 7.apk`（`783 MB`）。
  - 已装机至 `MEIZU 20`（`192.168.50.142:5555`）：`adb -s 192.168.50.142:5555 install -r --no-streaming` → `Success`（`0.225s`），`dumpsys package` 实证 `versionCode=107300 / versionName=1.0.7`；未触碰 `emulator-5554`。
- **复盘固化与 `docs/` 说明** `[V]`：
  - 已更新全局 `~/.claude/skills/release/SKILL.md` 步骤 5C（补齐正式版同步 `docs/RELEASE_ANNOUNCEMENT.md` 与 `安装包/` 顶层拿取区，清理已废弃的 `module.prop` 与过时 `Beta 4` 字样；指针引用 `qq-group-announcement-style` 与 `test-builds-not-public`）。
  - 本会话为文档/发布/装机，无新逆向结论，按 `CLAUDE.md` L8 豁免 `docs/` 更新。

### 测试/build 输出（本会话真实输出，含退出码）
```
# ./gradlew :app:testDebugUnitTest :app:lint --console=plain && ./gradlew --stop (exit 0)
Lint found 57 warnings, 5 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 3m 21s (36 actionable tasks: 20 executed, 16 up-to-date; 1 Daemon stopped)

# gh run watch 51895044862 --exit-status (exit 0)
✓ build in 8m17s / ✓ sync-lsposed / sync in 17s / completed with 'success'

# adb -s 192.168.50.142:5555 install -r --no-streaming (exit 0)
Success (5228741 bytes in 0.225s); dumpsys: versionCode=107300 / versionName=1.0.7
```

## 3. 决策与理由
- **`README.md` 按 `1.0.7` 正式版全量对齐且只陈述现状** `[V]`——保留原高密度中文骨架（玩家+开发者双受众），遵循全局记忆 `readme-describe-current-state-only` 与项目记忆 `user-facing-ala-mobile-pro-naming`，对齐 `Fix 7` 免缓存直启、Android 10 权限、默认开启解锁与 EULA v3 24h 说明、超采/DirectTAA v1、涂装四态/漆面/元数据、1 圈赛程、新装默认与 `GameMirror`/`ResilientHttp`。
- **将工作区 `LiveryClient.kt` 下载调优独立 commit 并纳入 `v1.0.7`** `[V]`——经用户确认先独立提交 `6a36f77`，再打 `fe93bf2` 发版提交与 `v1.0.7` tag。
- **直接从已验收的 `v1.0.7` GitHub Release 拉取官方签名 APK 同步 `安装包/` 顶层** `[V]`——保证本地群发包与 GitHub Release 100% 字节一致，省去本地重复冷启编译。
- **前序已拍板决策（继承，详证见 `.handoffs/20261226123211-handoff.md` 与 `.handoffs/20261226025500-handoff.md`）** `[?]`：`DEFAULT_ENABLE_UNLOCK = true` 与 `EULA_VERSION = 3`、`安装包/` 忽略规则、`Fix 7` Lv0 + `--injectdex` 免缓存直启、`bypass_sig.cpp` `__NR_newfstatat`、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`DirectTAA v1`、`PADDOCK_VERSION_CODE = 200151`。

## 4. 失败的尝试 — 不要再试
- **R8 在 `transforms/.../runtime-runtime.jar:SlotTable.class` 报 `ArrayIndexOutOfBoundsException` 时仅清理 `app/build/intermediates/dex/release`** → 依然稳定复现同一越界崩溃 `[?]`（继承）——根因是 Gradle transform 缓存 JAR 本身 `bad CRC 8c323caf` 损坏，必须 `unzip -t` 验 CRC 并删除对应 `~/.gradle/caches/.../transforms/<hash>` 目录重生成（见全局记忆 `gradle-r8-corrupted-transform-jar`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261226025500-handoff.md` 与 `.handoffs/20261226021800-handoff.md`）** `[?]`：单传 `-l 0` 不传 `--injectdex` 致 `ClassNotFoundException`；`-l 0 --injectdex` 强制 `.so` `STORED` 致包体虚胖 53 MB；`x86_64` 模拟器直装 820 MB ARM64 游戏包 OOM/ABI 不匹配；仅靠 `connectionPool.evictAll()` 救 HTTP/2 黑洞 `[X]`；历史 UI/构建/涂装/照相/TAA/NPatch 死路。不要再试。

## 5. 已知坑
- **`EnvInfo.kt` 将 `ro.vivo.os.version` 硬编码拼接为 `"OriginOS "` 前缀** `[V]`（本会话已读 `app/src/main/kotlin/tools/alamobile/mod/util/EnvInfo.kt:190` 确认）——旧款 vivo Android 10 Funtouch OS 会被误记为 `OriginOS 13.0`。
- **`LiveryModerationScreen.kt`（L522、L1817）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[V]`（本会话已 `grep` 重探确认）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271–288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[V]`（本会话已读原文件重探确认）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 异常时可能误删** `[?]`（继承）。
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` Draft 状态** `[?]`（继承；本版 `107300-1.0.7` 已正常发布非 Draft `[V]`）。

## 6. 下一步（有序）
1. 跟进用户对 `Ala Mobile Tool 1.0.7` + `Ala Mobile Pro 8.1.0 Fix 7` 正式版的实测与玩家群反馈；并确认姊妹仓 `../ala-mobile-paddock` 未提交的 `service/cdn_warmup.go` + `service/cdn_warmup_test.go` 后续测试、提交与 VPS 部署计划。
2. 按用户排期处理遗留问题与点验项（修复 `EnvInfo.kt` vivo 前缀、`OPD2413` 平板装机、处理 §5 已知坑）。

## 7. 留给用户的开放问题
- 姊妹仓 `../ala-mobile-paddock` 工作区里的 `service/cdn_warmup.go` 与 `service/cdn_warmup_test.go` 是否准备在下一会话验证、提交并部署到 VPS？
- 是否需要修复 `EnvInfo.kt` 把旧 vivo Funtouch OS 拼成 `OriginOS` 的显示前缀，以及给 `OPD2413` 平板同步安装 `1.0.7`？
