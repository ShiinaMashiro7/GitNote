package com.gitnote.app.core.common

import java.net.URI
import java.net.URLEncoder
import java.util.Locale

/**
 * README 图片提取（纯 JVM）：按出现顺序识别 Markdown `![alt](url)` 与 HTML `<img src=...>`，
 * 并把相对地址解析为仓库 raw 地址。用于仓库封面（第一张非徽章图片）与详情页封面轮播。
 *
 * 只接受 https 结果；http、data:、javascript: 等一律忽略。代码块/行内代码中的图片语法不计入
 * （避免把示例代码或模板里的地址当作封面）。不执行任何 HTML/脚本，仅做文本解析。
 */
object ReadmeMedia {
  /** 解析后的 README 图片。[url] 为解析后的 https 地址（失败为 null）；[isBadge] 仅对有效 URL 判断。 */
  data class Image(
    val alt: String,
    val rawUrl: String,
    val url: String?,
    val isBadge: Boolean,
  )

  /** README 中第一张非徽章图片的 https 地址；没有则返回 null（调用方保留原封面逻辑）。 */
  fun firstCoverImage(markdown: String, baseUrl: String?): String? =
    extractImages(markdown, baseUrl).firstOrNull { it.url != null && !it.isBadge }?.url

  /** 按文档顺序返回解析成功的 https 图片地址（去重）；[baseUrl] 由 [imageBaseUrl] 生成。 */
  fun extractImageUrls(markdown: String, baseUrl: String?): List<String> =
    extractImages(markdown, baseUrl).mapNotNull { it.url }.distinct()

  /** 按文档顺序返回全部图片（含无法解析的项，url=null）。 */
  fun extractImages(markdown: String, baseUrl: String?): List<Image> {
    if (markdown.isBlank()) return emptyList()
    val masked = maskCode(markdown)
    val candidates = mutableListOf<Candidate>()
    for (m in MD_IMAGE.findAll(masked)) {
      candidates += Candidate(m.range.first, decodeEntities(m.groupValues[1]).trim(), m.groupValues[2].trim())
    }
    for (m in HTML_IMG.findAll(masked)) {
      val attrs = parseAttributes(m.value)
      val src = attrs["src"]?.trim().orEmpty()
      if (src.isNotEmpty()) {
        candidates += Candidate(m.range.first, attrs["alt"]?.trim().orEmpty(), src)
      }
    }
    return candidates
      .sortedBy { it.index }
      .map { c ->
        val url = resolveImageUrl(c.rawUrl, baseUrl)
        Image(
          alt = c.alt,
          rawUrl = c.rawUrl,
          url = url,
          isBadge = url != null && isBadgeLikeImage(url, c.alt),
        )
      }
  }

  /**
   * 生成 README 图片的 CDN 根地址：`https://cdn.jsdelivr.net/gh/{owner}/{repo}@{branch}/`。
   *
   * 为什么不是 raw.githubusercontent.com：后者在部分网络（含中国大陆常见网络）会被 DNS 污染或阻断，
   * 模拟器实测解析到 127.0.0.1；README 图片/封面需要可加载，因此统一走 jsDelivr CDN。
   * `raw.githubusercontent.com` 与 `github.com/{owner}/{repo}/raw|blob/...` 的绝对图片地址在
   * [resolveImageUrl] 中也会改写到同一 CDN。分支中的 `/` 逐段编码；owner/repo 做最小编码。
   */
  fun imageBaseUrl(owner: String, repo: String, branch: String): String {
    val o = encodeSegment(owner.trim())
    val r = encodeSegment(repo.trim())
    val b =
      branch
        .trim()
        .trim('/')
        .split('/')
        .filter { it.isNotEmpty() }
        .joinToString("/") { encodeSegment(it) }
        .ifEmpty { "HEAD" }
    return "https://cdn.jsdelivr.net/gh/$o/$r@$b/"
  }

  /**
   * 解析图片地址为 https：
   * - `https://` 原样（GitHub raw / github.com raw 链接改写为 jsDelivr CDN）；`//host/...` 补 `https:`；
   * - 相对地址（`docs/a.png`、`./a.png`、`/a.png`）基于 [baseUrl] 解析（以 `/` 开头按仓库根处理）；
   * - `http:`/`data:`/`javascript:`/`file:` 等其它协议返回 null；
   * - 结果需通过 [TextUtils.isHttpsUrl]（无空白、主机非空）。
   */
  fun resolveImageUrl(rawSrc: String, baseUrl: String?): String? {
    val src = decodeEntities(rawSrc).trim().trim('"', '\'').replace("\\", "/")
    if (src.isEmpty()) return null
    val lower = src.lowercase(Locale.ROOT)
    val candidate: String =
      when {
        lower.startsWith("https://") -> rewriteGitHubImageHost(src)
        lower.startsWith("//") -> rewriteGitHubImageHost("https:$src")
        SCHEME_REGEX.containsMatchIn(src) -> return null
        baseUrl.isNullOrBlank() -> return null
        else -> {
          val root = baseUrl.trim().trimEnd('/') + "/"
          val relative = if (src.startsWith("/")) src.trimStart('/') else src
          val resolved =
            runCatching { URI(root).resolve(relative.replace(" ", "%20")) }.getOrNull() ?: return null
          if (!resolved.scheme.equals("https", ignoreCase = true)) return null
          rewriteGitHubImageHost(resolved.toString())
        }
      }
    return candidate.takeIf { it.length <= 2048 && TextUtils.isHttpsUrl(it) }
  }

  /**
   * 公共入口：把 GitHub raw/github raw 的绝对图片地址改写为 jsDelivr CDN（其它 URL 原样返回）。
   * 供图片加载层的 OkHttp 拦截器统一改写历史缓存中已落库的 raw 地址。
   */
  fun toCdnImageUrl(url: String): String = rewriteGitHubImageHost(url)

  /**
   * 把 GitHub 的绝对图片地址改写为 jsDelivr：
   * - `https://raw.githubusercontent.com/{o}/{r}/{ref}/{path}` → `https://cdn.jsdelivr.net/gh/{o}/{r}@{ref}/{path}`
   * - `https://github.com/{o}/{r}/raw/{ref}/{path}`（或 `blob/{ref}/{path}?raw=true`）→ 同上
   * 其它主机（含 shields.io、cdn 等）保持不变。ref 按单段处理（main/master/commit SHA 等常见情况）；
   * 多段分支在 raw 地址中本身存在歧义，不做猜测，保持原地址。
   */
  private fun rewriteGitHubImageHost(url: String): String {
    val uri = runCatching { URI(url) }.getOrNull() ?: return url
    val host = uri.host?.lowercase(Locale.ROOT) ?: return url
    if (uri.scheme?.lowercase(Locale.ROOT) != "https") return url
    val segs = uri.rawPath?.split('/')?.filter { it.isNotEmpty() } ?: return url
    val query = uri.rawQuery
    return when {
      host == "raw.githubusercontent.com" && segs.size >= 4 -> {
        val owner = segs[0]
        val repo = segs[1]
        val ref = segs[2]
        val rest = segs.drop(3).joinToString("/")
        "https://cdn.jsdelivr.net/gh/$owner/$repo@$ref/$rest" + (query?.let { "?$it" } ?: "")
      }
      host == "github.com" &&
        segs.size >= 5 &&
        (segs[2] == "raw" || (segs[2] == "blob" && query?.contains("raw=true") == true)) -> {
        val owner = segs[0]
        val repo = segs[1]
        val ref = segs[3]
        val rest = segs.drop(4).joinToString("/")
        "https://cdn.jsdelivr.net/gh/$owner/$repo@$ref/$rest"
      }
      else -> url
    }
  }

  /**
   * 徽章类图片（shields.io、badgen、codecov、GitHub Actions 等）不适合当封面/大图。
   * 与 Markdown 渲染器的启发式规则保持一致：徽章按小尺寸展示，普通截图全宽展示。
   */
  fun isBadgeLikeImage(url: String?, alt: String): Boolean {
    val lower = url?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (lower.isEmpty()) return false
    val badgeHosts =
      listOf(
        "img.shields.io",
        "shields.io",
        "badgen.net",
        "badge.fury.io",
        "codecov.io",
        "coveralls.io",
        "api.codacy.com",
        "travis-ci.org",
        "travis-ci.com",
        "circleci.com",
        "api.netlify.com",
        "sonarcloud.io",
        "github.com",
      )
    if (badgeHosts.any { host -> lower.contains("://$host/") || lower.startsWith("https://$host") || lower.startsWith("http://$host") }) {
      // github.com 有很多普通图片；只把 badge/workflow 徽章视为徽章。
      if (!lower.contains("github.com/")) return true
      if (lower.contains("/badge") || lower.contains("/workflows/") || lower.contains("/actions/workflows/")) return true
    }
    if (lower.contains("badge.svg") || lower.contains("/badge/") || lower.contains("/badges/")) return true
    val altLower = alt.lowercase(Locale.ROOT)
    return lower.endsWith(".svg") &&
      listOf("badge", "license", "build", "version", "coverage", "download", "status").any { altLower.contains(it) }
  }

  /** 解码常见 HTML 实体（命名 + 十进制/十六进制数字）；未知实体保持原样。 */
  fun decodeEntities(input: String): String =
    ENTITY_REGEX.replace(input) { m ->
      val body = m.groupValues[1]
      when {
        body.startsWith("#x", true) ->
          body.substring(2).toIntOrNull(16)?.let(::codePointString) ?: m.value
        body.startsWith("#") ->
          body.substring(1).toIntOrNull()?.let(::codePointString) ?: m.value
        else ->
          when (body.lowercase(Locale.ROOT)) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            "nbsp" -> " "
            else -> m.value
          }
      }
    }

  private fun codePointString(cp: Int): String =
    if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else ""

  private data class Candidate(val index: Int, val alt: String, val rawUrl: String)

  private fun encodeSegment(segment: String): String =
    URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

  /**
   * 把围栏代码块与行内代码替换为空格（保持长度/偏移不变），避免提取代码示例里的图片。
   */
  private fun maskCode(markdown: String): String {
    val chars = markdown.toCharArray()
    val n = chars.size
    var i = 0
    var fenceChar = '\u0000'
    var fenceLen = 0
    while (i < n) {
      val lineStart = i
      val nl = markdown.indexOf('\n', i)
      val lineEnd = if (nl < 0) n else nl
      val line = markdown.substring(lineStart, lineEnd)
      if (fenceLen == 0) {
        val m = FENCE_OPEN.find(line)
        if (m != null) {
          val f = m.groupValues[1]
          fenceChar = f[0]
          fenceLen = f.length
          for (k in lineStart until lineEnd) chars[k] = ' '
        }
      } else {
        for (k in lineStart until lineEnd) chars[k] = ' '
        val trimmed = line.trim()
        if (trimmed.length >= fenceLen && trimmed.all { it == fenceChar }) {
          fenceLen = 0
          fenceChar = '\u0000'
        }
      }
      i = if (nl < 0) n else nl + 1
    }
    // 行内代码：仅在同一行内配对相同长度的反引号串。
    var j = 0
    while (j < n) {
      if (chars[j] == '`') {
        var runEnd = j
        while (runEnd < n && chars[runEnd] == '`') runEnd++
        val run = runEnd - j
        var k = runEnd
        var close = -1
        while (k < n && chars[k] != '\n') {
          if (chars[k] == '`') {
            var e = k
            while (e < n && chars[e] == '`') e++
            if (e - k == run) {
              close = k
              break
            }
            k = e
          } else {
            k++
          }
        }
        if (close >= 0) {
          for (x in j until close + run) chars[x] = ' '
          j = close + run
        } else {
          j = runEnd
        }
      } else {
        j++
      }
    }
    return String(chars)
  }

  private fun parseAttributes(tag: String): Map<String, String> {
    val attrs = LinkedHashMap<String, String>()
    for (m in ATTR_REGEX.findAll(tag)) {
      val name = m.groupValues[1].lowercase(Locale.ROOT)
      if (name in attrs) continue
      val value =
        m.groupValues[2].ifEmpty { m.groupValues[3] }
          .ifEmpty { m.groupValues[4] }
      attrs[name] = decodeEntities(value)
    }
    return attrs
  }

  private val MD_IMAGE =
    Regex("""!\[([^\]]*)]\(\s*<?([^)\s>]+)>?(?:\s+(?:"[^"]*"|'[^']*'))?\s*\)""")
  private val HTML_IMG = Regex("""(?is)<img\b[^>]*>""")
  private val ATTR_REGEX =
    Regex("""([A-Za-z_:][-A-Za-z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""")
  private val ENTITY_REGEX = Regex("""&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z][a-zA-Z0-9]+);""")
  private val FENCE_OPEN = Regex("""^ {0,3}(`{3,}|~{3,})""")
  private val SCHEME_REGEX = Regex("""^[A-Za-z][A-Za-z0-9+.\-]*:""")
}
