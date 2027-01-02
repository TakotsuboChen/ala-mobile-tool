#include <stdint.h>
#include <stdbool.h>
#include <stdio.h>
#include <string.h>
#include <link.h>
#include <jni.h>

#include "native_log.h"
#include "pedal_hook.h"
#include "slip_feedback.h"
#include "kerb_haptic.h"
#include "drs_hook.h"
#include "overtake_hook.h"
#include "next_lap_hook.h"
#include "pause_menu_hook.h"
#include "steer_limit_hook.h"
#include "fps_unlock_hook.h"
#include "unlock_hook.h"
#include "music_hook.h"
#include "intro_hook.h"
#include "hide_pedals_hook.h"
#include "lap_hook.h"
#include "crash_hook.h"
#include "livery_hook.h"
#include "race_length_hook.h"
#include "settings_defaults_hook.h"
#include "res_hook.h"
#include "aa_hook.h"
#include "unity_log_hook.h"
#include "track_limits_hook.h"

#define LOG_TAG "AlaMobileTool"
#define LOGI(...) NLOGI(__VA_ARGS__)
#define LOGE(...) NLOGE(__VA_ARGS__)

typedef struct {
    bool native_initialized;
    bool controls_enabled;
    bool drs_enabled;
    bool disable_auto_gear;
} module_state_t;

static module_state_t g_state = {0};

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_init(JNIEnv *env, jclass clazz,
                                           jlong set_throttle, jlong set_brake,
                                           jlong set_clutch, jlong shift_up, jlong shift_down,
                                           jlong set_gear, jlong fixed_update,
                                           jlong throttle_field, jlong brake_field,
                                           jlong actual_throttle_field, jlong actual_brake_field,
                                           jlong clutch_field, jlong gear_field,
                                           jlong drivetrain_fixed_update, jlong drivetrain_automatic_field,
                                           jlong drivetrain_do_gear_shifting,
                                           jlong traction_filter,
                                           jlong handle_abs,
                                           jlong abs_rf_write,
                                           jlong player_controls_update,
                                           jlong drs_state_changed,
                                           jlong manual_drs_usage,
                                           jlong billing_manager_awake,
                                           jlong billing_manager_get_instance,
                                           jlong billing_manager_initialize_billing,
                                           jlong billing_manager_on_owned_none,
                                           jlong billing_manager_on_purchase_failed,
                                           jlong billing_manager_set_unlocked,
                                           jlong billing_manager_on_already_owned,
                                           jlong billing_manager_is_unlocked_field,
                                           jlong billing_manager_has_store_connection_field,
                                           jlong billing_manager_has_completed_ownership_check_field,
                                           jboolean enable_controls, jboolean enable_drs,
                                           jboolean disable_auto_gear,
                                           jboolean enable_unlock,
                                           jboolean enable_tc, jboolean enable_abs,
                                           jlong music_volume_update,
                                           jlong music_volume_start,
                                           jlong audio_source_set_volume,
                                           jlong intro_logo_manager_start,
                                           jlong audio_source_set_volume_real) {
    (void) env;
    (void) clazz;
    (void) clutch_field;
    (void) gear_field;

    pedal_hook_config_t pedal_cfg = {
        .enable_control_replacement = (bool) enable_controls,
        .enable_tc = (bool) enable_tc,
        .enable_abs = (bool) enable_abs,
        .set_throttle_offset = (uintptr_t) set_throttle,
        .set_brake_offset = (uintptr_t) set_brake,
        .shift_up_offset = (uintptr_t) shift_up,
        .shift_down_offset = (uintptr_t) shift_down,
        .set_gear_offset = (uintptr_t) set_gear,
        .fixed_update_offset = (uintptr_t) fixed_update,
        .throttle_field_offset = (uintptr_t) throttle_field,
        .brake_field_offset = (uintptr_t) brake_field,
        .actual_throttle_field_offset = (uintptr_t) actual_throttle_field,
        .actual_brake_field_offset = (uintptr_t) actual_brake_field,
        .drivetrain_offset = 0x98,
        .drivetrain_automatic_field_offset = drivetrain_automatic_field,
        .drivetrain_fixed_update_offset = (uintptr_t) drivetrain_fixed_update,
        .drivetrain_do_gear_shifting_offset = (uintptr_t) drivetrain_do_gear_shifting,
        .traction_filter_offset = (uintptr_t) traction_filter,
        .handle_abs_offset = (uintptr_t) handle_abs,
        .abs_rf_write_offset = (uintptr_t) abs_rf_write,
        .player_controls_update_offset = (uintptr_t) player_controls_update
    };

    drs_hook_config_t drs_cfg = {
        .enable_auto_drs = (bool) enable_drs,
        .on_drs_state_changed_offset = (uintptr_t) drs_state_changed,
        .manual_drs_usage_offset = (uintptr_t) manual_drs_usage,
    };

    if (!pedal_install_hooks(&pedal_cfg)) {
        LOGE("Failed to install pedal hooks");
    }

    // 游戏进程崩溃自捕：信号级 handler 落盘 ala_tool_crash_native.log。
    // 尽早安装（hook 装之前），场景加载竞态崩溃发生在 init 之后不久。
    crash_catcher_install();

    if (!drs_install_hooks(&drs_cfg)) {
        LOGE("Failed to install DRS hooks");
    }

    // 15s 延迟路径的 unlock hooks：只装一次（如果 early init 没装的话）。
    // 这里传完整的 GetInstance / OnAlreadyOwned offset —— early initUnlock
    // 可能因 libil2cpp.so 未加载而失败，15s 路径必须能独立完成安装。
    // g_hooks_installed 守卫保证不会重复装。
    unlock_hook_config_t unlock_cfg = {
        .enable_unlock = (bool) enable_unlock,
        .billing_manager_awake_offset = (uintptr_t) billing_manager_awake,
        .billing_manager_get_instance_offset = (uintptr_t) billing_manager_get_instance,
        .billing_manager_initialize_billing_offset = (uintptr_t) billing_manager_initialize_billing,
        .billing_manager_on_owned_none_offset = (uintptr_t) billing_manager_on_owned_none,
        .billing_manager_on_purchase_failed_offset = (uintptr_t) billing_manager_on_purchase_failed,
        .billing_manager_set_unlocked_offset = (uintptr_t) billing_manager_set_unlocked,
        .billing_manager_on_already_owned_offset = (uintptr_t) billing_manager_on_already_owned,
        .billing_manager_is_unlocked_field_offset = (uintptr_t) billing_manager_is_unlocked_field,
        .billing_manager_has_store_connection_field_offset = (uintptr_t) billing_manager_has_store_connection_field,
        .billing_manager_has_completed_ownership_check_field_offset = (uintptr_t) billing_manager_has_completed_ownership_check_field,
    };

    if (!unlock_install_hooks(&unlock_cfg)) {
        LOGE("Failed to install unlock hooks");
    }

    // 主菜单音乐替换 hooks：静音游戏主菜单音乐 + 提供主菜单心跳信号。
    // 开关由 Java 端 JNI 动态设置，这里只装 hook 不强制开启。
    music_hook_config_t music_cfg = {
        .handle_music_volume_update_offset = (uintptr_t) music_volume_update,
        .handle_music_volume_start_offset = (uintptr_t) music_volume_start,
        .audio_source_set_volume_offset = (uintptr_t) audio_source_set_volume,
    };
    if (!music_install_hooks(&music_cfg)) {
        LOGE("Failed to install music hooks");
    }

    // V10 引擎声浪 hooks：hook IntroLogoManager.Start() 静音开场 introSound + 通知 Java 播放 V10。
    // 开关由 Java 端 JNI 动态设置，这里只装 hook 不强制开启。
    intro_hook_config_t intro_cfg = {
        .intro_logo_manager_start_offset = (uintptr_t) intro_logo_manager_start,
        .audio_source_set_volume_offset = (uintptr_t) audio_source_set_volume_real,
    };
    if (!intro_install_hooks(&intro_cfg)) {
        LOGE("Failed to install intro hooks");
    }

    g_state.controls_enabled = (bool) enable_controls;
    g_state.drs_enabled = (bool) enable_drs;
    g_state.disable_auto_gear = (bool) disable_auto_gear;
    g_state.native_initialized = true;

    pedal_set_disable_auto_gear((int) g_state.disable_auto_gear);

    LOGI("Native bridge initialized: controls=%d drs=%d disable_auto_gear=%d",
         enable_controls, enable_drs, disable_auto_gear);
}

// 独立的 unlock hooks 安装入口——在 onPackageReady 早期调用，
// 不等 15 秒延迟，让 hook_awake/hook_get_instance 能赶上 BillingManager 早期调用。
// pedal hooks 仍走原来的 15s 延迟路径（writer 线程需要游戏 controller 已存在）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_initUnlock(JNIEnv *env, jclass clazz,
                                                  jboolean enable_unlock,
                                                  jlong billing_manager_awake,
                                                  jlong billing_manager_get_instance,
                                                  jlong billing_manager_initialize_billing,
                                                  jlong billing_manager_on_owned_none,
                                                  jlong billing_manager_on_purchase_failed,
                                                  jlong billing_manager_set_unlocked,
                                                  jlong billing_manager_on_already_owned,
                                                  jlong billing_manager_is_unlocked_field,
                                                  jlong billing_manager_has_store_connection_field,
                                                  jlong billing_manager_has_completed_ownership_check_field) {
    (void) env;
    (void) clazz;

    unlock_hook_config_t unlock_cfg = {
        .enable_unlock = (bool) enable_unlock,
        .billing_manager_awake_offset = (uintptr_t) billing_manager_awake,
        .billing_manager_get_instance_offset = (uintptr_t) billing_manager_get_instance,
        .billing_manager_initialize_billing_offset = (uintptr_t) billing_manager_initialize_billing,
        .billing_manager_on_owned_none_offset = (uintptr_t) billing_manager_on_owned_none,
        .billing_manager_on_purchase_failed_offset = (uintptr_t) billing_manager_on_purchase_failed,
        .billing_manager_set_unlocked_offset = (uintptr_t) billing_manager_set_unlocked,
        .billing_manager_on_already_owned_offset = (uintptr_t) billing_manager_on_already_owned,
        .billing_manager_is_unlocked_field_offset = (uintptr_t) billing_manager_is_unlocked_field,
        .billing_manager_has_store_connection_field_offset = (uintptr_t) billing_manager_has_store_connection_field,
        .billing_manager_has_completed_ownership_check_field_offset = (uintptr_t) billing_manager_has_completed_ownership_check_field,
    };

    LOGI("initUnlock: enable_unlock=%d (early install before 15s delay)", enable_unlock);
    // 提前把 OnAlreadyOwned / GetInstance offset 记到 g_config，
    // force_unlock_via_on_already_owned 在 hook_awake 里调用时能找到。
    LOGI("initUnlock: awake=0x%lx get_instance=0x%lx on_already_owned=0x%lx",
         (unsigned long) billing_manager_awake,
         (unsigned long) billing_manager_get_instance,
         (unsigned long) billing_manager_on_already_owned);

    if (!unlock_install_hooks(&unlock_cfg)) {
        LOGE("Failed to install unlock hooks (early)");
    }
}

// 独立的 intro hooks 早期安装入口——在 onPackageReady 早期调用，
// 不等 15 秒延迟，让 IntroLogoManager.Start() hook 赶上开场动画。
// pedal/music hooks 仍走原来的 15s 延迟路径（pedal 需要游戏 controller 已存在）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_initIntro(JNIEnv *env, jclass clazz,
                                                 jboolean enable_v10,
                                                 jlong intro_logo_manager_start,
                                                 jlong intro_logo_manager_fade,
                                                 jlong audio_source_set_volume_real) {
    (void) env;
    (void) clazz;

    intro_hook_config_t intro_cfg = {
        .intro_logo_manager_start_offset = (uintptr_t) intro_logo_manager_start,
        .intro_logo_manager_fade_offset = (uintptr_t) intro_logo_manager_fade,
        .audio_source_set_volume_offset = (uintptr_t) audio_source_set_volume_real,
    };

    LOGI("initIntro: enable_v10=%d (early install before 15s delay)", enable_v10);

    if (!intro_install_hooks(&intro_cfg)) {
        LOGE("Failed to install intro hooks (early)");
    }

    // 同步开关状态——V10 开关在早期就设好，hook 触发时能静音 introSound
    intro_set_v10_enabled((int) enable_v10);
}

// 独立的 music hooks 早期安装入口——与 initIntro 同模式，在 onPackageReady 早期调用，
// 不等 15 秒延迟：去开屏 + 并行加载后游戏 ~5s 即进入主菜单，必须在进主菜单前装好
// handleMusicVolume.Start/Update hook，才能立刻静音原生主菜单音乐、提供 isInMainMenu 心跳
// 并即时打断开屏 V10 音频切换至主菜单音乐。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_initMusic(JNIEnv *env, jclass clazz,
                                                 jboolean enable_replace,
                                                 jlong music_volume_update,
                                                 jlong music_volume_start,
                                                 jlong audio_source_set_volume) {
    (void) env;
    (void) clazz;

    music_hook_config_t music_cfg = {
        .handle_music_volume_update_offset = (uintptr_t) music_volume_update,
        .handle_music_volume_start_offset = (uintptr_t) music_volume_start,
        .audio_source_set_volume_offset = (uintptr_t) audio_source_set_volume,
    };

    LOGI("initMusic: enable_replace=%d (early install before 15s delay)", enable_replace);

    if (!music_install_hooks(&music_cfg)) {
        LOGE("Failed to install music hooks (early)");
    }

    music_set_replace_enabled((int) enable_replace);
}

// 计时赛有效圈速监听 hooks——独立安装入口（不动 init() 参数签名，与
// initUnlock/initIntro 同模式）。log-only：捕 LLV 单例赛道名 + 圈段事件，
// 不写任何游戏字段。比赛场景载入晚于 15s 延迟路径，无需早期安装。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_initLap(JNIEnv *env, jclass clazz,
                                              jlong irds_level_load_variables_awake,
                                              jlong odometer_handle_sectors_times) {
    (void) env;
    (void) clazz;

    lap_hook_config_t lap_cfg = {
        .llv_awake_offset = (uintptr_t) irds_level_load_variables_awake,
        .odometer_handle_sectors_times_offset = (uintptr_t) odometer_handle_sectors_times,
    };

    LOGI("initLap: awake=0x%lx handleSectorsTimes=0x%lx",
         (unsigned long) irds_level_load_variables_awake,
         (unsigned long) odometer_handle_sectors_times);

    if (!lap_install_hooks(&lap_cfg)) {
        LOGE("Failed to install lap hooks");
    }
}

// ── 围场上传通道（S2）：Java 1Hz 轮询取走 order==2 有效圈事件 ──
// out 为长度 ≥9 的 int[]，填充顺序：
//   [0]=lapSeq（去重） [1]=gpIndex∈[0,15] [2]=lapMs
//   [3..7]=辅助配置码 pedal/tcMode/tcStrength/absMode/absStrength（0=缺失；
//          非 0 表示**整圈全程未变过**——见 lap_hook.h 的 epoch 说明）
// 单数组传参而非 9 个出参：出参越多越容易在 Java 侧写错顺序，且
// SetIntArrayRegion 一次拷贝比分 9 次调用便宜。
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_pollLapUpload(JNIEnv *env, jclass clazz,
                                                    jintArray out, jfloatArray setup_out) {
    (void) clazz;
    if (env == NULL || out == NULL) return JNI_FALSE;
    // 11 = lapSeq/gp/lapMs/5 辅助码/carId/carEra/hasSetup
    if ((*env)->GetArrayLength(env, out) < 11) return JNI_FALSE;
    // 13 = 七项调教 × 前后两值（见 lap_upload_t 的 setup_* 字段）
    jboolean has_setup_arr = (setup_out != NULL &&
                              (*env)->GetArrayLength(env, setup_out) >= 13);
    lap_upload_t up;
    if (!lap_poll_upload(&up)) return JNI_FALSE;
    jint buf[11];
    buf[0] = (jint) up.lap_seq;
    buf[1] = (jint) up.gp_index;
    buf[2] = (jint) up.lap_ms;
    buf[3] = (jint) up.pedal_mode;
    buf[4] = (jint) up.tc_mode;
    buf[5] = (jint) up.tc_strength;
    buf[6] = (jint) up.abs_mode;
    buf[7] = (jint) up.abs_strength;
    buf[8] = (jint) up.car_id;
    buf[9] = (jint) up.car_era;
    buf[10] = (jint) up.has_setup;
    (*env)->SetIntArrayRegion(env, out, 0, 11, buf);
    // ⚠️ 只有 has_setup 为真时才有必要传浮点数组；缺失时**不动**调用方的
    //    数组（调用方据 out[10] 判定整组无效，不该读到残留旧值）。
    if (has_setup_arr && up.has_setup) {
        jfloat sbuf[13];
        sbuf[0]  = up.setup_front_wing_aero;
        sbuf[1]  = up.setup_rear_wing_aero;
        sbuf[2]  = up.setup_front_ride_height;
        sbuf[3]  = up.setup_rear_ride_height;
        sbuf[4]  = up.setup_brake_bias;
        sbuf[5]  = up.setup_front_stiffness;
        sbuf[6]  = up.setup_rear_stiffness;
        sbuf[7]  = up.setup_front_rollbar;
        sbuf[8]  = up.setup_rear_rollbar;
        sbuf[9]  = up.setup_front_camber;
        sbuf[10] = up.setup_rear_camber;
        sbuf[11] = up.setup_front_toe;
        sbuf[12] = up.setup_rear_toe;
        (*env)->SetFloatArrayRegion(env, setup_out, 0, 13, sbuf);
    }
    return JNI_TRUE;
}

// Java 侧消费成功后确认（native 置 consumed，防重复上传）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_markLapUploadConsumed(JNIEnv *env, jclass clazz, jint lapSeq) {
    (void) env;
    (void) clazz;
    lap_mark_upload_consumed((int32_t) lapSeq);
}

// ── 玩家车身份查询（2026-10-25）──
// 返回 carModifier.carUniqueID（= CarDefinition.carId）。-1 = 尚未采到
// （不在赛道内 / 玩家车实例还没建立）。carType 与 carNumber 一并写入 out：
//   out[0] = carUniqueID  out[1] = carType(0=地效 1=主动空力)  out[2] = carNumber
// 数据源是 proxy_car_controller 白名单分支里的只读探针，与圈速上传同源。
JNIEXPORT jint JNICALL
Java_tools_alamobile_mod_NativeBridge_pollCarIdentity(JNIEnv *env, jclass clazz,
                                                     jintArray out) {
    (void) clazz;
    if (env == NULL || out == NULL) return -1;
    if ((*env)->GetArrayLength(env, out) < 3) return -1;
    jint buf[3];
    buf[0] = (jint) pedal_get_car_unique_id();
    buf[1] = (jint) pedal_get_car_era();
    buf[2] = (jint) pedal_get_car_number();
    (*env)->SetIntArrayRegion(env, out, 0, 3, buf);
    return buf[0];
}

// ── 整圈辅助配置推送（模块启动 + ConfigReceiver 收到广播时）──
// 码 0 = 缺失/未知；非 0 的取值由 Java 依 ModConfig 枚举给出（native 不认识语义，
// 只做变更检测与透传）。**重复推同一份配置是幂等的**——native 只在真正变化时
// 递增 epoch，否则"配置没变的圈"会被误判成"中途改过"（见 lap_hook.c 注释）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setLapAssistConfig(JNIEnv *env, jclass clazz,
                                                         jint pedal_mode, jint tc_mode,
                                                         jint tc_strength, jint abs_mode,
                                                         jint abs_strength) {
    (void) env;
    (void) clazz;
    lap_set_assist_config((int) pedal_mode, (int) tc_mode, (int) tc_strength,
                          (int) abs_mode, (int) abs_strength);
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setThrottle(JNIEnv *env, jclass clazz, jfloat value) {
    (void) env;
    (void) clazz;
    pedal_set_throttle_value((float) value);
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setBrake(JNIEnv *env, jclass clazz, jfloat value) {
    (void) env;
    (void) clazz;
    pedal_set_brake_value((float) value);
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setClutch(JNIEnv *env, jclass clazz, jfloat value) {
    LOGI("setClutch(%f)", value);
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setGear(JNIEnv *env, jclass clazz, jint gear) {
    LOGI("setGear(%d)", gear);
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_shiftUp(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    pedal_shift_up();
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_shiftDown(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    pedal_shift_down();
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setDRSActive(JNIEnv *env, jclass clazz, jboolean active) {
    (void) env;
    (void) clazz;
    drs_set_active((int) active);
}

// ─ 自锁式超车按键早期安装（不动 init() 44 参数签名，与 initUnlock/initIntro 同模式）──
// 玩家在开场菜单/自由练习里就可能按 OTK，故与 DRS hook 一并走主路径尽早安装。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_initOvertake(JNIEnv *env, jclass clazz,
                                                   jboolean enable_latch_overtake,
                                                   jlong touch_press_otk, jlong touch_release_otk,
                                                   jlong disable_otk) {
    (void) env;
    (void) clazz;

    overtake_hook_config_t otk_cfg = {
        .enable_latch_overtake = (bool) enable_latch_overtake,
        .touch_press_otk_offset = (uintptr_t) touch_press_otk,
        .touch_release_otk_offset = (uintptr_t) touch_release_otk,
        .disable_otk_offset = (uintptr_t) disable_otk,
    };

    LOGI("initOvertake: latch=%d pressOTK=0x%lx releaseOTK=0x%lx disableOTK=0x%lx",
         (int) enable_latch_overtake,
         (unsigned long) touch_press_otk, (unsigned long) touch_release_otk,
         (unsigned long) disable_otk);

    if (!overtake_install_hooks(&otk_cfg)) {
        LOGE("Failed to install overtake hooks");
    }
}

// 运行时开关自锁式超车按键（配置广播到达后调用，不重装 hook）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setOvertakeLatch(JNIEnv *env, jclass clazz, jboolean active) {
    (void) env;
    (void) clazz;
    overtake_set_active((int) active);
}

// ─ 禁止删除下一圈成绩（不动 init() 44 参数签名，与 initOvertake 同模式）──
// 玩家一进赛道就可能冲出限制，故与 DRS/overtake hook 一并走主路径尽早安装。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_initNextLap(JNIEnv *env, jclass clazz,
                                                  jboolean enable_protect_next_lap,
                                                  jlong invalidate_lap) {
    (void) env;
    (void) clazz;

    next_lap_hook_config_t nl_cfg = {
        .enable_protect_next_lap = (bool) enable_protect_next_lap,
        .invalidate_lap_offset = (uintptr_t) invalidate_lap,
    };

    LOGI("initNextLap: protect=%d invalidateLap=0x%lx",
         (int) enable_protect_next_lap, (unsigned long) invalidate_lap);

    if (!next_lap_install_hooks(&nl_cfg)) {
        LOGE("Failed to install next-lap hooks");
    }
}

// 运行时开关禁止删除下一圈成绩（配置广播到达后调用，不重装 hook）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setProtectNextLap(JNIEnv *env, jclass clazz, jboolean active) {
    (void) env;
    (void) clazz;
    next_lap_set_active((int) active);
}

// ─ 解除最大转向角度限制（不动 init() 44 参数签名，与 initNextLap 同模式）──
// 与 DRS/overtake/next-lap 一并走主路径尽早安装：玩家一进赛道就要能打方向，
// 不能等到某次配置广播才装 hook。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_initSteerLimit(JNIEnv *env, jclass clazz,
                                                      jboolean enable_unlock_steer_angle,
                                                      jlong set_max_steering_angle,
                                                      jint wheel_max_steering_angle_field,
                                                      jint wheel_max_steering_angle_old_field) {
    (void) env;
    (void) clazz;

    steer_limit_hook_config_t sl_cfg = {
        .enable_unlock_steer_angle = (bool) enable_unlock_steer_angle,
        .set_max_steering_angle_offset = (uintptr_t) set_max_steering_angle,
        .wheel_max_steering_angle_field = (uint32_t) wheel_max_steering_angle_field,
        .wheel_max_steering_angle_old_field = (uint32_t) wheel_max_steering_angle_old_field,
    };

    LOGI("initSteerLimit: unlock=%d setMaxAngle=0x%lx base=0x%x old=0x%x",
         (int) enable_unlock_steer_angle, (unsigned long) set_max_steering_angle,
         (unsigned) wheel_max_steering_angle_field,
         (unsigned) wheel_max_steering_angle_old_field);

    if (!steer_limit_install_hooks(&sl_cfg)) {
        LOGE("Failed to install steer-limit hooks");
    }
}

// 运行时开关解除最大转向角度限制（配置广播到达后调用，不重装 hook）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setUnlockSteerAngle(JNIEnv *env, jclass clazz,
                                                          jboolean active) {
    (void) env;
    (void) clazz;
    steer_limit_set_active((int) active);
}

// ─ 强制全局 120 FPS（不动 init() 参数签名，与 initNextLap 同模式）──
// 触发时机是**进赛道**（odometerHandler.Start → setGameAndGraphicsVariables），
// 玩家从启动到进赛道远超 15s，故与 next_lap/overtake/steer_limit 并列走 15s 块，
// **不需要**早期路径（与本文件上方的 DLC guard 不同）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_initFpsUnlock(JNIEnv *env, jclass clazz,
                                                    jboolean enable_force_120_fps,
                                                    jlong set_target_frame_rate) {
    (void) env;
    (void) clazz;

    fps_unlock_hook_config_t fu_cfg = {
        .enable_force_120_fps = (bool) enable_force_120_fps,
        .set_target_frame_rate_offset = (uintptr_t) set_target_frame_rate,
    };

    LOGI("initFpsUnlock: force120=%d setTargetFrameRate=0x%lx",
         (int) enable_force_120_fps, (unsigned long) set_target_frame_rate);

    if (!fps_unlock_install_hooks(&fu_cfg)) {
        LOGE("Failed to install FPS unlock hooks");
    }
}

// 运行时开关强制全局 120 FPS（配置广播到达后调用，不重装 hook）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setForce120Fps(JNIEnv *env, jclass clazz,
                                                     jboolean active) {
    (void) env;
    (void) clazz;
    fps_unlock_set_active((int) active);
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setTcAbs(JNIEnv *env, jclass clazz,
                                                jboolean enable_tc, jboolean enable_abs) {
    (void) env;
    (void) clazz;
    pedal_set_tc_abs((int) enable_tc, (int) enable_abs);
}

JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_initPlayerUsesAbsHook(JNIEnv *env, jclass clazz,
                                                            jlong get_player_uses_abs_offset) {
    (void) env;
    (void) clazz;
    return pedal_install_player_uses_abs_hook((uintptr_t) get_player_uses_abs_offset)
            ? JNI_TRUE : JNI_FALSE;
}

// TC 档位（custom 模式 + 强度插值 + 时机 ε/minSPD 配对覆写）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setTcParams(JNIEnv *env, jclass clazz,
                                                   jboolean custom,
                                                   jfloat mix, jfloat eps,
                                                   jfloat minspd) {
    (void) env;
    (void) clazz;
    pedal_set_tc_params((int) custom, mix, eps, minspd);
}

// ABS 档位（custom 模式 + 干预强度 b 覆写 + 制动压力等比缩放）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setAbsParams(JNIEnv *env, jclass clazz,
                                                   jboolean custom,
                                                   jfloat mix, jfloat b_override,
                                                   jfloat tb_scale) {
    (void) env;
    (void) clazz;
    pedal_set_abs_params((int) custom, mix, b_override, tb_scale);
}

// 主动触发一次强制解锁（不依赖 hook 触发时机）。
// 在 15s 延迟路径中调用：get_Instance → SetUnlocked(true) → OnAlreadyOwned。
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_forceUnlockNow(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return unlock_force_now() ? JNI_TRUE : JNI_FALSE;
}

// 设置主菜单音乐替换开关（Java 端配置变更时调用）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setMusicReplace(JNIEnv *env, jclass clazz, jboolean enabled) {
    (void) env;
    (void) clazz;
    music_set_replace_enabled((int) enabled);
}

// 查询主菜单音乐替换开关状态。
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_isMusicReplaceEnabled(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return music_is_replace_enabled() ? JNI_TRUE : JNI_FALSE;
}

// 查询是否仍在主菜单（最近一次 handleMusicVolume.Update() 心跳 < 2s）。
// Java 端 timer 轮询此方法，用于决定播放/停止替换音乐。
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_isInMainMenu(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return music_is_in_main_menu() ? JNI_TRUE : JNI_FALSE;
}

// 设置 V10 引擎声浪开关（Java 端配置变更时调用）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setV10Sound(JNIEnv *env, jclass clazz, jboolean enabled) {
    (void) env;
    (void) clazz;
    intro_set_v10_enabled((int) enabled);
}

// 查询开场动画是否已开始（one-shot：返回并清零）。
// Java 端 timer 轮询此方法，拿到 true 后播放 V10 MP3。
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_isIntroStarted(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return intro_is_started() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_isIntroFadingOut(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return intro_is_fading_out() ? JNI_TRUE : JNI_FALSE;
}

// 初始化"隐藏游戏原生油门/刹车按钮"功能——启动 native 后台轮询线程。
// RVA 由 Java 侧 OffsetTable 注入（见 CLAUDE.md：所有 IL2CPP/Unity RVA 必须收进 OffsetTable）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_initHidePedals(JNIEnv *env, jclass clazz, jboolean enabled,
                                                     jlong get_instance, jlong go_set_active,
                                                     jlong go_get_active_self, jlong go_get_transform,
                                                     jlong component_get_game_object,
                                                     jlong transform_get_child,
                                                     jlong transform_get_child_count,
                                                     jlong object_get_name) {
    (void) env;
    (void) clazz;
    hide_pedals_set_offsets((unsigned long long) get_instance,
                            (unsigned long long) go_set_active,
                            (unsigned long long) go_get_active_self,
                            (unsigned long long) go_get_transform,
                            (unsigned long long) component_get_game_object,
                            (unsigned long long) transform_get_child,
                            (unsigned long long) transform_get_child_count,
                            (unsigned long long) object_get_name);
    hide_pedals_init((bool) enabled);
}

// 实时切换"隐藏游戏原生油门/刹车按钮"开关（配置广播到达后调用）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setHidePedalsEnabled(JNIEnv *env, jclass clazz, jboolean enabled) {
    (void) env;
    (void) clazz;
    hide_pedals_set_enabled((bool) enabled);
}

// 查询 TC/ABS 介入指示灯信号（TcAbsIndicatorView 主线程 Handler 轮询，~60Hz）。
// outTc/outAbs = jint[1]，native 侧已合成 25Hz 闪烁相位，Java 直读电平。
// SetIntArrayRegion 直写缓冲，无对象分配，轮询路径零 GC 压力。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_queryTcAbsIndicator(JNIEnv *env, jclass clazz,
                                                          jintArray outTc, jintArray outAbs) {
    (void) clazz;
    int tc_active = 0, abs_active = 0;
    pedal_query_tc_abs_indicator(&tc_active, &abs_active);

    jint tc_buf = tc_active;
    jint abs_buf = abs_active;
    (*env)->SetIntArrayRegion(env, outTc, 0, 1, &tc_buf);
    (*env)->SetIntArrayRegion(env, outAbs, 0, 1, &abs_buf);
}

// 滑移率反馈参数下发（滑移率反馈功能的振感/视觉开关 + 满振点）。
// 区间端点在**轮胎利用率轴**上（u = max_i hypot(|σ|/maxSlip, |α|/maxAngle)，
// u=1 即该轮轮胎峰值）。Java 侧只传开关与 full_u，其余断点（起振 0.70、
// 峰值处 0.25）是用户规格定死的，见 slip_feedback.h。
// 低频调用（仅配置变更/启动时），不重装 hook。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setSlipFeedbackParams(JNIEnv *env, jclass clazz,
                                                            jboolean enabled,
                                                            jfloat full_u) {
    (void) env;
    (void) clazz;
    slip_feedback_set_params((int) enabled, full_u);
}

// 标定探针开关（诊断用；自限时 10 分钟后自动关）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setSlipFeedbackProbe(JNIEnv *env, jclass clazz,
                                                           jboolean enabled) {
    (void) env;
    (void) clazz;
    slip_feedback_set_probe((int) enabled);
}

// 查询滑移率反馈电平 0..1（SlipFeedbackView 主线程 Handler 轮询）。
// outLevel = jfloat[1]，SetFloatArrayRegion 直写缓冲，无对象分配。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_querySlipFeedback(JNIEnv *env, jclass clazz,
                                                        jfloatArray outLevel) {
    (void) clazz;
    float level = 0.0f;
    slip_feedback_query(&level);
    jfloat buf = level;
    (*env)->SetFloatArrayRegion(env, outLevel, 0, 1, &buf);
}

// 按时间窗口批量取电平样本（第九轮流式路径，见 slip_feedback.h 的说明）。
// out = jfloat[]，返回写入样本数；outNext 是 jint[1]，回传下一个待读序号。
JNIEXPORT jint JNICALL
Java_tools_alamobile_mod_NativeBridge_drainSlipFeedback(JNIEnv *env, jclass clazz,
                                                        jfloatArray out, jint max,
                                                        jint fromSeq, jintArray outNext) {
    (void) clazz;
    float buf[64];
    int cap = (int) max;
    if (cap > (int) (sizeof(buf) / sizeof(buf[0]))) {
        cap = (int) (sizeof(buf) / sizeof(buf[0]));
    }
    unsigned int next = (unsigned int) fromSeq;
    const int n = slip_feedback_drain(buf, cap, (unsigned int) fromSeq, &next);
    if (n > 0) {
        (*env)->SetFloatArrayRegion(env, out, 0, n, buf);
    }
    jint nextBuf = (jint) next;
    (*env)->SetIntArrayRegion(env, outNext, 0, 1, &nextBuf);
    return (jint) n;
}

// 路肩振感开关（低频，配置变更/启动时）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setKerbHapticEnabled(JNIEnv *env, jclass clazz,
                                                           jboolean enabled) {
    (void) env;
    (void) clazz;
    kerb_haptic_set_enabled((int) enabled);
}

// 查询路肩电平 0..1 与目标颗粒率（Hz）——HapticMixer 主线程 Handler 轮询。
// outLevel = jfloat[1]，outRate = jfloat[1]；native 直写缓冲，无对象分配。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_queryKerbHaptic(JNIEnv *env, jclass clazz,
                                                      jfloatArray outLevel,
                                                      jfloatArray outRate) {
    (void) clazz;
    float level = 0.0f, rate = 0.0f;
    kerb_haptic_query(&level, &rate);
    jfloat lbuf = level;
    jfloat rbuf = rate;
    (*env)->SetFloatArrayRegion(env, outLevel, 0, 1, &lbuf);
    (*env)->SetFloatArrayRegion(env, outRate, 0, 1, &rbuf);
}

// 涂装注入、导出防护与加载加速 hooks 安装（游戏进程早期安装，覆盖主菜单与赛道加载）。
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_initLiveries(JNIEnv *env, jclass clazz,
                                                   jlong get_livery, jlong load_set_livery,
                                                   jlong load_custom_helmet, jlong load_custom_suit,
                                                   jlong pp_get_int1, jlong pp_get_int2,
                                                   jlong pp_has_key, jlong export_livery,
                                                   jlong event_system_update, jlong input_mgr_focus,
                                                   jlong car_modifier_start, jlong car_modifier_on_destroy,
                                                   jlong tex2d_compress, jlong tex2d_get_pixels32,
                                                   jlong cls_check_team_colors, jlong smm_assign_materials,
                                                   jlong smm_resize_texture, jlong gv_load_tga_path,
                                                   jlong obj_destroy_1, jlong tex2d_apply_2,
                                                   jlong get_resolved_team, jlong set_team_colors,
                                                   jlong cars_menu_change_car, jlong cars_menu_refresh_car_name,
                                                   jlong cars_menu_show_drivers,
                                                   jlong name_displayer_show_name_now, jlong prerun_retrieve_names,
                                                   jlong driver_face_init_driver, jlong face_editor_suit_start,
                                                   jlong standings_populate, jlong local_mp_select_driver,
                                                   jstring media_dir) {
    (void) clazz;
    const char *dir = (media_dir != NULL) ? (*env)->GetStringUTFChars(env, media_dir, NULL) : NULL;
    livery_hook_config_t cfg = {
        .customized_liveries_get_livery_offset = (uintptr_t) get_livery,
        .save_load_load_set_livery_offset = (uintptr_t) load_set_livery,
        .save_load_load_custom_helmet_offset = (uintptr_t) load_custom_helmet,
        .save_load_load_custom_suit_offset = (uintptr_t) load_custom_suit,
        .player_prefs_get_int1_offset = (uintptr_t) pp_get_int1,
        .player_prefs_get_int2_offset = (uintptr_t) pp_get_int2,
        .player_prefs_has_key_offset = (uintptr_t) pp_has_key,
        .import_export_export_livery_offset = (uintptr_t) export_livery,
        .event_system_update_offset = (uintptr_t) event_system_update,
        .input_mgr_focus_offset = (uintptr_t) input_mgr_focus,
        .car_modifier_start_offset = (uintptr_t) car_modifier_start,
        .car_modifier_on_destroy_offset = (uintptr_t) car_modifier_on_destroy,
        .texture2d_compress_offset = (uintptr_t) tex2d_compress,
        .texture2d_get_pixels32_offset = (uintptr_t) tex2d_get_pixels32,
        .custom_livery_setter_check_team_colors_offset = (uintptr_t) cls_check_team_colors,
        .smm_assign_correct_materials_offset = (uintptr_t) smm_assign_materials,
        .smm_resize_texture_offset = (uintptr_t) smm_resize_texture,
        .global_vars_load_tga_path_offset = (uintptr_t) gv_load_tga_path,
        .unity_object_destroy_1_offset = (uintptr_t) obj_destroy_1,
        .unity_texture2d_apply_2_offset = (uintptr_t) tex2d_apply_2,
        .anagraphic_get_resolved_team_offset = (uintptr_t) get_resolved_team,
        .livery_color_mgr_set_team_colors_offset = (uintptr_t) set_team_colors,
        .cars_menu_change_car_offset = (uintptr_t) cars_menu_change_car,
        .cars_menu_refresh_car_name_offset = (uintptr_t) cars_menu_refresh_car_name,
        .cars_menu_show_drivers_offset = (uintptr_t) cars_menu_show_drivers,
        .name_displayer_show_name_now_offset = (uintptr_t) name_displayer_show_name_now,
        .prerun_retrieve_names_offset = (uintptr_t) prerun_retrieve_names,
        .driver_face_init_driver_offset = (uintptr_t) driver_face_init_driver,
        .face_editor_suit_start_offset = (uintptr_t) face_editor_suit_start,
        .standings_populate_offset = (uintptr_t) standings_populate,
        .local_mp_select_driver_offset = (uintptr_t) local_mp_select_driver,
        .media_dir = dir,
    };
    jboolean ok = livery_install_hooks(&cfg) ? JNI_TRUE : JNI_FALSE;
    if (dir != NULL) {
        (*env)->ReleaseStringUTFChars(env, media_dir, dir);
    }
    return ok;
}

// 更新涂装读取基准目录（例如 Context 就绪后刷新为真实 external media 路径）。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setLiveryMediaDir(JNIEnv *env, jclass clazz, jstring media_dir) {
    (void) clazz;
    if (media_dir == NULL) return;
    const char *dir = (*env)->GetStringUTFChars(env, media_dir, NULL);
    if (dir != NULL) {
        livery_set_media_dir(dir);
        (*env)->ReleaseStringUTFChars(env, media_dir, dir);
    }
}

// 强制重读配置并在配置有变化时触发场景实时刷新。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_reloadLiveries(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    livery_reload_configs();
}

// 收到模块侧涂装变更广播后重读配置并强制下一帧 UnityMain 刷新当前场景。
JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_notifyLiveryLiveUpdate(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    livery_notify_live_update();
}

static int find_il2cpp_phdr_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void) size;
    if (info->dlpi_name != NULL && strstr(info->dlpi_name, "libil2cpp.so") != NULL) {
        *(int *) data = 1;
        return 1;
    }
    return 0;
}

// 轻量检测 Unity libil2cpp.so 是否已映射进当前进程地址空间（零副作用、微秒级）。
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_isIl2CppLoaded(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    int found = 0;
    dl_iterate_phdr(find_il2cpp_phdr_cb, &found);
    return found ? JNI_TRUE : JNI_FALSE;
}

// 赛道内暂停菜单全模式保留「返回主菜单」选项（含计时赛直返主菜单与成绩自动保存）。
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_initPauseMenu(JNIEnv *env, jclass clazz,
                                                    jboolean enable_always_show,
                                                    jlong pause_handler_start,
                                                    jlong pause_handler_main_menu,
                                                    jlong odometer_to_main_menu,
                                                    jlong odometer_check_save_ta,
                                                    jlong go_set_active,
                                                    jlong go_get_active_self,
                                                    jlong audio_listener_set_volume,
                                                    jint to_main_menu_btn_field) {
    (void) env;
    (void) clazz;
    pause_menu_hook_config_t cfg = {
        .enable_always_show_main_menu = (enable_always_show == JNI_TRUE),
        .pause_handler_start_offset = (uintptr_t) pause_handler_start,
        .pause_handler_main_menu_offset = (uintptr_t) pause_handler_main_menu,
        .odometer_to_main_menu_offset = (uintptr_t) odometer_to_main_menu,
        .odometer_check_and_save_ta_offset = (uintptr_t) odometer_check_save_ta,
        .game_object_set_active_offset = (uintptr_t) go_set_active,
        .game_object_get_active_self_offset = (uintptr_t) go_get_active_self,
        .audio_listener_set_volume_offset = (uintptr_t) audio_listener_set_volume,
        .to_main_menu_button_field = (int) to_main_menu_btn_field,
    };
    return pause_menu_install_hooks(&cfg) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setPauseMenuActive(JNIEnv *env, jclass clazz,
                                                         jboolean active) {
    (void) env;
    (void) clazz;
    pause_menu_set_active(active == JNI_TRUE);
}

// 游戏内「设置 → 玩法 → 比赛长度」注入 "1 laps" 选项（默认开启）。
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_initRaceLength(JNIEnv *env, jclass clazz,
                                                     jlong settings_awake,
                                                     jlong settings_load_menu,
                                                     jlong settings_accept_values,
                                                     jlong get_race_length_setting,
                                                     jlong standings_logic_awake,
                                                     jlong prerun_set_correct_label,
                                                     jlong prerun_check_changed_laps,
                                                     jlong dd_get_options,
                                                     jlong dd_set_value,
                                                     jlong dd_refresh_shown) {
    (void) env;
    (void) clazz;
    race_length_hook_config_t cfg = {
        .settings_handler_awake_offset = (uintptr_t) settings_awake,
        .settings_handler_load_menu_offset = (uintptr_t) settings_load_menu,
        .settings_handler_accept_values_offset = (uintptr_t) settings_accept_values,
        .global_vars_get_race_length_offset = (uintptr_t) get_race_length_setting,
        .standings_logic_awake_offset = (uintptr_t) standings_logic_awake,
        .prerun_set_correct_label_offset = (uintptr_t) prerun_set_correct_label,
        .prerun_check_changed_laps_offset = (uintptr_t) prerun_check_changed_laps,
        .tmp_dropdown_get_options_offset = (uintptr_t) dd_get_options,
        .tmp_dropdown_set_value_offset = (uintptr_t) dd_set_value,
        .tmp_dropdown_refresh_shown_offset = (uintptr_t) dd_refresh_shown,
    };
    return race_length_install_hooks(&cfg) ? JNI_TRUE : JNI_FALSE;
}

// 游戏「新安装默认设置」覆写 + 无陀螺仪设备隐藏 UI/强制重力感应 + 去除首次 Sign in 弹窗
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_initSettingsDefaults(JNIEnv *env, jclass clazz,
                                                           jlong init_gl_offset,
                                                           jlong init_vk_offset,
                                                           jlong load_player_settings_offset,
                                                           jlong control_adjust_start_offset,
                                                           jlong control_adjust_android_uses_gyro_offset,
                                                           jint control_adjust_gyro_option_field,
                                                           jlong process_auth_offset,
                                                           jlong first_conn_no_offset,
                                                           jint android_hw_gyro) {
    (void) env;
    (void) clazz;
    settings_defaults_config_t cfg = {
        .initialize_settings_opengl_offset = (uintptr_t) init_gl_offset,
        .initialize_settings_vulkan_offset = (uintptr_t) init_vk_offset,
        .load_player_settings_offset = (uintptr_t) load_player_settings_offset,
        .control_adjust_start_offset = (uintptr_t) control_adjust_start_offset,
        .control_adjust_android_uses_gyro_offset = (uintptr_t) control_adjust_android_uses_gyro_offset,
        .control_adjust_gyro_option_field = (uint32_t) control_adjust_gyro_option_field,
        .menu_process_auth_offset = (uintptr_t) process_auth_offset,
        .menu_first_conn_no_offset = (uintptr_t) first_conn_no_offset,
        .android_hw_gyro = (int) android_hw_gyro,
    };
    return settings_defaults_install_hooks(&cfg) ? JNI_TRUE : JNI_FALSE;
}

// 渲染分辨率覆盖（50%..200%，0=不修改）+ 照相模式输出分辨率对齐与去 Logo
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_initRenderResolution(JNIEnv *env, jclass clazz,
                                                           jlongArray offsets_arr,
                                                           jint initial_res_pct,
                                                           jboolean initial_hide_photo_logo) {
    (void) clazz;
    if (offsets_arr == NULL) return JNI_FALSE;
    jsize len = (*env)->GetArrayLength(env, offsets_arr);
    if (len < 73) {
        LOGE("initRenderResolution: offsets array too short (%d < 73)", (int) len);
        return JNI_FALSE;
    }
    jlong o[73];
    (*env)->GetLongArrayRegion(env, offsets_arr, 0, 73, o);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return JNI_FALSE;
    }
    res_hook_config_t cfg = {
        .apply_chosen_resolution_offset    = (uintptr_t) o[0],
        .screen_get_width_offset           = (uintptr_t) o[1],
        .screen_get_height_offset          = (uintptr_t) o[2],
        .screen_set_resolution_offset      = (uintptr_t) o[3],
        .display_get_main_offset           = (uintptr_t) o[4],
        .display_get_system_width_offset   = (uintptr_t) o[5],
        .display_get_system_height_offset  = (uintptr_t) o[6],
        .sysinfo_max_tex_size_offset       = (uintptr_t) o[7],
        .sysinfo_supports_rt_fmt_offset    = (uintptr_t) o[8],
        .camera_get_main_offset            = (uintptr_t) o[9],
        .camera_get_target_tex_offset      = (uintptr_t) o[10],
        .camera_set_target_tex_offset      = (uintptr_t) o[11],
        .camera_get_depth_offset           = (uintptr_t) o[12],
        .camera_set_depth_offset           = (uintptr_t) o[13],
        .camera_set_culling_mask_offset    = (uintptr_t) o[14],
        .camera_get_clear_flags_offset     = (uintptr_t) o[15],
        .camera_set_clear_flags_offset     = (uintptr_t) o[16],
        .camera_get_all_count_offset       = (uintptr_t) o[17],
        .camera_get_all_cameras_offset     = (uintptr_t) o[18],
        .camera_set_bg_color_offset        = (uintptr_t) o[19],
        .camera_set_occlusion_offset       = (uintptr_t) o[20],
        .camera_get_allow_hdr_offset       = (uintptr_t) o[21],
        .camera_set_allow_hdr_offset       = (uintptr_t) o[22],
        .camera_set_allow_msaa_offset      = (uintptr_t) o[23],
        .camera_add_cmdbuf_offset          = (uintptr_t) o[24],
        .camera_remove_cmdbuf_offset       = (uintptr_t) o[25],
        .go_ctor_name_offset               = (uintptr_t) o[26],
        .go_add_component_type_offset      = (uintptr_t) o[27],
        .behaviour_set_enabled_offset      = (uintptr_t) o[28],
        .behaviour_is_active_enabled_offset = (uintptr_t) o[29],
        .object_destroy_offset             = (uintptr_t) o[30],
        .object_dont_destroy_offset        = (uintptr_t) o[31],
        .rt_ctor_5_offset                  = (uintptr_t) o[32],
        .rt_create_offset                  = (uintptr_t) o[33],
        .rt_is_created_offset              = (uintptr_t) o[34],
        .rt_release_offset                 = (uintptr_t) o[35],
        .rt_set_aa_offset                  = (uintptr_t) o[36],
        .rt_set_use_mipmap_offset          = (uintptr_t) o[37],
        .rt_set_auto_mips_offset           = (uintptr_t) o[38],
        .texture_set_filter_mode_offset    = (uintptr_t) o[39],
        .texture_set_wrap_mode_offset      = (uintptr_t) o[40],
        .cmdbuf_ctor_offset                = (uintptr_t) o[41],
        .cmdbuf_blit_rti_offset            = (uintptr_t) o[42],
        .cmdbuf_release_offset             = (uintptr_t) o[43],
        .rti_ctor_builtin_offset           = (uintptr_t) o[44],
        .rti_ctor_tex_offset               = (uintptr_t) o[45],
        .replay_ui_start_offset            = (uintptr_t) o[46],
        .replay_ui_take_picture_offset     = (uintptr_t) o[47],
        .replay_ui_mb_movenext_offset      = (uintptr_t) o[48],
        .screen_capture_as_tex_offset      = (uintptr_t) o[49],
        .screen_capture_into_rt_offset     = (uintptr_t) o[50],
        .native_gallery_save_tex_offset    = (uintptr_t) o[51],
        .graphics_blit_2_offset            = (uintptr_t) o[52],
        .graphics_exec_cmdbuf_offset       = (uintptr_t) o[53],
        .cmdbuf_clear_offset               = (uintptr_t) o[54],
        .cmdbuf_blit_tex_inj_offset        = (uintptr_t) o[55],
        .rt_get_active_offset              = (uintptr_t) o[56],
        .rt_set_active_offset              = (uintptr_t) o[57],
        .rt_get_temp_5_offset              = (uintptr_t) o[58],
        .rt_release_temp_offset            = (uintptr_t) o[59],
        .tex2d_ctor_4_offset               = (uintptr_t) o[60],
        .tex2d_read_pixels_4_offset        = (uintptr_t) o[61],
        .tex2d_apply_2_offset              = (uintptr_t) o[62],
        .tex2d_get_writable_data_offset    = (uintptr_t) o[63],
        .tex2d_get_raw_data_size_offset    = (uintptr_t) o[64],
        .go_set_active_offset              = (uintptr_t) o[65],
        .go_get_active_self_offset         = (uintptr_t) o[66],
        .go_get_active_in_hier_offset      = (uintptr_t) o[67],
        .go_get_transform_offset           = (uintptr_t) o[68],
        .go_get_component_type_offset      = (uintptr_t) o[69],
        .rect_transform_get_world_corners_offset = (uintptr_t) o[70],
        .ui_image_get_sprite_offset        = (uintptr_t) o[71],
        .sprite_get_texture_offset         = (uintptr_t) o[72],
        .initial_res_pct                   = (int) initial_res_pct,
        .initial_hide_logo                 = (initial_hide_photo_logo == JNI_TRUE),
    };
    return res_install_hooks(&cfg) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setRenderResolutionOverride(JNIEnv *env, jclass clazz, jint pct) {
    (void) env;
    (void) clazz;
    res_set_override_pct((int) pct);
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setHidePhotoModeLogo(JNIEnv *env, jclass clazz, jboolean hide) {
    (void) env;
    (void) clazz;
    res_set_hide_photo_logo(hide == JNI_TRUE);
}

JNIEXPORT jstring JNICALL
Java_tools_alamobile_mod_NativeBridge_getRenderResolutionDiagStatus(JNIEnv *env, jclass clazz) {
    (void) clazz;
    char buf[256];
    res_get_diag_status(buf, sizeof(buf));
    return (*env)->NewStringUTF(env, buf);
}

// 抗锯齿覆盖（aa_hook）：现代 TAA Shader / SMAA / MSAA（分辨率与 superResRT 由 res_hook 独占管理）。
// 为避免 JNI 参数过多，所有 RVA 通过 jlongArray offsets 按固定下标传入（117 项）。
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_initHardwareAa(JNIEnv *env, jclass clazz,
                                                     jint initial_mode,
                                                     jstring taa_bundle_path,
                                                     jlongArray offsets_arr) {
    (void) clazz;
    if (offsets_arr == NULL) return JNI_FALSE;
    jsize len = (*env)->GetArrayLength(env, offsets_arr);
    if (len < 117) {
        LOGE("initHardwareAa: offsets array too short (%d)", (int) len);
        return JNI_FALSE;
    }
    jlong o[117] = {0};
    (*env)->GetLongArrayRegion(env, offsets_arr, 0, 117, o);

    aa_hook_config_t cfg = {
        .initial_mode = (int) initial_mode,
        .taa_bundle_path = {0},
        .set_quality_level_1_offset       = (uintptr_t) o[0],
        .set_quality_level_2_offset       = (uintptr_t) o[1],
        .get_anti_aliasing_offset         = (uintptr_t) o[2],
        .set_anti_aliasing_offset         = (uintptr_t) o[3],
        .beautify_on_render_image_offset  = (uintptr_t) o[4],
        .beautify_update_props_offset     = (uintptr_t) o[5],
        .beautify_update_sharpen_offset   = (uintptr_t) o[6],
        .graphics_blit_2_offset           = (uintptr_t) o[7],
        .graphics_blit_mat_offset         = (uintptr_t) o[8],
        .camera_get_main_offset           = (uintptr_t) o[9],
        .camera_get_target_tex_offset     = (uintptr_t) o[10],
        .camera_set_target_tex_offset     = (uintptr_t) o[11],
        .camera_get_depth_offset          = (uintptr_t) o[12],
        .camera_set_depth_offset          = (uintptr_t) o[13],
        .camera_set_culling_mask_offset   = (uintptr_t) o[14],
        .camera_set_clear_flags_offset    = (uintptr_t) o[15],
        .camera_set_bg_color_offset       = (uintptr_t) o[16],
        .camera_set_occlusion_offset      = (uintptr_t) o[17],
        .camera_get_allow_hdr_offset      = (uintptr_t) o[18],
        .camera_set_allow_hdr_offset      = (uintptr_t) o[19],
        .camera_set_allow_msaa_offset     = (uintptr_t) o[20],
        .camera_get_depth_mode_offset     = (uintptr_t) o[21],
        .camera_set_depth_mode_offset     = (uintptr_t) o[22],
        .camera_add_cmdbuf_offset         = (uintptr_t) o[23],
        .camera_remove_cmdbuf_offset      = (uintptr_t) o[24],
        .component_get_game_object_offset = (uintptr_t) o[25],
        .go_ctor_name_offset              = (uintptr_t) o[26],
        .go_get_component_type_offset     = (uintptr_t) o[27],
        .go_add_component_type_offset     = (uintptr_t) o[28],
        .behaviour_get_enabled_offset     = (uintptr_t) o[29],
        .behaviour_set_enabled_offset     = (uintptr_t) o[30],
        .object_destroy_offset            = (uintptr_t) o[31],
        .object_dont_destroy_offset       = (uintptr_t) o[32],
        .rt_ctor_5_offset                 = (uintptr_t) o[33],
        .rt_create_offset                 = (uintptr_t) o[34],
        .rt_is_created_offset             = (uintptr_t) o[35],
        .rt_release_offset                = (uintptr_t) o[36],
        .rt_set_aa_offset                 = (uintptr_t) o[37],
        .rt_set_use_mipmap_offset         = (uintptr_t) o[38],
        .rt_set_auto_mips_offset          = (uintptr_t) o[39],
        .cmdbuf_ctor_offset               = (uintptr_t) o[40],
        .cmdbuf_blit_rti_offset           = (uintptr_t) o[41],
        .cmdbuf_release_offset            = (uintptr_t) o[42],
        .rti_ctor_builtin_offset          = (uintptr_t) o[43],
        .rti_ctor_tex_offset              = (uintptr_t) o[44],
        .screen_get_width_offset          = (uintptr_t) o[45],
        .screen_get_height_offset         = (uintptr_t) o[46],
        .sysinfo_max_tex_size_offset      = (uintptr_t) o[47],
        .sysinfo_gfx_type_offset          = (uintptr_t) o[48],
        .sysinfo_supports_rt_fmt_offset   = (uintptr_t) o[49],
        .ppl_init_offset                  = (uintptr_t) o[50],
        .ppl_reset_history_offset         = (uintptr_t) o[51],
        .resources_find_all_offset        = (uintptr_t) o[52],
        .resources_load_type_offset       = (uintptr_t) o[53],
        .texture_get_mipmap_count_offset  = (uintptr_t) o[54],
        .texture_get_filter_mode_offset   = (uintptr_t) o[55],
        .texture_set_filter_mode_offset   = (uintptr_t) o[56],
        .texture_set_wrap_mode_offset     = (uintptr_t) o[57],
        .texture_get_aniso_level_offset   = (uintptr_t) o[58],
        .texture_set_aniso_level_offset   = (uintptr_t) o[59],
        .renderer_get_mv_mode_offset      = (uintptr_t) o[60],
        .renderer_set_mv_mode_offset      = (uintptr_t) o[61],
        .behaviour_is_active_enabled_offset = (uintptr_t) o[62],
        .display_get_main_offset            = (uintptr_t) o[63],
        .display_get_system_width_offset    = (uintptr_t) o[64],
        .display_get_system_height_offset   = (uintptr_t) o[65],
        .screen_set_resolution_offset       = (uintptr_t) o[66],
        .apply_chosen_resolution_offset     = (uintptr_t) o[67],
        .ab_load_from_file_async_offset     = (uintptr_t) o[68],
        .ab_create_req_get_bundle_offset    = (uintptr_t) o[69],
        .ab_load_asset_async_offset         = (uintptr_t) o[70],
        .ab_req_get_asset_offset            = (uintptr_t) o[71],
        .camera_get_clear_flags_offset      = (uintptr_t) o[72],
        .camera_get_all_count_offset        = (uintptr_t) o[73],
        .camera_get_all_cameras_offset      = (uintptr_t) o[74],
        .camera_get_allow_msaa_offset       = (uintptr_t) o[75],
        .camera_set_use_jittered_transparent_offset = (uintptr_t) o[76],
        .shader_get_is_supported_offset     = (uintptr_t) o[77],
        .component_get_transform_offset     = (uintptr_t) o[78],
        .transform_get_root_offset          = (uintptr_t) o[79],
        .object_get_name_offset             = (uintptr_t) o[80],
        .material_has_property_str_offset   = (uintptr_t) o[81],
        .material_get_float_str_offset      = (uintptr_t) o[82],
        .material_set_float_str_offset      = (uintptr_t) o[83],
        .beautify_on_pre_cull_offset        = (uintptr_t) o[84],
        .beautify_on_post_render_offset     = (uintptr_t) o[85],
        .camera_get_proj_offset             = (uintptr_t) o[86],
        .camera_set_proj_offset             = (uintptr_t) o[87],
        .camera_set_non_jittered_proj_offset = (uintptr_t) o[88],
        .camera_reset_proj_offset           = (uintptr_t) o[89],
        .camera_get_pixel_w_offset          = (uintptr_t) o[90],
        .camera_get_pixel_h_offset          = (uintptr_t) o[91],
        .camera_get_ortho_offset            = (uintptr_t) o[92],
        .rt_get_width_offset                = (uintptr_t) o[93],
        .rt_get_height_offset               = (uintptr_t) o[94],
        .rt_get_format_offset               = (uintptr_t) o[95],
        .mat_ctor_shader_offset             = (uintptr_t) o[96],
        .mat_set_vector_str_offset          = (uintptr_t) o[97],
        .shader_set_global_tex_str_offset   = (uintptr_t) o[98],
        .mat_set_texture_str_offset         = (uintptr_t) o[99],
        .graphics_blit_mat_pass_offset      = (uintptr_t) o[100],
        .object_set_hide_flags_offset       = (uintptr_t) o[101],
        .graphics_copy_texture_offset       = (uintptr_t) o[102],
        .planar_update_probe_settings_offset = (uintptr_t) o[103],
        .shader_property_to_id_offset       = (uintptr_t) o[104],
        .mat_set_texture_id_offset          = (uintptr_t) o[105],
        .mat_set_float_id_offset            = (uintptr_t) o[106],
        .mat_set_vector_id_offset           = (uintptr_t) o[107],
        .shader_set_global_tex_id_offset    = (uintptr_t) o[108],
        .camera_fire_on_pre_cull_offset     = (uintptr_t) o[109],
        .camera_fire_on_post_render_offset  = (uintptr_t) o[110],
        .cmdbuf_clear_offset                = (uintptr_t) o[111],
        .cmdbuf_blit_rti_mat_pass_offset    = (uintptr_t) o[112],
        .cmdbuf_set_global_tex_id_offset    = (uintptr_t) o[113],
        .camera_get_w2c_matrix_offset       = (uintptr_t) o[114],
        .gl_get_gpu_proj_offset             = (uintptr_t) o[115],
        .cmdbuf_set_global_tex_sub_offset   = (uintptr_t) o[116],
    };
    if (taa_bundle_path != NULL) {
        const char *utf = (*env)->GetStringUTFChars(env, taa_bundle_path, NULL);
        if (utf != NULL) {
            snprintf(cfg.taa_bundle_path, sizeof(cfg.taa_bundle_path), "%s", utf);
            (*env)->ReleaseStringUTFChars(env, taa_bundle_path, utf);
        }
    }
    return aa_install_hooks(&cfg) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setHardwareAaMode(JNIEnv *env, jclass clazz,
                                                        jint mode) {
    (void) env;
    (void) clazz;
    aa_set_mode((int) mode);
}

JNIEXPORT jstring JNICALL
Java_tools_alamobile_mod_NativeBridge_getAaDiagStatus(JNIEnv *env, jclass clazz) {
    (void) clazz;
    char buf[256] = {0};
    aa_format_diag_status(buf, sizeof(buf));
    return (*env)->NewStringUTF(env, buf);
}

// ── Unity C# 异常/错误只读捕手（写入 ala_tool_native.log）──
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_initUnityLogHook(JNIEnv *env, jclass clazz,
                                                       jlong has_log_callback,
                                                       jlong call_log_callback) {
    (void) env;
    (void) clazz;
    unity_log_hook_config_t cfg = {
        .has_log_callback_offset = (uintptr_t) has_log_callback,
        .call_log_callback_offset = (uintptr_t) call_log_callback,
    };
    return unity_log_install_hooks(&cfg) ? JNI_TRUE : JNI_FALSE;
}

// ── 显示实际赛道边界（track_limits_hook）──
JNIEXPORT jboolean JNICALL
Java_tools_alamobile_mod_NativeBridge_initTrackLimits(JNIEnv *env, jclass clazz,
                                                      jlong mwm_start,
                                                      jlong mwm_fixed_update,
                                                      jlong mwm_on_destroy,
                                                      jlong mwm_find_collider,
                                                      jboolean initial_enabled) {
    (void) env;
    (void) clazz;
    track_limits_hook_config_t cfg = {
        .mwm_start_offset         = (uintptr_t) mwm_start,
        .mwm_fixed_update_offset  = (uintptr_t) mwm_fixed_update,
        .mwm_on_destroy_offset    = (uintptr_t) mwm_on_destroy,
        .mwm_find_collider_offset = (uintptr_t) mwm_find_collider,
        .initial_enabled          = (initial_enabled == JNI_TRUE),
    };
    return track_limits_install_hooks(&cfg) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_tools_alamobile_mod_NativeBridge_setTrackLimitsActive(JNIEnv *env, jclass clazz,
                                                           jboolean active) {
    (void) env;
    (void) clazz;
    track_limits_set_active(active == JNI_TRUE ? 1 : 0);
}
