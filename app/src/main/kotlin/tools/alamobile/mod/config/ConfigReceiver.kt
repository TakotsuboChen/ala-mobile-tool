package tools.alamobile.mod.config

import tools.alamobile.mod.util.Logger
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.io.File
import org.json.JSONObject
import tools.alamobile.mod.overlay.OverlayManager

/**
 * 接收 ConfigActivity 发来的配置更新广播，写入游戏进程自己的
 * getExternalFilesDir（游戏进程天然可写，绕开包可见性和 scoped storage）。
 *
 * 广播方案：ConfigActivity（模块进程）改配置 → 写模块 filesDir 备份 +
 * 发定向广播 Intent(ACTION).setPackage(gamePkg) 带 JSON → 系统直接派发给
 * 游戏包，不查 PackageManager 可见性 → 游戏进程 ConfigReceiver 收到 →
 * 合并写自己 externalFilesDir（保留游戏进程已有的 position 字段）→
 * OverlayManager 读同一路径生效 + notifyConfigChanged 触发重建。
 *
 * 合并写：广播 JSON 不含 position 三字段（ConfigActivity 不管 position，
 * position 由游戏进程拖拽时 saveOverlayPosition 写）。ConfigReceiver 收到
 * 后读已有 JSON，用 incoming 覆盖非 position 字段，position 字段保留
 * 游戏进程已有——否则直接 writeText 覆盖会丢失拖拽保存的 position。
 *
 * 首次安装/首次启动时 receiver 还没注册（要等 onPackageReady），读到默认值；
 * 用户改一次配置后重启游戏，receiver 接收并写入，之后即时生效。
 */
class ConfigReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_CONFIG_UPDATE = "tools.alamobile.mod.CONFIG_UPDATE"
        const val ACTION_LIVERY_UPDATE = "tools.alamobile.mod.LIVERY_UPDATE"
        const val EXTRA_JSON = "json"
        private const val FILE_NAME = "ala_tool_config.json"
        private const val TAG = "AlaMobileTool"

        // position 字段由游戏进程持有（拖拽时 saveOverlayPosition 写），
        // ConfigActivity 广播的 JSON 不含这三字段。合并时跳过，保留游戏进程已有值。
        // 定义在 ModConfig.POSITION_KEYS，这里复用避免重复维护。
        private val POSITION_KEYS = ModConfig.POSITION_KEYS

        // 进程级幂等标记：已成功执行过一次解锁后，后续修改踏板/TC/ABS 等无关配置
        // 发广播时不再重复调 forceUnlockNow()；仅当用户关掉再开时重置。
        private val unlockAppliedInProcess = java.util.concurrent.atomic.AtomicBoolean(false)

        fun markUnlockApplied() {
            unlockAppliedInProcess.set(true)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (tools.alamobile.mod.update.ForceUpdateGate.isActive) {
            Logger.w(TAG, "ConfigReceiver: ForceUpdateGate active, ignoring ${intent.action}")
            return
        }
        if (intent.action == ACTION_LIVERY_UPDATE) {
            Logger.i(TAG, "ConfigReceiver: received $ACTION_LIVERY_UPDATE in ${context.packageName}")
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.notifyLiveryUpdateSafe(
                    Logger.gameMediaDir(context).absolutePath
                )
            } else {
                Logger.w(TAG, "ConfigReceiver: livery update ignored, NativeBridge unavailable")
            }
            return
        }
        if (intent.action != ACTION_CONFIG_UPDATE) return
        val json = intent.getStringExtra(EXTRA_JSON)
        if (json.isNullOrEmpty()) {
            Logger.w(TAG, "ConfigReceiver: empty json")
            return
        }
        try {
            // 用游戏进程自己 context 的 externalFilesDir——游戏进程天然可写，
            // 无需权限，无 scoped storage 限制。OverlayManager 后续读同一路径。
            val dir = context.getExternalFilesDir(null)
            if (dir == null) {
                Logger.w(TAG, "ConfigReceiver: externalFilesDir null")
                return
            }
            val file = File(dir, FILE_NAME)

            // 合并写：读已有 JSON（拖拽保存的 position 在里面），用 incoming
            // 覆盖非 position 字段，position 字段保留游戏进程已有。
            val existing = if (file.exists()) {
                try {
                    JSONObject(file.readText())
                } catch (_: Throwable) {
                    JSONObject()
                }
            } else {
                JSONObject()
            }
            val incoming = JSONObject(json)
            for (key in incoming.keys()) {
                if (key !in POSITION_KEYS) {
                    existing.put(key, incoming[key])
                }
            }
            file.writeText(existing.toString(2))
            Logger.i(
                TAG,
                "ConfigReceiver: merged ${json.length} bytes to ${file.absolutePath} " +
                    "pedalMode_in=${incoming.optString("pedal_mode", "?")} " +
                    "pedalMode_written=${existing.optString("pedal_mode", "?")} " +
                    "ts=${java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())}"
            )

            // 通知 OverlayManager 重建——PedalOverlayView 构造拷 settings 快照，
            // 光写文件不够，必须重建 view 才能让新配置流进去。post 到主线程
            // 保证 UI 操作（removeView/addView）在主线程执行。
            // 传入广播 JSON：rebuild 优先用它解析（比 readFromTargetProcess 读
            // daemon 更及时——daemon 可能是旧值，见 M41 根因）。
            OverlayManager.notifyConfigChanged(json)

            // 实时同步「解锁付费内容」开关：
            // 1) 更新 Java 层 BillingHook 门控；
            // 2) 从关切到开（或本进程尚未成功解锁）时热调 NativeBridge.forceUnlockNow()，
            //    让用户在游戏运行中切回模块开开关也能即时生效，无需强杀重启。
            val enableUnlock = incoming.optBoolean(ModConfig.KEY_ENABLE_UNLOCK, ModConfig.DEFAULT_ENABLE_UNLOCK)
            tools.alamobile.mod.hook.BillingHook.unlockEnabled = enableUnlock
            if (!enableUnlock) {
                unlockAppliedInProcess.set(false)
            } else if (!unlockAppliedInProcess.get() && tools.alamobile.mod.NativeBridge.isAvailable) {
                try {
                    val unlocked = tools.alamobile.mod.NativeBridge.forceUnlockNow()
                    if (unlocked) {
                        unlockAppliedInProcess.set(true)
                    }
                    Logger.i(TAG, "ConfigReceiver: hot forceUnlockNow returned $unlocked")
                } catch (e: Throwable) {
                    Logger.w(TAG, "ConfigReceiver: hot forceUnlockNow failed: ${e.message}")
                }
            }

            // 实时同步 TC/ABS 开关到 native g_config——ConfigActivity（模块进程）
            // 改了 TC/ABS 后，广播到达游戏进程，这里立刻调 native 更新 g_config，
            // proxy_player_controls_update 下一帧就用新值写 tclEnable/absEnable。
            // enable_tc 已是派生值（写入端 ViewModel 按 tc_mode/tc_strength 派生）。
            val enableTc = incoming.optBoolean("enable_tc", true)
            val enableAbs = incoming.optBoolean("enable_abs", true)
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setTcAbs(enableTc, enableAbs)
                Logger.i(TAG, "ConfigReceiver: setTcAbs enableTc=$enableTc enableAbs=$enableAbs")
            }

            // 实时同步自动 DRS/AA 开关——hook 常驻（信号旁路式，见 drs_hook.c），
            // 游戏运行中拨开关立即生效，不需要重装 hook。
            val enableAutoDrs = incoming.optBoolean("enable_auto_drs", false)
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setDRSActiveSafe(enableAutoDrs)
                Logger.i(TAG, "ConfigReceiver: setDRSActive $enableAutoDrs")
            }

            // 实时同步「自锁式超车按键」开关——hook 恒装上（信号旁路式，见
            // overtake_hook.c），游戏运行中拨开关立即生效，不需要重装 hook。
            val enableOvertakeLatch = incoming.optBoolean("enable_latch_overtake", false)
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setOvertakeLatchSafe(enableOvertakeLatch)
                Logger.i(TAG, "ConfigReceiver: setOvertakeLatch $enableOvertakeLatch")
            }

            // 实时同步「禁止删除下一圈成绩」开关——hook 恒装上（信号旁路式，见
            // next_lap_hook.c），游戏运行中拨开关立即生效，不需要重装 hook。
            val enableProtectNextLap = incoming.optBoolean("enable_protect_next_lap", false)
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setProtectNextLapSafe(enableProtectNextLap)
                Logger.i(TAG, "ConfigReceiver: setProtectNextLap $enableProtectNextLap")
            }

            // 实时同步「显示赛道边界」开关——hook 恒装上（见 track_limits_hook.c），
            // 赛道内拨开关即刻显示/隐藏（首次开启时懒构建贴地蓝带 Mesh）。
            val showTrackLimits = incoming.optBoolean(
                ModConfig.KEY_SHOW_TRACK_LIMITS,
                ModConfig.DEFAULT_SHOW_TRACK_LIMITS
            )
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setTrackLimitsActiveSafe(showTrackLimits)
                Logger.i(TAG, "ConfigReceiver: setTrackLimitsActive $showTrackLimits")
            }

            // 实时同步「解除最大转向角度限制」开关——hook 恒装上（信号旁路式，见
            // steer_limit_hook.c），游戏运行中拨开关立即生效，不需要重装 hook。
            val enableUnlockSteerAngle = incoming.optBoolean("enable_unlock_steer_angle", false)
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setUnlockSteerAngleSafe(enableUnlockSteerAngle)
                Logger.i(TAG, "ConfigReceiver: setUnlockSteerAngle $enableUnlockSteerAngle")
            }

            // 实时同步「强制全局 120 FPS」开关——hook 恒装上（见 fps_unlock_hook.c），
            // 运行中拨开关立即生效，不需要重装 hook。
            // ⚠️ 广播里缺该键时回落默认 false（本功能默认关）。
            val enableForce120Fps = incoming.optBoolean(
                "enable_force_120_fps",
                ModConfig.DEFAULT_ENABLE_FORCE_120_FPS
            )
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setForce120FpsSafe(enableForce120Fps)
                Logger.i(TAG, "ConfigReceiver: setForce120Fps $enableForce120Fps")
            }

            // 实时同步 TC 档位（强度插值 + 时机 ε/minSPD 配对覆写）——游戏运行中改档立即生效。
            // **必须经 tcEffectiveParams 按 tc_mode 派生**：mode=default 时无视
            // 缓存的 strength/timing（记忆值）恒为原厂透传，否则"调回游戏默认"
            // 永远恢复不了原生行为。旧广播 JSON（无新键）落到默认，与旧行为一致。
            val tcMode = ModConfig.TcMode.from(incoming.optString("tc_mode", "default"))
            val (tcMix, tcEps, tcMinspd) = ModConfig.tcEffectiveParams(
                tcMode,
                ModConfig.TcStrength.from(incoming.optString("tc_strength", "stock")),
                ModConfig.TcTiming.from(incoming.optString("tc_timing", "default"))
            )
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                val tcCustom = tcMode == ModConfig.TcMode.CUSTOM
                tools.alamobile.mod.NativeBridge.setTcParams(tcCustom, tcMix, tcEps, tcMinspd)
                Logger.i(TAG, "ConfigReceiver: setTcParams custom=$tcCustom mix=$tcMix eps=$tcEps minspd=$tcMinspd")
            }

            // 实时同步 ABS 档位（干预强度 b 覆写 + 制动压力输入端缩放）——
            // 与 TC 档位同构：**必须经 absEffectiveParams 按 abs_mode 派生**，
            // mode=default 恒为原厂透传（bOverride=-1），否则"调回游戏默认"
            // 恢复不了原生行为。旧广播 JSON（无新键）落到默认，与旧行为一致。
            // v5：abs_pressure（brakeScale）与 ABS 模式/档位完全无关，
            // 任意状态下全局生效（输入请求等比缩放，native 不碰 tempBrakeF 链）。
            val absMode = ModConfig.AbsMode.from(incoming.optString("abs_mode", "default"))
            val (absMix, absBOverride, brakeScale) = ModConfig.absEffectiveParams(
                absMode,
                ModConfig.AbsStrength.from(incoming.optString("abs_strength", "stock")),
                incoming.optDouble("abs_pressure", 1.0).toFloat().coerceIn(0.5f, 1f)
            )
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                val absCustom = absMode == ModConfig.AbsMode.CUSTOM
                tools.alamobile.mod.NativeBridge.setAbsParams(absCustom, absMix, absBOverride, brakeScale)
                Logger.i(TAG, "ConfigReceiver: setAbsParams custom=$absCustom mix=$absMix bOverride=$absBOverride brakeScale=$brakeScale")
            }

            // 实时同步滑移率反馈（振感/视觉）——native 侧每物理帧采样 4 轮的
            // slipRatio/slipAngle 与载荷自适应峰值，算出**两条独立归一化通道**
            //（纵向 |σ|/maxSlip 可满振、横向 |α|/maxAngle 硬封顶 1/4）并取大，
            // 只有 enabled 时才算；disabled 时开销为零。起振点（0.40）与峰值处
            // 电平（0.25）是用户规格，写在 native 常量里，不在配置层。
            // 最大振动强度作用于 Java 侧的振幅/时长，不传 native（native 只出 0..1 电平）。
            val slipMode = ModConfig.SlipFeedbackMode.from(
                incoming.optString("slip_feedback_mode", "off")
            )
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setSlipFeedbackParams(
                    slipMode != ModConfig.SlipFeedbackMode.OFF,
                    ModConfig.SLIP_FEEDBACK_FULL_Z
                )
                Logger.i(
                    TAG,
                    "ConfigReceiver: setSlipFeedbackParams mode=$slipMode " +
                        "fullZ=${ModConfig.SLIP_FEEDBACK_FULL_Z}"
                )
            }

            // 实时同步路肩振感反馈开关——native 侧每物理帧读玩家车 4 轮的
            // materialIndex(0x2E8)，== -5（= 游戏自己判定的"在路肩上"，与路肩音
            // 逐帧同步）时按车速出电平与颗粒率。disabled 时开销为零。
            // 强度/颗粒率常量在 native/src/kerb_haptic.c，不在此下发。
            val kerbOn = incoming.optBoolean("kerb_haptic_enabled", true)
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setKerbHapticEnabled(kerbOn)
                Logger.i(TAG, "ConfigReceiver: setKerbHapticEnabled on=$kerbOn")
            }

            // 圈辅助配置同步（围场积分加成 / 零辅助金标数据源）——
            // 用户在游戏运行中改踏板模式/TC 档/ABS 档，必须立刻让 native 知道：
            // 否则"这一圈中途改过配置"检测不到，会把不一致的圈当成一致上报。
            // ⚠️ 走**原始配置四维**（不派生"关/低"），与 AlaMobileModule 启动路径一致。
            try {
                val pedalModeForAssist = ModConfig.PedalMode.from(incoming.optString("pedal_mode", "off"))
                tools.alamobile.mod.NativeBridge.setLapAssistConfigSafe(
                    ModConfig.LapAssistConfig(
                        pedalMode = pedalModeForAssist,
                        tcCustom = tcMode == ModConfig.TcMode.CUSTOM,
                        tcStrength = ModConfig.TcStrength.from(incoming.optString("tc_strength", "stock")),
                        absCustom = absMode == ModConfig.AbsMode.CUSTOM,
                        absStrength = ModConfig.AbsStrength.from(incoming.optString("abs_strength", "stock")),
                    )
                )
                Logger.i(
                    TAG,
                    "ConfigReceiver: setLapAssistConfig pedal=$pedalModeForAssist tcCustom=${tcMode == ModConfig.TcMode.CUSTOM} absCustom=${absMode == ModConfig.AbsMode.CUSTOM}"
                )
            } catch (e: Throwable) {
                Logger.w(TAG, "ConfigReceiver: setLapAssistConfig failed: ${e.message}")
            }

            // 实时同步音乐替换开关——用户从配置页切到游戏时即时生效。
            // 需要 native 可用（mute 游戏音乐靠 native hook 静音 AudioSource）。
            val enableMusicReplace = incoming.optBoolean("enable_music_replace", false)
            tools.alamobile.mod.MusicPlayer.setEnabled(enableMusicReplace)
            Logger.i(TAG, "ConfigReceiver: MusicPlayer.setEnabled=$enableMusicReplace")

            // 实时同步 V10 引擎声浪开关——用户从配置页切到游戏时即时生效。
            // 需要 native 可用（静音开场 introSound 靠 native hook）。
            val enableV10Sound = incoming.optBoolean("enable_v10_sound", false)
            tools.alamobile.mod.IntroSoundPlayer.setEnabled(enableV10Sound)
            Logger.i(TAG, "ConfigReceiver: IntroSoundPlayer.setEnabled=$enableV10Sound")

            // 实时同步渲染分辨率覆盖、去照相模式 Logo 与抗锯齿覆盖——下帧 UnityMain 自动刷新。
            val renderResMode = ModConfig.RenderResolutionMode.from(
                incoming.optString(ModConfig.KEY_RENDER_RESOLUTION_MODE, ModConfig.DEFAULT_RENDER_RESOLUTION_MODE.value)
            )
            val renderResPctRaw = incoming.optInt(
                ModConfig.KEY_RENDER_RESOLUTION_PERCENT,
                ModConfig.DEFAULT_RENDER_RESOLUTION_PERCENT
            )
            val renderResPct = ModConfig.effectiveRenderResolutionPct(renderResMode, renderResPctRaw)
            val hidePhotoModeLogo = incoming.optBoolean(
                ModConfig.KEY_HIDE_PHOTO_MODE_LOGO,
                ModConfig.DEFAULT_HIDE_PHOTO_MODE_LOGO
            )
            val hardwareAaMode = ModConfig.HardwareAaMode.from(
                incoming.optString(ModConfig.KEY_HARDWARE_AA_MODE, ModConfig.DEFAULT_HARDWARE_AA_MODE.value)
            )
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setRenderResolutionOverrideSafe(renderResPct)
                tools.alamobile.mod.NativeBridge.setHidePhotoModeLogoSafe(hidePhotoModeLogo)
                tools.alamobile.mod.NativeBridge.setHardwareAaModeSafe(hardwareAaMode)
                Logger.i(TAG, "ConfigReceiver: setRenderResolutionOverride=$renderResPct% hidePhotoLogo=$hidePhotoModeLogo setHardwareAaMode=$hardwareAaMode")
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    if (tools.alamobile.mod.NativeBridge.isAvailable) {
                        Logger.i(TAG, "aa_diag: ${tools.alamobile.mod.NativeBridge.getAaDiagStatusSafe()}")
                    }
                }, 1500L)
            }

            // 实时同步"隐藏游戏原生油门/刹车按钮"开关——
            // native 层 hide_pedals_tick 据此启停查找 + SetActive（全在 Unity 脚本线程）。
            val hideGamePedals = incoming.optBoolean("hide_game_pedals", false)
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                tools.alamobile.mod.NativeBridge.setHidePedalsEnabled(hideGamePedals)
                Logger.i(TAG, "ConfigReceiver: setHidePedalsEnabled=$hideGamePedals")
                tools.alamobile.mod.NativeBridge.refreshLiveriesSafe(
                    Logger.gameMediaDir(context).absolutePath
                )
            }

            // TC/ABS 介入指示灯开关——无需 native 同步（开关只控制 Java 层
            // TcAbsIndicatorView 的创建），OverlayManager.notifyConfigChanged
            // 重建时读最新 JSON 创建/移除 view。
        } catch (e: Throwable) {
            Logger.e(TAG, "ConfigReceiver: write failed", e)
        }
    }
}
