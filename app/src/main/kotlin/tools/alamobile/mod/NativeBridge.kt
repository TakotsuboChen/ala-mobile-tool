package tools.alamobile.mod

import tools.alamobile.mod.util.Logger
import android.content.Context
import tools.alamobile.mod.config.ModConfig
import tools.alamobile.mod.offsets.OffsetTable
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

object NativeBridge {

    private const val TAG = "AlaMobileTool"
    private const val LIB_NAME = "ala-core"
    private val MODULE_PKG: String get() = BuildConfig.APPLICATION_ID

    /**
     * 模块 APK 路径提示（由 `AlaMobileModule.onModuleLoaded` 通过
     * `XposedModule.getModuleApplicationInfo().sourceDir` 注入）。
     * 兜底 `context == null` 且 ClassLoader 为内存 ByteBufferDexClassLoader 的场景。
     */
    @Volatile
    @JvmStatic
    var moduleApkPathHint: String? = null

    /**
     * Whether the native library is available for JNI calls in the current ClassLoader.
     *
     * In coexistence builds, LSPosed may use isolated ClassLoaders that each
     * load NativeBridge independently. The Android linker rejects loading the
     * same .so path twice. We work around this by extracting the .so to a
     * temp file and loading it with System.load(absolutePath).
     */
    @JvmStatic
    var isAvailable: Boolean = false
        private set

    init {
        // Try standard load first
        try {
            System.loadLibrary(LIB_NAME)
            isAvailable = true
            Logger.i(TAG, "libala-core.so loaded via standard System.loadLibrary")
        } catch (e: UnsatisfiedLinkError) {
            Logger.w(TAG, "Standard loadLibrary failed (ClassLoader conflict): ${e.message?.take(80)}")
        } catch (e: Throwable) {
            Logger.e(TAG, "Unexpected error loading libala-core.so: ${e.message}")
        }
    }

    /**
     * Force-loads the native library by extracting it to a temp file.
     *
     * Call this from BOTH AlaMobileModule.onPackageReady (LspModuleClassLoader)
     * AND OverlayManager (VectorModuleClassLoader) to ensure the JNI methods
     * are bound in every ClassLoader that uses NativeBridge.
     *
     * context==null 兜底：NPatch 早期 onPackageReady 时 context 常为 null，
     * 但 System.loadLibrary 在 NPatch 的隔离 ClassLoader 下可能失败
     *（vivo/OriginOS 上实测失败）。这时需要 forceLoad，但 forceLoad 原本
     * 依赖 Context 拿模块 APK 路径。改为先从 ClassLoader 反射拿 APK 路径
     *（NPatch 的 PathClassLoader 的 dex path 里含模块 APK 绝对路径），
     * 不依赖 Context。
     */
    @JvmStatic
    fun forceLoad(context: Context?) {
        if (isAvailable) return

        try {
            Logger.i(TAG, "forceLoad: extracting libala-core.so for classloader: ${NativeBridge::class.java.classLoader}")

            val apkPath = resolveModuleApkPath(context) ?: run {
                Logger.e(TAG, "forceLoad: cannot find module APK path (context=${context != null})")
                return
            }
            Logger.i(TAG, "forceLoad: module APK path = $apkPath")

            val tmpDir = System.getProperty("java.io.tmpdir", "/data/local/tmp") ?: "/data/local/tmp"
            val tempLib = File(context?.cacheDir ?: File(tmpDir),
                "libala-core-${System.currentTimeMillis()}.so")
            ZipFile(apkPath).use { zip ->
                val entry = zip.getEntry("lib/arm64-v8a/lib${LIB_NAME}.so")
                    ?: throw IllegalStateException("lib/arm64-v8a/lib${LIB_NAME}.so not found in APK")

                zip.getInputStream(entry).use { input ->
                    FileOutputStream(tempLib).use { output ->
                        input.copyTo(output)
                    }
                }
            }

            // Load the temp file - linker treats it as a new library
            System.load(tempLib.absolutePath)
            isAvailable = true
            Logger.i(TAG, "forceLoad successful: ${tempLib.absolutePath}")
        } catch (e: Throwable) {
            Logger.e(TAG, "forceLoad failed: ${e.message}", e)
        }
    }

    /**
     * 从 ClassLoader 反射拿模块 APK 路径。
     * NPatch 用 PathClassLoader（继承 BaseDexClassLoader）加载模块，
     * 其 pathList.dexElements[].path 含 APK 绝对路径。
     * 找到含 "tools.alamobile.mod" 的路径即为模块 APK。
     */
    /**
     * 解析模块 APK 的绝对路径。
     *
     * MusicPlayer 等组件需要从模块 APK 里直接读资源（raw/MP3），但游戏进程的
     * ClassLoader.getResourceAsStream 在 LSPosed/NPatch 下常找不到 APK 里的 raw
     * 资源（模块 ClassLoader 的 dexElements[].path 指向优化后的 dex 而非原 APK，
     * zip 查找落空——M23 真机"静音不播放"根因），必须拿 APK 绝对路径后自己解压。
     * 这与 forceLoad 提取 libala-core.so 是同一思路（M19 已实机验证）。
     *
     * 优先级：Context.getApplicationInfo → [moduleApkPathHint]（XposedModule 注入）
     * → ClassLoader 反射 → 类 codeSource location。
     */
    @JvmStatic
    fun resolveModuleApkPath(context: Context?): String? {
        if (context != null) {
            try {
                return context.packageManager.getApplicationInfo(MODULE_PKG, 0).sourceDir
            } catch (_: Throwable) {
                // 包可见性或早于 PackageManager 就绪时回落到 hint/反射
            }
        }
        moduleApkPathHint?.takeIf { File(it).isFile }?.let { return it }
        findModuleApkPathFromClassLoader()?.let { return it }
        return try {
            val location = NativeBridge::class.java.protectionDomain?.codeSource?.location
                ?: return null
            val file = File(location.toURI())
            if (file.isFile && file.name.endsWith(".apk")) file.absolutePath else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun findModuleApkPathFromClassLoader(): String? {
        return try {
            val cl = NativeBridge::class.java.classLoader ?: return null
            // BaseDexClassLoader.pathList (DexPathList)
            val pathListField = cl.javaClass.superclass?.getDeclaredField("pathList")
                ?: cl.javaClass.getDeclaredField("pathList")
            pathListField.isAccessible = true
            val pathList = pathListField.get(cl) ?: return null
            // DexPathList.dexElements (Element[])
            val dexElementsField = pathList.javaClass.getDeclaredField("dexElements")
            dexElementsField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val elements = dexElementsField.get(pathList) as? Array<Any> ?: return null
            for (element in elements) {
                // Element.dexFile (DexFile) or Element.path (String)
                val pathField = try {
                    element.javaClass.getDeclaredField("path")
                } catch (_: NoSuchFieldException) {
                    null
                }
                if (pathField != null) {
                    pathField.isAccessible = true
                    val path = pathField.get(element) as? String
                    if (path != null && path.contains(MODULE_PKG)) {
                        return path
                    }
                }
                // Fallback: Element.dexFile.fileName
                val dexFileField = try {
                    element.javaClass.getDeclaredField("dexFile")
                } catch (_: NoSuchFieldException) {
                    null
                }
                if (dexFileField != null) {
                    dexFileField.isAccessible = true
                    val dexFile = dexFileField.get(element) ?: continue
                    val fileNameField = try {
                        dexFile.javaClass.getDeclaredField("mFileName")
                    } catch (_: NoSuchFieldException) {
                        dexFile.javaClass.getDeclaredField("fileName")
                    }
                    fileNameField.isAccessible = true
                    val fileName = fileNameField.get(dexFile) as? String
                    if (fileName != null && fileName.contains(MODULE_PKG)) {
                        return fileName
                    }
                }
            }
            null
        } catch (e: Throwable) {
            Logger.w(TAG, "findModuleApkPathFromClassLoader failed: ${e.message}")
            null
        }
    }

    @JvmStatic
    external fun init(
        setThrottleInput: Long,
        setBrakeInput: Long,
        setClutchInput: Long,
        shiftUpOffset: Long,
        shiftDownOffset: Long,
        setGearOffset: Long,
        fixedUpdateOffset: Long,
        throttleField: Long,
        brakeField: Long,
        actualThrottleField: Long,
        actualBrakeField: Long,
        clutchField: Long,
        drivetrainGearField: Long,
        drivetrainFixedUpdateOffset: Long,
        drivetrainAutomaticField: Long,
        drivetrainDoGearShiftingOffset: Long,
        tractionFilterOffset: Long,
        handleAbsOffset: Long,
        roadForceAbsWriteOffset: Long,
        playerControlsUpdateOffset: Long,
        drsStateChanged: Long,
        manualDrsUsage: Long,
        billingManagerAwake: Long,
        billingManagerGetInstance: Long,
        billingManagerInitializeBilling: Long,
        billingManagerOnOwnedNone: Long,
        billingManagerOnPurchaseFailed: Long,
        billingManagerSetUnlocked: Long,
        billingManagerOnAlreadyOwned: Long,
        billingManagerIsUnlockedField: Long,
        billingManagerHasStoreConnectionField: Long,
        billingManagerHasCompletedOwnershipCheckField: Long,
        enableControlReplacement: Boolean,
        enableAutoDRS: Boolean,
        disableAutoGear: Boolean,
        enableUnlock: Boolean,
        enableTc: Boolean,
        enableAbs: Boolean,
        musicVolumeUpdate: Long,
        musicVolumeStart: Long,
        audioSourceSetVolume: Long,
        introLogoManagerStart: Long,
        audioSourceSetVolumeReal: Long
    )

    /**
     * 独立的 unlock hooks 早期安装——在 onPackageReady 早期调用，
     * 不等 15 秒延迟，让 hook_awake/hook_get_instance 能赶上 BillingManager 早期调用。
     */
    @JvmStatic
    external fun initUnlock(
        enableUnlock: Boolean,
        billingManagerAwake: Long,
        billingManagerGetInstance: Long,
        billingManagerInitializeBilling: Long,
        billingManagerOnOwnedNone: Long,
        billingManagerOnPurchaseFailed: Long,
        billingManagerSetUnlocked: Long,
        billingManagerOnAlreadyOwned: Long,
        billingManagerIsUnlockedField: Long,
        billingManagerHasStoreConnectionField: Long,
        billingManagerHasCompletedOwnershipCheckField: Long
    )

    /**
     * 独立的 intro hooks 早期安装——在 onPackageReady 早期调用，
     * 不等 15 秒延迟，让 IntroLogoManager.Start() hook 赶上开场动画。
     */
    @JvmStatic
    external fun initIntro(
        enableV10: Boolean,
        introLogoManagerStart: Long,
        introLogoManagerFade: Long,
        audioSourceSetVolumeReal: Long
    )

    /**
     * 独立的 music hooks 早期安装——在 onPackageReady 早期调用，不等 15 秒延迟。
     * 负责主菜单心跳（isInMainMenu）与静音原生主菜单音乐，使进入主界面时可立刻打断
     * 开屏音频并秒启主菜单音乐。
     */
    @JvmStatic
    external fun initMusic(
        enableReplace: Boolean,
        musicVolumeUpdate: Long,
        musicVolumeStart: Long,
        audioSourceSetVolume: Long
    )

    @JvmStatic
    fun initMusicSafe(enableReplace: Boolean) {
        if (!isAvailable) {
            Logger.w(TAG, "initMusicSafe: native not available")
            return
        }
        initMusic(
            enableReplace = enableReplace,
            musicVolumeUpdate = OffsetTable.HANDLE_MUSIC_VOLUME_UPDATE,
            musicVolumeStart = OffsetTable.HANDLE_MUSIC_VOLUME_START,
            audioSourceSetVolume = OffsetTable.AUDIO_SOURCE_SET_VOLUME
        )
    }

    /**
     * 自锁式超车按键 hooks 安装（不动 init() 参数签名，与 initLap/initIntro 同模式）。
     * hook HybridComponent.EnableOTK/DisableOTK —— 玩家 OTK 输入的唯一汇聚点
     *（屏幕按钮与手柄力学都经此），把「按住」改成「点一下切换」。游戏自己的
     * 合法性判定（ERS 是否解锁 / 电量是否够）完全不动。
     */
    @JvmStatic
    external fun initOvertake(
        enableLatchOvertake: Boolean,
        touchPressOtk: Long,
        touchReleaseOtk: Long,
        disableOtk: Long
    )

    /** 运行时开关自锁式超车按键（配置广播到达后调用，不重装 hook）。 */
    @JvmStatic
    external fun setOvertakeLatch(active: Boolean)

    /**
     * 禁止删除下一圈成绩 hooks 安装（不动 init() 参数签名，与 initOvertake 同模式）。
     * hook odometerHandler.InvalidateLap(float trackPercentage, bool isInPit) ——
     * 赛道限制作废圈速的唯一入口。开关开启时把 trackPercentage 压到 0，让游戏
     * 自己走 <=0.8 分支：只作废本圈、保住下一圈，提示文案同步变为
     * "Lap time deleted"（与模块实际行为一致）。
     */
    @JvmStatic
    external fun initNextLap(
        enableProtectNextLap: Boolean,
        invalidateLap: Long
    )

    /** 运行时开关禁止删除下一圈成绩（配置广播到达后调用，不重装 hook）。 */
    @JvmStatic
    external fun setProtectNextLap(active: Boolean)

    /**
     * 赛道内暂停菜单全模式保留「返回主菜单」选项 hooks 安装。
     * 覆盖 pauseHandler.Start（解除计时赛隐藏）、pauseHandler.MainMenu 与
     * odometerHandler.toMainMenu（计时赛先保存已跑圈速再直返主菜单 Garage_Baked）。
     */
    @JvmStatic
    external fun initPauseMenu(
        enableAlwaysShowMainMenu: Boolean,
        pauseHandlerStart: Long,
        pauseHandlerMainMenu: Long,
        odometerToMainMenu: Long,
        odometerCheckAndSaveTa: Long,
        gameObjectSetActive: Long,
        gameObjectGetActiveSelf: Long,
        audioListenerSetVolume: Long,
        toMainMenuButtonField: Int
    ): Boolean

    /** 运行时开关暂停菜单返回主菜单修复（门控撤权时调用，不重装 hook）。 */
    @JvmStatic
    external fun setPauseMenuActive(active: Boolean)

    /**
     * 解除最大转向角度限制 hooks 安装（不动 init() 参数签名，与 initNextLap 同模式）。
     *
     * hook `IRDSWheel.SetMaxSteeringAngle(float)` —— 游戏运行期改写"最大转向角"
     * 的唯一入口。游戏按车速把这个角度往下压（车速越高能打的角度越小），模块
     * 在开关开启时丢弃入参、把静态基础值 `maxSteeringAngle`(0x90) 写进运行期
     * 生效值 `maxSteeringAngleOld`(0x94)，让每只轮子始终保有原始转角。
     *
     * ⚠️ 字段偏移由 Java 侧下发（OffsetTable 是 IL2CPP 偏移的单一事实源，
     * native 侧不得硬编码）。见 native/src/steer_limit_hook.c。
     *
     * @param setMaxSteeringAngle `IRDSWheel.SetMaxSteeringAngle` 的 RVA
     * @param wheelMaxSteeringAngleField `IRDSWheel.maxSteeringAngle` 字段偏移（静态基础值）
     * @param wheelMaxSteeringAngleOldField `IRDSWheel.maxSteeringAngleOld` 字段偏移（运行期生效值）
     */
    @JvmStatic
    external fun initSteerLimit(
        enableUnlockSteerAngle: Boolean,
        setMaxSteeringAngle: Long,
        wheelMaxSteeringAngleField: Int,
        wheelMaxSteeringAngleOldField: Int
    )

    /** 运行时开关解除最大转向角度限制（配置广播到达后调用，不重装 hook）。 */
    @JvmStatic
    external fun setUnlockSteerAngle(active: Boolean)

    /**
     * 强制全局 120 FPS hooks 安装（不动 init() 参数签名，与 [initNextLap] 同模式）。
     *
     * 游戏移动端「画面 → 帧率」下拉只有 30 / 60 两项，玩家永远够不到 120；
     * 但引擎本身支持三档 —— `odometerHandler.setGameAndGraphicsVariables`
     * 按 `settingsValues._graphicsFramerate`(0x20) 硬编码 30 / 60 / 120。
     *
     * 模块 hook `Application.set_targetFrameRate(int)`，开关开启时把入参
     * 30 / 60 改写为 120，其它值原样透传。**不写任何游戏字段** ⇒ 不污染存档
     *（`odometerHandler.OnDestroy` 退赛道时会把 `sV` 全字段写回 saveFile）、
     * 也不影响设置页显示。
     *
     * ⚠️ 只解决**软件渲染上限**；屏幕实际刷新率是另一层约束，屏幕停在 60Hz
     * 时目标 120 不会带来可感知改善。详见 native/src/fps_unlock_hook.h。
     *
     * ⚠️ 走 **15s 延迟块**（与 next_lap/overtake/steer_limit 并列），不是早期路径 ——
     * 触发时机是进赛道，玩家从启动到进赛道远超 15s。
     *
     * @param setTargetFrameRate `Application.set_targetFrameRate(int)` 的 RVA
     */
    @JvmStatic
    external fun initFpsUnlock(
        enableForce120Fps: Boolean,
        setTargetFrameRate: Long
    )

    /** 运行时开关强制全局 120 FPS（配置广播到达后调用，不重装 hook）。 */
    @JvmStatic
    external fun setForce120Fps(active: Boolean)

    /**
     * 计时赛有效圈速监听 hooks 安装（log-only，无 UI）。
     * - IRDSLevelLoadVariables.Awake：捕获 LLV 单例 → 读 trackToRace 赛道名
     *   （20 条官方赛道自动识别，含 0..15 Built-in 与 16..19 Addressables DLC）。
     * - odometerHandler.HandleSectorsTimes：游戏自己的圈段事件（显式
     *   validLap + totalLapTime），维护会话最快有效圈。
     * 全部结果写入 native 日志（无条件写文件）。
     */
    @JvmStatic
    external fun initLap(
        irdsLevelLoadVariablesAwake: Long,
        odometerHandlerHandleSectorsTimes: Long
    )

    /**
     * 围场上传通道（S2）：轮询取走 order==2 有效圈事件（单槽，见 lap_hook.c）。
     * 有未消费事件返回 true，out 至少 11 元素、setupOut 至少 13 元素，填充：
     * ```
     * [0] lapSeq（去重，单调递增）   [1] gpIndex∈[0,19]   [2] lapMs
     * [3] pedalMode  [4] tcMode  [5] tcStrength  [6] absMode  [7] absStrength
     * [8] carId（-1=缺失）  [9] carEra（0=地效 1=主动空力，-1=缺失）
     * [10] hasSetup（1=setupOut 有效，0=整组无效）
     * ```
     * 索引 3..7 是**整圈辅助配置码**（0 = 缺失）。非 0 表示该圈全程配置未变过，
     * 可安全作为成绩属性上报。
     *
     * `setupOut` 的 13 个 float 顺序：前翼下压力 / 后翼下压力 / 前底盘高度 /
     * 后底盘高度 / 刹车平衡（**前**值）/ 前悬架刚度 / 后悬架刚度 / 前防倾杆 /
     * 后防倾杆 / 前外倾角 / 后外倾角 / 前束角 / 后束角。
     * ⚠️ `out[10] == 0` 时 `setupOut` 内容**无意义**（native 不写它，可能是上一次
     * 事件残留的旧值）——必须先判 hasSetup 再用。
     *
     * 消费成功后调 [markLapUploadConsumed]。
     */
    @JvmStatic
    external fun pollLapUpload(out: IntArray, setupOut: FloatArray): Boolean

    /** native 单槽消费确认（与 [pollLapUpload] 配对）。 */
    @JvmStatic
    external fun markLapUploadConsumed(lapSeq: Int)

    /**
     * 玩家车身份查询（2026-10-25）。返回 `carModifier.carUniqueID`
     * （= `CarDefinition.carId`），-1 = 尚未采到（不在赛道内）。
     *
     * `out` 三元素：`[0]` carUniqueID、`[1]` carType（0=地效 1=主动空力）、
     * `[2]` carNumber（与 carId 恒等，用于交叉校验）。
     *
     * 资源侧实证的 carId 区间：2023 地效 `0..19`、2026 主动空力 `20..41`，
     * 各车队两台车连号。⚠️ 游戏内**不存在**真实型号名（W17/RB22…），
     * 型号只能由 [CarCatalog] 维护 carId→型号 映射表。
     */
    @JvmStatic
    external fun pollCarIdentity(out: IntArray): Int

    /**
     * 推送当前辅助配置（模块启动 + 配置广播到达时）。native 只在**真正变化**时
     * 递增内部 epoch，故可重复调用；圈中途改过配置的圈会被判"不一致"记缺失。
     *
     * 码值 = [ModConfig.LapAssistCodes]（0 = 缺失/未知，非 0 为枚举序号 +1）。
     * 传 [ModConfig.LapAssistCodes.MISSING] 表示整维缺失。
     */
    @JvmStatic
    external fun setLapAssistConfig(
        pedalMode: Int,
        tcMode: Int,
        tcStrength: Int,
        absMode: Int,
        absStrength: Int
    )

    /**
     * [setLapAssistConfig] 的防御包装。**只接受原始配置五维**（不是可选类型）——
     * "缺失"由调用方决定不调用本函数表达（初始状态本就是缺失，且用户一旦配置
     * 过就不该回退成"缺失"；那种回退只能靠 [setLapAssistConfigMissing]）。
     */
    fun setLapAssistConfigSafe(cfg: ModConfig.LapAssistConfig) {
        if (!isAvailable) return
        try {
            val c = ModConfig.LapAssistCodes
            setLapAssistConfig(
                c.pedalCode(cfg.pedalMode),
                c.modeCode(cfg.tcCustom),
                cfg.tcStrengthCode,
                c.modeCode(cfg.absCustom),
                cfg.absStrengthCode,
            )
        } catch (e: Throwable) {
            Logger.w(TAG, "setLapAssistConfig failed", e)
        }
    }

    @JvmStatic
    external fun setThrottle(value: Float)

    @JvmStatic
    external fun setBrake(value: Float)

    @JvmStatic
    external fun setClutch(value: Float)

    @JvmStatic
    external fun shiftUp()

    @JvmStatic
    external fun shiftDown()

    @JvmStatic
    external fun setGear(gear: Int)

    @JvmStatic
    external fun setDRSActive(active: Boolean)

    @JvmStatic
    external fun setTcAbs(enableTc: Boolean, enableAbs: Boolean)

    @JvmStatic
    external fun initPlayerUsesAbsHook(getPlayerUsesAbsOffset: Long): Boolean

    // TC 档位（custom=false 不修改透传；custom=true 强覆盖游戏原生开关，
    // 强度插值 mix ∈ [0,1]，时机 (eps, minspd) 成对覆写 TCLSlip/TCLminSPD）。
    @JvmStatic
    external fun setTcParams(custom: Boolean, mix: Float, eps: Float, minspd: Float)

    // ABS 档位（custom=false 不修改透传；custom=true 强覆盖游戏原生开关，
    // bOverride = pulse 释放深度 b 绝对值，brakeScale = 刹车输入等比缩放）。
    @JvmStatic
    external fun setAbsParams(custom: Boolean, mix: Float, bOverride: Float, brakeScale: Float)

    @JvmStatic
    external fun setMusicReplace(enabled: Boolean)

    @JvmStatic
    external fun isMusicReplaceEnabled(): Boolean

    @JvmStatic
    external fun isInMainMenu(): Boolean

    // 设置 V10 引擎声浪开关（配置变更时调用）
    @JvmStatic
    external fun setV10Sound(enabled: Boolean)

    @JvmStatic
    external fun isIl2CppLoaded(): Boolean

    @JvmStatic
    fun isIl2CppLoadedSafe(): Boolean {
        if (!isAvailable) return false
        return try {
            isIl2CppLoaded()
        } catch (_: Throwable) {
            false
        }
    }

    // 查询开场动画是否已开始（one-shot：返回并清零）
    @JvmStatic
    external fun isIntroStarted(): Boolean

    // 查询开屏场景是否已开始淡黑切主场景（IntroLogoManager.Fade(0->1)）
    @JvmStatic
    external fun isIntroFadingOut(): Boolean

    fun isIntroFadingOutSafe(): Boolean {
        if (!isAvailable) return false
        return try {
            isIntroFadingOut()
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 主动触发一次强制解锁，不依赖 hook 触发时机。
     * 在 15s 延迟路径中作为 one-shot 调用：通过 get_Instance() 获取 BillingManager
     * 单例指针，直接调 SetUnlocked(true) 解锁 + OnAlreadyOwned 辅助。
     * 返回 true 表示解锁执行成功，false 表示拿不到实例（可能 BillingManager 尚未初始化）。
     */
    @JvmStatic
    external fun forceUnlockNow(): Boolean

    /**
     * 查询 TC/ABS 介入指示灯信号（TcAbsIndicatorView 主线程 Handler 轮询，~60Hz）。
     * outTc/outAbs 各为 int[1]：介入电平（0/1，native 侧已合成 25Hz 闪烁
     * 相位——ABS=介入&&pulseBrakes 方波，TC=削减&&帧相位时钟）。
     * native 写侧在物理线程 hook 路径，读侧 volatile 无锁。
     */
    @JvmStatic
    external fun queryTcAbsIndicator(outTc: IntArray, outAbs: IntArray)

    /**
     * 滑移率反馈参数下发（滑移率反馈功能的振感/视觉开关 + 纵向满振点）。
     *
     * - enabled = 模式 ∈ {振感, 视觉, 全部}；关闭时不采样（native 侧电平恒 0）。
     * - fullZ：**纵向通道**的满振点。`z = max_i |σ_i| / maxSlip_i` 是"该轮此刻
     *   用了峰值的多少倍"（z = 1 即轮胎峰值），`z ≥ fullZ` 即满强度。
     *   正常恒为 [ModConfig.SLIP_FEEDBACK_FULL_Z]（= 10.0，即 σ 的物理饱和点）。
     *   **横向通道（α/maxAngle）硬封顶 0.25，不使用这个参数。**
     *
     * ⚠️ 2026-09-22 第八轮定案（**量纲闭合**，前七轮都栽在这里）。
     * 反汇编 `IRDSWheel.SlipRatio`(0x1a7da24) **全函数**后确认：
     *
     *     slipRatio(0x104) = min(1, ω_norm/8) · clamp(−LV.z / max(wMagnitud,1), ≥0)
     *
     * 即 `slipRatio` **本身就是那个函数的输出**，内部已经归一化过一次。
     * 所以旧版算的 `slipRatio / maxSlip` 是**双重归一化**（ψ(σ)/ψ_peak）：
     * 锁死只有 10、普通起步 3~7，两者差不到一个数量级 ⇒ 纵向永远拉不开档次，
     * 这才是「起步没打滑也满振」与「锁死振不强」这对矛盾的统一根因。
     *
     * 修法三条（都是结构性的，不依赖任何坐标系推断）：
     * 1. **分子改 `|σ|`、不除 `slipRatioClamp`** ⇒ 量程回到与 maxSlip 同量纲的
     *    0~10.6（σ 被 RoadForce 夹到 ±1、maxSlip≈0.094~0.103）。
     * 2. **锚点按实测分档重标定**（2026-10-02）：实测巡航 z≈0.02~0.17、
     *    普通过弯 0.88~2.40、极限过弯 3.9~7.7、锁死/空转 10.2~10.75。旧锚点
     *    （静默 0.40 / 膝盖 1.0 / 满振 3.5）把普通过弯全推到 0.2~0.7 电平上
     *    = 「低速拐弯太振」的量化根因。新锚点：静默 1.0、膝盖 4.0（= 1/4 电平）、
     *    满振 10.0（= 饱和点）。膝盖以内用幂次（`t^0.6`）保证小滑移连续可感，
     *    膝盖以后线性且斜率只降不升 ⇒ 用户否定过的「滑了就突然爆发」不可能。
     * 3. **横向硬封顶 1/4**（静默 1.5 / 封顶 4.0）⇒ `SlipAngle` 在低速的 atan
     *    饱和假象（分母被 `max(...,1)` 钳住，α 退化成 `atan(LV.x)`，含打舵
     *    本身的合法横向速度，实测达峰值 7 倍）再大也只是 1/4——恰好是用户对
     *    "用尽抓地力"的规格值。高速没这个假象，因为游戏自己的
     *    `LockSteerAtSlipAngle`(0x1a678c8) 不让打大舵角（这解释了「越低速越振」
     *    「高速打满方向一点都不振」）。
     *
     * 四条工况：锁死 → 纵向满振；出弯空转 → 纵向满振；高 G 过弯 → 横向 1/4；
     * 普通过弯 → 纵向 <0.2 且横向 <0.25 ⇒ 几乎无感。详见 native/src/slip_feedback.h。
     *
     * 静默点/膝盖处电平（1.0 / 4.0 / 0.25）是用户规格，写在 native 常量里，
     * 不在此下发。
     *
     * 低频调用（配置变更/启动时），不重装 hook，同 [setTcParams] 模式。
     */
    @JvmStatic
    external fun setSlipFeedbackParams(enabled: Boolean, fullZ: Float)

    /**
     * 标定探针开关：开启后 native 每约 3 秒往 `ala_tool_native.log` 落一组
     * 实测数据——逐轮原始 σ/α/峰值、两通道各自的峰值（maxLon/maxLat）、
     * 车速峰值、Fn、**游戏自己算的 `unitSlip`/`unitAngle`**（量纲外部校验
     * 锚点）。用于回归校验三条锚点：锁死/空转 maxLon≈10.5、极限过弯 maxLon≈4~8、
     * 普通过弯 maxLon≤2.4 且 maxLat≤2.7。自限时 10 分钟，到点自动关。
     *
     * 只在游戏进程有效（native 侧）。release 构建由 Java 侧显式调
     * （供需要实测标定的场合使用）。
     */
    @JvmStatic
    external fun setSlipFeedbackProbe(enabled: Boolean)

    /**
     * 查询滑移率反馈电平 0..1（[tools.alamobile.mod.overlay.SlipFeedbackView]
     * 主线程 Handler 轮询，~60Hz）。outLevel = float[1]，native 直写缓冲。
     * native 写侧在物理线程 carController 白名单路径，读侧 volatile 无锁。
     */
    @JvmStatic
    external fun querySlipFeedback(outLevel: FloatArray)

    /**
     * **按时间窗口批量取电平样本**（第九轮流式路径）。
     *
     * 物理帧 50Hz、Java 轮询 60Hz 不同步，只取"最新值"会读重/漏帧。本函数
     * 返回自 `fromSeq` 以来的全部样本（最多 `max` 个），并回传下一个待读序号。
     *
     * 用途是**流式重发振感**：每 20ms 取一次增量，N 个电平各对应一段波形，
     * 段序 = 物理帧序 ⇒ 幅度起伏 = 真实信号起伏，**没有人为调制频率**——
     * 这是唯一能做出"不糊"质感的路（人造调制频率受 LRA 机械带宽与 5ms 段长
     * 双重限制，能渲染出来的必然落在"波动/嗡"感知区，即用户说的"共振感"）。
     *
     * @param out     输出缓冲（调用方分配，长度 ≥ max）
     * @param max     最多取几个（native 侧上限 64）
     * @param fromSeq 上次返回的 outNext[0]（首次传 0 = 从当前开始）
     * @param outNext int[1]，回传下一个待读序号
     * @return 实际写入的样本数
     */
    @JvmStatic
    external fun drainSlipFeedback(
        out: FloatArray, max: Int, fromSeq: Int, outNext: IntArray
    ): Int

    /**
     * 路肩振感开关（低频：配置变更/启动时，不重装 hook）。
     *
     * 信号源 = `IRDSWheel.materialIndex(0x2E8) == -5`，**就是游戏自己判定
     * "在路肩上"的那一条**——反汇编 `IRDSCarVisuals.TireModelVisuals`(0x1A68B4C)
     * 实证游戏用同一个判断去置 `carController.kerbSound`，而
     * `IRDSSoundController.kerbSoundUpdate` 读它播路肩音。所以本通道与游戏
     * 路肩音**逐帧同步**，不需要模块自造判据。
     *
     * 强度/颗粒率全部在 native 常量区（`native/src/kerb_haptic.c`）——
     * 它们随实机标定频繁调整，放 Java 侧会让"调参"变成跨语言改动。
     */
    @JvmStatic
    external fun setKerbHapticEnabled(enabled: Boolean)

    /**
     * 查询路肩电平 0..1 与**目标颗粒率**（Hz，未压路肩时 0）。
     *
     * 颗粒率不在 native 侧合成波形——波形的段长/段数由 LRA 硬件能力决定，
     * 属 Java 侧 [tools.alamobile.mod.overlay.HapticMixer] 的职责。native 只
     * 回答"现在该多快"。
     *
     * @param outLevel float[1]，电平
     * @param outRate  float[1]，目标颗粒率（Hz）
     */
    @JvmStatic
    external fun queryKerbHaptic(outLevel: FloatArray, outRate: FloatArray)

    /**
     * 初始化"隐藏游戏原生油门/刹车按钮"功能。
     * 启动 native 后台轮询线程，每 2 秒遍历 IRDSUIMobileControls 布局 GameObject
     * 子物体，按名字匹配 "Throttle"/"Brake" 并 SetActive(false)，跳过 "Clutch"。
     * enabled=false 时启动线程但不执行隐藏。
     * RVA 全部由 OffsetTable 注入（见 CLAUDE.md：native 不得硬编码 RVA）。
     */
    @JvmStatic
    external fun initHidePedals(
        enabled: Boolean,
        getInstanceOffset: Long,
        goSetActiveOffset: Long,
        goGetActiveSelfOffset: Long,
        goGetTransformOffset: Long,
        componentGetGameObjectOffset: Long,
        transformGetChildOffset: Long,
        transformGetChildCountOffset: Long,
        objectGetNameOffset: Long
    )

    /**
     * 实时切换"隐藏游戏原生油门/刹车按钮"开关。
     * 配置广播到达游戏进程后由 ConfigReceiver 调用，无需重启游戏。
     */
    @JvmStatic
    external fun setHidePedalsEnabled(enabled: Boolean)

    /**
     * 从 Android 主线程（Java Handler.postDelayed）调用。
     * 补充 hide_pedals_tick——计时赛加载期间 proxy_player_controls_update
     * 调用频率极低，Java Handler 每 100ms 调用确保按钮及时隐藏。
     */
    @JvmStatic
    external fun hidePedalsApply()

    /** 安装涂装注入与导出防护 hooks（幂等；早期路径和 15s 延迟路径均可安全调用）。 */

    @JvmStatic
    fun setThrottleSafe(value: Float) {
        if (!isAvailable) return
        try { setThrottle(value) } catch (e: Throwable) { Logger.w(TAG, "setThrottle failed", e) }
    }

    @JvmStatic
    fun setBrakeSafe(value: Float) {
        if (!isAvailable) return
        try { setBrake(value) } catch (e: Throwable) { Logger.w(TAG, "setBrake failed", e) }
    }

    @JvmStatic
    fun shiftUpSafe() {
        if (!isAvailable) return
        try { shiftUp() } catch (e: Throwable) { Logger.w(TAG, "shiftUp failed", e) }
    }

    @JvmStatic
    fun shiftDownSafe() {
        if (!isAvailable) return
        try { shiftDown() } catch (e: Throwable) { Logger.w(TAG, "shiftDown failed", e) }
    }

    @JvmStatic
    fun setDRSActiveSafe(active: Boolean) {
        if (!isAvailable) return
        try { setDRSActive(active) } catch (e: Throwable) { Logger.w(TAG, "setDRSActive failed", e) }
    }

    /**
     * 运行时同步「自锁式超车按键」开关（不重装 hook，同 [setDRSActiveSafe] 模式）。
     * hook 恒装上，开关在 native 回调内判定。
     */
    @JvmStatic
    fun setOvertakeLatchSafe(active: Boolean) {
        if (!isAvailable) return
        try { setOvertakeLatch(active) } catch (e: Throwable) { Logger.w(TAG, "setOvertakeLatch failed", e) }
    }

    /**
     * 禁止删除下一圈成绩 hooks 安装安全包装。native 不可用 / 加载失败时静默降级 ——
     * 等价于功能不生效（赛道限制照常连带删除下一圈），不影响游戏。
     */
    @JvmStatic
    fun initNextLapSafe(enableProtectNextLap: Boolean) {
        if (!isAvailable) return
        try {
            initNextLap(
                enableProtectNextLap = enableProtectNextLap,
                invalidateLap = OffsetTable.ODOMETER_HANDLER_INVALIDATE_LAP
            )
        } catch (e: Throwable) {
            Logger.w(TAG, "initNextLap failed", e)
        }
    }

    /**
     * 运行时同步「禁止删除下一圈成绩」开关（不重装 hook，同 [setOvertakeLatchSafe] 模式）。
     */
    @JvmStatic
    fun setProtectNextLapSafe(active: Boolean) {
        if (!isAvailable) return
        try { setProtectNextLap(active) } catch (e: Throwable) { Logger.w(TAG, "setProtectNextLap failed", e) }
    }

    /**
     * 赛道内暂停菜单全模式保留「返回主菜单」hooks 安装安全包装。
     */
    @JvmStatic
    fun initPauseMenuSafe(enableAlwaysShowMainMenu: Boolean): Boolean {
        if (!isAvailable) return false
        return try {
            initPauseMenu(
                enableAlwaysShowMainMenu = enableAlwaysShowMainMenu,
                pauseHandlerStart = OffsetTable.PAUSE_HANDLER_START,
                pauseHandlerMainMenu = OffsetTable.PAUSE_HANDLER_MAIN_MENU,
                odometerToMainMenu = OffsetTable.ODOMETER_HANDLER_TO_MAIN_MENU,
                odometerCheckAndSaveTa = OffsetTable.ODOMETER_HANDLER_CHECK_AND_SAVE_TA,
                gameObjectSetActive = OffsetTable.UNITY_GAME_OBJECT_SET_ACTIVE,
                gameObjectGetActiveSelf = OffsetTable.UNITY_GAME_OBJECT_GET_ACTIVE_SELF,
                audioListenerSetVolume = OffsetTable.UNITY_AUDIO_LISTENER_SET_VOLUME,
                toMainMenuButtonField = OffsetTable.PAUSE_HANDLER_TO_MAIN_MENU_BUTTON_FIELD.toInt()
            )
        } catch (e: Throwable) {
            Logger.w(TAG, "initPauseMenu failed", e)
            false
        }
    }

    /** 运行时同步暂停菜单返回主菜单修复开关（ForceUpdateGate 撤权时关停）。 */
    @JvmStatic
    fun setPauseMenuActiveSafe(active: Boolean) {
        if (!isAvailable) return
        try { setPauseMenuActive(active) } catch (e: Throwable) { Logger.w(TAG, "setPauseMenuActive failed", e) }
    }

    /** 游戏内「设置 → 玩法 → 比赛长度」注入 "1 laps" 选项（默认开启）。 */
    @JvmStatic
    external fun initRaceLength(
        settingsAwake: Long,
        settingsLoadMenu: Long,
        settingsAcceptValues: Long,
        getRaceLengthSetting: Long,
        standingsLogicAwake: Long,
        prerunSetCorrectLabel: Long,
        prerunCheckChangedLaps: Long,
        ddGetOptions: Long,
        ddSetValue: Long,
        ddRefreshShown: Long
    ): Boolean

    @JvmStatic
    fun initRaceLengthSafe(): Boolean {
        if (!isAvailable) return false
        return try {
            initRaceLength(
                settingsAwake = OffsetTable.SETTINGS_HANDLER_AWAKE,
                settingsLoadMenu = OffsetTable.SETTINGS_HANDLER_LOAD_SETTINGS_TO_MENU,
                settingsAcceptValues = OffsetTable.SETTINGS_HANDLER_ACCEPT_NEW_VALUES,
                getRaceLengthSetting = OffsetTable.GLOBAL_VARIABLES_GET_RACE_LENGTH_SETTING,
                standingsLogicAwake = OffsetTable.STANDINGS_LOGIC_AWAKE,
                prerunSetCorrectLabel = OffsetTable.PRERUN_HANDLER_SET_CORRECT_LABEL,
                prerunCheckChangedLaps = OffsetTable.PRERUN_HANDLER_CHECK_FOR_CHANGED_LAPS,
                ddGetOptions = OffsetTable.TMP_DROPDOWN_GET_OPTIONS,
                ddSetValue = OffsetTable.TMP_DROPDOWN_SET_VALUE,
                ddRefreshShown = OffsetTable.TMP_DROPDOWN_REFRESH_SHOWN_VALUE
            )
        } catch (e: Throwable) {
            Logger.w(TAG, "initRaceLength failed", e)
            false
        }
    }

    /** 游戏「新安装默认设置」覆写 + 无陀螺仪设备隐藏 UI/强制重力感应 + 去除主界面首次 Sign in 弹窗。 */
    @JvmStatic
    external fun initSettingsDefaults(
        initGl: Long,
        initVk: Long,
        loadPlayerSettings: Long,
        controlAdjustStart: Long,
        controlAdjustAndroidUsesGyro: Long,
        controlAdjustGyroOptionField: Int,
        processAuth: Long,
        firstConnNo: Long,
        androidHwGyro: Int
    ): Boolean

    @Volatile
    private var gyroProbeLogged = false

    private fun detectHardwareGyroscope(context: android.content.Context?): Int {
        if (context == null) return -1
        return try {
            val sm = context.getSystemService(android.content.Context.SENSOR_SERVICE) as? android.hardware.SensorManager
                ?: return -1
            val gyro = sm.getDefaultSensor(android.hardware.Sensor.TYPE_GYROSCOPE)
            val gravity = sm.getDefaultSensor(android.hardware.Sensor.TYPE_GRAVITY)
            val accel = sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
            val usable = if (gyro != null && gravity != null) 1 else 0
            if (!gyroProbeLogged) {
                gyroProbeLogged = true
                Logger.i(
                    TAG,
                    "GyroProbe: gyro=${gyro?.name} gravity=${gravity?.name} accel=${accel?.name} hwGyro=$usable"
                )
            }
            usable
        } catch (e: Throwable) {
            Logger.w(TAG, "GyroProbe failed", e)
            -1
        }
    }

    @JvmStatic
    fun initSettingsDefaultsSafe(context: android.content.Context? = null): Boolean {
        if (!isAvailable) return false
        return try {
            initSettingsDefaults(
                initGl = OffsetTable.GLOBAL_VARIABLES_INITIALIZE_SETTINGS_OPENGL,
                initVk = OffsetTable.GLOBAL_VARIABLES_INITIALIZE_SETTINGS_VULKAN,
                loadPlayerSettings = OffsetTable.SAVE_LOAD_MANAGER_LOAD_PLAYER_SETTINGS,
                controlAdjustStart = OffsetTable.CONTROL_ADJUST_HANDLER_START,
                controlAdjustAndroidUsesGyro = OffsetTable.CONTROL_ADJUST_HANDLER_ANDROID_USES_GYRO,
                controlAdjustGyroOptionField = OffsetTable.CONTROL_ADJUST_ANDROID_GYRO_OPTION_FIELD.toInt(),
                processAuth = OffsetTable.MENU_UI_ANIMATOR_PROCESS_AUTHENTICATION,
                firstConnNo = OffsetTable.MENU_UI_ANIMATOR_FIRST_CONN_NO,
                androidHwGyro = detectHardwareGyroscope(context)
            )
        } catch (e: Throwable) {
            Logger.w(TAG, "initSettingsDefaults failed", e)
            false
        }
    }

    /**
     * 解除最大转向角度限制 hooks 安装安全包装。native 不可用 / 加载失败时静默降级 ——
     * 等价于功能不生效（游戏照常按车速限角），不影响游戏。
     */
    @JvmStatic
    fun initSteerLimitSafe(enableUnlockSteerAngle: Boolean) {
        if (!isAvailable) return
        try {
            initSteerLimit(
                enableUnlockSteerAngle = enableUnlockSteerAngle,
                setMaxSteeringAngle = OffsetTable.IRDS_WHEEL_SET_MAX_STEERING_ANGLE,
                wheelMaxSteeringAngleField = OffsetTable.IRDS_WHEEL_MAX_STEERING_ANGLE.toInt(),
                wheelMaxSteeringAngleOldField = OffsetTable.IRDS_WHEEL_MAX_STEERING_ANGLE_OLD.toInt()
            )
        } catch (e: Throwable) {
            Logger.w(TAG, "initSteerLimit failed", e)
        }
    }

    /**
     * 运行时同步「解除最大转向角度限制」开关（不重装 hook，同 [setProtectNextLapSafe] 模式）。
     */
    @JvmStatic
    fun setUnlockSteerAngleSafe(active: Boolean) {
        if (!isAvailable) return
        try { setUnlockSteerAngle(active) } catch (e: Throwable) { Logger.w(TAG, "setUnlockSteerAngle failed", e) }
    }

    /**
     * 强制全局 120 FPS hooks 安装安全包装。native 不可用 / 加载失败时静默降级 ——
     * 等价于功能不生效（帧率保持游戏原生 30 / 60），不影响游戏。
     */
    @JvmStatic
    fun initFpsUnlockSafe(enableForce120Fps: Boolean) {
        if (!isAvailable) return
        try {
            initFpsUnlock(
                enableForce120Fps = enableForce120Fps,
                setTargetFrameRate = OffsetTable.APPLICATION_SET_TARGET_FRAME_RATE
            )
        } catch (e: Throwable) {
            Logger.w(TAG, "initFpsUnlock failed", e)
        }
    }

    /** 运行时同步「强制全局 120 FPS」开关（不重装 hook，同 [setUnlockSteerAngleSafe] 模式）。 */
    @JvmStatic
    fun setForce120FpsSafe(active: Boolean) {
        if (!isAvailable) return
        try { setForce120Fps(active) } catch (e: Throwable) { Logger.w(TAG, "setForce120Fps failed", e) }
    }

    /** 抗锯齿覆盖 native JNI 入口（DirectTAA / SMAA / MSAA；渲染分辨率与 superResRT 由 res_hook 独占管理）。 */
    @JvmStatic
    external fun initHardwareAa(
        initialMode: Int,
        taaBundlePath: String,
        offsets: LongArray
    ): Boolean

    @JvmStatic
    external fun setHardwareAaMode(mode: Int)

    @JvmStatic
    external fun getAaDiagStatus(): String

    /**
     * 将模块 APK 内 assets/ala_taa_modern.bundle 解压至游戏进程 cacheDir，
     * 供 Unity AssetBundle.LoadFromFileAsync 直接载入。
     */
    @JvmStatic
    fun extractModernTaaBundle(context: Context?): String {
        return try {
            val apkPath = resolveModuleApkPath(context) ?: return ""
            val cacheBase = context?.cacheDir
                ?: File(System.getProperty("java.io.tmpdir", "/data/local/tmp") ?: "/data/local/tmp")
            val outFile = File(cacheBase, "ala_taa_direct_v1_r2.bundle")
            // 清理旧版 DirectTAA bundle 缓存，避免残留占空间
            runCatching { File(cacheBase, "ala_taa_direct_v1.bundle").delete() }
            ZipFile(apkPath).use { zip ->
                val entry = zip.getEntry("assets/ala_taa_modern.bundle") ?: return ""
                if (outFile.exists() && outFile.length() == entry.size && entry.size > 0L) {
                    return outFile.absolutePath
                }
                val tmp = File(cacheBase, "ala_taa_direct_v1_r2.bundle.tmp")
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(tmp).use { output ->
                        input.copyTo(output)
                    }
                }
                if (!tmp.renameTo(outFile)) {
                    tmp.copyTo(outFile, overwrite = true)
                    tmp.delete()
                }
                outFile.absolutePath
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "extractModernTaaBundle failed: ${e.message}")
            ""
        }
    }

    @JvmStatic
    fun initHardwareAaSafe(
        context: Context?,
        mode: tools.alamobile.mod.config.ModConfig.HardwareAaMode
    ): Boolean {
        if (!isAvailable) return false
        return try {
            val bundlePath = extractModernTaaBundle(context)
            val offsets = longArrayOf(
                OffsetTable.QUALITY_SETTINGS_SET_QUALITY_LEVEL_1,         // 0
                OffsetTable.QUALITY_SETTINGS_SET_QUALITY_LEVEL_2,         // 1
                OffsetTable.QUALITY_SETTINGS_GET_ANTI_ALIASING,           // 2
                OffsetTable.QUALITY_SETTINGS_SET_ANTI_ALIASING,           // 3
                OffsetTable.BEAUTIFY_ON_RENDER_IMAGE,                     // 4
                OffsetTable.BEAUTIFY_UPDATE_MATERIAL_PROPS,               // 5
                OffsetTable.BEAUTIFY_UPDATE_SHARPEN_PARAMS,               // 6
                OffsetTable.UNITY_GRAPHICS_BLIT_2,                        // 7
                OffsetTable.UNITY_GRAPHICS_BLIT_MAT,                      // 8
                OffsetTable.UNITY_CAMERA_GET_MAIN,                        // 9
                OffsetTable.UNITY_CAMERA_GET_TARGET_TEXTURE,              // 10
                OffsetTable.UNITY_CAMERA_SET_TARGET_TEXTURE,              // 11
                OffsetTable.UNITY_CAMERA_GET_DEPTH,                       // 12
                OffsetTable.UNITY_CAMERA_SET_DEPTH,                       // 13
                OffsetTable.UNITY_CAMERA_SET_CULLING_MASK,                // 14
                OffsetTable.UNITY_CAMERA_SET_CLEAR_FLAGS,                 // 15
                OffsetTable.UNITY_CAMERA_SET_BACKGROUND_COLOR,            // 16
                OffsetTable.UNITY_CAMERA_SET_OCCLUSION_CULLING,           // 17
                OffsetTable.UNITY_CAMERA_GET_ALLOW_HDR,                   // 18
                OffsetTable.UNITY_CAMERA_SET_ALLOW_HDR,                   // 19
                OffsetTable.UNITY_CAMERA_SET_ALLOW_MSAA,                  // 20
                OffsetTable.UNITY_CAMERA_GET_DEPTH_TEXTURE_MODE,          // 21
                OffsetTable.UNITY_CAMERA_SET_DEPTH_TEXTURE_MODE,          // 22
                OffsetTable.UNITY_CAMERA_ADD_COMMAND_BUFFER,              // 23
                OffsetTable.UNITY_CAMERA_REMOVE_COMMAND_BUFFER,           // 24
                OffsetTable.UNITY_COMPONENT_GET_GAME_OBJECT,              // 25
                OffsetTable.UNITY_GAME_OBJECT_CTOR_NAME,                  // 26
                OffsetTable.UNITY_GAME_OBJECT_GET_COMPONENT_TYPE,         // 27
                OffsetTable.UNITY_GAME_OBJECT_ADD_COMPONENT_TYPE,         // 28
                OffsetTable.UNITY_BEHAVIOUR_GET_ENABLED,                  // 29
                OffsetTable.UNITY_BEHAVIOUR_SET_ENABLED,                  // 30
                OffsetTable.UNITY_OBJECT_DESTROY_1,                       // 31
                OffsetTable.UNITY_OBJECT_DONT_DESTROY_ON_LOAD,            // 32
                OffsetTable.UNITY_RT_CTOR_5,                              // 33
                OffsetTable.UNITY_RT_CREATE,                              // 34
                OffsetTable.UNITY_RT_IS_CREATED,                          // 35
                OffsetTable.UNITY_RT_RELEASE,                             // 36
                OffsetTable.UNITY_RT_SET_AA,                              // 37
                OffsetTable.UNITY_RT_SET_USE_MIPMAP,                      // 38
                OffsetTable.UNITY_RT_SET_AUTO_GENERATE_MIPS,              // 39
                OffsetTable.UNITY_CMDBUF_CTOR,                            // 40
                OffsetTable.UNITY_CMDBUF_BLIT_RTI,                        // 41
                OffsetTable.UNITY_CMDBUF_RELEASE,                         // 42
                OffsetTable.UNITY_RTI_CTOR_BUILTIN,                       // 43
                OffsetTable.UNITY_RTI_CTOR_TEX,                           // 44
                OffsetTable.UNITY_SCREEN_GET_WIDTH,                       // 45
                OffsetTable.UNITY_SCREEN_GET_HEIGHT,                      // 46
                OffsetTable.UNITY_SYSINFO_MAX_TEX_SIZE,                   // 47
                OffsetTable.UNITY_SYSINFO_GFX_TYPE,                       // 48
                OffsetTable.UNITY_SYSINFO_SUPPORTS_RT_FMT,                // 49
                OffsetTable.PPV2_LAYER_INIT,                              // 50
                OffsetTable.PPV2_LAYER_RESET_HISTORY,                     // 51
                OffsetTable.UNITY_RESOURCES_FIND_OBJECTS_OF_TYPE_ALL,     // 52
                OffsetTable.UNITY_RESOURCES_LOAD_TYPE,                    // 53
                OffsetTable.UNITY_TEXTURE_GET_MIPMAP_COUNT,               // 54
                OffsetTable.UNITY_TEXTURE_GET_FILTER_MODE,                // 55
                OffsetTable.UNITY_TEXTURE_SET_FILTER_MODE,                // 56
                OffsetTable.UNITY_TEXTURE_SET_WRAP_MODE,                  // 57
                OffsetTable.UNITY_TEXTURE_GET_ANISO_LEVEL,                // 58
                OffsetTable.UNITY_TEXTURE_SET_ANISO_LEVEL,                // 59
                OffsetTable.UNITY_RENDERER_GET_MV_MODE,                   // 60
                OffsetTable.UNITY_RENDERER_SET_MV_MODE,                   // 61
                OffsetTable.UNITY_BEHAVIOUR_GET_IS_ACTIVE_AND_ENABLED,    // 62
                OffsetTable.UNITY_DISPLAY_GET_MAIN,                       // 63
                OffsetTable.UNITY_DISPLAY_GET_SYSTEM_WIDTH,               // 64
                OffsetTable.UNITY_DISPLAY_GET_SYSTEM_HEIGHT,              // 65
                OffsetTable.UNITY_SCREEN_SET_RESOLUTION,                  // 66
                OffsetTable.GLOBAL_VARIABLES_APPLY_CHOSEN_RESOLUTION,     // 67
                OffsetTable.UNITY_ASSET_BUNDLE_LOAD_FROM_FILE_ASYNC,      // 68
                OffsetTable.UNITY_AB_CREATE_REQ_GET_ASSET_BUNDLE,         // 69
                OffsetTable.UNITY_ASSET_BUNDLE_LOAD_ASSET_ASYNC,          // 70
                OffsetTable.UNITY_AB_REQ_GET_ASSET,                       // 71
                OffsetTable.UNITY_CAMERA_GET_CLEAR_FLAGS,                 // 72
                OffsetTable.UNITY_CAMERA_GET_ALL_CAMERAS_COUNT,           // 73
                OffsetTable.UNITY_CAMERA_GET_ALL_CAMERAS,                 // 74
                OffsetTable.UNITY_CAMERA_GET_ALLOW_MSAA,                  // 75
                OffsetTable.UNITY_CAMERA_SET_USE_JITTERED_TRANSPARENT,    // 76
                OffsetTable.UNITY_SHADER_GET_IS_SUPPORTED,                // 77
                OffsetTable.UNITY_COMPONENT_GET_TRANSFORM,                // 78
                OffsetTable.UNITY_TRANSFORM_GET_ROOT,                     // 79
                OffsetTable.UNITY_OBJECT_GET_NAME,                        // 80
                OffsetTable.UNITY_MATERIAL_HAS_PROPERTY_STR,              // 81
                OffsetTable.UNITY_MATERIAL_GET_FLOAT_STR,                 // 82
                OffsetTable.UNITY_MATERIAL_SET_FLOAT_STR,                 // 83
                OffsetTable.BEAUTIFY_ON_PRE_CULL,                         // 84
                OffsetTable.BEAUTIFY_ON_POST_RENDER,                      // 85
                OffsetTable.UNITY_CAMERA_GET_PROJECTION_MATRIX,           // 86
                OffsetTable.UNITY_CAMERA_SET_PROJECTION_MATRIX,           // 87
                OffsetTable.UNITY_CAMERA_SET_NON_JITTERED_PROJ,           // 88
                OffsetTable.UNITY_CAMERA_RESET_PROJECTION_MATRIX,         // 89
                OffsetTable.UNITY_CAMERA_GET_PIXEL_WIDTH,                 // 90
                OffsetTable.UNITY_CAMERA_GET_PIXEL_HEIGHT,                // 91
                OffsetTable.UNITY_CAMERA_GET_ORTHOGRAPHIC,                // 92
                OffsetTable.UNITY_RT_GET_WIDTH,                           // 93
                OffsetTable.UNITY_RT_GET_HEIGHT,                          // 94
                OffsetTable.UNITY_RT_GET_FORMAT,                          // 95
                OffsetTable.UNITY_MATERIAL_CTOR_SHADER,                   // 96
                OffsetTable.UNITY_MATERIAL_SET_VECTOR_STR,                // 97
                OffsetTable.UNITY_SHADER_SET_GLOBAL_TEXTURE_STR,          // 98
                OffsetTable.UNITY_MATERIAL_SET_TEXTURE_STR,               // 99
                OffsetTable.UNITY_GRAPHICS_BLIT_MAT_PASS,                 // 100
                OffsetTable.UNITY_OBJECT_SET_HIDE_FLAGS,                  // 101
                OffsetTable.UNITY_GRAPHICS_COPY_TEXTURE,                  // 102
                OffsetTable.PLANAR_REFLECTIONS_UPDATE_PROBE_SETTINGS,     // 103
                OffsetTable.UNITY_SHADER_PROPERTY_TO_ID,                  // 104
                OffsetTable.UNITY_MATERIAL_SET_TEXTURE_ID,                // 105
                OffsetTable.UNITY_MATERIAL_SET_FLOAT_ID,                  // 106
                OffsetTable.UNITY_MATERIAL_SET_VECTOR_ID,                 // 107
                OffsetTable.UNITY_SHADER_SET_GLOBAL_TEX_ID,               // 108
                OffsetTable.UNITY_CAMERA_FIRE_ON_PRE_CULL,                // 109
                OffsetTable.UNITY_CAMERA_FIRE_ON_POST_RENDER,             // 110
                OffsetTable.UNITY_CMDBUF_CLEAR,                           // 111
                OffsetTable.UNITY_CMDBUF_BLIT_RTI_MAT_PASS,               // 112
                OffsetTable.UNITY_CMDBUF_SET_GLOBAL_TEX_ID,               // 113
                OffsetTable.UNITY_CAMERA_GET_WORLD_TO_CAMERA_MATRIX,      // 114
                OffsetTable.UNITY_GL_GET_GPU_PROJECTION_MATRIX,           // 115
                OffsetTable.UNITY_CMDBUF_SET_GLOBAL_TEX_SUB_ID            // 116
            )
            initHardwareAa(mode.nativeCode, bundlePath, offsets)
        } catch (e: Throwable) {
            Logger.w(TAG, "initHardwareAa failed", e)
            false
        }
    }

    @JvmStatic
    fun setHardwareAaModeSafe(mode: tools.alamobile.mod.config.ModConfig.HardwareAaMode) {
        if (!isAvailable) return
        try { setHardwareAaMode(mode.nativeCode) } catch (e: Throwable) { Logger.w(TAG, "setHardwareAaMode failed", e) }
    }

    @JvmStatic
    fun getAaDiagStatusSafe(): String {
        if (!isAvailable) return "unavailable"
        return try { getAaDiagStatus() } catch (e: Throwable) { "err:${e.message}" }
    }

    /** 涂装注入、导出防护与加载加速 native JNI 入口。 */
    @JvmStatic
    external fun initLiveries(
        getLivery: Long,
        loadSetLivery: Long,
        loadCustomHelmet: Long,
        loadCustomSuit: Long,
        ppGetInt1: Long,
        ppGetInt2: Long,
        ppHasKey: Long,
        exportLivery: Long,
        eventSystemUpdate: Long,
        inputMgrFocus: Long,
        carModifierStart: Long,
        carModifierOnDestroy: Long,
        tex2dCompress: Long,
        tex2dGetPixels32: Long,
        clsCheckTeamColors: Long,
        smmAssignMaterials: Long,
        smmResizeTexture: Long,
        gvLoadTgaPath: Long,
        objDestroy1: Long,
        tex2dApply2: Long,
        getResolvedTeam: Long,
        setTeamColors: Long,
        carsMenuChangeCar: Long,
        carsMenuRefreshCarName: Long,
        carsMenuShowDrivers: Long,
        nameDisplayerShowNameNow: Long,
        prerunRetrieveNames: Long,
        driverFaceInitDriver: Long,
        faceEditorSuitStart: Long,
        standingsPopulate: Long,
        localMpSelectDriver: Long,
        mediaDir: String
    ): Boolean

    @JvmStatic
    external fun setLiveryMediaDir(mediaDir: String)

    @JvmStatic
    external fun reloadLiveries()

    @JvmStatic
    external fun notifyLiveryLiveUpdate()

    /** 安装涂装注入、导出防护与加载加速 hooks（幂等；早期路径和 15s 延迟路径均可安全调用）。 */
    @JvmStatic
    fun initLiveriesSafe(mediaDir: String): Boolean {
        if (!isAvailable) return false
        return try {
            initLiveries(
                getLivery = OffsetTable.CUSTOMIZED_LIVERIES_GET_LIVERY,
                loadSetLivery = OffsetTable.SAVE_LOAD_MANAGER_LOAD_SET_LIVERY,
                loadCustomHelmet = OffsetTable.SAVE_LOAD_MANAGER_LOAD_CUSTOM_HELMET,
                loadCustomSuit = OffsetTable.SAVE_LOAD_MANAGER_LOAD_CUSTOM_SUIT,
                ppGetInt1 = OffsetTable.UNITY_PLAYER_PREFS_GET_INT1,
                ppGetInt2 = OffsetTable.UNITY_PLAYER_PREFS_GET_INT2,
                ppHasKey = OffsetTable.UNITY_PLAYER_PREFS_HAS_KEY,
                exportLivery = OffsetTable.IMPORT_EXPORT_CUSTOM_LIVERIES_EXPORT_LIVERY,
                eventSystemUpdate = OffsetTable.EVENT_SYSTEM_UPDATE,
                inputMgrFocus = OffsetTable.INPUT_MANAGER_BASE_ON_APPLICATION_FOCUS,
                carModifierStart = OffsetTable.CAR_MODIFIER_START,
                carModifierOnDestroy = OffsetTable.CAR_MODIFIER_ON_DESTROY,
                tex2dCompress = OffsetTable.UNITY_TEXTURE2D_COMPRESS,
                tex2dGetPixels32 = OffsetTable.UNITY_TEXTURE2D_GET_PIXELS32,
                clsCheckTeamColors = OffsetTable.CUSTOM_LIVERY_SETTER_CHECK_TEAM_COLORS,
                smmAssignMaterials = OffsetTable.SHARED_MATERIALS_MANAGER_ASSIGN_CORRECT_MATERIALS,
                smmResizeTexture = OffsetTable.SHARED_MATERIALS_MANAGER_RESIZE_TEXTURE,
                gvLoadTgaPath = OffsetTable.GLOBAL_VARIABLES_LOAD_TGA_PATH,
                objDestroy1 = OffsetTable.UNITY_OBJECT_DESTROY_1,
                tex2dApply2 = OffsetTable.UNITY_TEXTURE2D_APPLY_2,
                getResolvedTeam = OffsetTable.ANAGRAPHIC_GET_RESOLVED_TEAM,
                setTeamColors = OffsetTable.LIVERY_COLOR_MANAGER_SET_TEAM_COLORS,
                carsMenuChangeCar = OffsetTable.CARS_MENU_HANDLER_CHANGE_CAR,
                carsMenuRefreshCarName = OffsetTable.CARS_MENU_HANDLER_REFRESH_CAR_NAME,
                carsMenuShowDrivers = OffsetTable.CARS_MENU_HANDLER_SHOW_DRIVERS_IN_SELECTION,
                nameDisplayerShowNameNow = OffsetTable.NAME_DISPLAYER_SHOW_NAME_NOW,
                prerunRetrieveNames = OffsetTable.PRERUN_HANDLER_RETRIEVE_CAR_AND_DRIVER_NAME,
                driverFaceInitDriver = OffsetTable.DRIVER_FACE_CUSTOMIZATION_INITIALIZE_DRIVER,
                faceEditorSuitStart = OffsetTable.FACE_EDITOR_SUIT_LOADER_START,
                standingsPopulate = OffsetTable.STANDINGS_MANAGER_POPULATE_STANDINGS,
                localMpSelectDriver = OffsetTable.LOCAL_MULTIPLAYER_SELECT_DRIVER,
                mediaDir = mediaDir
            )
        } catch (e: Throwable) {
            Logger.w(TAG, "initLiveries failed", e)
            false
        }
    }

    /** 刷新涂装目录并在文件变更时触发场景更新（Context 就绪或配置广播到达时调用）。 */
    @JvmStatic
    fun refreshLiveriesSafe(mediaDir: String? = null) {
        if (!isAvailable) return
        try {
            if (!mediaDir.isNullOrBlank()) {
                setLiveryMediaDir(mediaDir)
            }
            reloadLiveries()
        } catch (e: Throwable) {
            Logger.w(TAG, "refreshLiveries failed", e)
        }
    }

    /** 收到涂装变更广播时重读配置并强制下一帧 UnityMain 实时刷新场景贴图/材质。 */
    @JvmStatic
    fun notifyLiveryUpdateSafe(mediaDir: String? = null) {
        if (!isAvailable) return
        try {
            if (!mediaDir.isNullOrBlank()) {
                setLiveryMediaDir(mediaDir)
            }
            notifyLiveryLiveUpdate()
        } catch (e: Throwable) {
            Logger.w(TAG, "notifyLiveryUpdate failed", e)
        }
    }

    /**
     * 自锁式超车按键 hooks 安装安全包装。native 不可用 / 加载失败时静默降级 ——
     * 等价于功能不生效（按钮保持原生自复位语义），不影响游戏。
     */
    @JvmStatic
    fun initOvertakeSafe(enableLatchOvertake: Boolean) {
        if (!isAvailable) return
        try {
            initOvertake(
                enableLatchOvertake = enableLatchOvertake,
                touchPressOtk = OffsetTable.ODOMETER_HANDLER_TOUCH_PRESS_OTK,
                touchReleaseOtk = OffsetTable.ODOMETER_HANDLER_TOUCH_RELEASE_OTK,
                disableOtk = OffsetTable.HYBRID_COMPONENT_DISABLE_OTK
            )
        } catch (e: Throwable) {
            Logger.w(TAG, "initOvertake failed", e)
        }
    }

    @JvmStatic
    fun initWithOffsets(
        enableControlReplacement: Boolean,
        enableAutoDRS: Boolean,
        disableAutoGear: Boolean = false,
        enableUnlock: Boolean = false,
        enableTc: Boolean = true,
        enableAbs: Boolean = true,
        musicVolumeUpdate: Long = OffsetTable.HANDLE_MUSIC_VOLUME_UPDATE,
        musicVolumeStart: Long = OffsetTable.HANDLE_MUSIC_VOLUME_START,
        audioSourceSetVolume: Long = OffsetTable.AUDIO_SOURCE_SET_VOLUME,
        introLogoManagerStart: Long = OffsetTable.INTRO_LOGO_MANAGER_START,
        audioSourceSetVolumeReal: Long = OffsetTable.AUDIO_SOURCE_SET_VOLUME_REAL
    ) {
        if (!isAvailable) {
            Logger.w(TAG, "Native library not available, skipping initWithOffsets")
            return
        }
        init(
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_SET_THROTTLE,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_SET_BRAKE,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_SET_CLUTCH,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_SHIFT_UP,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_SHIFT_DOWN,
            OffsetTable.IRDS_DRIVETRAIN_SET_GEAR,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_FIXED_UPDATE,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_THROTTLE_FIELD,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_BRAKE_FIELD,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_ACTUAL_THROTTLE_FIELD,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_ACTUAL_BRAKE_FIELD,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_CLUTCH_FIELD,
            OffsetTable.IRDS_DRIVETRAIN_CURRENT_GEAR_FIELD,
            OffsetTable.IRDS_DRIVETRAIN_FIXED_UPDATE,
            OffsetTable.IRDS_DRIVETRAIN_AUTOMATIC_FIELD,
            OffsetTable.IRDS_DRIVETRAIN_DO_GEAR_SHIFTING,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_TRACTION_FILTER,
            OffsetTable.IRDS_CAR_CONTROLL_INPUT_HANDLE_ABS,
            OffsetTable.IRDS_WHEEL_ROADFORCE_ABS_WRITE,
            OffsetTable.IRDS_PLAYER_CONTROLS_UPDATE,
            OffsetTable.CAR_MODIFIER_ON_DRS_STATE_CHANGED,
            OffsetTable.CAR_MODIFIER_MANUAL_DRS_USAGE,
            OffsetTable.BILLING_MANAGER_AWAKE,
            OffsetTable.BILLING_MANAGER_GET_INSTANCE,
            OffsetTable.BILLING_MANAGER_INITIALIZE_BILLING,
            OffsetTable.BILLING_MANAGER_ON_OWNED_NONE,
            OffsetTable.BILLING_MANAGER_ON_PURCHASE_FAILED,
            OffsetTable.BILLING_MANAGER_SET_UNLOCKED,
            OffsetTable.BILLING_MANAGER_ON_ALREADY_OWNED,
            OffsetTable.BILLING_MANAGER_IS_UNLOCKED_FIELD,
            OffsetTable.BILLING_MANAGER_HAS_STORE_CONNECTION_FIELD,
            OffsetTable.BILLING_MANAGER_HAS_COMPLETED_OWNERSHIP_CHECK_FIELD,
            enableControlReplacement,
            enableAutoDRS,
            disableAutoGear,
            enableUnlock,
            enableTc,
            enableAbs,
            musicVolumeUpdate,
            musicVolumeStart,
            audioSourceSetVolume,
            introLogoManagerStart,
            audioSourceSetVolumeReal
        )
        try {
            val ok = initPlayerUsesAbsHook(OffsetTable.CAR_MODIFIER_GET_PLAYER_USES_ABS)
            Logger.i(TAG, "initPlayerUsesAbsHook ok=$ok")
        } catch (e: Throwable) {
            Logger.w(TAG, "initPlayerUsesAbsHook failed: ${e.message}")
        }
    }

    /** 渲染分辨率覆盖（50%..200%，0=不修改）+ 照相模式输出分辨率对齐与去 Logo。 */
    @JvmStatic
    external fun initRenderResolution(
        offsets: LongArray,
        initialResPct: Int,
        initialHidePhotoLogo: Boolean
    ): Boolean

    @JvmStatic
    external fun setRenderResolutionOverride(resPct: Int)

    @JvmStatic
    external fun setHidePhotoModeLogo(hide: Boolean)

    @JvmStatic
    external fun getRenderResolutionDiagStatus(): String

    fun initRenderResolutionSafe(
        initialResPct: Int,
        initialHidePhotoLogo: Boolean = false
    ): Boolean {
        if (!isAvailable) return false
        return try {
            val offsets = longArrayOf(
                OffsetTable.GLOBAL_VARIABLES_APPLY_CHOSEN_RESOLUTION,
                OffsetTable.UNITY_SCREEN_GET_WIDTH,
                OffsetTable.UNITY_SCREEN_GET_HEIGHT,
                OffsetTable.UNITY_SCREEN_SET_RESOLUTION,
                OffsetTable.UNITY_DISPLAY_GET_MAIN,
                OffsetTable.UNITY_DISPLAY_GET_SYSTEM_WIDTH,
                OffsetTable.UNITY_DISPLAY_GET_SYSTEM_HEIGHT,
                OffsetTable.UNITY_SYSINFO_MAX_TEX_SIZE,
                OffsetTable.UNITY_SYSINFO_SUPPORTS_RT_FMT,
                OffsetTable.UNITY_CAMERA_GET_MAIN,
                OffsetTable.UNITY_CAMERA_GET_TARGET_TEXTURE,
                OffsetTable.UNITY_CAMERA_SET_TARGET_TEXTURE,
                OffsetTable.UNITY_CAMERA_GET_DEPTH,
                OffsetTable.UNITY_CAMERA_SET_DEPTH,
                OffsetTable.UNITY_CAMERA_SET_CULLING_MASK,
                OffsetTable.UNITY_CAMERA_GET_CLEAR_FLAGS,
                OffsetTable.UNITY_CAMERA_SET_CLEAR_FLAGS,
                OffsetTable.UNITY_CAMERA_GET_ALL_CAMERAS_COUNT,
                OffsetTable.UNITY_CAMERA_GET_ALL_CAMERAS,
                OffsetTable.UNITY_CAMERA_SET_BACKGROUND_COLOR,
                OffsetTable.UNITY_CAMERA_SET_OCCLUSION_CULLING,
                OffsetTable.UNITY_CAMERA_GET_ALLOW_HDR,
                OffsetTable.UNITY_CAMERA_SET_ALLOW_HDR,
                OffsetTable.UNITY_CAMERA_SET_ALLOW_MSAA,
                OffsetTable.UNITY_CAMERA_ADD_COMMAND_BUFFER,
                OffsetTable.UNITY_CAMERA_REMOVE_COMMAND_BUFFER,
                OffsetTable.UNITY_GAME_OBJECT_CTOR_NAME,
                OffsetTable.UNITY_GAME_OBJECT_ADD_COMPONENT_TYPE,
                OffsetTable.UNITY_BEHAVIOUR_SET_ENABLED,
                OffsetTable.UNITY_BEHAVIOUR_GET_IS_ACTIVE_AND_ENABLED,
                OffsetTable.UNITY_OBJECT_DESTROY_1,
                OffsetTable.UNITY_OBJECT_DONT_DESTROY_ON_LOAD,
                OffsetTable.UNITY_RT_CTOR_5,
                OffsetTable.UNITY_RT_CREATE,
                OffsetTable.UNITY_RT_IS_CREATED,
                OffsetTable.UNITY_RT_RELEASE,
                OffsetTable.UNITY_RT_SET_AA,
                OffsetTable.UNITY_RT_SET_USE_MIPMAP,
                OffsetTable.UNITY_RT_SET_AUTO_GENERATE_MIPS,
                OffsetTable.UNITY_TEXTURE_SET_FILTER_MODE,
                OffsetTable.UNITY_TEXTURE_SET_WRAP_MODE,
                OffsetTable.UNITY_CMDBUF_CTOR,
                OffsetTable.UNITY_CMDBUF_BLIT_RTI,
                OffsetTable.UNITY_CMDBUF_RELEASE,
                OffsetTable.UNITY_RTI_CTOR_BUILTIN,
                OffsetTable.UNITY_RTI_CTOR_TEX,
                OffsetTable.REPLAY_UI_HANDLING_START,
                OffsetTable.REPLAY_UI_HANDLING_TAKE_PICTURE,
                OffsetTable.REPLAY_UI_HANDLING_MB_MOVENEXT,
                OffsetTable.UNITY_SCREEN_CAPTURE_AS_TEXTURE,
                OffsetTable.UNITY_SCREEN_CAPTURE_INTO_RT,
                OffsetTable.NATIVE_GALLERY_SAVE_IMAGE_TEX,
                OffsetTable.UNITY_GRAPHICS_BLIT_2,
                OffsetTable.UNITY_GRAPHICS_EXECUTE_CMDBUF,
                OffsetTable.UNITY_CMDBUF_CLEAR,
                OffsetTable.UNITY_CMDBUF_BLIT_TEX_INJECTED,
                OffsetTable.UNITY_RT_GET_ACTIVE,
                OffsetTable.UNITY_RT_SET_ACTIVE,
                OffsetTable.UNITY_RT_GET_TEMPORARY_5,
                OffsetTable.UNITY_RT_RELEASE_TEMPORARY,
                OffsetTable.UNITY_TEXTURE2D_CTOR_4,
                OffsetTable.UNITY_TEXTURE2D_READ_PIXELS_4,
                OffsetTable.UNITY_TEXTURE2D_APPLY_2,
                OffsetTable.UNITY_TEXTURE2D_GET_WRITABLE_DATA,
                OffsetTable.UNITY_TEXTURE2D_GET_RAW_DATA_SIZE,
                OffsetTable.UNITY_GAME_OBJECT_SET_ACTIVE,
                OffsetTable.UNITY_GAME_OBJECT_GET_ACTIVE_SELF,
                OffsetTable.UNITY_GAME_OBJECT_GET_ACTIVE_IN_HIERARCHY,
                OffsetTable.UNITY_GAME_OBJECT_GET_TRANSFORM,
                OffsetTable.UNITY_GAME_OBJECT_GET_COMPONENT_TYPE,
                OffsetTable.UNITY_RECT_TRANSFORM_GET_WORLD_CORNERS,
                OffsetTable.UNITY_UI_IMAGE_GET_SPRITE,
                OffsetTable.UNITY_SPRITE_GET_TEXTURE,
            )
            initRenderResolution(offsets, initialResPct, initialHidePhotoLogo)
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun setRenderResolutionOverrideSafe(resPct: Int) {
        if (!isAvailable) return
        try {
            setRenderResolutionOverride(resPct)
        } catch (_: UnsatisfiedLinkError) {
            // ignore
        }
    }

    fun setHidePhotoModeLogoSafe(hide: Boolean) {
        if (!isAvailable) return
        try {
            setHidePhotoModeLogo(hide)
        } catch (_: UnsatisfiedLinkError) {
            // ignore
        }
    }

    fun getRenderResolutionDiagStatusSafe(): String {
        if (!isAvailable) return "native_unavailable"
        return try {
            getRenderResolutionDiagStatus()
        } catch (_: UnsatisfiedLinkError) {
            "symbol_missing"
        }
    }

    /** 安装 Unity C# 异常/错误只读捕手（落盘 ala_tool_native.log，不改变游戏行为）。 */
    @JvmStatic
    external fun initUnityLogHook(
        hasLogCallback: Long,
        callLogCallback: Long,
    ): Boolean

    fun initUnityLogHookSafe(): Boolean {
        if (!isAvailable) return false
        return try {
            initUnityLogHook(
                OffsetTable.UNITY_APPLICATION_HAS_LOG_CALLBACK,
                OffsetTable.UNITY_APPLICATION_CALL_LOG_CALLBACK,
            )
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    /** 安装显示实际赛道边界 hook（基于 TrackMaterial PhysX 碰撞网格实时绘制贴地蓝线）。 */
    @JvmStatic
    external fun initTrackLimits(
        mwmStart: Long,
        mwmFixedUpdate: Long,
        mwmOnDestroy: Long,
        mwmFindCollider: Long,
        initialEnabled: Boolean,
    ): Boolean

    @JvmStatic
    external fun setTrackLimitsActive(active: Boolean)

    fun initTrackLimitsSafe(initialEnabled: Boolean): Boolean {
        if (!isAvailable) return false
        return try {
            initTrackLimits(
                OffsetTable.MULTITHREAD_WHEEL_MGR_START,
                OffsetTable.MULTITHREAD_WHEEL_MGR_FIXED_UPDATE,
                OffsetTable.MULTITHREAD_WHEEL_MGR_ON_DESTROY,
                OffsetTable.MULTITHREAD_WHEEL_MGR_FIND_COLLIDER,
                initialEnabled,
            )
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun setTrackLimitsActiveSafe(active: Boolean) {
        if (!isAvailable) return
        try {
            setTrackLimitsActive(active)
        } catch (_: UnsatisfiedLinkError) {
            // ignore
        }
    }
}
