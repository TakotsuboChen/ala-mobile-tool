# HANDOFF — 读全文再开始干活

生成时间: 2026-12-02T21:30:00+08:00 · Git HEAD（参考最近提交）: `e20f0c6`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` @ `e20f0c6`（2026-12-02；工作切片 `4469416`、固化切片 `e20f0c6`、上一归档 `.handoffs/20261202212955-handoff.md`）
- 漂移检查: `git rev-parse --short HEAD~1` 是否仍 = `e20f0c6`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §4 与 §5
- 先读: [CLAUDE.md](CLAUDE.md)（按需读行段）、[BUILTIN_NPATCH_DESIGN.md](docs/design/BUILTIN_NPATCH_DESIGN.md)、[coex-apk-builder](.claude/skills/coex-apk-builder/SKILL.md)

## 1. 当前目标
完成 `Ala Mobile Pro` 单轨「内置免管理器 `NPatch 875`」定制框架（`references/NPatch` `builtin-alamobile`）、`8.1.0 Fix 1.apk`（`Takotsubo.jks` 直签成品）与模块 `1.0.6 Alpha 1 (106110)` 单轨重构，在 `MEIZU_20` 完成全链路实机验证并将架构、Skill 与记忆固化同步推送。**已全部完成并通过验收。**

## 2. 已验证状态 — 工作实际停在哪
- **实际工作与设计文档切片** [V]：`4469416`（`feat(npatch)!: 单轨切换至内置免管理器 NPatch 875 框架并升级 1.0.6 Alpha 1`）已推送 `origin/main`（23 files，含模块代码单轨重构、`1.0.6 Alpha 1 / 106110` 升版、`docs/design/BUILTIN_NPATCH_DESIGN.md`、`docs/README.md` 及两篇 NPatch 笔记现状注记）。
- **定制框架与游戏成品（仓库外，已忽略）** [V]：`references/NPatch` 切至本地分支 `builtin-alamobile`，借助已安装的 SDK `cmake;3.31.6` 编出 `jar-v1.1.0-875-release.jar`，通过 `--builtin-external -l 3` + `.tools/mt2-keys/Takotsubo.jks` 产成并验证 `安装包/Ala Mobile Pro 8.1.0 Fix 1.apk`（`686,558,776 B`，指纹 `b3720382...3a57`）。
- **模块构建、产物实证与实机全链路验收** [V]：模块 `app-release.apk`（`11,441,619 B`，`CN=AlaMobileTool`，`1.0.6 Alpha 1 / 106110`）通过 `:app:lint`（0 新增 error）与 R8 构建，安装至 `MEIZU_20`（`192.168.50.142:5555`）后覆盖 `1.0.6 Alpha 1` 并实测游戏侧三份日志（`npatch/log/20261202.log`、`ala_tool.log`、`ala_tool_native.log`）与模块侧 `/data/data/tools.alamobile.mod/files/ala_tool.log` 全部正常、零崩溃。
- **持久规范与记忆固化切片** [V]：`e20f0c6` 已推送 `origin/main`（`CLAUDE.md`、`.claude/skills/coex-apk-builder/{SKILL.md,references/details-and-templates.md}`）；同步更新 `npatch-workflow-and-signing`、`npatch-version-gate-independent-dimension`、`npatch-config-sync` 三条项目记忆，并将 [MEMORY.md](~/.claude/projects/-home-takotsubo-projects-ala-mobile-tool/memory/MEMORY.md) 压缩至 `143 行 / 24,889 B`（**原超 25 KB 已知坑已解决**）。按测试版约定保留 `README.md` 不动。
- **工作区**：除待随步骤 7 单独提交的归档 `.handoffs/20261202212955-handoff.md` 与本 `HANDOFF.md` 外干净。

### 测试/build 与产物实证输出（代码定稿后运行，含退出码）
```text
$ ./gradlew :app:lint :app:assembleRelease -x :app:lintVitalAnalyzeRelease -x :app:lintVitalRelease
Command exited with code 0.
> Task :app:lintReportDebug
Lint found 62 warnings, 4 hints (and 2 errors and 14 warnings filtered by baseline lint-baseline.xml)
BUILD SUCCESSFUL in 2m 31s (78 actionable tasks: 37 executed, 41 up-to-date)

$ aapt2 dump badging app/build/outputs/apk/release/app-release.apk | head -n 1
package: name='tools.alamobile.mod' versionCode='106110' versionName='1.0.6 Alpha 1' ...
$ adb -s 192.168.50.142:5555 install -r --no-streaming ... -> Success (0.411s; versionCode=106110)
```

## 3. 决策与理由
- **单轨切换游戏内置免管理器定制 `NPatch 875`（`--builtin-external -l 3`）+ 独立模块 APK** [V]——零手动操作淘汰外置 `top.nkbe.npatch`/作用域/LSPosed，保留 12 MB OTA 更新且严格隔离 GPL-3.0 与 Apache-2.0（详见 [BUILTIN_NPATCH_DESIGN.md](docs/design/BUILTIN_NPATCH_DESIGN.md) §1、§4）。
- **升级 `8.1.0 Fix 1`（`SUPPORTED_COEX_FIX = 1`）+ 本地直签 `Takotsubo.jks`** [V]——拉取 `.tools/mt2-keys/Takotsubo.jks`（gitignored，绝不写入密码）直接终签，覆盖升级保留存档与围场 auth；同时 `ConfigProvider` 改 `${applicationId}.config` 搭配底包 `<queries>` 实现正式版/`.dev` 共存与直通。
- **概览页去 `NPatchCapsule` 保绿卡自动激活、测试版不动 `README.md`** [V]——通过 `GameVersionChecker.isBuiltinNPatchGameInstalled` 与 `PackageManager.GET_META_DATA` 自动检测免确认激活；`1.0.6 Alpha 1` 仅内测不改对外 README。

## 4. 失败的尝试 — 不要再试
- 仅接入 `NPatch-Remote-API`（v1.0.1）实现免配置 → 不能免装管理器且硬编码 `MIN_MANAGER_VERSION = 10700` 必抛 `IncompatibleManagerException` [V]——详见 `BUILTIN_NPATCH_DESIGN.md` §2.3/§4。不要再试。
- 用 SDK `cmake/3.22.1` 降版本号编译 `references/NPatch` → configure/编译失败 [V]——`lsplant` 与 `dex_builder` 依赖 C++20 `CXX_MODULES`，强制要求 `CMake >= 3.28`（已装 `cmake;3.31.6` 解决）。不要再试。
- 浅克隆 `references/NPatch`（缺嵌套子模块）或硬编码 `"BKS"` 解析 `Takotsubo.jks` → 构建/签名报错 [V]——须 `--recursive` 拉子模块，且 `NPatch.loadCustomKey` 需按 `JKS -> PKCS12 -> BKS` 自动探测。不要再试。
- 原生 `--embed` 打入底包或静态嵌 `:patch` 进模块 APK → 锁死独立 OTA 更新且存在 GPL-3.0 传染风险 [X]——用户裁决否决。不要再试。
- （继承自 `.handoffs/20261202212955-handoff.md`，未在本会话复测均标 `[?]`）：
  - 对相机变焦/视角/位移设窄限幅 [?]；仅查静态场景树白名单隐近车箭头 [?]；并存踏板派发整帧 `ACTION_CANCEL` 或 `UnityPy` 单用 `path_id` [?]；拦截 `get_fieldOfView` / `SurfaceView` 缩放 / `SetActive(false)` / 只隐 `TrackMap` / 1 参 `GetComponent` [?]（详见 `docs/notes/HUD_HIDE_NOTES.md` §4）。不要再试。
  - `schedule(DurationSeconds=360)` 盲等 CI [?]；超长图用 `LANCZOS` 量化 [?]；硬编码 4 条 DLC 白名单 / 删重开护栏开关解耦 / 手写帧数等 `LoadYourAsyncScene` [?]；WSL2 `adb` 省 `</dev/null` 或 `install` 省 `--no-streaming` + `wslpath -w`（本会话实测遵规全过 [V]）；`PaddockGuide` 只改单节 / `tc_off && abs_off` 判金标 / `MobileDriverDetail` 限版本号 / `buildIndex`/`GetGPIndex` 判 8.1.0 / `LoadSequence` 单点挡 8.1.0 DLC / hook `set_CatalogRequestsTimeout` / Linux 跑 `Il2CppDumper` [?]。不要再试。

## 5. 已知坑
- 内置免管理器 NPatch 的三个异常/分支场景（无模块 `2500ms` 延迟引导 Toast、假签名拒绝拦截、仅装 `.dev` 模块兜底切换）尚未专门真机触发 [?]。
- `New Layout2` / `New Layout3`、2026 空力车 `OdometerClusterActiveAero` 及多人 `CarSync` 动态直挂箭头的隐藏与三击效果待真机覆盖 [?]。
- [README.md](README.md) 当前故意保留 `1.0.5` 与旧单页 UI 动图 `docs/images/settings-ui.gif`（守 `test-builds-not-public` 不在 Alpha 测试期更新对外文档），待 `1.0.6` 正式发版时一并更新徽章、单轨安装教程与新版动图 [?]。
- `8.1.0` 其余 3 条 DLC 赛道（`Singapore`、`NewMelbourne`、`BarcellonaNew`）暂停重开、弱网 10s 超时、`LAPscene` 识别及 `1.0.6` 全页 UI 走查待覆盖 [?]；其余历史项见 `.handoffs/20261117152346-handoff.md` 与 `../ala-mobile-paddock/HANDOFF.md` [?]。

## 6. 下一步（有序）
1. 后续如用户决定专项验证分支边界，可在授权下补测：缺模块延迟 Toast / 假签名拒绝 / `.dev` 兜底、`New Layout2..3`、2026 空力车、多人 `CarSync` 与其余 DLC 赛道。
2. 待用户决定公开发布 `1.0.6` 正式版时，执行全页 UI 走查、补录新版四页动图并同步更新 `README.md` 版本徽章与单轨免配置安装教程。

## 7. 留给用户的开放问题
- 是否需要专门安排一轮异常分支测试（卸载模块观察开屏引导 Toast / 验证 `.dev` 变体自动兜底）？
- 正式发布 `1.0.6` 前，是否计划补录新版四页界面动图并一并改写 `README.md` 的安装指南？
