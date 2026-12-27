package com.gitnote.app.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 浏览历史（UPSERT 去重、顺序、上限 200、删除）与本地备注。 */
@RunWith(AndroidJUnit4::class)
class HistoryAndNotesTest {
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
  fun recordView_upsertsByRepo_keepsFirstViewed_incrementsCount_andOrdersByLastViewed(): Unit = runBlocking {
    seedRepos(1, 2, 3)
    val t = Fixtures.T0
    db.historyDao().recordView(1, t + 10)
    db.historyDao().recordView(2, t + 20)
    db.historyDao().recordView(3, t + 30)

    var rows = db.historyDao().getHistory()
    assertEquals(listOf(3L, 2L, 1L), rows.map { it.repo.repoId })
    assertEquals(listOf(t + 30, t + 20, t + 10), rows.map { it.lastViewedAt })
    assertTrue(rows.all { it.viewCount == 1 })
    assertEquals(rows, db.historyDao().observeHistory().first())
    val firstRow = rows.first { it.repo.repoId == 1L }
    assertEquals("owner/repo1", firstRow.repo.fullName)
    assertEquals("Kotlin", firstRow.repo.language)
    val item = firstRow.toHistoryItem()
    assertEquals(t + 10, item.lastViewedAt)
    assertEquals(1, item.viewCount)
    assertEquals("owner/repo1", item.repo.fullName)

    // 重复打开 repo 1：last_viewed_at 前进、view_count+1、first_viewed_at 不变；不新增行
    db.historyDao().recordView(1, t + 40)
    assertEquals(3, db.historyDao().count())
    rows = db.historyDao().getHistory()
    assertEquals(listOf(1L, 3L, 2L), rows.map { it.repo.repoId })
    val stored = db.historyDao().getHistoryRow(1)!!
    assertEquals(t + 10, stored.firstViewedAt)
    assertEquals(t + 40, stored.lastViewedAt)
    assertEquals(2, stored.viewCount)
    assertEquals(t + 20, db.historyDao().getHistoryRow(2)!!.firstViewedAt)
    assertEquals(t + 30, db.historyDao().getHistoryRow(3)!!.firstViewedAt)

    // 再次打开仓库 2，排序随之变化
    db.historyDao().recordView(2, t + 50)
    rows = db.historyDao().getHistory()
    assertEquals(listOf(2L, 1L, 3L), rows.map { it.repo.repoId })
    assertEquals(2, db.historyDao().getHistoryRow(2)!!.viewCount)

    // limit 参数与 observeHistory(limit)
    assertEquals(2, db.historyDao().getHistory(limit = 2).size)
    assertEquals(listOf(2L, 1L), db.historyDao().observeHistory(limit = 2).first().map { it.repo.repoId })
  }

  @Test
  fun history_capsAt200_evictingLeastRecentlyViewed(): Unit = runBlocking {
    val total = 205
    for (id in 1L..total.toLong()) {
      db.repoDao().insertRepo(
        Fixtures.repo(id, fullName = "owner/r$id", repoName = "r$id", htmlUrl = "https://github.com/owner/r$id"),
      )
    }
    val t = Fixtures.T0
    for (id in 1L..total.toLong()) {
      // 每个仓库的 last_viewed_at 递增：repo 1 最旧，repo 205 最新
      db.historyDao().recordView(id, t + id, limit = StorageDefaults.HISTORY_LIMIT)
    }
    assertEquals(200, StorageDefaults.HISTORY_LIMIT)
    assertEquals(200, db.historyDao().count())
    // 最旧的 5 个（repo 1..5）被淘汰
    val allIds = db.historyDao().getHistory(limit = 500).map { it.repo.repoId }.toSet()
    assertEquals((6L..205L).toSet(), allIds)
    for (evicted in 1L..5L) assertNull(db.historyDao().getHistoryRow(evicted))

    val newest = db.historyDao().getHistory(limit = 10).map { it.repo.repoId }
    assertEquals((205L downTo 196L).toList(), newest)
    val oldestKept = db.historyDao().getHistoryRow(6L)!!
    assertEquals(t + 6, oldestKept.lastViewedAt)

    // 直接调用 trimToLimit 同样按最近查看保留
    assertEquals(0, db.historyDao().trimToLimit(200))
    assertEquals(195, db.historyDao().trimToLimit(5))
    assertEquals(listOf(205L, 204L, 203L, 202L, 201L), db.historyDao().getHistory().map { it.repo.repoId })
  }

  @Test
  fun removeAndClearHistory_work_andMissingRepoIsRejectedByForeignKey(): Unit = runBlocking {
    seedRepos(1, 2, 3)
    val t = Fixtures.T0
    db.historyDao().recordView(1, t + 1)
    db.historyDao().recordView(2, t + 2)
    db.historyDao().recordView(3, t + 3)

    assertEquals(1, db.historyDao().removeHistory(2))
    assertEquals(0, db.historyDao().removeHistory(2))
    assertEquals(0, db.historyDao().removeHistory(999))
    assertEquals(listOf(3L, 1L), db.historyDao().getHistory().map { it.repo.repoId })

    assertEquals(2, db.historyDao().clearHistory())
    assertEquals(0, db.historyDao().count())
    assertTrue(db.historyDao().getHistory().isEmpty())
    assertTrue(db.historyDao().observeHistory().first().isEmpty())
    assertEquals(0, db.historyDao().clearHistory())
    // 清空历史不影响 repo_cache 或用户其它数据
    assertEquals(3, db.repoDao().countRepos())

    // 历史记录需要 repo_cache 存在（ON DELETE RESTRICT 的外键）
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.historyDao().insertHistory(RepoHistoryEntity(999, t, t, 1)) }
    }
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.historyDao().recordView(999, t) }
    }
    // 有历史引用的仓库不能被单独删除
    db.historyDao().recordView(1, t + 10)
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.repoDao().deleteRepo(1) }
    }
    assertNotNull(db.repoDao().getRepo(1))
  }

  @Test
  fun notes_addUpdateDelete_andOrderingByRepo(): Unit = runBlocking {
    seedRepos(1, 2)
    val t = Fixtures.T0
    // addNote 会 trim 纯文本正文并写入 created_at = updated_at = now
    val note1 = db.noteDao().addNote(1, "  first note  ", t)
    val stored1 = db.noteDao().getNote(note1)!!
    assertEquals("first note", stored1.body)
    assertEquals(1L, stored1.repoId)
    assertEquals(t, stored1.createdAt)
    assertEquals(t, stored1.updatedAt)

    val note2 = db.noteDao().addNote(1, "second note", t + 10)
    val note3 = db.noteDao().addNote(1, "third note", t + 10) // 同 created_at 时按 note_id DESC
    val noteOther = db.noteDao().addNote(2, "repo2 note", t + 5)

    assertEquals(listOf(note3, note2, note1), db.noteDao().getNotes(1).map { it.noteId })
    assertEquals(listOf(note3, note2, note1), db.noteDao().observeNotes(1).first().map { it.noteId })
    assertEquals(listOf(noteOther), db.noteDao().getNotes(2).map { it.noteId })
    assertEquals(3, db.noteDao().countNotes(1))

    // 修改正文：trim、updated_at 前进、created_at 不变
    assertEquals(1, db.noteDao().updateNote(note1, "  updated note  ", t + 20))
    val updated = db.noteDao().getNote(note1)!!
    assertEquals("updated note", updated.body)
    assertEquals(t, updated.createdAt)
    assertEquals(t + 20, updated.updatedAt)

    // 单条删除、按仓库删除
    assertEquals(1, db.noteDao().deleteNote(note2))
    assertEquals(0, db.noteDao().deleteNote(note2))
    assertEquals(listOf(note3, note1), db.noteDao().getNotes(1).map { it.noteId })
    assertEquals(2, db.noteDao().deleteNotesForRepo(1))
    assertTrue(db.noteDao().getNotes(1).isEmpty())
    assertNotNull(db.noteDao().getNote(noteOther)) // 其它仓库的备注不受影响
  }

  @Test
  fun notes_rejectBlankTooLongAndMissingRepo(): Unit = runBlocking {
    seedRepos(1)
    val t = Fixtures.T0
    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { db.noteDao().addNote(1, "   \n\t ", t) }
    }
    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { db.noteDao().addNote(1, "", t) }
    }
    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { db.noteDao().addNote(1, "n".repeat(2001), t) }
    }
    // 边界：2000 字符可写入（含首尾空白 trim 后仍为 2000）
    val maxNote = db.noteDao().addNote(1, "  " + "n".repeat(2000) + "  ", t)
    assertEquals(2000, db.noteDao().getNote(maxNote)!!.body.length)
    assertEquals(2000, StorageDefaults.NOTE_MAX_LENGTH)

    // 更新同样校验
    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { db.noteDao().updateNote(maxNote, "  ", t + 10) }
    }
    assertThrows(IllegalArgumentException::class.java) {
      runBlocking { db.noteDao().updateNote(maxNote, "n".repeat(2001), t + 10) }
    }

    // 数据库层触发器兜底：绕开 DAO 写空白/超长正文、时间倒挂均被拒绝
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { RawSql.exec(db, "INSERT INTO repo_note (repo_id, body, created_at, updated_at) VALUES (1, '   ', 1, 1)") }
    }
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { RawSql.exec(db, "UPDATE repo_note SET body = ? WHERE note_id = ?", " ", maxNote) }
    }
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { RawSql.exec(db, "UPDATE repo_note SET updated_at = created_at - 1 WHERE note_id = ?", maxNote) }
    }
    // 外键：仓库不存在
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.noteDao().addNote(999, "orphan", t) }
    }
    Unit // JUnit 要求测试方法返回 void（assertThrows 返回 Throwable）
  }
}
