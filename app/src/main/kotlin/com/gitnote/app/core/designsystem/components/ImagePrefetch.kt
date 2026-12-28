package com.gitnote.app.core.designsystem.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import kotlinx.coroutines.yield

private const val HTTPS_PREFIX = "https://"
private const val ENQUEUE_CHUNK_SIZE = 16

/**
 * 列表元数据（标题/描述）先展示后，用 Coil 3 全局 [SingletonImageLoader] 提前预取封面、头像等图片，
 * 这样详情页、作者页真正展示图片时可直接命中内存/磁盘缓存。
 *
 * - 只接受以 `https://` 开头的非空 URL；其余协议直接忽略。
 * - 不创建 ImageLoader、不改全局 Coil 配置，仅复用上层已安装的 `SingletonImageLoader`。
 * - 通过 `remember` 的可变 Set 跨重组去重：同一 URL 只 enqueue 一次；列表增长时只处理新增 URL。
 * - 仅在 [LaunchedEffect] 协程里 enqueue（非阻塞），每 [ENQUEUE_CHUNK_SIZE] 个请求让出一次，
 *   避免一次性 enqueue 几百个请求时长时间占用主线程；请求失败由 Coil 静默处理。
 * - 调用方应传入由 `remember` 派生、随列表数据变化的 URL 列表，作为 [LaunchedEffect] 的 key。
 *
 * @param urls 需要预取的图片地址；null 元素、空白与非 https 地址会被忽略。
 */
@Composable
fun PrefetchImagesEffect(urls: List<String>) {
  val context = LocalContext.current
  val prefetched = remember { mutableSetOf<String>() }
  LaunchedEffect(urls) {
    val imageLoader = SingletonImageLoader.get(context)
    var enqueuedInChunk = 0
    for (rawUrl in urls) {
      val url = rawUrl.trim()
      if (url.length <= HTTPS_PREFIX.length || !url.startsWith(HTTPS_PREFIX, ignoreCase = true)) continue
      if (!prefetched.add(url)) continue
      imageLoader.enqueue(
        ImageRequest.Builder(context)
          .data(url)
          .build(),
      )
      enqueuedInChunk++
      if (enqueuedInChunk >= ENQUEUE_CHUNK_SIZE) {
        enqueuedInChunk = 0
        yield()
      }
    }
  }
}
