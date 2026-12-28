package com.gitnote.app.core.designsystem.markdown

import java.util.Locale

/**
 * 纯 Kotlin 的 HTML → Markdown 预处理器（零依赖、无 WebView、不执行脚本）。
 *
 * 处理流程：
 * 1. [protectCode] 先把围栏代码块、行内代码替换为私有区占位符，保证其内容原样交给 CommonMark；
 *    `<https://...>` 与 `<email>` 自动链接在扫描时识别并原样保留。
 * 2. 用轻量栈式容器扫描剩余文本里的 HTML，把常见标签改写成等价 Markdown：
 *    段落/容器、标题、链接、图片、换行、强调、删除线、行内代码、代码块、details/summary、
 *    列表、引用、分隔线、表格，以及 span 等无语义标签；script/style/svg/iframe/object/embed
 *    等整段丢弃，HTML 注释丢弃。
 * 3. 还原占位符，再交给现有 CommonMark 解析器渲染。
 *
 * 对畸形 HTML 保持健壮：未闭合标签在文末自动收束，孤立的结束标签被忽略，缺失 `>` 的片段按
 * 普通文本转义输出；任何异常都会退回原文，绝不崩溃。
 */
internal object MarkdownHtmlPreprocessor {
  private const val PLACEHOLDER_START = '\uE000'
  private const val PLACEHOLDER_END = '\uE001'
  private const val MAX_FRAME_DEPTH = 256
  private const val MAX_TAG_LENGTH = 8192
  private const val MAX_MALFORMED_RUN = 64

  /** 把 README 里的 HTML 规范化为 Markdown；纯 Markdown 输入（无 HTML）原样返回。 */
  fun toMarkdown(markdown: String): String {
    if (markdown.isEmpty()) return markdown
    val snippets = ArrayList<String>()
    return try {
      val protected = protectCode(markdown, snippets)
      val converted = Converter(protected, snippets).convert()
      restore(converted, snippets)
    } catch (_: Exception) {
      markdown
    } catch (_: StackOverflowError) {
      markdown
    }
  }

  // ---- 标签/属性解析 ----

  private data class HtmlTag(
    val name: String,
    val closing: Boolean,
    val selfClosing: Boolean,
    val attrs: Map<String, String>,
    val end: Int,
  )

  private data class AttrParse(val attrs: Map<String, String>, val selfClosing: Boolean)

  private class HtmlTableRow(val cells: List<HtmlTableCell>)

  private class HtmlTableCell(val header: Boolean, val content: String)

  /** 栈式输出容器：不同标签在关闭时按各自规则把内容写回父容器。 */
  private class Frame(val tag: String) {
    val buffer = StringBuilder()
    var href: String? = null
    var level = 0
    var ordered = false
    var startNumber = 1
    var itemIndex = 0
    var cellHeader = false
    var language: String? = null
    var caption: String? = null
    var rows: MutableList<HtmlTableRow>? = null
    var cells: MutableList<HtmlTableCell>? = null
  }

  // 整段丢弃内容的元素。
  private val DROPPED =
    setOf("script", "style", "svg", "iframe", "object", "embed", "noembed", "noframes", "template")

  // 只丢弃标签本身（或无内容）的元素。
  private val IGNORED =
    setOf(
      "embed", "source", "track", "wbr", "input", "meta", "link", "base", "area", "param",
      "col", "colgroup", "thead", "tbody", "tfoot", "option", "optgroup", "datalist",
    )

  private val FORMAT_MARKERS =
    mapOf(
      "b" to "**",
      "strong" to "**",
      "i" to "*",
      "em" to "*",
      "del" to "~~",
      "s" to "~~",
      "strike" to "~~",
    )

  private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

  private val BLOCK_TAGS =
    setOf(
      "p", "div", "center", "section", "article", "header", "footer", "main", "aside", "nav",
      "figure", "figcaption", "address", "fieldset", "form", "dl", "dt", "dd", "hgroup", "body",
      "html", "legend",
    )

  /** 开始这些标签时，若栈顶正是 `<p>` 则自动关闭它（HTML 中块级元素会隐式结束段落）。 */
  private val P_CLOSERS =
    BLOCK_TAGS - "p" + setOf("blockquote", "pre", "ul", "ol", "li", "table", "hr", "details", "summary") + HEADINGS

  private val LI_BOUNDARIES = setOf("", "ul", "ol", "table", "blockquote")
  private val CELL_BOUNDARIES = setOf("", "tr", "table")
  private val TR_BOUNDARIES = setOf("", "table")
  private val LINK_BOUNDARIES = setOf("") + BLOCK_TAGS

  /** 这些容器会把换行折叠为空格（标题、表格单元格、summary 等只能单行）。 */
  private val INLINE_COLLAPSE_TAGS =
    HEADINGS + setOf("td", "th", "summary", "caption", "dt", "dd")

  private val WHITESPACE_RUN = Regex("""\s+""")
  private val HORIZONTAL_SPACE_RUN = Regex("""[ \t\x0B\f]+""")
  private val SPACE_AROUND_NEWLINE = Regex(""" *\n *""")
  private val MULTI_NEWLINE = Regex("""\n{2,}""")
  private val SCHEME_REGEX = Regex("""^[A-Za-z][A-Za-z0-9+.\-]*:""")
  private val URI_AUTOLINK = Regex("""<[A-Za-z][A-Za-z0-9+.-]{1,31}:[^\s<>]*>""")
  private val EMAIL_AUTOLINK =
    Regex(
      """<[A-Za-z0-9.!#%&'*+/=?^_{|}~$-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*>""",
    )
  private val LANGUAGE_CLASS = Regex("""(?:^|\s)(?:language|lang)-([A-Za-z0-9_+#.-]{1,24})""")
  private val ALT_ESCAPE_CHARS = "\\`*_{}[]()#+-.!|<>~&"
  private val FENCE_OPEN = Regex("""^((?: {0,3}> ?)*)( {0,6})(`{3,}|~{3,})(.*)$""")

  private fun token(index: Int): String = "$PLACEHOLDER_START$index$PLACEHOLDER_END"

  private fun restore(text: String, snippets: List<String>): String {
    if (snippets.isEmpty()) return text
    var out = text
    for (index in snippets.indices) {
      val placeholder = token(index)
      if (out.contains(placeholder)) out = out.replace(placeholder, snippets[index])
    }
    return out
  }

  // ---- 代码保护 ----

  /**
   * 把围栏代码块与行内代码替换为占位符；围栏代码块保留原文（含 `>` 引用前缀），
   * 行内代码仅在段落内配对（不跨空行），未配对的代码围栏标记按普通文本处理。
   */
  private fun protectCode(markdown: String, snippets: MutableList<String>): String {
    val n = markdown.length
    val out = StringBuilder(n + 16)
    var pos = 0
    while (pos < n) {
      val lineStart = pos
      val nl = markdown.indexOf('\n', pos)
      val lineEnd = if (nl < 0) n else nl
      val line = markdown.substring(lineStart, lineEnd)
      val open = FENCE_OPEN.matchEntire(line)
      if (open != null && isOpeningFence(open)) {
        val fence = open.groupValues[3]
        val closeRegex =
          Regex("^((?: {0,3}> ?)*) {0,6}" + fence[0] + "{" + fence.length + ",}[ \\t]*$")
        var scan = if (nl < 0) n else nl + 1
        var regionEnd = n
        var resumeAt = n
        while (scan < n) {
          val cnl = markdown.indexOf('\n', scan)
          val cend = if (cnl < 0) n else cnl
          if (closeRegex.matches(markdown.substring(scan, cend))) {
            regionEnd = cend
            resumeAt = cend
            break
          }
          scan = if (cnl < 0) n else cnl + 1
        }
        snippets += markdown.substring(lineStart, regionEnd)
        out.append(token(snippets.lastIndex))
        pos = resumeAt
        if (regionEnd == n) break
        continue
      }
      out.append(line)
      if (nl < 0) break
      out.append('\n')
      pos = nl + 1
    }
    return protectInlineCode(out.toString(), snippets)
  }

  private fun isOpeningFence(open: MatchResult): Boolean {
    val fence = open.groupValues[3]
    val info = open.groupValues[4]
    return !(fence[0] == '`' && info.contains('`'))
  }

  private fun protectInlineCode(text: String, snippets: MutableList<String>): String {
    val n = text.length
    val out = StringBuilder(n)
    var i = 0
    while (i < n) {
      if (text[i] != '`') {
        out.append(text[i])
        i++
        continue
      }
      var runEnd = i
      while (runEnd < n && text[runEnd] == '`') runEnd++
      val run = runEnd - i
      var k = runEnd
      var close = -1
      while (k < n) {
        val c = text[k]
        if (c == '`') {
          var e = k
          while (e < n && text[e] == '`') e++
          if (e - k == run) {
            close = k
            break
          }
          k = e
        } else if (c == '\n') {
          var j = k + 1
          while (j < n && (text[j] == ' ' || text[j] == '\t' || text[j] == '\r')) j++
          if (j >= n || text[j] == '\n') break
          k++
        } else {
          k++
        }
      }
      if (close < 0) {
        out.append(text, i, runEnd)
        i = runEnd
      } else {
        snippets += text.substring(i, close + run)
        out.append(token(snippets.lastIndex))
        i = close + run
      }
    }
    return out.toString()
  }

  // ---- 转换器 ----

  private class Converter(private val input: String, private val snippets: List<String>) {
    private val n = input.length
    private val stack = ArrayList<Frame>()
    private var malformedRun = 0

    init {
      stack += Frame("")
    }

    private val current: Frame get() = stack[stack.lastIndex]

    fun convert(): String {
      var i = 0
      while (i < n) {
        if (input[i] != '<') {
          var j = i + 1
          while (j < n && input[j] != '<') j++
          emitText(input.substring(i, j))
          i = j
          continue
        }
        i = handleAt(i)
      }
      while (stack.size > 1) closeTop()
      return stack[0].buffer.toString()
    }

    private fun handleAt(start: Int): Int {
      if (input.startsWith("<!--", start)) {
        val end = input.indexOf("-->", start + 4)
        return if (end < 0) n else end + 3
      }
      if (input.startsWith("<![CDATA[", start)) {
        val end = input.indexOf("]]>", start + 9)
        return if (end < 0) n else end + 3
      }
      if (input.startsWith("<!", start) || input.startsWith("<?", start)) {
        val end = input.indexOf('>', start + 2)
        if (end < 0) {
          emitEscapedLessThan(start)
          return start + 1
        }
        return end + 1
      }
      val auto = autolinkLength(input, start)
      if (auto > 0) {
        emitText(input.substring(start, start + auto))
        malformedRun = 0
        return start + auto
      }
      val tag = parseTagAt(input, start)
      if (tag == null) {
        malformedRun++
        if (malformedRun > MAX_MALFORMED_RUN) {
          emitText(input.substring(start))
          return n
        }
        emitEscapedLessThan(start)
        return start + 1
      }
      malformedRun = 0
      return handleTag(tag)
    }

    private fun handleTag(tag: HtmlTag): Int {
      val top = current
      // 原始内容容器：<pre> 与行内 <code>/<kbd> 内只识别自己的结束标签（以及 br）。
      if (top.tag == "pre") {
        if (tag.closing) {
          if (tag.name == "pre") closeTop()
        } else {
          when (tag.name) {
            "br" -> top.buffer.append('\n')
            "code" -> if (top.language == null) top.language = languageFromClass(tag.attrs["class"])
          }
        }
        return tag.end
      }
      if (top.tag == "code" || top.tag == "kbd") {
        if (tag.closing && tag.name == top.tag) {
          closeTop()
        } else if (!tag.closing && tag.name == "br") {
          top.buffer.append(' ')
        }
        return tag.end
      }
      if (tag.closing) {
        if (tag.name !in DROPPED && tag.name !in IGNORED) closeTag(tag.name)
        return tag.end
      }
      if (tag.name in DROPPED) {
        if (tag.name == "embed" || tag.selfClosing) return tag.end
        val closeEnd = findMatchingClose(tag.end, tag.name)
        return closeEnd ?: tag.end
      }
      if (tag.name == "br") return emitBreak(tag.end)
      if (tag.name == "hr") {
        autoCloseP()
        appendBlock(current, "---")
        return tag.end
      }
      if (tag.name == "img") {
        emitImage(tag.attrs)
        return tag.end
      }
      if (tag.name in IGNORED || tag.selfClosing) return tag.end
      if (stack.size >= MAX_FRAME_DEPTH) return tag.end

      if (tag.name in P_CLOSERS) autoCloseP()
      when (tag.name) {
        "li" -> closeOpen(setOf("li"), LI_BOUNDARIES)
        "td", "th" -> closeOpen(setOf("td", "th"), CELL_BOUNDARIES)
        "tr" -> closeOpen(setOf("tr"), TR_BOUNDARIES)
        "a" -> closeOpen(setOf("a"), LINK_BOUNDARIES)
        "dt", "dd" -> closeOpen(setOf("dt", "dd"), setOf("", "dl", "table"))
      }

      val frame = Frame(tag.name)
      when {
        tag.name in HEADINGS -> frame.level = tag.name.substring(1).toIntOrNull()?.coerceIn(1, 6) ?: 1
        tag.name == "a" -> frame.href = tag.attrs["href"]
        tag.name == "ol" -> {
          frame.ordered = true
          frame.startNumber = tag.attrs["start"]?.trim()?.toIntOrNull()?.coerceIn(0, 999999) ?: 1
        }
        tag.name == "td" || tag.name == "th" -> frame.cellHeader = tag.name == "th"
        tag.name == "table" -> frame.rows = mutableListOf()
        tag.name == "tr" -> frame.cells = mutableListOf()
        tag.name == "pre" -> frame.language = languageFromClass(tag.attrs["class"])
      }
      stack += frame
      return tag.end
    }

    // ---- 文本 / 换行 ----

    private fun emitText(text: String) {
      if (text.isEmpty()) return
      when (current.tag) {
        "pre", "code", "kbd" -> current.buffer.append(MarkdownHtmlEntities.decode(text))
        "table", "row" -> Unit
        else -> current.buffer.append(text)
      }
    }

    /**
     * 无法构成标签的 `<`：仅当它看起来像标签开头（后跟字母或 `/`）时转义，防止 CommonMark 把
     * 畸形片段当作 HTML 块；`a < b`、`<3` 等普通文本保持原样。
     */
    private fun emitEscapedLessThan(start: Int) {
      val next = if (start + 1 < n) input[start + 1] else '\u0000'
      val looksLikeTag = isNameStart(next) || next == '/'
      when (current.tag) {
        "pre", "code", "kbd", "table", "row" -> emitText("<")
        else -> current.buffer.append(if (looksLikeTag) "\\<" else "<")
      }
    }

    /**
     * 处理 `<br>`：普通流输出 Markdown 硬换行；单行容器折叠为空格；pre 内为换行。
     *
     * 硬换行只在“当前输出行已有非空白内容且尚未以 `\` 结尾”时输出。若当前行只有空白、刚换行、
     * 位于块级边界/图片段落之后或连续 `<br>`，则跳过，避免生成仅含 `\` 的空行（这种行在
     * Compose 渲染器里会变成可见的孤立字符）。无论是否输出硬换行，都吃掉紧跟 `<br>` 的一个
     * 源码换行及其前导空白，避免 `<br>\n` 多出空白行。
     */
    private fun emitBreak(end: Int): Int {
      val top = current
      when (top.tag) {
        "pre" -> {
          top.buffer.append('\n')
          return end
        }
        "code", "kbd" -> {
          top.buffer.append(' ')
          return end
        }
        "table", "row" -> return end
      }
      val collapse = stack.any { it.tag in INLINE_COLLAPSE_TAGS || it.tag == "table" || it.tag == "row" }
      if (collapse) {
        top.buffer.append(' ')
        return end
      }
      val tail = currentOutputLineTail()
      val stripped = tail.trimEnd(' ', '\t')
      val alreadyHardBreak = stripped.endsWith("\\")
      val hasContent = (if (alreadyHardBreak) stripped.dropLast(1) else stripped).any { !it.isWhitespace() }
      if (hasContent && !alreadyHardBreak) top.buffer.append("\\\n")
      // 吃掉紧跟其后的一个源码换行，避免 `<br>\n` 生成空白行。
      var j = end
      while (j < n && (input[j] == ' ' || input[j] == '\t')) j++
      if (j < n && input[j] == '\r') j++
      if (j < n && input[j] == '\n') j++
      return j
    }

    /**
     * 当前输出行的已生成内容：从当前框架向上回溯，拼接各框架的最后一行（遇到第一个含换行的
     * 框架即停止，因为该行从那里开始）。用于判断 `<br>` 是否位于行首/空行以及当前行是否已有内容。
     */
    private fun currentOutputLineTail(): String {
      val parts = ArrayList<String>(4)
      for (index in stack.lastIndex downTo 0) {
        val buffer = stack[index].buffer
        if (buffer.isEmpty()) continue
        var lineStart = buffer.length
        while (lineStart > 0 && buffer[lineStart - 1] != '\n') lineStart--
        parts += buffer.substring(lineStart)
        if (lineStart > 0) break
      }
      if (parts.isEmpty()) return ""
      val out = StringBuilder()
      for (index in parts.lastIndex downTo 0) out.append(parts[index])
      return out.toString()
    }

    // ---- 图片 ----

    private fun emitImage(attrs: Map<String, String>) {
      val rawSrc = attrs["src"].orEmpty()
      val alt = attrs["alt"].orEmpty()
      val src = cleanImageSource(rawSrc)
      if (src == null) {
        val fallback = escapeForAlt(alt)
        if (fallback.isNotEmpty()) current.buffer.append(fallback)
        return
      }
      current.buffer
        .append("![")
        .append(escapeForAlt(alt))
        .append("](")
        .append(formatImageDestination(src))
        .append(')')
    }

    /**
     * 仅接受 https、协议相对（`//`）与相对地址；`http:`、`data:`、`javascript:`、`file:` 等
     * 一律返回 null，由调用方回退为 alt 文本。相对地址中的空格编码为 `%20`。
     */
    private fun cleanImageSource(raw: String): String? {
      val src = raw.replace("\r", "").replace("\n", "").trim()
      if (src.isEmpty() || src.any { it.isISOControl() }) return null
      val lower = src.lowercase(Locale.ROOT)
      return when {
        lower.startsWith("https://") -> src
        src.startsWith("//") -> src
        SCHEME_REGEX.containsMatchIn(src) -> null
        else -> src.replace(" ", "%20")
      }
    }

    private fun escapeForAlt(raw: String): String {
      val collapsed = raw.replace(WHITESPACE_RUN, " ").trim()
      if (collapsed.isEmpty()) return ""
      val out = StringBuilder(collapsed.length + 8)
      for (c in collapsed) {
        if (c in ALT_ESCAPE_CHARS) out.append('\\')
        out.append(c)
      }
      return out.toString()
    }

    private fun formatImageDestination(src: String): String = "<" + encodeDestination(src) + ">"

    private fun formatDestination(url: String): String = "<" + encodeDestination(url) + ">"

    /** 防止 `&` 被 CommonMark 当作实体再次解码，`<`/`>` 会破坏尖括号目标地址。 */
    private fun encodeDestination(url: String): String =
      url.replace("&", "&amp;").replace("<", "%3C").replace(">", "%3E")

    // ---- 关闭 / 收束 ----

    private fun closeOpen(targets: Set<String>, boundaries: Set<String>) {
      for (index in stack.lastIndex downTo 1) {
        val tag = stack[index].tag
        if (tag in targets) {
          while (stack.lastIndex >= index) closeTop()
          return
        }
        if (tag in boundaries) return
      }
    }

    /**
     * 开始块级标签时关闭最近的 `<p>`，但仅当 `<p>` 就在栈顶时：若 `<p>` 之上还有 `<a>`/`<b>`
     * 等行内包装（如 awesome README 的 `<p><a><div>…</div><b>…</b></a></p>`），则保持段落打开，
     * 避免链接或强调被提前关闭而丢失（内容仍按块渲染）。
     */
    private fun autoCloseP() {
      if (stack.size > 1 && stack[stack.lastIndex].tag == "p") closeTop()
    }

    private fun closeTag(name: String) {
      for (index in stack.lastIndex downTo 1) {
        if (stack[index].tag == name) {
          while (stack.lastIndex >= index) closeTop()
          return
        }
      }
      // 孤立的结束标签直接忽略。
    }

    private fun closeTop() {
      if (stack.size <= 1) return
      val frame = stack.removeAt(stack.lastIndex)
      val parent = current
      when {
        frame.tag in FORMAT_MARKERS -> wrapInline(parent, frame, FORMAT_MARKERS.getValue(frame.tag))
        frame.tag in HEADINGS -> finishHeading(parent, frame)
        frame.tag in BLOCK_TAGS -> appendBlock(parent, frame.buffer.toString())
        frame.tag == "pre" -> finishPre(parent, frame)
        frame.tag == "code" || frame.tag == "kbd" -> finishInlineCode(parent, frame)
        frame.tag == "a" -> finishLink(parent, frame)
        frame.tag == "blockquote" -> finishBlockQuote(parent, frame)
        frame.tag == "ul" || frame.tag == "ol" -> appendBlock(parent, frame.buffer.toString())
        frame.tag == "li" -> finishListItem(frame)
        frame.tag == "details" -> appendBlock(parent, frame.buffer.toString())
        frame.tag == "summary" -> {
          val text = collapseInline(frame.buffer.toString())
          if (text.isNotEmpty()) appendBlock(parent, "**$text**")
        }
        frame.tag == "table" -> finishTable(parent, frame)
        frame.tag == "tr" -> finishRow(frame)
        frame.tag == "td" || frame.tag == "th" -> finishCell(parent, frame)
        frame.tag == "caption" -> finishCaption(parent, frame)
        else -> parent.buffer.append(frame.buffer)
      }
    }

    private fun appendBlock(target: Frame, block: String) {
      val clean = block.trim { it == '\n' || it == '\r' || it == ' ' || it == '\t' }
      if (clean.isEmpty()) return
      val buffer = target.buffer
      var end = buffer.length
      while (end > 0 && buffer[end - 1].isWhitespace()) end--
      if (end == 0) buffer.setLength(0) else if (end < buffer.length) buffer.setLength(end)
      if (buffer.isNotEmpty()) buffer.append("\n\n")
      buffer.append(clean).append("\n\n")
    }

    private fun collapseInline(raw: String): String = raw.replace(WHITESPACE_RUN, " ").trim()

    /** 行内包装保留单个换行（如粗体里的 `<br>`），但把空行压成单换行以维持强调语法。 */
    private fun normalizeInlineBreaks(raw: String): String =
      raw
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace(HORIZONTAL_SPACE_RUN, " ")
        .replace(SPACE_AROUND_NEWLINE, "\n")
        .replace(MULTI_NEWLINE, "\n")

    private fun wrapInline(parent: Frame, frame: Frame, marker: String) {
      val normalized = normalizeInlineBreaks(frame.buffer.toString())
      val core = normalized.trim { it == ' ' || it == '\n' }
      if (core.isEmpty()) {
        parent.buffer.append(normalized)
        return
      }
      val start = normalized.indexOf(core)
      val lead = normalized.substring(0, start)
      val trail = normalized.substring(start + core.length)
      parent.buffer.append(lead).append(marker).append(core).append(marker).append(trail)
    }

    private fun finishHeading(parent: Frame, frame: Frame) {
      val text = collapseInline(frame.buffer.toString())
      if (text.isEmpty()) return
      appendBlock(parent, "#".repeat(frame.level.coerceIn(1, 6)) + " " + text)
    }

    private fun finishLink(parent: Frame, frame: Frame) {
      val raw = frame.buffer.toString()
      val safe = MarkdownUrlPolicy.sanitize(frame.href)
      if (safe == null) {
        parent.buffer.append(raw)
        return
      }
      val label = raw.replace(WHITESPACE_RUN, " ").trim()
      if (label.isEmpty()) return
      parent.buffer
        .append('[')
        .append(escapeLinkLabel(label))
        .append("](")
        .append(formatDestination(safe))
        .append(')')
    }

    /** 链接文字里不平衡的 `]` 会提前闭合链接，做最小转义；成对的方括号（含图片语法）保持不变。 */
    private fun escapeLinkLabel(label: String): String {
      val out = StringBuilder(label.length + 8)
      var depth = 0
      var i = 0
      while (i < label.length) {
        val c = label[i]
        if (c == '\\' && i + 1 < label.length) {
          out.append(c).append(label[i + 1])
          i += 2
          continue
        }
        when (c) {
          '[' -> {
            depth++
            out.append(c)
          }
          ']' -> {
            if (depth > 0) {
              depth--
              out.append(c)
            } else {
              out.append("\\]")
            }
          }
          else -> out.append(c)
        }
        i++
      }
      return out.toString()
    }

    private fun finishBlockQuote(parent: Frame, frame: Frame) {
      val content = frame.buffer.toString().trim { it == '\n' || it == '\r' || it == ' ' || it == '\t' }
      if (content.isEmpty()) return
      val quoted =
        content.split('\n').joinToString("\n") { line ->
          if (line.isBlank()) ">" else "> $line"
        }
      appendBlock(parent, quoted)
    }

    private fun finishListItem(frame: Frame) {
      val list = stack.lastOrNull { it.tag == "ul" || it.tag == "ol" }
      val content = frame.buffer.toString().trim { it == '\n' || it == '\r' || it == ' ' || it == '\t' }
      if (list == null) {
        appendBlock(current, content)
        return
      }
      val marker =
        if (list.tag == "ol") "${list.startNumber + list.itemIndex}. " else "- "
      list.itemIndex++
      if (content.isEmpty()) {
        list.buffer.append(marker.trimEnd()).append('\n')
        return
      }
      val indent = " ".repeat(marker.length)
      val lines = content.split('\n')
      val out = StringBuilder()
      lines.forEachIndexed { index, line ->
        when {
          index == 0 -> out.append(marker).append(line.trimEnd())
          line.isBlank() -> out.append('\n')
          else -> out.append('\n').append(indent).append(line)
        }
      }
      list.buffer.append(out).append('\n')
    }

    private fun finishPre(parent: Frame, frame: Frame) {
      var content = restore(frame.buffer.toString(), snippets)
      content = content.replace("\r\n", "\n").replace('\r', '\n')
      // HTML 规范：<pre> 后紧跟的第一个换行不显示。
      if (content.startsWith("\n")) content = content.substring(1)
      if (content.isNotEmpty() && !content.endsWith("\n")) content += "\n"
      val fence = "`".repeat(maxOf(3, longestRun(content, '`') + 1))
      val lang = frame.language.orEmpty()
      appendBlock(parent, "$fence$lang\n$content$fence")
    }

    private fun finishInlineCode(parent: Frame, frame: Frame) {
      var code = restore(frame.buffer.toString(), snippets)
      code = code.replace("\r\n", "\n").replace('\r', '\n').replace('\n', ' ')
      if (code.isEmpty()) return
      val fence = "`".repeat(maxOf(1, longestRun(code, '`') + 1))
      val needsPad =
        code.startsWith("`") || code.endsWith("`") || code.startsWith(" ") || code.endsWith(" ")
      val inner = if (needsPad) " $code " else code
      parent.buffer.append(fence).append(inner).append(fence)
    }

    private fun longestRun(text: String, ch: Char): Int {
      var best = 0
      var run = 0
      for (c in text) {
        if (c == ch) {
          run++
          if (run > best) best = run
        } else {
          run = 0
        }
      }
      return best
    }

    private fun finishCaption(parent: Frame, frame: Frame) {
      val text = collapseInline(frame.buffer.toString())
      val table = stack.lastOrNull { it.tag == "table" }
      if (table != null) {
        table.caption = text
      } else if (text.isNotEmpty()) {
        appendBlock(parent, text)
      }
    }

    private fun finishRow(frame: Frame) {
      val table = stack.lastOrNull { it.tag == "table" } ?: return
      table.rows?.add(HtmlTableRow(frame.cells.orEmpty().toList()))
    }

    private fun finishCell(parent: Frame, frame: Frame) {
      val row = stack.lastOrNull { it.tag == "tr" }
      if (row == null) {
        appendBlock(parent, frame.buffer.toString())
        return
      }
      row.cells?.add(HtmlTableCell(frame.cellHeader, collapseInline(frame.buffer.toString())))
    }

    /**
     * 生成 GFM 表格。首行作为表头（没有 `<th>` 时也提升为表头），其余行作为表体；
     * 列数按最多单元格补齐，单元格内的 `|` 转义、换行折叠为空格。
     */
    private fun finishTable(parent: Frame, frame: Frame) {
      val rows = frame.rows.orEmpty().filter { it.cells.isNotEmpty() }
      if (rows.isEmpty()) return
      val columns = rows.maxOf { it.cells.size }
      fun cellAt(row: HtmlTableRow, index: Int): String = escapeTableCell(row.cells.getOrNull(index)?.content.orEmpty())
      val out = StringBuilder()
      val caption = frame.caption?.trim().orEmpty()
      if (caption.isNotEmpty()) out.append(caption).append("\n\n")
      out.append("| ")
      out.append((0 until columns).joinToString(" | ") { cellAt(rows[0], it) })
      out.append(" |\n| ")
      out.append((0 until columns).joinToString(" | ") { "---" })
      out.append(" |\n")
      for (row in rows.drop(1)) {
        out.append("| ").append((0 until columns).joinToString(" | ") { cellAt(row, it) }).append(" |\n")
      }
      appendBlock(parent, out.toString())
    }

    private fun escapeTableCell(raw: String): String {
      val single = raw.replace(WHITESPACE_RUN, " ").trim()
      if (single.isEmpty()) return ""
      return single.replace("|", "\\|")
    }

    /** 为丢弃元素寻找配对的结束标签；找不到时返回 null（只丢弃开始标签，避免吞掉后续正文）。 */
    private fun findMatchingClose(from: Int, name: String): Int? {
      var depth = 1
      var index = from
      while (index < n) {
        val lt = input.indexOf('<', index)
        if (lt < 0) return null
        val tag = parseTagAt(input, lt)
        if (tag == null) {
          index = lt + 1
          continue
        }
        if (tag.name == name) {
          if (tag.closing) {
            depth--
            if (depth == 0) return tag.end
          } else if (!tag.selfClosing) {
            depth++
          }
        }
        index = tag.end
      }
      return null
    }
  }

  // ---- 解析工具 ----

  private fun autolinkLength(text: String, start: Int): Int {
    val uri = URI_AUTOLINK.matchAt(text, start)
    if (uri != null) return uri.value.length
    val email = EMAIL_AUTOLINK.matchAt(text, start)
    if (email != null) return email.value.length
    return 0
  }

  private fun isNameStart(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z'

  private fun isNameChar(c: Char): Boolean = isNameStart(c) || c in '0'..'9' || c == '-' || c == ':'

  /**
   * 解析从 [start]（必须是 `<`）开始的开始/结束标签。以下情况返回 null，由调用方按普通文本处理：
   * 不是合法标签名、在长度上限内找不到未加引号的 `>`。
   */
  private fun parseTagAt(text: String, start: Int): HtmlTag? {
    val length = text.length
    if (start < 0 || start >= length || text[start] != '<') return null
    var i = start + 1
    if (i >= length) return null
    var closing = false
    if (text[i] == '/') {
      closing = true
      i++
    }
    if (i >= length || !isNameStart(text[i])) return null
    val nameStart = i
    while (i < length && isNameChar(text[i])) i++
    val name = text.substring(nameStart, i).lowercase(Locale.ROOT)
    if (name.length > 64) return null
    val limit = minOf(length, start + MAX_TAG_LENGTH)
    var j = i
    var quote = '\u0000'
    var end = -1
    while (j < limit) {
      val c = text[j]
      if (quote != '\u0000') {
        if (c == quote) quote = '\u0000'
      } else if (c == '"' || c == '\'') {
        quote = c
      } else if (c == '>') {
        end = j
        break
      }
      j++
    }
    if (end < 0) return null
    if (closing) return HtmlTag(name, true, false, emptyMap(), end + 1)
    val parsed = parseAttributes(text.substring(i, end))
    return HtmlTag(name, false, parsed.selfClosing, parsed.attrs, end + 1)
  }

  /**
   * 解析属性区（标签名之后、`>` 之前）。支持双引号、单引号与无引号值；引号未闭合时把剩余部分
   * 作为值收束，保证畸形属性不会导致崩溃或死循环。属性名统一小写、同名取第一个。
   */
  private fun parseAttributes(source: String): AttrParse {
    val attrs = LinkedHashMap<String, String>()
    var selfClosing = false
    val length = source.length
    var i = 0
    while (i < length) {
      var c = source[i]
      while (i < length && source[i].isWhitespace()) i++
      if (i >= length) break
      c = source[i]
      if (c == '/') {
        selfClosing = true
        i++
        continue
      }
      val nameStart = i
      while (i < length && !source[i].isWhitespace() && source[i] != '=' && source[i] != '/') i++
      val name = source.substring(nameStart, i).lowercase(Locale.ROOT)
      if (name.isEmpty()) {
        i++
        continue
      }
      while (i < length && source[i].isWhitespace()) i++
      var value = ""
      if (i < length && source[i] == '=') {
        i++
        while (i < length && source[i].isWhitespace()) i++
        if (i < length && (source[i] == '"' || source[i] == '\'')) {
          val q = source[i]
          i++
          val valueStart = i
          val close = source.indexOf(q, i)
          if (close < 0) {
            value = source.substring(valueStart)
            i = length
          } else {
            value = source.substring(valueStart, close)
            i = close + 1
          }
        } else {
          val valueStart = i
          while (i < length && !source[i].isWhitespace()) i++
          value = source.substring(valueStart, i)
        }
      }
      if (name !in attrs) attrs[name] = MarkdownHtmlEntities.decode(value)
    }
    return AttrParse(attrs, selfClosing)
  }

  private fun languageFromClass(className: String?): String? =
    className?.let { LANGUAGE_CLASS.find(it)?.groupValues?.get(1) }
}
