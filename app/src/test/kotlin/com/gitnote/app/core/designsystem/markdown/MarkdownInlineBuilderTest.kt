package com.gitnote.app.core.designsystem.markdown

import com.gitnote.app.core.common.ReadmeMedia
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯 JVM 单测：MarkdownInlineBuilder 在给定 [MarkdownRenderContext.baseUrl] 时把图片相对地址
 * 解析为绝对 https 地址；baseUrl 为 null 时回退 alt，保持原行为。
 */
class MarkdownInlineBuilderTest {
  private val base = ReadmeMedia.imageBaseUrl("acme", "demo", "main")

  private fun build(markdown: String, baseUrl: String?): MarkdownInlineResult {
    val root = GitNoteMarkdownParser.parse(MarkdownHtmlPreprocessor.toMarkdown(markdown))
    var paragraph: Node? = root.firstChild
    while (paragraph != null && paragraph !is Paragraph) paragraph = paragraph.next
    val context = MarkdownRenderContext(openLink = { }, imageLoader = null, baseUrl = baseUrl)
    return MarkdownInlineBuilder.build(paragraph!!, context, allowInlineImages = true)
  }

  @Test
  fun markdownImageRelativeUrlIsResolvedWithBaseUrl() {
    val result = build("Text ![Logo](media/logo.svg) more", base)
    assertEquals(1, result.images.size)
    assertEquals(base + "media/logo.svg", result.images.single().url)
    assertEquals("Logo", result.images.single().alt)
  }

  @Test
  fun htmlImageRelativeUrlIsResolvedWithBaseUrl() {
    val result = build("""Text <img src="media/logo.svg" alt="Logo"> more""", base)
    assertEquals(1, result.images.size)
    assertEquals(base + "media/logo.svg", result.images.single().url)
    assertEquals("Logo", result.images.single().alt)
  }

  @Test
  fun protocolRelativeImageBecomesHttpsWithBaseUrl() {
    val result = build("![Badge](//cdn.example.com/badge.svg)", base)
    assertEquals("https://cdn.example.com/badge.svg", result.images.single().url)
  }

  @Test
  fun relativeImageFallsBackToAltWithoutBaseUrl() {
    val result = build("Text ![Logo](media/logo.svg) more", null)
    assertTrue(result.images.isEmpty())
    assertEquals("Text Logo more", result.text.text)
  }

  @Test
  fun unsafeSchemeFallsBackToAltEvenWithBaseUrl() {
    val result = build("Text ![Bad](http://cdn.example.com/a.png) more", base)
    assertTrue(result.images.isEmpty())
    assertEquals("Text Bad more", result.text.text)

    val js = build("Text ![Js](javascript:alert(1)) more", base)
    assertTrue(js.images.isEmpty())
    assertTrue(js.text.text.contains("Js"))
  }

  @Test
  fun absoluteHttpsImageStillLoadsWithAndWithoutBaseUrl() {
    for (baseUrl in listOf(base, null)) {
      val result = build("![Ok](https://cdn.example.com/a.png)", baseUrl)
      assertEquals("https://cdn.example.com/a.png", result.images.single().url)
    }
  }
}
