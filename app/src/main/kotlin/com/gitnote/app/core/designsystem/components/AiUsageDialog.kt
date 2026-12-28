package com.gitnote.app.core.designsystem.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.gitnote.app.R
import com.gitnote.app.core.common.formatTokenCount
import com.gitnote.app.core.common.formatUsd
import com.gitnote.app.core.designsystem.theme.GitNoteBody
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.model.AiUsageNotice

/**
 * 单次 AI 调用完成后的用量提示框（翻译 / AI 速览共用）。
 *
 * - 只展示服务商实际返回的字段：`tokensIn` / `tokensOut` 缺失的项不显示，两者都缺失时说明
 *   “服务商未返回本次用量信息”；`costUsd` 为 null 时说明“服务商未返回费用信息”，不估算、
 *   不套用本地模型价格。
 * - 缓存命中不会构造 [AiUsageNotice]，因此不会弹出本对话框，也不会出现“0 花费”的误导。
 *
 * @param title 已由调用方本地化的标题（如“翻译完成”“速览已生成”）。
 * @param notice 本次真实生成返回的用量；字段为 null 表示服务商未返回。
 * @param onDismiss 点击“知道了”、点遮罩或系统返回时关闭。
 */
@Composable
fun AiUsageDialog(
  title: String,
  notice: AiUsageNotice,
  onDismiss: () -> Unit,
) {
  // 防御异常值：负数/非有限数不算服务商返回的有效费用。
  val costUsd = notice.costUsd?.takeIf { it.isFinite() && it >= 0.0 }
  val totalTokens = notice.totalTokens
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = title,
        color = GitNoteInk,
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(modifier = Modifier.fillMaxWidth()) {
        if (totalTokens == null) {
          Text(
            text = stringResource(R.string.ai_usage_tokens_unavailable),
            color = GitNoteMuted,
            fontSize = 13.sp,
            lineHeight = 20.sp,
          )
        } else {
          notice.tokensIn?.let { tokensIn ->
            UsageRow(
              label = stringResource(R.string.ai_usage_tokens_in),
              value = formatTokenCount(tokensIn.toLong()),
            )
          }
          notice.tokensOut?.let { tokensOut ->
            UsageRow(
              label = stringResource(R.string.ai_usage_tokens_out),
              value = formatTokenCount(tokensOut.toLong()),
            )
          }
          UsageRow(
            label = stringResource(R.string.ai_usage_tokens_total),
            value = formatTokenCount(totalTokens),
          )
        }
        Spacer(Modifier.height(10.dp))
        DividerLine(modifier = Modifier.fillMaxWidth(), color = GitNoteLine)
        Spacer(Modifier.height(10.dp))
        if (costUsd != null) {
          UsageRow(
            label = stringResource(R.string.ai_usage_cost_label),
            value = formatUsd(costUsd),
          )
        } else {
          Text(
            text = stringResource(R.string.ai_usage_cost_unavailable),
            color = GitNoteMuted,
            fontSize = 13.sp,
            lineHeight = 20.sp,
          )
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text(
          text = stringResource(R.string.ai_usage_confirm),
          color = GitNoteRed,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
        )
      }
    },
    containerColor = GitNoteSurface,
    shape = RoundedCornerShape(20.dp),
  )
}

@Composable
private fun UsageRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      color = GitNoteBody,
      fontSize = 14.sp,
      lineHeight = 21.sp,
      modifier = Modifier.weight(1f),
    )
    Text(
      text = value,
      color = GitNoteInk,
      fontSize = 14.sp,
      lineHeight = 21.sp,
      fontWeight = FontWeight.SemiBold,
    )
  }
}
