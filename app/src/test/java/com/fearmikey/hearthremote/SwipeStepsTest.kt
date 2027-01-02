package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.remote.SwipeSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeStepsTest {
    /** A straight swipe of ([dx], [dy]) dp in [moves] equal parts. */
    private fun swipe(dx: Float, dy: Float, moves: Int, units: Float = 5f): List<RemoteKey> {
        val s = SwipeSteps()
        val keys = s.begin(dx / moves, dy / moves, units).toMutableList()
        repeat(moves - 1) { keys += s.drag(dx / moves, dy / moves) }
        return keys
    }

    @Test fun sameDistanceIsTheSameStepsAtEverySpeed() {
        for (moves in listOf(1, 4, 16, 64)) assertEquals("$moves moves", List(3) { RemoteKey.RIGHT }, swipe(110f, 0f, moves))
    }

    @Test fun everyDirection() {
        assertTrue(swipe(-200f, 0f, 10).let { k -> k.isNotEmpty() && k.all { it == RemoteKey.LEFT } })
        assertTrue(swipe(0f, -200f, 10).let { k -> k.isNotEmpty() && k.all { it == RemoteKey.UP } })
        assertTrue(swipe(0f, 200f, 10).let { k -> k.isNotEmpty() && k.all { it == RemoteKey.DOWN } })
    }

    @Test fun higherSpeedMovesMoreSteps() {
        assertTrue(swipe(150f, 0f, 20, 10f).size > swipe(150f, 0f, 20, 3.5f).size)
    }

    @Test fun thumbArcKeepsItsDirection() {
        val s = SwipeSteps()
        val keys = s.begin(2f, 0f, 5f).toMutableList()
        for (i in 1 until 100) keys += s.drag(2f, if (i < 50) 0.6f else -0.6f)
        assertEquals(List(5) { RemoteKey.RIGHT }, keys)
    }

    @Test fun shortSwipeIsOneStepAndRollBackIsNone() {
        val s = SwipeSteps()
        assertEquals(listOf(RemoteKey.DOWN), s.begin(0f, 25f, 5f) + s.drag(0f, -10f))
    }

    @Test fun eachSwipeStartsFresh() {
        val s = SwipeSteps()
        s.begin(55f, 0f, 5f)
        assertEquals(emptyList<RemoteKey>(), s.begin(-15f, 0f, 5f))
    }
}
