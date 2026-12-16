package tools.alamobile.mod.offsets

/**
 * IL2CPP method/field offsets for Ala Mobile 8.1.0 Beta 2 (versionCode 200153).
 *
 * Extracted using Il2CppDumper on Ala Mobile 8.1.0 Beta 2 arm64-v8a libil2cpp.so.
 *
 * Method offsets are the *RVA* values from Il2CppDumper (relative virtual
 * addresses in libil2cpp.so). `dl_iterate_phdr` returns the ELF base address,
 * which corresponds to RVA 0, so we must use RVA here, not the file offset.
 *
 * Migration from 8.1.0 (200151) to 8.1.0 Beta 2 (200153):
 * - Kept `PADDOCK_VERSION_CODE = 200151` so Beta 2 laps stay in the existing `8.1.0` season.
 * - `carModifier.drsAlertPlayedThisZone` shifted `0x4AC -> 0x4E4` (updated in `drs_hook.c`).
 * - Removed `GameDatabase.RegisterTrackDLC` & `Application.CanStreamedLevelBeLoaded`
 *   (Beta 2 removed `CanStreamedLevelBeLoaded` and fixed the DLC restart race natively via
 *   `loaderHandler.IsBuiltInScene`).
 * - `BILLING_MANAGER_*` method RVAs re-resolved for `200153` (TypeDefIndex `1000`); the
 *   200151 addresses would crash if hooked, so they are never reused.
 */
object OffsetTable {

    // ── 版本标识（非 RVA）──
    // 当前适配的游戏 versionCode。VersionGate 是版本门禁的单一事实源，
    // 此处是围场上传/版本榜过滤键的引用副本（PaddockUploader version_code，Beta 2 仍沿用 8.1.0 赛季）。
    const val PADDOCK_VERSION_CODE: Int = 200151

    // ── IRDSCarControllInput (TypeDefIndex: 361) ────────────────────────────
    const val IRDS_CAR_CONTROLL_INPUT_SET_THROTTLE: Long = 0x1AF155CL
    const val IRDS_CAR_CONTROLL_INPUT_SET_BRAKE: Long = 0x1AF1540L
    const val IRDS_CAR_CONTROLL_INPUT_SET_CLUTCH: Long = 0x1AF1594L
    const val IRDS_CAR_CONTROLL_INPUT_SHIFT_UP: Long = 0x1AF3358L
    const val IRDS_CAR_CONTROLL_INPUT_SHIFT_DOWN: Long = 0x1AF33ACL
    // IRDSCarControllInput.drsToggle —— 玩家按键/屏幕按钮的 DRS 输入入口（仅作导航参考）
    const val IRDS_CAR_CONTROLL_INPUT_DRS_TOGGLE: Long = 0x1AF3414L
    const val IRDS_CAR_CONTROLL_INPUT_FIXED_UPDATE: Long = 0x1AF2C70L

    // ── 自动 DRS / 主动空力（carModifier）──────────────────────────────────
    const val CAR_MODIFIER_ON_DRS_STATE_CHANGED: Long = 0x17B9C54L
    const val CAR_MODIFIER_MANUAL_DRS_USAGE: Long = 0x17C2340L

    // ── 自锁式超车按键（overtake_hook）─────────────────────────────────────
    const val ODOMETER_HANDLER_TOUCH_PRESS_OTK: Long = 0x1A8239CL
    const val ODOMETER_HANDLER_TOUCH_RELEASE_OTK: Long = 0x1A823B8L
    const val HYBRID_COMPONENT_DISABLE_OTK: Long = 0x1AA6FE8L

    // ── 禁止删除下一圈成绩（next_lap_hook）─────────────────────────────────
    const val ODOMETER_HANDLER_INVALIDATE_LAP: Long = 0x1A8411CL

    // ── 解除最大转向角度限制（steer_limit_hook）─────────────────────────────
    const val IRDS_WHEEL_SET_MAX_STEERING_ANGLE: Long = 0x17930E4L
    const val IRDS_WHEEL_MAX_STEERING_ANGLE: Long = 0x90L
    const val IRDS_WHEEL_MAX_STEERING_ANGLE_OLD: Long = 0x94L

    // IRDSCarControllInput instance fields (TypeDefIndex: 361)
    const val IRDS_CAR_CONTROLL_INPUT_THROTTLE_FIELD: Long = 0x174L // _inputTorque
    const val IRDS_CAR_CONTROLL_INPUT_BRAKE_FIELD: Long = 0x178L    // _brake
    const val IRDS_CAR_CONTROLL_INPUT_ACTUAL_THROTTLE_FIELD: Long = 0x16CL // actualInputTorque
    const val IRDS_CAR_CONTROLL_INPUT_ACTUAL_BRAKE_FIELD: Long = 0x170L    // actualBrake
    const val IRDS_CAR_CONTROLL_INPUT_CLUTCH_FIELD: Long = 0xD0L    // inputClutch

    // IRDSDrivetrain (TypeDefIndex: 370)
    const val IRDS_DRIVETRAIN_SET_GEAR: Long = 0x1AF937CL
    const val IRDS_DRIVETRAIN_SHIFT_UP: Long = 0x1AFB614L
    const val IRDS_DRIVETRAIN_SHIFT_DOWN: Long = 0x1AFB798L
    const val IRDS_DRIVETRAIN_FIXED_UPDATE: Long = 0x1AFA220L
    const val IRDS_DRIVETRAIN_DO_GEAR_SHIFTING: Long = 0x1AFAB8CL

    // TC / ABS control methods (IRDSCarControllInput)
    const val IRDS_CAR_CONTROLL_INPUT_TRACTION_FILTER: Long = 0x1AF3430L
    const val IRDS_CAR_CONTROLL_INPUT_HANDLE_ABS: Long = 0x1AF39A4L

    // ABS actual intervention signal: str s0, [x19, #0x3EC] inside IRDSWheel::RoadForce (0x1795794 + 0x480)
    const val IRDS_WHEEL_ROADFORCE_ABS_WRITE: Long = 0x1795C14L

    // IRDSDrivetrain instance fields
    const val IRDS_DRIVETRAIN_CURRENT_GEAR_FIELD: Long = 0xC0L
    const val IRDS_DRIVETRAIN_THROTTLE_FIELD: Long = 0xB4L
    const val IRDS_DRIVETRAIN_THROTTLE_INPUT_FIELD: Long = 0xB8L
    const val IRDS_DRIVETRAIN_AUTOMATIC_FIELD: Long = 0xBCL

    // IRDSPlayerControls (TypeDefIndex: 377)
    const val IRDS_PLAYER_CONTROLS_UPDATE: Long = 0x1AFF6BCL

    // BillingManager (TypeDefIndex: 1000) — 8.1.0 Beta 2 (200153) RVAs from dump.cs.
    const val BILLING_MANAGER_AWAKE: Long = 0x18E0E20L
    const val BILLING_MANAGER_INITIALIZE_BILLING: Long = 0x18E0FB0L
    const val BILLING_MANAGER_ON_OWNED_NONE: Long = 0x18E24BCL
    const val BILLING_MANAGER_ON_PURCHASE_FAILED: Long = 0x18E2430L
    const val BILLING_MANAGER_SET_UNLOCKED: Long = 0x18E25D0L
    const val BILLING_MANAGER_GET_INSTANCE: Long = 0x18E0AE8L
    const val BILLING_MANAGER_ON_ALREADY_OWNED: Long = 0x18E2344L

    // BillingManager instance fields
    const val BILLING_MANAGER_IS_UNLOCKED_FIELD: Long = 0x20L
    const val BILLING_MANAGER_HAS_STORE_CONNECTION_FIELD: Long = 0x21L
    const val BILLING_MANAGER_HAS_COMPLETED_OWNERSHIP_CHECK_FIELD: Long = 0x22L

    // Music / Main Menu (handleMusicVolume)
    const val HANDLE_MUSIC_VOLUME_UPDATE: Long = 0x1AE140CL
    const val HANDLE_MUSIC_VOLUME_START: Long = 0x1AE13B4L
    // TweenVolume.set_volume(float) — 主菜单音乐淡入淡出
    const val AUDIO_SOURCE_SET_VOLUME: Long = 0x188A624L

    // IntroLogoManager (TypeDefIndex: 346)
    const val INTRO_LOGO_MANAGER_START: Long = 0x1AED298L
    // UnityEngine.AudioSource.set_volume(float) — 静音开场 introSound
    const val AUDIO_SOURCE_SET_VOLUME_REAL: Long = 0x3312434L

    // ── 修复 DLC 更新检查超时卡加载（dlc_guard_hook）───────────────────────
    // 8.1.0 Beta 2 仍保留 Addressables 同步子协程，且 settings.json 将 m_CatalogRequestsTimeout
    // 设为 0（内联写入 AddressablesImpl+0x20）；所有 Addressables 网络请求经
    // WebRequestQueue.QueueRequest 入队。同时保留 LoadSequence.MoveNext state 8/9 守卫。
    // 原 8.1.0 (200151) DLC 赛道暂停重开闪退修复已在 Beta 2 (200153) 由游戏通过
    // loaderHandler.IsBuiltInScene 原生修复并移除 CanStreamedLevelBeLoaded。
    const val INTRO_LOGO_MANAGER_LOAD_SEQUENCE_MOVE_NEXT: Long = 0x1AED788L
    const val ADDRESSABLES_SET_CATALOG_REQUESTS_TIMEOUT: Long = 0x31CD494L
    const val WEB_REQUEST_QUEUE_QUEUE_REQUEST: Long = 0x3261908L
    const val UNITY_WEB_REQUEST_GET_URL: Long = 0x35A53F4L
    const val UNITY_WEB_REQUEST_SET_TIMEOUT: Long = 0x35A59ACL

    // ── 计时赛有效圈速监听（lap_hook）──────────────────────────────────────
    const val IRDS_LEVEL_LOAD_VARIABLES_AWAKE: Long = 0x1A1A4E4L
    const val ODOMETER_HANDLER_HANDLE_SECTORS_TIMES: Long = 0x1A82A90L

    // ── 隐藏游戏原生踏板按钮（hide_pedals_hook）─────────────────────────────
    const val IRDS_UI_MOBILE_CONTROLS_GET_INSTANCE: Long = 0x179FEA8L
    const val UNITY_GAME_OBJECT_SET_ACTIVE: Long = 0x3364E78L
    const val UNITY_GAME_OBJECT_GET_ACTIVE_SELF: Long = 0x3364EBCL
    const val UNITY_GAME_OBJECT_GET_TRANSFORM: Long = 0x3364D3CL
    const val UNITY_COMPONENT_GET_GAME_OBJECT: Long = 0x3361A34L
    const val UNITY_TRANSFORM_GET_CHILD: Long = 0x3374D3CL
    const val UNITY_TRANSFORM_GET_CHILD_COUNT: Long = 0x33746D4L
    const val UNITY_OBJECT_GET_NAME: Long = 0x3369068L

    // ── 强制全局 120 FPS（fps_unlock_hook）─────────────────────────────────
    // UnityEngine.Application::set_targetFrameRate(int) — ICall thunk (尾部 br x1)
    const val APPLICATION_SET_TARGET_FRAME_RATE: Long = 0x3318370L

    // ── 隐藏/显示游戏内 UI 与 HUD & 隐藏态双指变焦（hud_hide_hook）────────────
    // odometerHandler 生命周期 + SafePanel/cameraMain/arrowsParent 字段，以及 GameObject Get/AddComponent(Type)。
    // 每次切换仅在三连击后下一帧 Update 执行，通过 CanvasGroup 实现零轮询隐藏与触摸穿透；
    // 隐藏态双指变焦采用 Logic Scope 包裹主相机 FOV 更新函数，保持原生 3D 渲染精度。
    const val ODOMETER_HANDLER_AWAKE: Long = 0x1A7282CL
    const val ODOMETER_HANDLER_UPDATE: Long = 0x1A7B36CL
    const val ODOMETER_HANDLER_ON_DESTROY: Long = 0x1A793F4L
    const val ODOMETER_HANDLER_SAFE_PANEL_RACE_FIELD: Long = 0x168L
    const val ODOMETER_HANDLER_CAMERA_MAIN_FIELD: Long = 0x280L
    const val ODOMETER_HANDLER_ARROWS_PARENT_FIELD: Long = 0x3C8L
    const val UNITY_GAME_OBJECT_GET_COMPONENT_TYPE: Long = 0x3361AE8L
    const val UNITY_GAME_OBJECT_ADD_COMPONENT_TYPE: Long = 0x3364B60L
    const val IRDS_CAR_CAMERA_LATE_UPDATE_CALL: Long = 0x1A60900L
    const val IRDS_CAR_CAMERA_SET_BOX_CAM: Long = 0x1A5DE60L
    const val IRDS_CAR_CAMERA_CHANGE_VIEW: Long = 0x1A62260L
    const val IRDS_CAR_CAMERA_MY_CAMERA_FIELD: Long = 0x1B0L
    const val IRDS_REPLAY_SYSTEM_TV_SYSTEM_HANDLING: Long = 0x1A11DE0L
    const val CINEMACHINE_BRAIN_PUSH_STATE: Long = 0x1B22474L

    // ── 涂装系统注入与导出防护（livery_hook）────────────────────────────────
    // 覆盖车身涂装（GetLivery + loadSetLivery）、车手头盔/赛车服（loadCustomHelmet/Suit + PlayerPrefs），
    // 以及自定义/试用涂装活跃时拦截 importExportCustomLiveries.ExportLivery 防止原图导出。
    const val CUSTOMIZED_LIVERIES_GET_LIVERY: Long = 0x18E8BACL
    const val SAVE_LOAD_MANAGER_LOAD_SET_LIVERY: Long = 0x1912AECL
    const val SAVE_LOAD_MANAGER_LOAD_CUSTOM_HELMET: Long = 0x1912CFCL
    const val SAVE_LOAD_MANAGER_LOAD_CUSTOM_SUIT: Long = 0x1912DD4L
    const val UNITY_PLAYER_PREFS_GET_INT1: Long = 0x335EC04L
    const val UNITY_PLAYER_PREFS_GET_INT2: Long = 0x335EBC0L
    const val UNITY_PLAYER_PREFS_HAS_KEY: Long = 0x335EEA8L
    const val IMPORT_EXPORT_CUSTOM_LIVERIES_EXPORT_LIVERY: Long = 0x1AE9290L

    // 实时涂装切换场景刷新 hooks（UnityMain 调度 + 切前台重检 + 车手头盔原型快照）
    const val EVENT_SYSTEM_UPDATE: Long = 0x3597C94L
    const val INPUT_MANAGER_BASE_ON_APPLICATION_FOCUS: Long = 0x2CA4A18L
    const val CAR_MODIFIER_START: Long = 0x17BD59CL
    const val CAR_MODIFIER_ON_DESTROY: Long = 0x17C5E3CL

    // ── 真实 F1 引擎声浪系统（engine_sound_hook）─────────────────────────────
    // EngineCreator / EngineAudio / IRDSDrivetrain 实时遥测与 48kHz 音频合成钩子，
    // 兼顾 2023/2026 各车队动力单元差异、涡轮泄压、直齿变速箱啸叫与 MGU-K 充放电。
    const val ENGINE_CREATOR_ON_AUDIO_FILTER_READ: Long = 0x194DAC4L
    const val ENGINE_CREATOR_UPDATE_PARAMETERS: Long = 0x194D450L
    const val ENGINE_AUDIO_UPDATE: Long = 0x1A887F4L
    const val ENGINE_AUDIO_STOP_SOUND: Long = 0x1A88720L
    const val ENGINE_AUDIO_ON_DESTROY: Long = 0x1A88E50L
    const val ENGINE_AUDIO_SET_SOUND_LEVELS: Long = 0x1A88DCCL
    const val ENGINE_AUDIO_ON_CAM_CHANGED: Long = 0x1A87EE4L
    const val IRDS_DRIVETRAIN_COMPUTE_ERS_TORQUE: Long = 0x1AFA09CL
    const val IRDS_SOUND_CONTROLLER_GEAR_SHIFT_UPDATE: Long = 0x17906D8L
    const val IRDS_SOUND_CONTROLLER_WIND_SOUND_UPDATE: Long = 0x1790C3CL
    const val UNITY_RIGIDBODY_GET_VELOCITY: Long = 0x33C8928L
    const val UNITY_TIME_GET_TIME_SCALE: Long = 0x336EE68L
    const val UNITY_AUDIO_LISTENER_GET_PAUSE: Long = 0x3311E5CL
    const val UNITY_BEHAVIOUR_GET_ENABLED: Long = 0x3360EC8L
    const val UNITY_BEHAVIOUR_SET_ENABLED: Long = 0x3360F04L
    const val UNITY_AUDIO_SOURCE_PLAY: Long = 0x3312710L
    const val UNITY_AUDIO_SOURCE_GET_IS_PLAYING: Long = 0x3312AA4L
    const val UNITY_AUDIO_SOURCE_SET_SPATIAL_BLEND: Long = 0x3312DA4L
    const val UNITY_AUDIO_SOURCE_SET_SPATIALIZE: Long = 0x3313170L
    const val UNITY_AUDIO_SOURCE_SET_BYPASS_EFFECTS: Long = 0x3313390L
    const val UNITY_AUDIO_SOURCE_SET_BYPASS_LISTENER_EFFECTS: Long = 0x3313410L
    const val UNITY_AUDIO_SOURCE_SET_BYPASS_REVERB_ZONES: Long = 0x3313490L
    const val UNITY_AUDIO_SOURCE_SET_DOPPLER_LEVEL: Long = 0x3313510L
    const val UNITY_AUDIO_SOURCE_SET_MIN_DISTANCE: Long = 0x3313720L
    const val UNITY_AUDIO_SOURCE_SET_MAX_DISTANCE: Long = 0x33137A8L
    const val UNITY_AUDIO_SOURCE_SET_ROLLOFF_MODE: Long = 0x3313830L
}
