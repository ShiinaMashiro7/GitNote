package com.gitnote.app.app

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.gitnote.app.GitNoteApplication
import com.gitnote.app.core.common.DebugLog
import com.gitnote.app.core.designsystem.components.BottomNavBar
import com.gitnote.app.core.designsystem.components.MainTab
import com.gitnote.app.core.designsystem.theme.GitNoteTheme
import com.gitnote.app.feature.ai.AiOverviewRoute
import com.gitnote.app.feature.ai.AiSettingsRoute
import com.gitnote.app.feature.author.AuthorRoute
import com.gitnote.app.feature.detail.DetailRoute
import com.gitnote.app.feature.discover.DiscoverRoute
import com.gitnote.app.feature.githubauth.GitHubAuthRoute
import com.gitnote.app.feature.hidden.HiddenReposRoute
import com.gitnote.app.feature.history.HistoryRoute
import com.gitnote.app.feature.hot.HotRoute
import com.gitnote.app.feature.library.LibraryRoute
import com.gitnote.app.feature.onboarding.OnboardingScreen
import com.gitnote.app.feature.profile.ProfileRoute
import com.gitnote.app.feature.settings.NetworkSettingsRoute
import com.gitnote.app.feature.settings.TranslationSettingsRoute
import com.gitnote.app.feature.update.UpdateRoute
import com.gitnote.app.feature.search.SearchRoute

/**
 * 应用根：决定显示新手引导还是主导航；主导航使用类型安全路由。
 *
 * - 引导状态来自 [com.gitnote.app.domain.repository.GitNoteRepository.observeSettings]，
 *   因此“清除个人数据”把 onboarding_completed 复位后会自动回到欢迎页。
 * - 四个主 tab 保留各自返回栈/滚动状态（saveState + restoreState），底栏只在主目的地显示。
 * - AI 速览是独立路由 `AiOverview`；发现、热门、搜索、作者、收藏与详情入口统一导航到该页，
 *   页面返回后回到来源位置，不再使用全局底部抽屉。
 */
@Composable
fun GitNoteApp(container: AppContainer? = null) {
  val context = LocalContext.current
  val appContainer =
    container
      ?: remember(context) { (context.applicationContext as GitNoteApplication).container }
  val repository = appContainer.repository
  val settings by
    repository.observeSettings().collectAsStateWithLifecycle(initialValue = null)
  var openAuthAfterOnboarding by rememberSaveable { mutableStateOf(false) }

  // debug 日志：应用根统一收集事件；开关设置变化时同步到进程内日志总线（release 永远关闭）。
  LaunchedEffect(Unit) {
    DebugLog.setSink { line -> Log.d("GitNoteDebug", line) }
    DebugLog.events.collect { event ->
      Toast.makeText(context, event.text.take(400), Toast.LENGTH_LONG).show()
    }
  }
  LaunchedEffect(settings?.debugLoggingEnabled) {
    val current = settings
    if (current != null) {
      DebugLog.setEnabled(current.debugLoggingEnabled)
    }
  }

  GitNoteTheme {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      val current = settings
      when {
        current == null -> Box(Modifier.fillMaxSize())
        !current.onboardingCompleted ->
          OnboardingScreen(
            repository = repository,
            settings = current,
            onAuthRequested = { openAuthAfterOnboarding = it },
          )
        else ->
          MainShell(
            container = appContainer,
            startWithAuth = openAuthAfterOnboarding,
            onStartWithAuthHandled = { openAuthAfterOnboarding = false },
          )
      }
    }
  }
}

@Composable
private fun MainShell(
  container: AppContainer,
  startWithAuth: Boolean,
  onStartWithAuthHandled: () -> Unit,
) {
  val repository = container.repository
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val destination = backStackEntry?.destination
  val currentTab =
    when {
      destination?.hasRoute<Discover>() == true -> MainTab.DISCOVER
      destination?.hasRoute<Hot>() == true -> MainTab.HOT
      destination?.hasRoute<Library>() == true -> MainTab.LIBRARY
      destination?.hasRoute<Profile>() == true -> MainTab.PROFILE
      else -> null
    }
  // 底部“收藏”角标 = 收藏 ∪ Star 中有更新的仓库数；打开详情已读后 -1，新更新检查到后 +1。
  val libraryUpdateCount by
    repository.observeLibraryUpdateCount().collectAsStateWithLifecycle(initialValue = 0)
  val uriHandler = LocalUriHandler.current

  val openRepo: (Long) -> Unit = { repoId ->
    navController.navigate(Detail(repoId = repoId)) { launchSingleTop = true }
  }
  val openAuthor: (String) -> Unit = { login ->
    navController.navigate(Author(login = login)) { launchSingleTop = true }
  }
  val openAi: (Long) -> Unit = { repoId ->
    navController.navigate(AiOverview(repoId = repoId)) { launchSingleTop = true }
  }
  val openAuth: () -> Unit = {
    navController.navigate(GitHubAuth) { launchSingleTop = true }
  }
  val openAiSettings: () -> Unit = {
    navController.navigate(AiSettings) { launchSingleTop = true }
  }
  val openNetworkSettings: () -> Unit = {
    navController.navigate(NetworkSettings) { launchSingleTop = true }
  }
  val openTranslationSettings: () -> Unit = {
    navController.navigate(TranslationSettings) { launchSingleTop = true }
  }
  val openUpdate: () -> Unit = {
    navController.navigate(AppUpdate) { launchSingleTop = true }
  }
  val openExternal: (String) -> Unit = { url ->
    if (url.startsWith("https://")) {
      runCatching { uriHandler.openUri(url) }
    }
  }
  val navigateTab: (MainTab) -> Unit = { tab ->
    val options = tabNavOptions(navController)
    when (tab) {
      MainTab.DISCOVER -> navController.navigate(Discover, options)
      MainTab.HOT -> navController.navigate(Hot, options)
      MainTab.LIBRARY -> navController.navigate(Library, options)
      MainTab.PROFILE -> navController.navigate(Profile, options)
    }
  }

  LaunchedEffect(startWithAuth) {
    if (startWithAuth) {
      navController.navigate(GitHubAuth) { launchSingleTop = true }
      onStartWithAuthHandled()
    }
  }

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.systemBars,
    bottomBar = {
      val tab = currentTab
      if (tab != null) {
        BottomNavBar(
          selected = tab,
          updateCount = libraryUpdateCount,
          onSelect = navigateTab,
        )
      }
    },
  ) { innerPadding ->
    NavHost(
      navController = navController,
      startDestination = Discover,
      modifier = Modifier.fillMaxSize().padding(innerPadding),
    ) {
      composable<Discover> {
        DiscoverRoute(
          repository = repository,
          onSearchClick = { navController.navigate(Search(origin = "discover")) },
          onRepoClick = openRepo,
          onAuthorClick = openAuthor,
          onAiClick = openAi,
        )
      }
      composable<Hot> {
        HotRoute(
          repository = repository,
          onSearchClick = { navController.navigate(Search(origin = "hot")) },
          onRepoClick = openRepo,
          onAuthorClick = openAuthor,
          onAiClick = openAi,
        )
      }
      composable<Library> {
        LibraryRoute(
          repository = repository,
          onRepoClick = openRepo,
          onAuthorClick = openAuthor,
          onAiClick = openAi,
          onRequireLogin = openAuth,
        )
      }
      composable<Profile> {
        ProfileRoute(
          repository = repository,
          demoData = container.demoData,
          updateChecker = container.updateChecker,
          onOpenHistory = { navController.navigate(History) { launchSingleTop = true } },
          onOpenHidden = { navController.navigate(HiddenRepos) { launchSingleTop = true } },
          onOpenAiSettings = openAiSettings,
          onOpenNetworkSettings = openNetworkSettings,
          onOpenTranslationSettings = openTranslationSettings,
          onOpenUpdate = openUpdate,
          onOpenGitHubAuth = openAuth,
          onOpenLibrary = { navigateTab(MainTab.LIBRARY) },
        )
      }
      composable<Search> { entry ->
        val route = entry.toRoute<Search>()
        SearchRoute(
          repository = repository,
          origin = route.origin,
          onBack = { navController.popBackStack() },
          onRepoClick = openRepo,
          onAuthorClick = openAuthor,
          onAiClick = openAi,
        )
      }
      composable<Author> { entry ->
        val route = entry.toRoute<Author>()
        AuthorRoute(
          repository = repository,
          login = route.login,
          onBack = { navController.popBackStack() },
          onRepoClick = openRepo,
          onAiClick = openAi,
        )
      }
      composable<Detail> { entry ->
        val route = entry.toRoute<Detail>()
        DetailRoute(
          repository = repository,
          repoId = route.repoId,
          onBack = { navController.popBackStack() },
          onAuthorClick = openAuthor,
          onOpenGithub = openExternal,
          onAiClick = openAi,
          onRequireLogin = openAuth,
        )
      }
      composable<AiOverview> { entry ->
        val route = entry.toRoute<AiOverview>()
        AiOverviewRoute(
          repository = repository,
          repoId = route.repoId,
          onBack = { navController.popBackStack() },
          onOpenAiSettings = openAiSettings,
        )
      }
      composable<History> {
        HistoryRoute(
          repository = repository,
          onBack = { navController.popBackStack() },
          onRepoClick = openRepo,
        )
      }
      composable<HiddenRepos> {
        HiddenReposRoute(
          repository = repository,
          onBack = { navController.popBackStack() },
          onRepoClick = openRepo,
        )
      }
      composable<AiSettings> {
        AiSettingsRoute(
          repository = repository,
          onBack = { navController.popBackStack() },
        )
      }
      composable<NetworkSettings> {
        NetworkSettingsRoute(
          repository = repository,
          onBack = { navController.popBackStack() },
        )
      }
      composable<TranslationSettings> {
        TranslationSettingsRoute(
          repository = repository,
          onBack = { navController.popBackStack() },
        )
      }
      composable<GitHubAuth> {
        GitHubAuthRoute(
          repository = repository,
          onBack = { navController.popBackStack() },
          onDone = { navController.popBackStack() },
        )
      }
      composable<AppUpdate> {
        UpdateRoute(checker = container.updateChecker, onBack = { navController.popBackStack() })
      }
    }
  }
}

private fun tabNavOptions(navController: NavController): NavOptionsBuilder.() -> Unit = {
  popUpTo(navController.graph.findStartDestination().id) { saveState = true }
  launchSingleTop = true
  restoreState = true
}
