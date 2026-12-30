package tools.alamobile.mod.update

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import tools.alamobile.mod.AlaMobileModule
import tools.alamobile.mod.PaddockClient
import tools.alamobile.mod.util.isSupportedVersion
import tools.alamobile.mod.util.installedVersionDescription
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 启动门控（2026-09-09 扩展）：两种失配任一命中时，游戏进程内所有 Java/Native
 * Hook 强制不安装 + 循环 Toast 提醒用户更新：
 * 1. **游戏版本不匹配**（同步本地判定）：目标游戏不是 8.1.0 Release (200155)。
 *    native hook 的 IL2CPP 偏移按 8.1.0 硬编码，错版本上安装 = 开屏闪退
 *   （1.0.3 开 8.0.4 / 1.0.2 开 8.0.6 实测），因此此判定**无 fail-open**——
 *    不匹配即终局，永不放行任何 hook。
 * 2. **模块不是最新版**（缓存秒判 + 后台网络检查）：模块 versionCode 落后
 *    最新 Release。沿用原有判定链，离线/检查失败 fail-open 不激活
 *   （宁可放过也不误伤离线的最新版用户）。
 *
 * ⚠️ 判定时机红线（用户定案 2026-09-09）：门控判定必须**先于任何 hook 安装**，
 * 不允许任何 hook「先生效零点几秒再停」。**确认游戏/模块版本之前完全零 Hook**：
 * [isVerdictDone] 只在「游戏版本已确认 + 模块判定已出结果」后置位——游戏版本
 * 判定需要 Context（读 PackageManager），context 为 null 时版本未确认，hook
 * 安装路径一律等待（调用方主线程 200ms 轮询重试，**绝不阻塞主线程**，阻塞会
 * ANR）。宁可不装 hook，也不在版本未确认时抢跑。
 *
 * Toast 循环：主线程 Handler 每 2.5s 弹一次 LENGTH_SHORT（约 2s），视觉上连续
 * 不断。文案按当前命中组合动态取：双失配 / 仅游戏版本 / 仅模块过期 / 仅未登录
 * 四种（更新失配优先于登录——用户定案 2026-09-10：有更新提示就提示更新）。
 * 激活幂等（AtomicBoolean compareAndSet），重复调用 evaluate 不会重复起循环。
 *
 * 3. **未登录围场**（2026-09-10 扩展，见 [evaluateLoginGate]）：游戏进程本地
 *    三级回落读不到围场 token = 未登录 → 零 hook + 循环 Toast。**判定全程无
 *    网络**（本地文件 / daemon Remote Preferences / ConfigProvider 都是本地读）
 *   ——断网不误伤已有登录态。优先级低于前两种失配：任一更新失配激活时本判定
 *    直接跳过（hook 反正全禁，Toast 只显示更新文案）。判定失败按未登录处理
 *   （fail-closed，门控语义 = 无本地登录态不许用）。
 *   反之放行时分两态（2026-09-10，见 [announcePaddockConnection]）：fetchMe 通
 *   → 问候 Toast（欢迎 x 号车手 xxx）；连不上但本地有登录态 → 上传风险提示 Toast。
 *   两态都放行模块功能，仅提示文案不同。
 *
 * ⚠️ 仅限游戏进程调用 [evaluate]/[evaluateLoginGate]/激活路径（日志走
 * AlaMobileModule.logX）；模块进程只准调用 [recordLatestVersionCode]
 * （libxposed-api 是 compileOnly，模块进程引 Xposed 类即 NoClassDefFoundError）。
 */
object ForceUpdateGate {

    private const val TAG = "ForceUpdateGate"

    private const val TOAST_TEXT_NOT_LOGIN =
        "您尚未登录围场，模块功能将不会生效，请返回 Ala Mobile Tool 登录后彻底关闭并重启游戏！"
    /** 门控拦截后在信箱检测到有效登录态：明确引导用户重启游戏，而非继续误以为“重登还是不行”。 */
    private const val TOAST_TEXT_LOGIN_RESTART =
        "已检测到围场登录态，请彻底关闭并重启 Ala Mobile Pro 使模块生效！"
    /** 已登录但服务端不可达/凭据失效：放行模块，仅提示成绩上传风险。 */
    private const val TOAST_TEXT_OFFLINE =
        "网络连接异常，成绩上传可能会失败，未上传的成绩将会保存在本地，连接成功后自动补传"
    private const val TOAST_INTERVAL_MS = 2500L

    /** 游戏版本失配细分类型，与概览页 ActivationCard 状态保持同源。 */
    internal enum class GameMismatchKind {
        NONE,
        ENGINE,
        GAME_OUTDATED,
        GAME_NEWER,
    }

    /** scope 内的游戏包名（与 VersionGate.SUPPORTED_PACKAGES 一致）。 */
    private const val GAME_PKG_COEX = "com.Takotsubo.AlamobileFormula"

    /** 游戏版本不匹配（同步本地判定，终局无 fail-open）。 */
    private val gameMismatch = AtomicBoolean(false)

    /** 游戏版本失配的具体原因（引擎版本不符 / Fix 过旧 / Fix 较新）。 */
    private val gameMismatchKind =
        java.util.concurrent.atomic.AtomicReference(GameMismatchKind.NONE)

    /** 本进程当前已安装的游戏版本名（如 "8.1.0 Fix 6"），用于 Toast 明确对比当前版本与要求版本。 */
    private val installedGameVer =
        java.util.concurrent.atomic.AtomicReference<String?>(null)

    /** 已知最新模块版本名（来自公网 Release 或由 latestKnownVersionCode 反推，如 "1.0.7 Fix 1"）。 */
    private val latestModuleVer =
        java.util.concurrent.atomic.AtomicReference<String?>(null)

    /** 游戏版本已确认匹配（≠ 不匹配）：verdict 放行的前置条件之一。 */
    private val gameVersionVerified = AtomicBoolean(false)

    /** 模块落后最新 Release（缓存秒判或后台网络检查命中）。 */
    private val moduleOutdated = AtomicBoolean(false)

    /**
     * 未登录围场（2026-09-10 扩展）。激活前提：前两种更新失配都不在
     * （更新优先于登录），且三级回落读不到本地 token。判定无网络。
     */
    private val notLoggedIn = AtomicBoolean(false)

    /** 仅未登录门控激活后，后台信箱轮询检测到用户已在模块 App 完成登录（需彻底重启游戏生效）。 */
    private val loginDetectedAfterGate = AtomicBoolean(false)
    private val loginRecheckInFlight = AtomicBoolean(false)

    /**
     * 内置 NPatch 框架门控激活（2026-12-02 单轨化，2026-12-20 彻底废除 LSPosed）：
     *
     * 命中条件见 [tools.alamobile.mod.util.evaluateNPatchGate]：
     * - 仅内置定制 NPatch（携带 `PROP_BUILTIN_EXTERNAL`）且 `frameworkVersionCode == 875` 放行；
     * - 外部 LSPosed / Vector / 非主进程（含 `:npatch_splash`）已在 `AlaMobileModule` 入口静默丢弃；
     * - 本门控仅面向内置免配置包版本不匹配，或旧非内置共存版宿主。
     */
    private val npatchMismatch = AtomicBoolean(false)

    /** NPatch 门控已判定过（幂等闸门，避免 200ms 轮询重推时重复查 PackageManager）。 */
    private val npatchChecked = AtomicBoolean(false)

    private val toastLoopStarted = AtomicBoolean(false)
    private val bgCheckStarted = AtomicBoolean(false)
    private val loginEvalStarted = AtomicBoolean(false)

    /** 判定状态变更瞬时唤醒监听（替代 200ms 轮询空等，缩短早期 hook 安装窗口）。 */
    private val verdictListeners = java.util.concurrent.CopyOnWriteArrayList<Runnable>()

    fun addVerdictListener(listener: Runnable) {
        verdictListeners.addIfAbsent(listener)
    }

    fun removeVerdictListener(listener: Runnable) {
        verdictListeners.remove(listener)
    }

    private fun notifyVerdictListeners() {
        val mainHandler = Handler(Looper.getMainLooper())
        for (listener in verdictListeners) {
            mainHandler.postAtFrontOfQueue(listener)
        }
    }

    /** 登录门控判定完成（本地 Provider/信箱查询出结果，或前序本地门控已终局拦截）。 */
    private val loginVerdictDone = AtomicBoolean(false)

    /**
     * 判定完成信号：纯本地同步门控（游戏版本 + 内置 NPatch + 模块已知过期缓存）完成，
     * 或登录门控出结果后置位。公网模块更新检查改在纯后台异步执行，不再阻塞开屏 hook 窗口；
     * 若后台命中过期则立即写缓存、弹提示并调用 [revokeActiveFeatures] 停用已激活功能。
     */
    private val verdictDone = AtomicBoolean(false)

    /**
     * 门控是否已激活（任一失配命中；激活后游戏进程所有 hook 安装路径必须跳过）。
     * 未登录激活路径把 verdictDone 一并置位——对 hook 安装路径而言「已判定」即可，
     * 两条路径都不该装 hook。
     */
    val isActive: Boolean
        get() = gameMismatch.get() || npatchMismatch.get() ||
            moduleOutdated.get() || notLoggedIn.get()

    /**
     * 判定是否已完成（游戏版本确认 + 模块判定出结果，或 fail-open 放行）。
     * hook 安装路径的守门条件：verdictDone==false 时不装任何 hook。
     */
    val isVerdictDone: Boolean get() = verdictDone.get()

    /**
     * 记录「已知最新 versionCode」缓存。模块 App 与游戏进程检查更新成功后都调。
     *
     * 除写入当前进程私有 `update_prefs` 外，还会同步写入跨包信箱 `update_latest.json`
     *（`/sdcard/Android/media/com.Takotsubo.AlamobileFormula/update_latest.json`）：
     * 两进程的 `SharedPreferences` 彼此隔离，经信箱桥接后模块 App 检出新版本即可让
     * 游戏进程冷启 0ms 秒判，不再等到后台公网检查回来才停用功能。
     *
     * ⚠️ 模块进程也会调用本方法，内部严禁引用 Xposed 类（日志一律走 [tools.alamobile.mod.util.Logger]）。
     */
    fun recordLatestVersionCode(
        context: Context,
        code: Int,
        versionName: String? = null,
    ) {
        if (code <= 0) return
        UpdatePreferences.setLatestKnownVersionCode(context, code)
        val normalizedName = normalizeVersionName(versionName)
        val writeMailbox = {
            syncLatestToMailbox(code, normalizedName)
        }
        val onMainThread = try {
            Looper.myLooper() == Looper.getMainLooper()
        } catch (_: Throwable) {
            false
        }
        if (onMainThread) {
            Thread(writeMailbox, "AlaLatestVerMailbox").apply {
                isDaemon = true
                start()
            }
        } else {
            writeMailbox()
        }
    }

    /** 跨进程版本缓存载体（来自 `update_latest.json`）。 */
    internal data class CachedLatestVersion(
        val versionCode: Int,
        val versionName: String?,
    )

    internal fun serializeLatestVersionJson(code: Int, versionName: String?): String {
        val obj = org.json.JSONObject()
        obj.put("latest_version_code", code)
        if (!versionName.isNullOrBlank()) {
            obj.put("latest_version_name", versionName)
        }
        return obj.toString()
    }

    internal fun parseLatestVersionJson(rawJson: String): CachedLatestVersion? = try {
        val obj = org.json.JSONObject(rawJson)
        val code = obj.optInt("latest_version_code", 0)
        if (code <= 0) {
            null
        } else {
            val name = if (obj.isNull("latest_version_name")) {
                null
            } else {
                obj.optString("latest_version_name", "").trim().takeIf { it.isNotEmpty() }
            }
            CachedLatestVersion(code, name)
        }
    } catch (_: Throwable) {
        null
    }

    private fun normalizeVersionName(raw: String?): String? =
        raw?.removePrefix("v")?.removePrefix("V")?.trim()?.takeIf { it.isNotEmpty() }

    private fun readLatestFromMailbox(): CachedLatestVersion? {
        val raw = tools.alamobile.mod.config.CrossPkgMailbox.read(
            GAME_PKG_COEX,
            tools.alamobile.mod.config.CrossPkgMailbox.UPDATE_LATEST_FILE
        ) ?: return null
        return parseLatestVersionJson(raw)
    }

    private fun syncLatestToMailbox(code: Int, versionName: String?) {
        try {
            val existing = readLatestFromMailbox()
            if (existing != null && existing.versionCode > code) return
            if (existing != null && existing.versionCode == code &&
                (!existing.versionName.isNullOrBlank() || versionName.isNullOrBlank())
            ) {
                return
            }
            val effectiveName = versionName ?: UpdateChecker.formatVersionCode(code)
            val payload = serializeLatestVersionJson(code, effectiveName)
            tools.alamobile.mod.config.CrossPkgMailbox.writeAtomic(
                GAME_PKG_COEX,
                tools.alamobile.mod.config.CrossPkgMailbox.UPDATE_LATEST_FILE,
                payload
            )
        } catch (e: Throwable) {
            tools.alamobile.mod.util.Logger.w(TAG, "syncLatestToMailbox failed: ${e.message}")
        }
    }

    /**
     * 游戏进程启动时评估门控。context 为 null 时直接返回（版本未确认 → verdict
     * 不放行，hook 路径继续等待），由调用方拿到 context 后重推。
     * 幂等：重复调用只起一次后台检查、只激活一次。
     *
     * 框架参数默认回落到进程级 property，调用方（`AlaMobileModule`）应传入本实例
     * 自己的框架字段，防止外部框架污染共享 property。
     */
    fun evaluate(
        context: Context?,
        frameworkName: String? = tools.alamobile.mod.util.currentFrameworkName(),
        frameworkCode: Long = tools.alamobile.mod.util.currentFrameworkVersionCode(),
        frameworkProps: Long = tools.alamobile.mod.util.currentFrameworkProperties(),
    ) {
        if (context == null) return

        // ⓪ 进程 + 包名双保险：仅对游戏主进程 `com.Takotsubo.AlamobileFormula` 生效，
        //    排除 `:npatch_splash` 等子进程以及非游戏包进程，避免空壳子进程误弹 Toast 循环。
        val proc = tools.alamobile.mod.util.currentProcessName()
        if (proc != null && !tools.alamobile.mod.util.isGameMainProcess(proc)) {
            return
        }
        val pkg = context.packageName
        if (pkg != GAME_PKG_COEX) {
            gameVersionVerified.set(true)
            notLoggedIn.set(true)  // 登录门控同样只在游戏进程评估
            loginVerdictDone.set(true)
            verdictDone.set(true)
            notifyVerdictListeners()
            return
        }

        // 记录当前游戏 versionName，用于后续任何门控 Toast 直接标出"当前 xxx"，避免用户误以为版本一致
        if (installedGameVer.get() == null) {
            tools.alamobile.mod.util.installedVersionName(context)?.let {
                installedGameVer.compareAndSet(null, it)
            }
        }

        // ① 游戏版本门控：同步本地判定，一次定案。不匹配 → 终局激活（零 hook +
        //    toast），无需网络判定，verdict 立即放行（放行的意义只是让 hook 路径
        //    走到 isActive 检查然后 return，不会装任何 hook）。
        if (!gameVersionVerified.get() && !gameMismatch.get()) {
            if (isSupportedVersion(context)) {
                gameVersionVerified.set(true)
                AlaMobileModule.logX(
                    android.util.Log.INFO, TAG,
                    "game version verified ok (8.1.1/200156), installed=${installedVersionDescription(context)}"
                )
            } else {
                gameMismatch.set(true)
                val mismatchKind = classifyGameMismatch(context)
                gameMismatchKind.set(mismatchKind)
                // 更新优先于登录：版本失配命中后登录门控退出竞争。
                notLoggedIn.set(true)
                AlaMobileModule.logX(
                    android.util.Log.WARN, TAG,
                    "game version MISMATCH → zero hooks (offset crash guard), " +
                        "installed=${installedVersionDescription(context)}, " +
                        "kind=$mismatchKind, toast loop started"
                )
                startToastLoop(context)
                loginVerdictDone.set(true)
                verdictDone.set(true)
                notifyVerdictListeners()
                return
            }
        }
        if (gameMismatch.get()) {
            loginVerdictDone.set(true)
            verdictDone.set(true)
            notifyVerdictListeners()
            return
        }

        // ①b 内置 NPatch 框架门控（2026-12-02 单轨化）：必须是定制内置 NPatch 875，
        //     且携带 PROP_BUILTIN_EXTERNAL 标记。非配套包一律拦截 + 提示更新共存版。
        if (!npatchChecked.compareAndSet(false, true)) {
            if (npatchMismatch.get()) {
                loginVerdictDone.set(true)
                verdictDone.set(true)
                notifyVerdictListeners()
                return
            }
        } else {
            when (val verdict = tools.alamobile.mod.util.evaluateNPatchGate(
                context = context,
                frameworkName = frameworkName,
                frameworkCode = frameworkCode,
                frameworkProps = frameworkProps,
            )) {
                is tools.alamobile.mod.util.NPatchVerdict.VersionMismatch -> {
                    npatchMismatch.set(true)
                    notLoggedIn.set(true)
                    AlaMobileModule.logX(
                        android.util.Log.WARN, TAG,
                        "Builtin NPatch framework MISMATCH → zero hooks, " +
                            "kind=${verdict.frameworkKind}, " +
                            "framework=${verdict.frameworkCode}, " +
                            "builtin=${verdict.isBuiltinExternal}, " +
                            "required=${tools.alamobile.mod.util.SUPPORTED_NPATCH_VERSION_CODE}, " +
                            "toast loop started"
                    )
                    startToastLoop(context)
                    loginVerdictDone.set(true)
                    verdictDone.set(true)
                    notifyVerdictListeners()
                    return
                }
                tools.alamobile.mod.util.NPatchVerdict.Pass -> {
                    AlaMobileModule.logX(
                        android.util.Log.INFO, TAG,
                        "npatch gate pass: ${tools.alamobile.mod.util.formatFrameworkSummary(frameworkName, frameworkCode, frameworkProps)}"
                    )
                }
            }
        }

        // ② 模块落后门控：本地缓存同步秒判 + 公网更新检查纯后台异步。
        //    2026-12-21 修复：Fix 5 提速后 IntroLogoManager.Start() 在 ~630ms 即触发，
        //    阻塞等公网 api.github.com（430–1500ms）会导致 initIntro 必漏 Start() 从而掉 V10。
        //    因此本地三关（游戏版本 / NPatch / 已知过期缓存）全部通过后立即置 verdictDone=true
        //    进入本地登录门控；公网检查在后台静默执行，若查出过期立即写缓存、弹提示并实时停用功能。
        val current = tools.alamobile.mod.BuildConfig.VERSION_CODE
        if (!moduleOutdated.get()) {
            val localCached = UpdatePreferences.getLatestKnownVersionCode(context)
            val mailboxCached = readLatestFromMailbox()
            val mailboxCode = mailboxCached?.versionCode ?: 0
            val cached = maxOf(localCached, mailboxCode)
            if (mailboxCode > localCached) {
                UpdatePreferences.setLatestKnownVersionCode(context, mailboxCode)
            }
            if (cached > current) {
                val resolvedName = mailboxCached
                    ?.takeIf { it.versionCode == cached }
                    ?.versionName
                    ?: UpdateChecker.formatVersionCode(cached)
                resolvedName?.let { latestModuleVer.compareAndSet(null, it) }
                val source = if (mailboxCode >= localCached && mailboxCode > current) "mailbox" else "local_prefs"
                AlaMobileModule.logX(
                    android.util.Log.WARN, TAG,
                    "cached latest version hit ($source): cached=$cached ($resolvedName) > current=$current → zero hooks"
                )
                activateModuleOutdated(context)
                return
            }
        }
        if (moduleOutdated.get()) {
            loginVerdictDone.set(true)
            verdictDone.set(true)
            notifyVerdictListeners()
            return
        }
        if (verdictDone.compareAndSet(false, true)) {
            notifyVerdictListeners()
        }
        if (!bgCheckStarted.compareAndSet(false, true)) return
        startBackgroundCheck(context)
    }

    /**
     * 未登录围场门控公共入口（2026-09-10）：由调用方（AlaMobileModule 的
     * remoteTokenReader 注入点之后、15s 主路径之前）显式调用一次。不挂在
     * [evaluate] 内部——② 的后台网络检查在途时（verdictDone 未置位）登录门控
     * 若已激活，会跟模块过期 Toast 打架（更新优先于登录）；等检查出结果后再
     * 评估，两种失配都不在才轮到登录门控。
     *
     * 未登录门控判定：读不到本地登录态 = 未登录 → 零 hook + 循环 Toast。
     *
     * ⚠️ 判定走 [PaddockClient.queryLoginStateFromModule]（ConfigProvider →
     * 模块进程 auth 文件），**不走 hasToken()**——后者可能拿到 daemon remote
     * prefs 的残留值（实测 put/remove 都不落盘，退出登录清不掉），残留 token
     * 会造成"模块已退出登录、游戏仍放行"的分裂（2026-09-10 两轮实机实证）。
     *
     * ConfigProvider 是阻塞 IPC，判定丢后台线程跑（不阻塞主线程——ANR 红线）。
     * ⚠️ 抢跑教训（2026-09-10 12:28 实测）：查询在途时 verdictDone 未置位——
     * hook 安装路径（BillingHook 轮询 / doPackageReadyDeferred / 15s 主路径）
     * 全部依赖 verdictDone/isActive 守门，自然等到查询出结果，**无抢跑窗口**。
     * 但 early unlock 路径在 doPackageReadyDeferred 里位于 evaluateLoginGate
     * 调用**之后**、同一主线程消息内同步执行——它检查 isActive 时查询还在途
     * （notLoggedIn 未置位）→ 抢跑装上 hook（实测 Successfully hooked 出现
     * 在 ACTIVATED 之前 24ms）。修复：发起查询时**先置 verdictDone=false 并
     * 由 early unlock 路径自查 loginVerdict**——见 [isLoginVerdictDone]，
     * 未出结果时 early unlock 路径必须 return 等待重推。
     */
    fun evaluateLoginGate(context: Context?) {
        if (context == null) return
        if (gameMismatch.get() || npatchMismatch.get() || moduleOutdated.get()) {
            return  // 更新优先于登录
        }
        if (notLoggedIn.get()) {
            verdictDone.set(true)
            return
        }
        // ⚠️ 短路教训（2026-09-10 12:34 实测）：此处**禁止**用 loginVerdictDone
        // 初始值 true 做 early return——那会让本函数整个变 no-op，查询永不发起、
        // 门控永不激活，而 early unlock 的 isLoginVerdictDone 检查看到初始 true
        // 直接放行（hook 抢跑）。判定"未出结果"的唯一权威是 loginEvalStarted：
        // CAS 成功 = 第一次进入 = 发起查询；CAS 失败 = 查询已在途/已完成，重入无害。
        if (loginEvalStarted.compareAndSet(false, true)) {
            // 发起查询前把两个 verdict 标志拉回 false：本函数在 ② 的 fail-open
            // 置 verdictDone 后才调用，early unlock 路径靠 isLoginVerdictDone
            // 守门——查询在途时两个标志都是 false，守门路径统一等待重推。
            verdictDone.set(false)
            loginVerdictDone.set(false)
            Thread {
                val loggedIn = try {
                    PaddockClient.queryLoginStateFromModule()
                } catch (e: Throwable) {
                    AlaMobileModule.logX(
                        android.util.Log.WARN, TAG,
                        "login gate query failed (fail-closed): ${e.message}"
                    )
                    false
                }
                Handler(Looper.getMainLooper()).post {
                    loginVerdictDone.set(true)
                    if (loggedIn) {
                        AlaMobileModule.logX(
                            android.util.Log.INFO, TAG,
                            "paddock login verified via ConfigProvider (local auth file) → gate pass"
                        )
                        verdictDone.set(true)
                        notifyVerdictListeners()
                        // 放行后独立跑一次连通性问候(fetchMe 带网络,最长 ~18s)。
                        // ⚠️ 必须在 verdictDone 置位**之后**异步发起:early unlock
                        // 路径等 loginVerdictDone,BillingManager.Awake(≈2s)窗口
                        // 若被 fetchMe 的 connect/read 超时拖住就会错过 → 解锁失败。
                        announcePaddockConnection(context)
                    } else {
                        evaluateLogin(context)
                        notifyVerdictListeners()
                    }
                }
            }.start()
        }
        // CAS 失败（查询已在途/已完成）时什么都不做——与旧逻辑一致，真正的
        // 守门在 doPackageReadyDeferred 的 verdictDone/isLoginVerdictDone 轮询里。
    }

    /**
     * 登录门控判定是否出结果（early unlock 路径的额外守门条件）。
     * verdictDone 只反映 ①② 更新失配判定；登录判定（Provider IPC）更慢，
     * early unlock 在两者都完成前不得装 hook。
     */
    val isLoginVerdictDone: Boolean get() = loginVerdictDone.get()

    /**
     * 未登录激活（[evaluateLoginGate] 的 Provider 查询返回 false 后走到这里）：
     * 立标记 + 起 toast 循环。仅主线程调用。
     */
    private fun evaluateLogin(context: Context) {
        if (notLoggedIn.get()) {
            verdictDone.set(true)
            return
        }
        if (!notLoggedIn.compareAndSet(false, true)) {
            verdictDone.set(true)
            return
        }
        AlaMobileModule.logX(
            android.util.Log.WARN, TAG,
            "ACTIVATED (not logged in to paddock): all Java/Native hooks disabled, toast loop started"
        )
        startToastLoop(context)
        verdictDone.set(true)
    }

    /**
     * 登录门控**放行后**的一次性连通性问候 Toast(2026-09-10):
     * - [PaddockClient.fetchMe] 成功 → 已成功连接到围场,欢迎 x 号车手 xxx!
     * - 失败(断网/弱网/HTTP 非 200/token 失效)→ [TOAST_TEXT_OFFLINE],提示成绩
     *   上传风险 + 本地暂存 + 自动补传
     * 两种情况都**不影响放行**:本地登录态已由 [evaluateLoginGate] 确认,模块功能
     * 照常生效。纯提示,任何异常静默吞掉。
     *
     * ⚠️ 独立后台线程跑,绝不阻塞 [verdictDone](见调用点注释);Toast 回主线程弹。
     * 每进程仅调用一次(evaluateLoginGate 由 loginEvalStarted CAS 保证唯一)。
     */
    private fun announcePaddockConnection(context: Context) {
        Thread {
            val msg = try {
                val me = PaddockClient.fetchMe()
                if (me.ok) {
                    if (me.username.isNotBlank()) {
                        "已成功连接到围场，欢迎 ${me.regSeq} 号车手 ${me.username}！"
                    } else {
                        "已成功连接到围场！"
                    }
                } else {
                    TOAST_TEXT_OFFLINE
                }
            } catch (e: Throwable) {
                AlaMobileModule.logX(
                    android.util.Log.WARN, TAG,
                    "startup greeting fetchMe failed: ${e.message}"
                )
                TOAST_TEXT_OFFLINE
            }
            AlaMobileModule.logX(android.util.Log.INFO, TAG, "paddock startup greeting: $msg")
            Handler(Looper.getMainLooper()).post {
                try {
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                } catch (_: Throwable) {
                }
            }
        }.start()
    }

    /**
     * 模块过期后台网络检查（纯后台异步，不阻塞开屏启动）：
     * 若查出最新 Release versionCode > current，立即写缓存（下次冷启本地 0ms 零 hook 拦截）、
     * 弹循环提示，并实时停用本次启动已生效的悬浮窗/音视频/native 功能开关。
     * 注意：不修改未过期时的 [verdictDone]/[loginVerdictDone]，避免干扰本地登录门控状态。
     */
    private fun startBackgroundCheck(context: Context) {
        val current = tools.alamobile.mod.BuildConfig.VERSION_CODE
        Thread({
            try {
                // runBlocking 在专用后台线程：包 15s 超时，网络检查失败/超时 fail-open 不激活。
                val result = runBlocking {
                    withTimeoutOrNull(15_000L) {
                        UpdateChecker.checkLatest(UpdatePreferences.getChannel(context))
                    }
                }
                when (result) {
                    is UpdateCheckResult.HasUpdate -> {
                        val info = result.info
                        val latest = info.latestVersionCode
                        val resolvedName = normalizeVersionName(info.latestVersionName)
                            ?: latest?.let { UpdateChecker.formatVersionCode(it) }
                        val outdated = latest != null && latest > current
                        AlaMobileModule.logX(
                            android.util.Log.INFO, TAG,
                            "background check: tag=${info.tagName} latest=$latest ($resolvedName) current=$current outdated=$outdated"
                        )
                        if (latest != null) {
                            recordLatestVersionCode(context, latest, resolvedName)
                            if (outdated && !moduleOutdated.get()) {
                                if (resolvedName != null) {
                                    latestModuleVer.set(resolvedName)
                                }
                                AlaMobileModule.logX(
                                    android.util.Log.WARN, TAG,
                                    "background check: latest=$latest ($resolvedName) > current=$current, activating & revoking features"
                                )
                                activateModuleOutdated(context)
                            }
                        }
                    }
                    is UpdateCheckResult.NoUpdate -> {
                        AlaMobileModule.logX(
                            android.util.Log.INFO, TAG,
                            "background check: NoUpdate (current=$current)"
                        )
                    }
                    is UpdateCheckResult.Failed, null -> {
                        AlaMobileModule.logX(
                            android.util.Log.WARN, TAG,
                            "background check: failed/timeout (fail-open, current=$current)"
                        )
                    }
                }
            } catch (e: Throwable) {
                AlaMobileModule.logX(
                    android.util.Log.WARN, TAG,
                    "background check failed (fail-open): ${e.message}"
                )
            }
        }, "AlaUpdateGateCheck").apply {
            isDaemon = true
            start()
        }
    }

    /** 模块过期激活：立标记 + 实时停用已激活功能 + 起 toast 循环。幂等。 */
    private fun activateModuleOutdated(context: Context) {
        if (!moduleOutdated.compareAndSet(false, true)) return
        // 更新优先于登录：模块过期命中后登录门控退出竞争（isActive 已含
        // moduleOutdated，hook 反正全禁，Toast 只显示更新文案不叠加）。
        notLoggedIn.set(true)
        loginVerdictDone.set(true)
        verdictDone.set(true)
        AlaMobileModule.logX(
            android.util.Log.WARN, TAG,
            "ACTIVATED (module outdated): all Java/Native hooks disabled, revoking active features"
        )
        notifyVerdictListeners()
        revokeActiveFeatures()
        startToastLoop(context)
    }

    /**
     * 后台公网检查命中模块过期时的即时收口：撤除已挂悬浮窗、停止音视频与围场上传、
     * 并将全部 native 运行时功能开关切回关闭/游戏默认态。
     */
    private fun revokeActiveFeatures() {
        Handler(Looper.getMainLooper()).post {
            try { tools.alamobile.mod.overlay.OverlayManager.dismissAll() } catch (_: Throwable) {}
            try {
                tools.alamobile.mod.IntroSoundPlayer.setEnabled(false)
                tools.alamobile.mod.IntroSoundPlayer.stop()
            } catch (_: Throwable) {}
            try { tools.alamobile.mod.MusicPlayer.setEnabled(false) } catch (_: Throwable) {}
            try { tools.alamobile.mod.PaddockUploader.stop() } catch (_: Throwable) {}
            if (tools.alamobile.mod.NativeBridge.isAvailable) {
                try { tools.alamobile.mod.NativeBridge.setDRSActiveSafe(false) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setOvertakeLatchSafe(false) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setProtectNextLapSafe(false) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setTrackLimitsActiveSafe(false) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setPauseMenuActiveSafe(false) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setUnlockSteerAngleSafe(false) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setForce120FpsSafe(false) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setTcAbs(true, true) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setTcParams(false, 1.0f, 0f, 0f) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setAbsParams(false, 1.0f, -1.0f, 1.0f) } catch (_: Throwable) {}
                try {
                    tools.alamobile.mod.NativeBridge.setSlipFeedbackParams(
                        false,
                        tools.alamobile.mod.config.ModConfig.SLIP_FEEDBACK_FULL_Z
                    )
                } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setKerbHapticEnabled(false) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setHidePedalsEnabled(false) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setMusicReplace(false) } catch (_: Throwable) {}
                try { tools.alamobile.mod.NativeBridge.setV10Sound(false) } catch (_: Throwable) {}
            }
        }
    }

    /** 起 Toast 循环（单实例）：每轮按当前命中组合动态取文案——模块过期可能
     *  晚于游戏版本失判定案（后台网络检查回来才命中），文案随之升级为双失配；
     *  纯未登录门控期间每轮轻量异步探查跨包信箱，若检测到用户刚完成登录则切换为重启提示。 */
    private fun startToastLoop(context: Context) {
        if (!toastLoopStarted.compareAndSet(false, true)) return
        val handler = Handler(Looper.getMainLooper())
        val toastLoop = object : Runnable {
            override fun run() {
                if (isPureLoginGateActive() && !loginDetectedAfterGate.get()) {
                    probeLoginMailboxAsync()
                }
                try {
                    Toast.makeText(context, currentToastText(), Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                }
                handler.postDelayed(this, TOAST_INTERVAL_MS)
            }
        }
        handler.post(toastLoop)
    }

    private fun isPureLoginGateActive(): Boolean =
        notLoggedIn.get() && !gameMismatch.get() && !npatchMismatch.get() && !moduleOutdated.get()

    /**
     * 轻量异步重探跨包信箱 `paddock_auth.json`（只读游戏自身 media 目录，不发 ConfigProvider IPC，
     * 避免在华为等限制后台拉起 Provider 的 ROM 上反复刷 `Unknown authority`）。
     * 一旦检测到非空 token 即置 [loginDetectedAfterGate]，把 Toast 文案切换为引导彻底重启游戏。
     */
    private fun probeLoginMailboxAsync() {
        if (!loginRecheckInFlight.compareAndSet(false, true)) return
        Thread({
            try {
                val raw = tools.alamobile.mod.config.CrossPkgMailbox.read(
                    GAME_PKG_COEX,
                    tools.alamobile.mod.config.CrossPkgMailbox.AUTH_FILE
                )
                if (raw != null && hasValidMailboxToken(raw)) {
                    if (loginDetectedAfterGate.compareAndSet(false, true)) {
                        AlaMobileModule.logX(
                            android.util.Log.INFO, TAG,
                            "paddock login detected in mailbox after gate lock → switching toast to restart prompt"
                        )
                    }
                }
            } catch (_: Throwable) {
            } finally {
                loginRecheckInFlight.set(false)
            }
        }, "AlaLoginMailboxProbe").apply {
            isDaemon = true
            start()
        }
    }

    /** 校验信箱 JSON 中 `token` 字段为非空且非 JSON null。 */
    internal fun hasValidMailboxToken(rawJson: String): Boolean = try {
        val obj = org.json.JSONObject(rawJson)
        !obj.isNull("token") && obj.optString("token", "").isNotBlank()
    } catch (_: Throwable) {
        false
    }

    private fun currentToastText(): String = buildToastText(
        gameMismatch = gameMismatch.get(),
        gameMismatchKind = gameMismatchKind.get(),
        npatchMismatch = npatchMismatch.get(),
        moduleOutdated = moduleOutdated.get(),
        notLoggedIn = notLoggedIn.get(),
        loginDetectedAfterGate = loginDetectedAfterGate.get(),
        installedGameVersion = installedGameVer.get(),
        expectedGameVersion = tools.alamobile.mod.util.SUPPORTED_GAME_DISPLAY_VERSION,
        expectedFixReminder = tools.alamobile.mod.util.SUPPORTED_GAME_FIX_REMINDER,
        currentModuleVersion = tools.alamobile.mod.BuildConfig.VERSION_NAME,
        latestModuleVersion = latestModuleVer.get(),
    )

    /**
     * 纯函数构造门控 Toast 文案：
     * - 所有下载引导均明确写「QQ 群文件」，不简写为「QQ 群」；
     * - 明确列出当前已装版本与目标版本（含 Fix 后缀）并提醒看清 Fix 版本号，避免用户误判大版本一致。
     */
    internal fun buildToastText(
        gameMismatch: Boolean,
        gameMismatchKind: GameMismatchKind,
        npatchMismatch: Boolean,
        moduleOutdated: Boolean,
        notLoggedIn: Boolean,
        loginDetectedAfterGate: Boolean,
        installedGameVersion: String?,
        expectedGameVersion: String,
        expectedFixReminder: String,
        currentModuleVersion: String,
        latestModuleVersion: String?,
    ): String {
        val curGame = installedGameVersion?.trim()?.takeIf { it.isNotEmpty() }
        val targetModule = latestModuleVersion?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "Ala Mobile Tool $it" }
            ?: "最新 Ala Mobile Tool"
        val moduleToast =
            "模块已更新，当前 Ala Mobile Tool $currentModuleVersion 功能失效，请到 Ala Mobile Tool、GitHub 或 QQ 群文件下载 $targetModule（注意看清 Fix 版本号）！"
        val gameNewerToast = if (curGame != null) {
            "当前游戏版本 $curGame 较新，当前模块为 $currentModuleVersion，功能失效，请到 QQ 群文件下载 $targetModule（注意看清 Fix 版本号）！"
        } else {
            "当前 Ala Mobile Pro 版本较新，当前模块为 $currentModuleVersion，功能失效，请到 QQ 群文件下载 $targetModule（注意看清 Fix 版本号）！"
        }
        val bothToast = if (curGame != null) {
            "当前游戏版本 $curGame 与模块 $currentModuleVersion 不匹配，功能失效，请到 QQ 群文件下载最新 Ala Mobile Pro 和 $targetModule（注意看清 Fix 版本号）！"
        } else {
            "Ala Mobile Pro 与模块 $currentModuleVersion 不匹配，功能失效，请到 QQ 群文件下载最新 Ala Mobile Pro 和 $targetModule（注意看清 Fix 版本号）！"
        }
        val gameOutdatedToast = if (curGame != null) {
            "当前游戏版本 $curGame 过旧，功能失效，请到 QQ 群文件下载 Ala Mobile Pro $expectedGameVersion$expectedFixReminder！"
        } else {
            "Ala Mobile Pro 版本过旧，功能失效，请到 QQ 群文件下载 Ala Mobile Pro $expectedGameVersion$expectedFixReminder！"
        }
        val gameEngineToast = if (curGame != null) {
            "当前游戏版本 $curGame 未适配，功能失效，请到 QQ 群文件下载 Ala Mobile Pro $expectedGameVersion$expectedFixReminder！"
        } else {
            "Ala Mobile Pro 版本未适配，功能失效，请到 QQ 群文件下载 Ala Mobile Pro $expectedGameVersion$expectedFixReminder！"
        }
        val npatchToast = if (curGame != null) {
            "当前游戏版本 $curGame 框架不兼容，功能失效，请到 QQ 群文件下载 Ala Mobile Pro $expectedGameVersion$expectedFixReminder！"
        } else {
            "Ala Mobile Pro 框架不兼容，功能失效，请到 QQ 群文件下载 Ala Mobile Pro $expectedGameVersion$expectedFixReminder！"
        }

        return when {
            gameMismatch && moduleOutdated ->
                if (gameMismatchKind == GameMismatchKind.GAME_NEWER) gameNewerToast else bothToast
            gameMismatch && gameMismatchKind == GameMismatchKind.GAME_OUTDATED -> gameOutdatedToast
            gameMismatch && gameMismatchKind == GameMismatchKind.GAME_NEWER -> gameNewerToast
            gameMismatch -> gameEngineToast
            // 内置 NPatch 框架失配：包版本号匹配，但非配套内置 NPatch 875。
            npatchMismatch -> npatchToast
            moduleOutdated -> moduleToast
            notLoggedIn ->
                if (loginDetectedAfterGate) TOAST_TEXT_LOGIN_RESTART else TOAST_TEXT_NOT_LOGIN
            else -> moduleToast
        }
    }

    /**
     * 细分游戏版本失配原因（与 [tools.alamobile.mod.util.checkGameVersion] 同源）：
     * - Fix < SUPPORTED_COEX_FIX → GAME_OUTDATED（提示下载最新 Ala Mobile Pro）
     * - Fix > SUPPORTED_COEX_FIX → GAME_NEWER（提示更新 Ala Mobile Tool）
     * - 其余（引擎版本或 versionCode 不符）→ ENGINE
     */
    private fun classifyGameMismatch(context: Context): GameMismatchKind {
        return when (val status = tools.alamobile.mod.util.checkGameVersion(context, context.packageName)) {
            is tools.alamobile.mod.util.GameVersionStatus.OutdatedBuild -> {
                val fix = tools.alamobile.mod.util.parseGameVersionName(status.versionName)?.fix ?: 0
                if (fix < tools.alamobile.mod.util.SUPPORTED_COEX_FIX) {
                    GameMismatchKind.GAME_OUTDATED
                } else {
                    GameMismatchKind.GAME_NEWER
                }
            }
            else -> GameMismatchKind.ENGINE
        }
    }
}
