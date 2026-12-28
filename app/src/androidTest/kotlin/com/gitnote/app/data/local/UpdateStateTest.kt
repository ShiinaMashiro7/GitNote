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

/** repo_update_state 生命周期：首次基线、变更/已读、失败只记错误、选批与清理。 */
@RunWith(AndroidJUnit4::class)
class UpdateStateTest {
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

  private suspend fun seedSaved(vararg ids: Long) {
    for (id in ids) {
      db.repoDao().insertRepo(Fixtures.repo(id))
      db.localStateDao().setSaved(id, true, Fixtures.T0)
    }
  }

  private suspend fun hasUpdate(repoId: Long): Boolean {
    val card = db.localStateDao().getSavedRepos().first { it.repo.repoId == repoId }
    val update = db.updateStateDao().getSavedUpdates().first { it.repoId == repoId }
    val feed = db.updateStateDao().getUpdateState(repoId)
    assertEquals(card.hasUpdate, update.hasUpdate)
    assertEquals(card.hasUpdate, feed?.let {
      it.lastCheckedAt != null && (it.latestSha != it.lastSeenSha || it.latestReadmeSha != it.lastSeenReadmeSha)
    })
    return card.hasUpdate
  }

  @Test
  fun firstSuccessfulCheck_establishesBaseline_andDoesNotMarkUpdate(): Unit = runBlocking {
    seedSaved(1)
    val t = Fixtures.T0 + 100
    assertEquals(
      1,
      db.updateStateDao().applySuccessfulCheck(
        repoId = 1, latestSha = Fixtures.SHA_A, latestCommitAt = 1_500L,
        latestReadmeSha = Fixtures.README_SHA_A, now = t,
      ),
    )
    val s = db.updateStateDao().getUpdateState(1)!!
    assertEquals(Fixtures.SHA_A, s.latestSha)
    assertEquals(1_500L, s.latestCommitAt)
    assertEquals(Fixtures.README_SHA_A, s.latestReadmeSha)
    assertEquals(Fixtures.SHA_A, s.lastSeenSha) // 首次成功 seen = latest（基线）
    assertEquals(Fixtures.README_SHA_A, s.lastSeenReadmeSha)
    assertEquals(t, s.lastCheckedAt)
    assertEquals(t, s.updatedAt)
    assertNull(s.lastError)
    assertEquals(Fixtures.T0, s.createdAt)
    assertFalse(hasUpdate(1))
    assertEquals(s, db.updateStateDao().observeUpdateState(1).first())

    // 首次检查就是“无 README”（404 是有效结果）：latest_readme_sha 与 seen 都为 NULL
    seedSaved(2)
    db.updateStateDao().applySuccessfulCheck(
      repoId = 2, latestSha = Fixtures.SHA_B, latestCommitAt = 2_000L,
      latestReadmeSha = null, now = t + 10,
    )
    val s2 = db.updateStateDao().getUpdateState(2)!!
    assertEquals(Fixtures.SHA_B, s2.latestSha)
    assertNull(s2.latestReadmeSha)
    assertNull(s2.lastSeenReadmeSha)
    assertFalse(hasUpdate(2))

    // 首次检查就是“空仓库”：commit 与 README 都不存在
    seedSaved(3)
    db.updateStateDao().applySuccessfulCheck(
      repoId = 3, latestSha = null, latestCommitAt = null, latestReadmeSha = null, now = t + 20,
    )
    val s3 = db.updateStateDao().getUpdateState(3)!!
    assertNull(s3.latestSha)
    assertNull(s3.latestCommitAt)
    assertNull(s3.lastSeenSha)
    assertEquals(t + 20, s3.lastCheckedAt)
    assertEquals(t + 20, s3.updatedAt)
    assertFalse(hasUpdate(3))
  }

  @Test
  fun subsequentChecks_detectCommitAndReadmeChanges_andMarkSeenClearsBadge(): Unit = runBlocking {
    seedSaved(1)
    val t = Fixtures.T0
    // 基线：SHA_A + README_SHA_A
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 10)
    assertFalse(hasUpdate(1))

    // 无变化再次检查：last_checked_at / updated_at 前进，seen 不变，不标新
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 20)
    var s = db.updateStateDao().getUpdateState(1)!!
    assertEquals(t + 20, s.lastCheckedAt)
    assertEquals(t + 20, s.updatedAt)
    assertEquals(Fixtures.SHA_A, s.lastSeenSha)
    assertFalse(hasUpdate(1))

    // commit SHA 变化（README 不变）→ 有更新；seen 不被成功检查改动
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_B, 2_000L, Fixtures.README_SHA_A, t + 30)
    s = db.updateStateDao().getUpdateState(1)!!
    assertEquals(Fixtures.SHA_B, s.latestSha)
    assertEquals(Fixtures.SHA_A, s.lastSeenSha)
    assertEquals(Fixtures.README_SHA_A, s.lastSeenReadmeSha)
    assertTrue(hasUpdate(1))
    val updateRow = db.updateStateDao().getSavedUpdates().first { it.repoId == 1L }
    assertEquals(Fixtures.SHA_B, updateRow.latestSha)
    assertEquals(2_000L, updateRow.latestCommitAt)
    assertTrue(updateRow.hasUpdate)
    assertNull(updateRow.lastError)

    // 打开详情（已读）：latest 复制到 seen，徽标消失
    assertEquals(1, db.updateStateDao().markSeen(1, t + 40))
    s = db.updateStateDao().getUpdateState(1)!!
    assertEquals(Fixtures.SHA_B, s.lastSeenSha)
    assertEquals(Fixtures.README_SHA_A, s.lastSeenReadmeSha)
    assertEquals(t + 40, s.updatedAt)
    assertFalse(hasUpdate(1))

    // 仅 README SHA 变化（commit 不变）→ 有更新
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_B, 2_000L, Fixtures.README_SHA_B, t + 50)
    assertTrue(hasUpdate(1))
    assertEquals(1, db.updateStateDao().markSeen(1, t + 60))
    assertFalse(hasUpdate(1))

    // README 被删除（NULL 与非 NULL 的差异）→ 有更新；已读后 last_seen_readme_sha 变为 NULL
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_B, 2_000L, null, t + 70)
    s = db.updateStateDao().getUpdateState(1)!!
    assertNull(s.latestReadmeSha)
    assertEquals(Fixtures.README_SHA_B, s.lastSeenReadmeSha)
    assertTrue(hasUpdate(1))
    assertEquals(1, db.updateStateDao().markSeen(1, t + 80))
    s = db.updateStateDao().getUpdateState(1)!!
    assertNull(s.lastSeenReadmeSha)
    assertFalse(hasUpdate(1))

    // 再次出现 README → 又有更新
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_B, 2_000L, Fixtures.README_SHA_C, t + 90)
    assertTrue(hasUpdate(1))
    db.updateStateDao().markSeen(1, t + 100)
    assertFalse(hasUpdate(1))

    // 空仓库 baseline 之后出现首个 commit/README → 有更新
    seedSaved(2)
    db.updateStateDao().applySuccessfulCheck(2, null, null, null, t + 110)
    assertFalse(hasUpdate(2))
    db.updateStateDao().applySuccessfulCheck(2, Fixtures.SHA_C, 3_000L, Fixtures.README_SHA_A, t + 120)
    assertTrue(hasUpdate(2))
    db.updateStateDao().markSeen(2, t + 130)
    assertFalse(hasUpdate(2))
  }

  @Test
  fun failure_onlyWritesErrorAndUpdatedAt_keepsLatestSeenLastChecked(): Unit = runBlocking {
    seedSaved(1, 2)
    val t = Fixtures.T0

    // 首次检查失败：last_checked_at 保持 NULL，只写 last_error 与 updated_at
    db.updateStateDao().markCheckFailed(1, "network timeout\nretry later", t + 10)
    var s = db.updateStateDao().getUpdateState(1)!!
    assertEquals("network timeout retry later", s.lastError)
    assertNull(s.lastCheckedAt)
    assertNull(s.latestSha)
    assertNull(s.latestCommitAt)
    assertNull(s.lastSeenSha)
    assertNull(s.latestReadmeSha)
    assertNull(s.lastSeenReadmeSha)
    assertEquals(t + 10, s.updatedAt)
    assertEquals(t, s.createdAt)
    assertFalse(hasUpdate(1))

    // 首次失败后重试成功：仍按首次建立基线（seen = latest），清空错误
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 20)
    s = db.updateStateDao().getUpdateState(1)!!
    assertNull(s.lastError)
    assertEquals(Fixtures.SHA_A, s.lastSeenSha)
    assertEquals(Fixtures.README_SHA_A, s.lastSeenReadmeSha)
    assertEquals(t + 20, s.lastCheckedAt)
    assertFalse(hasUpdate(1))

    // 基线后的失败：latest/seen/last_checked 完全不动，仅 error + updated_at
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 30)
    val before = db.updateStateDao().getUpdateState(1)!!
    assertEquals(1, db.updateStateDao().markCheckFailed(1, "HTTP 500", t + 40))
    s = db.updateStateDao().getUpdateState(1)!!
    assertEquals(before.copy(lastError = "HTTP 500", updatedAt = t + 40), s)
    assertFalse(hasUpdate(1))

    // 失败期间用户已读操作仍可更新 seen；随后成功检查发现新 SHA → 有更新
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_B, 2_000L, Fixtures.README_SHA_B, t + 50)
    assertTrue(hasUpdate(1))
    assertEquals(1, db.updateStateDao().markSeen(1, t + 55))
    assertFalse(hasUpdate(1))
    db.updateStateDao().markCheckFailed(1, "HTTP 502", t + 60)
    s = db.updateStateDao().getUpdateState(1)!!
    assertEquals("HTTP 502", s.lastError)
    assertEquals(Fixtures.SHA_B, s.latestSha)
    assertEquals(Fixtures.SHA_B, s.lastSeenSha)
    assertEquals(t + 50, s.lastCheckedAt)
    assertEquals(t + 60, s.updatedAt)
    assertFalse(hasUpdate(1))

    // 超长错误被截断到 500 字符并折叠为单行
    db.updateStateDao().markCheckFailed(1, "e".repeat(900) + "\nmultiline\tend", t + 70)
    s = db.updateStateDao().getUpdateState(1)!!
    assertNotNull(s.lastError)
    assertEquals(500, s.lastError!!.length)
    assertFalse(s.lastError!!.contains('\n'))
    assertEquals(t + 70, s.updatedAt)

    // 成功后清空错误并更新 latest/last_checked
    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_C, 2_500L, Fixtures.README_SHA_C, t + 80)
    s = db.updateStateDao().getUpdateState(1)!!
    assertNull(s.lastError)
    assertEquals(Fixtures.SHA_C, s.latestSha)
    assertEquals(Fixtures.SHA_B, s.lastSeenSha)
    assertEquals(t + 80, s.lastCheckedAt)
    assertTrue(hasUpdate(1))

    // 未追踪的 repo 不受影响
    val s2 = db.updateStateDao().getUpdateState(2)!!
    assertNull(s2.lastCheckedAt)
    assertNull(s2.lastError)
  }

  @Test
  fun markSeen_doesNothingBeforeFirstSuccessfulCheck_andReturnsAffectedRows(): Unit = runBlocking {
    seedSaved(1)
    val t = Fixtures.T0
    assertEquals(0, db.updateStateDao().markSeen(1, t + 10))
    var s = db.updateStateDao().getUpdateState(1)!!
    assertNull(s.lastSeenSha)
    assertNull(s.lastCheckedAt)
    assertEquals(t, s.updatedAt)

    db.updateStateDao().applySuccessfulCheck(1, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 20)
    assertEquals(1, db.updateStateDao().markSeen(1, t + 30))
    s = db.updateStateDao().getUpdateState(1)!!
    assertEquals(t + 30, s.updatedAt)
    assertEquals(Fixtures.SHA_A, s.lastSeenSha)
    assertEquals(0, db.updateStateDao().markSeen(999, t + 40)) // 不存在的 repo
  }

  @Test
  fun getReposToCheck_selectsNeverCheckedStaleAndCooledDownFailures(): Unit = runBlocking {
    seedSaved(1, 2, 3, 4, 5)
    val t = Fixtures.T0
    val staleBefore = t + 500
    val retryBefore = t + 500

    // repo 1：从未检查、无错误 → 候选
    // repo 2：已成功检查但过期（last_checked_at = t+100 < t+500）→ 候选
    db.updateStateDao().applySuccessfulCheck(2, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 100)
    // repo 3：已成功检查且新鲜（t+600）→ 不候选
    db.updateStateDao().applySuccessfulCheck(3, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 600)
    // repo 4：从未成功、失败已久（updated_at = t+480 < retryBefore）→ 候选
    db.updateStateDao().markCheckFailed(4, "timeout", t + 480)
    // repo 5：从未成功、失败尚在冷却（updated_at = t+520 >= retryBefore）→ 不候选
    db.updateStateDao().markCheckFailed(5, "timeout", t + 520)

    val selected = db.updateStateDao().getReposToCheck(staleBefore, retryBefore, limit = 10)
    // 从未检查过的优先（按 repo_id 稳定），之后按 last_checked_at 升序
    assertEquals(listOf(1L, 4L, 2L), selected.map { it.repoId })
    assertEquals("owner/repo1", selected[0].fullName)
    assertEquals("owner", selected[0].ownerLogin)
    assertEquals("repo1", selected[0].repoName)
    assertEquals("main", selected[0].defaultBranch)
    assertNull(selected[0].lastCheckedAt)
    assertEquals("timeout", selected[1].lastError)
    assertEquals(t + 480, selected[1].updatedAt)
    assertEquals(t + 100, selected[2].lastCheckedAt)

    // limit 生效
    assertEquals(listOf(1L, 4L), db.updateStateDao().getReposToCheck(staleBefore, retryBefore, limit = 2).map { it.repoId })

    // 更晚的 stale/retry 窗口：repo 3 也过期，repo 5 冷却结束
    val later = db.updateStateDao().getReposToCheck(t + 700, t + 600, limit = 10)
    // 从未成功过的（1、4、5，按 repo_id）在前，其后是已检查过期的（2 的 t+100 早于 3 的 t+600）
    assertEquals(listOf(1L, 4L, 5L, 2L, 3L), later.map { it.repoId })
  }

  @Test
  fun ensureTracked_andDeleteIfUntracked_followSavedOrStarredRule(): Unit = runBlocking {
    seedSaved(1)
    val t = Fixtures.T0
    // 重复 ensureTracked 不覆盖已有行（created_at/updated_at 不变）
    val first = db.updateStateDao().getUpdateState(1)!!
    db.updateStateDao().ensureTracked(1, t + 100) // 已存在：INSERT OR IGNORE 不改行
    assertEquals(first, db.updateStateDao().getUpdateState(1))
    assertEquals(1, db.updateStateDao().countTracked())

    // 仅收藏：deleteIfUntracked 不删除
    assertEquals(0, db.updateStateDao().deleteIfUntracked(1))
    assertNotNull(db.updateStateDao().getUpdateState(1))

    // 仅 Star：不删除
    db.repoDao().insertRepo(Fixtures.repo(2))
    db.starDao().confirmStarStatus(2, true, t)
    assertEquals(0, db.updateStateDao().deleteIfUntracked(2))
    assertNotNull(db.updateStateDao().getUpdateState(2))

    // 两者都不在（仅有遗留 update_state 行）：删除
    db.repoDao().insertRepo(Fixtures.repo(3))
    db.updateStateDao().ensureTracked(3, t)
    assertEquals(1, db.updateStateDao().deleteIfUntracked(3))
    assertNull(db.updateStateDao().getUpdateState(3))
    assertEquals(listOf(1L, 2L), db.updateStateDao().getAll().map { it.repoId })

    // 收藏 + Star 同一仓库只共用一行；取消收藏仍有 Star → 保留
    db.localStateDao().setSaved(2, true, t + 5)
    assertEquals(2, db.updateStateDao().countTracked())
    db.localStateDao().setSaved(2, false, t + 6)
    assertNotNull(db.updateStateDao().getUpdateState(2))
    assertEquals(listOf(1L, 2L), db.updateStateDao().getTrackedRepoIds()) // repo 1 仍收藏，repo 2 仍 Star

    // 取消收藏（未 Star）后清理
    db.localStateDao().setSaved(1, false, t + 7)
    assertNull(db.updateStateDao().getUpdateState(1))
    assertEquals(1, db.updateStateDao().countTracked())
  }


  @Test
  fun libraryBadge_countsUpdatedSavedAndStarredReposOnce_andTracksSeenAndNewUpdates(): Unit = runBlocking {
    val t = Fixtures.T0
    seedSaved(1, 2) // 收藏：已有追踪行
    db.repoDao().insertRepo(Fixtures.repo(3))
    db.starDao().confirmStarStatus(3, true, t) // 仅 Star
    db.repoDao().insertRepo(Fixtures.repo(4))
    db.starDao().confirmStarStatus(4, true, t)
    db.localStateDao().setSaved(4, true, t + 5) // 收藏 + Star 同一仓库，只应计一次
    val dao = db.updateStateDao()

    // 未检查 / 首次检查建立基线：都不算更新
    assertEquals(0, dao.observeLibraryUpdateCount().first())
    dao.applySuccessfulCheck(1, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 10)
    dao.applySuccessfulCheck(2, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 10)
    dao.applySuccessfulCheck(3, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 10)
    dao.applySuccessfulCheck(4, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 10)
    assertEquals(0, dao.observeLibraryUpdateCount().first())

    // 收藏仓库 1 有新 commit → 1
    dao.applySuccessfulCheck(1, Fixtures.SHA_B, 2_000L, Fixtures.README_SHA_A, t + 20)
    assertEquals(1, dao.observeLibraryUpdateCount().first())
    // 仅 Star 的仓库 3 有新 README → 2
    dao.applySuccessfulCheck(3, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_B, t + 20)
    assertEquals(2, dao.observeLibraryUpdateCount().first())
    // 仓库 4 同时在收藏和 Star 中，只计一次 → 3
    dao.applySuccessfulCheck(4, Fixtures.SHA_B, 2_000L, Fixtures.README_SHA_A, t + 20)
    assertEquals(3, dao.observeLibraryUpdateCount().first())
    // 仓库 2 无变化，不增加
    dao.applySuccessfulCheck(2, Fixtures.SHA_A, 1_000L, Fixtures.README_SHA_A, t + 20)
    assertEquals(3, dao.observeLibraryUpdateCount().first())

    // 打开详情（markSeen）：收藏仓库 1 减 1 → 2；同时收藏+Star 的仓库 4 也只减 1 → 1
    assertEquals(1, dao.markSeen(1, t + 30))
    assertEquals(2, dao.observeLibraryUpdateCount().first())
    assertEquals(1, dao.markSeen(4, t + 30))
    assertEquals(1, dao.observeLibraryUpdateCount().first())

    // 已读之后仓库 1 又出现新的 README 变更 → 再 +1（1 → 2）
    dao.applySuccessfulCheck(1, Fixtures.SHA_B, 2_000L, Fixtures.README_SHA_B, t + 40)
    assertEquals(2, dao.observeLibraryUpdateCount().first())

    // 取消 Star（仓库 3 不在收藏）后其更新行被清理，角标只统计收藏或 Star 中 → 1
    db.starDao().confirmStarStatus(3, false, t + 50)
    assertEquals(1, dao.observeLibraryUpdateCount().first())

    // 取消收藏 2（未更新、未 Star）不影响已读/计数
    db.localStateDao().setSaved(2, false, t + 60)
    assertEquals(1, dao.observeLibraryUpdateCount().first())
  }
}
