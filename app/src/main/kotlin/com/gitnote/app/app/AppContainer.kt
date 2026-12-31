package com.gitnote.app.app

import android.app.Application
import android.util.Log
import coil3.SingletonImageLoader
import com.gitnote.app.BuildConfig
import com.gitnote.app.core.common.ReadmeMedia
import com.gitnote.app.core.network.DynamicProxySelector
import com.gitnote.app.core.network.NetworkProxyConfig
import com.gitnote.app.core.update.UpdateChecker
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.remote.ai.AiClient
import com.gitnote.app.data.remote.github.GitHubAuthClient
import com.gitnote.app.data.remote.github.GitHubClient
import com.gitnote.app.data.remote.github.GitHubTokenManager
import com.gitnote.app.data.remote.github.TokenProvider
import com.gitnote.app.data.repository.DefaultGitNoteRepository
import com.gitnote.app.data.translation.MlKitLocalTranslationBackend
import com.gitnote.app.domain.repository.DemoDataActions
import com.gitnote.app.preferences.DataStoreSettingsStore
import com.gitnote.app.preferences.SettingsStore
import com.gitnote.app.security.AndroidKeystoreSecretStore
import com.gitnote.app.security.SecretStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * 手写依赖容器（不引入 Hilt）：进程内单例装配 Room、DataStore、Keystore、网络客户端与仓库。
 * 构造过程不发起网络/磁盘重活；[repository] 首次访问时才创建数据库与 DataStore。
 */
class AppContainer(application: Application) {
  private val appContext: android.content.Context = application.applicationContext
  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  /** 最近一次从 DataStore 观察到的代理配置；由 [DynamicProxySelector] 在每次选路时读取。 */
  @Volatile private var networkProxyConfig: NetworkProxyConfig = NetworkProxyConfig()

  /** 共用 OkHttp：GitHub、AI 与图片加载各走自己的调用链，但共享连接池/超时配置。 */
  val okHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      // App 内代理：启用时走配置的 HTTP 代理；关闭时回退系统默认 ProxySelector（每次选路时获取）。
      .proxySelector(DynamicProxySelector(configProvider = { networkProxyConfig }))
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .writeTimeout(30, TimeUnit.SECONDS)
      .callTimeout(60, TimeUnit.SECONDS)
      .retryOnConnectionFailure(true)
      .addInterceptor { chain ->
        val request =
          chain.request().newBuilder()
            .header("User-Agent", "GitNote-Android/${BuildConfig.VERSION_NAME}")
            .build()
        chain.proceed(request)
      }
      // 图片请求兜底：历史缓存/绝对地址中的 GitHub raw 链接改写到 jsDelivr CDN（raw 主机在部分网络不可达）。
      // 只改写 raw.githubusercontent.com 与 github.com/{owner}/{repo}/raw|blob?raw=true，其它 URL 原样。
      .addInterceptor { chain ->
        val request = chain.request()
        val original = request.url.toString()
        val cdn = ReadmeMedia.toCdnImageUrl(original)
        if (cdn != original) {
          val rewritten =
            runCatching { request.newBuilder().url(cdn).build() }.getOrNull()
          if (rewritten != null) chain.proceed(rewritten) else chain.proceed(request)
        } else {
          chain.proceed(request)
        }
      }
      .also { builder -> DemoArtSupport.install(builder, appContext) }
      .build()
  }

  val database: GitNoteDatabase by lazy { GitNoteDatabase.getInstance(appContext) }

  val settingsStore: SettingsStore by lazy { DataStoreSettingsStore.create(appContext) }

  val secretStore: SecretStore by lazy { AndroidKeystoreSecretStore(appContext) }

  /**
   * 访问令牌提供者：会过期的令牌按需用刷新令牌续期并写回 Keystore。
   * 刷新动作使用公共 Client ID 调用 GitHub OAuth 端点，不含 Client Secret。
   */
  val githubTokenManager: GitHubTokenManager by lazy {
    GitHubTokenManager(
      secretStore = secretStore,
      refreshToken = { refresh ->
        githubAuthClient.refreshAccessToken(BuildConfig.GITHUB_CLIENT_ID, refresh)
      },
    )
  }

  val githubClient: GitHubClient by lazy {
    GitHubClient(
      httpClient = okHttpClient,
      tokenProvider = TokenProvider { githubTokenManager.token() },
    )
  }

  val githubAuthClient: GitHubAuthClient by lazy {
    GitHubAuthClient(
      httpClient = okHttpClient,
      accountFetcher = { token, scopes -> githubClient.getAuthenticatedAccount(token, scopes) },
    )
  }

  val aiClient: AiClient by lazy { AiClient(okHttpClient) }

  val updateChecker: UpdateChecker by lazy {
    UpdateChecker(
      context = appContext,
      httpClient = okHttpClient,
      manifestUrl = BuildConfig.UPDATE_MANIFEST_URL,
      currentVersion = BuildConfig.VERSION_NAME,
      tokenProvider = { githubTokenManager.token() },
    )
  }

  /** ML Kit 端侧翻译：语言包由 Google Play 服务下载，不走上面的 OkHttp 代理。 */
  private val localTranslationBackend by lazy { MlKitLocalTranslationBackend() }

  val repository: DefaultGitNoteRepository by lazy {
    DefaultGitNoteRepository(
      db = database,
      settingsStore = settingsStore,
      secretStore = secretStore,
      github = githubClient,
      authClient = githubAuthClient,
      aiClient = aiClient,
      githubClientId = BuildConfig.GITHUB_CLIENT_ID,
      databaseBytesProvider = { GitNoteDatabase.databaseFootprintBytes(appContext) },
      onClearImageCache = {
        val loader = SingletonImageLoader.get(appContext)
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
      },
      localTranslationBackend = localTranslationBackend,
      backgroundScope = appScope,
    )
  }

  /** 仅 debug 构建提供演示数据入口；release 下为 null。 */
  val demoData: DemoDataActions? by lazy {
    DemoDataProvider.create(appContext, database, repository)
  }

  init {
    appScope.launch {
      runCatching { repository.ensureInitialized() }
        .onFailure { Log.w(TAG, "repository init failed: ${it.javaClass.simpleName}") }
    }
    appScope.launch {
      runCatching { updateChecker.check() }
        .onFailure { Log.w(TAG, "update check failed: ${it.javaClass.simpleName}") }
    }
    // 监听代理设置并更新动态 ProxySelector；首次加载前仍跟随系统网络。
    appScope.launch {
      runCatching {
        settingsStore.settings
          .map { NetworkProxyConfig(it.networkProxyEnabled, it.networkProxyHost, it.networkProxyPort) }
          .distinctUntilChanged()
          .collect { networkProxyConfig = it }
      }.onFailure { Log.w(TAG, "proxy settings observer failed: ${it.javaClass.simpleName}") }
    }
  }

  private companion object {
    const val TAG = "GitNote"
  }
}
