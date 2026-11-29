# HANDOFF — 读全文再开始干活

生成时间: 2026-11-29T11:58:12+08:00 · Git HEAD: `821a2c2`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` @ `821a2c2`（2026-11-29T11:58:12+08:00，上一归档 `.handoffs/20261129115812-handoff.md`）
- 漂移检查: 先运行 `git status --porcelain`、`git log --oneline -5` 与 `git rev-parse HEAD~1`；`HEAD~1` 应等于 `821a2c2`（本交接提交的 parent），若不一致**以实际 `git` 输出为准**
- 待重探的 [?]: 见 §5
- 先读: `CLAUDE.md`（按需读相关行段）、`app/build.gradle.kts`、`docs/notes/DLC_GUARD_NOTES.md`、`docs/TECHNICAL_ANALYSIS.md`（§5）

## 1. 当前目标
将模块版本号从 `1.0.5 Beta 1`（`105210`）升级为 `1.0.5 Beta 2`（`105220`），完成 Release 构建、APK 产物校验与 `MEIZU_20` 真机装机，并推送工作切片至远端。**已全部完成。**

## 2. 已验证状态 — 工作实际停在哪
- **版本变更与推送** [V]：工作切片 `821a2c2`（`chore: 升级模块版本号至 1.0.5 Beta 2 (105220)`）已提交并推送至 `origin/main`，同步更新 [app/build.gradle.kts](app/build.gradle.kts)（`versionCode = 105220`、`versionName = "1.0.5 Beta 2"`）与 [module.prop](app/src/main/resources/META-INF/xposed/module.prop)（`version=1.0.5 Beta 2`、`versionCode=105220`）；`README.md` 未动（符合记忆 `test-builds-not-public`）。
- **APK 产物校验** [V]：`app/build/outputs/apk/release/app-release.apk` 时间戳 `2026-11-29 11:54:53`（`11,425,347` 字节）；`unzip -p ... META-INF/xposed/module.prop` 确认 `version=1.0.5 Beta 2` / `versionCode=105220`；`unzip -p ... 'classes*.dex' | grep -ac "1.0.5 Beta 2"` 命中 `3` 处。
- **真机装机校验** [V]：`adb install --no-streaming -r`（`</dev/null`，`0.451s`）安装至 `MEIZU_20`（`192.168.50.142:5555`）返回 `Success`；`adb -s 192.168.50.142:5555 shell dumpsys package tools.alamobile.mod </dev/null` 确认设备侧已安装 `versionCode=105220`、`versionName=1.0.5 Beta 2`（`lastUpdateTime=2026-11-29 11:54:41`）。
- **只读核对（前序 `[?]`）** [V]：`wc -l -c ~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md` 实测 `142 行 / 26109 字节`；`AvatarCompress.kt:67` `AVATAR_SIDE = 256`、`PaddockClient.kt:1605` `cacheKey: String = avatarUrl` 仍保持一致。
- **工作区**: 除本次归档 `.handoffs/20261129115812-handoff.md` 与 `HANDOFF.md` 外无未提交改动（`main...origin/main`）。

### 测试/build 输出（本次交接前实跑，含退出码）
```text
$ ./gradlew :app:assembleRelease
Command exited with code 0.
> Task :app:lintVitalReportRelease
Lint found no errors or warnings
BUILD SUCCESSFUL in 2m 18s (54 actionable tasks: 25 executed, 29 up-to-date)

$ ./gradlew :app:lint
Command exited with code 0.
Lint found 72 warnings, 4 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 1m 22s (29 actionable tasks: 17 executed, 12 up-to-date)
```

## 3. 决策与理由
- **仅同步 `build.gradle.kts` 与 `module.prop`，不动 `README.md` 与 `docs/`** [V]——遵循记忆 `test-builds-not-public`（Alpha/Beta 不面向公开仓库宣传），且本会话无新逆向结论，符合 `CLAUDE.md` `Cross-session handoff` 的 `docs/` 豁免条款。
- **字节数不变下做多维产物校验** [V]——Beta 2 与 Beta 1 的 `app-release.apk` 同为 `11,425,347` 字节，通过产物时间戳、`module.prop` 及 `classes*.dex` 字符串复核确认变更确实入包（见 memory `apk-artifact-verification-chain`）。

## 4. 失败的尝试 — 不要再试
- 静态硬编码 4 条 DLC 赛道白名单 `[?]`（继承已证伪，详 `.handoffs/20261129115812-handoff.md` §4）——游戏扩充 DLC 赛道即失效；应始终动态采集 `RegisterTrackDLC`。不要再试。
- 把重开闪退护栏绑进 `enableFixDlcStuck` 开关 `[?]`（继承已证伪）——卡加载超时开关关闭时会导致游戏原生重开崩溃回归。不要再试。
- 手写状态机改 `LoadYourAsyncScene` 等待帧数 `[?]`（继承已证伪）——各机型 `UnloadAsync(true)` 耗时不可控，改走 Addressables 自带 `m_UnloadingBundles` 互锁路径才根本解决。不要再试。
- WSL2 `/usr/local/bin/adb` 省略 `</dev/null` 或对 `install` 用相对路径 + streaming `[?]`（继承）——不重定 stdin 连 `adb devices -l` / `adb start-server` 也会静默卡死 `>15s`，`install` 用相对路径卡死 `>45s`；必须全命令附 `</dev/null` + `timeout`，`install` 另带 `--no-streaming` + `$(wslpath -w "<绝对路径>")`（本会话按该约定装机 `0.451s` 成功 `[V]`）。
- 继承死路（`.handoffs/20261129022031-handoff.md` §4 & 前序 `[?]`）：仅改 `PaddockGuide` 第 5 节金标未同步改紧邻第 4 节「四项全达标」；只看 `tc_off && abs_off` 判零辅助 / `MobileDriverDetail` 限 `*latestVer` 查 `records`；`buildIndex`/`GetGPIndex` 假设用于 `8.1.0` 赛道；单凭 `LoadSequence` 挡 `8.1.0` DLC 卡加载；hook 8 字节 `set_CatalogRequestsTimeout`；WSL2 Linux `Il2CppDumper` 用 `DOTNET_ROLL_FORWARD=Major`（须走 Windows `dotnet`）。

## 5. 已知坑
- `8.1.0` 其余 3 条 DLC 赛道（`Singapore`、`NewMelbourne`、`BarcellonaNew`）的暂停重开实机验证尚未覆盖 `[?]`——依赖用户或授权真机依次进赛道并重启验证。
- `1.0.5 Beta 2`（含前序 `PaddockGuide` v5 与赛道榜默认最新等改动）已装机至 `MEIZU_20`，待实机 UI 走查确认 `[?]`——依赖用户在手机端实际走查与反馈。
- `8.1.0` 4 条 DLC 赛道逐条实跑 `LAPscene` 识别与弱网 `QueueRequest timeout=10s` 待实测 `[?]`——依赖弱网或断网实机运行日志验证。
- 项目记忆索引 `~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md` 为 `142 行 / 26109 字节` [V]——已超 25 KB 提醒阈值，后续加载可能截断超限部分，需抽空合并精简陈旧条目。
- 继承待收尾项（详 `.handoffs/20261117152346-handoff.md` §5–§6 & `../ala-mobile-paddock/HANDOFF.md`）[?]：`cacheKey=avatarUrl`、`AVATAR_SIDE=256` 双处硬编码（本会话已只读确认模块侧仍一致 `[V]`）等。

## 6. 下一步（有序）
1. 等待用户对刚装机的 `1.0.5 Beta 2` 进行实机走查与反馈；若获得真机验证指示，依次覆盖 `Singapore`、`NewMelbourne`、`BarcellonaNew` 的暂停重开、`LAPscene` 识别及弱网目录超时兜底。
2. 如用户确认整理项目记忆索引，先核对各主题文件后合并归档陈旧条目，使 `MEMORY.md` 回到 25 KB 以内。

## 7. 留给用户的开放问题
- `MEIZU_20` 上刚安装的 `1.0.5 Beta 2` 实机走查与其余 3 条 DLC 赛道重开表现是否符合预期？
- 项目记忆索引 `MEMORY.md`（当前 `26,109 字节`）是否需要安排一次精简归并？
