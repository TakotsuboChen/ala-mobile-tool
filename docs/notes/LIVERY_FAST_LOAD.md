# 自定义涂装游戏内零延迟加载架构（常驻 GPU 纹理池 + 开屏平滑预热）

> 状态：**活跃** · 最后编纂：2026-12-21
> 一句话结论：游戏原版加载自定义涂装慢的根因是 5 处主线程同步开销（软件 ETC2 压缩、`GetPixels32()` GC 风暴、`Graphics.Blit+ReadPixels` 缩图、逐字节 TGA 解析、每次切车/退赛销毁重建纹理）；模块以 `AImageDecoder` 低优后台预解码 + `aliv_secure_zero` 向量清零 + 帧节流预上传至 `DontUnloadUnusedAsset` 常驻 GPU 池闭环解决，实机将赛道 `AssignCorrectMaterials` 从 15–30s 降至 `9ms`（原版默认涂装 `89ms`），同时保证一进主界面 0 卡顿、车库切车 0 延迟。

---

## 1. 结论（发现）

1. **原版自定义涂装慢于默认涂装的五大主线程瓶颈（8.1.0 正式版 `200155` 反汇编实证）** `[V]`：
   - `sharedMaterialsManager.AssignCorrectMaterials`（`0x1AAADD0`）对每支自定义车队调用 `Texture2D.Compress(highQuality = true)`（`0x3349F18`，全 `.so` 唯一调用点），在 `UnityMain` 单线程软件压缩 2048² ETC2 耗时 ~1.5–3s/张（10 支车队卡死 15–30s）。
   - `customLiverySetter.CheckCustomTeamColors`（`0x18EB1E8`）与 `AssignCorrectMaterials → AssignCustomTeamColor`（`0x1AAA364`）调用 `Texture2D.GetPixels32()` 分配 16–64 MB 托管数组，仅用于读取左下角 4 像素 `pixels[0..3]`（16 字节车队主/副色哨兵）。
   - `sharedMaterialsManager.ResizeTexture`（`0x1AABAEC`）对每支 AI 车队的 2048² 赛车服执行 `Graphics.Blit` → `Texture2D.ReadPixels`（完整 GPU-CPU 管线停顿）→ `Apply` → `Destroy(old)` 缩至 1024²。
   - `GlobalVariables.LoadTGA`（`0x18F2078` / `0x18F2220`）对玩家游戏内自带导入的 `.tga` 逐像素调用 3–4 次虚函数 `BinaryReader.ReadByte()`（2048² 达 1677 万次虚调用）。
   - `customLiverySetter.SetLivery` 与 `sharedMaterialsManager.OnDestroy` 在每次切车或切场景时 `Object.Destroy` 销毁纹理，次次重解重传 22.4 MB RGBA32。
2. **`Texture2D.LoadRawTextureData(IntPtr, int)` 开启 `mipChain=true` 时必须传入完整 mip 链字节数** `[V]`：对 2048² RGBA32 必须传 `22,369,620 B`（mip 0..1×1），仅传 mip 0（`16,777,216 B`）必抛 `UnityException` 回落慢路径 `ImageConversion.LoadImage`；后台线程生成完整 mip 链后调用 `Apply(updateMipmaps=false, makeNoLongerReadable=true)` 可令主线程零 CPU mip 开销。
3. **`aliv_secure_zero` 的逐字节 `volatile uint8_t` 循环曾是主界面卡顿主犯** `[V]`：清零 22.4 MB 触发 2237 万次 `strb` 阻塞 `UnityMain` 20–30ms/张；改用 `memset(ptr, 0, len)` + 编译器内存屏障 `__asm__ __volatile__("" : : "r"(ptr) : "memory")` 后走 ARM64 `dc zva`，降至 `<0.5ms` 且保持同等防优化消除与不落盘红线。
4. **`level0` 开屏动画场景存在活跃 `EventSystem.Update`** `[V]`：在 `livery_install_hooks`（开屏期）立即启动 3 个 `nice(+10)` 后台低优线程预解码，再经 `EventSystem.Update` 首屏 400ms 冷却 + 慢帧（`>14ms`）让路 + 间隔节流（2048² ≥100ms / 10× 耗时，1024² ≥50ms / 8× 耗时）泵入常驻 GPU 池，可在进入主界面前 1.28s 就静默完成全年代 40 张（10 车身 + 10 1024² 赛车服 + 20 1024² 头盔）预热；进主界面首帧 0 待传、车库狂点切车 0 延迟、进赛道 `AssignCorrectMaterials` 仅 `9ms`。

---

## 2. 依据（研究）

### 2.1 8.1.0 正式版（`200155`）关键方法 RVA `[V]`
- `UnityEngine.Texture2D$$Compress(bool)`：`0x3349F18`（全二进制唯一 `bl` 来源为 `sharedMaterialsManager$$AssignCorrectMaterials`）
- `UnityEngine.Texture2D$$GetPixels32()`：`0x334C56C`
- `UnityEngine.Texture2D$$LoadRawTextureDataImpl(IntPtr, ulong)`：`0x334C13C`（反汇编确认校验 `size >= fullMipChainBytes`）
- `UnityEngine.Texture2D$$Apply(bool, bool)`：`0x334C3B0`
- `UnityEngine.Object$$Destroy(Object)`：`0x336B524`
- `customLiverySetter$$CheckCustomTeamColors(Texture2D)`：`0x18EB1E8`
- `sharedMaterialsManager$$AssignCorrectMaterials()`：`0x1AAADD0`
- `sharedMaterialsManager$$ResizeTexture(Texture2D, int, int)`：`0x1AABAEC`
- `GlobalVariables$$LoadTGA(string)`：`0x18F2078`

### 2.2 `MEIZU_20`（骁龙 8 Gen 2 / Flyme）实机日志对比 `[V]`
- **原版默认涂装基线**：`AssignCorrectMaterials done in 89ms`。
- **v2（无 GPU 池，仅修复 mip 链）**：车库命中 29–37ms，快速连点掉至 200–390ms，赛道 `AssignCorrectMaterials` 3681ms。
- **v3（GPU 池上线，无节流 + `volatile` 清零）**：
  ```
  [12:18:24.991] livery: AssignCorrectMaterials done in 9ms (gpu_hits=20 dec_hits=0 compress_skip=10 fast_px32=10 fast_resize=9 fast_tga=0 pool=41)
  ```
  但主界面前 2–3 秒严重掉帧（用户实测反馈）。
- **v3.1（开屏 3 低优核预解码 + `memset` 屏障清零 + 帧节流泵入）**：
  ```
  [12:26:30.445] livery: boot pre-decode queued for era=0 on 3 low-prio workers
  [12:26:36.441] livery: paced GPU pre-warm complete (uploaded=40 total_ms=479 max_single_ms=56 wall_ms=4707 pool=40)
  [12:26:37.723] livery: pre-warming full era=0 (focus_team=0) on 3 low-prio workers
  ```
  进主界面前 1.28s 已全部常驻 GPU 池，用户确认「可以，非常快速流畅」。

---

## 3. 实现（固化）

- **偏移表**：`app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt` 新增 8 项加速/池化偏移（`TEXTURE2D_COMPRESS`、`TEXTURE2D_GET_PIXELS32`、`CUSTOM_LIVERY_SETTER_CHECK_TEAM_COLORS`、`SMM_ASSIGN_CORRECT_MATERIALS`、`SMM_RESIZE_TEXTURE`、`GLOBAL_VARS_LOAD_TGA_PATH`、`UNITY_OBJECT_DESTROY_1`、`UNITY_TEXTURE2D_APPLY_2`），经 `NativeBridge.initLiveries` → `native/src/ala_core.c` 透传。
- **核心引擎**：`native/src/livery_hook.c` / `native/src/livery_hook.h`
  - **解码加速**：`dlopen("libjnigraphics.so")` 绑定 NDK `AImageDecoder`（Android 11+），赛车服槽位设 `AImageDecoder_setTargetSize(..., 1024, 1024)` 直缩对齐原版分辨率；游戏原生未压缩 24/32bpp TGA 走 `decode_tga_file_to_rgba`；解码线程内垂直翻转 + 缓存 `corners[4]` + `generate_mipmaps_rgba32_inplace`。
  - **低优开屏预热与节流泵入**：`DECODE_WORKERS = 3`（入口 `setpriority(PRIO_PROCESS, 0, 10)`）、`DECODE_CACHE_MAX_BYTES = 192 MiB`、`boot_predecode_initial_era()` 在 `livery_install_hooks` 立即排入默认车队 0 优先的全年代队列；`gpu_pool_pump_one_ready_on_unity_main` 按 `priority`（`livery > suit > helmet`）+ 400ms 冷却 + 慢帧（`>14ms`）让路 + 自适应间隔泵入。
  - **常驻 GPU 池与生命周期保护**：`g_gpu_pool[64]`（`HideFlags.DontUnloadUnusedAsset = 32` + `il2cpp_gchandle_new`），拦截 `Object.Destroy(Object)` 与 `Texture2D.Apply(bool, bool)` 跳过池内对象销毁与重复上传；切换年代时淘汰旧年代（单年代全驻约 392 MB 显存，等于赛道峰值）；实时换装或文件 `mtime/size` 变更时在 `UnityMain` 安全清空重建。
  - **赛道预热衔接**：`native/src/lap_hook.c` 的 `proxy_llv_awake` 调用 `livery_notify_race_scene_loading()` 补齐未入池槽位。
- **高速安全清零**：`native/src/aliv_crypto.c` `aliv_secure_zero()` 使用 `memset` + 内存屏障，保障 `.aliv` 明文 PNG 与 RGBA 内存用完即清且绝不落盘。
- **特征日志串**：`livery: boot pre-decode queued`、`livery: paced GPU pre-warm complete`、`livery: AssignCorrectMaterials done in ...`。

---

## 4. 已否决的方案

- **v1：仅传 mip 0 字节给 `Texture2D.LoadRawTextureData(IntPtr, int)`（`mipChain=true`）** `[X]`：Unity 每次抛 `UnityException` 静默回落 `ImageConversion.LoadImage`（~350ms/张，进赛道仍 7.8s）。不要再试。
- **v2：仅做 CPU 内存解码缓存（±2 车队邻域）+ 放任游戏 `Destroy` 重建 GPU 纹理** `[X]`：车库正常命中仍 29–37ms、高速连点飙至 200–390ms，进赛道按乱序 `6,4,9,7,8,3,5,0,2,1` 请求撞 128 MB 背压导致 3.68s（远慢于默认涂装 89ms），用户实测否决。不要再试。
- **v3：在进主界面后才起 6 个 `nice=0` 线程且每帧无节流泵入 40 张 + 主线程 `volatile uint8_t` 逐字节清零** `[X]`：虽然赛道降至 `9ms`，但 6 核抢大核 + `aliv_secure_zero` 25ms/张 + 连续 40 帧塞爆 `GfxDevice` 命令环引发主线程同步 Flush，导致一进主界面极度卡顿（用户明确否决「不能以主界面卡顿为代价」）。不要再试。

---

## 5. 待验证

- `[?]` 低内存（6–8 GB RAM）或老芯片设备在双年代切换与连续多场赛道下的显存/内存峰值稳定性（依赖跨机型内测日志）。
- `[?]` Android 10 及以下无 `AImageDecoder` 设备的 `ImageConversion.LoadImage` 回落路径回归（依赖老系统实机）。
- `[?]` 游戏内自带导入的 `.tga`（含非标准 RLE TGA）与实时换装同时使用时的路径覆盖（依赖导入 `.tga` 实测）。

## 6. 升级检查清单

游戏引擎升版时除核对上述 8 个新 RVA 外，必须确认：
1. `Texture2D.Compress(bool)` 调用点是否仍仅限 `sharedMaterialsManager.AssignCorrectMaterials`。
2. `customLiverySetter.CheckCustomTeamColors` 与 `AssignCustomTeamColor` 是否仍仅读取 `pixels[0..3]`。
3. 赛车服目标缩放分辨率是否仍为 `1024×1024`。
