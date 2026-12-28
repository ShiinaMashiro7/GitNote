package com.gitnote.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.designsystem.theme.GitNoteDanger
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoDeep
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSoft

@Composable
internal fun settingsErrorText(error: AppError): String =
  when (error) {
    AppError.Offline -> stringResource(R.string.settings_error_offline)
    AppError.Timeout -> stringResource(R.string.settings_error_timeout)
    AppError.NotConfigured -> stringResource(R.string.settings_error_not_configured)
    is AppError.Http -> stringResource(R.string.settings_error_http, error.code)
    is AppError.Validation ->
      error.reason.ifBlank { stringResource(R.string.settings_error_generic) }
    else -> stringResource(R.string.settings_error_generic)
  }

@Composable
internal fun SettingsNoticeBanner(text: String, modifier: Modifier = Modifier) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(GitNoteIndigoSoft)
        .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Text(
      text = text,
      color = GitNoteIndigoDeep,
      fontSize = 13.sp,
      lineHeight = 19.sp,
      fontWeight = FontWeight.Medium,
    )
  }
}

@Composable
internal fun SettingsErrorBanner(text: String, modifier: Modifier = Modifier) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(GitNoteSoft)
        .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Text(
      text = text,
      color = GitNoteDanger,
      fontSize = 13.sp,
      lineHeight = 19.sp,
      fontWeight = FontWeight.Medium,
    )
  }
}
