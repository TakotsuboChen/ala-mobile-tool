package tools.alamobile.mod.offsets

/**
 * IL2CPP method/field offsets for Ala Mobile 8.1.0 (versionCode 200151).
 *
 * Extracted using Il2CppDumper on Ala Mobile 8.1.0 arm64-v8a libil2cpp.so.
 *
 * Method offsets are the *RVA* values from Il2CppDumper (relative virtual
 * addresses in libil2cpp.so). `dl_iterate_phdr` returns the ELF base address,
 * which corresponds to RVA 0, so we must use RVA here, not the file offset.
 *
 * Migration from 8.0.6 (200150):
 * - All RVAs shifted across Assembly-CSharp & UnityEngine / Addressables regions.
 * - `IRDSUIMobileControls.getInstance()` renamed to `get_Instance()`.
 * - Added Addressables `CatalogRequestsTimeout` & `WebRequestQueue.QueueRequest`
 *   hooks for 8.1.0 DLC stuck guard (`dlc_guard_hook.c`).
 * - Instance field shifts in `odometerHandler`, `carModifier`, `CarsDLCManager`,
 *   `GlobalVariables`; `IRDSCarControllInput`, `IRDSDrivetrain`, `IRDSWheel`,
 *   `BillingManager`, `HybridComponent` core fields verified unchanged.
 */
object OffsetTable {

    // ── 版本标识（非 RVA）──
    // 当前适配的游戏 versionCode。VersionGate 是版本门禁的单一事实源，
    // 此处是围场上传/版本榜过滤键的引用副本（PaddockUploader version_code）。
    const val PADDOCK_VERSION_CODE: Int = 200151

    // ── IRDSCarControllInput (TypeDefIndex: 361) ────────────────────────────
    const val IRDS_CAR_CONTROLL_INPUT_SET_THROTTLE: Long = 0x1ADAB58L
    const val IRDS_CAR_CONTROLL_INPUT_SET_BRAKE: Long = 0x1ADAB3CL
    const val IRDS_CAR_CONTROLL_INPUT_SET_CLUTCH: Long = 0x1ADAB90L
    const val IRDS_CAR_CONTROLL_INPUT_SHIFT_UP: Long = 0x1ADC954L
    const val IRDS_CAR_CONTROLL_INPUT_SHIFT_DOWN: Long = 0x1ADC9A8L
    // IRDSCarControllInput.drsToggle —— 玩家按键/屏幕按钮的 DRS 输入入口（仅作导航参考）
    const val IRDS_CAR_CONTROLL_INPUT_DRS_TOGGLE: Long = 0x1ADCA10L
    const val IRDS_CAR_CONTROLL_INPUT_FIXED_UPDATE: Long = 0x1ADC26CL

    // ── 自动 DRS / 主动空力（carModifier）──────────────────────────────────
    const val CAR_MODIFIER_ON_DRS_STATE_CHANGED: Long = 0x17A3244L
    const val CAR_MODIFIER_MANUAL_DRS_USAGE: Long = 0x17AB908L

    // ── 自锁式超车按键（overtake_hook）─────────────────────────────────────
    const val ODOMETER_HANDLER_TOUCH_PRESS_OTK: Long = 0x1A68EBCL
    const val ODOMETER_HANDLER_TOUCH_RELEASE_OTK: Long = 0x1A68ED8L
    const val HYBRID_COMPONENT_DISABLE_OTK: Long = 0x1A8D9D8L

    // ── 禁止删除下一圈成绩（next_lap_hook）─────────────────────────────────
    const val ODOMETER_HANDLER_INVALIDATE_LAP: Long = 0x1A6AC3CL

    // ── 解除最大转向角度限制（steer_limit_hook）─────────────────────────────
    const val IRDS_WHEEL_SET_MAX_STEERING_ANGLE: Long = 0x177C6B8L
    const val IRDS_WHEEL_MAX_STEERING_ANGLE: Long = 0x90L
    const val IRDS_WHEEL_MAX_STEERING_ANGLE_OLD: Long = 0x94L

    // IRDSCarControllInput instance fields (TypeDefIndex: 361)
    const val IRDS_CAR_CONTROLL_INPUT_THROTTLE_FIELD: Long = 0x174L // _inputTorque
    const val IRDS_CAR_CONTROLL_INPUT_BRAKE_FIELD: Long = 0x178L    // _brake
    const val IRDS_CAR_CONTROLL_INPUT_ACTUAL_THROTTLE_FIELD: Long = 0x16CL // actualInputTorque
    const val IRDS_CAR_CONTROLL_INPUT_ACTUAL_BRAKE_FIELD: Long = 0x170L    // actualBrake
    const val IRDS_CAR_CONTROLL_INPUT_CLUTCH_FIELD: Long = 0xD0L    // inputClutch

    // IRDSDrivetrain (TypeDefIndex: 370)
    const val IRDS_DRIVETRAIN_SET_GEAR: Long = 0x1AE2978L
    const val IRDS_DRIVETRAIN_SHIFT_UP: Long = 0x1AE4C10L
    const val IRDS_DRIVETRAIN_SHIFT_DOWN: Long = 0x1AE4D94L
    const val IRDS_DRIVETRAIN_FIXED_UPDATE: Long = 0x1AE381CL
    const val IRDS_DRIVETRAIN_DO_GEAR_SHIFTING: Long = 0x1AE4188L

    // TC / ABS control methods (IRDSCarControllInput)
    const val IRDS_CAR_CONTROLL_INPUT_TRACTION_FILTER: Long = 0x1ADCA2CL
    const val IRDS_CAR_CONTROLL_INPUT_HANDLE_ABS: Long = 0x1ADCFA0L

    // ABS actual intervention signal: str s0, [x19, #0x3EC] inside IRDSWheel::RoadForce (0x177ED68 + 0x480)
    const val IRDS_WHEEL_ROADFORCE_ABS_WRITE: Long = 0x177F1E8L

    // IRDSDrivetrain instance fields
    const val IRDS_DRIVETRAIN_CURRENT_GEAR_FIELD: Long = 0xC0L
    const val IRDS_DRIVETRAIN_THROTTLE_FIELD: Long = 0xB4L
    const val IRDS_DRIVETRAIN_THROTTLE_INPUT_FIELD: Long = 0xB8L
    const val IRDS_DRIVETRAIN_AUTOMATIC_FIELD: Long = 0xBCL

    // IRDSPlayerControls (TypeDefIndex: 377)
    const val IRDS_PLAYER_CONTROLS_UPDATE: Long = 0x1AE8CB8L

    // BillingManager (TypeDefIndex: 989)
    const val BILLING_MANAGER_AWAKE: Long = 0x18C9EC4L
    const val BILLING_MANAGER_INITIALIZE_BILLING: Long = 0x18CA054L
    const val BILLING_MANAGER_ON_OWNED_NONE: Long = 0x18CB560L
    const val BILLING_MANAGER_ON_PURCHASE_FAILED: Long = 0x18CB4D4L
    const val BILLING_MANAGER_SET_UNLOCKED: Long = 0x18CB674L
    const val BILLING_MANAGER_GET_INSTANCE: Long = 0x18C9B8CL
    const val BILLING_MANAGER_ON_ALREADY_OWNED: Long = 0x18CB3E8L

    // BillingManager instance fields
    const val BILLING_MANAGER_IS_UNLOCKED_FIELD: Long = 0x20L
    const val BILLING_MANAGER_HAS_STORE_CONNECTION_FIELD: Long = 0x21L
    const val BILLING_MANAGER_HAS_COMPLETED_OWNERSHIP_CHECK_FIELD: Long = 0x22L

    // Music / Main Menu (handleMusicVolume)
    const val HANDLE_MUSIC_VOLUME_UPDATE: Long = 0x1ACAA18L
    const val HANDLE_MUSIC_VOLUME_START: Long = 0x1ACA9C0L
    // TweenVolume.set_volume(float) — 主菜单音乐淡入淡出
    const val AUDIO_SOURCE_SET_VOLUME: Long = 0x18736C8L

    // IntroLogoManager (TypeDefIndex: 346)
    const val INTRO_LOGO_MANAGER_START: Long = 0x1AD6894L
    // UnityEngine.AudioSource.set_volume(float) — 静音开场 introSound
    const val AUDIO_SOURCE_SET_VOLUME_REAL: Long = 0x32DE9A4L

    // ── 修复 DLC 更新检查超时卡加载（dlc_guard_hook）───────────────────────
    // 8.1.0 启用 Addressables 同步子协程，且 settings.json 将 m_CatalogRequestsTimeout
    // 设为 0（内联写入 AddressablesImpl+0x20）；所有 Addressables 网络请求经
    // WebRequestQueue.QueueRequest 入队。同时保留 LoadSequence.MoveNext state 8/9 守卫。
    const val INTRO_LOGO_MANAGER_LOAD_SEQUENCE_MOVE_NEXT: Long = 0x1AD6D84L
    const val ADDRESSABLES_SET_CATALOG_REQUESTS_TIMEOUT: Long = 0x3199A04L
    const val WEB_REQUEST_QUEUE_QUEUE_REQUEST: Long = 0x322DE78L
    const val UNITY_WEB_REQUEST_GET_URL: Long = 0x35713A8L
    const val UNITY_WEB_REQUEST_SET_TIMEOUT: Long = 0x3571960L
    // 8.1.0 DLC 赛道暂停重开闪退修复：GameDatabase.RegisterTrackDLC(TrackDLCManifest)
    // 记录全部 DLC 赛道场景名；UnityEngine.Application.CanStreamedLevelBeLoaded(string)
    // （全游仅 loaderHandler.<LoadYourAsyncScene>d__8 单点调用）对 Addressable DLC 场景
    // 恒返回 false，避免 AssetBundle.UnloadAsync(true) 未落盘时误走 LoadBuiltInScene。
    const val GAME_DATABASE_REGISTER_TRACK_DLC: Long = 0x1AB9864L
    const val APPLICATION_CAN_STREAMED_LEVEL_BE_LOADED: Long = 0x32E4688L

    // ── 计时赛有效圈速监听（lap_hook）──────────────────────────────────────
    const val IRDS_LEVEL_LOAD_VARIABLES_AWAKE: Long = 0x1A01080L
    const val ODOMETER_HANDLER_HANDLE_SECTORS_TIMES: Long = 0x1A695B0L

    // ── 隐藏游戏原生踏板按钮（hide_pedals_hook）─────────────────────────────
    const val IRDS_UI_MOBILE_CONTROLS_GET_INSTANCE: Long = 0x178947CL
    const val UNITY_GAME_OBJECT_SET_ACTIVE: Long = 0x333138CL
    const val UNITY_GAME_OBJECT_GET_ACTIVE_SELF: Long = 0x33313D0L
    const val UNITY_GAME_OBJECT_GET_TRANSFORM: Long = 0x3331250L
    const val UNITY_COMPONENT_GET_GAME_OBJECT: Long = 0x332DF48L
    const val UNITY_TRANSFORM_GET_CHILD: Long = 0x3340FE8L
    const val UNITY_TRANSFORM_GET_CHILD_COUNT: Long = 0x3340980L
    const val UNITY_OBJECT_GET_NAME: Long = 0x333557CL

    // ── 强制全局 120 FPS（fps_unlock_hook）─────────────────────────────────
    // UnityEngine.Application::set_targetFrameRate(int) — ICall thunk (尾部 br x1)
    const val APPLICATION_SET_TARGET_FRAME_RATE: Long = 0x32E491CL

    // ── 隐藏/显示游戏内 UI 与 HUD & 隐藏态双指变焦（hud_hide_hook）────────────
    // odometerHandler 生命周期 + SafePanel/cameraMain/arrowsParent 字段，以及 GameObject Get/AddComponent(Type)。
    // 每次切换仅在三连击后下一帧 Update 执行，通过 CanvasGroup 实现零轮询隐藏与触摸穿透；
    // 隐藏态双指变焦采用 Logic Scope 包裹主相机 FOV 更新函数，保持原生 3D 渲染精度。
    const val ODOMETER_HANDLER_AWAKE: Long = 0x1A5934CL
    const val ODOMETER_HANDLER_UPDATE: Long = 0x1A61E8CL
    const val ODOMETER_HANDLER_ON_DESTROY: Long = 0x1A5FF14L
    const val ODOMETER_HANDLER_SAFE_PANEL_RACE_FIELD: Long = 0x168L
    const val ODOMETER_HANDLER_CAMERA_MAIN_FIELD: Long = 0x280L
    const val ODOMETER_HANDLER_ARROWS_PARENT_FIELD: Long = 0x3C8L
    const val UNITY_GAME_OBJECT_GET_COMPONENT_TYPE: Long = 0x332DFFCL
    const val UNITY_GAME_OBJECT_ADD_COMPONENT_TYPE: Long = 0x3331074L
    const val IRDS_CAR_CAMERA_LATE_UPDATE_CALL: Long = 0x1A47420L
    const val IRDS_CAR_CAMERA_SET_BOX_CAM: Long = 0x1A44980L
    const val IRDS_CAR_CAMERA_CHANGE_VIEW: Long = 0x1A48D80L
    const val IRDS_CAR_CAMERA_MY_CAMERA_FIELD: Long = 0x1B0L
    const val IRDS_REPLAY_SYSTEM_TV_SYSTEM_HANDLING: Long = 0x19F8B4CL
    const val CINEMACHINE_BRAIN_PUSH_STATE: Long = 0x1B0BA70L

    // ── 涂装系统注入与导出防护（livery_hook）────────────────────────────────
    // 覆盖车身涂装（GetLivery + loadSetLivery）、车手头盔/赛车服（loadCustomHelmet/Suit + PlayerPrefs），
    // 以及自定义/试用涂装活跃时拦截 importExportCustomLiveries.ExportLivery 防止原图导出。
    const val CUSTOMIZED_LIVERIES_GET_LIVERY: Long = 0x18D1C50L
    const val SAVE_LOAD_MANAGER_LOAD_SET_LIVERY: Long = 0x18FB9F8L
    const val SAVE_LOAD_MANAGER_LOAD_CUSTOM_HELMET: Long = 0x18FBC08L
    const val SAVE_LOAD_MANAGER_LOAD_CUSTOM_SUIT: Long = 0x18FBCE0L
    const val UNITY_PLAYER_PREFS_GET_INT1: Long = 0x332B118L
    const val UNITY_PLAYER_PREFS_GET_INT2: Long = 0x332B0D4L
    const val UNITY_PLAYER_PREFS_HAS_KEY: Long = 0x332B3BCL
    const val IMPORT_EXPORT_CUSTOM_LIVERIES_EXPORT_LIVERY: Long = 0x1AD289CL

    // 实时涂装切换场景刷新 hooks（UnityMain 调度 + 切前台重检 + 车手头盔原型快照）
    const val EVENT_SYSTEM_UPDATE: Long = 0x3563C48L
    const val INPUT_MANAGER_BASE_ON_APPLICATION_FOCUS: Long = 0x2C70F88L
    const val CAR_MODIFIER_START: Long = 0x17A6B84L
    const val CAR_MODIFIER_ON_DESTROY: Long = 0x17AF56CL
}
