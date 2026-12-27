package com.gitnote.app.feature.onboarding

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRose
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.designsystem.theme.GitNoteTheme

/**
 * 初次启动页，对应 V2 的“初次使用”场景。
 */
@Composable
fun OnboardingScreen(
  onStartAsGuest: () -> Unit,
  onConnectGitHub: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier =
      modifier
        .fillMaxSize()
        .background(GitNoteSurface)
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 25.dp)
        .padding(top = 12.dp, bottom = 24.dp),
  ) {
    Image(
      painter = painterResource(R.drawable.onboarding_blue),
      contentDescription = stringResource(R.string.onboarding_art_description),
      contentScale = ContentScale.Crop,
      alignment = Alignment.Center,
      modifier =
        Modifier.fillMaxWidth()
          .aspectRatio(1.03f)
          .clip(RoundedCornerShape(24.dp)),
    )
    Spacer(Modifier.height(25.dp))
    Text(
      text = stringResource(R.string.onboarding_headline),
      color = GitNoteInk,
      fontSize = 27.sp,
      lineHeight = 36.sp,
      fontWeight = FontWeight.ExtraBold,
    )
    Spacer(Modifier.height(14.dp))
    Text(
      text = stringResource(R.string.onboarding_subtitle),
      color = GitNoteInk,
      fontSize = 15.sp,
      lineHeight = 22.sp,
    )
    Spacer(Modifier.height(22.dp))
    OnboardingFeature(
      iconRes = R.drawable.ic_onboarding_saved,
      title = stringResource(R.string.onboarding_saved_title),
      support = stringResource(R.string.onboarding_saved_support),
    )
    Spacer(Modifier.height(16.dp))
    OnboardingFeature(
      iconRes = R.drawable.ic_onboarding_ai,
      title = stringResource(R.string.onboarding_ai_title),
      support = stringResource(R.string.onboarding_ai_support),
    )
    Spacer(Modifier.height(22.dp))
    Button(
      onClick = onStartAsGuest,
      modifier = Modifier.fillMaxWidth().heightIn(min = 47.dp),
      shape = RoundedCornerShape(30.dp),
      colors = ButtonDefaults.buttonColors(containerColor = GitNoteRed, contentColor = Color.White),
    ) {
      Text(
        text = stringResource(R.string.onboarding_start_as_guest),
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
      )
    }
    Spacer(Modifier.height(6.dp))
    TextButton(
      onClick = onConnectGitHub,
      modifier = Modifier.fillMaxWidth().heightIn(min = 47.dp),
      colors = ButtonDefaults.textButtonColors(contentColor = GitNoteInk),
    ) {
      Text(
        text = stringResource(R.string.onboarding_connect_github),
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

@Composable
private fun OnboardingFeature(
  @DrawableRes iconRes: Int,
  title: String,
  support: String,
  modifier: Modifier = Modifier,
) {
  Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Box(
      modifier = Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(GitNoteRose),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        painter = painterResource(iconRes),
        contentDescription = null,
        tint = GitNoteRed,
        modifier = Modifier.size(22.dp),
      )
    }
    Spacer(Modifier.width(13.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        color = GitNoteInk,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Medium,
      )
      Spacer(Modifier.height(2.dp))
      Text(
        text = support,
        color = GitNoteMuted,
        fontSize = 12.sp,
        lineHeight = 20.sp,
      )
    }
  }
}

@Preview(showBackground = true, showSystemUi = true, widthDp = 393, heightDp = 851)
@Composable
private fun OnboardingScreenPreview() {
  GitNoteTheme { OnboardingScreen(onStartAsGuest = {}, onConnectGitHub = {}) }
}
