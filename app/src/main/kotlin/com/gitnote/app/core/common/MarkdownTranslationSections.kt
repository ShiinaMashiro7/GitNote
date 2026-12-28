package com.gitnote.app.core.common

/**
 * README 懒翻译的最小单元：一整个顶层章节，或过长章节按空行边界切出的片段。
 *
 * [markdown] 是规范化换行（CRLF/CR → LF）并去掉首尾空白行、行尾空白后的原始 Markdown 片段；
 * 行首缩进原样保留（3 空格缩进的标题、4 空格缩进的代码块、嵌套列表等结构不会被 trim 改写）；
 * [contentHash] 是 `sha256Hex(markdown)`，用作块级 AI 缓存的 source SHA；
 * [translatable] 为 false 的片段（纯代码/分隔线/图片/符号等）不需要调用 AI。
 */
data class MarkdownTranslationSection(
  val index: Int,
  val markdown: String,
  val contentHash: String,
  val translatable: Boolean,
)

/**
 * 纯 JVM 的 README 分块器。规则：
 * - 顶层 Markdown 标题（`^ {0,3}#{1,6}\s`）与行首顶层 HTML 标题 `<h1..h6>` 开始新片段；
 *   第一个标题前的非空前言独立成段。
 * - 代码围栏（``` / ~~~，0-3 空格缩进）、HTML 注释、`<details>...</details>` 内不切分。
 * - 超过 [MAX_SECTION_CHARS] 的章节只在上述结构之外的空行边界切分；单个超长块原样保留。
 * - 组成片段的顺序与输入一致，纯空白片段丢弃，相同输入（与换行风格无关）结果稳定。
 *
 * 已知限制：Setext 标题（`===` / `---` 下划线）不识别；宽松列表项之间若存在空行
 * 且章节超长，可能在该空行被切开；跨多行的 HTML 标题/标签只按行首判断。
 */
object MarkdownTranslationSections {
  /** 单个片段的目标上限（字符数）。单个不可拆块可以超过该值。 */
  const val MAX_SECTION_CHARS: Int = 6000

  private val LINE_BREAK = Regex("\\r\\n|\\r")

  // 围栏：行首 0-3 空格 + 连续 >=3 个 ` 或 ~。
  private val FENCE_OPEN = Regex("^ {0,3}(`{3,}|~{3,})(.*)$")
  private val FENCE_CLOSE = Regex("^ {0,3}(`{3,}|~{3,})[ \\t]*$")

  private val ATX_HEADING = Regex("^ {0,3}#{1,6}(?:[ \\t]|$)")
  private val HTML_HEADING = Regex("^ {0,3}<h[1-6](?:\\s|>|/)", RegexOption.IGNORE_CASE)

  // 注释开闭、details 开闭标签（同一行内可多次出现）。
  private val MARKUP_TOKEN =
    Regex("<!--|-->|<details(?=[\\s>/])[^>]*>|</details\\s*>", RegexOption.IGNORE_CASE)

  private val HTML_COMMENT = Regex("<!--[\\s\\S]*?-->")
  private val IMAGE_INLINE = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")
  private val IMAGE_REFERENCE = Regex("!\\[[^\\]]*\\](?:\\[[^\\]]*\\])?")
  private val REFERENCE_DEFINITION = Regex("(?m)^ {0,3}\\[[^\\]]+\\]:\\s*\\S+[^\\n]*$")
  private val LINK_DESTINATION = Regex("\\]\\([^)]*\\)")
  private val INLINE_CODE = Regex("`+[^`\\n]*?`+")
  private val HTTP_URL = Regex("https?://[^\\s<>()\\[\\]]+")
  private val HTML_TAG = Regex("</?[A-Za-z][A-Za-z0-9-]*(?:\\s[^<>]*)?/?>")
  private val HTML_ENTITY = Regex("&(?:[A-Za-z][A-Za-z0-9]{1,31}|#\\d{1,7}|#[xX][0-9A-Fa-f]{1,6});")
  private val LETTER = Regex("\\p{L}")

  /** 把 README 切成有序、可翻译的片段。空输入返回空列表。 */
  fun split(markdown: String): List<MarkdownTranslationSection> {
    val normalized = LINE_BREAK.replace(markdown, "\n")
    if (normalized.isBlank()) return emptyList()
    val lines = normalized.split("\n")

    // 先按顶层标题划出章节（保留原始行，后续再做长度切分）。
    val rawSections = ArrayList<List<String>>()
    val state = ScanState()
    var start = 0
    for (i in lines.indices) {
      val line = lines[i]
      if (state.structurallyClosed && isHeading(line)) {
        if (i > start) rawSections += lines.subList(start, i)
        start = i
      }
      state.advance(line)
    }
    if (start < lines.size) rawSections += lines.subList(start, lines.size)

    val pieces = ArrayList<String>()
    for (section in rawSections) pieces += chunkSection(section)

    return pieces.mapIndexed { index, text ->
      MarkdownTranslationSection(
        index = index,
        markdown = text,
        contentHash = CacheKeys.sha256Hex(text),
        translatable = isTranslatable(text),
      )
    }
  }

  private fun isHeading(line: String): Boolean =
    ATX_HEADING.containsMatchIn(line) || HTML_HEADING.containsMatchIn(line)

  /**
   * 片段收尾：丢弃首尾纯空白行并去掉每行行尾空白，但**保留行首缩进**。
   * 不能直接用 String.trim()，否则 3 空格缩进的标题会被改成顶层标题、4 空格缩进代码块
   * 会变成普通段落、嵌套列表会丢层级。
   */
  private fun trimFragment(lines: List<String>): String {
    var start = 0
    var end = lines.size
    while (start < end && lines[start].isBlank()) start++
    while (end > start && lines[end - 1].isBlank()) end--
    if (start >= end) return ""
    return lines.subList(start, end).joinToString("\n") { it.trimEnd() }
  }

  /**
   * 把一个章节按“结构之外的空行”切成块，再用块贪心拼到不超过 [MAX_SECTION_CHARS]。
   * 空行只在围栏/注释/details 之外才算边界，因此表格、紧邻列表、围栏代码不会被拆开。
   * 片段只在空行边界切开，块内空行与行首缩进原样保留，因此按 `\n\n` 拼回可还原章节结构。
   */
  private fun chunkSection(lines: List<String>): List<String> {
    val whole = trimFragment(lines)
    if (whole.isEmpty()) return emptyList()
    if (whole.length <= MAX_SECTION_CHARS) return listOf(whole)

    val blocks = ArrayList<String>()
    val current = ArrayList<String>()
    val state = ScanState()
    for (line in lines) {
      if (state.structurallyClosed && line.isBlank()) {
        if (current.isNotEmpty()) {
          blocks += trimFragment(current)
          current.clear()
        }
      } else {
        current += line
      }
      state.advance(line)
    }
    if (current.isNotEmpty()) blocks += trimFragment(current)

    val cleaned = blocks.filter { it.isNotEmpty() }
    if (cleaned.isEmpty()) return emptyList()

    val result = ArrayList<String>()
    val builder = StringBuilder()
    for (block in cleaned) {
      if (builder.isEmpty()) {
        builder.append(block)
      } else if (builder.length + 2 + block.length <= MAX_SECTION_CHARS) {
        builder.append("\n\n").append(block)
      } else {
        result += builder.toString()
        builder.setLength(0)
        builder.append(block)
      }
    }
    if (builder.isNotEmpty()) result += builder.toString()
    return result
  }

  /**
   * 去掉围栏代码、HTML 注释、图片、链接目标地址、行内代码、URL 与 HTML 标签后，
   * 是否还含有 Unicode 字母（`\p{L}`）。链接文字/正文保留；图片整体（含 alt）移除，
   * 因此纯图片/纯图片链接块为 false。
   */
  private fun isTranslatable(markdown: String): Boolean {
    var text = stripFencedCode(markdown)
    text = HTML_COMMENT.replace(text, " ")
    text = IMAGE_INLINE.replace(text, " ")
    text = IMAGE_REFERENCE.replace(text, " ")
    text = REFERENCE_DEFINITION.replace(text, " ")
    text = LINK_DESTINATION.replace(text, "]")
    text = INLINE_CODE.replace(text, " ")
    text = HTTP_URL.replace(text, " ")
    text = HTML_TAG.replace(text, " ")
    text = HTML_ENTITY.replace(text, " ")
    return LETTER.containsMatchIn(text)
  }

  /** 逐行去掉围栏代码（含开闭围栏与 info string）；未闭合的围栏一直延伸到结尾。 */
  private fun stripFencedCode(markdown: String): String {
    val out = StringBuilder()
    val state = ScanState()
    for (line in markdown.split("\n")) {
      val wasInFence = state.fenceChar != null
      state.advance(line)
      val inFence = state.fenceChar != null
      if (!wasInFence && !inFence) {
        out.append(line).append('\n')
      } else {
        out.append('\n')
      }
    }
    return out.toString()
  }

  /**
   * 逐行扫描围栏/HTML 注释/details 状态。只在 [structurallyClosed] 时允许识别标题或切分。
   * 行首位于注释中时不会把围栏行当成新围栏；行首位于围栏中时忽略注释与 details 标记。
   */
  private class ScanState {
    var fenceChar: Char? = null
    var fenceLength: Int = 0
    var inComment: Boolean = false
    var detailsDepth: Int = 0

    val structurallyClosed: Boolean
      get() = fenceChar == null && !inComment && detailsDepth == 0

    fun advance(line: String) {
      if (fenceChar != null) {
        val close = FENCE_CLOSE.matchEntire(line) ?: return
        val run = close.groupValues[1]
        if (run[0] == fenceChar && run.length >= fenceLength) {
          fenceChar = null
          fenceLength = 0
        }
        return
      }
      if (!inComment) {
        val open = FENCE_OPEN.matchEntire(line)
        if (open != null) {
          val run = open.groupValues[1]
          fenceChar = run[0]
          fenceLength = run.length
          return
        }
      }

      var cursor = 0
      while (cursor <= line.length) {
        val match = MARKUP_TOKEN.find(line, cursor) ?: break
        val token = match.value
        cursor = match.range.last + 1
        when {
          token == "<!--" -> inComment = true
          token == "-->" -> inComment = false
          inComment -> Unit
          token.startsWith("</") -> if (detailsDepth > 0) detailsDepth--
          token.endsWith("/>") -> Unit
          else -> detailsDepth++
        }
      }
    }
  }
}
