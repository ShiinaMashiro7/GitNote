package com.gitnote.app.core.model

/**
 * 当前翻译引擎发起翻译前的最小依赖检查结果。
 *
 * 只表示“配置/语言包是否齐全”，不检查网络、Base URL 或缓存是否可用：
 * - AI 引擎需要已配置 API Key；
 * - 本地引擎需要已下载简体中文语言包（英文是 ML Kit 内置模型，无需下载）。
 *
 * 当两个资源都缺失时返回合并原因，便于界面明确告诉用户“没有 AI 也没有本地语言包”。
 */
enum class TranslationReadiness {
  READY,
  NO_AI_KEY,
  MISSING_LOCAL_PACK,
  NO_AI_KEY_AND_MISSING_LOCAL_PACK,
}

/** 纯函数形式的依赖判定，便于单测；仓库层只负责读取当前设置和语言包状态。 */
internal fun translationReadinessFor(
  engine: TranslationEngine,
  aiKeyConfigured: Boolean,
  chinesePackDownloaded: Boolean,
): TranslationReadiness =
  when (engine) {
    TranslationEngine.AI ->
      when {
        aiKeyConfigured -> TranslationReadiness.READY
        chinesePackDownloaded -> TranslationReadiness.NO_AI_KEY
        else -> TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK
      }
    TranslationEngine.LOCAL ->
      when {
        chinesePackDownloaded -> TranslationReadiness.READY
        aiKeyConfigured -> TranslationReadiness.MISSING_LOCAL_PACK
        else -> TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK
      }
  }
