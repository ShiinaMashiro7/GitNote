package com.gitnote.app.data.translation

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.TranslationLanguages
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMarkdownTranslatorTest {

  private data class Call(val text: String, val source: String, val target: String)

  private class RecordingTranslator(
    val calls: MutableList<Call> = mutableListOf(),
    val failOn: String? = null,
    val transform: (String) -> String = { "译($it)" },
  ) {
    val translator =
      LocalMarkdownTranslator { text, source, target ->
        calls += Call(text, source, target)
        if (text == failOn) {
          AppResult.Failure(AppError.Validation("模拟翻译失败"))
        } else {
          AppResult.Success(transform(text))
        }
      }
  }

  private fun success(result: AppResult<String>): String =
    when (result) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> throw AssertionError("expected success but was ${result.error}")
    }

  @Test
  fun `markdown structure, code, links, html and images are preserved`() = runTest {
    val fake = RecordingTranslator()
    val input =
      """
      # Hello World

      Use `println("hi")` and [the docs](https://example.com/docs) or <https://example.com/a>.

      ```kotlin
      val x = "Hello"
      ```

      <div class="note">Hello <b>world</b></div>

      ![Alt Text](https://example.com/image.png)

      <!-- 多行注释
      不要翻译这里 -->
      """.trimIndent()

    val out = success(fake.translator.translate(input, TranslationLanguages.ZH_CN))

    assertTrue(out.contains("# 译(Hello World)"))
    assertTrue(out.contains("`println(\"hi\")`"))
    assertTrue(out.contains("[译(the docs)](https://example.com/docs)"))
    assertTrue(out.contains("<https://example.com/a>"))
    assertTrue(out.contains("```kotlin\nval x = \"Hello\"\n```"))
    assertTrue(out.contains("<div class=\"note\">译(Hello) <b>译(world)</b></div>"))
    assertTrue(out.contains("![Alt Text](https://example.com/image.png)"))
    assertTrue(out.contains("<!-- 多行注释\n不要翻译这里 -->"))
    assertTrue(fake.calls.isNotEmpty())
    assertTrue(fake.calls.all { it.source == "en" && it.target == "zh-CN" })
    val translatedInput = fake.calls.joinToString("\n") { it.text }
    assertFalse(translatedInput.contains("println"))
    assertFalse(translatedInput.contains("https://"))
    assertFalse(translatedInput.contains("val x"))
    assertFalse(translatedInput.contains("Alt Text"))
    assertFalse(translatedInput.contains("多行注释"))
  }

  @Test
  fun `headings, lists, tables and fenced code keep their markers`() = runTest {
    val fake = RecordingTranslator()
    val input =
      """
      ## Install

      - Download **the app** from [releases](https://example.com/releases)
      - [x] Run it

      | Name | Description |
      | --- | --- |
      | `foo` | Fast tool |

      ~~~bash
      echo "hi"
      ~~~

      ## Title ##
      """.trimIndent()

    val out = success(fake.translator.translate(input, TranslationLanguages.ZH_CN))

    assertTrue(out.contains("## 译(Install)"))
    assertTrue(
      out.contains("- 译(Download) **译(the app)** 译(from) [译(releases)](https://example.com/releases)"),
    )
    assertTrue(out.contains("- [x] 译(Run it)"))
    assertTrue(out.contains("| 译(Name) | 译(Description) |"))
    assertTrue(out.contains("| --- | --- |"))
    assertTrue(out.contains("| `foo` | 译(Fast tool) |"))
    assertTrue(out.contains("~~~bash\necho \"hi\"\n~~~"))
    assertTrue(out.contains("## 译(Title) ##"))
    assertFalse(fake.calls.any { it.text.contains("echo") || it.text.contains("foo") })
  }

  @Test
  fun `target-language text is left untouched and does not call the backend`() = runTest {
    val fake = RecordingTranslator()
    val chinese = "# 你好世界\n\n这是中文段落。\n"
    assertEquals(
      chinese,
      success(fake.translator.translate(chinese, TranslationLanguages.ZH_CN)),
    )
    val english = "# Hello World\n\nSimple paragraph.\n"
    assertEquals(
      english,
      success(fake.translator.translate(english, TranslationLanguages.EN)),
    )
    assertTrue(fake.calls.isEmpty())
  }

  @Test
  fun `chinese source is translated to english with target direction`() = runTest {
    val fake = RecordingTranslator(transform = { "EN($it)" })
    val out = success(fake.translator.translate("# 你好世界\n\n这是中文段落。", TranslationLanguages.EN))
    assertTrue(out.startsWith("# EN(你好世界)"))
    assertTrue(out.contains("EN(这是中文段落)。"))
    assertTrue(fake.calls.all { it.source == "zh-CN" && it.target == "en" })
  }

  @Test
  fun `indented code blocks are preserved while following text is translated`() = runTest {
    val fake = RecordingTranslator()
    val input = "Paragraph\n\n    val code = \"Hello\"\n    println(code)\n\nAfter Hello\n"
    val out = success(fake.translator.translate(input, TranslationLanguages.ZH_CN))
    assertTrue(out.contains("    val code = \"Hello\"\n    println(code)"))
    assertTrue(out.endsWith("译(After Hello)\n"))
    assertFalse(fake.calls.joinToString { it.text }.contains("println"))
  }

  @Test
  fun `backend failure is propagated`() = runTest {
    val fake = RecordingTranslator(failOn = "Hello")
    val result = fake.translator.translate("# Hello\n\nWorld", TranslationLanguages.ZH_CN)
    val failure = result as AppResult.Failure
    assertEquals("模拟翻译失败", (failure.error as AppError.Validation).reason)
  }

  @Test
  fun `unsupported target language fails clearly but other scripts alone are preserved`() = runTest {
    val fake = RecordingTranslator()
    val badTarget = fake.translator.translate("# Hello", "ja")
    assertTrue((badTarget as AppResult.Failure).error is AppError.Validation)
    assertTrue((badTarget.error as AppError.Validation).reason.contains("仅支持"))

    val japanese = "# こんにちは世界\n\nПривет, 世界"
    assertEquals(
      japanese,
      success(fake.translator.translate(japanese, TranslationLanguages.ZH_CN)),
    )
    assertTrue(fake.calls.isEmpty())
  }

  @Test
  fun `mixed paragraph translates only english when target is chinese`() = runTest {
    val fake = RecordingTranslator()
    val input = "你好 World，こんにちは Hello，Привет Code。\n\n한국어 Mixed text."
    val out = success(fake.translator.translate(input, TranslationLanguages.ZH_CN))
    assertEquals(
      "你好 译(World)，こんにちは 译(Hello)，Привет 译(Code)。\n\n한국어 译(Mixed text).",
      out,
    )
    assertEquals(
      listOf("World", "Hello", "Code", "Mixed text"),
      fake.calls.map { it.text },
    )
    assertTrue(fake.calls.all { it.source == "en" && it.target == "zh-CN" })
  }

  @Test
  fun `mixed paragraph translates only chinese when target is english`() = runTest {
    val fake = RecordingTranslator(transform = { "EN($it)" })
    val input = "こんにちは世界 Hello 你好，世界！ 한국어 中文"
    val out = success(fake.translator.translate(input, TranslationLanguages.EN))
    // 「こんにちは世界」和「한국어」含假名/谚文，整词保留；英文原样保留；纯中文片段被翻译。
    assertEquals(
      "こんにちは世界 Hello EN(你好，世界)！ 한국어 EN(中文)",
      out,
    )
    assertEquals(listOf("你好，世界", "中文"), fake.calls.map { it.text })
    assertTrue(fake.calls.all { it.source == "zh-CN" && it.target == "en" })
  }

  @Test
  fun `long text is split into bounded chunks before calling the backend`() = runTest {
    val calls = mutableListOf<Call>()
    val translator =
      LocalMarkdownTranslator { text, source, target ->
        calls += Call(text, source, target)
        AppResult.Success("中")
      }
    val words = (1..500).joinToString(" ") { "word$it" }
    val result = translator.translate(words, TranslationLanguages.ZH_CN)
    assertTrue(result is AppResult.Success)
    assertTrue(calls.size > 1)
    assertTrue(calls.all { it.text.length <= 1500 })
    val value = (result as AppResult.Success).value
    assertEquals(calls.size, value.count { it == '中' })
    assertTrue(value.endsWith("500"))
  }

  @Test
  fun `unsupported options and empty output are rejected`() = runTest {
    val empty = RecordingTranslator(transform = { "   " })
    val emptyResult = empty.translator.translate("# Hello", TranslationLanguages.ZH_CN)
    val emptyFailure = emptyResult as AppResult.Failure
    assertTrue((emptyFailure.error as AppError.Validation).reason.contains("为空"))

    val invalid = empty.translator.translate("# Hello", "fr")
    assertTrue(invalid is AppResult.Failure)
  }
}
