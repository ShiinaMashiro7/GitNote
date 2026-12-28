package com.gitnote.app.core.designsystem.markdown

import org.junit.Assert.assertEquals
import org.junit.Test

/** 纯 JVM 单测：HTML 实体解码。 */
class MarkdownHtmlEntitiesTest {
  @Test
  fun decodesBasicNamedEntities() {
    assertEquals("&", MarkdownHtmlEntities.decode("&amp;"))
    assertEquals("<", MarkdownHtmlEntities.decode("&lt;"))
    assertEquals(">", MarkdownHtmlEntities.decode("&gt;"))
    assertEquals("\"", MarkdownHtmlEntities.decode("&quot;"))
    assertEquals("'", MarkdownHtmlEntities.decode("&apos;"))
    assertEquals("\u00A0", MarkdownHtmlEntities.decode("&nbsp;"))
  }

  @Test
  fun decodesCommonNamedEntities() {
    assertEquals("© ® ™", MarkdownHtmlEntities.decode("&copy; &reg; &trade;"))
    assertEquals("— – … ·", MarkdownHtmlEntities.decode("&mdash; &ndash; &hellip; &middot;"))
    assertEquals("← → ↑ ↓ ↔", MarkdownHtmlEntities.decode("&larr; &rarr; &uarr; &darr; &harr;"))
    assertEquals("× ÷ ± ° € £ ¥", MarkdownHtmlEntities.decode("&times; &divide; &plusmn; &deg; &euro; &pound; &yen;"))
    assertEquals("“quotes” ‘single’", MarkdownHtmlEntities.decode("&ldquo;quotes&rdquo; &lsquo;single&rsquo;"))
    assertEquals("α β γ Ω π", MarkdownHtmlEntities.decode("&alpha; &beta; &gamma; &Omega; &pi;"))
    assertEquals("≤ ≥ ≠ ∞", MarkdownHtmlEntities.decode("&le; &ge; &ne; &infin;"))
    assertEquals("✓ ✗ ★", MarkdownHtmlEntities.decode("&check; &cross; &starf;"))
  }

  @Test
  fun decodesDecimalAndHexNumericEntities() {
    assertEquals("A", MarkdownHtmlEntities.decode("&#65;"))
    assertEquals("©", MarkdownHtmlEntities.decode("&#169;"))
    assertEquals("©", MarkdownHtmlEntities.decode("&#xA9;"))
    assertEquals("©", MarkdownHtmlEntities.decode("&#X00a9;"))
    assertEquals("😀", MarkdownHtmlEntities.decode("&#x1F600;"))
    assertEquals("中", MarkdownHtmlEntities.decode("&#20013;"))
  }

  @Test
  fun invalidNumericEntitiesBecomeReplacementCharacter() {
    assertEquals("\uFFFD", MarkdownHtmlEntities.decode("&#0;"))
    assertEquals("\uFFFD", MarkdownHtmlEntities.decode("&#x110000;"))
    assertEquals("\uFFFD", MarkdownHtmlEntities.decode("&#xD800;"))
  }

  @Test
  fun unknownEntitiesAndMissingSemicolonAreLeftAlone() {
    assertEquals("&bogus;", MarkdownHtmlEntities.decode("&bogus;"))
    assertEquals("&amp", MarkdownHtmlEntities.decode("&amp"))
    assertEquals("?a=1&copy=2", MarkdownHtmlEntities.decode("?a=1&copy=2"))
    assertEquals("&#xZZ;", MarkdownHtmlEntities.decode("&#xZZ;"))
    assertEquals("plain text", MarkdownHtmlEntities.decode("plain text"))
  }

  @Test
  fun decodesMultipleEntitiesInOneString() {
    assertEquals(
      "A & B < C \"quoted\" ©",
      MarkdownHtmlEntities.decode("A &amp; B &lt; C &quot;quoted&quot; &copy;"),
    )
  }

  @Test
  fun handlesHexPrefixCaseInsensitivelyAndLargeHex() {
    assertEquals("€", MarkdownHtmlEntities.decode("&#x20AC;"))
    assertEquals("€", MarkdownHtmlEntities.decode("&#x20ac;"))
    assertEquals("😀", MarkdownHtmlEntities.decode("&#x0001F600;"))
  }
}
