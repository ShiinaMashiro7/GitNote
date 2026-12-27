package com.gitnote.app.core.designsystem.markdown

import java.util.Locale

/**
 * README 等不可信 Markdown 内容的 URL 白名单策略（纯 JVM，可单测）。
 *
 * 仅允许 `http`、`https`、`mailto`、`tel`。相对链接、`javascript:`、`data:`、
 * `file:`、`content:`、`intent:` 以及包含空白/控制字符/反斜杠的地址一律视为无效。
 * 无效链接在渲染时按纯文本显示且不可点击；图片只允许 `https`。
 */
object MarkdownUrlPolicy {
  private const val MAX_URL_LENGTH = 4096

  private val safeSchemes = setOf("http", "https", "mailto", "tel")

  /** 校验并返回去除首尾空白后的安全 URL；无效时返回 null。 */
  fun sanitize(rawUrl: String?): String? {
    if (rawUrl == null) return null
    val url = rawUrl.trim()
    if (url.isEmpty() || url.length > MAX_URL_LENGTH) return null
    // 空白、控制字符与反斜杠可能被不同 Uri 解析器作出不一致解释，直接拒绝。
    if (url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val colon = url.indexOf(':')
    if (colon <= 0) return null
    val scheme = url.substring(0, colon).lowercase(Locale.ROOT)
    if (scheme !in safeSchemes) return null
    return when (scheme) {
      "http", "https" -> {
        val rest = url.substring(colon + 1)
        if (!rest.startsWith("//")) return null
        val authority =
          rest.substring(2).substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty()) return null
        val hostPart = authority.substringAfterLast('@')
        val host =
          if (hostPart.startsWith("[")) {
            hostPart.substringBefore(']', missingDelimiterValue = "").removePrefix("[")
          } else {
            hostPart.substringBefore(':')
          }
        if (host.isEmpty() || host.none { it.isLetterOrDigit() }) return null
        url
      }
      "mailto", "tel" -> if (url.length > colon + 1) url else null
      else -> null
    }
  }

  /** 仅接受 https 的安全 URL（用于图片加载）；其余返回 null。 */
  fun sanitizeHttps(rawUrl: String?): String? =
    sanitize(rawUrl)?.takeIf { it.startsWith("https://", ignoreCase = true) }

  /** 是否为允许打开的链接。 */
  fun isSafe(rawUrl: String?): Boolean = sanitize(rawUrl) != null
}
