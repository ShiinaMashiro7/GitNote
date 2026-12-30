package com.gitnote.app.feature.discover

/** 一次触摸拖动和它随后的惯性滑动最多消费一次。 */
internal class LoadMoreGate {
  private var armed = false

  fun onDragStarted() {
    armed = true
  }

  fun onGestureFinished() {
    armed = false
  }

  fun consume(forward: Boolean, atBottom: Boolean): Boolean {
    if (!armed || !forward || !atBottom) return false
    armed = false
    return true
  }
}
