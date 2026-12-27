package com.gitnote.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.File

/**
 * GitNote 本地 SQLite（Room，version = 1，exportSchema = true）。
 *
 * 11 张业务表与 `design/docs/database/schema.sql` 对齐；schema.sql 中的 CHECK 约束由
 * [DatabaseConstraints.callback] 在 onCreate/onOpen 安装的 BEFORE INSERT/UPDATE 触发器实现，
 * full_name 的 NOCASE 唯一性由 `ColumnInfo.NOCASE` + 唯一索引实现。
 * 构建助手始终注册约束回调；导出的 schema JSON 位于 `app/schemas/com.gitnote.app.data.local.GitNoteDatabase/1.json`。
 */
@Database(
  entities = [
    GithubAccountEntity::class,
    RepoCacheEntity::class,
    ReadmeCacheEntity::class,
    SearchPageCacheEntity::class,
    SearchPageItemEntity::class,
    AiResultCacheEntity::class,
    LocalRepoStateEntity::class,
    RepoNoteEntity::class,
    RepoHistoryEntity::class,
    StarStateEntity::class,
    RepoUpdateStateEntity::class,
  ],
  version = 1,
  exportSchema = true,
)
abstract class GitNoteDatabase : RoomDatabase() {
  abstract fun feedDao(): FeedDao

  abstract fun repoDao(): RepoDao

  abstract fun readmeDao(): ReadmeDao

  abstract fun searchDao(): SearchDao

  abstract fun aiCacheDao(): AiCacheDao

  abstract fun localStateDao(): LocalStateDao

  abstract fun noteDao(): RepoNoteDao

  abstract fun historyDao(): HistoryDao

  abstract fun starDao(): StarDao

  abstract fun updateStateDao(): RepoUpdateStateDao

  abstract fun accountDao(): AccountDao

  abstract fun maintenanceDao(): MaintenanceDao

  companion object {
    const val DATABASE_NAME: String = "gitnote.db"

    /** 11 张业务表表名（顺序与 [DbTables.ALL] 一致）。 */
    val TABLE_NAMES: List<String> = DbTables.ALL

    @Volatile
    private var instance: GitNoteDatabase? = null

    /** 进程级单例；首次调用时创建数据库文件并安装约束/触发器。 */
    fun getInstance(context: Context): GitNoteDatabase =
      instance ?: synchronized(this) {
        instance ?: build(context.applicationContext).also { instance = it }
      }

    /**
     * 构建文件数据库（默认 [DATABASE_NAME]）。
     * 始终注册 [DatabaseConstraints.callback]；[extraCallbacks] 用于上层附加回调。
     * 正式升级应显式提供 Migration，不使用 destructive migration。
     */
    fun build(
      context: Context,
      databaseName: String = DATABASE_NAME,
      extraCallbacks: List<RoomDatabase.Callback> = emptyList(),
    ): GitNoteDatabase {
      val builder = Room.databaseBuilder(
        context.applicationContext,
        GitNoteDatabase::class.java,
        databaseName,
      ).addCallback(DatabaseConstraints.callback)
      extraCallbacks.forEach { builder.addCallback(it) }
      return builder.build()
    }

    /** 内存数据库，仅供测试/演示；同样安装约束与触发器，且允许主线程查询方便测试准备数据。 */
    fun buildInMemory(
      context: Context,
      extraCallbacks: List<RoomDatabase.Callback> = emptyList(),
    ): GitNoteDatabase {
      val builder = Room.inMemoryDatabaseBuilder(
        context.applicationContext,
        GitNoteDatabase::class.java,
      ).addCallback(DatabaseConstraints.callback)
        .allowMainThreadQueries()
      extraCallbacks.forEach { builder.addCallback(it) }
      return builder.build()
    }

    /** 数据库文件占用（db + -wal + -shm + -journal 的总字节数）；内存库返回 0。 */
    fun databaseFootprintBytes(
      context: Context,
      databaseName: String = DATABASE_NAME,
    ): Long {
      val dbFile = context.applicationContext.getDatabasePath(databaseName)
      val candidates = listOf(
        dbFile,
        File(dbFile.path + "-wal"),
        File(dbFile.path + "-shm"),
        File(dbFile.path + "-journal"),
      )
      return candidates.sumOf { if (it.exists()) it.length() else 0L }
    }
  }
}
