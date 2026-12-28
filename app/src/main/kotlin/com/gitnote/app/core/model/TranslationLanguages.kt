package com.gitnote.app.core.model

/**
 * 当前支持的目标/源语言。AI 与本地翻译共用同一份白名单；本地翻译目前只覆盖英文与简体中文。
 *
 * 存储在设置里的值使用 BCP 47 风格的 [ZH_CN] / [EN]，ML Kit 使用短代码 `zh` / `en`。
 */
object TranslationLanguages {
  const val ZH_CN: String = "zh-CN"
  const val EN: String = "en"

  val SUPPORTED: List<String> = listOf(ZH_CN, EN)

  /** ML Kit 内置模型语言：英文无需也不会下载语言包（官方 TranslateRemoteModel 文档）。 */
  val BUILT_IN: Set<String> = setOf(EN)

  fun isSupported(tag: String): Boolean = tag.trim() in SUPPORTED

  fun isBuiltIn(tag: String): Boolean = normalize(tag) in BUILT_IN

  fun needsDownload(tag: String): Boolean = isSupported(tag) && !isBuiltIn(tag)

  /** 不支持的已存值回退到简体中文，避免界面/翻译使用无效语言。 */
  fun normalize(tag: String): String = tag.trim().takeIf { it in SUPPORTED } ?: ZH_CN

  fun mlKitCode(tag: String): String = if (normalize(tag) == EN) "en" else "zh"

  fun fromMlKitCode(code: String): String? =
    when (code.trim().lowercase()) {
      "zh", "zh-cn", "zh-hans" -> ZH_CN
      "en" -> EN
      else -> null
    }
}
