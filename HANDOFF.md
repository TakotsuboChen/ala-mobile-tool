# HANDOFF — 读全文再开始干活

生成时间: 2026-11-29T12:31:30+08:00 · Git HEAD: `5e96c64`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `5e96c64`（2026-11-29T12:31:30+08:00；工作切片 `e93f1f8` → `024422d`，固化切片 `5e96c64`，上一归档 `.handoffs/20261129123130-handoff.md`）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `5e96c64`——权威以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §5
- 先读: `CLAUDE.md`（按需读 L235、L260）、[LeaderboardViewModel.kt](app/src/main/kotlin/tools/alamobile/mod/ui/viewmodel/LeaderboardViewModel.kt)、[LeaderboardScreen.kt](app/src/main/kotlin/tools/alamobile/mod/ui/screen/paddock/LeaderboardScreen.kt)、[ConfigurePagerMiuix.kt](app/src/main/kotlin/tools/alamobile/mod/ui/screen/configure/ConfigurePagerMiuix.kt)

## 1. 当前目标
为「强制全局 120 FPS」添加 ColorOS 应用增强服务锁帧排查说明弹窗，并修复从车手主页返回排行榜重置回积分总榜、重新加载与回顶的问题，完成 Release 构建、装机与实机验证（用户反馈 `ok 的`）。**已全部完成并推送。**

## 2. 已验证状态 — 工作实际停在哪
- **工作切片 1（120 FPS 弹窗）** [V]：提交 `e93f1f8`（`feat(ui): 为强制全局 120 FPS 添加部分机型锁帧说明弹窗`）已推至 `origin/main`；[ConfigurePagerMiuix.kt](app/src/main/kotlin/tools/alamobile/mod/ui/screen/configure/ConfigurePagerMiuix.kt) 抽取 `NativeFeatureNoticeDialog` 复用单按钮告知框，每次开启「强制全局 120 FPS」立即生效并弹出 `⚠️部分机型锁帧说明`；Release APK `classes*.dex` 经 `unzip -p ... | grep -ac` 命中标题与完整正文各 `1` 次（前序构建校验）。
- **工作切片 2（排行榜返回定位）** [V]：提交 `024422d`（`fix(paddock): 保留排行榜状态与滚动位置避免从车手主页返回重置`）已推至 `origin/main`；新增 [LeaderboardViewModel.kt](app/src/main/kotlin/tools/alamobile/mod/ui/viewmodel/LeaderboardViewModel.kt) 并接入 [LeaderboardScreen.kt](app/src/main/kotlin/tools/alamobile/mod/ui/screen/paddock/LeaderboardScreen.kt)，规则要点已固化至 `CLAUDE.md` L260 与 memory `game-version-upgrade-playbook`。
- **固化切片** [V]：提交 `5e96c64`（`docs: 固化 NavDisplay 排行榜状态保留与防重放约定`）已推至 `origin/main`，更新 `CLAUDE.md` L260（本次纯 UI 与导航状态重构，依 `CLAUDE.md` L8 豁免更新 `docs/`）。
- **真机装机与实测** [V]：`app/build/outputs/apk/release/app-release.apk`（`11,425,347` 字节，版本号保持 `1.0.5 Beta 2` / `105220`）经 `adb -s 192.168.50.142:5555 install --no-streaming -r`（`</dev/null`，`0.476s`）安装至 `MEIZU_20` 返回 `Success`，用户实机验证返回 `/handoff ok 的`。
- **工作区**: 除待提交的 `.handoffs/20261129123130-handoff.md` 与本 `HANDOFF.md` 外无其他未提交改动。

### 测试/build 输出（最终改动后实跑，含退出码）
```text
$ ./gradlew :app:lint :app:assembleRelease
Command exited with code 0.
> Task :app:compileReleaseKotlin / :app:compileDebugKotlin (executed)
> Task :app:lintReportDebug
Lint found 72 warnings, 4 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 2m 46s (80 actionable tasks: 22 executed, 58 up-to-date)

$ rg -n "LeaderboardViewModel" app/build/outputs/mapping/release/mapping.txt | head -n 10
43927:    310:311:void tools.alamobile.mod.ui.viewmodel.LeaderboardViewModel.selectVersion(int):97:97 -> i
```

## 3. 决策与理由
- **120 FPS 弹窗采用「每次开启即生效 + 单按钮告知」** [V]——与同页「解除最大转向角度限制」「ABS 自定义」一致，用户选定标题 `⚠️部分机型锁帧说明`、普通左对齐 `Text` 排版及原开关副标题不变。否决方案：仅首次持久化弹窗（同页无前例）、二次确认拦截开启（告知说明非破坏性操作）。
- **排行榜状态托管至 `NavEntry` 级 `LeaderboardViewModel` + `rememberSaveable` 消费序号** [V]——保留页签/筛选/已翻页数据并跳过返回时的 500ms `enterSettled` 等待（见 `CLAUDE.md` L260）。否决方案：全局内存缓存（退出排行榜回主页后再进仍保留旧榜）、仅保存筛选项（无法恢复翻页后的列表下半段且必重拉）。

## 4. 失败的尝试 — 不要再试
- 静态硬编码 4 条 DLC 赛道白名单 `[?]`（继承已证伪，详 `docs/notes/DLC_GUARD_NOTES.md` §4）——扩充 DLC 赛道即失效；应始终动态采集 `RegisterTrackDLC`。不要再试。
- 把重开闪退护栏绑进 `enableFixDlcStuck` 开关 `[?]`（继承已证伪）——关闭超时修复会导致原版重开崩溃回归。不要再试。
- 手写状态机改 `LoadYourAsyncScene` 等待帧数 `[?]`（继承已证伪）——各机型异步卸载耗时不可控，应走 Addressables 自带 `m_UnloadingBundles` 互锁。不要再试。
- WSL2 `/usr/local/bin/adb` 省略 `</dev/null` 或对 `install` 用相对路径 + streaming `[?]`（继承；本会话按完整约定 `0.476s` 装机成功 `[V]`）——省略会导致静默卡死。不要再试。
- 继承死路（`.handoffs/20261129022031-handoff.md` §4 & 前序 `[?]`）：仅改 `PaddockGuide` 第 5 节金标未同步改第 4 节；只看 `tc_off && abs_off` 判零辅助 / `MobileDriverDetail` 限 `*latestVer` 查 `records`；`buildIndex`/`GetGPIndex` 用于 `8.1.0` 赛道；单凭 `LoadSequence` 挡 `8.1.0` DLC 卡加载；hook 8 字节 `set_CatalogRequestsTimeout`；WSL2 Linux `Il2CppDumper` 用 `DOTNET_ROLL_FORWARD=Major`（须走 Windows `dotnet`）。

## 5. 已知坑
- `8.1.0` 其余 3 条 DLC 赛道（`Singapore`、`NewMelbourne`、`BarcellonaNew`）的暂停重开实机验证尚未覆盖 `[?]`——依赖授权真机依次进赛道并重启验证。
- `1.0.5 Beta 2` 前序改动（`PaddockGuide` v5 与赛道榜默认最新等）的全面 UI 走查情况未逐条确认 `[?]`——本次仅实机确认了新加的 120 FPS 弹窗与排行榜返回定位。
- `8.1.0` 4 条 DLC 赛道逐条实跑 `LAPscene` 识别与弱网 `QueueRequest timeout=10s` 待实测 `[?]`——依赖弱网或断网实机运行日志验证。
- 项目记忆索引 `~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md` 为 `142 行 / 26,109 字节` [V]（本会话 `wc -l -c` 实测）——已超 25 KB 提醒阈值，后续加载可能截断超限部分。
- 继承待收尾项（详 `.handoffs/20261117152346-handoff.md` §5–§6 & `../ala-mobile-paddock/HANDOFF.md`）[?]：`DriverScreen` 是否同构需要类似 `NavEntry` 级 ViewModel（`DriverScreen` 无下一跳子页但已确认不回顶需求外不主动动）；`cacheKey=avatarUrl`、`AVATAR_SIDE=256` 双处对齐等。

## 6. 下一步（有序）
1. 若需要进一步验证 `8.1.0` 稳定性，在真机上覆盖 `Singapore`、`NewMelbourne`、`BarcellonaNew` 暂停重开、`LAPscene` 识别与弱网目录超时兜底。
2. 如需精简项目记忆索引 `MEMORY.md`，先核对各主题文件后合并归档陈旧条目，使其回到 25 KB 以内。

## 7. 留给用户的开放问题
- 除本次两项修复外，`8.1.0` 其余 3 条 DLC 赛道重开或弱网目录超时是否需要安排真机实测？
- 项目记忆索引 `MEMORY.md`（超 25 KB）是否需要安排一次合并精简？
