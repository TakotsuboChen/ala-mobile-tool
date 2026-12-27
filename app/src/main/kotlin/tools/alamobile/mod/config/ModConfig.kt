package tools.alamobile.mod.config

import tools.alamobile.mod.util.Logger
import android.content.Context
import android.content.Intent
import android.os.Environment
import org.json.JSONObject
import java.io.File
import tools.alamobile.mod.overlay.OverlayPosition

/**
 * JSON-backed configuration for Ala Mobile Tool.
 *
 * The ConfigActivity writes settings to a JSON file in external storage
 * so the target game process can read the same file without relying on
 * deprecated [Context.MODE_WORLD_READABLE].
 */
object ModConfig {

    private const val TAG = "AlaMobileTool"
    private const val FILE_NAME = "ala_tool_config.json"
    private const val MODULE_PACKAGE = "tools.alamobile.mod"

    // 目标游戏包名（仅共存版；官版已于 2026-10-18 停止维护）。
    // ConfigActivity（模块进程）写配置时需通过 createPackageContext 拿到游戏包的
    // externalFilesDir，才能让游戏进程读到——因为 Android 11+ scoped storage 下
    // 两个进程的 externalFilesDir 是不同沙箱，按 packageName 分流会让它们读写
    // 不同文件。
    private val GAME_PACKAGES = setOf(
        "com.Takotsubo.AlamobileFormula"
    )

    // 内置 NPatch 单轨下，游戏侧通过 ConfigProvider / 跨包信箱 / 定向广播三通道同步配置。

    // 配置写入时刻（epoch millis）。三存储通道（remote prefs / ConfigProvider /
    // 游戏本地 externalFilesDir）都可能因跨进程时序持有陈旧快照（NPatch 实证
    // 2026-09-07：remote 955 字节旧 JSON 一票否决本地 1459 字节新 JSON，用户
    // 关 ABS 启动游戏读到的仍是开）——读取侧不能按固定优先级仲裁，必须比
    // saved_at 取最新。旧 JSON 无此字段 = 0（最旧），自然被淘汰。
    const val KEY_SAVED_AT = "saved_at"

    // Feature toggles
    const val KEY_ENABLE_AUTO_DRS = "enable_auto_drs"
    // 自锁式超车按键：把 OTK（超车）按钮从「按住才生效」改成「点一下切换」。
    // 只改按键抬落语义，是否允许开超车（ERS 解锁 / 电量）仍由游戏判定。
    const val KEY_ENABLE_LATCH_OVERTAKE = "enable_latch_overtake"
    // 禁止删除下一圈成绩：赛道后段（trackPercentage > 0.8）冲出赛道限制时，
    // 游戏会连带作废下一圈成绩。开启后只作废本圈（改写 InvalidateLap 的
    // trackPercentage 参数，让游戏自己走 <=0.8 分支）。
    const val KEY_ENABLE_PROTECT_NEXT_LAP = "enable_protect_next_lap"
    // 显示赛道边界：实时读取 TrackMaterial 物理网格外轮廓，在赛道中用蓝色线条描绘实际赛道边界。
    const val KEY_SHOW_TRACK_LIMITS = "show_track_limits"
    const val DEFAULT_SHOW_TRACK_LIMITS = false
    // 解除最大转向角度限制：游戏按车速把每只轮子的最大转向角往下压（车速越高
    // 能打的角度越小）。开启后丢弃 SetMaxSteeringAngle 的入参、改用静态基础
    // 转角，让轮子始终保有 prefab 里的原始最大转向角。默认关。
    const val KEY_ENABLE_UNLOCK_STEER_ANGLE = "enable_unlock_steer_angle"

    // 强制全局 120 FPS：游戏移动端「画面 → 帧率」下拉只有 30 / 60 两项，玩家
    // 永远够不到 120；但引擎本身支持三档（odometerHandler.setGameAndGraphicsVariables
    // 按 _graphicsFramerate 硬编码 30/60/120）。开启后模块 hook
    // Application.set_targetFrameRate，把入参 30/60 改写为 120，其它值透传。
    // **不写任何游戏字段** ⇒ 不污染存档、不影响设置页显示。
    // ⚠️ 只解决软件渲染上限；屏幕实际刷新率是另一层约束。见 native/src/fps_unlock_hook.h。
    const val KEY_ENABLE_FORCE_120_FPS = "enable_force_120_fps"
    /**
     * 「强制全局 120 FPS」的默认值（public，供 ConfigReceiver 兜底使用 ——
     * `Defaults` 是 private object）。
     * 默认关：本作 DynamicResolution 是禁用状态，没有自动降分辨率兜底，
     * 性能不足的机型强推 120 可能在 40~50 反复横跳、反而更差。
     */
    const val DEFAULT_ENABLE_FORCE_120_FPS = false

    // ── 以下 public 常量供早期路径/ConfigReceiver 的 `?: 兜底` 引用，避免
    //    与 `Defaults`（private）漂移。`Defaults` 里同名项直接引用它们。
    /** 隐藏游戏原生油门/刹车按钮默认值（2026-10-31 起默认开）。 */
    const val DEFAULT_HIDE_GAME_PEDALS = true
    /** V10 开场引擎声浪默认值（2026-10-31 起默认开）。 */
    const val DEFAULT_ENABLE_V10_SOUND = true
    /** 线性踏板模式默认值（2026-10-31 起默认双踏板）。 */
    val DEFAULT_PEDAL_MODE = PedalMode.DUAL
    /** 渲染分辨率覆盖默认值：默认不修改；自定义默认 100% 原生分辨率。 */
    val DEFAULT_RENDER_RESOLUTION_MODE = RenderResolutionMode.UNCHANGED
    const val DEFAULT_RENDER_RESOLUTION_PERCENT = 100
    const val RENDER_RESOLUTION_MIN_PERCENT = 50
    const val RENDER_RESOLUTION_MAX_PERCENT = 200
    /** 硬件抗锯齿覆盖默认值：默认不修改（完全透传游戏原生行为）。 */
    val DEFAULT_HARDWARE_AA_MODE = HardwareAaMode.UNCHANGED
    /** 去除照相模式的 Logo 默认值：默认关闭。 */
    const val DEFAULT_HIDE_PHOTO_MODE_LOGO = false
    /** 解锁付费内容默认值（2026-12-26 起默认开启，用户仍可在「配置 → 常规」手动关闭）。 */
    const val DEFAULT_ENABLE_UNLOCK = true

    const val KEY_DISABLE_AUTO_GEAR = "disable_auto_gear"
    const val KEY_ENABLE_MANUAL_SHIFT = "enable_manual_shift"
    const val KEY_ENABLE_UNLOCK = "enable_unlock"
    // 原生牵引力控制（TC）/ 防抱死（ABS）。默认开启。
    // 借"游戏手柄已连接"机制：非手柄模式下游戏默认关 TC/ABS，
    // 模块强制玩家车 tclEnable/absEnable 打开即可原生生效，且只作用玩家车
    //（IRDSPlayerControls 组件只挂玩家车）——不破坏陀螺仪/触摸转向，也顺手
    // 根治 M18 的 AI 误控（原生输入链路天然只处理玩家车）。
    const val KEY_ENABLE_TC = "enable_tc"
    const val KEY_ENABLE_ABS = "enable_abs"
    // TC 档位调节（v1 TC_LEVEL_DESIGN）：模式 + 强度 + 时机。
    // 游戏设置无任何 TC 参数可调（仅手柄生效的开关，且开关位被游戏每帧覆写），
    // 模块档位是移动端唯一 TC 调节途径。存字符串枚举值（非浮点），实机标定
    // 改预设表数值不动用户存档。
    const val KEY_TC_MODE = "tc_mode"
    const val KEY_TC_STRENGTH = "tc_strength"
    const val KEY_TC_TIMING = "tc_timing"
    // ABS 档位调节（ABS_LEVEL_DESIGN v2）：模式 + 干预强度 + 制动压力。
    // 干预强度 = pulse 释放深度 b(0x3E0) 绝对覆写——游戏默认配平（bias=60）下
    // b=0，pulse 帧完全泄压，方波 [F_base·Ω, 0] 平均 0.5（"全段几乎不锁死"
    // 过度保护的根源）；抬 b 抬方波平均 (1+b)/2。制动压力 = T_b(0x88) 等比
    // 缩放（F1 官方游戏同名 setup 项 80-100%），独立于 ABS 模式生效——修
    // "关 ABS 秒锁死"（制动基数远超抓地极限）。存字符串枚举 + 浮点，
    // 实机标定只改预设值不动用户存档。
    const val KEY_ABS_MODE = "abs_mode"
    const val KEY_ABS_STRENGTH = "abs_strength"
    const val KEY_ABS_PRESSURE = "abs_pressure"

    // 主菜单音乐替换开关：替换为 Hans Zimmer - F1
    const val KEY_ENABLE_MUSIC_REPLACE = "enable_music_replace"

    // V10 引擎声浪开关：替换开场动画的引擎声为 V10 声浪
    const val KEY_ENABLE_V10_SOUND = "enable_v10_sound"

    // 覆盖渲染分辨率：覆写游戏原生 80% 渲染分辨率上限，支持 50% ~ 200% 整数百分比。
    const val KEY_RENDER_RESOLUTION_MODE = "render_resolution_mode"
    const val KEY_RENDER_RESOLUTION_PERCENT = "render_resolution_percent"
    // 硬件抗锯齿覆盖：替换游戏原生软件抗锯齿（FXAA3 + Beautify 深度 AA）并覆写
    // Unity QualitySettings.antiAliasing（0 / 2 / 4 / 8）。默认不修改。
    const val KEY_HARDWARE_AA_MODE = "hardware_aa_mode"
    // 去除照相模式的 Logo：隐藏右上角 ALA MOBILE 标志（SafePanelReplay/Watermark）。
    const val KEY_HIDE_PHOTO_MODE_LOGO = "hide_photo_mode_logo"

    // 隐藏游戏原生油门和刹车按钮（不隐藏离合）。
    // native 层通过 IRDSUIMobileControls 单例遍历布局 GameObject 子物体，
    // 按名字匹配 "Throttle"/"Brake" 并 SetActive(false)。
    const val KEY_HIDE_GAME_PEDALS = "hide_game_pedals"

    // TC/ABS 介入指示灯（Overlay 控件区，纯视觉无副作用，默认开启）。
    const val KEY_ENABLE_TC_ABS_INDICATOR = "enable_tc_abs_indicator"

    // 抓地力反馈（振感 + 视觉，杂项区最下方，默认开启全部）。
    // 锚点是**两条独立归一化通道，取大**（单位都是"该轮此刻的轮胎峰值 = 1"）：
    //   纵向 z = max_i |σ_i|/maxSlip_i   —— 打滑通道，**可满振**
    //   横向 z = max_i |α_i|/maxAngle_i  —— 用尽抓地力通道，**硬封顶 1/4**
    // 纵向：z ≤ 1.0 静默、z = 4（"用尽抓地力"）处 1/4 强度（用户 2026-09-22
    // 规格）、z ≥ 10（σ 饱和点）满振；横向：z ≤ 1.5 静默、z ≥ 4 封顶在 1/4。
    // ⚠️ 锚点值来自 **2026-10-02 逐帧直方图重标定**（实测：巡航 z≈0.02~0.17、
    // 普通过弯 0.88~2.40、极限过弯 3.9~7.7、锁死/空转 10.2~10.75）——旧锚点
    // 0.40/1.0/3.5 把普通过弯全映射到 0.2~0.7，是「低速拐弯太振」的量化根因。
    // 横向封顶仍是对「低速打方向满振」的结构性修复（α 在低速有 atan 饱和
    // 假象，实测可达峰值的 7 倍）——完整推导与反汇编依据见
    // native/src/slip_feedback.h。
    const val KEY_SLIP_FEEDBACK_MODE = "slip_feedback_mode"
    const val KEY_SLIP_HAPTIC_INTENSITY = "slip_haptic_intensity"
    // 视觉路的最大不透明度（%）。与振感的「最大振动强度」同构：都是"这个反馈
    // 最满能到什么程度"的封顶旋钮，都是 20~100、默认 100。
    // ⚠️ 为什么不复用同一个键：振感和视觉是两路独立反馈，用户可能只开视觉
    //（此时振动强度滑块根本不显示），也可能两路都开却要不同的"满格"——
    // 分开存才不会出现"调了视觉把振感也改了"。
    const val KEY_SLIP_VISUAL_OPACITY = "slip_visual_opacity"
    // 视觉绘制风格（弓形光晕 / 实心矩形）。**不给 UI 入口**——见 SlipVisualStyle
    // 的说明：弓形是用户定案的形状，这个键只是"万一全宽下太淡"时手动改 JSON
    // 的退路，暴露到配置页反而会诱导用户选回那个被否定的矩形。
    const val KEY_SLIP_VISUAL_STYLE = "slip_visual_style"

    // 路肩振感反馈（开关 + 振动强度，位于「抓地力反馈」上方，默认开启 50%）。
    // 信号源**不是模块自造的判据**：`IRDSWheel.materialIndex(0x2E8) == -5` 就是
    // 游戏自己判定"在路肩上"的那一条（反汇编 IRDSCarVisuals.TireModelVisuals
    // 0x1A68B4C 实证：游戏用同一个判断置 carController.kerbSound，而
    // IRDSSoundController.kerbSoundUpdate 读它播路肩音）。所以本功能与游戏
    // 路肩音**逐帧同步**，无需模块分析赛道区域数据。强度/颗粒率常量在
    // native/src/kerb_haptic.c。
    const val KEY_KERB_HAPTIC_ENABLED = "kerb_haptic_enabled"
    // ⚠️ 路肩**没有**独立的"振动强度"配置了（2026-10-05 删除）：走 primitive 的机型
    //（API 30+ 绝大多数）HAL 忽略 `scale` ⇒ 滑条是空转的，留着会误导用户
    //（拉了没反应）。路肩强度固定为满幅，见 HapticMixer。旧 JSON 里的
    // `kerb_haptic_intensity` 键被**忽略**（读取端不再解析它），无需迁移。

    /**
     * 滑移率反馈的**纵向满振点**（归一化滑移 `s = |σ| / maxSlip` 轴）。
     *
     * `s = 1` 即该轮此刻的轮胎峰值（maxSlip 由 `IRDSWheel.UpdateMaxSlips`
     * 每帧从 100 点 LUT 按载荷插值），`s ≥ [SLIP_FEEDBACK_FULL_Z]` 即满强度。
     * **横向通道不使用它**——横向（α/maxAngle）恒硬封顶在 0.25。
     *
     * 取 **10.0** 的依据是 **σ 的物理饱和点**（2026-10-02 重标定）：
     * `slipRatio`(0x104) 在 `RoadForce` 里被显式夹到 ±1.0，而 maxSlip ≈ 0.094~0.103，
     * 所以 `s` 的硬天花板就是 `1.0 / 0.094 ≈ 10.6`（实测锁死/空转帧恰好落在
     * 10.2~10.75，即全部顶在饱和点）。把满振点锚在饱和点上 ⇒ "完全锁死"
     * 恰好等于满振，不会再出现"锁死却振不满"。
     *
     * 中段锚点（静默 z=1.0、膝盖 z=4.0 = 1/4 电平）见 native 常量
     * `MIN_Z` / `KNEE_Z` / `LEVEL_AT_PEAK`。
     *
     * ⚠️ **不要再除以 `slipRatioClamp`(0x35C)**——那会把整条量程压到 ≤1/1.05，
     * 满振点永远够不到，马达又回到"从不满幅"的老问题。
     *
     * ⚠️ 历史教训：旧版把满振点定在越过峰值 3.5 倍，但那时分子是**已经归一化
     * 过的** `slipRatio`（÷maxSlip 即双重归一化），比值上限只有 10、还要再被
     * 对数压缩到 1.69 ⇒ 电平永远到不了满振。量纲修正后此问题消失。
     *
     * ⚠️ 起振点与膝盖处电平（0.25）是用户 2026-09-22 的明确规格，
     * 写在 native 常量里，**不在配置层**。参见 native/src/slip_feedback.h。
     */
    const val SLIP_FEEDBACK_FULL_Z = 10.0f

    // Pedal mapping
    const val KEY_PEDAL_MODE = "pedal_mode"
    const val KEY_PEDAL_DEADZONE = "pedal_deadzone"
    const val KEY_PEDAL_TRANSITION = "pedal_transition"
    const val KEY_BRAKE_TRANSITION = "brake_transition"
    // 油门过渡点：THROTTLE_VALUE 仲裁策略下，油门值 ≥ 此点 → 油门优先。
    const val KEY_THROTTLE_TRANSITION = "throttle_transition"
    // 双踏板仲裁策略：决定油门/刹车同时按下时谁优先。
    const val KEY_PEDAL_PRIORITY = "pedal_priority"
    // 踏板方向反转：DUAL 模式下反转油门/刹车踏板的填充方向。
    // 关闭=默认方向（手指顶部满）；仅油门/仅刹车/油门和刹车分别控制各踏板。
    const val KEY_PEDAL_INVERT = "pedal_invert"
    const val KEY_THROTTLE_CURVE = "throttle_curve"
    const val KEY_BRAKE_CURVE = "brake_curve"
    // 自定义曲线控制点列表 (x,y) ∈ [0,1]²。曲线是过 (0,0)、各控制点、(1,1) 的
    // 分段线性插值。空列表 = 只有两端点 = 线性。
    const val KEY_THROTTLE_CURVE_POINTS = "throttle_curve_points"
    const val KEY_BRAKE_CURVE_POINTS = "brake_curve_points"
    // Overlay 视觉属性（透明度/边框粗细/圆角），作用于踏板和换挡控件。
    const val KEY_OVERLAY_ALPHA = "overlay_alpha"
    const val KEY_OVERLAY_BORDER_WIDTH = "overlay_border_width"
    const val KEY_OVERLAY_CORNER_RADIUS = "overlay_corner_radius"

    // Legacy keys (kept only for one-way migration on read)
    const val KEY_LEGACY_ENABLE_CONTROL_REPLACEMENT = "enable_control_replacement"
    const val KEY_LEGACY_PEDAL_CURVE = "pedal_curve"
    // Legacy: 刹车踏板方向反转（boolean），迁移到 pedal_invert 枚举。
    // true → PedalInvert.BRAKE（仅刹车踏板），false → PedalInvert.OFF（关闭）。
    const val KEY_LEGACY_BRAKE_INVERT = "brake_invert"

    // Overlay positions
    const val KEY_PEDAL_POSITION = "pedal_position"
    const val KEY_GEAR_POSITION = "gear_position"
    const val KEY_BRAKE_POSITION = "brake_position"
    // SINGLE 模式专用位置字段：与 DUAL 油门位置（pedal_position）分离，
    // 避免用户在 SINGLE 模式拖拽的 position 污染 DUAL 油门 view 的位置。
    const val KEY_SINGLE_PEDAL_POSITION = "single_pedal_position"
    // "工具" 按钮位置。架构上和 pedal/gear/brake 一致（OverlayPosition 比例存），
    // 默认启用记忆：游戏进程拖拽时经 saveOverlayPosition 写本地 externalFilesDir
    // （未拖过时本地无此 key，回放用 Defaults.TOOL_BUTTON_POSITION = 原默认位置，
    // 行为与旧版"每次重置"一致）。
    const val KEY_TOOL_POSITION = "tool_button_position"

    // position 字段由游戏进程持有（拖拽时 saveOverlayPosition 写），
    // ConfigActivity 广播的 JSON 不含这些字段。合并写时（ConfigReceiver
    // 收到广播、readFromTargetProcess 从 provider 拉取）跳过这些 key，
    // 保留游戏进程已有的 position 值。
    val POSITION_KEYS = setOf(
        KEY_PEDAL_POSITION,
        KEY_GEAR_POSITION,
        KEY_BRAKE_POSITION,
        KEY_SINGLE_PEDAL_POSITION,
        KEY_TOOL_POSITION
    )

    // Debug/logging
    const val KEY_PADDOCK_SERVER = "paddock_server"

    /**
     * Pedal overlay topology.
     * - OFF: no pedal overlay (game default input untouched).
     * - SINGLE: one vertical view split into throttle (top) + brake (bottom)
     *   around [Settings.pedalTransition]; deadzone + transition apply.
     * - DUAL: two independent full-travel views, one for throttle, one for
     *   brake. No transition line and no deadzone — each finger maps directly
     *   0..1 across its own view.
     */
    enum class PedalMode(val value: String) {
        OFF("off"),
        SINGLE("single"),
        DUAL("dual");

        companion object {
            fun from(value: String?): PedalMode {
                return entries.find { it.value == value } ?: SINGLE
            }
        }
    }

    /**
     * Response curve applied on top of the raw 0..1 pedal travel.
     *
     * LINEAR is identity. CUSTOM uses a list of draggable control points;
     * the curve is a piecewise-linear interpolation through (0,0), each
     * control point, and (1,1). An empty list = linear.
     */
    enum class PedalCurve(val value: String) {
        LINEAR("linear"),
        CUSTOM("custom");

        companion object {
            fun from(value: String?): PedalCurve {
                // Legacy configs may carry "quadratic" or "exponential"; map both
                // to CUSTOM so old users keep a non-linear feel instead of falling
                // back to linear silently. The control point list defaults to empty
                // (= linear); users can add points in the custom curve editor.
                if (value == "quadratic" || value == "exponential") return CUSTOM
                return entries.find { it.value == value } ?: LINEAR
            }
        }
    }

    /**
     * A single control point on the custom response curve, in normalized
     * [0,1]×[0,1] space (x = travel, y = output). Points must be sorted by
     * x and are interpolated with a monotone cubic spline.
     */
    data class CurvePoint(val x: Float, val y: Float)

    /**
     * Pedal direction reverse mode for DUAL pedal mode.
     *
     * - OFF: neither pedal inverted (default — finger top = full).
     * - THROTTLE: only the throttle pedal fills top-down (finger bottom = full).
     * - BRAKE: only the brake pedal fills top-down (finger bottom = full).
     * - BOTH: both pedals inverted.
     *
     * Migration: the legacy `brake_invert` boolean (true) maps to [BRAKE].
     */
    enum class PedalInvert(val value: String) {
        OFF("off"),
        THROTTLE("throttle"),
        BRAKE("brake"),
        BOTH("both");

        val invertThrottle: Boolean get() = this == THROTTLE || this == BOTH
        val invertBrake: Boolean get() = this == BRAKE || this == BOTH

        companion object {
            fun from(value: String?): PedalInvert {
                return entries.find { it.value == value } ?: OFF
            }
        }
    }

    /**
     * Dual-pedal arbitration strategy: decides which pedal wins when both
     * are pressed simultaneously.
     *
     * - FIRST_PRESSED: the pedal that was pressed earliest and is still held
     *   wins. When it is released, the other pedal takes over.
     * - LAST_TOUCHED: the pedal that was most recently touched wins.
     * - ALWAYS_THROTTLE: throttle always wins when both are pressed.
     * - ALWAYS_BRAKE: brake always wins when both are pressed.
     * - THROTTLE_VALUE: throttle raw value ≥ [Settings.throttleTransition] →
     *   throttle wins, otherwise brake wins (if brake > 0).
     * - BRAKE_VALUE: brake raw value ≥ [Settings.brakeTransition] → brake wins,
     *   otherwise throttle wins (if throttle > 0). This is the legacy behavior.
     *
     * Migration: old configs without `pedal_priority` key default to
     * [BRAKE_VALUE], preserving the legacy arbitration behavior.
     */
    enum class PedalPriority(val value: String) {
        FIRST_PRESSED("first_pressed"),
        LAST_TOUCHED("last_touched"),
        ALWAYS_THROTTLE("always_throttle"),
        ALWAYS_BRAKE("always_brake"),
        THROTTLE_VALUE("throttle_value"),
        BRAKE_VALUE("brake_value");

        companion object {
            fun from(value: String?): PedalPriority {
                return entries.find { it.value == value } ?: BRAKE_VALUE
            }
        }
    }

    /**
     * 抗锯齿覆盖模式（8 档精选，覆盖空间形态学 / 时域 / 硬件 MSAA / SSAA 超采样）。
     *
     * - [UNCHANGED]：不修改，完全保持游戏原生（FXAA3 + Beautify 深度 AA + 锐化 6.0）。
     * - [OFF]：关闭全部抗锯齿（对照基准）。
     * - [SMAA]：PPv2 SMAA High（MSAA 0 + 关锐化 + Trilinear/Aniso16）。
     * - [TAA]：PPv2 TAA（MSAA 0 + StopNaN + 关锐化 + Trilinear/Aniso16）。
     * - [MSAA_4X]：纯硬件 4x MSAA（关锐化 + Trilinear/Aniso16）。
     * - [MSAA_4X_SMAA]：硬件 4x MSAA + PPv2 SMAA High（关锐化 + Trilinear/Aniso16）。
     * - [SSAA_1_5X]：1.5x SSAA 超采样渲染下采样（关锐化 + Trilinear/Aniso16）。
     * - [SSAA_2X]：2.0x SSAA 超采样渲染下采样（关锐化 + Trilinear/Aniso16）。
     */
    /**
     * 抗锯齿覆盖（实验性）档位：
     * - [UNCHANGED]：不修改，透传游戏原生行为（车库 FXAA3 + Beautify 深度 AA，赛道无 AA）。
     * - [OFF]：关闭抗锯齿（禁用原生 FXAA3 与 Beautify 深度 AA）。
     * - [TAA]：DirectTAA v1（自研零 Pre-Pass 硬件深度重投影时域抗锯齿，车库/赛道全覆盖）。
     */
    enum class HardwareAaMode(val value: String, val nativeCode: Int) {
        UNCHANGED("unchanged", -1),
        OFF("off", 0),
        TAA("taa", 2);

        companion object {
            fun from(value: String?): HardwareAaMode {
                // 兼容早期测试版存过的旧档位：旧 TAA 变体迁移至 DirectTAA v1，其余已下线档位（SMAA/MSAA/SSAA）安全回落至不修改。
                if (value == "2x_taa" || value == "4x_taa" || value == "8x_taa" ||
                    value == "ssaa_1_25x_taa" || value == "ssaa_1_5x_taa") return TAA
                return entries.find { it.value == value } ?: UNCHANGED
            }
        }
    }

    /**
     * 滑移率反馈形式（振感 / 视觉 / 两者）。
     *
     * 语义上是一个**多选**（振感 + 视觉可各自独立开关），但 UI 用单一下拉
     * 选项菜单表达（用户规格：关闭 / 振感 / 视觉 / 全部）。用 4 值枚举而非
     * 两个布尔：下拉菜单是单选控件，两布尔要两张开关卡片，与「一行一个
     * 下拉」的既有版式（线性踏板 / 牵引力控制 / 防抱死制动系统）不一致。
     *
     * - OFF：native 不采样，视觉条与振感都停（零开销）。
     * - HAPTIC / VISUAL：只出一路。
     * - BOTH：两路同时（共用同一路 60Hz 轮询，不分叉成两个 timer）。
     */
    enum class SlipFeedbackMode(val value: String) {
        OFF("off"),
        HAPTIC("haptic"),
        VISUAL("visual"),
        BOTH("both");

        val hasHaptic: Boolean get() = this == HAPTIC || this == BOTH
        val hasVisual: Boolean get() = this == VISUAL || this == BOTH

        companion object {
            fun from(value: String?): SlipFeedbackMode {
                return entries.find { it.value == value } ?: OFF
            }
        }
    }

    /**
     * 视觉反馈的绘制风格。
     *
     * 两种风格共享同一套几何参数（尺寸/位置/颜色/亮度曲线），只有"怎么填这块
     * 区域"不同：
     * - [GLOW]：椭圆弓形 + 径向渐变（中心浓 → 弧边 0）。与 TC/ABS 介入指示灯
     *   **同构**（几何与渐变逐字复用，见 overlay/SlipBowPainter.kt），观感是
     *   屏幕底缘一片柔和光晕。默认。
     * - [BLOCK]：实心矩形，无渐变。备用退路——弓形在 2400px 全宽上展开时竖向
     *   只有 72px、渐变又吃掉大半亮度，密集场景下可能显得太淡，此时切这个。
     */
    enum class SlipVisualStyle(val value: String) {
        GLOW("glow"),
        BLOCK("block");

        companion object {
            fun from(value: String?): SlipVisualStyle {
                return entries.find { it.value == value } ?: GLOW
            }
        }
    }

    /**
     * 覆盖渲染分辨率模式：
     * - [UNCHANGED]：不修改，透传游戏自身分辨率设置；
     * - [CUSTOM]：按 [Settings.renderResolutionPercent]（50% ~ 200%，默认 100%）覆写渲染分辨率。
     */
    enum class RenderResolutionMode(val value: String) {
        UNCHANGED("unchanged"),
        CUSTOM("custom");

        companion object {
            fun from(value: String?): RenderResolutionMode {
                return entries.find { it.value == value } ?: UNCHANGED
            }
        }
    }

    /** 将配置态渲染分辨率模式与百分比折算为 native 参数（0=不修改，50..200=自定义百分比）。 */
    fun effectiveRenderResolutionPct(mode: RenderResolutionMode, percent: Int): Int =
        if (mode == RenderResolutionMode.CUSTOM) {
            percent.coerceIn(RENDER_RESOLUTION_MIN_PERCENT, RENDER_RESOLUTION_MAX_PERCENT)
        } else {
            0
        }

    /**
     * TC 调节模式。
     * - DEFAULT: 游戏默认（native 纯透传，行为等价于 CUSTOM + MAX + LATE）
     * - CUSTOM: 展开强度/时机两个调节卡片
     *
     * 迁移：旧配置无 `tc_mode` 键时，从旧 `enable_tc` 布尔派生
     *（false → CUSTOM+OFF；true → DEFAULT），见 [migrateTc]。
     */
    enum class TcMode(val value: String) {
        DEFAULT("default"),
        CUSTOM("custom");

        companion object {
            fun from(value: String?): TcMode {
                return entries.find { it.value == value } ?: DEFAULT
            }
        }
    }

    /**
     * TC 介入强度档：TractionFilter 返回值插值系数 [mix]。
     *
     * 游戏原生合成在 carController 内联完成：τ' = 0.15τ + 0.85·filtered。
     * 模块在 TractionFilter 返回点做线性插值 f_m = τ + (f−τ)·[mix]，代入得
     * τ' = τ·(1 − 0.85·[mix]·S)——数学上严格等价于把削减系数缩放为 0.85×mix：
     * mix=1 逐位等同游戏原厂（削减上限 85%），mix=0 完全关闭（proxy 直接
     * return accel，走既有实测路径）。
     *
     * 初值标定于 2026-08；实机手感调优只改 [mix] 常数，不动存档结构。
     */
    enum class TcStrength(val value: String, val mix: Float) {
        OFF("off", 0f),
        // value 沿用历史 JSON 键值（"weak"/"strong"/"stock"），改档位名不做存档迁移
        LOW("weak", 0.15f),
        MEDIUM("medium", 0.4f),
        HIGH("strong", 0.6f),
        MAX("stock", 1f);

        companion object {
            fun from(value: String?): TcStrength {
                return entries.find { it.value == value } ?: MAX
            }
        }
    }

    /**
     * TC 介入时机档：每帧覆写 TCLSlip (0x34) 实例字段为 [eps]（绝对值，勿缩放写，
     * 防每帧复利衰减）。游戏削减触发条件 W > 1/(1−ε)，ε=0.45（游戏默认）→ W>1.82。
     * [eps] 越小介入越早、曲线越陡；ε=0.02 ≈ W>1.02（几乎任何打滑立即削）。
     *
     * [eps] = 0 表示"游戏默认"——不覆写字段，TC 阈值行为与原生一致
     *（游戏设置无 TC 参数 UI，原生值即实际行为）。
     */
    // 介入时机档 = (eps, minspd) 配对。反汇编确认（v1.4）：TractionFilter
    // 门控顺序 ①carSpeed<TCLminSPD → 透传（在读 ε 之前）→ ②TCLSlip==0 →
    // ③tclEnable → ④(1-ε)·W>1。游戏运行时 minSPD=11.0 m/s（≈40km/h），
    // 只调 ε 时起步打滑区间被门控①整段挡死——所以每个非默认时机档必须
    // 同时给出 minSPD 覆写值（m/s）。LATE 双 0 = 不写字段。
    enum class TcTiming(val value: String, val eps: Float, val minspd: Float) {
        LATE("default", 0f, 0f),
        EARLY("earlier", 0.35f, 8.0f),
        VERY_EARLY("very_early", 0.25f, 4.0f),
        REALTIME("realtime", 0.02f, 0.5f);

        companion object {
            fun from(value: String?): TcTiming {
                return entries.find { it.value == value } ?: LATE
            }
        }
    }

    /**
     * ABS 调节模式。
     * - DEFAULT: 游戏默认（不覆写 b，usesABS 保持原生）
     * - CUSTOM: 展开干预强度调节卡片
     *
     * 迁移：旧配置无 `abs_mode` 键时，从旧 `enable_abs` 布尔派生
     *（false → CUSTOM+OFF；true → DEFAULT），见 [migrateAbs]。
     */
    enum class AbsMode(val value: String) {
        DEFAULT("default"),
        CUSTOM("custom");

        companion object {
            fun from(value: String?): AbsMode {
                return entries.find { it.value == value } ?: DEFAULT
            }
        }
    }

    /**
     * ABS 干预强度档：pulse 相位释放深度 b (0x3E0) 的绝对覆写值。
     *
     * 游戏 SetBrakeBiasValues 计算：前轮 b = clamp01((bias−60)/10)×0.3、后轮
     * 对称——bias=60（中点）时前后轮 b 全为 0，pulse 帧 T×0 **完全泄压**，
     * 方波 [F_base·Ω, 0] 平均 0.5×F_base·Ω（"全段几乎不锁死"过度保护的
     * 根源，ABS_LEVEL_DESIGN v2 §2.2）。抬 b 直接抬方波平均 (1+b)/2；
     * b≥0.3 后 β=clamp01(b/0.3) 饱和、Ω 摩擦圆耦合关死——释放深度成为
     * 零副作用杠杆。游戏原生 UI 上限只能到 0.3（bias=70 单侧钳位），
     * 档位 LOW 越界到 0.8（贴极限工作区）是模块存在的意义之一。
     *
     * [bOverride] < 0 表示不覆写字段（"最高（默认）"/OFF——恢复捕获基线）；
     * ≥0 时每帧绝对值写（勿用现值×系数，防复利衰减，TC v1.2 教训）。
     * OFF 档的"关闭"语义经 enableAbs 派生布尔走既有 usesABS=false 通道，
     * 不占用 bOverride。
     */
    enum class AbsStrength(val value: String, val bOverride: Float) {
        OFF("off", -1f),
        LOW("weak", 0.80f),
        MEDIUM("medium", 0.60f),
        HIGH("strong", 0.40f),
        MAX("stock", -1f);

        companion object {
            fun from(value: String?): AbsStrength {
                return entries.find { it.value == value } ?: MAX
            }
        }
    }

    // 切线解缓存：曲线预览（每帧 ~41 次采样）与踏板求值（1-2 次/帧）都以
    // 相同点集连续调本函数，避免每次重解 QP。未命中最坏重解一次，解是
    // 确定性的，无正确性影响。
    // ═══════════════════════════════════════════════════════════════════════
    // 围场积分 · 辅助配置上报（2026-09-18）
    // ══════════════════════════════════════════════════════════════════════

    /**
     * 一圈成绩的辅助配置（用于围场积分加成与"零辅助"金标）。
     *
     * 只带**原始枚举**，不带"关/低"这类派生结论——派生规则在服务端
     * （`paddock-api/src/score.rs`）。这样调规则不必发模块版本。
     *
     * ️ [tcCustom]/[absCustom] 与 strength 分列：`mode=default` 表示游戏默认
     * 透传，此时 strength 只是 UI 记忆值、**不生效**——服务端据此避免把"从未
     * 调过 TC"的用户误判成"关 TC"。
     * ⚠️ **踏板维在 native 侧会被按实际使用降级**（2026-10-25 修正，取代旧的
     * 「按设置计」定案）：Java 这里推的仍是**设置值**，但 `lap_hook.c` 在圈完成
     * 时比对「本圈模块踏板活跃帧占比」，不足 50% 就把 pedal_mode 改写为 off
     * （原生按键）。原因：服务端 `score.rs` 的 `pedal_linear` 判的是"这一圈实际
     * 用了什么输入"，按设置值上报会让「设置选双踏板、实际全程用原生按键」的圈
     * 白吃 10% 加成。**TC/ABS 两维不受影响**（它们没有"临时不用"的对应物）。
     */
    data class LapAssistConfig(
        val pedalMode: PedalMode,
        /** TC/ABS 是否处于"自定义"（false = 游戏默认，档位不生效） */
        val tcCustom: Boolean,
        val tcStrength: TcStrength,
        val absCustom: Boolean,
        val absStrength: AbsStrength,
    ) {
        /**
         * TC/ABS 强度码（**同一套码表**，因两枚举的档位顺序必须一致）。
         * 单独取名而非各自一套：这正是 [LapAssistCodes.assertStrengthOrdersAligned]
         * 要守的不变量——若哪天两枚举分叉，这里会立刻编译不过。
         */
        val tcStrengthCode: Int get() = tcStrength.ordinal + 1
        val absStrengthCode: Int get() = absStrength.ordinal + 1

        companion object {
            /** 从 [Settings] 取原始配置（不派生"关/低"，那是服务端的事）。 */
            fun from(s: Settings): LapAssistConfig = LapAssistConfig(
                pedalMode = s.pedalMode,
                // 注意：enableTc/enableAbs 是派生布尔，**不能**用来判"是否自定义"——
                // DEFAULT 模式下它们恒 true。这里直接读 mode 字段本身。
                tcCustom = s.tcMode == TcMode.CUSTOM,
                tcStrength = s.tcStrength,
                absCustom = s.absMode == AbsMode.CUSTOM,
                absStrength = s.absStrength,
            )
        }
    }

    /**
     * [LapAssistConfig] → native 整数码（跨 JNI 只传 int，不传字符串）。
     *
     * 码方案：**0 = 缺失**，非 0 = 枚举 `ordinal + 1`。之所以不直接用 ordinal：
     * native 用 0 作"未推配置"的初值，若 ordinal 0 也是有效值就无法区分
     * "没推过"与"推了第一档"。**加枚举成员必须追加在末尾**，否则在线用户的
     * 记忆档位会错位（与 TcStrength 的 JSON 键历史不同，这里没有兼容负担——
     * 每次配置变化都会整份重推）。
     */
    object LapAssistCodes {
        /** 缺失：根本没拿到配置（旧模块 / native 未就绪 / 该维未推过）。 */
        const val MISSING = 0

        /**
         * 无效：配置拿到了，但**本圈中途变过**，无法确定整圈用的是哪档。
         *
         * 与 [MISSING] 必须区分（2026-10-30 用户定案）：把"无效"折成"缺失"
         * 会让用户看不出是自己中途改了配置——实机报障场景是「圈中改 ABS →
         * 整圈五维全缺 → 被屏蔽」，用户只看到「缺失」，不知道是自己造成的。
         *
         * ⚠️ 负值不会与合法码（>= 1）或缺失（0）冲突。native 侧同值见
         *    `lap_hook.c` 的 `LAP_ASSIST_CODE_INVALID`。
         */
        const val INVALID = -1

        /** 无效维上报给服务端的字面量 token（服务端 `normalized` 白名单需放行）。 */
        const val INVALID_TOKEN = "invalid"

        fun pedalCode(m: PedalMode): Int = m.ordinal + 1
        /** mode 只有两值：false=default、true=custom（顺序固定，勿改）。 */
        fun modeCode(custom: Boolean): Int = if (custom) 2 else 1
        /**
         * 档位码 → 档位名（**两强度枚举共用**，见 [assertStrengthOrdersAligned]）。
         * 只用 TcStrength 查表，因为两枚举的 value 序列必须一致。
         */
        fun strengthName(code: Int): String {
            if (code <= MISSING) return ""
            return TcStrength.entries.getOrNull(code - 1)?.value ?: ""
        }
        /** 踏板码 → 枚举 value（"" = 缺失，上报时由调用方转成不发字段）。 */
        fun pedalName(code: Int): String {
            if (code <= MISSING) return ""
            return PedalMode.entries.getOrNull(code - 1)?.value ?: ""
        }
        /** 模式码 → 枚举 value（"" = 缺失）。 */
        fun modeName(code: Int): String = when (code) {
            1 -> "default"
            2 -> "custom"
            else -> ""
        }
        /** 强度码 → 枚举 value（与 [strengthName] 同义，语义别名便于调用处自解释）。 */
        fun strengthValue(code: Int): String = strengthName(code)

        /**
         * 防呆：两强度枚举的顺序若分叉，[strengthName] 会给出错误档位名而无人察觉。
         * 模块启动时调用一次（返回 false 只落日志，不抛异常——不能因为这个断言
         * 让整个模块起不来）。
         */
        fun assertStrengthOrdersAligned(): Boolean =
            TcStrength.entries.map { it.value } == AbsStrength.entries.map { it.value }
    }
    private val tangentCache = object : LinkedHashMap<List<CurvePoint>, FloatArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<CurvePoint>, FloatArray>): Boolean = size > 8
    }

    /**
     * Monotone response curve through the control points plus the fixed
     * endpoints (0,0) and (1,1).
     *
     * 切线不再是 Fritsch–Carlson 调和平均启发式：在每点的 FC 单调可行盒
     * （切线 ∈ [3·min(邻 secant,0), 3·max(邻 secant,0)]，Hermite 无过冲）
     * 内取整条曲线弯曲能量 Σ∫(y'')² 最小的解——盒约束凸 QP，坐标下降
     * 收敛到唯一全局最优。相比旧版：过点与 C1 行为不变、共线控制点精确
     * 保持直线、单点弯曲意图的形状误差降约 40%（2026-08-28 数值验证：
     * 单调/无过冲/直线保持/非单调点序/空点集全通过）。
     *
     * 控制点 y 允许局部非单调（编辑器允许任意拖 y）：此时盒退化为带符号
     * 区间（负 secant 段允许负切线），仍无过冲。
     *
     * @param points control points (may be empty → linear)
     * @param x      input in [0,1]
     * @return       interpolated output in [0,1]
     */
    fun monotoneCubic(points: List<CurvePoint>, x: Float): Float {
        val sorted = points.sortedBy { it.x }
        if (sorted.isEmpty()) return x.coerceIn(0f, 1f)
        // 固定端点 (0,0) 和 (1,1)。
        val pts = listOf(CurvePoint(0f, 0f)) + sorted + listOf(CurvePoint(1f, 1f))
        val tangents = synchronized(tangentCache) { tangentCache[sorted] }
            ?: solveCurveTangents(pts).also { solution ->
                synchronized(tangentCache) { tangentCache[sorted] = solution }
            }
        return evalHermite(pts, tangents, x)
    }

    /**
     * 曲率能量最小化切线。初值取旧版 FC 调和平均切线——QP 未收敛的极端
     * 情形下行为自然退回旧版。
     */
    private fun solveCurveTangents(pts: List<CurvePoint>): FloatArray {
        val n = pts.size - 1
        val m = FloatArray(pts.size)
        if (n <= 0) return m
        // 段几何；x 重复（编辑器已防，防御外部构造）的退化段剔除出能量与约束。
        val h = FloatArray(n)
        val dy = FloatArray(n)
        val valid = BooleanArray(n)
        for (i in 0 until n) {
            h[i] = pts[i + 1].x - pts[i].x
            dy[i] = pts[i + 1].y - pts[i].y
            valid[i] = h[i] > 0f
        }
        if (!valid.any()) return m

        // FC 调和平均切线作初值。
        m[0] = if (valid[0]) dy[0] / h[0] else 0f
        m[n] = if (valid[n - 1]) dy[n - 1] / h[n - 1] else 0f
        for (i in 1 until n) {
            val l = i - 1
            val r = i
            m[i] = if (valid[l] && valid[r] && dy[l] * dy[r] > 0f) {
                2f / (h[l] / dy[l] + h[r] / dy[r])
            } else 0f
        }

        // FC 单调盒（带符号）：全增点序下即经典 [0, 3·min(邻 secant)]；
        // 局部下降段允许负切线，Hermite 仍无过冲。
        val lo = FloatArray(pts.size)
        val hi = FloatArray(pts.size)
        for (i in pts.indices) {
            var loI = 0f
            var hiI = 0f
            for (k in intArrayOf(i - 1, i)) {
                if (k in 0 until n && valid[k]) {
                    val s3 = 3f * dy[k] / h[k]
                    if (s3 < loI) loI = s3
                    if (s3 > hiI) hiI = s3
                }
            }
            lo[i] = loI
            hi[i] = hiI
        }

        // E = Σ_i [12Δ² − 12hΔ(mₗ+mᵣ) + 4h²(mₗ² + mᵣ² + mₗmᵣ)]：
        // 对每个 m_i 是凸二次 → 逐点一维解析最小化 + 盒 clamp，坐标下降。
        repeat(200) {
            var maxDelta = 0f
            for (i in pts.indices) {
                var a = 0f
                var b = 0f
                val l = i - 1
                val r = i
                if (l in 0 until n && valid[l]) {
                    a += 8f * h[l] * h[l]
                    b += 12f * h[l] * dy[l] - 4f * h[l] * h[l] * m[l]
                }
                if (r in 0 until n && valid[r]) {
                    a += 8f * h[r] * h[r]
                    b += 12f * h[r] * dy[r] - 4f * h[r] * h[r] * m[r + 1]
                }
                val clamped = (if (a > 0f) b / a else m[i]).coerceIn(lo[i], hi[i])
                val delta = kotlin.math.abs(clamped - m[i])
                if (delta > maxDelta) maxDelta = delta
                m[i] = clamped
            }
            if (maxDelta < 1e-6f) return m
        }
        return m
    }

    /** 三次 Hermite 段求值（切线为 xy 空间斜率）。 */
    private fun evalHermite(pts: List<CurvePoint>, m: FloatArray, x: Float): Float {
        val n = pts.size - 1
        val xc = x.coerceIn(0f, 1f)
        var i = 0
        while (i < n - 1 && xc > pts[i + 1].x) i++
        val h = pts[i + 1].x - pts[i].x
        if (h <= 0f) return pts[i + 1].y

        val t = (xc - pts[i].x) / h
        val t2 = t * t
        val t3 = t2 * t
        val h00 = 2 * t3 - 3 * t2 + 1
        val h10 = t3 - 2 * t2 + t
        val h01 = -2 * t3 + 3 * t2
        val h11 = t3 - t2
        return h00 * pts[i].y + h10 * h * m[i] + h01 * pts[i + 1].y + h11 * h * m[i + 1]
    }

    private object Defaults {
        const val ENABLE_AUTO_DRS = false
        const val ENABLE_LATCH_OVERTAKE = false
        // 禁止删除下一圈成绩：默认开启（用户定案 2026-10-06）——游戏原生"连带
        // 删除下一圈"对刷圈体验损害大，作为默认改善直接生效；用户仍可在配置页关闭。
        const val ENABLE_PROTECT_NEXT_LAP = true
        const val SHOW_TRACK_LIMITS = DEFAULT_SHOW_TRACK_LIMITS
        // 解除最大转向角度限制：默认关（改变游戏原生转向手感，由用户主动选择）。
        const val ENABLE_UNLOCK_STEER_ANGLE = false
        // 强制全局 120 FPS：默认关（引用外层 public 常量避免漂移）。
        const val ENABLE_FORCE_120_FPS = DEFAULT_ENABLE_FORCE_120_FPS
        const val DISABLE_AUTO_GEAR = false
        const val ENABLE_MANUAL_SHIFT = false
        // 解锁付费内容：默认开启（用户 2026-12-26 定案，降低首次上手门槛；可在配置页手动关闭）。
        const val ENABLE_UNLOCK = DEFAULT_ENABLE_UNLOCK
        // 原生 TC/ABS 默认开启。
        const val ENABLE_TC = true
        const val ENABLE_ABS = true
        // TC 档位默认：游戏默认（纯透传，等价于旧 enableTc=true 的行为）。
        val TC_MODE = TcMode.DEFAULT
        val TC_STRENGTH = TcStrength.MAX
        val TC_TIMING = TcTiming.LATE
        val ABS_MODE = AbsMode.DEFAULT
        val ABS_STRENGTH = AbsStrength.MAX
        // 100% = 不缩放 T_b。50-100% 无级（读取路径 coerceIn(0.5f, 1f) 钳位下限，
        // 0% 观察值已收敛掉，防止误存导致制动几乎消失）。字段写入生效已由 ABSdiag 实证（tb=3375=4500×0.75）。
        const val ABS_PRESSURE = 1.0f
        // 主菜单音乐替换默认开启
        const val ENABLE_MUSIC_REPLACE = true
        // V10 引擎声浪默认开启（用户 2026-10-31 定案，原默认关）。
        // ⚠️ 引用外层 public 常量，避免与早期路径兜底值漂移。
        const val ENABLE_V10_SOUND = DEFAULT_ENABLE_V10_SOUND
        val RENDER_RESOLUTION_MODE = DEFAULT_RENDER_RESOLUTION_MODE
        const val RENDER_RESOLUTION_PERCENT = DEFAULT_RENDER_RESOLUTION_PERCENT
        val HARDWARE_AA_MODE = DEFAULT_HARDWARE_AA_MODE
        const val HIDE_PHOTO_MODE_LOGO = DEFAULT_HIDE_PHOTO_MODE_LOGO
        // 隐藏游戏原生油门和刹车按钮默认开启（用户 2026-10-31 定案，原默认关）。
        // ⚠️ 同上，引用外层 public 常量。
        const val HIDE_GAME_PEDALS = DEFAULT_HIDE_GAME_PEDALS
        // TC/ABS 介入指示灯默认开启（纯视觉，参照"位置记忆默认启用"先例）。
        const val ENABLE_TC_ABS_INDICATOR = true
        // 抓地力反馈默认**关闭**（用户 2026-10-31 定案，原默认「全部」）。
        // 与路肩振感一同默认关：两条反馈都要用户主动开启。
        val SLIP_FEEDBACK_MODE = SlipFeedbackMode.OFF
        // 最大振动强度默认 50%（用户 2026-10-04 定案；旧默认 100%）。
        const val SLIP_HAPTIC_INTENSITY = 50
        // 视觉最大不透明度默认 100%：与「最大振动强度」同构的封顶旋钮。
        // 下限 20 而非 0——0% 等价于"画了但看不见"，是关掉视觉的错误表达方式，
        // 要关就用模式下拉选「关闭」或「振感」。
        const val SLIP_VISUAL_OPACITY = 100
        val SLIP_VISUAL_STYLE = SlipVisualStyle.GLOW
        // 路肩振感反馈**默认关闭**（2026-10-05 用户定案，2026-10-31 复核保留）：开启会
        // 覆盖抓地力振感，可能影响抓地力判断，故默认关 + 开启前弹窗确认（见配置页）。
        const val KERB_HAPTIC_ENABLED = false
        // 线性踏板默认**双踏板模式**（用户 2026-10-31 定案，原默认单踏板）。
        // ⚠️ 引用外层 public 常量，避免与早期路径兜底值漂移。
        val PEDAL_MODE = DEFAULT_PEDAL_MODE
        const val PEDAL_DEADZONE = 0.05f
        const val PEDAL_TRANSITION = 0.5f
        // 双踏板模式下刹车仲裁的过渡点（BRAKE_VALUE 策略，用户配置 0.01..0.99）。
        // 刹车值 ≥ 此点 → 刹车优先屏蔽油门；< 此点且油门>0 → 油门优先屏蔽刹车。
        const val BRAKE_TRANSITION = 0.2f
        // 双踏板模式下油门仲裁的过渡点（THROTTLE_VALUE 策略，用户配置 0.01..0.99）。
        // 油门值 ≥ 此点 → 油门优先屏蔽刹车；< 此点且刹车>0 → 刹车优先屏蔽油门。
        const val THROTTLE_TRANSITION = 0.2f
        // 双踏板仲裁策略：默认 BRAKE_VALUE（保持旧行为不变）。
        val PEDAL_PRIORITY = PedalPriority.BRAKE_VALUE
        // 踏板方向反转：默认 OFF（手指顶部=满，填充从底往上）。
        val PEDAL_INVERT = PedalInvert.OFF
        // Overlay 视觉属性默认值：透明度 50%、边框 5dp、圆角比例 50%。
        const val OVERLAY_ALPHA = 0.5f
        const val OVERLAY_BORDER_WIDTH = 5.0f
        const val OVERLAY_CORNER_RADIUS = 0.5f
        val THROTTLE_CURVE = PedalCurve.LINEAR
        val BRAKE_CURVE = PedalCurve.LINEAR
        // 自定义曲线控制点列表默认空 = 线性（只有两端点）。
        val THROTTLE_CURVE_POINTS: List<CurvePoint> = emptyList()
        val BRAKE_CURVE_POINTS: List<CurvePoint> = emptyList()
        val PEDAL_POSITION = OverlayPosition.DEFAULT_PEDAL
        val GEAR_POSITION = OverlayPosition.DEFAULT_GEAR
        val BRAKE_POSITION = OverlayPosition.DEFAULT_BRAKE
        val SINGLE_PEDAL_POSITION = OverlayPosition.DEFAULT_PEDAL
        // 工具按钮默认位置：x=0.03 ≈ 8dp@360dp 屏，y=0.04 ≈ 40dp@1000dp 高。
        // width/height 字段对 ToolButtonView 无意义（控件固定 96dp），保留只为
        // 架构统一。运行时 applySavedPosition() 只用 leftPx()/topPx()，不读 width/height。
        val TOOL_BUTTON_POSITION = OverlayPosition(0.03f, 0.04f, 0.12f, 0.12f)
        /** 围场服务器默认（与 PaddockClient.DEFAULT_SERVER 一致；空串 = 不覆盖） */
        const val PADDOCK_SERVER = ""
    }

    /**
     * Returns the shared config file.
     *
     * Config 跨进程路径策略（Android 11+ scoped storage）：
     * - 模块进程（ConfigActivity/ConfigProvider）：用 context.filesDir（应用私有
     *   内部存储，天然可读写，无需权限，不受 scoped storage 影响）。这个文件
     *   游戏进程不能直接读，但游戏进程通过 ContentResolver 调 ConfigProvider
     *   间接读取——Binder 路由到模块进程执行，模块进程对自己 filesDir 有权。
     * - 游戏进程直接读文件走不通（scoped storage 隔离 Android/data/<pkg>，
     *   外部存储根也 EACCES），所以游戏进程必须走 ConfigProvider 的 call(READ)。
     *   ModConfig.readFromTargetProcess 会先试 ContentProvider，失败再回退文件。
     *
     * 旧的"按 packageName 分流 + 外部存储根"路径在 targetSdk 35 下两边都不可达，
     * 是 M10 配置不流动的真正根因。
     */
    private fun getConfigFile(context: Context): File {
        // 模块进程：filesDir 始终可达（应用私有内部存储）。
        if (context.packageName == MODULE_PACKAGE) {
            return File(context.filesDir, FILE_NAME)
        }
        // 游戏进程直接读文件：理论上读不到模块的 filesDir，但保留分支以防
        // ContentProvider 不可用时回退（实际 readFromTargetProcess 会优先走 Provider）。
        // 走游戏自己的 externalFilesDir——游戏进程对它天然可读，至少不崩。
        val baseDir = context.getExternalFilesDir(null)
            ?: return File(Environment.getExternalStorageDirectory(), "AlaMobileTool/$FILE_NAME")
        return File(baseDir, FILE_NAME)
    }

    private fun getSharedConfigDir(context: Context): File {
        val file = getConfigFile(context)
        return file.parentFile ?: File(Environment.getExternalStorageDirectory(), "AlaMobileTool")
    }

    /**
     * Reads the module settings from the shared JSON file.
     * This works in both the module process and the target game process.
     */
    fun read(context: Context): Settings {
        return try {
            val file = getConfigFile(context)
            if (!file.exists()) {
                return defaultSettings()
            }

            val json = JSONObject(file.readText())
            val (tcMode, tcStrength, tcTiming) = migrateTc(json)
            val (absMode, absStrength, absPressure) = migrateAbs(json)
            Settings(
                pedalMode = migratePedalMode(json),
                enableAutoDrs = json.optBoolean(
                    KEY_ENABLE_AUTO_DRS,
                    Defaults.ENABLE_AUTO_DRS
                ),
                enableOvertakeLatch = json.optBoolean(
                    KEY_ENABLE_LATCH_OVERTAKE,
                    Defaults.ENABLE_LATCH_OVERTAKE
                ),
                enableProtectNextLap = json.optBoolean(
                    KEY_ENABLE_PROTECT_NEXT_LAP,
                    Defaults.ENABLE_PROTECT_NEXT_LAP
                ),
                showTrackLimits = json.optBoolean(
                    KEY_SHOW_TRACK_LIMITS,
                    Defaults.SHOW_TRACK_LIMITS
                ),
                enableUnlockSteerAngle = json.optBoolean(
                    KEY_ENABLE_UNLOCK_STEER_ANGLE,
                    Defaults.ENABLE_UNLOCK_STEER_ANGLE
                ),
                enableForce120Fps = json.optBoolean(
                    KEY_ENABLE_FORCE_120_FPS,
                    Defaults.ENABLE_FORCE_120_FPS
                ),
                disableAutoGear = json.optBoolean(
                    KEY_DISABLE_AUTO_GEAR,
                    Defaults.DISABLE_AUTO_GEAR
                ),
                enableManualShift = json.optBoolean(
                    KEY_ENABLE_MANUAL_SHIFT,
                    Defaults.ENABLE_MANUAL_SHIFT
                ),
                enableUnlock = json.optBoolean(
                    KEY_ENABLE_UNLOCK,
                    Defaults.ENABLE_UNLOCK
                ),
                enableTc = tcMode == TcMode.DEFAULT || tcStrength != TcStrength.OFF,
                enableAbs = absMode == AbsMode.DEFAULT || absStrength != AbsStrength.OFF,
                tcMode = tcMode,
                tcStrength = tcStrength,
                tcTiming = tcTiming,
                absMode = absMode,
                absStrength = absStrength,
                absPressure = absPressure,
                enableMusicReplace = json.optBoolean(
                    KEY_ENABLE_MUSIC_REPLACE,
                    Defaults.ENABLE_MUSIC_REPLACE
                ),
                enableV10Sound = json.optBoolean(
                    KEY_ENABLE_V10_SOUND,
                    Defaults.ENABLE_V10_SOUND
                ),
                renderResolutionMode = RenderResolutionMode.from(
                    json.optString(KEY_RENDER_RESOLUTION_MODE, Defaults.RENDER_RESOLUTION_MODE.value)
                ),
                renderResolutionPercent = json.optInt(
                    KEY_RENDER_RESOLUTION_PERCENT,
                    Defaults.RENDER_RESOLUTION_PERCENT
                ).coerceIn(RENDER_RESOLUTION_MIN_PERCENT, RENDER_RESOLUTION_MAX_PERCENT),
                hardwareAaMode = HardwareAaMode.from(
                    json.optString(KEY_HARDWARE_AA_MODE, Defaults.HARDWARE_AA_MODE.value)
                ),
                hidePhotoModeLogo = json.optBoolean(
                    KEY_HIDE_PHOTO_MODE_LOGO,
                    Defaults.HIDE_PHOTO_MODE_LOGO
                ),
                hideGamePedals = json.optBoolean(
                    KEY_HIDE_GAME_PEDALS,
                    Defaults.HIDE_GAME_PEDALS
                ),
                enableTcAbsIndicator = json.optBoolean(
                    KEY_ENABLE_TC_ABS_INDICATOR,
                    Defaults.ENABLE_TC_ABS_INDICATOR
                ),
                slipFeedbackMode = SlipFeedbackMode.from(
                    json.optString(KEY_SLIP_FEEDBACK_MODE, Defaults.SLIP_FEEDBACK_MODE.value)
                ),
                slipHapticIntensity = json.optInt(
                    KEY_SLIP_HAPTIC_INTENSITY,
                    Defaults.SLIP_HAPTIC_INTENSITY
                ).coerceIn(20, 100),
                slipVisualOpacity = json.optInt(
                    KEY_SLIP_VISUAL_OPACITY,
                    Defaults.SLIP_VISUAL_OPACITY
                ).coerceIn(20, 100),
                slipVisualStyle = SlipVisualStyle.from(
                    json.optString(KEY_SLIP_VISUAL_STYLE, Defaults.SLIP_VISUAL_STYLE.value)
                ),
                kerbHapticEnabled = json.optBoolean(
                    KEY_KERB_HAPTIC_ENABLED,
                    Defaults.KERB_HAPTIC_ENABLED
                ),
                pedalDeadzone = json.optDouble(
                    KEY_PEDAL_DEADZONE,
                    Defaults.PEDAL_DEADZONE.toDouble()
                ).toFloat(),
                pedalTransition = json.optDouble(
                    KEY_PEDAL_TRANSITION,
                    Defaults.PEDAL_TRANSITION.toDouble()
                ).toFloat(),
                brakeTransition = json.optDouble(
                    KEY_BRAKE_TRANSITION,
                    Defaults.BRAKE_TRANSITION.toDouble()
                ).toFloat(),
                throttleTransition = json.optDouble(
                    KEY_THROTTLE_TRANSITION,
                    Defaults.THROTTLE_TRANSITION.toDouble()
                ).toFloat(),
                pedalPriority = PedalPriority.from(
                    json.optString(KEY_PEDAL_PRIORITY, Defaults.PEDAL_PRIORITY.value)
                ),
                pedalInvert = migratePedalInvert(json),
                overlayAlpha = json.optDouble(KEY_OVERLAY_ALPHA, Defaults.OVERLAY_ALPHA.toDouble()).toFloat(),
                overlayBorderWidth = json.optDouble(KEY_OVERLAY_BORDER_WIDTH, Defaults.OVERLAY_BORDER_WIDTH.toDouble()).toFloat(),
                overlayCornerRadius = json.optDouble(KEY_OVERLAY_CORNER_RADIUS, Defaults.OVERLAY_CORNER_RADIUS.toDouble()).toFloat(),
                throttleCurve = PedalCurve.from(
                    json.optString(KEY_THROTTLE_CURVE, json.optString(KEY_LEGACY_PEDAL_CURVE, Defaults.THROTTLE_CURVE.value))
                ),
                brakeCurve = PedalCurve.from(
                    json.optString(KEY_BRAKE_CURVE, json.optString(KEY_LEGACY_PEDAL_CURVE, Defaults.BRAKE_CURVE.value))
                ),
                throttleCurvePoints = readCurvePoints(json, KEY_THROTTLE_CURVE_POINTS),
                brakeCurvePoints = readCurvePoints(json, KEY_BRAKE_CURVE_POINTS),
                pedalPosition = readOverlayPosition(json, KEY_PEDAL_POSITION, Defaults.PEDAL_POSITION),
                gearPosition = readOverlayPosition(json, KEY_GEAR_POSITION, Defaults.GEAR_POSITION),
                brakePosition = readOverlayPosition(json, KEY_BRAKE_POSITION, Defaults.BRAKE_POSITION),
                singlePedalPosition = readOverlayPosition(json, KEY_SINGLE_PEDAL_POSITION, Defaults.SINGLE_PEDAL_POSITION),
                // 工具按钮位置：当前不持久化（不写 write），但读路径保留——读出
                // JSON 里可能含这个 key（未来若开持久化），无 key 时落 Defaults。
                toolButtonPosition = readOverlayPosition(json, KEY_TOOL_POSITION, Defaults.TOOL_BUTTON_POSITION),
                paddockServer = json.optString(KEY_PADDOCK_SERVER, Defaults.PADDOCK_SERVER)
            )
        } catch (e: Throwable) {
            defaultSettings()
        }
    }

    /**
     * 把 Settings 序列化为配置 JSON 字符串（单参纯函数）。
     *
     * 从 [write] 主体抽出：跨包信箱（[CrossPkgMailbox]）与远端写入需要同一份
     * JSON，避免两处序列化逻辑漂移（"写出去的配置"与"读回来的配置"必须字节一致）。
     * 不含 position 三字段（position 由游戏进程持有，见 write 注释）。
     */
    fun buildJson(settings: Settings): String = JSONObject().apply {
        put(KEY_PEDAL_MODE, settings.pedalMode.value)
        put(KEY_ENABLE_AUTO_DRS, settings.enableAutoDrs)
        put(KEY_ENABLE_LATCH_OVERTAKE, settings.enableOvertakeLatch)
        put(KEY_ENABLE_PROTECT_NEXT_LAP, settings.enableProtectNextLap)
        put(KEY_SHOW_TRACK_LIMITS, settings.showTrackLimits)
        put(KEY_ENABLE_UNLOCK_STEER_ANGLE, settings.enableUnlockSteerAngle)
        put(KEY_ENABLE_FORCE_120_FPS, settings.enableForce120Fps)
        put(KEY_DISABLE_AUTO_GEAR, settings.disableAutoGear)
        put(KEY_ENABLE_MANUAL_SHIFT, settings.enableManualShift)
        put(KEY_ENABLE_UNLOCK, settings.enableUnlock)
        put(KEY_ENABLE_TC, settings.enableTc)
        put(KEY_ENABLE_ABS, settings.enableAbs)
        // TC 档位：字符串枚举值持久化。enableTc 上行照写（派生值），
        // 供旧版本 APK 回滚时读取。
        put(KEY_TC_MODE, settings.tcMode.value)
        put(KEY_TC_STRENGTH, settings.tcStrength.value)
        put(KEY_TC_TIMING, settings.tcTiming.value)
        // ABS 档位：同 TC 模式。enableAbs 上行照写（派生值）。
        put(KEY_ABS_MODE, settings.absMode.value)
        put(KEY_ABS_STRENGTH, settings.absStrength.value)
        put(KEY_ABS_PRESSURE, settings.absPressure.toDouble())
        put(KEY_ENABLE_MUSIC_REPLACE, settings.enableMusicReplace)
        put(KEY_ENABLE_V10_SOUND, settings.enableV10Sound)
        put(KEY_RENDER_RESOLUTION_MODE, settings.renderResolutionMode.value)
        put(KEY_RENDER_RESOLUTION_PERCENT, settings.renderResolutionPercent)
        put(KEY_HARDWARE_AA_MODE, settings.hardwareAaMode.value)
        put(KEY_HIDE_PHOTO_MODE_LOGO, settings.hidePhotoModeLogo)
        put(KEY_HIDE_GAME_PEDALS, settings.hideGamePedals)
        put(KEY_ENABLE_TC_ABS_INDICATOR, settings.enableTcAbsIndicator)
        put(KEY_SLIP_FEEDBACK_MODE, settings.slipFeedbackMode.value)
        put(KEY_SLIP_HAPTIC_INTENSITY, settings.slipHapticIntensity)
        put(KEY_SLIP_VISUAL_OPACITY, settings.slipVisualOpacity)
        put(KEY_SLIP_VISUAL_STYLE, settings.slipVisualStyle.value)
        put(KEY_KERB_HAPTIC_ENABLED, settings.kerbHapticEnabled)
        put(KEY_PEDAL_DEADZONE, settings.pedalDeadzone.toDouble())
        put(KEY_PEDAL_TRANSITION, settings.pedalTransition.toDouble())
        put(KEY_BRAKE_TRANSITION, settings.brakeTransition.toDouble())
        put(KEY_THROTTLE_TRANSITION, settings.throttleTransition.toDouble())
        put(KEY_PEDAL_PRIORITY, settings.pedalPriority.value)
        put(KEY_PEDAL_INVERT, settings.pedalInvert.value)
        put(KEY_OVERLAY_ALPHA, settings.overlayAlpha.toDouble())
        put(KEY_OVERLAY_BORDER_WIDTH, settings.overlayBorderWidth.toDouble())
        put(KEY_OVERLAY_CORNER_RADIUS, settings.overlayCornerRadius.toDouble())
        put(KEY_THROTTLE_CURVE, settings.throttleCurve.value)
        put(KEY_BRAKE_CURVE, settings.brakeCurve.value)
        put(KEY_THROTTLE_CURVE_POINTS, writeCurvePoints(settings.throttleCurvePoints))
        put(KEY_BRAKE_CURVE_POINTS, writeCurvePoints(settings.brakeCurvePoints))
        // 不写 position 三字段：position 由游戏进程持有（拖拽时
        // saveOverlayPosition 写游戏 externalFilesDir），ConfigActivity
        // 不管 position。广播 JSON 不含 position，ConfigReceiver 收到
        // 后合并——保留游戏进程已有的 position，只更新这里的非 position 字段。
        put(KEY_PADDOCK_SERVER, settings.paddockServer)
        put(KEY_SAVED_AT, System.currentTimeMillis())
    }.toString(2)

    /**
     * Writes the module settings to the module's filesDir (persistence backup)
     * AND broadcasts the JSON to the target game processes via ConfigReceiver.
     *
     * Android 11+ 包可见性 + scoped storage 让文件直读跨进程不可行：
     * - 模块 filesDir：模块进程可写，但游戏进程读不到（包不可见 + scoped）。
     * - 游戏 externalFilesDir：游戏进程可写，但模块进程写不到（uid 隔离）。
     *
     * 所以模块进程写完备份后，发定向广播给游戏包；游戏进程 ConfigReceiver
     * 收到后用自己 context 写自己 externalFilesDir（天然可写）。OverlayManager
     * 读同一路径生效。定向广播 setPackage() 不查 PackageManager 可见性，
     * 绕过 Android 11+ 的包可见性限制。
     */
    fun write(context: Context, settings: Settings) {
        val json = buildJson(settings)

        // 0. 跨包"信箱"：写 /sdcard/Android/media/<游戏包>/。
        for (pkg in GAME_PACKAGES) {
            CrossPkgMailbox.write(pkg, FILE_NAME, json)
        }

        // 1. 写模块 filesDir 作持久化备份（供 ConfigProvider 直读与模块内回显）。
        try {
            val file = File(context.filesDir, FILE_NAME)
            file.writeText(json)
            Logger.i("AlaMobileTool", "Config written to module filesDir: ${file.absolutePath}")
        } catch (e: Throwable) {
            Logger.e("AlaMobileTool", "ModConfig.write to filesDir failed", e)
        }

        // 2. 发定向广播给所有目标游戏包，让游戏进程 ConfigReceiver 即时合并并重建 Overlay。
        for (pkg in GAME_PACKAGES) {
            try {
                val intent = Intent(ConfigReceiver.ACTION_CONFIG_UPDATE)
                    .setPackage(pkg)
                    .putExtra(ConfigReceiver.EXTRA_JSON, json)
                context.sendBroadcast(intent)
                Logger.i("AlaMobileTool", "Config broadcast sent to $pkg")
            } catch (e: Throwable) {
                Logger.w("AlaMobileTool", "Config broadcast to $pkg failed", e)
            }
        }
    }

    /**
     * 模块 App 侧：把 `filesDir/ala_tool_config.json` 按需同步到跨包信箱（[App.syncMailbox] 调用）。
     *
     * 场景：卸载重装共存版游戏（清空 `/sdcard/Android/media/<pkg>/`）或首次授完 AFA 后，
     * 若用户未再次修改配置，在 ColorOS 拦截 `ConfigProvider` 的机型上游戏会读不到配置而回落默认值。
     * 仅在信箱缺失/为空或信箱 `saved_at` 落后于模块本地 `saved_at` 时原样原子补写，
     * **不刷新 `saved_at`**，保持时间戳新鲜度仲裁语义不变。
     */
    fun flushToMailbox(context: Context) {
        if (context.packageName != tools.alamobile.mod.BuildConfig.APPLICATION_ID) return
        if (!tools.alamobile.mod.util.AllFilesPermission.isGranted()) return
        val localFile = File(context.filesDir, FILE_NAME)
        if (!localFile.isFile) return
        val localJson = try {
            localFile.readText().takeIf { it.isNotBlank() }
        } catch (e: Throwable) {
            Logger.w(TAG, "flushToMailbox: read local config failed: ${e.message}")
            null
        } ?: return
        val localTs = try {
            JSONObject(localJson).optLong(KEY_SAVED_AT, 0L)
        } catch (_: Throwable) {
            0L
        }
        for (pkg in GAME_PACKAGES) {
            val mailboxFile = CrossPkgMailbox.file(pkg, FILE_NAME)
            val needSync = if (!mailboxFile.isFile) {
                true
            } else {
                val mailboxJson = try {
                    mailboxFile.readText()
                } catch (_: Throwable) {
                    ""
                }
                if (mailboxJson.isBlank()) {
                    true
                } else {
                    val mailboxTs = try {
                        JSONObject(mailboxJson).optLong(KEY_SAVED_AT, 0L)
                    } catch (_: Throwable) {
                        -1L
                    }
                    mailboxTs < localTs
                }
            }
            if (!needSync) continue
            if (CrossPkgMailbox.writeAtomic(pkg, FILE_NAME, localJson)) {
                Logger.i(TAG, "flushToMailbox: synced config to $pkg/$FILE_NAME (${localJson.length}B, ts=$localTs)")
            }
        }
    }

    /**
     * Saves a single overlay position into the existing config without
     * touching other keys. Safe to call from the target game process.
     *
     * ⚠️ **绝不刷新 [KEY_SAVED_AT]**（2026-10-28 定案，推翻 2026-10-04 的
     * `c283181`）。`saved_at` 的语义边界是「**最后一次全量配置写入**的时间」，
     * 而本方法只改 position 一个 key —— 用整份文件的新鲜度信号去表达一次局部
     * 改动，等于让拖一下屏幕就伪造出"配置是最新的"。四源新鲜度仲裁（[readFromTargetProcess]）
     * 一旦让这个被顶高的 local 赢出，就会拿**一份非 position 字段全是陈旧的**
     * JSON 覆盖掉 remote/provider/mailbox 里的权威值。
     *
     * 实机证据（2026-10-28，用户报「解除转向限制一直是开着的，进游戏要重新关-开
     * 才生效」）：本地文件 saved_at 被一次 23:17:57 的拖拽顶到最新 → 次日启动
     * `winner=local file` → `initSteerLimit unlock=false`（读到 10-25 的旧值），
     * 而 10-27 那次启动 `winner=ConfigProvider` → `unlock=true` 正确。其余十余项
     * 配置两次完全一致，因为用户 10-25 之后只改过这一个开关。
     *
     * position 本来就**不需要**靠 saved_at 竞争：[mergePositionFromLocalPublic]
     * **无条件**用 local 的 position 覆盖仲裁赢家。`c283181` 当初把这条隐式依赖
     * 当作隐患去消除，方向反了 —— 正确的做法是承认 position 走独立通道，而不是
     * 让它参与一个它并不代表的仲裁。
     *
     * If the shared directory cannot be created (e.g. missing storage
     * permission on Android 10+), the save is silently skipped so the
     * overlay editor does not crash the game.
     */
    fun saveOverlayPosition(context: Context, key: String, position: OverlayPosition) {
        try {
            val file = getConfigFile(context)
            file.parentFile?.mkdirs()
            val json = if (file.exists()) JSONObject(file.readText()) else JSONObject()
            json.put(key, position.toJson())
            file.writeText(json.toString(2))
            // 同步一份位置信箱（游戏进程写自己包 media 目录，无需权限）：模块进程
            // 被唤醒时把它拉进私有镜像，清游戏数据后由模块进程回填（见 GameMirror）。
            writePositionsMailbox(context, json)
            // 低频诊断日志（拖拽结束才落盘，非高频路径）：本路径 2026-10-28 前
            // 零日志，排查「本地配置被谁改新了」只能靠排除法。
            Logger.i(
                TAG,
                "position saved: $key x=%.4f y=%.4f w=%.4f h=%.4f ".format(
                    position.x, position.y, position.width, position.height
                ) + "saved_at=${json.optLong(KEY_SAVED_AT, 0L)} (not refreshed)"
            )
        } catch (e: Throwable) {
            // Storage may not be writable from the target game process; ignore.
            Logger.w(TAG, "position save failed: $key", e)
        }
    }

    /** 把配置 JSON 里的 POSITION_KEYS 抽出来写到游戏媒体目录的信箱文件（仅游戏进程）。 */
    private fun writePositionsMailbox(context: Context, configJson: JSONObject) {
        if (context.packageName == MODULE_PACKAGE) return
        val positions = JSONObject()
        for (key in POSITION_KEYS) {
            if (configJson.has(key)) positions.put(key, configJson[key])
        }
        if (positions.length() == 0) return
        CrossPkgMailbox.write(
            context.packageName,
            GameMirror.POSITIONS_MAILBOX_FILE,
            positions.toString()
        )
        GameMirror.requestSyncFromGameProcess(context)
    }

    /** 读游戏媒体目录的位置信箱（仅游戏进程；模块进程读不到自己包外的路径语义不同）。 */
    private fun readPositionsMailbox(context: Context): String? {
        if (context.packageName == MODULE_PACKAGE) return null
        return try {
            CrossPkgMailbox.read(context.packageName, GameMirror.POSITIONS_MAILBOX_FILE)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 清游戏数据后恢复：模块进程已把镜像里的位置信箱回填到游戏媒体目录，
     * 这里在游戏启动读取配置时把它合并进游戏本地 externalFilesDir 的配置文件
     * （本地缺的 position 键用信箱补），保证后续 saveOverlayPosition 不回丢旧位置。
     */
    private fun restorePositionsFromMailbox(context: Context) {
        if (context.packageName == MODULE_PACKAGE) return
        val mb = readPositionsMailbox(context) ?: return
        try {
            val mbObj = JSONObject(mb)
            if (mbObj.length() == 0) return
            val file = getConfigFile(context)
            val json = if (file.exists()) {
                try { JSONObject(file.readText()) } catch (_: Throwable) { JSONObject() }
            } else JSONObject()
            var changed = false
            for (key in POSITION_KEYS) {
                if (!json.has(key) && mbObj.has(key)) {
                    json.put(key, mbObj[key])
                    changed = true
                }
            }
            if (changed) {
                file.parentFile?.mkdirs()
                file.writeText(json.toString(2))
                Logger.i(TAG, "positions restored from mailbox into local config")
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "restorePositionsFromMailbox failed: ${e.message}")
        }
    }

    /** 游戏本地 externalFilesDir 配置 JSON，并用媒体目录位置信箱补缺失的 position 键。 */
    fun localConfigJsonWithMailboxPositions(context: Context): String? {
        val dir = context.getExternalFilesDir(null)
        val local = if (dir != null) {
            val file = File(dir, FILE_NAME)
            if (file.exists()) {
                try { file.readText() } catch (_: Throwable) { null }
            } else null
        } else null
        val mb = readPositionsMailbox(context) ?: return local
        return try {
            val mbObj = JSONObject(mb)
            val base = if (local != null) JSONObject(local) else JSONObject()
            for (key in POSITION_KEYS) {
                if (!base.has(key) && mbObj.has(key)) base.put(key, mbObj[key])
            }
            base.toString()
        } catch (_: Throwable) {
            local
        }
    }

    /**
     * Reads the module settings from the target game process.
     *
     * 读取优先级（M14-B 配置同步迁移）：
     * 1. **Remote Preferences**（libxposed API 102）：经 Binder 到 LSPosed daemon
     *    读 daemon SQLite 里的权威配置 JSON（ConfigActivity 经 App.xposedService 写入）。
     *    不依赖游戏进程是否在运行——daemon 常驻，根治 M11 首次滞后 bug
     *    （游戏没运行时广播丢失→下次启动读旧值）。
     * 2. **本地 externalFilesDir 回退**：Remote Preferences 不可用或失败时，读游戏进程
     *    自己 externalFilesDir 的 JSON（ConfigReceiver 收广播后写）。游戏运行时
     *    广播方案仍可靠，作为兜底。
     * 3. **默认值**：两者都没有时用 defaultSettings。
     *
     * position 字段（拖拽时 saveOverlayPosition 写）始终从本地 externalFilesDir 合并——
     * 模块 filesDir 的 JSON 不含 position（ConfigActivity 不管 position）。
     */
    fun readFromTargetProcess(context: Context): Settings {
        // ── 新鲜度仲裁（2026-09-07）──
        // 三存储通道都可能持有陈旧快照，固定优先级不再成立：
        // - remote prefs：NPatch 下 loader 返回游戏进程本地 fallback store 的
        //   老快照（实证 955 字节旧 JSON），LSPosed 下 daemon 虽权威但写入
        //   依赖 service 绑定时序；
        // - ConfigProvider：NPatch 下是模块 filesDir 的直读，但部分设备
        //   Unknown authority 拉不到；
        // - 游戏本地 externalFilesDir：依赖广播送达（游戏没运行时丢失）。
        // 策略：三源全取，比 KEY_SAVED_AT（epoch millis），最新者胜出。
        // 旧 JSON 无 saved_at = 0（最旧）。position 字段永远从本地合并
        // （position 由游戏进程拖拽持有，不走 ConfigActivity 写路径）。

        fun fetchProvider(): String? = try {
            val result = context.contentResolver.call(
                ConfigProvider.uri(),
                ConfigProvider.READ_METHOD,
                null,
                null
            )
            val json = result?.getString(ConfigProvider.KEY_JSON)
            if (json != null && json.isNotEmpty()) {
                Logger.i(TAG, "readFromTargetProcess: ConfigProvider ok, len=${json.length}")
                json
            } else {
                Logger.w(TAG, "readFromTargetProcess: ConfigProvider returned empty/null")
                null
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "readFromTargetProcess: ConfigProvider not reachable: ${e.message?.take(80)}")
            null
        }

        fun fetchLocal(): String? {
            val dir = context.getExternalFilesDir(null) ?: return null
            val file = File(dir, FILE_NAME)
            if (!file.exists()) return null
            return try {
                file.readText()
            } catch (e: Throwable) {
                Logger.w(TAG, "readFromTargetProcess: local read failed", e)
                null
            }
        }

        // ⚡ 【新通道 · 2026-09-12】跨包信箱读取：游戏进程读**自己包**的
        //    /sdcard/Android/media/<自己包>/ala_tool_config.json——同 uid 直读自己媒体
        //    目录，**无需任何权限**，且不依赖模块进程、不经 AMS、不受 stopped state 影响。
        //    这是在"模块 App 不运行 + ColorOS 关关联启动"下唯一能拿到最新配置的通道
        //    （模块 App 持 AFA 写入该文件；实机验证双向读写均成功）。
        //    与其它三源一起参与 saved_at 新鲜度仲裁（信箱是模块侧权威写入，通常最新）。
        fun fetchMailbox(): String? = try {
            val json = tools.alamobile.mod.config.CrossPkgMailbox.read(context.packageName, FILE_NAME)
            if (json != null && json.isNotEmpty()) {
                Logger.i(TAG, "readFromTargetProcess: mailbox ok, len=${json.length}")
                json
            } else {
                null
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "readFromTargetProcess: mailbox read failed: ${e.message}")
            null
        }

        fun savedAt(json: String?): Long = try {
            JSONObject(json ?: return 0L).optLong(KEY_SAVED_AT, 0L)
        } catch (e: Throwable) {
            0L
        }

        val providerJson = fetchProvider()
        val mailboxJson = fetchMailbox()
        // 清游戏数据后：游戏媒体目录的位置信箱已由模块进程回填，这里先把缺失的
        // position 键合并回游戏本地 externalFilesDir 配置（仅游戏进程生效）。
        restorePositionsFromMailbox(context)
        val localJson = fetchLocal()

        val providerTs = savedAt(providerJson)
        val mailboxTs = savedAt(mailboxJson)
        val localTsRaw = savedAt(localJson)

        val upstreamTs = maxOf(providerTs, mailboxTs)
        val localTs = if (upstreamTs > 0L && localTsRaw > upstreamTs) {
            Logger.w(
                TAG,
                "Config arbitration: local saved_at=${localTsRaw} 超过上游 $upstreamTs " +
                    "——疑似被历史 position 写入污染，按 0 处理（已淘汰）"
            )
            0L
        } else localTsRaw

        val bestJson = when {
            providerJson != null && providerTs >= mailboxTs && providerTs >= localTs -> providerJson
            mailboxJson != null && mailboxTs >= localTs -> mailboxJson
            else -> localJson
        }

        if (bestJson != null) {
            val winner = when (bestJson) {
                providerJson -> "ConfigProvider"
                mailboxJson -> "mailbox"
                else -> "local file"
            } + " (ts: provider=$providerTs mailbox=$mailboxTs local=$localTs)"
            val settings = fromJson(mergePositionFromLocalPublic(bestJson, localConfigJsonWithMailboxPositions(context)))
            Logger.i(TAG, "Config via freshness arbitration, winner=$winner pedalMode=${settings.pedalMode}")
            return settings
        }

        val localWithPositions = localConfigJsonWithMailboxPositions(context)
        if (localWithPositions != null) {
            val settings = fromJson(localWithPositions)
            Logger.i(TAG, "No upstream config; using local config + mailbox positions")
            return settings
        }
        Logger.i(TAG, "No config (provider+mailbox+local all empty), using defaults")
        return defaultSettings()
    }

    /**
     * 把 remote JSON（不含 position）与 local JSON（含 position）合并：
     * 以 remote 为基底，对每个 POSITION_KEY 用 local 里同 key 的值覆盖。
     * local 缺该 key 时保留 remote 的（remote 里通常是默认值）。local 为 null
     * 时直接返回 remote，position 走 fromJson 的默认。
     */
    fun mergePositionFromLocalPublic(remoteJson: String, localJson: String?): String {
        if (localJson == null) return remoteJson
        return try {
            val remote = JSONObject(remoteJson)
            val local = JSONObject(localJson)
            for (key in POSITION_KEYS) {
                if (local.has(key)) {
                    remote.put(key, local[key])
                }
            }
            remote.toString()
        } catch (e: Throwable) {
            remoteJson
        }
    }

    /** 从 JSON 字符串解析 Settings，供 ConfigProvider 和 readFromTargetProcess 复用。 */
    fun fromJson(json: String): Settings {
        return try {
            val j = JSONObject(json)
            val (tcMode, tcStrength, tcTiming) = migrateTc(j)
            val (absMode, absStrength, absPressure) = migrateAbs(j)
            Settings(
                pedalMode = migratePedalMode(j),
                enableAutoDrs = j.optBoolean(KEY_ENABLE_AUTO_DRS, Defaults.ENABLE_AUTO_DRS),
                enableOvertakeLatch = j.optBoolean(KEY_ENABLE_LATCH_OVERTAKE, Defaults.ENABLE_LATCH_OVERTAKE),
                enableProtectNextLap = j.optBoolean(KEY_ENABLE_PROTECT_NEXT_LAP, Defaults.ENABLE_PROTECT_NEXT_LAP),
                showTrackLimits = j.optBoolean(KEY_SHOW_TRACK_LIMITS, Defaults.SHOW_TRACK_LIMITS),
                enableUnlockSteerAngle = j.optBoolean(KEY_ENABLE_UNLOCK_STEER_ANGLE, Defaults.ENABLE_UNLOCK_STEER_ANGLE),
                enableForce120Fps = j.optBoolean(KEY_ENABLE_FORCE_120_FPS, Defaults.ENABLE_FORCE_120_FPS),
                disableAutoGear = j.optBoolean(KEY_DISABLE_AUTO_GEAR, Defaults.DISABLE_AUTO_GEAR),
                enableManualShift = j.optBoolean(KEY_ENABLE_MANUAL_SHIFT, Defaults.ENABLE_MANUAL_SHIFT),
                enableUnlock = j.optBoolean(KEY_ENABLE_UNLOCK, Defaults.ENABLE_UNLOCK),
                enableTc = tcMode == TcMode.DEFAULT || tcStrength != TcStrength.OFF,
                enableAbs = absMode == AbsMode.DEFAULT || absStrength != AbsStrength.OFF,
                tcMode = tcMode,
                tcStrength = tcStrength,
                tcTiming = tcTiming,
                absMode = absMode,
                absStrength = absStrength,
                absPressure = absPressure,
                enableMusicReplace = j.optBoolean(KEY_ENABLE_MUSIC_REPLACE, Defaults.ENABLE_MUSIC_REPLACE),
                enableV10Sound = j.optBoolean(KEY_ENABLE_V10_SOUND, Defaults.ENABLE_V10_SOUND),
                renderResolutionMode = RenderResolutionMode.from(
                    j.optString(KEY_RENDER_RESOLUTION_MODE, Defaults.RENDER_RESOLUTION_MODE.value)
                ),
                renderResolutionPercent = j.optInt(
                    KEY_RENDER_RESOLUTION_PERCENT,
                    Defaults.RENDER_RESOLUTION_PERCENT
                ).coerceIn(RENDER_RESOLUTION_MIN_PERCENT, RENDER_RESOLUTION_MAX_PERCENT),
                hardwareAaMode = HardwareAaMode.from(
                    j.optString(KEY_HARDWARE_AA_MODE, Defaults.HARDWARE_AA_MODE.value)
                ),
                hidePhotoModeLogo = j.optBoolean(
                    KEY_HIDE_PHOTO_MODE_LOGO,
                    Defaults.HIDE_PHOTO_MODE_LOGO
                ),
                hideGamePedals = j.optBoolean(KEY_HIDE_GAME_PEDALS, Defaults.HIDE_GAME_PEDALS),
                enableTcAbsIndicator = j.optBoolean(KEY_ENABLE_TC_ABS_INDICATOR, Defaults.ENABLE_TC_ABS_INDICATOR),
                slipFeedbackMode = SlipFeedbackMode.from(j.optString(KEY_SLIP_FEEDBACK_MODE, Defaults.SLIP_FEEDBACK_MODE.value)),
                slipHapticIntensity = j.optInt(KEY_SLIP_HAPTIC_INTENSITY, Defaults.SLIP_HAPTIC_INTENSITY).coerceIn(20, 100),
                slipVisualOpacity = j.optInt(KEY_SLIP_VISUAL_OPACITY, Defaults.SLIP_VISUAL_OPACITY).coerceIn(20, 100),
                slipVisualStyle = SlipVisualStyle.from(j.optString(KEY_SLIP_VISUAL_STYLE, Defaults.SLIP_VISUAL_STYLE.value)),
                kerbHapticEnabled = j.optBoolean(KEY_KERB_HAPTIC_ENABLED, Defaults.KERB_HAPTIC_ENABLED),
                pedalDeadzone = j.optDouble(KEY_PEDAL_DEADZONE, Defaults.PEDAL_DEADZONE.toDouble()).toFloat(),
                pedalTransition = j.optDouble(KEY_PEDAL_TRANSITION, Defaults.PEDAL_TRANSITION.toDouble()).toFloat(),
                brakeTransition = j.optDouble(KEY_BRAKE_TRANSITION, Defaults.BRAKE_TRANSITION.toDouble()).toFloat(),
                throttleTransition = j.optDouble(KEY_THROTTLE_TRANSITION, Defaults.THROTTLE_TRANSITION.toDouble()).toFloat(),
                pedalPriority = PedalPriority.from(j.optString(KEY_PEDAL_PRIORITY, Defaults.PEDAL_PRIORITY.value)),
                pedalInvert = migratePedalInvert(j),
                overlayAlpha = j.optDouble(KEY_OVERLAY_ALPHA, Defaults.OVERLAY_ALPHA.toDouble()).toFloat(),
                overlayBorderWidth = j.optDouble(KEY_OVERLAY_BORDER_WIDTH, Defaults.OVERLAY_BORDER_WIDTH.toDouble()).toFloat(),
                overlayCornerRadius = j.optDouble(KEY_OVERLAY_CORNER_RADIUS, Defaults.OVERLAY_CORNER_RADIUS.toDouble()).toFloat(),
                throttleCurve = PedalCurve.from(
                    j.optString(KEY_THROTTLE_CURVE, j.optString(KEY_LEGACY_PEDAL_CURVE, Defaults.THROTTLE_CURVE.value))
                ),
                brakeCurve = PedalCurve.from(
                    j.optString(KEY_BRAKE_CURVE, j.optString(KEY_LEGACY_PEDAL_CURVE, Defaults.BRAKE_CURVE.value))
                ),
                throttleCurvePoints = readCurvePoints(j, KEY_THROTTLE_CURVE_POINTS),
                brakeCurvePoints = readCurvePoints(j, KEY_BRAKE_CURVE_POINTS),
                pedalPosition = readOverlayPosition(j, KEY_PEDAL_POSITION, Defaults.PEDAL_POSITION),
                gearPosition = readOverlayPosition(j, KEY_GEAR_POSITION, Defaults.GEAR_POSITION),
                brakePosition = readOverlayPosition(j, KEY_BRAKE_POSITION, Defaults.BRAKE_POSITION),
                singlePedalPosition = readOverlayPosition(j, KEY_SINGLE_PEDAL_POSITION, Defaults.SINGLE_PEDAL_POSITION),
                toolButtonPosition = readOverlayPosition(j, KEY_TOOL_POSITION, Defaults.TOOL_BUTTON_POSITION),
                paddockServer = j.optString(KEY_PADDOCK_SERVER, Defaults.PADDOCK_SERVER)
            )
        } catch (e: Throwable) {
            defaultSettings()
        }
    }

    /**
     * One-way migration: if the new `pedal_mode` key is present, use it.
     * Otherwise if the legacy `enable_control_replacement` key is explicitly present,
     * derive from it:
     *   true  -> SINGLE (the legacy single-view default)
     *   false -> OFF
     * If neither key is present (e.g. a partial local JSON written solely by
     * `saveOverlayPosition` before the user ever saved settings in ConfigActivity),
     * keep the current default (`Defaults.PEDAL_MODE`, i.e. DUAL) instead of
     * silently downgrading to legacy SINGLE.
     */
    private fun migratePedalMode(json: JSONObject): PedalMode {
        val explicit = json.optString(KEY_PEDAL_MODE, "")
        if (explicit.isNotEmpty()) return PedalMode.from(explicit)
        if (json.has(KEY_LEGACY_ENABLE_CONTROL_REPLACEMENT)) {
            return if (json.optBoolean(KEY_LEGACY_ENABLE_CONTROL_REPLACEMENT, true)) PedalMode.SINGLE
            else PedalMode.OFF
        }
        return Defaults.PEDAL_MODE
    }

    /**
     * One-way migration: if the new `pedal_invert` key is present, use it.
     * Otherwise derive from the legacy `brake_invert` boolean:
     *   true  -> BRAKE (仅刹车踏板)
     *   false -> OFF (关闭)
     */
    private fun migratePedalInvert(json: JSONObject): PedalInvert {
        val explicit = json.optString(KEY_PEDAL_INVERT, "")
        if (explicit.isNotEmpty()) return PedalInvert.from(explicit)
        return if (json.optBoolean(KEY_LEGACY_BRAKE_INVERT, false)) PedalInvert.BRAKE else PedalInvert.OFF
    }

    /**
     * TC 档位生效值派生：模式说了算。DEFAULT 恒为原厂透传（mix=1 / eps=minspd=0
     * 不覆写），与缓存的 strength/timing 无关——否则"调回游戏默认"无法恢复原生
     * 行为（strength/timing 是记忆值，mode 才是生效开关）。CUSTOM 时按所选档
     * 生效，返回 (mix, eps, minspd) 三元组——eps/minspd 必须成对覆写（v1.4，
     * 见 [TcTiming] 注释）。
     */
    fun tcEffectiveParams(
        mode: TcMode,
        strength: TcStrength,
        timing: TcTiming
    ): Triple<Float, Float, Float> {
        return if (mode == TcMode.DEFAULT) Triple(1f, 0f, 0f)
        else Triple(strength.mix, timing.eps, timing.minspd)
    }

    /**
     * ABS 档位生效值派生：模式说了算（与 [tcEffectiveParams] 同构）。
     * DEFAULT 恒为原厂透传（bOverride=-1 不覆写，与缓存 strength 无关——
     * 否则"调回游戏默认"无法恢复原生行为）；CUSTOM 时按所选档生效。
     * 返回 (mix, bOverride, brakeScale) 三元组：
     * - mix：b 覆写总闸（CUSTOM+OFF → 0；native 端 mix≤0 忽略 b 覆写，
     *   "关闭 ABS"语义经 enableAbs 派生布尔走既有 usesABS=false 通道）
     * - bOverride：pulse 释放深度绝对值（<0 = 不覆写，恢复捕获基线）
     * - brakeScale：刹车输入请求等比缩放（v5，1.0 = 原生；与 ABS 模式/
     *   档位完全无关，任意状态下全局生效——tempBrakeF/F_base 内部曲线
     *   不触碰，输出压力全程 ×brakeScale）
     */
    fun absEffectiveParams(
        mode: AbsMode,
        strength: AbsStrength,
        pressure: Float
    ): Triple<Float, Float, Float> {
        return if (mode == AbsMode.DEFAULT) Triple(1f, -1f, pressure)
        else Triple(if (strength == AbsStrength.OFF) 0f else 1f, strength.bOverride, pressure)
    }

    /**
     * TC 档位读取 + 一代迁移（与 brake_invert → pedal_invert 的单向迁移模式一致）：
     * 新键 `tc_mode` 存在时直接用三键；否则从旧 `enable_tc` 布尔派生——
     * true（默认）→ 游戏默认；false → 自定义+关闭（旧"TC 开关关闭"语义）。
     * `enable_tc` 本身不再直接读取（由 [TcMode]/[TcStrength] 派生），
     * write 时照写派生值供旧版本回滚兼容。
     */
    private fun migrateTc(json: JSONObject): Triple<TcMode, TcStrength, TcTiming> {
        val explicitMode = json.optString(KEY_TC_MODE, "")
        if (explicitMode.isNotEmpty()) {
            return Triple(
                TcMode.from(explicitMode),
                TcStrength.from(json.optString(KEY_TC_STRENGTH, Defaults.TC_STRENGTH.value)),
                TcTiming.from(json.optString(KEY_TC_TIMING, Defaults.TC_TIMING.value))
            )
        }
        return if (json.optBoolean(KEY_ENABLE_TC, Defaults.ENABLE_TC)) {
            Triple(TcMode.DEFAULT, Defaults.TC_STRENGTH, Defaults.TC_TIMING)
        } else {
            Triple(TcMode.CUSTOM, TcStrength.OFF, Defaults.TC_TIMING)
        }
    }

    /**
     * ABS 档位读取 + 一代迁移（与 [migrateTc] 同构）：
     * 新键 `abs_mode` 存在时直接用三键；否则从旧 `enable_abs` 布尔派生——
     * true（默认）→ 游戏默认；false → 自定义+关闭 ABS（旧"ABS 开关关闭"
     * 语义原样保留，红线：老用户"ABS 关闭"不得悄悄变"游戏默认"）。
     * `enable_abs` 本身不再直接读取（由 [AbsMode]/[AbsStrength] 派生），
     * write 时照写派生值供旧版本回滚兼容。
     * 制动压力独立读取（无 legacy 键，无旧配置时落 1.0 = 不缩放），
     * clamp [0.5, 1.0] 防御异常值（旧配置存过更低的值会被抬到 0.5）。
     */
    private fun migrateAbs(json: JSONObject): Triple<AbsMode, AbsStrength, Float> {
        val pressure = json.optDouble(KEY_ABS_PRESSURE, Defaults.ABS_PRESSURE.toDouble())
            .toFloat()
            .coerceIn(0.5f, 1f)
        val explicitMode = json.optString(KEY_ABS_MODE, "")
        if (explicitMode.isNotEmpty()) {
            return Triple(
                AbsMode.from(explicitMode),
                AbsStrength.from(json.optString(KEY_ABS_STRENGTH, Defaults.ABS_STRENGTH.value)),
                pressure
            )
        }
        return if (json.optBoolean(KEY_ENABLE_ABS, Defaults.ENABLE_ABS)) {
            Triple(AbsMode.DEFAULT, Defaults.ABS_STRENGTH, pressure)
        } else {
            Triple(AbsMode.CUSTOM, AbsStrength.OFF, pressure)
        }
    }

    private fun readOverlayPosition(
        json: JSONObject,
        key: String,
        default: OverlayPosition
    ): OverlayPosition {
        val obj = json.optJSONObject(key) ?: return default
        return try {
            OverlayPosition(
                x = obj.optDouble("x", default.x.toDouble()).toFloat(),
                y = obj.optDouble("y", default.y.toDouble()).toFloat(),
                width = obj.optDouble("width", default.width.toDouble()).toFloat(),
                height = obj.optDouble("height", default.height.toDouble()).toFloat()
            )
        } catch (_: Throwable) {
            default
        }
    }

    /** 从 JSON 读曲线控制点列表。格式：[{x,y},{x,y},...]。解析失败/空返回空列表。 */
    private fun readCurvePoints(json: JSONObject, key: String): List<CurvePoint> {
        val arr = json.optJSONArray(key) ?: return emptyList()
        return try {
            val list = ArrayList<CurvePoint>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val x = o.optDouble("x", -1.0).toFloat()
                val y = o.optDouble("y", -1.0).toFloat()
                if (x < 0f || x > 1f || y < 0f || y > 1f) continue
                list.add(CurvePoint(x, y))
            }
            list.sortedBy { it.x }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** 把曲线控制点列表序列化为 JSON 数组。 */
    private fun writeCurvePoints(points: List<CurvePoint>): org.json.JSONArray {
        val arr = org.json.JSONArray()
        points.sortedBy { it.x }.forEach { p ->
            arr.put(JSONObject().apply {
                put("x", p.x.toDouble())
                put("y", p.y.toDouble())
            })
        }
        return arr
    }

    private fun OverlayPosition.toJson(): JSONObject {
        return JSONObject().apply {
            put("x", x.toDouble())
            put("y", y.toDouble())
            put("width", width.toDouble())
            put("height", height.toDouble())
        }
    }

    private fun defaultSettings(): Settings {
        return defaultSettingsPublic()
    }

    /** 供 ViewModel 在 IO 线程加载配置前提供默认值，避免主线程阻塞。 */
    fun defaultSettingsPublic(): Settings {
        return Settings(
            pedalMode = Defaults.PEDAL_MODE,
            enableAutoDrs = Defaults.ENABLE_AUTO_DRS,
            enableOvertakeLatch = Defaults.ENABLE_LATCH_OVERTAKE,
            enableProtectNextLap = Defaults.ENABLE_PROTECT_NEXT_LAP,
            showTrackLimits = Defaults.SHOW_TRACK_LIMITS,
            enableUnlockSteerAngle = Defaults.ENABLE_UNLOCK_STEER_ANGLE,
            enableForce120Fps = Defaults.ENABLE_FORCE_120_FPS,
            disableAutoGear = Defaults.DISABLE_AUTO_GEAR,
            enableManualShift = Defaults.ENABLE_MANUAL_SHIFT,
            enableUnlock = Defaults.ENABLE_UNLOCK,
            enableTc = Defaults.ENABLE_TC,
            enableAbs = Defaults.ENABLE_ABS,
            tcMode = Defaults.TC_MODE,
            tcStrength = Defaults.TC_STRENGTH,
            tcTiming = Defaults.TC_TIMING,
            absMode = Defaults.ABS_MODE,
            absStrength = Defaults.ABS_STRENGTH,
            absPressure = Defaults.ABS_PRESSURE,
            enableMusicReplace = Defaults.ENABLE_MUSIC_REPLACE,
            enableV10Sound = Defaults.ENABLE_V10_SOUND,
            renderResolutionMode = Defaults.RENDER_RESOLUTION_MODE,
            renderResolutionPercent = Defaults.RENDER_RESOLUTION_PERCENT,
            hardwareAaMode = Defaults.HARDWARE_AA_MODE,
            hidePhotoModeLogo = Defaults.HIDE_PHOTO_MODE_LOGO,
            hideGamePedals = Defaults.HIDE_GAME_PEDALS,
            enableTcAbsIndicator = Defaults.ENABLE_TC_ABS_INDICATOR,
            slipFeedbackMode = Defaults.SLIP_FEEDBACK_MODE,
            slipHapticIntensity = Defaults.SLIP_HAPTIC_INTENSITY,
            slipVisualOpacity = Defaults.SLIP_VISUAL_OPACITY,
            slipVisualStyle = Defaults.SLIP_VISUAL_STYLE,
            kerbHapticEnabled = Defaults.KERB_HAPTIC_ENABLED,
            pedalDeadzone = Defaults.PEDAL_DEADZONE,
            pedalTransition = Defaults.PEDAL_TRANSITION,
            brakeTransition = Defaults.BRAKE_TRANSITION,
            throttleTransition = Defaults.THROTTLE_TRANSITION,
            pedalPriority = Defaults.PEDAL_PRIORITY,
            pedalInvert = Defaults.PEDAL_INVERT,
            overlayAlpha = Defaults.OVERLAY_ALPHA,
            overlayBorderWidth = Defaults.OVERLAY_BORDER_WIDTH,
            overlayCornerRadius = Defaults.OVERLAY_CORNER_RADIUS,
            throttleCurve = Defaults.THROTTLE_CURVE,
            brakeCurve = Defaults.BRAKE_CURVE,
            throttleCurvePoints = Defaults.THROTTLE_CURVE_POINTS,
            brakeCurvePoints = Defaults.BRAKE_CURVE_POINTS,
            pedalPosition = Defaults.PEDAL_POSITION,
            gearPosition = Defaults.GEAR_POSITION,
            brakePosition = Defaults.BRAKE_POSITION,
            singlePedalPosition = Defaults.SINGLE_PEDAL_POSITION,
            toolButtonPosition = Defaults.TOOL_BUTTON_POSITION,
            paddockServer = Defaults.PADDOCK_SERVER
        )
    }

    data class Settings(
        val pedalMode: PedalMode,
        val enableAutoDrs: Boolean,
        // 自锁式超车按键（OTK 按钮点按切换）。带默认值 —— PedalOverlayView 的
        // 命名参数部分构造（37 行）无需改动即可编译。
        val enableOvertakeLatch: Boolean = Defaults.ENABLE_LATCH_OVERTAKE,
        // 禁止删除下一圈成绩（赛道限制作废圈速时只删本圈）。带默认值 ——
        // PedalOverlayView 的命名参数部分构造无需改动即可编译。
        val enableProtectNextLap: Boolean = Defaults.ENABLE_PROTECT_NEXT_LAP,
        // 显示实际赛道边界（用蓝色贴地线条描绘 TrackMaterial 物理网格外轮廓）。默认关闭。
        val showTrackLimits: Boolean = Defaults.SHOW_TRACK_LIMITS,
        // 解除最大转向角度限制（SetMaxSteeringAngle 恒用静态基础转角）。默认关。
        // 带默认值 —— 命名参数部分构造的调用点无需改动即可编译。
        val enableUnlockSteerAngle: Boolean = Defaults.ENABLE_UNLOCK_STEER_ANGLE,
        // 强制全局 120 FPS（hook Application.set_targetFrameRate，把 30/60 改写为 120）。
        // 默认关。带默认值 —— 命名参数部分构造的调用点无需改动即可编译。
        val enableForce120Fps: Boolean = Defaults.ENABLE_FORCE_120_FPS,
        val disableAutoGear: Boolean,
        val enableManualShift: Boolean,
        val enableUnlock: Boolean,
        val enableTc: Boolean = Defaults.ENABLE_TC,
        val enableAbs: Boolean = Defaults.ENABLE_ABS,
        // TC 档位。enableTc 为派生值（DEFAULT 恒 true；CUSTOM 时 strength≠OFF），
        // 由 read()/ViewModel 维护一致性。三字段带默认值——PedalOverlayView 的
        // 命名参数部分构造无需改动。
        val tcMode: TcMode = Defaults.TC_MODE,
        val tcStrength: TcStrength = Defaults.TC_STRENGTH,
        val tcTiming: TcTiming = Defaults.TC_TIMING,
        // ABS 档位。enableAbs 为派生值（DEFAULT 恒 true；CUSTOM 时 strength≠OFF），
        // 三字段带默认值——PedalOverlayView 的命名参数部分构造无需改动。
        val absMode: AbsMode = Defaults.ABS_MODE,
        val absStrength: AbsStrength = Defaults.ABS_STRENGTH,
        // 制动压力（v6：踏板行程重映射标尺，1.0 = 原生），与 absMode/absStrength
        // 完全无关；native 端 0xF0 饱和重映射实现，见 pedal_hook.c。
        val absPressure: Float = Defaults.ABS_PRESSURE,
        val enableMusicReplace: Boolean = Defaults.ENABLE_MUSIC_REPLACE,
        val enableV10Sound: Boolean = Defaults.ENABLE_V10_SOUND,
        val renderResolutionMode: RenderResolutionMode = Defaults.RENDER_RESOLUTION_MODE,
        val renderResolutionPercent: Int = Defaults.RENDER_RESOLUTION_PERCENT,
        val hardwareAaMode: HardwareAaMode = Defaults.HARDWARE_AA_MODE,
        val hidePhotoModeLogo: Boolean = Defaults.HIDE_PHOTO_MODE_LOGO,
        val hideGamePedals: Boolean = Defaults.HIDE_GAME_PEDALS,
        val pedalDeadzone: Float,
        val pedalTransition: Float,
        val brakeTransition: Float,
        val throttleTransition: Float = Defaults.THROTTLE_TRANSITION,
        val pedalPriority: PedalPriority = Defaults.PEDAL_PRIORITY,
        val pedalInvert: PedalInvert = Defaults.PEDAL_INVERT,
        // Overlay 视觉属性。cornerRadiusPx = ratio * min(width,height)/2：
        // 100% → 短边完全合拢为半圆。全部带默认值——PedalOverlayView 37 行的
        // 部分 Settings 构造（14 字段）无需改动即可编译。
        val overlayAlpha: Float = Defaults.OVERLAY_ALPHA,
        val overlayBorderWidth: Float = Defaults.OVERLAY_BORDER_WIDTH,
        val overlayCornerRadius: Float = Defaults.OVERLAY_CORNER_RADIUS,
        val throttleCurve: PedalCurve,
        val brakeCurve: PedalCurve,
        val throttleCurvePoints: List<CurvePoint> = Defaults.THROTTLE_CURVE_POINTS,
        val brakeCurvePoints: List<CurvePoint> = Defaults.BRAKE_CURVE_POINTS,
        val pedalPosition: OverlayPosition = OverlayPosition.DEFAULT_PEDAL,
        val gearPosition: OverlayPosition = OverlayPosition.DEFAULT_GEAR,
        val brakePosition: OverlayPosition = OverlayPosition.DEFAULT_BRAKE,
        val singlePedalPosition: OverlayPosition = OverlayPosition.DEFAULT_PEDAL,
        // 工具按钮位置。已纳入 POSITION_KEYS 合并（游戏进程拖拽时
        // saveOverlayPosition 写本地 externalFilesDir，回读时经 mergePosition
        // 合并进 settings）。未拖过时本地无此 key，落回 Defaults——
        // 行为与旧版"每次打开游戏回到默认位置"一致。
        val toolButtonPosition: OverlayPosition = Defaults.TOOL_BUTTON_POSITION,
        // TC/ABS 介入指示灯开关（默认开启，纯视觉）。
        val enableTcAbsIndicator: Boolean = Defaults.ENABLE_TC_ABS_INDICATOR,
        // 抓地力反馈：模式（关闭/振感/视觉/全部，默认全部）+ 最大振动强度
        // 百分比 ∈ [20,100]。两个字段同属一个功能组，走 native 采样通道
        // （slip_feedback.c）。起振点/峰值电平是 native 常量（用户规格，不可调）。
        val slipFeedbackMode: SlipFeedbackMode = Defaults.SLIP_FEEDBACK_MODE,
        val slipHapticIntensity: Int = Defaults.SLIP_HAPTIC_INTENSITY,
        // 视觉路的最大不透明度（%）与绘制风格。与 slipHapticIntensity 同构，
        // 但**键独立**——详见 KEY_SLIP_VISUAL_OPACITY 处"为什么不复用同一个键"。
        val slipVisualOpacity: Int = Defaults.SLIP_VISUAL_OPACITY,
        val slipVisualStyle: SlipVisualStyle = Defaults.SLIP_VISUAL_STYLE,
        // 路肩振感反馈：**只有开关**（默认关，2026-10-05 定案）。原先的独立强度
        // 滑条已删除（primitive 路径下 HAL 忽略 scale ⇒ 空转）。信号源见
        // KEY_KERB_HAPTIC_ENABLED 处说明。
        val kerbHapticEnabled: Boolean = Defaults.KERB_HAPTIC_ENABLED,
        // 围场服务器地址覆盖（S4）。空 = 用 PaddockClient 内置默认。
        // 仅 ConfigActivity 设置页可改；游戏进程读取链路经 ConfigReceiver 广播 JSON。
        val paddockServer: String = Defaults.PADDOCK_SERVER
    )
}
