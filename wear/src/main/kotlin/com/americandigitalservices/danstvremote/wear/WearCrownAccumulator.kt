package com.americandigitalservices.danstvremote.wear

import kotlin.math.abs
import kotlin.math.floor

/**
 * Translates continuous Wear OS rotary crown / rotating bezel scroll deltas into
 * discrete TV / AVR volume steps with jitter suppression and a ±3 burst clamp
 * (parity with Apple Watch WatchCrownStepAccumulator).
 */
class WearCrownAccumulator(
    private val pixelsPerStep: Float = 36f,
    private val maxStepsPerEvent: Int = 3,
) {
    private var accumulatedPx: Float = 0f

    /**
     * Consume a vertical rotary scroll delta in pixels.
     * On Wear OS, rotating clockwise typically yields positive [verticalScrollPixels];
     * pass negated if needed by caller. Returns positive steps for Volume Up, negative for Volume Down.
     */
    fun consume(verticalScrollPixels: Float): Int {
        if (!verticalScrollPixels.isFinite() || abs(verticalScrollPixels) < 0.5f) return 0
        // Reset opposite-direction remainder so direction reversal feels immediate
        if ((accumulatedPx > 0f && verticalScrollPixels < 0f) ||
            (accumulatedPx < 0f && verticalScrollPixels > 0f)
        ) {
            accumulatedPx = 0f
        }
        accumulatedPx += verticalScrollPixels
        val magnitude = floor(abs(accumulatedPx) / pixelsPerStep).toInt()
        if (magnitude == 0) return 0
        val sign = if (accumulatedPx >= 0f) 1 else -1
        accumulatedPx -= sign * magnitude * pixelsPerStep
        return sign * magnitude.coerceAtMost(maxStepsPerEvent)
    }

    fun reset() {
        accumulatedPx = 0f
    }
}
