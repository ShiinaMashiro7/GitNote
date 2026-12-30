package com.gitnote.app.core.common

/** 统一的失败类型；网络/数据层负责把异常映射到这些可展示的类别。 */
sealed class AppError(message: String, cause: Throwable? = null) : Exception(message, cause) {
  data object Offline : AppError("网络不可用")
  data object Unauthorized : AppError("需要登录 GitHub")
  data object NotFound : AppError("内容不存在或已被删除")
  data object Timeout : AppError("请求超时")
  data object Cancelled : AppError("已取消")
  data object NoAiKey : AppError("尚未配置 AI Key")
  data object NotConfigured : AppError("此功能在当前构建中未配置")
  data class Http(val code: Int, val detail: String? = null) : AppError("请求失败（HTTP $code）")
  data class RateLimited(val resetAt: Long? = null, val detail: String? = null) :
    AppError("请求过于频繁，请稍后再试")
  data class Validation(val reason: String) : AppError(reason)
  data class Unknown(val errorCause: Throwable) :
    AppError(errorCause.message ?: "发生未知错误", errorCause)

  companion object {
    /** 仓库确实没有 README 时的 Validation reason；UI 会映射成专门文案。 */
    const val README_MISSING: String = "README_MISSING"
    const val LOCAL_TRANSLATION_PACK_MISSING = "LOCAL_TRANSLATION_PACK_MISSING"
  }
}

sealed interface AppResult<out T> {
  data class Success<T>(val value: T) : AppResult<T>
  data class Failure(val error: AppError) : AppResult<Nothing>
}

val AppResult<*>.isSuccess: Boolean
  get() = this is AppResult.Success

val AppResult<*>.isFailure: Boolean
  get() = this is AppResult.Failure

fun <T> AppResult<T>.getOrNull(): T? = (this as? AppResult.Success)?.value

fun <T> AppResult<T>.errorOrNull(): AppError? = (this as? AppResult.Failure)?.error

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> =
  when (this) {
    is AppResult.Success -> AppResult.Success(transform(value))
    is AppResult.Failure -> this
  }

inline fun <T, R> AppResult<T>.flatMap(transform: (T) -> AppResult<R>): AppResult<R> =
  when (this) {
    is AppResult.Success -> transform(value)
    is AppResult.Failure -> this
  }

inline fun <T> AppResult<T>.onSuccess(action: (T) -> Unit): AppResult<T> {
  if (this is AppResult.Success) action(value)
  return this
}

inline fun <T> AppResult<T>.onFailure(action: (AppError) -> Unit): AppResult<T> {
  if (this is AppResult.Failure) action(error)
  return this
}

fun <T> runCatchingApp(block: () -> T): AppResult<T> =
  try {
    AppResult.Success(block())
  } catch (e: AppError) {
    AppResult.Failure(e)
  } catch (e: kotlinx.coroutines.CancellationException) {
    throw e
  } catch (e: Throwable) {
    AppResult.Failure(AppError.Unknown(e))
  }

suspend fun <T> runCatchingSuspend(block: suspend () -> T): AppResult<T> =
  try {
    AppResult.Success(block())
  } catch (e: AppError) {
    AppResult.Failure(e)
  } catch (e: kotlinx.coroutines.CancellationException) {
    throw e
  } catch (e: Throwable) {
    AppResult.Failure(AppError.Unknown(e))
  }
