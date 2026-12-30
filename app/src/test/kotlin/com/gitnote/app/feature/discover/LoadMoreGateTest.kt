package com.gitnote.app.feature.discover

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadMoreGateTest {

  @Test
  fun oneGesture_triggersAtMostOnce_evenIfNewContentMakesNearBottomFlipAgain() {
    val gate = LoadMoreGate()

    // 开始一次滑动，尚未到底：不触发。
    assertFalse(gate.onSample(scrolling = true, nearBottom = false))
    // 滑到底：触发一次。
    assertTrue(gate.onSample(scrolling = true, nearBottom = true))
    // 追加 24 条后，页脚离开底部（nearBottom=false），但仍在同一次惯性滑动中：不能重新武装。
    assertFalse(gate.onSample(scrolling = true, nearBottom = false))
    // 惯性继续滑过新追加的 24 条再次到底：同一次手势内仍然不触发。
    assertFalse(gate.onSample(scrolling = true, nearBottom = true))
    // 再次离开又回来同样不触发。
    assertFalse(gate.onSample(scrolling = true, nearBottom = false))
    assertFalse(gate.onSample(scrolling = true, nearBottom = true))
  }

  @Test
  fun newGestureAfterScrollingStops_canTriggerOneMorePage() {
    val gate = LoadMoreGate()
    assertFalse(gate.onSample(scrolling = true, nearBottom = false))
    assertTrue(gate.onSample(scrolling = true, nearBottom = true))
    assertFalse(gate.onSample(scrolling = false, nearBottom = true))

    // 用户松手后再次滑动到底：允许加载下一页，且仍然只加载一页。
    assertTrue(gate.onSample(scrolling = true, nearBottom = true))
    assertFalse(gate.onSample(scrolling = true, nearBottom = false))
    assertFalse(gate.onSample(scrolling = true, nearBottom = true))
  }

  @Test
  fun landingAtBottomAfterScrollEnds_stillTriggersIfItWasNotTriggeredDuringScroll() {
    val gate = LoadMoreGate()
    assertFalse(gate.onSample(scrolling = true, nearBottom = false))
    // 惯性在恰好到底时结束：虽然滚动状态已经变 false，但这一轮还没有触发过，仍应允许一次。
    assertTrue(gate.onSample(scrolling = false, nearBottom = true))
    // 之后必须再开始一次新的手势；新的一次手势在底部可以再触发一页。
    assertTrue(gate.onSample(scrolling = true, nearBottom = true))
    assertFalse(gate.onSample(scrolling = true, nearBottom = false))
    assertFalse(gate.onSample(scrolling = true, nearBottom = true))
  }

  @Test
  fun noUserScroll_doesNotTriggerEvenWhenListIsShortAndAlreadyNearBottom() {
    val gate = LoadMoreGate()
    assertFalse(gate.onSample(scrolling = false, nearBottom = true))
    assertFalse(gate.onSample(scrolling = false, nearBottom = true))
  }
}
