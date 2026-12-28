package com.gitnote.app.core.designsystem.markdown

import com.gitnote.app.core.common.ReadmeMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯 JVM 单测：URL 白名单与图片相对地址解析。 */
class MarkdownUrlPolicyTest {
  private val base = ReadmeMedia.imageBaseUrl("acme", "demo", "main")

  @Test
  fun sanitizeKeepsLinkWhitelist() {
    assertEquals("https://example.com/a", MarkdownUrlPolicy.sanitize("https://example.com/a"))
    assertEquals("http://example.com/a", MarkdownUrlPolicy.sanitize(" http://example.com/a "))
    assertEquals("mailto:a@b.com", MarkdownUrlPolicy.sanitize("mailto:a@b.com"))
    assertEquals("tel:+10086", MarkdownUrlPolicy.sanitize("tel:+10086"))
    assertNull(MarkdownUrlPolicy.sanitize("javascript:alert(1)"))
    assertNull(MarkdownUrlPolicy.sanitize("data:text/html,<b>x</b>"))
    assertNull(MarkdownUrlPolicy.sanitize("file:///etc/passwd"))
    assertNull(MarkdownUrlPolicy.sanitize("docs/a.md"))
    assertNull(MarkdownUrlPolicy.sanitize("#section"))
    assertNull(MarkdownUrlPolicy.sanitize("https://example.com/a b"))
    assertNull(MarkdownUrlPolicy.sanitize("https://example.com/a\\b"))
    assertNull(MarkdownUrlPolicy.sanitize("https://"))
    assertNull(MarkdownUrlPolicy.sanitize(null))
  }

  @Test
  fun sanitizeHttpsOnlyAcceptsHttps() {
    assertEquals("https://cdn.example.com/a.png", MarkdownUrlPolicy.sanitizeHttps("https://cdn.example.com/a.png"))
    assertNull(MarkdownUrlPolicy.sanitizeHttps("http://cdn.example.com/a.png"))
    assertNull(MarkdownUrlPolicy.sanitizeHttps("//cdn.example.com/a.png"))
    assertNull(MarkdownUrlPolicy.sanitizeHttps("docs/a.png"))
  }

  @Test
  fun nullBaseUrlKeepsLegacyBehaviour() {
    assertEquals(
      "https://cdn.example.com/a.png",
      MarkdownUrlPolicy.resolveImageUrl("https://cdn.example.com/a.png", null),
    )
    assertEquals(
      "https://cdn.example.com/a.png",
      MarkdownUrlPolicy.resolveImageUrl("  https://cdn.example.com/a.png  ", null),
    )
    assertNull(MarkdownUrlPolicy.resolveImageUrl("docs/a.png", null))
    assertNull(MarkdownUrlPolicy.resolveImageUrl("./a.png", null))
    assertNull(MarkdownUrlPolicy.resolveImageUrl("/a.png", null))
    assertNull(MarkdownUrlPolicy.resolveImageUrl("//cdn.example.com/a.png", null))
    assertNull(MarkdownUrlPolicy.resolveImageUrl("http://cdn.example.com/a.png", null))
    assertNull(MarkdownUrlPolicy.resolveImageUrl("", null))
    assertNull(MarkdownUrlPolicy.resolveImageUrl(null, null))
  }

  @Test
  fun blankBaseUrlKeepsLegacyBehaviour() {
    assertNull(MarkdownUrlPolicy.resolveImageUrl("docs/a.png", "   "))
    assertEquals(
      "https://cdn.example.com/a.png",
      MarkdownUrlPolicy.resolveImageUrl("https://cdn.example.com/a.png", "   "),
    )
  }

  @Test
  fun baseUrlResolvesRelativeProtocolRelativeAndAbsoluteHttps() {
    assertEquals(base + "media/logo.svg", MarkdownUrlPolicy.resolveImageUrl("media/logo.svg", base))
    assertEquals(base + "docs/a.png", MarkdownUrlPolicy.resolveImageUrl("docs/a.png", base))
    assertEquals(base + "a.png", MarkdownUrlPolicy.resolveImageUrl("./a.png", base))
    assertEquals(base + "a.png", MarkdownUrlPolicy.resolveImageUrl("/a.png", base))
    assertEquals(
      "https://cdn.example.com/a.png",
      MarkdownUrlPolicy.resolveImageUrl("//cdn.example.com/a.png", base),
    )
    assertEquals(
      "HTTPS://cdn.example.com/a.png",
      MarkdownUrlPolicy.resolveImageUrl("HTTPS://cdn.example.com/a.png", base),
    )
    assertEquals(base + "my%20image.png", MarkdownUrlPolicy.resolveImageUrl("my image.png", base))
    // 冒号出现在路径的后续段时不是协议，仍按相对地址解析。
    assertEquals(base + "data/a:b.png", MarkdownUrlPolicy.resolveImageUrl("data/a:b.png", base))
    // 委托 ReadmeMedia：GitHub raw / github.com raw 绝对图片地址会改写到同一 jsDelivr CDN。
    assertEquals(
      base + "docs/a.png",
      MarkdownUrlPolicy.resolveImageUrl(
        "https://raw.githubusercontent.com/acme/demo/main/docs/a.png",
        base,
      ),
    )
    assertEquals(
      base + "docs/a.png",
      MarkdownUrlPolicy.resolveImageUrl(
        "https://github.com/acme/demo/raw/main/docs/a.png",
        base,
      ),
    )
    // 传旧的 raw 根地址作为 baseUrl 时，相对地址解析结果同样会被改写到 jsDelivr。
    assertEquals(
      base + "docs/a.png",
      MarkdownUrlPolicy.resolveImageUrl(
        "docs/a.png",
        "https://raw.githubusercontent.com/acme/demo/main/",
      ),
    )
    assertEquals(
      base + "docs/my%20image.png",
      MarkdownUrlPolicy.resolveImageUrl("docs/my image.png", base),
    )
    // baseUrl 末尾没有 / 也能正确解析。
    assertEquals(
      base + "docs/a.png",
      MarkdownUrlPolicy.resolveImageUrl("docs/a.png", base.trimEnd('/')),
    )
  }

  @Test
  fun baseUrlRejectsUnsafeSchemesAndInvalidUrls() {
    val unsafe =
      listOf(
        "http://cdn.example.com/a.png",
        "data:image/png;base64,AAAA",
        "javascript:alert(1)",
        "file:///etc/passwd",
        "ftp://example.com/a.png",
        "mailto:a@b.com",
        "https://",
        "https://exa mple.com/a.png",
        "",
        "   ",
      )
    unsafe.forEach { url ->
      assertNull("expected reject: $url", MarkdownUrlPolicy.resolveImageUrl(url, base))
    }
    assertNull(MarkdownUrlPolicy.resolveImageUrl(null, base))
  }

  @Test
  fun isSafeMatchesSanitize() {
    assertTrue(MarkdownUrlPolicy.isSafe("https://example.com"))
    assertFalse(MarkdownUrlPolicy.isSafe("javascript:alert(1)"))
    assertFalse(MarkdownUrlPolicy.isSafe("docs/a.md"))
  }
}
