package tools.alamobile.mod

import tools.alamobile.mod.util.Logger
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.zip.ZipFile

/**
 * 主菜单音乐替换播放器。在游戏进程内运行，负责：
 * 1. 优先零拷贝直读游戏包内置 `assets/f1_music.mp3`（避免占用模块 APK 体积），
 *    失败时回退至缓存提取（游戏资产流 → 宿主 APK ZipFile → 模块 APK ZipFile）
 * 2. 轮询 [NativeBridge.isInMainMenu] 检测是否在主菜单
 * 3. 在主菜单时播放 MP3（循环），离开主菜单时暂停
 * 4. 通过 [NativeBridge.setMusicReplace] 同步 mute 游戏原生音乐
 *
 * 生命周期：AlaMobileModule.doPackageReadyDeferred 早期路径即创建（不等 15s 延迟），
 * 随游戏进程存活。
 */
class MusicPlayer private constructor(private val context: Context) {

    companion object {
        private const val TAG = "AlaMobileTool"
        private const val ASSET_NAME = "f1_music.mp3"
        private const val APK_ENTRY_PATH = "assets/f1_music.mp3"
        private const val CACHE_FILE_NAME = "ala_f1_music.mp3"
        private const val POLL_INTERVAL_MS = 150L

        @Volatile
        var instance: MusicPlayer? = null
            private set

        /**
         * 初始化 MusicPlayer 单例。在游戏进程初始化路径中调用一次。
         * 提取 MP3 到缓存目录，启动轮询 timer。
         */
        fun init(context: Context) {
            if (instance != null) return
            instance = MusicPlayer(context)
        }

        /**
         * 设置替换音乐开关。由配置变更（广播）或初始化时调用。
         * 开关打开时自动开始轮询主菜单状态；关闭时停止音乐 + 恢复游戏原生音量。
         */
        fun setEnabled(enabled: Boolean) {
            instance?.setEnabledInternal(enabled)
        }

        /**
         * 销毁 MusicPlayer。释放 MediaPlayer + 删除缓存文件。
         */
        fun destroy() {
            instance?.destroyInternal()
            instance = null
        }
    }

    private var mediaPlayer: MediaPlayer? = null
    private var mediaPrepared = false
    private var mediaPreparing = false
    private var enabled = false
    private var isPlaying = false
    private val handler = Handler(Looper.getMainLooper())
    private var musicFile: File? = null
    private var useGameAssetFd = false
    private val pollRunnable: Runnable = Runnable { poll() }

    init {
        probeOrExtractMusic()
        // 启动高频轮询（每 150ms 检查一次主菜单状态，进入主界面即时接管）
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
    }

    /** 优先探测游戏包内置 Stored assets/f1_music.mp3（零拷贝）；失败时回退至缓存提取。 */
    private fun probeOrExtractMusic() {
        try {
            context.assets.openFd(ASSET_NAME).use {
                useGameAssetFd = true
                Logger.i(TAG, "MusicPlayer: ready via game asset fd ($ASSET_NAME, len=${it.length})")
                return
            }
        } catch (_: Throwable) {
            useGameAssetFd = false
        }
        try {
            context.assets.open(ASSET_NAME).use { copyToCache(it) }
            Logger.i(TAG, "MusicPlayer: extracted via game asset stream to ${musicFile?.absolutePath}")
            return
        } catch (_: Throwable) {
        }
        val hostApk = context.applicationInfo?.sourceDir
        if (!hostApk.isNullOrBlank() && extractFromApk(hostApk)) {
            Logger.i(TAG, "MusicPlayer: extracted via host APK to ${musicFile?.absolutePath}")
            return
        }
        try {
            val apkPath = NativeBridge.resolveModuleApkPath(context)
            if (apkPath != null && extractFromApk(apkPath)) {
                Logger.i(TAG, "MusicPlayer: extracted via module APK fallback to ${musicFile?.absolutePath}")
                return
            }
        } catch (e: Throwable) {
            Logger.e(TAG, "MusicPlayer: module APK fallback failed", e)
        }
        Logger.w(TAG, "MusicPlayer: $APK_ENTRY_PATH not found in game or module APK")
    }

    /** 从 APK 直接解压 assets/f1_music.mp3 到缓存。返回是否成功。 */
    private fun extractFromApk(apkPath: String): Boolean {
        return try {
            val found = ZipFile(apkPath).use { zip ->
                val entry = zip.getEntry(APK_ENTRY_PATH) ?: run {
                    Logger.w(TAG, "MusicPlayer: APK has no entry $APK_ENTRY_PATH")
                    return false
                }
                zip.getInputStream(entry).use { copyToCache(it) }
                true
            }
            found
        } catch (e: Throwable) {
            Logger.e(TAG, "MusicPlayer: ZipFile open failed ($apkPath)", e)
            false
        }
    }

    private fun copyToCache(inputStream: java.io.InputStream) {
        val tempFile = File(context.cacheDir, CACHE_FILE_NAME)
        tempFile.outputStream().use { output ->
            inputStream.copyTo(output)
        }
        musicFile = tempFile
    }

    private fun setEnabledInternal(enabled: Boolean) {
        this.enabled = enabled
        try {
            if (NativeBridge.isAvailable) {
                NativeBridge.setMusicReplace(enabled)
            }
        } catch (_: Throwable) {}
        if (!enabled) {
            stopMusic()
        } else {
            // 预热 MediaPlayer，进入主菜单时零 prepare 延迟直接起播
            prepareMediaPlayerIfNeeded()
        }
        Logger.i(TAG, "MusicPlayer: enabled=$enabled")
    }

    private fun poll() {
        try {
            if (!NativeBridge.isAvailable) {
                handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
                return
            }

            val inMenu = NativeBridge.isInMainMenu()
            if (inMenu) {
                // 无论是否开启替换音乐、也不管开屏音画是否放完，一进主界面立刻撤下开屏视频并停止开屏音
                IntroVideoOverlay.dismiss()
                IntroSoundPlayer.stop()
            }

            // 每次轮询都尝试补提取——M23 里 MusicPlayer.init 在 native 完全就绪前
            // 跑，resolveModuleApkPath 的 Context 拿不到模块包（Android 11+ 可见性）
            // 时可能失败。等游戏进主菜单（musicFile 仍 null）再重试，命中
            // ConfigReceiver 改配置时 ClassLoader 已稳定、APK 路径可解析的场景。
            if (!useGameAssetFd && musicFile == null && enabled) {
                probeOrExtractMusic()
            }
            if (!enabled || (!useGameAssetFd && musicFile == null)) {
                handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
                return
            }

            if (inMenu && !isPlaying) {
                startMusic()
            } else if (!inMenu && isPlaying) {
                stopMusic()
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "MusicPlayer: poll failed", e)
        }
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
    }

    private fun prepareMediaPlayerIfNeeded(): MediaPlayer? {
        mediaPlayer?.let { return if (mediaPrepared) it else null }
        if (mediaPreparing) return null
        if (!useGameAssetFd && musicFile == null) return null
        return try {
            mediaPreparing = true
            mediaPrepared = false
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                if (useGameAssetFd) {
                    context.assets.openFd(ASSET_NAME).use { afd: AssetFileDescriptor ->
                        setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    }
                } else {
                    val file = musicFile ?: run {
                        mediaPreparing = false
                        return null
                    }
                    setDataSource(file.absolutePath)
                }
                isLooping = true
                setOnPreparedListener { readyMp ->
                    mediaPreparing = false
                    mediaPrepared = true
                    if (enabled && NativeBridge.isAvailable && NativeBridge.isInMainMenu() && !this@MusicPlayer.isPlaying) {
                        try {
                            readyMp.start()
                            this@MusicPlayer.isPlaying = true
                            Logger.i(TAG, "MusicPlayer: started playing F1 music (async ready)")
                        } catch (e: Throwable) {
                            Logger.e(TAG, "MusicPlayer: async start failed", e)
                        }
                    }
                }
                setOnErrorListener { failedMp, what, extra ->
                    Logger.w(TAG, "MusicPlayer: MediaPlayer error what=$what extra=$extra")
                    mediaPreparing = false
                    mediaPrepared = false
                    this@MusicPlayer.isPlaying = false
                    if (mediaPlayer === failedMp) {
                        mediaPlayer = null
                    }
                    try { failedMp.release() } catch (_: Throwable) {}
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
            null
        } catch (e: Throwable) {
            mediaPreparing = false
            mediaPrepared = false
            Logger.e(TAG, "MusicPlayer: prepareAsync failed", e)
            null
        }
    }

    private fun startMusic() {
        try {
            val mp = prepareMediaPlayerIfNeeded() ?: return
            if (!mp.isPlaying) {
                mp.start()
                isPlaying = true
                Logger.i(TAG, "MusicPlayer: started playing F1 music")
            }
        } catch (e: Throwable) {
            Logger.e(TAG, "MusicPlayer: start failed", e)
        }
    }

    private fun stopMusic() {
        try {
            mediaPlayer?.let { mp ->
                if (mediaPrepared && mp.isPlaying) {
                    mp.pause()
                    mp.seekTo(0)
                }
            }
            isPlaying = false
            Logger.i(TAG, "MusicPlayer: stopped")
        } catch (e: Throwable) {
            Logger.e(TAG, "MusicPlayer: stop failed", e)
        }
    }

    private fun destroyInternal() {
        handler.removeCallbacks(pollRunnable)
        stopMusic()
        mediaPlayer?.release()
        mediaPlayer = null
        mediaPrepared = false
        mediaPreparing = false
        try {
            musicFile?.delete()
        } catch (_: Throwable) {}
        musicFile = null
        Logger.i(TAG, "MusicPlayer: destroyed")
    }
}
