package com.gitnote.app.feature.library

import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.Repository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySortTest {

  // ---------------------------------------------------------------------------
  // 测试数据
  // ---------------------------------------------------------------------------

  private fun card(
    id: Long,
    name: String,
    owner: String = "northlab",
    description: String? = null,
    stars: Long = 0,
    pushedAt: Long? = null,
    updatedAt: Long? = null,
    saved: Boolean = true,
    starred: Boolean = false,
    hasUpdate: Boolean = false,
  ): RepoCard {
    val repo =
      Repository(
        id = id,
        fullName = "$owner/$name",
        ownerLogin = owner,
        name = name,
        description = description,
        language = "Kotlin",
        stars = stars,
        forks = 0,
        topics = emptyList(),
        defaultBranch = "main",
        htmlUrl = "https://github.com/$owner/$name",
        licenseSpdx = null,
        isArchived = false,
        coverUrl = null,
        pushedAt = pushedAt,
        createdAt = null,
        updatedAt = updatedAt,
        fetchedAt = 0L,
      )
    return RepoCard(
      repo = repo,
      saved = saved,
      starred = starred,
      hasUpdate = hasUpdate,
    )
  }

  private fun names(cards: List<RepoCard>): List<String> = cards.map { it.repo.name }

  // ---------------------------------------------------------------------------
  // 搜索
  // ---------------------------------------------------------------------------

  @Test
  fun `search matches title author and description case-insensitively`() {
    val cards =
      listOf(
        card(1, "Daylight", owner = "northlab", description = "日落壁纸"),
        card(2, "Echo", owner = "waves", description = "Meeting notes with timestamps"),
        card(3, "Orbit", owner = "northlab", description = "可拖拽的太阳系"),
      )

    assertEquals(listOf("Daylight"), names(filterAndSortLibrary(cards, "daylight", LibrarySort(LibrarySortKey.SAVED_AT, true), false)))
    assertEquals(listOf("Echo"), names(filterAndSortLibrary(cards, "MEETING", LibrarySort(LibrarySortKey.SAVED_AT, true), false)))
    assertEquals(listOf("Daylight", "Orbit"), names(filterAndSortLibrary(cards, "NORTHLAB", LibrarySort(LibrarySortKey.SAVED_AT, true), false)))
    assertEquals(listOf("Orbit"), names(filterAndSortLibrary(cards, "太阳系", LibrarySort(LibrarySortKey.SAVED_AT, true), false)))
    assertTrue(filterAndSortLibrary(cards, "does-not-exist", LibrarySort(LibrarySortKey.SAVED_AT, true), false).isEmpty())
  }

  @Test
  fun `search ignores blank query and leading at sign for author login`() {
    val cards = listOf(card(1, "Daylight", owner = "northlab"), card(2, "Echo", owner = "waves"))

    assertEquals(listOf("Daylight", "Echo"), names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.SAVED_AT, true), false)))
    assertEquals(listOf("Daylight", "Echo"), names(filterAndSortLibrary(cards, "   ", LibrarySort(LibrarySortKey.SAVED_AT, true), false)))
    assertEquals(listOf("Daylight"), names(filterAndSortLibrary(cards, " @NorthLab ", LibrarySort(LibrarySortKey.SAVED_AT, true), false)))
    // "@" 本身不应把所有结果过滤掉（去除前缀后为空查询）。
    assertEquals(2, filterAndSortLibrary(cards, "@", LibrarySort(LibrarySortKey.SAVED_AT, true), false).size)
  }

  @Test
  fun `search handles cards without description`() {
    val cards = listOf(card(1, "Alpha", description = null), card(2, "Beta", description = "notes"))
    assertEquals(listOf("Alpha"), names(filterAndSortLibrary(cards, "alpha", LibrarySort(LibrarySortKey.SAVED_AT, true), false)))
    assertEquals(listOf("Beta"), names(filterAndSortLibrary(cards, "notes", LibrarySort(LibrarySortKey.SAVED_AT, true), false)))
  }

  // ---------------------------------------------------------------------------
  // “有更新”筛选
  // ---------------------------------------------------------------------------

  @Test
  fun `updatesOnly keeps only cards with hasUpdate`() {
    val cards =
      listOf(
        card(1, "Alpha", hasUpdate = true),
        card(2, "Beta", hasUpdate = false),
        card(3, "Gamma", hasUpdate = true),
      )
    assertEquals(listOf("Alpha", "Gamma"), names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.SAVED_AT, true), true)))
    assertEquals(3, filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.SAVED_AT, true), false).size)
    assertEquals(2, libraryUpdateCount(cards))
  }

  @Test
  fun `search and updatesOnly combine`() {
    val cards =
      listOf(
        card(1, "Alpha", hasUpdate = true),
        card(2, "Alpha Tool", hasUpdate = false),
        card(3, "Beta", hasUpdate = true),
      )
    assertEquals(listOf("Alpha"), names(filterAndSortLibrary(cards, "alpha", LibrarySort(LibrarySortKey.SAVED_AT, true), true)))
    assertTrue(filterAndSortLibrary(cards, "beta", LibrarySort(LibrarySortKey.SAVED_AT, true), false).isNotEmpty())
    assertTrue(filterAndSortLibrary(listOf(card(1, "Alpha", hasUpdate = false)), "alpha", LibrarySort(LibrarySortKey.SAVED_AT, true), true).isEmpty())
  }

  // ---------------------------------------------------------------------------
  // 排序：收藏时间
  // ---------------------------------------------------------------------------

  @Test
  fun `savedAt descending preserves repository saved order and ascending reverses it`() {
    // 仓库 observeSavedRepos() 已按 saved_at DESC 返回：[最新, 中间, 最早]。
    val cards = listOf(card(10, "Newest"), card(20, "Middle"), card(30, "Oldest"))

    assertEquals(
      listOf("Newest", "Middle", "Oldest"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.SAVED_AT, descending = true), false)),
    )
    assertEquals(
      listOf("Oldest", "Middle", "Newest"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.SAVED_AT, descending = false), false)),
    )
  }

  @Test
  fun `savedAt sort applies after filtering`() {
    // 仓库顺序：[Newest, Middle, Oldest]；只有 Middle 与 Oldest 有更新。
    val cards =
      listOf(
        card(10, "Newest", hasUpdate = false),
        card(20, "Middle", hasUpdate = true),
        card(30, "Oldest", hasUpdate = true),
      )
    assertEquals(
      listOf("Middle", "Oldest"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.SAVED_AT, descending = true), true)),
    )
    assertEquals(
      listOf("Oldest", "Middle"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.SAVED_AT, descending = false), true)),
    )
  }

  // ---------------------------------------------------------------------------
  // 排序：更新时间（pushedAt 优先，updatedAt 回退，缺失始终置后）
  // ---------------------------------------------------------------------------

  @Test
  fun `updatedAt descending uses pushedAt then updatedAt and puts missing last`() {
    val cards =
      listOf(
        card(1, "Missing", pushedAt = null, updatedAt = null),
        card(2, "Old", pushedAt = 1_000L),
        card(3, "Newest", pushedAt = 3_000L),
        card(4, "Fallback", pushedAt = null, updatedAt = 2_000L),
      )
    assertEquals(
      listOf("Newest", "Fallback", "Old", "Missing"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.UPDATED_AT, descending = true), false)),
    )
  }

  @Test
  fun `updatedAt ascending still puts missing last`() {
    val cards =
      listOf(
        card(1, "Missing", pushedAt = null, updatedAt = null),
        card(2, "Old", pushedAt = 1_000L),
        card(3, "Newest", pushedAt = 3_000L),
        card(4, "Fallback", pushedAt = null, updatedAt = 2_000L),
      )
    assertEquals(
      listOf("Old", "Fallback", "Newest", "Missing"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.UPDATED_AT, descending = false), false)),
    )
  }

  @Test
  fun `updatedAt prefers pushedAt over updatedAt`() {
    val cards =
      listOf(
        card(1, "PushedNewer", pushedAt = 5_000L, updatedAt = 1_000L),
        card(2, "UpdatedNewer", pushedAt = 2_000L, updatedAt = 9_000L),
      )
    assertEquals(
      listOf("PushedNewer", "UpdatedNewer"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.UPDATED_AT, descending = true), false)),
    )
  }

  // ---------------------------------------------------------------------------
  // 排序：Star 数 / 名称 / 稳定性
  // ---------------------------------------------------------------------------

  @Test
  fun `stars sort descending and ascending with name tie-break`() {
    val cards =
      listOf(
        card(1, "Beta", stars = 10),
        card(2, "Alpha", stars = 10),
        card(3, "Gamma", stars = 30),
        card(4, "Delta", stars = 5),
      )
    assertEquals(
      listOf("Gamma", "Alpha", "Beta", "Delta"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.STARS, descending = true), false)),
    )
    assertEquals(
      listOf("Delta", "Alpha", "Beta", "Gamma"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.STARS, descending = false), false)),
    )
  }

  @Test
  fun `name sort is case-insensitive and reversible`() {
    val cards = listOf(card(1, "orbit"), card(2, "Daylight"), card(3, "echo"), card(4, "Alpha"))
    assertEquals(
      listOf("Alpha", "Daylight", "echo", "orbit"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.NAME, descending = false), false)),
    )
    assertEquals(
      listOf("orbit", "echo", "Daylight", "Alpha"),
      names(filterAndSortLibrary(cards, "", LibrarySort(LibrarySortKey.NAME, descending = true), false)),
    )
  }

  @Test
  fun `sort result is deterministic for identical values regardless of input order`() {
    val firstOrder = listOf(card(1, "Same"), card(2, "Same"), card(3, "Same"))
    val secondOrder = listOf(card(3, "Same"), card(1, "Same"), card(2, "Same"))
    val sort = LibrarySort(LibrarySortKey.STARS, descending = true)

    assertEquals(
      listOf(1L, 2L, 3L),
      filterAndSortLibrary(firstOrder, "", sort, false).map { it.repo.id },
    )
    assertEquals(
      listOf(1L, 2L, 3L),
      filterAndSortLibrary(secondOrder, "", sort, false).map { it.repo.id },
    )
  }

  // ---------------------------------------------------------------------------
  // 默认排序与交互（sort chip 选择 / 反向）
  // ---------------------------------------------------------------------------

  @Test
  fun `default sorts and available keys depend on source`() {
    assertEquals(LibrarySort(LibrarySortKey.SAVED_AT, descending = true), defaultSortFor(LibrarySource.SAVED))
    assertEquals(LibrarySort(LibrarySortKey.UPDATED_AT, descending = true), defaultSortFor(LibrarySource.STAR))

    assertEquals(
      listOf(LibrarySortKey.SAVED_AT, LibrarySortKey.UPDATED_AT, LibrarySortKey.STARS, LibrarySortKey.NAME),
      sortKeysFor(LibrarySource.SAVED),
    )
    assertEquals(
      listOf(LibrarySortKey.UPDATED_AT, LibrarySortKey.STARS, LibrarySortKey.NAME),
      sortKeysFor(LibrarySource.STAR),
    )
  }

  @Test
  fun `chooseSort toggles direction when clicking current key and uses default direction for new keys`() {
    val initial = LibrarySort(LibrarySortKey.SAVED_AT, descending = true)

    // 再点当前字段：反向。
    assertEquals(LibrarySort(LibrarySortKey.SAVED_AT, descending = false), chooseSort(initial, LibrarySortKey.SAVED_AT))
    // 点其它字段：默认方向（更新时间 / Star 数降序）。
    assertEquals(
      LibrarySort(LibrarySortKey.UPDATED_AT, descending = true),
      chooseSort(initial, LibrarySortKey.UPDATED_AT),
    )
    assertEquals(LibrarySort(LibrarySortKey.STARS, descending = true), chooseSort(initial, LibrarySortKey.STARS))
    // 名称默认升序。
    assertEquals(LibrarySort(LibrarySortKey.NAME, descending = false), chooseSort(initial, LibrarySortKey.NAME))
    // 再点名称：反向。
    assertEquals(
      LibrarySort(LibrarySortKey.NAME, descending = true),
      chooseSort(LibrarySort(LibrarySortKey.NAME, descending = false), LibrarySortKey.NAME),
    )
  }

  @Test
  fun `defaultDescendingFor is false only for name`() {
    assertTrue(defaultDescendingFor(LibrarySortKey.SAVED_AT))
    assertTrue(defaultDescendingFor(LibrarySortKey.UPDATED_AT))
    assertTrue(defaultDescendingFor(LibrarySortKey.STARS))
    assertFalse(defaultDescendingFor(LibrarySortKey.NAME))
  }

  @Test
  fun `empty list stays empty`() {
    assertTrue(filterAndSortLibrary(emptyList(), "alpha", LibrarySort(LibrarySortKey.STARS, true), true).isEmpty())
  }

  @Test
  fun `single item is returned without modification`() {
    val only = card(1, "Alpha", hasUpdate = true)
    assertEquals(listOf(only), filterAndSortLibrary(listOf(only), "", LibrarySort(LibrarySortKey.NAME, true), true))
  }
}
