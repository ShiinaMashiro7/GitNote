package com.gitnote.app.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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

/**
 * 验证 Room 数据库结构与 schema.sql 对齐：11 表、显式索引、外键、
 * full_name NOCASE 唯一性、约束触发器安装以及 Room schema 校验/重开。
 */
@RunWith(AndroidJUnit4::class)
class DatabaseSchemaTest {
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

  @Test
  fun allElevenBusinessTablesExist(): Unit = runBlocking {
    val tables = RawSql.strings(
      db,
      "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('room_master_table', 'android_metadata') ORDER BY name",
    )
    assertEquals(DbTables.ALL.sorted(), tables)
    assertEquals(11, tables.size)
    assertEquals(11, GitNoteDatabase.TABLE_NAMES.toSet().size)
    // 每张表都能计数（表真的可用）。
    for (table in DbTables.ALL) {
      assertEquals(0, RawSql.count(db, table))
    }
  }

  @Test
  fun explicitIndicesAndUniqueIndicesExist(): Unit = runBlocking {
    val indices = RawSql.strings(
      db,
      "SELECT name FROM sqlite_master WHERE type = 'index' AND name NOT LIKE 'sqlite_autoindex_%' AND name NOT LIKE 'room_%'",
    ).toSet()
    val expected = setOf(
      // schema.sql 的 12 个显式二级索引
      "idx_repo_cache_fetched_at",
      "idx_readme_cache_last_used_at",
      "idx_search_page_cache_expires_at",
      "idx_search_page_item_repo_id",
      "idx_ai_result_cache_repo_task",
      "idx_ai_result_cache_last_used_at",
      "idx_local_repo_state_saved",
      "idx_local_repo_state_hidden",
      "idx_repo_note_repo_created",
      "idx_repo_history_last_viewed",
      "idx_star_state_sync_status",
      "idx_repo_update_state_last_checked_at",
      // schema.sql 的 UNIQUE 约束（Room 以唯一索引表达）
      "uq_readme_cache_repo_sha",
      "uq_search_page_cache_query",
      "uq_search_page_item_repo",
      // Room 表达的唯一性
      "index_github_account_github_user_id",
      "uq_repo_cache_full_name_nocase",
    )
    assertEquals(expected, indices)

    // 唯一索引标志与列顺序
    fun unique(table: String, name: String): Boolean = RawSql.strings(
      db,
      "PRAGMA index_list(`$table`)",
    ).isEmpty().not() && RawSql.long(
      db,
      "SELECT `unique` FROM pragma_index_list('$table') WHERE name = ?",
      name,
    ) == 1L
    assertTrue(unique("repo_cache", "uq_repo_cache_full_name_nocase"))
    assertTrue(unique("readme_cache", "uq_readme_cache_repo_sha"))
    assertTrue(unique("search_page_cache", "uq_search_page_cache_query"))
    assertTrue(unique("search_page_item", "uq_search_page_item_repo"))
    assertTrue(unique("github_account", "index_github_account_github_user_id"))

    // saved 索引为 (saved ASC, saved_at DESC)
    val savedSortOrders = RawSql.strings(
      db,
      "SELECT CASE WHEN `desc` = 1 THEN 'DESC' ELSE 'ASC' END FROM pragma_index_xinfo('idx_local_repo_state_saved') WHERE key = 1 ORDER BY seqno",
    )
    assertEquals(listOf("ASC", "DESC"), savedSortOrders)
    // 历史索引 last_viewed_at DESC
    val historySort = RawSql.strings(
      db,
      "SELECT CASE WHEN `desc` = 1 THEN 'DESC' ELSE 'ASC' END FROM pragma_index_xinfo('idx_repo_history_last_viewed') WHERE key = 1 ORDER BY seqno",
    )
    assertEquals(listOf("DESC"), historySort)
  }

  @Test
  fun allConstraintTriggersAreInstalled(): Unit = runBlocking {
    val triggers = RawSql.strings(db, "SELECT name FROM sqlite_master WHERE type = 'trigger' ORDER BY name")
    assertEquals(DatabaseConstraints.TRIGGER_NAMES.sorted(), triggers)
    assertEquals(22, triggers.size) // 11 张表 × BEFORE INSERT / BEFORE UPDATE
    assertEquals(22, DatabaseConstraints.TRIGGER_SQL.size)
    // 每张业务表都有 INSERT 与 UPDATE 触发器
    for (table in DbTables.ALL) {
      assertTrue("missing insert trigger for $table", "trg_${table}_insert" in triggers)
      assertTrue("missing update trigger for $table", "trg_${table}_update" in triggers)
    }
  }

  @Test
  fun foreignKeysAreEnabled_andIntegrityChecksPass(): Unit = runBlocking {
    assertEquals(1L, RawSql.long(db, "PRAGMA foreign_keys"))
    assertEquals("ok", RawSql.string(db, "PRAGMA integrity_check"))
    // foreign_key_check：无行即干净
    RawSql.assertForeignKeyCheckClean(db)

    // 外键动作与 schema.sql 对齐
    val fkActions = RawSql.strings(
      db,
      "SELECT `table` || ':' || `from` || '->' || `to` || ':' || on_delete FROM pragma_foreign_key_list('ai_result_cache') ORDER BY id",
    )
    assertEquals(
      setOf(
        "repo_cache:repo_id->repo_id:CASCADE",
        "readme_cache:repo_id->repo_id:CASCADE",
        "readme_cache:readme_sha->content_sha:CASCADE",
      ),
      fkActions.toSet(),
    )
    val restrictTables = listOf(
      "local_repo_state",
      "repo_note",
      "repo_history",
      "star_state",
      "repo_update_state",
      "search_page_item",
    )
    for (table in restrictTables) {
      assertEquals(
        "ON DELETE RESTRICT expected on $table",
        listOf("RESTRICT"),
        RawSql.strings(db, "SELECT DISTINCT on_delete FROM pragma_foreign_key_list('$table') WHERE `table` = 'repo_cache'"),
      )
    }
    assertEquals(
      listOf("CASCADE"),
      RawSql.strings(db, "SELECT DISTINCT on_delete FROM pragma_foreign_key_list('readme_cache')"),
    )
    assertEquals(
      listOf("CASCADE"),
      RawSql.strings(db, "SELECT DISTINCT on_delete FROM pragma_foreign_key_list('search_page_item') WHERE `table` = 'search_page_cache'"),
    )
  }

  @Test
  fun fullNameUniqueIsCaseInsensitive(): Unit = runBlocking {
    db.repoDao().insertRepo(Fixtures.repo(1, fullName = "OctoCat/Hello-World"))
    assertNotNull(db.repoDao().getRepoByFullName("octocat/hello-world"))
    assertNotNull(db.repoDao().getRepoByFullName("  OCTOCAT/HELLO-WORLD".trim()))

    // 仅大小写不同的第二条 full_name 被 NOCASE 唯一索引拒绝
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.repoDao().insertRepo(Fixtures.repo(2, fullName = "octocat/hello-world")) }
    }
    // 同一 repo_id 但 full_name 与其他行仅大小写不同：UPDATE 同样被拒绝
    db.repoDao().insertRepo(Fixtures.repo(3, fullName = "other/repo"))
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking {
        db.repoDao().updateRepo(db.repoDao().getRepo(3)!!.copy(fullName = "OCTOCAT/HELLO-WORLD"))
      }
    }
    // 原值大小写刷新自己不应被误判为冲突
    assertTrue(db.repoDao().updateRepo(Fixtures.repo(1, fullName = "OCTOCAT/Hello-World", description = "updated")) > 0)
    assertEquals("updated", db.repoDao().getRepo(1)?.description)
    assertEquals(2, db.repoDao().countRepos())
    // foreign_key_check 仍为空
    RawSql.assertForeignKeyCheckClean(db)
  }

  @Test
  fun otherUniqueConstraintsAreEnforced(): Unit = runBlocking {
    // readme_cache: (repo_id, content_sha) 唯一（通过 Room 唯一索引；PK 限制一仓一行，但唯一索引同样存在）
    db.repoDao().insertRepo(Fixtures.repo(1))
    db.repoDao().insertRepo(Fixtures.repo(2))
    db.readmeDao().saveReadme(Fixtures.readme(1, contentSha = Fixtures.README_SHA_A))
    db.readmeDao().saveReadme(Fixtures.readme(2, contentSha = Fixtures.README_SHA_A))
    assertEquals(2, db.readmeDao().countReadmes())

    // search_page_cache: (query_text, page, sort, per_page) 唯一
    val key1 = Fixtures.searchCacheKey("kotlin", 1)
    val key2 = Fixtures.searchCacheKey("kotlin", 2)
    db.searchDao().replacePageWithRepoIds(Fixtures.searchPage(key1, page = 1), emptyList())
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking {
        db.searchDao().insertPage(Fixtures.searchPage(key2, page = 1)) // 同 query/page/sort/per_page，不同 key
      }
    }

    // search_page_item: (cache_key, repo_id) 唯一（同页不能重复仓库）
    val key3 = Fixtures.searchCacheKey("kotlin", 3)
    db.searchDao().insertPage(Fixtures.searchPage(key3, page = 3))
    db.searchDao().insertItem(Fixtures.item(key3, 0, 1))
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.searchDao().insertItem(Fixtures.item(key3, 1, 1)) }
    }
    // 不同 position 的同一 cache_key+position 冲突
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.searchDao().insertItem(Fixtures.item(key3, 0, 2)) }
    }

    // github_account: github_user_id 唯一
    db.accountDao().upsertAccount(Fixtures.account(githubUserId = 1001, login = "a"))
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking {
        RawSql.exec(
          db,
          "INSERT INTO github_account (id, github_user_id, login, scopes, authenticated_at, last_checked_at, star_list_synced_at) VALUES (2, 1001, 'b', '', 1, 1, NULL)",
        )
      }
    }
    Unit // JUnit 要求测试方法返回 void（assertThrows 返回 Throwable）
  }

  @Test
  fun fileDatabaseWithTriggersPassesRoomValidationOnReopen(): Unit = runBlocking {
    val name = "schema_validation_${System.nanoTime()}.db"
    try {
      var fileDb: GitNoteDatabase = GitNoteDatabase.build(context, name)
      try {
        fileDb.repoDao().insertRepo(Fixtures.repo(1))
        fileDb.localStateDao().setSaved(1, true, Fixtures.T0)
        fileDb.readmeDao().saveReadme(Fixtures.readme(1))
        assertEquals(22, RawSql.strings(fileDb, "SELECT name FROM sqlite_master WHERE type = 'trigger'").size)
        // 触发器确实生效
        assertThrows(SQLiteConstraintException::class.java) {
          runBlocking {
            RawSql.exec(fileDb, "UPDATE repo_cache SET is_archived = 5 WHERE repo_id = 1")
          }
        }
      } finally {
        fileDb.close()
      }

      // 重新打开：Room 校验 schema（表/索引）通过，onOpen 重新安装触发器且数据仍在
      fileDb = GitNoteDatabase.build(context, name)
      try {
        assertEquals("Description of repo 1", fileDb.repoDao().getRepo(1)?.description)
        assertEquals(22, RawSql.strings(fileDb, "SELECT name FROM sqlite_master WHERE type = 'trigger'").size)
        assertEquals(1L, RawSql.long(fileDb, "PRAGMA foreign_keys"))
        RawSql.assertForeignKeyCheckClean(fileDb)
        // 强制删除全部触发器后重新打开：onOpen 会幂等重装
        DatabaseConstraints.dropAll(fileDb.openHelper.writableDatabase)
        assertEquals(0, RawSql.strings(fileDb, "SELECT name FROM sqlite_master WHERE type = 'trigger'").size)
      } finally {
        fileDb.close()
      }
      fileDb = GitNoteDatabase.build(context, name)
      try {
        assertEquals(22, RawSql.strings(fileDb, "SELECT name FROM sqlite_master WHERE type = 'trigger'").size)
        assertThrows(SQLiteConstraintException::class.java) {
          runBlocking {
            RawSql.exec(fileDb, "UPDATE repo_cache SET is_archived = 5 WHERE repo_id = 1")
          }
        }
      } finally {
        fileDb.close()
      }

      // 数据库文件占用统计包含 db 文件（WAL 可选）
      assertTrue(GitNoteDatabase.databaseFootprintBytes(context, name) > 0L)
    } finally {
      context.deleteDatabase(name)
    }
  }

  @Test
  fun singletonReturnsSameInstance() {
    // 使用独立库名避免影响进程内其他测试；getInstance 使用默认库名。
    val first = GitNoteDatabase.getInstance(context)
    try {
      val second = GitNoteDatabase.getInstance(context)
      assertTrue(first === second)
      assertNotNull(first.feedDao())
      assertNull(RawSql.string(first, "SELECT name FROM sqlite_master WHERE type='table' AND name='__missing__'"))
      assertEquals(11, RawSql.strings(first, "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('room_master_table', 'android_metadata')").size)
      assertEquals(22, RawSql.strings(first, "SELECT name FROM sqlite_master WHERE type='trigger'").size)
    } finally {
      first.close()
      context.deleteDatabase(GitNoteDatabase.DATABASE_NAME)
    }
  }
}
