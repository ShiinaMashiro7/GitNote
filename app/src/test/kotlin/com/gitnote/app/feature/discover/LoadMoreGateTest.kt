package com.gitnote.app.feature.discover

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadMoreGateTest {
  @Test
  fun reachingTheBottomAgainDuringTheSameFlingDoesNotAppendTwice() {
    val gate = LoadMoreGate()
    gate.onDragStarted()
    assertFalse(gate.consume(forward = true, atBottom = false))
    assertTrue(gate.consume(forward = true, atBottom = true))
    assertFalse(gate.consume(forward = true, atBottom = false))
    assertFalse(gate.consume(forward = true, atBottom = true))
    gate.onGestureFinished()
    gate.onDragStarted()
    assertTrue(gate.consume(forward = true, atBottom = true))
  }

  @Test
  fun layoutChangesAndBackwardDragsCannotLoadAnotherPage() {
    val gate = LoadMoreGate()
    assertFalse(gate.consume(forward = true, atBottom = true))
    gate.onDragStarted()
    assertFalse(gate.consume(forward = false, atBottom = true))
    gate.onGestureFinished()
    assertFalse(gate.consume(forward = true, atBottom = true))
  }
}
