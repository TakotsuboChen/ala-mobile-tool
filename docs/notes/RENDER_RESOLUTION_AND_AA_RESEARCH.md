# 渲染分辨率覆盖与抗锯齿（DirectTAA / MSAA）逆向与实测研究

> 状态：**活跃** · 最后编纂：2026-12-30
> 一句话结论：Ala Mobile 8.1.0–8.1.1（Unity 2022.3.62f3 Built-in Forward / Vulkan）原生将渲染分辨率封顶在 80% 且赛道关闭 Beautify 直绘 Backbuffer；`main` 已合入低开销「覆盖渲染分辨率（50%–200%）」、照相模式快门开/关输出分辨率全量对齐、「去除照相模式的 Logo」开关（`res_hook.c`）以及解耦协作的「抗锯齿覆盖（实验性）」（不修改 / 关闭抗锯齿 / `DirectTAA v1`，`aa_hook.c`）。

---

## 1. 结论（发现）

1. **引擎与原生渲染管线真相** `[V]`：
   - 游戏引擎为 **Unity 2022.3.62f3**（Built-in Render Pipeline Forward、Linear 色彩空间、Android Vulkan `gfxDeviceType=21`、`QualitySettings.antiAliasing = 0`）。
   - 游戏原生「Ultra」画质通过 `GlobalVariables.applyChosenResolution`（`0x18F1EAC`）将渲染分辨率封顶在屏幕物理分辨率的 **80%**（在 `2400×1080` 上为 `1920×864`）。
   - **车库（`level1`）**：主相机启用 `Beautify`（`camHDR=1`、`fmt=22 = RGB111110Float`、`depthMode=1`），原生抗锯齿为软件 `Custom/FXAA3` + Beautify 深度 AA（`5.0`）+ 锐化（`6.0`），并挂载 `PlanarReflectionsProbe`（`probeCam = *(void**)(self + 0x48)`，`UpdateProbeSettings` `0x18BBFB8` 会 `CopyFrom(mainCam)`）。
   - **赛道（`level2` 等）**：运行时直接禁用 `Beautify`（`beautifyActive=0`、`camHDR=0`、`fmt=0 = ARGB32`、`depthMode=0`），主相机直绘 Swapchain Backbuffer，全帧仅 **1 个 Vulkan RenderPass**，24-bit 深度缓冲全程留片上 GMEM 不写回 DDR。
2. **渲染分辨率覆盖（50%–200%，已合入 `main`）** `[V]`：
   - `50%–100%` 直接调用 `Screen.SetResolution` 修改原生 Backbuffer 尺寸（0 离屏 RT、0 额外 RenderPass），同时 hook `GlobalVariables.applyChosenResolution` 拦截游戏重置并记录 `chosenRes` 以便切回「不修改」无损恢复。
   - `101%–200%` 将 Backbuffer 锁在 100% 原生，主相机与所有活跃叠加相机（`ClearFlags == Depth(3) / Nothing(4)`，如车手选择界面的 `AnimatedDriversMenuCluster/Camera`）共同绑定至持久化超采 `superResRT`（HDR 优先 32-bit `RGB111110Float (22)` 替代 64-bit `DefaultHDR (9)`），再由持久化 `PresentCamera`（`ClearFlags = Nothing(4)`）经 `CommandBuffer.Blit` 下采样至 Backbuffer。
   - 跨帧持有的 Unity 托管对象指针（RT / Camera / CommandBuffer）必须经 `il2cpp_gchandle_new` / `il2cpp_gchandle_free` 钉住，并检查 `m_CachedPtr != NULL`，否则 Boehm GC 回收复用会导致 `libunity.so+0x6f41d8` `SIGSEGV`。
3. **Adreno 740 功耗与抗锯齿实测边界（暂存 `feat/aa-override`）** `[V]`：
   - **硬件 `4x MSAA`**：在赛道已证实真生效，但仅平滑几何多边形边缘，对片元内部高光/法线走样、无 Alpha-to-Coverage 的镂空铁丝网（`Fence`）及方向盘 LCD 0.35px 细线改善非常有限。
   - **TAA 功耗物理边界**：`MEIZU_20`（8 Gen 2 / Adreno 740）实测 80%（`1920×864`）原生 120 FPS 赛道 GPU 已占最低频 `220 MHz` 的 **`72.8%`**（`4.18 W`），距升频门槛仅剩 ~10% 余量；即便 `DirectTAA v9/v10` 彻底砍掉 Depth Pre-Pass 与 MotionVectors Pass、去掉 `PresentCamera Clear` 并改 32-bit RT，离屏 RT + 深度导出 + 双历史缓冲 + 2 个额外 RenderPass 仍将 GPU 顶至 `295–348 MHz`（`5.29–5.56 W`，比原生多 `~1.1 W`）。
   - **TAA 清晰度 vs 拖影权衡**：高混合权重（`0.94/0.87` + `thinPad=0.42`）抗锯齿最强但造成 ~48 帧长后摇与发糊；低混合权重（`0.86/0.50` + `disocc` 折扣 + `CAS 0.65`）清晰零拖影，但运动中有效累积帧数退化至 ~1.5 帧，抗锯齿效果骤降。
4. **方向盘显示屏细线断层根因** `[V]`：
   - `resources.assets` 中的 `NewHud`（`pid=12460`）为 3D `TextMeshPro` 网格，使用无 Mipmap 的 `1024×1024` `Alpha8` 材质 `BentonSans Bold SDF LCD`（`pid=20`，`_FaceDilate=0.0`、`_OutlineSoftness=0.0`、`_PerspectiveFilter=0.875`），其横线直接以 `<size=.05>_______________________________` 拼出（约 0.35 px 高），斜视角下极易出现断层虚线。
5. **照相模式输出分辨率脱节根因、Vulkan Y-flip 与右上角 Logo 机制（2026-12-23 实证）** `[V]`：
   - 全游戏唯一拍照入口为 `ReplayUIHandling.takePicture()`（`0x18D4BFC`），按 `photoModeCam.shutterSpeedVal`（`+0x130`）分流，两条路径最终均走 `NativeGallery.SaveImageToGallery(Texture2D, "Ala Game", ticks + ".png", cb)`（`0x2ACE678` → `ImageConversion.EncodeToPNG`，无缩放）：
     - **快门关（`takeScreenshot` `0x18D6A14`）**：调用 `ScreenCapture.CaptureScreenshotAsTexture()`（`0x33D42B8`，`superSize=1`），只抓 Backbuffer（`Screen.width × Screen.height`）。
     - **快门开（`CaptureMotionBlurScreenshot` `0x18D54C4`）**：实例化 `resources.assets` 中的 `Photo_camera` / `Photo_camera_night`（`tag=5 = MainCamera`，自带 `Beautify` + `PostProcessLayer` + `PostProcessVolume`，强制 `allowHDR=true`），禁用原主相机，按 `Screen.width × Screen.height` 建 5 张 `ARGBFloat` RT，每帧调 `ScreenCapture.CaptureScreenshotIntoRenderTexture(rt2)`（`0x18D57FC`）从 Backbuffer 抓取，最后在主线程用 C# 双重循环逐像素 `GetPixel` + 3×`powf(c, 0.45454544)` + `SetPixel` 做 Linear→sRGB 转换。
   - **为何 `>100%` 脱节**：`res_hook` 在 `101%–200%` 将 Backbuffer 锁死在 100% 原生，超采画面只存在 `superResRT`，故原版两条路径输出均封顶 100%。
   - **Vulkan Y-flip 关键实证**：`Hidden/MotionBlur/Apply`（`globalgamemanagers.assets` pid=11）的 Fragment Shader 无条件硬写了 `uv.y = 1.0 - uv.y`（抵消 Vulkan 下 `CaptureScreenshotIntoRenderTexture` 倒置特性）。因此快门关直读 `superResRT`（正向）经 `Graphics.Blit` → `ReadPixels` 即为正向；快门开将 `superResRT` 喂给 `rt2` 时必须用 `CommandBuffer.Blit_Texture_Injected(scale=(1,-1), offset=(0,1))` 预先 Y-flip，经 `Hidden/MotionBlur/Apply` 二次翻转后输出正向。
   - **右上角 ALA MOBILE 标志**：位于 `MobileControlManager(Canvas renderMode=Overlay) / SafePanelReplay / Watermark`（`ReplayUIHandling.gameLogo` `+0x58`，`UnityEngine.UI.Image`，`Sprite = ala_logo` `512×256` ETC2_RGBA8，`m_Color = (1, 1, 1, 0.427)`）。开启去 Logo 时直接 `GameObject.SetActive(false)`；关闭去 Logo 且处于 `>100%` 时，因 `superResRT` 不含 Overlay Canvas，需按 `RectTransform.GetWorldCorners` 的屏幕安全区坐标与 `m_Color` 合成到最终超清图右上角。
6. **`res_hook` / `aa_hook` 解耦架构与 `>100%` 照相模式 `DirectTAA` 成品接管（2026-12-24 实证）** `[V]`：
   - `res_hook` 独占分辨率覆写（`applyChosenResolution`）、`superResRT`、`PresentCamera` 与照相模式拦截，通过 6 个内部协作接口（`res_set_force_scene_rt` / `res_ensure_scene_rt_for_camera` / `res_get_scene_rt_state` / `res_restore_present_blit` / `res_set_photo_source_rt` / `res_is_present_camera`）供 `aa_hook` 复用，彻底消除重复 hook 与双 `PresentCamera` 冲突。
   - 赛道/关特效照相模式走 `standaloneTAA=1` 时，`MainCamera` 先将**未抗锯齿的原始抖动帧**渲染到 `superResRT`，再由 `BeforeImageEffects` 将多帧融合结果写入 `hist_write` 交 `PresentCamera` 呈现；若 `>100%` 照相模式直读 `superResRT`，拍出的超清照片会彻底绕过 `DirectTAA`。必须在每帧 `prepare_standalone_direct_taa_frame_on_unity_main` 中将 `hist_write` 登记至 `res_set_photo_source_rt(hist_write)`（退出/销毁时清零），使快门开/关拍照优先读 `taaRT`（开特效 `beautifyActive=1` 时 `Beautify` 本身将 `DirectTAA` 写回 `superResRT`，自然回落读 `superResRT`）。
   - **独立 `DirectTAA` 与车手选择叠加相机统一合成架构（2026-12-30 实证，取代 2026-12-28 `e63835f` 方案）**：在 `standaloneTAA=1`（`g_force_scene_rt=true`）路径下，`aa_hook` 在 `MainCamera`（`depth=-1.0`）的 `BeforeImageEffects` 将 `superResRT` 融合写入 `hist_write`。2026-12-28 曾尝试解绑车手叠加相机（`AnimatedDriversMenuCluster/Camera`，`depth=0.0, ClearFlags=Nothing, allowHDR=true`）直绘 Backbuffer 并将 `PresentCamera` 夹在 `depth=-0.5`，实机证实该架构在 Unity 2022.3 Vulkan 下会导致 `PresentCamera` 无法刷新 Swapchain Backbuffer，进而使选车队/选车手装备/从选赛道退回选车手界面时整帧背景及上一页 Screen Space Overlay UI 全部冻结在 3D 车手身后（已移入 §4 #14）。**最终方案**：统一 `>100%` 超分与 `standaloneTAA`，**所有活跃叠加相机始终绑定至共享 `superResRT`**，`PresentCamera` 恒居 `max_depth + 0.5` 作为唯一 Backbuffer 相机；`res_hook` 经 `res_has_active_overlay_cam()` 暴露是否有活跃叠加相机，当为真时 `aa_hook` 在 `MainCamera` `BeforeImageEffects` DirectTAA 完成后追加 `Blit(hist_write -> superResRT)`（`hist_write` 依然 100% 零污染），叠加相机随后绘入 `superResRT` 并由 `PresentCamera` 从 `superResRT` 上屏（`overlay_via_sceneRT`）；无叠加相机时零额外 Blit、`PresentCamera` 直取 `hist_write`（`direct_hist_write`）。`MEIZU_20` 8.1.1 实机验证选车队、选车手装备、选赛道退回三条路径全部恢复正常 `[V]`。
   - `DirectTAA v1` 采用实测整体抗锯齿效果最佳的 `v11 DirectTAAv9` 完整算法与 `0.94 / 0.87` 混合权重（独立 Shader 名 `Hidden/AlaMobile/DirectTAAv1`、唯一 CAB/Hash128 与缓存名 `ala_taa_direct_v1.bundle` 防旧 PSO 缓存碰撞），同时保留 32-bit `RGB111110Float` HDR RT + `PresentCamera Clear Nothing` 零画质代价省电优化。

---

## 2. 依据（研究）

### 2.1 Scene 硬件遥测对照（`MEIZU_20` / Adreno 740 / 赛道实跑）

| 模式 / 版本 | 渲染分辨率 | 均值 FPS (最低) | GPU 占用 @ 频点（等效） | DDR 带宽 | 均值功耗（中位） | 观感 |
| --- | --- | ---: | --- | ---: | ---: | --- |
| 原生不修改 | 80% (`1920×864`) | `120.3` (`119`) | `72.8% @ 220 MHz` (`160 MHz`) | `4,478 Mbps` | **`4.18 W` (`4.01 W`)** | 斜线/网格闪烁明显 |
| `v10 DirectTAAv8`（Depth+MV PrePass, 7-tap） | 100% (`2400×1080`) | `96.4` (`90`) | `93.8% @ 348 MHz` (`326 MHz`) | `5,832 Mbps` | `6.25 W` (`6.08 W`) | 抗锯齿好，但卡且功耗爆炸 |
| `v11 DirectTAAv9`（零 PrePass, `0.94/0.87`） | 80% (`1920×864`) | `119.2` (`117`) | `78.9% @ 341 MHz` (`269 MHz`) | `5,066 Mbps` | `5.56 W` (`5.31 W`) | 抗锯齿最好，但长拖影、发糊 |
| `v12 DirectTAAv10`（零 PrePass, `0.86/0.50` + CAS） | 80% (`1920×864`) | `119.6` (`118`) | `78.6% @ 306 MHz` (`241 MHz`) | `4,970 Mbps` | `5.29 W` (`5.31 W`) | 清晰零拖影，但抗锯齿退步 |

### 2.2 关键资产与反汇编证据

- `build/v8.1.0-release-coex-dec/assets/bin/Data/datapack.unity3d` 实证：`level1`（车库）与 `level2`/`level3`/`level10`（赛道）序列化相机均含 `HDR=True, MSAA=True`（`level1` `near=0.3`, `level2` `near=0.1`），但赛道运行时 `ala_tool_native.log` 实证 `beautifyActive=0`、`camHDR=0`（`fmt=0`）。
- `v7`（12-tap Catmull-Rom）与 `v8`（7-tap 无分支）A/B 实测帧率（`95.4 vs 96.4 FPS`）、GPU（`95.0% vs 93.8%`）、DDR（`5,798 vs 5,832 Mbps`）与功耗（`6.16 vs 6.25 W`）几乎重合，证实瓶颈并非 TAA Fragment Shader，而是 `DepthTextureMode.Depth | MotionVectors (5)` 强迫 Built-in Forward 额外执行 1,939 物体 Depth Pre-Pass + 224 物体动态 MV Pass（`+41 MB/帧` 带宽）。
- `il2cpp-dumps/v8.1.0-release/dump.cs` 与 `libil2cpp.so` 反汇编确认：`GlobalVariables.applyChosenResolution`（`0x18F1EAC`，四档倍率 `0.35/0.50/0.65/0.80`，全 `.so` 唯一 `Screen.SetResolution` 调用方）、`ReplayUIHandling.Start`（`0x18D4044`）、`ReplayUIHandling.takePicture`（`0x18D4BFC`）、`ReplayUIHandling.<CaptureMotionBlurScreenshot>d__43.MoveNext`（`0x18D54C4`）、`ScreenCapture.CaptureScreenshotAsTexture`（`0x33D42B8`）、`ScreenCapture.CaptureScreenshotIntoRenderTexture`（`0x33D4330`）、`NativeGallery.SaveImageToGallery(Texture2D)`（`0x2ACE678`）、`CommandBuffer.Blit_Texture_Injected`（`0x3381578`）、`Texture2D.GetWritableImageData`（`0x334A8C0`）、`RectTransform.GetWorldCorners`（`0x3372C34`）、`Camera.FireOnPreCull`（`0x3320698`）、`Camera.FireOnPostRender`（`0x3320770`）。
- `MEIZU_20` 实机验收（`1.0.7 Alpha 3`，2026-12-23）：覆盖分辨率 `>100%` 下快门开/关拍照输出尺寸、正向画面、色彩及「去除照相模式的 Logo」开关热切显隐均已由用户确认测试正常 `[V]`。
- `MEIZU_20` 实机日志实证（`1.0.7 Alpha 4`，2026-12-24）：
  - `pid=28763`（关特效 `beautifyActive=0, standaloneTAA=1, 200% 4800×2160`）：`44.3–50.6 FPS`，修复前 `00:01:33` / `00:04:24` 拍照日志实证误抓裸 `superResRT` 导致静态对比几乎无抗锯齿；修复为 `res_set_photo_source_rt(hist_write)` 后 `libala-core.so` 命中 `taaRT` 路径。
  - `pid=3935`（开特效 `beautifyActive=1, standaloneTAA=0, 200% 4800×2160, fmt=22, dm=1`）：`DirectTAA v1` 经 Beautify FXAA3 槽位持续运行（`preCull=2682 dTaa=2682`），受 200% + Beautify 全套 HDR 后处理 + `dm=1` Depth Pre-Pass 叠加影响帧率为 `6.5–9.4 FPS`，`00:14:05` 照相模式成片抗锯齿效果经用户实测确认通过 `[V]`。
- 远端用户 `vivo V1981A`（iQOO Neo3 / SD865 / Adreno 650 / Android 12 / Vulkan 1.1 `gfxDeviceType=21`）黑屏取证与 `DirectTAA v1r2` 实证（2026-12-26）：
  - `ala_tool_log_20261226_182455.txt` 实证：`mode=0` + `200%`（`4816×2160 fmt=22`）车库与赛道游玩 6 分钟正常；连续 3 次在车库（`beautifyActive=1, standaloneTAA=0, pass=0, copyTex=1`）切至 `mode=2` 均立即黑屏、切回 `mode=0` 即恢复，全程无崩溃与 C# 异常。
  - 对 `datapack.unity3d` 中 18 个 Unity 原生 Vulkan Shader（`Custom/FXAA3`、`TemporalAntialiasing`、`BeautifyMobile`、`MotionBlur`）做 SPIR-V 扫描：`OpSwitch=0`、`OpUndef=0`、`OpIsNan=0`、`OpIsInf=0`、`CullDistance=0`、`Fma=0`；而旧 `DirectTAA v1` 因 `glslc -O`（`spirv-opt` 冗余消除在 Adreno 650 闭源驱动已知静默误编译，且 `--merge-return` 将早 `return` 展开成 11 处 0-case `OpSwitch` + `OpUndef`）、`mediump` 下 10 处带 `RelaxedPrecision` 装饰的 `OpIsNan`/`OpIsInf`、未重声明 `gl_PerVertex` 携带 `BuiltIn CullDistance`，以及 `Graphics.CopyTexture(hist_write, dst)` 叠加触发黑屏 `[V]`。
  - 改由 `.tools/build_taa_bundle_v1.py` 以 `glslc --target-env=vulkan1.0 -O0` 重编（`OpSwitch/OpUndef/OpIsNan/OpIsInf/CullDistance/OpFunctionCall` 全为 0，保留 FP16 `RelaxedPrecision` p0 `626` / p1 `574`）并将 `beautify` 回写改走 `Graphics.Blit` 后，`MEIZU_20`（`pid=21792`）实机复测 `2400×1080 fmt=22` 达 `115.6–120.2 FPS`，两次热切 `-1→2→-1` 正常释放历史 RT、画面正常无报错 `[V]`。

---

## 3. 实现（固化）

### 3.1 已合入 `main`：覆盖渲染分辨率（50%–200%）+ 照相模式超清对齐 & 去 Logo

- **Native 实现**：`native/src/res_hook.h`、`native/src/res_hook.c`（由 `native/src/ala_core.c` 暴露 `initRenderResolution` / `setRenderResolutionOverride` / `setHidePhotoModeLogo` / `getRenderResolutionDiagStatus`，共传入 73 项偏移，在 `native/src/livery_hook.c` 的 `EventSystem.Update` 钩子中调 `res_on_unity_main_tick()`）。
- **核心策略**：
  - `GlobalVariables.applyChosenResolution`（`0x18F1EAC`）单点拦截；`50%–100%` 走 `Screen.SetResolution`，`101%–200%` 走 `superResRT`（优先 `RGB111110Float=22`）+ `PresentCamera`（`ClearFlags=Nothing`）+ `sync_overlay_cameras` 防黑屏同步；全托管指针走 `managed_ref_t`（GCHandle）。
  - **照相模式 >100% 对齐**：快门关 hook `CaptureScreenshotAsTexture` 直读 `superResRT` 经临时 `ARGB32 sRGB` RT 硬件转换；快门开 hook `CaptureMotionBlurScreenshot.MoveNext` State 0 将 RT 升级至超采尺寸（优先 `ARGBHalf` 减半显存、`tempScene` `1×1` 占位），hook `CaptureScreenshotIntoRenderTexture` 以 `CommandBuffer.Blit_Texture_Injected(scale=(1,-1), offset=(0,1))` 拷入 `rt2`，收尾处 hook `Camera.set_targetTexture` + `NativeGallery.SaveImageToGallery` 以 GPU Linear→sRGB 取代千万次 CPU `GetPixel`/`powf`/`SetPixel` 循环。
  - **去除照相模式的 Logo**：hook `ReplayUIHandling.Start` / `takePicture` + `res_on_unity_main_tick()` 同步 `gameLogo`（`+0x58`）显隐；未开启且 `>100%` 时通过 `RectTransform.GetWorldCorners` + `UI.Image.sprite.texture` + `Graphic.m_Color`（`+0x28`）+ `Texture2D.GetWritableImageData` 将右上角标志合成到超清成片。
- **Kotlin 配置与 UI**：
  - `ModConfig.kt`：`RenderResolutionMode`（`UNCHANGED` / `CUSTOM`，默认不修改）、`renderResolutionPercent`（`50..200`，默认 `100`）、`hidePhotoModeLogo`（默认 `false`）。
  - `ConfigurePagerMiuix.kt`：杂项页「替换开场动画背景音」下方为「覆盖渲染分辨率」下拉 + 滑条（标题 `分辨率`），其下方新增「去除照相模式的 Logo」（副标题 `隐藏右上角的 ALA MOBILE 标志`）开关；杂项图标在 `CustomIcons.kt` 更新为 `Miscellaneous.svg`。
  - `AlaMobileModule.kt`（早期 + 主初始化）与 `ConfigReceiver.kt`（实时广播热同步）。
- **日志指纹**：`res_hook: installed (resPct=%d%%, hidePhotoLogo=%d, hooks=...)`、`res_hook: photo(shutter=off) captured superResRT ...`、`res_hook: photo(shutter=on) upgraded motion-blur RTs ...`、`res_hook: photo(shutter=on) finalized GPU sRGB ...`、`res_hook: photo logo visibility -> ...`。

### 3.2 已合入 `main`：抗锯齿覆盖（实验性）与 `DirectTAA v1`（`1.0.7 Alpha 4`）

- **Native 与着色器资产**：`native/src/aa_hook.h`、`native/src/aa_hook.c`（由 `native/src/ala_core.c` 暴露 `initHardwareAa` / `setHardwareAaMode` / `getAaDiagStatus`，传入 117 项偏移；在 `livery_hook.c` 的 `EventSystem.Update` 中紧随 `res_on_unity_main_tick()` 后调 `aa_on_unity_main_tick()`），配套 `app/src/main/assets/ala_taa_modern.bundle`（`32,547 B`，`.tools/build_taa_bundle_v1.py` 以 `glslc --target-env=vulkan1.0 -O0` 构建，`Hidden/AlaMobile/DirectTAAv1` `CAB-ala0direct0taa0v1r200000000000`，Vulkan SMOL-V + GLES3 双后端，解压缓存名 `ala_taa_direct_v1_r2.bundle` 并自动清理旧缓存）。
- **核心策略**：
  - 与 `res_hook.c` 解耦：`aa_hook` 不再 hook `applyChosenResolution` 或自建 `PresentCamera`/`superResRT`，通过 `res_hook.h` 7 个协作接口共享 `sceneRT`、活跃叠加相机状态（`res_has_active_overlay_cam`）与拍照源 `taaRT`；非 TAA 模式（`UNCHANGED`/`OFF`）下 `aa_on_unity_main_tick` 仅在切相机首帧查一次 `is_beautify_active_on_camera`（保诊断指纹），其余渲染帧跳过 `GameObject.GetComponent(typeof(Beautify))` 线性扫描。
  - `standaloneTAA` 合成路由：有活跃叠加相机时（`overlay_via_sceneRT`），`BeforeImageEffects` 末追加 `Blit(hist_write -> superResRT)` 并令 `PresentCamera`/`photoSource` 读 `superResRT`；无活跃叠加相机时（`direct_hist_write`）零额外 Blit 直取 `hist_write`。
  - `DirectTAA v1r2` 保持 `v11 DirectTAAv9` 完整算法与 `0.94 / 0.87` 混合权重（5-tap Cross + 亚像素多项式钟形重建 + 零 Pre-Pass 硬件深度重投影 + 座舱双假设锁 `d > 0.02` + `thinPad=0.42` + 高频防闪锁），同时加固老驱动兼容性：显式 `out gl_PerVertex { vec4 gl_Position; };` 去 `CullDistance`、全内联零 `OpSwitch`/`OpUndef`、`highp` 范围检测 + `OpSelect` 替代 `mediump` `OpIsNan`/`OpIsInf`、防 `NaN` 逃逸 `offscreen` 判定，以及 `beautify` 路径 seed/回写统一使用 `Graphics.Blit`；保留 32-bit `RGB111110Float` + `PresentCamera Clear Nothing`、方向盘 SDF 增强与 `Trilinear + Aniso 4x`。
- **Kotlin 配置与 UI**：
  - `ModConfig.kt`：`HardwareAaMode` 精简为 3 档：`UNCHANGED`（不修改）、`OFF`（关闭抗锯齿）、`TAA`（DirectTAA v1）；旧测试版 SMAA/MSAA/SSAA 配置值在 `from()` 安全回落至 `UNCHANGED`。
  - `ConfigurePagerMiuix.kt`：杂项页「去除照相模式的 Logo」下方展示「抗锯齿覆盖（实验性）」（副标题 `替换游戏原生的软件抗锯齿`，图标 `AntiAliasingIcon`），从其他档位切至 `DirectTAA v1` 时弹出 `⚠️ DirectTAA v1 说明` 双按钮确认弹窗（取消 / 确认开启），说明 Unity 2022.3.62f3 Built-in Forward 局限、自研原理与 120 FPS 功耗增幅 ~30% / 轻微拖影软化代价。
- **日志指纹**：`aa_hook: installed DirectTAA v1r2`、`aa_hook: DirectTAA v1 preCull jitter active`、`aa_hook: DirectTAA v1r2 active[beautify|standalone]`（`beautify` 附 `copyTex=0`）、`aa_hook: standaloneTAA composite mode -> overlay_via_sceneRT|direct_hist_write`、`res_hook: photo(shutter=off) captured taaRT|superResRT`。

---

## 4. 已否决的方案

1. **托管 `RenderTexture`/`Camera` 裸指针跨帧缓存** → 切场景或 GC 后触发 `libunity.so+0x6f41d8` `SIGSEGV` `[V]`——Boehm GC 回收复用。改为 `il2cpp_gchandle_new` 钉住 + `m_CachedPtr` 判活。不要再试。
2. **仅把主相机绑到 `superResRT` 而不管叠加相机** → 车手选择界面背景全黑 `[V]`——`AnimatedDriversMenuCluster/Camera`（`depth=0, clear=Nothing, HDR=True`）在独立空黑 RT 上渲染覆盖了 `PresentCamera` 输出。必须 `sync_overlay_cameras` 共绑同一 `superResRT` 并将 `PresentCamera.depth` 移到最顶层。不要再试。
3. **直接借用 `PostProcessLayer` 承载 TAA** → 每帧多出 4 次全屏拷贝/MRT 且被车库/赛道管线来回打断 `[V]`——`feat/aa-override` 改为直注自定义 `DirectTAA` Shader。不要再试。
4. **未给自建 AssetBundle / Shader / Material / 历史 RT 设 `HideFlags.HideAndDontSave (61)`** → 进赛道再回车库后 TAA 永久失效直至重启游戏 `[V]`——场景卸载清掉了自建资产。设 `hideFlags=61` 后实机验证切场景无缝恢复。不要再试。
5. **仅 hook `Beautify.OnRenderImage` 执行 TAA** → 赛道完全不生效 `[V]`——赛道运行时禁用 `Beautify`，必须通过 `Camera.FireOnPreCull`/`FireOnPostRender` + `BeforeImageEffects` `CommandBuffer` 独立路径覆盖。不要再试。
6. **在 Built-in Forward 开启 `DepthTextureMode.Depth | MotionVectors (5)`** → 100% 分辨率掉至 `95 FPS`、`6.25 W`、GPU 满载降频 `[V]`——额外触发 ~2,163 个几何重绘与 `41 MB/帧` MV 带宽。不要再试。
7. **HDR `superResRT` 使用 `RenderTextureFormat.DefaultHDR (9)`（64-bit `RGBAHalf`）与 `PresentCamera` 开 `Clear SolidColor`** → 带宽翻倍且多一次全屏清零写 `[V]`——改优先 32-bit `RGB111110Float (22)` + `Clear Nothing`。不要再试。
8. **TAA Shader 中使用 9× `exp()` Blackman-Harris / 5-tap Catmull-Rom / `thinPad=0.42` + `0.94/0.87` 高混合 + `d>0.02` 宽座舱锁** → 前者拖垮车库帧率至 51 FPS，后者把 0–5 米路面锁死在原地产生 ~48 帧严重拖影与发糊 `[V]`。不要再试。
9. **TAA Shader 中用 `disocc` 将 `clipDist>0` 的 `blend` 打 3.5 折（压到 `0.18`）+ `CAS 0.65`** → 专门关闭锯齿边缘的时域累积并将边缘重新锐化，抗锯齿效果退化至接近 MSAA `[V]`。不要再试。
10. **在 120 FPS 下试图把 3-Pass TAA 功耗压回与原生 1-Pass（`4.18 W @ 220 MHz 72.8%`）持平** → 物理上不可达 `[V]`——原生 220 MHz 余量不足 10%，任何额外离屏 RenderPass 必然触发 Adreno 升频至 `295+ MHz`。不要再试。
11. **快门开启路径直接将 `superResRT` 无翻转 `Graphics.Blit` 进 `rt2`，或保留原版 5 张 `ARGBFloat` RT + C# 逐像素 `GetPixel`/`powf`/`SetPixel` 跑 200% 超采** → 前者会被 `Hidden/MotionBlur/Apply` 无条件 `uv.y = 1.0 - uv.y` 翻成倒图，后者在 200%（`4800×2160`）下占 ~830 MB 显存并在主线程卡死 1000 万次 `powf` `[V]`。必须预 Y-flip + `ARGBHalf` + GPU Linear→sRGB 读回。不要再试。
12. **在 `res_hook` 与 `aa_hook` 并存时重复 hook `applyChosenResolution` / 双建 `PresentCamera`，或在独立 `DirectTAA`（`standaloneTAA=1`）下让 `>100%` 照相模式直读 `superResRT`** → 前者引发双重拦截与相机目标互相覆盖，后者抓到的是 `DirectTAA` 处理前的原始抖动帧，导致 `>100%` 静态拍照几乎无抗锯齿 `[V]`。必须由 `res_hook` 独占分辨率与 `PresentCamera`，并由 `aa_hook` 每帧经 `res_set_photo_source_rt(hist_write)` 登记融合后成品 `taaRT`。不要再试。
13. **用 `glslc -O` 编译自注入 Vulkan Shader、保留隐式 `BuiltIn CullDistance` / 早 `return` 展开的 0-case `OpSwitch` / `mediump` `OpIsNan`/`OpIsInf`，并在 `beautify` 路径用 `Graphics.CopyTexture(hist_write, dst)` 回写** → 在 Adreno 740 与 `spirv-val` 上全绿，但在 `vivo V1981A`（SD865 / Adreno 650 / Android 12 Vulkan 1.1）车库 `beautifyActive=1` 下 100% 黑屏 `[V]`。必须使用 `glslc --target-env=vulkan1.0 -O0` + 显式 `gl_PerVertex` + 无早 `return` 内联 + `highp` 范围判定替代 `isnan`/`isinf` + `Graphics.Blit` 回写（`v1r2`）。不要再试。
14. **在 `standaloneTAA` 下解绑车手叠加相机（`AnimatedDriversMenuCluster/Camera`, `allowHDR=true, ClearFlags=Nothing`）令其直绘 Backbuffer，并将 `PresentCamera`（`cullingMask=0, allowHDR=false, AfterEverything: Blit`）夹在中间深度 `depth=-0.5`（2026-12-28 `e63835f` 方案）** → 2026-12-30 `MEIZU_20` 实机在选车队/选车手装备/选赛道退回选车手界面复现整帧 Backbuffer 冻结：背景赛车停留在旧镜头不动且上一界面的 Screen Space Overlay UI（如「更换涂装」「选择」或赛道卡片）残留在 3D 车手身后 `[X]`——Unity 2022.3 Built-in Forward + Vulkan 下，HDR 叠加相机紧随 `PresentCamera` 靶向 `Backbuffer` 会阻断 `PresentCamera` 更新 Swapchain。必须统一将全部叠加相机绑入共享 `superResRT`、保持 `PresentCamera` 恒在 `max_depth + 0.5` 作唯一 Backbuffer 相机，并仅在 `res_has_active_overlay_cam()` 为真时由 `BeforeImageEffects` 将 `hist_write` 回写 `superResRT`。不要再试。

---

## 5. 待验证

- `[?]` 远端 `vivo V1981A`（Adreno 650 / Android 12）用户复测 `DirectTAA v1r2`（`ala_taa_direct_v1_r2.bundle` + `copyTex=0`），确认黑屏已彻底解决。

- `[?]` 若未来切回 `feat/aa-override` 继续优化 TAA：调回中间黄金点（去掉 `disocc` 对锯齿边的误杀 + `0.90/0.78` 权重 + 轻度 CAS `0.25–0.30`），并实测 `CommandBuffer.CopyTexture`（`0x3383568`）硬件 DMA 替代 `PresentCamera Blit` 在 Adreno Vulkan 上的兼容性与功耗降幅；同时实测 `SteeringWheelUI.BuildHUD`（`0x1A9DD58`）源头替换下划线或 SDF 参数 `dilate=0.18 / softness=0.28 / persp=0.35` 对方向盘断线的实际改善。
- `[?]` 在平板 `OPD2413` 与其他分辨率/刷新率设备上验证 `res_hook`（50%–200% 切换与切回「不修改」还原）。
