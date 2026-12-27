package com.gitnote.app.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.SearchSort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 搜索页缓存读写、保序替换、事务原子性、TTL 清理与作者仓库查询。 */
@RunWith(AndroidJUnit4::class)
class SearchCacheTest {
  private lateinit var context: Context
  private lateinit var db: GitNoteDatabase

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = GitNoteDatabase.buildInMemory(context)
  }

  @After
  fun tearDown() {
    db.close()
  }

  private suspend fun seedRepos(vararg ids: Long) {
    for (id in ids) db.repoDao().insertRepo(Fixtures.repo(id))
  }

  @Test
  fun replacePageWithRepoIds_preservesPositionOrder_andReplacesOldItems(): Unit = runBlocking {
    seedRepos(1, 2, 3)
    val t = Fixtures.T0
    val key = Fixtures.searchCacheKey("kotlin", 1)
    db.searchDao().replacePageWithRepoIds(Fixtures.searchPage(key), listOf(3L, 1L, 2L))

    var items = db.searchDao().getItems(key)
    assertEquals(listOf(0, 1, 2), items.map { it.position })
    assertEquals(listOf(3L, 1L, 2L), items.map { it.repoId })
    var page = db.searchDao().getPage(key)!!
    assertEquals(key, page.cacheKey)
    assertEquals("kotlin", page.queryText)
    assertEquals(1, page.page)
    assertEquals("best-match", page.sort)
    assertEquals(24, page.perPage)
    assertEquals(100, page.totalCount)
    assertFalse(page.incompleteResults)
    assertEquals(t, page.fetchedAt)
    assertEquals(t + StorageDefaults.SEARCH_TTL_MS, page.expiresAt)
    assertEquals(page, db.searchDao().observePage(key).first())
    assertEquals(listOf(3L, 1L, 2L), db.feedDao().getFeed(key).map { it.repo.repoId })

    // 同 key 再次写入：页头更新、旧 items 全部替换、position 重新从 0 递增
    db.searchDao().replacePageWithRepoIds(
      Fixtures.searchPage(
        key, totalCount = 2, incompleteResults = true,
        fetchedAt = t + 60, expiresAt = t + 60 + StorageDefaults.SEARCH_TTL_MS,
      ),
      listOf(2L, 3L),
    )
    items = db.searchDao().getItems(key)
    assertEquals(listOf(2L, 3L), items.map { it.repoId })
    assertEquals(listOf(0, 1), items.map { it.position })
    page = db.searchDao().getPage(key)!!
    assertEquals(2, page.totalCount)
    assertTrue(page.incompleteResults)
    assertEquals(t + 60, page.fetchedAt)
    assertEquals(t + 60 + StorageDefaults.SEARCH_TTL_MS, page.expiresAt)
    assertEquals(1, db.searchDao().countPages())
    assertEquals(listOf(2L, 3L), db.feedDao().getFeed(key).map { it.repo.repoId })

    // 空结果也是有效缓存页：页头保留、无 item、信息流为空
    db.searchDao().replacePageWithRepoIds(page.copy(totalCount = 0, incompleteResults = false), emptyList())
    assertTrue(db.searchDao().getItems(key).isEmpty())
    assertTrue(db.feedDao().getFeed(key).isEmpty())
    assertNotNull(db.searchDao().getPage(key))

    // 按 (query_text, page, sort, per_page) 元组查找
    assertEquals(key, db.searchDao().findPageByTuple("kotlin", 1, "best-match", 24)?.cacheKey)
    assertNull(db.searchDao().findPageByTuple("kotlin", 1, "stars", 24))
    assertNull(db.searchDao().findPageByTuple("kotlin", 2, "best-match", 24))
    assertNull(db.searchDao().findPageByTuple("kotlin", 1, "best-match", 30))
  }

  @Test
  fun replacePage_isAtomicOnConstraintViolations_andValidatesCacheKey(): Unit = runBlocking {
    seedRepos(1, 2)
    val key = Fixtures.searchCacheKey("kotlin", 1)
    val page = Fixtures.searchPage(key)
    db.searchDao().replacePageWithRepoIds(page, listOf(1L, 2L))

    // 同页重复仓库（UNIQUE(cache_key, repo_id)）→ 整个替换事务回滚，旧 items 保留
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.searchDao().replacePage(page, listOf(Fixtures.item(key, 0, 1), Fixtures.item(key, 1, 1))) }
    }
    assertEquals(listOf(1L, 2L), db.searchDao().getItems(key).map { it.repoId })

    // position 100 被触发器拒绝 → 回滚
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.searchDao().replacePage(page, listOf(Fixtures.item(key, 0, 2), Fixtures.item(key, 100, 1))) }
    }
    assertEquals(listOf(1L, 2L), db.searchDao().getItems(key).map { it.repoId })

    // repo 不存在（外键 RESTRICT）→ 回滚
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.searchDao().replacePageWithRepoIds(page, listOf(1L, 999L)) }
    }
    assertEquals(listOf(1L, 2L), db.searchDao().getItems(key).map { it.repoId })

    // items 的 cacheKey 与页头不一致：参数校验失败，不写库
    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { db.searchDao().replacePage(page, listOf(Fixtures.item("x".repeat(64), 0, 1))) }
    }
    assertEquals(listOf(1L, 2L), db.searchDao().getItems(key).map { it.repoId })
  }

  @Test
  fun searchKey_withSortAndPerPage_roundTrip(): Unit = runBlocking {
    seedRepos(1, 2)
    val keyStars = Fixtures.searchCacheKey("kotlin android", 2, SearchSort.STARS, 50)
    val page = Fixtures.searchPage(keyStars, queryText = "kotlin android", page = 2, sort = "stars", perPage = 50)
    db.searchDao().replacePageWithRepoIds(page, listOf(2L, 1L))
    assertEquals(page, db.searchDao().getPage(keyStars))
    assertEquals(listOf(2L, 1L), db.feedDao().getFeed(keyStars).map { it.repo.repoId })
    assertEquals(keyStars, db.searchDao().findPageByTuple("kotlin android", 2, "stars", 50)?.cacheKey)
  }

  @Test
  fun deletingSearchPage_cascadesItems_butKeepsRepos(): Unit = runBlocking {
    seedRepos(1, 2, 3)
    val key1 = Fixtures.searchCacheKey("kotlin", 1)
    val key2 = Fixtures.searchCacheKey("android", 1)
    db.searchDao().replacePageWithRepoIds(Fixtures.searchPage(key1, queryText = "kotlin"), listOf(1L, 2L))
    db.searchDao().replacePageWithRepoIds(Fixtures.searchPage(key2, queryText = "android"), listOf(2L, 3L))

    assertEquals(1, db.searchDao().deletePage(key1))
    assertNull(db.searchDao().getPage(key1))
    assertTrue(db.searchDao().getItems(key1).isEmpty())
    assertTrue(db.feedDao().getFeed(key1).isEmpty())
    assertEquals(listOf(2L, 3L), db.searchDao().getItems(key2).map { it.repoId })
    assertEquals(3, db.repoDao().countRepos()) // 删除页不删仓库
    assertEquals(0, db.searchDao().deletePage(key1))

    assertEquals(1, db.searchDao().deleteAllPages())
    assertEquals(0, db.searchDao().countPages())
    assertEquals(0, RawSql.count(db, "search_page_item"))
    assertEquals(3, db.repoDao().countRepos())
    RawSql.assertForeignKeyCheckClean(db)
  }

  @Test
  fun deleteExpiredPages_onlyRemovesExpiredPages_andCascadesItems(): Unit = runBlocking {
    seedRepos(1)
    val t = Fixtures.T0
    val freshKey = Fixtures.searchCacheKey("fresh", 1)
    val expiredKey = Fixtures.searchCacheKey("expired", 1)
    db.searchDao().replacePageWithRepoIds(
      Fixtures.searchPage(freshKey, queryText = "fresh", fetchedAt = t, expiresAt = t + 1_000), listOf(1L),
    )
    db.searchDao().replacePageWithRepoIds(
      Fixtures.searchPage(expiredKey, queryText = "expired", fetchedAt = t, expiresAt = t + 500), listOf(1L),
    )

    // expires_at == now 视为未过期（仅严格小于 now 的被删）
    assertEquals(0, db.searchDao().deleteExpiredPages(t + 500))
    assertEquals(2, db.searchDao().countPages())
    assertEquals(1, db.searchDao().deleteExpiredPages(t + 501))
    assertNull(db.searchDao().getPage(expiredKey))
    assertTrue(db.searchDao().getItems(expiredKey).isEmpty())
    assertNotNull(db.searchDao().getPage(freshKey))
    assertEquals(listOf(1L), db.searchDao().getItems(freshKey).map { it.repoId })
  }

  @Test
  fun authorRepos_queryByOwnerLogin_caseInsensitiveAndSorted(): Unit = runBlocking {
    db.repoDao().insertRepo(
      Fixtures.repo(1, fullName = "OctoCat/alpha", ownerLogin = "OctoCat", repoName = "alpha", stars = 10, pushedAt = 300L),
    )
    db.repoDao().insertRepo(
      Fixtures.repo(2, fullName = "octocat/beta", ownerLogin = "octocat", repoName = "beta", stars = 50, pushedAt = 100L),
    )
    db.repoDao().insertRepo(
      Fixtures.repo(3, fullName = "OCTOCAT/gamma", ownerLogin = "OCTOCAT", repoName = "gamma", stars = 50, pushedAt = 200L),
    )
    db.repoDao().insertRepo(
      Fixtures.repo(4, fullName = "other/delta", ownerLogin = "other", repoName = "delta", stars = 999, pushedAt = 999L),
    )

    // 全部/最热：按 stargazers_count DESC，其次 full_name NOCASE ASC
    val all = db.repoDao().getAuthorRepos("octocat", AuthorRepoSort.ALL.apiValue)
    assertEquals(listOf(2L, 3L, 1L), all.map { it.repo.repoId })
    assertEquals(all, db.repoDao().observeAuthorRepos("octocat", AuthorRepoSort.ALL.apiValue).first())
    assertEquals(all, db.repoDao().getAuthorRepos("  OCTOCAT ", AuthorRepoSort.ALL.apiValue))
    assertEquals(all, db.repoDao().getAuthorRepos("OctoCat", AuthorRepoSort.STARS.apiValue))

    // 最近更新：pushed_at DESC
    val updated = db.repoDao().getAuthorRepos("octocat", AuthorRepoSort.UPDATED.apiValue)
    assertEquals(listOf(1L, 3L, 2L), updated.map { it.repo.repoId })

    // 作者仓库卡片带本地状态/Star 状态
    db.localStateDao().setSaved(2, true, Fixtures.T0)
    db.starDao().confirmStarStatus(2, true, Fixtures.T0 + 1)
    val cards = db.repoDao().getAuthorRepos("octocat", AuthorRepoSort.ALL.apiValue)
    assertTrue(cards.first { it.repo.repoId == 2L }.saved)
    assertTrue(cards.first { it.repo.repoId == 2L }.starred)
    assertFalse(cards.first { it.repo.repoId == 1L }.saved)

    assertEquals(3, db.repoDao().getAuthorRepos("octocat", AuthorRepoSort.ALL.apiValue).size)
    assertEquals(1, db.repoDao().getAuthorRepos("other", AuthorRepoSort.ALL.apiValue).size)
    assertTrue(db.repoDao().getAuthorRepos("nobody", AuthorRepoSort.ALL.apiValue).isEmpty())
    assertEquals(3, db.repoDao().getReposByOwner("OCTOCAT").size)

    // 作者仓库列表也可落入 search_page_cache（query_text = author:{login}）
    val key = com.gitnote.app.core.common.CacheKeys.authorCacheKey("octocat", 1, AuthorRepoSort.STARS)
    val queryText = com.gitnote.app.core.common.CacheKeys.authorQueryText("OctoCat")
    db.searchDao().replacePageWithRepoIds(
      Fixtures.searchPage(key, queryText = queryText, sort = AuthorRepoSort.STARS.apiValue),
      listOf(2L, 3L, 1L),
    )
    assertEquals(listOf(2L, 3L, 1L), db.feedDao().getFeed(key).map { it.repo.repoId })
    assertEquals(key, db.searchDao().findPageByTuple("author:octocat", 1, "stars", 24)?.cacheKey)
  }
}
