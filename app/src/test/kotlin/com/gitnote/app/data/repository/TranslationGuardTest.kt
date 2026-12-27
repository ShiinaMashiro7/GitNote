package com.gitnote.app.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** README 翻译保护：代码/链接占位符在发送模型前后保持逐字一致，占位符被改写即判为失败。 */
class TranslationGuardTest {

  @Test
  fun fencedCodeBlock_isReplacedAndRestoredExactly() {
    val readme =
      """
      # Title

      Some explanation.

      ```kotlin
      fun main() {
        println("hi")
      }
      ```

      End.
      """
        .trimIndent()
    val guard = TranslationGuard.protect(readme)
    assertFalse(guard.protectedText.contains("fun main()"))
    assertTrue(guard.protectedText.contains("⟦GN:0⟧"))
    // 模拟模型翻译正文但原样保留占位符
    val translated = guard.protectedText.replace("Some explanation.", "一些说明").replace("End.", "结束")
    val restored = guard.restore(translated)
    assertNotNull(restored)
    assertTrue(restored!!.contains("```kotlin\nfun main() {\n  println(\"hi\")\n}\n```"))
    assertTrue(restored.contains("一些说明"))
    assertTrue(restored.contains("结束"))
  }

  @Test
  fun inlineCode_andLinkDestination_arePreservedWhileAltTextCanChange() {
    val readme = "Use `git status` and read [the guide](https://example.com/docs/setup) first."
    val guard = TranslationGuard.protect(readme)
    assertTrue(guard.protectedText.contains("`git status`").not())
    assertTrue(guard.protectedText.contains("https://example.com/docs/setup").not())
    val translated =
      guard.protectedText
        .replace("Use ", "使用 ")
        .replace("first.", "开始。")
        .replace("[the guide]", "[指南]")
    val restored = guard.restore(translated)!!
    assertTrue(restored.contains("`git status`"))
    assertTrue(restored.contains("[指南](https://example.com/docs/setup)"))
    assertTrue(restored.contains("使用 "))
    assertTrue(restored.contains("开始。"))
  }

  @Test
  fun bareUrl_isProtected() {
    val guard = TranslationGuard.protect("See https://example.com/a?b=1 for details.")
    assertTrue(guard.protectedText.contains("⟦GN:0⟧"))
    assertFalse(guard.protectedText.contains("https://example.com"))
    val restored = guard.restore(guard.protectedText.replace("See ", "见 ").replace("for details.", "了解详情。"))!!
    assertTrue(restored.contains("https://example.com/a?b=1"))
  }

  @Test
  fun missingPlaceholder_invalidatesTranslation() {
    val guard = TranslationGuard.protect("Run `./gradlew test` now.")
    assertNull(guard.restore("立即运行任务。"))
  }

  @Test
  fun alteredPlaceholder_invalidatesTranslation() {
    val guard = TranslationGuard.protect("Run `./gradlew test` now.")
    val altered = guard.protectedText.replace("⟦GN:0⟧", "⟦GN:7⟧")
    assertNull(guard.restore(altered))
  }

  @Test
  fun extraUnknownPlaceholder_invalidatesTranslation() {
    val guard = TranslationGuard.protect("Run `./gradlew test` now.")
    val injected = guard.protectedText.replace("now.", "现在。 ⟦GN:99⟧")
    assertNull(guard.restore(injected))
  }

  @Test
  fun textWithoutProtectedContent_passesThroughUnlessItInjectsPlaceholder() {
    val guard = TranslationGuard.protect("A short English description.")
    assertEquals("一段简短的中文描述。", guard.restore("一段简短的中文描述。"))
    assertNull(guard.restore("一段描述 ⟦GN:1⟧"))
  }

  @Test
  fun duplicateContent_getsDistinctTokensAndRestoresBoth() {
    val guard = TranslationGuard.protect("A `x` B `x` C")
    assertTrue(guard.protectedText.contains("⟦GN:0⟧"))
    assertTrue(guard.protectedText.contains("⟦GN:1⟧"))
    assertEquals("甲 `x` 乙 `x` 丙", guard.restore(guard.protectedText.replace("A", "甲").replace("B", "乙").replace("C", "丙")))
  }
}
