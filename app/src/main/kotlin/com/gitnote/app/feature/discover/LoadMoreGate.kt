package com.gitnote.app.feature.discover

/**
 * 触底自动加载的“一手势一次”闸门。
 *
 * - 一次拖动 / 惯性滑动开始时重新武装；
 * - 到达底部触发一次后立即解除，追加新页使 nearBottom 变成 false 不会自动重新武装；
 * - 必须等本次滑动结束、下一次滑动开始后才允许再次自动加载。
 *
 * 这样即使页脚仍在屏幕内、同一次惯性滑动又滑过了新追加的 24 条，也不会连续消耗多页。
 */
internal class LoadMoreGate {
  private var armed = false
  private var wasScrolling = false

  fun onSample(scrolling: Boolean, nearBottom: Boolean): Boolean {
    if (scrolling && !wasScrolling) armed = true
    wasScrolling = scrolling
    if (nearBottom && armed) {
      armed = false
      return true
    }
    return false
  }
}
