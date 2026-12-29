package com.gitnote.app.feature.githubauth

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.designsystem.components.CoverArt
import com.gitnote.app.core.designsystem.components.PrimaryButton
import com.gitnote.app.core.designsystem.components.ScreenTopBar
import com.gitnote.app.core.designsystem.components.SecondaryButton
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteBody
import com.gitnote.app.core.designsystem.theme.GitNoteDanger
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteRose
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.model.Account
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.launch

/**
 * GitHub 设备码授权页入口。
 *
 * - 已登录（observeAccount 有值）展示账号、login、scopes 与退出登录确认。
 * - 未登录展示 public_repo 权限说明、设备码、倒计时、复制、打开 https 验证地址、重新生成/暂不连接。
 * - DisposableEffect 在离开屏幕时取消轮询；ViewModel 销毁时 viewModelScope 同样取消。
 * - 只填满父容器，不显示底部导航、不重复安全区 padding。
 */
@Composable
fun GitHubAuthRoute(
  repository: GitNoteRepository,
  onBack: () -> Unit,
  onDone: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: GitHubAuthViewModel =
    viewModel(factory = GitHubAuthViewModel.factory(repository))
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  DisposableEffect(viewModel) {
    onDispose { viewModel.stopPolling() }
  }
  GitHubAuthScreen(
    state = state,
    onBack = onBack,
    onDone = onDone,
    onStartDeviceFlow = viewModel::startDeviceFlow,
    onRequestLogout = viewModel::requestLogout,
    onCancelLogout = viewModel::cancelLogout,
    onConfirmLogout = viewModel::confirmLogout,
    onDismissLogoutError = viewModel::dismissLogoutError,
    modifier = modifier,
  )
}

/** 无状态页面，便于 Compose 测试直接注入 [GitHubAuthUiState]。 */
@Composable
internal fun GitHubAuthScreen(
  state: GitHubAuthUiState,
  onBack: () -> Unit,
  onDone: () -> Unit,
  onStartDeviceFlow: () -> Unit,
  onRequestLogout: () -> Unit,
  onCancelLogout: () -> Unit,
  onConfirmLogout: () -> Unit,
  onDismissLogoutError: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    ScreenTopBar(
      title = stringResource(R.string.github_auth_title),
      onBack = onBack,
      showDivider = true,
    )
    val account = state.account
    if (account != null) {
      ConnectedContent(
        account = account,
        loggingOut = state.loggingOut,
        onDone = onDone,
        onRequestLogout = onRequestLogout,
        modifier = Modifier.weight(1f),
      )
    } else {
      DisconnectedContent(
        flow = state.flow,
        onStartDeviceFlow = onStartDeviceFlow,
        onBack = onBack,
        modifier = Modifier.weight(1f),
      )
    }
  }

  if (state.showLogoutConfirm) {
    AlertDialog(
      onDismissRequest = { if (!state.loggingOut) onCancelLogout() },
      title = {
        Text(
          text = stringResource(R.string.github_auth_logout_confirm_title),
          color = GitNoteInk,
          fontSize = 17.sp,
          lineHeight = 24.sp,
          fontWeight = FontWeight.Bold,
        )
      },
      text = {
        Text(
          text = stringResource(R.string.github_auth_logout_confirm_message),
          color = GitNoteBody,
          fontSize = 14.sp,
          lineHeight = 22.sp,
        )
      },
      confirmButton = {
        TextButton(onClick = onConfirmLogout, enabled = !state.loggingOut) {
          if (state.loggingOut) {
            CircularProgressIndicator(
              modifier = Modifier.size(14.dp),
              color = GitNoteRed,
              strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(6.dp))
          }
          Text(
            text = stringResource(R.string.github_auth_logout_confirm),
            color = GitNoteRed.copy(alpha = if (state.loggingOut) 0.5f else 1f),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
      },
      dismissButton = {
        TextButton(onClick = onCancelLogout, enabled = !state.loggingOut) {
          Text(
            text = stringResource(R.string.profile_action_cancel),
            color = GitNoteMuted,
            fontSize = 14.sp,
          )
        }
      },
      containerColor = GitNoteSurface,
      shape = RoundedCornerShape(20.dp),
    )
  }

  val logoutError = state.logoutError
  if (logoutError != null) {
    AlertDialog(
      onDismissRequest = onDismissLogoutError,
      title = {
        Text(
          text = stringResource(R.string.github_auth_logout_failed_title),
          color = GitNoteInk,
          fontSize = 17.sp,
          lineHeight = 24.sp,
          fontWeight = FontWeight.Bold,
        )
      },
      text = {
        Text(
          text = logoutError.userMessage(),
          color = GitNoteBody,
          fontSize = 14.sp,
          lineHeight = 22.sp,
        )
      },
      confirmButton = {
        TextButton(onClick = onDismissLogoutError) {
          Text(
            text = stringResource(R.string.profile_action_ok),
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
}

@Composable
private fun DisconnectedContent(
  flow: DeviceFlowState,
  onStartDeviceFlow: () -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 23.dp)
        .padding(top = 26.dp, bottom = 28.dp),
  ) {
    Icon(
      imageVector = GitNoteIcons.Branch,
      contentDescription = null,
      tint = GitNoteInk,
      modifier = Modifier.size(42.dp),
    )
    Spacer(Modifier.height(14.dp))
    when (flow) {
      DeviceFlowState.Idle -> {
        AccessTitle(stringResource(R.string.github_auth_connect_title))
        Spacer(Modifier.height(10.dp))
        AccessBody(stringResource(R.string.github_auth_connect_message))
        Spacer(Modifier.height(26.dp))
        PrimaryButton(
          text = stringResource(R.string.github_auth_connect_button),
          onClick = onStartDeviceFlow,
        )
        Spacer(Modifier.height(8.dp))
        SecondaryButton(
          text = stringResource(R.string.github_auth_back),
          onClick = onBack,
        )
      }

      DeviceFlowState.Starting -> {
        AccessTitle(stringResource(R.string.github_auth_connecting_title))
        Spacer(Modifier.height(10.dp))
        AccessBody(stringResource(R.string.github_auth_connecting_message))
        Spacer(Modifier.height(26.dp))
        PrimaryButton(
          text = stringResource(R.string.github_auth_connecting_button),
          onClick = {},
          loading = true,
        )
        Spacer(Modifier.height(8.dp))
        SecondaryButton(
          text = stringResource(R.string.github_auth_back),
          onClick = onBack,
        )
      }

      is DeviceFlowState.Waiting ->
        WaitingContent(
          flow = flow,
          onStartDeviceFlow = onStartDeviceFlow,
          onBack = onBack,
        )

      DeviceFlowState.Denied -> {
        AccessTitle(stringResource(R.string.github_auth_denied_title))
        Spacer(Modifier.height(10.dp))
        AccessBody(stringResource(R.string.github_auth_denied_message))
        Spacer(Modifier.height(26.dp))
        PrimaryButton(
          text = stringResource(R.string.github_auth_regenerate),
          onClick = onStartDeviceFlow,
        )
        Spacer(Modifier.height(8.dp))
        SecondaryButton(
          text = stringResource(R.string.github_auth_back),
          onClick = onBack,
        )
      }

      DeviceFlowState.Expired -> {
        AccessTitle(stringResource(R.string.github_auth_expired_title))
        Spacer(Modifier.height(10.dp))
        AccessBody(stringResource(R.string.github_auth_expired_message))
        Spacer(Modifier.height(26.dp))
        PrimaryButton(
          text = stringResource(R.string.github_auth_regenerate),
          onClick = onStartDeviceFlow,
        )
        Spacer(Modifier.height(8.dp))
        SecondaryButton(
          text = stringResource(R.string.github_auth_back),
          onClick = onBack,
        )
      }

      is DeviceFlowState.Failed -> {
        val notConfigured = flow.error is AppError.NotConfigured
        AccessTitle(
          stringResource(
            if (notConfigured) {
              R.string.github_auth_not_configured_title
            } else {
              R.string.github_auth_failed_title
            },
          ),
        )
        Spacer(Modifier.height(12.dp))
        ErrorNoticeCard(text = flow.error.userMessage())
        Spacer(Modifier.height(24.dp))
        if (!notConfigured) {
          PrimaryButton(
            text = stringResource(R.string.github_auth_regenerate),
            onClick = onStartDeviceFlow,
          )
          Spacer(Modifier.height(8.dp))
        }
        SecondaryButton(
          text =
            stringResource(
              if (notConfigured) R.string.github_auth_back_plain else R.string.github_auth_back,
            ),
          onClick = onBack,
        )
      }
    }
  }
}

@Composable
private fun WaitingContent(
  flow: DeviceFlowState.Waiting,
  onStartDeviceFlow: () -> Unit,
  onBack: () -> Unit,
) {
  val clipboard = LocalClipboard.current
  val clipboardScope = rememberCoroutineScope()
  val uriHandler = LocalUriHandler.current
  val userCode = flow.device.userCode
  var copiedCode by remember(userCode) { mutableStateOf<String?>(null) }
  var openFailed by remember(flow.device.deviceCode) { mutableStateOf(false) }
  // 每个新的用户码只自动唤起一次系统浏览器；旋转/重组后由 saveable 记住，避免反复跳转。
  // 用户码本身已在页面明文展示，不作为访问令牌保存。
  var autoOpenedUserCode by rememberSaveable { mutableStateOf<String?>(null) }
  val copied = copiedCode == userCode
  val url = flow.url
  val expiringSoon = flow.remainingSeconds <= 60

  LaunchedEffect(userCode, url) {
    if (url != null && autoOpenedUserCode != userCode) {
      autoOpenedUserCode = userCode
      openFailed = runCatching { uriHandler.openUri(url) }.isFailure
    }
  }

  AccessTitle(stringResource(R.string.github_auth_waiting_title))
  Spacer(Modifier.height(10.dp))
  AccessBody(stringResource(R.string.github_auth_waiting_message))
  Spacer(Modifier.height(20.dp))

  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = GitNoteSoft,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(
        text = stringResource(R.string.github_auth_user_code_label),
        color = GitNoteMuted,
        fontSize = 13.sp,
        lineHeight = 18.sp,
      )
      Spacer(Modifier.height(6.dp))
      Text(
        text = userCode,
        color = GitNoteInk,
        fontSize = 30.sp,
        lineHeight = 40.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = FontFamily.Monospace,
        letterSpacing = 3.sp,
        textAlign = TextAlign.Center,
      )
      Spacer(Modifier.height(4.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = GitNoteIcons.Clock,
          contentDescription = null,
          tint = if (expiringSoon) GitNoteRed else GitNoteMuted,
          modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
          text =
            stringResource(
              R.string.github_auth_expires_in,
              formatCountdown(flow.remainingSeconds),
            ),
          color = if (expiringSoon) GitNoteRed else GitNoteMuted,
          fontSize = 13.sp,
          lineHeight = 18.sp,
          fontWeight = if (expiringSoon) FontWeight.SemiBold else FontWeight.Normal,
        )
      }
    }
  }
  Spacer(Modifier.height(14.dp))
  Row(verticalAlignment = Alignment.CenterVertically) {
    CircularProgressIndicator(
      modifier = Modifier.size(14.dp),
      color = GitNoteRed,
      strokeWidth = 2.dp,
    )
    Spacer(Modifier.width(8.dp))
    Text(
      text = stringResource(R.string.github_auth_polling),
      color = GitNoteMuted,
      fontSize = 13.sp,
      lineHeight = 18.sp,
    )
  }
  Spacer(Modifier.height(18.dp))
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    SecondaryButton(
      text =
        stringResource(
          if (copied) R.string.github_auth_copied else R.string.github_auth_copy_code,
        ),
      onClick = {
        clipboardScope.launch {
          runCatching {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("GitNote", userCode)))
          }.onSuccess { copiedCode = userCode }
        }
      },
      modifier = Modifier.weight(1f),
    )
    Spacer(Modifier.width(10.dp))
    SecondaryButton(
      text = stringResource(R.string.github_auth_regenerate),
      onClick = onStartDeviceFlow,
      modifier = Modifier.weight(1f),
    )
  }
  Spacer(Modifier.height(10.dp))
  PrimaryButton(
    text = stringResource(R.string.github_auth_open_github),
    onClick = {
      val target = url
      if (target != null) {
        openFailed = runCatching { uriHandler.openUri(target) }.isFailure
      }
    },
    enabled = url != null,
  )
  if (url == null) {
    Spacer(Modifier.height(8.dp))
    Text(
      text = stringResource(R.string.github_auth_open_unavailable),
      color = GitNoteDanger,
      fontSize = 12.sp,
      lineHeight = 18.sp,
    )
  } else if (openFailed) {
    Spacer(Modifier.height(8.dp))
    Text(
      text = stringResource(R.string.github_auth_open_failed),
      color = GitNoteDanger,
      fontSize = 12.sp,
      lineHeight = 18.sp,
    )
  }
  Spacer(Modifier.height(4.dp))
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    TextButton(onClick = onBack) {
      Text(
        text = stringResource(R.string.github_auth_back),
        color = GitNoteMuted,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
      )
    }
  }
}

@Composable
private fun ConnectedContent(
  account: Account,
  loggingOut: Boolean,
  onDone: () -> Unit,
  onRequestLogout: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val login = account.login.trim()
  val displayName = account.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: login
  val scopes = account.scopes.trim().ifEmpty { stringResource(R.string.github_auth_scope_default) }
  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 23.dp)
        .padding(top = 28.dp, bottom = 28.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      val avatarDescription = stringResource(R.string.profile_avatar_description, displayName)
      CoverArt(
        url = account.avatarUrl,
        title = displayName,
        modifier = Modifier.size(64.dp).semantics { contentDescription = avatarDescription },
        shape = CircleShape,
      )
      Spacer(Modifier.width(15.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = displayName,
          color = GitNoteInk,
          fontSize = 20.sp,
          lineHeight = 26.sp,
          fontWeight = FontWeight.ExtraBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (login.isNotEmpty()) {
          Spacer(Modifier.height(2.dp))
          Text(
            text = "@$login",
            color = GitNoteMuted,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
    Spacer(Modifier.height(24.dp))
    AccessTitle(stringResource(R.string.github_auth_connected_title))
    Spacer(Modifier.height(10.dp))
    AccessBody(stringResource(R.string.github_auth_connected_message))
    Spacer(Modifier.height(18.dp))
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(14.dp),
      color = GitNoteSoft,
    ) {
      Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(
          text = stringResource(R.string.github_auth_scope_label),
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 18.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = GitNoteIcons.Lock,
            contentDescription = null,
            tint = GitNoteRed,
            modifier = Modifier.size(15.dp),
          )
          Spacer(Modifier.width(5.dp))
          Text(
            text = scopes,
            color = GitNoteInk,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = stringResource(R.string.github_auth_scope_description),
          color = GitNoteMuted,
          fontSize = 12.5.sp,
          lineHeight = 19.sp,
        )
      }
    }
    Spacer(Modifier.height(28.dp))
    PrimaryButton(
      text = stringResource(R.string.github_auth_done),
      onClick = onDone,
    )
    Spacer(Modifier.height(8.dp))
    SecondaryButton(
      text =
        stringResource(
          if (loggingOut) R.string.github_auth_logging_out else R.string.github_auth_logout,
        ),
      onClick = onRequestLogout,
      enabled = !loggingOut,
    )
  }
}

@Composable
private fun AccessTitle(text: String) {
  Text(
    text = text,
    color = GitNoteInk,
    fontSize = 25.sp,
    lineHeight = 33.sp,
    fontWeight = FontWeight.ExtraBold,
    letterSpacing = (-0.5).sp,
  )
}

@Composable
private fun AccessBody(text: String) {
  Text(
    text = text,
    color = GitNoteMuted,
    fontSize = 14.sp,
    lineHeight = 22.sp,
  )
}

@Composable
private fun ErrorNoticeCard(text: String, modifier: Modifier = Modifier) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(14.dp),
    color = GitNoteRose,
  ) {
    Text(
      text = text,
      color = GitNoteInk,
      fontSize = 13.5.sp,
      lineHeight = 21.sp,
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
    )
  }
}

/** 将授权 [AppError] 映射为本页文案（全部来自 strings_profile.xml）。 */
@Composable
private fun AppError.userMessage(): String =
  when (this) {
    AppError.NotConfigured -> stringResource(R.string.github_auth_not_configured_message)
    AppError.Offline -> stringResource(R.string.github_auth_error_offline)
    AppError.Timeout -> stringResource(R.string.github_auth_error_timeout)
    AppError.Unauthorized -> stringResource(R.string.github_auth_error_unauthorized)
    AppError.NotFound -> stringResource(R.string.github_auth_error_not_found)
    is AppError.RateLimited -> stringResource(R.string.github_auth_error_rate_limited)
    AppError.Cancelled -> stringResource(R.string.github_auth_error_cancelled)
    AppError.NoAiKey -> stringResource(R.string.github_auth_error_unknown)
    is AppError.Http -> stringResource(R.string.github_auth_error_http, code)
    is AppError.Validation ->
      if (reason.isBlank()) {
        stringResource(R.string.github_auth_error_unknown)
      } else {
        stringResource(R.string.github_auth_error_validation, reason)
      }
    is AppError.Unknown -> stringResource(R.string.github_auth_error_unknown)
  }
