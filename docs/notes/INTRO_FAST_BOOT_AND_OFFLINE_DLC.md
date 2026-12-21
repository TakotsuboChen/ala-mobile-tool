# INTRO_FAST_BOOT_AND_OFFLINE_DLC — 8.1.0 Fix 4/5 离线全量 DLC 与极速零卡顿开屏转场

> 状态：**活跃**（已上线：`Ala Mobile Pro 8.1.0 Fix 5` + `Ala Mobile Tool 1.0.6 Beta 5 (106250)`） · 最后编纂：2026-12-21
> 一句话结论：通过 `scripts/coex_bake_offline_dlc.py` 自动化离线内置全量 CDN DLC、原地等长修补 7 处 `libil2cpp.so`（0 字节漂移）、关闭 `boot.config` 开机 SD 卡权限弹窗（省 `2.23s`）与 Unity 原生开屏，并由模块侧硬件直出 `IntroVideoOverlay`（`SurfaceView` Z 序高于 `UnityPlayer` + 单层全屏 `160ms` 淡黑 + `150ms` 车库缓冲刷新 + `220ms` 淡出）与全内存 `AudioTrack(MODE_STATIC)` V10 声浪协同，实现冷启 `4.81s → 1.66s`（`-65.5%`）、0s 并行加载下开屏音画零卡顿及丝滑进车库转场。
> **相关文档**：[`docs/design/BUILTIN_NPATCH_DESIGN.md`](../design/BUILTIN_NPATCH_DESIGN.md)、[`docs/notes/DLC_GUARD_NOTES.md`](DLC_GUARD_NOTES.md)、[`.claude/skills/coex-apk-builder/SKILL.md`](../../.claude/skills/coex-apk-builder/SKILL.md)

---

## 1. 结论（发现）

1. **离线全量 DLC 自动化烘焙与清除更新检查（0 字节 RVA 漂移）** `[V]`：
   - `scripts/coex_bake_offline_dlc.py` 直接解析原始 `assets/aa/settings.json` 中的远端 catalog URL，自动拉取最新 CDN `catalog.json` 与全部远程 `.bundle`（校验 `m_BundleSize`）拷入 `assets/aa/Android/`（`Stored 0%`），改写 `catalog.json` 为纯本地 `RuntimePath`，清理官方底包未引用旧包（Beta 2 省 `99.8 MB`），剥离 `settings.json` 远端/缓存 hash 与依赖并设 `m_DisableCatalogUpdateOnStart = true`。
   - 对 `lib/arm64-v8a/libil2cpp.so` 执行 7 处原地等长指令修补（文件大小严格不变，不影响 `OffsetTable.kt` 任何既有 RVA）：强制已安装全部 DLC、短路 `CheckForNewDLCs` 与 `SynchronizeCatalogs`、跳过 `IntroLogoManager` 初始黑幕与 `videoPlayer.Prepare()/isPlaying` 等待，第 0 帧即显示加载条并满速并行加载 DLC 与主场景。
   - 同步彻底退役模块侧 `enableFixDlcStuck` 开关与 `native/src/dlc_guard_hook.c/.h`。
2. **冷启耗时 `4.81s → 1.66s`（`-3.15s / -65.5%`）的三层根因消除** `[V]`：
   - **`boot.config` 强制权限弹窗是最大黑屏元凶**：`assets/bin/Data/boot.config` 中 `android-force-sdcard-permission=1` 会令 Unity 每次冷启拉起 `GrantPermissionsActivity` 并触发 `500ms` `Activity pause timeout`，单步浪费 **`2.23s`**；改为 `0` 后完全消失。
   - **关闭加载转圈与 Unity 原生开屏**：`data.unity3d` 中置 `hasPROVersion=true`、`m_ShowUnitySplashScreen=false`、`m_ShowUnitySplashLogo=false`、清空 `m_SplashScreenLogos`，并将 `androidShowActivityIndicatorOnLoading` 由 `2 (Small)` 改为 `-1 (DontShow)` 消除一闪而过的中心小转圈。
   - **纯白 `#ffffffff` 无缝冷启必须保留 `unity.splash-enable=true`**：将 `colors.xml`、`styles.xml`、`values-v31/styles.xml`、`PlayerSettings.m_SplashScreenBackgroundColor` 及 `NPatchSplashActivity`/`UnityPlayerActivity` 统一为纯白，同时**保持 `unity.splash-enable=true`**（无图时 `com.unity3d.player.a.f` 充当纯白遮罩盖住未首帧前的黑色 `SurfaceView`）。
3. **开屏视频物理级零卡顿：仅禁用 `level0` 的 1 个 `VideoPlayer` + 原生硬件 `SurfaceView` 独立合成** `[V]`：
   - 原 `new_anim_correct.mp4` 携带无用 2.2kbps 静音 AAC 音轨（拉起 `c2.android.aac.decoder` + `-21333 us` 负时间戳）与 `has_b_frames=2`（`max output delay 23`），且 Unity 内置 `VideoPlayer` 在 `UnityMain` 上与 `Addressables.InitializeAsync()` + `109.6 MB` `activeaerocars` 资产加载正面竞争。
   - 解法：在 `data.unity3d` 仅把 `level0` 内的唯一 `VideoPlayer` 设 `m_Enabled=0`（不影响游戏内其他任何场景）；把 `new_anim_correct.mp4` 重编为 `1920x768`（屏幕 `0%..71.1%`，严格停在 `Loading...` 进度条 `73.5%` 上方，底 60px 柔边融入纯白 `#FFFFFF`）、无音轨 Constrained Baseline `-bf 0 +faststart`（`726 KB`）；由模块 `IntroVideoOverlay` 以 `ByteArrayMediaDataSource`（纯内存 0 磁盘 I/O）+ `SurfaceView(setZOrderMediaOverlay(true))` 经硬件 `MediaCodec` 直出 SurfaceFlinger，0% 占 `UnityMain`。
4. **Android `SurfaceView` Z 序与车库首帧缓冲刷新的三条铁律** `[V]`：
   - **Z 序必须在 `UnityPlayer` 之上**：`UnityPlayer` 的 `SurfaceView` 会用 `PorterDuff.Mode.CLEAR` 挖穿自身之下的全部兄弟 View，任何挂在 `index 0/1` 的全屏黑幕都会被完全挖空不可见；`IntroVideoOverlay` 宿主与全屏黑幕必须插入在 `UnityPlayer` 之上、`ala_tool_toggle` 之下（`findInsertIndexBelowOverlays`）。
   - **单层全屏黑幕统一接管转场**：`intro_hook.c` 拦截 `IntroLogoManager.Fade(to > 0.5f)` 改写为 `Fade(0->0, 0.20s)` 保持底层完整不动，由 Java 侧唯一 `MATCH_PARENT` 全屏黑幕用 `160ms` 统一淡黑整个屏幕（覆盖 Logo + 白底 + 加载条），彻底杜绝双层不同步造成的左/右/底三条黑边。
   - **进主场景必须等 `150ms` 车库缓冲刷新**：`isInMainMenu()` 命中 `handleMusicVolume.Start()` 时，`Garage_Baked` 首帧尚未渲染到 `SurfaceView`；若此刻直接淡出黑幕会闪回 `level0` 旧加载界面。必须在全屏黑幕 `alpha=1` 期间先撤除视频 `SurfaceView`，等待 `150ms`（`MENU_BUFFER_FLUSH_DELAY_MS`）让车库首帧覆盖显存，再以 `220ms` 平滑淡出。
5. **全内存 `AudioTrack(MODE_STATIC)` V10 声浪 + `MEIZU_20` 扬声器 51ms 哑音硬件实证** `[V]`：
   - `f1_v10_sound.mp3` 替换为短版 V10 声浪并统一重采样至 `48000 Hz`（对齐 Unity OpenSL ES / HAL 原生时钟）；`IntroSoundPlayer` 使用 `MediaExtractor` + `MediaCodec` 预解码为完整 PCM 并装入全内存 `AudioTrack(MODE_STATIC)`（`USAGE_MEDIA` + `CONTENT_TYPE_UNKNOWN`），进入主界面立即 `stop()` 并由 `MusicPlayer`（改为异步 `prepareAsync()`）即时接管主界面背景音乐。
   - **扬声器 ~0.33s 处一声极短哑音实证为 Flyme 硬件 PA 切换（非软件 bug）**：系统录屏（抓 `AudioFlinger` PCM 流）100% 干净零卡顿；系统 HAL logcat 实证 Flyme 游戏助手在开屏瞬间触发 `[SUPER_STEREO_SOUND] updateGameMode=true` → `PAL: handleCirrusSpDelta: mute speaker before delta change`（`speaker_delta_music` → `speaker_delta_movie`），将 Cirrus SmartPA 硬件音量寄存器静音 **`51ms`**。
6. **公网更新检查竞态根治：`ForceUpdateGate` 本地秒放行 + `isIl2CppLoaded` 20ms 轮询 + 早期禁调 Unity ICall（2026-12-21 实机定案）** `[V]`：
   - Fix 4/5 提速后，`IntroLogoManager.Start()` 提前至 `~630ms`（vivo `V2405A` 实测），此前仅去掉 `200ms` 轮询仍不足以抵御公网 `api.github.com` 耗时（`pid=16716` 公网 `430ms` 仅险胜 `83ms`，`pid=21251` 公网 `752ms` 彻底漏掉 `Start()`，旧 `250ms` 兜底只救视频漏了 V10 声浪）。
   - **最终架构**：本地三关（游戏版本 / 内置 NPatch / 已知过期缓存）+ 本地登录态（~40ms）全部同步/本地秒放行；公网模块更新检查改纯后台异步（查出过期立即写缓存、弹循环 Toast 并经 `revokeActiveFeatures()` + `OverlayManager.dismissAll()` 实时停用悬浮窗/音视频/上传链与全部 native 运行时开关）。
   - **两条引擎级红线（`MEIZU_20` 实机闪退实证）**：
     - ① 门控提速至 `~80–120ms` 后早于 Unity `dlopen("libil2cpp.so")`，必须先经轻量 `NativeBridge.isIl2CppLoadedSafe()`（20ms 轮询 `dl_iterate_phdr`）等 `libil2cpp.so` 真正映射进内存后再装 5 组早期 hook 并激活音视频/兜底，同时杜绝无前台 `UnityPlayerActivity` 的后台空壳进程偷放 V10 或反复刷配置读取；
     - ② `fps_unlock_install_hooks` **严禁**在早期安装期主动调用 `apply_target_fps()`（此时 `libil2cpp.so` 刚映射但 Unity/IL2CPP 尚未初始化完成，在主线程直接调用 `Application.set_targetFrameRate(120)` ICall 会令进程瞬间静默闪退，`MEIZU_20` `pid=9707/10441` 实证）；早期仅装纯 inline hook，首次补设延后至 `runDelayedMainInit`（Unity 已就绪）经 `g_fps_applied_once == 0` 安全触发。
   - **兜底校准**：极端异常兜底延时放宽至 `2000ms`（避免抢跑正常 `+1.0~1.2s` 触发的 `Start()`）并联动幂等 `IntroSoundPlayer.startFallbackIfIdle()`（`hasStartedOnce` 防双播）；GMS 诊断日志每进程仅记一次，重入兜底放宽至 `200ms` 消除刷屏。
7. **早挂悬浮窗图标与动态触发主 Hook** `[V]`：
   - `AlaMobileModule` 将悬浮窗图标挂载提前至开屏期（~2s，失败每 250ms 重试），`IntroVideoOverlay` 严格插在 `ala_tool_toggle` 之下确保不遮挡图标；主功能 native hooks 由固定 `15s` 延时改为「收到主界面信号即触发，最晚 `5s` 兜底」。

---

## 2. 依据（研究与实测证据）

### 2.1 冷启耗时对照（`MEIZU_20` logcat 实测）`[V]`

- **优化前**（`cold_boot_logcat.txt`）：
  - `+2319ms`: Unity 拉起 `GrantPermissionsActivity` → 触发 `Activity pause timeout for ActivityRecord ...`（`500ms`）→ `+4551ms` 才回到 `UnityPlayerActivity`（净浪费 **`2.23s`**）。
  - `IntroLogoManager.Start()` 落于 **`+4810ms`**。
- **优化后**（`cold_boot_after2.txt`，日常冷启非重建缓存）：
  - `GrantPermissionsActivity` 出现次数 = **`0`**；`Displayed UnityPlayerActivity` `TotalTime: 799ms`。
  - `IntroLogoManager.Start()` 落于 **`+1660ms`**（净减 `3.15s`，提速 `65.5%`）。

### 2.2 `libil2cpp.so` 7 处原地等长修补清单（8.1.0 Beta 2 `200153`）`[V]`

| # | 方法 | 修补内容 | 作用 |
|---|---|---|---|
| 1 | `CarsDLCManager.IsActiveAeroInstalled` | `mov w0, #1; ret` | 恒返回已安装，跳过 PlayerPrefs |
| 2 | `TracksDLCManager.IsTrackDLCInstalled` | 保留空串校验，非空分支 `mov w0, #1; b epilogue` | 非空 dlcId 恒返回已安装 |
| 3 | `DLCNotificationManager.<CheckForNewDLCs>::MoveNext` | `state = -1; return false` | 彻底消除 `dlc_registry.json` HTTP 请求 |
| 4 | `AddressablesCatalogManager.<SynchronizeCatalogs>::MoveNext` | `InitializeAsync` 释放句柄后单指令 `b <finish>` | 跳过 `CheckForCatalogUpdates` / `UpdateCatalogs` |
| 5 | `IntroLogoManager.<LoadSequence>::MoveNext` | `bl get_isPlaying` 后的 `tbz` → 无条件 `b <after_video>` | 跳过等待视频播完，第 0 帧即显示加载条 |
| 6 | `IntroLogoManager.Start` | `fmov s3, #1.0` → `fmov s3, wzr` | 初始黑幕 `fader.alpha = 0.0f` |
| 7 | `IntroLogoManager.<LoadSequence>::MoveNext` | `State 0` 跳过 `Prepare()`+`FadeIn` 直跳 `State 2` | 交由模块硬件 `SurfaceView` 播放，第 0 帧并行加载 |

### 2.3 `MEIZU_20` 扬声器 51ms 硬件哑音日志实证（`stutter_probe_logcat.txt`）`[V]`

- `+2381ms`: Flyme 游戏助手 `[SUPER_STEREO_SOUND] updateGameMode=true`
- `+2392ms → +2443ms`: `PAL: handleCirrusSpDelta: mute speaker before delta change`（`speaker_delta_music` → `speaker_delta_movie`，硬件寄存器静音耗时 **`51ms`**）
- 同一时刻 `AudioFlinger` 录屏轨波形连续无断帧，证明 `AudioTrack(MODE_STATIC)` PCM 流 100% 干净。

### 2.4 公网更新检查竞态与 `fps_unlock` 早期 ICall 闪退实证（2026-12-21）`[V]`

- **vivo `V2405A`（Android 16）用户日志对照**：`pid=16716` 公网 `UpdateCheck` 耗时 `430ms` → `initIntro` 装于 `+551ms` vs `Start()` `+634ms`（险胜 `83ms`）；`pid=21251` 公网耗时 `752ms` → `initIntro` 拖至 `+849ms` 彻底漏掉 `Start()`（无 `Start() detected` 日志，旧 `250ms` 兜底只播视频未播 V10）。
- **`MEIZU_20` 早期 ICall 闪退实证**：门控提速后 `pid=10441` 在 `UnityPlayerActivity` `surfaceCreated` 后 `16ms` 即在主线程执行 `fps_unlock_install_hooks → apply_target_fps()`，进程在 `28ms` 内无 tombstone 静默暴毙；随后系统拉起无前台 Activity 的 `pid=10548`（全报 `libil2cpp.so base not found`）却由旧 `250ms` 兜底在后台播响 V10。
- **修复后 `MEIZU_20` 最终 2 轮连续冷启实证**：`pid=16029` / `pid=16513` 均 0 闪退、0 `base not found`、0 兜底抢跑，`initIntro` 分别领先 `IntroLogoManager.Start()` **`+1,063ms`** / **`+995ms`**，原版 `introSound` 100% 静音，V10 与视频精准同步起播，`fps_unlock: applied targetFrameRate(120)` 在主初始化期安全补设。

---

## 3. 实现（固化）

| 载体 / 文件 | 关键改动与常量 / 日志特征串 |
|---|---|
| `scripts/coex_bake_offline_dlc.py` | 4 阶段自动化脚本（DLC 内置+清旧包、7 处 `libil2cpp.so` 原地补丁、`data.unity3d`/`boot.config`/纯白主题/视频重编/`48000 Hz` 音频、`apktool.yml` `doNotCompress`） |
| `app/src/main/kotlin/tools/alamobile/mod/IntroVideoOverlay.kt` | 硬件 `SurfaceView(zOrderMediaOverlay)` + `ByteArrayMediaDataSource` + `findInsertIndexBelowOverlays` + `FADE_TO_BLACK_MS = 160L` / `MENU_BUFFER_FLUSH_DELAY_MS = 150L` / `FADE_FROM_BLACK_MS = 220L` |
| `app/src/main/kotlin/tools/alamobile/mod/IntroSoundPlayer.kt` | `MediaExtractor`+`MediaCodec` 预解码 + 全内存 `AudioTrack(MODE_STATIC)`；`stop()` 在主界面到达时立刻终止 |
| `app/src/main/kotlin/tools/alamobile/mod/MusicPlayer.kt` | 改为异步 `prepareAsync()` 消除切主界面瞬间主线程阻塞 |
| `native/src/intro_hook.c` / `.h` & `OffsetTable.kt` | 新增 `INTRO_LOGO_MANAGER_FADE = 0x1AED388L`；`hook_intro_fade` 拦截 `to > 0.5f` 置位 `g_intro_fading_out = 1` 并改写为 `Fade(0->0, 0.20s)`；`native/src/ala_core.c` 暴露 `intro_is_fading_out` |
| `app/src/main/kotlin/tools/alamobile/mod/update/ForceUpdateGate.kt` | 本地三关同步秒放行、`loginVerdictDone` 初始 `false` 防 `BillingHook` 抢跑、公网更新检查纯后台异步 + 过期实时 `revokeActiveFeatures()`；`addVerdictListener` 瞬时唤醒 |
| `app/src/main/kotlin/tools/alamobile/mod/AlaMobileModule.kt` & `OverlayManager.kt` & `ConfigReceiver.kt` | `isIl2CppLoadedSafe()` 20ms 轮询等 `libil2cpp.so` 映射后装 5 组早期 hook 并激活音视频/早挂悬浮窗；`2000ms` 极端兜底同步联动 `IntroSoundPlayer.startFallbackIfIdle()`；`OverlayManager.dismissAll()` 与 `ConfigReceiver` 门控拦截；GMS 诊断每进程仅打 1 次 |
| `native/src/ala_core.c` & `native/src/fps_unlock_hook.c` | 新增轻量 `isIl2CppLoaded` JNI；`fps_unlock_install_hooks` 移除早期 `apply_target_fps()`，改为 `g_fps_applied_once` 在主初始化期由 `fps_unlock_set_active` 安全补设 |
| `VersionGate.kt` & `ModConfig.kt` 等 | `SUPPORTED_VERSION_CODE = 200155` / `SUPPORTED_COEX_FIX = 5`；全量移除 `enableFixDlcStuck` 与 `native/src/dlc_guard_hook.c/.h` |
| 产物（`安装包/`） | `Ala Mobile Pro 8.1.0 Fix 5.apk`（`783M`，SHA-256 `d8280173...03fb8be`，`Takotsubo.jks` `b3720382...3a57`）+ `Ala Mobile Tool 1.0.6 Beta 5.apk`（`106250`，SHA-256 `782571e3...d9e6e1`，0 `xposed`/`npatch` zip 条目） |

---

## 4. 已否决的方案（永不删除）

- **`[X]` 仅跳过 `videoPlayer.Prepare()` 而保留 Unity `VideoPlayer` 启用**：解码器销毁与 `SurfaceUtils` 重连仍在 ~200ms 发生，且 `UnityMain` 并行加载 `109.6 MB` DLC 时视频仍固定卡顿。不要再试。
- **`[X]` 裁短 mp4 至 `1.70s` 并回退 Patch 5（恢复等待视频播完再加载）**：多白等 `1.6s` 加载时长，被用户否决（用户要求 0s 并行加载且完全不卡）。不要再试。
- **`[X]` 只遮盖 `1920x768` 视频区与 Unity `Fade(0->1, 0.15s)` 双层同步淡黑**：20ms 轮询抖动 + 两套动画插值曲线偏移，导致左/右/底三侧露出明显三条超大黑边（用户实录视频与截图实证）。不要再试。
- **`[X]` 在 `Fade(0->0, 0.08s)` 期间 `0ms` 瞬间撤掉 `IntroVideoOverlay`**：Logo 生硬闪现消失成纯白底，随后白底再生硬硬切进主界面，毫无过渡。不要再试。
- **`[X]` 将 `fullBlackFader` 插入 `android.R.id.content` 的 `index 1`（`UnityPlayer` 之下）**：`UnityPlayer`（`SurfaceView`）通过 `PorterDuff.Mode.CLEAR` 挖穿下方全部兄弟 View，导致全屏黑幕完全不可见、视觉退化回硬切。不要再试。
- **`[X]` 收到 `isInMainMenu()` 立刻淡出 `fullBlackFader`（不等待缓冲刷新）**：`handleMusicVolume.Start()` 触发时 `Garage_Baked` 首帧尚未上屏，黑屏淡出瞬间会短暂蹦回 `level0` 旧加载界面。必须先等 `150ms` 再淡出。不要再试。
- **`[X]` 在 `AudioTrack(MODE_STATIC)` 前填充 `120ms` 静音前导试图绕过外放一顿**：Flyme Cirrus HAL `51ms` 静音发生在开播后 `+335ms` 处且属硬件 PA 场景切换，静音前导时机错位且治标不治本；已回退为 `0ms`。不要再试。
- **`[X]` 配置纯白冷启时把 `unity.splash-enable` 改为 `false`**：会撤掉无图纯白遮罩 `com.unity3d.player.a.f`，暴露底层未首帧渲染的黑色 `SurfaceView`。必须保持 `unity.splash-enable=true` 配合 `#ffffffff` 底色。不要再试。
- **`[X]` 每次冷启阻塞等待公网 `api.github.com` 更新检查返回后再装早期 hook**：Fix 4/5 提速后 `IntroLogoManager.Start()` 提前至 `~630ms`，只要公网延迟 >550ms（vivo `V2405A` 实测 `752ms`）必漏 `Start()` 导致原版开屏音未静音、V10 声浪丢失。必须改纯后台异步检查 + 命中过期实时停用。不要再试。
- **`[X]` 在 `fps_unlock_install_hooks` 早期安装期直接主动调用 `apply_target_fps()`（Unity ICall）**：本地门控提速后 `libil2cpp.so` 刚映射进内存时 Unity/IL2CPP 尚未初始化完成，此时在主线程直接调用 `Application.set_targetFrameRate(120)` 会当场引发进程静默闪退（`MEIZU_20` `pid=9707/10441` 实证）。早期只准装纯 inline hook，首次补设必须延后至引擎就绪后的主初始化期。不要再试。
- **`[X]` 不检测 `libil2cpp.so` 是否已加载就在 `250ms` 触发兜底开屏音画**：① 正常冷启时 `initIntro` 领先 `Start()` ~1.1s，`250ms` 兜底会抢跑 `Start()` 0.9s；② 崩溃后系统拉起无前台 Activity、从未加载 `libil2cpp.so` 的空壳后台进程时，会在桌面后台偷放 V10 引擎声。必须等 `isIl2CppLoadedSafe()` 为真后再启用兜底并将延时放宽至 `2000ms`。不要再试。

---

## 5. 待验证

- `[?]` 非 Flyme 机型（如平板 `OPD2413` / 群内小米、OPPO、vivo 机型）的开屏纯白冷启、硬件 `SurfaceView` 裁切对齐与 `150ms` 车库首帧刷新时长表现（依赖装机实测 / 内测反馈）。
- `[?]` 弱网或离线环境下 `ForceUpdateGate` 250ms 兜底启动 `IntroVideoOverlay.start()` 的极限时序表现（依赖断网/弱网冷启实测）。

---

## 6. 升级检查清单（游戏升版时必核）

1. 先对新版游戏跑 `Il2CppDumper` 生成 `dump.cs`，核对 `scripts/coex_bake_offline_dlc.py` 7 处修补点全部自动匹配通过、输出 `libil2cpp.so` 字节数严格不变。
2. 核对 `OffsetTable.kt` 的 `INTRO_LOGO_MANAGER_START`、`INTRO_LOGO_MANAGER_FADE`、`AUDIO_SOURCE_SET_VOLUME` 与 `introSound` 字段偏移（当前 `this+0x48`）。
3. 核对新版 `data.unity3d` 中 `level0` 的 `VideoPlayer` 数量仍为 `1`、`IntroLogoManager` 时序字段及 `Loading...` 进度条纵坐标（若位置变化需重算 `1920x768` 裁切高度）。
4. 每次重新打包前运行 `coex_bake_offline_dlc.py`（不加 `--offline`），自动同步 CDN 最新 DLC 并校验 `doNotCompress`（除 `*.dat` 外全 `Stored`）。
