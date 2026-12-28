package com.gitnote.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.designsystem.components.LoadingState
import com.gitnote.app.core.designsystem.components.PrimaryButton
import com.gitnote.app.core.designsystem.components.ScreenTopBar
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.domain.repository.GitNoteRepository

@Composable
fun NetworkSettingsRoute(
  repository: GitNoteRepository,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: NetworkSettingsViewModel =
    viewModel(factory = NetworkSettingsViewModel.factory(repository))
  val state by viewModel.state.collectAsStateWithLifecycle()
  NetworkSettingsScreen(
    state = state,
    onBack = onBack,
    onEnabledChange = viewModel::onEnabledChange,
    onHostChange = viewModel::onHostChange,
    onPortChange = viewModel::onPortChange,
    onSave = viewModel::save,
    modifier = modifier,
  )
}

@Composable
internal fun NetworkSettingsScreen(
  state: NetworkSettingsUiState,
  onBack: () -> Unit,
  onEnabledChange: (Boolean) -> Unit,
  onHostChange: (String) -> Unit,
  onPortChange: (String) -> Unit,
  onSave: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    ScreenTopBar(
      title = stringResource(R.string.network_settings_title),
      onBack = onBack,
      showDivider = true,
    )
    if (!state.loaded) {
      LoadingState(modifier = Modifier.fillMaxWidth().weight(1f))
    } else {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .weight(1f)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 14.dp, bottom = 28.dp),
      ) {
        Text(
          text = stringResource(R.string.network_settings_heading),
          color = GitNoteInk,
          fontSize = 20.sp,
          lineHeight = 28.sp,
          fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
          text = stringResource(R.string.network_settings_intro),
          color = GitNoteMuted,
          fontSize = 13.sp,
          lineHeight = 21.sp,
        )
        Spacer(Modifier.height(16.dp))

        if (state.saved) {
          SettingsNoticeBanner(
            text =
              if (state.enabled) {
                stringResource(R.string.network_settings_saved_enabled, state.host, state.port.toIntOrNull() ?: 0)
              } else {
                stringResource(R.string.network_settings_saved_disabled)
              },
          )
          Spacer(Modifier.height(12.dp))
        }
        state.error?.let { error ->
          SettingsErrorBanner(text = settingsErrorText(error))
          Spacer(Modifier.height(12.dp))
        }

        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(16.dp))
              .background(GitNoteSoft)
              .toggleable(
                value = state.enabled,
                enabled = !state.saving,
                role = Role.Switch,
                onValueChange = onEnabledChange,
              )
              .padding(horizontal = 14.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.network_settings_enable_title),
              color = GitNoteInk,
              fontSize = 15.sp,
              lineHeight = 21.sp,
              fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
              text = stringResource(R.string.network_settings_enable_hint),
              color = GitNoteMuted,
              fontSize = 12.sp,
              lineHeight = 17.sp,
            )
          }
          Switch(
            checked = state.enabled,
            onCheckedChange = null,
            enabled = !state.saving,
          )
        }
        Spacer(Modifier.height(14.dp))

        val validation = state.error as? AppError.Validation
        val hostInvalid =
          validation != null &&
            (validation.reason.contains("主机") || validation.reason.contains("IPv6"))
        val portInvalid = validation != null && validation.reason.contains("端口")

        OutlinedTextField(
          value = state.host,
          onValueChange = onHostChange,
          modifier = Modifier.fillMaxWidth(),
          enabled = !state.saving,
          label = { Text(stringResource(R.string.network_settings_host_label)) },
          placeholder = { Text(stringResource(R.string.network_settings_host_placeholder)) },
          supportingText = {
            Text(
              text = stringResource(R.string.network_settings_host_support),
              color = GitNoteMuted,
            )
          },
          isError = hostInvalid,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
          singleLine = true,
          shape = RoundedCornerShape(12.dp),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
          value = state.port,
          onValueChange = onPortChange,
          modifier = Modifier.fillMaxWidth(),
          enabled = !state.saving,
          label = { Text(stringResource(R.string.network_settings_port_label)) },
          placeholder = { Text(stringResource(R.string.network_settings_port_placeholder)) },
          isError = portInvalid,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
          singleLine = true,
          shape = RoundedCornerShape(12.dp),
        )
        Spacer(Modifier.height(18.dp))
        PrimaryButton(
          text =
            stringResource(
              if (state.saving) R.string.network_settings_saving else R.string.network_settings_save,
            ),
          onClick = onSave,
          modifier = Modifier.fillMaxWidth(),
          enabled = !state.saving,
          loading = state.saving,
        )
        Spacer(Modifier.height(16.dp))
        Text(
          text = stringResource(R.string.network_settings_note),
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 19.sp,
        )
      }
    }
  }
}
