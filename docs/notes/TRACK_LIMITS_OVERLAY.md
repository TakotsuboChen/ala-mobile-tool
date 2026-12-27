# 显示实际赛道边界（`track_limits_hook`）

> 状态：**活跃** · 最后编纂：2026-12-28
> 一句话结论：游戏判定出界/删成绩的唯一碰撞源是 `multithreadWheelManager.trackColliderIds`（全部 `PhysicMaterial == TrackMaterial` 的 `MeshCollider`）；模块经 PhysX 4.1 C++ `Gu::TriangleMesh` 直读 CPU 网格、按主赛道连通分量过滤孤立块、剔除内部接缝与原版路肩漏面毛刺并桥接小断口，生成单张贴地 3D 电光蓝带 Mesh（单 DrawCall，支持赛道内热开关）。

## 1. 结论（发现）

1. **全游戏唯一删成绩/罚时碰撞链路（8.1.0 正式版 `libil2cpp.so` 全 60MB 实证）** `[V]`：
   - 全二进制只有**唯一 1 处**写 `carModifier.observesTrackLimit`（`+0x538`）、**唯一 1 处**调 `CheckTrackLimitRespected`（`0x17C4934`）、**唯一 1 处**调 `OdometerHandler.InvalidateLap`（`0x1A84BEC`）与 `PlayerGotOutOfTrack`（`0x17C4A88`）。
   - `ComputeAveragedHitsJob.Execute`（`0x179AC04`）+ `multithreadWheelManager.FixedUpdate`（`0x179A534`）严格执行 **4 轮 OR 合并**：只要 4 轮中任意 1 轮的任意 1 条射线命中 `trackColliderIds`（或该轮腾空 0 命中），`carInsideTrackLimits` 即为 `true`；仅当 4 轮全部接地且 0 命中 `TrackMaterial` 时才判出界。
2. **绕过 `m_IsReadable = False` 直读赛道网格（Unity 2022.3.62f3 / PhysX 4.1）** `[V]`：
   - 全游戏 20 条赛道的 `Mesh` 均设 `m_IsReadable = False`，C# `Mesh.get_vertices()` 必然失败；但 PhysX 物理引擎在 CPU 侧常驻完整碰撞三角网格，可直接从 `MeshCollider` 托管对象解引用读取（无任何 GPU 回读开销，实机单赛道提取 + 构网仅耗时 **`~8ms`**）。
3. **原版地图建模异常（20 条赛道全量扫描实证）** `[V]`：
   - **伊莫拉（`level5`）三重原版坑**：① 全图 13 处 `Kerbs_Legal` 错留 `kerbMaterial`（全游戏 4 条含 `*_Legal` 路肩的赛道里唯独伊莫拉漏改 `TrackMaterial`）；② `Asphalt` 碰撞体提前在视觉白线内侧 `30~50cm` 结束，导致白线及白线前深黑过渡带全部在 `TrackMaterial` 外面（直接印证社区反馈 *"even when the tyre goes into the black part before the white line / 绝对压着白线都判出赛道"*）；③ 285 个 `Moquette`（`coloredMoquette`）三角形浮在 `Asphalt` 上方 `+1.0~1.8cm` 并向内侵入最多 `22cm`（134 条边在 `-10cm` 处被盖顶）。
   - **红牛环（`level9`）**：北环捷径/逃生道两块独立沥青（`Asphalt` 17t + 17t）被留在 `TrackMaterial` 中；`CordoliLegal` 在 1 号弯出弯 `(136.5, 343.5)` / `(143.8, 333.9)` 与 3 号弯出弯 `(549.7, -398.0)` 等 5 处存在原版缺失单个三角形造成的 `~30cm` V 形缺口。
   - **全图通用孤立块**：17 条非摩纳哥赛道均含与主赛道完全隔离的维修区车库地板（`object_1_object_1*` / `boxPav_boxPav` / `Default_Default`，`9~111t`），`level11`/`level16` 另含独立逃生道块。

## 2. 依据（研究）

- **IL2CPP 反汇编链（8.1.0 正式版 `200155`）** `[V]`：
  - `multithreadWheelManager.Start`（`0x1799698`）：扫描场景 `Collider`，收集 `sharedMaterial == trackMaterial (+0x180)` 至 `trackColliderIds (NativeArray<int> @ +0x188)`，缓存于 `colliderCache (+0x178)`，可经 `FindColliderByInstanceID`（`0x179A7D0`）取回托管 `Collider`。
  - `ComputeAveragedHitsJob.Execute`（`0x179AC04`）：遍历每轮 `raysPerWheel` 条射线，任一射线 `colliderInstanceID` 命中 `trackColliderIds` 置 `w23=1`；尾部 `0x179AFA4..0x179AFC4` 执行 `w9 = w23 | (hitCount == 0)` 写入 `advancedWheelHasTrackHit (+0x198)`。
  - `multithreadWheelManager.FixedUpdate`（`0x179A158`）：`0x179A4EC..0x179A570` 先清零 `carInsideTrackLimits (+0x38)`，再按 `advancedWheelCarSlot (+0x40)` 对 4 轮做 OR 置 1；`0x179A698` 调 `IRDSWheel.ComputeWheelPhysics`（`0x1796720`），于 `0x1796734` 执行 `strb w10, [x9, #0x538]` 写入 `carModifier.observesTrackLimit`。
  - `carModifier` 调用方 `0x17C47FC` 调 `CheckTrackLimitRespected`（`0x17C4934`，直读 `[x19, #0x538]`），返回 `false` 后仅于 `0x17C48DC` 调 `OdometerHandler.InvalidateLap`（`0x1A84BEC`）与 `0x17C48E4` 调 `PlayerGotOutOfTrack`（`0x17C4A88`）。全 `.so` 扫描确认无任何第二写入点或调用点。
- **PhysX 4.1 内存布局（`libunity.so` 实证）** `[V]`：
  - 托管 `MeshCollider + 0x10` → `Object.m_CachedPtr`（C++ `MeshCollider*`）
  - C++ `Collider + 0x48` → `physx::PxShape*`（`NpShape*`）
  - `NpShape` `vtable[+0x80]` → `PxShape::getTriangleMeshGeometry(PxTriangleMeshGeometry&)`，成功时 `geom + 0x28` = `Gu::TriangleMesh*`
  - `Gu::TriangleMesh` `vtable`：`+0x30` `getNbVertices()`、`+0x38` `getVertices()`、`+0x50` `getNbTriangles()`、`+0x58` `getTriangles()`；`mesh + 0x5C` bit 1 (`0x02`) = `e16_BIT_INDICES`。

## 3. 实现（固化）

- **原生模块**：`native/src/track_limits_hook.h` / `native/src/track_limits_hook.c`（由 `native/src/ala_core.c` 注册、`native/CMakeLists.txt` 编译）。
- **Kotlin / UI 接线**：
  - `OffsetTable.kt` 新增 4 个 `multithreadWheelManager` RVA（`START=0x1799698`、`FIXED_UPDATE=0x179A158`、`ON_DESTROY=0x179A9B0`、`FIND_COLLIDER=0x179A7D0`）；
  - 配置项 `ModConfig.Settings.enableShowTrackLimits`（默认 `false`），位于「配置 → 常规 → 辅助」（标题「显示赛道边界」，摘要「用蓝色线条描绘实际赛道边界」，图标 `Icons.Rounded.Route`），经 `NativeBridge.setShowTrackLimits` / `ConfigReceiver` / `ForceUpdateGate` 支持赛道内热切换与撤权停用；
  - 运行时开关单一事实源：`g_active`（`atomic_int`），不写 `|| g_config`。
- **几何外轮廓与渲染管线**：
  1. 经 `Transform.localToWorldMatrix` 变换全部 `TrackMaterial` `MeshCollider` 至世界坐标；
  2. `split_mesh_into_components`：2cm 量化焊接 + 并查集拆连通分量，取 XZ 面积最大分量为主赛道，过滤 `<10` 三角形 / `<5m²` 碎片及 `grid_point_near_main` 零接触的孤立逃生道与车库地板；
  3. 仅由保留分量建 4m 2D 空间网格，对 `count == 1` 开放边做：
     - `skip_tri_idx` 排除源三角形 + 严紧重心容差 `1e-4f`（防伊莫拉 15m 宽大三角形自杀）；
     - 短边（`<0.75m`）近两端（`t=0.18/0.82`）外探剔除原版路肩缺面 V 形竖杠；
     - 长边按 `1.0m` 细分，外探 `+0.18m / +0.40m`（`|Δy|<1.5m`）并辅以切向 `±0.35m` 双侧桥接探测剔除跨缺口横杠；
  4. `bridge_small_open_gaps`：对 `8cm` 内未闭合的开放端点按最近距离贪心桥接（`<=0.65m` 允许 90° 路肩端头拐角 `dot>=-0.35`，`0.65~1.60m` 仅桥接共线缺口 `dot>=0.20`），无缝闭合路肩漏面断口与端头接缝；
  5. 生成单张静态 3D 蓝带 Mesh（宽 `0.22m` 向赛道内侧铺开、沿源三角形平面计算 `in_dy` 贴合弯道横坡、离地 `1.0cm` 消除悬空透视错位、高亮电光天蓝 `#29E3FF`、`Sprites/Default` + `renderQueue=3100` 高于 `Racing Groove 2990`、统一朝上绕序与 `+Y` 法线）。
- **日志指纹**：`track_limits: built blue boundary mesh in %ldms (colliders=%d/%d comps=%d/%u drop=%d ... xbars=%u stems=%u bridges=%u ...)`。

## 4. 已否决的方案

1. **使用 `IRDSWPManager.waypointsLeft/Right`（AI `trackLimitLeft/Right`）绘制边界** → 实测与真实 `TrackMaterial` 碰撞体偏差高达 `1.82m` 且完全忽略合法路肩 `Cordoli_Legal` `[X]`。不要再试。
2. **用大重心容差（`0.02`）且不跳过源三角形做外法向探测** → 伊莫拉 15.2m 宽三角形上 `15.2m × 0.02 = 30.4cm > 20cm` 探针，直接把 `4.3km` 正常外边界自杀成虚线与大段空白 `[X]`——必须传 `skip_tri_idx` 并将容差收紧至 `1e-4f`。不要再试。
3. **抬高 `3.5cm` 悬浮蓝带 + `#0088FF` + `14cm` 宽度** → 实机侧视因底面悬空产生明显透视错位（显得更靠外），颜色偏暗偏细 `[X]`——已改为 `1.0cm` 贴地 + 三角形平面 `in_dy` 随坡 + `22cm` 宽 + `#29E3FF`。不要再试。
4. **复用游戏内 `Skidmarks` Shader** → 该 Shader 走老固定管线光照（`_Emission`/`_SpecColor`），在隧道/阴影下亮度不稳定 `[X]`——改用纯 Unlit 双面 `Sprites/Default` + `renderQueue=3100`。不要再试。
5. **用全局 `3cm` 量化焊接后按 `<1.5m` 链长删除孤立短段** → 合法路肩相邻 0.5m 块间存在 `2~4cm` 建模微缝，会误删红牛环 611 段、银石 317 段有效路肩外沿 `[X]`——改为针对性短边两端探针 + 切向双侧桥接探测 + 开放端点 `8cm` 邻域桥接。不要再试。

## 5. 待验证

- `[?]` 其余 18 条赛道（含 4 条 DLC 赛道与摩纳哥隧道 `StradaGalleria`）实机目视复核蓝带闭合度与贴地效果（20 条赛道离线仿真已全绿，实机当前已验证红牛环与伊莫拉）。
- `[?]` 伊莫拉等赛道局部 `+5cm` 抬高的 `Decal AtlasStreetLines` 地面白线贴花是否对 `1.0cm` 蓝带造成可见遮挡（当前用户实机反馈满意，若后续其他赛道出现明显遮挡再按需评估）。
- `[?]` 后续若玩家强诉求“还原伊莫拉 `Moquette` 浮高 `+1.6cm` 盖顶区内收 `22cm`”，可作为独立增强项评估，当前保持忠实反映 `TrackMaterial` 轮廓。
