package com.gitnote.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadmeMediaTest {

  private val base = ReadmeMedia.imageBaseUrl("acme", "demo", "main")
  private val cdn = "https://cdn.jsdelivr.net/gh/acme/demo@main"

  @Test
  fun imageBaseUrl_buildsJsDelivrRoot() {
    assertEquals("$cdn/", base)
    assertEquals(
      "https://cdn.jsdelivr.net/gh/acme/demo@feature/x/",
      ReadmeMedia.imageBaseUrl("acme", "demo", "feature/x"),
    )
    assertEquals(
      "https://cdn.jsdelivr.net/gh/acme/demo@HEAD/",
      ReadmeMedia.imageBaseUrl("acme", "demo", "  "),
    )
  }

  @Test
  fun firstCoverImage_usesFirstMarkdownImageThatIsNotBadge() {
    val md =
      """
      # Demo

      [![Build](https://img.shields.io/badge/build-passing-green)](https://github.com/acme/demo)

      ![Screenshot](docs/screen.png)

      ![Second](https://cdn.example.com/second.png)
      """
        .trimIndent()
    assertEquals("$cdn/docs/screen.png", ReadmeMedia.firstCoverImage(md, base))
  }

  @Test
  fun firstCoverImage_resolvesHtmlImgWithRelativeSrcAndAlt() {
    val md =
      """
      <p align="center">
        <img src="./media/logo.svg" alt="Demo logo" width="400">
      </p>
      <img src='https://cdn.example.com/hero.png' alt='Hero' />
      """
        .trimIndent()
    assertEquals("$cdn/media/logo.svg", ReadmeMedia.firstCoverImage(md, base))
    assertEquals(
      listOf("$cdn/media/logo.svg", "https://cdn.example.com/hero.png"),
      ReadmeMedia.extractImageUrls(md, base),
    )
  }

  @Test
  fun firstCoverImage_rewritesRawGitHubAndGitHubRawAbsoluteImageUrls() {
    val md =
      """
      ![Raw](https://raw.githubusercontent.com/other/project/main/docs/banner.png)
      ![GitHubRaw](https://github.com/other/project/raw/main/docs/second.png)
      ![BlobRaw](https://github.com/other/project/blob/main/docs/third.png?raw=true)
      ![BlobPage](https://github.com/other/project/blob/main/docs/page.png)
      """
        .trimIndent()
    assertEquals(
      listOf(
        "https://cdn.jsdelivr.net/gh/other/project@main/docs/banner.png",
        "https://cdn.jsdelivr.net/gh/other/project@main/docs/second.png",
        "https://cdn.jsdelivr.net/gh/other/project@main/docs/third.png",
        "https://github.com/other/project/blob/main/docs/page.png",
      ),
      ReadmeMedia.extractImageUrls(md, base),
    )
  }

  @Test
  fun firstCoverImage_ignoresImagesInsideCodeFencesAndInlineCode() {
    val md =
      """
      ```html
      <img src="https://cdn.example.com/in-code.png">
      ```
      Use `![x](https://cdn.example.com/inline.png)` in docs.

      ![Real](docs/cover.png "Title")
      """
        .trimIndent()
    assertEquals("$cdn/docs/cover.png", ReadmeMedia.firstCoverImage(md, base))
    assertEquals(
      listOf("$cdn/docs/cover.png"),
      ReadmeMedia.extractImageUrls(md, base),
    )
  }

  @Test
  fun firstCoverImage_returnsNullWhenOnlyBadgesOrNoResolvableImage() {
    val badges =
      """
      ![Build](https://img.shields.io/badge/build-passing-green)
      ![License](https://img.shields.io/badge/license-MIT-blue.svg)
      """
        .trimIndent()
    assertNull(ReadmeMedia.firstCoverImage(badges, base))
    // 相对图片在 baseUrl 缺失时无法解析；http/data/javascript 一律拒绝。
    assertNull(ReadmeMedia.firstCoverImage("![Local](docs/a.png)", null))
    assertNull(
      ReadmeMedia.firstCoverImage(
        "![x](http://cdn.example.com/a.png) ![y](data:image/png;base64,AAAA) ![z](javascript:alert(1))",
        base,
      ),
    )
    assertNull(ReadmeMedia.firstCoverImage("No images at all", base))
  }

  @Test
  fun resolveImageUrl_handlesSchemesProtocolRelativeAndRootRelative() {
    assertEquals("https://cdn.example.com/a.png", ReadmeMedia.resolveImageUrl("https://cdn.example.com/a.png", null))
    assertEquals(
      "https://cdn.example.com/a.png",
      ReadmeMedia.resolveImageUrl("//cdn.example.com/a.png", null),
    )
    assertEquals(
      "$cdn/root.png",
      ReadmeMedia.resolveImageUrl("/root.png", base),
    )
    assertEquals(
      "$cdn/a/b/c.png",
      ReadmeMedia.resolveImageUrl("a/b/c.png", base),
    )
    assertEquals(
      "$cdn/my%20image.png",
      ReadmeMedia.resolveImageUrl("./my image.png", base),
    )
    assertEquals(
      "https://cdn.jsdelivr.net/gh/acme/other/main/x.png",
      ReadmeMedia.resolveImageUrl("../other/main/x.png", base),
    )
    assertNull(ReadmeMedia.resolveImageUrl("ftp://example.com/a.png", base))
    assertNull(ReadmeMedia.resolveImageUrl("mailto:a@b.c", base))
    assertNull(ReadmeMedia.resolveImageUrl("", base))
  }

  @Test
  fun extractImages_orderAndBadgeClassificationMatchDocumentOrder() {
    val md =
      """
      <img src="https://cdn.example.com/first.png" alt="First">
      ![Badge](https://img.shields.io/badge/x-y-blue)
      ![Third](https://cdn.example.com/third.png)
      """
        .trimIndent()
    val images = ReadmeMedia.extractImages(md, base)
    assertEquals(3, images.size)
    assertEquals(listOf(false, true, false), images.map { it.isBadge })
    assertEquals(
      listOf(
        "https://cdn.example.com/first.png",
        "https://img.shields.io/badge/x-y-blue",
        "https://cdn.example.com/third.png",
      ),
      images.mapNotNull { it.url },
    )
    assertEquals("First", images[0].alt)
  }

  @Test
  fun decodeEntities_handlesNamedAndNumericEntities() {
    assertEquals("a & b < c > d \"e\" 'f'", ReadmeMedia.decodeEntities("a &amp; b &lt; c &gt; d &quot;e&quot; &apos;f&apos;"))
    assertEquals("A B", ReadmeMedia.decodeEntities("A&nbsp;B"))
    assertEquals("你😀", ReadmeMedia.decodeEntities("&#20320;&#x1F600;"))
    assertEquals("&unknown;", ReadmeMedia.decodeEntities("&unknown;"))
    assertTrue(ReadmeMedia.decodeEntities("").isEmpty())
  }

  @Test
  fun htmlImgAttributeVariants_areParsed() {
    val md =
      """
      <IMG SRC="https://cdn.example.com/a.png" ALT="Upper">
      <img alt=NoQuotes src=https://cdn.example.com/b.png>
      <img data-src="https://cdn.example.com/lazy.png" alt="No real src">
      """
        .trimIndent()
    val urls = ReadmeMedia.extractImageUrls(md, base)
    assertEquals(
      listOf("https://cdn.example.com/a.png", "https://cdn.example.com/b.png"),
      urls,
    )
    val images = ReadmeMedia.extractImages(md, base)
    assertEquals(listOf("Upper", "NoQuotes"), images.map { it.alt })
  }
}
