package com.gitnote.app.feature.update

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.components.PrimaryButton
import com.gitnote.app.core.designsystem.components.ScreenTopBar
import com.gitnote.app.core.designsystem.components.SecondaryButton
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.update.UpdateChecker
import com.gitnote.app.core.update.UpdateManifest
import com.gitnote.app.core.update.UpdateStatus

@Composable
fun UpdateRoute(
  checker: UpdateChecker,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val status by checker.status.collectAsStateWithLifecycle()
  LaunchedEffect(Unit) { checker.check(force = true) }
  UpdateScreen(status = status, checker = checker, onBack = onBack, modifier = modifier)
}

@Composable
private fun UpdateScreen(
  status: UpdateStatus,
  checker: UpdateChecker,
  onBack: () -> Unit,
  modifier: Modifier,
) {
  val context = LocalContext.current
  Column(modifier.fillMaxSize().background(GitNoteSurface)) {
    ScreenTopBar(title = stringResource(R.string.update_title), onBack = onBack, showDivider = true)
    Column(
      Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      when (status) {
        UpdateStatus.Checking -> Text(stringResource(R.string.update_checking), color = GitNoteMuted)
        UpdateStatus.Idle, UpdateStatus.Disabled -> Text(stringResource(R.string.update_unavailable), color = GitNoteMuted)
        is UpdateStatus.Failed -> {
          Text(stringResource(R.string.update_failed, status.message), color = GitNoteMuted)
          status.cached?.let { UpdateManifestContent(it) }
        }
        is UpdateStatus.UpToDate -> {
          Text(stringResource(R.string.update_latest, status.manifest.version), color = GitNoteInk, fontWeight = FontWeight.SemiBold)
          UpdateManifestContent(status.manifest)
        }
        is UpdateStatus.Available -> {
          Text(status.manifest.title, color = GitNoteInk, fontSize = 22.sp, fontWeight = FontWeight.Bold)
          Text(stringResource(R.string.update_available, status.manifest.version), color = GitNoteMuted)
          UpdateManifestContent(status.manifest)
          checker.preferredAsset(status.manifest)?.let { asset ->
            PrimaryButton(
              text = stringResource(R.string.update_download),
              onClick = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(asset.url)))
              },
            )
          }
          status.manifest.releaseUrl?.let { url ->
            SecondaryButton(
              text = stringResource(R.string.update_open_release),
              onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun UpdateManifestContent(manifest: UpdateManifest) {
  if (manifest.notes.isEmpty()) return
  Text(stringResource(R.string.update_notes), color = GitNoteInk, fontWeight = FontWeight.SemiBold)
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    manifest.notes.forEach { note ->
      Row {
        Text("•", color = GitNoteInk, modifier = Modifier.padding(end = 8.dp))
        Text(note, color = GitNoteInk, lineHeight = 21.sp)
      }
    }
  }
}
