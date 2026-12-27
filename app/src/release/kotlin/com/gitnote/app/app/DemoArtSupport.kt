package com.gitnote.app.app

import android.content.Context
import okhttp3.OkHttpClient

/** Release 构建不安装演示插画拦截器。 */
internal object DemoArtSupport {
  @Suppress("UNUSED_PARAMETER")
  fun install(builder: OkHttpClient.Builder, context: Context) = Unit
}
