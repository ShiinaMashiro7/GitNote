package com.gitnote.app

import android.app.Application
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.gitnote.app.app.AppContainer

/**
 * 进程入口：创建手写依赖容器，并安装 Coil 全局 ImageLoader（OkHttp + 系统网络）。
 * ImageLoader 在首次图片请求时才真正加载；[AppContainer.okHttpClient] 与 API 客户端共享连接池。
 */
class GitNoteApplication : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    val appContainer = AppContainer(this)
    container = appContainer
    SingletonImageLoader.setSafe { context ->
      ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { appContainer.okHttpClient })) }
        .build()
    }
  }
}
