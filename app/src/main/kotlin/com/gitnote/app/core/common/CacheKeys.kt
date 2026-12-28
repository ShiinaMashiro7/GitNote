package com.gitnote.app.core.common

import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.SearchSort
import java.security.MessageDigest

/**
 * 规范化缓存键（DESIGN.md 第 6 节）。
 *
 * 所有 key 都是 UTF-8 规范串的 SHA-256 小写十六进制（64 字符）。
 * 规范串里的输入值按调用方传入原样拼接（不做 trim/转小写），只有：
 * - baseUrl 指纹按文档公式 `sha256(lowercase(trimTrailingSlash(trim(baseUrl))))`；
 * - author 键的用户名 canonical 化为 trim + lowercase。
 */
object CacheKeys {
  const val VERSION: String = "v1"
  const val DEFAULT_SEARCH_PER_PAGE: Int = 24
  const val AI_DEFAULT_PREPROCESS_VERSION: Int = 1

  private val HEX = "0123456789abcdef".toCharArray()

  /** SHA-256 小写十六进制。 */
  fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val out = CharArray(digest.size * 2)
    for (i in digest.indices) {
      val v = digest[i].toInt() and 0xFF
      out[i * 2] = HEX[v ushr 4]
      out[i * 2 + 1] = HEX[v and 0x0F]
    }
    return String(out)
  }

  /** SHA-256 小写十六进制（UTF-8 编码）。 */
  fun sha256Hex(input: String): String = sha256Hex(input.toByteArray(Charsets.UTF_8))

  /** 搜索查询归一化：去首尾空白并把连续空白折叠为一个空格。 */
  fun normalizeQuery(query: String): String = query.trim().replace(WHITESPACE_REGEX, " ")

  /** GitHub 登录名 canonical 化：去首尾空白 + 小写。 */
  fun normalizeLogin(login: String): String = login.trim().lowercase()

  // ---- 搜索页缓存键 ----

  /** 规范串：`v1|q={query}|page={page}|sort={sort.apiValue}|per_page={perPage}`。 */
  fun searchCanonicalString(
    query: String,
    page: Int,
    sort: SearchSort,
    perPage: Int = DEFAULT_SEARCH_PER_PAGE,
  ): String {
    require(page >= 1) { "page must be >= 1" }
    require(perPage in 1..100) { "perPage must be in 1..100" }
    return "$VERSION|q=$query|page=$page|sort=${sort.apiValue}|per_page=$perPage"
  }

  fun searchCacheKey(
    query: String,
    page: Int,
    sort: SearchSort,
    perPage: Int = DEFAULT_SEARCH_PER_PAGE,
  ): String = sha256Hex(searchCanonicalString(query, page, sort, perPage))

  // ---- 作者仓库页缓存键（复用 search_page_cache 表） ----

  /**
   * 作者页在 `search_page_cache.query_text` 中保存的 canonical 查询文本。
   * 形如 `author:{lowercased_login}`；使用 search 键同一公式计算 cache_key，
   * 使 `(query_text, page, sort, per_page)` 元组与 cache_key 一一对应。
   */
  fun authorQueryText(login: String): String {
    require(login.isNotBlank()) { "login must not be blank" }
    return "author:${normalizeLogin(login)}"
  }

  /** 规范串：`v1|q=author:{lowercased_login}|page={page}|sort={sort.apiValue}|per_page={perPage}`。 */
  fun authorCanonicalString(
    login: String,
    page: Int,
    sort: AuthorRepoSort,
    perPage: Int = DEFAULT_SEARCH_PER_PAGE,
  ): String {
    require(page >= 1) { "page must be >= 1" }
    require(perPage in 1..100) { "perPage must be in 1..100" }
    return "$VERSION|q=${authorQueryText(login)}|page=$page|sort=${sort.apiValue}|per_page=$perPage"
  }

  fun authorCacheKey(
    login: String,
    page: Int,
    sort: AuthorRepoSort,
    perPage: Int = DEFAULT_SEARCH_PER_PAGE,
  ): String = sha256Hex(authorCanonicalString(login, page, sort, perPage))

  // ---- 端点指纹 ----

  /** 用于展示/请求的 Base URL 规范化：去首尾空白和末尾斜杠，保留路径大小写。 */
  fun canonicalBaseUrl(baseUrl: String): String = baseUrl.trim().trimEnd('/')

  /** `sha256(lowercase(trimTrailingSlash(trim(baseUrl))))`。 */
  fun endpointFingerprint(baseUrl: String): String = sha256Hex(canonicalBaseUrl(baseUrl).lowercase())

  // ---- AI 缓存键 ----

  /**
   * AI 规范串（DESIGN.md 6.1，单行 UTF-8）：
   * - README 任务：`v1|{task}|repo={repoId}|readme_sha={readmeSha}|lang=...|provider=...|endpoint=...|model=...|prompt=...|preprocess=...`
   * - meta 任务：`v1|meta_translation|repo={repoId}|source_sha={sourceSha}|lang=...|...`
   *
   * README 任务 [readmeSha] 必填；若同时给了 [sourceSha]，必须与 [readmeSha] 相等。
   * meta 任务 [readmeSha] 必须为 null 且 [sourceSha] 必填。
   */
  fun aiCanonicalString(
    task: AiTask,
    repoId: Long,
    readmeSha: String? = null,
    sourceSha: String? = null,
    targetLanguage: String,
    provider: String,
    endpointFingerprint: String,
    model: String,
    promptVersion: Int,
    preprocessVersion: Int = AI_DEFAULT_PREPROCESS_VERSION,
  ): String {
    require(repoId > 0) { "repoId must be > 0" }
    require(targetLanguage.isNotBlank()) { "targetLanguage must not be blank" }
    require(provider.isNotBlank()) { "provider must not be blank" }
    require(endpointFingerprint.isNotBlank()) { "endpointFingerprint must not be blank" }
    require(model.isNotBlank()) { "model must not be blank" }
    require(promptVersion >= 1) { "promptVersion must be >= 1" }
    require(preprocessVersion >= 1) { "preprocessVersion must be >= 1" }
    val tail = "lang=$targetLanguage|provider=$provider|endpoint=$endpointFingerprint|model=$model" +
      "|prompt=$promptVersion|preprocess=$preprocessVersion"
    return when (task) {
      AiTask.META_TRANSLATION -> {
        require(readmeSha == null) { "meta_translation must not carry readmeSha" }
        val sha = requireNotNull(sourceSha) { "meta_translation requires sourceSha" }
        require(sha.isNotBlank()) { "sourceSha must not be blank" }
        "$VERSION|${task.dbValue}|repo=$repoId|source_sha=$sha|$tail"
      }
      AiTask.README_SUMMARY, AiTask.README_TRANSLATION -> {
        val sha = requireNotNull(readmeSha) { "${task.dbValue} requires readmeSha" }
        require(sha.isNotBlank()) { "readmeSha must not be blank" }
        if (sourceSha != null) {
          require(sourceSha == sha) { "README task sourceSha must equal readmeSha" }
        }
        "$VERSION|${task.dbValue}|repo=$repoId|readme_sha=$sha|$tail"
      }
    }
  }

  fun aiCacheKey(
    task: AiTask,
    repoId: Long,
    readmeSha: String? = null,
    sourceSha: String? = null,
    targetLanguage: String,
    provider: String,
    endpointFingerprint: String,
    model: String,
    promptVersion: Int,
    preprocessVersion: Int = AI_DEFAULT_PREPROCESS_VERSION,
  ): String = sha256Hex(
    aiCanonicalString(
      task = task,
      repoId = repoId,
      readmeSha = readmeSha,
      sourceSha = sourceSha,
      targetLanguage = targetLanguage,
      provider = provider,
      endpointFingerprint = endpointFingerprint,
      model = model,
      promptVersion = promptVersion,
      preprocessVersion = preprocessVersion,
    ),
  )

  // ---- README 块级翻译缓存键 ----

  /**
   * README 分块翻译规范串（单行 UTF-8）：
   * `v1|readme_translation_block|repo={repoId}|block_sha={blockHash}|lang=...|provider=...|endpoint=...|model=...|prompt=...|preprocess=...`
   *
   * 与整篇 README 翻译不同，这里以 [blockHash]（片段内容的 SHA-256）而非整篇 README SHA 定位缓存，
   * 因此 README 更新后未变化的片段仍可命中。输入值按原样拼接，不做 trim/小写。
   */
  fun readmeBlockCanonicalString(
    repoId: Long,
    blockHash: String,
    targetLanguage: String,
    provider: String,
    endpointFingerprint: String,
    model: String,
    promptVersion: Int,
    preprocessVersion: Int = AI_DEFAULT_PREPROCESS_VERSION,
  ): String {
    require(repoId > 0) { "repoId must be > 0" }
    require(blockHash.isNotBlank()) { "blockHash must not be blank" }
    require(targetLanguage.isNotBlank()) { "targetLanguage must not be blank" }
    require(provider.isNotBlank()) { "provider must not be blank" }
    require(endpointFingerprint.isNotBlank()) { "endpointFingerprint must not be blank" }
    require(model.isNotBlank()) { "model must not be blank" }
    require(promptVersion >= 1) { "promptVersion must be >= 1" }
    require(preprocessVersion >= 1) { "preprocessVersion must be >= 1" }
    return "$VERSION|readme_translation_block|repo=$repoId|block_sha=$blockHash" +
      "|lang=$targetLanguage|provider=$provider|endpoint=$endpointFingerprint|model=$model" +
      "|prompt=$promptVersion|preprocess=$preprocessVersion"
  }

  /** README 分块翻译缓存键：`sha256Hex(readmeBlockCanonicalString(...))`。 */
  fun readmeBlockCacheKey(
    repoId: Long,
    blockHash: String,
    targetLanguage: String,
    provider: String,
    endpointFingerprint: String,
    model: String,
    promptVersion: Int,
    preprocessVersion: Int = AI_DEFAULT_PREPROCESS_VERSION,
  ): String = sha256Hex(
    readmeBlockCanonicalString(
      repoId = repoId,
      blockHash = blockHash,
      targetLanguage = targetLanguage,
      provider = provider,
      endpointFingerprint = endpointFingerprint,
      model = model,
      promptVersion = promptVersion,
      preprocessVersion = preprocessVersion,
    ),
  )

  private val WHITESPACE_REGEX = Regex("\\s+")
}
