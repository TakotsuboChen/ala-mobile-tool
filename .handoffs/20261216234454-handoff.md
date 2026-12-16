# HANDOFF — 读全文再开始干活

生成时间: 2026-12-16T12:56:50+08:00 · Git HEAD（参考最近提交）: `a76a8c4`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `a76a8c4`（工作切片 `60cc82b` → 固化切片 `a76a8c4`；上一归档 [.handoffs/20261216125650-handoff.md](.handoffs/20261216125650-handoff.md)；联动服务端 `../ala-mobile-paddock` 干净无改动停在 `62a199b`）[V]
- 漂移检查: `git rev-parse --short HEAD~1` 是否仍 = `a76a8c4`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 [?]: 见 §2、§3 与 §5
- 先读: [CLAUDE.md](CLAUDE.md)、[ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md)、[DLC_GUARD_NOTES.md](docs/notes/DLC_GUARD_NOTES.md)、[TECHNICAL_ANALYSIS.md](docs/TECHNICAL_ANALYSIS.md)

## 1. 当前目标
已根治「真实 F1 引擎声浪」高挡慢加速离散音阶（“哆来咪发唆”）缺陷：将 [engine_sound_hook.c](native/src/engine_sound_hook.c) 全部相位游标/插值/平滑转速由 32-bit `float` 升级为 IEEE-754 `double` 并补充 Host 中段预热扫频回归 [test_engine_sound_phase.c](native/tests/test_engine_sound_phase.c)，仅重打并装入模块 APK（`1.0.6 Beta 1 / 106210`，未升版、未动 `807 MB` 共存包），用户已在 `MEIZU_20` 实驾确认“OK，消除了”。待按用户安排推进其余 PU/Beta 2 实驾验收或转入下一任务。

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片** `60cc82b` 已提交并推送 `origin/main`：[engine_sound_hook.c](native/src/engine_sound_hook.c) 全相位/插值/平滑转速升 `double` + [test_engine_sound_phase.c](native/tests/test_engine_sound_phase.c) Host 回归（仅 `-DFMOD_HOST_TEST`，不进 [CMakeLists.txt](native/CMakeLists.txt)）。
- [V] **固化切片** `a76a8c4` 已提交并推送 `origin/main`：[CLAUDE.md](CLAUDE.md) L253、[ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md)、[docs/README.md](docs/README.md)，另同步更新项目记忆 `real-f1-engine-sound-architecture`。
- [V] **构建、离线校验与 `MEIZU_20` 实驾验证**：
  - 本会话源码最终修改（`12:17:58`）后串行跑完 `./gradlew --stop && ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --console=plain && ./gradlew --stop`（`BUILD SUCCESSFUL in 3m 34s`，exit 0；`EngineSoundAssetAndConfigTest` 4/4、`LiveryOptimizationTest` 12/12，测试 XML 时间戳 `2026-12-16T04:19:34Z`，之后 Kotlin/C 源码零改动）。
  - `app-release.apk`（`12,831,482 B`，`12:21:24`）离线核验：`libala-core.so` SHA-256 `a0903320d3a65d04793ceddfc4a5298641df4148d9ea1d2bd04f53f2b3e1a4a9` 匹配 stripped 产物、`llvm-objdump` 证实 ARM64 `fdiv/fmul/fsub/fadd d*` 双精度指令、`apksigner` 证实 `CN=AlaMobileTool`（`e0bc20a5...e574`）。
  - 经用户授权覆盖装入 `MEIZU_20`（`192.168.50.142:5555`，`0.595s Success`），用户实驾确认离散音阶已消除（`“OK，消除了”`）；同日先前 435 条实机 `EngineSoundDiag` 日志已证实 `VersionGate` 放行 `8.1.0 Beta 2 (200153)`、`out=aaudio sr=48000 xrun=0`、`PU 3 MCL39` 正常运行。
- [V] **本会话复核事实**：`../ala-mobile-paddock` 干净停在 `62a199b`，3 处 SQL 仍含 `ORDER BY (...claimed_by = $1) DESC` `NULLS FIRST`（`controller/mobile_liveries.go:3358`、`controller/livery_feedbacks.go:1244,1248`）；10-PU 离线标签审计记录 `15/135` 条非主驱/怠速采样存在 `>1.5%` 误差或内部漂移（未改声库，见 [ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md) §2.3）。
- [?] **尚未逐项验证项**：其余 `9` 套 PU 听感与开关热切还原、`8.1.0 Beta 2` 原生 `IsBuiltInScene` DLC 赛道重开、Auto DRS (`0x4E4`) 与 `8.1.0` 围场上传；`OPD2413`（`e98a35cb`）未触碰。
- **工作区**：仅余归档 [.handoffs/20261216125650-handoff.md](.handoffs/20261216125650-handoff.md) 与本 [HANDOFF.md](HANDOFF.md)。

### 测试/build 输出（交接 Host C 回归 exit 0 + 本会话最终源码后 Gradle 测试 XML）
```text
$ gcc -DFMOD_HOST_TEST -O2 -Wall -Wextra -Werror -Inative/src -Inative/third_party native/tests/test_engine_sound_phase.c native/src/engine_sound_hook.c native/src/fmod_bank_loader.c native/third_party/stb_vorbis.c -lm -lz -o .../test_engine_sound_phase && .../test_engine_sound_phase build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng
[SYNTH 8s g=9] steps=89 nan=0 clips=0 max_err=1.18 RPM max_step=19.40 RPM min_diff=11.93 RPM max_flat_run=0
[PASS] synthetic 8s mid-loop slow sweep
[I] fmod_bank_register_aeng_mmap: mapped v3 10 PUs / 248 stems (116573554 bytes @ off=0)
[I] fmod_bank_decode_aeng_pu: decoded PU=3 ext_on=0 ext_off=0 int_on=8 int_off=8 ups=4 downs=3 pops=4
[REAL PU3 g=9] steps=89 nan=0 clips=0 max_step=54.04 RPM jumps_over_80=0
[PASS] real PU3 mid-loop slow sweep

Gradle（12:17:58 最后改代码后跑通，未重跑）: BUILD SUCCESSFUL in 3m 34s (exit 0)
TEST XML (2026-12-16T04:19:34Z): EngineSoundAssetAndConfigTest tests=4 skipped=0 failures=0 errors=0; LiveryOptimizationTest tests=12 skipped=0 failures=0 errors=0
```

## 3. 决策与理由
- **全链路 DSP 相位/插值/平滑转速升级为 `double`（仅改模块 native，不动 `807 MB` 共存包） `[V]`**——根因 100% 在 [engine_sound_hook.c](native/src/engine_sound_hook.c) `float32` 相位 ULP 劣化，无需重打或重装共存包；否决方案：将所有长循环截短至 `<2.7s`（破坏长采样自然呼吸感）。详见 [ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md) 与 memory `real-f1-engine-sound-architecture`。
- **沿用声浪与 `8.1.0 Beta 2` 核心架构定案**（详见 [ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md) §3 与 [DLC_GUARD_NOTES.md](docs/notes/DLC_GUARD_NOTES.md)）：`AAudio` `48 kHz` 独立直出 `[V]`、`8.1.0 Beta 2 (200153)` 放行 `[V]`、`AENG v3` 外置 `Stored 0%` + `mmap` `[?]`、`8` 锚点宽窗 + 锁相 + `28 ms` 错峰 `[?]`、解耦 `200153`/`200151` 赛季键并保持 `SUPPORTED_COEX_FIX = 2` `[?]`、退役 DLC 重开双 hook `[?]`。

## 4. 失败的尝试 — 不要再试
- 用 32-bit `float` 累加长循环采样相位（`>2.73s/5.46s`）且仅跑 `phase=0` 起步 `<1s` 短 sweep 验收 `[X]`——越过 `131,072`/`262,144` 帧后 `ULP` 劣化至 `1/64`–`1/32` 产生 `+188..+375 RPM`（`>0.5` 半音）离散音阶（“哆来咪发唆”），短测试永远跨不过阈值漏检；已全升 `double` 并加 `6.5s` 预热回归 [test_engine_sound_phase.c](native/tests/test_engine_sound_phase.c)。不要再试。
- （继承自 [.handoffs/20261216125650-handoff.md](.handoffs/20261216125650-handoff.md) §4，未在本会话复测维持原标 `[?]` / `[X]`）：
  - 复用 Unity `OnAudioFilterRead` 混音 / `tanh` 软削波 / 多总线宽叠 / `500 RPM` 窄窗 / 未锁相 `ON-OFF` 克隆 / 同帧 `gear_down`+`backfire` / 读废字段 `idt+0x80` 或 `idt+0xB8` (`>20 m/s` 每帧清零) `[?]`——导致失真、哆来咪跳变、1.2s 喘振、过爆及虚假锁死，详见 [ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md) §4。不要再试。
  - 纯公式正弦合成 / 声库塞进模块 APK / `2.5s -q 6.0` 强压 / `AudioSource` 3D+Haas 滤波 / `*redline*` 按名一刀切 / 不经逆向拿口头转速做映射 `[?]`——已否决并替代。不要再试。
  - 在 Beta 2 (`200153`) 中继续查找或 hook `Application.CanStreamedLevelBeLoaded` `[?]` / 跑 `Il2CppDumper` 在 `set DOTNET_ROLL_FORWARD=Major &&` 末尾留空格或直指 WSL UNC 路径 `[?]`。不要再试。
  - `popupHost = { }` 页面正文传 `renderInRootScaffold = false` / `adb` 未指定设备顺延装平板 / 清 `_MainTex` 不清 `_MainTex1`/`_BumpMap1` 或不保原厂头盔快照 / hook `EventSystem.OnApplicationFocus` 或每帧 `stat` / 改文案漏 `LiveryModerationScreen` / `NavEntry` 局部 `remember`/无条件回顶 / 裸 `widthDp >= 600f` 判平板 / 弹窗塞目标信息或裸 PG `(claimed_by = $1) DESC` / 仅长文本加 `weight` / 预热 1–2 VIP 或导流 VPS 或 `3.5s/200KBps` 兜底 / git 写生产 IP 或 DEX 放 `.aliv` 密钥 / `BasicComponent` 无省略 / `setResult` 再 `pop` / `NPatch-Remote-API` / `LANCZOS` / `schedule(360)` / 省 `</dev/null` / Linux 跑 Dumper / `SetActive(false)` / `LoadSequence` 单点挡 8.1.0 DLC / `MobileDriverDetail` 限版本号 `[?]`（历史依据见 [.handoffs/20261216114021-handoff.md](.handoffs/20261216114021-handoff.md) §4）。不要再试。

## 5. 已知坑
- ⚠️ **其余 `9` 套 PU 听感与 `8.1.0 Beta 2` 其余模块项待实驾验收 `[?]`**：已通过 `PU 3` `AAudio` 无损输出与 `double` 相位平滑升调，尚待确认其余 PU 及 `10-PU` 审计查出的 `15/135` 怠速/非主驱标签偏差可闻性、开关热切还原、`IsBuiltInScene` DLC 原生重开、Auto DRS `0x4E4` 与 `8.1.0` 围场上传。
- ⚠️ **`../ala-mobile-paddock` 审核/反馈队列 SQL `NULLS FIRST` 隐患 `[V]`**：本会话已复核 `controller/mobile_liveries.go:3358`、`controller/livery_feedbacks.go:1244,1248` 仍含 `ORDER BY (...claimed_by = $1) DESC`，客户端兜底中。
- ⚠️ **继承未闭环项 `[?]`**：`EngineSoundAssetAndConfigTest` 本地 AENG 断言路径仍仅匹配 `build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng`；一加平板 2 Pro（`e98a35cb`）仍跑旧 APK；[README.md](README.md) 仍停在 `1.0.5`（等 `1.0.6` 正式发版再全量更新）；EdgeOne 免费版风控与 `43.174.*` 稳定性；内置 NPatch 三异常分支；`New Layout2..3` / `OdometerClusterActiveAero` / `CarSync` 箭头；Beta 2 弱网 10s 目录超时；HEIC 低版本兼容性。

## 6. 下一步（有序）
1. 按用户反馈决定是否继续实测/微调其余 `9` 套动力单元声浪（含 `10-PU` 审计查出的 `15` 条怠速/非主驱标签偏差）及验证 `8.1.0 Beta 2` 其余模块项（开关热切还原、DLC 赛道原生重开、Auto DRS `0x4E4`、围场上传）。
2. 按用户后续指令决定是否同步更新 `OPD2413`、修复 `../ala-mobile-paddock` 3 处 SQL `NULLS FIRST`，或在确认正式发版 `1.0.6` 时更新 [README.md](README.md) 与发布版本。

## 7. 留给用户的开放问题
- 下一步优先推进哪项：继续检验/微调其他动力单元声浪，验收 `8.1.0 Beta 2` 其余模块功能，还是处理遗留的 `OPD2413` 同步 / `../ala-mobile-paddock` SQL `NULLS FIRST`？
