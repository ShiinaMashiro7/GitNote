package com.gitnote.app.data.local

import android.content.Context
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
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4

/** Star 状态机：pending → synced / failed → retry / cancel / interrupted，及与 repo_update_state 的联动。 */
@RunWith(AndroidJUnit4::class)
class StarStateMachineTest {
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
  fun unknownRepo_requiresConfirm_confirmCreatesSyncedRow_andTracksOnlyConfirmedStars(): Unit = runBlocking {
    seedRepos(1, 2)
    val t = Fixtures.T0

    // 无行 = 未知：用户操作不应进入 pending，也不应写入任何行
    assertFalse(db.starDao().beginStarChange(1, true, t + 1))
    assertNull(db.starDao().getStar(1))
    assertFalse(db.starDao().retryStar(1, t + 1))
    assertFalse(db.starDao().cancelStarRetry(1, t + 1))
    assertFalse(db.starDao().markStarSucceeded(1, t + 1))
    assertFalse(db.starDao().markStarFailed(1, "x", t + 1))
    assertFalse(db.starDao().removeStarredConfirmation(1, t + 1))
    assertEquals(0, db.starDao().count())

    // GET 确认未 Star（404）：插入 synced 行，不创建更新追踪
    assertTrue(db.starDao().confirmStarStatus(1, false, t + 10))
    val s1 = db.starDao().getStar(1)!!
    assertFalse(s1.isStarred)
    assertNull(s1.pendingTarget)
    assertEquals(StarSync.SYNCED, s1.syncStatus)
    assertEquals(t + 10, s1.lastSyncedAt)
    assertNull(s1.lastAttemptAt)
    assertNull(s1.lastError)
    assertEquals(t + 10, s1.updatedAt)
    assertNull(db.updateStateDao().getUpdateState(1))
    assertEquals(s1, db.starDao().observeStar(1).first())
    assertTrue(db.starDao().getStarRepos().isEmpty())

    // GET 确认已 Star（204）：插入 synced 行并创建空基线更新追踪行
    assertTrue(db.starDao().confirmStarStatus(2, true, t + 20))
    val s2 = db.starDao().getStar(2)!!
    assertTrue(s2.isStarred)
    assertNull(s2.pendingTarget)
    assertEquals(StarSync.SYNCED, s2.syncStatus)
    assertEquals(t + 20, s2.lastSyncedAt)
    val tracked = db.updateStateDao().getUpdateState(2)!!
    assertNull(tracked.lastCheckedAt)
    assertNull(tracked.latestSha)
    assertEquals(t + 20, tracked.createdAt)
    assertEquals(listOf(2L), db.starDao().getStarRepos().map { it.repo.repoId })
    assertEquals(listOf(2L), db.starDao().getConfirmedStarRepoIds())
    assertEquals(1, db.updateStateDao().countTracked())
  }

  @Test
  fun pending_thenSuccess_updatesConfirmedValue_andTogglesUpdateTracking(): Unit = runBlocking {
    seedRepos(1)
    val t = Fixtures.T0
    db.starDao().confirmStarStatus(1, false, t)

    // synced(false) → 点击 Star：进入 pending，is_starred 仍为确认值 false
    assertTrue(db.starDao().beginStarChange(1, true, t + 1))
    var s = db.starDao().getStar(1)!!
    assertFalse(s.isStarred)
    assertTrue(s.pendingTarget!!)
    assertEquals(StarSync.PENDING, s.syncStatus)
    assertEquals(t, s.lastSyncedAt)
    assertEquals(t + 1, s.lastAttemptAt)
    assertNull(s.lastError)
    assertEquals(t + 1, s.updatedAt)
    assertNull(db.updateStateDao().getUpdateState(1)) // pending 不算已 Star

    // 同一个仓库 pending 期间不允许再次发起
    assertFalse(db.starDao().beginStarChange(1, true, t + 2))
    assertFalse(db.starDao().beginStarChange(1, false, t + 2))
    assertEquals(t + 1, db.starDao().getStar(1)!!.updatedAt)

    // 204 成功：is_starred ← pending_target，清空 pending，同步时间更新，创建更新追踪
    assertTrue(db.starDao().markStarSucceeded(1, t + 3))
    s = db.starDao().getStar(1)!!
    assertTrue(s.isStarred)
    assertNull(s.pendingTarget)
    assertEquals(StarSync.SYNCED, s.syncStatus)
    assertEquals(t + 3, s.lastSyncedAt)
    assertEquals(t + 3, s.updatedAt)
    assertNull(s.lastError)
    assertEquals(t + 1, s.lastAttemptAt) // 最近一次发起写请求的时间保留
    assertNotNull(db.updateStateDao().getUpdateState(1))
    assertEquals(t + 3, db.updateStateDao().getUpdateState(1)!!.createdAt)

    // 非 pending 行再次 markSucceeded 无效
    assertFalse(db.starDao().markStarSucceeded(1, t + 4))
    assertEquals(t + 3, db.starDao().getStar(1)!!.lastSyncedAt)

    // synced(true) → 取消 Star：pending_target = false，确认值直到成功才变
    assertTrue(db.starDao().beginStarChange(1, false, t + 5))
    s = db.starDao().getStar(1)!!
    assertTrue(s.isStarred)
    assertFalse(s.pendingTarget!!)
    assertEquals(StarSync.PENDING, s.syncStatus)
    assertTrue(db.starDao().markStarSucceeded(1, t + 6))
    s = db.starDao().getStar(1)!!
    assertFalse(s.isStarred)
    assertNull(s.pendingTarget)
    assertEquals(StarSync.SYNCED, s.syncStatus)
    assertEquals(t + 6, s.lastSyncedAt)
    // 取消 Star 且未本地收藏：更新追踪行被清理
    assertNull(db.updateStateDao().getUpdateState(1))

    // 目标与确认值相同的点击不进入 pending（synced 时直接返回 false）
    assertFalse(db.starDao().beginStarChange(1, false, t + 7))
    assertEquals(StarSync.SYNCED, db.starDao().getStar(1)!!.syncStatus)
    assertEquals(t + 6, db.starDao().getStar(1)!!.updatedAt)
  }

  @Test
  fun failure_preservesConfirmedValue_truncatesError_andRetryOrCancelBehaves(): Unit = runBlocking {
    seedRepos(1)
    val t = Fixtures.T0
    db.starDao().confirmStarStatus(1, false, t)
    assertTrue(db.starDao().beginStarChange(1, true, t + 1))

    // 网络失败：保留 is_starred=false 与 pending_target=true，只记 failed/error/last_attempt_at
    assertTrue(db.starDao().markStarFailed(1, "network timeout\n please retry " + "x".repeat(600), t + 2))
    var s = db.starDao().getStar(1)!!
    assertFalse(s.isStarred)
    assertTrue(s.pendingTarget!!)
    assertEquals(StarSync.FAILED, s.syncStatus)
    assertNotNull(s.lastError)
    assertTrue(s.lastError!!.length <= 500)
    assertTrue(s.lastError!!.startsWith("network timeout please retry"))
    assertFalse(s.lastError!!.contains('\n'))
    assertEquals(t + 2, s.lastAttemptAt)
    assertEquals(t + 2, s.updatedAt)
    assertEquals(t, s.lastSyncedAt)

    // failed 状态不会被“成功”直接改写，必须先重试（回到 pending）
    assertFalse(db.starDao().markStarSucceeded(1, t + 3))
    assertFalse(db.starDao().markStarFailed(1, "again", t + 3))
    s = db.starDao().getStar(1)!!
    assertEquals(StarSync.FAILED, s.syncStatus)
    assertTrue(s.pendingTarget!!)

    // 用户重试：failed → pending，沿用 pending_target，清空错误
    assertTrue(db.starDao().retryStar(1, t + 4))
    s = db.starDao().getStar(1)!!
    assertEquals(StarSync.PENDING, s.syncStatus)
    assertTrue(s.pendingTarget!!)
    assertFalse(s.isStarred)
    assertNull(s.lastError)
    assertEquals(t + 4, s.lastAttemptAt)
    assertEquals(t + 4, s.updatedAt)
    assertFalse(db.starDao().retryStar(1, t + 5)) // 已 pending

    // 重试成功
    assertTrue(db.starDao().markStarSucceeded(1, t + 6))
    s = db.starDao().getStar(1)!!
    assertTrue(s.isStarred)
    assertNull(s.pendingTarget)
    assertEquals(StarSync.SYNCED, s.syncStatus)
    assertEquals(t + 6, s.lastSyncedAt)
    assertNull(s.lastError)
    assertNotNull(db.updateStateDao().getUpdateState(1))

    // 再次失败（取消 Star 方向）→ 用户取消重试：回到确认状态 true，不删更新追踪
    assertTrue(db.starDao().beginStarChange(1, false, t + 7))
    assertTrue(db.starDao().markStarFailed(1, "401 unauthorized", t + 8))
    s = db.starDao().getStar(1)!!
    assertTrue(s.isStarred)
    assertFalse(s.pendingTarget!!)
    assertEquals(StarSync.FAILED, s.syncStatus)
    assertEquals(t + 8, s.lastAttemptAt)
    assertTrue(db.starDao().cancelStarRetry(1, t + 9))
    s = db.starDao().getStar(1)!!
    assertTrue(s.isStarred)
    assertNull(s.pendingTarget)
    assertEquals(StarSync.SYNCED, s.syncStatus)
    assertNull(s.lastError)
    assertEquals(t + 9, s.updatedAt)
    assertEquals(t + 6, s.lastSyncedAt) // 取消重试不改变确认时间
    assertNotNull(db.updateStateDao().getUpdateState(1))

    // failed 时再次点击与确认值相同的目标 = 取消重试（不进入 pending、不发请求）
    assertTrue(db.starDao().beginStarChange(1, false, t + 10))
    assertTrue(db.starDao().markStarFailed(1, "429 rate limited", t + 11))
    assertFalse(db.starDao().beginStarChange(1, true, t + 12))
    s = db.starDao().getStar(1)!!
    assertEquals(StarSync.SYNCED, s.syncStatus)
    assertNull(s.pendingTarget)
    assertNull(s.lastError)
    assertTrue(s.isStarred)
    assertFalse(db.starDao().cancelStarRetry(1, t + 13)) // 已 synced
  }

  @Test
  fun failedStarChange_canBeCancelled_withoutTouchingUpdateStateOrLocalSaved(): Unit = runBlocking {
    seedRepos(1, 2)
    val t = Fixtures.T0
    // repo 1：本地收藏 + 已 Star，取消 Star 失败后仍保留更新追踪（saved=1）
    db.starDao().confirmStarStatus(1, true, t)
    db.localStateDao().setSaved(1, true, t + 1)
    val before = db.updateStateDao().getUpdateState(1)!!
    assertTrue(db.starDao().beginStarChange(1, false, t + 2))
    assertTrue(db.starDao().markStarFailed(1, "timeout", t + 3))
    assertTrue(db.localStateDao().getLocalState(1)!!.saved) // 本地收藏不受 Star 失败影响
    assertNotNull(db.updateStateDao().getUpdateState(1))
    assertEquals(before, db.updateStateDao().getUpdateState(1)) // 失败不改更新状态行
    // 失败不把确认值改成假值：is_starred 仍为 true，只保留 pending_target=false 供重试
    assertTrue(db.starDao().getStar(1)!!.isStarred)
    assertFalse(db.starDao().getStar(1)!!.pendingTarget!!)
    assertTrue(db.starDao().cancelStarRetry(1, t + 4))
    assertEquals(true, db.starDao().getStar(1)!!.isStarred)
    assertTrue(db.localStateDao().getLocalState(1)!!.saved)
    assertNotNull(db.updateStateDao().getUpdateState(1))

    // repo 2：未收藏；Star 成功→取消 Star 失败→取消重试：仍在 Star 列表并保留更新追踪
    db.starDao().confirmStarStatus(2, true, t + 10)
    assertTrue(db.starDao().beginStarChange(2, false, t + 11))
    assertTrue(db.starDao().markStarFailed(2, "timeout", t + 12))
    // 失败不把已确认值改成假值：is_starred 仍为 true，只保留 pending_target=false 供重试
    assertTrue(db.starDao().getStar(2)!!.isStarred)
    assertFalse(db.starDao().getStar(2)!!.pendingTarget!!)
    assertEquals(t + 12, db.starDao().getStar(2)!!.updatedAt)
    assertNotNull(db.updateStateDao().getUpdateState(2))
    assertTrue(db.starDao().cancelStarRetry(2, t + 13))
    assertNotNull(db.updateStateDao().getUpdateState(2))

    // 确认取消 Star 成功后（未收藏）才清理更新追踪
    assertTrue(db.starDao().beginStarChange(2, false, t + 14))
    assertTrue(db.starDao().markStarSucceeded(2, t + 15))
    assertNull(db.starDao().getStar(2)!!.pendingTarget)
    assertFalse(db.starDao().getStar(2)!!.isStarred)
    assertNull(db.updateStateDao().getUpdateState(2))
  }

  @Test
  fun confirmStarStatus_doesNotOverwritePending_butReconcilesFailedAndSynced(): Unit = runBlocking {
    seedRepos(1, 2)
    val t = Fixtures.T0
    db.starDao().confirmStarStatus(1, true, t)
    assertTrue(db.starDao().beginStarChange(1, false, t + 1)) // pending: 目标 false

    // 在途写请求期间，GET 对账/完整同步不覆盖 pending 行
    assertFalse(db.starDao().confirmStarStatus(1, true, t + 2))
    assertFalse(db.starDao().confirmStarStatus(1, false, t + 3))
    var s = db.starDao().getStar(1)!!
    assertEquals(StarSync.PENDING, s.syncStatus)
    assertTrue(s.isStarred)
    assertFalse(s.pendingTarget!!)
    assertEquals(t, s.lastSyncedAt)

    // 失败后可以被对账结果纠正（synced）
    assertTrue(db.starDao().markStarFailed(1, "timeout", t + 4))
    assertTrue(db.starDao().confirmStarStatus(1, true, t + 5))
    s = db.starDao().getStar(1)!!
    assertEquals(StarSync.SYNCED, s.syncStatus)
    assertTrue(s.isStarred)
    assertNull(s.pendingTarget)
    assertNull(s.lastError)
    assertEquals(t + 5, s.lastSyncedAt)
    assertEquals(t + 5, s.updatedAt)
    assertNotNull(db.updateStateDao().getUpdateState(1))

    // 对账为未 Star：清空 pending 与错误；未收藏则清理更新追踪
    db.starDao().confirmStarStatus(2, false, t + 10)
    assertTrue(db.starDao().beginStarChange(2, true, t + 11))
    assertTrue(db.starDao().markStarFailed(2, "timeout", t + 12))
    assertTrue(db.starDao().confirmStarStatus(2, false, t + 13))
    s = db.starDao().getStar(2)!!
    assertEquals(StarSync.SYNCED, s.syncStatus)
    assertFalse(s.isStarred)
    assertNull(s.pendingTarget)
    assertNull(s.lastError)
    assertNull(db.updateStateDao().getUpdateState(2))

    // 已收藏的仓库对账为未 Star 时保留本地收藏与更新追踪
    seedRepos(3)
    db.starDao().confirmStarStatus(3, true, t + 20)
    db.localStateDao().setSaved(3, true, t + 21)
    assertTrue(db.starDao().confirmStarStatus(3, false, t + 22))
    assertFalse(db.starDao().getStar(3)!!.isStarred)
    assertTrue(db.localStateDao().getLocalState(3)!!.saved)
    assertNotNull(db.updateStateDao().getUpdateState(3))
  }

  @Test
  fun markPendingInterrupted_marksLeftoversFailedForManualRetry(): Unit = runBlocking {
    seedRepos(1, 2, 3)
    val t = Fixtures.T0
    db.starDao().confirmStarStatus(1, true, t)
    assertTrue(db.starDao().beginStarChange(1, false, t + 1)) // pending
    db.starDao().confirmStarStatus(2, false, t + 2)
    assertTrue(db.starDao().beginStarChange(2, true, t + 3)) // pending
    db.starDao().confirmStarStatus(3, true, t + 4) // synced，不受影响

    assertEquals(2, db.starDao().markPendingInterrupted(t + 10))
    val s1 = db.starDao().getStar(1)!!
    assertTrue(s1.isStarred) // 确认值不变
    assertFalse(s1.pendingTarget!!) // 目标保留供重试
    assertEquals(StarSync.FAILED, s1.syncStatus)
    assertEquals(StarSync.ERROR_INTERRUPTED, s1.lastError)
    assertEquals(t + 10, s1.updatedAt)
    assertEquals(t + 1, s1.lastAttemptAt) // 不伪造新的请求时间
    assertEquals(t, s1.lastSyncedAt)

    val s2 = db.starDao().getStar(2)!!
    assertFalse(s2.isStarred)
    assertTrue(s2.pendingTarget!!)
    assertEquals(StarSync.FAILED, s2.syncStatus)
    assertEquals(StarSync.ERROR_INTERRUPTED, s2.lastError)

    val s3 = db.starDao().getStar(3)!!
    assertEquals(StarSync.SYNCED, s3.syncStatus)
    assertNull(s3.lastError)

    val unsettled = db.starDao().getUnsettled()
    assertEquals(setOf(1L, 2L), unsettled.map { it.repoId }.toSet())
    assertEquals(0, db.starDao().markPendingInterrupted(t + 11)) // 没有 pending 了

    // 用户手动重试后成功：不自动重放，重试由用户发起
    assertTrue(db.starDao().retryStar(1, t + 12))
    assertEquals(StarSync.PENDING, db.starDao().getStar(1)!!.syncStatus)
    assertTrue(db.starDao().markStarSucceeded(1, t + 13))
    val s1After = db.starDao().getStar(1)!!
    assertFalse(s1After.isStarred)
    assertEquals(StarSync.SYNCED, s1After.syncStatus)
    assertNull(s1After.pendingTarget)
    assertNull(db.updateStateDao().getUpdateState(1)) // 取消 Star 且未收藏 → 清理更新追踪
  }

  @Test
  fun reconcileStarredSet_removesMissingConfirmedStars_skipsPending_andCleansTracking(): Unit = runBlocking {
    seedRepos(1, 2, 3, 4, 5)
    val t = Fixtures.T0
    db.starDao().confirmStarStatus(1, true, t + 1)
    db.starDao().confirmStarStatus(2, true, t + 2)
    db.starDao().confirmStarStatus(3, true, t + 3)
    db.starDao().confirmStarStatus(4, true, t + 4)
    db.starDao().confirmStarStatus(5, true, t + 5)
    db.localStateDao().setSaved(1, true, t + 6) // repo 1 仍本地收藏 → 保留更新追踪

    assertTrue(db.starDao().beginStarChange(4, false, t + 7))
    assertTrue(db.starDao().markStarFailed(4, "timeout", t + 8)) // failed，is_starred=1
    assertTrue(db.starDao().beginStarChange(5, false, t + 9)) // pending

    assertEquals(5, db.updateStateDao().countTracked())
    // 完整重同步结果只包含 repo 2（repo 5 正在 pending，保留给在途写请求收尾）
    val removed = db.starDao().reconcileStarredSet(keepRepoIds = setOf(2L), now = t + 20)
    assertEquals(3, removed) // repo 1、3、4

    val s1 = db.starDao().getStar(1)!!
    assertFalse(s1.isStarred)
    assertNull(s1.pendingTarget)
    assertEquals(StarSync.SYNCED, s1.syncStatus)
    assertEquals(t + 20, s1.lastSyncedAt)
    assertNull(s1.lastError)
    assertEquals(t + 20, s1.updatedAt)
    assertNotNull(db.updateStateDao().getUpdateState(1)) // 仍收藏 → 保留更新追踪
    assertNotNull(db.localStateDao().getLocalState(1))

    val s3 = db.starDao().getStar(3)!!
    assertFalse(s3.isStarred)
    assertEquals(StarSync.SYNCED, s3.syncStatus)
    assertNull(db.updateStateDao().getUpdateState(3)) // 未收藏 → 清理

    val s4 = db.starDao().getStar(4)!!
    assertFalse(s4.isStarred)
    assertNull(s4.pendingTarget)
    assertEquals(StarSync.SYNCED, s4.syncStatus)
    assertNull(s4.lastError)
    assertNull(db.updateStateDao().getUpdateState(4))

    // pending 的 repo 5 不被覆盖
    val s5 = db.starDao().getStar(5)!!
    assertTrue(s5.isStarred)
    assertFalse(s5.pendingTarget!!)
    assertEquals(StarSync.PENDING, s5.syncStatus)
    assertNotNull(db.updateStateDao().getUpdateState(5))

    assertEquals(setOf(2L, 5L), db.starDao().getConfirmedStarRepoIds().toSet())
    assertEquals(setOf(1L, 2L, 5L), db.updateStateDao().getTrackedRepoIds().toSet())

    // 单个移除：pending 行不能直接取消确认；已确认行可移除并清理追踪
    assertFalse(db.starDao().removeStarredConfirmation(5, t + 21))
    assertTrue(db.starDao().removeStarredConfirmation(2, t + 22))
    assertFalse(db.starDao().getStar(2)!!.isStarred)
    assertNull(db.updateStateDao().getUpdateState(2))
    assertFalse(db.starDao().removeStarredConfirmation(2, t + 23))
  }
}
