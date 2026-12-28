package com.gitnote.app.data.translation

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.TranslationLanguages

/**
 * 本地离线翻译后端（当前实现为 Google ML Kit 端侧翻译）。
 *
 * 语言标签使用 App 内的 `zh-CN` / `en`；模型按目标语言显式下载与删除。接口独立于 ML Kit，
 * 便于在 JVM 单元测试里注入假实现，也避免仓库层直接依赖 Android 任务 API。
 */
interface LocalTranslationBackend {
  /** 已下载的语言包（App 语言标签）。 */
  suspend fun downloadedLanguages(): AppResult<Set<String>>

  /** 下载某个语言包；成功后可在离线状态下翻译到该语言。 */
  suspend fun download(languageTag: String): AppResult<Unit>

  /** 删除某个语言包；不影响已缓存的译文。 */
  suspend fun delete(languageTag: String): AppResult<Unit>

  /** 翻译纯文本（已由 Markdown 翻译器拆分/保护结构）；source/target 为 App 语言标签。 */
  suspend fun translate(text: String, sourceLanguage: String, targetLanguage: String): AppResult<String>
}

/** 未注入本地翻译后端时使用（测试或非 Android 环境）：只返回未配置，不解析语言包。 */
object NoopLocalTranslationBackend : LocalTranslationBackend {
  private val unavailable: AppResult.Failure = AppResult.Failure(AppError.NotConfigured)

  override suspend fun downloadedLanguages(): AppResult<Set<String>> = unavailable

  override suspend fun download(languageTag: String): AppResult<Unit> = unavailable

  override suspend fun delete(languageTag: String): AppResult<Unit> = unavailable

  override suspend fun translate(text: String, sourceLanguage: String, targetLanguage: String): AppResult<String> =
    unavailable
}

internal fun Throwable.toLocalTranslationError(): AppError =
  when (this) {
    is AppError -> this
    is kotlinx.coroutines.CancellationException -> throw this
    is java.io.IOException -> AppError.Offline
    is IllegalArgumentException -> AppError.Validation(message ?: "本地翻译参数无效")
    else -> AppError.Validation("本地翻译不可用：${message ?: "请确认设备支持 Google Play 服务并重试"}")
  }

internal fun validateLocalLanguage(languageTag: String): String? {
  val tag = languageTag.trim()
  return if (TranslationLanguages.isSupported(tag)) null else "本地翻译目前仅支持简体中文与英文"
}
