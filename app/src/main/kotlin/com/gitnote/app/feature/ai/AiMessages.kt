package com.gitnote.app.feature.ai

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError

/**
 * 把数据层/仓库层的 [AppError] 映射成 AI 功能的中文提示。
 * 不拼接异常 message（可能包含服务端细节或敏感信息），只使用固定文案。
 */
@Composable
internal fun aiErrorText(error: AppError): String =
  when (error) {
    AppError.Offline -> stringResource(R.string.ai_error_offline)
    AppError.Timeout -> stringResource(R.string.ai_error_timeout)
    is AppError.RateLimited -> stringResource(R.string.ai_error_rate_limited)
    AppError.NoAiKey -> stringResource(R.string.ai_error_no_key)
    AppError.Unauthorized -> stringResource(R.string.ai_error_unauthorized)
    AppError.NotFound -> stringResource(R.string.ai_error_not_found)
    AppError.Cancelled -> stringResource(R.string.ai_error_cancelled)
    AppError.NotConfigured -> stringResource(R.string.ai_error_not_configured)
    is AppError.Http -> stringResource(R.string.ai_error_http, error.code)
    is AppError.Validation ->
      if (error.reason == AppError.README_MISSING) {
        stringResource(R.string.ai_error_readme_missing)
      } else {
        stringResource(R.string.ai_error_validation, error.reason)
      }
    is AppError.Unknown -> stringResource(R.string.ai_error_unknown)
  }
