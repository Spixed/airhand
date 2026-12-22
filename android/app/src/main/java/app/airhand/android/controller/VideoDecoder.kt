package app.airhand.android.controller

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import app.airhand.android.core.Codec
import app.airhand.android.core.DecoderStats
import java.nio.ByteBuffer

/** 一帧画面（`airhand_link` 的视频包去掉头），确认回调至多执行一次。 */
class VideoPacket(
    val seq: Int,
    val key: Boolean,
    val codec: Codec,
    val width: Int,
    val height: Int,
    val ptsUs: Long,
    val data: ByteArray,
    val offset: Int,
    val length: Int,
    ack: () -> Unit,
) {
    private val acknowledge = ack
    private var acknowledged = false
    var decodeDeadlineNs = 0L

    fun ack() {
        if (acknowledged) return
        acknowledged = true
        acknowledge()
    }
}

/**
 * 硬件解码（MediaCodec 异步模式），支持按音频播放时钟定时显示到 Surface（TextureView / SurfaceView）。
 *
 * * 低延迟模式送入解码器后确认；音画同步模式在有界等待队列中确认，避免主动等待被误判为网络拥塞；
 * * 显式配置 BT.709 Limited Range 色彩元数据（API 24+），避免软/硬编切换发灰或偏色；
 * * 根据 `onOutputFormatChanged` 的 `crop-left/right/top/bottom` 计算逻辑可见画面尺寸，修复 AV1 `<1080p` 对齐填充裁剪；
 * * Surface 切换优先尝试 `setOutputSurface` 热替换，排队溢出与偶发可恢复异常先丢帧等关键帧而非频繁重建解码器，减少闪烁；
 * * 没有 Surface（应用在后台）时收到的帧直接确认、丢掉；
 * * 画面尺寸超出本机解码器的能力（例如竖屏手机的 1080×2400 之于只到 1080p 的电视）：照样试着解码，
 *   同时通过 `onTooLarge` 让会话请对方缩小画面。
 *
 * `onStats`：现在用的解码器和一帧解码要多久（画面上方的状态信息用）。解码器建好、关掉时马上报（关掉时是 null），
 * 之后解出画面时最多 [STATS_EVERY_MS] 报一次；在解码线程上调用。
 */
class VideoDecoder(
    private val sync: AvSync,
    private val requestKeyframe: () -> Unit,
    private val canRequestKeyframe: () -> Boolean = { true },
    private val onError: (String) -> Unit = {},
    private val onTooLarge: (Codec, Int, Int) -> Unit = { _, _, _ -> },
    private val onOutputSize: (Int, Int) -> Unit = { _, _ -> },
    private val onStats: (DecoderStats?) -> Unit = {},
    initialFps: Int = 60,
) {
    private val thread = HandlerThread("airhand-decode").apply { start() }
    private val handler = Handler(thread.looper)

    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    private var config: Triple<Codec, Int, Int>? = null
    private var targetFps = initialFps.coerceIn(1, 120)

    /** 现在用的解码器（[onStats] 报的）和上次报的时刻（elapsedRealtime） */
    private var active: DecoderStats? = null
    private var statsAt = 0L
    private val pending = ArrayDeque<VideoPacket>()
    private val freeInputs = ArrayDeque<Int>()
    private var needKey = true
    private var lastKeyRequest = 0L
    private var lastOutputAt = 0L
    private var overflowStreak = 0
    private var lastOutputW = 0
    private var lastOutputH = 0
    private var released = false
    private var pendingBytes = 0L
    private var decodeAvgNs = 0L
    private val decoding = LinkedHashMap<Long, Long>()
    private val feedTask = Runnable { feed() }

    /** 开关改变、声音结束：重新计算等待时间，让画面及时恢复低延迟。 */
    fun refreshTiming() {
        handler.post { feed() }
    }

    /** 根据会话目标帧率动态调整显示刷新率，避免 LTPO 屏幕在 30/60fps 场景锁死 120Hz。 */
    fun setTargetFps(fps: Int) {
        val clamped = fps.coerceIn(1, 120)
        handler.post {
            if (targetFps == clamped) return@post
            targetFps = clamped
            applySurfaceFrameRate(surface, clamped)
        }
    }

    private fun applySurfaceFrameRate(s: Surface?, fps: Int) {
        if (s != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                s.setFrameRate(fps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            }
        }
    }

    fun setSurface(s: Surface?) {
        handler.post {
            if (surface === s) return@post
            val prev = surface
            surface = s
            applySurfaceFrameRate(s, targetFps)
            val mc = codec
            // 热替换输出 Surface（例如分屏/旋转）：避免无意义 releaseCodec/configure 引起黑屏闪烁
            if (prev != null && s != null && mc != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val swapped = runCatching {
                    mc.setOutputSurface(s)
                    true
                }.getOrElse { e ->
                    Log.w(TAG, "setOutputSurface failed, rebuilding decoder: $e")
                    false
                }
                if (swapped) return@post
            }
            pending.forEach { it.ack() }
            pending.clear()
            releaseCodec()
            needKey = true
            if (s != null) askKeyframe(force = true)
        }
    }

    fun submit(p: VideoPacket) {
        handler.post { onPacket(p) }
    }

    /** 会话断了重连：之前排队的帧属于旧会话，丢掉（不再确认），从关键帧重新开始 */
    fun resetStream() {
        handler.post {
            pending.clear()
            releaseCodec()
            needKey = true
            lastKeyRequest = 0L
        }
    }

    /** 连接已建立：解除连接前 setSurface 留下的关键帧请求节流，首帧未到时可立即请求 */
    fun resetKeyframeThrottle() {
        handler.post {
            lastKeyRequest = 0L
            if (surface != null && needKey && !released) askKeyframe(force = true)
        }
    }

    fun release() {
        handler.post {
            released = true
            pending.forEach { it.ack() }
            pending.clear()
            releaseCodec()
            thread.quitSafely()
        }
    }

    private fun askKeyframe(force: Boolean = false) {
        if (!canRequestKeyframe()) return
        val now = SystemClock.elapsedRealtime()
        if (force || now - lastKeyRequest > 500) {
            lastKeyRequest = now
            requestKeyframe()
        }
    }

    private fun onPacket(p: VideoPacket) {
        if (released || surface == null || !p.codec.standard) {
            p.ack()
            return
        }
        val c = config
        val changed = c == null || codec == null || c.first != p.codec || (p.key && (c.second != p.width || c.third != p.height))
        if (changed) {
            if (!p.key) {
                p.ack()
                needKey = true
                askKeyframe()
                return
            }
            if (!fits(p.codec, p.width, p.height)) {
                Log.w(TAG, "${p.codec.label} ${p.width}x${p.height} is beyond what ${decoderInfo(p.codec)?.name} supports")
                onTooLarge(p.codec, p.width, p.height)
            }
            if (!configure(p)) {
                p.ack()
                return
            }
        }
        if (needKey) {
            if (!p.key) {
                p.ack()
                askKeyframe()
                return
            }
            needKey = false
        }
        val arrivalNs = System.nanoTime()
        val syncEnabled = sync.enabled
        if (syncEnabled) sync.onVideo(p.ptsUs, arrivalNs, decodeAvgNs)
        p.decodeDeadlineNs = arrivalNs + 500_000_000L
        pending.addLast(p)
        pendingBytes += p.length
        val maxPending = if (syncEnabled) MAX_SYNC_PENDING else MAX_PENDING
        if (pending.size > maxPending || pendingBytes > MAX_PENDING_BYTES) {
            val nowMs = SystemClock.elapsedRealtime()
            val stalled = DecoderRecovery.shouldResetOnOverflow(
                consecutiveOverflows = ++overflowStreak,
                lastOutputAtMs = lastOutputAt,
                nowMs = nowMs,
            )
            pending.forEach { it.ack() }
            pending.clear()
            pendingBytes = 0
            needKey = true
            if (stalled) {
                Log.w(TAG, "decoder stalled ($overflowStreak overflows), rebuilding decoder and waiting for a keyframe")
                overflowStreak = 0
                releaseCodec()
                askKeyframe(force = true)
            } else {
                // 滚动/瞬时突发丢帧：保留运行中的解码器并节流请求关键帧，避免频繁重建闪烁
                Log.w(TAG, "decoder queue burst (streak=$overflowStreak), dropping queued frames for next keyframe")
                askKeyframe(force = false)
            }
            return
        }
        if (syncEnabled) p.ack()
        feed()
    }

    private fun feed() {
        handler.removeCallbacks(feedTask)
        val mc = codec ?: return
        val syncEnabled = sync.enabled
        while (pending.isNotEmpty() && freeInputs.isNotEmpty() && decoding.size < MAX_PENDING) {
            if (syncEnabled) {
                val first = pending.first()
                val now = System.nanoTime()
                // 等待期间音频可能停了或重新缓冲，以最新播放时钟为准。
                val dueNs = minOf(first.decodeDeadlineNs, sync.decodeTimeNs(first.ptsUs, now, decodeAvgNs))
                val waitNs = dueNs - now
                if (waitNs > 1_000_000) {
                    handler.postDelayed(feedTask, (waitNs / 1_000_000).coerceAtMost(20))
                    return
                }
            }
            val p = pending.removeFirst()
            pendingBytes -= p.length
            val idx = freeInputs.removeFirst()
            try {
                val buf: ByteBuffer = mc.getInputBuffer(idx) ?: throw IllegalStateException("no input buffer")
                buf.clear()
                if (buf.capacity() < p.length) {
                    throw IllegalStateException("frame of ${p.length} bytes doesn't fit the ${buf.capacity()} byte input buffer")
                }
                buf.put(p.data, p.offset, p.length)
                decoding[p.ptsUs] = System.nanoTime()
                mc.queueInputBuffer(idx, 0, p.length, p.ptsUs, if (p.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            } catch (e: Exception) {
                Log.w(TAG, "can't queue a frame: $e")
                p.ack()
                fail("queue: $e")
                return
            }
            p.ack()
        }
    }

    private fun fail(why: String) {
        releaseCodec()
        pending.forEach { it.ack() }
        pending.clear()
        needKey = true
        onError(why)
        askKeyframe(force = true)
    }

    private fun configure(p: VideoPacket): Boolean {
        if (!p.codec.standard) return false
        pending.forEach { it.ack() }
        pending.clear()
        releaseCodec()
        val s = surface ?: return false
        // MediaFormat(MediaFormat) is API 29+. Build each variant lazily from the
        // same recipe so Android 7–9 never calls that constructor and the fallback
        // format is not allocated on the fast path.
        val parameterSets = csd(p)
        fun applyBt709Limited(f: MediaFormat) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }
        }
        fun basic(withColor: Boolean) = MediaFormat.createVideoFormat(p.codec.mime, p.width, p.height).apply {
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, (p.width * p.height * 3 / 2).coerceAtLeast(p.length * 2))
            if (withColor) applyBt709Limited(this)
            parameterSets.forEachIndexed { i, b -> setByteBuffer("csd-$i", ByteBuffer.wrap(b)) }
        }
        val fps = targetFps.coerceIn(1, 120)
        fun lowLatencyFormat() = basic(withColor = true).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (fps > 60) {
                    setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
                }
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            }
            // 各家芯片自己的低延迟开关（不认识的键会被忽略），与 Moonlight 相同
            setInteger("vendor.qti-ext-dec-low-latency.enable", 1)
            setInteger("vendor.qti-ext-dec-picture-order.enable", 1)
            setInteger("vendor.hisi-ext-low-latency-video-dec.video-scene-for-low-latency-req", 1)
            setInteger("vendor.rtc-ext-dec-low-latency.enable", 1)
            setInteger("vendor.low-latency.enable", 1)
        }
        val name = decoderInfo(p.codec)?.name
        val variants = arrayOf(FORMAT_LOW_LATENCY, FORMAT_BASIC, FORMAT_BASIC_NO_COLOR)
        for (variant in variants) {
            val f = when (variant) {
                FORMAT_LOW_LATENCY -> lowLatencyFormat()
                FORMAT_BASIC -> basic(withColor = true)
                else -> basic(withColor = false)
            }
            val mc = try {
                // 与判断尺寸用的是同一个解码器
                name?.let { runCatching { MediaCodec.createByCodecName(it) }.getOrNull() }
                    ?: MediaCodec.createDecoderByType(p.codec.mime)
            } catch (e: Exception) {
                Log.w(TAG, "no ${p.codec.mime} decoder: $e")
                onError("no ${p.codec.label} decoder")
                return false
            }
            try {
                mc.setCallback(Callback(mc), handler)
                mc.configure(f, s, null, 0)
                mc.start()
                codec = mc
                config = Triple(p.codec, p.width, p.height)
                lastOutputW = 0
                lastOutputH = 0
                overflowStreak = 0
                lastOutputAt = SystemClock.elapsedRealtime()
                freeInputs.clear()
                active = DecoderStats(p.codec, mc.name, runCatching { isHardware(mc.codecInfo) }.getOrDefault(false), null)
                statsAt = 0L
                onStats(active)
                val tag = when (variant) {
                    FORMAT_LOW_LATENCY -> " (low latency, bt709 limited)"
                    FORMAT_BASIC -> " (bt709 limited)"
                    else -> " (no color hints)"
                }
                Log.i(TAG, "decoder ${mc.name} started: ${p.codec.label} ${p.width}x${p.height}$tag")
                return true
            } catch (e: Exception) {
                Log.w(TAG, "can't start ${mc.name}: $e")
                runCatching { mc.release() }
            }
        }
        onError("can't start the ${p.codec.label} decoder")
        return false
    }

    private fun releaseCodec() {
        handler.removeCallbacks(feedTask)
        pendingBytes = 0
        overflowStreak = 0
        lastOutputAt = 0L
        lastOutputW = 0
        lastOutputH = 0
        decoding.clear()
        decodeAvgNs = 0
        if (active != null) {
            active = null
            onStats(null)
        }
        val mc = codec ?: return
        codec = null
        config = null
        freeInputs.clear()
        runCatching { mc.stop() }
        runCatching { mc.release() }
    }

    private inner class Callback(private val mc: MediaCodec) : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
            if (codec !== this@VideoDecoder.codec) return
            freeInputs.addLast(index)
            feed()
        }

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (codec !== this@VideoDecoder.codec) return
            try {
                val now = System.nanoTime()
                decoding.remove(info.presentationTimeUs)?.let { sent ->
                    val elapsed = (now - sent).coerceIn(0, 500_000_000)
                    decodeAvgNs = if (decodeAvgNs == 0L) elapsed else decodeAvgNs + (elapsed - decodeAvgNs) / 10
                    val a = active
                    val at = SystemClock.elapsedRealtime()
                    if (a != null && at - statsAt >= STATS_EVERY_MS) {
                        statsAt = at
                        onStats(a.copy(decodeMs = decodeAvgNs / 1_000_000f))
                    }
                }
                val render = info.size > 0 || (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) == 0
                if (render && sync.enabled) codec.releaseOutputBuffer(index, sync.renderTimeNs(info.presentationTimeUs, now))
                else codec.releaseOutputBuffer(index, render)
                if (render) {
                    lastOutputAt = SystemClock.elapsedRealtime()
                    overflowStreak = 0
                }
                feed()
            } catch (e: Exception) {
                if (released || surface == null) return
                Log.w(TAG, "releaseOutputBuffer: $e")
                if (e is IllegalStateException) {
                    // Surface 正在销毁或刚发生状态切换：静默等待关键帧重建，不误报硬解故障
                    pending.forEach { it.ack() }
                    pending.clear()
                    releaseCodec()
                    needKey = true
                    askKeyframe(force = false)
                } else {
                    fail("render: $e")
                }
            }
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
            if (codec !== this@VideoDecoder.codec) return
            if (e.isTransient) {
                // 瞬时异常：丢弃排队帧并请求关键帧，保持解码器实例减少闪烁与误回退
                Log.w(TAG, "transient decoder error: ${e.diagnosticInfo}")
                pending.forEach { it.ack() }
                pending.clear()
                pendingBytes = 0
                needKey = true
                askKeyframe(force = false)
                return
            }
            if (e.isRecoverable) {
                Log.w(TAG, "recoverable decoder error: ${e.diagnosticInfo}")
                pending.forEach { it.ack() }
                pending.clear()
                pendingBytes = 0
                needKey = true
                val resetOk = runCatching {
                    codec.reset()
                    true
                }.getOrDefault(false)
                if (!resetOk) releaseCodec() else {
                    this@VideoDecoder.codec = null
                    this@VideoDecoder.config = null
                    freeInputs.clear()
                    decoding.clear()
                    runCatching { codec.release() }
                }
                askKeyframe(force = true)
                return
            }
            Log.w(TAG, "decoder error: ${e.diagnosticInfo}")
            fail("decoder error ${e.diagnosticInfo}")
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
            if (codec !== this@VideoDecoder.codec) return
            val width = if (format.containsKey(MediaFormat.KEY_WIDTH)) format.getInteger(MediaFormat.KEY_WIDTH) else 0
            val height = if (format.containsKey(MediaFormat.KEY_HEIGHT)) format.getInteger(MediaFormat.KEY_HEIGHT) else 0
            fun optInt(key: String): Int? = if (format.containsKey(key)) format.getInteger(key) else null
            val cropLeft = optInt("crop-left")
            val cropRight = optInt("crop-right")
            val cropTop = optInt("crop-top")
            val cropBottom = optInt("crop-bottom")
            val logical = config
            val visible = DecoderRecovery.resolveVisibleSize(
                width = width,
                height = height,
                cropLeft = cropLeft,
                cropRight = cropRight,
                cropTop = cropTop,
                cropBottom = cropBottom,
                logicalW = logical?.second ?: 0,
                logicalH = logical?.third ?: 0,
            ) ?: return
            if (visible.first != lastOutputW || visible.second != lastOutputH) {
                lastOutputW = visible.first
                lastOutputH = visible.second
                Log.i(
                    TAG,
                    "output format ${width}x$height crop=($cropLeft,$cropTop,$cropRight,$cropBottom) -> visible ${visible.first}x${visible.second}",
                )
                onOutputSize(visible.first, visible.second)
            }
        }
    }

    companion object {
        private const val TAG = "airhand"
        private const val MAX_PENDING = 24
        private const val MAX_SYNC_PENDING = 120
        private const val MAX_PENDING_BYTES = 32 * 1024 * 1024
        private const val FORMAT_LOW_LATENCY = 0
        private const val FORMAT_BASIC = 1
        private const val FORMAT_BASIC_NO_COLOR = 2

        /** [onStats] 最多多久报一次 */
        private const val STATS_EVERY_MS = 500L

        /** 从关键帧里取出参数集，作为 csd-0 / csd-1（有的解码器只认这种方式） */
        fun csd(p: VideoPacket): List<ByteArray> {
            if (!p.codec.standard) return emptyList()
            val nals = AnnexB.split(p.data, p.offset, p.length)
            fun nal(r: IntRange): ByteArray {
                val len = r.last - r.first + 1
                val out = ByteArray(4 + len)
                out[3] = 1
                System.arraycopy(p.data, r.first, out, 4, len)
                return out
            }
            return when (p.codec) {
                Codec.H264 -> {
                    val sps = nals.firstOrNull { (p.data[it.first].toInt() and 0x1f) == 7 }
                    val pps = nals.firstOrNull { (p.data[it.first].toInt() and 0x1f) == 8 }
                    if (sps != null && pps != null) listOf(nal(sps), nal(pps)) else emptyList()
                }
                Codec.H265 -> {
                    val ps = nals.filter { ((p.data[it.first].toInt() shr 1) and 0x3f) in 32..34 }
                    if (ps.size >= 3) {
                        var total = 0
                        for (r in ps) total += 4 + r.last - r.first + 1
                        val out = ByteArray(total)
                        var pos = 0
                        for (r in ps) {
                            val len = r.last - r.first + 1
                            out[pos + 3] = 1
                            System.arraycopy(p.data, r.first, out, pos + 4, len)
                            pos += 4 + len
                        }
                        listOf(out)
                    } else emptyList()
                }
                Codec.AV1, Codec.RIV, Codec.AV1_HIGH -> emptyList()
            }
        }

        private val infos: List<MediaCodecInfo> by lazy {
            runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList() }.getOrDefault(emptyList())
        }

        /** 解码各种格式用的解码器：硬件优先，跳过只能用于加密 / 隧道播放的以及非标准扩展格式（如 RIV / AV1 4:4:4） */
        private val decoders: Map<Codec, Pair<MediaCodecInfo, String>?> by lazy {
            Codec.entries.associateWith { c ->
                if (!c.standard) return@associateWith null
                val all = infos.mapNotNull { i ->
                    if (i.isEncoder) return@mapNotNull null
                    val type = i.supportedTypes.firstOrNull { it.equals(c.mime, ignoreCase = true) } ?: return@mapNotNull null
                    val regular = runCatching {
                        val caps = i.getCapabilitiesForType(type)
                        !caps.isFeatureRequired(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback) &&
                            !caps.isFeatureRequired(MediaCodecInfo.CodecCapabilities.FEATURE_TunneledPlayback)
                    }.getOrDefault(false)
                    if (regular) i to type else null
                }
                all.firstOrNull { isHardware(it.first) } ?: all.firstOrNull()
            }
        }

        fun decoderInfo(c: Codec): MediaCodecInfo? = decoders[c]?.first

        /** 本机解码器支不支持这个尺寸（不知道时算支持）。有的解码器要求 16 对齐，对齐之后也试一次 */
        fun fits(c: Codec, w: Int, h: Int): Boolean {
            val (info, type) = decoders[c] ?: return true
            val caps = runCatching { info.getCapabilitiesForType(type).videoCapabilities }.getOrNull() ?: return true
            fun ok(a: Int, b: Int) = runCatching { caps.isSizeSupported(a, b) }.getOrDefault(false)
            return ok(w, h) || ok((w + 15) / 16 * 16, (h + 15) / 16 * 16)
        }

        /** 对方屏幕 `w`×`h`：本机解码器放得下的短边上限（放得下 `maxShort` 时原样返回，0 = 不限） */
        fun fitMaxShort(c: Codec, w: Int, h: Int, maxShort: Int): Int = VideoFit.maxShort(w, h, maxShort) { a, b -> fits(c, a, b) }

        /** 本机能硬件解码的格式（H.264 只要有解码器就算；严格排除 RIV / AV1 4:4:4 等非标准扩展格式） */
        val decodable: List<Codec> by lazy {
            Codec.entries.filter { c ->
                c.standard && infos.any { i ->
                    !i.isEncoder && i.supportedTypes.any { it.equals(c.mime, ignoreCase = true) } &&
                        (c == Codec.H264 || isHardware(i))
                }
            }.ifEmpty { listOf(Codec.H264) }
        }

        fun isHardware(i: MediaCodecInfo): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) i.isHardwareAccelerated
            else !i.name.startsWith("OMX.google.") && !i.name.startsWith("c2.android.")
    }
}

/** 解码输出可见区域与异常恢复策略（纯逻辑，便于 JVM 单元测试） */
object DecoderRecovery {
    const val MAX_CONSECUTIVE_OVERFLOWS = 3
    const val STALL_RESET_MS = 2000L
    const val MAX_PADDING_PX = 64

    /**
     * 排队溢出时是否需要重建解码器：仅当连续多次溢出且持续没有新帧输出时才重建，
     * 避免滚动或短暂网络突发触发频繁 `releaseCodec/configure` 导致画面闪烁。
     */
    fun shouldResetOnOverflow(
        consecutiveOverflows: Int,
        lastOutputAtMs: Long,
        nowMs: Long,
    ): Boolean {
        if (consecutiveOverflows < MAX_CONSECUTIVE_OVERFLOWS) return false
        return lastOutputAtMs <= 0L || nowMs - lastOutputAtMs >= STALL_RESET_MS
    }

    /**
     * 根据 MediaCodec 输出格式计算可见画面尺寸，处理 AV1 `<1080p` / HEVC 等对齐缓冲（如 `1920×1088`）。
     * `crop-left/right/top/bottom` 为闭区间 `[left..right]`、`[top..bottom]`。
     */
    fun resolveVisibleSize(
        width: Int,
        height: Int,
        cropLeft: Int?,
        cropRight: Int?,
        cropTop: Int?,
        cropBottom: Int?,
        logicalW: Int,
        logicalH: Int,
    ): Pair<Int, Int>? {
        val croppedW = if (cropLeft != null && cropRight != null && cropRight >= cropLeft) {
            cropRight - cropLeft + 1
        } else {
            0
        }
        val croppedH = if (cropTop != null && cropBottom != null && cropBottom >= cropTop) {
            cropBottom - cropTop + 1
        } else {
            0
        }
        val hasCrop = croppedW > 0 && croppedH > 0
        val rawW = if (hasCrop) croppedW else width
        val rawH = if (hasCrop) croppedH else height
        if (rawW <= 0 || rawH <= 0) {
            return if (logicalW > 0 && logicalH > 0) logicalW to logicalH else null
        }
        if (
            !hasCrop &&
            logicalW > 0 && logicalH > 0 &&
            rawW >= logicalW && rawH >= logicalH &&
            (rawW - logicalW) in 0..MAX_PADDING_PX &&
            (rawH - logicalH) in 0..MAX_PADDING_PX
        ) {
            return logicalW to logicalH
        }
        return rawW to rawH
    }
}

/** Annex-B 码流（起始码分隔的 NAL 单元） */
object AnnexB {
    /** 各个 NAL 单元（不含起始码）在 `data` 里的范围 */
    fun split(data: ByteArray, offset: Int, length: Int): List<IntRange> {
        val out = ArrayList<IntRange>()
        val end = offset + length
        var start = -1
        var i = offset
        while (i + 2 < end) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
                if (start >= 0) {
                    var e = i
                    while (e > start && data[e - 1].toInt() == 0) e--
                    if (e > start) out += start until e
                }
                i += 3
                start = i
            } else {
                i++
            }
        }
        if (start in offset until end) out += start until end
        return out
    }
}
