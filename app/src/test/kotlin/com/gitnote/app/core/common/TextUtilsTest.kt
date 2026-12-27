package com.gitnote.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TextUtilsTest {
  private val shaAbc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
  private val shaEmpty = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

  @Test
  fun constants_matchDesignDefaults() {
    assertEquals(300_000, TextUtils.README_MAX_CODE_POINTS)
    assertEquals(524_288, TextUtils.README_MAX_BYTES)
  }

  @Test
  fun utf8ByteCount_countsUtf8Bytes() {
    assertEquals(0, TextUtils.utf8ByteCount(""))
    assertEquals(3, TextUtils.utf8ByteCount("abc"))
    assertEquals(2, TextUtils.utf8ByteCount("é"))
    assertEquals(3, TextUtils.utf8ByteCount("你"))
    assertEquals(4, TextUtils.utf8ByteCount("😀"))
    assertEquals(1 + 3 + 4, TextUtils.utf8ByteCount("a你😀"))
  }

  @Test
  fun sha256Hex_matchesKnownVectors() {
    assertEquals(shaEmpty, TextUtils.sha256Hex(""))
    assertEquals(shaAbc, TextUtils.sha256Hex("abc"))
    assertEquals(CacheKeys.sha256Hex("abc"), TextUtils.sha256Hex("abc"))
    assertEquals(
      "670d9743542cae3ea7ebe36af56bd53648b0a1126162e78d81a32934a711302e",
      TextUtils.sha256Hex("你好"),
    )
  }

  @Test
  fun truncateReadme_keepsTextUnderLimitsUnchanged() {
    val short = TextUtils.truncateReadme("hello 你好 😀\n", maxCodePoints = 100, maxBytes = 100)
    assertEquals("hello 你好 😀\n", short.text)
    assertEquals(TextUtils.utf8ByteCount(short.text), short.contentBytes)
    assertFalse(short.isTruncated)

    val exactly = TextUtils.truncateReadme("a".repeat(10), maxCodePoints = 10, maxBytes = 10)
    assertEquals("a".repeat(10), exactly.text)
    assertEquals(10, exactly.contentBytes)
    assertFalse(exactly.isTruncated)
  }

  @Test
  fun truncateReadme_emptyInput() {
    val result = TextUtils.truncateReadme("")
    assertEquals("", result.text)
    assertEquals(0, result.contentBytes)
    assertFalse(result.isTruncated)
  }

  @Test
  fun truncateReadme_truncatesByCodePoints() {
    // 5 个码点：a, 😀, b, 😀, c；UTF-16 length = 7
    val text = "a😀b😀c"
    val result = TextUtils.truncateReadme(text, maxCodePoints = 3, maxBytes = 100)
    assertEquals("a😀b", result.text)
    assertEquals(3, result.text.codePointCount(0, result.text.length))
    assertEquals(TextUtils.utf8ByteCount("a😀b"), result.contentBytes)
    assertTrue(result.isTruncated)

    // 只取到 emoji 前半截的边界时不能拆代理对
    val emojiOnly = TextUtils.truncateReadme("😀😀", maxCodePoints = 1, maxBytes = 100)
    assertEquals("😀", emojiOnly.text)
    assertEquals(4, emojiOnly.contentBytes)
    assertTrue(emojiOnly.isTruncated)

    val zero = TextUtils.truncateReadme("abc", maxCodePoints = 0, maxBytes = 100)
    assertEquals("", zero.text)
    assertEquals(0, zero.contentBytes)
    assertTrue(zero.isTruncated)
    assertFalse(TextUtils.truncateReadme("", maxCodePoints = 0, maxBytes = 0).isTruncated)
  }

  @Test
  fun truncateReadme_truncatesByUtf8BytesWithoutSplittingCodePoints() {
    // 每个 '你' 是 3 字节、1 码点：最多 3 个（9 字节）在 11 字节内，第 4 个会到 12 字节。
    val cjk = "你".repeat(4)
    val bytesResult = TextUtils.truncateReadme(cjk, maxCodePoints = 100, maxBytes = 11)
    assertEquals("你".repeat(3), bytesResult.text)
    assertEquals(9, bytesResult.contentBytes)
    assertTrue(bytesResult.isTruncated)

    // 字节上限不能拆开 4 字节 emoji：5 字节只够 1 个 emoji。
    val emojiResult = TextUtils.truncateReadme("😀😀", maxCodePoints = 100, maxBytes = 5)
    assertEquals("😀", emojiResult.text)
    assertEquals(4, emojiResult.contentBytes)
    assertTrue(emojiResult.isTruncated)
    assertTrue(emojiResult.text.length == 2) // 完整代理对

    // 混合文本在码点边界截断
    val mixed = "abc😀def你"
    val mixedResult = TextUtils.truncateReadme(mixed, maxCodePoints = 100, maxBytes = 7)
    assertEquals("abc😀", mixedResult.text)
    assertEquals(7, mixedResult.contentBytes)
    assertTrue(mixedResult.isTruncated)

    val zeroBytes = TextUtils.truncateReadme("abc", maxCodePoints = 100, maxBytes = 0)
    assertEquals("", zeroBytes.text)
    assertTrue(zeroBytes.isTruncated)
  }

  @Test
  fun truncateReadme_defaultLimits() {
    // 300,001 个 ASCII 码点 → 截到 300,000 码点
    val tooManyCodePoints = "a".repeat(300_001)
    val byCodePoints = TextUtils.truncateReadme(tooManyCodePoints)
    assertEquals(300_000, byCodePoints.text.length)
    assertEquals(300_000, byCodePoints.contentBytes)
    assertTrue(byCodePoints.isTruncated)
    assertFalse(TextUtils.truncateReadme("a".repeat(300_000)).isTruncated)

    // 524,289 个 ASCII 字符同时超过码点上限（300,000）：码点限制先生效
    val tooManyAscii = TextUtils.truncateReadme("a".repeat(524_289))
    assertEquals(300_000, tooManyAscii.text.length)
    assertEquals(300_000, tooManyAscii.contentBytes)
    assertTrue(tooManyAscii.isTruncated)

    // 200,000 个汉字 = 600,000 字节（码点 200,000 < 300,000）→ 字节上限先触发：
    // floor(524288 / 3) = 174,762 个汉字 = 524,286 字节
    val cjk = "汉".repeat(200_000)
    val cjkResult = TextUtils.truncateReadme(cjk)
    assertEquals(174_762, cjkResult.text.codePointCount(0, cjkResult.text.length))
    assertEquals(524_286, cjkResult.contentBytes)
    assertTrue(cjkResult.contentBytes <= TextUtils.README_MAX_BYTES)
    assertTrue(cjkResult.isTruncated)

    // 150,000 个 emoji = 600,000 字节、150,000 码点 → 字节限制：131,072 个 emoji = 524,288 字节
    val emoji = "😀".repeat(150_000)
    val emojiResult = TextUtils.truncateReadme(emoji)
    assertEquals(131_072, emojiResult.text.codePointCount(0, emojiResult.text.length))
    assertEquals(262_144, emojiResult.text.length)
    assertEquals(524_288, emojiResult.contentBytes)
    assertTrue(emojiResult.isTruncated)
    // 末尾必须是完整的代理对（不能用 Char 字面量表示 emoji）
    assertEquals("😀", emojiResult.text.substring(emojiResult.text.length - 2))
    assertEquals("😀".codePointAt(0), emojiResult.text.codePointBefore(emojiResult.text.length))
  }

  @Test
  fun truncateReadme_rejectsNegativeLimits() {
    assertThrows(IllegalArgumentException::class.java) {
      TextUtils.truncateReadme("abc", maxCodePoints = -1, maxBytes = 10)
    }
    assertThrows(IllegalArgumentException::class.java) {
      TextUtils.truncateReadme("abc", maxCodePoints = 10, maxBytes = -1)
    }
  }

  @Test
  fun isHttpsUrl_acceptsOnlyHttpsWithHost() {
    assertTrue(TextUtils.isHttpsUrl("https://example.com"))
    assertTrue(TextUtils.isHttpsUrl("https://example.com/path?q=1#frag"))
    assertTrue(TextUtils.isHttpsUrl("  https://sub.example.com:8443/a  "))
    assertTrue(TextUtils.isHttpsUrl("HTTPS://Example.COM/A"))

    assertFalse(TextUtils.isHttpsUrl(null))
    assertFalse(TextUtils.isHttpsUrl(""))
    assertFalse(TextUtils.isHttpsUrl("   "))
    assertFalse(TextUtils.isHttpsUrl("http://example.com"))
    assertFalse(TextUtils.isHttpsUrl("ftp://example.com"))
    assertFalse(TextUtils.isHttpsUrl("javascript:alert(1)"))
    assertFalse(TextUtils.isHttpsUrl("https://"))
    assertFalse(TextUtils.isHttpsUrl("https:///path"))
    assertFalse(TextUtils.isHttpsUrl("https://user@"))
    assertFalse(TextUtils.isHttpsUrl("https://example.com/has space"))
    assertFalse(TextUtils.isHttpsUrl("data:text/html,<html>"))
  }

  @Test
  fun isGitHubRepoUrl_checksGithubHttpsPrefix() {
    assertTrue(TextUtils.isGitHubRepoUrl("https://github.com/owner/repo"))
    assertTrue(TextUtils.isGitHubRepoUrl("HTTPS://GITHUB.COM/owner/repo"))
    assertFalse(TextUtils.isGitHubRepoUrl("https://github.com/"))
    assertFalse(TextUtils.isGitHubRepoUrl("http://github.com/owner/repo"))
    assertFalse(TextUtils.isGitHubRepoUrl("https://gitlab.com/owner/repo"))
    assertFalse(TextUtils.isGitHubRepoUrl("https://github.com.evil.example/owner/repo"))
    assertFalse(TextUtils.isGitHubRepoUrl("https://github.com/owner/repo with space"))
    assertFalse(TextUtils.isGitHubRepoUrl(null))
  }

  @Test
  fun topicsJson_roundTripAndValidation() {
    val topics = listOf("android", "kotlin", "离线优先", "a\"b")
    val encoded = TextUtils.encodeTopics(topics)
    assertEquals("[\"android\",\"kotlin\",\"离线优先\",\"a\\\"b\"]", encoded)
    assertEquals(topics, TextUtils.parseTopics(encoded))
    assertTrue(TextUtils.isValidTopicsJson(encoded))
    assertTrue(TextUtils.isValidTopicsJson("[]"))
    assertTrue(TextUtils.isValidTopicsJson("  [\"a\", \"b\"] "))

    assertFalse(TextUtils.isValidTopicsJson(""))
    assertFalse(TextUtils.isValidTopicsJson("not json"))
    assertFalse(TextUtils.isValidTopicsJson("{}"))
    assertFalse(TextUtils.isValidTopicsJson("\"android\""))
    assertFalse(TextUtils.isValidTopicsJson("[1, 2]"))
    assertFalse(TextUtils.isValidTopicsJson("[\"a\", null]"))
    assertFalse(TextUtils.isValidTopicsJson("[" + "\"x\"," .repeat(2000) + "\"x\"]"))
    assertEquals(emptyList<String>(), TextUtils.parseTopics("not json"))
    assertEquals(emptyList<String>(), TextUtils.parseTopics("{}"))
  }

  @Test
  fun topicsJson_limit4096Chars() {
    val maxOk = "[" + (0 until 680).joinToString(",") { "\"${"x".repeat(3)}\"" } + "]"
    // 构造接近 4096 字符边界的有效数组
    assertTrue(maxOk.length <= TextUtils.TOPICS_JSON_MAX_LENGTH)
    assertTrue(TextUtils.isValidTopicsJson(maxOk))
    val overLimit = "[" + "\"x\",".repeat(1100) + "\"x\"]"
    assertTrue(overLimit.length > TextUtils.TOPICS_JSON_MAX_LENGTH)
    assertFalse(TextUtils.isValidTopicsJson(overLimit))
  }

  @Test
  fun shortError_collapsesWhitespaceAndTruncates() {
    assertEquals("network timeout", TextUtils.shortError("network timeout"))
    assertEquals("a b c", TextUtils.shortError("  a \n\t b\r\n c  "))
    assertEquals("", TextUtils.shortError(null))
    assertEquals("", TextUtils.shortError("   "))
    assertEquals("x".repeat(500), TextUtils.shortError("x".repeat(900)))
    assertEquals(500, TextUtils.shortError("y".repeat(900), 500).length)
    assertEquals("abc", TextUtils.shortError("abc", 3))
    // 多字节字符按 UTF-16 截断后码点数不超过 500
    val cjk = TextUtils.shortError("汉".repeat(600))
    assertEquals(500, cjk.length)
    assertEquals(500, cjk.codePointCount(0, cjk.length))
  }
}
