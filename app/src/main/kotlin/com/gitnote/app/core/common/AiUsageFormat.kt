package com.gitnote.app.core.common

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

/** 费用信息无效（非有限数、负数或超出可表示范围）时的占位文案。 */
const val AI_USAGE_UNKNOWN: String = "—"

private const val MICROS_PER_USD = 1_000_000L

/**
 * 把 Token 数格式化为带千分位分隔符的字符串（US 分组），例如 `1234567` → `"1,234,567"`。
 * 负数没有实际意义，按 0 处理。
 */
fun formatTokenCount(count: Long): String =
  NumberFormat.getIntegerInstance(Locale.US).format(count.coerceAtLeast(0L))

/**
 * 把服务商返回的美元费用格式化为 `$0.000123 USD`（固定 6 位小数，即微美元精度）。
 * 负数、NaN、Infinity 不是有效费用，返回 [AI_USAGE_UNKNOWN]，由 UI 显示“未返回”语义。
 */
fun formatUsd(usd: Double): String {
  if (!usd.isFinite() || usd < 0.0) return AI_USAGE_UNKNOWN
  val maxUsd = Long.MAX_VALUE.toDouble() / MICROS_PER_USD.toDouble()
  if (usd >= maxUsd) return AI_USAGE_UNKNOWN
  return formatUsdFromMicros((usd * MICROS_PER_USD).roundToLong())
}

/**
 * 把微美元（1e-6 USD）格式化为 `$0.000123 USD`，固定 6 位小数。
 * 负数或为负的费用无效，返回 [AI_USAGE_UNKNOWN]；0 是有效费用，显示 `$0.000000 USD`。
 */
fun formatUsdFromMicros(micros: Long): String {
  if (micros < 0L) return AI_USAGE_UNKNOWN
  val whole = micros / MICROS_PER_USD
  val fraction = micros % MICROS_PER_USD
  return "$$whole.${fraction.toString().padStart(6, '0')} USD"
}
