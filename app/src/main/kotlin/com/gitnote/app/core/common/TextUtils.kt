package com.gitnote.app.core.common

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 纯文本工具：README 截断、UTF-8 字节数、SHA-256、URL 校验、topics JSON 与错误摘要。
 * 不依赖 Android，可在 JVM 单测直接覆盖。
 */
object TextUtils {
  /** README 文本最多保留 300,000 个 Unicode 码点。 */
  const val README_MAX_CODE_POINTS: Int = 300_000

  /** README 文本 UTF-8 最多 524,288 字节（512 KiB）。 */
  const val README_MAX_BYTES: Int = 524_288

  /** `last_error` 列最大长度。 */
  const val ERROR_MAX_LENGTH: Int = 500

  /** `repo_cache.topics_json` 列最大长度。 */
  const val TOPICS_JSON_MAX_LENGTH: Int = 4096

  private val json = Json { ignoreUnknownKeys = true }

  /** README 截断结果；[contentBytes] 是 [text] 的实际 UTF-8 字节数。 */
  data class ReadmeTruncation(
    val text: String,
    val contentBytes: Int,
    val isTruncated: Boolean,
  )

  /**
   * 把 [text] 截断为最长前缀，使码点数不超过 [maxCodePoints] 且 UTF-8 字节数不超过 [maxBytes]。
   * 只在完整 Unicode 码点边界截断，不会拆开代理对；不修改原文（不替换换行/空白）。
   */
  fun truncateReadme(
    text: String,
    maxCodePoints: Int = README_MAX_CODE_POINTS,
    maxBytes: Int = README_MAX_BYTES,
  ): ReadmeTruncation {
    require(maxCodePoints >= 0) { "maxCodePoints must be >= 0" }
    require(maxBytes >= 0) { "maxBytes must be >= 0" }
    if (text.isEmpty()) return ReadmeTruncation("", 0, false)

    var codePoints = 0
    var bytes = 0
    var index = 0
    val length = text.length
    while (index < length) {
      val cp = text.codePointAt(index)
      val cpBytes = utf8Length(cp)
      if (codePoints >= maxCodePoints || bytes + cpBytes > maxBytes) break
      codePoints++
      bytes += cpBytes
      index += Character.charCount(cp)
    }
    val truncated = index < length
    val result = if (truncated) text.substring(0, index) else text
    return ReadmeTruncation(result, utf8ByteCount(result), truncated)
  }

  /** UTF-8 编码后的字节数。 */
  fun utf8ByteCount(text: String): Int = text.toByteArray(Charsets.UTF_8).size

  /** SHA-256 小写十六进制（UTF-8 编码），与 [CacheKeys.sha256Hex] 一致。 */
  fun sha256Hex(text: String): String = CacheKeys.sha256Hex(text)

  /** 仅接受 https 且带非空主机的 URL（去首尾空白后不允许含空白字符）。 */
  fun isHttpsUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val trimmed = url.trim()
    if (trimmed.any { it.isWhitespace() }) return false
    val prefix = "https://"
    if (!trimmed.startsWith(prefix, ignoreCase = true)) return false
    val rest = trimmed.substring(prefix.length)
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    val hostPort = authority.substringAfterLast('@')
    val host = if (hostPort.startsWith("[")) hostPort.substringBefore(']') + "]" else hostPort.substringBefore(':')
    return host.isNotBlank() && host != "[]"
  }

  /** 匹配 schema 约束 `html_url LIKE 'https://github.com/%'` 的严格版本。 */
  fun isGitHubRepoUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val trimmed = url.trim()
    if (trimmed.any { it.isWhitespace() }) return false
    val prefix = "https://github.com/"
    if (!trimmed.startsWith(prefix, ignoreCase = true)) return false
    return trimmed.length > prefix.length
  }

  /** topics 编码为 JSON 数组文本（写入 `repo_cache.topics_json`）。 */
  fun encodeTopics(topics: List<String>): String = json.encodeToString(topics)

  /** 解析 topics JSON；非法内容返回空列表（UI 降级），写入前用 [isValidTopicsJson]。 */
  fun parseTopics(topicsJson: String): List<String> =
    runCatching { json.decodeFromString<List<String>>(topicsJson) }.getOrDefault(emptyList())

  /** 校验 topics JSON 是字符串数组且长度不超过 4096。 */
  fun isValidTopicsJson(topicsJson: String): Boolean {
    if (topicsJson.length > TOPICS_JSON_MAX_LENGTH) return false
    if (!topicsJson.trimStart().startsWith("[")) return false
    return runCatching { json.decodeFromString<List<String>>(topicsJson) }.isSuccess
  }

  /** 把错误消息压成单行并截断，用于 `last_error`（绝不包含 Token/Key，调用方负责脱敏）。 */
  fun shortError(message: String?, maxLength: Int = ERROR_MAX_LENGTH): String {
    require(maxLength >= 0) { "maxLength must be >= 0" }
    return message.orEmpty().replace(WHITESPACE_REGEX, " ").trim().take(maxLength)
  }

  private fun utf8Length(codePoint: Int): Int = when {
    codePoint <= 0x7F -> 1
    codePoint <= 0x7FF -> 2
    codePoint in 0xD800..0xDFFF -> 1 // 孤立代理项会被 UTF-8 编码器替换为 '?'（1 字节）
    codePoint <= 0xFFFF -> 3
    else -> 4
  }

  private val WHITESPACE_REGEX = Regex("\\s+")
}
