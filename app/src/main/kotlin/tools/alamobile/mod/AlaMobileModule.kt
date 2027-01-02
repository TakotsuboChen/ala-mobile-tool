package tools.alamobile.mod

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.bytedance.shadowhook.ShadowHook
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tools.alamobile.mod.config.ConfigReceiver
import tools.alamobile.mod.config.ModConfig
import tools.alamobile.mod.hook.BillingHook
import tools.alamobile.mod.overlay.OverlayManager
import tools.alamobile.mod.util.EnvInfo
import tools.alamobile.mod.util.Logger
import tools.alamobile.mod.offsets.OffsetTable
import tools.alamobile.mod.util.isSupportedPackage
import tools.alamobile.mod.util.isSupportedVersion
import java.io.File

class AlaMobileModule : XposedModule() {

    companion object {
        const val TAG = "AlaMobileTool"

        /**
         * XposedInterface 实例引用，供非 XposedModule 子类（如 BillingHook）调用
         * xposedInterface.log() 写日志到 NPatch 日志文件。
         * 在 onPackageLoaded 时设置。
         */
        var xposedInterface: io.github.libxposed.api.XposedInterface? = null
            private set

        /**
         * 环境信息块是否已打印（进程级，见 [initGameLogger]）。
         *
         * ⚠️ 必须与 [NATIVE_INSTALLED_FLAG]、`RECEIVER_REGISTERED_FLAG` 等标记
         * **分开**：那些标记控制的是"某项工作是否做过"，本标记只控制"环境块
         * 是否打过一次"。复用会让其中一个语义被另一个的时机绑死。
         */
        @Volatile
        private var ENV_LOGGED = false

        /**
         * 统一日志入口：logcat 输出 + Logger 文件写入（无条件开启）。
         * 同时保留 xposedInterface.log() 路径写 NPatch 日志目录（NPatch 导出时会带）。
         */
        fun logX(priority: Int, tag: String, msg: String) {
            Logger.log(priority, tag, msg)
            // 保留 NPatch 日志路径——NPatch 导出日志时会带这个目录
            try { xposedInterface?.log(priority, tag, msg) } catch (_: Throwable) {}
        }

        /**
         * 进程级"模块已被框架加载"标记的 property key。
         *
         * ConfigActivity 与 AlaMobileModule 跑在同一模块进程，java.lang.System
         * 由 bootstrap ClassLoader 加载、进程内全局共享。onModuleLoaded 由
         * libxposed 框架在模块进程启动时调用——只有模块真的被 LSPosed /
         * Non-root 框架（LSPatch 等）启用才会调到。ConfigActivity 读这个
         * property 即可严格判断"当前进程本次启动是否真被框架加载"，不受
         * 旧 flag 文件长期残留污染（LSPosed 关掉模块后重启进程，property
         * 自然不存在）。
         *
         * 注意：onModuleLoaded 的调用时机由框架决定，可能在 Application.onCreate
         * 之后。ConfigActivity 读检测时若太早可能还没设上——[tools.alamobile.mod.ActivationStatus]
         * 用带轮询的 evaluate 兜住这个时序窗口。
         */
        const val MODULE_LOADED_FLAG = "tools.alamobile.mod.module_loaded"

        /**
         * 进程级"ConfigReceiver 已注册"标记的 property key。
         *
         * ⚠️ 与 [NATIVE_INSTALLED_FLAG] 分开是**刻意的**：那个标记只在 native
         * 真装好（15s 块）后才立，而 receiver 注册在 deferred block 早期——
         * 复用会让"游戏包自己后续的 deferred 重入"既注册不了 receiver，也
         * 读不到 config。两者语义不同（native 装好 vs 广播接收就绪），各立各的。
         *
         * `doPackageReadyDeferred` 是**可重入**的：登录门控未定案时
         * `postDelayed(200ms)` 重跑整个函数，每次跑到注册点就多注册一个
         * receiver ⇒ 一条配置广播触发 N 次全量重建。用进程级 property
         * （同 [NATIVE_INSTALLED_FLAG] 的理由：双 ClassLoader 也能共享）做幂等。
         * 见 [[config-save-5x-rebuild]]。
         */
        private const val RECEIVER_REGISTERED_FLAG = "tools.alamobile.mod.receiver_registered"

        private fun isReceiverRegistered(): Boolean =
            System.getProperty(RECEIVER_REGISTERED_FLAG) == "true"

        private fun markReceiverRegistered() {
            System.setProperty(RECEIVER_REGISTERED_FLAG, "true")
        }

        /**
         * 进程级"native hooks 已装"标记的 property key。
         *
         * LSPosed 在重打包/共存版游戏上会用双 ClassLoader
         * (LspModuleClassLoader + VectorModuleClassLoader) 各注入一次模块。
         * 第二个 ClassLoader 的 inline hook 全部失败 (ShadowHook
         * "Not initialized")，但 PedalOverlayView 仍调到第二个空壳副本
         * 的 JNI；同时第二个副本会启动第二个 writer 线程，与第一个
         * 抢同一个 IPC 文件、写同一个 IL2CPP 字段，引发踏板抖动。
         *
         * System.setProperty 进程级共享 (java.lang.System 由
         * bootstrap ClassLoader 加载)，第二个 ClassLoader 能读到第一个
         * 设的标记，跳过重复装 hook，从而消除第二个 writer 线程。
         *
         * 关键：标记只在 native 真正装好之后再立，不能在 onModuleLoaded
         * 里立——那会拦掉同一个 ClassLoader 自己后续的 onPackageReady，
         * 导致整个模块初始化逻辑全被跳过 (上一版的回归)。
         */
        private const val OVERLAY_SHOWN_FLAG = "tools.alamobile.mod.overlay_shown"

        private fun isOverlayShown(): Boolean =
            System.getProperty(OVERLAY_SHOWN_FLAG) == "true"

        private fun markOverlayShown() {
            System.setProperty(OVERLAY_SHOWN_FLAG, "true")
        }

        private const val NATIVE_INSTALLED_FLAG = "tools.alamobile.mod.native_installed"

        private fun isNativeInstalled(): Boolean =
            System.getProperty(NATIVE_INSTALLED_FLAG) == "true"

        private fun markNativeInstalled() {
            System.setProperty(NATIVE_INSTALLED_FLAG, "true")
        }
    }

    /**
     * 当前 `AlaMobileModule` 实例的准入模式（严格按实例隔离，禁止用进程级 static 共享）。
     *
     * 2026-12-20 彻底废除 LSPosed 适配，仅保留「模块 + 内置免配置游戏」单轨：
     * - 任何非游戏主进程（含 `:npatch_splash`、`:webview`、GMS 等）→ [IGNORED]
     * - 任何外部 LSPosed / Vector / 未知框架注入 → [IGNORED]（零日志、零属性、零弹窗、零 hook）
     * - 外部 NPatch 管理器注入：若宿主 APK 本身已带内置免配置壳则同样静默忽略；
     *   仅在旧的非内置共存版宿主上走零 hook 更新提示。
     */
    private enum class InstanceMode {
        UNINITIALIZED,
        IGNORED,
        EXTERNAL_NPATCH_CHECK,
        TRUSTED_BUILTIN,
    }

    @Volatile
    private var instanceMode: InstanceMode = InstanceMode.UNINITIALIZED

    @Volatile
    private var instanceFwName: String? = null

    @Volatile
    private var instanceFwCode: Long = -1L

    @Volatile
    private var instanceFwProps: Long = 0L

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        val processName = param.processName.takeIf { !it.isNullOrBlank() }
            ?: tools.alamobile.mod.util.currentProcessName()
        if (!tools.alamobile.mod.util.isGameMainProcess(processName)) {
            instanceMode = InstanceMode.IGNORED
            return
        }

        val fwName: String?
        val fwCode: Long
        val fwProps: Long
        try {
            fwName = frameworkName
            fwCode = frameworkVersionCode
            fwProps = frameworkProperties
        } catch (_: Throwable) {
            instanceMode = InstanceMode.IGNORED
            return
        }

        instanceFwName = fwName
        instanceFwCode = fwCode
        instanceFwProps = fwProps

        if (tools.alamobile.mod.util.isBuiltinNPatchFramework(fwName, fwProps)) {
            instanceMode = InstanceMode.TRUSTED_BUILTIN
        } else if (tools.alamobile.mod.util.FrameworkKind.fromName(fwName) ==
            tools.alamobile.mod.util.FrameworkKind.NPATCH
        ) {
            // 外部 NPatch（无 PROP_BUILTIN_EXTERNAL）：不在 onModuleLoaded 写任何共享属性/日志，
            // 等 onPackageReady 确认宿主包本身不是内置免配置版后再决定是否提示更新。
            instanceMode = InstanceMode.EXTERNAL_NPATCH_CHECK
            return
        } else {
            // 彻底废除 LSPosed / Vector / 其他外部框架：100% 静默忽略，零副作用。
            instanceMode = InstanceMode.IGNORED
            return
        }

        logX(Log.INFO, TAG, "Module loaded in process $processName")
        markActivated()
        // 记录当前内置定制 NPatch 框架信息供 EnvInfo / 诊断使用。
        tools.alamobile.mod.util.recordFramework(fwName, fwCode, fwProps)
        logX(Log.INFO, TAG, "framework: name=$fwName versionCode=$fwCode props=$fwProps")
        try {
            NativeBridge.moduleApkPathHint = moduleApplicationInfo.sourceDir
        } catch (_: Throwable) {
        }
        // ⚠️ 日志初始化必须先于一切门控 return（2026-10-06 修复）：门控激活时
        // 各路径在 Logger.init 之前 return，导致"被拦截"这一最需诊断的场景
        // **零文件日志**。Logger.init 只设日志目录、不装任何 hook，不违反"判定前零 Hook"红线。
        initGameLogger()
        // 启动门控——最早的判定点（先于一切 hook）。传入本实例框架字段。
        try {
            tools.alamobile.mod.update.ForceUpdateGate.evaluate(
                getAppContext(), fwName, fwCode, fwProps
            )
        } catch (e: Throwable) {
            logX(Log.WARN, TAG, "ForceUpdateGate onModuleLoaded failed (fail-open): ${e.message}")
        }
    }

    /**
     * 初始化游戏进程的 Logger 文件目录（幂等）。**必须在所有门控 return 之前调用**——
     * 门控激活（拦截）路径同样要写文件日志，否则导出日志看不到拦截现场（见
     * [onModuleLoaded] 注释）。只设置日志目录、不装 hook，与门控语义无冲突。
     *
     * context 为 null（NPatch 早期）时静默跳过，由 [doPackageReadyDeferred] 在
     * 主线程 next loop（context 通常已可用）补一次。
     *
     * ⚠️ 本函数有 3 个调用点（onModuleLoaded / 200ms 重试 / doPackageReadyDeferred），
     * 而 [EnvInfo.log] 必须**每进程只打一次**——否则同一份日志里会出现 2~3 个
     * 环境块，用户导出时更难读。用进程级标记守卫，且标记在**真正打印成功后**
     * 才置位（Logger 未 init 时先不置位，等下一次带 context 的调用补打）。
     */
    private fun initGameLogger() {
        try {
            val ctx = getAppContext() ?: return
            Logger.init(ctx, isModuleProcess = false)
            if (!ENV_LOGGED) {
                ENV_LOGGED = true
                EnvInfo.log(ctx, isModuleProcess = false)
            }
        } catch (_: Throwable) {
            // 日志初始化失败不影响功能
        }
    }

    /**
     * 写"模块已被框架加载"的进程级 property `MODULE_LOADED_FLAG`。
     *
     * 语义：onModuleLoaded 只在模块被框架注入的**目标进程**（游戏进程）里调用，
     * 模块自己的 ConfigActivity 进程**从不调用**。所以此 property 对游戏进程
     * 是可靠的"模块被真正启用"信号（禁用后进程重启消失），但 ConfigActivity
     * 进程里永远为 false——[tools.alamobile.mod.LsposedStatus.evaluate] 必须
     * 额外加 daemon scope 判定（见 LsposedStatus 的判定优先级说明）。
     */
    private fun markActivated() {
        System.setProperty(MODULE_LOADED_FLAG, "true")
    }

    override fun onPackageLoaded(param: PackageLoadedParam) {
        if (instanceMode != InstanceMode.TRUSTED_BUILTIN) {
            return
        }
        // ⚠️ 包名白名单（2026-10-06）：`onPackageLoaded` / `onPackageReady` 对游戏
        // 进程内加载的**每一个包**都触发——实测 `com.google.android.gms`（×2）与
        // `com.google.android.webview`（×1）在游戏进程内被加载时也被回调
        // （`isFirstPackage=false`）。模块的一切（overlay / native hook /
        // ConfigReceiver）都是游戏专属，非游戏包必须在此拦掉。
        // 旧实现只在 onPackageReady 里打一句 "Not the first package, continuing
        // anyway" 就继续跑完整个 deferred block ⇒ 每个非游戏包都多注册一个
        // ConfigReceiver（一条配置广播触发 N 次全量重建），还各跑一遍
        // ShadowHook.init + forceLoad。见 [[config-save-5x-rebuild]]。
        if (!isSupportedPackage(param.packageName)) {
            logX(Log.INFO, TAG, "Package loaded: ${param.packageName} — not a game package, skipping module init")
            return
        }
        logX(Log.INFO, TAG, "Package loaded: ${param.packageName}")
        xposedInterface = this
        logX(Log.INFO, TAG, "xposedInterface set: $this")

        // ⚠️⚠️ vivo/OriginOS/Android 16 闪退修复：onPackageLoaded 也在
        // createOrUpdateClassLoaderLocked 内部同步调用（比 onPackageReady 更早）。
        // 在这里跑 BillingHook.install（Class.forName + xposedInterface.hook）
        // 会干扰 Resources 初始化 → makeApplicationInner NPE 闪退。
        // 修复：也延迟到 next main loop。BillingBridge 的 Java hook 是辅助路径
        //（native SetUnlocked 才是主路径），延迟几毫秒不影响功能。
        logX(Log.INFO, TAG, "NPatch: deferring BillingHook.install to next main loop")
        Handler(Looper.getMainLooper()).post {
            // 门控 return 之前先确保文件日志已初始化（本路径的"skipping
            // BillingHook.install"同样要落盘，见 initGameLogger 注释）。幂等。
            initGameLogger()
            // 启动门控：BillingHook 是 Java 辅助路径，任一失配激活时同样禁装。
            // 主线程 200ms 轮询等判定完成（绝不阻塞主线程——await/Thread.sleep
            // 会 ANR）：判定完成后才装 hook，杜绝「检查未出结果就装 hook」的抢跑。
            // 游戏版本不匹配路径在 evaluate 拿到 context 的第一次就定案激活；
            // 这里轮询的意义是等模块过期的网络判定出结果。
            val gatePoll = object : Runnable {
                override fun run() {
                    try {
                        val gate = tools.alamobile.mod.update.ForceUpdateGate
                        if (!gate.isVerdictDone || !gate.isLoginVerdictDone) {
                            val gateCtx = getAppContext()
                            if (gateCtx != null && !gate.isVerdictDone) {
                                gate.evaluate(
                                    gateCtx, instanceFwName, instanceFwCode, instanceFwProps
                                )
                            }
                            Handler(Looper.getMainLooper()).postDelayed(this, 100)
                            return
                        }
                        if (gate.isActive) {
                            logX(Log.WARN, TAG, "ForceUpdateGate active: skipping BillingHook.install")
                            return
                        }
                        BillingHook.install(this@AlaMobileModule, param)
                        logX(Log.INFO, TAG, "Java hooks installed successfully (deferred)")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "Failed to install Java hooks: ${e.message}")
                    }
                }
            }
            gatePoll.run()
        }
    }

    override fun onPackageReady(param: PackageReadyParam) {
        when (instanceMode) {
            InstanceMode.UNINITIALIZED, InstanceMode.IGNORED -> return
            InstanceMode.EXTERNAL_NPATCH_CHECK -> {
                if (!isSupportedPackage(param.packageName)) return
                Handler(Looper.getMainLooper()).post {
                    val ctx = getAppContext() ?: return@post
                    // 若宿主 APK 本身已带内置免配置壳，说明外部 NPatch 纯属额外干扰，静默忽略。
                    if (tools.alamobile.mod.util.readBuiltinNPatchMeta(ctx)?.builtinExternalModule == true) {
                        return@post
                    }
                    tools.alamobile.mod.util.recordFramework(
                        instanceFwName, instanceFwCode, instanceFwProps
                    )
                    initGameLogger()
                    try {
                        tools.alamobile.mod.update.ForceUpdateGate.evaluate(
                            ctx, instanceFwName, instanceFwCode, instanceFwProps
                        )
                    } catch (_: Throwable) {
                    }
                }
                return
            }
            InstanceMode.TRUSTED_BUILTIN -> Unit
        }
        // ⚠️ 包名白名单（2026-10-06，与 onPackageLoaded 同源）：见上。这里必须
        // **同时**拦——`onPackageLoaded` 与 `onPackageReady` 是两条独立回调链，
        // 只拦前者挡不住后者（实测 deferred block 跑了 8 次，其中 3 次来自
        // gms/webview 的 onPackageReady）。
        if (!isSupportedPackage(param.packageName)) {
            logX(Log.INFO, TAG, "Package ready: ${param.packageName} — not a game package, skipping")
            return
        }
        logX(Log.INFO, TAG, "Package ready: ${param.packageName}, isFirstPackage=${param.isFirstPackage}")
        if (!param.isFirstPackage) {
            logX(Log.WARN, TAG, "Not the first package, continuing anyway")
        }

        // ⚠️⚠️ vivo/OriginOS/Android 16 闪退修复：onPackageReady 在
        // createOrUpdateClassLoaderLocked 内部同步调用（handleBindApplication 路径）。
        // 此时 LoadedApk 的 Resources 尚未初始化。如果在 onPackageReady 里做任何
        // 重操作（ShadowHook.init、forceLoad、JNI 调用、甚至 Context 访问），
        // 会干扰 Resources 创建链路 → makeApplicationInner 时
        // Resources.getAssets() NPE 闪退。
        // 修复：onPackageReady 里只做最轻量操作（logX + Handler.post），
        // 所有重操作全部延迟到主线程下一个循环（handleBindApplication 先完成）。
        //
        // 不在这里调 getAppContext() —— context==null 在 vivo 上是正常的（Resources
        // 还没好），Thread.sleep(500) 也在 main thread，会阻塞 handleBindApplication。
        // context 的获取移到 deferred block 里。
        logX(Log.INFO, TAG, "NPatch: deferring all native init + config to next main loop")

        Handler(Looper.getMainLooper()).post {
            // === 以下所有代码都在 next main loop 执行，handleBindApplication 已完成 ===
            doPackageReadyDeferred(param)
        }
    }

    @Volatile
    private var deferredDone = false

    @Volatile
    private var gmsDiagLogged = false

    private fun scheduleDeferredRetry(param: PackageReadyParam) {
        val mainHandler = Handler(Looper.getMainLooper())
        val fired = java.util.concurrent.atomic.AtomicBoolean(false)
        lateinit var wakeup: Runnable
        wakeup = Runnable {
            if (deferredDone) {
                tools.alamobile.mod.update.ForceUpdateGate.removeVerdictListener(wakeup)
                return@Runnable
            }
            if (fired.compareAndSet(false, true)) {
                tools.alamobile.mod.update.ForceUpdateGate.removeVerdictListener(wakeup)
                doPackageReadyDeferred(param)
            }
        }
        tools.alamobile.mod.update.ForceUpdateGate.addVerdictListener(wakeup)
        // 200ms 兜底（正常由 ForceUpdateGate 判定完成瞬间 postAtFrontOfQueue 0ms 唤醒，避免 30ms 空转刷屏）
        mainHandler.postDelayed(wakeup, 200L)
    }

    private fun doPackageReadyDeferred(param: PackageReadyParam) {
        if (deferredDone) return
        var context = getAppContext()
        if (!gmsDiagLogged) {
            logX(Log.INFO, TAG, "Deferred context: $context")
        }
        if (context == null) {
            Thread.sleep(500)
            context = getAppContext()
            logX(Log.INFO, TAG, "Delayed deferred context: $context")
        }

        // 纯只读本地素材预加载（零 Hook，不违反门控判定前零 Hook 红线），
        // 让门控放行时 mp4 与 V10 PCM 已在内存待命。
        if (context != null) {
            try { IntroVideoOverlay.init(context) } catch (_: Throwable) {}
            try { IntroSoundPlayer.init(context) } catch (_: Throwable) {}
        }

        // ⚠️ 日志初始化必须在**所有门控 return 之前**（2026-10-06 修复）：门控激活
        // 时本函数在旧位置（下方 settings 之后）的 Logger.init 之前就 return，导致
        // 拦截现场零文件日志。这里 context 通常已可用（onModuleLoaded 时多为 null）；
        // 只设日志目录、不装 hook，不违反"判定前零 Hook"红线。幂等，重复调用无害。
        initGameLogger()

        // 诊断：检查设备 GMS 状态（每进程只执行一次，避免门控重入刷屏）
        if (context != null && !gmsDiagLogged) {
            gmsDiagLogged = true
            try {
                val pm = context.packageManager
                try {
                    pm.getPackageInfo("com.android.vending", 0)
                    logX(Log.INFO, TAG, "DIAG: Google Play Store installed (com.android.vending)")
                } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
                    logX(Log.WARN, TAG, "DIAG: Google Play Store NOT installed")
                }
                try {
                    pm.getPackageInfo("com.google.android.gms", 0)
                    logX(Log.INFO, TAG, "DIAG: Google Play Services installed (com.google.android.gms)")
                } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
                    logX(Log.WARN, TAG, "DIAG: Google Play Services NOT installed")
                }
            } catch (e: Throwable) {
                logX(Log.WARN, TAG, "DIAG: GMS check failed: ${e.message}")
            }
        }

        if (context != null && !isSupportedVersion(context)) {
            logX(
                Log.WARN, TAG,
                "Unsupported game version (ForceUpdateGate will have blocked all hooks), " +
                    "installed=${tools.alamobile.mod.util.installedVersionDescription(context)}"
            )
        }

        // 启动门控：两种失配任一命中时激活（游戏版本不匹配 / 模块落后最新
        // Release，Toast 循环 + 全部 hook 禁装）。onModuleLoaded 已判过（通常
        // 此处已定案）；这里对 onModuleLoaded 时 context==null 的场景补评估。
        // doPackageReadyDeferred 本身跑在主线程 Handler.post 里，判定未完成时
        // 同样 200ms 轮询重推，绝不阻塞主线程。判定完成且激活 → 整个早期路径
        // return；否则正常装 hook。
        if (!tools.alamobile.mod.update.ForceUpdateGate.isVerdictDone) {
            if (context != null) {
                try {
                    tools.alamobile.mod.update.ForceUpdateGate.evaluate(
                        context, instanceFwName, instanceFwCode, instanceFwProps
                    )
                } catch (e: Throwable) {
                    logX(Log.WARN, TAG, "ForceUpdateGate evaluate failed (fail-open): ${e.message}")
                }
            }
            if (!tools.alamobile.mod.update.ForceUpdateGate.isVerdictDone) {
                // 判定仍在途：挂瞬时回调 + 30ms 短兜底，判定出结果瞬间 0ms 唤醒（淘汰旧 200ms 死等）。
                scheduleDeferredRetry(param)
                return
            }
        }
        if (tools.alamobile.mod.update.ForceUpdateGate.isActive) {
            deferredDone = true
            logX(Log.WARN, TAG, "ForceUpdateGate active: skipping early unlock/intro hooks")
            return
        }

        // ShadowHook + forceLoad + initUnlock 全部在这里同步执行
        //（已通过 Handler.post 从 onPackageReady 延迟到 next main loop，
        // handleBindApplication 已完成，Resources 已就绪）。
        try {
            ShadowHook.init(
                ShadowHook.ConfigBuilder()
                    .setMode(ShadowHook.Mode.UNIQUE)
                    .build()
            )
            logX(Log.INFO, TAG, "ShadowHook initialized (UNIQUE mode, deferred)")
        } catch (e: Throwable) {
            logX(Log.ERROR, TAG, "Failed to initialize ShadowHook: ${e.message}")
            return
        }

        // 围场登录门控：更新失配均未激活时，通过 ConfigProvider + 信箱 + 门控缓存判定登录态。
        // 同时复用本次读出的配置，避免同一帧内重复做两次 Binder IPC + 文件 IO。
        var cachedSettings: ModConfig.Settings? = null
        try {
            cachedSettings = context?.let { ModConfig.readFromTargetProcess(it) }
            PaddockClient.init(
                context,
                cachedSettings?.paddockServer?.takeIf { it.isNotBlank() }
            )
            tools.alamobile.mod.update.ForceUpdateGate.evaluateLoginGate(context)
            if (tools.alamobile.mod.update.ForceUpdateGate.isActive) {
                deferredDone = true
                logX(Log.WARN, TAG, "ForceUpdateGate active (login): skipping early unlock/intro hooks")
                return
            }
        } catch (e: Throwable) {
            logX(Log.WARN, TAG, "login gate evaluate failed: ${e.message}")
        }

        // 注册 ConfigReceiver：接收 ConfigActivity 发来的定向广播（带最新配置 JSON），
        // 写入游戏进程自己的 externalFilesDir。Remote Preferences 路线下广播的价值是
        // "游戏运行时即时更新"——service 异步绑定可能延迟，广播立即推送让 overlay 马上
        // 重建。setPackage 定向派发，不查 PackageManager 可见性，绕过 Android 11+ 包可见性
        // 限制。游戏没运行时广播丢失不再造成问题：下次启动 readFromTargetProcess 走
        // Remote Preferences 读 daemon 的最新权威值。
        //
        // ⚠️ **幂等**（2026-10-06）：本函数可重入（登录门控未定案时 200ms 重跑），
        // 旧实现每次重入都注册一个新 receiver 且从不注销 ⇒ 一次配置广播被同一个
        // 进程的 N 个 receiver 各收一次 ⇒ overlay 全量重建 N 次
        //（见 [[config-save-5x-rebuild]]）。用进程级 property 去重。
        if (context != null && !isReceiverRegistered()) {
            try {
                val receiver = ConfigReceiver()
                val filter = android.content.IntentFilter().apply {
                    addAction(ConfigReceiver.ACTION_CONFIG_UPDATE)
                    addAction(ConfigReceiver.ACTION_LIVERY_UPDATE)
                }
                // RECEIVER_EXPORTED：广播来自模块进程（不同应用），跨应用派发，
                // 必须用 EXPORTED 标志（Android 13+ 强制要求）。用 ContextCompat
                // 重载：内部按 SDK_INT 自动分发旧/新 API，且对 lint 的
                // UnspecifiedRegisterReceiverFlag 检查友好（显式传 flag）。
                ContextCompat.registerReceiver(
                    context,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED
                )
                markReceiverRegistered()
                logX(Log.INFO, TAG, "ConfigReceiver registered")
            } catch (e: Throwable) {
                logX(Log.ERROR, TAG, "Failed to register ConfigReceiver: ${e.message}")
            }
        }

        val settings = cachedSettings ?: if (context != null) {
            try {
                val s = ModConfig.readFromTargetProcess(context)
                logX(Log.INFO, TAG, "onPackageReady read config: pedalMode=${s.pedalMode} enableUnlock=${s.enableUnlock} enableManualShift=${s.enableManualShift} enableTc=${s.enableTc} enableAbs=${s.enableAbs}")
                s
            } catch (e: Throwable) {
                logX(Log.ERROR, TAG, "Failed to read config, using defaults: ${e.message}")
                null
            }
        } else null
        if (cachedSettings != null) {
            logX(Log.INFO, TAG, "onPackageReady read config: pedalMode=${cachedSettings.pedalMode} enableUnlock=${cachedSettings.enableUnlock} enableManualShift=${cachedSettings.enableManualShift} enableTc=${cachedSettings.enableTc} enableAbs=${cachedSettings.enableAbs}")
        }

        // ⚠️ 早期路径（15s 之前）只用到 enableUnlock 与 enableV10Sound，故只在
        // 此派生这两个。**其余开关一律在 15s 延迟块内重读配置后派生**（见
        // postDelayed 里的 `liveSettings`）——那里若沿用此处捕获的 `settings`
        // 快照，用户在启动后 15 秒内改的任何配置都会被旧值覆盖回去。
        // 2026-10-18 实机实证：启动后 12 秒关掉「隐藏原生按键」，广播已正确
        // 生效（`setHidePedalsEnabled=false`），随后 15s 块用旧快照调
        // `initHidePedals(true)` 把它盖回 true，用户看到的就是"关了还是隐藏"。
        //
        // ⚠️ enableUnlock：引用 ModConfig.DEFAULT_ENABLE_UNLOCK 单一事实源（2026-12-26 起
        // 默认开启；若用户显式关闭则严格遵循配置）。
        // 同步到 BillingHook.unlockEnabled，使 Java 辅助路径受同一开关门控。
        val enableUnlock = settings?.enableUnlock ?: ModConfig.DEFAULT_ENABLE_UNLOCK
        BillingHook.unlockEnabled = enableUnlock
        // V10 引擎声浪开关：早期路径 ~2s 的开场动画就要用，必须在此派生。
        // 兜底取 public 默认常量（与 Defaults 单一事实源，见 ModConfig）。
        val enableV10Sound = settings?.enableV10Sound ?: ModConfig.DEFAULT_ENABLE_V10_SOUND
        // 主菜单音乐替换开关：去开屏后 ~5s 即进入主菜单，不能再等 15s 延迟块才装
        // music hook / 启动 MusicPlayer；hook 本身无条件在早期安装（为 IntroSoundPlayer
        // 提供 isInMainMenu 心跳以立即打断开屏音）。
        val enableMusicReplaceEarly = settings?.enableMusicReplace ?: false
        // 强制全局 120 FPS：**必须走早期路径**（不能等 15s 块）。
        // 帧率的实际设置点是 odometerHandler.Start() → setGameAndGraphicsVariables()，
        // 而**主菜单场景没有 odometerHandler** ⇒ 首次启动那一次 30 fps 在 15s 块
        // 装 hook 之前就已经设完了，hook 漏掉它（实机现象：「刚开游戏进主界面锁 30，
        // 玩过再回主菜单才是高帧率」；原生设 60 时同样如此 ⇒ 本身就是游戏行为）。
        // 早期安装 + 装好后主动补设一次（见 fps_unlock_hook.c）覆盖零窗口。
        val enableForce120Fps = settings?.enableForce120Fps
            ?: ModConfig.DEFAULT_ENABLE_FORCE_120_FPS
        val hardwareAaModeEarly = settings?.hardwareAaMode
            ?: ModConfig.DEFAULT_HARDWARE_AA_MODE
        val renderResPctEarly = if (settings != null) {
            ModConfig.effectiveRenderResolutionPct(settings.renderResolutionMode, settings.renderResolutionPercent)
        } else 0
        val hidePhotoModeLogoEarly = settings?.hidePhotoModeLogo ?: ModConfig.DEFAULT_HIDE_PHOTO_MODE_LOGO

        // forceLoad + initUnlock（deferred 后同步执行，ShadowHook 已 init）
        // 启动门控：激活时跳过早期 unlock/intro hooks。登录门控（evaluateLoginGate
        // 在上面 remoteTokenReader 注入点后已**发起**，Provider IPC 异步在途）也
        // 计入 isActive，但查询出结果前 isActive 仍 false——登录判定未出结果时
        // 同样禁止装 hook（isLoginVerdictDone=false → 整个 deferred 块 200ms 后
        // 重走重判，见函数入口的轮询结构）。
        val gate = tools.alamobile.mod.update.ForceUpdateGate
        if (gate.isActive) {
            deferredDone = true
            logX(Log.WARN, TAG, "ForceUpdateGate active: skipping early unlock/intro hooks")
            return
        }
        if (!gate.isLoginVerdictDone) {
            logX(Log.INFO, TAG, "login gate verdict in flight, waiting for instant wakeup")
            scheduleDeferredRetry(param)
            return
        }
        deferredDone = true

        // 预先确保 libala-core.so 就绪，再以 20ms 轻量轮询等待 Unity dlopen("libil2cpp.so")。
        // 1) 本地门控只需 ~50ms 即可放行，此时 Unity 可能尚未 dlopen libil2cpp.so；
        //    等它映射进地址空间的 0~20ms 内立刻安装 5 组纯 inline hook，既零 base-not-found，
        //    又永久领先 IntroLogoManager.Start() 300~500ms+。
        // 2) 若系统拉起无前台 UnityActivity 的后台空壳进程（永不加载 libil2cpp.so），
        //    轮询自然不触发，杜绝后台偷放 V10 声浪或反复刷配置读取。
        try {
            if (!NativeBridge.isAvailable) {
                NativeBridge.forceLoad(getAppContext())
            }
        } catch (e: Throwable) {
            logX(Log.ERROR, TAG, "Early forceLoad failed: ${e.message}")
        }

        val mainHandler = Handler(Looper.getMainLooper())
        var il2cppWaitAttempts = 0
        val waitIl2CppAndInstall = object : Runnable {
            override fun run() {
                if (tools.alamobile.mod.update.ForceUpdateGate.isActive) {
                    logX(Log.WARN, TAG, "ForceUpdateGate active while waiting libil2cpp.so, aborting early hooks")
                    return
                }
                if (!NativeBridge.isAvailable) {
                    try { NativeBridge.forceLoad(getAppContext()) } catch (_: Throwable) {}
                }
                if (NativeBridge.isAvailable && NativeBridge.isIl2CppLoadedSafe()) {
                    if (il2cppWaitAttempts > 0) {
                        logX(Log.INFO, TAG, "libil2cpp.so ready after ${il2cppWaitAttempts * 20}ms wait")
                    }
                    installEarlyHooksAndStart(
                        param = param,
                        settings = settings,
                        enableUnlock = enableUnlock,
                        enableV10Sound = enableV10Sound,
                        enableMusicReplaceEarly = enableMusicReplaceEarly,
                        enableForce120Fps = enableForce120Fps,
                        hardwareAaModeEarly = hardwareAaModeEarly,
                        renderResPctEarly = renderResPctEarly,
                        hidePhotoModeLogoEarly = hidePhotoModeLogoEarly,
                        mainHandler = mainHandler,
                    )
                    return
                }
                il2cppWaitAttempts++
                if (il2cppWaitAttempts < 250) { // 250 * 20ms = 5s 上限
                    mainHandler.postDelayed(this, 20L)
                } else {
                    logX(Log.WARN, TAG, "libil2cpp.so not loaded after 5s (non-Unity/background process?), skipping early hooks & intro")
                }
            }
        }
        waitIl2CppAndInstall.run()
    }

    private fun installEarlyHooksAndStart(
        param: PackageReadyParam,
        settings: ModConfig.Settings?,
        enableUnlock: Boolean,
        enableV10Sound: Boolean,
        enableMusicReplaceEarly: Boolean,
        enableForce120Fps: Boolean,
        hardwareAaModeEarly: ModConfig.HardwareAaMode,
        renderResPctEarly: Int,
        hidePhotoModeLogoEarly: Boolean,
        mainHandler: Handler,
    ) {
        // ★ 最高优先级：第一个装 initIntro（IntroLogoManager.Start() 是游戏冷启最早触发的 C# 方法；
        //   libil2cpp.so 刚加载完毕立刻安装，安全余量拉满至 ~300–500ms+，彻底消灭偶发漏 hook）。
        logX(Log.INFO, TAG, "NPatch early intro path: forceLoad + initIntro (deferred, v10=$enableV10Sound)")
        try {
            if (!NativeBridge.isAvailable) {
                NativeBridge.forceLoad(getAppContext())
            }
            if (NativeBridge.isAvailable) {
                NativeBridge.initIntro(
                    enableV10 = enableV10Sound,
                    introLogoManagerStart = tools.alamobile.mod.offsets.OffsetTable.INTRO_LOGO_MANAGER_START,
                    introLogoManagerFade = tools.alamobile.mod.offsets.OffsetTable.INTRO_LOGO_MANAGER_FADE,
                    audioSourceSetVolumeReal = tools.alamobile.mod.offsets.OffsetTable.AUDIO_SOURCE_SET_VOLUME_REAL
                )
                logX(Log.INFO, TAG, "Early intro hooks installed (deferred, v10=$enableV10Sound, nativeAvail=${NativeBridge.isAvailable})")
                val unityLogReady = NativeBridge.initUnityLogHookSafe()
                logX(Log.INFO, TAG, "Early unity-log hook installed (ready=$unityLogReady)")
            } else {
                logX(Log.ERROR, TAG, "Early intro: NativeBridge not available after forceLoad")
            }
        } catch (e: Throwable) {
            logX(Log.ERROR, TAG, "Early intro hooks failed: ${e.message}")
        }

        logX(Log.INFO, TAG, "NPatch early unlock path: forceLoad + initUnlock (deferred)")
        val hasEarlyBillingOffsets =
            tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_AWAKE != 0L
        if (enableUnlock && hasEarlyBillingOffsets) {
            try {
                if (!NativeBridge.isAvailable) {
                    NativeBridge.forceLoad(getAppContext())
                }
                if (NativeBridge.isAvailable) {
                    NativeBridge.initUnlock(
                        enableUnlock = true,
                        billingManagerAwake = tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_AWAKE,
                        billingManagerGetInstance = tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_GET_INSTANCE,
                        billingManagerInitializeBilling = tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_INITIALIZE_BILLING,
                        billingManagerOnOwnedNone = tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_ON_OWNED_NONE,
                        billingManagerOnPurchaseFailed = tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_ON_PURCHASE_FAILED,
                        billingManagerSetUnlocked = tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_SET_UNLOCKED,
                        billingManagerOnAlreadyOwned = tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_ON_ALREADY_OWNED,
                        billingManagerIsUnlockedField = tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_IS_UNLOCKED_FIELD,
                        billingManagerHasStoreConnectionField = tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_HAS_STORE_CONNECTION_FIELD,
                        billingManagerHasCompletedOwnershipCheckField = tools.alamobile.mod.offsets.OffsetTable.BILLING_MANAGER_HAS_COMPLETED_OWNERSHIP_CHECK_FIELD
                    )
                    logX(Log.INFO, TAG, "Early unlock hooks installed (deferred, contextWasNull=${getAppContext() == null}, nativeAvail=${NativeBridge.isAvailable})")
                } else {
                    logX(Log.ERROR, TAG, "Early unlock: NativeBridge not available after forceLoad")
                }
            } catch (e: Throwable) {
                logX(Log.ERROR, TAG, "Early unlock hooks failed: ${e.message}")
            }
        } else if (enableUnlock) {
            logX(Log.WARN, TAG, "billing offsets unset for 200155, skipping early unlock hooks")
        } else {
            logX(Log.INFO, TAG, "enableUnlock=false, skipping early unlock hooks")
        }

        // 强制全局 120 FPS：早期仅安全安装 inline hook（不在 Unity 初始化前主动调 ICall，
        // 主菜单首次补设由 runDelayedMainInit 的 setForce120FpsSafe 完成）。
        try {
            if (!NativeBridge.isAvailable) {
                NativeBridge.forceLoad(getAppContext())
            }
            if (NativeBridge.isAvailable) {
                NativeBridge.initFpsUnlockSafe(enableForce120Fps)
                logX(Log.INFO, TAG, "Early fps-unlock hooks installed (force120=$enableForce120Fps)")
                val resReady = NativeBridge.initRenderResolutionSafe(renderResPctEarly, hidePhotoModeLogoEarly)
                logX(Log.INFO, TAG, "Early render-resolution hooks installed (ready=$resReady, resPct=$renderResPctEarly, hidePhotoLogo=$hidePhotoModeLogoEarly)")
                val aaReady = NativeBridge.initHardwareAaSafe(getAppContext(), hardwareAaModeEarly)
                logX(Log.INFO, TAG, "Early hardware-AA hooks installed (ready=$aaReady, mode=$hardwareAaModeEarly)")
            } else {
                logX(Log.ERROR, TAG, "Early fps-unlock: NativeBridge not available after forceLoad")
            }
        } catch (e: Throwable) {
            logX(Log.ERROR, TAG, "Early fps-unlock hooks failed: ${e.message}")
        }

        // 涂装注入与导出防护：主菜单车模展示和赛道初始化都在早期加载贴图，必须在早期路径装上 hook。
        try {
            if (!NativeBridge.isAvailable) {
                NativeBridge.forceLoad(getAppContext())
            }
            if (NativeBridge.isAvailable) {
                val ctxEarly = getAppContext()
                val mediaDir = if (ctxEarly != null) {
                    Logger.gameMediaDir(ctxEarly).absolutePath
                } else {
                    java.io.File(
                        android.os.Environment.getExternalStorageDirectory(),
                        "Android/media/${param.packageName}"
                    ).absolutePath
                }
                val liveryReady = NativeBridge.initLiveriesSafe(mediaDir)
                logX(Log.INFO, TAG, "Early livery hooks installed (ready=$liveryReady, dir=$mediaDir)")
                val raceLenReady = NativeBridge.initRaceLengthSafe()
                logX(Log.INFO, TAG, "Early race-length 1-lap hooks installed (ready=$raceLenReady)")
                val settingsDefaultsReady = NativeBridge.initSettingsDefaultsSafe(ctxEarly)
                logX(Log.INFO, TAG, "Early settings-defaults hooks installed (ready=$settingsDefaultsReady)")
            } else {
                logX(Log.ERROR, TAG, "Early livery hooks: NativeBridge not available after forceLoad")
            }
        } catch (e: Throwable) {
            logX(Log.ERROR, TAG, "Early livery hooks failed: ${e.message}")
        }

        // 主菜单音乐替换 hooks 早期安装（无条件安装以提供 isInMainMenu 心跳，
        // 让开屏音在进入主界面瞬间立即打断，并使替换音乐免等 15s 延迟块秒启）。
        try {
            if (!NativeBridge.isAvailable) {
                NativeBridge.forceLoad(getAppContext())
            }
            if (NativeBridge.isAvailable) {
                NativeBridge.initMusicSafe(enableMusicReplaceEarly)
                logX(Log.INFO, TAG, "Early music hooks installed (replace=$enableMusicReplaceEarly)")
            } else {
                logX(Log.ERROR, TAG, "Early music hooks: NativeBridge not available after forceLoad")
            }
        } catch (e: Throwable) {
            logX(Log.ERROR, TAG, "Early music hooks failed: ${e.message}")
        }

        // IntroVideoOverlay、IntroSoundPlayer 与 MusicPlayer 均在 libil2cpp.so 就绪后正式激活：
        val earlyCtx = getAppContext()
        if (earlyCtx != null) {
            try {
                IntroVideoOverlay.init(earlyCtx)
                logX(Log.INFO, TAG, "IntroVideoOverlay early initialized")
            } catch (e: Throwable) {
                logX(Log.ERROR, TAG, "IntroVideoOverlay early init failed: ${e.message}")
            }
            try {
                IntroSoundPlayer.init(earlyCtx)
                IntroSoundPlayer.setEnabled(enableV10Sound)
                logX(Log.INFO, TAG, "IntroSoundPlayer early initialized, v10Enabled=$enableV10Sound")
            } catch (e: Throwable) {
                logX(Log.ERROR, TAG, "IntroSoundPlayer early init failed: ${e.message}")
            }
            // 极端异常兜底：本地门控提速后 initIntro 通常领先 IntroLogoManager.Start() ~1s+，
            // 故等待 2000ms 避免抢跑；若 2s 后仍未收到 Start()（且未进主菜单、未开始 Fade），
            // 再同步补播硬件开屏视频与 V10 声浪。
            mainHandler.postDelayed({
                try {
                    if (tools.alamobile.mod.update.ForceUpdateGate.isActive) return@postDelayed
                    val inMenu = NativeBridge.isAvailable && NativeBridge.isInMainMenu()
                    val fading = NativeBridge.isIntroFadingOutSafe()
                    if (!inMenu && !fading) {
                        IntroVideoOverlay.start()
                        IntroSoundPlayer.startFallbackIfIdle()
                    }
                } catch (_: Throwable) {}
            }, 2000L)
            try {
                MusicPlayer.init(earlyCtx)
                MusicPlayer.setEnabled(enableMusicReplaceEarly)
                logX(Log.INFO, TAG, "MusicPlayer early initialized, replaceEnabled=$enableMusicReplaceEarly")
            } catch (e: Throwable) {
                logX(Log.ERROR, TAG, "MusicPlayer early init failed: ${e.message}")
            }
        }

        // 悬浮窗早挂载（~2s 一进开屏加载界面即弹出，不再等旧版 15s 延迟）：
        // 若慢机型 Activity 尚未进入 mActivities（showOverlays 返回 false），
        // 每 250ms 自动重试直至成功挂载（最多 60 次 = 15s 兜底）。
        var overlayAttempt = 0
        val tryShowOverlay = object : Runnable {
            override fun run() {
                if (isOverlayShown()) return
                if (tools.alamobile.mod.update.ForceUpdateGate.isActive) {
                    logX(Log.WARN, TAG, "ForceUpdateGate active: skipping early overlay")
                    markOverlayShown()
                    return
                }
                val ctx = getAppContext()
                if (ctx != null) {
                    try {
                        val overlayManager = OverlayManager(ctx)
                        if (overlayManager.showOverlays()) {
                            markOverlayShown()
                            logX(Log.INFO, TAG, "Overlay shown early (attempt=${overlayAttempt + 1})")
                            return
                        }
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "Failed to show early overlay: ${e.message}")
                    }
                }
                overlayAttempt++
                if (overlayAttempt < 60) {
                    mainHandler.postDelayed(this, 250L)
                } else {
                    logX(Log.WARN, TAG, "Early overlay gave up after $overlayAttempt attempts")
                }
            }
        }
        mainHandler.postDelayed(tryShowOverlay, 400L)

        // 主 native hooks 与围场上传链：进入主界面瞬间触发，或 5s 兜底触发（先到为准），
        // 既彻底淘汰过时的 15s 死等，又避开开屏视频最繁忙的前几秒。
        val mainInitDispatched = java.util.concurrent.atomic.AtomicBoolean(false)
        val runMainInit: () -> Unit = {
            if (mainInitDispatched.compareAndSet(false, true)) {
                runDelayedMainInit(settings, enableUnlock, enableV10Sound)
            }
        }
        var mainMenuPollCount = 0
        val pollMainInit = object : Runnable {
            override fun run() {
                if (mainInitDispatched.get()) return
                val inMenu = try {
                    NativeBridge.isAvailable && NativeBridge.isInMainMenu()
                } catch (_: Throwable) {
                    false
                }
                if (inMenu || mainMenuPollCount >= 25) { // 25 * 200ms = 5s 兜底
                    logX(Log.INFO, TAG, "Triggering main native init (inMenu=$inMenu, poll=$mainMenuPollCount)")
                    runMainInit()
                } else {
                    mainMenuPollCount++
                    mainHandler.postDelayed(this, 200L)
                }
            }
        }
        mainHandler.postDelayed(pollMainInit, 200L)
    }

    private fun runDelayedMainInit(
        settings: ModConfig.Settings?,
        enableUnlock: Boolean,
        enableV10Sound: Boolean,
    ) {
        if (isNativeInstalled()) {
            logX(Log.INFO, TAG, "Native already installed by another ClassLoader, skipping overlay+hooks")
            return
        }
        if (tools.alamobile.mod.update.ForceUpdateGate.isActive) {
            logX(Log.WARN, TAG, "ForceUpdateGate active: skipping main native init")
            markNativeInstalled()
            return
        }
        val ctx = getAppContext()
        logX(Log.INFO, TAG, "Main init context: $ctx")

        // 重读最新配置，不用启动快照（防止启动后几秒内改的配置被旧快照覆盖）
        val liveSettings: ModConfig.Settings? = if (ctx != null) {
            try {
                ModConfig.readFromTargetProcess(ctx).also {
                    logX(Log.INFO, TAG, "Main init re-read config (fresh, not startup snapshot)")
                }
            } catch (e: Throwable) {
                logX(Log.WARN, TAG, "Main init re-read failed, falling back to startup snapshot: ${e.message}")
                settings
            }
        } else {
            settings
        }

        val pedalMode = liveSettings?.pedalMode ?: ModConfig.DEFAULT_PEDAL_MODE
        val enableControlReplacement = pedalMode != ModConfig.PedalMode.OFF
        val enableAutoDrs = liveSettings?.enableAutoDrs ?: false
        val enableOvertakeLatch = liveSettings?.enableOvertakeLatch ?: false
        val enableProtectNextLap = liveSettings?.enableProtectNextLap ?: false
        val showTrackLimits = liveSettings?.showTrackLimits ?: ModConfig.DEFAULT_SHOW_TRACK_LIMITS
        val enableUnlockSteerAngle = liveSettings?.enableUnlockSteerAngle ?: false
        val enableForce120Fps = liveSettings?.enableForce120Fps
            ?: ModConfig.DEFAULT_ENABLE_FORCE_120_FPS
        val hardwareAaMode = liveSettings?.hardwareAaMode
            ?: ModConfig.DEFAULT_HARDWARE_AA_MODE
        val renderResPct = if (liveSettings != null) {
            ModConfig.effectiveRenderResolutionPct(liveSettings.renderResolutionMode, liveSettings.renderResolutionPercent)
        } else 0
        val hidePhotoModeLogo = liveSettings?.hidePhotoModeLogo ?: ModConfig.DEFAULT_HIDE_PHOTO_MODE_LOGO
        val enableManualShift = liveSettings?.enableManualShift ?: false
        val disableAutoGear = enableManualShift
        val liveEnableUnlock = liveSettings?.enableUnlock ?: enableUnlock
        BillingHook.unlockEnabled = liveEnableUnlock
        val enableTc = liveSettings?.enableTc ?: true
        val enableAbs = liveSettings?.enableAbs ?: true
        val tcCustom = liveSettings?.tcMode == ModConfig.TcMode.CUSTOM
        val absCustom = liveSettings?.absMode == ModConfig.AbsMode.CUSTOM
        val (tcMix, tcEps, tcMinspd) = if (liveSettings != null) {
            ModConfig.tcEffectiveParams(liveSettings.tcMode, liveSettings.tcStrength, liveSettings.tcTiming)
        } else Triple(1.0f, 0f, 0f)
        val (absMix, absBOverride, brakeScale) = if (liveSettings != null) {
            ModConfig.absEffectiveParams(liveSettings.absMode, liveSettings.absStrength, liveSettings.absPressure)
        } else Triple(1.0f, -1f, 1.0f)
        val enableMusicReplace = liveSettings?.enableMusicReplace ?: false
        val hideGamePedals = liveSettings?.hideGamePedals ?: ModConfig.DEFAULT_HIDE_GAME_PEDALS

        // 兜底：若早挂载尚未成功，在此再补一次
        if (ctx != null && !isOverlayShown()) {
            try {
                val overlayManager = OverlayManager(ctx)
                if (overlayManager.showOverlays()) {
                    markOverlayShown()
                    logX(Log.INFO, TAG, "Overlay shown (main init fallback)")
                }
            } catch (e: Throwable) {
                logX(Log.ERROR, TAG, "Failed to show overlay: ${e.message}")
            }
        }

        try {
            if (ctx != null) {
                NativeBridge.forceLoad(ctx)
                }

                // ⚠️ 15s 延迟路径：one-shot 强制解锁兜底。
                // 在早期 unlock hooks 路径（hook_awake 赶不上 Awake）
                // 失败时，这里直接调 BillingManager.get_Instance() 获取
                // 单例，调 SetUnlocked(true) 解锁。不依赖 hook 触发时机。
                // 先试 unlock hooks 安装（如果早期没装上的话），再试 forceUnlockNow。
                if (NativeBridge.isAvailable) {
                    NativeBridge.initWithOffsets(
                        enableControlReplacement = enableControlReplacement,
                        enableAutoDRS = enableAutoDrs,
                        disableAutoGear = disableAutoGear,
                        enableUnlock = liveEnableUnlock,
                        enableTc = enableTc,
                        enableAbs = enableAbs
                    )
                    // TC 档位下发：init 兜底为游戏默认（mix=1/eps=minspd=0 不覆写），
                    // 这里把用户档位补上。独立 setter，不动 init() 44 参数签名。
                    try {
                        NativeBridge.setTcParams(tcCustom, tcMix, tcEps, tcMinspd)
                        logX(Log.INFO, TAG, "setTcParams custom=$tcCustom mix=$tcMix eps=$tcEps minspd=$tcMinspd")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "setTcParams failed: ${e.message}")
                    }
                    // 自动 DRS/AA 运行时开关下发：init 已按配置装好 hook，
                    // 这里显式同步一次开关（配置变更路径走同一个 setter）。
                    try {
                        NativeBridge.setDRSActiveSafe(enableAutoDrs)
                        logX(Log.INFO, TAG, "setDRSActive $enableAutoDrs")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "setDRSActive failed: ${e.message}")
                    }
                    // 自锁式超车按键：hook EnableOTK/DisableOTK 两点（玩家 OTK 输入的
                    // 唯一汇聚点），把「按住」改成「点一下切换」。hook 恒装上，开关在
                    // 回调内判；init 已按配置装好，这里显式同步一次运行时开关。
                    try {
                        NativeBridge.initOvertakeSafe(enableOvertakeLatch)
                        logX(Log.INFO, TAG, "initOvertake latch=$enableOvertakeLatch")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "initOvertake failed: ${e.message}")
                    }
                    // 禁止删除下一圈成绩：hook odometerHandler.InvalidateLap（赛道
                    // 限制作废圈速的唯一入口）。hook 恒装上，开关在回调内判。
                    try {
                        NativeBridge.initNextLapSafe(enableProtectNextLap)
                        logX(Log.INFO, TAG, "initNextLap protect=$enableProtectNextLap")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "initNextLap failed: ${e.message}")
                    }
                    // 显示实际赛道边界：hook multithreadWheelManager，实时提取 TrackMaterial 物理网格外轮廓并绘制贴地蓝线。
                    try {
                        val tlOk = NativeBridge.initTrackLimitsSafe(showTrackLimits)
                        logX(Log.INFO, TAG, "initTrackLimits ok=$tlOk enabled=$showTrackLimits")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "initTrackLimits failed: ${e.message}")
                    }
                    // 赛道内暂停菜单全模式保留「返回主菜单」选项（解除计时赛隐藏并确保直返主菜单且不丢圈速）。
                    try {
                        val pauseOk = NativeBridge.initPauseMenuSafe(true)
                        logX(Log.INFO, TAG, "initPauseMenu ok=$pauseOk")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "initPauseMenu failed: ${e.message}")
                    }
                    // 解除最大转向角度限制：hook IRDSWheel.SetMaxSteeringAngle（游戏
                    // 运行期改写最大转向角的唯一入口）。hook 恒装上，开关在回调内判。
                    try {
                        NativeBridge.initSteerLimitSafe(enableUnlockSteerAngle)
                        logX(Log.INFO, TAG, "initSteerLimit unlock=$enableUnlockSteerAngle")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "initSteerLimit failed: ${e.message}")
                    }
                    // 强制全局 120 FPS：**不在此处安装** —— 已改走早期 deferred 块
                    //（见上方 "Early fps-unlock hooks installed"）。首次启动那次
                    // 30 fps 在 15s 块之前就设完了，放这里会漏掉第一次。
                    // 但这里仍要同步一次运行时开关：配置广播可能已把它改过。
                    try {
                        NativeBridge.setForce120FpsSafe(enableForce120Fps)
                        logX(Log.INFO, TAG, "setForce120Fps $enableForce120Fps")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "setForce120Fps failed: ${e.message}")
                    }
                    // 渲染分辨率覆盖 & 去除照相模式 Logo：早期路径已安装 hook，主初始化兜底安装并同步最新配置。
                    try {
                        NativeBridge.initRenderResolutionSafe(renderResPct, hidePhotoModeLogo)
                        NativeBridge.setRenderResolutionOverrideSafe(renderResPct)
                        NativeBridge.setHidePhotoModeLogoSafe(hidePhotoModeLogo)
                        logX(Log.INFO, TAG, "setRenderResolutionOverride=$renderResPct% hidePhotoLogo=$hidePhotoModeLogo | res_diag: ${NativeBridge.getRenderResolutionDiagStatusSafe()}")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "setRenderResolutionOverride failed: ${e.message}")
                    }
                    // 抗锯齿覆盖（DirectTAA / SMAA / MSAA）：早期路径已安装 hook，主初始化兜底安装并同步最新配置。
                    try {
                        NativeBridge.initHardwareAaSafe(ctx, hardwareAaMode)
                        NativeBridge.setHardwareAaModeSafe(hardwareAaMode)
                        logX(Log.INFO, TAG, "setHardwareAaMode $hardwareAaMode | aa_diag: ${NativeBridge.getAaDiagStatusSafe()}")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "setHardwareAaMode failed: ${e.message}")
                    }
                    // ABS 档位下发：同 TC 模式（init 兜底为不覆写/不缩放，这里补用户档位）。
                    try {
                        NativeBridge.setAbsParams(absCustom, absMix, absBOverride, brakeScale)
                        logX(Log.INFO, TAG, "setAbsParams custom=$absCustom mix=$absMix bOverride=$absBOverride brakeScale=$brakeScale")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "setAbsParams failed: ${e.message}")
                    }
                    // 滑移率反馈（振感/视觉）参数下发：native 只关心"开不开"。
                    // **六条通道各自映射后取大**（信号源与锚点全部写在 native
                    // 常量区 `native/src/slip_feedback.c`，不在此下发——它们随
                    // 实机标定频繁调整，放 Java 侧会让"调参"变成跨语言改动）。
                    // 最大振动强度作用于 Java 侧振幅，由 OverlayManager 构造
                    // HapticMixer 时读取，同样不下发 native。
                    try {
                        val slipOn = liveSettings?.slipFeedbackMode?.let {
                            it != ModConfig.SlipFeedbackMode.OFF
                        } ?: false
                        NativeBridge.setSlipFeedbackParams(
                            slipOn, ModConfig.SLIP_FEEDBACK_FULL_Z
                        )
                        logX(
                            Log.INFO, TAG,
                            "setSlipFeedbackParams on=$slipOn " +
                                "fullZ=${ModConfig.SLIP_FEEDBACK_FULL_Z}"
                        )
                        // 路肩振感反馈：同样只下发"开不开"。信号源 = 游戏自己的
                        // `IRDSWheel.materialIndex(0x2E8) == -5`（反汇编实证就是
                        // 游戏判定"在路肩上"的那一条，与路肩音逐帧同步），强度/
                        // 颗粒率常量在 native/src/kerb_haptic.c，不下发。
                        val kerbOn = liveSettings?.kerbHapticEnabled ?: false
                        NativeBridge.setKerbHapticEnabled(kerbOn)
                        logX(Log.INFO, TAG, "setKerbHapticEnabled on=$kerbOn")
                        // 标定探针：**独立于功能开关**（native 侧自限时 4 小时，
                        // 重启游戏即重新计时）。
                        // 用途 = 回归校验各通道锚点：跑一圈导出 ala_tool_native.log，
                        // 看 SLIPprobe 的 agg 行（maxLon/maxLat/maxRearMin/maxRearZ/
                        // speed/betaMax）与逐帧 seqLevel，即可回放任意场景的实际电平。
                        //
                        // 常开而非仅 debug：它每 0.5 秒落一组（含逐帧序列），
                        // 自限时 4 小时（2026-10-03 从 10 分钟提高——10 分钟导致
                        // "用户报某段有问题时那段已被关掉"，实测 13:03 关、13:08 无数据）。
                        // 换来的是"用户报手感不对时日志里直接有实测数据"，
                        // 省掉一轮"先让他装诊断包"的往返。
                        //
                        // ⚠️ **2026-10-04 修正接线**：探针原先跟随 `slipOn`，于是
                        // "关掉反馈"只能靠**重启游戏**才停探针（ConfigReceiver 热切换
                        // 路径从不调 setSlipFeedbackProbe）——实机表现正是用户报的
                        // 「关掉不恢复、重启才好」+「每 0.5 秒跳一帧」。
                        // 探针是**诊断数据采集**，与"用户要不要这个功能"无关，故改为
                        // 常量 true 常开：既符合"随时可抓数据"的原意，也让接线不再有
                        // 第二个真相源（详见 native_log.c 的异步落盘说明——常开的代价
                        // 已由异步写盘消除）。
                        // 2027-01-02：标定已完成，生产构建默认关闭 0.5s 高频 SLIPprobe（原每 0.5s 落 18 行，
                        // 4 分钟即冲刷完 2MB native 日志环并频繁触发 FUSE 截断重写）。需标定时再临时改 true。
                        NativeBridge.setSlipFeedbackProbe(false)
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "setSlipFeedbackParams failed: ${e.message}")
                    }
                    // 圈辅助配置下发（围场积分加成 + 零辅助金标的数据源）。
                    // ⚠️ 必须走 **原始配置四维**（LapAssistConfig.from），不能用上面
                    // 派生出的 enableTc/enableAbs——DEFAULT 模式下它们恒 true，
                    // 会丢失"是否自定义"这层信息，服务端就无法区分"关 TC"与"没调过"。
                    // liveSettings==null（NPatch 早期配置读不到）时**不推送**：保持
                    // native 的初始"缺失"态（宁可记缺失不加分，也不虚报用户配置）。
                    if (liveSettings != null) {
                        try {
                            // 防呆：TC/AbsStrength 两枚举顺序若分叉，档位码解码会静默
                            // 给错档位名（见 LapAssistCodes 注释）。只记日志不阻断。
                            if (!ModConfig.LapAssistCodes.assertStrengthOrdersAligned()) {
                                logX(Log.ERROR, TAG, "TC/AbsStrength enum order diverged — assist strength codes will be wrong!")
                            }
                            NativeBridge.setLapAssistConfigSafe(ModConfig.LapAssistConfig.from(liveSettings))
                            logX(Log.INFO, TAG, "setLapAssistConfig from settings")
                        } catch (e: Throwable) {
                            logX(Log.ERROR, TAG, "setLapAssistConfig failed: ${e.message}")
                        }
                    } else {
                        logX(Log.WARN, TAG, "assist config not pushed (settings unavailable) → laps will be marked missing")
                    }
                    // 主菜单音乐替换：native hooks 装好后初始化播放器。
                    // 提取 APK 内置 MP3 → 轮询主菜单状态 → 在主菜单播放。
                    // 开关由广播/初始化同步。
                    if (ctx != null) {
                        try {
                            MusicPlayer.init(ctx)
                            MusicPlayer.setEnabled(enableMusicReplace)
                            logX(Log.INFO, TAG, "MusicPlayer initialized, replaceEnabled=$enableMusicReplace")
                        } catch (e: Throwable) {
                            logX(Log.ERROR, TAG, "MusicPlayer init failed: ${e.message}")
                        }
                        try {
                            IntroSoundPlayer.init(ctx)
                            IntroSoundPlayer.setEnabled(enableV10Sound)
                            logX(Log.INFO, TAG, "IntroSoundPlayer initialized, v10Enabled=$enableV10Sound")
                        } catch (e: Throwable) {
                            logX(Log.ERROR, TAG, "IntroSoundPlayer init failed: ${e.message}")
                        }
                    }
                    // one-shot 强制解锁兜底：只在用户开了解锁开关时调。
                    // enableUnlock=false 时跳过——用户明确不想解锁，不能强制。
                    //（之前这里无条件调 forceUnlockNow，导致开关关了仍弹窗。）
                    val hasForceUnlockOffsets =
                        OffsetTable.BILLING_MANAGER_GET_INSTANCE != 0L &&
                            OffsetTable.BILLING_MANAGER_SET_UNLOCKED != 0L
                    if (liveEnableUnlock && hasForceUnlockOffsets) {
                        val unlocked = NativeBridge.forceUnlockNow()
                        if (unlocked) {
                            ConfigReceiver.markUnlockApplied()
                        }
                        logX(Log.INFO, TAG, "15s delay: forceUnlockNow returned $unlocked")
                    } else if (liveEnableUnlock) {
                        logX(Log.WARN, TAG, "15s delay: billing offsets unset for 200155, skipping forceUnlockNow")
                    } else {
                        logX(Log.INFO, TAG, "15s delay: enableUnlock=false, skipping forceUnlockNow")
                    }
                    // 隐藏游戏原生油门/刹车按钮——启动 native 后台轮询线程。
                    // 线程每 2 秒遍历 IRDSUIMobileControls 布局子物体，
                    // 按 GameObject 名匹配 "Throttle"/"Brake" 并 SetActive(false)。
                    try {
                        NativeBridge.initHidePedals(
                            hideGamePedals,
                            OffsetTable.IRDS_UI_MOBILE_CONTROLS_GET_INSTANCE,
                            OffsetTable.UNITY_GAME_OBJECT_SET_ACTIVE,
                            OffsetTable.UNITY_GAME_OBJECT_GET_ACTIVE_SELF,
                            OffsetTable.UNITY_GAME_OBJECT_GET_TRANSFORM,
                            OffsetTable.UNITY_COMPONENT_GET_GAME_OBJECT,
                            OffsetTable.UNITY_TRANSFORM_GET_CHILD,
                            OffsetTable.UNITY_TRANSFORM_GET_CHILD_COUNT,
                            OffsetTable.UNITY_OBJECT_GET_NAME
                        )
                        logX(Log.INFO, TAG, "hideGamePedals initialized, enabled=$hideGamePedals")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "initHidePedals failed: ${e.message}")
                    }
                    // 涂装路径兜底刷新：确保 Context 就绪后同步真实 external media 目录，并覆盖早期未装配成功的窗口。
                    if (ctx != null) {
                        try {
                            val mediaDir = Logger.gameMediaDir(ctx).absolutePath
                            NativeBridge.initLiveriesSafe(mediaDir)
                            NativeBridge.refreshLiveriesSafe(mediaDir)
                            NativeBridge.initRaceLengthSafe()
                            NativeBridge.initSettingsDefaultsSafe(ctx)
                            logX(Log.INFO, TAG, "Livery mediaDir synced: $mediaDir")
                        } catch (e: Throwable) {
                            logX(Log.WARN, TAG, "Livery mediaDir sync failed: ${e.message}")
                        }
                    }
                    // 计时赛有效圈速监听（log-only）：LLV.Awake 捕赛道名 +
                    // HandleSectorsTimes 圈段事件 → 会话最快有效圈写入日志。
                    // 纯透传只读，无 UI 依赖，随 native 主路径一并安装。
                    try {
                        NativeBridge.initLap(
                            tools.alamobile.mod.offsets.OffsetTable.IRDS_LEVEL_LOAD_VARIABLES_AWAKE,
                            tools.alamobile.mod.offsets.OffsetTable.ODOMETER_HANDLER_HANDLE_SECTORS_TIMES
                        )
                        logX(Log.INFO, TAG, "lap hooks initialized (log-only lap timing)")
                    } catch (e: Throwable) {
                        logX(Log.ERROR, TAG, "initLap failed: ${e.message}")
                    }
                    // 线程 CPU 探针：10s 周期把各线程真实占用写进日志——
                    // 用户（无电脑/不会 adb）导日志时自带归因数据，卡顿类
                    // 反馈直接对比 main vs UnityMain 占用即可定位责任线程。
                    try {
                        tools.alamobile.mod.util.ThreadCpuProbe.start()
                    } catch (e: Throwable) {
                        logX(Log.WARN, TAG, "ThreadCpuProbe start failed: ${e.message}")
                    }
                    // 围场上传链（S2+）：1Hz 轮询 native 单槽取有效圈 → HTTPS 上报。
                    // 服务器地址覆盖从配置读（设置页可改，空 = 内置默认
                    // paddock.takotsubo.cloud）；token 共享文件由 ConfigActivity
                    // 登录页写入，为空时有效圈自动进本地待传队列（30 天）补传。
                    if (ctx != null) {
                        try {
                            val cfg = ModConfig.readFromTargetProcess(ctx)
                            val serverOverride = cfg.paddockServer.takeIf { it.isNotBlank() }
                            PaddockUploader.start(ctx, serverOverride, tools.alamobile.mod.offsets.OffsetTable.PADDOCK_VERSION_CODE)
                            logX(Log.INFO, TAG, "PaddockUploader started (server=${serverOverride ?: "default"})")
                            if (PaddockClient.hasToken()) {
                                logX(Log.INFO, TAG, "PaddockUploader: token present (auth=${if (PaddockClient.pendingCount() > 0) "restored, queue pending" else "ok"})")
                            } else {
                                logX(Log.WARN, TAG, "PaddockUploader: no token (laps will queue locally)")
                            }
                        } catch (e: Throwable) {
                            logX(Log.ERROR, TAG, "PaddockUploader init failed: ${e.message}")
                        }
                    }
                } else {
                    logX(Log.WARN, TAG, "NativeBridge not available, skipping 15s init and unlock")
                }
                // native 真正装好之后才立标记 —— 在此之前不拦，确保
                // 第一个 ClassLoader 自己的 onPackageReady 流程不被自己拦掉
            markNativeInstalled()
            logX(Log.INFO, TAG, "Native hooks installed (isAvailable=${NativeBridge.isAvailable})")
        } catch (e: Throwable) {
            logX(Log.ERROR, TAG, "Failed to install native hooks: ${e.message}")
        }
    }

    private fun getAppContext(): Context? {
        return try {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val method = activityThreadClass.getMethod("currentApplication")
            val app = method.invoke(null) as? Application
            app?.applicationContext
        } catch (e: Throwable) {
            null
        }
    }
}
