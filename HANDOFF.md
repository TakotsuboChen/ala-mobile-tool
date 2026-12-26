# HANDOFF — 读全文再开始干活

生成时间: 2026-12-26T18:26:00+08:00 · Git HEAD: `c8e2fcd`
信任规则: [V] = 交接时已用命令验证；[?] = 继承/仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点（`ala-mobile-tool`）: `main` @ `c8e2fcd`（最近发版 Tag `v1.0.7-Fix-2` @ `b9de3e6`，2026-12-26T18:26:00+08:00）
- 漂移检查: `git rev-parse HEAD~1` 是否仍 = `c8e2fcd`——HEAD 必是本次 handoff 提交，其 parent 才是本文记录的 SHA；同时跑 `git status --porcelain`、`git log --oneline -5` 与 `git -C ../ala-mobile-paddock status --short`
- 姊妹仓 `../ala-mobile-paddock`: `main` @ `7422246` `[V]`，**工作区干净**，与 `origin/main` 同步；VPS 线上运行镜像 `paddock-api:2.0.0-cdn-smooth1`（`2026-12-26 11:43:02 CST` 启动，`Up 6h+`）`[V]`
- 本地忽略子仓 `references/NPatch`: 分支 `builtin-alamobile` @ `691a3b8b` `[V]`
- 待重探的 `[?]`: `cdn-smooth1` 北京时间 `03:00–06:59` 夜间静默窗口线上日志实证（次日晨间抽查）；玩家群对 `1.0.7 Fix 2` 涂装编辑车手修复与 `1.0.7 Fix 1` 涂装自愈的实测反馈；`MEIZU 20` 目视复核主动空力 T 架双行标题（一号黑色/二号黄色）；`unity_log_hook` 真实 C# 异常落盘格式；上游 `7723mod/NPatch#179` 进度；`ResilientHttp` 弱网自愈命中率；`OPD2413` 平板装机；老存档升级不触碰默认设置与国家确认
- 先读: `CLAUDE.md`（按索引）、`docs/design/LIVERY_CDN_RESEARCH.md`、`docs/design/LIVERY_DESIGN.md`

## 1. 当前目标
核查 `2026-12-26 11:43` 上线 `paddock-api:2.0.0-cdn-smooth1` 后的涂装市场与 CDN 后台保活真实运行状况，验证并补提交推送姊妹仓 `../ala-mobile-paddock` 遗留的 `service/cdn_warmup.go` + `service/cdn_warmup_test.go`，并固化双仓 `/handoff` 同步规则与上线后观测窗口规范。全部目标已完成并验证。

## 2. 已验证状态 — 工作实际停在哪
- **双仓工作与固化提交均已推送至 `origin/main`（提交 HANDOFF 前主仓仅剩归档与 HANDOFF 自身，姊妹仓工作区干净）** `[V]`：
  - 姊妹仓 `../ala-mobile-paddock` `7422246`：`feat(cdn): 重构后台 CDN 保活为冷热分层平滑轮转与 0 字节 HEAD 金丝雀`（`service/cdn_warmup.go`、`service/cdn_warmup_test.go`）
  - 主仓 `ala-mobile-tool` `c8e2fcd`：`docs: 固化双仓 /handoff 同步规则与 cdn-smooth1 线上验收结论`（`CLAUDE.md`、`docs/design/LIVERY_CDN_RESEARCH.md`）
- **线上 `paddock-api:2.0.0-cdn-smooth1` 6.3h（`11:43–18:04 CST`）实测验收全绿** `[V]`：
  - 容器与资源：`paddock-app-1` CPU `0.00%` / 内存 `30.7 MiB`，`postgres` / `garage` 均健康；宿主机磁盘 `57%`（21G/39G）。
  - 后台 CDN 保活：`boot-head-check` 22 VIP `66/66 HIT` 仅 `0.0 MiB / 26s`（消除 6.9 GB 重启尖峰）；6.3h 累计拉流 `4.27 GiB`（均速 `1.54 Mbps`、`0` 次 `429`、`0` 次 `miss`）；`13:25:13` 实战触发 `113.240.66.67` 死 VIP 熔断冷却（`failed=3, skipped_dead=1`）；`15:28:18` 捕获 `36.249.95.107` `l1_cold=2` 并定向热集抢救恢复（`227 MiB / 3m56s, failed=0`）；`vip-hot-get` 已滚 `16/21` VIP、`vip-tail-get` 已滚 `7/21` VIP 全 `HIT`；4 次过审发布全网预热均 `failed=0`。
  - 用户侧表现（`11:43–18:04`）：106 位独立用户浏览（543 次）、84 位独立用户下载 203 次套装（覆盖 36 套）；`14:00–18:04` 109 次套装下载仅 `2` 个 `.aliv` 触发 `?proxy=1` 回落（`13:25` 的 27 个回落与 `113.240.66.67` 节点失联完全重合，本地 Garage `4–27ms` 兜住）；6.3h 仅 `17:12:42` 出现 1 次上传暂存图 `502`（用户后撤回），当前待审 `0` / 发布中 `0` / 活跃编辑锁 `0`。
- **复盘固化结果** `[V]`：
  - 更新 `CLAUDE.md` `## Cross-session handoff`（硬性要求 `/handoff` 同步检查并提交推送姊妹仓 `../ala-mobile-paddock`）。
  - 更新 `docs/design/LIVERY_CDN_RESEARCH.md` §5 与项目记忆 `livery-cdn-core-shield-architecture`（记录 `cdn-smooth1` 方案与 6.3h 线上验收）。
  - 新增项目记忆 `post-deploy-status-window`（核查运行状况须以最近一次部署后窗口为主体对照改造目标汇报）。

### 测试/build 输出（本会话真实输出，含退出码）
```
# cd ../ala-mobile-paddock && go vet ./... && go test -v -count=1 ./service/... (exit 0)
PASS
ok  	github.com/TakotsuboChen/ala-mobile-paddock/service	11.147s

# ssh 8.134.50.222 (paddock-app-1 = paddock-api:2.0.0-cdn-smooth1, started 2026-12-26T03:43:02Z)
boot-head-check : runs=1,  uniq_vips=22, done=66/66,   hit=66,   l1_cold=0, miss=0, failed=0, dead=0, bytes=0.0MiB
all-canary-head : runs=19, uniq_vips=22, done=2152,    hit=2148, l1_cold=2, miss=0, failed=3, dead=1, bytes=227.0MiB
vip-hot-get     : runs=16, uniq_vips=16, done=8558,    hit=8558, l1_cold=3, miss=0, failed=0, dead=0, bytes=3617.2MiB
vip-tail-get    : runs=7,  uniq_vips=7,  done=514,     hit=514,  l1_cold=0, miss=0, failed=0, dead=0, bytes=526.3MiB
```

## 3. 决策与理由
- **`/handoff` 纳入姊妹仓 `../ala-mobile-paddock` 强制检查与同步提交** `[V]`——双仓同会话联动开发，跳过姊妹仓会导致线上已部署镜像与 Git 漂移；已写入 `CLAUDE.md` §Cross-session handoff。
- **后台 CDN 保活定案为 `cdn-smooth1`（0B HEAD 探活 + 冷热分层 IP-LRU 平滑轮转 + 死 VIP 冷却 + 凌晨静默）** `[V]`——取代旧 `l1full1` 重启 6.9 GB 猛扫与整点脉冲，详见 memory `livery-cdn-core-shield-architecture` 与 `docs/design/LIVERY_CDN_RESEARCH.md` §5。
- **前序已拍板决策（继承，详证见 `.handoffs/20261226182534-handoff.md` 与 `.handoffs/20261226174806-handoff.md`）** `[?]`：`LiveryUploadSlotLogic` 三层槽位严格分层遮盖与断网补传、主动空力一号黑 T / 二号黄 T、`unity_log_hook` 挂 `Application.HasLogCallback`/`CallLogCallback`、免配额 blobs 自愈、两阶段 `.stage` 复用、`Fix 7` Lv0 + `--injectdex`、`SelFlag=cn`、`ResilientHttp`、`GameMirror`、`DirectTAA v1`、`PADDOCK_VERSION_CODE = 200151`。

## 4. 失败的尝试 — 不要再试
- **在 `ala-mobile-tool` 执行 `/handoff` 时把 `../ala-mobile-paddock` 脏工作区当「跨会话未触碰改动」跳过且不核对 VPS 线上镜像** → 线上已跑 6 小时的 `paddock-api:2.0.0-cdn-smooth1` 连续 3 次 `/handoff` 漏提 `[X]`——已通过 `CLAUDE.md` 强制规则堵死。不要再试。
- **用户要求查看运行状况时只堆砌历史累计大盘、不按最近一次改动部署时间（`StartedAt`）切分观测窗口** → 冲淡改版验证重点、被用户直接纠正 `[X]`——详见 memory `post-deploy-status-window`。不要再试。
- **编辑页头盔车手下拉框穿透读取 `inherited` / `updateDraftSlotFlags` 不检查返回值且预传后不核对在途修改** → UI 假显示已选、锁死重选或断网丢失同步 `[?]`（继承，已修复于 `1.0.7 Fix 2`，见 memory `livery-upload-slot-layering-and-tcam`）。不要再试。
- **仅 hook `DebugLogHandler.Internal_Log` / `Internal_LogException` 捕获 Unity C# 异常** → 覆盖不全 `[?]`（继承，见 `docs/notes/UNITY_LOG_HOOK.md` §4）。不要再试。
- **增量更新循环就地 `copyLocal` 复用 `.aliv` / `syncPackMeta` 不验 `blobSha256` 覆写元数据** → 互换头盔双车手同盔或名盔反转 `[?]`（继承，见 memory `livery-swap-reuse-and-zero-quota-repair`）。不要再试。
- **R8 在 `transforms/.../runtime-runtime.jar:SlotTable.class` 报越界时仅清 `intermediates/dex/release`** → 仍复现 `[?]`（继承，见全局记忆 `gradle-r8-corrupted-transform-jar`）。不要再试。
- **前序死路（继承，详证见 `.handoffs/20261226182534-handoff.md` 与 `.handoffs/20261226025500-handoff.md`）** `[?]`：单传 `-l 0` 不传 `--injectdex`；强制 `.so` `STORED` 虚胖 53 MB；`x86_64` 模拟器直装 ARM64 游戏包；仅靠 `connectionPool.evictAll()` 救 HTTP/2 黑洞；历史 UI/构建/涂装/照相/TAA/NPatch 死路。不要再试。

## 5. 已知坑
- **历史镜像仓 `Xposed-Modules-Repo/tools.alamobile.mod` 旧版 `106300-1.0.6` 仍为 `Draft` 状态** `[V]`（本会话 `gh release view` 重探确认）。
- **`LiveryModerationScreen.kt`（L523、L1818）与 `LeaderboardScreen.kt`（L211）仍存在外层 `innerPadding.calculateTopPadding()`** `[?]`（继承）。
- **后端 `../ala-mobile-paddock/controller/livery_feedbacks.go` L271–290 `feedback-author` 仍放行“非原创 + 单一贡献者”** `[?]`（继承）。
- **200%（`4800×2160`）+ 游戏内开特效 + `DirectTAA v1` 叠加帧率跌至 `6.5–9.4 FPS`** `[?]`（继承）。
- **清数据后「密文已丢但索引还在」的旧记录无法恢复；`reconcileMissingBlobs` 异常时可能误删** `[?]`（继承）。

## 6. 下一步（有序）
1. 等待用户反馈 `1.0.7 Fix 2` 实机与玩家群使用情况，决定下一阶段任务。
2. 次日晨间（经过 `03:00–06:59 CST` 后）抽查 VPS `paddock-app-1` 日志，实证 `cdn-smooth1` 夜间静默窗口是否按预期工作。
3. 按用户排期处理 §5 遗留项（后端 `feedback-author` 校验收紧、顶栏 `innerPadding` 清理、镜像仓 `106300-1.0.6` Draft 处理）或 `OPD2413` 平板装机。

## 7. 留给用户的开放问题
- §5 遗留项（后端 `feedback-author` 校验收紧、顶栏 `innerPadding` 清理、镜像仓 `106300-1.0.6` Draft）及 `OPD2413` 平板装机是否安排在后续会话处理？
