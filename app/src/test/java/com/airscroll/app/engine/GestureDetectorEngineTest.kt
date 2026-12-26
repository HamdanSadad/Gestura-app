package com.airscroll.app.engine

import com.airscroll.app.data.GestureAction
import com.airscroll.app.data.GestureMappings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureDetectorEngineTest {

    private fun settleHandAt(
        engine: GestureDetectorEngine,
        x: Float,
        y: Float,
        startTimeMs: Long
    ): Long {
        assertNull(engine.processAnchorPoint(x, y, startTimeMs))
        assertNull(engine.processAnchorPoint(x, y, startTimeMs + 100L))
        assertNull(engine.processAnchorPoint(x, y, startTimeMs + 220L))
        return startTimeMs + 220L
    }

    @Test
    fun `raising hand into camera frame during 200ms entry grace never misfires SWIPE_UP`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.14f, initialCooldownMs = 200L)

        assertNull(engine.processAnchorPoint(0.5f, 0.90f, 1000L))
        assertNull(engine.processAnchorPoint(0.5f, 0.72f, 1060L))
        assertNull(engine.processAnchorPoint(0.5f, 0.55f, 1120L))
        assertNull(engine.processAnchorPoint(0.5f, 0.50f, 1180L))
        assertTrue(engine.isInEntryGrace(1180L))
    }

    @Test
    fun `bottom to top hand swipe emits MOVE_UP mapped to SWIPE_UP`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.14f, initialCooldownMs = 200L)
        val t = settleHandAt(engine, 0.5f, 0.72f, 1000L)

        assertNull(engine.processAnchorPoint(0.5f, 0.62f, t + 45L))
        val detected = engine.processAnchorPoint(0.5f, 0.48f, t + 90L)

        assertEquals(DetectedGesture(HandGestureType.MOVE_UP, GestureAction.SWIPE_UP), detected)
        assertTrue(engine.isInCooldown(t + 200L))
        assertFalse(engine.isInCooldown(t + 295L))
    }

    @Test
    fun `top to bottom hand swipe emits MOVE_DOWN mapped to SWIPE_DOWN`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.14f, initialCooldownMs = 200L)
        val t = settleHandAt(engine, 0.5f, 0.28f, 1000L)

        assertNull(engine.processAnchorPoint(0.5f, 0.38f, t + 45L))
        val detected = engine.processAnchorPoint(0.5f, 0.52f, t + 90L)

        assertEquals(DetectedGesture(HandGestureType.MOVE_DOWN, GestureAction.SWIPE_DOWN), detected)
    }

    @Test
    fun `custom remapping allows assigning any action to any camera gesture`() {
        val engine = GestureDetectorEngine(
            initialThreshold = 0.14f,
            initialCooldownMs = 200L,
            initialMappings = GestureMappings(
                onMoveUp = GestureAction.SWIPE_DOWN,
                onMoveDown = GestureAction.NONE,
                onMoveRight = GestureAction.SWIPE_RIGHT,
                onIndexOne = GestureAction.PAUSE_PLAY
            )
        )

        // Move up -> fires remapped SWIPE_DOWN
        val t = settleHandAt(engine, 0.5f, 0.72f, 1000L)
        assertNull(engine.processAnchorPoint(0.5f, 0.60f, t + 45L))
        val upRemapped = engine.processAnchorPoint(0.5f, 0.46f, t + 90L)
        assertEquals(DetectedGesture(HandGestureType.MOVE_UP, GestureAction.SWIPE_DOWN), upRemapped)

        // Settle hand at right-swipe start after cooldown -> sweep hand left to right (mirrored x increases)
        val t2 = settleHandAt(engine, 0.25f, 0.50f, t + 500L)
        assertNull(engine.processAnchorPoint(0.38f, 0.50f, t2 + 45L))
        val rightDetected = engine.processAnchorPoint(0.54f, 0.50f, t2 + 90L)
        assertEquals(
            DetectedGesture(HandGestureType.MOVE_RIGHT, GestureAction.SWIPE_RIGHT),
            rightDetected
        )

        // Settle hand after cooldown, then hold Angka 1 for 300ms -> fires PAUSE_PLAY
        val t3 = settleHandAt(engine, 0.50f, 0.50f, t2 + 500L)
        assertNull(engine.processFrameSample(0.50f, 0.50f, true, t3 + 50L))
        assertNull(engine.processFrameSample(0.50f, 0.50f, true, t3 + 200L))
        val pauseDetected = engine.processFrameSample(0.50f, 0.50f, true, t3 + 360L)
        assertEquals(
            DetectedGesture(HandGestureType.INDEX_ONE, GestureAction.PAUSE_PLAY),
            pauseDetected
        )
    }

    @Test
    fun `wind-up dip before upward swipe never misfires MOVE_DOWN`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.14f, initialCooldownMs = 400L)
        val t = settleHandAt(engine, 0.5f, 0.50f, 1000L)

        // Small dip down, then crisp flick up -> must emit MOVE_UP, never MOVE_DOWN
        assertNull(engine.processAnchorPoint(0.5f, 0.58f, t + 45L))
        assertNull(engine.processAnchorPoint(0.5f, 0.62f, t + 90L))
        assertNull(engine.processAnchorPoint(0.5f, 0.50f, t + 135L))
        val detected = engine.processAnchorPoint(0.5f, 0.34f, t + 180L)

        assertEquals(DetectedGesture(HandGestureType.MOVE_UP, GestureAction.SWIPE_UP), detected)
    }

    @Test
    fun `diagonal drift is rejected by strict axis dominance`() {
        val engine = GestureDetectorEngine(initialThreshold = 0.14f, initialCooldownMs = 200L)
        val t = settleHandAt(engine, 0.30f, 0.70f, 1000L)

        assertNull(engine.processAnchorPoint(0.42f, 0.58f, t + 45L))
        assertNull(engine.processAnchorPoint(0.54f, 0.46f, t + 90L))
        assertNull(engine.processAnchorPoint(0.66f, 0.34f, t + 135L))
    }
}
