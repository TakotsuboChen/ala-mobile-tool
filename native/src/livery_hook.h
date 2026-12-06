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
    const char *media_dir;
} livery_hook_config_t;

bool livery_install_hooks(const livery_hook_config_t *cfg);
void livery_set_media_dir(const char *media_dir);
void livery_reload_configs(void);
void livery_notify_live_update(void);

#ifdef __cplusplus
}
#endif

#endif // LIVERY_HOOK_H
