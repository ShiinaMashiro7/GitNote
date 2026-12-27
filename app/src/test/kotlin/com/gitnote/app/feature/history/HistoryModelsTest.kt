package com.gitnote.app.feature.history

import com.gitnote.app.core.model.HistoryItem
import com.gitnote.app.core.model.Repository
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class HistoryModelsTest {

  private fun repo(id: Long, name: String = "repo-$id"): Repository =
    Repository(
      id = id,
      fullName = "northlab/$name",
      ownerLogin = "northlab",
      name = name,
      description = "description",
      language = "Kotlin",
      stars = id,
      forks = 0,
      topics = emptyList(),
      defaultBranch = "main",
      htmlUrl = "https://github.com/northlab/$name",
      licenseSpdx = null,
      isArchived = false,
      coverUrl = null,
      pushedAt = null,
      createdAt = null,
      updatedAt = null,
      fetchedAt = 0L,
    )

  private fun item(id: Long, viewedAt: Long, count: Int): HistoryItem =
    HistoryItem(repo = repo(id), lastViewedAt = viewedAt, viewCount = count)

  // ---------------------------------------------------------------------------
  // 去重
  // ---------------------------------------------------------------------------

  @Test
  fun `dedupeHistory keeps single occurrence of each repo with newest time and max view count`() {
    val items =
      listOf(
        item(1, viewedAt = 300L, count = 2),
        item(1, viewedAt = 200L, count = 5),
        item(2, viewedAt = 250L, count = 1),
        item(3, viewedAt = 100L, count = 4),
        item(2, viewedAt = 250L, count = 3),
      )

    val result = dedupeHistory(items)

    assertEquals(listOf(1L, 2L, 3L), result.map { it.repo.id })
    assertEquals(300L, result[0].lastViewedAt)
    assertEquals(5, result[0].viewCount)
    assertEquals(250L, result[1].lastViewedAt)
    assertEquals(3, result[1].viewCount)
    assertEquals(100L, result[2].lastViewedAt)
    assertEquals(4, result[2].viewCount)
  }

  @Test
  fun `dedupeHistory returns items sorted by lastViewedAt descending`() {
    val items = listOf(item(1, 100L, 1), item(2, 300L, 1), item(3, 200L, 1))
    assertEquals(listOf(2L, 3L, 1L), dedupeHistory(items).map { it.repo.id })
  }

  @Test
  fun `dedupeHistory keeps newer duplicate even when it appears later and prefers first on tie`() {
    val items = listOf(item(1, 100L, 1), item(1, 400L, 2), item(1, 400L, 7))
    val result = dedupeHistory(items)
    assertEquals(1, result.size)
    assertEquals(400L, result[0].lastViewedAt)
    // 同时间保留先出现的一条内容（viewCount 取最大 7）。
    assertEquals(7, result[0].viewCount)
  }

  @Test
  fun `dedupeHistory is a no-op for empty and single lists`() {
    assertEquals(emptyList<HistoryItem>(), dedupeHistory(emptyList()))
    val only = listOf(item(1, 10L, 2))
    assertEquals(only, dedupeHistory(only))
  }

  // ---------------------------------------------------------------------------
  // 相对时间（与 Library 相同的分段规则，使用 history 文案资源）
  // ---------------------------------------------------------------------------

  private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

  private fun at(
    year: Int,
    month: Int,
    day: Int,
    hour: Int = 12,
  ): Long = ZonedDateTime.of(year, month, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

  private val now = at(2026, 6, 15, 12)

  @Test
  fun `history relative time covers just now minutes hours yesterday days and dates`() {
    assertEquals(HistoryRelativeTime.JustNow, relativeTimeForHistory(now - 30_000L, now, zone))
    assertEquals(HistoryRelativeTime.JustNow, relativeTimeForHistory(now + 1_000L, now, zone))
    assertEquals(HistoryRelativeTime.MinutesAgo(5), relativeTimeForHistory(now - 5 * 60_000L, now, zone))
    assertEquals(HistoryRelativeTime.MinutesAgo(26), relativeTimeForHistory(now - 26 * 60_000L, now, zone))
    assertEquals(HistoryRelativeTime.HoursAgo(1), relativeTimeForHistory(now - 60 * 60_000L, now, zone))
    assertEquals(HistoryRelativeTime.Yesterday, relativeTimeForHistory(at(2026, 6, 14, 8), now, zone))
    assertEquals(HistoryRelativeTime.DaysAgo(3), relativeTimeForHistory(at(2026, 6, 12, 12), now, zone))
    assertEquals(
      HistoryRelativeTime.CalendarDate(null, 6, 8),
      relativeTimeForHistory(at(2026, 6, 8, 12), now, zone),
    )
    assertEquals(
      HistoryRelativeTime.CalendarDate(2025, 12, 31),
      relativeTimeForHistory(at(2025, 12, 31, 12), now, zone),
    )
  }

  // ---------------------------------------------------------------------------
  // UI 状态辅助属性
  // ---------------------------------------------------------------------------

  @Test
  fun `hasItems is true only after history is loaded and non-empty`() {
    assertEquals(false, HistoryUiState().hasItems)

    val loading = HistoryUiState(items = Observed.Loading)
    assertEquals(false, loading.hasItems)

    val failed = HistoryUiState(items = Observed.Failed(com.gitnote.app.core.common.AppError.Offline))
    assertEquals(false, failed.hasItems)

    val emptyLoaded = HistoryUiState(items = Observed.Loaded(emptyList()))
    assertEquals(false, emptyLoaded.hasItems)

    val withItems = HistoryUiState(items = Observed.Loaded(listOf(item(1, 10L, 1))))
    assertEquals(true, withItems.hasItems)
    assertNotNull(withItems.loadedItems.firstOrNull())
  }
}
