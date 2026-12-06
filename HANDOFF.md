# HANDOFF — 读全文再开始干活

生成时间: 2026-12-06T17:59:26+08:00 · Git HEAD（参考最近提交）: `b2bcb01`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `b2bcb01`（工作切片 `5a8c698` · `ae121f9` · `cdc890a` → 固化切片 `b2bcb01`；上一归档 `.handoffs/20261206175926-handoff.md`）[V]
- 漂移检查: `git rev-parse --short HEAD~1` 是否仍 = `b2bcb01`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §4 与 §5
- 先读: [CLAUDE.md](CLAUDE.md)、[TECHNICAL_ANALYSIS.md](docs/TECHNICAL_ANALYSIS.md)、[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)、`../ala-mobile-paddock/HANDOFF.md`

## 1. 当前目标
已完成 `1.0.6 Beta 1 (106210)` 的核心闭环：修复游戏运行中切换涂装不能实时生效的缺陷、统一涂装审核列表卡片与预览页「简介：」文案、完成云端与双端本地涂装市场重置回初始空态，并输出 QQ 群纯文本内测公告（`docs/BETA_ANNOUNCEMENT.md`）；下一步收集 `1.0.6 Beta 1` 群内测反馈，待用户决定是否同步修复姐妹仓 `../ala-mobile-paddock` 服务端 SQL 排序及后续发版时机。

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片** 已提交并推送 `origin/main`：
  - `5a8c698`：`Native` 与模块跨进程实时切换涂装（`LIVERY_UPDATE` 定向广播 + `InputManager_Base.OnApplicationFocus` `st_ino` 复检 + `UnityMain` `EventSystem.Update` 调度 7 类场景组件；清空 `raceLiveryCustomizer` `_MainTex1`/`_BumpMap1`；`carModifier.Start`/`OnDestroy` 固定并还原原厂头盔快照）。
  - `ae121f9`：修正 [LiveryModerationScreen.kt](app/src/main/kotlin/tools/alamobile/mod/ui/screen/livery/LiveryModerationScreen.kt) L567 与 L1502 两处遗留 `描述：` 为 `简介：`。
  - `cdc890a`：同步更新 [build.gradle.kts](app/build.gradle.kts) 与 [module.prop](app/src/main/resources/META-INF/xposed/module.prop) 版本为 `1.0.6 Beta 1`（`106210`）。
- [V] **固化切片** `b2bcb01` 已提交并推送 `origin/main`：新增 [TECHNICAL_ANALYSIS.md](docs/TECHNICAL_ANALYSIS.md) §6 与附录 I/J，更新 [LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md)、[docs/README.md](docs/README.md)、[CLAUDE.md](CLAUDE.md) 涂装节，并更新项目记忆 `livery-dual-path-aliv-and-local.md`（`MEMORY.md` 148 行 / 25,229 B < 25 KiB）。
- [V] **生产市场与本地测试设备恢复初始空态**：
  - `paddock` VPS 停 `app` 后事务清空 8 张涂装业务与账本表（含 `user_livery_quota_usage` 与 `user_livery_sponsor_grants`，清后均 `0` 行），完整保留 `1250` 条 `livery_gp_catalog`、`10` 名 `is_livery_moderator` 及 `configs`；R2 `alamobile-liveries` 清理 `46` 个对象（余 `0`），Garage `avatars` 清理 `42` 个 `liveries/*`（余 `0`，保留 `445` 个非涂装对象）；`paddock-app-1` 重启监听 `0.0.0.0:8080`。
  - **一加平板 2 Pro** 与 **魅族 20** 已删除 `/sdcard/Android/media/com.Takotsubo.AlamobileFormula/liveries` 及 `/data/data/tools.alamobile.mod/` 涂装缓存/配置，保留登录态与模块基础配置；[BETA_ANNOUNCEMENT.md](docs/BETA_ANNOUNCEMENT.md) 已生成（8 行纯文本，gitignored）。
- **工作区**：除待随本次交接提交的 `.handoffs/20261206175926-handoff.md` 与本 `HANDOFF.md` 外干净。

### 测试/build 与双端安装输出（代码定稿 `cdc890a` 后真实执行，exit 0；此后 `b2bcb01` 仅改文档）
```text
$ ./gradlew :app:test :app:lint :app:assembleRelease --console=plain
BUILD SUCCESSFUL in 5m 45s (tests=11, skipped=0, failures=0, errors=0; lint passed, 0 unbaselined errors)

$ aapt2 dump badging app/build/outputs/apk/release/app-release.apk
-> package: name='tools.alamobile.mod' versionCode='106210' versionName='1.0.6 Beta 1'

$ nm -D / strings libala-core.so; grep -a classes*.dex
-> livery_notify_live_update, NotifyLiveryLiveUpdate, _MainTex1, _BumpMap1, carModStart, tools.alamobile.mod.LIVERY_UPDATE, 简介：

$ timeout 30 adb -s e98a35cb / 192.168.50.142:5555 install --no-streaming -r "...\app-release.apk" </dev/null
-> 一加平板 2 Pro: Success (0.547s) | 魅族 20: Success (0.498s); 用户确认 ok
```

## 3. 决策与理由
- **广播 + 切前台 `st_ino` + `EventSystem.Update` 调度 `[V]`**——避免 `UnityMain` 周期性 `stat` `/sdcard` FUSE 掉帧，同时解决同秒同长度原子覆盖漏刷新（详见 [TECHNICAL_ANALYSIS.md](docs/TECHNICAL_ANALYSIS.md) §6、[LIVERY_DESIGN.md](docs/design/LIVERY_DESIGN.md) §2 与 memory `livery-dual-path-aliv-and-local`）。
- **清零涂装业务与账本（含 `user_livery_sponsor_grants`），保留 `10` 审核员、`1250` 官方赛历与 `configs` `[V]`**——按用户逐项确认结果执行，恢复可立即内测且不丢审核队伍与存储凭据。

## 4. 失败的尝试 — 不要再试
- 赛中刷新只清 `_MainTex`、或在 `carModifier.Start` 替换头盔后直接清 `switchHelmet` 而不还原快照 [X]——实际着色器槽位是 `_MainTex1`/`_BumpMap1`，原厂头盔资产在替换后被丢弃。不要再试。
- hook 仅 20 字节的 `EventSystem.OnApplicationFocus`（`0x3563C34`）或在 `UnityMain` 每帧轮询 FUSE `stat()` [X]——改用 `InputManager_Base.OnApplicationFocus`（`0x2C70F88`）。不要再试。
- 只按旧中文词搜索重命名 UI 文案而漏查 `.description` 全部展示点 [X]——导致 `LiveryModerationScreen.kt` 长期遗留 `"描述："`。不要再试。
- （继承自 `.handoffs/20261206175926-handoff.md` §4，未在本会话复测均标 `[?]`，已证伪维持 `[X]`）：
  - `NavEntry` 局部 `remember`/无条件回顶 [X] / 裸 `widthDp >= 600f` 判平板 [X] / 操作弹窗塞目标信息或裸 PG `(claimed_by = $1) DESC` 或不清锚点置顶 [X] / 仅长文本加 `weight` [X] / 预热 1–2 VIP [X] / `MarkCDNKeysWarmingPending` 导流 VPS [X] / `3.5s/200KBps` 过紧兜底 [X] / 往 git 写生产 IP [X] / DEX 放 `.aliv` 密钥 [X] / `BasicComponent(title=...)` 无省略 [X] / `Navigator.setResult` 再 `pop` [X] / `NPatch-Remote-API` [X]；`LANCZOS` 量化 / `schedule(360)` / WSL2 `adb` 省 `</dev/null` / Linux 跑 `Il2CppDumper` / `SetActive(false)` / `LoadSequence` 单点挡 8.1.0 DLC / `MobileDriverDetail` 限版本号 [?]。不要再试。

## 5. 已知坑
- ⚠️ **`../ala-mobile-paddock` 服务端审核/反馈队列 SQL 仍含 `ORDER BY (claimed_by = $1) DESC` `NULLS FIRST` 隐患** [?]：`controller/mobile_liveries.go` 与 `controller/livery_feedbacks.go` 在 `claimed_by IS NULL` 时三值逻辑求值为 `NULL` 排在 `TRUE` 前；客户端已兜底，服务端尚未改代码与部署。
- ⚠️ **EdgeOne 免费版长期风控与 `43.174.*` Anycast 稳定性** [?]；以及清空 R2 后若有人仍持旧直链 URL，在 CDN TTL 过期前边缘节点可能短期仍有残影（新市场清单已空）。
- ⚠️ **继承未闭环项 [?]**：内置免管理器 NPatch 三个异常分支；`New Layout2..3`、2026 空力车 `OdometerClusterActiveAero` 与多人 `CarSync` 动态箭头；[README.md](README.md) 仍停在 `1.0.5`（等 `1.0.6` 正式发版时全量更新）；8.1.0 其余 3 条 DLC 赛道重开与弱网 10s 超时；HEIC 等冷门格式低版本 Android 兼容性；一加平板 2 Pro 与魅族 20 若尚存后台存活进程需手动划掉重开清内存缓存。

## 6. 下一步（有序）
1. 收集 `1.0.6 Beta 1`（`docs/BETA_ANNOUNCEMENT.md`）群内测真实路跑与涂装上传/审核/实时切换反馈，排查新上报问题。
2. 确认用户是否需要同步修复 `../ala-mobile-paddock` 审核/反馈列表 SQL `COALESCE(claimed_by = $1, false) DESC` 并测试部署。
3. 待用户拍板正式发布 `1.0.6` 时，核清剩余 `[?]` 项并按 `release` skill 与 [README.md](README.md) 流程执行。

## 7. 留给用户的开放问题
- 是否需要顺手修复姐妹仓 `../ala-mobile-paddock` 的审核与反馈排队 SQL `NULLS FIRST` 并部署上线，还是先观察 `1.0.6 Beta 1` 内测反馈？
