# HANDOFF — 读全文再开始干活

生成时间: 2026-12-16T11:40:21+08:00 · Git HEAD（参考最近提交）: `c6daa6e`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `c6daa6e`（工作切片 `a88a0b6` → 固化切片 `c6daa6e`；上一归档 [.handoffs/20261216114021-handoff.md](.handoffs/20261216114021-handoff.md)；联动服务端 `../ala-mobile-paddock` 干净无改动停在 `62a199b`）[V]
- 漂移检查: `git rev-parse --short HEAD~1` 是否仍 = `c6daa6e`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §2、§4 与 §5
- 先读: [CLAUDE.md](CLAUDE.md)、[ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md)、[DLC_GUARD_NOTES.md](docs/notes/DLC_GUARD_NOTES.md)、[TECHNICAL_ANALYSIS.md](docs/TECHNICAL_ANALYSIS.md)

## 1. 当前目标
已完成「真实 F1 引擎声浪」全链路重构（独立 48 kHz 立体声 `AAudio` 直出、外置 `Ala Mobile Pro 8.1.0 Fix 2` 的无损 `111.17 MiB / 248 stems` `AENG v3` 声库 + `mmap` 零拷贝、`8` 锚点 `0.44*dr` 宽交叉窗、`28 ms` 错峰降挡回火、原生风噪静音）及官方 `8.1.0 Beta 2`（`200153`）全模块适配（保留模块版本 `1.0.6 Beta 1 / 106210`、共存显示版本 `8.1.0 Fix 2`、围场赛季 `200151`，退役旧 DLC 重开双 hook）；双 APK 已于 `2026-12-13` 装入 `MEIZU_20`，**待用户实机试驾反馈验收**。

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片** `a88a0b6` 已提交并同步 `origin/main`：
  - 真实 F1 引擎声浪：[aaudio_output.c](native/src/aaudio_output.c)、[engine_sound_hook.c](native/src/engine_sound_hook.c)、[fmod_bank_loader.c](native/src/fmod_bank_loader.c)、[stb_vorbis.c](native/third_party/stb_vorbis.c)、[EngineSoundBankLoader.kt](app/src/main/kotlin/tools/alamobile/mod/EngineSoundBankLoader.kt)、[build_real_f1_banks.py](scripts/build_real_f1_banks.py)、[fsb5_vorbis_setups.zbin](app/src/main/assets/fsb5_vorbis_setups.zbin)、[EngineSoundAssetAndConfigTest.kt](app/src/test/kotlin/tools/alamobile/mod/EngineSoundAssetAndConfigTest.kt) 及开关/UI/图标/配置联动。
  - `8.1.0 Beta 2 (200153)` 适配与清理：[OffsetTable.kt](app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt)、[VersionGate.kt](app/src/main/kotlin/tools/alamobile/mod/util/VersionGate.kt)、[ForceUpdateGate.kt](app/src/main/kotlin/tools/alamobile/mod/update/ForceUpdateGate.kt)、[drs_hook.c](native/src/drs_hook.c)（`0x4E4`）、[hud_hide_hook.c](native/src/hud_hide_hook.c)、[steer_limit_hook.c](native/src/steer_limit_hook.c)（3s 限频）、[dlc_guard_hook.c](native/src/dlc_guard_hook.c)（移除重开双 hook）、[.gitignore](.gitignore)（忽略 `__pycache__`/`*.pyc`）。
- [V] **固化切片** `c6daa6e` 已提交并推送 `origin/main`：更新 [CLAUDE.md](CLAUDE.md)、[docs/README.md](docs/README.md)、[TECHNICAL_ANALYSIS.md](docs/TECHNICAL_ANALYSIS.md)、[DLC_GUARD_NOTES.md](docs/notes/DLC_GUARD_NOTES.md)、[ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md)；同步写入项目记忆 `real-f1-engine-sound-architecture`（新建）、`dlc-restart-canstreamed-race`（更新）、`docs-routing-rule`（更新）。
- [V] **本地构建与离线产物快照**：`app-release.apk` `12,831,482 B`、`安装包/Ala Mobile Pro 8.1.0 Fix 2.apk` `807,657,085 B`（用户自建 `200153` + `Stored 0%` `assets/f1_pu_banks.aeng`）、`build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng` `116,573,554 B`。
- [?] **实机与真机运行时状态**：压缩前记录显示 `2026-12-13` 已将 `app-release.apk` 与 `807,657,085 B` Beta 2 共存包覆盖装入 `MEIZU_20`（`192.168.50.142:5555`），**本次交接遵守设备红线未调用 `adb` 复核**，且 **游戏内真实驾驶/声浪/Beta 2 DLC 重开尚未实机验收**；一加平板 2 Pro（`e98a35cb`）未触碰。
- **工作区**：除归档 `.handoffs/20261216114021-handoff.md` 与本 `HANDOFF.md` 外干净。

### 测试/build 输出（本次交接全新 shell 执行，exit 0）
```text
$ rm -rf scripts/__pycache__ && ./gradlew --stop && ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --console=plain && ./gradlew --stop
-> BUILD SUCCESSFUL in 16s (86 actionable tasks: 4 executed, 1 from cache, 81 up-to-date)
-> testDebugUnitTest (FROM-CACHE XML): EngineSoundAssetAndConfigTest tests=4 skipped=0 failures=0 errors=0; LiveryOptimizationTest tests=12 skipped=0 failures=0 errors=0
```

## 3. 决策与理由
- **独立 `AAudio` 48 kHz 直出旁路 Unity FMOD 混音 `[V]`**——Unity `OnAudioFilterRead` 实测叠加失真与爆音；独立流专注实时 DSP 并在硬件 4 次失败后兜底回落（见 memory `real-f1-engine-sound-architecture`）。
- **无损 `48 kHz PCM1/PCM2` 外置共存包 `Stored 0%` + `mmap` `[V]`**——`111.17 MiB / 248 stems` 不膨胀模块包体且绕开 Vorbis 高压缩损音质。
- **`8` 锚点 `0.44*dr` 宽窗 + `ON/OFF` 相位锁相 + `28 ms` 错峰回火 + `WindSoundUpdate` 静音 `[V]`**——消除“哆来咪”台阶、低转 1.2s 梳状喘振、换挡回火碰撞爆音及游戏风噪（详见 [ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md)）。
- **解耦偏移键（`200153`）与围场赛季键（`PADDOCK_VERSION_CODE = 200151`），保持 `SUPPORTED_COEX_FIX = 2` `[V]`**——不因 Beta 小版本拆散 `8.1.0` 榜单。
- **退役 DLC 赛道暂停重开双 hook、保留开屏目录超时护栏 `[V]`**——Beta 2 已用 `loaderHandler.IsBuiltInScene` (`0x18072E8`) 修复重开竞态，但 `settings.json` `m_CatalogRequestsTimeout = 0` 仍未改（见 memory `dlc-restart-canstreamed-race`）。

## 4. 失败的尝试 — 不要再试
- 复用 Unity `OnAudioFilterRead` 混音 / `tanh` 软削波 / 多总线宽叠 / `500 RPM` 窄窗 / 未锁相 `ON-OFF` 克隆 / 同帧 `gear_down`+`backfire` / 读废字段 `idt+0x80` 或 `idt+0xB8` (`>20 m/s` 每帧清零) [X]——导致失真、哆来咪跳变、1.2s 喘振、过爆及虚假锁死，详见 [ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md) §4。不要再试。
- 纯公式正弦合成 / 声库塞进模块 APK / `2.5s -q 6.0` 强压 / `AudioSource` 3D+Haas 滤波 / `*redline*` 按名一刀切 / 不经逆向拿口头转速做映射 [X]——已全部否决并替代。不要再试。
- 在 Beta 2 (`200153`) 中继续查找或 hook `Application.CanStreamedLevelBeLoaded` [X]——官方已从 `libil2cpp.so` 删除该函数。不要再试。
- 跑 `Il2CppDumper` 时在 `set DOTNET_ROLL_FORWARD=Major &&` 末尾留空格或直指 WSL UNC 路径 [X]——会触发 runtimeconfig 报错；须拷至 `C:\Temp\...` 且紧接 `&&`。不要再试。
- （继承自 [.handoffs/20261216114021-handoff.md](.handoffs/20261216114021-handoff.md) §4，未在本会话复测维持原标 `[?]` / `[X]`）：
  - `popupHost = { }` 页面正文传 `renderInRootScaffold = false` [X] / `adb` 未指定设备顺延装平板 [X] / 清 `_MainTex` 不清 `_MainTex1`/`_BumpMap1` 或不保原厂头盔快照 [X] / hook `EventSystem.OnApplicationFocus` 或每帧 `stat` [X] / 改文案漏 `LiveryModerationScreen` [X] / `NavEntry` 局部 `remember`/无条件回顶 [X] / 裸 `widthDp >= 600f` 判平板 [X] / 弹窗塞目标信息或裸 PG `(claimed_by = $1) DESC` [X] / 仅长文本加 `weight` [X] / 预热 1–2 VIP 或导流 VPS 或 `3.5s/200KBps` 兜底 [X] / git 写生产 IP 或 DEX 放 `.aliv` 密钥 [X] / `BasicComponent` 无省略 / `setResult` 再 `pop` / `NPatch-Remote-API` [X]；`LANCZOS` / `schedule(360)` / 省 `</dev/null` / Linux 跑 Dumper / `SetActive(false)` / `LoadSequence` 单点挡 8.1.0 DLC / `MobileDriverDetail` 限版本号 [?]。不要再试。

## 5. 已知坑
- ⚠️ **`8.1.0 Beta 2 (200153)` + `AAudio` 无损真实声浪尚未真机试驾验收 `[?]`**：待用户在 `MEIZU_20` 实测 `VersionGate`、真实声浪听感/开关还原、`IsBuiltInScene` 原生 DLC 赛道重开、Auto DRS (`0x4E4`) 与 `8.1.0` 围场上传。
- ⚠️ **`EngineSoundAssetAndConfigTest` 本地 AENG 断言路径 `[V]`**：目前仅匹配 `build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng`（本地已存在），后续若迁出可补充 `v8.1.0-beta2-official` 候选路径。
- ⚠️ **继承未闭环项 `[?]`**：`../ala-mobile-paddock` 审核/反馈队列 SQL 仍含 `ORDER BY (claimed_by = $1) DESC` `NULLS FIRST` 隐患（`mobile_liveries.go:3358` / `livery_feedbacks.go:1244,1248`，客户端兜底中）；一加平板 2 Pro（`e98a35cb`）仍跑旧 APK（无材质下拉修复及声浪/Beta 2 改动）；[README.md](README.md) 仍停在 `1.0.5`（等 `1.0.6` 正式发版再全量更新 `[V]`）；EdgeOne 免费版风控与 `43.174.*` 稳定性；内置 NPatch 三异常分支；`New Layout2..3` / `OdometerClusterActiveAero` / `CarSync` 箭头；Beta 2 弱网 10s 目录超时；HEIC 低版本兼容性。

## 6. 下一步（有序）
1. 等待用户反馈 `MEIZU_20` 上 `8.1.0 Beta 2`（`200153`）实驾测试结果（真实 F1 声浪 `AAudio` 音质/顺滑度/`28 ms` 降挡回火/去风噪/低转稳定性、DLC 赛道原生重开、Auto DRS `0x4E4` 与围场上传）。
2. 如用户反馈故障并明确授权 `adb`，拉取 `MEIZU_20` `/sdcard/Android/media/com.Takotsubo.AlamobileFormula/ala_tool*.log`（带 `timeout` 与 `</dev/null`）排查修复、串行跑 Gradle 校验并征询后再装机。
3. 按用户后续指令决定是否同步更新 `OPD2413`、修复 `../ala-mobile-paddock` SQL `NULLS FIRST`，或在确认正式发版 `1.0.6` 时更新 [README.md](README.md) 与发布版本。

## 7. 留给用户的开放问题
- `MEIZU_20` 上新版 `AAudio` 无损真实 F1 引擎声浪与 `8.1.0 Beta 2` 原生 DLC 赛道重开/Auto DRS 的实际听感与运行表现如何？若需排查，是否授权拉取设备日志？
- 此前遗留的一加平板 2 Pro 同步覆盖与 `../ala-mobile-paddock` 排序 `NULLS FIRST` 是否继续暂缓？
