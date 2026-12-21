package app.airhand.android.controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFitTest {
    /** 常见的 4K 电视解码器：只认横着的 4096×2304 */
    private val landscape4k = { w: Int, h: Int -> w <= 4096 && h <= 2304 }

    /** 只到 1080p 的解码器：按宏块数算（1920×1088 = 8160 个） */
    private val blocks1080p = { w: Int, h: Int -> w <= 4096 && h <= 4096 && ((w + 15) / 16) * ((h + 15) / 16) <= 8160 }

    @Test
    fun keepsTheRequestWhenItFits() {
        assertEquals(1080, VideoFit.maxShort(1080, 2400, 1080) { _, _ -> true })
        assertEquals(0, VideoFit.maxShort(1080, 2400, 0) { _, _ -> true })
        assertEquals(720, VideoFit.maxShort(1080, 2400, 720, blocks1080p))
        // 横屏的 1080p 桌面正好放得下（编出来是 1920×1080，按宏块对齐是 1920×1088）
        assertEquals(1080, VideoFit.maxShort(1920, 1080, 1080) { w, h -> w <= 1920 && h <= 1088 })
        assertEquals(0, VideoFit.maxShort(2400, 1080, 0, landscape4k))
    }

    @Test
    fun shrinksAPortraitPhoneUntilTheDecoderTakesIt() {
        val s = VideoFit.maxShort(1080, 2400, 1080, landscape4k)
        assertTrue("got $s", s in 1000 until 1080)
        VideoFit.sizes(1080, 2400, s).forEach { (w, h) -> assertTrue("${w}x$h", landscape4k(w, h)) }

        // 原样（0 = 不限）和更高的画质也一样
        assertEquals(s, VideoFit.maxShort(1080, 2400, 0, landscape4k))
        assertEquals(s, VideoFit.maxShort(1080, 2400, 1440, landscape4k))

        val b = VideoFit.maxShort(1080, 2400, 1080, blocks1080p)
        assertTrue("got $b", b in 720 until 1080)
        VideoFit.sizes(1080, 2400, b).forEach { (w, h) -> assertTrue("${w}x$h", blocks1080p(w, h)) }
        // 尽量大：再大一档就放不下了
        assertTrue(VideoFit.sizes(1080, 2400, b + 8).any { (w, h) -> !blocks1080p(w, h) })
    }

    @Test
    fun shrinksA4kDesktopForA1080pDecoder() {
        val s = VideoFit.maxShort(3840, 2160, 1440, blocks1080p)
        assertTrue("got $s", s in 1000..1080)
        VideoFit.sizes(3840, 2160, s).forEach { (w, h) -> assertTrue("${w}x$h", blocks1080p(w, h)) }
    }

    @Test
    fun givesUpWhenNothingReasonableFits() {
        assertEquals(1080, VideoFit.maxShort(1080, 2400, 1080) { _, _ -> false })
        assertEquals(0, VideoFit.maxShort(0, 0, 0) { _, _ -> false })
    }

    @Test
    fun sizesMatchBothHosts() {
        // Android 被控端 16 对齐，桌面被控端取偶数
        assertEquals(listOf(1088 to 2400, 1080 to 2400), VideoFit.sizes(1080, 2400, 0))
        assertEquals(listOf(720 to 1600, 720 to 1600), VideoFit.sizes(1080, 2400, 720))
        assertEquals(listOf(1920 to 1088, 1920 to 1080), VideoFit.sizes(3840, 2160, 1080))
    }

    @Test
    fun stricter() {
        assertEquals(720, VideoFit.stricter(0, 720))
        assertEquals(720, VideoFit.stricter(720, 0))
        assertEquals(720, VideoFit.stricter(1080, 720))
        assertEquals(0, VideoFit.stricter(0, 0))
    }

    @Test
    fun looser() {
        assertEquals(0, VideoFit.looser(0, 720))
        assertEquals(0, VideoFit.looser(720, 0))
        assertEquals(1440, VideoFit.looser(1080, 1440))
        assertEquals(1440, VideoFit.looser(1440, 1080))
    }

    @Test
    fun zoomAsksForTheNextStepUpToNative() {
        // 4K 桌面在 2400×1080 的手机上完整显示是 1920×1080：1080p 就够
        assertEquals(1080, VideoFit.zoomMaxShort(3840, 2160, 1920f, 1080f))
        // 只放大了一点点（不到 4%）：不要更高的一档
        assertEquals(1080, VideoFit.zoomMaxShort(3840, 2160, 1920f * 1.03f, 1080f * 1.03f))
        assertEquals(1440, VideoFit.zoomMaxShort(3840, 2160, 1920f * 1.2f, 1080f * 1.2f))
        // 够到对方屏幕的短边：原始分辨率
        assertEquals(0, VideoFit.zoomMaxShort(3840, 2160, 1920f * 1.5f, 1080f * 1.5f))
        assertEquals(0, VideoFit.zoomMaxShort(2560, 1440, 3840f, 2160f))
        assertEquals(720, VideoFit.zoomMaxShort(2560, 1440, 1280f, 720f))
        // 竖屏手机放大两倍
        assertEquals(0, VideoFit.zoomMaxShort(1080, 2400, 2070f, 4600f))
        // 还不知道对方屏幕多大
        assertEquals(0, VideoFit.zoomMaxShort(0, 0, 100f, 100f))
    }

    @Test
    fun zoomNeverLowersTheChosenQuality() {
        // 画质设置是原始分辨率（0）或者比放大需要的还高：照原样
        assertEquals(0, VideoFit.looser(0, VideoFit.zoomMaxShort(3840, 2160, 2304f, 1296f)))
        assertEquals(2160, VideoFit.looser(2160, VideoFit.zoomMaxShort(3840, 2160, 2304f, 1296f)))
        assertEquals(1440, VideoFit.looser(1080, VideoFit.zoomMaxShort(3840, 2160, 2304f, 1296f)))
    }

    @Test
    fun screenMaxShortCapsByPhysicalPixels() {
        // 1080×2400 手机看 4K 16:9 桌面：物理短边上限为 1080
        assertEquals(1080, VideoFit.screenMaxShort(1080, 2400, 3840, 2160))
        // 旋转方向不影响物理像素上限
        assertEquals(1080, VideoFit.screenMaxShort(2400, 1080, 3840, 2160))
        // 720×1600 手机看 4K 桌面：物理短边上限为 720
        assertEquals(720, VideoFit.screenMaxShort(720, 1600, 3840, 2160))
        // 1600×2560 平板看 4K 16:9 桌面：受长边 2560 限制，短边上限为 1440
        assertEquals(1440, VideoFit.screenMaxShort(1600, 2560, 3840, 2160))
        // 1080×2400 手机看 1080p 桌面：不超出本机能力，返回 0（不额外限制）
        assertEquals(0, VideoFit.screenMaxShort(1080, 2400, 1920, 1080))
        // 握手阶段还不知道对方屏幕尺寸：按本机物理短边封顶，避免对方先按 4K 建编码器
        assertEquals(1080, VideoFit.screenMaxShort(1080, 2400, 0, 0))
        assertEquals(720, VideoFit.screenMaxShort(720, 1600, 0, 0))
        // 无法获取屏幕尺寸时不封顶
        assertEquals(0, VideoFit.screenMaxShort(0, 0, 3840, 2160))
    }

    @Test
    fun applyScreenCapRespectsAutoAndExplicitOversample() {
        // 默认/自动画质：4K 请求或原始（0）在 1080×2400 手机上封顶到 1080
        assertEquals(1080, VideoFit.applyScreenCap(2160, 3840, 2160, 1080, 2400, explicitOversample = false))
        assertEquals(1080, VideoFit.applyScreenCap(0, 3840, 2160, 1080, 2400, explicitOversample = false))
        // 默认画质 1080p 在 720p 手机上封顶到 720
        assertEquals(720, VideoFit.applyScreenCap(1080, 3840, 2160, 720, 1600, explicitOversample = false))
        // 低画质（720p）在 1080p 手机上保持 720p
        assertEquals(720, VideoFit.applyScreenCap(720, 3840, 2160, 1080, 2400, explicitOversample = false))
        // 用户显式选择「原始」（0）或 4K 超采时保留请求（后续仍由解码器能力兜底）
        assertEquals(0, VideoFit.applyScreenCap(0, 3840, 2160, 1080, 2400, explicitOversample = true))
        assertEquals(2160, VideoFit.applyScreenCap(2160, 3840, 2160, 1080, 2400, explicitOversample = true))
    }
}
