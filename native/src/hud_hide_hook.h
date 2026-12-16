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
    uintptr_t odo_camera_main_field;
    uintptr_t odo_arrows_parent_field;
    uintptr_t go_get_transform_offset;
    uintptr_t go_get_component_type_offset;
    uintptr_t go_add_component_type_offset;
    uintptr_t tr_get_child_offset;
    uintptr_t tr_get_child_count_offset;
    uintptr_t obj_get_name_offset;
    uintptr_t car_cam_late_update_call_offset;
    uintptr_t car_cam_set_box_cam_offset;
    uintptr_t car_cam_change_view_offset;
    uintptr_t car_cam_my_camera_field;
    uintptr_t replay_tv_handling_offset;
    uintptr_t cm_brain_push_state_offset;
} hud_hide_hook_config_t;

bool hud_hide_install_hooks(const hud_hide_hook_config_t *config);
void hud_hide_uninstall_hooks(void);

/**
 * 切换当前赛道内游戏 UI/HUD 显隐状态（由 Java UI 线程在三连击工具图标时调用）。
 * 实际 Unity API 调用延迟至下一帧 Unity 主线程 odometerHandler.Update 执行。
 * 恢复 HUD 时保留当前 FOV 缩放、视角偏移与相机位置。
 *
 * @return  1 = 已切换为隐藏；
 *          0 = 已切换为显示；
 *         -1 = 当前不在赛道场景内或 hook 未就绪（无操作）。
 */
int hud_hide_toggle(void);

/**
 * 查询当前赛道内游戏 UI/HUD 是否处于隐藏状态。
 * 供 Java 侧同步退赛/重开导致的自动恢复状态，不触发任何副作用。
 */
bool hud_hide_is_hidden(void);

/**
 * 显式恢复显示游戏 UI/HUD（仅在确实处于隐藏状态时触发切回，防止重开竞态时误反转）。
 * 恢复 HUD 时保留当前 FOV 缩放、视角偏移与相机位置。
 *
 * @return  0 = 已从隐藏切换为显示（pending Unity frame）；
 *          1 = 当前已处于显示状态（无需切换）；
 *         -1 = 当前不在赛道场景内或 hook 未就绪。
 */
int hud_hide_restore(void);

/**
 * 在 HUD 隐藏状态下更新相机 3D 变焦、视角旋转与局部坐标偏移。
 * 仅允许在 g_current_odo != NULL && g_hud_hidden 时更新参数，恢复 HUD 后参数持续生效。
 */
void hud_hide_set_camera_params(float zoom_scale, float pitch_deg, float yaw_deg,
                                float offset_x, float offset_y, float offset_z);

/**
 * 复位全部相机调节参数（FOV 1.0x、视角 0°、偏移 0m）。
 */
void hud_hide_reset_camera(void);

/**
 * 查询当前赛道内是否存在非默认的相机调校参数。
 */
bool hud_hide_has_custom_camera(void);

/**
 * 查询赛道实例周期计数器（Awake / OnDestroy / 实例切换时递增）。
 * 供 Java 侧准确识别退赛或重开新局，同步重置单局相机参数与位移倍速。
 */
int hud_hide_get_session_epoch(void);

/**
 * 查询当前主赛车视角索引（IRDSCarCamera.viewIndex，-1=未采到）与是否赛道边外机位。
 * 供实时引擎声浪引擎切换车内/T-Cam/车外视角声学轮廓，无锁轻量只读。
 */
void hud_hide_get_cam_view_state(int *out_view_index, bool *out_road_cam);

#ifdef __cplusplus
}
#endif
