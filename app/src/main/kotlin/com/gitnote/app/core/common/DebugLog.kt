package com.gitnote.app.core.common

import com.gitnote.app.BuildConfig
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** 一次需要弹出提示的 debug 日志事件；[text] 用于 Toast，Logcat 中保留完整内容。 */
data class DebugLogEvent(
  val category: String,
  val message: String,
) {
  val text: String
    get() = "$category：$message"
}

/**
 * debug 构建的轻量日志开关。
 *
 * - 设置中开启后才输出；release 构建中 [setEnabled] 永远保持关闭。
 * - [info] 只写入 Logcat；[event] 同时发到 [events]，由应用根收集后弹出 Toast。
 * - 不直接依赖 Android 日志 API：应用根通过 [setSink] 注入 Log.d，便于 JVM 测试与复用。
 */
object DebugLog {
  private val _events = MutableSharedFlow<DebugLogEvent>(extraBufferCapacity = 32)
  val events: SharedFlow<DebugLogEvent> = _events.asSharedFlow()

  @Volatile private var enabled: Boolean = false
  @Volatile private var sink: ((String) -> Unit)? = null

  fun setSink(sink: ((String) -> Unit)?) {
    this.sink = sink
  }

  fun isEnabled(): Boolean = enabled

  fun setEnabled(value: Boolean) {
    val allowed = BuildConfig.DEBUG && value
    val wasEnabled = enabled
    enabled = allowed
    if (!wasEnabled && allowed) {
      event("调试日志", "已开启：AI/翻译失败原因会弹出并写入 Logcat")
    }
  }

  /** 写入 Logcat，不弹 Toast。 */
  fun info(category: String, message: String) {
    if (!enabled) return
    write("I", category, message)
  }

  /** 写入 Logcat 并发送一个 Toast 事件。 */
  fun event(category: String, message: String) {
    if (!enabled) return
    val safe = redact(message)
    write("W", category, safe)
    _events.tryEmit(DebugLogEvent(category, safe))
  }

  private fun write(level: String, category: String, message: String) {
    sink?.invoke("$level/$category: ${redact(message)}")
  }

  private val BEARER = Regex("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]+")
  private val KEY_VALUE = Regex("(?i)(api[_-]?key|authorization)\\s*[:=]\\s*[^\\s,;]+")

  /** 防止服务商错误正文或异常把凭证带进日志/Toast。 */
  private fun redact(text: String): String =
    KEY_VALUE.replace(BEARER.replace(text, "Bearer [redacted]"), "$1=[redacted]")
}

/** 供 debug 日志与 Toast 使用的错误摘要；AppError 的 detail 已在数据层脱敏。 */
fun AppError.debugSummary(): String =
  when (this) {
    AppError.Offline -> "网络不可用（Offline）"
    AppError.Timeout -> "请求超时（Timeout）"
    AppError.Unauthorized -> "需要登录或授权（Unauthorized）"
    AppError.NotFound -> "内容不存在或已被删除（NotFound）"
    AppError.Cancelled -> "已取消（Cancelled）"
    AppError.NoAiKey -> "尚未配置 AI Key（NoAiKey）"
    AppError.NotConfigured -> "当前构建未配置（NotConfigured）"
    is AppError.Http ->
      buildString {
        append("HTTP ").append(code)
        detail?.takeIf { it.isNotBlank() }?.let { append("：").append(it.take(300)) }
      }
    is AppError.RateLimited ->
      buildString {
        append("请求被限流（RateLimited）")
        detail?.takeIf { it.isNotBlank() }?.let { append("：").append(it.take(300)) }
        resetAt?.let { append("；resetAt=").append(it) }
      }
    is AppError.Validation -> "校验/约束失败：${reason.take(400)}"
    is AppError.Unknown -> {
      val cause = errorCause
      "未知错误：${cause.javaClass.simpleName}: ${(cause.message ?: "无详细信息").take(300)}"
    }
  }
