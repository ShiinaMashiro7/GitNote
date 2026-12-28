package com.gitnote.app.data.translation

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.TranslationLanguages
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Google ML Kit 端侧翻译后端。
 *
 * - 语言包通过 [RemoteModelManager] 显式下载/删除，下载条件不加 Wi-Fi 限制（由用户主动触发）。
 * - 翻译器按 (源语言 → 目标语言) 复用；下载/删除/翻译成功后清理缓存客户端，确保新模型生效。
 * - ML Kit 模型下载由 Google Play 服务完成，不走 App 的 OkHttp 代理（见网络设置说明）。
 * - 仅支持英文与简体中文（ML Kit 对这两个方向都以英语为枢轴）。
 */
class MlKitLocalTranslationBackend(
  private val modelManagerProvider: () -> RemoteModelManager = { RemoteModelManager.getInstance() },
) : LocalTranslationBackend {

  private val translators = ConcurrentHashMap<String, Translator>()

  override suspend fun downloadedLanguages(): AppResult<Set<String>> =
    guard {
      val models = modelManagerProvider().getDownloadedModels(TranslateRemoteModel::class.java).await()
      // 英文是 ML Kit 内置模型，getDownloadedModels 会一直返回它；它不是可下载/可删除的语言包。
      AppResult.Success(
        models.mapNotNull { TranslationLanguages.fromMlKitCode(it.language) }
          .filterNot { TranslationLanguages.isBuiltIn(it) }
          .toSet(),
      )
    }

  override suspend fun download(languageTag: String): AppResult<Unit> =
    guard {
      val error = validateLocalLanguage(languageTag)
      if (error != null) return@guard AppResult.Failure(AppError.Validation(error))
      if (TranslationLanguages.isBuiltIn(languageTag)) {
        return@guard AppResult.Failure(AppError.Validation("英语是 ML Kit 内置模型，无需下载或删除"))
      }
      val model = remoteModel(languageTag)
      val conditions = DownloadConditions.Builder().build()
      val task = modelManagerProvider().download(model, conditions)
      // 系统 DownloadManager 在弱网/无网络时可能长时间停在重试，任务既不成功也不失败；
      // 超时后先重新检查模型是否已在后台落盘，否则返回超时让界面恢复正常并可再次点击下载。
      val result = withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) { task.awaitUnit() }
      val completed =
        when (result) {
          null -> {
            val downloaded = withTimeoutOrNull(10_000L) { modelManagerProvider().isModelDownloaded(model).awaitAppResult() }
            if (downloaded is AppResult.Success && downloaded.value) {
              AppResult.Success(Unit)
            } else {
              AppResult.Failure(AppError.Timeout)
            }
          }
          else -> result
        }
      when (completed) {
        is AppResult.Failure -> completed
        is AppResult.Success -> {
          resetTranslators()
          AppResult.Success(Unit)
        }
      }
    }

  override suspend fun delete(languageTag: String): AppResult<Unit> =
    guard {
      val error = validateLocalLanguage(languageTag)
      if (error != null) return@guard AppResult.Failure(AppError.Validation(error))
      if (TranslationLanguages.isBuiltIn(languageTag)) {
        return@guard AppResult.Failure(AppError.Validation("英语是 ML Kit 内置模型，无需下载或删除"))
      }
      resetTranslators()
      val task = modelManagerProvider().deleteDownloadedModel(remoteModel(languageTag))
      task.awaitUnit()
    }

  override suspend fun translate(
    text: String,
    sourceLanguage: String,
    targetLanguage: String,
  ): AppResult<String> =
    guard {
      if (text.isBlank()) return@guard AppResult.Success(text)
      val source = TranslationLanguages.normalize(sourceLanguage)
      val target = TranslationLanguages.normalize(targetLanguage)
      if (source == target) return@guard AppResult.Success(text)
      val translator = translatorFor(source, target)
      val translated = translator.translate(text).await()
      if (translated.isBlank()) {
        AppResult.Failure(AppError.Validation("本地翻译返回内容为空"))
      } else {
        AppResult.Success(translated)
      }
    }

  private fun remoteModel(languageTag: String): TranslateRemoteModel =
    TranslateRemoteModel.Builder(TranslationLanguages.mlKitCode(languageTag)).build()

  private fun translatorFor(source: String, target: String): Translator {
    val key = "${TranslationLanguages.mlKitCode(source)}>${TranslationLanguages.mlKitCode(target)}"
    return translators.getOrPut(key) {
      val options =
        TranslatorOptions.Builder()
          .setSourceLanguage(mlKitLanguage(source))
          .setTargetLanguage(mlKitLanguage(target))
          .build()
      Translation.getClient(options)
    }
  }

  private fun mlKitLanguage(languageTag: String): String =
    if (TranslationLanguages.normalize(languageTag) == TranslationLanguages.ZH_CN) {
      TranslateLanguage.CHINESE
    } else {
      TranslateLanguage.ENGLISH
    }

  private fun resetTranslators() {
    val clients = translators.values.toList()
    translators.clear()
    for (client in clients) {
      runCatching { client.close() }
    }
  }

  private suspend fun <T> guard(block: suspend () -> AppResult<T>): AppResult<T> =
    try {
      block()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Throwable) {
      AppResult.Failure(e.toLocalTranslationError())
    }

  private suspend fun <T> Task<T>.await(): T =
    suspendCancellableCoroutine { continuation ->
      addOnSuccessListener { value ->
        if (continuation.isActive) continuation.resume(value)
      }
      addOnFailureListener { error ->
        if (continuation.isActive) continuation.resumeWith(Result.failure(error))
      }
    }

  private suspend fun <T> Task<T>.awaitAppResult(): AppResult<T> =
    try {
      AppResult.Success(await())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Throwable) {
      AppResult.Failure(e.toLocalTranslationError())
    }

  private suspend fun Task<Void>.awaitUnit(): AppResult<Unit> =
    when (val result = awaitAppResult()) {
      is AppResult.Success -> AppResult.Success(Unit)
      is AppResult.Failure -> result
    }

  private companion object {
    /** 35 MB 左右的模型在慢速网络下可能超过两分钟；超时后任务可能仍在后台继续。 */
    const val DOWNLOAD_TIMEOUT_MS: Long = 120_000L
  }
}
