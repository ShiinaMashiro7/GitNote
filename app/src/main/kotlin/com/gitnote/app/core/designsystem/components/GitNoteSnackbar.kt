package com.gitnote.app.core.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSurface

/**
 * GitNote 统一的 Snackbar 皮肤：白色圆角卡片、描边与轻阴影，正文用墨色，操作（如“撤销”）用品牌红。
 * 不使用 Material 默认的深色反色条，避免“已刷新”“项目已隐藏”等提示与浅色主题割裂。
 * 页面只负责把 Host 对齐到顶部/底部；边距由这里统一处理。
 */
@Composable
fun GitNoteSnackbarHost(
  hostState: SnackbarHostState,
  modifier: Modifier = Modifier,
) {
  SnackbarHost(hostState = hostState, modifier = modifier) { data ->
    Surface(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).widthIn(max = 420.dp),
      shape = RoundedCornerShape(14.dp),
      color = GitNoteSurface,
      contentColor = GitNoteInk,
      border = BorderStroke(1.dp, GitNoteLine),
      shadowElevation = 8.dp,
      tonalElevation = 0.dp,
    ) {
      Row(
        modifier = Modifier.heightIn(min = 44.dp).padding(
          start = 16.dp,
          end = if (data.visuals.actionLabel == null) 16.dp else 6.dp,
          top = 10.dp,
          bottom = 10.dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = data.visuals.message,
          modifier = if (data.visuals.actionLabel == null) Modifier else Modifier.weight(1f, fill = false),
          color = GitNoteInk,
          fontSize = 13.5.sp,
          lineHeight = 19.sp,
          fontWeight = FontWeight.Medium,
        )
        data.visuals.actionLabel?.let { actionLabel ->
          TextButton(
            onClick = { data.performAction() },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            colors =
              ButtonDefaults.textButtonColors(
                contentColor = GitNoteRed,
              ),
          ) {
            Text(
              text = actionLabel,
              fontSize = 13.sp,
              lineHeight = 18.sp,
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }
    }
  }
}
