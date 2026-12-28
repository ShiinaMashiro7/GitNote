package com.gitnote.app.core.common

import java.util.Locale

/**
 * 从仓库根目录的“文件名”列表中选择要展示的 README（纯 JVM，无 Android 依赖）。
 *
 * 选择规则：
 * 1. 简体中文变体（`zh-CN` / `zh-Hans` / `zh` / `CN` / `CHS` / `SC` / `chinese` 等）优先；
 * 2. 其次繁体中文变体（`zh-TW` / `zh-HK` / `zh-Hant` / `CHT` / `tw` 等）；
 * 3. 最后是无语言标记的默认 README（`README.md` 等），Markdown 类扩展名优先于其它扩展名；
 *    同层级内按文件名（忽略大小写）排序，保证结果稳定。
 *
 * 非中文语言变体（`README.ja.md`、`README.en.md`、`README.fr.md` 等）一律忽略；
 * `README.simplified.md` 这类没有中文标记词的文件也不识别为中文。
 *
 * 调用方只需传入仓库根目录中 `type == "file"` 的条目 name；返回值是原始文件名（保留大小写），
 * 没有可识别的 README 时返回 null，由调用方决定是否回退到默认 README 接口。
 */
object ReadmePreference {
  private const val README_PREFIX = "readme"
  private const val README_PREFIX_LENGTH = 6

  private enum class Tier(val priority: Int) {
    SIMPLIFIED(0),
    TRADITIONAL(1),
    DEFAULT(2),
  }

  private data class Candidate(
    val name: String,
    val tier: Tier,
    val extensionRank: Int,
  )

  /** 常见 Markdown 扩展名：同层级内排在最前。 */
  private val MARKDOWN_EXTENSIONS = setOf("md", "markdown", "mdx", "mdown", "mkdn")

  /** 其它按纯文本/Markdown 渲染的 README 扩展名：排在 Markdown 之后。 */
  private val OTHER_EXTENSIONS = setOf("rst", "adoc", "asciidoc", "org", "textile", "rdoc", "txt")

  /** 简体中文标记词（不含 `simplified`：单独出现时不能判定为中文，见 [classifyMarker]）。 */
  private val SIMPLIFIED_WORDS = setOf("cn", "chs", "sc", "hans", "chinese", "sg", "zh")

  /** 繁体中文标记词。 */
  private val TRADITIONAL_WORDS = setOf("tw", "hk", "mo", "cht", "tc", "hant")

  /** `simplified` / `traditional` 只有与中文标记词同时出现时才生效。 */
  private val SIMPLIFIED_SCRIPT_WORDS = setOf("simplified", "simp")
  private val TRADITIONAL_SCRIPT_WORDS = setOf("traditional", "trad")

  /**
   * 从仓库根目录文件名中选择 README；返回原始文件名（保留大小写），无法识别时返回 null。
   *
   * 不以 README 开头的文件、带路径分隔符的名字、未知扩展名（如 `README.html`）都会被忽略。
   */
  fun choose(fileNames: List<String>): String? =
    fileNames
      .asSequence()
      .mapNotNull(::analyze)
      .minWithOrNull(
        compareBy<Candidate> { it.tier.priority }
          .thenBy { it.extensionRank }
          .thenBy { it.name.lowercase(Locale.ROOT) }
          .thenBy { it.name },
      )
      ?.name

  private fun analyze(fileName: String): Candidate? {
    if (fileName.isEmpty()) return null
    if (fileName.contains('/') || fileName.contains('\\')) return null
    val lower = fileName.lowercase(Locale.ROOT)
    if (!lower.startsWith(README_PREFIX)) return null

    // 末尾点号后的部分只有在属于已知 README 扩展名时才算扩展名；
    // 否则整个文件名都视为“stem”，让 `README.zh-CN`（无扩展名）仍可识别，
    // 同时 `README.html` 之类未知扩展名会落到语言标记解析而被忽略。
    val lastDot = lower.lastIndexOf('.')
    val extension = if (lastDot >= README_PREFIX_LENGTH) lower.substring(lastDot + 1) else ""
    val extensionRank: Int
    val stem: String
    when (extension) {
      in MARKDOWN_EXTENSIONS -> {
        extensionRank = 0
        stem = lower.substring(0, lastDot)
      }
      in OTHER_EXTENSIONS -> {
        extensionRank = 1
        stem = lower.substring(0, lastDot)
      }
      else -> {
        extensionRank = 2
        stem = lower
      }
    }

    // README 与语言标记之间的分隔符（._-）可有可无；去掉后为空即默认 README。
    val marker = stem.substring(README_PREFIX_LENGTH).trimStart('.', '_', '-')
    val tier = classifyMarker(marker) ?: return null
    return Candidate(name = fileName, tier = tier, extensionRank = extensionRank)
  }

  /**
   * 把语言标记归类为简体/繁体/默认；非中文标记返回 null。
   *
   * - `zh` 开头（`zh`、`zh-CN`、`zh_CN`、`zh-Hans-CN`、`zh.TW` 等）按 BCP-47 语言标签处理；
   *   子标签含 `hant` / `tw` / `hk` / `mo` / `cht` / `tc` 判为繁体，否则（含纯 `zh`、`hans`、`cn`）判为简体。
   * - 其它写法按分隔符拆词；`chinese` / `cn` / `chs` / `sc` / `hans` 等词判为简体，
   *   `tw` / `hk` / `mo` / `cht` / `tc` / `hant` 等词判为繁体；两者同时出现时以繁体词优先
   *   （例如 `chinese-traditional`）。
   * - `simplified` / `traditional` 只有与中文标记词同时出现才生效，所以 `README.simplified.md` 不算中文。
   */
  private fun classifyMarker(marker: String): Tier? {
    if (marker.isEmpty()) return Tier.DEFAULT

    val isZhTag = marker == "zh" ||
      marker.startsWith("zh-") ||
      marker.startsWith("zh_") ||
      marker.startsWith("zh.")
    if (isZhTag) {
      val subtags = splitTokens(marker.substring(2))
      if (
        subtags.any { it in TRADITIONAL_WORDS || it in TRADITIONAL_SCRIPT_WORDS }
      ) {
        return Tier.TRADITIONAL
      }
      return Tier.SIMPLIFIED
    }

    val tokens = splitTokens(marker)
    if (tokens.isEmpty()) return null
    val hasChineseWord = tokens.any { it in SIMPLIFIED_WORDS || it in TRADITIONAL_WORDS }
    return when {
      hasChineseWord && tokens.any { it in TRADITIONAL_SCRIPT_WORDS } -> Tier.TRADITIONAL
      tokens.any { it in TRADITIONAL_WORDS } -> Tier.TRADITIONAL
      hasChineseWord && tokens.any { it in SIMPLIFIED_SCRIPT_WORDS } -> Tier.SIMPLIFIED
      tokens.any { it in SIMPLIFIED_WORDS } -> Tier.SIMPLIFIED
      else -> null
    }
  }

  private fun splitTokens(text: String): List<String> =
    text.lowercase(Locale.ROOT)
      .split('.', '_', '-')
      .filter { it.isNotEmpty() }
}
