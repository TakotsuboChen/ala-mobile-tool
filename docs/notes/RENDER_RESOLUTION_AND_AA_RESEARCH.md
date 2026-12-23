# 渲染分辨率覆盖与抗锯齿（DirectTAA / MSAA）逆向与实测研究

> 状态：**活跃** · 最后编纂：2026-12-23
> 一句话结论：Ala Mobile 8.1.0（Unity 2022.3.62f3 Built-in Forward / Vulkan）原生将渲染分辨率封顶在 80% 且赛道关闭 Beautify 直绘 Backbuffer；`main` 已合入低开销「覆盖渲染分辨率（50%–200%）」功能（`res_hook.c`），抗锯齿覆盖与 `DirectTAA v4–v10` 全量实验暂存于本地分支 `feat/aa-override`（`fa2af67`）。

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
- `il2cpp-dumps/v8.1.0-release/dump.cs` 与 `libil2cpp.so` 反汇编确认：`GlobalVariables.applyChosenResolution`（`0x18F1EAC`）、`Camera.FireOnPreCull`（`0x3320698`）、`Camera.FireOnPostRender`（`0x3320770`）、`Camera.get_worldToCameraMatrix`（`0x331DDB0`，64B `x8` 间接返回）、`GL.GetGPUProjectionMatrix`（`0x332DCA4`，`x0=&proj, w1=renderIntoTexture, x8=ret`）、`CommandBuffer.SetGlobalTexture` subElement 重载（`0x3383A60`）。

---

## 3. 实现（固化）

### 3.1 已合入 `main`：覆盖渲染分辨率（50%–200%）

- **Native 实现**：`native/src/res_hook.h`、`native/src/res_hook.c`（由 `native/src/ala_core.c` 暴露 `initRenderResolution` / `setRenderResolutionOverride` / `getRenderResolutionDiagStatus`，在 `native/src/livery_hook.c` 的 `EventSystem.Update` 钩子中调 `res_on_unity_main_tick()`）。
- **核心策略**：
  - `GlobalVariables.applyChosenResolution`（`OffsetTable.GLOBAL_VARIABLES_APPLY_CHOSEN_RESOLUTION = 0x18F1EACL`）单点拦截。
  - `50%–100%` 走 `Screen.SetResolution`；`101%–200%` 走 `superResRT`（优先 `RGB111110Float=22`）+ `PresentCamera`（`ClearFlags=Nothing`）+ `sync_overlay_cameras` 防黑屏同步；全托管指针走 `managed_ref_t`（GCHandle）。
- **Kotlin 配置与 UI**：
  - `ModConfig.kt`：`RenderResolutionMode`（`UNCHANGED` / `CUSTOM`，默认不修改）、`renderResolutionPercent`（`50..200`，默认 `100`）。
  - `ConfigurePagerMiuix.kt`：杂项页「替换开场动画背景音」下方新增「覆盖渲染分辨率」下拉 + 滑条（标题 `分辨率：`，动态换算横屏物理像素如 `100% (2400 × 1080)`）；杂项图标在 `CustomIcons.kt` 更新为 `Miscellaneous.svg`。
  - `AlaMobileModule.kt`（早期 + 主初始化）与 `ConfigReceiver.kt`（实时广播同步）。
- **日志指纹**：`res_hook: installed (resPct=%d%%, applyChosenHook=%d)`、`res_hook: Screen.SetResolution ...`、`res_hook: superRes RT ready ...`。

### 3.2 本地实验分支 `feat/aa-override`（`fa2af67`）

- 完整保留 `native/src/aa_hook.c/.h`、`app/src/main/assets/ala_taa_modern.bundle`（`Hidden/AlaMobile/DirectTAAv10`，Unity 2022.3.62f3 Vulkan SMOL-V + `P18` `PGlobals` 补丁，生成脚本位于 scratch `build_taa_bundle_v4.py`）、`AntiAliasingIcon` 与全部 117 项偏移。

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

---

## 5. 待验证

- `[?]` 若未来切回 `feat/aa-override` 继续优化 TAA：调回中间黄金点（去掉 `disocc` 对锯齿边的误杀 + `0.90/0.78` 权重 + 轻度 CAS `0.25–0.30`），并实测 `CommandBuffer.CopyTexture`（`0x3383568`）硬件 DMA 替代 `PresentCamera Blit` 在 Adreno Vulkan 上的兼容性与功耗降幅；同时实测 `SteeringWheelUI.BuildHUD`（`0x1A9DD58`）源头替换下划线或 SDF 参数 `dilate=0.18 / softness=0.28 / persp=0.35` 对方向盘断线的实际改善。
- `[?]` 在平板 `OPD2413` 与其他分辨率/刷新率设备上验证 `res_hook`（50%–200% 切换与切回「不修改」还原）。
