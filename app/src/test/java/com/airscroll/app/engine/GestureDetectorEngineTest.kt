package com.airscroll.app.engine

import com.airscroll.app.data.GestureAction
import com.airscroll.app.data.GestureMappings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureDetectorEngineTest {

    private fun settleSingleFingerAt(
        engine: GestureDetectorEngine,
        x: Float,
        y: Float,
        startTimeMs: Long
    ): Long {
        // Enter 1-finger pose and pass the 160ms pose-entry grace cleanly
        assertNull(engine.processFingerSample(x, y, true, startTimeMs))
        assertNull(engine.processFingerSample(x, y, true, startTimeMs + 90L))
        assertNull(engine.processFingerSample(x, y, true, startTimeMs + 180L))
        return startTimeMs + 180L
    }

    @Test
    fun `open hand or non-single-finger pose NEVER triggers swipe`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.115f, initialCooldownMs = 200L)

        // Large upward and downward arm swings with 5 fingers open (isSingleFingerPose = false)
        assertNull(engine.processFingerSample(0.5f, 0.85f, false, 1000L))
        assertNull(engine.processFingerSample(0.5f, 0.65f, false, 1060L))
        assertNull(engine.processFingerSample(0.5f, 0.45f, false, 1120L))
        assertNull(engine.processFingerSample(0.5f, 0.25f, false, 1180L))
        assertNull(engine.processFingerSample(0.5f, 0.60f, false, 1300L))
        assertNull(engine.processFingerSample(0.5f, 0.85f, false, 1360L))
    }

    @Test
    fun `extending index finger during 160ms pose-entry grace never misfires SWIPE_UP`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.115f, initialCooldownMs = 200L)

        assertNull(engine.processFingerSample(0.5f, 0.80f, true, 1000L))
        assertNull(engine.processFingerSample(0.5f, 0.60f, true, 1060L))
        assertNull(engine.processFingerSample(0.5f, 0.45f, true, 1120L))
        assertTrue(engine.isInEntryGrace(1120L))
    }

    @Test
    fun `1-finger upward flick triggers MOVE_UP mapped to SWIPE_UP`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.115f, initialCooldownMs = 200L)
        val t = settleSingleFingerAt(engine, 0.5f, 0.70f, 1000L)

        assertNull(engine.processFingerSample(0.5f, 0.60f, true, t + 45L))
        val detected = engine.processFingerSample(0.5f, 0.48f, true, t + 90L)

        assertEquals(DetectedGesture(HandGestureType.MOVE_UP, GestureAction.SWIPE_UP), detected)
        assertTrue(engine.isInCooldown(t + 200L))
        assertFalse(engine.isInCooldown(t + 295L))
    }

    @Test
    fun `1-finger downward flick triggers MOVE_DOWN mapped to SWIPE_DOWN`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.115f, initialCooldownMs = 200L)
        val t = settleSingleFingerAt(engine, 0.5f, 0.30f, 1000L)

        assertNull(engine.processFingerSample(0.5f, 0.40f, true, t + 45L))
        val detected = engine.processFingerSample(0.5f, 0.52f, true, t + 90L)

        assertEquals(DetectedGesture(HandGestureType.MOVE_DOWN, GestureAction.SWIPE_DOWN), detected)
    }

    @Test
    fun `custom remapping works with 1-finger swipes and steady hold`() {
        val engine = GestureDetectorEngine(
            initialThreshold = 0.115f,
            initialCooldownMs = 200L,
            initialMappings = GestureMappings(
                onMoveUp = GestureAction.SWIPE_DOWN,
                onMoveDown = GestureAction.NONE,
                onMoveRight = GestureAction.SWIPE_RIGHT,
                onIndexOne = GestureAction.PAUSE_PLAY
            )
        )

        // Finger flick up -> fires remapped SWIPE_DOWN
        val t = settleSingleFingerAt(engine, 0.5f, 0.70f, 1000L)
        assertNull(engine.processFingerSample(0.5f, 0.60f, true, t + 45L))
        val upRemapped = engine.processFingerSample(0.5f, 0.48f, true, t + 90L)
        assertEquals(DetectedGesture(HandGestureType.MOVE_UP, GestureAction.SWIPE_DOWN), upRemapped)

        // Settle 1-finger after cooldown -> flick finger left to right (mirrored +x) -> SWIPE_RIGHT
        val t2 = settleSingleFingerAt(engine, 0.30f, 0.50f, t + 500L)
        assertNull(engine.processFingerSample(0.40f, 0.50f, true, t2 + 45L))
        val rightDetected = engine.processFingerSample(0.54f, 0.50f, true, t2 + 90L)
        assertEquals(
            DetectedGesture(HandGestureType.MOVE_RIGHT, GestureAction.SWIPE_RIGHT),
            rightDetected
        )

        // Hold 1 finger steady for 450ms -> fires PAUSE_PLAY
        val t3 = settleSingleFingerAt(engine, 0.50f, 0.50f, t2 + 500L)
        assertNull(engine.processFingerSample(0.50f, 0.50f, true, t3 + 50L))
        assertNull(engine.processFingerSample(0.50f, 0.50f, true, t3 + 280L))
        val holdDetected = engine.processFingerSample(0.50f, 0.50f, true, t3 + 520L)
        assertEquals(
            DetectedGesture(HandGestureType.INDEX_ONE, GestureAction.PAUSE_PLAY),
            holdDetected
        )
    }

    @Test
    fun `wind-up dip before upward finger flick never misfires MOVE_DOWN`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.115f, initialCooldownMs = 400L)
        val t = settleSingleFingerAt(engine, 0.5f, 0.50f, 1000L)

        assertNull(engine.processFingerSample(0.5f, 0.56f, true, t + 45L))
        assertNull(engine.processFingerSample(0.5f, 0.59f, true, t + 90L))
        assertNull(engine.processFingerSample(0.5f, 0.49f, true, t + 135L))
        val detected = engine.processFingerSample(0.5f, 0.35f, true, t + 180L)

        assertEquals(DetectedGesture(HandGestureType.MOVE_UP, GestureAction.SWIPE_UP), detected)
    }

    @Test
    fun `diagonal finger movement is rejected by strict axis dominance`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.115f, initialCooldownMs = 200L)
        val t = settleSingleFingerAt(engine, 0.30f, 0.70f, 1000L)

        assertNull(engine.processFingerSample(0.40f, 0.60f, true, t + 45L))
        assertNull(engine.processFingerSample(0.50f, 0.50f, true, t + 90L))
        assertNull(engine.processFingerSample(0.60f, 0.40f, true, t + 135L))
    }
}
