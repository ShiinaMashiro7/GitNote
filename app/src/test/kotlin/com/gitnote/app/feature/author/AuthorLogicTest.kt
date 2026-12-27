package com.gitnote.app.feature.author

import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.Repository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Author 排序/筛选/方向切换的纯函数单测（不依赖 Android、Room 或网络）。 */
class AuthorLogicTest {

  private fun card(
    id: Long,
    name: String,
    stars: Long = 0L,
    pushedAt: Long? = null,
    updatedAt: Long? = null,
    language: String? = "Kotlin",
    description: String? = null,
    topics: List<String> = emptyList(),
    archived: Boolean = false,
  ): RepoCard =
    RepoCard(
      repo =
        Repository(
          id = id,
          fullName = "owner/$name",
          ownerLogin = "owner",
          name = name,
          description = description,
          language = language,
          stars = stars,
          forks = 0L,
          topics = topics,
          defaultBranch = "main",
          htmlUrl = "https://github.com/owner/$name",
          licenseSpdx = null,
          isArchived = archived,
          coverUrl = null,
          pushedAt = pushedAt,
          createdAt = null,
          updatedAt = updatedAt,
          fetchedAt = 0L,
        ),
    )

  private fun names(cards: List<RepoCard>): List<String> = cards.map { it.repo.name }

  @Test
  fun starsDescending_tiesBrokenByName_togglingSameTabReverses() {
    val zeta = card(1, "zeta", stars = 10)
    val alpha = card(2, "alpha", stars = 10)
    val beta = card(3, "beta", stars = 5)
    val gamma = card(4, "gamma", stars = 1)
    val input = listOf(zeta, alpha, beta, gamma)

    val sameValue = sortAuthorRepos(input, AuthorSort(AuthorSortTab.STARS, descending = true))
    assertEquals(listOf("alpha", "zeta", "beta", "gamma"), names(sameValue))

    val ascending = sortAuthorRepos(input, AuthorSort(AuthorSortTab.STARS, descending = false))
    assertEquals(listOf("gamma", "beta", "alpha", "zeta"), names(ascending))

    // 入参顺序不应被修改。
    assertEquals(listOf("zeta", "alpha", "beta", "gamma"), names(input))
  }

  @Test
  fun updatedDescending_prefersPushedAt_fallsBackToUpdatedAt_putsMissingLast() {
    val pushedNewest = card(1, "pushed-newest", pushedAt = 300L, updatedAt = 10L)
    val fallback = card(2, "fallback", pushedAt = null, updatedAt = 250L)
    val tieB = card(3, "tie-b", pushedAt = 200L, updatedAt = 900L)
    val tieA = card(4, "tie-a", pushedAt = 200L, updatedAt = 999L)
    val oldest = card(5, "oldest", pushedAt = 100L, updatedAt = 500L)
    val missing = card(6, "missing", pushedAt = null, updatedAt = null)
    val input = listOf(tieB, missing, fallback, oldest, tieA, pushedNewest)

    val desc = sortAuthorRepos(input, AuthorSort(AuthorSortTab.UPDATED, descending = true))
    assertEquals(
      listOf("pushed-newest", "fallback", "tie-a", "tie-b", "oldest", "missing"),
      names(desc),
    )

    val asc = sortAuthorRepos(input, AuthorSort(AuthorSortTab.UPDATED, descending = false))
    assertEquals(
      listOf("oldest", "tie-a", "tie-b", "fallback", "pushed-newest", "missing"),
      names(asc),
    )
  }

  @Test
  fun nameSort_isCaseInsensitive_andTogglingReverses() {
    val beta = card(1, "beta")
    val alpha = card(2, "Alpha")
    val gamma = card(3, "gamma")
    val input = listOf(beta, alpha, gamma)

    val asc = sortAuthorRepos(input, AuthorSort.defaultFor(AuthorSortTab.NAME))
    assertEquals(listOf("Alpha", "beta", "gamma"), names(asc))

    val desc = sortAuthorRepos(input, AuthorSort.defaultFor(AuthorSortTab.NAME).toggled(AuthorSortTab.NAME))
    assertEquals(listOf("gamma", "beta", "Alpha"), names(desc))
  }

  @Test
  fun allTab_preservesRepositoryOrder_evenWhenClickedAgain() {
    val zeta = card(1, "zeta", stars = 1)
    val alpha = card(2, "alpha", stars = 100)
    val beta = card(3, "beta", stars = 50)
    val input = listOf(zeta, alpha, beta)

    val sorted = sortAuthorRepos(input, AuthorSort(AuthorSortTab.ALL, descending = false))
    assertEquals(names(input), names(sorted))

    val state = AuthorSort(AuthorSortTab.STARS, true).toggled(AuthorSortTab.ALL)
    assertEquals(AuthorSort(AuthorSortTab.ALL, true), state)
    assertEquals(state, state.toggled(AuthorSortTab.ALL))
  }

  @Test
  fun sortSelection_usesDefaultDirectionForNewTab_andFlipsCurrentTab() {
    val initial = AuthorSort()
    assertEquals(AuthorSortTab.STARS, initial.tab)
    assertTrue(initial.descending)

    val starsAsc = initial.toggled(AuthorSortTab.STARS)
    assertFalse(starsAsc.descending)

    val updated = starsAsc.toggled(AuthorSortTab.UPDATED)
    assertEquals(AuthorSortTab.UPDATED, updated.tab)
    assertTrue(updated.descending)

    val name = updated.toggled(AuthorSortTab.NAME)
    assertEquals(AuthorSortTab.NAME, name.tab)
    assertFalse(name.descending)

    val nameDesc = name.toggled(AuthorSortTab.NAME)
    assertTrue(nameDesc.descending)

    val starsAgain = nameDesc.toggled(AuthorSortTab.STARS)
    assertEquals(AuthorSortTab.STARS, starsAgain.tab)
    assertTrue(starsAgain.descending)
  }

  @Test
  fun filter_matchesQueryAcrossFields_andCombinesWithLanguage() {
    val kotlinNotes =
      card(1, "kotlin-notes", language = "Kotlin", description = "A notes app")
    val swiftKit =
      card(2, "swift-kit", language = "Swift", description = "Kotlin interop", topics = listOf("kotlin"))
    val javaLib = card(3, "java-lib", language = "Kotlin", description = "A Kotlin library")

    val all = listOf(kotlinNotes, swiftKit, javaLib)
    assertEquals(names(all), names(filterAuthorRepos(all, "KOTLIN", null)))
    assertEquals(listOf("kotlin-notes", "java-lib"), names(filterAuthorRepos(all, "", "kotlin")))
    assertEquals(listOf("kotlin-notes"), names(filterAuthorRepos(all, "  notes ", "Kotlin")))
    assertEquals(listOf("swift-kit"), names(filterAuthorRepos(all, "swift", null)))
    // fullName 也可搜索，并允许前导 @。
    assertEquals(names(all), names(filterAuthorRepos(all, "@owner", null)))
    assertTrue(filterAuthorRepos(all, "not-there", null).isEmpty())
  }

  @Test
  fun filterAppliesBeforeSort() {
    val zetaSwift = card(1, "zeta", stars = 100, language = "Swift")
    val alphaKotlin = card(2, "alpha", stars = 10, language = "Kotlin")
    val betaKotlin = card(3, "beta", stars = 5, language = "Kotlin")

    val filtered = filterAuthorRepos(listOf(zetaSwift, alphaKotlin, betaKotlin), "", "Kotlin")
    val sorted = sortAuthorRepos(filtered, AuthorSort(AuthorSortTab.STARS, descending = true))
    assertEquals(listOf("alpha", "beta"), names(sorted))
  }

  @Test
  fun availableLanguages_areTrimmedDistinctAndSorted() {
    val cards =
      listOf(
        card(1, "a", language = "Kotlin"),
        card(2, "b", language = "kotlin"),
        card(3, "c", language = "Swift"),
        card(4, "d", language = "  Go "),
        card(5, "e", language = null),
        card(6, "f", language = "  "),
      )
    assertEquals(listOf("Go", "Kotlin", "Swift"), availableLanguages(cards))
  }

  @Test
  fun effectiveUpdatedAt_usesPushedAtFirst() {
    assertEquals(20L, effectiveUpdatedAt(card(1, "a", pushedAt = 20L, updatedAt = 10L).repo))
    assertEquals(10L, effectiveUpdatedAt(card(2, "b", pushedAt = null, updatedAt = 10L).repo))
    assertEquals(null, effectiveUpdatedAt(card(3, "c", pushedAt = null, updatedAt = null).repo))
  }
}
