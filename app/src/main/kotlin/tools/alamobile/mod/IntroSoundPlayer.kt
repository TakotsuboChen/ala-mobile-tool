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
 * V10 引擎声浪播放器。在游戏进程内运行，优先零拷贝直读游戏包内置 `assets/f1_v10_sound.mp3`
 * （避免占用模块 APK 体积），失败时回退至缓存提取。
 */
class IntroSoundPlayer private constructor(private val context: Context) {

    companion object {
        private const val TAG = "AlaMobileTool"
        private const val ASSET_NAME = "f1_v10_sound.mp3"
        private const val APK_ENTRY_PATH = "assets/f1_v10_sound.mp3"
        private const val CACHE_FILE_NAME = "ala_f1_v10.mp3"
        private const val POLL_INTERVAL_MS = 500L

        @Volatile
        var instance: IntroSoundPlayer? = null
            private set

        /**
         * 初始化 IntroSoundPlayer 单例。在游戏进程初始化路径中调用一次。
         * 提取 MP3 到缓存目录，启动轮询 timer。
         */
        fun init(context: Context) {
            if (instance != null) return
            instance = IntroSoundPlayer(context)
        }

        /**
         * 设置 V10 引擎声浪开关。由配置变更（广播）或初始化时调用。
         * 开关打开时 native 层静音 introSound + 轮询开场信号；
         * 关闭时停止播放 + 恢复游戏原生音量。
         */
        fun setEnabled(enabled: Boolean) {
            instance?.setEnabledInternal(enabled)
        }

        /**
         * 销毁 IntroSoundPlayer。释放 MediaPlayer + 删除缓存文件。
         */
        fun destroy() {
            instance?.destroyInternal()
            instance = null
        }
    }

    private var mediaPlayer: MediaPlayer? = null
    private var enabled = false
    private var isPlaying = false
    private val handler = Handler(Looper.getMainLooper())
    private var soundFile: File? = null
    private var useGameAssetFd = false
    private val pollRunnable: Runnable = Runnable { poll() }

    init {
        probeOrExtractSound()
        // 启动轮询（每 500ms 检查一次开场信号）
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
    }

    /** 优先探测游戏包内置 Stored assets/f1_v10_sound.mp3（零拷贝）；失败时回退至缓存提取。 */
    private fun probeOrExtractSound() {
        try {
            context.assets.openFd(ASSET_NAME).use {
                useGameAssetFd = true
                Logger.i(TAG, "IntroSoundPlayer: ready via game asset fd ($ASSET_NAME, len=${it.length})")
                return
            }
        } catch (_: Throwable) {
            useGameAssetFd = false
        }
        try {
            context.assets.open(ASSET_NAME).use { copyToCache(it) }
            Logger.i(TAG, "IntroSoundPlayer: extracted via game asset stream to ${soundFile?.absolutePath}")
            return
        } catch (_: Throwable) {
        }
        val hostApk = context.applicationInfo?.sourceDir
        if (!hostApk.isNullOrBlank() && extractFromApk(hostApk)) {
            Logger.i(TAG, "IntroSoundPlayer: extracted via host APK to ${soundFile?.absolutePath}")
            return
        }
        try {
            val apkPath = NativeBridge.resolveModuleApkPath(context)
            if (apkPath != null && extractFromApk(apkPath)) {
                Logger.i(TAG, "IntroSoundPlayer: extracted via module APK fallback to ${soundFile?.absolutePath}")
                return
            }
        } catch (e: Throwable) {
            Logger.e(TAG, "IntroSoundPlayer: module APK fallback failed", e)
        }
        Logger.w(TAG, "IntroSoundPlayer: $APK_ENTRY_PATH not found in game or module APK")
    }

    /** 从模块 APK 直接解压 assets/f1_v10_sound.mp3 到缓存。返回是否成功。 */
    private fun extractFromApk(apkPath: String): Boolean {
        return try {
            val found = ZipFile(apkPath).use { zip ->
                val entry = zip.getEntry(APK_ENTRY_PATH) ?: run {
                    Logger.w(TAG, "IntroSoundPlayer: APK has no entry $APK_ENTRY_PATH")
                    return false
                }
                zip.getInputStream(entry).use { copyToCache(it) }
                true
            }
            found
        } catch (e: Throwable) {
            Logger.e(TAG, "IntroSoundPlayer: ZipFile open failed ($apkPath)", e)
            false
        }
    }

    private fun copyToCache(inputStream: java.io.InputStream) {
        val tempFile = File(context.cacheDir, CACHE_FILE_NAME)
        tempFile.outputStream().use { output ->
            inputStream.copyTo(output)
        }
        soundFile = tempFile
    }

    private fun setEnabledInternal(enabled: Boolean) {
        this.enabled = enabled
        try {
            if (NativeBridge.isAvailable) {
                NativeBridge.setV10Sound(enabled)
            }
        } catch (_: Throwable) {}
        if (!enabled) {
            stopSound()
        }
        Logger.i(TAG, "IntroSoundPlayer: enabled=$enabled")
    }

    private fun poll() {
        try {
            // 每次轮询都尝试补提取——与 MusicPlayer 一致的兜底策略。
            if (!useGameAssetFd && soundFile == null && enabled) {
                probeOrExtractSound()
            }
            if (!enabled || (!useGameAssetFd && soundFile == null)) {
                handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
                return
            }
            if (!NativeBridge.isAvailable) {
                handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
                return
            }

            // 检测开场动画是否已开始（one-shot：返回即清零）
            val introStarted = NativeBridge.isIntroStarted()
            if (introStarted && !isPlaying) {
                startSound()
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "IntroSoundPlayer: poll failed", e)
        }
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
    }

    private fun startSound() {
        try {
            var mp = mediaPlayer
            if (mp == null) {
                mp = MediaPlayer().apply {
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
                        val file = soundFile ?: return
                        setDataSource(file.absolutePath)
                    }
                    isLooping = false  // 单次播放，播完即停
                    prepare()
                    setOnCompletionListener {
                        stopSound()
                        Logger.i(TAG, "IntroSoundPlayer: playback completed")
                    }
                }
                mediaPlayer = mp
            }
            if (!mp.isPlaying) {
                mp.start()
                isPlaying = true
                Logger.i(TAG, "IntroSoundPlayer: started playing V10 engine sound")
            }
        } catch (e: Throwable) {
            Logger.e(TAG, "IntroSoundPlayer: start failed", e)
        }
    }

    private fun stopSound() {
        try {
            mediaPlayer?.let { mp ->
                if (mp.isPlaying) {
                    mp.stop()
                }
                mp.reset()
            }
            isPlaying = false
            Logger.i(TAG, "IntroSoundPlayer: stopped")
        } catch (e: Throwable) {
            Logger.e(TAG, "IntroSoundPlayer: stop failed", e)
        }
    }

    private fun destroyInternal() {
        handler.removeCallbacks(pollRunnable)
        stopSound()
        mediaPlayer?.release()
        mediaPlayer = null
        try {
            soundFile?.delete()
        } catch (_: Throwable) {}
        soundFile = null
        Logger.i(TAG, "IntroSoundPlayer: destroyed")
    }
}