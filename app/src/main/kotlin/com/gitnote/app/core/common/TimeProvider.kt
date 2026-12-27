package com.gitnote.app.core.common

/** 可注入时钟，便于缓存 TTL、更新检查与排序测试。 */
fun interface TimeProvider {
  fun now(): Long

  companion object {
    val System: TimeProvider = TimeProvider { java.lang.System.currentTimeMillis() }
  }
}
