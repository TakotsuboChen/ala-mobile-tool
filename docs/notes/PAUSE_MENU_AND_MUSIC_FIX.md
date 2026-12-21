# PAUSE_MENU_AND_MUSIC_FIX — 赛道内全模式暂停返回主菜单与主菜单音乐静音类型混淆修复

> 状态：**活跃**（已实机验证：`Ala Mobile Pro 8.1.0 Fix 5` + `Ala Mobile Tool 1.0.6 Beta 5`） · 最后编纂：2026-12-21
> 一句话结论：游戏单人赛道内暂停菜单共用 `UI/PauseCanvas`（`IRDS.UI.pauseHandler`），唯独计时赛（`raceMode == 3`）被 `pauseHandler.Start` 隐藏 `toMainMenuButton` 且 `odometerHandler.toMainMenu` 被特判跳转 `GoToResults()`；通过三钩协同恢复按钮并在保存已跑圈速后直返 `Garage_Baked`，同时根治了返回主菜单首帧暴露的历史 `music_hook.c` 将 `AudioSource*` 误传给 `TweenVolume.set_volume` 的堆越界 `SIGSEGV`。

---

## 1. 结论（发现）

1. **赛道内全部暂停菜单形态实证（8.1.0 正式版 `200155` `datapack.unity3d` + `libil2cpp.so`）** `[V]`：
   - **所有单人模式**（`Championship=0` / `RaceWeekend=1` / `QuickRace=2` / `TimeAttack=3`）共用唯一暂停 prefab `UI/PauseCanvas`（挂 `IRDS.UI.pauseHandler`），`optionsPanel`（`VerticalLayoutGroup`）下 5 个按钮默认全 `active=true`：`ButtonResume`、`ButtonRestart`、`Options`、`GiveUp`（`ShowRetirementWindow`）、`ToMainMenu`（`pauseHandler+0x38`，`onClick=MainMenu`）。
   - **本地分屏多人**使用 `UI/PauseLocalMultiplayer`（`PauseLocalMultiplayerManager`），含 `ButtonResume`、`ButtonRestart`、`ToMainMenu`，无任何隐藏逻辑。
   - **在线多人（`raceMode == 4`）**走 `odometerHandler.onPauseMulti()`，直接弹退出确认框 `openAlertCanvas`（确认→`dropMultiRace()`），不暂停时间。
2. **官版「有的有、有的没有」的唯一根因与二次特判** `[V]`：
   - `pauseHandler.Start()`（`0x1A9EB6C`）唯独在 `GlobalVariables.raceMode == 3`（计时赛 Time Attack）时执行 `this.toMainMenuButton.gameObject.SetActive(false)`；全二进制无其他隐藏 `PauseCanvas` 按钮处。
   - `odometerHandler.toMainMenu()`（`0x1A823F4`）同样对 `raceMode == 3` 做了特判：不走 `Garage_Baked` + `Destroy("3DTRACK")` + `LoadScene("loadingScene")`，而是改调 `this.GoToResults()` 跳进 `TimeAttackResults` 结算页。
   - `odometerHandler.CheckAndSaveTimeAttackTime()`（`0x1A785B8`）在 0 圈 / `GetFastestLapTime() <= 0` 时安全早退，有有效圈速时幂等提交至 `TimeAttackRecords.TrySubmitLap`。
3. **返回主菜单瞬间暴露的历史 `music_hook.c` 类型混淆 `SIGSEGV`（`MEIZU_20` 实机崩溃实证）** `[V]`：
   - `OffsetTable.AUDIO_SOURCE_SET_VOLUME` 历史误填为 `0x188AC9C`（`TweenVolume.set_volume(float)`），而 `handleMusicVolume.asc`（`+0x20`）实际是 `UnityEngine.AudioSource`（`handleMusicVolume.Update` 尾部直接 `b 0x3313DB4` 调 `UnityEngine.AudioSource$$set_volume`）。
   - `music_hook.c` 把 `AudioSource*` 传给 `TweenVolume.set_volume` → `TweenVolume.set_value` → `TweenVolume.get_audioSource`，越界读取 `this + 0x80`（`TweenVolume.mSource`）；冷启主菜单因堆干净碰巧幸免，从赛道切回主菜单时堆复用读到相邻 UTF-16LE 字符串 `"ht=6"`（`0x0036003d00740068`），解引用即当场 `SIGSEGV`。

---

## 2. 依据（研究）

### 2.1 `GlobalVariables.raceMode`（`+0xE0`）完整取值表（`MenuUIAnimator` / `odometerHandler` 反汇编）`[V]`

| 值 | 模式 | 来源反汇编 | 官版暂停菜单 `ToMainMenu` |
|---:|---|---|---|
| `0` | Championship（锦标赛） | `CloseChampionshipSelectionWindow(0)` / `GoToResults` 调 `CollectAndUpdateChampionshipWears` | 显示，直返 `Garage_Baked` |
| `1` | Race Weekend（比赛周） | `AndroidProceedToWeekend` 写 `#1` | 显示，直返 `Garage_Baked` |
| `2` | Quick Race / Grand Festival | `ProceedToQuickRaceOptions` 写 `#2`（`GrandFestival` 尾跳此函数） | 显示，直返 `Garage_Baked` |
| `3` | Time Attack（计时赛） | `ProceedToTimeAttack` 写 `#3` / `GoToResults` 调 `CheckAndSaveTimeAttackTime` | **隐藏**；且 `toMainMenu()` 跳 `GoToResults()` |
| `4` | Online Multiplayer | `odometerHandler.Update` 判 `cmp w8, #4` → `onPauseMulti()` | 弹退出确认框 |

### 2.2 `MEIZU_20` 实机崩溃栈与 `music_hook.c` 根因证据 `[V]`

```
[2026-12-21T14:17:11.674] pause_menu: restored toMainMenuButton active=true (raceMode=3, btn=0x75ce7ab2a0)
[2026-12-21T14:17:12.501] pause_menu: TimeAttack ToMainMenu -> saved TA lap & returned directly to main menu (swapped=1)
[2026-12-21T14:17:13.860] livery: fast-uploaded 2048x2048 id=0 in 228ms (dec_hit=0 race=0 pool=41)
signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0036003d00740078
#00 pc 0336a8e4 libil2cpp.so (UnityEngine.Object$$IsNativeObjectAlive+0x8)
#01 pc 0336a860 libil2cpp.so (UnityEngine.Object$$CompareBaseObjects+0x90)
#02 pc 0188ab18 libil2cpp.so (TweenVolume$$get_audioSource+0x80)
#03 pc 0188ace0 libil2cpp.so (TweenVolume$$set_value+0x40)
#04 pc 00016158 libala-core.so (music_hook.c:91 hook_start)
```

反汇编 `handleMusicVolume.Update`（`0x1AE1ED4`）确认游戏自身调用 `0x3313DB4`（`UnityEngine.AudioSource$$set_volume`，AArch64 ABI `x0=AudioSource*, s0=float, x1=MethodInfo*(NULL)`）。

---

## 3. 实现（固化）

- **偏移表**（`app/src/main/kotlin/tools/alamobile/mod/offsets/OffsetTable.kt`）：
  - 新增 `PAUSE_HANDLER_START = 0x1A9EB6CL`、`PAUSE_HANDLER_MAIN_MENU = 0x1A9EEC4L`、`PAUSE_HANDLER_TO_MAIN_MENU_BUTTON_FIELD = 0x38L`、`ODOMETER_HANDLER_TO_MAIN_MENU = 0x1A823F4L`、`ODOMETER_HANDLER_CHECK_AND_SAVE_TA = 0x1A785B8L`、`UNITY_AUDIO_LISTENER_SET_VOLUME = 0x33137A4L`。
  - 修正 `AUDIO_SOURCE_SET_VOLUME = 0x3313DB4L`（与 `AUDIO_SOURCE_SET_VOLUME_REAL` 一致，废弃错绑的 `0x188AC9C`）。
- **暂停菜单三钩**（`native/src/pause_menu_hook.h` / `native/src/pause_menu_hook.c`）：
  - `pauseHandler.Start`：orig 后检查 `toMainMenuButton`（`+0x38`），若非活跃则 `GameObject.SetActive(btn, true)`。
  - `pauseHandler.MainMenu`：维护 `_Thread_local g_in_pause_main_menu` 精准标识来自暂停菜单的点击，不影响车房 `InSessionBoxManager.BackToMainMenu` 等调用方。
  - `odometerHandler.toMainMenu`：仅在 `g_in_pause_main_menu > 0 && raceMode == 3` 时先调 `CheckAndSaveTimeAttackTime(self)`，再通过 ELF dynsym 解析的 `il2cpp_field_static_get_value` / `il2cpp_field_static_set_value` 在 orig 同步调用窗口内临时将 `GlobalVariables.raceMode` 置为 `2` 以直返 `Garage_Baked`、返回即恢复 `3`，并调用 `AudioListener.set_volume(1.0f)` 恢复音量。
  - 运行时开关单一事实源 `g_pause_menu_active`，接入 `AlaMobileModule.runDelayedMainInit` 安装与 `ForceUpdateGate.revokeActiveFeatures` 即时撤权。
- **音乐静音修复**（`native/src/music_hook.c`）：`set_volume_func_t` 修正为 3 参 `(void*, float, void*)` 并在 `hook_start`/`hook_update` 传 `NULL`。
- **特征日志串**：`pause_menu: installed hooks`、`pause_menu: restored toMainMenuButton active=true`、`pause_menu: TimeAttack ToMainMenu -> saved TA lap & returned directly to main menu`。

---

## 4. 已否决的方案（永不删除）

- **`[X]` 只在 `pauseHandler.Start` 恢复 `toMainMenuButton` 而不接管 `odometerHandler.toMainMenu`**：在计时赛（`raceMode == 3`）点击「返回主菜单」仍会落入 `odometerHandler.toMainMenu` 的 `if (raceMode == 3) GoToResults()` 分支，强行跳进 `TimeAttackResults` 结算画面，无法像其他模式一样直接返回主菜单。不要再试。
- **`[X]` 在 `pauseHandler.MainMenu` 入口直接改 `GlobalVariables.raceMode`（而非在 `odometerHandler.toMainMenu` 窄窗口内切换）**：`pauseHandler.MainMenu` 先遍历 `raceUIActives` 执行 `SetActive(true)` 触发 HUD 组件 `OnEnable()`，提前改 `raceMode` 可能干扰 HUD 重启逻辑；窄窗口包住 `orig_to_main_menu` 最安全。不要再试。
- **`[X]` 在 `OffsetTable.AUDIO_SOURCE_SET_VOLUME` 继续使用 `TweenVolume.set_volume`（`0x188AC9C`）静音 `handleMusicVolume.asc`**：`asc` 是 `AudioSource` 而非 `TweenVolume`，越界读 `+0x80` 在返回主菜单切场景时必触发堆越界 `SIGSEGV`（`MEIZU_20` 实证）。不要再试。

---

## 5. 待验证

- `[?]` 计时赛跑出新最佳圈速后直接点暂停菜单「返回主菜单」，核对游戏本地 `TimeAttackRecords` 已正常写入（静态反汇编已证实调用同一 `CheckAndSaveTimeAttackTime`，待实机顺手核对）。

## 6. 升级检查清单（游戏升版时必核）

1. 核对 `OffsetTable.kt` 新增 6 项偏移与 `AUDIO_SOURCE_SET_VOLUME`（必须确认为 `UnityEngine.AudioSource$$set_volume`，绝不可选成 `TweenVolume$$set_volume`）。
2. 核对 `pauseHandler.Start`、`odometerHandler.toMainMenu` 与 `CheckAndSaveTimeAttackTime` 的反汇编，确认 `GlobalVariables.raceMode == 3` 语义及 `toMainMenuButton` 偏移（`+0x38`）未变。
