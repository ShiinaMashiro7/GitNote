package com.gitnote.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadmePreferenceTest {

  @Test
  fun choose_prefersSimplifiedOverTraditionalOverDefault() {
    val simplified = listOf(
      "README.zh-CN.md",
      "README.zh-cn.md",
      "README_zh_CN.md",
      "README_zh-CN.md",
      "README.zh.md",
      "README_zh.md",
      "README-CN.md",
      "README_cn.md",
      "README.cn.md",
      "README.chinese.md",
      "README.zh-Hans.md",
      "README.zh-Hans-CN.md",
      "README.CHS.md",
      "README_sc.md",
      "README_ZH_cn.MD",
      "READMEzh.md",
      "README_zh_Hans_CN.markdown",
      "README.zh-CN.rst",
      "README.chinese-simplified.md",
    )
    for (name in simplified) {
      assertEquals("default README must lose to $name", name, ReadmePreference.choose(listOf("README.md", name)))
      assertEquals("order must not matter for $name", name, ReadmePreference.choose(listOf(name, "README.md")))
    }

    val traditional = listOf(
      "README.zh-TW.md",
      "README.zh-HK.md",
      "README.zh-Hant.md",
      "README_cht.md",
      "README_tw.md",
      "README_zh_Hant_TW.md",
      "README-CHT.md",
      "README_TC.md",
      "README.zh-MO.md",
      "README_hk.md",
      "README.chinese-traditional.md",
    )
    for (name in traditional) {
      assertEquals("default README must lose to $name", name, ReadmePreference.choose(listOf("README.md", name)))
      assertEquals(
        "simplified README must beat traditional $name",
        "README.zh-CN.md",
        ReadmePreference.choose(listOf(name, "README.zh-CN.md", "README.md")),
      )
    }

    assertEquals(
      "README.zh-CN.md",
      ReadmePreference.choose(listOf("README.md", "README.zh-TW.md", "README.zh-CN.md")),
    )
    assertEquals(
      "README.zh-Hans.md",
      ReadmePreference.choose(listOf("README.zh-Hant.md", "README.zh-Hans.md", "README.md")),
    )
    assertEquals(
      "README.zh-CN.md",
      ReadmePreference.choose(listOf("README.zh-Hant.md", "README.zh-Hans.md", "README.zh-CN.md")),
    )
  }

  @Test
  fun choose_handlesMixedCaseMarkersAndReturnsOriginalName() {
    assertEquals("ReadMe.Zh-Cn.Md", ReadmePreference.choose(listOf("ReadMe.Zh-Cn.Md", "readme.md")))
    assertEquals("readme_CN.MARKDOWN", ReadmePreference.choose(listOf("readme_CN.MARKDOWN")))
    assertEquals("README.TW.rst", ReadmePreference.choose(listOf("README.TW.rst", "readme.md")))
  }

  @Test
  fun choose_ignoresNonChineseLanguageVariants() {
    val ignored = listOf(
      "README.ja.md",
      "README.en.md",
      "README.en-US.md",
      "README.fr.md",
      "README.de.md",
      "README.es.md",
      "README.ko.md",
      "README.pt-BR.md",
      "README.ru.md",
      "README.zhx.md",
    )
    assertNull(ReadmePreference.choose(ignored))
    assertEquals("README.md", ReadmePreference.choose(ignored + "README.md"))
  }

  @Test
  fun choose_doesNotTreatSimplifiedOrTraditionalAloneAsChinese() {
    assertNull(ReadmePreference.choose(listOf("README.simplified.md")))
    assertNull(ReadmePreference.choose(listOf("README.traditional.md")))
    assertNull(ReadmePreference.choose(listOf("README.simplified.traditional.md")))
    assertEquals(
      "README.md",
      ReadmePreference.choose(listOf("README.simplified.md", "README.traditional.md", "README.md")),
    )
  }

  @Test
  fun choose_prefersMarkdownExtensionsThenOtherFormatsThenNoExtension() {
    assertEquals(
      "README.md",
      ReadmePreference.choose(listOf("README.txt", "README.rst", "README.adoc", "README.md")),
    )
    assertEquals(
      "README.markdown",
      ReadmePreference.choose(listOf("README.md", "README.markdown")),
    )
    assertEquals(
      "README.mdx",
      ReadmePreference.choose(listOf("README.mdx", "README.rst", "README.txt")),
    )

    val otherFormats = listOf(
      "README.rst",
      "README.adoc",
      "README.asciidoc",
      "README.org",
      "README.textile",
      "README.rdoc",
      "README.txt",
    )
    // 其它格式同层级，按文件名（忽略大小写）稳定排序 → adoc 最小。
    assertEquals("README.adoc", ReadmePreference.choose(otherFormats))
    assertEquals("README.rst", ReadmePreference.choose(listOf("README.txt", "README.rst")))
    assertEquals("README.txt", ReadmePreference.choose(listOf("README", "README.txt")))
    assertEquals("README", ReadmePreference.choose(listOf("README")))
    assertEquals("README.md", ReadmePreference.choose(listOf("README", "README.md")))
    assertEquals("ReadMe.MD", ReadmePreference.choose(listOf("ReadMe.MD")))
  }

  @Test
  fun choose_chineseVariantBeatsDefaultEvenWithLessCommonExtension() {
    assertEquals(
      "README.zh-CN.rst",
      ReadmePreference.choose(listOf("README.md", "README.zh-CN.rst")),
    )
    assertEquals(
      "README.zh-TW.txt",
      ReadmePreference.choose(listOf("README.md", "README.zh-TW.txt")),
    )
    // 简体优先于繁体，即使简体使用次级扩展名。
    assertEquals(
      "README.zh-CN.txt",
      ReadmePreference.choose(listOf("README.zh-TW.md", "README.zh-CN.txt")),
    )
    // 同一中文层级内，Markdown 扩展名优先。
    assertEquals(
      "README.zh-CN.md",
      ReadmePreference.choose(listOf("README.zh-CN.txt", "README.zh-CN.md")),
    )
  }

  @Test
  fun choose_ignoresNonReadmeUnknownAndPathEntries() {
    assertNull(ReadmePreference.choose(emptyList()))
    assertNull(
      ReadmePreference.choose(
        listOf(
          "notes.md",
          "CHANGELOG.md",
          "README_OLD.md",
          "README-old.md",
          "README.old.md",
          "READMEfoo.md",
          "README.html",
          "README.pdf",
          "README.md.bak",
          "README.md5",
          "docs/README.md",
          "README\\zh-CN.md",
          " README.md",
        ),
      ),
    )
    assertNull(ReadmePreference.choose(listOf("other.txt", "docs/")))
  }

  @Test
  fun choose_isDeterministicForCaseInsensitiveNameTies() {
    val names = listOf("README.TXT", "readme.rst", "README.RST")
    assertEquals(ReadmePreference.choose(names), ReadmePreference.choose(names.reversed()))
    // 忽略大小写排序：readme.rst 与 README.RST 同键，但都排在 readme.txt 前。
    assertEquals("README.RST", ReadmePreference.choose(names))

    val mdVariants = listOf("README.MD", "readme.md")
    assertEquals(ReadmePreference.choose(mdVariants), ReadmePreference.choose(mdVariants.reversed()))
    assertEquals("README.MD", ReadmePreference.choose(mdVariants))
  }

  @Test
  fun choose_acceptsChineseMarkersWithRepeatedOrMixedSeparators() {
    assertEquals("README.zh.CN.md", ReadmePreference.choose(listOf("README.zh.CN.md", "README.md")))
    assertEquals("README-zh_cn.md", ReadmePreference.choose(listOf("README-zh_cn.md", "README.md")))
    assertEquals("README_zh.TW.md", ReadmePreference.choose(listOf("README_zh.TW.md", "README.md")))
    assertEquals(
      "README.zh-CN.md",
      ReadmePreference.choose(listOf("README_zh.TW.md", "README.zh-CN.md", "README.md")),
    )
  }
}
