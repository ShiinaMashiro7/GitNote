package com.gitnote.app.core.designsystem.format

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round

/**
 * 计数缩写：1.2k / 3.4M，供角标、空间有限的计数场景使用。
 * 小于 1000 的数值原样输出，不带小数（1200 -> "1.2k"，1000 -> "1k"）。
 * 纯函数，不依赖 Android 资源或系统 Locale。
 */
fun formatCount(count: Long): String {
  val negative = count < 0
  val absolute = if (count == Long.MIN_VALUE) Long.MAX_VALUE.toDouble() else abs(count).toDouble()
  if (absolute < 1000.0) {
    return (if (negative) "-" else "") + absolute.toLong().toString()
  }
  val units = listOf("k", "M", "B", "T")
  var value = absolute
  var unitIndex = -1
  while (value >= 1000.0 && unitIndex < units.lastIndex) {
    value /= 1000.0
    unitIndex++
  }
  var rounded = round(value * 10.0) / 10.0
  // 999,950 这类四舍五入后会进位的值，直接提升到下一个单位，避免出现 "1000k"。
  if (rounded >= 1000.0 && unitIndex < units.lastIndex) {
    rounded /= 1000.0
    unitIndex++
  }
  val numberText =
    if (rounded == floor(rounded)) {
      rounded.toLong().toString()
    } else {
      String.format(Locale.US, "%.1f", rounded)
    }
  return (if (negative) "-" else "") + numberText + units[unitIndex]
}

/** [formatCount] 的 Int 便捷重载。 */
fun formatCount(count: Int): String = formatCount(count.toLong())

/**
 * 完整 Star 数字，按系统 Locale 分组（V2 卡片使用完整数字，例如 12,842）。
 * 纯函数；默认 Locale 下为逗号分组。
 */
fun formatStars(stars: Long): String = String.format(Locale.getDefault(), "%,d", stars)

/** [formatStars] 的 Int 便捷重载。 */
fun formatStars(stars: Int): String = formatStars(stars.toLong())
