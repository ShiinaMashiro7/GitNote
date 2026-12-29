package com.gitnote.app.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** 翻译入口的配置判定：只看当前引擎所需依赖，并区分两种资源都缺失的情况。 */
class TranslationReadinessTest {

  @Test
  fun aiEngine_requiresKey_regardlessOfLocalPack() {
    assertEquals(
      TranslationReadiness.READY,
      translationReadinessFor(TranslationEngine.AI, aiKeyConfigured = true, chinesePackDownloaded = false),
    )
    assertEquals(
      TranslationReadiness.NO_AI_KEY,
      translationReadinessFor(TranslationEngine.AI, aiKeyConfigured = false, chinesePackDownloaded = true),
    )
    assertEquals(
      TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK,
      translationReadinessFor(TranslationEngine.AI, aiKeyConfigured = false, chinesePackDownloaded = false),
    )
  }

  @Test
  fun localEngine_requiresChinesePack_regardlessOfAiKey() {
    assertEquals(
      TranslationReadiness.READY,
      translationReadinessFor(TranslationEngine.LOCAL, aiKeyConfigured = false, chinesePackDownloaded = true),
    )
    assertEquals(
      TranslationReadiness.MISSING_LOCAL_PACK,
      translationReadinessFor(TranslationEngine.LOCAL, aiKeyConfigured = true, chinesePackDownloaded = false),
    )
    assertEquals(
      TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK,
      translationReadinessFor(TranslationEngine.LOCAL, aiKeyConfigured = false, chinesePackDownloaded = false),
    )
  }
}
