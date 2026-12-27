package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** 本地备注（`repo_note`）：纯文本、仅本机可见、一个仓库可多条。 */
@Dao
abstract class RepoNoteDao {
  @Query("SELECT * FROM repo_note WHERE repo_id = :repoId ORDER BY created_at DESC, note_id DESC")
  abstract fun observeNotes(repoId: Long): Flow<List<RepoNoteEntity>>

  @Query("SELECT * FROM repo_note WHERE repo_id = :repoId ORDER BY created_at DESC, note_id DESC")
  abstract suspend fun getNotes(repoId: Long): List<RepoNoteEntity>

  @Query("SELECT * FROM repo_note WHERE note_id = :noteId LIMIT 1")
  abstract suspend fun getNote(noteId: Long): RepoNoteEntity?

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insertNote(note: RepoNoteEntity): Long

  @Query("UPDATE repo_note SET body = :body, updated_at = :now WHERE note_id = :noteId")
  abstract suspend fun updateNoteBody(noteId: Long, body: String, now: Long): Int

  @Query("DELETE FROM repo_note WHERE note_id = :noteId")
  abstract suspend fun deleteNote(noteId: Long): Int

  @Query("DELETE FROM repo_note WHERE repo_id = :repoId")
  abstract suspend fun deleteNotesForRepo(repoId: Long): Int

  @Query("SELECT COUNT(*) FROM repo_note WHERE repo_id = :repoId")
  abstract suspend fun countNotes(repoId: Long): Int

  /**
   * 新增备注：正文 trim 后要求 1..2000 字符（否则 IllegalArgumentException / AppError.Validation）；
   * 存储 trim 后的纯文本，created_at = updated_at = now。
   */
  open suspend fun addNote(repoId: Long, body: String, now: Long): Long {
    val text = body.trim()
    require(text.length in 1..StorageDefaults.NOTE_MAX_LENGTH) {
      "note body must be 1..${StorageDefaults.NOTE_MAX_LENGTH} non-blank characters"
    }
    return insertNote(
      RepoNoteEntity(repoId = repoId, body = text, createdAt = now, updatedAt = now),
    )
  }

  /** 修改备注正文：同样 trim 校验；[now] 应不小于 createdAt（触发器也会检查 updated_at >= created_at）。 */
  open suspend fun updateNote(noteId: Long, body: String, now: Long): Int {
    val text = body.trim()
    require(text.length in 1..StorageDefaults.NOTE_MAX_LENGTH) {
      "note body must be 1..${StorageDefaults.NOTE_MAX_LENGTH} non-blank characters"
    }
    return updateNoteBody(noteId, text, now)
  }
}
