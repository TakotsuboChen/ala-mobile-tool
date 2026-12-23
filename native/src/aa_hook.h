// ═══════════════════════════════════════════════════════════════════════════
// aa_hook.h — 渲染分辨率覆盖 + 抗锯齿覆盖（现代工业 TAA Shader / 真 SSAA / SMAA / MSAA）
//
// Ala Mobile 8.1.0 (Unity 2022.3.62f3 Built-in Forward)：
//   1) 渲染分辨率覆盖（res_override_pct）：
//      - 0        : 不修改（透传游戏 GlobalVariables.applyChosenResolution）
//      - 50..100  : 按原生屏幕分辨率整数百分比覆写 Backbuffer（Screen.SetResolution），
//                   突破游戏「极致」锁死 80%（1920×864）的上限，直达真 100% 原生（2400×1080）
//      - 101..200 : Backbuffer 锁定真 100% 原生 + 持久化 superResRT 按百分比超采样下采
//   2) 抗锯齿覆盖（aa_mode）：
//      - AA_MODE_UNCHANGED (-1): 不修改（游戏原生 FXAA3 + Beautify 深度 AA + 锐化 6.0）
//      - AA_MODE_OFF        (0): 关闭抗锯齿（MSAA 0 + 屏蔽 FXAA3 / 深度 AA）
//      - AA_MODE_SMAA       (1): PPv2 SMAA High（MSAA 0 + 关暴力锐化 + Trilinear/Aniso16）
//      - AA_MODE_TAA        (2): ModernTAA v3（FP16 RelaxedPrecision + UE4 Blackman-Harris
//                                亚像素中心重建 + YCoCg 3×3 Variance Clipping + Anti-Flicker +
//                                透明物体抖动 + 方向盘 SDF _FaceDilate 增强 + 静态网格 Camera MV 瘦身）
//      - AA_MODE_MSAA_2X    (3): 硬件 2x MSAA（关锐化 + Trilinear/Aniso16）
//      - AA_MODE_MSAA_4X    (4): 硬件 4x MSAA（关锐化 + Trilinear/Aniso16）
// ═══════════════════════════════════════════════════════════════════════════
#ifndef ALA_MOBILE_AA_HOOK_H
#define ALA_MOBILE_AA_HOOK_H

#include <stdbool.h>
#include <stdint.h>

#define AA_MODE_UNCHANGED      (-1)
#define AA_MODE_OFF              0
#define AA_MODE_SMAA             1
#define AA_MODE_TAA              2
#define AA_MODE_MSAA_2X          3
#define AA_MODE_MSAA_4X          4

#define AA_RES_OVERRIDE_UNCHANGED 0
#define AA_RES_OVERRIDE_MIN       50
#define AA_RES_OVERRIDE_MAX       200

typedef struct {
    int initial_mode;
    int initial_res_pct;                       // 0=不修改，50..200=自定义百分比
    char taa_bundle_path[512];                 // 现代 TAA 着色器 AssetBundle 路径（可为空）
    uintptr_t set_quality_level_1_offset;      // [0]  QualitySettings.SetQualityLevel(int)
    uintptr_t set_quality_level_2_offset;      // [1]  QualitySettings.SetQualityLevel(int, bool)
    uintptr_t get_anti_aliasing_offset;        // [2]  QualitySettings.get_antiAliasing()
    uintptr_t set_anti_aliasing_offset;        // [3]  QualitySettings.set_antiAliasing(int)
    uintptr_t beautify_on_render_image_offset; // [4]  Beautify.OnRenderImage(RT, RT)
    uintptr_t beautify_update_props_offset;    // [5]  Beautify.UpdateMaterialPropertiesNow()
    uintptr_t beautify_update_sharpen_offset;  // [6]  Beautify.UpdateSharpenParams(float)
    uintptr_t graphics_blit_2_offset;          // [7]  Graphics.Blit(Texture, RenderTexture)
    uintptr_t graphics_blit_mat_offset;        // [8]  Graphics.Blit(Texture, RenderTexture, Material)
    uintptr_t camera_get_main_offset;          // [9]  Camera.get_main()
    uintptr_t camera_get_target_tex_offset;    // [10] Camera.get_targetTexture()
    uintptr_t camera_set_target_tex_offset;    // [11] Camera.set_targetTexture(RenderTexture)
    uintptr_t camera_get_depth_offset;         // [12] Camera.get_depth()
    uintptr_t camera_set_depth_offset;         // [13] Camera.set_depth(float)
    uintptr_t camera_set_culling_mask_offset;  // [14] Camera.set_cullingMask(int)
    uintptr_t camera_set_clear_flags_offset;   // [15] Camera.set_clearFlags(CameraClearFlags)
    uintptr_t camera_set_bg_color_offset;      // [16] Camera.set_backgroundColor(Color)
    uintptr_t camera_set_occlusion_offset;     // [17] Camera.set_useOcclusionCulling(bool)
    uintptr_t camera_get_allow_hdr_offset;     // [18] Camera.get_allowHDR()
    uintptr_t camera_set_allow_hdr_offset;     // [19] Camera.set_allowHDR(bool)
    uintptr_t camera_set_allow_msaa_offset;    // [20] Camera.set_allowMSAA(bool)
    uintptr_t camera_get_depth_mode_offset;    // [21] Camera.get_depthTextureMode()
    uintptr_t camera_set_depth_mode_offset;    // [22] Camera.set_depthTextureMode(DepthTextureMode)
    uintptr_t camera_add_cmdbuf_offset;        // [23] Camera.AddCommandBuffer(CameraEvent, CommandBuffer)
    uintptr_t camera_remove_cmdbuf_offset;     // [24] Camera.RemoveCommandBuffer(CameraEvent, CommandBuffer)
    uintptr_t component_get_game_object_offset;// [25] Component.get_gameObject()
    uintptr_t go_ctor_name_offset;             // [26] GameObject..ctor(string)
    uintptr_t go_get_component_type_offset;    // [27] GameObject.GetComponent(Type)
    uintptr_t go_add_component_type_offset;    // [28] GameObject.AddComponent(Type)
    uintptr_t behaviour_get_enabled_offset;    // [29] Behaviour.get_enabled()
    uintptr_t behaviour_set_enabled_offset;    // [30] Behaviour.set_enabled(bool)
    uintptr_t object_destroy_offset;           // [31] Object.Destroy(Object)
    uintptr_t object_dont_destroy_offset;      // [32] Object.DontDestroyOnLoad(Object)
    uintptr_t rt_ctor_5_offset;                // [33] RenderTexture..ctor(w,h,depth,format,readWrite)
    uintptr_t rt_create_offset;                // [34] RenderTexture.Create()
    uintptr_t rt_is_created_offset;            // [35] RenderTexture.IsCreated()
    uintptr_t rt_release_offset;               // [36] RenderTexture.Release()
    uintptr_t rt_set_aa_offset;                // [37] RenderTexture.set_antiAliasing(int)
    uintptr_t rt_set_use_mipmap_offset;        // [38] RenderTexture.set_useMipMap(bool)
    uintptr_t rt_set_auto_mips_offset;         // [39] RenderTexture.set_autoGenerateMips(bool)
    uintptr_t cmdbuf_ctor_offset;              // [40] CommandBuffer..ctor()
    uintptr_t cmdbuf_blit_rti_offset;          // [41] CommandBuffer.Blit(RTI, RTI)
    uintptr_t cmdbuf_release_offset;           // [42] CommandBuffer.Release()
    uintptr_t rti_ctor_builtin_offset;         // [43] RenderTargetIdentifier..ctor(BuiltinRenderTextureType)
    uintptr_t rti_ctor_tex_offset;             // [44] RenderTargetIdentifier..ctor(Texture)
    uintptr_t screen_get_width_offset;         // [45] Screen.get_width()
    uintptr_t screen_get_height_offset;        // [46] Screen.get_height()
    uintptr_t sysinfo_max_tex_size_offset;     // [47] SystemInfo.get_maxTextureSize()
    uintptr_t sysinfo_gfx_type_offset;         // [48] SystemInfo.get_graphicsDeviceType()
    uintptr_t sysinfo_supports_rt_fmt_offset;  // [49] SystemInfo.SupportsRenderTextureFormat(RTFormat)
    uintptr_t ppl_init_offset;                 // [50] PostProcessLayer.Init(PostProcessResources)
    uintptr_t ppl_reset_history_offset;        // [51] PostProcessLayer.ResetHistory()
    uintptr_t resources_find_all_offset;       // [52] Resources.FindObjectsOfTypeAll(Type)
    uintptr_t resources_load_type_offset;      // [53] Resources.Load(string, Type)
    uintptr_t texture_get_mipmap_count_offset; // [54] Texture.get_mipmapCount()
    uintptr_t texture_get_filter_mode_offset;  // [55] Texture.get_filterMode()
    uintptr_t texture_set_filter_mode_offset;  // [56] Texture.set_filterMode(int)
    uintptr_t texture_set_wrap_mode_offset;    // [57] Texture.set_wrapMode(TextureWrapMode)
    uintptr_t texture_get_aniso_level_offset;  // [58] Texture.get_anisoLevel()
    uintptr_t texture_set_aniso_level_offset;  // [59] Texture.set_anisoLevel(int)
    uintptr_t renderer_get_mv_mode_offset;     // [60] Renderer.get_motionVectorGenerationMode()
    uintptr_t renderer_set_mv_mode_offset;     // [61] Renderer.set_motionVectorGenerationMode(mode)
    uintptr_t behaviour_is_active_enabled_offset; // [62] Behaviour.get_isActiveAndEnabled()
    uintptr_t display_get_main_offset;            // [63] Display.get_main()
    uintptr_t display_get_system_width_offset;    // [64] Display.get_systemWidth()
    uintptr_t display_get_system_height_offset;   // [65] Display.get_systemHeight()
    uintptr_t screen_set_resolution_offset;       // [66] Screen.SetResolution(int, int, bool)
    uintptr_t apply_chosen_resolution_offset;     // [67] GlobalVariables.applyChosenResolution(int)
    uintptr_t ab_load_from_file_async_offset;     // [68] AssetBundle.LoadFromFileAsync(string)
    uintptr_t ab_create_req_get_bundle_offset;    // [69] AssetBundleCreateRequest.get_assetBundle()
    uintptr_t ab_load_asset_async_offset;         // [70] AssetBundle.LoadAssetAsync(string, Type)
    uintptr_t ab_req_get_asset_offset;            // [71] AssetBundleRequest.get_asset()
    uintptr_t camera_get_clear_flags_offset;      // [72] Camera.get_clearFlags()
    uintptr_t camera_get_all_count_offset;        // [73] Camera.get_allCamerasCount()
    uintptr_t camera_get_all_cameras_offset;      // [74] Camera.get_allCameras()
    uintptr_t camera_get_allow_msaa_offset;       // [75] Camera.get_allowMSAA()
    uintptr_t camera_set_use_jittered_transparent_offset; // [76] Camera.set_useJitteredProjectionMatrixForTransparentRendering(bool)
    uintptr_t shader_get_is_supported_offset;     // [77] Shader.get_isSupported()
    uintptr_t component_get_transform_offset;     // [78] Component.get_transform()
    uintptr_t transform_get_root_offset;          // [79] Transform.get_root()
    uintptr_t object_get_name_offset;             // [80] Object.get_name()
    uintptr_t material_has_property_str_offset;   // [81] Material.HasProperty(string)
    uintptr_t material_get_float_str_offset;      // [82] Material.GetFloat(string)
    uintptr_t material_set_float_str_offset;      // [83] Material.SetFloat(string, float)
    uintptr_t beautify_on_pre_cull_offset;        // [84] Beautify.OnPreCull()
    uintptr_t beautify_on_post_render_offset;     // [85] Beautify.OnPostRender()
    uintptr_t camera_get_proj_offset;             // [86] Camera.get_projectionMatrix()
    uintptr_t camera_set_proj_offset;             // [87] Camera.set_projectionMatrix(Matrix4x4)
    uintptr_t camera_set_non_jittered_proj_offset;// [88] Camera.set_nonJitteredProjectionMatrix(Matrix4x4)
    uintptr_t camera_reset_proj_offset;           // [89] Camera.ResetProjectionMatrix()
    uintptr_t camera_get_pixel_w_offset;          // [90] Camera.get_pixelWidth()
    uintptr_t camera_get_pixel_h_offset;          // [91] Camera.get_pixelHeight()
    uintptr_t camera_get_ortho_offset;            // [92] Camera.get_orthographic()
    uintptr_t rt_get_width_offset;                // [93] RenderTexture.get_width()
    uintptr_t rt_get_height_offset;               // [94] RenderTexture.get_height()
    uintptr_t rt_get_format_offset;               // [95] RenderTexture.get_format()
    uintptr_t mat_ctor_shader_offset;             // [96] Material..ctor(Shader)
    uintptr_t mat_set_vector_str_offset;          // [97] Material.SetVector(string, Vector4)
    uintptr_t shader_set_global_tex_str_offset;   // [98] Shader.SetGlobalTexture(string, Texture)
    uintptr_t mat_set_texture_str_offset;         // [99] Material.SetTexture(string, Texture)
    uintptr_t graphics_blit_mat_pass_offset;      // [100] Graphics.Blit(Texture, RenderTexture, Material, int pass)
    uintptr_t object_set_hide_flags_offset;       // [101] Object.set_hideFlags(HideFlags)
    uintptr_t graphics_copy_texture_offset;       // [102] Graphics.CopyTexture(Texture, Texture)
    uintptr_t planar_update_probe_settings_offset;// [103] PlanarReflectionsProbe.UpdateProbeSettings(Camera)
    uintptr_t shader_property_to_id_offset;       // [104] Shader.PropertyToID(string)
    uintptr_t mat_set_texture_id_offset;          // [105] Material.SetTexture(int, Texture)
    uintptr_t mat_set_float_id_offset;            // [106] Material.SetFloat(int, float)
    uintptr_t mat_set_vector_id_offset;           // [107] Material.SetVector(int, Vector4)
    uintptr_t shader_set_global_tex_id_offset;    // [108] Shader.SetGlobalTexture(int, Texture)
    uintptr_t camera_fire_on_pre_cull_offset;     // [109] Camera.FireOnPreCull(Camera)
    uintptr_t camera_fire_on_post_render_offset;  // [110] Camera.FireOnPostRender(Camera)
    uintptr_t cmdbuf_clear_offset;                // [111] CommandBuffer.Clear()
    uintptr_t cmdbuf_blit_rti_mat_pass_offset;    // [112] CommandBuffer.Blit(RTI, RTI, Material, int)
    uintptr_t cmdbuf_set_global_tex_id_offset;    // [113] CommandBuffer.SetGlobalTexture(int, RTI)
    uintptr_t camera_get_w2c_matrix_offset;       // [114] Camera.get_worldToCameraMatrix()
    uintptr_t gl_get_gpu_proj_offset;             // [115] GL.GetGPUProjectionMatrix(Matrix4x4, bool)
    uintptr_t cmdbuf_set_global_tex_sub_offset;   // [116] CommandBuffer.SetGlobalTexture(int, RTI, SubElement)
} aa_hook_config_t;

bool aa_install_hooks(const aa_hook_config_t *config);
void aa_uninstall_hooks(void);

/** 运行时切换抗锯齿模式（线程安全，下帧 UnityMain 自动生效）。 */
void aa_set_mode(int mode);

/** 运行时切换渲染分辨率覆盖（0=不修改，50..200=自定义百分比；线程安全）。 */
void aa_set_resolution_override(int pct);

/** 由 UnityMain 每帧轻探（EventSystem.Update），同步分辨率 / MSAA / PPv2 / SSAA / 贴图 / MV。 */
void aa_on_unity_main_tick(void);

/** 线程安全读取最近一次 UnityMain 采样的运行态诊断指纹，供写入 ala_tool.log 核验。 */
void aa_format_diag_status(char *buf, unsigned long buf_size);

#endif // ALA_MOBILE_AA_HOOK_H
