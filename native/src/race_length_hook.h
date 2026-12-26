#ifndef RACE_LENGTH_HOOK_H
#define RACE_LENGTH_HOOK_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * 游戏内「设置 → 玩法 → 比赛长度」新增「1 laps」选项（默认开启，无模块 UI 开关）。
 *
 * 编码与安全投影：
 * - 游戏原版 8 项（3 laps .. Full length）存档值维持 0..7，完全兼容原有存档；
 * - 新增的「1 laps」显示在下拉列表首位（UI index 0），存档值编码为 8；
 * - GlobalVariables.GetRaceLengthSetting 对 8 默认安全投影为 0（复用 3 laps 油量/胎耗/无安全车/
 *   无强制换胎/短程天气等参数，防止 31 处调用点越界），仅在 StandingsLogic.Awake 中将
 *   lapsCount[0] 改为 1 圈，并在 prerunHandler 中同步显示 "1 laps" 与感知切换。
 */
typedef struct {
    uintptr_t settings_handler_awake_offset;
    uintptr_t settings_handler_load_menu_offset;
    uintptr_t settings_handler_accept_values_offset;
    uintptr_t global_vars_get_race_length_offset;
    uintptr_t standings_logic_awake_offset;
    uintptr_t prerun_set_correct_label_offset;
    uintptr_t prerun_check_changed_laps_offset;
    uintptr_t tmp_dropdown_get_options_offset;
    uintptr_t tmp_dropdown_set_value_offset;
    uintptr_t tmp_dropdown_refresh_shown_offset;
} race_length_hook_config_t;

bool race_length_install_hooks(const race_length_hook_config_t *cfg);

#ifdef __cplusplus
}
#endif

#endif // RACE_LENGTH_HOOK_H
