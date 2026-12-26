package com.airscroll.app.engine

import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameThrottlerTest {

    @Test
    fun `starts in IDLE at 180ms interval and switches to ACTIVE 50ms when hand detected`() {
        val throttler = FrameThrottler()

        assertTrue(throttler.shouldProcessFrame(1000L))
        assertEquals(TrackingPowerState.IDLE, throttler.powerState.value)

        assertFalse(throttler.shouldProcessFrame(1100L))
        assertFalse(throttler.shouldProcessFrame(1179L))
        assertTrue(throttler.shouldProcessFrame(1180L))

        throttler.onHandDetected(1180L)
        assertEquals(TrackingPowerState.ACTIVE, throttler.powerState.value)

        assertFalse(throttler.shouldProcessFrame(1220L))
        assertTrue(throttler.shouldProcessFrame(1230L))
    }

    @Test
    fun `drops back to IDLE after 5 seconds without hand`() {
        val throttler = FrameThrottler()

        throttler.onHandDetected(1000L)
        assertTrue(throttler.shouldProcessFrame(1000L))
        assertEquals(TrackingPowerState.ACTIVE, throttler.powerState.value)

        assertTrue(throttler.shouldProcessFrame(6000L))
        assertEquals(TrackingPowerState.ACTIVE, throttler.powerState.value)

        assertFalse(throttler.shouldProcessFrame(6001L))
        assertEquals(TrackingPowerState.IDLE, throttler.powerState.value)
        assertTrue(throttler.shouldProcessFrame(6180L))
    }

    @Test
    fun `thermal moderate throttles active rate to 120ms`() {
        val throttler = FrameThrottler()

        throttler.onHandDetected(1000L)
        throttler.updateThermalStatus(PowerManager.THERMAL_STATUS_MODERATE)
        assertEquals(TrackingPowerState.THERMAL_LOW, throttler.powerState.value)

        assertTrue(throttler.shouldProcessFrame(1000L))
        assertFalse(throttler.shouldProcessFrame(1080L))
        assertTrue(throttler.shouldProcessFrame(1120L))
    }

    @Test
    fun `paused state drops all frames and resumes immediately`() {
        val throttler = FrameThrottler()

        assertTrue(throttler.shouldProcessFrame(1000L))
        throttler.setPaused(true)
        assertEquals(TrackingPowerState.PAUSED, throttler.powerState.value)
        assertFalse(throttler.shouldProcessFrame(5000L))

        throttler.setPaused(false)
        assertTrue(throttler.shouldProcessFrame(5050L))
    }
}
