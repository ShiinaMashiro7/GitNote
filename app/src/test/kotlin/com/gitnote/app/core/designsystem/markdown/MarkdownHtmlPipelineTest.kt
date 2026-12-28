package com.gitnote.app.core.designsystem.markdown

import com.gitnote.app.core.common.ReadmeMedia
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯 JVM 单测：HTML 预处理后交给现有 CommonMark 解析器的端到端 AST 结果。 */
class MarkdownHtmlPipelineTest {
  private val base = ReadmeMedia.imageBaseUrl("acme", "demo", "main")

  private fun parse(markdown: String): Node =
    GitNoteMarkdownParser.parse(MarkdownHtmlPreprocessor.toMarkdown(markdown))

  private fun allNodes(root: Node): List<Node> {
    val out = mutableListOf<Node>()
    fun walk(node: Node) {
      var child = node.firstChild
      while (child != null) {
        out += child
        walk(child)
        child = child.next
      }
    }
    walk(root)
    return out
  }

  @Test
  fun commonReadmeHtmlLeavesNoHtmlNodesForRenderer() {
    val input =
      """
      <div align="center">
        <picture>
          <source media="(prefers-color-scheme: dark)" srcset="media/logo_dark.svg">
          <img width="500" height="350" src="media/logo.svg" alt="Awesome">
        </picture>
        <h1>Awesome</h1>
        <p>Lists of interesting topics</p>
        <p><a href="https://awesome.re"><img alt="Awesome" src="https://awesome.re/badge.svg"></a></p>
      </div>

      <details>
        <summary>More</summary>
        Hidden body with <b>bold</b> and <code>code</code>.
      </details>

      <table>
        <tr><th>Name</th><th>Value</th></tr>
        <tr><td>a</td><td>b</td></tr>
      </table>
      """.trimIndent()
    val nodes = allNodes(parse(input))
    val html = nodes.filter { it is HtmlBlock || it is HtmlInline }
    assertTrue("unexpected raw HTML nodes: $html", html.isEmpty())
    val plain = MarkdownText.plainText(parse(input))
    for (tag in listOf("<div", "<picture", "<source", "<img", "<h1", "<summary", "<table", "<a ")) {
      assertTrue("raw tag in plain text: $tag", !plain.contains(tag))
    }
    assertTrue(plain.contains("Awesome"))
    assertTrue(plain.contains("Lists of interesting topics"))
    assertTrue(plain.contains("Hidden body with bold and code."))
    assertTrue(plain.contains("Name"))
  }

  @Test
  fun awesomeRealHeaderPlainTextHasNoVisibleBackslashOrRawTags() {
    val root = GitNoteMarkdownParser.parse(MarkdownHtmlPreprocessor.toMarkdown(awesomeRealHeader))
    val plain = MarkdownText.plainText(root)
    assertTrue("plainText should start with the image alt text: ${plain.take(40)}", plain.trimStart().startsWith("Awesome"))
    assertTrue("leading backslash leaked into plainText: ${plain.take(160)}", !plain.take(160).contains('\\'))
    assertTrue(plain.contains("Check out my macOS app"))
    assertTrue(plain.contains("Supercharge"))
    assertTrue(plain.contains("Elevate your Mac experience"))
    assertTrue(plain.contains("Fast remote container builds and GitHub Actions runners."))
    assertTrue(plain.contains("Contents"))
    for (tag in listOf("<div", "<picture", "<source", "<img", "<h2", "<p", "<br", "<hr", "<sub", "<sup")) {
      assertTrue("raw tag in plainText: $tag", !plain.contains(tag))
    }
    assertTrue(allNodes(root).none { it is HtmlBlock || it is HtmlInline })
  }

  @Test
  fun imagesFromHtmlAndMarkdownResolveAgainstBaseUrl() {
    val input =
      """
      <img src="media/logo.svg" alt="Logo">

      <p align="center"><img src="./docs/shot.png" alt="Shot"></p>

      ![Md](docs/md.png)

      Text <img src="https://cdn.example.com/inline.png" alt="Inline"> more
      """.trimIndent()
    val images = allNodes(parse(input)).filterIsInstance<Image>()
    assertEquals(
      listOf("media/logo.svg", "./docs/shot.png", "docs/md.png", "https://cdn.example.com/inline.png"),
      images.map { it.destination },
    )
    assertEquals(
      listOf(
        base + "media/logo.svg",
        base + "docs/shot.png",
        base + "docs/md.png",
        "https://cdn.example.com/inline.png",
      ),
      images.map { MarkdownUrlPolicy.resolveImageUrl(it.destination, base) },
    )
    // 不传 baseUrl 时相对图片仍返回 null（渲染层回退 alt），绝对 https 不受影响。
    assertEquals(listOf(null, null, null, "https://cdn.example.com/inline.png"), images.map { MarkdownUrlPolicy.resolveImageUrl(it.destination, null) })
  }

  @Test
  fun unsafeHtmlLinksAreNotTurnedIntoMarkdownLinks() {
    val root = parse("""<a href="javascript:alert(1)">bad</a> and <a href="https://ok.test/x">ok</a>""")
    val links = allNodes(root).filterIsInstance<Link>()
    assertEquals(listOf("https://ok.test/x"), links.map { it.destination })
    assertEquals("bad and ok", MarkdownText.plainText(root))
    // 经由预处理后的 Markdown 里不应出现 javascript: 目的地。
    assertTrue(!MarkdownHtmlPreprocessor.toMarkdown("""<a href="javascript:alert(1)">bad</a>""").contains("javascript:"))
  }

  @Test
  fun markdownImagesKeepBadgeHeuristicsOnResolvedHttpsUrl() {
    val root = parse("""<p align="center"><a href="https://github.com/o/r"><img alt="Build" src="https://img.shields.io/badge/build-passing-green"></a></p>""")
    val paragraphs = allNodes(root).filterIsInstance<Paragraph>()
    assertEquals(1, paragraphs.size)
    val refs = MarkdownText.inlineImageItems(paragraphs.first())
    assertEquals(1, refs?.size)
    val ref = refs!!.first()
    val resolved = MarkdownUrlPolicy.resolveImageUrl(ref.url, base)
    assertEquals("https://img.shields.io/badge/build-passing-green", resolved)
    assertEquals("https://github.com/o/r", ref.linkUrl)
    assertTrue(MarkdownText.isBadgeLikeImage(resolved, ref.alt))
  }
}
