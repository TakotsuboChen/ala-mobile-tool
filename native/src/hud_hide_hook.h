// ═══════════════════════════════════════════════════════════════════════════
// hud_hide_hook.h — 快速三击工具图标隐藏/显示游戏内自带 UI 与 HUD
//
// 仅在当前赛道场景内生效（odometerHandler 生命周期内）：进入新赛道或重开比赛时
// 自动恢复为默认显示。通过为目标 GameObject 挂载/复用 UnityEngine.CanvasGroup
// 控制 alpha / interactable / blocksRaycasts，不改动 GameObject.activeSelf，
// 不中断仪表盘/小地图更新，也不与游戏 SetActive 或 hide_pedals_hook 冲突。
// ═══════════════════════════════════════════════════════════════════════════
#pragma once

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    uintptr_t odo_awake_offset;
    uintptr_t odo_update_offset;
    uintptr_t odo_on_destroy_offset;
    uintptr_t odo_safe_panel_race_field;
    uintptr_t go_get_transform_offset;
    uintptr_t go_get_component_type_offset;
    uintptr_t go_add_component_type_offset;
    uintptr_t tr_get_child_offset;
    uintptr_t tr_get_child_count_offset;
    uintptr_t obj_get_name_offset;
} hud_hide_hook_config_t;

bool hud_hide_install_hooks(const hud_hide_hook_config_t *config);
void hud_hide_uninstall_hooks(void);

/**
 * 切换游戏内 UI/HUD 显隐状态（由 Java UI 线程在三连击工具图标时调用）。
 * 实际 Unity API 调用延迟至下一帧 Unity 主线程 odometerHandler.Update 执行。
 *
 * @return  1 = 已切换为隐藏；
 *          0 = 已切换为显示；
 *         -1 = 当前不在赛道场景内或 hook 未就绪（无操作）。
 */
int hud_hide_toggle(void);

#ifdef __cplusplus
}
#endif
