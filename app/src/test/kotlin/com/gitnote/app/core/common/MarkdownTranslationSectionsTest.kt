package com.gitnote.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTranslationSectionsTest {
  private fun only(markdown: String): MarkdownTranslationSection =
    MarkdownTranslationSections.split(markdown).single()

  @Test
  fun split_byAtxHeadings_keepsPreambleAndSectionBodies() {
    val md = """
      intro line

      # One
      para one

      ## Two
      para two

      ###### Six
      para six
    """.trimIndent()

    val sections = MarkdownTranslationSections.split(md)

    assertEquals(4, sections.size)
    assertEquals("intro line", sections[0].markdown)
    assertEquals("# One\npara one", sections[1].markdown)
    assertEquals("## Two\npara two", sections[2].markdown)
    assertEquals("###### Six\npara six", sections[3].markdown)
    assertEquals(listOf(0, 1, 2, 3), sections.map { it.index })
  }

  @Test
  fun split_headingNeedsSpaceAfterHashes_andOnlyZeroToThreeLeadingSpaces() {
    val md = "# Title\n#hashtag\n    # indented code\n   ## Real\nbody"

    val sections = MarkdownTranslationSections.split(md)

    assertEquals(2, sections.size)
    assertEquals("# Title\n#hashtag\n    # indented code", sections[0].markdown)
    assertEquals("   ## Real\nbody", sections[1].markdown)
  }

  @Test
  fun split_noHeading_returnsSingleSection() {
    val sections = MarkdownTranslationSections.split("just a paragraph\n\nsecond paragraph")

    assertEquals(1, sections.size)
    assertEquals("just a paragraph\n\nsecond paragraph", sections.single().markdown)
  }

  @Test
  fun split_blankPreamble_isDiscarded() {
    val sections = MarkdownTranslationSections.split("\n \n\t\n# First\nbody")

    assertEquals(1, sections.size)
    assertEquals("# First\nbody", sections.single().markdown)
    assertEquals(0, sections.single().index)
  }

  @Test
  fun split_htmlHeading_startsSection() {
    val md = "intro\n\n<h2 id=\"usage\">Usage</h2>\nbody\n\n<h3>More</h3>\ntail"

    val sections = MarkdownTranslationSections.split(md)

    assertEquals(3, sections.size)
    assertEquals("intro", sections[0].markdown)
    assertEquals("<h2 id=\"usage\">Usage</h2>\nbody", sections[1].markdown)
    assertEquals("<h3>More</h3>\ntail", sections[2].markdown)
  }

  @Test
  fun split_backtickFence_hashesInsideAreNotHeadings() {
    val md = "# A\n```bash\n# not a heading\n## also not\n```\nafter\n# B\nbody"

    val sections = MarkdownTranslationSections.split(md)

    assertEquals(2, sections.size)
    assertEquals("# A\n```bash\n# not a heading\n## also not\n```\nafter", sections[0].markdown)
    assertEquals("# B\nbody", sections[1].markdown)
  }

  @Test
  fun split_tildeFence_hashesInsideAreNotHeadings() {
    val md = "# A\n~~~markdown\n# fake\n~~~\nafter\n# B"

    val sections = MarkdownTranslationSections.split(md)

    assertEquals(2, sections.size)
    assertTrue(sections[0].markdown.contains("# fake"))
    assertEquals("# B", sections[1].markdown)
  }

  @Test
  fun split_unclosedFence_extendsToEnd() {
    val md = "# A\n```\n# still code\n# B"

    val sections = MarkdownTranslationSections.split(md)

    assertEquals(1, sections.size)
    assertTrue(sections.single().markdown.contains("# still code"))
    assertTrue(sections.single().markdown.contains("# B"))
  }

  @Test
  fun split_htmlComment_hashesInsideAreNotHeadings() {
    val md = "# A\n<!--\n# hidden heading\n-->\nvisible\n# B"

    val sections = MarkdownTranslationSections.split(md)

    assertEquals(2, sections.size)
    assertEquals("# A\n<!--\n# hidden heading\n-->\nvisible", sections[0].markdown)
    assertEquals("# B", sections[1].markdown)
  }

  @Test
  fun split_detailsBlock_isNotSplitAtHeadingsOrBlankLines() {
    val md = "# A\nbefore\n<details>\n<summary>More</summary>\n\n# Not a heading\n\ninside\n</details>\nafter\n\n# B\nbody"

    val sections = MarkdownTranslationSections.split(md)

    assertEquals(2, sections.size)
    assertEquals(
      "# A\nbefore\n<details>\n<summary>More</summary>\n\n# Not a heading\n\ninside\n</details>\nafter",
      sections[0].markdown,
    )
    assertEquals("# B\nbody", sections[1].markdown)
  }

  @Test
  fun split_inlineDetailsOpenAndCloseOnSameLine_doesNotKeepStateOpen() {
    val md = "# A\n<details><summary>x</summary></details>\n# B"

    val sections = MarkdownTranslationSections.split(md)

    assertEquals(2, sections.size)
    assertEquals("# B", sections[1].markdown)
  }

  @Test
  fun split_preservesLeadingIndentationOfSectionFirstLine() {
    val md = "   # Indented heading\n    indented code\n  - nested item"

    val sections = MarkdownTranslationSections.split(md)

    assertEquals(1, sections.size)
    assertEquals(md, sections.single().markdown)
  }

  @Test
  fun longSection_splitsAtBlankLinesAndCanBeRejoined() {
    val paragraphs = (0 until 40).map { i -> "Para $i: " + List(40) { "word" }.joinToString(" ") }
    val md = "# Long\n\n" + paragraphs.joinToString("\n\n")

    val sections = MarkdownTranslationSections.split(md)

    assertTrue("expected multiple pieces, got ${sections.size}", sections.size > 1)
    sections.forEach { section ->
      assertTrue(
        "piece ${section.index} too long: ${section.markdown.length}",
        section.markdown.length <= MarkdownTranslationSections.MAX_SECTION_CHARS,
      )
    }
    assertEquals(md.trim(), sections.joinToString("\n\n") { it.markdown })
    assertEquals((0 until sections.size).toList(), sections.map { it.index })
  }

  @Test
  fun longSection_doesNotSplitTableRowsWithoutBlankLines() {
    val table = buildString {
      append("| Name | Value |\n")
      append("|---|---|\n")
      repeat(400) { append("| row $it | value |\n") }
    }.trimEnd()
    val md = "# Table\n\n$table"

    val sections = MarkdownTranslationSections.split(md)

    val tablePiece = sections.single { it.markdown.startsWith("| Name") }
    assertEquals(table, tablePiece.markdown)
    assertTrue(table.length > MarkdownTranslationSections.MAX_SECTION_CHARS)
  }

  @Test
  fun longSection_doesNotSplitAdjacentListItemsWithoutBlankLines() {
    val list = (0 until 500).joinToString("\n") { "- item $it " + "x".repeat(20) }
    val md = "# List\n\n$list"

    val sections = MarkdownTranslationSections.split(md)

    val listPiece = sections.single { it.markdown.startsWith("- item 0 ") }
    assertEquals(list, listPiece.markdown)
    assertTrue(list.length > MarkdownTranslationSections.MAX_SECTION_CHARS)
  }

  @Test
  fun longFenceBlockWithBlankLines_isKeptAsOnePiece() {
    val code = (0 until 80).joinToString("\n\n") { i -> "code $i " + "x".repeat(100) }
    val md = "# Code\n\n```txt\n# fake heading\n$code\n```"

    val sections = MarkdownTranslationSections.split(md)

    val fencePiece = sections.single { it.markdown.startsWith("```txt") }
    assertTrue(fencePiece.markdown.endsWith("```"))
    assertTrue(fencePiece.markdown.contains("# fake heading"))
    assertTrue(fencePiece.markdown.contains("code 79"))
    assertTrue(fencePiece.markdown.length > MarkdownTranslationSections.MAX_SECTION_CHARS)
  }

  @Test
  fun longDetailsBlockWithBlankLines_isKeptAsOnePiece() {
    val body = (0 until 60).joinToString("\n\n") { i -> "Detail $i " + "y".repeat(140) }
    val md = "# Details\n\n<details>\n<summary>More</summary>\n\n$body\n\n</details>"

    val sections = MarkdownTranslationSections.split(md)

    val detailsPiece = sections.single { it.markdown.startsWith("<details>") }
    assertTrue(detailsPiece.markdown.endsWith("</details>"))
    assertTrue(detailsPiece.markdown.contains("Detail 59"))
    assertTrue(detailsPiece.markdown.length > MarkdownTranslationSections.MAX_SECTION_CHARS)
  }

  @Test
  fun translatable_plainTextAndMarkdownWithText_isTrue() {
    assertTrue(only("# Title\n\nSome text.").translatable)
    assertTrue(only("中文段落").translatable)
    assertTrue(only("Привет мир").translatable)
    assertTrue(only("[中文说明](https://example.com)").translatable)
    assertTrue(only("见 https://example.com 文档").translatable)
    assertTrue(only("`code` 与文字").translatable)
    assertTrue(only("<h2>标题</h2>").translatable)
    assertTrue(only("![图](https://example.com/a.png) 图注文字").translatable)
  }

  @Test
  fun translatable_codeSeparatorImageUrlAndSymbolsOnly_isFalse() {
    assertFalse(only("```kotlin\nval x = 1\n// 注释\n```").translatable)
    assertFalse(only("~~~\n# not a heading\n~~~").translatable)
    assertFalse(only("`code` — 123").translatable)
    assertFalse(only("---").translatable)
    assertFalse(only("---\n\n***\n\n___").translatable)
    assertFalse(only("![Build](https://example.com/a.png)").translatable)
    assertFalse(only("[![Build](https://img.example/b.svg)](https://example.com)").translatable)
    assertFalse(only("https://example.com/path?q=1").translatable)
    assertFalse(only("<!-- 注释文字 -->").translatable)
    assertFalse(only("<div>\n  <img src=\"https://example.com/a.png\">\n</div>").translatable)
    assertFalse(only("<details><summary></summary></details>").translatable)
    assertFalse(only("&nbsp; &copy;").translatable)
    assertFalse(only("🚀 ✨ 123 !!!").translatable)
  }

  @Test
  fun contentHash_isLowercaseSha256OfSectionMarkdown_andStable() {
    val md = "# 标题\n\n正文 https://example.com\n\n## Second\n`code`"
    val first = MarkdownTranslationSections.split(md)
    val second = MarkdownTranslationSections.split(md)

    assertEquals(first, second)
    first.forEach { section ->
      assertEquals(CacheKeys.sha256Hex(section.markdown), section.contentHash)
      assertEquals(64, section.contentHash.length)
      assertTrue(Regex("[0-9a-f]{64}").matches(section.contentHash))
    }
    assertNotEquals(first[0].contentHash, first[1].contentHash)
  }

  @Test
  fun newlineStyleDoesNotChangeSectionsOrHashes() {
    val lf = "# A\r\n\r\nline one\r\nline two\r\n\r\n```\r\n# fake\r\n```\r\n\r\n# B\r\nend\r\n"
    val normalized = lf.replace("\r\n", "\n").replace("\r", "\n")
    val crlf = MarkdownTranslationSections.split(lf)
    val cr = MarkdownTranslationSections.split(normalized.replace("\n", "\r"))
    val plain = MarkdownTranslationSections.split(normalized)

    assertEquals(plain, crlf)
    assertEquals(plain, cr)
    assertFalse(plain.any { it.markdown.contains('\r') })
    assertEquals(2, plain.size)
  }

  @Test
  fun emptyOrWhitespaceInput_returnsEmptyList() {
    assertTrue(MarkdownTranslationSections.split("").isEmpty())
    assertTrue(MarkdownTranslationSections.split("   \n\t\n  ").isEmpty())
    assertTrue(MarkdownTranslationSections.split("\r\n\r\n").isEmpty())
  }
}
