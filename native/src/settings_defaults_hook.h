#ifndef SETTINGS_DEFAULTS_HOOK_H
#define SETTINGS_DEFAULTS_HOOK_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * 游戏「新安装默认设置」覆写。
 *
 * 原理：游戏在无存档时（`MenuUIAnimator.Awake` / `GlobalVariables.retrievePlayerSettings`
 * 中 `loadPlayerSettings()` 返回 false）才会新建 `settingsValues` 并调用
 * `GlobalVariables.initializeSettingValuesForOpenGl()`（或 Vulkan 版）灌入出厂默认值。
 * 这里 hook 这两个初始化函数：orig 跑完后把 `GlobalVariables.sV` 里指定的字段
 * 覆写为模块期望的默认值，并在 `PlayerPrefs` 尚未设置 `"SelFlag"` 时写入默认国家
 * `"cn"`（中国，与游戏 `Resources/country` 中的全小写 `code` 一致）并立即 `Save()`，
 * 避免新安装第一次进计时赛/限时挑战/多人起名时弹出国家选择窗。
 * **已有存档的用户完全不受影响**（那两个初始化函数不会被调用，且写入前带
 * `!PlayerPrefs.HasKey("SelFlag")` 保护）。
 *
 * 覆写字段（settingsValues 8.1.0 偏移，dump.cs）：
 *   0x10 _graphicsQuality      = 2 (High)       画质：高
 *   0x14 _graphicsReflection   = 0 (Off)        实时反射：关
 *   0x18 _graphicsResolution   = 3 (Ultra)      分辨率：极致
 *   0x1C _graphicsOpponents    = 4 (=22 人)     玩家数量：22
 *   0x20 _graphicsFramerate    = 1 (60)         帧率：60
 *   0x24 _graphicsShadow       = 0 (Off)        实时阴影：关
 *   0x28 _graphicsSpecialFx    = 0 (Off)        特效：关
 *   0x2C _gameControlLayout    = 0 (Tilt)       控制：陀螺仪
 *   0x30 _gameRacingLine       = 1 (On)         赛车线：开
 *   0x34 _gameAutoBrake        = 0 (Off)        刹车辅助：关
 *   0x38 _gameAutoSteer        = 0.0f           转向辅助：关
 *   0x3C _gamePenalties        = 0 (Off)        处罚：关
 *   0x40 _gameRaceLength       = 0 (3 laps)     比赛长度：3 laps
 *   0x44 _gameDamages          = 0 (Off)        车损：关
 *   0x48 _gameFailures         = 0 (Off)        故障：关
 *   0x4C _gameDifficulty       = 100            难度：100
 *   0x50 _gameSafetyCar        = 1 (On)         安全车：开
 *   0x54 _gameDriveMode        = 1 (Simulation) 汽车动力学：模拟
 *   0x58 _gameFuelConsumption  = 1 (On)         燃料：开
 *   0x6C _gameWeather          = 1 (Sunny)      天气：晴天
 *   0x90 _androidUsesGiro      = usableGyro ? 1 : 0 （仅 Android 硬件陀螺仪+重力传感器与 Unity supportsGyroscope 均可用时勾选；否则彻底隐藏控制设置中的使用陀螺仪 UI，且冷启动/读档强制 _androidUsesGiro=0 走重力感应，不改动非 Tilt 控制模式）
 *   0x94 _cameraTiltEnabled    = 0              摄像机跟随倾斜：不勾选
 */
typedef struct {
    uintptr_t initialize_settings_opengl_offset;
    uintptr_t initialize_settings_vulkan_offset;
    uintptr_t load_player_settings_offset;
    uintptr_t control_adjust_start_offset;
    uintptr_t control_adjust_android_uses_gyro_offset;
    uint32_t  control_adjust_gyro_option_field;
    uintptr_t menu_process_auth_offset;
    uintptr_t menu_first_conn_no_offset;
    int       android_hw_gyro; // -1=未检测(退回Unity) 0=无硬件陀螺仪/重力传感器 1=可用
} settings_defaults_config_t;

bool settings_defaults_install_hooks(const settings_defaults_config_t *cfg);

#ifdef __cplusplus
}
#endif

#endif // SETTINGS_DEFAULTS_HOOK_H
