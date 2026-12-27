package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** 单 GitHub 账号（`github_account`，id 固定为 1）；不含 Token。 */
@Dao
abstract class AccountDao {
  @Query("SELECT * FROM github_account WHERE id = 1 LIMIT 1")
  abstract fun observeAccount(): Flow<GithubAccountEntity?>

  @Query("SELECT * FROM github_account WHERE id = 1 LIMIT 1")
  abstract suspend fun getAccount(): GithubAccountEntity?

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insertAccount(account: GithubAccountEntity)

  @Update
  abstract suspend fun updateAccount(account: GithubAccountEntity): Int

  @Query("DELETE FROM github_account")
  abstract suspend fun deleteAccount(): Int

  /** 最近一次校验账号/scope 的时间（须 >= authenticated_at）。 */
  @Query("UPDATE github_account SET last_checked_at = :now WHERE id = 1")
  abstract suspend fun updateLastCheckedAt(now: Long): Int

  /** Star 列表完整同步成功：star_list_synced_at = now，last_checked_at = MAX(last_checked_at, now)。 */
  @Query("UPDATE github_account SET last_checked_at = MAX(last_checked_at, :now), star_list_synced_at = :now WHERE id = 1")
  abstract suspend fun markStarListSyncedRaw(now: Long): Int

  open suspend fun markStarListSynced(now: Long): Int = markStarListSyncedRaw(now)

  /**
   * 登录/刷新账号：id=1 不存在则插入，否则整行更新（含 authenticated_at、scopes、star_list_synced_at）。
   * 重新登录必须传 starListSyncedAt = null，不能沿用旧账号的同步标记。
   */
  @Transaction
  open suspend fun upsertAccount(account: GithubAccountEntity) {
    if (getAccount() == null) insertAccount(account) else updateAccount(account)
  }
}
