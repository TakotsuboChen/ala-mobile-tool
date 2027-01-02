package tools.alamobile.mod.offsets

/**
 * IL2CPP method/field offsets for Ala Mobile 8.1.1 (versionCode 200156).
 *
 * Extracted using Il2CppDumper on Ala Mobile 8.1.1 arm64-v8a libil2cpp.so.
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
    const val PADDOCK_VERSION_CODE: Int = 200156

    // ── IRDSCarControllInput ────────────────────────────────────────────────
    const val IRDS_CAR_CONTROLL_INPUT_SET_THROTTLE: Long = 0x1AFE8A4L
    const val IRDS_CAR_CONTROLL_INPUT_SET_BRAKE: Long = 0x1AFE888L
    const val IRDS_CAR_CONTROLL_INPUT_SET_CLUTCH: Long = 0x1AFE8DCL
    const val IRDS_CAR_CONTROLL_INPUT_SHIFT_UP: Long = 0x1B006A0L
    const val IRDS_CAR_CONTROLL_INPUT_SHIFT_DOWN: Long = 0x1B006F4L
    // IRDSCarControllInput.drsToggle —— 玩家按键/屏幕按钮的 DRS 输入入口（仅作导航参考）
    const val IRDS_CAR_CONTROLL_INPUT_DRS_TOGGLE: Long = 0x1B0075CL
    const val IRDS_CAR_CONTROLL_INPUT_FIXED_UPDATE: Long = 0x1AFFFB8L

    // ── 自动 DRS / 主动空力（carModifier）──────────────────────────────────
    const val CAR_MODIFIER_ON_DRS_STATE_CHANGED: Long = 0x17BEC50L
    const val CAR_MODIFIER_MANUAL_DRS_USAGE: Long = 0x17C7394L

    // ── 自锁式超车按键（overtake_hook）─────────────────────────────────────
    const val ODOMETER_HANDLER_TOUCH_PRESS_OTK: Long = 0x1A8F2B4L
    const val ODOMETER_HANDLER_TOUCH_RELEASE_OTK: Long = 0x1A8F2D0L
    const val HYBRID_COMPONENT_DISABLE_OTK: Long = 0x1AB406CL

    // ── 禁止删除下一圈成绩（next_lap_hook）─────────────────────────────────
    const val ODOMETER_HANDLER_INVALIDATE_LAP: Long = 0x1A91034L

    // ── 显示实际赛道边界（track_limits_hook）────────────────────────────────
    // multithreadWheelManager：实时持有全部 TrackMaterial 碰撞体 ID（0x188）与查表方法。
    const val MULTITHREAD_WHEEL_MGR_START: Long = 0x179E1F0L
    const val MULTITHREAD_WHEEL_MGR_FIXED_UPDATE: Long = 0x179ECB0L
    const val MULTITHREAD_WHEEL_MGR_ON_DESTROY: Long = 0x179F508L
    const val MULTITHREAD_WHEEL_MGR_FIND_COLLIDER: Long = 0x179F328L

    // ── 赛道内暂停菜单全模式保留「返回主菜单」（pause_menu_hook）─────────────
    const val PAUSE_HANDLER_START: Long = 0x1AAAF3CL
    const val PAUSE_HANDLER_MAIN_MENU: Long = 0x1AAB294L
    const val PAUSE_HANDLER_TO_MAIN_MENU_BUTTON_FIELD: Long = 0x38L
    const val ODOMETER_HANDLER_TO_MAIN_MENU: Long = 0x1A8E83CL
    const val ODOMETER_HANDLER_CHECK_AND_SAVE_TA: Long = 0x1A84E98L
    const val UNITY_AUDIO_LISTENER_SET_VOLUME: Long = 0x3320C60L

    // ── 解除最大转向角度限制（steer_limit_hook）─────────────────────────────
    const val IRDS_WHEEL_SET_MAX_STEERING_ANGLE: Long = 0x179812CL
    const val IRDS_WHEEL_MAX_STEERING_ANGLE: Long = 0x90L
    const val IRDS_WHEEL_MAX_STEERING_ANGLE_OLD: Long = 0x94L

    // IRDSCarControllInput instance fields
    const val IRDS_CAR_CONTROLL_INPUT_THROTTLE_FIELD: Long = 0x174L // _inputTorque
    const val IRDS_CAR_CONTROLL_INPUT_BRAKE_FIELD: Long = 0x178L    // _brake
    const val IRDS_CAR_CONTROLL_INPUT_ACTUAL_THROTTLE_FIELD: Long = 0x16CL // actualInputTorque
    const val IRDS_CAR_CONTROLL_INPUT_ACTUAL_BRAKE_FIELD: Long = 0x170L    // actualBrake
    const val IRDS_CAR_CONTROLL_INPUT_CLUTCH_FIELD: Long = 0xD0L    // inputClutch

    // IRDSDrivetrain
    const val IRDS_DRIVETRAIN_SET_GEAR: Long = 0x1B066C4L
    const val IRDS_DRIVETRAIN_SHIFT_UP: Long = 0x1B089E8L
    const val IRDS_DRIVETRAIN_SHIFT_DOWN: Long = 0x1B08B6CL
    const val IRDS_DRIVETRAIN_FIXED_UPDATE: Long = 0x1B075ACL
    const val IRDS_DRIVETRAIN_DO_GEAR_SHIFTING: Long = 0x1B07F60L

    // TC / ABS control methods (IRDSCarControllInput)
    const val IRDS_CAR_CONTROLL_INPUT_TRACTION_FILTER: Long = 0x1B00778L
    const val IRDS_CAR_CONTROLL_INPUT_HANDLE_ABS: Long = 0x1B00CECL

    // ABS actual intervention signal: str s0, [x8] inside IRDSWheel::ApplyBrakeSlipCorrection (0x179A68C + 0xD0, x19=IRDSWheel)
    const val IRDS_WHEEL_ROADFORCE_ABS_WRITE: Long = 0x179A75CL
    // 8.1.1+ player ABS switch single source of truth (IRDSWheel.usesABS field removed)
    const val CAR_MODIFIER_GET_PLAYER_USES_ABS: Long = 0x17C91F0L

    // IRDSDrivetrain instance fields
    const val IRDS_DRIVETRAIN_CURRENT_GEAR_FIELD: Long = 0xC0L
    const val IRDS_DRIVETRAIN_THROTTLE_FIELD: Long = 0xB4L
    const val IRDS_DRIVETRAIN_THROTTLE_INPUT_FIELD: Long = 0xB8L
    const val IRDS_DRIVETRAIN_AUTOMATIC_FIELD: Long = 0xBCL

    // IRDSPlayerControls
    const val IRDS_PLAYER_CONTROLS_UPDATE: Long = 0x1B0CE08L

    // BillingManager — 8.1.1 (200156) RVAs from dump.cs.
    const val BILLING_MANAGER_AWAKE: Long = 0x18E7AA8L
    const val BILLING_MANAGER_INITIALIZE_BILLING: Long = 0x18E7C38L
    const val BILLING_MANAGER_ON_OWNED_NONE: Long = 0x18E9144L
    const val BILLING_MANAGER_ON_PURCHASE_FAILED: Long = 0x18E90B8L
    const val BILLING_MANAGER_SET_UNLOCKED: Long = 0x18E9258L
    const val BILLING_MANAGER_GET_INSTANCE: Long = 0x18E7770L
    const val BILLING_MANAGER_ON_ALREADY_OWNED: Long = 0x18E8FCCL

    // BillingManager instance fields
    const val BILLING_MANAGER_IS_UNLOCKED_FIELD: Long = 0x20L
    const val BILLING_MANAGER_HAS_STORE_CONNECTION_FIELD: Long = 0x21L
    const val BILLING_MANAGER_HAS_COMPLETED_OWNERSHIP_CHECK_FIELD: Long = 0x22L

    // Music / Main Menu (handleMusicVolume)
    const val HANDLE_MUSIC_VOLUME_UPDATE: Long = 0x1AEE4A4L
    const val HANDLE_MUSIC_VOLUME_START: Long = 0x1AEE44CL
    // UnityEngine.AudioSource.set_volume(float) — 静音主菜单原版背景音乐
    // ⚠️ 严禁填 TweenVolume.set_volume (0x188AC9C)：handleMusicVolume+0x20 是 AudioSource，
    // 误调 TweenVolume.set_volume 会越界读 +0x80(mSource) 在返回主菜单时触发 SIGSEGV。
    const val AUDIO_SOURCE_SET_VOLUME: Long = 0x3321270L

    // IntroLogoManager
    const val INTRO_LOGO_MANAGER_START: Long = 0x1AFA330L
    // IntroLogoManager.Fade(float from, float to, float duration) — 切主场景黑幕淡出信号
    const val INTRO_LOGO_MANAGER_FADE: Long = 0x1AFA420L
    // UnityEngine.AudioSource.set_volume(float) — 静音开场 introSound
    const val AUDIO_SOURCE_SET_VOLUME_REAL: Long = 0x3321270L

    // ── 计时赛有效圈速监听（lap_hook）──────────────────────────────────────
    const val IRDS_LEVEL_LOAD_VARIABLES_AWAKE: Long = 0x1A26F04L
    const val ODOMETER_HANDLER_HANDLE_SECTORS_TIMES: Long = 0x1A8F9A8L

    // ── 隐藏游戏原生踏板按钮（hide_pedals_hook）─────────────────────────────
    const val IRDS_UI_MOBILE_CONTROLS_GET_INSTANCE: Long = 0x17A4EA4L
    const val UNITY_GAME_OBJECT_SET_ACTIVE: Long = 0x33747D8L
    const val UNITY_GAME_OBJECT_GET_ACTIVE_SELF: Long = 0x337481CL
    const val UNITY_GAME_OBJECT_GET_TRANSFORM: Long = 0x337469CL
    const val UNITY_COMPONENT_GET_GAME_OBJECT: Long = 0x3371394L
    const val UNITY_TRANSFORM_GET_CHILD: Long = 0x33846C4L
    const val UNITY_TRANSFORM_GET_CHILD_COUNT: Long = 0x338405CL
    const val UNITY_OBJECT_GET_NAME: Long = 0x33789C8L

    // ── Unity C# 异常/错误捕手（unity_log_hook）─────────────────────────────
    // UnityEngine.Application.HasLogCallback() & CallLogCallback(string, string, LogType, bool)
    const val UNITY_APPLICATION_HAS_LOG_CALLBACK: Long = 0x3327434L
    const val UNITY_APPLICATION_CALL_LOG_CALLBACK: Long = 0x33274B8L

    // ── 强制全局 120 FPS（fps_unlock_hook）─────────────────────────────────
    // UnityEngine.Application::set_targetFrameRate(int) — ICall thunk (尾部 br x1)
    const val APPLICATION_SET_TARGET_FRAME_RATE: Long = 0x33271ACL

    // ── 涂装系统注入、导出防护与加载加速（livery_hook）───────────────────────
    // 覆盖车身涂装（GetLivery + loadSetLivery）、车手头盔/赛车服（loadCustomHelmet/Suit + PlayerPrefs），
    // 以及自定义/试用涂装活跃时拦截 importExportCustomLiveries.ExportLivery 防止原图导出。
    const val CUSTOMIZED_LIVERIES_GET_LIVERY: Long = 0x18EF834L
    const val SAVE_LOAD_MANAGER_LOAD_SET_LIVERY: Long = 0x191AA94L
    const val SAVE_LOAD_MANAGER_LOAD_CUSTOM_HELMET: Long = 0x191ACA4L
    const val SAVE_LOAD_MANAGER_LOAD_CUSTOM_SUIT: Long = 0x191AD7CL
    const val UNITY_PLAYER_PREFS_GET_INT1: Long = 0x336E564L
    const val UNITY_PLAYER_PREFS_GET_INT2: Long = 0x336E520L
    const val UNITY_PLAYER_PREFS_HAS_KEY: Long = 0x336E808L
    const val IMPORT_EXPORT_CUSTOM_LIVERIES_EXPORT_LIVERY: Long = 0x1AF6328L

    // 实时涂装切换场景刷新 hooks（UnityMain 调度 + 切前台重检 + 车手头盔原型快照）
    const val EVENT_SYSTEM_UPDATE: Long = 0x35A761CL
    const val INPUT_MANAGER_BASE_ON_APPLICATION_FOCUS: Long = 0x2CB3854L
    const val CAR_MODIFIER_START: Long = 0x17C2598L
    const val CAR_MODIFIER_ON_DESTROY: Long = 0x17CAED4L

    // 自定义涂装加载加速 hooks（常驻 GPU 纹理池 + 消除 CPU 软件 ETC2 Compress(true)、全图 GetPixels32 分配、
    // 冗余 ResizeTexture GPU ReadPixels 同步以及原版 TGA 逐字节虚函数循环）
    const val UNITY_TEXTURE2D_COMPRESS: Long = 0x3357458L
    const val UNITY_TEXTURE2D_GET_PIXELS32: Long = 0x3358534L
    const val CUSTOM_LIVERY_SETTER_CHECK_TEAM_COLORS: Long = 0x18F17B4L
    const val SHARED_MATERIALS_MANAGER_ASSIGN_CORRECT_MATERIALS: Long = 0x1AB6ED8L
    const val SHARED_MATERIALS_MANAGER_RESIZE_TEXTURE: Long = 0x1AB80ACL
    const val GLOBAL_VARIABLES_LOAD_TGA_PATH: Long = 0x18F8644L
    const val UNITY_OBJECT_DESTROY_1: Long = 0x3379504L
    const val UNITY_TEXTURE2D_APPLY_2: Long = 0x33598F0L

    // 现实涂装车队/车手元数据与 F1 官方颜色自动应用 + 原厂默认还原 hooks
    const val ANAGRAPHIC_GET_RESOLVED_TEAM: Long = 0x17BB6B8L
    const val LIVERY_COLOR_MANAGER_SET_TEAM_COLORS: Long = 0x180BA54L
    const val CARS_MENU_HANDLER_CHANGE_CAR: Long = 0x17CD87CL
    const val CARS_MENU_HANDLER_REFRESH_CAR_NAME: Long = 0x17CDE9CL
    const val CARS_MENU_HANDLER_SHOW_DRIVERS_IN_SELECTION: Long = 0x17CE22CL
    const val NAME_DISPLAYER_SHOW_NAME_NOW: Long = 0x182437CL
    const val PRERUN_HANDLER_RETRIEVE_CAR_AND_DRIVER_NAME: Long = 0x1AADEE4L
    const val DRIVER_FACE_CUSTOMIZATION_INITIALIZE_DRIVER: Long = 0x17D7E80L
    const val FACE_EDITOR_SUIT_LOADER_START: Long = 0x1AD5D58L
    const val STANDINGS_MANAGER_POPULATE_STANDINGS: Long = 0x1822698L
    const val LOCAL_MULTIPLAYER_SELECT_DRIVER: Long = 0x17AF3F4L

    // ── 游戏内比赛长度新增「1 laps」选项（race_length_hook）─────────────────
    const val SETTINGS_HANDLER_AWAKE: Long = 0x1AB5130L
    const val SETTINGS_HANDLER_LOAD_SETTINGS_TO_MENU: Long = 0x1AB5558L
    const val SETTINGS_HANDLER_ACCEPT_NEW_VALUES: Long = 0x1AB5C0CL
    const val GLOBAL_VARIABLES_GET_RACE_LENGTH_SETTING: Long = 0x18F9440L
    const val STANDINGS_LOGIC_AWAKE: Long = 0x1AA0DF0L
    const val PRERUN_HANDLER_SET_CORRECT_LABEL: Long = 0x1AAB958L
    const val PRERUN_HANDLER_CHECK_FOR_CHANGED_LAPS: Long = 0x1AAF2C0L
    const val TMP_DROPDOWN_GET_OPTIONS: Long = 0x32A9C68L
    const val TMP_DROPDOWN_SET_VALUE: Long = 0x32A9CDCL
    const val TMP_DROPDOWN_REFRESH_SHOWN_VALUE: Long = 0x32A9968L

    // ── 游戏「新安装默认设置」覆写 & 首次 Sign in 弹窗去除（settings_defaults_hook）──
    // 无存档时游戏调用前两个函数灌入 settingsValues 初值；hook 在 orig 后覆写。
    // MenuUIAnimator.ProcessAuthentication 在登录失败且无 PlayerPrefs("firstConn") 时弹
    // "Sign in" 提示；hook 在 status!=0 时先调 firstConnNo 置位 firstConn 再放行 orig。
    const val GLOBAL_VARIABLES_INITIALIZE_SETTINGS_OPENGL: Long = 0x18F8328L
    const val GLOBAL_VARIABLES_INITIALIZE_SETTINGS_VULKAN: Long = 0x18F83D4L
    const val SAVE_LOAD_MANAGER_LOAD_PLAYER_SETTINGS: Long = 0x1918D58L
    const val CONTROL_ADJUST_HANDLER_START: Long = 0x19139E8L
    const val CONTROL_ADJUST_HANDLER_ANDROID_USES_GYRO: Long = 0x19151A8L
    const val CONTROL_ADJUST_ANDROID_GYRO_OPTION_FIELD: Long = 0x120L
    const val MENU_UI_ANIMATOR_PROCESS_AUTHENTICATION: Long = 0x1A99A40L
    const val MENU_UI_ANIMATOR_FIRST_CONN_NO: Long = 0x1A99900L

    // ── 渲染分辨率覆盖（res_hook）与抗锯齿覆盖（aa_hook）────────────────────
    // 8.1.1 (200156) 实证：50%..100% Backbuffer 覆盖 + 101%..200% 超采 RT +
    // 照相模式超清对齐与去 Logo + DirectTAA / SMAA / MSAA 抗锯齿覆盖。
    const val GLOBAL_VARIABLES_APPLY_CHOSEN_RESOLUTION: Long = 0x18F8478L
    const val UNITY_SCREEN_GET_WIDTH: Long = 0x3338784L
    const val UNITY_SCREEN_GET_HEIGHT: Long = 0x33387ACL
    const val UNITY_SCREEN_SET_RESOLUTION: Long = 0x3338BA0L
    const val UNITY_DISPLAY_GET_MAIN: Long = 0x33381E0L
    const val UNITY_DISPLAY_GET_SYSTEM_WIDTH: Long = 0x3337E5CL
    const val UNITY_DISPLAY_GET_SYSTEM_HEIGHT: Long = 0x3337F44L
    const val UNITY_SYSINFO_MAX_TEX_SIZE: Long = 0x337E390L
    const val UNITY_SYSINFO_GFX_TYPE: Long = 0x337D940L
    const val UNITY_SYSINFO_SUPPORTS_RT_FMT: Long = 0x337E170L
    const val QUALITY_SETTINGS_SET_QUALITY_LEVEL_1: Long = 0x333C844L
    const val QUALITY_SETTINGS_SET_QUALITY_LEVEL_2: Long = 0x333C884L
    const val QUALITY_SETTINGS_GET_ANTI_ALIASING: Long = 0x333CB5CL
    const val QUALITY_SETTINGS_SET_ANTI_ALIASING: Long = 0x333CB84L
    const val BEAUTIFY_ON_RENDER_IMAGE: Long = 0x1A096B0L
    const val BEAUTIFY_UPDATE_MATERIAL_PROPS: Long = 0x1A04B74L
    const val BEAUTIFY_UPDATE_SHARPEN_PARAMS: Long = 0x1A07460L
    const val UNITY_GRAPHICS_BLIT_2: Long = 0x333A714L
    const val UNITY_GRAPHICS_BLIT_MAT: Long = 0x333A838L
    const val UNITY_CAMERA_GET_MAIN: Long = 0x332C46CL
    const val UNITY_CAMERA_GET_TARGET_TEXTURE: Long = 0x332AEE4L
    const val UNITY_CAMERA_SET_TARGET_TEXTURE: Long = 0x332AF20L
    const val UNITY_CAMERA_GET_DEPTH: Long = 0x33295E0L
    const val UNITY_CAMERA_SET_DEPTH: Long = 0x332961CL
    const val UNITY_CAMERA_SET_CULLING_MASK: Long = 0x3329808L
    const val UNITY_CAMERA_GET_CLEAR_FLAGS: Long = 0x3329F50L
    const val UNITY_CAMERA_SET_CLEAR_FLAGS: Long = 0x3329F8CL
    const val UNITY_CAMERA_GET_ALL_CAMERAS_COUNT: Long = 0x332CCFCL
    const val UNITY_CAMERA_GET_ALL_CAMERAS: Long = 0x332CD24L
    const val UNITY_CAMERA_SET_BACKGROUND_COLOR: Long = 0x3329EB8L
    const val UNITY_CAMERA_SET_OCCLUSION_CULLING: Long = 0x3329C64L
    const val UNITY_CAMERA_GET_ALLOW_HDR: Long = 0x3329064L
    const val UNITY_CAMERA_SET_ALLOW_HDR: Long = 0x33290A0L
    const val UNITY_CAMERA_GET_ALLOW_MSAA: Long = 0x33290E4L
    const val UNITY_CAMERA_SET_ALLOW_MSAA: Long = 0x3329120L
    const val UNITY_CAMERA_GET_DEPTH_TEXTURE_MODE: Long = 0x3329FD0L
    const val UNITY_CAMERA_SET_DEPTH_TEXTURE_MODE: Long = 0x332A00CL
    const val UNITY_CAMERA_ADD_COMMAND_BUFFER: Long = 0x332D764L
    const val UNITY_CAMERA_REMOVE_COMMAND_BUFFER: Long = 0x332D9DCL
    const val UNITY_GAME_OBJECT_CTOR_NAME: Long = 0x3374BBCL
    const val UNITY_GAME_OBJECT_GET_COMPONENT_TYPE: Long = 0x3371448L
    const val UNITY_GAME_OBJECT_ADD_COMPONENT_TYPE: Long = 0x33744C0L
    const val UNITY_BEHAVIOUR_GET_ENABLED: Long = 0x3370828L
    const val UNITY_BEHAVIOUR_SET_ENABLED: Long = 0x3370864L
    const val UNITY_BEHAVIOUR_GET_IS_ACTIVE_AND_ENABLED: Long = 0x33708A8L
    const val UNITY_OBJECT_DONT_DESTROY_ON_LOAD: Long = 0x33797D0L
    const val UNITY_RT_CTOR_5: Long = 0x335FD50L
    const val UNITY_RT_CREATE: Long = 0x335EB50L
    const val UNITY_RT_IS_CREATED: Long = 0x335EBC8L
    const val UNITY_RT_RELEASE: Long = 0x335EB8CL
    const val UNITY_RT_SET_AA: Long = 0x335E434L
    const val UNITY_RT_SET_USE_MIPMAP: Long = 0x335DE1CL
    const val UNITY_RT_SET_AUTO_GENERATE_MIPS: Long = 0x335E334L
    const val UNITY_TEXTURE_GET_MIPMAP_COUNT: Long = 0x3356724L
    const val UNITY_TEXTURE_GET_FILTER_MODE: Long = 0x3356A2CL
    const val UNITY_TEXTURE_SET_FILTER_MODE: Long = 0x3356A68L
    const val UNITY_TEXTURE_SET_WRAP_MODE: Long = 0x33569E8L
    const val UNITY_TEXTURE_GET_ANISO_LEVEL: Long = 0x3356AACL
    const val UNITY_TEXTURE_SET_ANISO_LEVEL: Long = 0x3356AE8L
    const val UNITY_CMDBUF_CTOR: Long = 0x3390CE4L
    const val UNITY_CMDBUF_CLEAR: Long = 0x338F1D0L
    const val UNITY_CMDBUF_BLIT_RTI: Long = 0x33917E4L
    const val UNITY_CMDBUF_RELEASE: Long = 0x3390D2CL
    const val UNITY_RTI_CTOR_BUILTIN: Long = 0x338E37CL
    const val UNITY_RTI_CTOR_TEX: Long = 0x338E3E8L

    // 抗锯齿覆盖（aa_hook）专有偏移
    const val PPV2_LAYER_INIT: Long = 0x32597C0L
    const val PPV2_LAYER_RESET_HISTORY: Long = 0x325DFECL
    const val UNITY_RESOURCES_FIND_OBJECTS_OF_TYPE_ALL: Long = 0x336F4B4L
    const val UNITY_RESOURCES_LOAD_TYPE: Long = 0x336EF80L
    const val UNITY_RENDERER_GET_MV_MODE: Long = 0x333E3F8L
    const val UNITY_RENDERER_SET_MV_MODE: Long = 0x333E434L
    const val UNITY_ASSET_BUNDLE_LOAD_FROM_FILE_ASYNC: Long = 0x331F038L
    const val UNITY_AB_CREATE_REQ_GET_ASSET_BUNDLE: Long = 0x331F640L
    const val UNITY_ASSET_BUNDLE_LOAD_ASSET_ASYNC: Long = 0x331F0C4L
    const val UNITY_AB_REQ_GET_ASSET: Long = 0x331F6C0L
    const val UNITY_CAMERA_SET_USE_JITTERED_TRANSPARENT: Long = 0x332B650L
    const val UNITY_SHADER_GET_IS_SUPPORTED: Long = 0x333FBDCL
    const val UNITY_COMPONENT_GET_TRANSFORM: Long = 0x3371358L
    const val UNITY_TRANSFORM_GET_ROOT: Long = 0x3383FE4L
    const val UNITY_MATERIAL_HAS_PROPERTY_STR: Long = 0x33444BCL
    const val UNITY_MATERIAL_GET_FLOAT_STR: Long = 0x33485D0L
    const val UNITY_MATERIAL_SET_FLOAT_STR: Long = 0x3347678L
    const val BEAUTIFY_ON_PRE_CULL: Long = 0x1A074E8L
    const val BEAUTIFY_ON_POST_RENDER: Long = 0x1A0D9E4L
    const val UNITY_CAMERA_GET_PROJECTION_MATRIX: Long = 0x332B3A4L
    const val UNITY_CAMERA_SET_PROJECTION_MATRIX: Long = 0x332B454L
    const val UNITY_CAMERA_SET_NON_JITTERED_PROJ: Long = 0x332B58CL
    const val UNITY_CAMERA_RESET_PROJECTION_MATRIX: Long = 0x332B780L
    const val UNITY_CAMERA_GET_PIXEL_WIDTH: Long = 0x332ADF4L
    const val UNITY_CAMERA_GET_PIXEL_HEIGHT: Long = 0x332AE30L
    const val UNITY_CAMERA_GET_ORTHOGRAPHIC: Long = 0x33292ECL
    const val UNITY_RT_GET_WIDTH: Long = 0x335DB54L
    const val UNITY_RT_GET_HEIGHT: Long = 0x335DBD4L
    const val UNITY_RT_GET_FORMAT: Long = 0x335DF9CL
    const val UNITY_MATERIAL_CTOR_SHADER: Long = 0x33438D8L
    const val UNITY_MATERIAL_SET_VECTOR_STR: Long = 0x3347820L
    const val UNITY_SHADER_SET_GLOBAL_TEXTURE_STR: Long = 0x3341BA4L
    const val UNITY_MATERIAL_SET_TEXTURE_STR: Long = 0x3343FE4L
    const val UNITY_GRAPHICS_BLIT_MAT_PASS: Long = 0x333A798L
    const val UNITY_OBJECT_SET_HIDE_FLAGS: Long = 0x3379848L
    const val UNITY_GRAPHICS_COPY_TEXTURE: Long = 0x33398F0L
    const val PLANAR_REFLECTIONS_UPDATE_PROBE_SETTINGS: Long = 0x18C2538L
    const val UNITY_SHADER_PROPERTY_TO_ID: Long = 0x333D9D0L
    const val UNITY_MATERIAL_SET_TEXTURE_ID: Long = 0x3343F90L
    const val UNITY_MATERIAL_SET_FLOAT_ID: Long = 0x33476F8L
    const val UNITY_MATERIAL_SET_VECTOR_ID: Long = 0x334789CL
    const val UNITY_SHADER_SET_GLOBAL_TEX_ID: Long = 0x3341C14L
    const val UNITY_CAMERA_FIRE_ON_PRE_CULL: Long = 0x332DB54L
    const val UNITY_CAMERA_FIRE_ON_POST_RENDER: Long = 0x332DC2CL
    const val UNITY_CMDBUF_BLIT_RTI_MAT_PASS: Long = 0x3391900L
    const val UNITY_CMDBUF_SET_GLOBAL_TEX_ID: Long = 0x3391AC4L
    const val UNITY_CAMERA_GET_WORLD_TO_CAMERA_MATRIX: Long = 0x332B26CL
    const val UNITY_GL_GET_GPU_PROJECTION_MATRIX: Long = 0x333B1E4L
    const val UNITY_CMDBUF_SET_GLOBAL_TEX_SUB_ID: Long = 0x3391A68L

    // 照相模式输出分辨率对齐（>100% 直取 superResRT）与去除右上角 ALA MOBILE Logo
    const val REPLAY_UI_HANDLING_START: Long = 0x18DA610L
    const val REPLAY_UI_HANDLING_TAKE_PICTURE: Long = 0x18DB1C8L
    const val REPLAY_UI_HANDLING_MB_MOVENEXT: Long = 0x18DBA90L
    const val UNITY_SCREEN_CAPTURE_AS_TEXTURE: Long = 0x33E22C0L
    const val UNITY_SCREEN_CAPTURE_INTO_RT: Long = 0x33E2338L
    const val NATIVE_GALLERY_SAVE_IMAGE_TEX: Long = 0x2ADBB34L
    const val UNITY_GRAPHICS_EXECUTE_CMDBUF: Long = 0x333955CL
    const val UNITY_CMDBUF_BLIT_TEX_INJECTED: Long = 0x338F580L
    const val UNITY_RT_GET_ACTIVE: Long = 0x335E6D8L
    const val UNITY_RT_SET_ACTIVE: Long = 0x335E700L
    const val UNITY_RT_GET_TEMPORARY_5: Long = 0x3360890L
    const val UNITY_RT_RELEASE_TEMPORARY: Long = 0x335EE94L
    const val UNITY_TEXTURE2D_CTOR_4: Long = 0x3358F78L
    const val UNITY_TEXTURE2D_READ_PIXELS_4: Long = 0x3359BA8L
    const val UNITY_TEXTURE2D_GET_WRITABLE_DATA: Long = 0x3357E00L
    const val UNITY_TEXTURE2D_GET_RAW_DATA_SIZE: Long = 0x3357E44L
    const val UNITY_GAME_OBJECT_GET_ACTIVE_IN_HIERARCHY: Long = 0x3374858L
    const val UNITY_RECT_TRANSFORM_GET_WORLD_CORNERS: Long = 0x3380C3CL
    const val UNITY_UI_IMAGE_GET_SPRITE: Long = 0x3429944L
    const val UNITY_SPRITE_GET_TEXTURE: Long = 0x3385528L
}
