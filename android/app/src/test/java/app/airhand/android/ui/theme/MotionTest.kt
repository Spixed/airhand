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

    @Test
    fun rubberBandIsIdentityInsideBoundsAndDampedOutside() {
        val limit = 200f
        assertEquals(0f, rubberBand(0f, limit), 1e-5f)
        assertEquals(100f, rubberBand(100f, limit), 1e-5f)
        assertEquals(limit, rubberBand(limit, limit), 1e-5f)

        // 默认阻尼 factor = 0.16f：幅度克制
        val defaultNeg = rubberBand(-2000f, limit)
        val defaultPos = rubberBand(limit + 2000f, limit)
        assertTrue(defaultNeg < 0f && defaultNeg > -limit * 0.16f)
        assertTrue(defaultPos > limit && defaultPos < limit + limit * 0.16f)

        // 负方向越界：单调且受限于 -limit * factor
        val negSmall = rubberBand(-20f, limit, factor = 0.25f)
        val negLarge = rubberBand(-2000f, limit, factor = 0.25f)
        assertTrue(negSmall < 0f && negSmall > -20f)
        assertTrue(negLarge < negSmall && negLarge > -limit * 0.25f)

        // 正方向越界：单调且受限于 limit + limit * factor
        val posSmall = rubberBand(limit + 20f, limit, factor = 0.25f)
        val posLarge = rubberBand(limit + 2000f, limit, factor = 0.25f)
        assertTrue(posSmall > limit && posSmall < limit + 20f)
        assertTrue(posLarge > posSmall && posLarge < limit + limit * 0.25f)

        // limit == 0 时不会除零
        val zeroLimit = rubberBand(10f, 0f, factor = 0.16f)
        assertTrue(zeroLimit.isFinite() && zeroLimit > 0f && zeroLimit < 0.16f)
    }

    @Test
    fun velocityStretchPreservesRestAndClampsMax() {
        val rest = velocityStretch(0f)
        assertEquals(1f, rest.first, 1e-5f)
        assertEquals(1f, rest.second, 1e-5f)

        // 默认 maxStretch = 0.04f（哑光硬件形变 ≤ 4%）
        val defaultHalf = velocityStretch(1800f)
        assertEquals(1.02f, defaultHalf.first, 1e-4f)
        assertEquals(1f - 0.02f * 0.45f, defaultHalf.second, 1e-4f)

        val defaultCap = velocityStretch(10000f)
        assertEquals(1.04f, defaultCap.first, 1e-4f)
        assertEquals(1f - 0.04f * 0.45f, defaultCap.second, 1e-4f)

        val mid = velocityStretch(1800f, maxStretch = 0.10f)
        assertEquals(1.05f, mid.first, 1e-4f)
        assertEquals(0.9775f, mid.second, 1e-4f)

        val fastNeg = velocityStretch(-10000f, maxStretch = 0.04f)
        assertEquals(1.04f, fastNeg.first, 1e-4f)
        assertEquals(1f - 0.04f * 0.45f, fastNeg.second, 1e-4f)
    }
}
