# 真实 F1 引擎声浪系统工程笔记

> 状态：**活跃** · 最后编纂：2026-12-16
> 一句话结论：将源自真实 F1 25 驾驶舱声库（`2023` 地效 `5` 商 `FW47/SF25/RB21/MCL39/A525`，`FMT 0x92` 零转码 `FSB5 Vorbis`）与 VRC FA26（`2026` 空力 `5` 商，`FMT 0x50` `Ogg Vorbis -q8`）编译为完整 **FMOD Studio 运行时图 `AENG v4 / FGR4`**（`10` 套动力单元、`1,544` subsongs、`166,590,704 B` ≈ `158.87 MiB`，随共存版 `Ala Mobile Pro 8.1.0 Fix 2` `Stored 0%` 分发）；运行期经 `EngineSoundBankLoader`（`media` 覆盖优先于 `AssetManager.openFd`）+ `fmod_bank_register_aeng_mmap` 只读零拷贝映射，`fmod_graph_engine` 以 `200 Hz` 控制拍、`160 MiB` 异步 `int16` 环绕填充缓存（`2` 个 `NICE=+10` `fgr4-dec` 线程）、IEEE-754 `double` 相位驱动原厂包络/曲线/过渡/声部，并由独立 `AAudio` `48 kHz` 立体声流（`native/src/aaudio_output.c`，`4` 次失败自动回落 Unity 2D）绕开 Unity 混音器直出；2026-12-16 修复 `vorbis_parse_modes` 有序码本、`FMT 0x92` 量程跨度 seek / `0x5220` 半开 `[min, max)` / `RB21` 64 声部饱和与 `FMT 0x50` `curveShape` 后，已在 `MEIZU_20` 实驾确认 `PU 3 (MCL39)` 听感正常（「可以，目前迈凯伦地效听起来不错」）。
> **对应实现**：`native/src/aaudio_output.h`、`native/src/aaudio_output.c`、`native/src/engine_sound_hook.h`、`native/src/engine_sound_hook.c`、`native/src/fmod_graph_engine.h`、`native/src/fmod_graph_engine.c`、`native/tests/test_engine_sound_phase.c`、`native/tests/test_fmod_graph_render.c`、`native/src/fmod_bank_loader.h`、`native/src/fmod_bank_loader.c`、`native/third_party/stb_vorbis.c`、`native/src/ala_core.c`、`native/CMakeLists.txt`、`scripts/build_real_f1_banks.py`、`app/src/main/assets/fsb5_vorbis_setups.zbin`、`app/src/main/kotlin/tools/alamobile/mod/EngineSoundBankLoader.kt`、`app/src/main/kotlin/tools/alamobile/mod/AlaMobileModule.kt`、`app/src/main/kotlin/tools/alamobile/mod/NativeBridge.kt`、`app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt`、`app/src/main/kotlin/tools/alamobile/mod/config/ModConfig.kt`、`app/src/main/kotlin/tools/alamobile/mod/config/ConfigReceiver.kt`、`app/src/main/kotlin/tools/alamobile/mod/ui/CustomIcons.kt`、`app/src/main/kotlin/tools/alamobile/mod/ui/screen/configure/ConfigurePagerMiuix.kt`、`app/src/main/kotlin/tools/alamobile/mod/ui/viewmodel/ConfigViewModel.kt`、`app/src/main/kotlin/tools/alamobile/mod/util/VersionGate.kt`、`app/src/test/kotlin/tools/alamobile/mod/EngineSoundAssetAndConfigTest.kt`
> **原理基础**：游戏侧 `IRDSDrivetrain`、双时代混动、52 车参数矩阵与原厂声浪高频颤动/生硬爆炸声机理见 [`../TECHNICAL_ANALYSIS.md`](../TECHNICAL_ANALYSIS.md#7810-引擎变速箱混动与原厂声浪系统) 第 7 章
> **适用游戏版本**：Ala Mobile `8.1.0 Beta 2`（`versionCode = 200153`；声库与共存载体沿用 `Ala Mobile Pro 8.1.0 Fix 2` 方案）
> **状态图例**：`[V]` 已通过源码/逆向/单测/Host DSP 压力验证/APK 产物验证 · `[?]` 待最终真机试听验收或后续扩展 · `[X]` 已证伪 / 已否决方案

---

## 1. 结论

1. **声库外置共生包（`AENG v4 / FGR4`）+ `media` 覆盖与 `mmap` 零拷贝架构 `[V]`**。声库 `f1_pu_banks.aeng` 升级为 `AENG v4 / FGR4`（`166,590,704 B` ≈ `158.87 MiB`，`10` 套 PU / `1,544` subsongs；`PU 0..4` 为零转码 `FSB5 Vorbis`，`PU 5..9` 为 `Ogg Vorbis -q8`），以 `Stored 0%` 存放在基于 `build/v8.1.0-beta2-coex-dec` 重打包的 `安装包/Ala Mobile Pro 8.1.0 Fix 2.apk`（`857,677,439 B` ≈ `818 MiB`）内 `assets/` 下（远低于 `200 MB` 单资产增量上限）；模块 APK 仅保留 `174,566 B` 的 `fsb5_vorbis_setups.zbin`（`161` 条 FMOD FSB5 Vorbis setup 词典）。运行期 `EngineSoundBankLoader.kt` 优先检查 `/sdcard/Android/media/com.Takotsubo.AlamobileFormula/engine_sounds/f1_pu_banks.aeng` 覆盖文件，未命中再通过共存包 `AssetManager.openFd` → `fmod_bank_register_aeng_mmap`（支持非对齐切片偏移）只读零拷贝映射。
2. **独立 `AAudio` 直出旁路（彻底绕开 Unity FMOD 混音爆音/失真） `[V]` / 其余 PU 与开关切换 `[?]`**。通过 `native/src/aaudio_output.h/.c` 链接 NDK `libaaudio.so` 搭建独立 48 kHz 立体声 float32 后台管理音频流（`LOW_LATENCY -> NONE` 回落、`3x burst` 缓冲、无锁 `errorCallback` 唤醒重连、暂停/停用 `350 ms` 淡出宽限与 `1000 ms` 运行心跳容错、`15 ms` 无爆音启停包络）。启用期主动停用并静音原厂 `EngineAudio` 音轨及 `EngineCreator.thisAS`，且在 `OnAudioFilterRead` 向 Unity 混音器输出纯静音而仅由 `AAudio` 线程调用 `engine_sound_dsp_process`（优先分发至 `fgr4_engine_process`）；2026-12-16 `MEIZU_20` 实机日志已证实 `out=aaudio sr=48000 xrun=0`（`PU 3 MCL39`）直出正常。若硬件连续 `4` 次开流失败则自动永久退回 Unity 2D 路径，运行时关闭开关则经 `restore_ea_stock_sources` 无损归还原厂 3D 声浪（热切恢复与其余 PU 听感待复测）。
3. **完整 FMOD Studio 图编译器 + 统一 C 运行时（取代手工 `8` 锚点切片） `[V]`**。弃用手工裁切的 `8` 锚点静态 `AENG v3`，改为由 `scripts/build_real_f1_banks.py` 直接编译原厂 `.bank` 完整节点图至 `FGR4` 二进制块，由 `native/src/fmod_graph_engine.{h,c}` 按 `200 Hz`（`240` 帧 / `5 ms`）控制步执行参数 seek/命令（`CMD`）/条件（`COND`）/音轨等待（`WAIT`）/多重容器（`MUIT`）/曲线（`CURV`/`CTRL`）/双二阶 EQ 总线（仅保留 legacy `f1_voice_bank_t` 路径服务用户外置 AC `.bank` 覆盖）。
4. **车速锚定重刹、错峰 28 ms 回火/收敛瞬态与除颤除风噪 `[V]` / 真机听感 `[?]`**。`idt+0xB4` + `icinp+0x16C/+0x174` 真油门直通、车速锚定重刹阶梯（`FGR4` 中通过 `GEAR_K[9]` 将车速与挡位映射至连续 F1 转速及 `F125_GRAPH` `0.018s` 指数平滑）、`WindSoundUpdate` 静音原生风噪；外置 legacy AC `.bank` 仍保留原错峰回火与 `transparent_soft_clip` 管线。
5. **早期双窗挂载 + 运行时单一事实源开关 `[V]`**。`ModConfig.DEFAULT_ENABLE_REAL_ENGINE_SOUND = true`（杂项页开关「真实 F1 引擎声浪」），并在 `AlaMobileModule` 早期路径与 15s 延迟重读路径同步挂载与热切换。
6. **`64-bit double` 相位累加与中段预热回归根除“哆来咪”离散音阶 `[V]`**。在 legacy 路径与新版 `fmod_graph_engine.c` 声部采样游标中全链路使用 IEEE-754 `double` 相位与插值累加，彻底消除长循环（`>2.73s/5.46s`）32-bit `float` ULP 劣化导致的 `188–375 RPM` 半音离散音阶；经 `test_engine_sound_phase.c` `REAL FGR4 PU3 g=8` 与 `MEIZU_20` 实驾双重确认。
7. **解码卡顿、断音/混音杂乱、`RB21` 64 声部饱和与 `FA26` 半油门塌陷 `5` 项根因修复 `[V]` / 其余 `9` 套 PU `[?]`**。修复 `vorbis_parse_modes` 有序码本拒收 `run == 0` 导致的解包失败、新增 `160 MiB` `int16` wrap-padded 异步预解缓存（`2` 个 `NICE=+10` `fgr4-dec` 工作线程 + LIFO + 温和预热 + 启动竞态消除）、`FMT 0x92` 量程跨度 seek 缩放与 `0x5220` 半开条件、`8.5e-3f/1.0e-2f` 循环静音门限以及 `FMT 0x50` `CURV` `curveShape` 烘焙后，Host `138.58s` 实测遥测全 `10` PU 断音归零；`MEIZU_20` 实驾确认 `PU 3 (MCL39)` 正常（“可以，目前迈凯伦地效听起来不错”），其余 `9` 套 PU 待实驾验收。

---

## 2. 依据

### 2.1 MOD 来源与 `10` 大动力单元（`AENG v4 / FGR4`）参数拓扑 `[V]`

| PU 编号 | 时代 | 映射车队（`teamIdx`） | 上游 `.bank` 来源（`scripts/build_real_f1_banks.py`） | `AENG v4 / FGR4` 编译拓扑与增益标定 |
| :--- | :--- | :--- | :--- | :--- |
| `0` | `2023` 地效 | Mercedes (`0`) / AstonMartin (`3`) / Williams (`4`) | `Williams_FW47_F1_25_Sound_v1.0` (`Centered` 50/50 居中混音) | `flg=1 gain=2.15 tau=0.018 27.66M` · `P=37 B=243 Cpt=162246 Ctrl=1826 Cond=1977 Cmd=327 W=439 M=15 Sub=279` |
| `1` | `2023` 地效 | Ferrari (`1`) / Haas (`8`) / AlfaRomeo (`9`) | `Ferrari_SF25_F1_25_Sound_v1.0`（+ wind bass 70% + turbo 70%） | `flg=1 gain=2.10 tau=0.018 46.67M` · `P=43 B=286 Cpt=265312 Ctrl=3236 Cond=3668 Cmd=507 W=837 M=105 Sub=481` |
| `2` | `2023` 地效 | RedBull (`2`) / AlphaTauri (`7`) | `RB21_Honda_F1_25_Sound_v1.0`（turbo 70% + transmission 35%） | `flg=1 gain=2.08 tau=0.018 9.53M` · `P=23 B=170 Cpt=96937 Ctrl=847 Cond=531 Cmd=134 W=368 M=21 Sub=132` |
| `3` | `2023` 地效 | McLaren (`5`，MCL60 独立区分) | `McLaren_MCL39_F1_25_Sound_v1.0` (`Centered` 50/50 居中混音) | `flg=1 gain=2.30 tau=0.018 30.98M` · `P=43 B=213 Cpt=151546 Ctrl=1800 Cond=2033 Cmd=362 W=482 M=20 Sub=268` |
| `4` | `2023` 地效 | Alpine (`6`，Renault A523) | `Alpine_A525_F1_25_Sound_v1.0` (`Centered` 50/50 居中混音) | `flg=1 gain=2.05 tau=0.018 35.57M` · `P=45 B=190 Cpt=207009 Ctrl=2604 Cond=2845 Cmd=374 W=578 M=19 Sub=289` |
| `5` | `2026` 空力 | Mercedes (`10`) / Williams (`14`) / McLaren (`15`) / Alpine (`16`) | `VRC FA26` (`mercedes_w17_f125.bank`：`engine_int+turbo+backfire_int`) | `flg=2 gain=0.62 tau=0.000 1.69M` · `P=3 B=9 Cpt=477 Ctrl=19 Cond=16 Cmd=0 W=22 M=1 Sub=19` |
| `6` | `2026` 空力 | Ferrari (`11`) / Haas (`19`) / Cadillac (`20`) | `VRC FA26` (`ferrari_sf26_f125.bank`：`engine_int+turbo+backfire_int`) | `flg=2 gain=0.77 tau=0.000 1.91M` · `P=3 B=9 Cpt=477 Ctrl=19 Cond=16 Cmd=0 W=22 M=1 Sub=19` |
| `7` | `2026` 空力 | RedBull (`12`) / VCARB (`17`) | `VRC FA26` (`redbull_rb22_f125.bank`：`engine_int+turbo+backfire_int`) | `flg=2 gain=0.78 tau=0.000 1.64M` · `P=3 B=9 Cpt=477 Ctrl=19 Cond=16 Cmd=0 W=22 M=1 Sub=19` |
| `8` | `2026` 空力 | AstonMartin (`13`) | `VRC FA26` (`aston_martin_amr26_f125.bank`：`engine_int+turbo+backfire_int`) | `flg=2 gain=1.17 tau=0.000 1.58M` · `P=3 B=9 Cpt=477 Ctrl=19 Cond=16 Cmd=0 W=22 M=1 Sub=19` |
| `9` | `2026` 空力 | Audi (`18`) | `VRC FA26` (`audi_r26_f125.bank`：`engine_int+turbo+backfire_int`) | `flg=2 gain=0.86 tau=0.000 1.65M` · `P=3 B=9 Cpt=477 Ctrl=19 Cond=16 Cmd=0 W=22 M=1 Sub=19` |

### 2.2 容器二进制契约（`AENG v4 / FGR4` 与 `F5VT`；`AENG v3` 已归档 `[X]`） `[V]`

1. **`AENG v4 / FGR4`（当前主容器，`f1_pu_banks.aeng` 实测 `166,590,704 B` ≈ `158.87 MiB` / `10` PU / `1,544` subsongs）**：
   - **24B 文件头**（`fgr4_aeng_hdr_t` `<4s5I`）：`magic="AENG"`、`version=4`、`sample_rate=48000`、`num_pu=10`、`reserved0=0`、`reserved1=0`；
   - **10×64B `PuToc` 表**（`fgr4_pu_toc_t`）：`(blob_offset:u64, blob_size:u32, pu_flags:u32, master_gain:f32, rpm_smooth_tau_s:f32, idle_rpm:f32, limit_rpm:f32, label[32])`；`FGR4_PU_FLAG_F125_GRAPH = 1`、`FGR4_PU_FLAG_FA26_SEEK = 2`；
   - **自包含 `FGR4` blob**（96B `fgr4_blob_hdr_t` `version=1`）：顺序封装 `fgr4_param_t` (28B)、`fgr4_bus_t` (36B)、`fgr4_curve_pt_t` (8B)、`fgr4_ctrl_t` (20B)、`fgr4_cond_t` (12B，高位 `FGR4_COND_MAX_EXCL = 0x80000000` 表半开 `[min_val, max_val)`、`FGR4_COND_PARAM_MASK = 0x7FFFFFFF`)、`fgr4_cmd_t` (16B)、`fgr4_wait_t` (56B)、`fgr4_muit_t` (40B)、`muit_child` (8B)、`fgr4_subsong_t` (28B，`FGR4_CODEC_FSB5_VORBIS = 1` / `FGR4_CODEC_OGG_VORBIS = 2` / `FGR4_SUB_FLAG_PRELOAD = 1`) 与原始音频切片载荷；
   - **运行时定额与 APK 存储指纹**：`FGR4_CTL_BLOCK_FRAMES = 240`（`5.0 ms @ 48 kHz`）、`FGR4_MAX_ACTIVE_VOICES = 64`、`FGR4_CACHE_MAX_BYTES = 160 MiB`、`FGR4_PREWARM_BUDGET_BYTES = 144 MiB`；`安装包/Ala Mobile Pro 8.1.0 Fix 2.apk` 内 `assets/f1_pu_banks.aeng` 实测 `compress_type=0 (Stored 0%)`、`size=166590704`、`crc=0x8bb82e3d`、`hdr_off=690896663`。
2. **〔已取代〕`AENG v3`（历史手工 8 锚点容器，`116,573,554 B` / `248` stems，`[X]`）**：
   - 24B 文件头（`version=3`）+ `10×24B` `PuMeta` + `248×40B` `StemEntry` + 无损 `48 kHz` `PCM1`/`PCM2` 载荷；已被 `AENG v4 / FGR4` 取代，保留旧数据结构定义仅用于文档溯源，外置 `.bank` 覆盖仍走 `fmod_bank_loader.c` legacy `f1_voice_bank_t` 路径。
3. **`F5VT`（`app/src/main/assets/fsb5_vorbis_setups.zbin`，实测 `174,566 B`）**：
   - **12B 文件头**（`<4sII`）：`magic="F5VT"`、`count=161`、`raw_size=620451`，后接 `zlib(level=9)` 压缩的 `crc32 -> Vorbis setup packet` 词典，供 `fmod_bank_loader.c` 运行期将 `FSB5 Vorbis`（含 `AENG v4` 与外置 AC `.bank`）重构为标准 `OggS` 并交由 `stb_vorbis` 解码。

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
7. **`FGR4` 运行时图迁移定位的 `5` 项卡顿/断音/混音/塌陷根因与两项预期差异（2026-12-16 `MEIZU_20` 实录+遥测 1:1 复现）**：
   - **`vorbis_parse_modes` 拒收有序码本 `run == 0`**：`fmod_bank_loader.c` 此前 `if (run == 0) return -1;` 提前失败，而标准 Vorbis ordered codebook 允许 `run == 0`（仅跳过当前长度步进）；同时限制 `guard < 64` 并校验 `done == entries` 方可通过全部 `161` 个 setup CRC；
   - **音频卡顿 ≠ 性能掉帧**：实机“只有引擎声非常声音卡，跟性能没关系”对应解码/缓存饥饿与启动期 `PU 0` 重复激活，运行期改由 `160 MiB` `int16` wrap-padded 缓存（居中总线在解码期预下混单声道）+ `preload <= 32`（`EXT_RPMS` 条件交集）+ `2` 个 `NICE=+10` `fgr4-dec` 线程（LIFO 按需栈优先于温和预热，留 `16 MiB` 余量）+ `clear_active_fgr4_for_reload` / `retire_fgr4_engine` 解耦；
   - **`FMT 0x92` `SeekModulator` 量程比、重复 seek 与 `0x5220` 半开区间**：对 `MEIZU_20` 录屏 2（`93.78 s` `24.1s/40.8s/69.8s` 三处安静断音）及 `ala_tool_native.log`（`[272] g=5 f1g=3 f1rpm=12013 thr=1.00 v=3 sub=268/268 rms=0.001 xrun=0`）抓包后，在 Host 重放 `322` 行 `138.58 s` 实机遥测 1:1 复现出 `PU 3` 的 `3` 次断音（`145/265/340 ms`）及 `PU 0` `9` 次/`PU 1` `13` 次断音：逆向 F1 25 全部 5 套 `.bank` `MODB` `SeekModulator`（`flags=(4,0,0,1)` 占比 100%）证实 `speedAscending/Descending` 存储的是 `[0, 1]` **归一化量程比/秒**（如 `gear` `0.444444 * 9 = 4.0/s`、`ug` `0.15 * 10 = 1.5/s`、`bz` `19.801979 * 1.01 = 20.0/s`、`0` 表该方向瞬跳），未乘 `(max_val - min_val)` 使状态参数滞留；同时单 tick 重复调用 `step_parameter_seeks` 叠加偏移，`INST` 条件标志 `0x5220`（位 `0x200`）表示半开 `[min, max)` 边界重叠触发混音杂乱；
   - **`RB21` 64 声部饱和**：循环声部保持/起声门限 `2e-3 / 4e-3` 低于 FMOD `-42 dB (0.007943)` 静音底，使 `PU 2 RB21` 长期占满 `64/64` 声部（`min50=0.0193`），抬升至 `8.5e-3f / 1.0e-2f` 后降至 `max_v <= 55`；
   - **`FMT 0x50 (FA26)` `CURV` `curveShape` 丢弃致 `20 dB` 半油门塌陷**：实机遥测重放暴露 `PU 5..9` `20–34` 次半油门塌陷（长达 `585 ms`、`min50=0.008`）；审计确认每套 FA26 `.bank` 存在 `75–79` 个非零 `curveShape` 控制点（油门 ON `-0.76347` / OFF `+0.641739`、`±0.254719` 等功率交叉 `y(0.5)=0.70740`），按 `<ff` 线性解析丢失曲率张力；
   - **与 F1 25 演示视频的两处非 bug 差异**：① F1 25 演示包含游戏自身驾驶舱 `20–100 Hz` 风噪/胎噪/路肩低频（约 `+12 dB` vs 纯 `.bank`），`250–4000 Hz` 与原声库一致；② F1 25 演示走 `Split` 立体声分离，而 `FW47/MCL39/A525` 当前沿用原作者 `Centered` `50/50` 居中混音总线配置。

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

### 3.2 原声去失真保真、`C¹` 统一曲线、重刹阶梯与相位锁相（`AENG v3` 历史路径，现仅保留供外置 AC `.bank` 覆盖） `[V]`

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

### 3.2b `FGR4` 运行时图与异步缓存实现（2026-12-16 取代 `v3` 主路径） `[V]`

1. **`scripts/build_real_f1_banks.py` 图编译器 + `bake_fmod_curve()`**：解析 `FMT 0x92` 与 `FMT 0x50` 完整总线/条件/指令/曲线拓扑生成 `AENG v4 / FGR4`：`INST` 条件标志 `0x5220`（bit `0x200`）编码为 `COND_MAX_EXCL = 0x80000000` 并掩码 `COND_PARAM_MASK = 0x7FFFFFFF`；`MODB` `seek` 原样存入 `.aeng` 保持与已有 blob 兼容；`FA26` `<fffI` `CURV` 对非零 `curveShape` 用 `k = clamp(shape,-1,1)*10*ln(2)`、`u = expm1(k*t)/expm1(k)` 离散烘焙 `24` 段折线消除半油门塌陷。
2. **`native/src/fmod_graph_engine.{h,c}` + `fmod_bank_loader.{h,c}` 异步解码运行时**：
   - `200 Hz` 控制拍推进 `F125_GRAPH` 车速-挡位连续转速（`GEAR_K[9]`）与状态参数：按 `(eng->toc.pu_flags & FGR4_PU_FLAG_F125_GRAPH)` 仅对 F1 25 图将 `seek_up/seek_down` 乘以 `(max_val - min_val)`，并采用单遍 `step_parameter_seeks(eng, false) → run_cmd_passes(eng, 2, false) → snap_instant_params(eng)`；`eval_conds()` 解码 `FGR4_COND_MAX_EXCL` 执行 `v < c->max_val`；循环声部保持/起声门限提高至 `8.5e-3f / 1.0e-2f`；全部声部采样游标使用 `double`；
   - 新增 `fmod_decode_fsb5_vorbis_i16_48k()` / `fmod_decode_ogg_vorbis_i16_48k()` 输出 wrap-padded `int16_t`（居中总线直接 `l*mix_l + r*mix_r` 预下混单声道），配合 `160 MiB` LRU 缓存、`preload <= 32` 预设以及 `2` 个 `NICE=+10` `fgr4-dec` 工作线程（LIFO 按需请求优先于 `144 MiB` 上限的温和预热）；修复 Host 测试 `sync_decode` 遇 `CACHE_QUEUED` 抢占直接返回 `NULL` 的竞态。
3. **`engine_sound_hook.c` & `EngineSoundBankLoader.kt` 安全热切换与 `media` 覆盖**：新增 `g_fgr4_dsp_in_flight` 原子计数与 `retire_fgr4_engine()` / `clear_active_fgr4_for_reload()` 保证切车/重载零悬空读，日志行扩展为 `EngineSoundDiag: pu=%u(fgr4:...) f1rpm=%.0f f1g=%d v=%d sub=%d/%d cache=%.1fMB rms=%.3f pk=%.3f`；`EngineSoundBankLoader` 优先读取 `/sdcard/Android/media/com.Takotsubo.AlamobileFormula/engine_sounds/f1_pu_banks.aeng` 再回落游戏 APK `openFd`。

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
  - 8.0s（`384,000` 帧）合成双谐波循环与真实 `PU 3`（`f1_pu_banks.aeng`）均先预热 `6.5s`（推入 `>262,144` 帧区）再执行 `9.0s` `g=9` 慢加速（`raw_rpm: 12300→13760`），65536 点 FFT 抛物线插值追踪 2× 阶次：合成 `[SYNTH 8s g=9] steps=89 nan=0 clips=0 max_err=1.18 RPM max_step=19.40 RPM min_diff=11.93 RPM max_flat_run=0 -> PASS`；升级 `AENG v4 / FGR4` 后真实路径 `[REAL FGR4 PU3 g=8] steps=89 nan=0 clips=0 rms=0.1135 max_ds=0.1899 pk=0.2739 voices=2 -> PASS`（前期 `v3` `REAL PU3 g=9` 亦曾过 `max_step=54.04 RPM jumps_over_80=0`）。
- **2026-12-16 `FGR4` 全 10 PU + 实机遥测 Host 集成回归与双包实机验收 `[V]`**：
  - 全新 `-DFMOD_HOST_TEST -O2 -Wall -Wextra -Werror` 编译 `native/tests/test_fmod_graph_render.c` + `test_engine_sound_phase.c`（交接运行 `18s` 退出码 `0`）：`PU 0..4` 合成驱动 `rms=-20.94..-20.27 dBFS`、`min100=0.0448..0.0709`、`voices_max=10..54`（`PU 1 pk=0.995`、`PU 4 pk=0.982`、`clip=0`）；`PU 5..9` 合成驱动 `rms=-19.05..-17.79 dBFS`、`min100=0.0536..0.0785`、`voices_max=7..9`；真实 `MEIZU_20` 遥测 `PU 0..5` `min100=0.0564..0.0899`、`voices_max=7..55`；`PU 5..9` `9000 RPM` 半油门过渡（`0.10->0.50->0.90->0.50->0.10`）`min100=0.0833..0.0908`；`[pu3_async_prewarm ] wait= 850ms sub=268/268 cache=82.04MiB min_100ms_rms=0.0716 nan=0 clip=0`；输出 `[ALL 10 PUs + REAL ALA TELEMETRY PASSED]`；先前 `138.58s`（`322` 行）`MEIZU_20` 全 10 PU 遥测重放亦测得 `drops40=0 / drops100=0`；
  - 串行 `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease`（`EngineSoundAssetAndConfigTest` `4/4`、`LiveryOptimizationTest` `12/12`、`TEST XML 2026-12-16T13:41:14Z`；最终 `app-release.apk` `12,847,866 B` @ `22:51:37` 晚于最终 C 修改 `22:50:21`）、`build/v8.1.0-beta2-coex-dec` 重打包 NPatch `875` + `Takotsubo.jks` 终签产出 `安装包/Ala Mobile Pro 8.1.0 Fix 2.apk`（`857,677,439 B` ≈ `818 MiB` @ `22:53:31`，`compress_type=0` `166,590,704 B`），经方案 B 覆盖装入 `MEIZU_20`（`47s Success` + `2s Success`），用户实驾确认「可以，目前迈凯伦地效听起来不错」。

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
14. **手工 `8` 锚点优选 + `0.44*dr` 宽窗 + `AENG v3` 静态 `PCM1/PCM2`（及全量未压缩 PCM 塞入 `FGR4`） `[X]`** — 2026-12-16 用户对比 F1 25/AC 原 MOD 演示视频实测听感仍完全不一致（且全量 `1,544` subsongs 转未压缩 PCM 将撞破 `200 MB` 单资产预算）；已升级为零转码 `FSB5 Vorbis` + `Vorbis -q8` 的 `AENG v4 / FGR4` 运行时图，保留原厂全部总线、条件、包络与过渡行为。
15. **`vorbis_parse_modes` 有序码本拒收 `run == 0` 与实时线程/单线程未缓冲解码饥饿 `[X]`** — `run == 0` 提前报错会导致部分合法 `FSB5 Vorbis` subsong 无法解码，同时阻塞/饥饿直接引发实机“只有引擎声非常声音卡，跟性能没关系”；已允许有序码本 `run == 0` 并确立 `160 MiB` `int16` LRU 缓存 + `preload <= 32` + `2` 个 `NICE=+10` `fgr4-dec` 线程（LIFO 按需栈 + 温和预热）。
16. **`FMT 0x92` 未乘量程跨度 seek、单 tick 重复 `step_parameter_seeks()`、忽略 `0x5220` 半开 `[min, max)` 与低于 `-42 dB` 的 `2e-3/4e-3` 循环静音门限 `[X]`** — 2026-12-16 导致 `MCL39` 实录 `3` 次突然断音（`24.1s/40.8s/69.8s`）、条件重叠混音杂乱及 `RB21` `64/64` 声部饱和；已分别以 `FGR4_PU_FLAG_F125_GRAPH` span 缩放 + `snap_instant_params`、`FGR4_COND_MAX_EXCL (0x80000000)` 与 `8.5e-3f / 1.0e-2f` 门限根治。
17. **`FMT 0x50 (FA26)` `CURV` 按线性 `<ff` 解包丢弃 `curveShape` 及 `sync_decode` 宿主测试遇 `CACHE_QUEUED` 提前返回 `NULL` `[X]`** — 前者在实机遥测下引发 `PU 5..9` `20–34` 次长达 `585 ms` 的半油门 `20 dB` 塌陷，后者因预热工作线程抢先领走槽位造成 `test_fmod_graph_render` 偶发漏音误报；已分别以 `bake_fmod_curve()` 离散曲线烘焙与 `sync_decode` 等待 `CACHE_QUEUED` 完成解决。

---

## 5. 待验证

1. **其余 `9` 套 PU 实驾听感与声场偏好确认 `[?]`**：`2026-12-16` `MEIZU_20` 已实证 `AENG v4 / FGR4` 下 `PU 3 (MCL39)` 听感正常（「可以，目前迈凯伦地效听起来不错」`[V]`），旧 `AENG v3` 手工 `15/135` 标签偏差已随容器升级作废；仍待复测：① 其余 `9` 套 PU（`PU 0..2, 4..9`）实际听感，及合成扫频峰值逼近 `0 dBFS`（`PU 1 SF25 pk=0.995`、`PU 4 A525 pk=0.982`，`clip=0`）实驾是否可闻削波；② `FW47/MCL39/A525` 是否保留当前 `Centered` `50/50` 居中混音，或按偏好改成左右分离 `Split` 立体声 / 调低变速箱啸叫比例；③ 运行时关闭开关无损归还原生 3D 声浪。
2. **双目录路径收敛与 `EngineSoundAssetAndConfigTest` 默认路径 `[?]`**：`200153` 共存包重打包源目录是 `build/v8.1.0-beta2-coex-dec`，但 `scripts/build_real_f1_banks.py` 默认 `--out`、`EngineSoundAssetAndConfigTest.kt` 与 `test_fmod_graph_render.c` 默认参数仍指向 `build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng`（当前两处已手动同步字节一致）。
3. **第三方外置 `.bank` 热替换扩展样本 `[?]`**：`EngineSoundBankLoader` 已内置 `/sdcard/Android/media/com.Takotsubo.AlamobileFormula/engine_sounds/` 扫描（现优先于 APK `openFd` 加载 `f1_pu_banks.aeng` 测试覆盖）与 `F5VT` legacy `.bank` 运行期解码，实机更多用户自备 `.bank` 样本待测；推送过 `media` 覆盖包测试后若切回全量 APK 需记得删除覆盖文件。

---

## 6. 升级检查清单

游戏引擎升级时（参考 [`../TECHNICAL_ANALYSIS.md`](../TECHNICAL_ANALYSIS.md#附录-l引擎变速箱与声浪关键地址表810-200151) 附录 L），按以下清单核验后方可放行新 `VersionGate`：

1. 重核 `OffsetTable.kt` 内 `9` 个模块 hook RVA 与 `18` 个 Unity/Engine 引用函数 RVA（特别是 `EngineCreator::OnAudioFilterRead`、`EngineAudio::Update`、`EngineAudio::onCamChanged`、`IRDSSoundController::GearShiftUpdate`、`IRDSSoundController::WindSoundUpdate`、`ComputeErsTorqueContribution` 及 `9` 个 `AudioSource` setter ICall thunk）。
2. 重核 `engine_sound_hook.c` 头部全部 `OFF_EA_*`、`OFF_EC_*`、`OFF_IDT_*`、`OFF_ICINP_*`、`OFF_CM_*`、`OFF_SC_*` 字段偏移（尤其是 `wastegate (+0x8C)`、`turboAirPresure (+0x84)`、`throttle (+0xB4)`、`clutchInput (+0x134)`、`revLimiterRPM (+0x1AC)`、`isShiftting`/`shiftingUp`/`Down`、`EngineAudio::wrpm (+0x108)`、`carModifier (+0x210)`、`icinp (+0xE8)`、`_inputTorque (+0x174)`、`actualInputTorque (+0x16C)`、`actualBrake/_brake (+0x170/+0x178)`、`carSpeed (+0x84)`、`windSource (+0x108)`）。
3. 遍历新版游戏 `catalog.json`、`grounderacars`/`activeaerocars` bundle 中是否存在增删车队，校准 `TEAM_COUNT`、`CarCatalog` 与 `g_team_profiles[]` 索引。
4. 若重构游戏共存包，`VersionGate.SUPPORTED_COEX_FIX` 须对齐并串行运行 `./gradlew :app:testDebugUnitTest :app:lint :app:assembleRelease`，确认 `EngineSoundAssetAndConfigTest` 全绿；重打包 `200153` 共存包须使用 `build/v8.1.0-beta2-coex-dec`（并同步 `build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng` 直到脚本与测试默认路径统一），打包时强制保持 `assets/f1_pu_banks.aeng` 与全部 `.bundle`/音视频为 `Stored 0%`。
