# 自定义涂装游戏内零延迟加载架构（常驻 GPU 纹理池 + 开屏平滑预热）

> 状态：**活跃** · 最后编纂：2026-12-27
> 一句话结论：游戏原版加载自定义涂装慢的根因是 5 处主线程同步开销（软件 ETC2 压缩、`GetPixels32()` GC 风暴、`Graphics.Blit+ReadPixels` 缩图、逐字节 TGA 解析、每次切车/退赛销毁重建纹理）；模块以 `AImageDecoder` 低优后台预解码 + `aliv_secure_zero` 向量清零 + 帧节流预上传至 `128` 槽 `DontUnloadUnusedAsset` 常驻 GPU 池闭环解决（v3.2 补全 Grand Festival 双年代混跑防护，v3.3 补齐 `IRDS.UI.sharedMaterialsManager` 命名空间与 GPU 池精准按需解绑根治赛道变黑，**v3.4 消除 `GetResolvedTeam`/`PlayerPrefs` 跑圈热路径同步 FUSE `stat()`/`open()` 根治中端机第 2 圈过弯单帧冻结 160–344ms**），实机将单年代与 Grand Festival 赛道加载均压至与原版相当，同时保证主界面 0 卡顿、车库切车 0 延迟、连续重开零白模变色、赛道切出与热换装零黑车、第 2 圈及后续过弯零单帧顿挫。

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
4. **`level0` 开屏动画场景存在活跃 `EventSystem.Update`** `[V]`：在 `livery_install_hooks`（开屏期）立即启动 3 个 `nice(+10)` 后台低优线程预解码，再经 `EventSystem.Update` 首屏 400ms 冷却 + 慢帧（`>14ms`）让路 + 间隔节流（2048² ≥100ms / 10× 耗时，1024² ≥50ms / 8× 耗时）泵入常驻 GPU 池，可在进入主界面前 1.28s 就静默完成全年代预热；进主界面首帧 0 待传、车库狂点切车 0 延迟、进赛道 `AssignCorrectMaterials` 仅 `9ms`。
5. **Grand Festival 双年代重开白模/车队变色根因（2026-12-23 `MEIZU_20` 日志 + `0x1AAA918` 反汇编实证）** `[V]`：
   - 地效 10 队（40 槽）+ 空力 11 队（44 槽）全满共 **84 张**纹理；原 `GPU_POOL_SLOTS = 64` 在 Grand Festival 混跑首次重开随机抽中第 65 张车贴（`id=9` / `id=4`）时溢出未入池，但该纹理已由 `upload_rgba_to_texture2d(..., make_non_readable=true)` 释放 CPU 像素。
   - `AssignCorrectMaterials`（`0x1AAA918`）执行序列为 `loadSetLivery` (`0x1aaada4`) → `GetPixels32` (`0x1aaadb4`) → `Compress` (`0x1aaadd0`) → **`Texture2D.Apply(bool,bool)` (`0x1aaade4`)**。原 `proxy_tex2d_apply_2` 只拦截 `gpu_pool_contains(self)`，放行了溢出未入池的不可读纹理 → Unity 抛未捕获 `UnityException: Texture is not readable` 直接炸穿 `AssignCorrectMaterials`：后续车贴与车队颜色赋值全部跳过（大片白模 + 全队颜色变白），且 C++ 异常展开跳过了 `g_in_assign_materials = false` 复位导致永久卡死。
   - 此外，原实现切年代无条件驱逐另一年代 GPU 池、`livery_notify_race_scene_loading` 只预解单年代、赛道加载期工作线程仍固定 `nice(+10)`、且 `era=1` 预热循环写死 `10` 支车队漏掉凯迪拉克（`team_id=20`），致使 Grand Festival 首次进赛道单线程同步硬解 23 张（多耗 ~4.8s）。
6. **赛道内涂装突然消失变纯黑根因（v3.3，2026-12-23 OnePlus `PJZ110` 用户日志 + `dump.cs` + `MEIZU_20` 实证）** `[V]`：
   - 8.1.0 中 `sharedMaterialsManager` 位于 **`IRDS.UI`** 命名空间（`dump.cs` L79189：`// Namespace: IRDS.UI`），而 `ensure_unity_scene_api()` 原写 `g_class_from_name(img, "", "sharedMaterialsManager")`（空命名空间），导致 `g_u.smm_cls` 恒为 `NULL`、实时刷新日志恒为 `smm=0`（仅 `cm=1` 刷头盔，从未刷过赛道车身与赛车服）。
   - 同时 `livery_notify_live_update()` 与配置同步原采用 `gpu_pool_clear_all_on_unity_main()`，在场景刷新**之前**直接对全池 `32–84` 张 `Texture2D` 调用 `Object.Destroy`；一旦用户在赛道中切出打开模块 App（触发 `App.syncMailboxAsync` 回写发出 `LIVERY_UPDATE`）或改配置，当前赛车 `_MainTex1` 引用的在池贴图当场被销毁，Unity Vulkan 采样已销毁纹理输出纯黑 `(0,0,0,1)`（保留 PBR 光泽），且 `smm=0` 无法刷回。
   - 改用优先 `"IRDS.UI"` 查类 + **精准按需解绑** `gpu_pool_prune_stale_on_unity_main()`（未变槽位原封保留；变更/移除槽位仅移出池、恢复 `HideFlags.None (0)`、释放 `GCHandle` 而不强行 `Object.Destroy`，交由随后游戏自身 `Destroy` 或切场景 `UnloadUnusedAssets` 回收）+ `sync_configs_locked()` 按表内容实际差异判定 `changed`，实机闭环解决变黑并打通赛道热换装。
7. **第 2 圈起弯道与实时排名刷新单帧冻结 160–344ms 根因（v3.4，2026-12-27 `vivo V2312A` 远端双份日志 + `libil2cpp.so` 反汇编 + `MEIZU_20` 实机验证）** `[V]`：
   - **游戏第 2 圈专属高频调用链**：第 1 圈无历史圈速与微扇区基线，游戏几乎不查车手/车队名录；进入第 2 圈后，弯道密集微扇区（`IRDSCarControllerAI.SendMicrosectorsGapToUI` `0x1A40360` → `odometerHandler.UpdateMicrosectors` `0x1A768A0` → `GetResolvedDriverFromDriverId` `0x17B7D68` → `GetResolvedTeamFromDriverId` `0x17B7CF0` → `GetResolvedTeam` `0x17B6B60`）与实时排名刷新（`IRDSStatistics.UpdateTimesUI` `0x1A2C8CC` → `odometerHandler.UpdatePlayerPositionInQuali` `0x1A85488` + `ChampionshipManager.populateLiveTimingInfo` `0x178CAD0`）会在 `UnityMain` **单帧内调用 `GetResolvedTeam()` 20–30 次**（同批反汇编亦证伪 `IRDSSkidmarks.LateUpdate` `0x179E258` 随圈数膨胀——该函数自首条胎印起恒操作固定 `maxMarks=1024` / 4096 顶点）。
   - **模块热路径 FUSE 风暴**：旧实现中每 1 次 `proxy_get_resolved_team()` 调 3 次 `find_slot_state()` + 3 次 `slot_blob_is_readable()`；前者每次无条件调 `sync_configs_locked()`（2 次 FUSE `stat()`），后者每次无条件 `stat()` + 非池时 `open()+close()` ⇒ **单次查询 9 次同步 Android FUSE syscall**，第 2 圈刷新排名单帧暴增至 **200+ 次内核↔MediaProvider 同步往返**，在中端芯片（骁龙 6 Gen 1 + 满载 44 槽）上将 `UnityMain` 周期性卡死 `60–344ms`（帧间仍稳 50–60 FPS，因此调低画质与关闭 120 FPS 均无效；旗舰机 UFS 4.0 + 强 CPU 掩盖了该卡顿）。
   - **伴随定位**：`native_log.c` 后台线程逐行 `open/fstat/write/close`（每 0.5s 探针突增 38–78 次 FUSE 往返）；`ThreadCpuProbe.kt` 按线程名 `comm` 建快照表致多个同名 `lamobileFormula` 线程跨 `tid` 错减、虚假飙升至 `128.8–143.6%`。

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
- `IRDSCarControllerAI$$SendMicrosectorsGapToUI()`：`0x1A40360` → `odometerHandler$$UpdateMicrosectors()`：`0x1A768A0` → `AnagraphicCustomizationManager$$GetResolvedTeam()`：`0x17B6B60`
- `IRDSStatistics$$UpdateTimesUI()`：`0x1A2C8CC` → `odometerHandler$$UpdatePlayerPositionInQuali()`：`0x1A85488` / `ChampionshipManager$$populateLiveTimingInfo()`：`0x178CAD0` → `GetResolvedTeam()`：`0x17B6B60`
- `IRDSSkidmarks$$LateUpdate()`：`0x179E258`（反汇编确认固定 `maxMarks=1024`，排除胎印随圈数膨胀假设）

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
- **v3.3（赛道切出防黑车与热换装闭环，`MEIZU_20` `pid=22153`，2026-12-23）**：
  - 故障基线（OnePlus `PJZ110` `52b4895`）：`15:20:11` 进赛道 `AssignCorrectMaterials (gpu_hits=1 pool=32)` → `15:20:18` 模块启动回写连发两次 `LIVERY_UPDATE` → `GPU texture pool cleared (32 textures freed)` → `live scene refreshed (... smm=0 ... cm=1 ...)` → 计时赛车身瞬间变纯黑。
  - 修复实证（`MEIZU_20` `pid=22153`）：
    ```
    [21:17:47.872] livery: AssignCorrectMaterials done in 6ms (gpu_hits=2 ... pool=84)
    [21:17:47.936] livery: scene API resolved (ready=1, smm=1, cm_off=104/480/744)
    [21:18:03..12] 4× equipped config synced (exists=1 active=84 diff=0)  // 赛道改普通配置零清池
    [21:19:23.463] livery: equipped config synced (exists=1 active=84 diff=1)
    [21:19:23.598] livery: GPU texture pool pruned (detached=1 kept=83)
    [21:19:24.095] livery: fast-uploaded 2048x2048 id=11 in 456ms (dec_hit=1 race=1 pool=84)
    [21:19:24.106] livery: live scene refreshed (cls=0 du=0 ec=0 da=0 smm=1 sch=0 cm=1 cmh=0)
    ```
    用户确认赛道内新涂装已实时切换且画面正常。
- **v3.4（消除热路径 FUSE 同步调用 + 批写日志 + `tid` 差分，2026-12-27）**：
  - 故障基线（`vivo V2312A` = iQOO Z8x 5G / SD6 Gen 1 / 44 槽自定义涂装，四次会话含 `pid=6858` `force120=false` 零踏板触摸）：第 1 圈（`0–120s`，240 个 `ABSdiag` 窗）**0 次冻结**，稳 `46–50 FPS`（最大 43ms）；第 2 圈（`120–152s`）基线帧率仍稳 `50–60 FPS`（15–20ms/帧），却每 1–5s 突现单帧 `UnityMain` 冻结 `60–187ms`（`pid=9402` 峰值 `344ms`）。
  - 修复实证（`MEIZU_20` `pid=22248`，满载 84 槽、多圈 + Auto DRS）：
    - 二进制反汇编验证：`find_slot_state` 仅在 `g_force_reload != 0` 时分支调用 `sync_configs_locked`；`slot_blob_is_readable` 零 `stat@plt`，命中 `g_trial_readable`/`g_equip_readable` 直接返回；`logq_writer` 启用 16 KB `batch_buf` 单批写入。
    - 实机日志：配置同步仅在启动期触发（进赛道后零冗余同步、零 `unreadable` 警告），`AssignCorrectMaterials done in 88ms (gpu_hits=20 ... pool=84)`，435 个 `ABSdiag` 500ms 窗口 `min=476.0ms / p50=499.0ms / p95=508.0ms / p99=511.0ms / max=527.0ms`（`>540ms` 异常 **0 次**）；`native_log` 8,633 行 0 丢行；`CPUprobe` `lamobileFormula` 由修前虚假 `128.8–143.6` 回落至真实 `1.1–5.6`。

---

## 3. 实现（固化）

- **偏移表**：`app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt` 新增 8 项加速/池化偏移（`TEXTURE2D_COMPRESS`、`TEXTURE2D_GET_PIXELS32`、`CUSTOM_LIVERY_SETTER_CHECK_TEAM_COLORS`、`SMM_ASSIGN_CORRECT_MATERIALS`、`SMM_RESIZE_TEXTURE`、`GLOBAL_VARS_LOAD_TGA_PATH`、`UNITY_OBJECT_DESTROY_1`、`UNITY_TEXTURE2D_APPLY_2`），经 `NativeBridge.initLiveries` → `native/src/ala_core.c` 透传。
- **核心引擎**：`native/src/livery_hook.c` / `native/src/livery_hook.h`
  - **解码加速**：`dlopen("libjnigraphics.so")` 绑定 NDK `AImageDecoder`（Android 11+），赛车服槽位设 `AImageDecoder_setTargetSize(..., 1024, 1024)` 直缩对齐原版分辨率；游戏原生未压缩 24/32bpp TGA 走 `decode_tga_file_to_rgba`；解码线程内垂直翻转 + 缓存 `corners[4]` + `generate_mipmaps_rgba32_inplace`。
  - **低优开屏预热与节流泵入**：`DECODE_WORKERS = 3`（入口 `setpriority(PRIO_PROCESS, 0, 10)`）、`DECODE_CACHE_MAX_BYTES = 192 MiB`、`boot_predecode_initial_era()` 在 `livery_install_hooks` 立即排入默认车队 0 优先的全年代队列；`gpu_pool_pump_one_ready_on_unity_main` 按 `priority`（`livery > suit > helmet`）+ 400ms 冷却 + 慢帧（`>14ms`）让路 + 自适应间隔泵入。
  - **常驻 GPU 池与生命周期保护（v3.2–v3.3，2026-12-23）**：`g_gpu_pool[128]`、`g_tex_corners[192]`、`DECODE_QUEUE_SLOTS=128`；`tex_corner_entry_t` 增加 `non_readable` 位（随 `Object.Destroy` 同步失效防地址复用），`proxy_tex2d_apply_2` 拦截 `gpu_pool_contains(self) || tex_is_uploaded_non_readable(self)`；`gpu_pool_store_on_unity_main` 先确认入池并获得 `GCHandle` 后再设 `HideFlags.DontUnloadUnusedAsset = 32`；`proxy_event_system_update` 入口兜底复位异常残留的 `g_in_assign_materials` / `g_race_batch_mode` / `g_race_is_grand_festival`；`era=1` 预热按 `11` 支车队（`10..20`）覆盖凯迪拉克；配置更新与 `LIVERY_UPDATE` 走 `gpu_pool_prune_stale_on_unity_main()` + `gpu_pool_detach_slot_on_unity_main()` 仅安全解绑变更/移除槽位（恢复 `HideFlags.None` + 释 `GCHandle`，不强行 `Object.Destroy`）；`ensure_unity_scene_api()` 优先查 `("IRDS.UI", "sharedMaterialsManager")` 回落 `""`，`sync_configs_locked()` 按表 `memcmp` 实际差异判定 `changed`（表未变时仅轻量 `prune` 检测原地覆写文件）。
  - **跑圈热路径零 FUSE 系统调用（v3.4，2026-12-27）**：`find_slot_state()` 与 `has_any_protected_slot()` 改为纯内存查找（仅 `g_force_reload == true` 时懒同步，正常由 `livery_install_hooks`、`livery_notify_live_update`、`livery_reload_configs`、`proxy_event_system_update` 的 `g_focus_check_pending` 负责同步）；新增独立于 `livery_table_t` 的 `livery_readable_cache_t`（`g_trial_readable` / `g_equip_readable` + `g_readable_cache_gen` 代次，绝不破坏 `sync_configs_locked` 的 `memcmp` 差异判定），`slot_blob_is_readable(kind, media_dir, slot)` 命中即 0 syscall 返回，仅在配置重载、切回前台、目录变更或 `gpu_pool_prune_stale_on_unity_main` 发生 `detached > 0` 时清零失效。配套优化 `native/src/native_log.c`（`logq_writer` 16 KB `batch_buf` 单批 `open/fstat/close`）与 `app/src/main/kotlin/tools/alamobile/mod/util/ThreadCpuProbe.kt`（按 `tid` 建快照差分 + `elapsedRealtime` 实际采样间隔）。
  - **双层双年代加载策略（v3.2）**：
    - `≥9 GiB` 物理内存设备（12GB+ 手机）经 `device_supports_dual_era_gpu_pool()` 启用双年代常驻（切年代不驱逐另一年代，主年代预热完成后自动在主菜单空闲期温和节流预热第二年代）；`<9 GiB` 设备维持单年代（392 MB）防 LMK。
    - `native/src/lap_hook.c` 的 `proxy_llv_awake` 提前解析并读取 `GlobalVariables.isGrandFestival` 传给 `livery_notify_race_scene_loading(is_gf)`；Grand Festival 加载时 `prefetch_race_batch` 优先把缺失年代头盔与车贴/赛车服推入后台队列，`decode_worker_main` 在 `g_race_batch_mode` 期间动态提至 `nice(0)` 满速跑大核、回主菜单恢复 `nice(+10)`。
- **高速安全清零**：`native/src/aliv_crypto.c` `aliv_secure_zero()` 使用 `memset` + 内存屏障，保障 `.aliv` 明文 PNG 与 RGBA 内存用完即清且绝不落盘。
- **特征日志串**：`livery: boot pre-decode queued`、`livery: paced GPU pre-warm complete`、`livery: AssignCorrectMaterials done in ...`、`livery: scene API resolved (ready=1, smm=1, ...)`、`livery: GPU texture pool pruned (detached=... kept=...)`。

---

## 4. 已否决的方案

- **v1：仅传 mip 0 字节给 `Texture2D.LoadRawTextureData(IntPtr, int)`（`mipChain=true`）** `[X]`：Unity 每次抛 `UnityException` 静默回落 `ImageConversion.LoadImage`（~350ms/张，进赛道仍 7.8s）。不要再试。
- **v2：仅做 CPU 内存解码缓存（±2 车队邻域）+ 放任游戏 `Destroy` 重建 GPU 纹理** `[X]`：车库正常命中仍 29–37ms、高速连点飙至 200–390ms，进赛道按乱序 `6,4,9,7,8,3,5,0,2,1` 请求撞 128 MB 背压导致 3.68s（远慢于默认涂装 89ms），用户实测否决。不要再试。
- **v3：在进主界面后才起 6 个 `nice=0` 线程且每帧无节流泵入 40 张 + 主线程 `volatile uint8_t` 逐字节清零** `[X]`：虽然赛道降至 `9ms`，但 6 核抢大核 + `aliv_secure_zero` 25ms/张 + 连续 40 帧塞爆 `GfxDevice` 命令环引发主线程同步 Flush，导致一进主界面极度卡顿（用户明确否决「不能以主界面卡顿为代价」）。不要再试。
- **v3.1 的 `GPU_POOL_SLOTS=64` + 仅按 `gpu_pool_contains` 拦截 `Texture2D.Apply` + 切年代无条件驱逐另一年代** `[X]`：双年代 84 槽在 Grand Festival 重开时溢出未入池导致不可读纹理放行进 `Texture2D.Apply(true, true)` 抛 `UnityException` 炸穿 `AssignCorrectMaterials`（全队颜色与大片车贴变白），且 Grand Festival 首次进场多耗 ~4.8s 主线程同步解码。不要再试。
- **配置更新/广播时先全池 `Object.Destroy` 再刷新场景 + 以空命名空间 `""` 查找 `sharedMaterialsManager`** `[X]`：8.1.0 中 `sharedMaterialsManager` 在 `IRDS.UI` 命名空间，查空命名空间恒得 `NULL`（`smm=0`）；配合先全池 `Object.Destroy` 会直接销毁赛道在用 `Texture2D`，令车体在赛道切出或广播瞬间变纯黑。必须按需安全 `detach` + 查 `IRDS.UI` 命名空间。不要再试。
- **在 `find_slot_state()` / `slot_blob_is_readable()` 等热路径无条件 `stat()`/`open()`，或将可读性缓存字段塞进参与 `memcmp` 的 `livery_slot_t`** `[X]`：第 2 圈起 `UpdateMicrosectors` / `UpdatePlayerPositionInQuali` / `populateLiveTimingInfo` 在单帧高频调用 `GetResolvedTeam()` 20–30 次，热路径同步 FUSE 访问会在中端机把 `UnityMain` 卡死 160–344ms；而将动态缓存位放进 `livery_slot_t` 会让 `sync_configs_locked()` 的 `memcmp(&prev, &cur)` 永远误判配置变化并触发全场景刷新。必须保持热路径纯内存查表 + 独立可读性缓存数组 + 代次校验。不要再试。

---

## 5. 待验证

- `[?]` 远端 `vivo V2312A`（iQOO Z8x 5G / SD6 Gen 1 / 44 槽自定义涂装）用户复测 v3.4 构建，确认第 2 圈过弯与实时排名刷新顿挫彻底消失（依赖反馈用户实测日志）。
- `[?]` 低内存（6–8 GB RAM）或老芯片设备在双年代切换与连续多场赛道下的显存/内存峰值稳定性（依赖跨机型内测日志）。
- `[?]` Android 10 及以下无 `AImageDecoder` 设备的 `ImageConversion.LoadImage` 回落路径回归（依赖老系统实机）。
- `[?]` 游戏内自带导入的 `.tga`（含非标准 RLE TGA）与实时换装同时使用时的路径覆盖（依赖导入 `.tga` 实测）。

## 6. 升级检查清单

游戏引擎升版时除核对上述 8 个新 RVA 外，必须确认：
1. `Texture2D.Compress(bool)` 调用点是否仍仅限 `sharedMaterialsManager.AssignCorrectMaterials`。
2. `customLiverySetter.CheckCustomTeamColors` 与 `AssignCustomTeamColor` 是否仍仅读取 `pixels[0..3]`。
3. 赛车服目标缩放分辨率是否仍为 `1024×1024`。
4. `sharedMaterialsManager` 所属命名空间是否仍为 `IRDS.UI`（`scene API resolved` 日志须确认 `smm=1`）。
