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
        assertEquals(0.74f, snappy.dampingRatio, 1e-4f)
        assertEquals(expectedStiffness(0.18f), snappy.stiffness, 1e-2f)

        val glide = AirhandMotion.glide<Float>()
        assertEquals(0.76f, glide.dampingRatio, 1e-4f)
        assertEquals(expectedStiffness(0.24f), glide.stiffness, 1e-2f)

        val morph = AirhandMotion.morph<Float>()
        assertEquals(0.92f, morph.dampingRatio, 1e-4f)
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
            AirhandMotion.liquidDragTrack<Float>(reduced = true),
            AirhandMotion.liquidSettle<Float>(reduced = true),
            AirhandMotion.liquidZoomX<Float>(reduced = true),
            AirhandMotion.liquidZoomY<Float>(reduced = true),
            AirhandMotion.liquidFade<Float>(reduced = true),
            AirhandMotion.microRestore<Float>(reduced = true),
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

        // 默认 maxStretch = 0.08f，参考满速 1500 px/s
        val defaultHalf = velocityStretch(750f)
        assertEquals(1.04f, defaultHalf.first, 1e-4f)
        assertEquals(1f - 0.04f * 0.45f, defaultHalf.second, 1e-4f)

        val defaultCap = velocityStretch(3000f)
        assertEquals(1.08f, defaultCap.first, 1e-4f)
        assertEquals(1f - 0.08f * 0.45f, defaultCap.second, 1e-4f)

        val mid = velocityStretch(750f, maxStretch = 0.10f)
        assertEquals(1.05f, mid.first, 1e-4f)
        assertEquals(0.9775f, mid.second, 1e-4f)

        val fastNeg = velocityStretch(-10000f, maxStretch = 0.04f)
        assertEquals(1.04f, fastNeg.first, 1e-4f)
        assertEquals(1f - 0.04f * 0.45f, fastNeg.second, 1e-4f)
    }

    @Test
    fun heavyRubberBandStartsGentleAndAsymptoticallyClamps() {
        val maxPx = 10f
        val refPx = 64f

        assertEquals(0f, heavyRubberBand(0f, maxPx, refPx), 1e-6f)
        assertEquals(maxPx * 0.5f, heavyRubberBand(refPx, maxPx, refPx), 1e-5f)
        assertEquals(-maxPx * 0.5f, heavyRubberBand(-refPx, maxPx, refPx), 1e-5f)

        val small = heavyRubberBand(12f, maxPx, refPx)
        assertTrue(small > 0f && small < maxPx * 0.2f)

        val hugePos = heavyRubberBand(100_000f, maxPx, refPx)
        val hugeNeg = heavyRubberBand(-100_000f, maxPx, refPx)
        assertTrue(hugePos < maxPx && hugePos > maxPx * 0.99f)
        assertTrue(hugeNeg > -maxPx && hugeNeg < -maxPx * 0.99f)

        assertEquals(0f, heavyRubberBand(50f, 0f, refPx), 1e-6f)
        assertEquals(0f, heavyRubberBand(50f, -5f, refPx), 1e-6f)
        assertEquals(0f, heavyRubberBand(50f, maxPx, 0f), 1e-6f)
        assertEquals(0f, heavyRubberBand(50f, maxPx, -10f), 1e-6f)
    }

    @Test
    fun liquidBubbleSpringsMatchMagicOsPhysics() {
        val dragTrack = AirhandMotion.liquidDragTrack<Float>()
        assertEquals(0.50f, dragTrack.dampingRatio, 1e-4f)
        assertEquals(986.96f, dragTrack.stiffness, 1e-2f)

        val settle = AirhandMotion.liquidSettle<Float>()
        assertEquals(0.80f, settle.dampingRatio, 1e-4f)
        assertEquals(194.96f, settle.stiffness, 1e-2f)

        val zoomX = AirhandMotion.liquidZoomX<Float>()
        assertEquals(0.48f, zoomX.dampingRatio, 1e-4f)
        assertEquals(300f, zoomX.stiffness, 1e-2f)

        val zoomY = AirhandMotion.liquidZoomY<Float>()
        assertEquals(0.42f, zoomY.dampingRatio, 1e-4f)
        assertEquals(300f, zoomY.stiffness, 1e-2f)
        assertEquals(0.06f, zoomX.dampingRatio - zoomY.dampingRatio, 1e-4f)

        val fade = AirhandMotion.liquidFade<Float>()
        assertEquals(1.0f, fade.dampingRatio, 1e-4f)
        assertEquals(438.65f, fade.stiffness, 1e-2f)

        val restore = AirhandMotion.microRestore<Float>()
        assertEquals(0.52f, restore.dampingRatio, 1e-4f)
        assertEquals(300f, restore.stiffness, 1e-2f)
    }
}
