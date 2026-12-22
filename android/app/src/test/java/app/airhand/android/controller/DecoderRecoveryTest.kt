package app.airhand.android.controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoderRecoveryTest {
    @Test
    fun resolvesAv1CropRectToVisibleSize() {
        assertEquals(
            1920 to 1080,
            DecoderRecovery.resolveVisibleSize(
                width = 1920,
                height = 1088,
                cropLeft = 0,
                cropRight = 1919,
                cropTop = 0,
                cropBottom = 1079,
                logicalW = 1920,
                logicalH = 1080,
            ),
        )
        assertEquals(
            1366 to 768,
            DecoderRecovery.resolveVisibleSize(
                width = 1376,
                height = 768,
                cropLeft = 0,
                cropRight = 1365,
                cropTop = 0,
                cropBottom = 767,
                logicalW = 1366,
                logicalH = 768,
            ),
        )
        // Non-zero crop origin
        assertEquals(
            1280 to 720,
            DecoderRecovery.resolveVisibleSize(
                width = 1312,
                height = 736,
                cropLeft = 16,
                cropRight = 1295,
                cropTop = 8,
                cropBottom = 727,
                logicalW = 1280,
                logicalH = 720,
            ),
        )
    }

    @Test
    fun fallsBackToLogicalSizeWhenPaddedWithoutCrop() {
        assertEquals(
            1920 to 1080,
            DecoderRecovery.resolveVisibleSize(
                width = 1920,
                height = 1088,
                cropLeft = null,
                cropRight = null,
                cropTop = null,
                cropBottom = null,
                logicalW = 1920,
                logicalH = 1080,
            ),
        )
        // Real resolution jump beyond padding tolerance keeps decoded dimensions
        assertEquals(
            2560 to 1440,
            DecoderRecovery.resolveVisibleSize(
                width = 2560,
                height = 1440,
                cropLeft = null,
                cropRight = null,
                cropTop = null,
                cropBottom = null,
                logicalW = 1920,
                logicalH = 1080,
            ),
        )
        assertEquals(
            1280 to 720,
            DecoderRecovery.resolveVisibleSize(
                width = 0,
                height = 0,
                cropLeft = null,
                cropRight = null,
                cropTop = null,
                cropBottom = null,
                logicalW = 1280,
                logicalH = 720,
            ),
        )
        assertNull(
            DecoderRecovery.resolveVisibleSize(0, 0, null, null, null, null, 0, 0),
        )
    }

    @Test
    fun overflowResetRequiresConsecutiveOverflowsAndStall() {
        assertFalse(DecoderRecovery.shouldResetOnOverflow(1, lastOutputAtMs = 1000, nowMs = 5000))
        assertFalse(DecoderRecovery.shouldResetOnOverflow(2, lastOutputAtMs = 1000, nowMs = 5000))
        // Still producing frames recently -> do not rebuild codec
        assertFalse(DecoderRecovery.shouldResetOnOverflow(3, lastOutputAtMs = 4000, nowMs = 5500))
        // Repeated overflows + stalled past threshold -> rebuild
        assertTrue(DecoderRecovery.shouldResetOnOverflow(3, lastOutputAtMs = 1000, nowMs = 3000))
        // Repeated overflows + never rendered -> rebuild
        assertTrue(DecoderRecovery.shouldResetOnOverflow(3, lastOutputAtMs = 0, nowMs = 500))
    }
}
