package com.gitnote.app.app

import android.app.Application
import android.util.Log
import coil3.SingletonImageLoader
import com.gitnote.app.BuildConfig
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.remote.ai.AiClient
import com.gitnote.app.data.remote.github.GitHubAuthClient
import com.gitnote.app.data.remote.github.GitHubClient
import com.gitnote.app.data.remote.github.TokenProvider
import com.gitnote.app.data.repository.DefaultGitNoteRepository
import com.gitnote.app.domain.repository.DemoDataActions
import com.gitnote.app.preferences.DataStoreSettingsStore
import com.gitnote.app.preferences.SettingsStore
import com.gitnote.app.security.AndroidKeystoreSecretStore
import com.gitnote.app.security.SecretStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * 手写依赖容器（不引入 Hilt）：进程内单例装配 Room、DataStore、Keystore、网络客户端与仓库。
 * 构造过程不发起网络/磁盘重活；[repository] 首次访问时才创建数据库与 DataStore。
 */
class AppContainer(application: Application) {
  private val appContext: android.content.Context = application.applicationContext
  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  /** 共用 OkHttp：GitHub、AI 与图片加载各走自己的调用链，但共享连接池/超时配置。 */
  val okHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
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
      .also { builder -> DemoArtSupport.install(builder, appContext) }
      .build()
  }

  val database: GitNoteDatabase by lazy { GitNoteDatabase.getInstance(appContext) }

  val settingsStore: SettingsStore by lazy { DataStoreSettingsStore.create(appContext) }

  val secretStore: SecretStore by lazy { AndroidKeystoreSecretStore(appContext) }

  val githubClient: GitHubClient by lazy {
    GitHubClient(
      httpClient = okHttpClient,
      tokenProvider = TokenProvider { secretStore.get(SecretStore.GITHUB_TOKEN) },
    )
  }

  val githubAuthClient: GitHubAuthClient by lazy {
    GitHubAuthClient(
      httpClient = okHttpClient,
      accountFetcher = { token, scopes -> githubClient.getAuthenticatedAccount(token, scopes) },
    )
  }

  val aiClient: AiClient by lazy { AiClient(okHttpClient) }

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
  }

  private companion object {
    const val TAG = "GitNote"
  }
}
