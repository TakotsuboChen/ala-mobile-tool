# 快速三击隐藏游戏内 UI 与 HUD（含隐藏态 6 自由度相机调校）工程笔记

> 状态：**活跃** · 最后编纂：2026-11-30
> 一句话结论：采用 `CanvasGroup` 隐身并动态追补 `odometerHandler.arrowsParent` / `ArrowBackground(Clone)`，隐藏态经 `Window.Callback`（空白 3/5 击 `350ms` 消歧 + 离屏 `POINTER_UP` 护踏板）协同 Unity 主相机 Logic Scope，实现无范围上限的 6 自由度相机调校。
> **对应实现**：`native/src/hud_hide_hook.h`、`native/src/hud_hide_hook.c`、`app/src/main/kotlin/tools/alamobile/mod/overlay/ToolButtonView.kt`、`BlankTripleTapDetector.kt`、`HudHiddenTouchDispatcher.kt`、`OverlayManager.kt`、`NativeBridge.kt`、`AlaMobileModule.kt`、`offsets/OffsetTable.kt`
> **适用游戏版本**：Ala Mobile `8.1.0`（`versionCode = 200151`）
> **状态图例**：`[V]` 已通过 dump / 场景反解 / 编译 / 真机验证 · `[?]` 待扩展覆盖 · `[X]` 已证伪 / 已否决方案

---

## 1. 结论

1. **显隐原语采用 `UnityEngine.CanvasGroup`（`alpha = 0, interactable = false, blocksRaycasts = false`），不改 `GameObject.activeSelf` `[V]`**。游戏赛中脚本当帧会按流程切换 `PauseButton`、`clutchReplaceable`、`SafePanel` 的激活态；使用 `CanvasGroup` 既能跨游戏 `SetActive` 变化保持隐藏、彻底拦截射线与点击、保持仪表/小地图脚本持续更新（恢复即见实时数据），又与管理原生油门/刹车的 `hide_pedals_hook.c` 完全正交。
2. **8.1.0 全部 20 条官方赛道共享单一 HUD 画布结构 `MobileControlManager` `[V]`**。左/上/右/车损/消息 HUD 位于 `SafePanel`（即 `odometerHandler.safePanelRace`，`+0x168`）下；DRS/OTK/模式切换按键位于 `Panel/New Layout1..3` 下且**布局 1 与布局 2/3 命名不同**；小地图可见外框与遮罩位于父节点 `SafePanel/Image` 而非 `TrackMap`（`IRDSUIMinimap`）自身；靠近其他赛车的方位指示箭头在运行时由 `carModifier.InstantiateProximityArrow()` / `CarSync.InstantiateProximityArrow()` 动态实例化至 `SafePanel` 下（单人/AI 赛父容器同时保存在 `odometerHandler.arrowsParent` `+0x3C8` 即 `ArrowsParent(Clone)`；多人联网直接挂载多枚 `ArrowBackground(Clone)`）。
3. **手势与生命周期为「单局赛道内三击即时切换 + 隐藏态同步隐藏图标、空白 3 击恢复 / 5 击切 10× 移动速度 + 退出/重开自动恢复」 `[V]`**。`ToolButtonView` 维持 `0ms` 单击响应（前两击仍透传单击、第 3 击在 `<= 400ms` 连击窗口内跳过 `performClick()` 触发 `onTripleClick`）；HUD 隐藏期间工具图标同步置 `View.GONE`（模块踏板/换挡/指示灯保持原状态不变），经 `Window.Callback` 旁路全屏观测点击（不拦截游戏触控），在排除模块可触控控件（踏板/换挡）后同落点约 `48dp` 半径内：**连点 3 下且 350ms 内无第 4 下续按**恢复图标与 HUD，**快速连点 5 下**切换「相机 3 轴位移速度 ×10 / 1×」（停在 4 下不触发，仅弹 Toast，不影响旋转与缩放，且恢复 HUD 与长按 3 秒重置相机参数均保留倍速）；游戏退出赛道或重开时由 native `g_session_epoch` 与隐藏态重置同步恢复工具图标与 `1×` 速度。不在赛道中调用 `toggle` 返回 `-1` 静默忽略。
4. **`GameObject.GetComponent` 存在双单参重载陷阱 `[V]`**。`GetComponent(System.Type)`（`0x332DFFC`）与 `GetComponent(System.String)`（`0x3330874`）同为 1 参函数，禁用 `il2cpp_class_get_method_from_name(..., "GetComponent", 1)`；必须直 bind 精确 RVA，并用 `m_CachedPtr != 0 && il2cpp_object_get_class(cg) == cg_klass` 二次验明返回值类型。
5. **隐藏态 6 自由度相机调校采用 Unity 主相机 Logic Scope（FOV 变焦 + 旋转 + 位置偏移），不拉伸 Android `SurfaceView` `[V]`**。保持原生 3D 清晰度、零黑边且模块踏板与游戏按键位置不变；支持双指捏合无限制 3D 变焦（仅对最终 FOV 做透视投影非奇异保护 `[0.5°, 178°]`）、五区滑动自由调视角与机位（无角度与位移范围限制）、以及仅在隐藏态生效的长按空白 3 秒复位（弹出「已恢复默认相机」）。**三击恢复 HUD 时完整保留已调好的 FOV、视角与位置**，仅在单局结束（退赛/重开）或长按空白 3 秒时重置。通过 `localPosition`/`localRotation` 双重还原免疫挂在移动父节点上的 Physics 帧间位移，且在多指按压踏板时合成离屏 `POINTER_UP` 保护踏板不断油。

---

## 2. 依据

### 2.1 8.1.0 全赛道场景树核验 `[V]`

经 UnityPy 遍历 **全部 16 个内置赛道场景**（`build/v8.1.0-official/v8.1.0-coex-dec/assets/bin/Data/datapack.unity3d` 内 `level2`–`level17`）及 **DLC 赛道包**（`build/v8.1.0-official/dlc/tracksdlc0_scenes_all.bundle` 内 `CAB-e4cfaa6e515a7eaa74858d200027e7f0`，多 scene `.bundle` 须以 `(assets_file, path_id)` 双键查 `RectTransform`/`Transform` 防止跨场景 `path_id` 碰撞），确认所有 20 条官方赛道挂载同一 `MobileControlManager` Canvas，原场景中 `CanvasGroup` 组件数量为 `0`。另经 `libil2cpp.so` 反汇编确认单人 `carModifier.InstantiateProximityArrow` (`0x17A9308`，`Start()` 内 `0x17A877C` 调用) 与多人 `CarSync.InstantiateProximityArrow` (`0x17B4FD0`) 会在赛中向 `SafePanel` 动态实例近车箭头。

#### `SafePanel`（`odometerHandler + 0x168`）一级目标映射

| 分组 | GameObject 名称 / 结构 | 说明与关联组件 |
|---|---|---|
| 左上方按钮 | `PauseButton`、`Rearview`、`CamButton` | 倒计时结束时游戏会主动 `SetActive(true)` `PauseButton` |
| 顶部实时状态/排行 | `PlayerName`、`DriverAhead`、`DriverBehind`、`RaceStandings`、`RadioComm` | 正赛左侧排位、前后车与车队无线电 |
| 上方长条 HUD | `OdometerCluster`、`OdometerClusterActiveAero` | 分别对应 `odometerHandler +0x20` (`GroundEraHUDCluster`) 与 `+0x28` (`ActiveAeroEraHUDCluster`) |
| 右上方核心信息 | `CentralPanel`（含 `LapContainer`、`Sectors`、`MyBest`、`FastestLap`） | 比赛阶段、分段成绩、个人最快与全场最快 |
| 顶部/右侧辅助指示 | `CarStatus`、`Autobrake`、`AlaEnabled`、`SectorGap`、`GenericMessages`、`CentralMessagesH` | 车损、自动刹车、主动空力指示、分段差与浮动消息 |
| 小地图（关键父节点） | `SafePanel/Image` → 子节点 `TrackMap`（以及顶层兜底 `TrackMap`） | `IRDSUIMinimap` 挂在 `TrackMap` 上，可见边框与 `Mask` 在父节点 `Image` 上 |
| 近车方位指示箭头（动态创建） | `ArrowsParent(Clone)` / `ArrowsParent`（或直挂的 `ArrowBackground(Clone)` / `ArrowBackground`） | 运行时由 `carModifier.InstantiateProximityArrow()` 写入 `odometerHandler.arrowsParent` (`+0x3C8`) 并挂入 `SafePanel`；多人 `CarSync` 直接挂 `ArrowBackground(Clone)` 至 `SafePanel` |

- **刻意保留的界面与告警**：`TrafficLights`（发车红灯）、`WrongWay`（逆行警告）、`ClutchPanel`、`PitMenu`（进站菜单）、`LoadingSymbol`、`FinalPosition` / `NextButton` / `ReplayButton` / `RestartButton`、暂停菜单（`GlobalUIHandler$$pauseGame` `0x18F2A60` 实例化外部 prefab，仅显隐 `MobileControlManager` 一级子节点 `Panel`/`SafePanel`，不触碰子节点的 `CanvasGroup`）、`SafePanelBox` / `SafePanelReplay` / `SafePanelResults`。

#### `Panel/New Layout1..3` 三套操控布局按键命名差异

| 布局 | OTK 超车按键 | 功能选择按键 | DRS / 主动空力按键 | 功能加减按键 |
|---|---|---|---|---|
| `New Layout1` | `OvertakeButton` | `ModeButton` | `DRSButton` | `Mode+`、`Mode-` |
| `New Layout2` / `New Layout3` | `Overtake` | `SetMode` | `Ala` | `Mode+`、`Mode-` |

- 三套布局下的转向控件、`Clutch` 均保留可见与可触控；原生 `Throttle` / `Brake` 仍由 `hide_pedals_hook.c` 独立管理，不纳入本 hook。

### 2.2 关键 IL2CPP 符号与 8.1.0 RVAs `[V]`

| 符号 / 字段 | RVA / 偏移 | 作用 |
|---|---|---|
| `odometerHandler.Awake` | `0x1A5934C` | 记录当前赛道 `g_current_odo` 并复位默认显隐状态 |
| `odometerHandler.Update` | `0x1A61E8C` | 检测 `g_current_odo` 实例切换，在 Unity 主线程消费 `g_apply_pending` |
| `odometerHandler.OnDestroy` | `0x1A5FF14` | 退赛 / 销毁时清 `g_current_odo = NULL` 并复位状态 |
| `odometerHandler.safePanelRace` | `+0x168` | 直取 `SafePanel` GameObject（失败时遍历子节点按名兜底） |
| `odometerHandler.cameraMain` | `+0x280` | `Camera.main` 为空时的主相机实例回落字段 |
| `odometerHandler.arrowsParent` | `+0x3C8` | 近车位置指示父容器指针（`carModifier.Start()` 实例化后写入，与名字白名单及 `SafePanel` 子节点数增量监控共同确保动态创建即隐） |
| `IRDSCarCamera.LateUpdateCall` | `0x1A47420` | 赛中车视角主更新（涵盖 `LateUpdate` 与 `FixedUpdate` 分支），内含速度感 FOV 插值 |
| `IRDSCarCamera.SetBoxCam` / `ChangeView` | `0x1A44980` / `0x1A48D80` | 进出站与切换机位时的 `fieldOfView` 保存/重设点 |
| `IRDSCarCamera.myCamera` | `+0x1B0` | 用于比对仅处理主相机实例，跳过后视镜等副相机 |
| `iRDSReplaySystem.TvSystemHandling` | `0x19F8B4C` | 回放 TV 镜头动态变焦写入入口 |
| `CinemachineBrain.PushStateToUnityCamera` | `0x1B0BA70` | Cinemachine 虚拟相机镜头同步出口 |
| `UnityEngine.Camera` ICalls | `il2cpp_resolve_icall` 动态解析 | `get_main()`、`get_fieldOfView()`、`set_fieldOfView(System.Single)`（8.1.0 thunk 分别在 `0x32E9BDC`、`0x32E6654`、`0x32E6690`） |
| `UnityEngine.Component` / `Transform` ICalls | `il2cpp_resolve_icall` 动态解析 | `get_transform()`、`get/set_position_Injected`、`get/set_rotation_Injected`、`get/set_localPosition_Injected`、`get/set_localRotation_Injected` |
| `UnityEngine.GameObject.GetComponent(Type)` | `0x332DFFC` | 仅取匹配 `System.Type` 的单参重载 |
| `UnityEngine.GameObject.AddComponent(Type)` | `0x3331074` | 目标首次隐藏时动态挂载 `CanvasGroup` |
| `UnityEngine.CanvasGroup` (`TypeDefIndex: 12218`) | 运行时按类名解析 | `set_alpha` (`0x353CD08`)、`set_interactable` (`0x353CD90`)、`set_blocksRaycasts` (`0x353CE10`) |

- 同类旁证：`GameObject.GetComponent(System.String)` 位于 `0x3330874`（同样为 1 个参数），因此按名查找方法在 IL2CPP 运行时会产生重载歧义。

### 2.3 Unity 相机 FOV 读写图谱与渲染一致性依据 `[V]`

对 8.1.0 `libil2cpp.so` 全段扫描 `Camera.get_fieldOfView`（24 处）与 `Camera.set_fieldOfView`（33 处）调用点实证：
1. **写回插值环路**：`IRDSCarCamera.LateUpdateCall`（`0x1A47E20..0x1A47EB0`）与 `odometerHandler.Update`（`0x1A622E4..0x1A6231C`）每帧先 `get_fieldOfView()` 再向目标插值写回 `set_fieldOfView()`——若直接篡改底层 `get_fieldOfView` 或单点覆写，会导致帧间反馈自激缩死。
2. **渲染管线依赖真 FOV**：`EnviroSkyRendering.OnPreRender`、`PostProcessing`（TAA/DoF）、`CrowdIndirectRenderer.DispatchCulling` 与 `GPU_Instance_grass.Update` 均读取真实相机 FOV 做天空矩阵、运动矢量与视锥裁剪——若全局欺骗 `get_fieldOfView`，放大时远景裁剪与天空视差会错位。
3. **结论**：必须采用 **Logic Scope**——相机内平时保持物理缩放后 FOV 供渲染管线读取，仅在游戏逻辑写入函数执行期间（由 `g_scope_depth` 守卫）暂时还原 `g_logical_fov`，退出时重设精确透视公式 `2 * atan(tan(base/2) / scale)`（仅保留 `[0.5°, 178°]` 透视非奇异安全护栏）。

---

## 3. 实现

### 3.1 Java 侧三击手势、空白恢复与反馈

1. **图标三击开启隐藏（`ToolButtonView.kt`）**：记录 `<= 400ms` 连续点击时间戳序列；前 2 次点击保持 `0ms` 单击语义触发 `performClick()`（模块悬浮窗翻转一次后再翻转回原状态，零延迟、不破坏常规单击体验），第 3 次点击跳过 `performClick()` 并触发 `onTripleClick` 后清空计数，保证三击结束后模块悬浮窗状态与三击前一致。
2. **空白处三击恢复、五区滑动、双指变焦与 3 秒长按复位（`HudHiddenTouchDispatcher.kt` / `BlankTripleTapDetector.kt` / `OverlayManager.kt`）**：
   - 进入 HUD 隐藏态后，`OverlayManager.setHudHiddenState(true)` 复位手势状态并将 `toggleButton` 设为 `View.GONE`（`pedalView`、`brakeView`、`gearView`、`indicatorView`、`slipFeedbackView` 维持当前显隐状态不变），同时为当前 Activity `Window.Callback` 挂载幂等包装器 `WindowTouchObserverCallback`。若重进隐藏态时发现 `hasCustomGameHudCamera` 为假（刚经历退赛/重开），同步复位本地参数镜像；**恢复 HUD 时保留已调好的相机参数**。
   - `HudHiddenTouchDispatcher` 将触摸按起点区分为模块排除区（`getLocationOnScreen` 实测可见 `pedalView` / `brakeView` / `gearView`）与空白区（`blankIds`）：
     - **空白处多击消歧（3 击恢复 / 5 击切倍速）**：轻点（`<= 400ms`、未超 `touchSlop`、相邻间隔 `<= 400ms`、锚点半径 `48dp`）：
       - **连点 3 下**：进入 `350ms` 延迟消歧窗，若期内同半径内无第 4 下按压则调用 `NativeBridge.restoreGameHudSafe()` 恢复图标与 HUD，并完整保留已调相机 FOV、视角、机位及当前位移倍速；若在 `350ms` 内于同半径按下第 4 下则撤回 3 击恢复，**停在第 4 下不触发任何操作**；
       - **连点 5 下**：第 5 下抬手瞬间切换 3 轴位移滑动速度 `×10 / ×1`（仅影响前后/左右/上下平移，不改 Pitch/Yaw 与变焦），仅弹短 Toast（`「相机位移速度 ×10」` / `「相机位移速度已恢复」`，无震动）。
     - **长按空白处 3 秒复位**：仅限 HUD 隐藏态，单指在空白区不动（位移 `<= 3 * touchSlop`）持续 `3000ms` 触发 `NativeBridge.resetGameHudCameraSafe()` 复位 FOV/视角/位置，并改发 `ACTION_CANCEL` 防松手误点游戏按钮，震动并提示 `「已恢复默认相机」`（刻意保留 10× 位移倍速，不重置）。
     - **双指捏合 3D 变焦**：2 根空白区手指间距变化超 `2 * touchSlop` 激活（无缩放区间上限，仅做 `0.001x ~ 1000x` 防浮点极值回拉死锁及 FOV `[0.5°, 178°]` 防矩阵除零保护；近 `1.0 ± 0.03` 自动吸附归 `1.0x`）。
     - **五区单指滑动**（无角度与位移范围限制，同向跟随，以竖直屏高为尺度参考：`90° / screenH` 与 `2.5m / screenH`，即半屏高约转 `45°` / 平移 `1.25m`；开启 10× 倍速后 3 轴位移为 `25m / screenH` 即半屏高 `12.5m`；边缘宽 `48dp`，竖直中线半宽 `±40dp`，四角按主滑动轴 `|dy| >= |dx|` 自动仲裁）：
       - 左边缘上下滑 → 抬头/低头 Pitch（自由连续旋转）
       - 下边缘左右滑 → 视角左右 Yaw（自由连续旋转）
       - 右边缘上下滑 → 相机前后平移（不限距离，受 10× 位移倍速加成）
       - 上边缘左右滑 → 相机左右平移（不限距离，受 10× 位移倍速加成）
       - 屏幕竖直中线上下滑 → 相机上下高度平移（不限距离，受 10× 位移倍速加成）
     - **手势隔离**：触发捏合/滑动后若无踏板按压向 `wrapped` 派发 `ACTION_CANCEL` 截断游戏触控；若并存模块踏板按压则用离屏坐标（`-10000f`）合成 `ACTION_POINTER_UP` 撤出空白手指，持续透传踏板事件不断油。
   - **退出/重开自动同步**：隐藏期间每 `250ms` 查询 `NativeBridge.isGameHudHiddenSafe()`，并结合 native `g_session_epoch`（`Awake`/`OnDestroy`/实例切换自增）精准区分同局开关与退赛/重开；一旦检测到退赛/重开，立即同步恢复 `toggleButton` 并重置相机参数与位移倍速（回 `1×`）。
3. **桥接与反馈（`OverlayManager.kt` / `NativeBridge.kt` / `AlaMobileModule.kt`）**：
   - `AlaMobileModule` 的 15 秒延迟初始化块无条件调用 `NativeBridge.initHudHide(...)` 安装 hook（内置固定手势，无配置开关）。
   - 触发隐藏或从隐藏切回显示时执行 `HapticFeedbackConstants.CONTEXT_CLICK` 触感反馈，并复用单槽 `hudToast` 弹出短 Toast（`「已隐藏游戏 HUD」` / `「已恢复游戏 HUD」`）；不在赛道中触发 `toggleGameHud` 返回 `-1` 时静默忽略。

### 3.2 Native 侧线程交接与 `CanvasGroup` 显隐（`hud_hide_hook.c`）

```
[Java UI 线程] 三击图标 ─→ hud_hide_toggle() ─→ 锁内检查 g_current_odo != NULL
                                                    └─ 翻转 g_hud_hidden, g_apply_pending = true, 返回 1/0
[Unity 主线程] odometerHandler.Update() ─→ 锁内读 g_apply_pending
                                              └─ apply_hud_hidden_to_odo() ─→ 挂载/复用 CanvasGroup 设 alpha/interactable/blocksRaycasts
[赛道切换/销毁] Awake / OnDestroy / (g_current_odo != this) ─→ 重置 g_hud_hidden = false, g_apply_pending = false
```

- **恢复显示的零污染路径**：若 `hidden == false` 且目标原本尚无 `CanvasGroup`，直接跳过不调用 `AddComponent`；若已挂载，则将 `alpha` 设为 `1.0f`、`interactable` 与 `blocksRaycasts` 设为 `true`。
- **小地图与近车指示识别**：在遍历 `SafePanel` 一级子节点时，对名为 `"Image"` 的节点追加 `subtree_contains_name(ch_tr, "TrackMap", 2)` 检查，仅命中真正包裹小地图的容器节点；近车位置指示则由名字白名单（`ArrowsParent(Clone)` / `ArrowBackground(Clone)`）+ `odometerHandler.arrowsParent` (`+0x3C8`) 直读双重命中，并在隐藏期间的 `Update` 帧中以 `O(1)` 指针/子节点数量比对及时补隐藏赛中延后创建的新箭头（覆盖单人 `carModifier.Start()` 与多人联网 `CarSync`）。
- **崩溃定位**：在 `hud_hide_install_hooks()` 登记 `hudHide.Awake`、`hudHide.Update`、`hudHide.OnDestroy` 及 `hudZoom.carCamLate`/`setBoxCam`/`changeView`/`replayTv`/`cmPush`，在拿到非空 `g_il2cpp_runtime_invoke` 后登记 `hudHide.invoke`。

### 3.3 Unity 3D 相机 6 自由度 Logic Scope 流程（`hud_hide_hook.c`）

- 进入任一受保护相机/UI 更新方法时调用 `cam_zoom_begin_logic_scope()`：未激活自定义参数且无待还原状态直接 1ns fast-path 跳过；若已应用过覆盖且未换相机实例，通过 `localPosition`/`localRotation` 与 `g_last_applied_*` 比对（防移动父节点 Physics 帧间位移误判，四元数取 `|dot|` 防符号双覆盖），暂将 `FOV` 与 `localPosition`/`localRotation` 还原为逻辑基准值。
- 若检测到 `Camera.main` 切换为新实例，先将旧相机恢复回逻辑 FOV 与位姿再切换。
- 退出最外层 Logic Scope（`g_scope_depth == 0`）时读出游戏计算后的逻辑 `base_fov` 与世界/局部坐标、朝向存入 `g_logical_*`，随后叠加：
  1. FOV 变焦：`2 * atanf(tanf(base_fov / 2) / scale)`；
  2. 局部坐标平移：在逻辑相机朝向基向量 `(right, up, forward)` 上累加 `(offset_x, offset_y, offset_z)`；
  3. 本征欧拉旋转：`logical_rot * AngleAxis(yaw_deg, Y) * AngleAxis(-pitch_deg, X)`（先 Yaw 后 Pitch 保持水平线不倾斜），写回后记录 `g_last_applied_local_*`。
- 长按空白 3 秒（`hud_hide_reset_camera`）、`Awake`、`OnDestroy` 或 `g_current_odo` 实例切换时将 6 个相机参数全部归默认（`1.0f / 0`），并在下一帧入口将主相机平滑无损还原至逻辑基准。恢复 HUD（`hud_hide_toggle` / `hud_hide_restore`）不重置相机参数。

---

## 4. 已否决方案

1. **对目标 `GameObject` 统一调用 `SetActive(false)` `[X]`**：
   - 证伪原因：① 游戏在发车倒计时结束等阶段主动 `SetActive(true)` `PauseButton`，在维修站/回放切换时操作 `SafePanel`，会将已隐藏项重新激活；② 停用 `GameObject` 会中断 `GroundEraHUDCluster`/`ActiveAeroEraHUDCluster`/`IRDSUIMinimap` 的每帧更新，恢复时数据滞后或不同步；③ 直接开关与 `hide_pedals_hook.c` 对原生踏板的 `SetActive` 控制存在状态竞争。
2. **仅隐藏 `TrackMap` 节点本身 `[X]`**：
   - 证伪原因：8.1.0 小地图的可视背景底图与遮罩（`Image` + `Mask`）位于父节点 `SafePanel/Image`，只隐藏 `TrackMap` 会在屏幕右上角残余空框。
3. **用 `il2cpp_class_get_method_from_name(gameObjectClass, "GetComponent", 1)` 解析组件查询方法 `[X]`**：
   - 证伪原因：`UnityEngine.GameObject` 同时存在 `GetComponent(System.Type)`（`0x332DFFC`）和 `GetComponent(System.String)`（`0x3330874`）两个单参重载，按参个数解析不唯一，必须直接绑定 `Type` 版精确 RVA 并校验返回对象的 `il2cpp_object_get_class` 等于 `UnityEngine.CanvasGroup`。
4. **仅按 `New Layout1` 命名（`DRSButton`/`OvertakeButton`/`ModeButton`）匹配操作按钮 `[X]`**：
   - 证伪原因：`New Layout2` 与 `New Layout3` 中同名功能控件更名为 `Ala`、`Overtake`、`SetMode`，漏配会导致切换操控布局后按键无法隐藏。
5. **在每次单击时加 400ms 延迟以区分单击和三击 `[X]`**：
   - 证伪原因：会给平时高频使用的单击开关悬浮窗引入 400ms 体感卡顿；允许前 2 击立即执行且第 3 击跳过 `performClick()` 可实现 `0ms` 单击响应且三击后模块悬浮窗自动回到原位。
6. **对 `Android SurfaceView` 做 2D `scaleX`/`scaleY` 画面缩放 `[X]`**：
   - 证伪原因：放大后属像素拉伸易模糊、缩小露黑边、且会连带偏移底层游戏原生按钮画面，不如直接缩放 Unity 主相机 FOV 保真。
7. **全局拦截/篡改 `Camera.get_fieldOfView` ICall 返回逻辑值 `[X]`**：
   - 证伪原因：`EnviroSky`、`PostProcessing`（TAA/DoF）与剔除系统同样调用 `get_fieldOfView()` 获取真投影视锥，欺骗全局 getter 会导致天空/裁剪与真实画面错位。
8. **对相机缩放、视角旋转与位移偏移施加窄业务限幅（`0.6x~4.0x`、`±85°`、`±180°`、`±10m`） `[X]`**：
   - 证伪原因：用户实机测试后明确否决范围限制（F1 赛道宽度常超 10m、自由旋转需求高），且四元数旋转与线性平移不存在万向节锁或奇点；仅对输出 `FOV` 保留接近 Unity 透视矩阵开区间 `(0°, 180°)` 的防除零保护 `[0.5°, 178°]` 与 Kotlin 侧防浮点下溢 `0.001x ~ 1000x` 安全底线。
9. **仅依赖静态场景树 `SafePanel` 名称匹配近车指示或在有踏板并存时直接向 `wrapped` 派发整帧 `ACTION_CANCEL` `[X]`**：
   - 证伪原因：① `ArrowsParent(Clone)`/`ArrowBackground(Clone)` 属赛时动态实例化的节点，静态包内不存在，必须补充 `odometerHandler.arrowsParent`（`+0x3C8`）直读与隐藏期 `Update` 子节点数变化追踪；② 整帧 `ACTION_CANCEL` 会中断并行按压模块踏板的手指导致断油，须改用离屏 `(-10000f, -10000f)` 合成 `ACTION_POINTER_UP`。

---

## 5. 待验证

- **全操控布局与特定车型/模式扩展覆盖 `[?]`**：隐藏 HUD、近车指示箭头动态隐藏、空白 3/5 击消歧（3 击恢复保留相机/倍速、5 击仅位移 10× 仅 Toast、4 击不触发）、双指无上限变焦、五区边缘/中线调校及长按 3 秒/退赛重开同步已在 `MEIZU_20` 真机验收 `[V]`；`New Layout2..3` 操控布局、2026 空力车 `OdometerClusterActiveAero` 及多人联机 `CarSync` 动态直挂箭头待后续复核 `[?]`。
- **游戏后续大版本升级 Offset 核验 `[?]`**：跨大版本升级时须核对 `OffsetTable.kt` 中的 `hud_hide_hook` 相关偏移/字段（`odometerHandler` 生命周期、`SafePanel`/`cameraMain`/`arrowsParent` 字段、`GetComponent(Type)`/`AddComponent(Type)`、`IRDSCarCamera` 三函数与 `myCamera`、`iRDSReplaySystem.TvSystemHandling`、`CinemachineBrain.PushStateToUnityCamera`），并复核 `SafePanel` 与 `New Layout1..3` 子节点命名是否变化。
