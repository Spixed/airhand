package app.airhand.android.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class MotionTest {
    private fun expectedStiffness(visualDuration: Float): Float {
        val omega = (2.0 * PI / visualDuration).toFloat()
        return omega * omega
    }

    @Test
    fun presetSpringsMatchAppleVisualDurationAndBounce() {
        val snappy = AirhandMotion.snappy<Float>()
        assertEquals(0.86f, snappy.dampingRatio, 1e-4f)
        assertEquals(expectedStiffness(0.16f), snappy.stiffness, 1e-2f)

        val glide = AirhandMotion.glide<Float>()
        assertEquals(0.84f, glide.dampingRatio, 1e-4f)
        assertEquals(expectedStiffness(0.22f), glide.stiffness, 1e-2f)

        val morph = AirhandMotion.morph<Float>()
        assertEquals(0.86f, morph.dampingRatio, 1e-4f)
        assertEquals(expectedStiffness(0.26f), morph.stiffness, 1e-2f)

        val settle = AirhandMotion.settle<Float>()
        assertEquals(0.94f, settle.dampingRatio, 1e-4f)
        assertEquals(expectedStiffness(0.28f), settle.stiffness, 1e-2f)

        val toolbar = AirhandMotion.toolbar<Float>()
        assertEquals(0.84f, toolbar.dampingRatio, 1e-4f)
        assertEquals(expectedStiffness(0.28f), toolbar.stiffness, 1e-2f)

        // 预设之间刚度符合快->慢的物理递减关系
        assertTrue(snappy.stiffness > glide.stiffness)
        assertTrue(glide.stiffness > morph.stiffness)
        assertTrue(morph.stiffness > settle.stiffness)
    }

    @Test
    fun reducedModeReturnsCriticallyDampedFastSpring() {
        val specs = listOf(
            AirhandMotion.snappy<Float>(reduced = true),
            AirhandMotion.glide<Float>(reduced = true),
            AirhandMotion.morph<Float>(reduced = true),
            AirhandMotion.settle<Float>(reduced = true),
            AirhandMotion.toolbar<Float>(reduced = true),
        )
        specs.forEach { spec ->
            assertEquals(1f, spec.dampingRatio, 1e-4f)
            assertEquals(1200f, spec.stiffness, 1e-2f)
        }
    }

    @Test
    fun appleSpringClampsOutOfRangeParametersSafely() {
        val minDur = appleSpring<Float>(visualDuration = 0f, bounce = 0f)
        assertEquals(expectedStiffness(0.05f), minDur.stiffness, 1e-2f)
        assertTrue(minDur.stiffness.isFinite())

        val negDur = appleSpring<Float>(visualDuration = -2f, bounce = 0.2f)
        assertEquals(expectedStiffness(0.05f), negDur.stiffness, 1e-2f)
        assertEquals(0.8f, negDur.dampingRatio, 1e-4f)

        val highBounce = appleSpring<Float>(visualDuration = 0.2f, bounce = 1.5f)
        assertEquals(0.15f, highBounce.dampingRatio, 1e-4f)

        val negBounce = appleSpring<Float>(visualDuration = 0.2f, bounce = -0.8f)
        assertEquals(1f, negBounce.dampingRatio, 1e-4f)
    }
}
