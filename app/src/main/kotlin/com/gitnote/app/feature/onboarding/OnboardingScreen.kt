package com.gitnote.app.feature.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.designsystem.components.CategoryPickerDialog
import com.gitnote.app.core.designsystem.components.GitNoteIconButton
import com.gitnote.app.core.designsystem.components.PillTab
import com.gitnote.app.core.designsystem.components.PrimaryButton
import com.gitnote.app.core.designsystem.components.SecondaryButton
import com.gitnote.app.core.designsystem.components.discoverCategoryLabel
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.domain.repository.GitNoteRepository
import com.gitnote.app.feature.ai.AiSettingsRoute
import com.gitnote.app.feature.settings.TranslationSettingsRoute
import kotlinx.coroutines.launch

private val onboardingTitles = listOf(
  R.string.onboarding_interests,
  R.string.onboarding_history,
  R.string.ai_settings_title,
  R.string.translation_settings_title,
  R.string.github_auth_title,
)

private val featuredInterests = FeedQueries.DEFAULT_HOME_CHANNELS + listOf(
  DiscoverCategory.LLM, DiscoverCategory.ANDROID, DiscoverCategory.WEB, DiscoverCategory.FUN,
)

@Composable
fun OnboardingScreen(
  repository: GitNoteRepository,
  settings: AppSettings,
  onAuthRequested: (Boolean) -> Unit,
) {
  var step by rememberSaveable { mutableIntStateOf(0) }
  var interests by rememberSaveable { mutableStateOf(ArrayList(settings.selectedInterests)) }
  var recordHistory by rememberSaveable { mutableStateOf(false) }
  var moreTopics by rememberSaveable { mutableStateOf(false) }
  var finishing by remember { mutableStateOf(false) }
  var saveFailed by rememberSaveable { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val goBack = { if (step > 0 && !finishing) step-- }
  val finish: (Boolean, Boolean) -> Unit = { connect, useDefaults ->
    if (!finishing) {
      finishing = true
      saveFailed = false
      onAuthRequested(connect)
      scope.launch {
        val result = repository.completeOnboarding(
          interests = if (useDefaults) emptyList() else interests,
          recordHistory = !useDefaults && recordHistory,
        )
        if (result is AppResult.Failure) {
          onAuthRequested(false)
          finishing = false
          saveFailed = true
        }
      }
    }
  }
  BackHandler(enabled = step > 0) { goBack() }
  Column(
    Modifier.fillMaxSize().background(GitNoteSurface)
      .windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
  ) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
      if (step > 0) {
        GitNoteIconButton(GitNoteIcons.Back, stringResource(R.string.gn_action_back), goBack, enabled = !finishing)
      }
      Text(stringResource(R.string.app_name), color = GitNoteInk, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp).weight(1f))
      Text(stringResource(R.string.onboarding_progress, step + 1, onboardingTitles.size), color = GitNoteMuted, fontSize = 13.sp)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
      onboardingTitles.indices.forEach { index ->
        Box(Modifier.weight(1f).height(3.dp).background(if (index <= step) GitNoteRed else GitNoteLine, RoundedCornerShape(2.dp)))
      }
    }
    Text(
      stringResource(onboardingTitles[step]),
      color = GitNoteInk,
      fontSize = 27.sp,
      lineHeight = 34.sp,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 10.dp),
    )
    if (step == 2) {
      AiSettingsRoute(repository, onBack = goBack, modifier = Modifier.weight(1f), onContinue = { if (step == 2) step++ })
    } else if (step == 3) {
      TranslationSettingsRoute(repository, onBack = goBack, modifier = Modifier.weight(1f), onContinue = { step++ })
    } else {
      Column(
        Modifier.weight(1f).fillMaxWidth()
          .verticalScroll(rememberScrollState(), overscrollEffect = null)
          .padding(horizontal = 20.dp),
      ) {
        when (step) {
          0 -> {
            OnboardingHint(stringResource(R.string.onboarding_interests_hint))
            Text(
              stringResource(R.string.category_picker_selected_count, interests.size, FeedQueries.MAX_PREFERRED_INTERESTS),
              color = GitNoteMuted,
              modifier = Modifier.padding(top = 24.dp, bottom = 12.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              for (tag in (featuredInterests + interests).distinct()) {
                val active = tag in interests
                PillTab(text = discoverCategoryLabel(tag), selected = active, onClick = {
                  if (active) interests = ArrayList(interests - tag)
                  else if (interests.size < FeedQueries.MAX_PREFERRED_INTERESTS) interests = ArrayList(interests + tag)
                })
              }
            }
            TextButton(onClick = { moreTopics = true }) { Text(stringResource(R.string.onboarding_more_topics)) }
          }
          1 -> {
            Row(
              Modifier.fillMaxWidth().heightIn(min = 60.dp).toggleable(
                value = recordHistory, role = Role.Switch, onValueChange = { recordHistory = it },
              ),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(stringResource(R.string.profile_row_record_history), modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
              Switch(checked = recordHistory, onCheckedChange = null)
            }
            OnboardingHint(stringResource(R.string.onboarding_history_hint))
          }
          else -> OnboardingHint(stringResource(R.string.onboarding_github_hint))
        }
      }
      Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (saveFailed) {
          Text(stringResource(R.string.onboarding_save_failed), color = GitNoteRed, modifier = Modifier.padding(bottom = 8.dp))
        }
        PrimaryButton(
          text = stringResource(if (step == 4) R.string.onboarding_explore else R.string.onboarding_continue),
          onClick = { if (step == 4) finish(false, false) else step++ },
          loading = finishing,
        )
        when (step) {
          0 -> TextButton(onClick = { finish(false, true) }, enabled = !finishing, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.onboarding_use_defaults), color = GitNoteMuted)
          }
          4 -> {
            Spacer(Modifier.height(8.dp))
            SecondaryButton(stringResource(R.string.onboarding_connect_github), onClick = { finish(true, false) }, enabled = !finishing)
          }
        }
      }
    }
  }
  if (step == 0 && moreTopics) {
    CategoryPickerDialog(
      title = stringResource(R.string.onboarding_more_topics),
      selected = interests,
      customTags = settings.customTags,
      onAddCustomTag = repository::addCustomTag,
      onTranslateTag = repository::translateDiscoverTag,
      resetLabel = stringResource(R.string.profile_preferences_reset),
      resetSelection = emptyList(),
      maxSelections = FeedQueries.MAX_PREFERRED_INTERESTS,
      emptySelectionLabel = stringResource(R.string.profile_preferences_empty),
      onDismiss = { moreTopics = false },
      onSave = {
        interests = ArrayList(it)
        moreTopics = false
      },
    )
  }
}

@Composable
private fun OnboardingHint(text: String) {
  Text(text, color = GitNoteMuted, fontSize = 14.sp, lineHeight = 22.sp)
}
