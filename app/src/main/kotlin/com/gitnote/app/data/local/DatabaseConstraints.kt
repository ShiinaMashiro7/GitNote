package com.gitnote.app.data.local

import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.execSQL

/**
 * Room `@Entity` 无法表达的 CHECK 约束通过 SQLite 触发器在 `onCreate` / `onOpen` 安装。
 *
 * - 每张业务表都有 BEFORE INSERT / BEFORE UPDATE 触发器，逐条对应 schema.sql 的行级 CHECK
 *   （布尔值 0/1、长度/URL 前缀、时间非负与先后关系、star 状态机、update 基线、local saved/hidden 与时间绑定、
 *   AI 输出/task 关系、README 字节数 = 实际 UTF-8 长度等）。
 * - 跨行约束（外键、UNIQUE、ON DELETE 策略）由 Room 生成的表 DDL 与唯一索引负责：
 *   `repo_cache.full_name` 用 `ColumnInfo.NOCASE` + 唯一索引 `uq_repo_cache_full_name_nocase` 实现 NOCASE 唯一；
 *   `github_user_id`、`readme_cache(repo_id, content_sha)`、`search_page_cache(query_text, page, sort, per_page)`、
 *   `search_page_item(cache_key, repo_id)` 均为 Room 声明的唯一索引。
 * - 触发器只创建在 sqlite_master(type='trigger') 中，不影响 Room 打开时的 schema 校验。
 * - `PRAGMA foreign_keys = ON` 在 onOpen 再确认一次（Room 生成的 onOpen 也会开启）。
 */
object DatabaseConstraints {
  private data class Rule(val condition: String, val message: String)

  private fun trigger(table: String, event: String, rules: List<Rule>): String {
    val name = "trg_${table}_${event.lowercase()}"
    val body = rules.joinToString("\n") { rule ->
      "  SELECT CASE WHEN ${rule.condition} THEN RAISE(ABORT, '${rule.message}') END;"
    }
    return "CREATE TRIGGER IF NOT EXISTS $name BEFORE $event ON $table\nBEGIN\n$body\nEND"
  }

  private fun rowTriggers(table: String, rules: List<Rule>): List<String> =
    listOf(trigger(table, "INSERT", rules), trigger(table, "UPDATE", rules))

  // ---- github_account ----
  private val GITHUB_ACCOUNT_RULES = listOf(
    Rule("NEW.id <> 1", "github_account.id must be 1"),
    Rule("NEW.github_user_id <= 0", "github_account.github_user_id must be > 0"),
    Rule("length(NEW.login) NOT BETWEEN 1 AND 100", "github_account.login must be 1..100 chars"),
    Rule(
      "NEW.display_name IS NOT NULL AND length(NEW.display_name) > 200",
      "github_account.display_name exceeds 200 chars",
    ),
    Rule(
      "NEW.avatar_url IS NOT NULL AND (length(NEW.avatar_url) > 2048 OR NEW.avatar_url NOT LIKE 'https://%')",
      "github_account.avatar_url must be a https URL up to 2048 chars",
    ),
    Rule("length(NEW.scopes) > 256", "github_account.scopes exceeds 256 chars"),
    Rule("NEW.authenticated_at < 0", "github_account.authenticated_at must be >= 0"),
    Rule("NEW.last_checked_at < 0", "github_account.last_checked_at must be >= 0"),
    Rule(
      "NEW.star_list_synced_at IS NOT NULL AND (NEW.star_list_synced_at < 0 OR NEW.star_list_synced_at < NEW.authenticated_at)",
      "github_account.star_list_synced_at must be >= authenticated_at",
    ),
    Rule(
      "NEW.last_checked_at < NEW.authenticated_at",
      "github_account.last_checked_at must be >= authenticated_at",
    ),
  )

  // ---- repo_cache ----
  private val REPO_CACHE_RULES = listOf(
    Rule("NEW.repo_id <= 0", "repo_cache.repo_id must be > 0"),
    Rule(
      "length(NEW.full_name) NOT BETWEEN 3 AND 200 OR instr(NEW.full_name, '/') <= 1",
      "repo_cache.full_name must be 3..200 chars and contain a slash after the first char",
    ),
    Rule("length(NEW.owner_login) NOT BETWEEN 1 AND 100", "repo_cache.owner_login must be 1..100 chars"),
    Rule("length(NEW.repo_name) NOT BETWEEN 1 AND 100", "repo_cache.repo_name must be 1..100 chars"),
    Rule(
      "NEW.description IS NOT NULL AND length(NEW.description) > 4000",
      "repo_cache.description exceeds 4000 chars",
    ),
    Rule("NEW.language IS NOT NULL AND length(NEW.language) > 64", "repo_cache.language exceeds 64 chars"),
    Rule("NEW.stargazers_count < 0", "repo_cache.stargazers_count must be >= 0"),
    Rule("NEW.forks_count < 0", "repo_cache.forks_count must be >= 0"),
    Rule("length(NEW.topics_json) > 4096", "repo_cache.topics_json exceeds 4096 chars"),
    Rule("length(NEW.default_branch) NOT BETWEEN 1 AND 255", "repo_cache.default_branch must be 1..255 chars"),
    Rule(
      "length(NEW.html_url) > 512 OR NEW.html_url NOT LIKE 'https://github.com/%'",
      "repo_cache.html_url must be a https://github.com/ URL up to 512 chars",
    ),
    Rule(
      "NEW.license_spdx IS NOT NULL AND length(NEW.license_spdx) > 64",
      "repo_cache.license_spdx exceeds 64 chars",
    ),
    Rule("NEW.is_archived NOT IN (0, 1)", "repo_cache.is_archived must be 0 or 1"),
    Rule(
      "NEW.cover_url IS NOT NULL AND (length(NEW.cover_url) > 2048 OR NEW.cover_url NOT LIKE 'https://%')",
      "repo_cache.cover_url must be a https URL up to 2048 chars",
    ),
    Rule("NEW.pushed_at IS NOT NULL AND NEW.pushed_at < 0", "repo_cache.pushed_at must be >= 0"),
    Rule("NEW.created_at IS NOT NULL AND NEW.created_at < 0", "repo_cache.created_at must be >= 0"),
    Rule("NEW.updated_at IS NOT NULL AND NEW.updated_at < 0", "repo_cache.updated_at must be >= 0"),
    Rule("NEW.fetched_at < 0", "repo_cache.fetched_at must be >= 0"),
    Rule("NEW.etag IS NOT NULL AND length(NEW.etag) > 256", "repo_cache.etag exceeds 256 chars"),
  )

  // ---- readme_cache ----
  private val README_CACHE_RULES = listOf(
    Rule("length(NEW.content_sha) NOT BETWEEN 40 AND 64", "readme_cache.content_sha must be 40..64 chars"),
    Rule("length(NEW.branch) NOT BETWEEN 1 AND 255", "readme_cache.branch must be 1..255 chars"),
    Rule("length(NEW.readme_path) NOT BETWEEN 1 AND 512", "readme_cache.readme_path must be 1..512 chars"),
    Rule(
      "length(NEW.markdown_text) NOT BETWEEN 1 AND 300000",
      "readme_cache.markdown_text must be 1..300000 chars",
    ),
    Rule("NEW.content_bytes NOT BETWEEN 1 AND 524288", "readme_cache.content_bytes must be 1..524288"),
    Rule(
      "NEW.content_bytes <> length(CAST(NEW.markdown_text AS BLOB))",
      "readme_cache.content_bytes must equal the UTF-8 byte length of markdown_text",
    ),
    Rule("NEW.is_truncated NOT IN (0, 1)", "readme_cache.is_truncated must be 0 or 1"),
    Rule("NEW.fetched_at < 0", "readme_cache.fetched_at must be >= 0"),
    Rule("NEW.last_used_at < 0", "readme_cache.last_used_at must be >= 0"),
    Rule("NEW.last_used_at < NEW.fetched_at", "readme_cache.last_used_at must be >= fetched_at"),
  )

  // ---- search_page_cache ----
  private val SEARCH_PAGE_CACHE_RULES = listOf(
    Rule("length(NEW.cache_key) <> 64", "search_page_cache.cache_key must be 64 chars"),
    Rule("length(NEW.query_text) NOT BETWEEN 1 AND 256", "search_page_cache.query_text must be 1..256 chars"),
    Rule("NEW.page NOT BETWEEN 1 AND 100", "search_page_cache.page must be 1..100"),
    Rule("NEW.sort NOT IN ('best-match', 'stars', 'updated')", "search_page_cache.sort is invalid"),
    Rule("NEW.per_page NOT BETWEEN 1 AND 100", "search_page_cache.per_page must be 1..100"),
    Rule("NEW.total_count IS NOT NULL AND NEW.total_count < 0", "search_page_cache.total_count must be >= 0"),
    Rule("NEW.incomplete_results NOT IN (0, 1)", "search_page_cache.incomplete_results must be 0 or 1"),
    Rule("NEW.fetched_at < 0", "search_page_cache.fetched_at must be >= 0"),
    Rule("NEW.expires_at < 0 OR NEW.expires_at < NEW.fetched_at", "search_page_cache.expires_at must be >= fetched_at"),
  )

  // ---- search_page_item ----
  private val SEARCH_PAGE_ITEM_RULES = listOf(
    Rule("NEW.position NOT BETWEEN 0 AND 99", "search_page_item.position must be 0..99"),
  )

  // ---- ai_result_cache ----
  private val AI_RESULT_CACHE_RULES = listOf(
    Rule("length(NEW.cache_key) <> 64", "ai_result_cache.cache_key must be 64 chars"),
    Rule(
      "NEW.task_kind NOT IN ('readme_summary', 'readme_translation', 'readme_translation_block', 'meta_translation')",
      "ai_result_cache.task_kind is invalid",
    ),
    Rule(
      "NEW.readme_sha IS NOT NULL AND length(NEW.readme_sha) NOT BETWEEN 40 AND 64",
      "ai_result_cache.readme_sha must be 40..64 chars",
    ),
    Rule("length(NEW.source_sha) NOT BETWEEN 40 AND 64", "ai_result_cache.source_sha must be 40..64 chars"),
    Rule("length(NEW.target_lang) NOT BETWEEN 2 AND 35", "ai_result_cache.target_lang must be 2..35 chars"),
    Rule("length(NEW.provider) NOT BETWEEN 1 AND 32", "ai_result_cache.provider must be 1..32 chars"),
    Rule("length(NEW.endpoint_fingerprint) <> 64", "ai_result_cache.endpoint_fingerprint must be 64 chars"),
    Rule("length(NEW.model) NOT BETWEEN 1 AND 100", "ai_result_cache.model must be 1..100 chars"),
    Rule("NEW.prompt_version NOT BETWEEN 1 AND 1000000", "ai_result_cache.prompt_version must be 1..1000000"),
    Rule(
      "NEW.preprocess_version NOT BETWEEN 1 AND 1000000",
      "ai_result_cache.preprocess_version must be 1..1000000",
    ),
    Rule(
      "NOT ((NEW.task_kind = 'readme_summary' AND NEW.readme_sha IS NOT NULL AND NEW.source_sha = NEW.readme_sha" +
        " AND length(NEW.output_text) BETWEEN 1 AND 20000)" +
        " OR (NEW.task_kind = 'readme_translation' AND NEW.readme_sha IS NOT NULL AND NEW.source_sha = NEW.readme_sha" +
        " AND length(NEW.output_text) BETWEEN 1 AND 300000)" +
        " OR (NEW.task_kind = 'meta_translation' AND NEW.readme_sha IS NULL" +
        " AND length(NEW.output_text) BETWEEN 1 AND 8000)" +
        " OR (NEW.task_kind = 'readme_translation_block' AND NEW.readme_sha IS NULL" +
        " AND length(NEW.source_sha) = 64" +
        " AND length(NEW.output_text) BETWEEN 1 AND 300000))",
      "ai_result_cache violates task_kind/readme_sha/source_sha/output_text rules",
    ),
    Rule("NEW.tokens_in IS NOT NULL AND NEW.tokens_in < 0", "ai_result_cache.tokens_in must be >= 0"),
    Rule("NEW.tokens_out IS NOT NULL AND NEW.tokens_out < 0", "ai_result_cache.tokens_out must be >= 0"),
    Rule("NEW.created_at < 0", "ai_result_cache.created_at must be >= 0"),
    Rule("NEW.last_used_at < 0 OR NEW.last_used_at < NEW.created_at", "ai_result_cache.last_used_at must be >= created_at"),
  )

  // ---- local_repo_state ----
  private val LOCAL_REPO_STATE_RULES = listOf(
    Rule("NEW.saved NOT IN (0, 1)", "local_repo_state.saved must be 0 or 1"),
    Rule("NEW.hidden NOT IN (0, 1)", "local_repo_state.hidden must be 0 or 1"),
    Rule("NEW.saved_at IS NOT NULL AND NEW.saved_at < 0", "local_repo_state.saved_at must be >= 0"),
    Rule("NEW.hidden_at IS NOT NULL AND NEW.hidden_at < 0", "local_repo_state.hidden_at must be >= 0"),
    Rule("NEW.updated_at < 0", "local_repo_state.updated_at must be >= 0"),
    Rule(
      "NOT ((NEW.saved = 1 AND NEW.saved_at IS NOT NULL) OR (NEW.saved = 0 AND NEW.saved_at IS NULL))",
      "local_repo_state.saved and saved_at are inconsistent",
    ),
    Rule(
      "NOT ((NEW.hidden = 1 AND NEW.hidden_at IS NOT NULL) OR (NEW.hidden = 0 AND NEW.hidden_at IS NULL))",
      "local_repo_state.hidden and hidden_at are inconsistent",
    ),
  )

  // ---- repo_note ----
  private val REPO_NOTE_RULES = listOf(
    Rule("length(trim(NEW.body)) NOT BETWEEN 1 AND 2000", "repo_note.body must be 1..2000 non-blank chars"),
    Rule("NEW.created_at < 0", "repo_note.created_at must be >= 0"),
    Rule("NEW.updated_at < 0 OR NEW.updated_at < NEW.created_at", "repo_note.updated_at must be >= created_at"),
  )

  // ---- repo_history ----
  private val REPO_HISTORY_RULES = listOf(
    Rule("NEW.first_viewed_at < 0", "repo_history.first_viewed_at must be >= 0"),
    Rule("NEW.last_viewed_at < 0", "repo_history.last_viewed_at must be >= 0"),
    Rule("NEW.view_count < 1", "repo_history.view_count must be >= 1"),
    Rule("NEW.last_viewed_at < NEW.first_viewed_at", "repo_history.last_viewed_at must be >= first_viewed_at"),
  )

  // ---- star_state ----
  private val STAR_STATE_RULES = listOf(
    Rule("NEW.is_starred NOT IN (0, 1)", "star_state.is_starred must be 0 or 1"),
    Rule("NEW.pending_target IS NOT NULL AND NEW.pending_target NOT IN (0, 1)", "star_state.pending_target must be 0, 1 or NULL"),
    Rule("NEW.sync_status NOT IN ('synced', 'pending', 'failed')", "star_state.sync_status is invalid"),
    Rule("NEW.last_synced_at < 0", "star_state.last_synced_at must be >= 0"),
    Rule("NEW.last_attempt_at IS NOT NULL AND NEW.last_attempt_at < 0", "star_state.last_attempt_at must be >= 0"),
    Rule("NEW.last_error IS NOT NULL AND length(NEW.last_error) > 500", "star_state.last_error exceeds 500 chars"),
    Rule("NEW.updated_at < 0", "star_state.updated_at must be >= 0"),
    Rule(
      "NOT ((NEW.sync_status = 'synced' AND NEW.pending_target IS NULL)" +
        " OR (NEW.sync_status IN ('pending', 'failed') AND NEW.pending_target IS NOT NULL" +
        " AND NEW.pending_target <> NEW.is_starred))",
      "star_state sync_status/pending_target are inconsistent with is_starred",
    ),
    Rule("NEW.last_synced_at > NEW.updated_at", "star_state.last_synced_at must be <= updated_at"),
  )

  // ---- repo_update_state ----
  private val REPO_UPDATE_STATE_RULES = listOf(
    Rule("NEW.latest_sha IS NOT NULL AND length(NEW.latest_sha) NOT BETWEEN 40 AND 64", "repo_update_state.latest_sha must be 40..64 chars"),
    Rule("NEW.latest_commit_at IS NOT NULL AND NEW.latest_commit_at < 0", "repo_update_state.latest_commit_at must be >= 0"),
    Rule("NEW.last_seen_sha IS NOT NULL AND length(NEW.last_seen_sha) NOT BETWEEN 40 AND 64", "repo_update_state.last_seen_sha must be 40..64 chars"),
    Rule("NEW.latest_readme_sha IS NOT NULL AND length(NEW.latest_readme_sha) NOT BETWEEN 40 AND 64", "repo_update_state.latest_readme_sha must be 40..64 chars"),
    Rule("NEW.last_seen_readme_sha IS NOT NULL AND length(NEW.last_seen_readme_sha) NOT BETWEEN 40 AND 64", "repo_update_state.last_seen_readme_sha must be 40..64 chars"),
    Rule("NEW.last_checked_at IS NOT NULL AND NEW.last_checked_at < 0", "repo_update_state.last_checked_at must be >= 0"),
    Rule("NEW.last_error IS NOT NULL AND length(NEW.last_error) > 500", "repo_update_state.last_error exceeds 500 chars"),
    Rule("NEW.created_at < 0", "repo_update_state.created_at must be >= 0"),
    Rule("NEW.updated_at < 0 OR NEW.updated_at < NEW.created_at", "repo_update_state.updated_at must be >= created_at"),
    Rule(
      "NEW.last_checked_at IS NOT NULL AND (NEW.last_checked_at < NEW.created_at OR NEW.last_checked_at > NEW.updated_at)",
      "repo_update_state.last_checked_at must be between created_at and updated_at",
    ),
    Rule(
      "NOT ((NEW.latest_sha IS NULL AND NEW.latest_commit_at IS NULL)" +
        " OR (NEW.latest_sha IS NOT NULL AND NEW.latest_commit_at IS NOT NULL))",
      "repo_update_state latest_sha and latest_commit_at must be paired",
    ),
    Rule(
      "NEW.last_checked_at IS NULL AND NOT (NEW.latest_sha IS NULL AND NEW.latest_commit_at IS NULL" +
        " AND NEW.last_seen_sha IS NULL AND NEW.latest_readme_sha IS NULL AND NEW.last_seen_readme_sha IS NULL)",
      "repo_update_state must have an empty baseline before the first successful check",
    ),
  )

  /** 全部建触发器语句；顺序固定，便于测试与排查。 */
  val TRIGGER_SQL: List<String> = buildList {
    addAll(rowTriggers(DbTables.GITHUB_ACCOUNT, GITHUB_ACCOUNT_RULES))
    addAll(rowTriggers(DbTables.REPO_CACHE, REPO_CACHE_RULES))
    addAll(rowTriggers(DbTables.README_CACHE, README_CACHE_RULES))
    addAll(rowTriggers(DbTables.SEARCH_PAGE_CACHE, SEARCH_PAGE_CACHE_RULES))
    addAll(rowTriggers(DbTables.SEARCH_PAGE_ITEM, SEARCH_PAGE_ITEM_RULES))
    addAll(rowTriggers(DbTables.AI_RESULT_CACHE, AI_RESULT_CACHE_RULES))
    addAll(rowTriggers(DbTables.LOCAL_REPO_STATE, LOCAL_REPO_STATE_RULES))
    addAll(rowTriggers(DbTables.REPO_NOTE, REPO_NOTE_RULES))
    addAll(rowTriggers(DbTables.REPO_HISTORY, REPO_HISTORY_RULES))
    addAll(rowTriggers(DbTables.STAR_STATE, STAR_STATE_RULES))
    addAll(rowTriggers(DbTables.REPO_UPDATE_STATE, REPO_UPDATE_STATE_RULES))
  }

  private val TRIGGER_NAME_REGEX = Regex("CREATE TRIGGER IF NOT EXISTS (\\w+)")

  /** 所有触发器名（22 个：11 表 × INSERT/UPDATE）。 */
  val TRIGGER_NAMES: List<String> = TRIGGER_SQL.mapNotNull { TRIGGER_NAME_REGEX.find(it)?.groupValues?.get(1) }

  /**
   * 安装全部触发器：先删除同名旧触发器再重建。
   *
   * 不能只用 `CREATE TRIGGER IF NOT EXISTS`：APK 覆盖升级时旧数据库里仍保留上一版的触发器定义，
   * IF NOT EXISTS 会静默跳过，导致新的 CHECK 规则（例如允许 `readme_translation_block`）不生效。
   * 每次 onOpen 重建 22 个触发器，保证升级后规则与当前代码一致。
   */
  fun install(db: SupportSQLiteDatabase) {
    for (name in TRIGGER_NAMES) db.execSQL("DROP TRIGGER IF EXISTS $name")
    for (sql in TRIGGER_SQL) db.execSQL(sql)
  }

  /** 删除全部约束触发器（测试用；正常打开时会由 [callback] 自动重装）。 */
  fun dropAll(db: SupportSQLiteDatabase) {
    for (name in TRIGGER_NAMES) db.execSQL("DROP TRIGGER IF EXISTS $name")
  }

  /** 新版 `SQLiteConnection` 路径（Room 2.8 默认连接管理器）的安装入口；同样先删后建以覆盖旧定义。 */
  fun install(connection: SQLiteConnection) {
    for (name in TRIGGER_NAMES) connection.execSQL("DROP TRIGGER IF EXISTS $name")
    for (sql in TRIGGER_SQL) connection.execSQL(sql)
  }

  /**
   * 在 Room 建表后与每次打开时安装约束；onOpen 同时再确认外键开启。
   * 同时覆盖 `SQLiteConnection`（Room 2.8 默认/Driver 路径）与 `SupportSQLiteDatabase`（旧路径）回调，
   * 两条路径都能安装触发器；安装时会先删除再重建，保证 APK 升级后旧定义被替换。
   */
  val callback: RoomDatabase.Callback = object : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
      install(db)
    }

    override fun onOpen(db: SupportSQLiteDatabase) {
      db.execSQL("PRAGMA foreign_keys = ON")
      install(db)
    }

    override fun onCreate(connection: SQLiteConnection) {
      install(connection)
    }

    override fun onOpen(connection: SQLiteConnection) {
      connection.execSQL("PRAGMA foreign_keys = ON")
      install(connection)
    }
  }
}
