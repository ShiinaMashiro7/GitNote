package com.gitnote.app.feature.settings

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import kotlinx.coroutines.CancellationException

/** 调用仓库的设置方法：保留其 AppResult，只把意外异常映射为 Failure 并透传取消。 */
internal suspend fun <T> runSettingsCall(block: suspend () -> AppResult<T>): AppResult<T> =
  try {
    block()
  } catch (e: CancellationException) {
    throw e
  } catch (e: AppError) {
    AppResult.Failure(e)
  } catch (e: Throwable) {
    AppResult.Failure(AppError.Unknown(e))
  }
