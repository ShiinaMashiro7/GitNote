package com.gitnote.app.app

import android.content.Context
import java.io.IOException
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** 仅 debug 构建：为演示数据的插画 URL 提供本地响应；release 源集为空实现。 */
internal object DemoArtSupport {
  fun install(builder: OkHttpClient.Builder, context: Context) {
    builder.addInterceptor(DemoArtInterceptor(context))
  }
}

/**
 * 拦截 `https://demo.gitnote.invalid/` 下的 PNG 请求，直接从 debug drawable 返回 PNG 字节，
 * 不发真实网络请求。演示数据不会出现在 release 构建（release 版本不安装此拦截器且无演示入口）。
 */
internal class DemoArtInterceptor(context: Context) : Interceptor {
  private val appContext = context.applicationContext

  override fun intercept(chain: Interceptor.Chain): Response {
    val request = chain.request()
    if (request.url.host != HOST) return chain.proceed(request)
    val name = request.url.pathSegments.lastOrNull()?.removeSuffix(".png").orEmpty()
    val resId =
      if (name.startsWith("demo_art_")) {
        appContext.resources.getIdentifier(name, "drawable", appContext.packageName)
      } else {
        0
      }
    if (resId == 0) {
      return Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(404)
        .message("Not Found")
        .body("".toResponseBody(IMAGE_PNG))
        .build()
    }
    val bytes =
      try {
        appContext.resources.openRawResource(resId).use { it.readBytes() }
      } catch (_: IOException) {
        ByteArray(0)
      }
    if (bytes.isEmpty()) {
      return Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(404)
        .message("Not Found")
        .body("".toResponseBody(IMAGE_PNG))
        .build()
    }
    return Response.Builder()
      .request(request)
      .protocol(Protocol.HTTP_1_1)
      .code(200)
      .message("OK")
      .header("Content-Type", "image/png")
      .header("Cache-Control", "public, max-age=86400")
      .body(bytes.toResponseBody(IMAGE_PNG))
      .build()
  }

  companion object {
    const val HOST: String = "demo.gitnote.invalid"
    private val IMAGE_PNG = "image/png".toMediaType()

    fun url(art: String): String = "https://$HOST/$art.png"
  }
}
