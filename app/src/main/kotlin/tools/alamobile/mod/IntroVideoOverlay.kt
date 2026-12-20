package tools.alamobile.mod

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import tools.alamobile.mod.util.Logger
import java.util.zip.ZipFile
import kotlin.math.roundToInt

/**
 * 硬件直出原生开屏视频播放器（SurfaceView + MediaCodec 直连 SurfaceFlinger 独立合成层）。
 *
 * 设计动机：
 * - Unity 内置 VideoPlayer 依赖 UnityMain 每帧渲染；0s 并行加载 220MB 离线 DLC + 车库场景会
 *   拉满 UnityMain，导致开屏 3D 旋转动画开头必现固定卡顿。
 * - 本播放器在独立硬件合成层（zOrderMediaOverlay）直接由高通/系统硬解输出到 SurfaceFlinger，
 *   0% UnityMain 占用、纯内存 ByteArray 数据源（0 磁盘 I/O 竞争），实现 0s 并行加载下开屏动画
 *   物理级零卡顿。
 * - 视频精确裁剪为 1920x768（屏幕上方 0%..71.1%，底部 60px 柔边融入纯白 #FFFFFF），严格停在
 *   Unity 原生 Loading... 进度条（73.5%）上方，完整透出下方加载条、免责声明与右下角转圈，
 *   且位于悬浮窗图标（ToolButtonView）之下绝不遮挡。
 */
class IntroVideoOverlay private constructor(private val context: Context) {

    companion object {
        private const val TAG = "AlaMobileTool"
        private const val ASSET_NAME = "new_anim_correct.mp4"
        private const val APK_ENTRY_PATH = "assets/new_anim_correct.mp4"
        private const val HOST_TAG = "ala_intro_video_host"
        private const val FADER_TAG = "ala_intro_full_fader"
        private const val BASE_VIDEO_W = 1920f
        private const val BASE_VIDEO_H = 1080f
        private const val CROP_VIDEO_H = 768f
        private const val FADE_TO_BLACK_MS = 160L
        private const val MENU_BUFFER_FLUSH_DELAY_MS = 150L
        private const val FADE_FROM_BLACK_MS = 220L
        private const val FADER_SAFETY_CLEAR_MS = 3_500L
        private const val SAFETY_DISMISS_MS = 15_000L

        @Volatile
        var instance: IntroVideoOverlay? = null
            private set

        fun init(context: Context) {
            if (instance != null) return
            instance = IntroVideoOverlay(context.applicationContext)
        }

        /** 触发原生硬件开屏视频播放（幂等，单次启动仅播放一次）。 */
        fun start() {
            instance?.requestStart()
        }

        /** 进入主界面瞬间调用：若全屏黑幕已就位则平滑淡出露出车库，否则立即撤屏。 */
        fun dismiss() {
            instance?.onEnterMainMenu()
        }

        /** 收到 Unity IntroLogoManager.Fade(0->1) 信号时启动单层全屏平滑淡黑转场。 */
        fun fadeOutAndDismiss() {
            instance?.startFullscreenFadeToBlack()
        }
    }

    private class ByteArrayMediaDataSource(private val data: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0 || position >= data.size) return -1
            val available = (data.size - position).toInt()
            val toRead = minOf(size, available)
            System.arraycopy(data, position.toInt(), buffer, offset, toRead)
            return toRead
        }

        override fun getSize(): Long = data.size.toLong()

        override fun close() {}
    }

    private val lock = Any()
    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var mp4Bytes: ByteArray? = null

    @Volatile
    private var loadDone = false

    @Volatile
    private var dismissed = false

    private var startRequested = false
    private var attached = false
    private var fadeToBlackStarted = false
    private var fadeFromBlackStarted = false
    private var mainMenuEntered = false
    private var blackHoldReady = false
    private var hostView: FrameLayout? = null
    private var whiteCover: View? = null
    private var fullBlackFader: View? = null
    private var mediaPlayer: MediaPlayer? = null
    private var attachAttempt = 0

    private val safetyDismissRunnable = Runnable {
        requestDismiss("safety-timeout")
    }
    private val faderSafetyClearRunnable = Runnable {
        revealMainMenuOrClear("fader-safety-timeout")
    }

    init {
        startAsyncLoad()
    }

    private fun startAsyncLoad() {
        Thread({
            val t0 = System.nanoTime()
            val bytes = loadMp4Bytes()
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            var shouldAttach = false
            synchronized(lock) {
                mp4Bytes = bytes
                loadDone = true
                shouldAttach = startRequested && !dismissed && !attached && bytes != null
            }
            if (bytes != null) {
                Logger.i(TAG, "IntroVideoOverlay: loaded $ASSET_NAME into RAM (${bytes.size}B in ${elapsedMs}ms)")
            } else {
                Logger.w(TAG, "IntroVideoOverlay: failed to load $ASSET_NAME")
            }
            if (shouldAttach) {
                handler.post { attachAndPlay() }
            }
        }, "AlaIntroVideoLoad").apply {
            priority = Thread.NORM_PRIORITY + 1
            isDaemon = true
            start()
        }
    }

    private fun loadMp4Bytes(): ByteArray? {
        try {
            return context.assets.open(ASSET_NAME).use { it.readBytes() }
        } catch (_: Throwable) {
        }
        val hostApk = context.applicationInfo?.sourceDir
        if (!hostApk.isNullOrBlank()) {
            try {
                ZipFile(hostApk).use { zip ->
                    val entry = zip.getEntry(APK_ENTRY_PATH) ?: return null
                    return zip.getInputStream(entry).use { it.readBytes() }
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun requestStart() {
        var readyToAttach = false
        synchronized(lock) {
            if (dismissed || startRequested) return
            startRequested = true
            readyToAttach = loadDone && mp4Bytes != null && !attached
        }
        if (readyToAttach) {
            handler.post { attachAndPlay() }
        }
    }

    private fun attachAndPlay() {
        if (dismissed || attached) return
        if (NativeBridge.isAvailable && NativeBridge.isInMainMenu()) {
            requestDismiss("already-in-menu")
            return
        }
        val data = mp4Bytes ?: return
        val activity = findCurrentActivity()
        val root = activity?.window?.decorView?.findViewById<ViewGroup>(android.R.id.content)
        if (root == null) {
            attachAttempt++
            if (attachAttempt < 30 && !dismissed) {
                handler.postDelayed({ attachAndPlay() }, 100L)
            }
            return
        }

        // 清理同 tag 残留
        root.findViewWithTag<View>(HOST_TAG)?.let { root.removeView(it) }

        val dm = context.resources.displayMetrics
        val rw = if (root.width > 0) root.width else dm.widthPixels
        val rh = if (root.height > 0) root.height else dm.heightPixels
        val screenW = maxOf(rw, rh)
        val screenH = minOf(rw, rh)
        val targetH = (screenH * (CROP_VIDEO_H / BASE_VIDEO_H)).roundToInt()
        val targetW = minOf(screenW, (screenH * (BASE_VIDEO_W / BASE_VIDEO_H)).roundToInt())

        val host = FrameLayout(activity).apply {
            tag = HOST_TAG
            isClickable = false
            isFocusable = false
            setBackgroundColor(Color.WHITE)
        }

        val surfaceView = SurfaceView(activity).apply {
            setZOrderMediaOverlay(true)
            isClickable = false
            isFocusable = false
        }

        val cover = View(activity).apply {
            setBackgroundColor(Color.WHITE)
            isClickable = false
            isFocusable = false
        }

        val fullChildLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        host.addView(surfaceView, fullChildLp)
        host.addView(cover, fullChildLp)

        val hostLp = FrameLayout.LayoutParams(targetW, targetH, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        // 插在 UnityPlayer 之上、ToolButtonView 之下：避免被 UnityPlayer 的 SurfaceView punch-hole 擦除，
        // 同时保证悬浮窗图标永远在开屏视频之上。
        root.addView(host, findInsertIndexBelowOverlays(root), hostLp)

        attached = true
        hostView = host
        whiteCover = cover
        handler.postDelayed(safetyDismissRunnable, SAFETY_DISMISS_MS)

        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (dismissed) return
                startMediaPlayer(holder, data)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                releaseMediaPlayer()
            }
        })
        Logger.i(TAG, "IntroVideoOverlay: attached SurfaceView ${targetW}x${targetH} (screen=${screenW}x${screenH})")
    }

    private fun startMediaPlayer(holder: SurfaceHolder, data: ByteArray) {
        releaseMediaPlayer()
        try {
            val mp = MediaPlayer().apply {
                setDataSource(ByteArrayMediaDataSource(data))
                setSurface(holder.surface)
                setVolume(0f, 0f)
                isLooping = false
                setOnInfoListener { _, what, _ ->
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        handler.post {
                            whiteCover?.visibility = View.GONE
                            Logger.i(TAG, "IntroVideoOverlay: hardware first frame rendered (zero-jank)")
                        }
                    }
                    false
                }
                setOnPreparedListener { readyMp ->
                    if (dismissed) {
                        releaseMediaPlayer()
                        return@setOnPreparedListener
                    }
                    try {
                        readyMp.start()
                        // 兜底：若个别 ROM 未派发 MEDIA_INFO_VIDEO_RENDERING_START，100ms 后掀开纯白遮罩
                        handler.postDelayed({
                            if (!dismissed && whiteCover?.visibility == View.VISIBLE) {
                                whiteCover?.visibility = View.GONE
                            }
                        }, 100L)
                        Logger.i(TAG, "IntroVideoOverlay: hardware playback started")
                    } catch (e: Throwable) {
                        Logger.e(TAG, "IntroVideoOverlay: start failed", e)
                        requestDismiss("start-error")
                    }
                }
                setOnCompletionListener {
                    // 播完保留定格最终帧（ALA MOBILE 红色 Logo），直到进主界面 dismiss() 撤下
                    Logger.i(TAG, "IntroVideoOverlay: playback completed, holding final frame")
                }
                setOnErrorListener { _, what, extra ->
                    Logger.w(TAG, "IntroVideoOverlay: MediaPlayer error what=$what extra=$extra")
                    requestDismiss("mp-error")
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        } catch (e: Throwable) {
            Logger.e(TAG, "IntroVideoOverlay: setup failed", e)
            requestDismiss("setup-error")
        }
    }

    private fun startFullscreenFadeToBlack() {
        synchronized(lock) {
            if (dismissed || fadeToBlackStarted) return
            fadeToBlackStarted = true
        }
        val runFade = Runnable {
            if (dismissed) return@Runnable
            val root = (hostView?.parent as? ViewGroup)
                ?: findCurrentActivity()?.window?.decorView?.findViewById(android.R.id.content)
            if (root == null) {
                requestDismiss("fade-no-root")
                return@Runnable
            }
            root.findViewWithTag<View>(FADER_TAG)?.let { root.removeView(it) }

            val fader = View(root.context).apply {
                tag = FADER_TAG
                setBackgroundColor(Color.BLACK)
                alpha = 0f
                isClickable = false
                isFocusable = false
            }
            val insertIdx = findInsertIndexBelowOverlays(root)
            root.addView(
                fader,
                insertIdx,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            fullBlackFader = fader
            handler.postDelayed(faderSafetyClearRunnable, FADER_SAFETY_CLEAR_MS)

            fader.animate()
                .alpha(1f)
                .setDuration(FADE_TO_BLACK_MS)
                .setInterpolator(LinearInterpolator())
                .withEndAction {
                    // 到达全黑后先保持稳定不立即移除 SurfaceView，待主界面就绪并冲刷帧缓冲后再统一撤除并揭幕
                    blackHoldReady = true
                    Logger.i(TAG, "IntroVideoOverlay: fullscreen black hold ready")
                    if (mainMenuEntered) {
                        scheduleRevealAfterBufferFlush("menu-already-ready")
                    }
                }
                .start()
            Logger.i(TAG, "IntroVideoOverlay: fullscreen fade-to-black started (${FADE_TO_BLACK_MS}ms)")
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runFade.run()
        } else {
            handler.post(runFade)
        }
    }

    private fun onEnterMainMenu() {
        val runMenu = Runnable {
            mainMenuEntered = true
            if (fullBlackFader != null) {
                if (blackHoldReady) {
                    scheduleRevealAfterBufferFlush("in-main-menu")
                }
                // 若黑幕仍在淡入中，等 withEndAction 到达 alpha=1 后自动调度揭幕
            } else {
                requestDismiss("in-main-menu-direct")
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runMenu.run()
        } else {
            handler.post(runMenu)
        }
    }

    private fun scheduleRevealAfterBufferFlush(reason: String) {
        if (fadeFromBlackStarted) return
        fadeFromBlackStarted = true
        handler.removeCallbacks(faderSafetyClearRunnable)
        handler.removeCallbacks(safetyDismissRunnable)
        // 在 alpha=1 全黑遮罩背后先移除开屏 SurfaceView，再等待 150ms 让 Garage_Baked 将车库首帧
        // 刷入 UnityPlayer 帧缓冲（彻底冲掉残留的 level0 加载界面），随后再平滑淡出黑幕。
        removeVideoHostOnly()
        handler.postDelayed({
            revealMainMenuNow(reason)
        }, MENU_BUFFER_FLUSH_DELAY_MS)
        Logger.i(TAG, "IntroVideoOverlay: video detached under black, waiting ${MENU_BUFFER_FLUSH_DELAY_MS}ms for garage frame ($reason)")
    }

    private fun revealMainMenuOrClear(reason: String) {
        if (fadeFromBlackStarted) return
        fadeFromBlackStarted = true
        handler.removeCallbacks(faderSafetyClearRunnable)
        handler.removeCallbacks(safetyDismissRunnable)
        removeVideoHostOnly()
        revealMainMenuNow(reason)
    }

    private fun revealMainMenuNow(reason: String) {
        val fader = fullBlackFader
        if (fader == null) {
            synchronized(lock) { dismissed = true }
            return
        }
        fader.animate().cancel()
        fader.animate()
            .alpha(0f)
            .setDuration(FADE_FROM_BLACK_MS)
            .setInterpolator(LinearInterpolator())
            .withEndAction {
                (fader.parent as? ViewGroup)?.removeView(fader)
                fullBlackFader = null
                synchronized(lock) { dismissed = true }
                Logger.i(TAG, "IntroVideoOverlay: fullscreen fade-from-black completed ($reason)")
            }
            .start()
        Logger.i(TAG, "IntroVideoOverlay: revealing main menu (${FADE_FROM_BLACK_MS}ms, $reason)")
    }

    private fun removeVideoHostOnly() {
        whiteCover?.animate()?.cancel()
        releaseMediaPlayer()
        hostView?.let { host ->
            (host.parent as? ViewGroup)?.removeView(host)
        }
        hostView = null
        whiteCover = null
        attached = false
        mp4Bytes = null
    }

    private fun requestDismiss(reason: String) {
        synchronized(lock) {
            if (dismissed) return
            dismissed = true
        }
        val runDismiss = Runnable {
            handler.removeCallbacks(safetyDismissRunnable)
            handler.removeCallbacks(faderSafetyClearRunnable)
            removeVideoHostOnly()
            fullBlackFader?.let { fader ->
                fader.animate().cancel()
                (fader.parent as? ViewGroup)?.removeView(fader)
            }
            fullBlackFader = null
            Logger.i(TAG, "IntroVideoOverlay: dismissed ($reason)")
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runDismiss.run()
        } else {
            handler.post(runDismiss)
        }
    }

    private fun releaseMediaPlayer() {
        val mp = mediaPlayer ?: return
        mediaPlayer = null
        try {
            if (mp.isPlaying) mp.stop()
        } catch (_: Throwable) {}
        try { mp.reset() } catch (_: Throwable) {}
        try { mp.release() } catch (_: Throwable) {}
    }

    /** 返回位于 UnityPlayer 之上、首个模块悬浮控件（ala_tool_toggle）之前的插入索引。 */
    private fun findInsertIndexBelowOverlays(root: ViewGroup): Int {
        for (i in 0 until root.childCount) {
            if (root.getChildAt(i).tag == "ala_tool_toggle") {
                return i
            }
        }
        return root.childCount
    }

    private fun findCurrentActivity(): Activity? {
        return try {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val activityThread = activityThreadClass.getMethod("currentActivityThread").invoke(null)
            val activitiesField = activityThreadClass.getDeclaredField("mActivities")
            activitiesField.isAccessible = true
            val activities = activitiesField.get(activityThread) as Map<*, *>
            activities.values.firstOrNull()?.let { activityRecord ->
                val activityField = activityRecord.javaClass.getDeclaredField("activity")
                activityField.isAccessible = true
                activityField.get(activityRecord) as? Activity
            }
        } catch (_: Throwable) {
            null
        }
    }
}
