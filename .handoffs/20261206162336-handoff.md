# HANDOFF — 读全文再开始干活

生成时间: 2026-12-06T04:32:37+08:00 · Git HEAD（参考最近提交）: `783a521`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `783a521`（工作切片 `4c66a90` → 固化切片 `783a521`；上一归档 `.handoffs/20261206043237-handoff.md`；联动姐妹仓 `../ala-mobile-paddock` `b506a20` → `9e13ecd` → `063c763`）[V]
- 漂移检查: `git rev-parse --short HEAD~1` 是否仍 = `783a521`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §4 与 §5
- 先读: [CLAUDE.md](CLAUDE.md)、[LIVERY_CDN_RESEARCH.md](docs/design/LIVERY_CDN_RESEARCH.md)、[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)、`../ala-mobile-paddock/HANDOFF.md`

## 1. 当前目标
在 `1.0.6 Alpha 1 (106110)` + 姐妹仓 `2.0.0`（线上 `paddock-api:2.0.0-liveries16`）下完成涂装全链路性能与零回源成本重构：**上传暂存留国内本地 + 审批 16 并发 Fail-Closed 写 R2 并重叠预热 EdgeOne Core Shield + `t=0s` 三网直连 EdgeOne（零主流量进 VPS）+ 6 并发下载与 `5s / 100 KB/s` `?proxy=1` 有界 `3 GiB` 热备兜底**；已完成代码、线上压测、Release 构建、DEX 验证与 `MEIZU_20` 装机。

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片** `4c66a90`（`LiveryClient.kt` `6` 并发 `.aliv` 下载与 `5s / 100 KB/s` 慢速 `?proxy=1` 兜底、`LiveryUploadScreen.kt` `Semaphore(5)` 并发上传与 `lastSyncedMetaSignature` 去重、`LiveryPngProcessor.kt`、`Livery{Components,Detail,Downloads,Edit,Main}Screen.kt`、`LiveryOptimizationTest.kt`）已推送 `origin/main`。
- [V] **固化切片** `783a521`（[LIVERY_CDN_RESEARCH.md](docs/design/LIVERY_CDN_RESEARCH.md)、[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)、[docs/README.md](docs/README.md)、[CLAUDE.md](CLAUDE.md)）已推送 `origin/main`；同步写入项目记忆 `livery-cdn-core-shield-architecture`（`MEMORY.md` 146 行 / 24,962 B）。
- [V] **姐妹仓与线上环境**：`../ala-mobile-paddock` 已推送 `b506a20`、`9e13ecd`、`063c763`；线上运行 `paddock-api:2.0.0-liveries16`，`11` 项涂装与 `4` 套装均已迁入 R2 + EdgeOne，真链压测后已清净测试数据并核对库计数回归基线。
- [V] **构建、Lint、DEX 与实机安装**：`:app:test`（`7/7` 通过）、`:app:lint` 与 `:app:assembleRelease` 通过，`app-release.apk`（`12M`、`106110`）经 `aapt2`/`dexdump` 实证并装入 `MEIZU_20`（`192.168.50.123:5555`）。
- **工作区**：除待随交接提交的 `.handoffs/20261206043237-handoff.md` 与本 `HANDOFF.md` 外干净（仅保留 `.gitignore` 忽略的 `docs/BETA_ANNOUNCEMENT.md`）。

### 测试/build 与真链实测输出（本轮代码定稿后运行，exit 0）
```text
$ ./gradlew :app:test :app:lint :app:assembleRelease --console=plain   # warm daemon 1050532
BUILD SUCCESSFUL in 4m 36s (7/7 LiveryOptimizationTest passed, 0 failed, 0 skipped; lint passed)

$ aapt2 dump badging app/build/outputs/apk/release/app-release.apk -> versionCode='106110' versionName='1.0.6 Alpha 1'
$ dexdump classes.dex (downloadBinary$app) -> const-wide/16 #5000 (#1388), const-wide/32 #100000 (#186a0)

$ timeout 30 adb -s 192.168.50.123:5555 install --no-streaming -r "$(wslpath -w app/build/outputs/apk/release/app-release.apk)" </dev/null
12379402 bytes in 0.489s (24.1 MB/s) -> Performing Push Install -> Success

Live E2E (8-slot 11.05 MiB + 2 proofs on liveries16): Upload 5-way 1.464s (7.54 MiB/s) | Approve 9.550s
t=0s CDN: Default HIT 0.255s | SH-CM HIT 0.363s | GZ-CM HIT 0.427s | BJ-CU MISS 2.877s (<5s guard) | 6-way 10.40 MiB 1.134s (0 VPS blob hits)
```

## 3. 决策与理由
- **R2 模式下永不门控 CDN URL + `Approve` 重叠预热 Core Shield** [V] —— 见 memory `livery-cdn-core-shield-architecture` 与 [LIVERY_CDN_RESEARCH.md](docs/design/LIVERY_CDN_RESEARCH.md)：提前用 `1~2` 个电信核心 VIP 点亮 EdgeOne 共享上层缓存后再 `tx.Commit()`，既保 `t=0s` 高命中又绝不把首发下载流量引到 `~54 Mbps` 的 VPS。
- **放宽客户端 CDN 卡顿兜底至 `5s / 100 KB/s`（预览 `4s`）+ `3 GiB` 本地热备仅作 `?proxy=1` 逃生** [V] —— 防止偶发 ~3s 合法冷节点 `MISS` 误切回 VPS；断流时单端改读本地热备不打美西源站。

## 4. 失败的尝试 — 不要再试
- 用 `MarkCDNKeysWarmingPending` 在预热完成前屏蔽 `cdn_url`、把刚上架流量暂导回 VPS → 并发下载直接挤压 54 Mbps VPS 出口带宽 [X]——改用 `CoreShieldWarmSession` 与 R2 PUT 重叠预热 + 无门控直连 CDN。不要再试。
- 把客户端 CDN 慢速回退设为 `3.5s / 200 KB/s` → 正常冷门边缘 ~2.9–3.3s `MISS` 易误触发 `?proxy=1` [V]——已放宽至 `5_000 ms / 100 KB/s`（预览 `4_000 ms`）。不要再试。
- 往已提交 git 的设计文档写入生产 VPS IP 或容器代理地址 → 安全审计拦截 [V]——一律脱敏为域名/逻辑角色名。不要再试。
- （继承自 `.handoffs/20261206043237-handoff.md` §4，未在本会话复测均标 `[?]`，已证伪维持 `[X]`）：
  - `BasicComponent(title=...)` 无省略 / `Navigator.setResult` 再 `pop` / 明文或 DEX 放 `.aliv` 密钥 [X]；`NPatch-Remote-API` / `cmake/3.22.1` / `--embed` [X] / `LANCZOS` 量化 / `schedule(360)` / WSL2 `adb` 省 `</dev/null` / Linux 跑 `Il2CppDumper` / `SetActive(false)` / `LoadSequence` 单点挡 8.1.0 DLC / `MobileDriverDetail` 限版本号 [?]。不要再试。

## 5. 已知坑
- ⚠️ **EdgeOne 免费版高比例图片/`.aliv` 长期风控阈值与 `MEIZU_20` 刚装包实机全流程操作待用户确认** [?]：服务端真链压测已验证全链路指标，刚刚完成 `MEIZU_20` 装机但尚未听取用户在手机界面实际上传/审核/即刻下载的手感反馈；长期数百 GB 流量下 EdgeOne 风控策略需线上持续观察。
- ⚠️ **继承未闭环项 [?]**：内置免管理器 NPatch 三个异常分支；`New Layout2..3`、2026 空力车 `OdometerClusterActiveAero` 与多人 `CarSync` 动态箭头；[README.md](README.md) 仍停在 `1.0.5`（等 `1.0.6` 正式发版时全量更新）；8.1.0 其余 3 条 DLC 赛道重开与弱网 10s 超时；HEIC 等冷门图格式在低于 API 28 的兼容性。

## 6. 下一步（有序）
1. 等待用户在已装好最新版 Release APK 的 `MEIZU_20` 上实际点击体验「上传大图/审核图 → 审核通过 → `t=0s` 即刻下载 → 进游戏应用」，依据反馈处理任何 UI 或边界体感微调。
2. 线上试跑期间留意 EdgeOne 免费版是否存在降速或 429 风控；若需启用冷备加速域，在 `../ala-mobile-paddock` 后台 `/system-settings/livery-storage` 切换 `livery_public_base` / `livery_blob_public_base`（无需发新版客户端）。
3. 待用户后续决定面向正式发布 `1.0.6` 时，补齐剩余待验证项并按 `release` 与 [README.md](README.md) 规范准备发版。

## 7. 留给用户的开放问题
- 刚刚装入 `MEIZU_20` 的 Release 包，在真实使用「上传选图/审核看图/审批上架后秒点下载」时手感与加载速度是否已完全达到预期？
- 备用加速域（`livery-bak.takotsubo.cloud`）后续是否需要现在就接入一套商业 CDN / 多吉云冷备配置，还是等有需求时再配？
