#ifndef ALA_MOBILE_PAUSE_MENU_HOOK_H
#define ALA_MOBILE_PAUSE_MENU_HOOK_H

#include <stdbool.h>
#include <stdint.h>

// ═══════════════════════════════════════════════════════════════════════════
// pause_menu_hook.h — 赛道内暂停菜单全模式保留「返回主菜单」选项
//
// ── 问题根因（8.1.0 Release / 200155 libil2cpp.so 反汇编实证）──
// 1. 全游戏赛道内单人模式（Championship=0 / RaceWeekend=1 / QuickRace=2 /
//    TimeAttack=3）共用唯一暂停菜单 prefab `UI/PauseCanvas`（挂 IRDS.UI.pauseHandler），
//    其中 5 个按钮（Resume / Restart / Settings / Retire / ToMainMenu）默认全 active=true。
// 2. `pauseHandler.Start()` (0x1A9EB6C) 唯独在 `GlobalVariables.raceMode == 3`（计时赛）
//    时把 `this.toMainMenuButton` (+0x38) 设为 `SetActive(false)`，导致计时赛暂停菜单
//    缺失「返回主菜单」按钮。
// 3. `odometerHandler.toMainMenu()` (0x1A823F4) 同样对 `raceMode == 3` 做了特判：
//    不直接回主菜单 `Garage_Baked`，而是改走 `this.GoToResults()` 跳进 `TimeAttackResults`
//    结算页；若只恢复按钮不接管该分支，点击「返回主菜单」仍会进结算页。
//
// ── 解决策略（三钩协同，零字节修改 .so，支持运行时开关停用）──
// 1. Hook `pauseHandler.Start`：orig 后若 `toMainMenuButton` 被隐藏，立即重新 `SetActive(true)`。
// 2. Hook `pauseHandler.MainMenu`：设置线程局部重入标志 `g_in_pause_main_menu`，
//    精准标识「来自暂停菜单的返回主菜单点击」（不影响车房/其他调用方）。
// 3. Hook `odometerHandler.toMainMenu`：当 `g_in_pause_main_menu > 0` 且 `raceMode == 3` 时：
//    ① 先调用 `CheckAndSaveTimeAttackTime(this)` 保存本局已跑出的有效最快圈速（0 圈自动早退）；
//    ② 仅在 `orig` 同步调用窗口内临时将 `GlobalVariables.raceMode` 置为 2，使游戏走标准
//       `Garage_Baked` + `Destroy("3DTRACK")` + `LoadScene("loadingScene")` 直返主菜单路径，
//       返回后立刻恢复 `raceMode = 3`；
//    ③ 调用 `AudioListener.set_volume(1.0f)` 恢复暂停前静音。
// ═══════════════════════════════════════════════════════════════════════════

typedef struct {
    bool enable_always_show_main_menu;
    uintptr_t pause_handler_start_offset;       // IRDS.UI.pauseHandler$$Start
    uintptr_t pause_handler_main_menu_offset;   // IRDS.UI.pauseHandler$$MainMenu
    uintptr_t odometer_to_main_menu_offset;     // IRDS.UI.odometerHandler$$toMainMenu
    uintptr_t odometer_check_and_save_ta_offset;// IRDS.UI.odometerHandler$$CheckAndSaveTimeAttackTime
    uintptr_t game_object_set_active_offset;    // UnityEngine.GameObject$$SetActive(bool)
    uintptr_t game_object_get_active_self_offset;// UnityEngine.GameObject$$get_activeSelf()
    uintptr_t audio_listener_set_volume_offset; // UnityEngine.AudioListener$$set_volume(float)
    int to_main_menu_button_field;              // pauseHandler.toMainMenuButton (+0x38)
} pause_menu_hook_config_t;

bool pause_menu_install_hooks(const pause_menu_hook_config_t *config);
void pause_menu_set_active(bool active);

#endif // ALA_MOBILE_PAUSE_MENU_HOOK_H
