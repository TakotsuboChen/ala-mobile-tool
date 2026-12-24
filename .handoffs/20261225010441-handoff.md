# HANDOFF — 读全文再开始干活

生成时间: 2026-12-24T20:56:00+08:00 · Git HEAD: `2577886`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `2577886` (2026-12-24T20:56:00+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `2577886`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv`、`git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `0e73f37` `[V]`（本会话提交并推送，工作区 clean）；线上 `paddock-api:2.0.0-welcome-msg` `[V]`
- 本地分支状态（继承）`[?]`: `feat/aa-override` @ `8c2968f`（已合并入 main，待确认是否删除）、未推送 `feat/camera-adjust` @ `5d1f8cc`、`feat/engine-sound` @ `b4c0bb1`
- 待重探的 `[?]`: 内测群 `1.0.7 Alpha 4` 实测反馈（「抗锯齿覆盖（实验性）」`DirectTAA v1` 车库/赛道/照相模式画质与发热功耗）；平板 `OPD2413` 同步装机（`8.1.0 Fix 6` + `1.0.7 Alpha 4`）与分辨率/照相模式/DirectTAA 验收；DirectTAA 后续优化（`CopyTexture` 替 `PresentCamera Blit` 等）；低内存（6–8 GB RAM）与 Android ≤10/12 在 Grand Festival 下稳定性；Android 17（OnePlus `PKG110`）本地涂装复测；`NPatch-Sweep` 竞态；Xiaomi `M2105K81AC` 复核；线上 `paddock-api:2.0.0-welcome-msg` 新人拦截文案实测（群内新人未发「我知道了」时发指令）
- 先读: `CLAUDE.md`（按索引）、`docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md`、`docs/notes/LIVERY_FAST_LOAD.md`

## 1. 当前目标
本会话：把 paddock QQ/TG 机器人在「新人未发送『我知道了』时拦截」的回复文案改为带 `您尚未对新人提醒作出回应，无法使用任何指令。` 前缀的新版（仅拦指令/消息时生效，入群欢迎语不变），并构建部署上线。目标已达成。

## 2. 已验证状态 — 工作实际停在哪
- **`../ala-mobile-paddock` 工作切片 `0e73f37` 已推送 `origin/main`** `[V]`（`go test ./service/ -run 'TestFormatWelcome' -count=1` → ok；`go vet ./service/` → exit 0）：
  - `service/bot_welcome.go`：新增 `welcomeUnackedPrefix` 常量与 `formatWelcomeBlockedMessage(remaining)`（`前缀 + "\n\n" + formatWelcomeMessage(false, remaining)`）；`HandleNewMemberMessage` 的普通消息拦截分支改为 `plainResp(formatWelcomeBlockedMessage(next))`。入群欢迎语 `formatWelcomeMessage`、`我知道了` 消除回复均未改；仍每次扣减一次剩余次数并显示扣减后值。
  - `service/bot_welcome_audit_test.go`：新增 `TestFormatWelcomeBlockedMessage` 覆盖新文案。
- **线上部署 `paddock-api:2.0.0-welcome-msg`** `[V]`：本地 `DOCKER_BUILDKIT=1 docker build --network=host`（`VERSION` 仍 `2.0.0`，未升版）；部署前 Postgres 备份 `~/paddock/backups/pre-welcome-msg-20261224205001.dump`（2.7M）；只改 `~/paddock/.env` 的 `PADDOCK_IMAGE`（备份 `.env.bak-pre-welcome-msg`），`docker-compose.vps.yml` 未动；VPS 容器二进制 `grep -c '您尚未对新人提醒作出回应' /usr/local/bin/paddock-api` → `1`；`/v1/health` → 200 `{"status":"ok","version":"2.0.0"}`，`/api/status` → 200，`/v1/leaderboard/points?version=200151` → 200；启动日志 `Paddock 2.0.0 ... listening on 0.0.0.0:8080`。
- **`ala-mobile-tool` 本仓无代码改动**；仅 HANDOFF 与本轮记忆固化。旧 HANDOFF 已归档 `.handoffs/20261224205436-handoff.md`。
- **记忆索引瘦身** `[V]`：`~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md` 由 161 行 / 23,270 B 降至 **139 行 / 20,378 B**；22 条历史/已退役（旧 NPatch 外置管理器、8.0.4 迁移、DLC 旧护栏、旧发布）或 paddock Rust/LTO 构建基准调研条目移入同目录 `_archive-index.md`（主题文件未删）。

### 测试/build 输出（本次交接 run 的真实输出，含退出码）
```
$ cd ../ala-mobile-paddock && go vet ./service/ && go test ./service/ -run 'TestFormatWelcome' -count=1
ok  github.com/TakotsuboChen/ala-mobile-paddock/service  0.005s
exit=0
$ cd ../ala-mobile-paddock && go test ./service/ -count=1
ok  github.com/TakotsuboChen/ala-mobile-paddock/service  10.574s
$ cd ../ala-mobile-paddock && go build ./...
build exit=0
docker build -> docker.io/library/paddock-api:2.0.0-welcome-msg (18MB gz)
grep -c '您尚未对新人提醒作出回应' /usr/local/bin/paddock-api -> 1 (镜像与线上容器均命中)
```

## 3. 决策与理由
- **新文案只用于「未回应且发消息被拦」的分支，入群欢迎语保持原样** `[V]`（用户 AskUserQuestion 确认）——入群第一条仍是 @ 新人 + 欢迎语，只有新人未发「我知道了」就尝试发指令/消息时才加前缀。
- **被拦截仍消耗一次剩余次数、显示扣减后值** `[V]`（用户确认，维持现状）——与既有「累计 3 次未发送踢出」逻辑一致。
- **URL 与「如已知晓」之间保留一个空行** `[V]`（用户确认，「以截图为可见版面为准」）——`formatWelcomeBlockedMessage` 复用 `formatWelcomeMessage(false, remaining)`，与其内部格式一致。
- **未升版本号** `[V]`——`VERSION` 保持 `2.0.0`，镜像 tag 仅追加描述后缀 `welcome-msg`；遵守「版本号须用户同意」红线。
- 前序已拍板决策 `[?]`（继承）：`>100%` 照相模式直取 RT + GPU Linear→sRGB + 预 Y-flip；内测公告严格单版增量；涂装 GPU 池 128 槽按需 detach；涂装市场短名与审核预览口径；双 TMP 强调位交换；比赛长度 `1 laps`；`Fix 6` `FLUSHER_ALLOWED` 门闩；涂装四态默认不修改与 `.aloc`；审核历史不可变事件表；`PADDOCK_VERSION_CODE=200151`；离线 DLC + 硬件 `SurfaceView` 开屏；`miuix 0.9.5-rc06`。

## 4. 失败的尝试 — 不要再试
- **把 `<pasted_content>` 原始转义里的 `\n\n\n` 当作用户打了「两个空行」** `[X]`——用户界面粘贴后视觉上只是 1 个空行（用户当场反问「怎么会是两个空行」并实测 `你看我现在输的多少空行？\n\n测试123`）。空行数一律以可见版面/截图为准，不要拿原始转义计数去追问。见 memory `user-provided-data-is-the-source-of-truth`。
- **用 `docker exec ... strings /app/paddock-api` 验证镜像/容器是否含新文案** `[X]`——该镜像二进制在 `/usr/local/bin/paddock-api`，`/app` 不存在（返回 0 造成误判；改用 `grep -c ... /usr/local/bin/paddock-api` → 1）。不要再猜镜像内路径。
- **本轮解耦与照相模式联动死路（详证见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` §4 #12）** `[V]`：在 `res_hook` 与 `aa_hook` 并存时重复 hook `applyChosenResolution` / 双建 `PresentCamera`，或在 `standaloneTAA=1` 下让 `>100%` 照相模式直读裸 `superResRT`。不要再试。
- **前序照相模式与渲染分辨率/抗锯齿已否决（11 条，详证见 `docs/notes/RENDER_RESOLUTION_AND_AA_RESEARCH.md` §4 #1–#11）** `[?]`（继承）：快门开无翻转 Blit 进 `rt2` 或 5 张 `ARGBFloat` + C# 逐像素 `powf` 跑 200%；裸指针跨帧缓存 RT/Camera；`>100%` 超采不绑叠加相机；借 `PostProcessLayer` / 漏 `HideFlags=61` / 仅 hook `Beautify.OnRenderImage`；Forward 开 `Depth|MotionVectors`；64-bit `DefaultHDR` + `PresentCamera Clear SolidColor`；TAA 9× `exp()` / 5-tap Catmull-Rom / `disocc`+`CAS 0.65`；120 FPS 下企图将 3-Pass TAA 压回原生 1-Pass。不要再试。
- **前序赛道涂装/NPatch/UI/音频/开屏/构建死路（详证见 `LIVERY_FAST_LOAD.md` §4、`LIVERY_DESIGN.md` §4、`NPATCH_CACHE_CRASH_NOTES.md`、`PAUSE_MENU_AND_MUSIC_FIX.md` §4、`INTRO_FAST_BOOT_AND_OFFLINE_DLC.md` §4）** `[?]`（继承）：配置更新全池 `Object.Destroy` + 空命名空间查 `sharedMaterialsManager`；仅 64 槽且只拦池内 `Apply` / 切年代无条件驱逐另一年代 / 双 TMP 不换 `fontStyle` / `GetRaceLengthSetting` 全返回 8 / `SigBypass` 前启 `LogFlusher` / 本地 `.jpg` 不查可读 / `LocalDisplayCutoutFixEnabled=true` / `TweenVolume.set_volume` 静音 `AudioSource` / 早期调 `apply_target_fps()` / 仅传 mip 0 / `unity.splash-enable=false` / 单 daemon `--max-workers=2`。不要再试。

## 5. 已知坑
- **200%（`4800×2160`）+ 游戏内开特效（`beautifyActive=1, dm=1`）+ `DirectTAA v1` 叠加时帧率跌至 `6.5–9.4 FPS`** `[V]` `[?]`（继承；`MEIZU_20` 实机日志，关特效 `beautifyActive=0` 为 `44.3–50.6 FPS`）。
- **`LiveryModerationScreen.kt`、`LiveryUploadScreen.kt`、`LeaderboardScreen.kt` 仍存外层顶部 padding** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271-288 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **线上 `paddock-api:2.0.0-welcome-msg` 尚未经群内真实新人触发验证拦截文案** `[?]`——需下一个加群新人未发「我知道了」即发言，或在测试群实测。
- **`NPatch-Sweep`（`LSPApplication.java:482`）仍在 `SigBypass.doSigBypass()` 之前并发清理缓存目录** `[?]`（继承）。
- **`Xposed-Modules-Repo/tools.alamobile.mod` 镜像 `106300-1.0.6` 处于 `Draft`** `[?]`（继承）——待决定是否下线 `sync-lsposed-mirror.yml`。
- **低内存（6–8 GB RAM）与 Android ≤10/12 机型尚未跨机型实测** `[?]`（继承）；归档参考 `.handoffs/20261224205436-handoff.md`。

## 6. 下一步（有序）
1. 群内验证新人拦截新文案：新人未发「我知道了」就发言/发指令时，应收到 `您尚未对新人提醒作出回应，无法使用任何指令。` + 原欢迎语，且剩余次数减 1。
2. 跟进内测群 `1.0.7 Alpha 4` 实测反馈（`DirectTAA v1` 观感/发热/功耗/弹窗说明），以及 `OPD2413` 同步装机验收。
3. 待用户决定下一阶段优先级（`MEMORY.md` 已瘦身；其余候选：清理已合并 `feat/aa-override`、收紧后端 `feedback-author`、下线 `sync-lsposed-mirror.yml`、其余 3 页顶栏透出、`DirectTAA v2` / `SteeringWheelUI` / `feat/engine-sound` / `feat/camera-adjust`）。

## 7. 留给用户的开放问题
- 下一步优先跟进哪项（内测群 Alpha 4 反馈 / 群内新人拦截文案实测 / `OPD2413` 同步验收 / 清理已合并分支与 `sync-lsposed-mirror.yml` / `DirectTAA v2`）？
