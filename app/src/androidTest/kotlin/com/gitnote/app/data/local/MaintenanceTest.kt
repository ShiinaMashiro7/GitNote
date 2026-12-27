package com.gitnote.app.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 清理缓存/清除个人数据/登出清理/占用统计/容量裁剪。 */
@RunWith(AndroidJUnit4::class)
class MaintenanceTest {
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

  private fun assertForeignKeyCheckClean() {
    RawSql.assertForeignKeyCheckClean(db)
  }

  @Test
  fun clearCaches_keepsUserDataAndAnchorRepos_deletesCachesAndOrphans(): Unit = runBlocking {
    seedRepos(1, 2, 3, 4, 5, 6, 7, 8, 9)
    val t = Fixtures.T0
    val key = Fixtures.searchCacheKey("kotlin", 1)

    // R1：仅本地收藏（+ update_state）；同时带 README 与 AI 缓存（缓存应被清掉）
    db.localStateDao().setSaved(1, true, t + 1)
    db.readmeDao().saveReadme(Fixtures.readme(1, Fixtures.README_SHA_A))
    db.aiCacheDao().insert(Fixtures.aiSummary("1".repeat(64), 1, Fixtures.README_SHA_A))
    db.aiCacheDao().insert(Fixtures.aiMeta("2".repeat(64), 1))
    // R2：仅隐藏
    db.localStateDao().setHidden(2, true, t + 2)
    // R3：Star（+ update_state）
    db.starDao().confirmStarStatus(3, true, t + 3)
    // R4：仅备注
    val noteId = db.noteDao().addNote(4, "keep me", t + 4)
    // R5：仅浏览历史
    db.historyDao().recordView(5, t + 5)
    // R6：仅 update_state（异常遗留，但仍受 RESTRICT 保护）
    db.updateStateDao().ensureTracked(6, t + 6)
    // R7：纯孤儿仓库，带 README + AI（含 meta）
    db.readmeDao().saveReadme(Fixtures.readme(7, Fixtures.README_SHA_A))
    db.aiCacheDao().insert(Fixtures.aiSummary("7".repeat(64), 7, Fixtures.README_SHA_A))
    db.aiCacheDao().insert(Fixtures.aiMeta("8".repeat(64), 7))
    // R8：仅被搜索页引用；R9：搜索页引用 + 本地收藏
    db.searchDao().replacePageWithRepoIds(Fixtures.searchPage(key), listOf(8L, 9L))
    db.localStateDao().setSaved(9, true, t + 9)

    db.maintenanceDao().clearCaches()

    // 缓存表全部清空
    assertEquals(0, RawSql.count(db, "search_page_item"))
    assertEquals(0, RawSql.count(db, "search_page_cache"))
    assertEquals(0, RawSql.count(db, "ai_result_cache"))
    assertEquals(0, RawSql.count(db, "readme_cache"))
    // 孤儿仓库 R7、R8 被删；被用户数据/更新状态/搜索之外锚定的仓库保留
    assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L, 9L), db.repoDao().getAllRepoIds())
    assertNull(db.repoDao().getRepo(7))
    assertNull(db.repoDao().getRepo(8))

    // 用户数据原样保留
    assertTrue(db.localStateDao().getLocalState(1)!!.saved)
    assertTrue(db.localStateDao().getLocalState(2)!!.hidden)
    assertEquals(t + 1, db.localStateDao().getLocalState(1)!!.savedAt)
    assertTrue(db.starDao().getStar(3)!!.isStarred)
    assertEquals(StarSync.SYNCED, db.starDao().getStar(3)!!.syncStatus)
    assertEquals("keep me", db.noteDao().getNote(noteId)!!.body)
    assertEquals(listOf(5L), db.historyDao().getHistory().map { it.repo.repoId })
    assertEquals(listOf(1L, 3L, 6L, 9L), db.updateStateDao().getTrackedRepoIds())
    assertEquals(3, db.localStateDao().countLocalStates())
    assertEquals(7, db.maintenanceDao().countRepos())
    assertForeignKeyCheckClean()

    // 再次清理是幂等的
    db.maintenanceDao().clearCaches()
    assertEquals(7, db.repoDao().countRepos())
    assertForeignKeyCheckClean()
  }

  @Test
  fun clearPersonalData_removesAllUserDataAndCaches(): Unit = runBlocking {
    seedRepos(1, 2)
    val t = Fixtures.T0
    db.accountDao().upsertAccount(Fixtures.account())
    db.localStateDao().setSaved(1, true, t + 1)
    db.localStateDao().setHidden(1, true, t + 2)
    db.localStateDao().setHidden(2, true, t + 3)
    db.noteDao().addNote(1, "note", t + 4)
    db.historyDao().recordView(1, t + 5)
    db.historyDao().recordView(2, t + 6)
    db.starDao().confirmStarStatus(2, true, t + 7)
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 8)
    db.readmeDao().saveReadme(Fixtures.readme(1, Fixtures.README_SHA_A))
    db.aiCacheDao().insert(Fixtures.aiSummary("1".repeat(64), 1, Fixtures.README_SHA_A))
    db.aiCacheDao().insert(Fixtures.aiMeta("2".repeat(64), 2))
    val key = Fixtures.searchCacheKey("kotlin", 1)
    db.searchDao().replacePageWithRepoIds(Fixtures.searchPage(key), listOf(1L, 2L))

    // 清理前确认各表非空
    for (table in DbTables.ALL) assertTrue("expected non-empty $table", RawSql.count(db, table) > 0)

    db.maintenanceDao().clearPersonalData()

    for (table in DbTables.ALL) {
      assertEquals("table $table should be empty after clearPersonalData", 0, RawSql.count(db, table))
    }
    assertNull(db.accountDao().getAccount())
    assertNull(db.starDao().getStar(2))
    assertNull(db.updateStateDao().getUpdateState(1))
    assertTrue(db.feedDao().getFeed(key).isEmpty())
    assertForeignKeyCheckClean()

    // 幂等
    db.maintenanceDao().clearPersonalData()
    for (table in DbTables.ALL) assertEquals(0, RawSql.count(db, table))
  }

  @Test
  fun logoutCleanup_keepsOnlySavedUpdateStates_andAllLocalUserData(): Unit = runBlocking {
    seedRepos(1, 2, 3, 4)
    val t = Fixtures.T0
    db.accountDao().upsertAccount(Fixtures.account(githubUserId = 1001, login = "octocat"))
    db.localStateDao().setSaved(1, true, t + 1) // 仅收藏
    db.localStateDao().setSaved(3, true, t + 3) // 收藏 + Star
    db.localStateDao().setHidden(2, true, t + 2) // 仅隐藏（不应阻止 star 清理，也不受登出影响）
    db.starDao().confirmStarStatus(2, true, t + 2)
    db.starDao().confirmStarStatus(3, true, t + 4)
    db.starDao().confirmStarStatus(4, true, t + 4)
    // repo 1 更新检查失败过；repo 3 已有基线
    db.updateStateDao().markCheckFailed(1, "timeout", t + 5)
    db.updateStateDao().applySuccessfulCheck(3, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 6)
    db.updateStateDao().markCheckFailed(3, "HTTP 500", t + 6)
    val noteId = db.noteDao().addNote(1, "local note", t + 7)
    db.historyDao().recordView(4, t + 8)
    assertEquals(listOf(1L, 2L, 3L, 4L), db.updateStateDao().getTrackedRepoIds())

    db.maintenanceDao().logoutCleanup()

    assertNull(db.accountDao().getAccount())
    assertEquals(0, db.starDao().count())
    assertTrue(db.starDao().getStarRepos().isEmpty())
    // 仅保留本地收藏（saved=1）对应的更新状态行及基线/错误
    assertEquals(listOf(1L, 3L), db.updateStateDao().getTrackedRepoIds())
    val u1 = db.updateStateDao().getUpdateState(1)!!
    assertNull(u1.lastCheckedAt)
    assertEquals("timeout", u1.lastError)
    val u3 = db.updateStateDao().getUpdateState(3)!!
    assertEquals(Fixtures.SHA_A, u3.latestSha)
    assertEquals(Fixtures.SHA_A, u3.lastSeenSha)
    assertEquals(Fixtures.README_SHA_A, u3.latestReadmeSha)
    assertEquals(t + 6, u3.lastCheckedAt)
    assertEquals("HTTP 500", u3.lastError)
    assertNull(db.updateStateDao().getUpdateState(2))
    assertNull(db.updateStateDao().getUpdateState(4))

    // 本地收藏/隐藏、备注、历史全部保留
    assertTrue(db.localStateDao().getLocalState(1)!!.saved)
    assertTrue(db.localStateDao().getLocalState(2)!!.hidden)
    assertTrue(db.localStateDao().getLocalState(3)!!.saved)
    assertEquals("local note", db.noteDao().getNote(noteId)!!.body)
    assertEquals(listOf(4L), db.historyDao().getHistory().map { it.repo.repoId })
    assertEquals(listOf(3L, 1L), db.localStateDao().getSavedRepos().map { it.repo.repoId })
    assertEquals(4, db.repoDao().countRepos()) // 登出本身不删 repo_cache（由清缓存处理）
    assertForeignKeyCheckClean()
  }

  @Test
  fun cacheFootprint_reportsCountsAndTextBytes(): Unit = runBlocking {
    seedRepos(1)
    val t = Fixtures.T0
    db.readmeDao().saveReadme(Fixtures.readme(1, Fixtures.README_SHA_A, markdown = "你好", fetchedAt = t, lastUsedAt = t))
    db.aiCacheDao().insert(Fixtures.aiMeta("1".repeat(64), 1, outputText = "标题翻译", createdAt = t, lastUsedAt = t))
    db.searchDao().replacePageWithRepoIds(Fixtures.searchPage(Fixtures.searchCacheKey("a", 1), queryText = "a"), listOf(1L))
    db.searchDao().replacePageWithRepoIds(Fixtures.searchPage(Fixtures.searchCacheKey("b", 1), queryText = "b"), emptyList())

    val footprint = db.maintenanceDao().cacheFootprint()
    assertEquals(
      CacheFootprint(
        repoCount = 1,
        readmeCount = 1,
        aiResultCount = 1,
        searchPageCount = 2,
        readmeBytes = 6L,
        aiOutputBytes = 12L,
        repoTextBytes = ("owner/repo1".length + "Description of repo 1".length + "[]".length).toLong(),
      ),
      footprint,
    )
    // 与单独 COUNT/SUM 查询一致
    assertEquals(1, db.maintenanceDao().countRepos())
    assertEquals(1, db.maintenanceDao().countReadmes())
    assertEquals(1, db.maintenanceDao().countAiResults())
    assertEquals(2, db.maintenanceDao().countSearchPages())
    assertEquals(6L, db.maintenanceDao().readmeBytes())
    assertEquals(12L, db.maintenanceDao().aiOutputBytes())
    assertEquals(footprint.repoTextBytes, db.maintenanceDao().repoTextBytes())
  }

  @Test
  fun trimSearchPages_keepsNewestPages_byFetchedAt(): Unit = runBlocking {
    seedRepos(1)
    val t = Fixtures.T0
    val keys = (1..5).map { i ->
      val key = Fixtures.searchCacheKey("q$i", 1)
      db.searchDao().replacePageWithRepoIds(
        Fixtures.searchPage(key, queryText = "q$i", fetchedAt = t + i * 10, expiresAt = t + i * 10 + 1_000),
        listOf(1L),
      )
      key
    }
    assertEquals(5, db.searchDao().countPages())

    assertEquals(2, db.maintenanceDao().trimSearchPages(maxPages = 3))
    assertEquals(3, db.searchDao().countPages())
    // 保留 fetched_at 最新的 3 页（q3、q4、q5），最旧的 q1、q2 连同 items 被删除
    for (i in 0..1) {
      assertNull(db.searchDao().getPage(keys[i]))
      assertTrue(db.searchDao().getItems(keys[i]).isEmpty())
    }
    for (i in 2..4) {
      assertNotNull(db.searchDao().getPage(keys[i]))
      assertEquals(listOf(1L), db.searchDao().getItems(keys[i]).map { it.repoId })
    }
    assertEquals(3, RawSql.count(db, "search_page_item"))
    // 未超限时不再删除
    assertEquals(0, db.maintenanceDao().trimSearchPages(maxPages = 10))
    assertEquals(3, db.searchDao().countPages())
  }

  @Test
  fun trimReadmeCache_byRowsAndBytes_cascadesReadmeAiCache(): Unit = runBlocking {
    seedRepos(1, 2, 3, 4, 5)
    val t = Fixtures.T0
    for (id in 1L..5L) {
      db.readmeDao().saveReadme(
        Fixtures.readme(id, Fixtures.README_SHA_A, markdown = "x".repeat(10), fetchedAt = t, lastUsedAt = t + id),
      )
      db.aiCacheDao().insert(
        Fixtures.aiSummary(id.toString(16).padStart(64, '0'), id, Fixtures.README_SHA_A, createdAt = t, lastUsedAt = t + id),
      )
    }
    assertEquals(5, db.readmeDao().countReadmes())
    assertEquals(5, db.aiCacheDao().count())

    // 按行数裁剪：保留 last_used_at 最新的 3 行（repo 3、4、5）
    assertEquals(2, db.maintenanceDao().trimReadmeCache(maxRows = 3, maxBytes = 1_000_000))
    assertEquals(listOf(3L, 4L, 5L), db.repoDao().getAllRepoIds().filter { db.readmeDao().getReadme(it) != null })
    assertEquals(3, db.readmeDao().countReadmes())
    assertEquals(3, db.aiCacheDao().count())
    assertNull(db.aiCacheDao().find("1".padStart(64, '0')))
    assertNull(db.aiCacheDao().find("2".padStart(64, '0')))
    assertNotNull(db.aiCacheDao().find("3".padStart(64, '0')))

    // 按字节预算裁剪：3 行共 30 字节，预算 20 → 淘汰最久未用的 repo 3（其 README AI 缓存级联删除）
    assertEquals(1, db.maintenanceDao().trimReadmeCache(maxRows = 10, maxBytes = 20))
    assertNull(db.readmeDao().getReadme(3))
    assertNotNull(db.readmeDao().getReadme(4))
    assertNotNull(db.readmeDao().getReadme(5))
    assertEquals(20L, db.maintenanceDao().readmeBytes())
    assertNull(db.aiCacheDao().find("3".padStart(64, '0')))
    assertEquals(2, db.aiCacheDao().count())
    // 预算充足时不再删除
    assertEquals(0, db.maintenanceDao().trimReadmeCache(maxRows = 10, maxBytes = 20))
    assertForeignKeyCheckClean()
  }

  @Test
  fun trimAiCache_byRowsAndBytes_keepsMostRecentlyUsed(): Unit = runBlocking {
    seedRepos(1)
    val t = Fixtures.T0
    for (i in 1L..5L) {
      db.aiCacheDao().insert(
        Fixtures.aiMeta(
          i.toString(16).padStart(64, '0'), 1,
          outputText = "y".repeat(100), createdAt = t, lastUsedAt = t + i,
        ),
      )
    }
    // 按行数保留 3 条（最近使用：3、4、5 → 实际 key 3..5）
    assertEquals(2, db.maintenanceDao().trimAiCache(maxRows = 3, maxBytes = 1_000_000))
    assertEquals(3, db.aiCacheDao().count())
    assertNull(db.aiCacheDao().find("1".padStart(64, '0')))
    assertNull(db.aiCacheDao().find("2".padStart(64, '0')))
    assertNotNull(db.aiCacheDao().find("5".padStart(64, '0')))

    // 3 × 100 字节，预算 150 → 淘汰最久未用的 key 3 → 剩 200 仍超；再淘汰 key 4 → 剩 key 5（100 字节）
    assertEquals(2, db.maintenanceDao().trimAiCache(maxRows = 10, maxBytes = 150))
    assertEquals(1, db.aiCacheDao().count())
    assertNotNull(db.aiCacheDao().find("5".padStart(64, '0')))
    assertNull(db.aiCacheDao().find("3".padStart(64, '0')))
    assertNull(db.aiCacheDao().find("4".padStart(64, '0')))
    assertEquals(100L, db.maintenanceDao().aiOutputBytes())
    assertEquals(0, db.maintenanceDao().trimAiCache(maxRows = 10, maxBytes = 150))
  }

  @Test
  fun trimRepoCache_onlyEvictsUnreferencedRepos_evenWhenTheyAreOlderThanReferencedOnes(): Unit = runBlocking {
    val t = Fixtures.T0
    for (id in 1L..5L) {
      db.repoDao().insertRepo(Fixtures.repo(id, fetchedAt = t + id))
    }
    // 最旧的 3 个仓库被用户数据引用（repo1 收藏、repo2 备注、repo3 Star）
    db.localStateDao().setSaved(1, true, t + 10)
    db.noteDao().addNote(2, "note", t + 10)
    db.starDao().confirmStarStatus(3, true, t + 10)

    // 可淘汰的孤儿只有 repo4、repo5（按 fetched_at DESC：5、4）；maxRows=3 时 OFFSET 3 为空 → 不删
    assertEquals(0, db.maintenanceDao().trimRepoCache(maxRows = 3))
    assertEquals(5, db.repoDao().countRepos())

    // maxRows=1：孤儿中保留最新 1 个（repo5），删除 repo4；被引用的旧仓库（1、2、3）不受影响
    assertEquals(1, db.maintenanceDao().trimRepoCache(maxRows = 1))
    assertNull(db.repoDao().getRepo(4))
    assertNotNull(db.repoDao().getRepo(1))
    assertNotNull(db.repoDao().getRepo(2))
    assertNotNull(db.repoDao().getRepo(3))
    assertNotNull(db.repoDao().getRepo(5))
    assertEquals(0, db.maintenanceDao().trimRepoCache(maxRows = 1))
    assertEquals(4, db.repoDao().countRepos())

    // 一次性预算裁剪入口可安全调用
    assertTrue(db.maintenanceDao().trimCachesToBudget() >= 0)
    assertNotNull(db.repoDao().getRepo(1))
    assertForeignKeyCheckClean()
  }
}
