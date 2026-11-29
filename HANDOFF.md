# HANDOFF — 读全文再开始干活

生成时间: 2026-11-29T14:02:00+08:00 · Git HEAD: `025ef14`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` @ `025ef14`（2026-11-29T14:02:00+08:00；工作切片 `025ef14`、tag `v1.0.5`，上一归档 `.handoffs/20261129140200-handoff.md`）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `025ef14`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §5
- 先读: `CLAUDE.md`（按需读相关行段）、[README.md](README.md)、[RELEASE_NOTES.md](RELEASE_NOTES.md)、[app/build.gradle.kts](app/build.gradle.kts)、[module.prop](app/src/main/resources/META-INF/xposed/module.prop)

## 1. 当前目标
按 `1.0.5`（`105300`）修订 [README.md](README.md)、撰写 [RELEASE_NOTES.md](RELEASE_NOTES.md) 并完成 `v1.0.5` 正式版发布与官方 LSPosed 镜像同步，随后将 `D:\Temp\1.0.5.png` 压缩至 2M 以内。**已全部完成并验收通过。**

## 2. 已验证状态 — 工作实际停在哪
- **`README.md` 按 `1.0.5` 现状定稿** [V]：`README.md`（156 行 / 10,357 字节）按用户要求仅陈述现状（规则见全局记忆 `readme-describe-current-state-only`），随 `025ef14` 推送至 `origin/main`。
- **`v1.0.5`（`105300`）正式版发布与双仓校验** [V]：`RELEASE_NOTES.md`（39 行 / 4,782 字节）、[app/build.gradle.kts](app/build.gradle.kts)（L101–102：`105300` / `"1.0.5"`）与 [module.prop](app/src/main/resources/META-INF/xposed/module.prop)（L5–6：`1.0.5` / `105300`）随 `025ef14`（`chore(release): v1.0.5`）提交并推送带注释 tag `v1.0.5`；`gh run view 46226962276` 中 `build` 与 `sync-lsposed / sync` 均为 `completed/success`；源仓 Release `v1.0.5`（`isPrerelease=false`，`Ala.Mobile.Tool.v1.0.5.apk` `11,425,323` B，Notes `2060` B）及镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` Release `105300-1.0.5`（`isPrerelease=false`，APK `11,425,323` B，Notes `2061` B，`README.md` L6/L61/L160 含 `1.0.5`/`105300`/`Source URL`）全部核验通过。
- **发布长图压缩** [V]：`/mnt/d/Temp/1.0.5.png`（`2290×9992`）经高频 Top-256 精确原色调色板压为 `945,808` B（~924 KiB，原图 `3,083,769` B，99.983% 像素零误差，最大单通道误差 `2`）；原图备存于 `/home/takotsubo/.gemini/antigravity-cli/brain/94bf9002-d283-48a8-a531-6af855e35efe/scratch/1.0.5.orig.png`。
- **全局固化与 `docs/` 豁免** [V]：全局记忆 `readme-describe-current-state-only`（新建）+ `fix-slow-operations-not-wait`（更新）、`~/.claude/skills/release/`（`SKILL.md` `11,005` B + `references/release-notes-writing.md`）已落盘；本次仅涉及文档、发版配置与外部图片压缩，未产生新逆向结论，依 `CLAUDE.md` L8 豁免更新 `docs/`。
- **工作区**: 除待单独提交的 `.handoffs/20261129140200-handoff.md` 与本 `HANDOFF.md` 外完全干净（`git status --short` 在交接写入前为干净 `## main...origin/main`）。

### 测试/build 输出（本会话实跑，含退出码）
```text
$ ./gradlew :app:lint
Command exited with code 0.
> Task :app:lintReportDebug
Lint found 72 warnings, 4 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 1m 59s (29 actionable tasks: 17 executed, 12 up-to-date)

$ gh run view 46226962276 --json status,conclusion,jobs
{"conclusion":"success","jobs":[{"conclusion":"success","name":"build","status":"completed"},{"conclusion":"success","name":"sync-lsposed / sync","status":"completed"}],"status":"completed"}
```

## 3. 决策与理由
- **`README.md` 仅陈述现状并暂留 `settings-ui.gif`** [V]——用户定案；README 面向新访客与用户描述当前功能与默认值，变更对比留给 `RELEASE_NOTES.md`，旧录屏待用户日后替换。否决方案：写入版本对比/演进描述，或擅自移除 `settings-ui.gif`。
- **`RELEASE_NOTES.md` 移除「官方原版」提及与「开箱默认」措辞** [V]——官方原版包早已停维且前版已移出，新版本 Breaking Changes 不再翻旧账，并将直译腔改为直白中文（经验已固化至 `release` skill）。
- **发版长图使用高频 Top-256 精确原色调色板** [V]——保持 `2290×9992` 分辨率不变且纯白背景 zero-error 还原（99.983% 像素零偏差）。否决方案：`LANCZOS` 缩分辨率、通用 `FASTOCTREE`/`MEDIANCUT` 量化（见 §4）。

## 4. 失败的尝试 — 不要再试
- 用 `schedule(DurationSeconds=360)` 墙钟定时器盲等 GitHub Actions CI → CI 提前完成后仍白等并须用户手动通知构建完成 [V]——应改用 `run_command` 后台执行 `gh run watch <run_id> --exit-status` 等待进程退出自动唤醒反馈（见全局记忆 `fix-slow-operations-not-wait`）。不要再试。
- 对纯文字超长图（`2290×9992`、全图仅 417 色）用 `LANCZOS` 缩分辨率或用 `FASTOCTREE`/`MEDIANCUT` 量化 → 缩分辨率引入抗锯齿过渡色致体积反增（1800px 升至 `3.94 MB`）、通用量化偏移纯白背景改动 87%–91% 像素 [V]——应按频次前 256 精确原色直建调色板，不采用均分/八叉树近似调色板。不要再试。
- 静态硬编码 4 条 DLC 赛道白名单 `[?]`（继承，详 `docs/notes/DLC_GUARD_NOTES.md` §4）——扩充 DLC 赛道即失效；应始终动态采集 `RegisterTrackDLC`。不要再试。
- 把重开闪退护栏绑进 `enableFixDlcStuck` 开关 `[?]`（继承）——关闭超时修复会导致原版重开崩溃回归。不要再试。
- 手写状态机改 `LoadYourAsyncScene` 等待帧数 `[?]`（继承）——各机型异步卸载耗时不可控，应走 Addressables 自带 `m_UnloadingBundles` 互锁。不要再试。
- WSL2 `/usr/local/bin/adb` 省略 `</dev/null` 或对 `install` 用相对路径 + streaming `[?]`（继承）——省略会导致静默卡死。不要再试。
- 继承死路（`.handoffs/20261129022031-handoff.md` §4 & 前序 `[?]`）：仅改 `PaddockGuide` 第 5 节金标未同步改第 4 节；只看 `tc_off && abs_off` 判零辅助 / `MobileDriverDetail` 限 `*latestVer` 查 `records`；`buildIndex`/`GetGPIndex` 用于 `8.1.0` 赛道；单凭 `LoadSequence` 挡 `8.1.0` DLC 卡加载；hook 8 字节 `set_CatalogRequestsTimeout`；WSL2 Linux `Il2CppDumper` 用 `DOTNET_ROLL_FORWARD=Major`（须走 Windows `dotnet`）。

## 5. 已知坑
- 项目记忆索引 `~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md` 为 `142 行 / 26,109 字节` [V]（本会话 `wc -l -c` 复测）——已超 25 KB 提醒阈值，后续加载可能截断超限部分。
- [README.md](README.md) 中的 `docs/images/settings-ui.gif` 录于 2026-08-12 旧单页 UI [V]——本会话按用户决定暂留，待日后另行补录替换。
- `8.1.0` 其余 3 条 DLC 赛道（`Singapore`、`NewMelbourne`、`BarcellonaNew`）的暂停重开实机验证尚未覆盖 `[?]`——依赖授权真机依次进赛道并重启验证。
- `1.0.5` 正式版（含前序 `Beta 2` 改动：`PaddockGuide` v5、赛道榜默认 `8.1.0` 等）的全面 UI 走查情况未逐条确认 `[?]`——待授权真机走查。
- `8.1.0` 4 条 DLC 赛道逐条实跑 `LAPscene` 识别与弱网 `QueueRequest timeout=10s` 待实测 `[?]`——依赖弱网或断网实机运行日志验证。
- 继承待收尾项（详 `.handoffs/20261117152346-handoff.md` §5–§6 & `../ala-mobile-paddock/HANDOFF.md`）[?]：`DriverScreen` 是否同构需要类似 `NavEntry` 级 ViewModel（已确认无需求前不主动动）；`cacheKey=avatarUrl`、`AVATAR_SIDE=256` 双处对齐等。

## 6. 下一步（有序）
1. 如需精简项目记忆索引 [MEMORY.md](~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md)，先核对各主题文件后合并归档陈旧条目，使其回到 25 KB 以内。
2. 如需验证 `1.0.5` 线上包与 `8.1.0` 全部场景，在用户明确授权下进行 `Singapore`/`NewMelbourne`/`BarcellonaNew` 暂停重开、`LAPscene` 识别、弱网目录 10s 超时与全页 UI 走查。
3. 后续补录新版四页 UI 动图后替换 `docs/images/settings-ui.gif`。

## 7. 留给用户的开放问题
- 项目记忆索引 `MEMORY.md`（当前 `26,109` 字节，超 25 KB 上限）是否需要安排一次合并精简？
- `8.1.0` 其余 3 条 DLC 赛道重开、弱网超时及 `1.0.5` 全页 UI 走查是否需要安排真机实测？
- 是否已有计划录制新版界面图替换 `docs/images/settings-ui.gif`？
