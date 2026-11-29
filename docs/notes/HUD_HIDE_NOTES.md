# 快速三击隐藏游戏内 UI 与 HUD 工程笔记

> **对应实现**：`native/src/hud_hide_hook.h`、`native/src/hud_hide_hook.c`、`app/src/main/kotlin/tools/alamobile/mod/overlay/ToolButtonView.kt`、`OverlayManager.kt`、`NativeBridge.kt`、`AlaMobileModule.kt`、`offsets/OffsetTable.kt`
> **适用游戏版本**：Ala Mobile `8.1.0`（`versionCode = 200151`）
> **状态图例**：`[V]` 已通过 dump / 场景反解 / 编译 / 真机验证 · `[?]` 待扩展覆盖 · `[X]` 已证伪 / 已否决方案

---

## 1. 结论

1. **显隐原语采用 `UnityEngine.CanvasGroup`（`alpha = 0, interactable = false, blocksRaycasts = false`），不改 `GameObject.activeSelf` `[V]`**。游戏赛中脚本当帧会按流程切换 `PauseButton`、`clutchReplaceable`、`SafePanel` 的激活态；使用 `CanvasGroup` 既能跨游戏 `SetActive` 变化保持隐藏、彻底拦截射线与点击、保持仪表/小地图脚本持续更新（恢复即见实时数据），又与管理原生油门/刹车的 `hide_pedals_hook.c` 完全正交。
2. **8.1.0 全部 20 条官方赛道共享单一 HUD 画布结构 `MobileControlManager` `[V]`**。左/上/右/车损/消息 HUD 位于 `SafePanel`（即 `odometerHandler.safePanelRace`，`+0x168`）下；DRS/OTK/模式切换按键位于 `Panel/New Layout1..3` 下且**布局 1 与布局 2/3 命名不同**；小地图可见外框与遮罩位于父节点 `SafePanel/Image` 而非 `TrackMap`（`IRDSUIMinimap`）自身。
3. **手势与生命周期为「单局赛道内三击即时切换 + 退出/重开自动恢复」 `[V]`**。`ToolButtonView` 维持 `0ms` 单击响应（前两击仍透传单击、第 3 击在 `<= 400ms` 连击窗口内跳过 `performClick()` 触发 `onTripleClick`）；仅当 `odometerHandler` 活跃时切换并在下一帧 Unity 主线程应用，不在赛道中返回 `-1` 静默忽略。
4. **`GameObject.GetComponent` 存在双单参重载陷阱 `[V]`**。`GetComponent(System.Type)`（`0x332DFFC`）与 `GetComponent(System.String)`（`0x3330874`）同为 1 参函数，禁用 `il2cpp_class_get_method_from_name(..., "GetComponent", 1)`；必须直 bind 精确 RVA，并用 `m_CachedPtr != 0 && il2cpp_object_get_class(cg) == cg_klass` 二次验明返回值类型。

---

## 2. 依据

### 2.1 8.1.0 全赛道场景树核验 `[V]`

经 UnityPy 遍历 **全部 16 个内置赛道场景**（`build/v8.1.0-official/v8.1.0-coex-dec/assets/bin/Data/datapack.unity3d` 内 `level2`–`level17`）及 **DLC 赛道包**（`build/v8.1.0-official/dlc/tracksdlc0_scenes_all.bundle` 内 `CAB-e4cfaa6e515a7eaa74858d200027e7f0`），确认所有 20 条官方赛道挂载同一 `MobileControlManager` Canvas，原场景中 `CanvasGroup` 组件数量为 `0`。

#### `SafePanel`（`odometerHandler + 0x168`）一级目标映射

| 分组 | GameObject 名称 / 结构 | 说明与关联组件 |
|---|---|---|
| 左上方按钮 | `PauseButton`、`Rearview`、`CamButton` | 倒计时结束时游戏会主动 `SetActive(true)` `PauseButton` |
| 顶部实时状态/排行 | `PlayerName`、`DriverAhead`、`DriverBehind`、`RaceStandings`、`RadioComm` | 正赛左侧排位、前后车与车队无线电 |
| 上方长条 HUD | `OdometerCluster`、`OdometerClusterActiveAero` | 分别对应 `odometerHandler +0x20` (`GroundEraHUDCluster`) 与 `+0x28` (`ActiveAeroEraHUDCluster`) |
| 右上方核心信息 | `CentralPanel`（含 `LapContainer`、`Sectors`、`MyBest`、`FastestLap`） | 比赛阶段、分段成绩、个人最快与全场最快 |
| 顶部/右侧辅助指示 | `CarStatus`、`Autobrake`、`AlaEnabled`、`SectorGap`、`GenericMessages`、`CentralMessagesH` | 车损、自动刹车、主动空力指示、分段差与浮动消息 |
| 小地图（关键父节点） | `SafePanel/Image` → 子节点 `TrackMap`（以及顶层兜底 `TrackMap`） | `IRDSUIMinimap` 挂在 `TrackMap` 上，可见边框与 `Mask` 在父节点 `Image` 上 |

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
| `UnityEngine.GameObject.GetComponent(Type)` | `0x332DFFC` | 仅取匹配 `System.Type` 的单参重载 |
| `UnityEngine.GameObject.AddComponent(Type)` | `0x3331074` | 目标首次隐藏时动态挂载 `CanvasGroup` |
| `UnityEngine.CanvasGroup` (`TypeDefIndex: 12218`) | 运行时按类名解析 | `set_alpha` (`0x353CD08`)、`set_interactable` (`0x353CD90`)、`set_blocksRaycasts` (`0x353CE10`) |

- 同类旁证：`GameObject.GetComponent(System.String)` 位于 `0x3330874`（同样为 1 个参数），因此按名查找方法在 IL2CPP 运行时会产生重载歧义。

---

## 3. 实现

### 3.1 Java 侧三击手势与反馈

1. **三击检测（`ToolButtonView.kt`）**：记录 `<= 400ms` 连续点击时间戳序列；前 2 次点击保持 `0ms` 单击语义触发 `performClick()`（模块悬浮窗翻转一次后再翻转回原状态，零延迟、不破坏常规单击体验），第 3 次点击跳过 `performClick()` 并触发 `onTripleClick` 后清空计数，保证三击结束后模块悬浮窗状态与三击前一致。
2. **桥接与反馈（`OverlayManager.kt` / `NativeBridge.kt` / `AlaMobileModule.kt`）**：
   - `AlaMobileModule` 的 15 秒延迟初始化块无条件调用 `NativeBridge.initHudHide(...)` 安装 hook（内置固定手势，无配置开关）。
   - 触发 `onTripleClick` 调用 `NativeBridge.toggleGameHud()`：返回 `1`（已隐藏）或 `0`（已恢复）时执行 `HapticFeedbackConstants.CONTEXT_CLICK` 触感反馈，并复用单槽 `hudToast` 弹出短 Toast（`「已隐藏游戏 HUD」` / `「已恢复游戏 HUD」`）；返回 `-1`（当前不在赛道中或 hook 未就绪）时静默忽略。

### 3.2 Native 侧线程交接与 `CanvasGroup` 显隐（`hud_hide_hook.c`）

```
[Java UI 线程] 三击图标 ─→ hud_hide_toggle() ─→ 锁内检查 g_current_odo != NULL
                                                    └─ 翻转 g_hud_hidden, g_apply_pending = true, 返回 1/0
[Unity 主线程] odometerHandler.Update() ─→ 锁内读 g_apply_pending
                                              └─ apply_hud_hidden_to_odo() ─→ 挂载/复用 CanvasGroup 设 alpha/interactable/blocksRaycasts
[赛道切换/销毁] Awake / OnDestroy / (g_current_odo != this) ─→ 重置 g_hud_hidden = false, g_apply_pending = false
```

- **恢复显示的零污染路径**：若 `hidden == false` 且目标原本尚无 `CanvasGroup`，直接跳过不调用 `AddComponent`；若已挂载，则将 `alpha` 设为 `1.0f`、`interactable` 与 `blocksRaycasts` 设为 `true`。
- **小地图识别**：在遍历 `SafePanel` 一级子节点时，对名为 `"Image"` 的节点追加 `subtree_contains_name(ch_tr, "TrackMap", 2)` 检查，仅命中真正包裹小地图的容器节点，不误伤其他同名背景图。
- **崩溃定位**：在 `hud_hide_install_hooks()` 登记 `hudHide.Awake`、`hudHide.Update`、`hudHide.OnDestroy`，在拿到非空 `g_il2cpp_runtime_invoke` 后登记 `hudHide.invoke`。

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

---

## 5. 待验证

- **8.1.0 全部操控布局与 DLC 赛道实机交互复核 `[?]`**：真机已在 `1.0.5`（`105300`）释放包验收通过；`New Layout1..3` 三套布局以及 2026 主动空力车 `OdometerClusterActiveAero` 在多条赛道的逐项隐藏覆盖情况待后续反馈或按需覆盖。
- **游戏后续大版本升级 Offset 核验 `[?]`**：跨大版本升级时须核对 `OffsetTable.kt` 中的 6 个新增偏移/字段（`ODOMETER_HANDLER_AWAKE`、`ODOMETER_HANDLER_UPDATE`、`ODOMETER_HANDLER_ON_DESTROY`、`ODOMETER_HANDLER_SAFE_PANEL_RACE_FIELD`、`UNITY_GAME_OBJECT_GET_COMPONENT_TYPE`、`UNITY_GAME_OBJECT_ADD_COMPONENT_TYPE`），并复核 `SafePanel` 与 `New Layout1..3` 子节点命名是否变化。
