package com.gitnote.app.app

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.gitnote.app.feature.discover.DiscoverPlaceholderScreen
import com.gitnote.app.feature.onboarding.OnboardingScreen

@Composable
fun AppNavHost() {
  val backStack = rememberNavBackStack(Onboarding)

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Onboarding> {
          OnboardingScreen(
            onStartAsGuest = {
              backStack.removeLastOrNull()
              backStack.add(Discover)
            },
            // GitHub Device Flow 在认证阶段接入，这里不伪造已登录状态。
            onConnectGitHub = {},
          )
        }
        entry<Discover> { DiscoverPlaceholderScreen() }
      },
  )
}
