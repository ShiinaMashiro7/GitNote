package com.gitnote.app.core.designsystem.markdown

import com.gitnote.app.core.common.ReadmeMedia
import java.util.Locale

/**
 * README 等不可信 Markdown 内容的 URL 白名单策略（纯 JVM，可单测）。
 *
 * 仅允许 `http`、`https`、`mailto`、`tel`。相对链接、`javascript:`、`data:`、
 * `file:`、`content:`、`intent:` 以及包含空白/控制字符/反斜杠的地址一律视为无效。
 * 无效链接在渲染时按纯文本显示且不可点击；图片最终只允许 `https`。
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

  /**
   * 解析 Markdown / HTML `<img>` 的图片地址（渲染期使用，纯 JVM）。
   *
   * - [baseUrl] 为空（默认）时保持原行为：只接受已经是 `https://` 的地址，相对地址与协议相对
   *   地址返回 null，由渲染器回退 alt。
   * - [baseUrl] 非空（图片 CDN 根地址，如 ReadmeMedia.imageBaseUrl 生成的
   *   `https://cdn.jsdelivr.net/gh/o/r@main/`）时：`https://` 与 `//host/...` 交给 ReadmeMedia 解析
   *   （GitHub raw 绝对地址会改写到 jsDelivr CDN），`docs/a.png`、`./a.png`、`/a.png` 等相对地址
   *   解析到该根地址下；`http:`、`data:`、`javascript:`、`file:` 等其它协议一律返回 null。
   * - 最终结果必须是带非空主机的 https 地址且不含空白，否则返回 null。
   */
  fun resolveImageUrl(rawUrl: String?, baseUrl: String?): String? {
    if (rawUrl.isNullOrBlank()) return null
    if (baseUrl.isNullOrBlank()) return sanitizeHttps(rawUrl)
    return ReadmeMedia.resolveImageUrl(rawUrl, baseUrl.trim())
  }

  /** 是否为允许打开的链接。 */
  fun isSafe(rawUrl: String?): Boolean = sanitize(rawUrl) != null
}
