package com.gitnote.app.data.repository

/**
 * README 翻译保护：在发送给模型前，把代码、命令、链接地址等不应翻译的内容替换成占位符，
 * 回复后校验所有占位符仍存在并还原。任何占位符被改写/丢失都使本次译文无效（不写缓存）。
 */
class TranslationGuard private constructor(
  val protectedText: String,
  private val replacements: Map<String, String>,
) {
  /**
   * 还原占位符；若缺失任一占位符或存在未定义的占位符标记，返回 null。
   * 允许模型在占位符周围添加空白，但占位符本身必须原样保留。
   */
  fun restore(translated: String): String? {
    if (replacements.isEmpty()) {
      return if (PLACEHOLDER_REGEX.containsMatchIn(translated)) null else translated
    }
    for (token in replacements.keys) {
      if (!translated.contains(token)) return null
    }
    var result = translated
    for ((token, original) in replacements) {
      result = result.replace(token, original)
    }
    // 不允许残留任何未识别的 GN 占位符，防止模型编造。
    if (PLACEHOLDER_REGEX.containsMatchIn(result)) return null
    return result
  }

  companion object {
    private val PLACEHOLDER_REGEX = Regex("""⟦GN:[^⟧]*⟧""")
    private val FENCED_CODE = Regex("""(?m)^(?:[ \t]{0,3})(`{3,}|~{3,})[^\n]*\n[\s\S]*?^(?:[ \t]{0,3})\1[ \t]*$""")
    private val INLINE_CODE = Regex("""`+[^`\n]+`+""")
    private val HTTP_URL = Regex("""https?://[^\s<>()\[\]]+""")
    private val LINK_DESTINATION = Regex("""\]\(([^)\s]+)(?:\s+"[^"]*")?\)""")

    /**
     * 保护 README 中的围栏代码块、行内代码与链接 URL。其余文本原样保留。
     * 输入应在 80,000 字符以内；占位符约 12 字符，数量极端多时仍能保持总长度可控。
     */
    fun protect(readme: String): TranslationGuard {
      val replacements = LinkedHashMap<String, String>()
      var counter = 0
      fun tokenFor(original: String): String {
        val token = "⟦GN:${counter++}⟧"
        replacements[token] = original
        return token
      }

      // 1) 围栏代码块整体保护（含 ``` 与内容）。
      var text = FENCED_CODE.replace(readme) { m -> tokenFor(m.value) }
      // 2) 行内代码整体保护。
      text = INLINE_CODE.replace(text) { m ->
        val value = m.value
        if (value.startsWith("⟦GN:")) value else tokenFor(value)
      }
      // 3) Markdown 链接/图片地址保护（alt 文本仍可翻译，URL 不变）。
      text = LINK_DESTINATION.replace(text) { m ->
        val destination = m.groupValues[1]
        if (destination.startsWith("⟦GN:")) m.value
        else "](" + tokenFor(destination) + ")"
      }
      // 4) 裸露的 http(s) 链接保护。
      text = HTTP_URL.replace(text) { m ->
        val url = m.value
        if (url.startsWith("⟦GN:")) url else tokenFor(url)
      }
      return TranslationGuard(protectedText = text, replacements = replacements)
    }
  }
}
