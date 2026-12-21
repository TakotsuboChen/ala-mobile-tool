package tools.alamobile.mod

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import tools.alamobile.mod.util.Logger
import java.io.ByteArrayOutputStream
import java.util.zip.ZipFile

/**
 * V10 引擎声浪播放器（全内存静态直出，抗开屏高负载零卡顿）。
 *
 * 根治卡顿的设计：
 * 1. 旧版在开屏峰值瞬间于主线程同步 `MediaPlayer.prepare()` 且直连 820MB `origin.apk` fd，
 *    与 Unity 并行加载 220MB DLC + 383MB datapack.unity3d 发生激烈磁盘 I/O 与解码线程竞争。
 * 2. 新版在 `init()` 阶段起后台线程将 ~271KB `f1_v10_sound.mp3` 全量读入内存并一次性预解码为
 *    PCM（~1.2MB），写入 `AudioTrack(MODE_STATIC)` 共享内存；触发播放时 0ms 直出 DMA，
 *    播放期间零磁盘 I/O、零解码线程、零主线程阻塞。
 * 3. 若极端机型 `MediaCodec` 预解码失败，自动回退至纯内存 `MediaDataSource` 的 `MediaPlayer`
 *    （仍彻底脱离 820MB `origin.apk` 磁盘 I/O）。
 */
class IntroSoundPlayer private constructor(private val context: Context) {

    companion object {
        private const val TAG = "AlaMobileTool"
        private const val ASSET_NAME = "f1_v10_sound.mp3"
        private const val APK_ENTRY_PATH = "assets/f1_v10_sound.mp3"
        private const val POLL_INTERVAL_MS = 20L
        private const val DECODE_TIMEOUT_US = 10_000L
        // 防御上限：开屏音效正常 <10s（~1.8MB PCM），超过 12MB 截断防异常音频耗尽内存
        private const val MAX_PCM_BYTES = 12 * 1024 * 1024

        @Volatile
        var instance: IntroSoundPlayer? = null
            private set

        fun init(context: Context) {
            if (instance != null) return
            instance = IntroSoundPlayer(context)
        }

        fun setEnabled(enabled: Boolean) {
            instance?.setEnabledInternal(enabled)
        }

        /**
         * 兜底触发 V10 引擎声浪播放（幂等：仅在本轮冷启尚未播过、开关开启且未进入主菜单/淡黑时生效）。
         * 与 [IntroVideoOverlay.start] 配对使用，防止极端慢机错过 `IntroLogoManager.Start()` 时有画无声。
         */
        fun startFallbackIfIdle() {
            instance?.triggerFallbackStart()
        }

        /**
         * 立即停止开屏音频（如游戏已进入主菜单，需要无缝交接给主菜单音乐）。
         */
        fun stop() {
            instance?.stopSoundIfPlaying()
        }

        fun destroy() {
            instance?.destroyInternal()
            instance = null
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
    private val pollRunnable: Runnable = Runnable { poll() }

    @Volatile
    private var enabled = false

    @Volatile
    private var isPlaying = false

    @Volatile
    private var hasStartedOnce = false

    @Volatile
    private var destroyed = false

    private var pendingPlay = false
    private var prepStarted = false
    private var prepDone = false
    private var mp3Bytes: ByteArray? = null
    private var staticTrack: AudioTrack? = null
    private var fallbackPlayer: MediaPlayer? = null

    init {
        startAsyncPrepare()
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
    }

    private fun startAsyncPrepare() {
        synchronized(lock) {
            if (prepStarted || destroyed) return
            prepStarted = true
        }
        Thread({
            val t0 = System.nanoTime()
            val bytes = loadMp3Bytes()
            if (bytes == null || bytes.isEmpty()) {
                Logger.w(TAG, "IntroSoundPlayer: $APK_ENTRY_PATH not found in game or module APK")
                synchronized(lock) { prepDone = true }
                return@Thread
            }
            val track = try {
                decodeToStaticAudioTrack(bytes)
            } catch (e: Throwable) {
                Logger.w(TAG, "IntroSoundPlayer: static PCM pre-decode failed, will use memory MediaPlayer fallback: ${e.message}")
                null
            }
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            var shouldPlayNow = false
            synchronized(lock) {
                if (destroyed) {
                    try { track?.release() } catch (_: Throwable) {}
                    return@Thread
                }
                mp3Bytes = bytes
                staticTrack = track
                prepDone = true
                shouldPlayNow = pendingPlay && enabled && !isPlaying && !hasStartedOnce
            }
            Logger.i(
                TAG,
                "IntroSoundPlayer: memory audio ready in ${elapsedMs}ms " +
                    "(mp3=${bytes.size}B, mode=${if (track != null) "AudioTrack-STATIC" else "MediaPlayer-MEM"})"
            )
            if (shouldPlayNow) {
                handler.post { startSoundIfAllowed() }
            }
        }, "AlaIntroAudioPrep").apply {
            priority = Thread.NORM_PRIORITY + 1
            isDaemon = true
            start()
        }
    }

    /** 一次性将 ~271KB MP3 全量读入内存，后续播放完全不触碰 820MB origin.apk。 */
    private fun loadMp3Bytes(): ByteArray? {
        try {
            return context.assets.open(ASSET_NAME).use { it.readBytes() }
        } catch (_: Throwable) {
        }
        val hostApk = context.applicationInfo?.sourceDir
        if (!hostApk.isNullOrBlank()) {
            readEntryFromApk(hostApk)?.let { return it }
        }
        try {
            val moduleApk = NativeBridge.resolveModuleApkPath(context)
            if (moduleApk != null) {
                readEntryFromApk(moduleApk)?.let { return it }
            }
        } catch (e: Throwable) {
            Logger.e(TAG, "IntroSoundPlayer: module APK fallback failed", e)
        }
        return null
    }

    private fun readEntryFromApk(apkPath: String): ByteArray? {
        return try {
            ZipFile(apkPath).use { zip ->
                val entry = zip.getEntry(APK_ENTRY_PATH) ?: return null
                zip.getInputStream(entry).use { it.readBytes() }
            }
        } catch (e: Throwable) {
            Logger.e(TAG, "IntroSoundPlayer: ZipFile read failed ($apkPath)", e)
            null
        }
    }

    /** 用系统 MediaExtractor + MediaCodec 将内存 MP3 一次性解码为 16-bit PCM 并写入 AudioTrack(MODE_STATIC)。 */
    private fun decodeToStaticAudioTrack(bytes: ByteArray): AudioTrack? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(ByteArrayMediaDataSource(bytes))
            var audioTrackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    format = f
                    break
                }
            }
            if (audioTrackIdx < 0 || format == null) return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(audioTrackIdx)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val pcmOut = ByteArrayOutputStream(1024 * 1024)
            val bufInfo = MediaCodec.BufferInfo()
            var inputEos = false
            var outputEos = false

            while (!outputEos && pcmOut.size() < MAX_PCM_BYTES) {
                if (!inputEos) {
                    val inIdx = codec.dequeueInputBuffer(DECODE_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val read = extractor.readSampleData(inBuf, 0)
                            if (read < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(bufInfo, DECODE_TIMEOUT_US)
                when {
                    outIdx >= 0 -> {
                        if (bufInfo.size > 0) {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null) {
                                outBuf.position(bufInfo.offset)
                                outBuf.limit(bufInfo.offset + bufInfo.size)
                                val chunk = ByteArray(bufInfo.size)
                                outBuf.get(chunk)
                                pcmOut.write(chunk)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEos = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }
            }

            val pcm = pcmOut.toByteArray()
            val frameBytes = (if (channelCount == 1) 1 else 2) * 2
            val alignedLen = (pcm.size / frameBytes) * frameBytes
            if (alignedLen <= 0) return null

            val channelMask = if (channelCount == 1) {
                AudioFormat.CHANNEL_OUT_MONO
            } else {
                AudioFormat.CHANNEL_OUT_STEREO
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        // 对齐 Unity OpenSL ES (usage=USAGE_MEDIA, content=CONTENT_TYPE_UNKNOWN)，
                        // 减少 Android AudioPolicyManager 与 Flyme 音效管线的重路由抖动。
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelMask)
                        .build()
                )
                .setBufferSizeInBytes(alignedLen)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            var written = 0
            while (written < alignedLen) {
                val n = track.write(pcm, written, alignedLen - written)
                if (n <= 0) break
                written += n
            }
            if (written < alignedLen) {
                track.release()
                return null
            }

            val totalFrames = alignedLen / frameBytes
            track.setNotificationMarkerPosition(totalFrames)
            track.setPlaybackPositionUpdateListener(
                object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(t: AudioTrack?) {
                        handler.post {
                            stopSound()
                            Logger.i(TAG, "IntroSoundPlayer: playback completed")
                        }
                    }
                    override fun onPeriodicNotification(t: AudioTrack?) {}
                },
                handler
            )
            return track
        } finally {
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
        }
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
        if (destroyed) return
        try {
            if (!NativeBridge.isAvailable) {
                handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
                return
            }

            // 开屏开始淡黑切主场景（IntroLogoManager.Fade(0->1)）：第 0 毫秒立即撤下硬件开屏视频，
            // 让底层 Unity 单层纯白画布整体平滑淡黑，彻底消除左/右/下三条黑边。
            if (NativeBridge.isIntroFadingOutSafe()) {
                IntroVideoOverlay.fadeOutAndDismiss()
            }

            // 已进入主菜单：无论开屏音频/视频是否播完，立即撤下硬件开屏视频、停止 V10 声浪
            // 并消费残留信号，把画面与声道立刻交还主菜单。
            if (NativeBridge.isInMainMenu()) {
                IntroVideoOverlay.dismiss()
                synchronized(lock) { pendingPlay = false }
                if (isPlaying) {
                    stopSound()
                }
                NativeBridge.isIntroStarted()
                handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
                return
            }

            val introStarted = NativeBridge.isIntroStarted()
            if (introStarted) {
                // 无论 V10 开关是否开启，开屏动画都由硬件直出层零卡顿接管播放
                IntroVideoOverlay.start()
                if (enabled && !isPlaying && !hasStartedOnce) {
                    synchronized(lock) { pendingPlay = true }
                    startSoundIfAllowed()
                }
            }
        } catch (e: Throwable) {
            Logger.w(TAG, "IntroSoundPlayer: poll failed", e)
        }
        if (!destroyed) {
            handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
        }
    }

    private fun triggerFallbackStart() {
        val runFallback = Runnable {
            if (destroyed || !enabled || isPlaying || hasStartedOnce) return@Runnable
            if (NativeBridge.isAvailable &&
                (NativeBridge.isInMainMenu() || NativeBridge.isIntroFadingOutSafe())
            ) {
                return@Runnable
            }
            Logger.i(TAG, "IntroSoundPlayer: fallback start triggered (missed IntroLogoManager.Start)")
            synchronized(lock) { pendingPlay = true }
            startSoundIfAllowed()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runFallback.run()
        } else {
            handler.post(runFallback)
        }
    }

    private fun startSoundIfAllowed() {
        if (destroyed || !enabled || isPlaying || hasStartedOnce) return
        if (NativeBridge.isAvailable && NativeBridge.isInMainMenu()) {
            synchronized(lock) { pendingPlay = false }
            return
        }

        val track: AudioTrack?
        val bytes: ByteArray?
        val ready: Boolean
        synchronized(lock) {
            ready = prepDone
            track = staticTrack
            bytes = mp3Bytes
            if (ready) pendingPlay = false
        }
        if (!ready) {
            // 后台预解码仍在途（通常 <30ms），完成后会自动回调 startSoundIfAllowed()
            return
        }

        if (track != null) {
            try {
                track.play()
                isPlaying = true
                hasStartedOnce = true
                Logger.i(TAG, "IntroSoundPlayer: started playing V10 engine sound (AudioTrack-STATIC)")
                return
            } catch (e: Throwable) {
                Logger.e(TAG, "IntroSoundPlayer: AudioTrack play failed, falling back to MediaPlayer", e)
                synchronized(lock) {
                    try { staticTrack?.release() } catch (_: Throwable) {}
                    staticTrack = null
                }
            }
        }

        val data = bytes ?: return
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(ByteArrayMediaDataSource(data))
                isLooping = false
                setOnCompletionListener {
                    stopSound()
                    Logger.i(TAG, "IntroSoundPlayer: playback completed (fallback)")
                }
                prepare()
                start()
            }
            synchronized(lock) { fallbackPlayer = mp }
            isPlaying = true
            hasStartedOnce = true
            Logger.i(TAG, "IntroSoundPlayer: started playing V10 engine sound (MediaPlayer-MEM fallback)")
        } catch (e: Throwable) {
            Logger.e(TAG, "IntroSoundPlayer: fallback start failed", e)
        }
    }

    private fun stopSoundIfPlaying() {
        synchronized(lock) { pendingPlay = false }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (isPlaying || staticTrack != null || fallbackPlayer != null) {
                stopSound()
            }
        } else {
            handler.post {
                if (isPlaying || staticTrack != null || fallbackPlayer != null) {
                    stopSound()
                }
            }
        }
    }

    private fun stopSound() {
        val hadActive: Boolean
        val trackToRelease: AudioTrack?
        val mpToRelease: MediaPlayer?
        synchronized(lock) {
            pendingPlay = false
            hadActive = isPlaying
            isPlaying = false
            trackToRelease = staticTrack
            staticTrack = null
            mpToRelease = fallbackPlayer
            fallbackPlayer = null
        }
        if (trackToRelease != null) {
            try {
                if (trackToRelease.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    trackToRelease.stop()
                }
            } catch (_: Throwable) {}
            try { trackToRelease.release() } catch (_: Throwable) {}
        }
        if (mpToRelease != null) {
            try {
                if (mpToRelease.isPlaying) {
                    mpToRelease.stop()
                }
                mpToRelease.reset()
            } catch (_: Throwable) {}
            try { mpToRelease.release() } catch (_: Throwable) {}
        }
        if (hadActive) {
            Logger.i(TAG, "IntroSoundPlayer: stopped")
        }
    }

    private fun destroyInternal() {
        destroyed = true
        handler.removeCallbacks(pollRunnable)
        stopSound()
        synchronized(lock) { mp3Bytes = null }
        Logger.i(TAG, "IntroSoundPlayer: destroyed")
    }
}
