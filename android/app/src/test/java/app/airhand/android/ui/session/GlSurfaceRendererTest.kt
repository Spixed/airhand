package app.airhand.android.ui.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GlSurfaceRendererTest {
    @Test
    fun mapsFullscreenRectToFullNdc() {
        val r = computeNdcRect(0f, 0f, 1920f, 1080f, 1920, 1080)
        assertNotNull(r)
        assertEquals(-1f, r!!.left, 1e-5f)
        assertEquals(1f, r.top, 1e-5f)
        assertEquals(1f, r.right, 1e-5f)
        assertEquals(-1f, r.bottom, 1e-5f)
    }

    @Test
    fun mapsCenteredLetterboxRect() {
        // 垂直居中（上下各留 25% 黑边）
        val vBox = computeNdcRect(0f, 250f, 1000f, 750f, 1000, 1000)!!
        assertEquals(-1f, vBox.left, 1e-5f)
        assertEquals(1f, vBox.right, 1e-5f)
        assertEquals(0.5f, vBox.top, 1e-5f)
        assertEquals(-0.5f, vBox.bottom, 1e-5f)

        // 水平居中（左右各留 25% 黑边）
        val hBox = computeNdcRect(250f, 0f, 750f, 1000f, 1000, 1000)!!
        assertEquals(-0.5f, hBox.left, 1e-5f)
        assertEquals(0.5f, hBox.right, 1e-5f)
        assertEquals(1f, hBox.top, 1e-5f)
        assertEquals(-1f, hBox.bottom, 1e-5f)
    }

    @Test
    fun mapsZoomedAndPannedRectBeyondUnitBounds() {
        val r = computeNdcRect(-500f, -250f, 1500f, 1250f, 1000, 1000)!!
        assertEquals(-2f, r.left, 1e-5f)
        assertEquals(2f, r.right, 1e-5f)
        assertEquals(1.5f, r.top, 1e-5f)
        assertEquals(-1.5f, r.bottom, 1e-5f)
    }

    @Test
    fun returnsNullForInvalidViewOrContentBounds() {
        assertNull(computeNdcRect(0f, 0f, 100f, 100f, 0, 100))
        assertNull(computeNdcRect(0f, 0f, 100f, 100f, 100, -10))
        assertNull(computeNdcRect(100f, 0f, 100f, 100f, 1000, 1000))
        assertNull(computeNdcRect(0f, 200f, 100f, 100f, 1000, 1000))
    }
}
