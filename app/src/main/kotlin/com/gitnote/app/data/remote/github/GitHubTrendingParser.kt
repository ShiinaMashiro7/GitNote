package com.gitnote.app.data.remote.github

/**
 * GitHub Trending 页面中的一个仓库条目。
 *
 * 页面没有仓库的 `default_branch`、`created_at`、`pushed_at`、topics 等完整元数据；
 * 这些字段由仓库层在已有缓存上保留，或对首次出现的仓库在打开详情时补拉 REST 详情。
 */
data class TrendingRepo(
  val id: Long,
  val fullName: String,
  val ownerLogin: String,
  val name: String,
  val description: String?,
  val language: String?,
  val stars: Long,
  val forks: Long,
  /** 页面上“Built by X stars today/this week/this month”里的期间新增 Star；页面未给出时为 0。 */
  val starsInPeriod: Long,
)

/**
 * 纯 Kotlin 的正则解析器：不引入额外 HTML 依赖。
 *
 * GitHub 没有官方 Trending API，页面结构可能变化。解析不到任何合法仓库时返回空列表，
 * 由客户端转换成 Failure，从而保留旧缓存而不是清空榜单。
 */
internal object GitHubTrendingParser {
  private val articleRegex =
    Regex("""<article\b[^>]*>(.*?)</article>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val headingRegex =
    Regex("""<h2\b[^>]*>(.*?)</h2>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val anchorRegex =
    Regex("""<a\b[^>]*\bhref="([^"]*)"[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val repositoryIdRegex = Regex("""(?:record_id|repository_id)(?:&quot;|")\s*:\s*(\d+)""")
  private val descriptionRegex =
    Regex(
      """<p\b[^>]*\bclass="[^"]*\bcol-9\b[^"]*"[^>]*>(.*?)</p>""",
      setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
  private val languageRegex =
    Regex(
      """<span\b[^>]*\bitemprop="programmingLanguage"[^>]*>(.*?)</span>""",
      setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
  private val starCountRegex =
    Regex("""<a\b[^>]*\bhref="[^"]*/stargazers(?:[?#][^"]*)?"[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val forkCountRegex =
    Regex("""<a\b[^>]*\bhref="[^"]*/forks(?:[?#][^"]*)?"[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val periodStarsRegex = Regex("""([\d,]+)\s+stars\s+(?:today|this\s+week|this\s+month)""", RegexOption.IGNORE_CASE)
  private val tagRegex = Regex("""<[^>]+>""")
  private val whitespaceRegex = Regex("""\s+""")
  private val entityRegex = Regex("""&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos|nbsp);""")

  fun parse(html: String): List<TrendingRepo> {
    if (html.isBlank()) return emptyList()
    val seen = HashSet<Long>()
    val result = ArrayList<TrendingRepo>()
    for (match in articleRegex.findAll(html)) {
      val article = match.groupValues[1]
      val repo = parseArticle(article) ?: continue
      if (seen.add(repo.id)) result += repo
    }
    return result
  }

  private fun parseArticle(article: String): TrendingRepo? {
    val id = repositoryIdRegex.find(article)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0L } ?: return null
    val heading = headingRegex.find(article)?.groupValues?.get(1) ?: return null
    val fullName =
      anchorRegex.findAll(heading).firstNotNullOfOrNull { anchor ->
        val href = unescapeHtml(anchor.groupValues[1]).substringBefore('?').substringBefore('#')
        val segments = href.trim('/').split('/')
        if (segments.size == 2 && segments.all { it.isNotBlank() }) "${segments[0]}/${segments[1]}" else null
      } ?: return null
    val owner = fullName.substringBefore('/')
    val name = fullName.substringAfter('/')
    if (owner.isBlank() || name.isBlank()) return null

    val description =
      descriptionRegex.find(article)?.groupValues?.get(1)?.let(::plainText)?.takeIf { it.isNotEmpty() }
    val language =
      languageRegex.find(article)?.groupValues?.get(1)?.let(::plainText)?.takeIf { it.isNotEmpty() }
    // Star/Fork 链接里内嵌 Octicon SVG，路径数据也含大量数字；必须先去掉标签，只取可见计数文本。
    val stars = starCountRegex.find(article)?.groupValues?.get(1)?.let(::plainText)?.let(::parseCount) ?: 0L
    val forks = forkCountRegex.find(article)?.groupValues?.get(1)?.let(::plainText)?.let(::parseCount) ?: 0L
    val strippedArticle = plainText(article)
    val starsInPeriod = periodStarsRegex.find(strippedArticle)?.groupValues?.get(1)?.let(::parseCount) ?: 0L

    return TrendingRepo(
      id = id,
      fullName = fullName,
      ownerLogin = owner,
      name = name,
      description = description,
      language = language,
      stars = stars,
      forks = forks,
      starsInPeriod = starsInPeriod,
    )
  }

  private fun parseCount(raw: String): Long =
    raw.filter { it.isDigit() }.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

  private fun plainText(fragment: String): String =
    unescapeHtml(fragment.replace(tagRegex, " ")).replace(whitespaceRegex, " ").trim()

  private fun unescapeHtml(input: String): String =
    entityRegex.replace(input) { match ->
      when (val entity = match.groupValues[1]) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> " "
        else -> {
          val radix = if (entity.startsWith("#x") || entity.startsWith("#X")) 16 else 10
          val digits = if (radix == 16) entity.drop(2) else entity.drop(1)
          val codePoint = digits.toIntOrNull(radix)
          if (codePoint != null && Character.isValidCodePoint(codePoint)) {
            String(Character.toChars(codePoint))
          } else {
            match.value
          }
        }
      }
    }
}
