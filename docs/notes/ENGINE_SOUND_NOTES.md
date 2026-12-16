# 真实 F1 引擎声浪系统工程笔记

> 状态：**活跃** · 最后编纂：2026-12-16
> 一句话结论：将源自真实 F1 25 驾驶舱声库（`2023` 地效 `5` 商 `FW47/SF25/RB21/MCL39/A525`，`FMT 0x92`）与 VRC FA26（`2026` 空力 `5` 商）重构为 **8 锚点优选（`PU 0..4` `hw = 0.44*dr` 宽交叉窗 + `MCL39` 干净总线 `ffdc64c3/7ce2fb69`）、去冗余 `VIEW_EXT`、全无损 `48 kHz` 16-bit PCM（`PCM1`/`PCM2`）** 的 `assets/f1_pu_banks.aeng`（`AENG v3`，`248` stems，`116,573,554 B` ≈ `111.17 MiB`，随共存版 `Ala Mobile Pro 8.1.0 Fix 2` `Stored 0%` 分发）；运行期经 `AssetManager.openFd` + `fmod_bank_register_aeng_mmap` 只读零拷贝映射，并由独立后台线程管理的 **48 kHz float32 立体声 `AAudio` 流**（`native/src/aaudio_output.c`，`4` 次失败自动回落 Unity 混音）完全绕开 Unity FMOD 混音器的爆音与失真，搭配 `cam_mode==0` 整数 `off_arr -> int_off` 回落修复、`28 ms` 错峰降挡回火与收敛瞬态定标，并将 DSP 相位与插值全链路升级为 IEEE-754 `double` 根除长循环 32-bit `float` ULP 音阶量化（2026-12-16 `MEIZU_20` 实驾确认离散音阶已消除）。
> **对应实现**：`native/src/aaudio_output.h`、`native/src/aaudio_output.c`、`native/src/engine_sound_hook.h`、`native/src/engine_sound_hook.c`、`native/tests/test_engine_sound_phase.c`、`native/src/fmod_bank_loader.h`、`native/src/fmod_bank_loader.c`、`native/third_party/stb_vorbis.c`、`native/src/ala_core.c`、`native/CMakeLists.txt`、`scripts/build_real_f1_banks.py`、`app/src/main/assets/fsb5_vorbis_setups.zbin`、`app/src/main/kotlin/tools/alamobile/mod/EngineSoundBankLoader.kt`、`app/src/main/kotlin/tools/alamobile/mod/AlaMobileModule.kt`、`app/src/main/kotlin/tools/alamobile/mod/NativeBridge.kt`、`app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt`、`app/src/main/kotlin/tools/alamobile/mod/config/ModConfig.kt`、`app/src/main/kotlin/tools/alamobile/mod/config/ConfigReceiver.kt`、`app/src/main/kotlin/tools/alamobile/mod/ui/CustomIcons.kt`、`app/src/main/kotlin/tools/alamobile/mod/ui/screen/configure/ConfigurePagerMiuix.kt`、`app/src/main/kotlin/tools/alamobile/mod/ui/viewmodel/ConfigViewModel.kt`、`app/src/main/kotlin/tools/alamobile/mod/util/VersionGate.kt`、`app/src/test/kotlin/tools/alamobile/mod/EngineSoundAssetAndConfigTest.kt`
> **原理基础**：游戏侧 `IRDSDrivetrain`、双时代混动、52 车参数矩阵与原厂声浪高频颤动/生硬爆炸声机理见 [`../TECHNICAL_ANALYSIS.md`](../TECHNICAL_ANALYSIS.md#7810-引擎变速箱混动与原厂声浪系统) 第 7 章
> **适用游戏版本**：Ala Mobile `8.1.0 Beta 2`（`versionCode = 200153`；声库与共存载体沿用 `Ala Mobile Pro 8.1.0 Fix 2` 方案）
> **状态图例**：`[V]` 已通过源码/逆向/单测/Host DSP 压力验证/APK 产物验证 · `[?]` 待最终真机试听验收或后续扩展 · `[X]` 已证伪 / 已否决方案

---

## 1. 结论

1. **声库无损外置共生包 + `mmap` 零拷贝双轨架构 `[V]`**。全无损 `48 kHz` 16-bit PCM 声库 `f1_pu_banks.aeng`（`116,573,554 B` ≈ `111.17 MiB`，`248` 条采样，去除了冗余 `VIEW_EXT` 拷贝，`Stored 0%` 存放在 `Ala Mobile Pro 8.1.0 Fix 2.apk` 内的 `assets/` 下——`8.1.0 Beta 2 / 200153` 共存包总重打包体积 `807,657,085 B`、前序 `200151` Fix 2 包 `803,135,106 B`，均远低于 `200 MB` 增量上限）；模块 APK 仅保留 `174,566 B` 的 `fsb5_vorbis_setups.zbin`（`161` 条 FMOD FSB5 Vorbis setup 词典），由 `EngineSoundBankLoader.kt` 优先走 `AssetManager.openFd` → `fmod_bank_register_aeng_mmap`（支持页对齐与非对齐 APK 切片偏移）零拷贝只读映射（被压缩时自动回落 `DirectByteBuffer`），仅对当前生效 PU 按需瞬时转 float，大幅降低匿名内存峰值。
2. **独立 `AAudio` 直出旁路（彻底绕开 Unity FMOD 混音爆音/失真） `[V]` / 其余 PU 与开关切换 `[?]`**。通过 `native/src/aaudio_output.h/.c` 链接 NDK `libaaudio.so` 搭建独立 48 kHz 立体声 float32 后台管理音频流（`LOW_LATENCY -> NONE` 回落、`3x burst` 缓冲、无锁 `errorCallback` 唤醒重连、暂停/停用 `350 ms` 淡出宽限与 `1000 ms` 运行心跳容错、`15 ms` 无爆音启停包络）。启用期主动停用并静音原厂 `EngineAudio` 音轨及 `EngineCreator.thisAS`，且在 `OnAudioFilterRead` 向 Unity 混音器输出纯静音而仅由 `AAudio` 线程调用 `engine_sound_dsp_process`；2026-12-16 `MEIZU_20` 实机日志已证实 `out=aaudio sr=48000 xrun=0`（`PU 3 MCL39`）直出正常。若硬件连续 `4` 次开流失败则自动永久退回 Unity 2D 路径，运行时关闭开关则经 `restore_ea_stock_sources` 无损归还原厂 3D 声浪（热切恢复与其余 PU 听感待复测）。
3. **`10` 套真实驾驶舱 `8` 锚点优选 + 宽交叉窗去“哆来咪”台阶 `[V]`**。`2023` 地效 `5` 商经 `curate_smooth_anchors(..., target_anchors=8)` + `assign_wide_coherent_windows`（`4150..4650 RPM` 怠速过渡、中高频 `hw = 0.44 * dr` 宽等功率交叠且全层 `max_overlap == 2`）；`PU 3 (MCL39)` 剔除 `314ffe07`（含 `1624 Hz` 啸叫 `sub#59`）与异常短颤 `sub#40/#28/#65/#149/#197`，切换至干净总线 `ffdc64c3`（`gear=7`）+ `7ce2fb69` 等；`PU 5..9` `assign_vrc_fmod_windows` 上限拓宽至 `460 RPM`，并修复外视角 `cam_mode==0` 下 `off_arr` 漏回落至 `bank->int_off` 的缺陷。
4. **车速锚定重刹、错峰 28 ms 回火/收敛瞬态与除颤除风噪 `[V]` / 真机听感 `[?]`**。`idt+0xB4` + `icinp+0x16C/+0x174` 真油门直通、车速锚定重刹阶梯（`20..86 m/s → 7,350..11,800 RPM` + `brk_offset_rpm` 锁存 + `110 ms` 补油 `blip`）、`220 ms` 限转慢衰减抗锯齿、`WindSoundUpdate` 静音原生风噪；针对先前降挡过冲“大得离谱”，资产层压回 `0.048..0.068 RMS`（峰 `0.38..0.46`），DSP 将 `gear_down`（`0.76f`）与 `backfire`（**延迟 `28 ms` 错峰触发**）解耦，削减红牛卡痰与 `lp185` 胸腔叠加（`0.16f`），并将 `transparent_soft_clip` 线性直通区扩至 `<= 0.85`（柔限 `<= 0.95`）。
5. **早期双窗挂载 + 运行时单一事实源开关 `[V]`**。`ModConfig.DEFAULT_ENABLE_REAL_ENGINE_SOUND = true`（杂项页开关「真实 F1 引擎声浪」），并在 `AlaMobileModule` 早期路径与 15s 延迟重读路径同步挂载与热切换。
6. **`64-bit double` 相位累加与中段预热回归根除高挡慢加速“哆来咪”离散音阶 `[V]`**。将 `native/src/engine_sound_hook.c` 全部采样相位游标、`pitch`、平滑转速及 `sample_pcm_cubic` 的 `floor()` 升级为 IEEE-754 `double`，解决 `AENG v3` 长循环（`93/135` 条 `>2.73s`、`PU 3` 高转 `5.46–7.97s`）越过 `131,072`/`262,144` 帧后 `float32` `ULP=1/64..1/32` 造成的 `188–375 RPM`（`>0.5` 半音）音阶台阶；仅改模块 native、无需重打 `807 MB` 共存包，已由 `MEIZU_20` 实驾验收确认“OK，消除了”。

---

## 2. 依据

### 2.1 MOD 来源与 `10` 大动力单元重构细节 `[V]`

| PU 编号 | 时代 | 映射车队（`teamIdx`） | 上游 `.bank` 来源（`scripts/build_real_f1_banks.py`） | 本轮核心修复与资产实测 |
| :--- | :--- | :--- | :--- | :--- |
| `0` | `2023` 地效 | Mercedes (`0`) / AstonMartin (`3`) / Williams (`4`) | `Williams_FW47_F1_25_Sound_v1.0` (`Centered` 主音) | `8` ON / `8` OFF 锚点（去冗余 `EXT`），`up=4 / dn=1 / pops=4`，`triMel_flux_max=0.109` |
| `1` | `2023` 地效 | Ferrari (`1`) / Haas (`8`) / AlfaRomeo (`9`) | `Ferrari_SF25_F1_25_Sound_v1.0` | `8` ON / `8` OFF 锚点 + `up=4 / dn=4 / pops=4`，`triMel_flux_max=0.063` |
| `2` | `2023` 地效 | RedBull (`2`) / AlphaTauri (`7`) | `RB21_Honda_F1_25_Sound_v1.0` | `8` ON / `8` OFF；`4` 条 `ug` 卡痰（`up=4, dn=4, pops=6`），`triMel_flux_max=0.071` |
| `3` | `2023` 地效 | McLaren (`5`，MCL60 独立区分) | `McLaren_MCL39_F1_25_Sound_v1.0` (`Centered` 主音) | 切至 `ffdc64c3/7ce2fb69` 干净总线并剔除 `sub#40/#28/#65/#149/#197`，`8` ON / `8` OFF + `ON/OFF` 相位锁相，`triMel_flux_max=0.103`, `dCent_max=104Hz` |
| `4` | `2023` 地效 | Alpine (`6`，Renault A523) | `Alpine_A525_F1_25_Sound_v1.0` (`Centered` 主音) | `8` ON / `8` OFF + `up=4 / dn=3 / pops=4`，`triMel_flux_max=0.100` |
| `5` | `2026` 空力 | Mercedes (`10`) / Williams (`14`) / McLaren (`15`) / Alpine (`16`) | `VRC FA26` (`mercedes_w17_f125.bank`) | `int=(6/5) tr=1 tb=1 bov=1 mguk=1 dn=1 pops=4 lim=1`（`460` 宽窗，去冗余 `EXT`） |
| `6` | `2026` 空力 | Ferrari (`11`) / Haas (`19`) / Cadillac (`20`) | `VRC FA26` (`ferrari_sf26_f125.bank`) | `int=(6/5) tr=1 tb=1 bov=1 mguk=1 dn=2 pops=4 lim=1` |
| `7` | `2026` 空力 | RedBull (`12`) / VCARB (`17`) | `VRC FA26` (`redbull_rb22_f125.bank`) | `int=(6/5) tr=1 tb=1 bov=1 mguk=1 dn=3 pops=4 lim=1` |
| `8` | `2026` 空力 | AstonMartin (`13`) | `VRC FA26` (`aston_martin_amr26_f125.bank`) | `int=(6/5) tr=1 tb=1 bov=1 mguk=1 dn=3 pops=4 lim=1` |
| `9` | `2026` 空力 | Audi (`18`) | `VRC FA26` (`audi_r26_f125.bank`) | `int=(6/5) tr=1 tb=1 bov=1 mguk=1 dn=2 pops=4 lim=1` |

### 2.2 容器二进制契约（`AENG v3` 与 `F5VT`） `[V]`

1. **`AENG v3`（`f1_pu_banks.aeng`，实测 `116,573,554 B` ≈ `111.17 MiB` / `248` stems）**：
   - **24B 文件头**（`<4sIIIII`）：`magic="AENG"`、`version=3`、`sampleRate=48000`、`puCount=10`、`entryCount=248`、`metaCount=10`。
   - **10×24B `PuMeta` 表**（`<6f`）：按 PU 存储标定 `(mod_idle_rpm, mod_shift_rpm, mod_limit_rpm, limiter_trigger_rpm, on_thr_knee, head_gain)`：
     - `PU 0..4 (2023 地效)`：`(3950, 11800, 12550, 12650, 0.36, 0.90)`
     - `PU 5..9 (2026 FA26)`：`(4000, 11800, 12600, 12750, 0.36, 0.90)`
   - **248×40B `StemEntry` 表**（`<BBBBffIIIffff`）：`(pu_id, view[EXT/INT/SHARED], role[0..9], flags[LOOP|FIXED_PITCH|SHARED_ON_OFF], root_val, gain_scale, offset, size, frames_hint, rpm_min, rpm_fade_in, rpm_fade_out, rpm_max)`；其中 `F1_STEM_FLAG_SHARED_ON_OFF (1<<2)` 标记在 `ON/OFF` 双层复用同一母本的采样以启用同源相位锁相。
   - **Payload**：默认 `--codec pcm16` 无损 `48 kHz` 16-bit PCM（`PCM2` `186` 条交织立体声、`PCM1` `62` 条单声道，循环目标 `6.8 s`、`<= 8.2 s` 免裁；仍兼容 `OggS` Vorbis），运行期由 `fmod_bank_register_aeng_mmap` 只读 `mmap` 后按 PU 瞬时转换为带 `1` 前置 + `3` 后置环绕填充的平面 float32 PCM 供 4 点 Catmull-Rom 插值。
2. **`F5VT`（`app/src/main/assets/fsb5_vorbis_setups.zbin`，实测 `174,566 B`）**：
   - **12B 文件头**（`<4sII`）：`magic="F5VT"`、`count=161`、`raw_size=620451`，后接 `zlib(level=9)` 压缩的 `crc32 -> Vorbis setup packet` 词典，供 `fmod_bank_loader.c` 热解析外部 AC `.bank`（`RIFF/FEV` + `FSB5` Vorbis/FADPCM/PCM）。

### 2.3 RE 查明的遥测错配与异响根因依据 `[V]`

除 [`../TECHNICAL_ANALYSIS.md`](../TECHNICAL_ANALYSIS.md) §7 已述游戏物理特性外，对旧版声浪代码与 MOD 资产审计定位五处关键事实：
1. **`turboRPM (+0x80)` 为静默废字段**：反汇编 `IRDSDrivetrain::ProcessTurbo` (`0x1AE3000`) 验证该函数仅平滑更新 `wastegate (+0x8C)` 与 `turboAirPresure (+0x84)`，从未写入 `+0x80`，导致旧版在怠速时读到预制体常数 `513.0`（clamp 至 `1.5f`），满载涡轮哨音在原地怠速即全程拉满；且之前曾误把 `IRDSCarControllInput+0x170 (actualBrake)` 当作 `IRDSDrivetrain+0x48`（实际 `Drivetrain+0x48` 是 `isAntiStalling`）。
2. **`2~8` 挡 RPM 压缩单调**：游戏每局 2~8 挡几乎都跑在 `10,992–13,514 RPM`，仅靠静态单段压缩无法拉开换挡音高跌落感，在直道连升 `3→4→5→6→7→8` 时声浪闷在同一高音平台。
3. **过激放大微小瞬态导致换挡爆炸声**：`RB21` 原生 `gear_ext` 样本含 `92.6% <180 Hz` 低频咚响与仅 `0.0128 RMS` 的机械拨片音，`shared_bov`（`flutter_4`）含 `73.2% <180 Hz` 低频脉冲；旧管线对其做 `3.5–6x` 盲目归一放大（直抵 `0.075–0.21 RMS`）且 BOV 无冷却，叠加无淡入跳变，造成每次换挡与收油必炸一声重击。
4. **`*redline*` 名称一刀切误杀与短循环瓶颈**：部分 MOD（如 `FA26`、`W16 Broadcast`）真正的限转/高转切片位于 `*redline*` 命名下却结构平滑，仅凭文件名过滤会丢掉真限转风味；同时旧版 `-q 6.0` + `2.5s` 强裁导致文件虽压到 `21 MiB` 但高频细节与长采样自然演化感流失（现放宽到 `-q 7.2`、`47.93 MiB`，仍在 `200 MB` 上限四分之一以内）。
5. **`IRDSDrivetrain+0xB8 (throttleInput)` 在高速段被每帧覆写为 `0.00`、`MCL39 sub#40` 周期喘振与原生风噪叠加（2026-12-13 新定位）**：
   - 反汇编 `IRDSDrivetrain::FixedUpdate` (`0x1AE3F04`) 与 `EngineSoundDiag` 真机日志互证：`>20 m/s` 后游戏每物理帧把 `idt+0xB8` 写成 `0.0`，旧版直读 `idt+0xB8` 导致直道/出弯长期上报 `thr=0.00` 并锁死 `coast_brk_hold=1`（`cscd=1.00`）；真实踏板与扭矩负载须取自 `icinp+0x174 (_inputTorque)`、`icinp+0x16C (actualInputTorque)` 与 `idt+0xB4 (throttle)`；
   - `MEIZU_20` 低转复现日志（`pu=3, raw=5487, mod=4960, thr=0.38, spd=11.8`）查明每 `~1.2 s` 周期响动由两项叠加造成：① `MCL39 sub#40`（`5007 RPM`, `dur=1.008 s`）自身存在幅值跌落及 `375→625 Hz` 音高跳变；② 将该采样同时克隆至 `ON`/`OFF` 轨但播放游标独立推进，`thr=0.38` 混音时形成周期性梳状相位对消；
   - 反汇编 `IRDSSoundController::Update` (`0x17797D4`) 确认独立风噪管线 `WindSoundUpdate` (`0x177A210`) 驱动 `windSource` (`sc+0x108`)。
6. **32-bit `float` 相位累加器 ULP 量化致高挡慢加速离散音阶（2026-12-16 `MEIZU_20` 实机取证）**：
   - 实机日志共 `435` 条 `EngineSoundDiag`（全为 `pu=3` MCL39、`cam=1`、`out=aaudio sr=48000 xrun=0`），覆盖 `9s` `g=9` 慢加速直道（`12:02:18–12:02:27`，`raw=12302→13761`、`mod=10373→11986`、`spd=83.2→93.1 m/s`）与 `8s` `g=2` 慢扫频；遥测约 `110 Hz`（最小间隔 `~9 ms`）连续推进，且 `PU 3` 全部 `7` 条行驶主采样基频与 `root_val` 误差 `<= ±0.08%`（内部漂移 `<= 0.20%`），排除遥测卡顿与 `PU 3` 音高标定错误；
   - 在 `48 kHz` 下 32-bit `float` 游标越过 `131,072` 帧（`2.73s`）后 `ULP = 1/64 = 0.015625`（约 `188 RPM / 0.27` 半音），越过 `262,144` 帧（`5.46s`）后 `ULP = 1/32 = 0.03125`（约 `375 RPM / 0.53–0.58` 半音）；`AENG v3` 中 `93/135` 条引擎循环超过 `2.73s`（`PU 3` `8000/10500/12000/12500` 为 `5.46–7.97s`，另有 `TURBO 6.79s`、`TRANS/MGUK 2.96s`），慢加速期音高停平 `0.6–1.5s` 后陡跳 `+188..+375 RPM`，双层交叠因舍入落点错开还产生拍频走调；
   - 此前 Host DSP 短 sweep 从 `phase=0` 跑 `<1s`/stem，从未触及 `131k`/`262k` 帧边界导致漏检；实测 `PU 3` `g=9` `9s`（先预热 `6s`）2× 阶次抛物线峰值追踪：`float32` 出现 `22` 次 `>45 RPM` 跳变（最大 `365.3 RPM`、std `73.1 RPM`），升 `double` 后 `>80 RPM` 跳变归 `0`（最大 `54.3 RPM`、std `13.5 RPM`，抖动降 `5.4×`），10 套 PU 全线显著收敛；
   - 同步完成全 `10` 套 PU `135` 条采样音高标签离线审计（观测留档，本次未改声库）：`15/135` 条（多为怠速或非主驱，如 `PU 2` `3950` 误差 `-12.25%`、`PU 2 OFF 4893` 误差 `-7.90%`、`PU 6` 怠速漂移 `20.30%`、`PU 8 4700` 漂移 `10.75%`）存在 `>1.5%` 标定偏差或内部漂移。

---

## 3. 实现

### 3.1 原生 Hook 点与实读 RE 遥测扩展 `[V]`

`OffsetTable.kt` 注入 `9` 处 ShadowHook 与 `18` 个 Unity/引擎辅助指针至 `native/src/engine_sound_hook.c`（`8.1.0 Beta 2 / 200153`，共 `27` 个 RVA）：
- **Hook 点（原有 `8` 处 + 新增风噪静音 `WindSoundUpdate @ 0x1790C3C`）**：`0x1A87EE4` / `0x194D450` / `0x1A887F4` / `0x194DAC4` / `0x1A88720` / `0x1A88E50` / `0x1AFA09C` / `0x17906D8` / `0x1790C3C`（`hook_sc_wind_sound_update` 在真实声浪激活时将 `OFF_SC_WIND_SOURCE +0x108` 静音并短路返回），并在首次推流时一次性记录 `AudioSettings.outputSampleRate`。
- **`sound_telem_t` RE 直读字段**（经 `dump.cs` 与汇编核验）：
  - 废除死字段 `idt+0xB8` 依赖：`real_ped = has_icinp ? max(icinp+0x174, icinp+0x16C) : idt+0xB4`，`real_load = clamp(max(idt+0xB4, icinp+0x16C), 0, 1)`，彻底消除高速直道与出弯 `thr=0.00` 锁死 `coast_brk_hold` 的错误，同时在 `EngineSoundDiag` 新增 `load=%.2f` 互证；
  - `clutch_input`（`IRDSDrivetrain+0x134`）、`is_shifting / shifting_up / shifting_down`（`+0x1A7 / +0x1A5 / +0x1A4`）、`rev_limiter_rpm`（`+0x1AC`）、`ea_wrpm`（`EngineAudio+0x108`）；
  - `brake` 与 `carSpeed`（`IRDSDrivetrain -> carModifier (+0x210) -> icinp (+0xE8) -> actualBrake (+0x170) / _brake (+0x178)` 与 `carSpeed (+0x84)`），驱动重刹识别而不修改物理或齿比；
  - **物理涡轮重算**：彻底弃用 `+0x80 turboRPM`，改由 `turbo_press (+0x84)`、`wastegate (+0x8C)`、转速比 `rpm` 计算实际压气机转速与增压负载，怠速或 `wastegate=0` 时严格归零。

### 3.2 原声去失真保真、`C¹` 统一曲线、重刹阶梯与相位锁相（2026-12-13 本轮重构） `[V]`

1. **平直母带还原 + `transparent_soft_clip`（根除变调/电子味/多段“哆来咪”台阶）**：
   - 将 `g_team_profiles[21]` 全部 EQ 增益与 `PU 0..4` 外部辅助叠加（`gb/turbo/bov/mguk`）归零，将 `g_cam_profiles[1..2]` 压暗 EQ 归零并保持线性透明；DSP 管线维持平直 `25 Hz HPF` 并在 `<= 0.85` 幅值走 `1:1` 线性无损输出（仅 `>0.85` 柔限至 `<=0.95`），且运行期改用独立 `AAudio` 48 kHz float32 输出脱离 Unity 混音器压缩/限幅干扰；
   - `map_ala_rpm_to_mod_gear()` 废除按挡分段跳变公式（此前升降挡/收油触发 `-2,076..-4,033 RPM` 断崖），改用统一 `C¹` 连续单调映射：`4,000 → m_idle (3950)`、`4,000..13,514 → u^1.45` 连贯推至 `m_shift (~11,800)`、`13,514..15,000` 平滑延展至 `m_limit (~12,500)`；`upshift_lock_s` 收紧至 `0.012 s`。
2. **`F1_STEM_FLAG_SHARED_ON_OFF` 同源相位锁相、8 锚点优选与 `44%` 宽交叉窗**：
   - 新增 `sync_shared_on_off_phases()` 在每次调用 `eval_rpm_band_layer_stereo()` 之前对齐 `ON`/`OFF` 共享游标，并修复 `cam_mode == 0` 时 `off_arr` 漏回落至 `bank->int_off` 的 bug；
   - 资产端舍弃先前 `500 RPM` 密集窄窗（实机验证谐波阶次跨步跳变仍会引发“哆来咪”台阶），改为 `curate_smooth_anchors(..., target_anchors=8)` 筛选 8 个同总线干净锚点并搭配 `assign_wide_coherent_windows`（`4150..4650 RPM` 怠速交接、运行期 `hw = 0.44 * dr` 宽等功率窗、全层 `max_overlap == 2`）；`MCL39` 切换至 `ffdc64c3`（`gear=7`）+ `7ce2fb69` 等干净总线并跳过 `sub#40/#28/#65/#149/#197`，`PU 5..9` `assign_vrc_fmod_windows` 上限增至 `460 RPM`。
3. **重刹连续回落（`7,350..11,800`）、错峰 28 ms 降挡顿挫/回火与瞬态平衡**：
   - 更新 `coast_brk_hold`/`heavy_brake` 门槛（入锁 `raw_ped < 0.12`，释放 `>= 0.16`），`spd_env` 调整为 `20..86 m/s → 7,350..11,800 RPM`（幂次 `0.85`）、入刹偏差锁存 `[-1800, 1500]`（`τ = 0.50 s`），出弯给油立即清空 `cscd`；
   - 解决先前回火与换挡拨片同帧碰撞过响的问题：资产端 `gear_up` 标定至 `0.048..0.052 RMS`、`gear_down` `0.062..0.068 RMS`、`backfire` `0.056..0.066 RMS`（峰值封顶 `<= 0.46`），DSP 将升/降挡拨片定为 `0.78f`/`0.76f`、切扭矩提升至 `0.68f`/`0.64f`、`downshift_cut_s=16 ms`、`110 ms` 补油（`0.62` 负载）、低频胸腔补偿降为 `0.16f`，并引入 **`28 ms` 回火延迟**（`downshift_pop_delay_s`）与收敛后的红牛卡痰（`0.62f` thump + `0.42..0.72` backfire）/ 跟进回火（`0.48f`）。
4. **全相位/插值/平滑转速 `double` 升级（2026-12-16 根除长循环 ULP 音阶台阶）**：将 `oneshot_voice_t.{pos, pitch}` 与 `dsp_state_t.{rpm, mod_rpm_smooth, lim_hold_rpm, on_phase[], off_phase[], trans_phase, turbo_phase, mguk_phase, limiter_phase}` 由 `float` 升级为 `double`，新增 `clampd_fast()`，并将 `sample_pcm_cubic()`（`double fl = floor(phase); int i0 = (int) fl; float frac = (float) (phase - fl);`）、`sample_stem_stereo()`、`map_ala_rpm_to_mod_gear()`、`sync_shared_on_off_phases()`、`eval_rpm_band_layer_stereo()`（4 条相位推进路径全覆盖）、`trigger_oneshot()` 及 `engine_sound_dsp_process()` 全部切换至 `double`。

### 3.3 声学实测、Host C DSP/mmap 与构建契约验证 `[V]`

- **`scripts/build_real_f1_banks.py` (`--codec pcm16`) + `audit_rebuilt_aeng.py`**：实测产出 `116,573,554 B`（`111.17 MiB`）/ `248` stems（`PCM2: 186, PCM1: 62`，无冗余 `VIEW_EXT`），全 `20` 有效频段层 `max_overlap == 2`（`>=3` 重叠 `0`）、不稳定低转短采样 `0`；功率域 24 频段 Log-Mel 与阶次扫频验证 `PU 3 MCL39 INT_ON` 达 `triMel_flux_max=0.103`、`order_flux_max=0.329`、`dCent_max=104 Hz`、`gw=0.019..0.065`（零啸叫），`PU 0..4` 全部 `triMel_flux_max=0.063..0.109`、`dCent_max=38..104 Hz`。
- **Host C DSP 回归 + FFT 检验（`scratch/test_dsp` `-DFMOD_HOST_TEST -O2 -Wall -Wextra` `0` 警告 + `check_fft_centroids.py`）**：
  - 验证 `fmod_bank_register_aeng_mmap`（含 `off=123` 非页对齐切片与 `off=0` 整包）解码 `PU 3` 帧数与浮点样本与内存加载逐字节全等；
  - 合成、`FADPCM`（`57.7/57.9 dB`）、`VORBIS`（`44.8/43.0 dB`）及全部 **`20` 路（`10` PU × `cam=1/0`）sweep 均达 `NaN=0`、`clips=0`、`silent=0`**，`10` 项压力测试全绿：
    - **低转喘振复现测试（`PU3 MCL39 T-Cam`, `thr=0.38`）**：`Ala=5487 RPM / spd=11.8 m/s` 测得 `250ms RMS ratio=1.17x`（`100ms` lags `0.8..2.0s` 自相关最大 `0.15`），`Ala=6400 RPM` `ratio250=1.19x`；
    - **全圈升档-重刹-出弯（`Full-Lap PU2 RB21`）**：升挡段 `10,217..11,719 RPM`；重刹 `11,631 → 7,733 RPM`（`blend=1.00`，错峰收敛后降挡峰值 **`0.708`** 对稳态 RMS `0.146`，满足 `1.45x..0.72` 无过冲过爆门槛）；出弯全油 `exit blend=0.006` 且 `mr=11,587 RPM`；
    - 全 `16` 条压力 WAV `>0.96` 截断为 **`0`**，`>0.82` 占空 **`0.00000`**（最高峰 `0.780`）。
  - **前置 `8.1.0 (200151)` 与 `8.1.0 Beta 2 (200153)` Android 构建与产物校验记录（`[V]`）**：`200151` 轮串行 `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease`（`3m 44s`）及 `--tests EngineSoundAssetAndConfigTest --rerun-tasks` 全绿；升级 `8.1.0 Beta 2 (200153)` 更新 27 个 RVA 后，再次全新校验 `./gradlew --stop && ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --console=plain && ./gradlew --stop` 退出码 `0`（`BUILD SUCCESSFUL in 16s`，`EngineSoundAssetAndConfigTest` `4` tests / `0` skipped / `0` failed）；`readelf -d` 证实 `libala-core.so` 链接 `libaaudio.so`，`nm -D`/`strings` 含 `Java_tools_alamobile_mod_NativeBridge_loadEngineSoundBankFile` 与 `EngineSoundAAudio`，`apksigner` 确认模块包 `app-release.apk`（`12,831,482 B`）为 `CN=AlaMobileTool`（`e0bc20a5...`）；用户产出的 Beta 2 共存包 `安装包/Ala Mobile Pro 8.1.0 Fix 2.apk`（`807,657,085 B`，`versionCode='200153' versionName='8.1.0 Fix 2'`，NPatch `875` `builtinExternalModule=true`，`Takotsubo.jks` SHA-256 `b3720382...3a57`）实测 `assets/f1_pu_banks.aeng` 维持 `Stored 0%`（`116,573,554 B`，CRC `0x82d005b3`，`header_offset=690896663`）且 `assets/` 无异常压缩项。
- **长循环相位精度 Host 回归（`native/tests/test_engine_sound_phase.c`，仅 `-DFMOD_HOST_TEST -O2 -Wall -Wextra -Werror`，不进 `native/CMakeLists.txt`）与实机验收 `[V]`**：
  - 8.0s（`384,000` 帧）合成双谐波循环与真实 `PU 3`（`f1_pu_banks.aeng`）均先预热 `6.5s`（推入 `>262,144` 帧区）再执行 `9.0s` `g=9` 慢加速（`raw_rpm: 12300→13760`），65536 点 FFT 抛物线插值追踪 2× 阶次：合成 `[SYNTH 8s g=9] steps=89 nan=0 clips=0 max_err=1.18 RPM max_step=19.40 RPM min_diff=11.93 RPM max_flat_run=0 -> PASS`；真实 `[REAL PU3 g=9] steps=89 nan=0 clips=0 max_step=54.04 RPM jumps_over_80=0 -> PASS`。
  - 串行 `./gradlew --stop && ./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease --console=plain && ./gradlew --stop` 退出码 `0`（`BUILD SUCCESSFUL in 3m 34s`，`EngineSoundAssetAndConfigTest` 4/4、`LiveryOptimizationTest` 12/12）；`app-release.apk`（`12,831,482 B`）离线核验 `libala-core.so` SHA-256 `a0903320d3a65d04793ceddfc4a5298641df4148d9ea1d2bd04f53f2b3e1a4a9` 一致、`llvm-objdump` 证实 `0x37a20..0x3c250` 含 ARM64 `fdiv/fmul/fsub/fadd d*` 双精度指令、`apksigner` 证实 `CN=AlaMobileTool`（`e0bc20a5...e574`）；覆盖装入 `MEIZU_20` 后用户实驾确认“OK，消除了”。

---

## 4. 已否决的方案

1. **纯程序化公式合成 + 实时回调裸 `sinf()` 振荡器 `[X]`** — 高频纯音蜂鸣失真，已删除。
2. **早期杂源 `6.05 MB` `AENG v2` 塞进模块 `assets/` `[X]`** — 真实度差且膨胀模块 APK，已外置至共存游戏包 `AENG v3`。
3. **跨车队硬拼 `21` 队异源声库 `[X]`** — 拼贴断层严重，收敛为 `10` 套纯净动力单元（`2023` 四商+迈凯伦独立、`2026` 五商）。
4. **人工 `24 Hz` 断油方波斩波与直接按 `1:1` 映射 `4k–13k RPM` `[X]`** — 导致高转高频锯齿抖动与 `2~8` 挡声音全部挤死在 `11k–13.5k`，已废除并改为挡位展开 + 慢衰减锯齿滤波。
5. **用文件名字符串（`*redline*`）一刀切删层 + `2.5s/-q 6.0` 过度极限压缩 `[X]`** — `W16 Broadcast` 与 `FA26` 的平滑真限转切片被连带误杀，长循环呼吸感受损；在 `200 MB` 预算内已改由 `measure_am_stats` + 双频 `86%` 交叉窗量化封装为 `41.68 MiB` 高音质长循环（`-q 7.2`、`9–12.8s`、`>=3` 频段重叠归零）。
6. **对微小瞬态做 `3.5–6x` 盲目等响度放大与“过度降噪 (`220Hz HPF` / `0.020 RMS`)”两种极端 `[X]`** — 盲目放大顶出“爆炸声”，而早期 `220Hz HPF` 矫枉过正又砍光了降挡胸腔厚度与红牛卡痰；最终改用 `35–38 Hz HPF` + 分角色温和定标（`0.040–0.068 RMS`、`max_boost <= 3.2x`）、`4 ms` 淡入与 `0.45s` BOV 冷却实现两全。
7. **读取 `IRDSDrivetrain+0x80 (turboRPM)` 估算涡轮负载 `[X]`** — 经 `ProcessTurbo (0x1AE3000)` 反汇编证实该字段为只读静态常量，导致怠速即满载啸叫；已改用 `turboAirPresure (+0x84)` + `wastegate (+0x8C)` + 转速联算。
8. **车尾视角复用 Unity `AudioSource` 3D 距离滚降 + 多普勒 + `14` 采样 Haas 梳状滤波 + `7.2 kHz` 压闷 `[X]`** — 叠加多频段宽窗交叉叠混后导致明显变调与金属电子味，且尾随视角加速衰减、松油切回第 1 人称跳变；已彻底删去 Haas 延迟线、开放 `13.2 kHz` 尾随曲线并经 `AudioSource` ICall 锁定 2D 输出。
9. **极窄 `52–130 RPM` 硬切交叉窗 + `IDLE FIXED_PITCH` + 静态 8 阶梯降挡常数 `f1_brk_ladder` `[X]`** — 实机 `MEIZU_20` 试驾反馈“音调跳变，像唱歌哆来咪发唆一样”：窄窗 `25 ms` 硬切换导致 V6 谐波主峰跨度跳变，`idle FIXED_PITCH` 锁死低转，而 `f1_brk_ladder` 每挡平直踏步 + `9 ms` 硬切；同时 `unlock_steer_angle` `250 行/秒` 冲掉了 native 日志。已全面重构为 `0.43*dr` 双频平缓淡化及 `3s` 转向日志限频。
10. **旧 `brk_floor` + 无界 `(rpm - 12500)/2200` + `fminf(normal_mod, cascade_settled)` 降挡包络及 `<=320 B` 采样截断 `[X]`** — 实机复测发现入弯重刹若未顶在 `12,500+ RPM` 或位于 4/5 挡，公式在 `75 ms` 内立即崩跌 `-1,500..-2,648 RPM` 且 `spd_droop` 在 `0.28s` 饱和将音调压入 `4,500–6,450 RPM`（“瞬间就沉到最低转去了”），同时 `f_corn[0..2]={0.30..0.42}` 使 `Ala 10,000` 出弯发虚、`len(smp.data)<=320` 误删 RB21 `4` 条 `288–320 B` `ug` 顿响。已彻底改用 `spd_env` 车速连续锚定 + 入刹偏差锁存、抬升 `f_corn` 并下调短样本门槛至 `64 B`。
11. **直读 `IRDSDrivetrain+0xB8 (throttleInput)`、`tanhf(0.9x)/0.94` 全幅软削波、多总线宽叠混、按挡分段跳转公式及保留原生风噪 `[X]`** — `idt+0xB8` 在 `>20 m/s` 被每帧清零触发出弯虚假刹车锁、`tanh`/分段 EQ/多总线叠混造成电子音、分挡曲线导致 `-2,076..-4,033 RPM` 跳音；已切换为 `icinp+0x16C/+0x174` + `idt+0xB4`、`C¹` 统一连续曲线、平直母带 + `transparent_soft_clip`、`ON/OFF` 相位锁相及 `WindSoundUpdate` 风噪静音。
12. **复用 Unity `EngineCreator::OnAudioFilterRead` 混音链 + `15–17` 站极窄 `500 RPM` 交叉窗 + 同帧叠发 `1.15f/0.92f` 降挡/回火 + 有损 Vorbis `q7.2` 重复存储 `VIEW_EXT` `[X]`** — 2026-12-13 `MEIZU_20` 实测反馈“依旧一段一段哆来咪发唆、像失真吉他、顿挫大得离谱”：已通过独立 `AAudio` `48 kHz` 直出、`8` 锚点 `0.44*dr` 宽平滑窗、`MCL39` 换总线（`ffdc64c3`）并踢出 `sub#149/#197`、去冗余 `EXT` 改存无损 `PCM1`/`PCM2`（`111.17 MiB`）+ `mmap`、`28 ms` 错峰回火与收敛瞬态定标解决。
13. **32-bit `float` 相位累加器 + 从 `phase=0` 跑 `<1s` 的短 sweep 验收 `[X]`** — 2026-12-16 `MEIZU_20` 实机复测仍报“越到高速加速越慢越像哆来咪发唆一节一节往上走”：32-bit `float` 游标在 `48 kHz` 下越过 `131,072` 帧（`2.73s`）/`262,144` 帧（`5.46s`）后 `ULP` 劣化至 `1/64`–`1/32`，将缓慢升调量化成 `+188..+375 RPM`（`>0.5` 半音）离散台阶，而短 sweep 从零起步永远跨不过阈值导致漏报；同时否决“把所有长循环硬裁到 `<2.7s`”（破坏自然呼吸感）。已将全部相位/插值链路升为 `double` 并新增 `6.5s` 预热中段扫频回归 `native/tests/test_engine_sound_phase.c`。

---

## 5. 待验证

1. **其余 `9` 套 PU 听感与全场景验收 `[?]`**：`2026-12-16` `MEIZU_20` 已实证 `out=aaudio sr=48000 xrun=0` 且 `PU 3 (MCL39)` 高挡慢加速“哆来咪”离散音阶彻底消除（`[V]`）；仍待复测：① 其余 `9` 套 PU 实际听感及 `10-PU` 离线审计查出的 `15/135` 条怠速/非主驱音高标签偏差（`>1.5%`）可闻性；② 运行时关闭开关无损归还原生 3D 声浪；③ 错峰 `28 ms` 降挡回火、原生去风噪与低转无喘振全场景覆盖。
2. **第三方外置 `.bank` 热替换扩展样本 `[?]`**：`EngineSoundBankLoader` 已内置 `Android/media/com.Takotsubo.AlamobileFormula/engine_sounds/` 扫描与 `F5VT` 运行期解码，实机更多用户自备 `.bank` 样本待测。

---

## 6. 升级检查清单

游戏引擎升级时（参考 [`../TECHNICAL_ANALYSIS.md`](../TECHNICAL_ANALYSIS.md#附录-l引擎变速箱与声浪关键地址表810-200151) 附录 L），按以下清单核验后方可放行新 `VersionGate`：

1. 重核 `OffsetTable.kt` 内 `9` 个模块 hook RVA 与 `18` 个 Unity/Engine 引用函数 RVA（特别是 `EngineCreator::OnAudioFilterRead`、`EngineAudio::Update`、`EngineAudio::onCamChanged`、`IRDSSoundController::GearShiftUpdate`、`IRDSSoundController::WindSoundUpdate`、`ComputeErsTorqueContribution` 及 `9` 个 `AudioSource` setter ICall thunk）。
2. 重核 `engine_sound_hook.c` 头部全部 `OFF_EA_*`、`OFF_EC_*`、`OFF_IDT_*`、`OFF_ICINP_*`、`OFF_CM_*`、`OFF_SC_*` 字段偏移（尤其是 `wastegate (+0x8C)`、`turboAirPresure (+0x84)`、`throttle (+0xB4)`、`clutchInput (+0x134)`、`revLimiterRPM (+0x1AC)`、`isShiftting`/`shiftingUp`/`Down`、`EngineAudio::wrpm (+0x108)`、`carModifier (+0x210)`、`icinp (+0xE8)`、`_inputTorque (+0x174)`、`actualInputTorque (+0x16C)`、`actualBrake/_brake (+0x170/+0x178)`、`carSpeed (+0x84)`、`windSource (+0x108)`）。
3. 遍历新版游戏 `catalog.json`、`grounderacars`/`activeaerocars` bundle 中是否存在增删车队，校准 `TEAM_COUNT`、`CarCatalog` 与 `g_team_profiles[]` 索引。
4. 若重构游戏共存包，`VersionGate.SUPPORTED_COEX_FIX` 须对齐并串行运行 `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease`，确认 `EngineSoundAssetAndConfigTest` 全绿；打包游戏 APK 时强制保持 `assets/f1_pu_banks.aeng` 与全部 `.bundle`/音视频为 `Stored 0%`。
