package com.gitnote.app.data.local

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.gitnote.app.core.common.TextUtils
import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.SearchSort

/** androidTest 共用的确定性数据构造器与小工具。 */
object Fixtures {
  const val T0: Long = 1_700_000_000_000L

  val SHA_A: String = "a".repeat(40)
  val SHA_B: String = "b".repeat(40)
  val SHA_C: String = "c".repeat(40)
  val README_SHA_A: String = "1".repeat(40)
  val README_SHA_B: String = "2".repeat(40)
  val README_SHA_C: String = "3".repeat(40)

  /** 统一的仓库构造：默认 `owner/repo{id}`、https://github.com/...、main 分支、无 topics。 */
  fun repo(
    id: Long,
    fullName: String = "owner/repo$id",
    ownerLogin: String = "owner",
    repoName: String = "repo$id",
    description: String? = "Description of repo $id",
    language: String? = "Kotlin",
    stars: Long = id * 10,
    forks: Long = id,
    topicsJson: String = "[]",
    defaultBranch: String = "main",
    htmlUrl: String = "https://github.com/$fullName",
    licenseSpdx: String? = "MIT",
    isArchived: Boolean = false,
    coverUrl: String? = null,
    pushedAt: Long? = T0 - 1_000,
    createdAt: Long? = T0 - 10_000,
    updatedAt: Long? = T0 - 2_000,
    fetchedAt: Long = T0,
    etag: String? = "W/\"etag-$id\"",
  ): RepoCacheEntity = RepoCacheEntity(
    repoId = id,
    fullName = fullName,
    ownerLogin = ownerLogin,
    repoName = repoName,
    description = description,
    language = language,
    stargazersCount = stars,
    forksCount = forks,
    topicsJson = topicsJson,
    defaultBranch = defaultBranch,
    htmlUrl = htmlUrl,
    licenseSpdx = licenseSpdx,
    isArchived = isArchived,
    coverUrl = coverUrl,
    pushedAt = pushedAt,
    createdAt = createdAt,
    updatedAt = updatedAt,
    fetchedAt = fetchedAt,
    etag = etag,
  )

  fun readme(
    repoId: Long,
    contentSha: String = README_SHA_A,
    branch: String = "main",
    path: String = "README.md",
    markdown: String = "# README $repoId",
    contentBytes: Int = TextUtils.utf8ByteCount(markdown),
    isTruncated: Boolean = false,
    fetchedAt: Long = T0,
    lastUsedAt: Long = T0,
  ): ReadmeCacheEntity = ReadmeCacheEntity(
    repoId = repoId,
    contentSha = contentSha,
    branch = branch,
    readmePath = path,
    markdownText = markdown,
    contentBytes = contentBytes,
    isTruncated = isTruncated,
    fetchedAt = fetchedAt,
    lastUsedAt = lastUsedAt,
  )

  fun searchCacheKey(
    query: String = "kotlin",
    page: Int = 1,
    sort: SearchSort = SearchSort.BEST_MATCH,
    perPage: Int = 24,
  ): String = com.gitnote.app.core.common.CacheKeys.searchCacheKey(query, page, sort, perPage)

  fun searchPage(
    cacheKey: String,
    queryText: String = "kotlin",
    page: Int = 1,
    sort: String = SearchSort.BEST_MATCH.apiValue,
    perPage: Int = 24,
    totalCount: Int? = 100,
    incompleteResults: Boolean = false,
    fetchedAt: Long = T0,
    expiresAt: Long = T0 + StorageDefaults.SEARCH_TTL_MS,
  ): SearchPageCacheEntity = SearchPageCacheEntity(
    cacheKey = cacheKey,
    queryText = queryText,
    page = page,
    sort = sort,
    perPage = perPage,
    totalCount = totalCount,
    incompleteResults = incompleteResults,
    fetchedAt = fetchedAt,
    expiresAt = expiresAt,
  )

  fun item(cacheKey: String, position: Int, repoId: Long): SearchPageItemEntity =
    SearchPageItemEntity(cacheKey = cacheKey, position = position, repoId = repoId)

  fun aiSummary(
    cacheKey: String,
    repoId: Long,
    readmeSha: String = README_SHA_A,
    targetLang: String = "zh-CN",
    provider: String = "deepseek",
    endpointFingerprint: String = com.gitnote.app.core.common.CacheKeys.endpointFingerprint(
      "https://api.deepseek.com",
    ),
    model: String = "deepseek-chat",
    promptVersion: Int = 1,
    preprocessVersion: Int = 1,
    outputText: String = "总结",
    tokensIn: Int? = 100,
    tokensOut: Int? = 50,
    createdAt: Long = T0,
    lastUsedAt: Long = T0,
  ): AiResultCacheEntity = AiResultCacheEntity(
    cacheKey = cacheKey,
    repoId = repoId,
    taskKind = AiTask.README_SUMMARY.dbValue,
    readmeSha = readmeSha,
    sourceSha = readmeSha,
    targetLang = targetLang,
    provider = provider,
    endpointFingerprint = endpointFingerprint,
    model = model,
    promptVersion = promptVersion,
    preprocessVersion = preprocessVersion,
    outputText = outputText,
    tokensIn = tokensIn,
    tokensOut = tokensOut,
    createdAt = createdAt,
    lastUsedAt = lastUsedAt,
  )

  fun aiTranslation(
    cacheKey: String,
    repoId: Long,
    readmeSha: String = README_SHA_A,
    outputText: String = "translated",
    createdAt: Long = T0,
    lastUsedAt: Long = T0,
  ): AiResultCacheEntity = AiResultCacheEntity(
    cacheKey = cacheKey,
    repoId = repoId,
    taskKind = AiTask.README_TRANSLATION.dbValue,
    readmeSha = readmeSha,
    sourceSha = readmeSha,
    targetLang = "en",
    provider = "custom",
    endpointFingerprint = com.gitnote.app.core.common.CacheKeys.endpointFingerprint("https://example.com/v1"),
    model = "m1",
    promptVersion = 1,
    preprocessVersion = 1,
    outputText = outputText,
    tokensIn = 20,
    tokensOut = 10,
    createdAt = createdAt,
    lastUsedAt = lastUsedAt,
  )

  fun aiMeta(
    cacheKey: String,
    repoId: Long,
    sourceSha: String = SHA_A,
    outputText: String = "标题翻译",
    createdAt: Long = T0,
    lastUsedAt: Long = T0,
  ): AiResultCacheEntity = AiResultCacheEntity(
    cacheKey = cacheKey,
    repoId = repoId,
    taskKind = AiTask.META_TRANSLATION.dbValue,
    readmeSha = null,
    sourceSha = sourceSha,
    targetLang = "en",
    provider = "deepseek",
    endpointFingerprint = com.gitnote.app.core.common.CacheKeys.endpointFingerprint("https://api.deepseek.com"),
    model = "deepseek-chat",
    promptVersion = 1,
    preprocessVersion = 1,
    outputText = outputText,
    tokensIn = null,
    tokensOut = null,
    createdAt = createdAt,
    lastUsedAt = lastUsedAt,
  )

  fun account(
    githubUserId: Long = 1001L,
    login: String = "octocat",
    displayName: String? = "Octo Cat",
    avatarUrl: String? = "https://avatars.githubusercontent.com/u/1001",
    scopes: String = "public_repo",
    authenticatedAt: Long = T0,
    lastCheckedAt: Long = T0,
    starListSyncedAt: Long? = null,
  ): GithubAccountEntity = GithubAccountEntity(
    githubUserId = githubUserId,
    login = login,
    displayName = displayName,
    avatarUrl = avatarUrl,
    scopes = scopes,
    authenticatedAt = authenticatedAt,
    lastCheckedAt = lastCheckedAt,
    starListSyncedAt = starListSyncedAt,
  )

  fun note(
    repoId: Long,
    body: String = "note body",
    createdAt: Long = T0,
    updatedAt: Long = T0,
  ): RepoNoteEntity = RepoNoteEntity(
    repoId = repoId,
    body = body,
    createdAt = createdAt,
    updatedAt = updatedAt,
  )

  fun star(
    repoId: Long,
    isStarred: Boolean,
    pendingTarget: Boolean? = null,
    syncStatus: String = StarSync.SYNCED,
    lastSyncedAt: Long = T0,
    lastAttemptAt: Long? = null,
    lastError: String? = null,
    updatedAt: Long = T0,
  ): StarStateEntity = StarStateEntity(
    repoId = repoId,
    isStarred = isStarred,
    pendingTarget = pendingTarget,
    syncStatus = syncStatus,
    lastSyncedAt = lastSyncedAt,
    lastAttemptAt = lastAttemptAt,
    lastError = lastError,
    updatedAt = updatedAt,
  )
}

/** 原始 SQL 断言小工具（绕过 DAO 直接验证数据库层约束）。 */
object RawSql {
  fun exec(db: RoomDatabase, sql: String, vararg args: Any?) {
    db.openHelper.writableDatabase.execSQL(sql, args)
  }

  fun execSupport(db: SupportSQLiteDatabase, sql: String, vararg args: Any?) {
    db.execSQL(sql, args)
  }

  fun long(db: RoomDatabase, sql: String, vararg args: Any?): Long =
    db.query(sql, args).use { cursor ->
      check(cursor.moveToFirst()) { "query returned no rows: $sql" }
      cursor.getLong(0)
    }

  fun longOrNull(db: RoomDatabase, sql: String, vararg args: Any?): Long? =
    db.query(sql, args).use { cursor ->
      if (!cursor.moveToFirst() || cursor.isNull(0)) null else cursor.getLong(0)
    }

  fun string(db: RoomDatabase, sql: String, vararg args: Any?): String? =
    db.query(sql, args).use { cursor ->
      if (!cursor.moveToFirst() || cursor.isNull(0)) null else cursor.getString(0)
    }

  fun int(db: RoomDatabase, sql: String, vararg args: Any?): Int =
    db.query(sql, args).use { cursor ->
      check(cursor.moveToFirst()) { "query returned no rows: $sql" }
      cursor.getInt(0)
    }

  fun strings(db: RoomDatabase, sql: String, vararg args: Any?): List<String> =
    db.query(sql, args).use { cursor ->
      val out = ArrayList<String>()
      while (cursor.moveToNext()) out.add(cursor.getString(0))
      out
    }

  fun count(db: RoomDatabase, table: String): Int = int(db, "SELECT COUNT(*) FROM $table")

  /** 断言 `PRAGMA foreign_key_check` 为空（无悬空外键）。 */
  fun assertForeignKeyCheckClean(db: RoomDatabase) {
    db.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use { cursor ->
      val rows = ArrayList<String>()
      while (cursor.moveToNext()) rows.add((0 until cursor.columnCount).joinToString("|") { cursor.getString(it) ?: "NULL" })
      if (rows.isNotEmpty()) throw AssertionError("foreign_key_check not empty: $rows")
    }
  }
}
