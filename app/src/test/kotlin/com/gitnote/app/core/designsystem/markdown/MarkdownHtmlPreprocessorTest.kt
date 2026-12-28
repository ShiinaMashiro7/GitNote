package com.gitnote.app.core.designsystem.markdown

import com.gitnote.app.core.common.ReadmeMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯 JVM 单测：HTML → Markdown 预处理器（不依赖 Android / Compose / CommonMark）。 */
class MarkdownHtmlPreprocessorTest {
  /** 去除首尾空白并把块之间 3 个以上的连续换行归一为 1 个空行（CommonMark 语义等价）。 */
  private fun md(input: String): String =
    MarkdownHtmlPreprocessor.toMarkdown(input).trim().replace(Regex("\\n{3,}"), "\n\n")

  // ---- 块级容器与标题 ----

  @Test
  fun paragraphsDivCenterAndAlignAreNormalized() {
    assertEquals("Hello **world**", md("""<p align="center">Hello <b>world</b></p>"""))
    assertEquals("# Title\n\nPara", md("""<div align="center"><h1>Title</h1><p>Para</p></div>"""))
    assertEquals("A\n\nB", md("<center>A</center><div>B</div>"))
    assertEquals("Plain text", md("""<p style="color:red">Plain text</p>"""))
  }

  @Test
  fun headingsOneThroughSix() {
    val input = "<h1>H1</h1><h2>H2</h2><h3>H3</h3><h4>H4</h4><h5>H5</h5><h6>H6</h6>"
    assertEquals("# H1\n\n## H2\n\n### H3\n\n#### H4\n\n##### H5\n\n###### H6", md(input))
  }

  @Test
  fun headingKeepsInnerInlineMarkdownAndFlattensBreaks() {
    assertEquals("## Hello *there* next", md("<h2>Hello <em>there</em><br>next</h2>"))
  }

  // ---- 链接与图片 ----

  @Test
  fun anchorsBecomeMarkdownLinks() {
    assertEquals(
      "[link](<https://example.com/a(b)>).",
      md("""<a href="https://example.com/a(b)">link</a>."""),
    )
    assertEquals("[x](<https://example.com>)", md("""<a href="  https://example.com ">x</a>"""))
    assertEquals("[mail](<mailto:a@b.com>)", md("""<a href="mailto:a@b.com">mail</a>"""))
  }

  @Test
  fun unsafeOrRelativeHrefsFallBackToPlainText() {
    assertEquals("x", md("""<a href="javascript:alert(1)">x</a>"""))
    assertEquals("Jump", md("""<a href="#section">Jump</a>"""))
    assertEquals("repo", md("""<a href="docs/repo.md">repo</a>"""))
    assertEquals("text", md("""<a name="anchor"></a>text"""))
  }

  @Test
  fun linkLabelEscapesOnlyUnbalancedClosingBrackets() {
    assertEquals("[a\\]b](<https://x.test>)", md("""<a href="https://x.test">a]b</a>"""))
    assertEquals("[a [b] c](<https://x.test>)", md("""<a href="https://x.test">a [b] c</a>"""))
  }

  @Test
  fun imagesSupportQuotedSingleUnquotedAndMultilineAttributes() {
    assertEquals(
      "![Logo](<https://cdn.example.com/a.png>)",
      md("""<img src="https://cdn.example.com/a.png" alt="Logo">"""),
    )
    assertEquals(
      "![B](<//cdn.example.com/b.png>)",
      md("""<img src='//cdn.example.com/b.png' alt='B' />"""),
    )
    assertEquals(
      "![Awesome](<media/logo.svg>)",
      md("<img src=media/logo.svg alt=Awesome width=500>"),
    )
    assertEquals(
      "![My Image](<docs/my%20image.png>)",
      md(
        """
        <img
          src="docs/my image.png"
          alt="My Image"
        />
        """.trimIndent(),
      ),
    )
    assertEquals(
      "![a \\> b](<x.png>)",
      md("""<img alt="a > b" src="x.png">"""),
    )
  }

  @Test
  fun imagesWithRejectedSourcesFallBackToAlt() {
    assertEquals("Alt http", md("""<img src="http://example.com/a.png" alt="Alt http">"""))
    assertEquals("Data", md("""<img src="data:image/png;base64,AAAA" alt="Data">"""))
    assertEquals("JS", md("""<img src="javascript:alert(1)" alt="JS">"""))
    assertEquals("Encoded", md("""<img src="javascript&#58;alert(1)" alt="Encoded">"""))
    assertEquals("No src", md("""<img alt="No src">"""))
    assertEquals("", md("""<img src="javascript:alert(1)">"""))
  }

  @Test
  fun anchorWrappingBlockContentInsideParagraphKeepsTheLink() {
    val input =
      """<p><sup>Special thanks to:</sup><br><a href="https://depot.dev"><div><picture>""" +
        """<source srcset="x"><img src="logo.svg" alt="Depot"></picture></div>""" +
        """<b>Fast builds</b></a></p>"""
    val out = md(input)
    assertTrue(out, out.contains("[![Depot](<logo.svg>) **Fast builds**](<https://depot.dev>)"))
    assertTrue(out.startsWith("Special thanks to:"))
  }

  @Test
  fun linkedImageBecomesLinkWrappingImage() {
    assertEquals(
      "[![Demo](<docs/demo.png>)](<https://example.com>)",
      md("""<a href="https://example.com"><img src="docs/demo.png" alt="Demo"></a>"""),
    )
  }

  @Test
  fun imageAltEscapesMarkdownPunctuation() {
    assertEquals(
      "![a\\]b\\*c](<x.png>)",
      md("""<img src="x.png" alt="a]b*c">"""),
    )
  }

  @Test
  fun pictureAndSourceAreHandledWithoutRawTags() {
    val input =
      """
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="media/logo_dark.svg">
        <img width="500" height="350" src="media/logo.svg" alt="Awesome">
      </picture>
      """.trimIndent()
    val out = md(input)
    assertEquals("![Awesome](<media/logo.svg>)", out)
    assertFalse(out.contains("<picture"))
    assertFalse(out.contains("<source"))
    assertFalse(out.contains("<img"))
  }

  // ---- 强调、删除线、行内代码 ----

  @Test
  fun emphasisAndStrikethroughMapToMarkdown() {
    val input =
      "<b>bold</b> <strong>strong</strong> <i>it</i> <em>em</em> " +
        "<del>del</del> <s>s</s> <strike>strike</strike>"
    assertEquals("**bold** **strong** *it* *em* ~~del~~ ~~s~~ ~~strike~~", md(input))
  }

  @Test
  fun emphasisPreservesSurroundingSpaces() {
    assertEquals("x **y** z", md("x<b> y </b>z"))
  }

  @Test
  fun brInsideBoldBecomesHardLineBreakInsideEmphasis() {
    assertEquals("**a\\\nb**", md("<b>a<br>b</b>"))
  }

  @Test
  fun brBecomesMarkdownHardLineBreak() {
    assertEquals("line1\\\nline2\\\nline3", md("line1<br>line2<br/>\nline3"))
    assertEquals("a\\\nb", md("<p>a<br>b</p>"))
  }

  @Test
  fun consecutiveBreaksProduceAtMostOneHardBreak() {
    assertEquals("text\\\nmore", md("text<br>more"))
    assertEquals("text\\\nmore", md("text<br><br>more"))
    assertEquals("text\\\nmore", md("text<br>\n<br>\nmore"))
    assertEquals("text\\\nmore", md("text<br>  <br>more"))
    assertEquals("a\\\nb", md("<p>a<br><br>b</p>"))
  }

  @Test
  fun breaksAtLineStartOrBlockBoundariesAreSkipped() {
    // 行首 / 纯空白行：跳过，不产生仅含反斜杠的行。
    assertEquals("more", md("<br>more"))
    assertEquals("more", md("<br>\n<br>\nmore"))
    assertEquals("more", md("  <br>  <br>\nmore"))
    // 块结束后的 <br>。
    assertEquals("text\n\nmore", md("<p>text</p><br><p>more</p>"))
    // 图片段落之后的 <br>（含真实 README 中“图片行 + 换行 + 连续 <br>”的写法）。
    assertEquals(
      "![Logo](<logo.svg>)\n\nCheck out",
      md("""<p align="center"><img src="logo.svg" alt="Logo"></p>""" + "\n<br>\n<br>\nCheck out"),
    )
    assertEquals("![Logo](<logo.svg>)", md("""<img src="logo.svg" alt="Logo">""" + "\n<br>\n<br>\n"))
    // 同一行内图片之后的 <br> 属于正常硬换行（该行已有内容），不是孤立反斜杠行。
    assertEquals("![Logo](<logo.svg>)\\\nmore", md("""<img src="logo.svg" alt="Logo"><br>more"""))
  }

  @Test
  fun hardBreakIsNotDuplicatedWhenLineAlreadyEndsWithBackslash() {
    assertEquals("text\\more", md("text\\<br>more"))
    assertEquals("text\\\nmore", md("text<br>more"))
  }

  @Test
  fun brInPreCodeAndSingleLineContextsIsUnchanged() {
    assertEquals("`a b`", md("<code>a<br>b</code>"))
    assertEquals("```\na\nb\n```", md("<pre>a<br>b</pre>"))
    assertEquals(
      "| a b |\n| --- |\n| c |",
      md("<table><tr><td>a<br>b</td></tr><tr><td>c</td></tr></table>"),
    )
    assertEquals("## a b", md("<h2>a<br>b</h2>"))
  }

  @Test
  fun inlineCodeAndKbdBecomeCodeSpans() {
    assertEquals("`a < b`", md("<code>a &lt; b</code>"))
    assertEquals("`Ctrl`+`C`", md("<kbd>Ctrl</kbd>+<kbd>C</kbd>"))
    assertEquals("``a ` b``", md("<code>a ` b</code>"))
    assertEquals("`` `x` ``", md("<code>`x`</code>"))
  }

  @Test
  fun inlineCodeKeepsMarkdownBackticksLiteral() {
    assertEquals("``<span>``", md("``<span>``"))
    assertEquals("`<b>not bold</b>`", md("`<b>not bold</b>`"))
  }

  // ---- 代码块 ----

  @Test
  fun preCodeWithLanguageBecomesFencedCodeBlockAndDecodesEntities() {
    val input =
      """
      <pre><code class="language-kotlin">fun main() {
        println("&lt;hi&gt;")
      }
      </code></pre>
      """.trimIndent()
    assertEquals(
      "```kotlin\nfun main() {\n  println(\"<hi>\")\n}\n```",
      md(input),
    )
  }

  @Test
  fun preContentWithTripleBackticksGetsLongerFence() {
    assertEquals("````\n```\ncode\n```\n````", md("<pre>\n```\ncode\n```\n</pre>"))
  }

  @Test
  fun preStripsNestedHighlightTagsButKeepsText() {
    val input =
      """<pre><code class="language-js"><span class="k">const</span> x = 1; // <b>not bold</b></code></pre>"""
    assertEquals("```js\nconst x = 1; // not bold\n```", md(input))
  }

  @Test
  fun preClassOnPreTagAlsoProvidesLanguage() {
    assertEquals("```python\nprint(1)\n```", md("""<pre class="lang-python">print(1)</pre>"""))
  }

  @Test
  fun unclosedPreStillRendersCodeAtEndOfDocument() {
    assertEquals("```\nline1\nline2\n```", md("<pre>line1\nline2"))
  }

  // ---- details / summary ----

  @Test
  fun detailsAndSummaryKeepContent() {
    assertEquals("**More**\n\nbody text", md("<details><summary>More</summary>body text</details>"))
    assertEquals(
      "**Click**\n\n- a\n- b",
      md("<details>\n<summary>Click</summary>\n\n- a\n- b\n\n</details>"),
    )
  }

  // ---- 列表 / 引用 / 分隔线 ----

  @Test
  fun unorderedListBecomesMarkdownList() {
    assertEquals("- One\n- Two", md("<ul><li>One</li><li>Two</li></ul>"))
    assertEquals("- One\n- Two", md("<ul><li>One<li>Two</ul>"))
  }

  @Test
  fun orderedListHonoursStartAttribute() {
    assertEquals("3. a\n4. b", md("""<ol start="3"><li>a</li><li>b</li></ol>"""))
    assertEquals("1. a\n2. b", md("<ol><li>a</li><li>b</li></ol>"))
  }

  @Test
  fun nestedListsAreIndented() {
    assertEquals(
      "- Parent\n\n  - Child",
      md("<ul><li>Parent<ul><li>Child</li></ul></li></ul>"),
    )
    assertEquals(
      "1. Parent\n\n   - Child\n2. Next",
      md("<ol><li>Parent<ul><li>Child</li></ul></li><li>Next</li></ol>"),
    )
  }

  @Test
  fun listItemsKeepInnerFormattingAndLinks() {
    assertEquals(
      "- **Bold** and [link](<https://x.test>)",
      md("""<ul><li><b>Bold</b> and <a href="https://x.test">link</a></li></ul>"""),
    )
  }

  @Test
  fun blockquotePrefixesEachLine() {
    assertEquals("> Quoted\n>\n> text", md("<blockquote><p>Quoted</p>text</blockquote>"))
  }

  @Test
  fun horizontalRuleBecomesThematicBreak() {
    assertEquals("a\n\n---\n\nb", md("<p>a</p><hr><p>b</p>"))
    assertEquals("a\n\n---\n\nb", md("a<hr/>b"))
  }

  // ---- 表格 ----

  @Test
  fun tableWithHeaderBecomesGfmTable() {
    val input =
      "<table><tr><th>Name</th><th>Value</th></tr>" +
        "<tr><td>a|b</td><td><b>bold</b></td></tr></table>"
    assertEquals("| Name | Value |\n| --- | --- |\n| a\\|b | **bold** |", md(input))
  }

  @Test
  fun tableWithoutThPromotesFirstRowToHeader() {
    val input = "<table><tr><td>a</td><td>b</td></tr><tr><td>c</td><td>d</td></tr></table>"
    assertEquals("| a | b |\n| --- | --- |\n| c | d |", md(input))
  }

  @Test
  fun tableHandlesTheadTbodyCaptionAndBrInCells() {
    val input =
      "<table><caption>Cap</caption><thead><tr><th>H</th><th>H2</th></tr></thead>" +
        "<tbody><tr><td>a<br>b</td><td><code>x</code></td></tr></tbody></table>"
    assertEquals("Cap\n\n| H | H2 |\n| --- | --- |\n| a b | `x` |", md(input))
  }

  @Test
  fun tableRowsArePaddedToTheWidestRow() {
    val input =
      "<table><tr><th>H1</th><th>H2</th><th>H3</th></tr><tr><td>only</td></tr></table>"
    assertEquals("| H1 | H2 | H3 |\n| --- | --- | --- |\n| only |  |  |", md(input))
  }

  // ---- 丢弃内容：脚本 / 样式 / 嵌入 / 注释 ----

  @Test
  fun scriptStyleSvgIframeObjectEmbedContentIsDropped() {
    assertEquals("ab", md("a<script>alert(1)</script>b"))
    assertEquals("ab", md("a<style>p{color:red}</style>b"))
    assertEquals("after", md("""<svg><path d="M0 0"/><text>icon</text></svg>after"""))
    assertEquals("after", md("""<iframe src="x">fallback</iframe>after"""))
    assertEquals("after", md("<object><embed src=x>data</object>after"))
    assertEquals("after", md("""<embed src="x">after"""))
    assertEquals("ab", md("""a<script type="text/javascript" src="x.js"/>b"""))
  }

  @Test
  fun droppedElementsDoNotLeakNestedOrMalformedContent() {
    assertEquals("before\nafter", md("before<SCRIPT>var x = 1; if (a < b) {}</SCRIPT>\nafter"))
    // 未闭合的 script 只丢弃开始标签，不吞掉后续正文。
    val out = md("before<script>alert(1) after")
    assertFalse(out.contains("<script"))
    assertEquals("beforealert(1) after", out)
  }

  @Test
  fun htmlCommentsAreDroppedIncludingMalformedTail() {
    assertEquals("ab", md("a<!-- hidden <b>x</b> -->b"))
    assertEquals("keep", md("keep<!-- never closed"))
    assertEquals("keep", md("keep<!-- a -- b --!>"))
  }

  @Test
  fun doctypeAndProcessingInstructionsAreDropped() {
    assertEquals("Hello", md("<!DOCTYPE html><?xml version=\"1.0\"?><p>Hello</p>"))
  }

  // ---- 实体解码 ----

  @Test
  fun entitiesAreDecodedInAttributesAndRawCode() {
    assertEquals(
      "[x](<https://example.com/?a=1&amp;b=2>)",
      md("""<a href="https://example.com/?a=1&amp;b=2">x</a>"""),
    )
    assertEquals(
      "![A \\& B](<a.png?x=1&amp;y=2>)",
      md("""<img src="a.png?x=1&amp;y=2" alt="A &amp; B">"""),
    )
    assertEquals("`<div> & 'x'`", md("<code>&lt;div&gt; &amp; &#39;x&#x27;</code>"))
    assertEquals(
      "![© 😀](<https://x.test/y.png>)",
      md("""<img alt="&#169; &#x1F600;" src="https://x.test/y.png">"""),
    )
  }

  @Test
  fun entitiesInNormalHtmlTextAreLeftForCommonMarkToDecode() {
    assertEquals("Tom &amp; Jerry", md("<p>Tom &amp; Jerry</p>"))
    assertEquals("a &lt;b&gt; c", md("<span>a &lt;b&gt; c</span>"))
  }

  // ---- Markdown 原样保留 ----

  @Test
  fun markdownWithoutHtmlPassesThroughUnchanged() {
    val input =
      """
      # Title

      - item with `inline <b>code</b>` and [link](https://example.com/a(b))
      - autolinks <https://example.com/path?a=1&b=2>, <mailto:user@example.com> and <user@example.com>

      ```html
      <div>not html</div>
      <b>keep</b>
      ```
      """.trimIndent() + "\n\nSetext\n======\n\nUse `a < b` and `x < y`.\n"
    assertEquals(input, MarkdownHtmlPreprocessor.toMarkdown(input))
  }

  @Test
  fun plainComparisonTextIsNotEscaped() {
    assertEquals("a < b && c > d", md("a < b && c > d"))
    assertEquals("x <3", md("x <3"))
    // 形似标签开头但缺少 `>` 的片段会被反斜杠转义，渲染结果仍是原文 `if (a<b) {}`。
    assertEquals("if (a\\<b) {}", md("if (a<b) {}"))
  }

  @Test
  fun autolinksAreNotTreatedAsTags() {
    assertEquals(
      "See <https://example.com/a?b=1&c=2> and <user@example.com>.",
      md("See <https://example.com/a?b=1&c=2> and <user@example.com>."),
    )
    assertEquals("`<https://example.com>`", md("`<https://example.com>`"))
  }

  @Test
  fun markdownFencedCodeWithHtmlInsideIsProtected() {
    val input = "```html\n<div align=\"center\"><img src=\"a.png\"></div>\n```"
    assertEquals(input, MarkdownHtmlPreprocessor.toMarkdown(input))
  }

  @Test
  fun blockquotePrefixedFenceIsProtected() {
    val input = "> ```html\n> <b>keep</b>\n> ```"
    assertEquals(input, MarkdownHtmlPreprocessor.toMarkdown(input))
  }

  // ---- 混合 Markdown 与 HTML ----

  @Test
  fun mixedMarkdownAndHtmlKeepsBoth() {
    val input =
      """
      # Title

      Some **markdown** and <b>HTML bold</b>.

      <div align="center">
        <a href="https://example.com"><img src="docs/demo.png" alt="Demo"></a>
      </div>

      - item with <code>inline</code>
      - item with <sub>sub</sub><sup>sup</sup> and <span style="color:red">red</span>
      """.trimIndent()
    val expected =
      "# Title\n\nSome **markdown** and **HTML bold**.\n\n" +
        "[![Demo](<docs/demo.png>)](<https://example.com>)\n\n" +
        "- item with `inline`\n" +
        "- item with subsup and red"
    assertEquals(expected, md(input))
  }

  // ---- 畸形 HTML 健壮性 ----

  @Test
  fun unclosedInlineAndBlockTagsAreAutoClosedAtEof() {
    assertEquals("unclosed **bold**", md("<p>unclosed <b>bold"))
    assertEquals("dangling **x\\<b", md("dangling **x<b"))
  }

  @Test
  fun strayAndMismatchedClosingTagsAreIgnoredOrUnwound() {
    assertEquals("beforeafter", md("before</div>after"))
    assertEquals("ab", md("<p>a</b>b</p>"))
    assertEquals("***x***y", md("<b><i>x</b>y</i>"))
  }

  @Test
  fun missingAngleBracketFragmentsBecomeEscapedText() {
    val out = md("text <div class=\"x")
    assertEquals("text \\<div class=\"x", out)
    // 转义后的片段不再是 HTML 块（CommonMark 会把 `\<` 渲染为普通字符 `<`）。
    assertTrue(out.startsWith("text \\<div"))
    assertEquals("a \\<tag", md("a <tag"))
  }

  @Test
  fun unterminatedQuoteInAttributeIsTreatedAsText() {
    val out = md("""<a href="https://example.com>text</a>""")
    assertFalse(out.contains("](<https"))
    assertTrue(out.contains("text"))
  }

  @Test
  fun malformedTagFloodDoesNotHangOrCrash() {
    val input = "<a ".repeat(2000) + "tail text"
    val out = md(input)
    assertTrue(out.contains("tail text"))
  }

  @Test
  fun deeplyNestedMarkupIsBoundedAndDoesNotOverflowStack() {
    val input = "<div>".repeat(600) + "deep" + "</div>".repeat(600)
    assertEquals("deep", md(input))
  }

  @Test
  fun orphanTableAndListCellsStillKeepText() {
    assertEquals("x", md("<td>x</td>"))
    assertEquals("x", md("<li>x</li>"))
    assertEquals("caption", md("<caption>caption</caption>"))
  }

  // ---- 真实 README 样例 ----

  @Test
  fun awesomeRealHeaderHasNoBackslashOnlyLines() {
    val out = MarkdownHtmlPreprocessor.toMarkdown(awesomeRealHeader)
    val loneBackslashLine = Regex("""(?m)^[ \t]*\\[ \t]*$""")
    val offenders = loneBackslashLine.findAll(out).map { it.value }.toList()
    assertTrue("lone backslash lines: $offenders", offenders.isEmpty())
    assertFalse("consecutive hard breaks leaked:\n$out", out.contains("\\\n\\\n"))
    assertTrue(out.startsWith("![Awesome](<media/logo.svg>)"))
    assertTrue(out.contains("Check out my macOS app"))
    assertTrue(
      out.contains("## [Supercharge](<https://sindresorhus.com/supercharge>) Elevate your Mac experience"),
    )
    assertTrue(
      out.contains(
        "[![Depot logo](<https://sindresorhus.com/assets/thanks/depot-logo-light.svg>) " +
          "**Fast remote container builds and GitHub Actions runners.**]" +
          "(<https://depot.dev?utm_source=github&amp;utm_medium=sindresorhus>)",
      ),
    )
    assertTrue(out.contains("What is an awesome list?"))
    assertTrue(out.contains("## Contents"))
    assertTrue(out.contains("- [Platforms](#platforms)"))
    for (tag in listOf("<div", "<picture", "<source", "<img", "<h2", "<p", "<br", "<hr", "<sub", "<sup", "<b>")) {
      assertFalse("raw tag leaked: $tag", out.contains(tag))
    }
  }

  @Test
  fun awesomeReadmeSample() {
    val base = ReadmeMedia.imageBaseUrl("sindresorhus", "awesome", "main")
    val input =
      """
      <div align="center">
        <picture>
          <source media="(prefers-color-scheme: dark)" srcset="media/logo_dark.svg">
          <img width="500" height="350" src="media/logo.svg" alt="Awesome">
        </picture>
        <h1>Awesome</h1>
        <p>😎 Awesome lists about all kinds of interesting topics</p>
        <p>
          <a href="https://awesome.re"><img alt="Awesome" src="https://awesome.re/badge.svg"></a>
          <a href="https://github.com/sindresorhus/awesome"><img alt="GitHub stars" src="https://img.shields.io/github/stars/sindresorhus/awesome?style=social"></a>
        </p>
        <p><sub>sub</sub> and <sup>sup</sup><br>second line</p>
      </div>

      ## Contents

      - [Platforms](#platforms)
      - [Programming Languages](#programming-languages)

      ## Platforms

      - [Node.js](https://nodejs.org) - JavaScript runtime.
      """.trimIndent()
    val out = md(input)
    for (tag in listOf("<div", "<picture", "<source", "<img", "<h1", "<h2", "<a ", "<p", "<sub", "<sup", "<br")) {
      assertFalse("raw tag leaked: $tag", out.contains(tag))
    }
    assertTrue(out.contains("# Awesome"))
    assertTrue(out.contains("## Contents"))
    assertTrue(out.contains("![Awesome](<media/logo.svg>)"))
    assertTrue(out.contains("[![Awesome](<https://awesome.re/badge.svg>)](<https://awesome.re>)"))
    assertTrue(out.contains("- [Platforms](#platforms)"))
    assertTrue(out.contains("sub and sup"))
    assertEquals(
      base + "media/logo.svg",
      MarkdownUrlPolicy.resolveImageUrl("media/logo.svg", base),
    )
  }

  @Test
  fun publicApisReadmeSample() {
    val input =
      """
      <div align="center">
        <picture>
          <source media="(prefers-color-scheme: dark)" srcset="./.github/logo-dark.png">
          <img alt="Public APIs" src="./.github/logo.png" width="450">
        </picture>
        <h1>Public APIs</h1>
        <h3>A collective list of free APIs</h3>
        <p>
          <strong>Contributions are welcome!<br>Please read the guidelines.</strong>
        </p>
        <p>
          <a href="https://github.com/public-apis/public-apis"><img src="https://img.shields.io/github/license/public-apis/public-apis" alt="License"></a>
          <a href="https://github.com/public-apis/public-apis"><img src="https://img.shields.io/github/stars/public-apis/public-apis" alt="Stars"></a>
        </p>
      </div>

      ### Index

      * [Animals](#animals)
      * [Anime](#anime)
          * [Cat Facts](#cat-facts)

      ### Animals

      API | Description | Auth | HTTPS | CORS |
      |---|---|---|---|---|
      | [Cat Facts](https://alexwohlbruck.github.io/cat-facts/) | Daily cat facts | No | Yes | No |
      """.trimIndent()
    val out = md(input)
    for (tag in listOf("<div", "<picture", "<source", "<img", "<h1", "<h3", "<strong", "<br", "<a ")) {
      assertFalse("raw tag leaked: $tag", out.contains(tag))
    }
    assertTrue(out.contains("# Public APIs"))
    assertTrue(out.contains("### A collective list of free APIs"))
    assertTrue(out.contains("**Contributions are welcome!\\\nPlease read the guidelines.**"))
    assertTrue(out.contains("![Public APIs](<./.github/logo.png>)"))
    assertTrue(out.contains("* [Animals](#animals)"))
    assertTrue(out.contains("| [Cat Facts](https://alexwohlbruck.github.io/cat-facts/) | Daily cat facts | No | Yes | No |"))
  }

  @Test
  fun buildYourOwnXStyleReadmeIsUnchanged() {
    val input =
      """
      <div align="center">
        <h1>Build Your Own X</h1>
      </div>

      This repository is a collection of well-written step-by-step guides.

      ## Table of Contents

      * [3D Renderer](#3d-renderer)
      * [BitTorrent Client](#bittorrent-client)

      ## 3D Renderer

      * [**C++**: Introduction to Ray Tracing](https://example.com/raytracing)

      [![Build Status](https://github.com/codecrafters-io/build-your-own-x/actions/workflows/build.yml/badge.svg)](https://github.com/codecrafters-io/build-your-own-x/actions/workflows/build.yml)
      """.trimIndent()
    val out = md(input)
    assertFalse(out.contains("<div"))
    assertFalse(out.contains("<h1"))
    assertTrue(out.contains("# Build Your Own X"))
    assertTrue(out.contains("## Table of Contents"))
    assertTrue(out.contains("* [3D Renderer](#3d-renderer)"))
    assertTrue(out.contains("This repository is a collection of well-written step-by-step guides."))
    assertTrue(out.contains("[![Build Status](https://github.com/codecrafters-io/build-your-own-x/actions/workflows/build.yml/badge.svg)]"))
  }
}
