package com.gitnote.app.data.translation

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.TranslationLanguages

/**
 * 本地（NMT）Markdown 翻译器：只把“需要翻译的自然语言文本片段”交给 [translateText]，
 * 其余 Markdown/HTML 结构、行内代码、链接地址、图片、代码围栏、表格分隔线等全部原样保留。
 *
 * 不把整段 Markdown 交给 NMT，也不依赖 `⟦GN:n⟧` 占位符（NMT 可能改写/翻译特殊符号）；
 * 而是通过词法切分把非文本结构当作屏障，逐段翻译后按原顺序拼回。
 *
 * 支持范围：Markdown README 章节块、英文 ↔ 简体中文。代码/注释/原始 HTML 块不翻译；
 * 链接文字、标题、列表项、表格单元格和常见行内强调中的文字会翻译。段落混有其他语言
 * （日文假名、韩文、俄语等）时不会忽略整段，只翻译其中目标源语言的片段并保留其他文字。
 */
internal class LocalMarkdownTranslator(
  private val translateText: suspend (text: String, sourceLanguage: String, targetLanguage: String) -> AppResult<String>,
) {

  suspend fun translate(markdown: String, targetLanguage: String): AppResult<String> {
    if (markdown.isEmpty()) return AppResult.Success(markdown)
    if (!TranslationLanguages.isSupported(targetLanguage)) {
      return AppResult.Failure(AppError.Validation("本地翻译目前仅支持简体中文与英文"))
    }
    val target = TranslationLanguages.normalize(targetLanguage)
    return translateMarkdown(markdown, target)
  }

  private suspend fun translateMarkdown(markdown: String, target: String): AppResult<String> {
    val lines = markdown.split("\n")
    val out = ArrayList<String>(lines.size)
    var fenceChar: Char? = null
    var fenceLength = 0
    var inComment = false
    var verbatimTag: String? = null
    var inIndentedCode = false
    var previousBlank = true

    for (line in lines) {
      if (fenceChar != null) {
        out += line
        val closing = FENCE_PATTERN.find(line)
        if (
          closing != null &&
            closing.groupValues[1][0] == fenceChar &&
            closing.groupValues[1].length >= fenceLength &&
            closing.groupValues[2].isBlank()
        ) {
          fenceChar = null
          fenceLength = 0
        }
        previousBlank = line.isBlank()
        continue
      }
      if (inComment) {
        out += line
        if (line.contains("-->")) inComment = false
        previousBlank = line.isBlank()
        continue
      }
      if (verbatimTag != null) {
        out += line
        if (line.contains("</$verbatimTag", ignoreCase = true)) verbatimTag = null
        previousBlank = line.isBlank()
        continue
      }
      if (inIndentedCode) {
        if (line.isBlank()) {
          out += line
          previousBlank = true
          continue
        }
        if (line.startsWith("    ") || line.startsWith("\t")) {
          out += line
          previousBlank = false
          continue
        }
        inIndentedCode = false
      }

      val fence = FENCE_PATTERN.find(line)
      if (fence != null) {
        val run = fence.groupValues[1]
        val info = fence.groupValues[2]
        // CommonMark：反引号围栏的 info string 不能再包含反引号（如 ```foo``` 是行内代码）。
        if (!(run[0] == '`' && info.contains('`'))) {
          fenceChar = run[0]
          fenceLength = run.length
          out += line
          previousBlank = false
          continue
        }
      }

      val startsIndentedCode = (line.startsWith("    ") || line.startsWith("\t")) && line.isNotBlank()
      if (startsIndentedCode && previousBlank && !looksLikeListItem(line)) {
        inIndentedCode = true
        out += line
        previousBlank = false
        continue
      }

      val commentStart = line.indexOf("<!--")
      if (commentStart >= 0) {
        if (line.indexOf("-->", commentStart + 4) < 0) inComment = true
        out += line
        previousBlank = line.isBlank()
        continue
      }

      val verbatim = VERBATIM_OPEN_REGEX.find(line)
      if (verbatim != null) {
        val tag = verbatim.groupValues[1].lowercase()
        if (!line.contains("</$tag", ignoreCase = true)) verbatimTag = tag
        out += line
        previousBlank = false
        continue
      }

      when (val translated = translateLine(line, target)) {
        is AppResult.Failure -> return translated
        is AppResult.Success -> out += translated.value
      }
      previousBlank = line.isBlank()
    }
    return AppResult.Success(out.joinToString("\n"))
  }

  private fun looksLikeListItem(line: String): Boolean =
    LIST_MARKER_REGEX.containsMatchIn(line.trimStart())

  private suspend fun translateLine(line: String, target: String): AppResult<String> {
    if (line.isBlank()) return AppResult.Success(line)
    val prefixMatch = LINE_PREFIX_REGEX.find(line)
    val prefix = prefixMatch?.groupValues?.get(0).orEmpty()
    val isHeading = prefixMatch?.groupValues?.get(2).orEmpty().isNotEmpty()
    var rest = line.substring(prefix.length)
    if (rest.isBlank()) return AppResult.Success(line)
    if (isTableSeparator(rest) || isHorizontalRule(rest)) return AppResult.Success(line)

    var closingHashes = ""
    if (isHeading) {
      val close = TRAILING_HASHES_REGEX.find(rest)
      if (close != null) {
        closingHashes = close.value
        rest = rest.substring(0, close.range.first)
      }
    }
    if (rest.isBlank()) return AppResult.Success(line)

    return when (val translated = translateInline(rest, target)) {
      is AppResult.Failure -> translated
      is AppResult.Success -> AppResult.Success(prefix + translated.value + closingHashes)
    }
  }

  private suspend fun translateInline(text: String, target: String): AppResult<String> {
    val tokens = tokenize(text)
    val out = StringBuilder(text.length + 16)
    for (token in tokens) {
      if (!token.translate) {
        out.append(token.text)
        continue
      }
      when (val translated = translateTextRun(token.text, target)) {
        is AppResult.Failure -> return translated
        is AppResult.Success -> out.append(translated.value)
      }
    }
    return AppResult.Success(out.toString())
  }

  private suspend fun translateTextRun(text: String, target: String): AppResult<String> {
    var start = 0
    while (start < text.length && text[start].isWhitespace()) start++
    var end = text.length
    while (end > start && text[end - 1].isWhitespace()) end--
    if (start >= end) return AppResult.Success(text)
    val core = text.substring(start, end)
    val leading = text.substring(0, start)
    val trailing = text.substring(end)

    val translated =
      if (target == TranslationLanguages.ZH_CN) {
        translateScriptRuns(
          text = core,
          eligibleScript = Character.UnicodeScript.LATIN,
          sourceLanguage = TranslationLanguages.EN,
          targetLanguage = target,
        )
      } else {
        // 目标英文时只处理中文（汉字）。日文假名/韩文谚文等与汉字混排的片段视为非纯中文，
        // 整段保留，避免把「こんにちは世界」中的汉字拆出来当中文翻译。
        translateChineseRuns(core, target)
      }
    return when (translated) {
      is AppResult.Failure -> translated
      is AppResult.Success -> AppResult.Success(leading + translated.value + trailing)
    }
  }

  /**
   * 只把 [eligibleScript] 的字母间隔（含中间的空白、数字、标点）作为可翻译片段，其他文字脚本的
   * 字母是屏障，原样保留。例如目标中文时，日语/韩语/俄语与英文混排的段落只翻译英文片段；
   * 目标英文时，中文与英文混排的段落只翻译中文片段。片段两端的空白和标点留在片段外，
   * 不会交给 NMT。
   */
  private suspend fun translateScriptRuns(
    text: String,
    eligibleScript: Character.UnicodeScript,
    sourceLanguage: String,
    targetLanguage: String,
  ): AppResult<String> {
    val out = StringBuilder(text.length + 16)
    val n = text.length
    var i = 0
    while (i < n) {
      if (scriptOf(text[i]) != eligibleScript) {
        out.append(text[i])
        i++
        continue
      }
      val start = i
      var lastEligible = i
      var j = i + 1
      while (j < n) {
        val script = scriptOf(text[j])
        if (script == eligibleScript) {
          lastEligible = j
          j++
        } else if (isBlockingLetter(text[j], eligibleScript)) {
          break
        } else {
          // 空白、标点、数字等中性字符先向前看；若在遇到屏障前还有可翻译字母，则保留在片段中。
          j++
        }
      }
      val island = text.substring(start, lastEligible + 1)
      when (val translated = translateLongText(island, sourceLanguage, targetLanguage)) {
        is AppResult.Failure -> return translated
        is AppResult.Success -> out.append(translated.value)
      }
      i = lastEligible + 1
    }
    return AppResult.Success(out.toString())
  }

  private suspend fun translateChineseRuns(text: String, target: String): AppResult<String> {
    val out = StringBuilder(text.length + 16)
    val n = text.length
    var i = 0
    while (i < n) {
      if (text[i].isWhitespace()) {
        out.append(text[i])
        i++
        continue
      }
      val start = i
      while (i < n && !text[i].isWhitespace()) i++
      val segment = text.substring(start, i)
      // 以空白分隔的词内出现假名、谚文、西里尔等第三种文字时，保留该词中的全部汉字。
      if (containsOtherScriptLetter(segment)) {
        out.append(segment)
      } else {
        when (
          val translated =
            translateScriptRuns(
              text = segment,
              eligibleScript = Character.UnicodeScript.HAN,
              sourceLanguage = TranslationLanguages.ZH_CN,
              targetLanguage = target,
            )
        ) {
          is AppResult.Failure -> return translated
          is AppResult.Success -> out.append(translated.value)
        }
      }
    }
    return AppResult.Success(out.toString())
  }

  private fun containsOtherScriptLetter(text: String): Boolean =
    text.any { ch ->
      if (!ch.isLetter()) {
        false
      } else {
        val script = scriptOf(ch)
        script != Character.UnicodeScript.HAN && script != Character.UnicodeScript.LATIN
      }
    }

  private fun isBlockingLetter(ch: Char, eligibleScript: Character.UnicodeScript): Boolean =
    ch.isLetter() && scriptOf(ch) != eligibleScript

  private fun scriptOf(ch: Char): Character.UnicodeScript = Character.UnicodeScript.of(ch.code)

  private suspend fun translateLongText(text: String, source: String, target: String): AppResult<String> {
    val chunks = splitForTranslation(text)
    val translatedParts = ArrayList<String>(chunks.size)
    for (chunk in chunks) {
      val core = chunk.trim()
      if (core.isEmpty()) continue
      when (val translated = translateText(core, source, target)) {
        is AppResult.Failure -> return translated
        is AppResult.Success -> {
          val value = translated.value.trim()
          if (value.isEmpty()) {
            return AppResult.Failure(AppError.Validation("本地翻译返回内容为空"))
          }
          translatedParts += value
        }
      }
    }
    val separator = if (target == TranslationLanguages.ZH_CN) "" else " "
    return AppResult.Success(translatedParts.joinToString(separator))
  }

  private fun splitForTranslation(text: String, maxChars: Int = MAX_CHUNK_CHARS): List<String> {
    if (text.length <= maxChars) return listOf(text)
    val chunks = ArrayList<String>()
    var start = 0
    while (start < text.length) {
      var end = minOf(start + maxChars, text.length)
      if (end < text.length) {
        val earliest = start + maxChars / 2
        var cut = -1
        for (i in end downTo earliest + 1) {
          val ch = text[i - 1]
          if (ch.isWhitespace() || ch in SENTENCE_ENDS) {
            cut = i
            break
          }
        }
        if (cut > start) end = cut
      }
      val chunk = text.substring(start, end)
      if (chunk.isNotBlank()) chunks += chunk
      start = end
    }
    return chunks
  }

  private fun tokenize(text: String): List<InlineToken> {
    val tokens = ArrayList<InlineToken>()
    val n = text.length
    var i = 0
    var textStart = 0

    fun flush(end: Int) {
      if (end > textStart) tokens += InlineToken(text.substring(textStart, end), translate = true)
    }

    fun barrier(endExclusive: Int) {
      if (endExclusive <= i) return
      flush(i)
      tokens += InlineToken(text.substring(i, endExclusive), translate = false)
      i = endExclusive
      textStart = i
    }

    while (i < n) {
      val ch = text[i]
      if (ch == '!' && i + 1 < n && text[i + 1] == '[') {
        val end = imageEnd(text, i)
        if (end > i) {
          barrier(end)
          continue
        }
      }
      if (ch == '`') {
        var run = 1
        while (i + run < n && text[i + run] == '`') run++
        val close = findBacktickRun(text, i + run, run)
        if (close >= 0) {
          barrier(close + run)
        } else {
          barrier(i + run)
        }
        continue
      }
      if (ch == ']' && i + 1 < n) {
        if (text[i + 1] == '(') {
          val end = findClosingParen(text, i + 1)
          if (end > i) {
            barrier(end + 1)
            continue
          }
        } else if (text[i + 1] == '[') {
          val end = text.indexOf(']', i + 2)
          if (end > i) {
            barrier(end + 1)
            continue
          }
        }
      }
      if (ch == '[' || ch == ']') {
        barrier(i + 1)
        continue
      }
      if (ch == '<') {
        val end = tagOrAutolinkEnd(text, i)
        if (end > i) {
          barrier(end)
          continue
        }
      }
      if (ch == '&') {
        val entity = ENTITY_REGEX.matchAt(text, i)
        if (entity != null) {
          barrier(i + entity.value.length)
          continue
        }
      }
      if ((ch == 'h' || ch == 'H' || ch == 'w' || ch == 'W') && (i == 0 || !text[i - 1].isLetterOrDigit())) {
        val url = URL_REGEX.matchAt(text, i)
        if (url != null) {
          barrier(i + url.value.length)
          continue
        }
      }
      if (ch == '⟦') {
        val placeholder = PLACEHOLDER_REGEX.matchAt(text, i)
        if (placeholder != null) {
          barrier(i + placeholder.value.length)
          continue
        }
      }
      if (ch == '\\' && i + 1 < n) {
        barrier(i + 2)
        continue
      }
      if (ch == '|') {
        barrier(i + 1)
        continue
      }
      if (ch == '*' || ch == '~') {
        barrier(i + 1)
        continue
      }
      if (ch == '_') {
        val prevIsAlnum = i > 0 && text[i - 1].isLetterOrDigit()
        val nextIsAlnum = i + 1 < n && text[i + 1].isLetterOrDigit()
        if (!(prevIsAlnum && nextIsAlnum)) {
          barrier(i + 1)
          continue
        }
      }
      i++
    }
    flush(n)
    return tokens
  }

  private data class InlineToken(val text: String, val translate: Boolean)

  /** 返回从 `![` 开始的完整图片末尾（exclusive）；不是图片则返回 -1。 */
  private fun imageEnd(text: String, start: Int): Int {
    val target = text.indexOf("](", start + 2)
    val reference = text.indexOf("][", start + 2)
    val linkStart =
      when {
        target >= 0 && reference >= 0 -> minOf(target, reference)
        target >= 0 -> target
        else -> reference
      }
    if (linkStart < 0) return -1
    return if (text[linkStart + 1] == '(') {
      val close = findClosingParen(text, linkStart + 1)
      if (close >= 0) close + 1 else -1
    } else {
      val close = text.indexOf(']', linkStart + 2)
      if (close >= 0) close + 1 else -1
    }
  }

  private fun findClosingParen(text: String, openIndex: Int): Int {
    var depth = 0
    for (i in openIndex until text.length) {
      when (text[i]) {
        '(' -> depth++
        ')' -> {
          depth--
          if (depth == 0) return i
        }
      }
    }
    return -1
  }

  private fun findBacktickRun(text: String, from: Int, run: Int): Int {
    var i = from
    while (i < text.length) {
      if (text[i] != '`') {
        i++
        continue
      }
      var count = 1
      while (i + count < text.length && text[i + count] == '`') count++
      if (count == run) return i
      i += count
    }
    return -1
  }

  /** `<...>`：自动链接、邮箱或 HTML 标签整体作为屏障；普通比较符 `<` 不处理。 */
  private fun tagOrAutolinkEnd(text: String, start: Int): Int {
    if (start + 1 >= text.length) return -1
    val next = text[start + 1]
    if (next == '/' || next == '!' || next == '?') {
      val close = text.indexOf('>', start + 1)
      return if (close >= 0) close + 1 else -1
    }
    if (next.isLetter()) {
      val close = text.indexOf('>', start + 1)
      return if (close >= 0) close + 1 else -1
    }
    return -1
  }

  private fun isTableSeparator(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || '-' !in trimmed || '|' !in trimmed) return false
    return trimmed.all { it == '|' || it == '-' || it == ':' || it.isWhitespace() }
  }

  private fun isHorizontalRule(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.length < 3) return false
    if (!trimmed.all { it == '*' || it == '-' || it == '_' || it.isWhitespace() }) return false
    return trimmed.count { it == '*' || it == '-' || it == '_' } >= 3
  }

  private companion object {
    const val MAX_CHUNK_CHARS: Int = 1_500
    val SENTENCE_ENDS: Set<Char> = setOf('.', '!', '?', '。', '！', '？', ';', '；')

    val FENCE_PATTERN = Regex("^ {0,3}(`{3,}|~{3,})(.*)$")
    val VERBATIM_OPEN_REGEX = Regex("(?i)<(pre|code|script|style|svg|textarea|plaintext)(?:\\s|>|$)")
    val LINE_PREFIX_REGEX =
      Regex("^(\\s*(?:>\\s?)*)(?:(#{1,6}\\s+)|((?:[-+*]|\\d{1,9}[.)])\\s+(?:\\[[ xX]\\]\\s+)?))?")
    val LIST_MARKER_REGEX = Regex("^(?:[-+*]|\\d{1,9}[.)])\\s+")
    val TRAILING_HASHES_REGEX = Regex("(\\s+#{1,6}\\s*)$")
    val ENTITY_REGEX = Regex("&(?:#\\d+|#x[0-9A-Fa-f]+|[A-Za-z][A-Za-z0-9]+);")
    val PLACEHOLDER_REGEX = Regex("⟦GN:\\d+⟧")
    val URL_REGEX = Regex("(?i)(?:https?://|ftp://|www\\.)[^\\s<>()\\[\\]]+")
  }
}
