package com.gitnote.app.feature.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import kotlinx.coroutines.CancellationException

/**
 * 调用已经返回 [AppResult] 的仓库方法，只把意外抛出的异常映射为 [AppResult.Failure]。
 *
 * 与 `runCatchingSuspend { repository.xxx() }` 的区别：后者会把 `AppResult<T>` 再包一层
 * `AppResult<AppResult<T>>`；这里直接保留仓库的失败类型（如 [AppError.Validation]），
 * 并透传协程取消，供 ViewModel 的取消/离开逻辑使用。
 */
internal suspend fun <T> runAiCall(block: suspend () -> AppResult<T>): AppResult<T> =
  try {
    block()
  } catch (e: CancellationException) {
    throw e
  } catch (e: AppError) {
    AppResult.Failure(e)
  } catch (e: Throwable) {
    AppResult.Failure(AppError.Unknown(e))
  }
