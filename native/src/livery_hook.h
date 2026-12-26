#ifndef LIVERY_HOOK_H
#define LIVERY_HOOK_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * 涂装注入（市场下载装配 + 审核员临时试用）Native Hook 配置。
 *
 * 覆盖游戏内全部三条贴图读取路径：
 * 1. 车身涂装与漆面质感：CustomizedLiveries.GetLivery + SaveLoadManager.loadSetLivery
 * 2. 车手头盔与车手服：SaveLoadManager.loadCustomHelmet / loadCustomSuit
 *    + PlayerPrefs.HasKey / GetInt(key) / GetInt(key, def) 对 "helmet<id>" / "suit<id>" 的按需劫持
 * 3. 导出防护：importExportCustomLiveries.ExportLivery 在自定义或试用涂装活跃时拦截导出
 */
typedef struct {
    uintptr_t customized_liveries_get_livery_offset;
    uintptr_t save_load_load_set_livery_offset;
    uintptr_t save_load_load_custom_helmet_offset;
    uintptr_t save_load_load_custom_suit_offset;
    uintptr_t player_prefs_get_int1_offset;
    uintptr_t player_prefs_get_int2_offset;
    uintptr_t player_prefs_has_key_offset;
    uintptr_t import_export_export_livery_offset;
    uintptr_t event_system_update_offset;
    uintptr_t input_mgr_focus_offset;
    uintptr_t car_modifier_start_offset;
    uintptr_t car_modifier_on_destroy_offset;
    uintptr_t texture2d_compress_offset;
    uintptr_t texture2d_get_pixels32_offset;
    uintptr_t custom_livery_setter_check_team_colors_offset;
    uintptr_t smm_assign_correct_materials_offset;
    uintptr_t smm_resize_texture_offset;
    uintptr_t global_vars_load_tga_path_offset;
    uintptr_t unity_object_destroy_1_offset;
    uintptr_t unity_texture2d_apply_2_offset;
    uintptr_t anagraphic_get_resolved_team_offset;
    uintptr_t livery_color_mgr_set_team_colors_offset;
    uintptr_t cars_menu_change_car_offset;
    uintptr_t cars_menu_refresh_car_name_offset;
    uintptr_t cars_menu_show_drivers_offset;
    uintptr_t name_displayer_show_name_now_offset;
    uintptr_t prerun_retrieve_names_offset;
    uintptr_t driver_face_init_driver_offset;
    uintptr_t face_editor_suit_start_offset;
    uintptr_t standings_populate_offset;
    uintptr_t local_mp_select_driver_offset;
    const char *media_dir;
} livery_hook_config_t;

bool livery_install_hooks(const livery_hook_config_t *cfg);
void livery_set_media_dir(const char *media_dir);
void livery_reload_configs(void);
void livery_notify_live_update(void);
void livery_notify_race_scene_loading(bool is_grand_festival);

#ifdef __cplusplus
}
#endif

#endif // LIVERY_HOOK_H
