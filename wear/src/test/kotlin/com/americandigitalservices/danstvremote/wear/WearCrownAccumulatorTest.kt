package com.americandigitalservices.danstvremote.wear

import org.junit.Assert.assertEquals
import org.junit.Test

class WearCrownAccumulatorTest {
    @Test
    fun suppressesSubThresholdJitterAndEmitsDiscreteSteps() {
        val acc = WearCrownAccumulator(pixelsPerStep = 36f, maxStepsPerEvent = 3)
        assertEquals(0, acc.consume(10f))
        assertEquals(0, acc.consume(15f))
        assertEquals(1, acc.consume(15f)) // total 40 -> 1 step, 4px remainder
        assertEquals(0, acc.consume(20f)) // total 24 -> 0
        assertEquals(1, acc.consume(16f)) // total 40 -> 1 step
    }

    @Test
    fun reversesDirectionImmediatelyAndClampsBurst() {
        val acc = WearCrownAccumulator(pixelsPerStep = 36f, maxStepsPerEvent = 3)
        assertEquals(0, acc.consume(28f))
        // Reversal clears positive remainder
        assertEquals(-1, acc.consume(-40f))
        // Large fast bezel spin clamps to maxStepsPerEvent
        assertEquals(3, acc.consume(500f))
        assertEquals(-3, acc.consume(-500f))
    }

    @Test
    fun ignoresNanAndTinyNoise() {
        val acc = WearCrownAccumulator()
        assertEquals(0, acc.consume(Float.NaN))
        assertEquals(0, acc.consume(Float.POSITIVE_INFINITY))
        assertEquals(0, acc.consume(0.2f))
    }
}
