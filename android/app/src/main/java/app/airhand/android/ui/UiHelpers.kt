package app.airhand.android.ui

import kotlin.math.roundToInt

/** 百分比滑块的值：按 [step] 取整，限制在 [min]..[max] */
fun snapPercent(raw: Float, min: Int, max: Int, step: Int): Int =
    ((raw / step).roundToInt() * step).coerceIn(min, max)
