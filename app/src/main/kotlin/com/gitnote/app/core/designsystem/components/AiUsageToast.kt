package com.gitnote.app.core.designsystem.components

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.gitnote.app.R
import com.gitnote.app.core.common.formatTokenCount
import com.gitnote.app.core.common.formatUsd
import com.gitnote.app.core.model.AiUsageNotice

/**
 * AI 用量的小提示（系统 Toast，自动消失、无需点击）。
 *
 * - 只在有成功生成结果时展示；[onShown] 在触发 Toast 后立即调用，用于清空一次性通知。
 * - 文案保持简短：`AI 速览：1,234 token · $0.001234 USD`；服务商未返回的字段不显示，
 *   两者都没有时提示“服务商未返回用量信息”。
 * - 金额仅来自服务商返回的 `usage.cost`；未返回时不估算、不套用本地价格。
 */
@Composable
fun AiUsageToastEffect(
  notice: AiUsageNotice?,
  prefix: String,
  onShown: () -> Unit,
) {
  if (notice == null) return
  val context = LocalContext.current
  val cost = notice.costUsd?.takeIf { it.isFinite() && it >= 0.0 }
  val totalTokens = notice.totalTokens
  val message =
    when {
      totalTokens != null && cost != null ->
        stringResource(R.string.ai_usage_toast_tokens_cost, prefix, formatTokenCount(totalTokens), formatUsd(cost))
      totalTokens != null ->
        stringResource(R.string.ai_usage_toast_tokens_only, prefix, formatTokenCount(totalTokens))
      cost != null -> stringResource(R.string.ai_usage_toast_cost_only, prefix, formatUsd(cost))
      else -> stringResource(R.string.ai_usage_toast_unknown, prefix)
    }
  val latestOnShown by rememberUpdatedState(onShown)
  LaunchedEffect(notice) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    latestOnShown()
  }
}
