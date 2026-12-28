package com.gitnote.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Test

/** AI 用量展示的纯格式化规则：千分位 Token、微美元换算、0 费用与未知费用。 */
class AiUsageFormatTest {

  @Test
  fun tokenCountUsesThousandsSeparators() {
    assertEquals("0", formatTokenCount(0L))
    assertEquals("7", formatTokenCount(7L))
    assertEquals("999", formatTokenCount(999L))
    assertEquals("1,000", formatTokenCount(1_000L))
    assertEquals("1,234", formatTokenCount(1_234L))
    assertEquals("1,234,567", formatTokenCount(1_234_567L))
    assertEquals("1,000,000,000", formatTokenCount(1_000_000_000L))
  }

  @Test
  fun negativeTokenCountIsTreatedAsZero() {
    assertEquals("0", formatTokenCount(-1L))
    assertEquals("0", formatTokenCount(Long.MIN_VALUE))
  }

  @Test
  fun microsAreFormattedAsUsdWithSixDecimals() {
    assertEquals("$0.000000 USD", formatUsdFromMicros(0L))
    assertEquals("$0.000001 USD", formatUsdFromMicros(1L))
    assertEquals("$0.000123 USD", formatUsdFromMicros(123L))
    assertEquals("$0.500000 USD", formatUsdFromMicros(500_000L))
    assertEquals("$1.000000 USD", formatUsdFromMicros(1_000_000L))
    assertEquals("$1.234567 USD", formatUsdFromMicros(1_234_567L))
    assertEquals("$1000.000000 USD", formatUsdFromMicros(1_000_000_000L))
  }

  @Test
  fun usdDoubleIsRoundedToMicros() {
    assertEquals("$0.000123 USD", formatUsd(0.000123))
    assertEquals("$0.000000 USD", formatUsd(0.0))
    assertEquals("$1.500000 USD", formatUsd(1.5))
    assertEquals("$0.000000 USD", formatUsd(0.0000004))
    assertEquals("$0.000001 USD", formatUsd(0.0000005))
    assertEquals("$0.000002 USD", formatUsd(0.0000019))
  }

  @Test
  fun knownZeroCostIsShownAsZeroNotUnknown() {
    assertEquals("$0.000000 USD", formatUsdFromMicros(0L))
    assertEquals("$0.000000 USD", formatUsd(0.0))
  }

  @Test
  fun invalidCostFallsBackToUnknownPlaceholder() {
    assertEquals(AI_USAGE_UNKNOWN, formatUsdFromMicros(-1L))
    assertEquals(AI_USAGE_UNKNOWN, formatUsd(-0.000001))
    assertEquals(AI_USAGE_UNKNOWN, formatUsd(Double.NaN))
    assertEquals(AI_USAGE_UNKNOWN, formatUsd(Double.POSITIVE_INFINITY))
    assertEquals(AI_USAGE_UNKNOWN, formatUsd(Double.NEGATIVE_INFINITY))
    assertEquals(AI_USAGE_UNKNOWN, formatUsd(Double.MAX_VALUE))
  }
}
