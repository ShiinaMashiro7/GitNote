package com.gitnote.app.feature.library

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryTimeTest {

  private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

  private fun at(
    year: Int,
    month: Int,
    day: Int,
    hour: Int = 12,
    minute: Int = 0,
  ): Long =
    ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

  private val now = at(2026, 6, 15, 12, 0)

  @Test
  fun `under one minute or future timestamp is just now`() {
    assertEquals(RelativeTime.JustNow, relativeTime(now - 30_000L, now, zone))
    assertEquals(RelativeTime.JustNow, relativeTime(now, now, zone))
    assertEquals(RelativeTime.JustNow, relativeTime(now + 60_000L, now, zone))
  }

  @Test
  fun `minutes and hours are computed from elapsed time`() {
    assertEquals(RelativeTime.MinutesAgo(5), relativeTime(now - 5 * 60_000L, now, zone))
    assertEquals(RelativeTime.MinutesAgo(59), relativeTime(now - 59 * 60_000L, now, zone))
    assertEquals(RelativeTime.HoursAgo(1), relativeTime(now - 60 * 60_000L, now, zone))
    assertEquals(RelativeTime.HoursAgo(23), relativeTime(now - 23 * 60 * 60_000L, now, zone))
  }

  @Test
  fun `previous calendar day beyond 24 hours is yesterday`() {
    // 昨天 08:00 → 28 小时前。
    assertEquals(RelativeTime.Yesterday, relativeTime(at(2026, 6, 14, 8, 0), now, zone))
  }

  @Test
  fun `two to six days ago are days ago`() {
    assertEquals(RelativeTime.DaysAgo(2), relativeTime(at(2026, 6, 13, 12, 0), now, zone))
    assertEquals(RelativeTime.DaysAgo(3), relativeTime(at(2026, 6, 12, 12, 0), now, zone))
    assertEquals(RelativeTime.DaysAgo(6), relativeTime(at(2026, 6, 9, 12, 0), now, zone))
  }

  @Test
  fun `seven days or more becomes a calendar date without year within same year`() {
    assertEquals(RelativeTime.CalendarDate(null, 6, 8), relativeTime(at(2026, 6, 8, 12, 0), now, zone))
    assertEquals(RelativeTime.CalendarDate(null, 1, 1), relativeTime(at(2026, 1, 1, 12, 0), now, zone))
  }

  @Test
  fun `previous year date includes year`() {
    assertEquals(
      RelativeTime.CalendarDate(2025, 12, 31),
      relativeTime(at(2025, 12, 31, 12, 0), now, zone),
    )
  }

  @Test
  fun `cross-day hours are still measured by elapsed time`() {
    // 今天 12:00 与昨天 20:00 相差 16 小时 → 按小时展示（不足 24 小时）。
    assertEquals(RelativeTime.HoursAgo(16), relativeTime(at(2026, 6, 14, 20, 0), now, zone))
  }
}
