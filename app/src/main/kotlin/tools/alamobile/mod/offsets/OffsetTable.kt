package tools.alamobile.mod.offsets

/**
 * IL2CPP method/field offsets for Ala Mobile 8.1.0 Release (versionCode 200155).
 *
 * Extracted using Il2CppDumper on Ala Mobile 8.1.0 Release arm64-v8a libil2cpp.so.
 *
 * Method offsets are the *RVA* values from Il2CppDumper (relative virtual
 * addresses in libil2cpp.so). `dl_iterate_phdr` returns the ELF base address,
 * which corresponds to RVA 0, so we must use RVA here, not the file offset.
 *
 * Migration from 8.1.0 Beta 2 (200153) to 8.1.0 Release (200155):
 * - Kept `PADDOCK_VERSION_CODE = 200151` so 8.1.0 Release laps stay in the existing `8.1.0` season.
 * - All 21 core class field layouts are 100% identical to 200153; all 59 method RVAs re-resolved.
 * - Added 6 livery-acceleration RVAs (`Texture2D.Compress`, `Texture2D.GetPixels32`,
 *   `customLiverySetter.CheckCustomTeamColors`, `sharedMaterialsManager.AssignCorrectMaterials`,
 *   `sharedMaterialsManager.ResizeTexture`, `GlobalVariables.LoadTGA`).
 */
object OffsetTable {

    // ── 版本标识（非 RVA）──
    // 当前适配的游戏 versionCode。VersionGate 是版本门禁的单一事实源，
    // 此处是围场上传/版本榜过滤键的引用副本（PaddockUploader version_code，8.1.0 正式版沿用 8.1.0 赛季）。
    const val PADDOCK_VERSION_CODE: Int = 200151

    // ── IRDSCarControllInput ────────────────────────────────────────────────
    const val IRDS_CAR_CONTROLL_INPUT_SET_THROTTLE: Long = 0x1AF22D4L
    const val IRDS_CAR_CONTROLL_INPUT_SET_BRAKE: Long = 0x1AF22B8L
    const val IRDS_CAR_CONTROLL_INPUT_SET_CLUTCH: Long = 0x1AF230CL
    const val IRDS_CAR_CONTROLL_INPUT_SHIFT_UP: Long = 0x1AF40D0L
    const val IRDS_CAR_CONTROLL_INPUT_SHIFT_DOWN: Long = 0x1AF4124L
    // IRDSCarControllInput.drsToggle —— 玩家按键/屏幕按钮的 DRS 输入入口（仅作导航参考）
    const val IRDS_CAR_CONTROLL_INPUT_DRS_TOGGLE: Long = 0x1AF418CL
    const val IRDS_CAR_CONTROLL_INPUT_FIXED_UPDATE: Long = 0x1AF39E8L

    // ── 自动 DRS / 主动空力（carModifier）──────────────────────────────────
    const val CAR_MODIFIER_ON_DRS_STATE_CHANGED: Long = 0x17BA0F8L
    const val CAR_MODIFIER_MANUAL_DRS_USAGE: Long = 0x17C2888L

    // ── 自锁式超车按键（overtake_hook）─────────────────────────────────────
    const val ODOMETER_HANDLER_TOUCH_PRESS_OTK: Long = 0x1A82E6CL
    const val ODOMETER_HANDLER_TOUCH_RELEASE_OTK: Long = 0x1A82E88L
    const val HYBRID_COMPONENT_DISABLE_OTK: Long = 0x1AA7AB0L

    // ── 禁止删除下一圈成绩（next_lap_hook）─────────────────────────────────
    const val ODOMETER_HANDLER_INVALIDATE_LAP: Long = 0x1A84BECL

    // ── 赛道内暂停菜单全模式保留「返回主菜单」（pause_menu_hook）─────────────
    const val PAUSE_HANDLER_START: Long = 0x1A9EB6CL
    const val PAUSE_HANDLER_MAIN_MENU: Long = 0x1A9EEC4L
    const val PAUSE_HANDLER_TO_MAIN_MENU_BUTTON_FIELD: Long = 0x38L
    const val ODOMETER_HANDLER_TO_MAIN_MENU: Long = 0x1A823F4L
    const val ODOMETER_HANDLER_CHECK_AND_SAVE_TA: Long = 0x1A785B8L
    const val UNITY_AUDIO_LISTENER_SET_VOLUME: Long = 0x33137A4L

    // ── 解除最大转向角度限制（steer_limit_hook）─────────────────────────────
    const val IRDS_WHEEL_SET_MAX_STEERING_ANGLE: Long = 0x1793588L
    const val IRDS_WHEEL_MAX_STEERING_ANGLE: Long = 0x90L
    const val IRDS_WHEEL_MAX_STEERING_ANGLE_OLD: Long = 0x94L

    // IRDSCarControllInput instance fields
    const val IRDS_CAR_CONTROLL_INPUT_THROTTLE_FIELD: Long = 0x174L // _inputTorque
    const val IRDS_CAR_CONTROLL_INPUT_BRAKE_FIELD: Long = 0x178L    // _brake
    const val IRDS_CAR_CONTROLL_INPUT_ACTUAL_THROTTLE_FIELD: Long = 0x16CL // actualInputTorque
    const val IRDS_CAR_CONTROLL_INPUT_ACTUAL_BRAKE_FIELD: Long = 0x170L    // actualBrake
    const val IRDS_CAR_CONTROLL_INPUT_CLUTCH_FIELD: Long = 0xD0L    // inputClutch

    // IRDSDrivetrain
    const val IRDS_DRIVETRAIN_SET_GEAR: Long = 0x1AFA0F4L
    const val IRDS_DRIVETRAIN_SHIFT_UP: Long = 0x1AFC38CL
    const val IRDS_DRIVETRAIN_SHIFT_DOWN: Long = 0x1AFC510L
    const val IRDS_DRIVETRAIN_FIXED_UPDATE: Long = 0x1AFAF98L
    const val IRDS_DRIVETRAIN_DO_GEAR_SHIFTING: Long = 0x1AFB904L

    // TC / ABS control methods (IRDSCarControllInput)
    const val IRDS_CAR_CONTROLL_INPUT_TRACTION_FILTER: Long = 0x1AF41A8L
    const val IRDS_CAR_CONTROLL_INPUT_HANDLE_ABS: Long = 0x1AF471CL

    // ABS actual intervention signal: str s0, [x19, #0x3EC] inside IRDSWheel::RoadForce (0x1795C38 + 0x480)
    const val IRDS_WHEEL_ROADFORCE_ABS_WRITE: Long = 0x17960B8L

    // IRDSDrivetrain instance fields
    const val IRDS_DRIVETRAIN_CURRENT_GEAR_FIELD: Long = 0xC0L
    const val IRDS_DRIVETRAIN_THROTTLE_FIELD: Long = 0xB4L
    const val IRDS_DRIVETRAIN_THROTTLE_INPUT_FIELD: Long = 0xB8L
    const val IRDS_DRIVETRAIN_AUTOMATIC_FIELD: Long = 0xBCL

    // IRDSPlayerControls
    const val IRDS_PLAYER_CONTROLS_UPDATE: Long = 0x1B00434L

    // BillingManager — 8.1.0 Release (200155) RVAs from dump.cs.
    const val BILLING_MANAGER_AWAKE: Long = 0x18E14DCL
    const val BILLING_MANAGER_INITIALIZE_BILLING: Long = 0x18E166CL
    const val BILLING_MANAGER_ON_OWNED_NONE: Long = 0x18E2B78L
    const val BILLING_MANAGER_ON_PURCHASE_FAILED: Long = 0x18E2AECL
    const val BILLING_MANAGER_SET_UNLOCKED: Long = 0x18E2C8CL
    const val BILLING_MANAGER_GET_INSTANCE: Long = 0x18E11A4L
    const val BILLING_MANAGER_ON_ALREADY_OWNED: Long = 0x18E2A00L

    // BillingManager instance fields
    const val BILLING_MANAGER_IS_UNLOCKED_FIELD: Long = 0x20L
    const val BILLING_MANAGER_HAS_STORE_CONNECTION_FIELD: Long = 0x21L
    const val BILLING_MANAGER_HAS_COMPLETED_OWNERSHIP_CHECK_FIELD: Long = 0x22L

    // Music / Main Menu (handleMusicVolume)
    const val HANDLE_MUSIC_VOLUME_UPDATE: Long = 0x1AE1ED4L
    const val HANDLE_MUSIC_VOLUME_START: Long = 0x1AE1E7CL
    // UnityEngine.AudioSource.set_volume(float) — 静音主菜单原版背景音乐
    // ⚠️ 严禁填 TweenVolume.set_volume (0x188AC9C)：handleMusicVolume+0x20 是 AudioSource，
    // 误调 TweenVolume.set_volume 会越界读 +0x80(mSource) 在返回主菜单时触发 SIGSEGV。
    const val AUDIO_SOURCE_SET_VOLUME: Long = 0x3313DB4L

    // IntroLogoManager
    const val INTRO_LOGO_MANAGER_START: Long = 0x1AEDD60L
    // IntroLogoManager.Fade(float from, float to, float duration) — 切主场景黑幕淡出信号
    const val INTRO_LOGO_MANAGER_FADE: Long = 0x1AEDE50L
    // UnityEngine.AudioSource.set_volume(float) — 静音开场 introSound
    const val AUDIO_SOURCE_SET_VOLUME_REAL: Long = 0x3313DB4L

    // ── 计时赛有效圈速监听（lap_hook）──────────────────────────────────────
    const val IRDS_LEVEL_LOAD_VARIABLES_AWAKE: Long = 0x1A1AB94L
    const val ODOMETER_HANDLER_HANDLE_SECTORS_TIMES: Long = 0x1A83560L

    // ── 隐藏游戏原生踏板按钮（hide_pedals_hook）─────────────────────────────
    const val IRDS_UI_MOBILE_CONTROLS_GET_INSTANCE: Long = 0x17A034CL
    const val UNITY_GAME_OBJECT_SET_ACTIVE: Long = 0x33667F8L
    const val UNITY_GAME_OBJECT_GET_ACTIVE_SELF: Long = 0x336683CL
    const val UNITY_GAME_OBJECT_GET_TRANSFORM: Long = 0x33666BCL
    const val UNITY_COMPONENT_GET_GAME_OBJECT: Long = 0x33633B4L
    const val UNITY_TRANSFORM_GET_CHILD: Long = 0x33766BCL
    const val UNITY_TRANSFORM_GET_CHILD_COUNT: Long = 0x3376054L
    const val UNITY_OBJECT_GET_NAME: Long = 0x336A9E8L

    // ── Unity C# 异常/错误捕手（unity_log_hook）─────────────────────────────
    // UnityEngine.Application.HasLogCallback() & CallLogCallback(string, string, LogType, bool)
    const val UNITY_APPLICATION_HAS_LOG_CALLBACK: Long = 0x3319F78L
    const val UNITY_APPLICATION_CALL_LOG_CALLBACK: Long = 0x3319FFCL

    // ── 强制全局 120 FPS（fps_unlock_hook）─────────────────────────────────
    // UnityEngine.Application::set_targetFrameRate(int) — ICall thunk (尾部 br x1)
    const val APPLICATION_SET_TARGET_FRAME_RATE: Long = 0x3319CF0L

    // Fix 5 (200155) has no verified View-specific engine sample or Build ID yet.
    // Enable only after the fields, RVAs and engine fingerprint are verified together.
    internal fun verifiedViewBinding(): ViewHookBinding? = null

    internal data class ViewHookBinding(
        val odoAwakeOffset: Long,
        val odoUpdateOffset: Long,
        val odoOnDestroyOffset: Long,
        val odoCameraMainFieldOffset: Long,
        val carCamLateUpdateCallOffset: Long,
        val carCamSetBoxCamOffset: Long,
        val carCamChangeViewOffset: Long,
        val carCamMyCameraFieldOffset: Long,
        val replayTvHandlingOffset: Long,
        val cmBrainPushStateOffset: Long,
        val viewGetPlayerCarOffset: Long,
        val viewEngineBuildId: ByteArray,
    )

    // ── 涂装系统注入、导出防护与加载加速（livery_hook）───────────────────────
    // 覆盖车身涂装（GetLivery + loadSetLivery）、车手头盔/赛车服（loadCustomHelmet/Suit + PlayerPrefs），
    // 以及自定义/试用涂装活跃时拦截 importExportCustomLiveries.ExportLivery 防止原图导出。
    const val CUSTOMIZED_LIVERIES_GET_LIVERY: Long = 0x18E9268L
    const val SAVE_LOAD_MANAGER_LOAD_SET_LIVERY: Long = 0x191319CL
    const val SAVE_LOAD_MANAGER_LOAD_CUSTOM_HELMET: Long = 0x19133ACL
    const val SAVE_LOAD_MANAGER_LOAD_CUSTOM_SUIT: Long = 0x1913484L
    const val UNITY_PLAYER_PREFS_GET_INT1: Long = 0x3360584L
    const val UNITY_PLAYER_PREFS_GET_INT2: Long = 0x3360540L
    const val UNITY_PLAYER_PREFS_HAS_KEY: Long = 0x3360828L
    const val IMPORT_EXPORT_CUSTOM_LIVERIES_EXPORT_LIVERY: Long = 0x1AE9D58L

    // 实时涂装切换场景刷新 hooks（UnityMain 调度 + 切前台重检 + 车手头盔原型快照）
    const val EVENT_SYSTEM_UPDATE: Long = 0x3599614L
    const val INPUT_MANAGER_BASE_ON_APPLICATION_FOCUS: Long = 0x2CA6398L
    const val CAR_MODIFIER_START: Long = 0x17BDA40L
    const val CAR_MODIFIER_ON_DESTROY: Long = 0x17C62D4L

    // 自定义涂装加载加速 hooks（常驻 GPU 纹理池 + 消除 CPU 软件 ETC2 Compress(true)、全图 GetPixels32 分配、
    // 冗余 ResizeTexture GPU ReadPixels 同步以及原版 TGA 逐字节虚函数循环）
    const val UNITY_TEXTURE2D_COMPRESS: Long = 0x3349F18L
    const val UNITY_TEXTURE2D_GET_PIXELS32: Long = 0x334AFF4L
    const val CUSTOM_LIVERY_SETTER_CHECK_TEAM_COLORS: Long = 0x18EB1E8L
    const val SHARED_MATERIALS_MANAGER_ASSIGN_CORRECT_MATERIALS: Long = 0x1AAA918L
    const val SHARED_MATERIALS_MANAGER_RESIZE_TEXTURE: Long = 0x1AABAECL
    const val GLOBAL_VARIABLES_LOAD_TGA_PATH: Long = 0x18F2078L
    const val UNITY_OBJECT_DESTROY_1: Long = 0x336B524L
    const val UNITY_TEXTURE2D_APPLY_2: Long = 0x334C3B0L

    // 现实涂装车队/车手元数据与 F1 官方颜色自动应用 + 原厂默认还原 hooks
    const val ANAGRAPHIC_GET_RESOLVED_TEAM: Long = 0x17B6B60L
    const val LIVERY_COLOR_MANAGER_SET_TEAM_COLORS: Long = 0x1806E54L
    const val CARS_MENU_HANDLER_CHANGE_CAR: Long = 0x17C8C7CL
    const val CARS_MENU_HANDLER_REFRESH_CAR_NAME: Long = 0x17C929CL
    const val CARS_MENU_HANDLER_SHOW_DRIVERS_IN_SELECTION: Long = 0x17C962CL
    const val NAME_DISPLAYER_SHOW_NAME_NOW: Long = 0x181DE24L
    const val PRERUN_HANDLER_RETRIEVE_CAR_AND_DRIVER_NAME: Long = 0x1AA1B14L
    const val DRIVER_FACE_CUSTOMIZATION_INITIALIZE_DRIVER: Long = 0x17D3280L
    const val FACE_EDITOR_SUIT_LOADER_START: Long = 0x1AC9788L
    const val STANDINGS_MANAGER_POPULATE_STANDINGS: Long = 0x181C140L
    const val LOCAL_MULTIPLAYER_SELECT_DRIVER: Long = 0x17AA89CL

    // ── 游戏内比赛长度新增「1 laps」选项（race_length_hook）─────────────────
    const val SETTINGS_HANDLER_AWAKE: Long = 0x1AA8B70L
    const val SETTINGS_HANDLER_LOAD_SETTINGS_TO_MENU: Long = 0x1AA8F98L
    const val SETTINGS_HANDLER_ACCEPT_NEW_VALUES: Long = 0x1AA964CL
    const val GLOBAL_VARIABLES_GET_RACE_LENGTH_SETTING: Long = 0x18F2E74L
    const val STANDINGS_LOGIC_AWAKE: Long = 0x1A94A20L
    const val PRERUN_HANDLER_SET_CORRECT_LABEL: Long = 0x1A9F588L
    const val PRERUN_HANDLER_CHECK_FOR_CHANGED_LAPS: Long = 0x1AA2EF0L
    const val TMP_DROPDOWN_GET_OPTIONS: Long = 0x329C7ACL
    const val TMP_DROPDOWN_SET_VALUE: Long = 0x329C820L
    const val TMP_DROPDOWN_REFRESH_SHOWN_VALUE: Long = 0x329C4ACL

    // ── 游戏「新安装默认设置」覆写 & 首次 Sign in 弹窗去除（settings_defaults_hook）──
    // 无存档时游戏调用前两个函数灌入 settingsValues 初值；hook 在 orig 后覆写。
    // MenuUIAnimator.ProcessAuthentication 在登录失败且无 PlayerPrefs("firstConn") 时弹
    // "Sign in" 提示；hook 在 status!=0 时先调 firstConnNo 置位 firstConn 再放行 orig。
    const val GLOBAL_VARIABLES_INITIALIZE_SETTINGS_OPENGL: Long = 0x18F1D5CL
    const val GLOBAL_VARIABLES_INITIALIZE_SETTINGS_VULKAN: Long = 0x18F1E08L
    const val MENU_UI_ANIMATOR_PROCESS_AUTHENTICATION: Long = 0x1A8D670L
    const val MENU_UI_ANIMATOR_FIRST_CONN_NO: Long = 0x1A8D530L

    // ── 渲染分辨率覆盖（res_hook）与抗锯齿覆盖（aa_hook）────────────────────
    // 8.1.0 正式版 (200155) 实证：50%..100% Backbuffer 覆盖 + 101%..200% 超采 RT +
    // 照相模式超清对齐与去 Logo + DirectTAA / SMAA / MSAA 抗锯齿覆盖。
    const val GLOBAL_VARIABLES_APPLY_CHOSEN_RESOLUTION: Long = 0x18F1EACL
    const val UNITY_SCREEN_GET_WIDTH: Long = 0x332B2C8L
    const val UNITY_SCREEN_GET_HEIGHT: Long = 0x332B2F0L
    const val UNITY_SCREEN_SET_RESOLUTION: Long = 0x332B660L
    const val UNITY_DISPLAY_GET_MAIN: Long = 0x332AD24L
    const val UNITY_DISPLAY_GET_SYSTEM_WIDTH: Long = 0x332A9A0L
    const val UNITY_DISPLAY_GET_SYSTEM_HEIGHT: Long = 0x332AA88L
    const val UNITY_SYSINFO_MAX_TEX_SIZE: Long = 0x33703B0L
    const val UNITY_SYSINFO_GFX_TYPE: Long = 0x336F960L
    const val UNITY_SYSINFO_SUPPORTS_RT_FMT: Long = 0x3370190L
    const val QUALITY_SETTINGS_SET_QUALITY_LEVEL_1: Long = 0x332F304L
    const val QUALITY_SETTINGS_SET_QUALITY_LEVEL_2: Long = 0x332F344L
    const val QUALITY_SETTINGS_GET_ANTI_ALIASING: Long = 0x332F61CL
    const val QUALITY_SETTINGS_SET_ANTI_ALIASING: Long = 0x332F644L
    const val BEAUTIFY_ON_RENDER_IMAGE: Long = 0x1A01CB0L
    const val BEAUTIFY_UPDATE_MATERIAL_PROPS: Long = 0x19FD174L
    const val BEAUTIFY_UPDATE_SHARPEN_PARAMS: Long = 0x19FFA60L
    const val UNITY_GRAPHICS_BLIT_2: Long = 0x332D1D4L
    const val UNITY_GRAPHICS_BLIT_MAT: Long = 0x332D2F8L
    const val UNITY_CAMERA_GET_MAIN: Long = 0x331EFB0L
    const val UNITY_CAMERA_GET_TARGET_TEXTURE: Long = 0x331DA28L
    const val UNITY_CAMERA_SET_TARGET_TEXTURE: Long = 0x331DA64L
    const val UNITY_CAMERA_GET_DEPTH: Long = 0x331C124L
    const val UNITY_CAMERA_SET_DEPTH: Long = 0x331C160L
    const val UNITY_CAMERA_SET_CULLING_MASK: Long = 0x331C34CL
    const val UNITY_CAMERA_GET_CLEAR_FLAGS: Long = 0x331CA94L
    const val UNITY_CAMERA_SET_CLEAR_FLAGS: Long = 0x331CAD0L
    const val UNITY_CAMERA_GET_ALL_CAMERAS_COUNT: Long = 0x331F840L
    const val UNITY_CAMERA_GET_ALL_CAMERAS: Long = 0x331F868L
    const val UNITY_CAMERA_SET_BACKGROUND_COLOR: Long = 0x331C9FCL
    const val UNITY_CAMERA_SET_OCCLUSION_CULLING: Long = 0x331C7A8L
    const val UNITY_CAMERA_GET_ALLOW_HDR: Long = 0x331BBA8L
    const val UNITY_CAMERA_SET_ALLOW_HDR: Long = 0x331BBE4L
    const val UNITY_CAMERA_GET_ALLOW_MSAA: Long = 0x331BC28L
    const val UNITY_CAMERA_SET_ALLOW_MSAA: Long = 0x331BC64L
    const val UNITY_CAMERA_GET_DEPTH_TEXTURE_MODE: Long = 0x331CB14L
    const val UNITY_CAMERA_SET_DEPTH_TEXTURE_MODE: Long = 0x331CB50L
    const val UNITY_CAMERA_ADD_COMMAND_BUFFER: Long = 0x33202A8L
    const val UNITY_CAMERA_REMOVE_COMMAND_BUFFER: Long = 0x3320520L
    const val UNITY_GAME_OBJECT_CTOR_NAME: Long = 0x3366BDCL
    const val UNITY_GAME_OBJECT_GET_COMPONENT_TYPE: Long = 0x3363468L
    const val UNITY_GAME_OBJECT_ADD_COMPONENT_TYPE: Long = 0x33664E0L
    const val UNITY_BEHAVIOUR_GET_ENABLED: Long = 0x3362848L
    const val UNITY_BEHAVIOUR_SET_ENABLED: Long = 0x3362884L
    const val UNITY_BEHAVIOUR_GET_IS_ACTIVE_AND_ENABLED: Long = 0x33628C8L
    const val UNITY_OBJECT_DONT_DESTROY_ON_LOAD: Long = 0x336B7F0L
    const val UNITY_RT_CTOR_5: Long = 0x3351D84L
    const val UNITY_RT_CREATE: Long = 0x3350B84L
    const val UNITY_RT_IS_CREATED: Long = 0x3350BFCL
    const val UNITY_RT_RELEASE: Long = 0x3350BC0L
    const val UNITY_RT_SET_AA: Long = 0x3350468L
    const val UNITY_RT_SET_USE_MIPMAP: Long = 0x334FE50L
    const val UNITY_RT_SET_AUTO_GENERATE_MIPS: Long = 0x3350368L
    const val UNITY_TEXTURE_GET_MIPMAP_COUNT: Long = 0x33491E4L
    const val UNITY_TEXTURE_GET_FILTER_MODE: Long = 0x33494ECL
    const val UNITY_TEXTURE_SET_FILTER_MODE: Long = 0x3349528L
    const val UNITY_TEXTURE_SET_WRAP_MODE: Long = 0x33494A8L
    const val UNITY_TEXTURE_GET_ANISO_LEVEL: Long = 0x334956CL
    const val UNITY_TEXTURE_SET_ANISO_LEVEL: Long = 0x33495A8L
    const val UNITY_CMDBUF_CTOR: Long = 0x3382CDCL
    const val UNITY_CMDBUF_CLEAR: Long = 0x33811C8L
    const val UNITY_CMDBUF_BLIT_RTI: Long = 0x33837DCL
    const val UNITY_CMDBUF_RELEASE: Long = 0x3382D24L
    const val UNITY_RTI_CTOR_BUILTIN: Long = 0x3380374L
    const val UNITY_RTI_CTOR_TEX: Long = 0x33803E0L

    // 抗锯齿覆盖（aa_hook）专有偏移
    const val PPV2_LAYER_INIT: Long = 0x324C304L
    const val PPV2_LAYER_RESET_HISTORY: Long = 0x3250B30L
    const val UNITY_RESOURCES_FIND_OBJECTS_OF_TYPE_ALL: Long = 0x33614D4L
    const val UNITY_RESOURCES_LOAD_TYPE: Long = 0x3360FA0L
    const val UNITY_RENDERER_GET_MV_MODE: Long = 0x3330EB8L
    const val UNITY_RENDERER_SET_MV_MODE: Long = 0x3330EF4L
    const val UNITY_ASSET_BUNDLE_LOAD_FROM_FILE_ASYNC: Long = 0x3311B7CL
    const val UNITY_AB_CREATE_REQ_GET_ASSET_BUNDLE: Long = 0x3312184L
    const val UNITY_ASSET_BUNDLE_LOAD_ASSET_ASYNC: Long = 0x3311C08L
    const val UNITY_AB_REQ_GET_ASSET: Long = 0x3312204L
    const val UNITY_CAMERA_SET_USE_JITTERED_TRANSPARENT: Long = 0x331E194L
    const val UNITY_SHADER_GET_IS_SUPPORTED: Long = 0x333269CL
    const val UNITY_COMPONENT_GET_TRANSFORM: Long = 0x3363378L
    const val UNITY_TRANSFORM_GET_ROOT: Long = 0x3375FDCL
    const val UNITY_MATERIAL_HAS_PROPERTY_STR: Long = 0x3336F7CL
    const val UNITY_MATERIAL_GET_FLOAT_STR: Long = 0x333B090L
    const val UNITY_MATERIAL_SET_FLOAT_STR: Long = 0x333A138L
    const val BEAUTIFY_ON_PRE_CULL: Long = 0x19FFAE8L
    const val BEAUTIFY_ON_POST_RENDER: Long = 0x1A05FE4L
    const val UNITY_CAMERA_GET_PROJECTION_MATRIX: Long = 0x331DEE8L
    const val UNITY_CAMERA_SET_PROJECTION_MATRIX: Long = 0x331DF98L
    const val UNITY_CAMERA_SET_NON_JITTERED_PROJ: Long = 0x331E0D0L
    const val UNITY_CAMERA_RESET_PROJECTION_MATRIX: Long = 0x331E2C4L
    const val UNITY_CAMERA_GET_PIXEL_WIDTH: Long = 0x331D938L
    const val UNITY_CAMERA_GET_PIXEL_HEIGHT: Long = 0x331D974L
    const val UNITY_CAMERA_GET_ORTHOGRAPHIC: Long = 0x331BE30L
    const val UNITY_RT_GET_WIDTH: Long = 0x334FB88L
    const val UNITY_RT_GET_HEIGHT: Long = 0x334FC08L
    const val UNITY_RT_GET_FORMAT: Long = 0x334FFD0L
    const val UNITY_MATERIAL_CTOR_SHADER: Long = 0x3336398L
    const val UNITY_MATERIAL_SET_VECTOR_STR: Long = 0x333A2E0L
    const val UNITY_SHADER_SET_GLOBAL_TEXTURE_STR: Long = 0x3334664L
    const val UNITY_MATERIAL_SET_TEXTURE_STR: Long = 0x3336AA4L
    const val UNITY_GRAPHICS_BLIT_MAT_PASS: Long = 0x332D258L
    const val UNITY_OBJECT_SET_HIDE_FLAGS: Long = 0x336B868L
    const val UNITY_GRAPHICS_COPY_TEXTURE: Long = 0x332C3B0L
    const val PLANAR_REFLECTIONS_UPDATE_PROBE_SETTINGS: Long = 0x18BBFB8L
    const val UNITY_SHADER_PROPERTY_TO_ID: Long = 0x3330490L
    const val UNITY_MATERIAL_SET_TEXTURE_ID: Long = 0x3336A50L
    const val UNITY_MATERIAL_SET_FLOAT_ID: Long = 0x333A1B8L
    const val UNITY_MATERIAL_SET_VECTOR_ID: Long = 0x333A35CL
    const val UNITY_SHADER_SET_GLOBAL_TEX_ID: Long = 0x33346D4L
    const val UNITY_CAMERA_FIRE_ON_PRE_CULL: Long = 0x3320698L
    const val UNITY_CAMERA_FIRE_ON_POST_RENDER: Long = 0x3320770L
    const val UNITY_CMDBUF_BLIT_RTI_MAT_PASS: Long = 0x33838F8L
    const val UNITY_CMDBUF_SET_GLOBAL_TEX_ID: Long = 0x3383ABCL
    const val UNITY_CAMERA_GET_WORLD_TO_CAMERA_MATRIX: Long = 0x331DDB0L
    const val UNITY_GL_GET_GPU_PROJECTION_MATRIX: Long = 0x332DCA4L
    const val UNITY_CMDBUF_SET_GLOBAL_TEX_SUB_ID: Long = 0x3383A60L

    // 照相模式输出分辨率对齐（>100% 直取 superResRT）与去除右上角 ALA MOBILE Logo
    const val REPLAY_UI_HANDLING_START: Long = 0x18D4044L
    const val REPLAY_UI_HANDLING_TAKE_PICTURE: Long = 0x18D4BFCL
    const val REPLAY_UI_HANDLING_MB_MOVENEXT: Long = 0x18D54C4L
    const val UNITY_SCREEN_CAPTURE_AS_TEXTURE: Long = 0x33D42B8L
    const val UNITY_SCREEN_CAPTURE_INTO_RT: Long = 0x33D4330L
    const val NATIVE_GALLERY_SAVE_IMAGE_TEX: Long = 0x2ACE678L
    const val UNITY_GRAPHICS_EXECUTE_CMDBUF: Long = 0x332C01CL
    const val UNITY_CMDBUF_BLIT_TEX_INJECTED: Long = 0x3381578L
    const val UNITY_RT_GET_ACTIVE: Long = 0x335070CL
    const val UNITY_RT_SET_ACTIVE: Long = 0x3350734L
    const val UNITY_RT_GET_TEMPORARY_5: Long = 0x33528C4L
    const val UNITY_RT_RELEASE_TEMPORARY: Long = 0x3350EC8L
    const val UNITY_TEXTURE2D_CTOR_4: Long = 0x334BA38L
    const val UNITY_TEXTURE2D_READ_PIXELS_4: Long = 0x334C668L
    const val UNITY_TEXTURE2D_GET_WRITABLE_DATA: Long = 0x334A8C0L
    const val UNITY_TEXTURE2D_GET_RAW_DATA_SIZE: Long = 0x334A904L
    const val UNITY_GAME_OBJECT_GET_ACTIVE_IN_HIERARCHY: Long = 0x3366878L
    const val UNITY_RECT_TRANSFORM_GET_WORLD_CORNERS: Long = 0x3372C34L
    const val UNITY_UI_IMAGE_GET_SPRITE: Long = 0x341B93CL
    const val UNITY_SPRITE_GET_TEXTURE: Long = 0x3377520L
}
