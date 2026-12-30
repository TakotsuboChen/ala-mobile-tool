#ifndef ALA_RES_HOOK_H
#define ALA_RES_HOOK_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// 覆盖渲染分辨率：0=不修改（透传游戏原生设置），50..200=自定义百分比
#define RES_OVERRIDE_UNCHANGED  0
#define RES_OVERRIDE_MIN       50
#define RES_OVERRIDE_MAX      200

typedef struct {
    // Hook 目标（1 个）：拦截游戏重置分辨率并缓存 chosenRes 以便无损恢复
    uintptr_t apply_chosen_resolution_offset;

    // 屏幕与原生显示器分辨率
    uintptr_t screen_get_width_offset;
    uintptr_t screen_get_height_offset;
    uintptr_t screen_set_resolution_offset;
    uintptr_t display_get_main_offset;
    uintptr_t display_get_system_width_offset;
    uintptr_t display_get_system_height_offset;

    // 系统信息
    uintptr_t sysinfo_max_tex_size_offset;
    uintptr_t sysinfo_supports_rt_fmt_offset;

    // 相机与 PresentCamera / 叠加相机同步（>100% 超采）
    uintptr_t camera_get_main_offset;
    uintptr_t camera_get_target_tex_offset;
    uintptr_t camera_set_target_tex_offset;
    uintptr_t camera_get_depth_offset;
    uintptr_t camera_set_depth_offset;
    uintptr_t camera_set_culling_mask_offset;
    uintptr_t camera_get_clear_flags_offset;
    uintptr_t camera_set_clear_flags_offset;
    uintptr_t camera_get_all_count_offset;
    uintptr_t camera_get_all_cameras_offset;
    uintptr_t camera_set_bg_color_offset;
    uintptr_t camera_set_occlusion_offset;
    uintptr_t camera_get_allow_hdr_offset;
    uintptr_t camera_set_allow_hdr_offset;
    uintptr_t camera_set_allow_msaa_offset;
    uintptr_t camera_add_cmdbuf_offset;
    uintptr_t camera_remove_cmdbuf_offset;

    // GameObject / Behaviour / Object
    uintptr_t go_ctor_name_offset;
    uintptr_t go_add_component_type_offset;
    uintptr_t behaviour_set_enabled_offset;
    uintptr_t behaviour_is_active_enabled_offset;
    uintptr_t object_destroy_offset;
    uintptr_t object_dont_destroy_offset;

    // RenderTexture / CommandBuffer / RenderTargetIdentifier
    uintptr_t rt_ctor_5_offset;
    uintptr_t rt_create_offset;
    uintptr_t rt_is_created_offset;
    uintptr_t rt_release_offset;
    uintptr_t rt_set_aa_offset;
    uintptr_t rt_set_use_mipmap_offset;
    uintptr_t rt_set_auto_mips_offset;
    uintptr_t texture_set_filter_mode_offset;
    uintptr_t texture_set_wrap_mode_offset;
    uintptr_t cmdbuf_ctor_offset;
    uintptr_t cmdbuf_blit_rti_offset;
    uintptr_t cmdbuf_release_offset;
    uintptr_t rti_ctor_builtin_offset;
    uintptr_t rti_ctor_tex_offset;

    // 照相模式输出分辨率对齐（>100% 快门关/开直取 superResRT）与去除右上角 Logo
    uintptr_t replay_ui_start_offset;
    uintptr_t replay_ui_take_picture_offset;
    uintptr_t replay_ui_mb_movenext_offset;
    uintptr_t screen_capture_as_tex_offset;
    uintptr_t screen_capture_into_rt_offset;
    uintptr_t native_gallery_save_tex_offset;
    uintptr_t graphics_blit_2_offset;
    uintptr_t graphics_exec_cmdbuf_offset;
    uintptr_t cmdbuf_clear_offset;
    uintptr_t cmdbuf_blit_tex_inj_offset;
    uintptr_t rt_get_active_offset;
    uintptr_t rt_set_active_offset;
    uintptr_t rt_get_temp_5_offset;
    uintptr_t rt_release_temp_offset;
    uintptr_t tex2d_ctor_4_offset;
    uintptr_t tex2d_read_pixels_4_offset;
    uintptr_t tex2d_apply_2_offset;
    uintptr_t tex2d_get_writable_data_offset;
    uintptr_t tex2d_get_raw_data_size_offset;
    uintptr_t go_set_active_offset;
    uintptr_t go_get_active_self_offset;
    uintptr_t go_get_active_in_hier_offset;
    uintptr_t go_get_transform_offset;
    uintptr_t go_get_component_type_offset;
    uintptr_t rect_transform_get_world_corners_offset;
    uintptr_t ui_image_get_sprite_offset;
    uintptr_t sprite_get_texture_offset;

    int  initial_res_pct;    // 0=不修改，50..200=自定义百分比
    bool initial_hide_logo;  // true=隐藏照相模式右上角 ALA MOBILE 标志
} res_hook_config_t;

bool res_install_hooks(const res_hook_config_t *config);
void res_set_override_pct(int pct);
int  res_get_override_pct(void);
void res_set_hide_photo_logo(bool hide);
bool res_get_hide_photo_logo(void);
void res_on_unity_main_tick(void);
void res_get_diag_status(char *buf, size_t buf_size);

// 供 aa_hook（独立赛道 DirectTAA）共享 sceneRT / PresentCamera 的协作接口（仅 UnityMain 调用）
void res_set_force_scene_rt(bool force);
void res_ensure_scene_rt_for_camera(void *cam);
bool res_get_scene_rt_state(void **out_rt, int *out_w, int *out_h, int *out_fmt,
                            void **out_pcam, void **out_pcmd);
void res_restore_present_blit(void);
void res_set_photo_source_rt(void *rt);
bool res_is_present_camera(void *cam);
bool res_has_active_overlay_cam(void);

#ifdef __cplusplus
}
#endif

#endif // ALA_RES_HOOK_H
