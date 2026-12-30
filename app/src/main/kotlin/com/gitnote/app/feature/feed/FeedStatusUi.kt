package com.gitnote.app.feature.feed

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.designsystem.components.OfflineBanner
import com.gitnote.app.core.designsystem.components.StaleBanner

/**
 * 发现 / 热门 / 搜索共用的列表错误文案。
 *
 * 初始加载失败、已有缓存时刷新失败、加载更多失败三类都走同一套 [AppError] 映射：
 * 超时、离线、限流、未授权和 HTTP 错误不再被合并成一句笼统的“失败”。
 */
@Composable
internal fun feedErrorText(error: AppError): String =
  when (error) {
    AppError.Offline -> stringResource(R.string.feed_error_offline)
    AppError.Timeout -> stringResource(R.string.feed_error_timeout)
    is AppError.RateLimited -> stringResource(R.string.feed_error_rate_limited)
    AppError.Unauthorized -> stringResource(R.string.feed_error_unauthorized)
    AppError.NotFound -> stringResource(R.string.feed_error_not_found)
    is AppError.Http -> stringResource(R.string.feed_error_http, error.code)
    else -> stringResource(R.string.feed_error_unknown)
  }

/**
 * 已有缓存时刷新失败的提示条：保留错误类型，并在右侧提供“重试”。
 *
 * [AppError.Cancelled] 不展示（用户主动切走导致的取消不是失败）；
 * 其余未单独列出的类型统一显示“刷新失败，显示已缓存内容”。
 */
@Composable
internal fun FeedRefreshErrorBanner(
  error: AppError?,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val retry = stringResource(R.string.gn_action_retry)
  when (error) {
    null, AppError.Cancelled -> Unit
    AppError.Offline ->
      OfflineBanner(
        modifier = modifier,
        text = stringResource(R.string.feed_banner_offline),
        actionLabel = retry,
        onAction = onRetry,
      )
    AppError.Timeout ->
      StaleBanner(
        modifier = modifier,
        text = stringResource(R.string.feed_banner_refresh_timeout),
        actionLabel = retry,
        onAction = onRetry,
      )
    is AppError.RateLimited ->
      StaleBanner(
        modifier = modifier,
        text = stringResource(R.string.feed_banner_refresh_rate_limited),
        actionLabel = retry,
        onAction = onRetry,
      )
    AppError.Unauthorized ->
      StaleBanner(
        modifier = modifier,
        text = stringResource(R.string.feed_banner_refresh_unauthorized),
        actionLabel = retry,
        onAction = onRetry,
      )
    is AppError.Http ->
      StaleBanner(
        modifier = modifier,
        text = stringResource(R.string.feed_banner_refresh_http, error.code),
        actionLabel = retry,
        onAction = onRetry,
      )
    else ->
      StaleBanner(
        modifier = modifier,
        text = stringResource(R.string.feed_banner_refresh_failed),
        actionLabel = retry,
        onAction = onRetry,
      )
  }
}

/** 加载更多失败时页脚文案；超时 / 离线 / 限流等给出对应原因，点击重试。 */
@Composable
internal fun feedLoadMoreErrorText(error: AppError?): String =
  when (error) {
    AppError.Timeout -> stringResource(R.string.feed_load_more_timeout)
    AppError.Offline -> stringResource(R.string.feed_load_more_offline)
    is AppError.RateLimited -> stringResource(R.string.feed_load_more_rate_limited)
    AppError.Unauthorized -> stringResource(R.string.feed_load_more_unauthorized)
    is AppError.Http -> stringResource(R.string.feed_load_more_http, error.code)
    else -> stringResource(R.string.feed_load_more_failed)
  }
