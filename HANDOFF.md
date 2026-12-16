# HANDOFF — 读全文再开始干活

生成时间: 2026-12-16T23:44:54+08:00 · Git HEAD（参考最近提交）: `d15f35a`
信任规则: [V] = 交接时已用命令验证；[?] = 仅记忆未复核，当线索对待；[X] = 已证伪，别用。

## 0. 复核（下一会话先做）
- 锚点: `main` 最近提交参考 `d15f35a`（工作切片 `0e2d343` → 固化切片 `d15f35a`；上一归档 [.handoffs/20261216234454-handoff.md](.handoffs/20261216234454-handoff.md)；联动服务端 `../ala-mobile-paddock` 干净无改动停在 `62a199b`） `[V]`
- 漂移检查: `git rev-parse --short HEAD~1` 是否仍 = `d15f35a`——以 `git status --porcelain` 与 `git log --oneline -5` 实际输出为准
- 待重探的 `[?]`: 见 §2、§4 与 §5
- 先读: [CLAUDE.md](CLAUDE.md)、[ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md)、[DLC_GUARD_NOTES.md](docs/notes/DLC_GUARD_NOTES.md)、[TECHNICAL_ANALYSIS.md](docs/TECHNICAL_ANALYSIS.md) 与 memory `real-f1-engine-sound-architecture`

## 1. 当前目标
已将「真实 F1 引擎声浪」由手工 `8` 锚点 `AENG v3` 升级为 `AENG v4 / FGR4` 编译 FMOD Studio 运行时图（`10` PU、`158.87 MiB / 1,544 subsongs`），并修复解码卡顿、断音/混音杂乱、`RB21` 64 声部饱和与 `FA26` 半油门塌陷；双包已按方案 B 覆盖装入 `MEIZU_20`（保持 `8.1.0 Fix 2 / 200153`，模块未升版），用户实驾确认迈凯伦地效 `PU 3 MCL39` 听感不错（“可以，目前迈凯伦地效听起来不错”）。待按用户安排验证其余 `9` 套 PU 听感（及可选声场调整）或转入下一任务。

## 2. 已验证状态 — 工作实际停在哪
- [V] **工作切片与固化切片已推送**: `0e2d343`（11 文件工作改动）与 `d15f35a`（`CLAUDE.md` / `ENGINE_SOUND_NOTES.md` / `docs/README.md`）均已提交并推送 `origin/main`；另更新项目记忆 `real-f1-engine-sound-architecture` 并缩减 `MEMORY.md` 至 `149` 行 / `25,463 B`。
- [V] **产物指纹与 `MEIZU_20` 装机**:
  - `f1_pu_banks.aeng`: `166,590,704 B`（`158.87 MiB`），`build/v8.1.0-beta2-coex-dec` 与 `build/v8.1.0-official/v8.1.0-fix2-dec` 字节大小一致（`AENG v=4 sr=48000 npu=10 total_subs=1544`）。
  - `app/build/outputs/apk/release/app-release.apk`: `12,847,866 B`（`22:51:37`，晚于全部 C/Kotlin 源码修改）。
  - `安装包/Ala Mobile Pro 8.1.0 Fix 2.apk`: `857,677,439 B` / `818 MiB`（`22:53:31`，内置 `assets/f1_pu_banks.aeng` `compress_type=0` `Stored 0%` `crc=0x8bb82e3d` `hdr_off=690896663`）。
  - 经 `adb -s 192.168.50.142:5555 install -r --no-streaming` 覆盖装机双包成功（`47s Success` + `2s Success`，未推外部覆盖文件、未启动或强停游戏）；用户确认 `PU 3 MCL39` 听起来不错。
- [V] **外围仓与首页**: `../ala-mobile-paddock` 干净停在 `62a199b`；[README.md](README.md) 仍停在 `1.0.5`（等 `1.0.6` 发版）。
- [?] **压缩前已完成但本次交接未重跑项 / 待实驾项**: `322` 行 `MEIZU_20` `138.58s` 真实遥测全 `10` PU 重放（全 `0` 断音）、`apksigner` / `llvm-objdump`（确认 `fadd d*`）离线指纹核验、`22:51` 串行 Gradle `:app:lint :app:assembleRelease`（`BUILD SUCCESSFUL in 19s`，`:app:testDebugUnitTest` 当次 `UP-TO-DATE`）；另待实驾其余 `9` 套 PU（`PU 0..2, 4..9`）听感与开关热切还原、`8.1.0 Beta 2` 原生 `IsBuiltInScene` DLC 重开、Auto DRS `0x4E4`、`8.1.0` 围场上传、`OPD2413` 未触碰、`../ala-mobile-paddock` `3` 处 SQL `NULLS FIRST`（本次交接未重 grep）。
- **工作区**: 仅余归档 [.handoffs/20261216234454-handoff.md](.handoffs/20261216234454-handoff.md) 与本 [HANDOFF.md](HANDOFF.md)。

### 测试/build 输出（本次交接 Host C 全量回归 exit 0，18s + Gradle TEST XML）
```text
$ gcc -DFMOD_HOST_TEST -O2 -Wall -Wextra -Werror ... test_engine_sound_phase ... && test_engine_sound_phase .../f1_pu_banks.aeng
[SYNTH 8s g=9] steps=89 nan=0 clips=0 max_err=1.18 RPM max_step=19.40 RPM min_diff=11.93 RPM max_flat_run=0 -> [PASS]
[REAL FGR4 PU3 g=8] steps=89 nan=0 clips=0 rms=0.1135 max_ds=0.1899 pk=0.2739 voices=2 -> [PASS]
$ gcc -DFMOD_HOST_TEST -O2 -Wall -Wextra -Werror ... test_fmod_graph_render ... && test_fmod_graph_render ...
PU 0..4 synth: rms=-20.94..-20.27 dBFS min100=0.0448..0.0709 voices_max=10..54 (PU1 pk=0.995, PU4 pk=0.982, clip=0)
PU 5..9 synth: rms=-19.05..-17.79 dBFS min100=0.0536..0.0785 voices_max=7..9
real_ala PU 0..5: rms=-21.33..-18.67 dBFS min100=0.0564..0.0899 voices_max=7..55
9k_part_thr PU 5..9: min100=0.0833..0.0908 nan=0 clip=0
[pu3_async_prewarm ] wait= 850ms sub=268/268 cache=82.04MiB min_100ms_rms=0.0716 nan=0 clip=0
[ALL 10 PUs + REAL ALA TELEMETRY PASSED] (exit 0)
TEST XML (2026-12-16T13:41:14Z, 晚于 Kotlin 修改 21:40:24): EngineSoundAssetAndConfigTest 4/4, LiveryOptimizationTest 12/12; app-release.apk 22:51:37 晚于全部 C 修改 22:50:21 (交接未重跑 Gradle)
```

## 3. 决策与理由
- **升级至 `AENG v4 / FGR4` 运行时图取代手工 `8` 锚点 `v3` `[V]`**——`v3` 静态切片与真实 F1 25 / FA26 行为差异过大；`FGR4` 直接编译原厂总线/条件/曲线/声部图（详见 [ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md) 与 memory `real-f1-engine-sound-architecture`）。
- **零转码 `FSB5 Vorbis` + `FA26 Vorbis -q8` + `160 MiB` 异步 `int16` 缓存 `[V]`**——否决将全量 `1,544` subsongs 解成未压缩 PCM（会撞破 `200 MB` 单资产预算）；采用 `2` 个 `NICE=+10` `fgr4-dec` 工作线程 + LIFO 按需栈 + 居中总线预下混，兼顾 `158.87 MiB` 包体与零音频卡顿。
- **`F125_GRAPH` 运行期乘量程跨度 + `param_idx` 高位 `FGR4_COND_MAX_EXCL` `[V]`**——保持 `AENG v4 v1` 二进制布局向后兼容，避免双重缩放；同步以 `bake_fmod_curve` 离散烘焙 `FMT 0x50 CURV curveShape` 消除 `FA26` 半油门塌陷。
- **版本号与对外文档不动 + 沿用既有核心架构定案 `[V]/[?]`**——严守版本红线保留 `8.1.0 Fix 2 / 200153` 与 [README.md](README.md) `1.0.5` `[V]`；沿用 `AAudio` 直出、`double` 相位、`200153/200151` 解耦及退役 DLC 重开双 hook 定案 `[?]`。

## 4. 失败的尝试 — 不要再试
- 手工 `8` 锚点优选 + `0.44*dr` 宽窗 + `AENG v3` 静态 `PCM1/PCM2`（及全量未压缩 PCM 塞入 `FGR4`） `[X]`——前者实测仍与 F1 25/AC MOD 听感不符，后者超 `200 MB` 资产预算；已升 `FGR4`。不要再试。
- `vorbis_parse_modes` 有序码本拒收 `run == 0` 与实时线程/单线程未缓冲解码饥饿 `[X]`——致部分 `FSB5 Vorbis` 失配及实机声音卡顿（与 FPS 无关）；已放行 `run == 0` 并配 `160 MiB` 异步解码缓存。不要再试。
- `FMT 0x92` 未乘 `(max_val - min_val)` seek、单 tick 重复 `step_parameter_seeks()`、忽略 `0x5220` 半开 `[min, max)` 与 `2e-3/4e-3` 循环静音门限 `[X]`——致 `MCL39` 实录 `3` 次突然断音、混音杂乱及 `RB21` `64` 声部饱和；已加 `F125_GRAPH` 跨度缩放、`snap_instant_params`、`FGR4_COND_MAX_EXCL` 与 `8.5e-3f/1.0e-2f` 门限。不要再试。
- `FMT 0x50 (FA26)` `CURV` 按线性 `<ff` 丢弃 `curveShape` 及 `sync_decode` 遇 `CACHE_QUEUED` 返回 `NULL` `[X]`——致 `FA26` 半油门 `20 dB` 塌陷（最长 `585 ms`）与宿主测试竞态；已加 `bake_fmod_curve` 与 `sync_decode` 等待。不要再试。
- （继承自 [.handoffs/20261216234454-handoff.md](.handoffs/20261216234454-handoff.md) §4，未在本会话全部复测维持 `[?]`）：
  - 用 32-bit `float` 累加长循环采样相位（`>2.73s/5.46s`）且仅跑 `phase=0` `<1s` 短 sweep `[?]`——ULP 劣化致离散音阶（已全升 `double` 并加中段预热回归）。不要再试。
  - 复用 Unity `OnAudioFilterRead` 混音 / `tanh` 软削波 / 多总线宽叠 / `500 RPM` 窄窗 / 未锁相 `ON-OFF` 克隆 / 同帧 `gear_down`+`backfire` / 读废字段 `idt+0x80` 或 `idt+0xB8` (`>20 m/s` 每帧清零) `[?]`——详见 [ENGINE_SOUND_NOTES.md](docs/notes/ENGINE_SOUND_NOTES.md) §4。不要再试。
  - 纯公式正弦合成 / 声库塞进模块 APK / `2.5s -q 6.0` 强压 / `AudioSource` 3D+Haas 滤波 / `*redline*` 按名一刀切 / 不经逆向拿口头转速做映射 `[?]`——已否决。不要再试。
  - 在 Beta 2 (`200153`) 中继续查找或 hook `Application.CanStreamedLevelBeLoaded` `[?]` / 跑 `Il2CppDumper` 在 `set DOTNET_ROLL_FORWARD=Major &&` 末尾留空格或直指 WSL UNC 路径 `[?]`。不要再试。
  - `popupHost = { }` 页面正文传 `renderInRootScaffold = false` / `adb` 未指定设备顺延装平板 / 清 `_MainTex` 不清 `_MainTex1`/`_BumpMap1` 或不保原厂头盔快照 / hook `EventSystem.OnApplicationFocus` 或每帧 `stat` / 改文案漏 `LiveryModerationScreen` / `NavEntry` 局部 `remember`/无条件回顶 / 裸 `widthDp >= 600f` 判平板 / 弹窗塞目标信息或裸 PG `(claimed_by = $1) DESC` / 仅长文本加 `weight` / 预热 1–2 VIP 或导流 VPS 或 `3.5s/200KBps` 兜底 / git 写生产 IP 或 DEX 放 `.aliv` 密钥 / `BasicComponent` 无省略 / `setResult` 再 `pop` / `NPatch-Remote-API` / `LANCZOS` / `schedule(360)` / 省 `</dev/null` / Linux 跑 Dumper / `SetActive(false)` / `LoadSequence` 单点挡 8.1.0 DLC / `MobileDriverDetail` 限版本号 `[?]`（依据见 [.handoffs/20261216114021-handoff.md](.handoffs/20261216114021-handoff.md) §4）。不要再试。

## 5. 已知坑
- ⚠️ **其余 `9` 套 PU 听感、声场偏好与 `8.1.0 Beta 2` 其余模块项待实驾验收 `[?]`**：已通过 `PU 3 MCL39` 实驾，尚待验收 `PU 0..2, 4..9`（含合成扫频 `PU 1 pk=0.995 / PU 4 pk=0.982` 是否可闻削波、`PU 5..9` 较 `PU 0..4` 响 `~2 dB` `[V]`）、`FW47/MCL39/A525` 是否保留 `Centered` vs `Split`、`IsBuiltInScene` DLC 原生重开、Auto DRS `0x4E4` 与 `8.1.0` 围场上传。
- ⚠️ **双打包目录与默认路径未统一 `[V]`**：实际重打包 `200153` 共存包用 `build/v8.1.0-beta2-coex-dec`，但 `scripts/build_real_f1_banks.py` `--out` 默认值、`EngineSoundAssetAndConfigTest.kt` 与 `test_fmod_graph_render.c` 默认路径仍指 `build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng`（当前两份 `.aeng` 已同步相等）。
- ⚠️ **`media` 覆盖优先级 `[V]`**：`EngineSoundBankLoader` 现优先于 APK `openFd` 加载 `/sdcard/Android/media/com.Takotsubo.AlamobileFormula/engine_sounds/f1_pu_banks.aeng`，日后若推送测试声库，切回全量 APK 前务必删除该覆盖文件。
- ⚠️ **继承未闭环项 `[?]`**：`../ala-mobile-paddock` 3 处 SQL `NULLS FIRST`；`OPD2413`（`e98a35cb`）仍跑旧 APK；[README.md](README.md) 停在 `1.0.5` `[V]`；EdgeOne 风控 / 内置 NPatch 三异常分支 / HUD / Beta 2 弱网 10s 目录超时 / HEIC。

## 6. 下一步（有序）
1. 按用户实驾反馈验收其余 `9` 套 PU（`PU 0..2, 4..9`）听感与开关热切还原；若要求 `FW47/MCL39/A525` 改为 `Split` 立体声或调低变速箱啸叫，先确认方案再调整 `mix_mode/mix_l/mix_r`。
2. 择机将 `scripts/build_real_f1_banks.py` 默认 `--out`、`EngineSoundAssetAndConfigTest.kt` 与 `test_fmod_graph_render.c` 默认路径统一到 `build/v8.1.0-beta2-coex-dec/assets/f1_pu_banks.aeng`。
3. 按用户优先级推进 `8.1.0 Beta 2` 其余模块验收（DLC 重开、Auto DRS `0x4E4`、围场上传）、`OPD2413` 同步、`../ala-mobile-paddock` `3` 处 SQL `NULLS FIRST`，或在确认发版 `1.0.6` 时更新 [README.md](README.md)。

## 7. 留给用户的开放问题
- 下一步优先看哪一块：试听其余 `9` 套 PU 并确认 `FW47/MCL39/A525` 是否保留居中混音、验收 `8.1.0 Beta 2` 其余模块功能，还是处理 `OPD2413` / 围场 SQL 遗留项？
