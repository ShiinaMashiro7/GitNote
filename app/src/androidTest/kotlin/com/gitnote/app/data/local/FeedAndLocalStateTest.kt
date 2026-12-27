package com.gitnote.app.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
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

/** 信息流 JOIN/hidden 过滤/position 顺序，以及收藏、隐藏与 repo_update_state 的联动。 */
@RunWith(AndroidJUnit4::class)
class FeedAndLocalStateTest {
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
  fun feed_joinsLocalAndStarState_filtersHidden_keepsPositionOrder(): Unit = runBlocking {
    seedRepos(1, 2, 3, 4)
    val key = Fixtures.searchCacheKey("kotlin", 1)
    // 展示顺序：repo 3 (pos 0), repo 1 (pos 1), repo 4 (pos 2), repo 2 (pos 3)
    db.searchDao().replacePageWithRepoIds(Fixtures.searchPage(key), listOf(3L, 1L, 4L, 2L))
    db.localStateDao().setSaved(1, true, Fixtures.T0 + 1)
    db.localStateDao().setHidden(3, true, Fixtures.T0 + 2)
    db.starDao().confirmStarStatus(4, true, Fixtures.T0 + 3)
    db.localStateDao().setSaved(2, true, Fixtures.T0 + 4)
    db.localStateDao().setHidden(2, true, Fixtures.T0 + 5) // 收藏+隐藏：只在信息流隐藏

    val feed = db.feedDao().getFeed(key)
    // hidden 的 repo 3、repo 2 被过滤；剩余按 position 升序
    assertEquals(listOf(1L, 4L), feed.map { it.repo.repoId })
    assertEquals(listOf(1, 2), feed.map { it.position })

    val first = feed[0]
    assertTrue(first.saved)
    assertFalse(first.hidden)
    assertFalse(first.starred)
    assertNull(first.starSyncStatus)
    assertNull(first.starPendingTarget)
    assertFalse(first.hasUpdate)
    assertEquals("owner/repo1", first.repo.fullName)
    assertEquals(listOf("Kotlin"), listOf(first.repo.language))

    val second = feed[1]
    assertFalse(second.saved)
    assertTrue(second.starred)
    assertEquals(StarSync.SYNCED, second.starSyncStatus)
    assertNull(second.starPendingTarget)

    // Flow 查询与一次性查询一致
    assertEquals(feed, db.feedDao().observeFeed(key).first())

    // 取消隐藏后重新出现在原位置
    db.localStateDao().setHidden(3, false, Fixtures.T0 + 6)
    assertEquals(listOf(3L, 1L, 4L), db.feedDao().getFeed(key).map { it.repo.repoId })
    assertEquals(listOf(0, 1, 2), db.feedDao().getFeed(key).map { it.position })

    // 卡片投影 → RepoCard 映射保留状态
    val cards = db.feedDao().getFeed(key).map { it.toRepoCard() }
    assertEquals("owner/repo3", cards[0].repo.fullName)
    assertTrue(cards[1].saved)
    assertTrue(cards[2].starred)
    assertFalse(cards[2].starPending)
    assertFalse(cards[2].starFailed)
  }

  @Test
  fun savedAndStarLists_keepHiddenItems_andOrderByTheirTimestamps(): Unit = runBlocking {
    seedRepos(1, 2, 3, 4)
    db.localStateDao().setSaved(1, true, Fixtures.T0 + 1)
    db.localStateDao().setSaved(2, true, Fixtures.T0 + 10)
    db.localStateDao().setHidden(2, true, Fixtures.T0 + 20) // 已收藏的仓库被隐藏

    val saved = db.localStateDao().getSavedRepos()
    assertEquals(listOf(2L, 1L), saved.map { it.repo.repoId }) // saved_at DESC
    assertTrue(saved[0].saved && saved[0].hidden) // 收藏列表保留 hidden 项
    assertEquals(Fixtures.T0 + 10, saved[0].savedAt)
    assertEquals(saved, db.localStateDao().observeSavedRepos().first())

    // 此时只有 repo 2 被隐藏（repo 4 在后面的 Star 列表用例里才隐藏）
    val hidden = db.localStateDao().getHiddenRepos()
    assertEquals(listOf(2L), hidden.map { it.repo.repoId })
    assertTrue(hidden[0].saved && hidden[0].hidden)
    assertEquals(hidden, db.localStateDao().observeHiddenRepos().first())

    // 再次 setSaved(true) 保留原 saved_at（不重排收藏列表）
    db.localStateDao().setSaved(1, true, Fixtures.T0 + 30)
    val state1 = db.localStateDao().getLocalState(1)!!
    assertEquals(Fixtures.T0 + 1, state1.savedAt)
    assertEquals(Fixtures.T0 + 30, state1.updatedAt)
    assertEquals(listOf(2L, 1L), db.localStateDao().getSavedRepos().map { it.repo.repoId })

    // Star 列表按 last_synced_at DESC；隐藏不影响 Star 列表
    db.starDao().confirmStarStatus(3, true, Fixtures.T0 + 5)
    db.starDao().confirmStarStatus(4, true, Fixtures.T0 + 15)
    db.localStateDao().setHidden(4, true, Fixtures.T0 + 16)
    val starred = db.starDao().getStarRepos()
    assertEquals(listOf(4L, 3L), starred.map { it.repo.repoId })
    assertTrue(starred[0].starred && starred[0].hidden)
    assertEquals(starred, db.starDao().observeStarRepos().first())

    // 取消收藏：saved_at 置 NULL 且从收藏列表消失；hidden 状态仍保留在隐藏列表
    db.localStateDao().setSaved(2, false, Fixtures.T0 + 40)
    val state2 = db.localStateDao().getLocalState(2)!!
    assertFalse(state2.saved)
    assertNull(state2.savedAt)
    assertTrue(state2.hidden)
    assertNotNull(state2.hiddenAt)
    assertEquals(listOf(1L), db.localStateDao().getSavedRepos().map { it.repo.repoId })
    // repo 4 也在前面的 Star 列表用例中被隐藏（hidden_at = T0+16 < repo 2 的 T0+20）→ 按 hidden_at DESC 为 [2, 4]
    assertEquals(listOf(2L, 4L), db.localStateDao().getHiddenRepos().map { it.repo.repoId })
  }

  @Test
  fun setSaved_createsUpdateState_onSave_andCleansOnUnsaveWhenNotStarred(): Unit = runBlocking {
    seedRepos(1, 2, 3)
    val now = Fixtures.T0 + 100

    // saved 0→1：同一事务创建空基线 update_state
    db.localStateDao().setSaved(1, true, now)
    val local = db.localStateDao().getLocalState(1)!!
    assertTrue(local.saved)
    assertFalse(local.hidden)
    assertEquals(now, local.savedAt)
    assertNull(local.hiddenAt)
    assertEquals(now, local.updatedAt)
    val tracked = db.updateStateDao().getUpdateState(1)!!
    assertNull(tracked.latestSha)
    assertNull(tracked.latestCommitAt)
    assertNull(tracked.lastSeenSha)
    assertNull(tracked.latestReadmeSha)
    assertNull(tracked.lastSeenReadmeSha)
    assertNull(tracked.lastCheckedAt)
    assertNull(tracked.lastError)
    assertEquals(now, tracked.createdAt)
    assertEquals(now, tracked.updatedAt)
    assertEquals(listOf(1L), db.updateStateDao().getTrackedRepoIds())

    // 隐藏不影响追踪，也不改 saved_at
    db.localStateDao().setHidden(1, true, now + 1)
    val hiddenLocal = db.localStateDao().getLocalState(1)!!
    assertTrue(hiddenLocal.saved && hiddenLocal.hidden)
    assertEquals(now, hiddenLocal.savedAt)
    assertEquals(now + 1, hiddenLocal.hiddenAt)
    assertEquals(now + 1, hiddenLocal.updatedAt)
    assertEquals(1, db.updateStateDao().countTracked())

    // saved 1→0 且未 Star：保留 hidden 行但清理 update_state
    db.localStateDao().setSaved(1, false, now + 2)
    val unsaved = db.localStateDao().getLocalState(1)!!
    assertFalse(unsaved.saved)
    assertNull(unsaved.savedAt)
    assertTrue(unsaved.hidden)
    assertEquals(now + 2, unsaved.updatedAt)
    assertNull(db.updateStateDao().getUpdateState(1))
    assertEquals(0, db.updateStateDao().countTracked())

    // hidden 也取消后空行被删除
    db.localStateDao().setHidden(1, false, now + 3)
    assertNull(db.localStateDao().getLocalState(1))
    assertEquals(0, db.localStateDao().countLocalStates())

    // 已 Star 的仓库取消收藏：保留 update_state，本地收藏行删除（无 hidden）
    db.starDao().confirmStarStatus(2, true, now)
    assertNotNull(db.updateStateDao().getUpdateState(2))
    db.localStateDao().setSaved(2, true, now + 10)
    db.localStateDao().setSaved(2, false, now + 11)
    assertNull(db.localStateDao().getLocalState(2))
    assertNotNull(db.updateStateDao().getUpdateState(2))
    assertEquals(listOf(2L), db.updateStateDao().getTrackedRepoIds())

    // 既未收藏也未 Star：取消收藏后本地行与 update_state 都删除
    db.localStateDao().setSaved(3, true, now + 20)
    db.localStateDao().setSaved(3, false, now + 21)
    assertNull(db.localStateDao().getLocalState(3))
    assertNull(db.updateStateDao().getUpdateState(3))
    assertEquals(0, db.updateStateDao().deleteIfUntracked(3))
    assertEquals(1, db.updateStateDao().countTracked())
  }

  @Test
  fun setHidden_doesNotTouchUpdateTracking_orClearSaved(): Unit = runBlocking {
    seedRepos(1, 2)
    val now = Fixtures.T0 + 200
    db.localStateDao().setSaved(1, true, now)
    db.localStateDao().setHidden(1, true, now + 1)
    assertNotNull(db.updateStateDao().getUpdateState(1))
    assertTrue(db.localStateDao().getLocalState(1)!!.saved)

    db.localStateDao().setHidden(1, false, now + 2)
    val state = db.localStateDao().getLocalState(1)!!
    assertTrue(state.saved)
    assertFalse(state.hidden)
    assertNull(state.hiddenAt)
    assertNotNull(db.updateStateDao().getUpdateState(1))

    // 未收藏仓库仅隐藏：不创建 update_state；再取消隐藏后本地行删除
    db.localStateDao().setHidden(2, true, now + 3)
    assertNull(db.updateStateDao().getUpdateState(2))
    val state2 = db.localStateDao().getLocalState(2)!!
    assertFalse(state2.saved)
    assertTrue(state2.hidden)
    assertNull(state2.savedAt)
    assertEquals(now + 3, state2.hiddenAt)

    // 重复 setHidden(true) 保留原 hidden_at
    db.localStateDao().setHidden(2, true, now + 4)
    assertEquals(now + 3, db.localStateDao().getLocalState(2)!!.hiddenAt)
    db.localStateDao().setHidden(2, false, now + 5)
    assertNull(db.localStateDao().getLocalState(2))
  }

  @Test
  fun cardProjection_hasDerivedHasUpdate_forFeedSavedAndStarLists(): Unit = runBlocking {
    seedRepos(1, 2)
    val key = Fixtures.searchCacheKey("kotlin", 1)
    db.searchDao().replacePageWithRepoIds(Fixtures.searchPage(key), listOf(1L, 2L))
    db.localStateDao().setSaved(1, true, Fixtures.T0)
    db.starDao().confirmStarStatus(1, true, Fixtures.T0) // repo 1 同时 saved + starred，共用一行更新状态
    db.localStateDao().setSaved(2, true, Fixtures.T0)
    db.starDao().confirmStarStatus(2, true, Fixtures.T0 + 1)
    assertEquals(2, db.updateStateDao().countTracked())

    // 首次成功检查：seen = latest（基线），不标新
    db.updateStateDao().applySuccessfulCheck(
      repoId = 1, latestSha = Fixtures.SHA_A, latestCommitAt = 1_000L,
      latestReadmeSha = Fixtures.README_SHA_A, now = Fixtures.T0 + 10,
    )
    var tracked1 = db.updateStateDao().getUpdateState(1)!!
    assertEquals(Fixtures.SHA_A, tracked1.latestSha)
    assertEquals(Fixtures.SHA_A, tracked1.lastSeenSha)
    assertEquals(Fixtures.README_SHA_A, tracked1.latestReadmeSha)
    assertEquals(Fixtures.README_SHA_A, tracked1.lastSeenReadmeSha)
    assertEquals(Fixtures.T0 + 10, tracked1.lastCheckedAt)
    assertFalse(db.feedDao().getFeed(key).first { it.repo.repoId == 1L }.hasUpdate)
    assertFalse(db.localStateDao().getSavedRepos().first { it.repo.repoId == 1L }.hasUpdate)
    assertFalse(db.updateStateDao().getSavedUpdates().first { it.repoId == 1L }.hasUpdate)
    assertFalse(db.updateStateDao().getStarUpdates().first { it.repoId == 1L }.hasUpdate)
    assertFalse(db.starDao().getStarRepos().first { it.repo.repoId == 1L }.hasUpdate)

    // 后续检查 commit/README 变化：has_update 派生为 true（收藏页与 Star 页共用同一行）
    db.updateStateDao().applySuccessfulCheck(
      repoId = 1, latestSha = Fixtures.SHA_B, latestCommitAt = 2_000L,
      latestReadmeSha = Fixtures.README_SHA_B, now = Fixtures.T0 + 20,
    )
    tracked1 = db.updateStateDao().getUpdateState(1)!!
    assertEquals(Fixtures.SHA_B, tracked1.latestSha)
    assertEquals(Fixtures.SHA_A, tracked1.lastSeenSha) // 未读基线不变
    assertEquals(Fixtures.T0 + 20, tracked1.updatedAt)

    val feedCard = db.feedDao().getFeed(key).first { it.repo.repoId == 1L }
    assertTrue(feedCard.hasUpdate)
    val savedCard = db.localStateDao().getSavedRepos().first { it.repo.repoId == 1L }
    assertTrue(savedCard.hasUpdate)
    val starCard = db.starDao().getStarRepos().first { it.repo.repoId == 1L }
    assertTrue(starCard.hasUpdate)
    val savedUpdate = db.updateStateDao().observeSavedUpdates().first().first { it.repoId == 1L }
    assertEquals(Fixtures.SHA_B, savedUpdate.latestSha)
    assertEquals(2_000L, savedUpdate.latestCommitAt)
    assertTrue(savedUpdate.hasUpdate)
    assertNull(savedUpdate.lastError)
    assertTrue(db.updateStateDao().getStarUpdates().first { it.repoId == 1L }.hasUpdate)

    // 打开详情标记已读：latest 复制到 seen，两页徽标同时消失
    assertEquals(1, db.updateStateDao().markSeen(1, Fixtures.T0 + 30))
    tracked1 = db.updateStateDao().getUpdateState(1)!!
    assertEquals(Fixtures.SHA_B, tracked1.lastSeenSha)
    assertEquals(Fixtures.README_SHA_B, tracked1.lastSeenReadmeSha)
    assertEquals(Fixtures.T0 + 30, tracked1.updatedAt)
    assertFalse(db.localStateDao().getSavedRepos().first { it.repo.repoId == 1L }.hasUpdate)
    assertFalse(db.starDao().getStarRepos().first { it.repo.repoId == 1L }.hasUpdate)
    assertFalse(db.feedDao().getFeed(key).first { it.repo.repoId == 1L }.hasUpdate)
    assertFalse(db.updateStateDao().getSavedUpdates().first { it.repoId == 1L }.hasUpdate)
    assertFalse(db.updateStateDao().getStarUpdates().first { it.repoId == 1L }.hasUpdate)

    // repo 2 有自己的追踪行，不受 repo 1 影响
    val tracked2 = db.updateStateDao().getUpdateState(2)!!
    assertNull(tracked2.lastCheckedAt)
    assertFalse(db.starDao().getStarRepos().first { it.repo.repoId == 2L }.hasUpdate)
  }
}
