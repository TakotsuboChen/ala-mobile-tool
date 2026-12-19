# HANDOFF — 读全文再开始干活

生成时间: 2026-12-20T02:25:58+08:00 · Git HEAD: `a58e443`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `a58e443` (2026-12-20T02:25:58+08:00)
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `a58e443`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git branch -vv` 与 `git log --oneline -5`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `c2fd3fd`（已推送 `origin/main`，clean）`[V]`
- 内置框架 `references/NPatch`: 本地 vendored 仓 `builtin-alamobile` @ `691a3b8b`（含本地定制改动未提交，`.gitignore` 已忽略，**远端为上游公开仓，严禁 push**）`[V]`
- 待重探的 `[?]`: 见 §2 / §5 / §6（`core-canary-get` 长期 `slow_miss`/`rescued=` 指标、华东电信 `61.170.82.52` 锚点校准、`MEIZU_20` 清缓存重建复测与四宫格目视、平板 `OPD2413` 状态）
- 先读: `CLAUDE.md`（按索引）、`docs/design/LIVERY_CDN_RESEARCH.md`、`docs/notes/NPATCH_CACHE_CRASH_NOTES.md` §16

## 1. 当前目标
完成涂装市场 EdgeOne CDN 缓存失效根因定位、平时高性价比保活改造（`paddock-api:2.0.0-liveries29` 上线）与经验固化；余下事项为持续观察 `core-canary-get` 指标、前序 `1.0.6 Beta 2` / `8.1.0 Fix 2` 实机目视与耗时复核，以及 `MEMORY.md` 索引精简。

## 2. 已验证状态 — 工作实际停在哪
- **`../ala-mobile-paddock` 工作提交并已推送 `origin/main`** `[V]`: `c2fd3fd`（`service/cdn_warmup.go`、`service/r2_test.go`）——上线保持 `publishing` 全网 ~23–24 VIP 预热不变；平时改为 `6` 个三网正交 × 跨大区核心 L2 锚点 + 纯完整 `GET` 双轨保活（`15m` 金丝雀抢救 + `6h` 慢扫兜底 + `httptrace` TTFB 分桶 + 修复 `ctx.Err()` 静默吞错）。
- **`ala-mobile-tool` 固化提交并已推送 `origin/main`** `[V]`: `a58e443`（`docs/design/LIVERY_CDN_RESEARCH.md`、`docs/README.md`）。前序工作提交：`b83df76` / `63c17a6` / `b326649`。
- **共享记忆已更新** `[V]`: `~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/livery-cdn-core-shield-architecture.md`（详见该文件与 `docs/design/LIVERY_CDN_RESEARCH.md`，不在此复制）。
- **线上服务端 `paddock-api:2.0.0-liveries29`** `[V]`: VPS `8.134.50.222:4142` 已切 `.env` `PADDOCK_IMAGE=paddock-api:2.0.0-liveries29`（备份 `.env.bak.liveries28`，旧镜 `liveries28` 保留可回滚，`VERSION` 维持 `2.0.0`）；`/v1/health` 返回 `{"status":"ok","version":"2.0.0"}`。
- **首轮 `boot-core-full-get` 线上验收** `[V]`: `02:21:26` 日志实证 `anchors=6(112.28.174.246,113.240.66.67,123.125.246.68,123.6.40.77,211.136.106.223,211.97.84.91) keys=596 done=3576/3576 hit=2789 miss=787(fast=114,slow=673,avg_ttfb=605ms) warmed=787 rescued=- failed=0 bytes=1771.9MiB elapsed=6m22s`；冷预览 `01a24b4c-7278...jpg` 6/6 `HIT` `66–139ms`（前 `1.38–1.52s`），冷 `.aliv` `01a24be3-86e4...aliv`（1.74MB）6/6 `HIT` `0.178–0.312s` / `5.6–9.8 MB/s`（前 `3.77–6.83s` / `255–462 KB/s`）。
- **手机端与模块产物** `[V]`/`[?]`: 用户反馈本轮手机预览/下载测试没问题 `[V]`；`1.0.6 Beta 2 (106220)` 与 `8.1.0 Fix 2 (200153)` 产物及 `MEIZU_20` 装机记录继承自前轮 `[?]`；平板 `OPD2413`（`e98a35cb`）未碰 `[?]`。
- **本地分支** `[V]`/`[?]`: `feat/camera-adjust`（`5d1f8cc`）与 `feat/engine-sound`（`b4c0bb1`）均独立存在于本地未推送 `[V]`；合并去重细节见 §5 `[?]`。
- **工作区**: 本文件与归档提交后 `ala-mobile-tool` 与 `../ala-mobile-paddock` 均应 clean（`references/NPatch` 保留本地定制改动不提交上游）。

### 测试/build 输出（本次实跑，含退出码）
```
# ../ala-mobile-paddock: go vet ./... && go test -race -run TestCDNWarmup_CoreL2Anchors ./service/... && go test -count=1 ./...
Command exited with code 0
ok service (1.063s, -race TestCDNWarmup_CoreL2Anchors)
ok ala-mobile-paddock(0.008s) / common(0.172s) / controller(0.307s) / model(0.005s) / service(9.161s)

# ../ala-mobile-paddock: docker build -t paddock-api:2.0.0-liveries29 .
Command exited with code 0 (35.0s, image exported 18MB compressed)
```

## 3. 决策与理由
- **上线全网预热 + 平时 `6` 个三网跨大区核心 L2 锚点纯完整 `GET` 双轨保活** `[V]`——既保住上架 `t=0` 秒开，又比 `23 VIP × 4h` 暴力扫省 ~74% 流量并消除 `HEAD` 半残缓存与 `8m` 静默腰斩；详见 `docs/design/LIVERY_CDN_RESEARCH.md` 与 memory `livery-cdn-core-shield-architecture`。否决方案：`HEAD`/`Range` 刷 L2、`23 VIP × 4h` 全量扫、暂不接多吉云（用户选择在现有 EdgeOne 免费版上做高性价比双轨保活）。
- **版本与镜像 tag 策略** `[V]`——`VERSION` 维持 `2.0.0` 不动，仅按既往 `liveries28 → liveries29` 序列递增部署镜像 tag。

## 4. 失败的尝试 — 不要再试
- 用 `HEAD` 探测跳过 `HIT` 或刷 L2 → `01a24f31-d7ee...aliv` @ `36.249` 只发 `HEAD` 后，后续 `GET` 虽报 `HIT`（`age:59, ttfb=94ms`）仍以 `513 KB/s` 慢拉 `3.69s` `[V]`——必须发完整 `GET` 读至 EOF。不要再试。
- 旧 `cdn-keepwarm` 写死 `4m/8m` 超时 + `warmupBlobKeepWarmMax=240` + `ctx.Err()` 返回 `err=nil` → `8m / 80ms ≈ 6000` 请求，在 `538×23=12374` 下 `boot` 腰斩在 `hit=5926 failed=1` 却假报 `done`（第 `270/271` 位预览与全部 `.aliv` 保活率为 `0%`）`[V]`——已修复。不要再试。
- 将 `43.174.*` 纳为核心 L2 锚点 → 即便 `HIT`（`age:13.1d`）TTFB 仍达 `0.83–1.26s` `[V]`——必须排除。不要再试。
- `docker save | gzip | ssh ... 'bash -s' <<'EOF'` → heredoc 抢占 stdin 报 `not in gzip format` `[V]`——改走临时 `.tar.gz` + `scp` + 清理。不要再试。
- VPS 上直接跑 `docker ps` → `permission denied` `[V]`——需加 `sudo docker`。不要再试。
- `NPatchSplashActivity` 不同步 `.npatch_patch_stamp` → 主进程 `CacheCleaner.wipeAll()` 删掉刚解压 `origin.apk` 致二次黑屏 `[?]`（继承自 `.handoffs/20261220022558-handoff.md`，已修复待实机计时复核）。不要再试。
- `:npatch_splash` 未覆写 `instantiateApplication()` → `ClassNotFoundException: com.pairip.application.Application` `[?]`（继承，已修复）。不要再试。
- `NPatch` CLI `-o <apk路径>` → 当成目录创建 `[?]`（继承）。不要再试。
- `LiveryModerationScreen` 在 `derivedStateOf` 里放 `!loadingMore` → 自取消卡死 `[?]`（继承）。不要再试。
- `LiveryPreviewSlotGridCell` 将 `subtitle` 放标题与图片间 → 四宫格不齐平 `[?]`（继承）。不要再试。
- `QQ Bot` 读 `member_count` → 恒 `0`（应为 `group_member_num`）`[?]`（继承）。不要再试。
- 管理端 `PasswordInput` 未设 `autoComplete='new-password'` → autofill 覆写 `bot_app_secret` 触发 401 `[?]`（继承）。不要再试。
- Python `zipfile.ZipFile.open("assets/npatch/origin.apk")` → `Overlapped entries`（应使用 `unzip -t`）`[?]`（继承）。不要再试。
- 未询问目标设备默认装平板 `OPD2413` → 被用户纠正 `[?]`（继承，见 memory `no-autonomous-device-control`）。不要再试。

## 5. 已知坑
- **项目 `MEMORY.md` 索引已超 25 KB 截断线** `[V]`：本会话初 `wc -lc` 实测 `150 行 / 25612 B`（尾部条目下次可能不被加载，须尽快合并精简旧钩子）。
- **6 锚点中 `123.6.40.77` 与 `123.125.246.68` 偏华北/山东** `[?]`：华东电信 `61.170.82.52` 未进前 6，且尚未用 Cloudflare R2 `GetObject` 计数实测精确 L2 父池去重（依赖控制台指标或 Analytics token）。
- **两分支合并回 `main` 时需去重 hook** `[?]`：合入 `feat/engine-sound` 与 `feat/camera-adjust` 时须切回共享 `hud_hide_get_cam_view_state()` 去重 `IRDSCarCamera` hook（继承）。
- **WSL2 并发 Gradle daemon 易 OOM** `[?]`：切换 `ala-mobile-tool` 与 `references/NPatch` 构建前先 `./gradlew --stop`（继承）。
- **`Takotsubo.jks` 签名口令严禁落盘** `[?]`（继承）。
- **服务端认领 SQL `NULLS FIRST`** `[?]`：`mobile_liveries.go`/`livery_feedbacks.go` 仍有客户端排序兜底（继承）。
- **归档参考**: `.handoffs/20261220022558-handoff.md` 与 `.handoffs/20261220011741-handoff.md`。

## 6. 下一步（有序）
1. 观察线上 `paddock-app-1` 未来数日 `core-canary-get`（每 `15m`）与 `core-full-get`（每 `6h`）日志中的 `slow_miss` 与 `rescued=`，如华东偶发慢或 `slow_miss` 偏高，结合 Cloudflare R2 `GetObject` 计数决定是否将 `61.170.82.52` 纳入核心锚点。
2. 精简项目 `MEMORY.md` 索引至 `< 25 KB`（合并过期历史条目，防尾部截断）。
3. 视用户反馈跟进 `MEIZU_20` 上 `8.1.0 Fix 2` 清缓存重建耗时复核、`1.0.6 Beta 2` 四宫格目视确认，以及是否同步安装平板 `OPD2413`（未经明确指定严禁碰设备）。
4. 按用户节奏决定何时验收/合入 `feat/engine-sound` 与 `feat/camera-adjust`。

## 7. 留给用户的开放问题
- 未来涂装库扩到数 GB 或触发 EdgeOne 免费版风控时，是否再考虑切向多吉云「国内云存储 + 融合 CDN」（`docs/design/LIVERY_CDN_RESEARCH.md` 已记录最新报价）？
- 是否需要将 `1.0.6 Beta 2` 与 `8.1.0 Fix 2` 同步安装到平板 `OPD2413`？
- `8.1.0 Fix 2` 在 `MEIZU_20` 清缓存重建后的黑屏是否已完全消除？
