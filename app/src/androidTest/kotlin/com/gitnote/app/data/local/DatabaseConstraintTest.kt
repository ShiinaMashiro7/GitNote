package com.gitnote.app.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 验证 schema.sql 中无法由 Room `@Entity` 表达的 CHECK 约束：由 BEFORE INSERT/UPDATE 触发器兜底。
 * 每条约束用绕过 DAO 的原始 SQL 直接写入非法行，必须被 SQLiteConstraintException 拒绝。
 */
@RunWith(AndroidJUnit4::class)
class DatabaseConstraintTest {
  private lateinit var context: Context
  private lateinit var db: GitNoteDatabase

  private val sha40: String get() = "a".repeat(40)
  private val fp64: String get() = "f".repeat(64)

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = GitNoteDatabase.buildInMemory(context)
  }

  @After
  fun tearDown() {
    db.close()
  }

  private fun rejected(sql: String, vararg args: Any?) {
    assertThrows(SQLiteConstraintException::class.java) { RawSql.exec(db, sql, *args) }
  }

  private fun accepted(sql: String, vararg args: Any?) {
    RawSql.exec(db, sql, *args)
  }

  private fun seedRepo(id: Long = 1, fullName: String = "owner/repo$id") {
    runBlocking { db.repoDao().insertRepo(Fixtures.repo(id, fullName = fullName)) }
  }

  // ---- repo_cache ----

  @Test
  fun repoCache_insertConstraints() {
    seedRepo(1)
    val valid = arrayOf<Any?>(
      "INSERT INTO repo_cache (repo_id, full_name, owner_login, repo_name, stargazers_count, forks_count, topics_json, default_branch, html_url, is_archived, fetched_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
    )
    accepted(
      valid[0] as String, 2L, "owner/ok", "owner", "ok", 0L, 0L, "[]", "main", "https://github.com/owner/ok", 0, 1L,
    )
    fun bad(id: Long = 3, fullName: String = "owner/bad$id", owner: String = "owner", name: String = "bad", stars: Long = 0, forks: Long = 0, topics: String = "[]", branch: String = "main", html: String = "https://github.com/owner/bad", archived: Int = 0, fetchedAt: Long = 1L) =
      rejected(
        valid[0] as String, id, fullName, owner, name, stars, forks, topics, branch, html, archived, fetchedAt,
      )

    bad(id = 0) // repo_id <= 0
    bad(fullName = "noslash") // 必须含 '/'
    bad(fullName = "ab") // 长度 < 3
    bad(fullName = "o/" + "r".repeat(199)) // 长度 > 200
    bad(owner = "")
    bad(name = "")
    bad(stars = -1)
    bad(forks = -1)
    bad(topics = "x".repeat(4097))
    bad(branch = "")
    bad(html = "http://github.com/owner/bad")
    bad(html = "https://gitlab.com/owner/bad")
    bad(html = "https://github.com/" + "x".repeat(500))
    bad(archived = 2)
    bad(fetchedAt = -1)

    // UPDATE 触发器：nullable 字段上限
    rejected("UPDATE repo_cache SET description = ? WHERE repo_id = 1", "d".repeat(4001))
    rejected("UPDATE repo_cache SET language = ? WHERE repo_id = 1", "l".repeat(65))
    rejected("UPDATE repo_cache SET license_spdx = ? WHERE repo_id = 1", "m".repeat(65))
    rejected("UPDATE repo_cache SET cover_url = ? WHERE repo_id = 1", "http://example.com/a.png")
    rejected("UPDATE repo_cache SET cover_url = ? WHERE repo_id = 1", "https://example.com/" + "a".repeat(2040))
    rejected("UPDATE repo_cache SET pushed_at = -1 WHERE repo_id = 1")
    rejected("UPDATE repo_cache SET created_at = -1 WHERE repo_id = 1")
    rejected("UPDATE repo_cache SET updated_at = -1 WHERE repo_id = 1")
    rejected("UPDATE repo_cache SET etag = ? WHERE repo_id = 1", "e".repeat(257))
    rejected("UPDATE repo_cache SET is_archived = 2 WHERE repo_id = 1")
    rejected("UPDATE repo_cache SET full_name = 'noslash' WHERE repo_id = 1")
    // 合法上限值可写入
    accepted("UPDATE repo_cache SET description = ?, language = ?, license_spdx = ?, etag = ? WHERE repo_id = 1", "d".repeat(4000), "l".repeat(64), "m".repeat(64), "e".repeat(256))
    accepted("UPDATE repo_cache SET cover_url = ?, topics_json = ? WHERE repo_id = 1", "https://example.com/" + "a".repeat(2000), "x".repeat(4096))
    accepted("UPDATE repo_cache SET is_archived = 1 WHERE repo_id = 1")
    assertEquals(2, RawSql.count(db, "repo_cache"))
  }

  // ---- readme_cache ----

  @Test
  fun readmeCache_constraints() {
    seedRepo(1)
    val insert = "INSERT INTO readme_cache (repo_id, content_sha, branch, readme_path, markdown_text, content_bytes, is_truncated, fetched_at, last_used_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
    accepted(insert, 1L, sha40, "main", "README.md", "hello", 5, 0, 10L, 10L)

    // 字节数必须等于 markdown_text 的实际 UTF-8 字节数
    rejected("UPDATE readme_cache SET content_bytes = 6 WHERE repo_id = 1")
    rejected("UPDATE readme_cache SET markdown_text = '你好', content_bytes = 3 WHERE repo_id = 1")
    accepted("UPDATE readme_cache SET markdown_text = '你好', content_bytes = 6 WHERE repo_id = 1")
    // markdown_text 1..300000
    rejected("UPDATE readme_cache SET markdown_text = '', content_bytes = 0 WHERE repo_id = 1")
    rejected("UPDATE readme_cache SET markdown_text = ?, content_bytes = 300001 WHERE repo_id = 1", "a".repeat(300_001))
    accepted("UPDATE readme_cache SET markdown_text = ?, content_bytes = 300000 WHERE repo_id = 1", "a".repeat(300_000))
    // content_bytes 1..524288
    rejected("UPDATE readme_cache SET content_bytes = 524289 WHERE repo_id = 1")
    // content_sha 40..64
    rejected("UPDATE readme_cache SET content_sha = ? WHERE repo_id = 1", "a".repeat(39))
    rejected("UPDATE readme_cache SET content_sha = ? WHERE repo_id = 1", "a".repeat(65))
    // branch / path
    rejected("UPDATE readme_cache SET branch = '' WHERE repo_id = 1")
    rejected("UPDATE readme_cache SET readme_path = '' WHERE repo_id = 1")
    rejected("UPDATE readme_cache SET readme_path = ? WHERE repo_id = 1", "p".repeat(513))
    rejected("UPDATE readme_cache SET is_truncated = 2 WHERE repo_id = 1")
    rejected("UPDATE readme_cache SET fetched_at = -1 WHERE repo_id = 1")
    rejected("UPDATE readme_cache SET last_used_at = -1 WHERE repo_id = 1")
    rejected("UPDATE readme_cache SET last_used_at = 9, fetched_at = 10 WHERE repo_id = 1")
  }

  // ---- github_account ----

  @Test
  fun githubAccount_constraints() {
    val insert = "INSERT INTO github_account (id, github_user_id, login, display_name, avatar_url, scopes, authenticated_at, last_checked_at, star_list_synced_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
    accepted(insert, 1, 1001L, "octocat", null, null, "", 100L, 100L, null)

    // id 必须为 1
    rejected(insert, 3, 1003L, "x", null, null, "", 1L, 1L, null)
    // github_user_id > 0
    rejected("UPDATE github_account SET github_user_id = 0 WHERE id = 1")
    // login 1..100
    rejected("UPDATE github_account SET login = '' WHERE id = 1")
    rejected("UPDATE github_account SET login = ? WHERE id = 1", "l".repeat(101))
    // display_name <= 200
    rejected("UPDATE github_account SET display_name = ? WHERE id = 1", "d".repeat(201))
    // avatar_url https 且 <= 2048
    rejected("UPDATE github_account SET avatar_url = 'http://example.com/a.png' WHERE id = 1")
    rejected("UPDATE github_account SET avatar_url = ? WHERE id = 1", "https://example.com/" + "a".repeat(2030))
    accepted("UPDATE github_account SET avatar_url = ?, display_name = ?, login = ? WHERE id = 1", "https://example.com/a.png", "d".repeat(200), "l".repeat(100))
    // scopes <= 256
    rejected("UPDATE github_account SET scopes = ? WHERE id = 1", "s".repeat(257))
    // 时间
    rejected("UPDATE github_account SET authenticated_at = -1 WHERE id = 1")
    rejected("UPDATE github_account SET last_checked_at = -1 WHERE id = 1")
    rejected("UPDATE github_account SET star_list_synced_at = -1 WHERE id = 1")
    // last_checked_at >= authenticated_at
    rejected("UPDATE github_account SET authenticated_at = 150, last_checked_at = 100, star_list_synced_at = NULL WHERE id = 1")
    // star_list_synced_at >= authenticated_at
    rejected("UPDATE github_account SET authenticated_at = 200, last_checked_at = 200, star_list_synced_at = 150 WHERE id = 1")
    // 空字符串 scopes 合法；NULL 不允许
    rejected("UPDATE github_account SET scopes = NULL WHERE id = 1")
    rejected(insert, 3, 1003L, "x", null, null, null, 1L, 1L, null)
  }

  // ---- search_page_cache / search_page_item ----

  @Test
  fun searchCache_constraints() {
    val insert = "INSERT INTO search_page_cache (cache_key, query_text, page, sort, per_page, total_count, incomplete_results, fetched_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
    val key = "k".repeat(64)
    accepted(insert, key, "kotlin", 1, "best-match", 24, 10, 0, 100L, 200L)

    fun bad(key: String = "j".repeat(64), query: String = "q", page: Int = 1, sort: String = "stars", perPage: Int = 24, total: Int? = null, incomplete: Int = 0, fetched: Long = 1L, expires: Long = 2L) =
      rejected(insert, key, query, page, sort, perPage, total, incomplete, fetched, expires)

    bad(key = "short")
    bad(query = "")
    bad(query = "q".repeat(257))
    bad(page = 0)
    bad(page = 101)
    bad(sort = "newest")
    bad(perPage = 0)
    bad(perPage = 101)
    bad(total = -1, query = "q2")
    bad(incomplete = 2, query = "q3")
    bad(fetched = -1)
    bad(expires = -1)
    bad(fetched = 100, expires = 99, query = "q4")
    // nullable total_count / 合法边界
    accepted(insert, "i".repeat(64), "q5", 100, "updated", 100, null, 1, 0L, 0L)

    seedRepo(1)
    seedRepo(2)
    val itemInsert = "INSERT INTO search_page_item (cache_key, position, repo_id) VALUES (?, ?, ?)"
    accepted(itemInsert, key, 0, 1L)
    accepted(itemInsert, key, 99, 2L)
    rejected(itemInsert, key, 100, 1L) // position > 99
    rejected(itemInsert, key, -1, 1L)
    rejected("UPDATE search_page_item SET position = 100 WHERE cache_key = ? AND position = 0", key)
    // 外键：repo_id 必须存在
    rejected(itemInsert, key, 5, 999L)
    // search_page_cache 删除级联 items
    runBlocking { db.searchDao().deletePage(key) }
    assertEquals(0, RawSql.count(db, "search_page_item"))
  }

  // ---- ai_result_cache ----

  @Test
  fun aiResultCache_constraints() {
    seedRepo(1)
    runBlocking { db.readmeDao().saveReadme(Fixtures.readme(1, contentSha = sha40)) }
    val insert = "INSERT INTO ai_result_cache (cache_key, repo_id, task_kind, readme_sha, source_sha, target_lang, provider, endpoint_fingerprint, model, prompt_version, preprocess_version, output_text, tokens_in, tokens_out, created_at, last_used_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
    fun key(n: Int) = n.toString(16).padStart(64, '0')
    fun good(
      n: Int,
      task: String = "readme_summary",
      readmeSha: String? = sha40,
      sourceSha: String = sha40,
      lang: String = "zh-CN",
      provider: String = "deepseek",
      endpoint: String = fp64,
      model: String = "deepseek-chat",
      prompt: Int = 1,
      preprocess: Int = 1,
      output: String = "ok",
      tokensIn: Int? = null,
      tokensOut: Int? = null,
      createdAt: Long = 10L,
      lastUsedAt: Long = 10L,
    ) = accepted(
      insert, key(n), 1L, task, readmeSha, sourceSha, lang, provider, endpoint, model, prompt, preprocess, output,
      tokensIn, tokensOut, createdAt, lastUsedAt,
    )

    fun bad(
      n: Int,
      task: String = "readme_summary",
      readmeSha: String? = sha40,
      sourceSha: String = sha40,
      lang: String = "zh-CN",
      provider: String = "deepseek",
      endpoint: String = fp64,
      model: String = "deepseek-chat",
      prompt: Int = 1,
      preprocess: Int = 1,
      output: String = "ok",
      tokensIn: Int? = null,
      tokensOut: Int? = null,
      createdAt: Long = 10L,
      lastUsedAt: Long = 10L,
    ) = rejected(
      insert, key(n), 1L, task, readmeSha, sourceSha, lang, provider, endpoint, model, prompt, preprocess, output,
      tokensIn, tokensOut, createdAt, lastUsedAt,
    )

    // 合法样本
    good(1)
    good(2, task = "readme_translation", output = "translated")
    good(3, task = "meta_translation", readmeSha = null, sourceSha = "b".repeat(64), output = "标题")
    good(4, output = "x".repeat(20_000)) // summary 上限
    good(5, task = "readme_translation", output = "x".repeat(300_000)) // translation 上限
    good(6, task = "meta_translation", readmeSha = null, output = "x".repeat(8_000)) // meta 上限
    good(7, readmeSha = sha40, sourceSha = sha40, tokensIn = 0, tokensOut = 0)
    // 块级翻译缓存：不挂整篇 README SHA（避免 README 更新时级联删除），source_sha 为 64 位块内容 hash。
    good(8, task = "readme_translation_block", readmeSha = null, sourceSha = "b".repeat(64), output = "译文")

    // 输出长度与 task 关系
    bad(10, output = "x".repeat(20_001))
    bad(11, output = "")
    bad(12, task = "readme_translation", output = "x".repeat(300_001))
    bad(13, task = "meta_translation", readmeSha = null, output = "x".repeat(8_001))
    bad(14, task = "readme_summary", readmeSha = null) // README 任务 readme_sha 必须非空
    bad(15, task = "readme_translation", readmeSha = null)
    bad(16, sourceSha = "b".repeat(40)) // source_sha = readme_sha
    bad(17, task = "meta_translation", readmeSha = sha40, sourceSha = sha40) // meta readme_sha 必须为 NULL
    bad(18, task = "unknown_task")
    // 字段长度
    bad(19, sourceSha = "a".repeat(39))
    bad(20, sourceSha = "a".repeat(65))
    bad(21, lang = "z")
    bad(22, lang = "z".repeat(36))
    bad(23, provider = "")
    bad(24, provider = "p".repeat(33))
    bad(25, endpoint = "f".repeat(63))
    bad(26, model = "")
    bad(27, model = "m".repeat(101))
    // 版本与时间
    bad(28, prompt = 0)
    bad(29, prompt = 1_000_001)
    bad(30, preprocess = 0)
    bad(31, preprocess = 1_000_001)
    bad(32, tokensIn = -1)
    bad(33, tokensOut = -1)
    bad(34, createdAt = -1)
    bad(35, lastUsedAt = -1)
    bad(36, createdAt = 10, lastUsedAt = 9)
    // 组合外键：README 任务的 readme_sha 必须匹配当前 readme_cache.content_sha
    bad(37, readmeSha = "c".repeat(40), sourceSha = "c".repeat(40))
    // 块级翻译缓存：readme_sha 必须为 NULL、source_sha 必须是 64 位、输出上限 300000
    bad(38, task = "readme_translation_block", sourceSha = "b".repeat(64))
    bad(39, task = "readme_translation_block", readmeSha = null, sourceSha = "b".repeat(40))
    bad(40, task = "readme_translation_block", readmeSha = null, sourceSha = "b".repeat(64), output = "x".repeat(300_001))
    // UPDATE 也受约束
    rejected("UPDATE ai_result_cache SET output_text = '' WHERE cache_key = ?", key(1))
    rejected("UPDATE ai_result_cache SET task_kind = 'meta_translation' WHERE cache_key = ?", key(1))
    rejected("UPDATE ai_result_cache SET last_used_at = 5 WHERE cache_key = ?", key(1))
    assertEquals(8, RawSql.count(db, "ai_result_cache"))
  }

  @Test
  fun aiResultCache_upgradeFromOldTriggerDefinition_startsAcceptingBlockTask() {
    seedRepo(1)
    runBlocking { db.readmeDao().saveReadme(Fixtures.readme(1, contentSha = sha40)) }
    val raw = db.openHelper.writableDatabase
    val insertSql = "INSERT INTO ai_result_cache (cache_key, repo_id, task_kind, readme_sha, source_sha, target_lang, provider, endpoint_fingerprint, model, prompt_version, preprocess_version, output_text, tokens_in, tokens_out, created_at, last_used_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
    val key = "9".repeat(64)
    val args = arrayOf<Any?>(
      key, 1L, "readme_translation_block", null, "b".repeat(64), "zh-CN", "deepseek", fp64,
      "deepseek-chat", 1, 1, "译文", null, null, 10L, 10L,
    )

    // 模拟从 0.2.x 覆盖安装：旧库里留着不允许 readme_translation_block 的触发器。
    raw.execSQL("DROP TRIGGER IF EXISTS trg_ai_result_cache_insert")
    raw.execSQL(
      """
      CREATE TRIGGER trg_ai_result_cache_insert BEFORE INSERT ON ai_result_cache
      BEGIN
        SELECT CASE WHEN NEW.task_kind NOT IN ('readme_summary', 'readme_translation', 'meta_translation')
          THEN RAISE(ABORT, 'stale ai_result_cache.task_kind') END;
      END
      """.trimIndent(),
    )
    rejected(insertSql, *args)

    // 下一次打开数据库时重新安装：旧定义必须被替换，同一行随后可以写入。
    DatabaseConstraints.install(raw)
    accepted(insertSql, *args)
    assertEquals(1, RawSql.count(db, "ai_result_cache"))
  }

  // ---- local_repo_state ----

  @Test
  fun localRepoState_constraints() {
    seedRepo(1)
    val insert = "INSERT INTO local_repo_state (repo_id, saved, hidden, saved_at, hidden_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)"
    accepted(insert, 1L, 0, 0, null, null, 10L)
    accepted("DELETE FROM local_repo_state")
    accepted(insert, 1L, 1, 1, 10L, 20L, 20L)

    fun bad(saved: Int = 0, hidden: Int = 0, savedAt: Long? = null, hiddenAt: Long? = null, updatedAt: Long = 10L, repoId: Long = 1L) =
      rejected("UPDATE local_repo_state SET saved = ?, hidden = ?, saved_at = ?, hidden_at = ?, updated_at = ? WHERE repo_id = ?", saved, hidden, savedAt, hiddenAt, updatedAt, repoId)

    bad(saved = 1, savedAt = null) // saved=1 必须带 saved_at
    bad(saved = 0, savedAt = 10L) // saved=0 必须无 saved_at
    bad(saved = 1, savedAt = 10L, hidden = 1, hiddenAt = null) // hidden=1 必须带 hidden_at
    bad(saved = 1, savedAt = 10L, hidden = 0, hiddenAt = 10L) // hidden=0 必须无 hidden_at
    bad(saved = 2, savedAt = 10L) // 布尔值只允许 0/1
    bad(hidden = 2, hiddenAt = 10L)
    bad(saved = 1, savedAt = -1)
    bad(saved = 1, savedAt = 10L, hidden = 1, hiddenAt = -1)
    bad(updatedAt = -1)
    // INSERT 同样拒绝
    rejected(insert, 1L, 1, 0, null, null, 10L)
    rejected(insert, 1L, 0, 1, null, null, 10L)
    rejected(insert, 1L, 2, 0, null, null, 10L)
    // 合法组合：saved=1 且 hidden=1（收藏里仍显示）
    accepted("UPDATE local_repo_state SET saved = 1, hidden = 1, saved_at = 30, hidden_at = 30, updated_at = 30 WHERE repo_id = 1")
  }

  // ---- repo_note / repo_history ----

  @Test
  fun repoNote_andRepoHistory_constraints() {
    seedRepo(1)
    val noteInsert = "INSERT INTO repo_note (repo_id, body, created_at, updated_at) VALUES (?, ?, ?, ?)"
    accepted(noteInsert, 1L, "note", 10L, 10L)
    rejected(noteInsert, 1L, "", 10L, 10L)
    // SQLite 默认 trim() 只去掉空格（与 schema.sql 的 CHECK 一致）；纯空白由 DAO 的 addNote/updateNote 拦截
    rejected(noteInsert, 1L, "   ", 10L, 10L)
    rejected(noteInsert, 1L, "n".repeat(2001), 10L, 10L)
    accepted(noteInsert, 1L, "n".repeat(2000), 10L, 10L)
    rejected(noteInsert, 1L, "note", -1L, 10L)
    rejected(noteInsert, 1L, "note", 10L, 9L)
    rejected(noteInsert, 1L, "note", 10L, -1L)
    rejected("UPDATE repo_note SET body = '  ' WHERE note_id = 1")
    rejected("UPDATE repo_note SET updated_at = created_at - 1 WHERE note_id = 1")
    // 外键：repo 必须存在
    rejected(noteInsert, 999L, "note", 10L, 10L)

    val historyInsert = "INSERT INTO repo_history (repo_id, first_viewed_at, last_viewed_at, view_count) VALUES (?, ?, ?, ?)"
    accepted(historyInsert, 1L, 10L, 20L, 3)
    rejected(historyInsert, 2L, 10L, 20L, 0)
    rejected(historyInsert, 2L, 20L, 10L, 1) // last_viewed_at >= first_viewed_at
    rejected(historyInsert, 2L, -1L, 10L, 1)
    rejected(historyInsert, 2L, 10L, -1L, 1)
    rejected(historyInsert, 999L, 10L, 10L, 1)
    rejected("UPDATE repo_history SET view_count = 0 WHERE repo_id = 1")
    rejected("UPDATE repo_history SET last_viewed_at = 9 WHERE repo_id = 1")
  }

  // ---- star_state ----

  @Test
  fun starState_constraints() {
    seedRepo(1)
    seedRepo(2)
    val insert = "INSERT INTO star_state (repo_id, is_starred, pending_target, sync_status, last_synced_at, last_attempt_at, last_error, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"

    fun bad(repoId: Long = 1L, isStarred: Int = 0, pending: Int? = null, status: String = "synced", syncedAt: Long = 10L, attemptAt: Long? = null, error: String? = null, updatedAt: Long = 10L) =
      rejected(insert, repoId, isStarred, pending, status, syncedAt, attemptAt, error, updatedAt)

    // 合法：synced 无 pending；pending/failed 时 pending 与确认值不同
    accepted(insert, 1L, 0, null, "synced", 10L, null, null, 10L)
    accepted("DELETE FROM star_state")
    accepted(insert, 1L, 0, 1, "pending", 10L, 10L, null, 10L)
    accepted("DELETE FROM star_state")
    accepted(insert, 1L, 1, 0, "failed", 10L, 10L, "timeout", 10L)
    accepted("DELETE FROM star_state")
    accepted(insert, 1L, 0, null, "synced", 10L, null, null, 10L)

    bad(isStarred = 2)
    bad(pending = 2, status = "pending")
    bad(status = "unknown")
    bad(syncedAt = -1)
    bad(attemptAt = -1, status = "failed", pending = 1)
    bad(error = "e".repeat(501))
    bad(updatedAt = -1)
    // synced 时 pending_target 必须为 NULL
    bad(status = "synced", pending = 1)
    bad(status = "synced", pending = 0)
    // pending/failed 时 pending_target 必须非空且与 is_starred 不同
    bad(status = "pending", pending = null)
    bad(status = "failed", pending = null)
    bad(status = "pending", pending = 0) // is_starred=0, pending=0
    bad(isStarred = 1, status = "failed", pending = 1)
    // last_synced_at <= updated_at
    bad(syncedAt = 20, updatedAt = 10)
    // 合法上界
    accepted("UPDATE star_state SET last_error = ? WHERE repo_id = 1", "e".repeat(500))
    accepted("UPDATE star_state SET last_error = NULL, last_synced_at = 20, updated_at = 20 WHERE repo_id = 1")
    // UPDATE 触发同样约束
    rejected("UPDATE star_state SET sync_status = 'pending', pending_target = NULL WHERE repo_id = 1")
    rejected("UPDATE star_state SET sync_status = 'synced', pending_target = 1 WHERE repo_id = 1")
    rejected("UPDATE star_state SET sync_status = 'failed', pending_target = is_starred WHERE repo_id = 1")
    rejected("UPDATE star_state SET is_starred = 3 WHERE repo_id = 1")
  }

  // ---- repo_update_state ----

  @Test
  fun repoUpdateState_constraints() {
    seedRepo(1)
    val insert = "INSERT INTO repo_update_state (repo_id, latest_sha, latest_commit_at, last_seen_sha, latest_readme_sha, last_seen_readme_sha, last_checked_at, last_error, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
    val other = "b".repeat(40)

    fun bad(repoId: Long = 1L, latestSha: String? = null, latestCommitAt: Long? = null, lastSeenSha: String? = null, latestReadmeSha: String? = null, lastSeenReadmeSha: String? = null, lastCheckedAt: Long? = null, error: String? = null, createdAt: Long = 10L, updatedAt: Long = 10L) =
      rejected(insert, repoId, latestSha, latestCommitAt, lastSeenSha, latestReadmeSha, lastSeenReadmeSha, lastCheckedAt, error, createdAt, updatedAt)

    // 合法：空基线；已检查（基线相等）；已检查（有更新）
    accepted(insert, 1L, null, null, null, null, null, null, null, 10L, 10L)
    accepted("DELETE FROM repo_update_state")
    accepted(insert, 1L, sha40, 100L, sha40, other, other, 20L, null, 10L, 20L)
    accepted("DELETE FROM repo_update_state")
    accepted(insert, 1L, sha40, 100L, other, other, other, 20L, null, 10L, 20L)

    bad(latestSha = sha40) // last_checked_at NULL 时基线必须全空
    bad(lastSeenSha = sha40)
    bad(latestReadmeSha = sha40)
    bad(lastSeenReadmeSha = sha40)
    bad(latestCommitAt = 100L)
    bad(latestSha = sha40, latestCommitAt = null, lastCheckedAt = 20L, createdAt = 10L, updatedAt = 20L) // 成对
    bad(latestSha = null, latestCommitAt = 100L, lastCheckedAt = 20L, createdAt = 10L, updatedAt = 20L)
    bad(createdAt = -1)
    bad(updatedAt = -1)
    bad(createdAt = 10L, updatedAt = 9L) // updated_at >= created_at
    bad(lastCheckedAt = 5L, createdAt = 10L, updatedAt = 20L) // last_checked_at >= created_at
    bad(lastCheckedAt = 30L, createdAt = 10L, updatedAt = 20L) // last_checked_at <= updated_at
    bad(latestSha = "a".repeat(39), latestCommitAt = 100L, lastCheckedAt = 20L, createdAt = 10L, updatedAt = 20L)
    bad(latestSha = "a".repeat(65), latestCommitAt = 100L, lastCheckedAt = 20L, createdAt = 10L, updatedAt = 20L)
    bad(latestSha = sha40, latestCommitAt = -1, lastCheckedAt = 20L, createdAt = 10L, updatedAt = 20L)
    bad(latestSha = sha40, latestCommitAt = 100L, lastCheckedAt = 20L, error = "e".repeat(501), createdAt = 10L, updatedAt = 20L)
    bad(latestSha = sha40, latestCommitAt = 100L, lastCheckedAt = 20L, createdAt = 10L, updatedAt = 20L, lastSeenSha = "a".repeat(39))
    bad(latestSha = sha40, latestCommitAt = 100L, lastCheckedAt = 20L, createdAt = 10L, updatedAt = 20L, latestReadmeSha = "a".repeat(39))
    bad(latestSha = sha40, latestCommitAt = 100L, lastCheckedAt = 20L, createdAt = 10L, updatedAt = 20L, lastSeenReadmeSha = "a".repeat(65))

    // UPDATE 不能清空 last_checked_at 同时保留 latest/seen（已检查行）
    rejected("UPDATE repo_update_state SET last_checked_at = NULL WHERE repo_id = 1")
    rejected("UPDATE repo_update_state SET latest_commit_at = NULL WHERE repo_id = 1")
    rejected("UPDATE repo_update_state SET latest_sha = NULL WHERE repo_id = 1")
    rejected("UPDATE repo_update_state SET last_checked_at = 9 WHERE repo_id = 1")
    rejected("UPDATE repo_update_state SET last_checked_at = 21, updated_at = 20 WHERE repo_id = 1")
    rejected("UPDATE repo_update_state SET updated_at = 19 WHERE repo_id = 1")
    rejected("UPDATE repo_update_state SET last_error = ? WHERE repo_id = 1", "e".repeat(501))
    // 合法 UPDATE：失败只写 error/updated_at
    accepted("UPDATE repo_update_state SET last_error = 'timeout', updated_at = 25 WHERE repo_id = 1")
    assertEquals(1, RawSql.count(db, "repo_update_state"))
  }

  @Test
  fun nullableTimeAndExternalKeyViolations() {
    seedRepo(1)
    // CHECK 之外：外键失败同样是 SQLiteConstraintException
    rejected("INSERT INTO readme_cache (repo_id, content_sha, branch, readme_path, markdown_text, content_bytes, is_truncated, fetched_at, last_used_at) VALUES (999, ?, 'main', 'README.md', 'x', 1, 0, 1, 1)", sha40)
    rejected("INSERT INTO local_repo_state (repo_id, saved, hidden, saved_at, hidden_at, updated_at) VALUES (999, 0, 0, NULL, NULL, 1)")
    rejected("INSERT INTO ai_result_cache (cache_key, repo_id, task_kind, readme_sha, source_sha, target_lang, provider, endpoint_fingerprint, model, prompt_version, preprocess_version, output_text, created_at, last_used_at) VALUES (?, 999, 'meta_translation', NULL, ?, 'zh-CN', 'deepseek', ?, 'deepseek-chat', 1, 1, 'x', 1, 1)", "c".repeat(64), sha40, fp64)
    // 删除仍被用户数据引用的 repo_cache 被 RESTRICT 拒绝（未引用时可删）
    accepted("INSERT INTO repo_note (repo_id, body, created_at, updated_at) VALUES (1, 'note', 1, 1)")
    rejected("DELETE FROM repo_cache WHERE repo_id = 1")
    assertEquals(1L, RawSql.long(db, "SELECT repo_id FROM repo_cache WHERE repo_id = 1"))
    // 失败后事务仍可用：移除用户数据后可删除孤儿仓库
    accepted("DELETE FROM repo_note WHERE repo_id = 1")
    accepted("DELETE FROM repo_cache WHERE repo_id = 1")
    assertEquals(0, RawSql.count(db, "repo_cache"))
  }
}
