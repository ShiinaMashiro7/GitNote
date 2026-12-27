package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 受限的 HTTP 响应；错误映射只读取短字段，不把完整响应正文带给上层。 */
internal data class GitHubHttpResponse(
  val code: Int,
  val headers: Headers,
  val body: String,
) {
  fun header(name: String): String? = headers[name]?.trim()?.takeIf { it.isNotEmpty() }

  fun etag(): String? = header("ETag")
}

/**
 * 用 OkHttp 的 enqueue 执行请求：协程取消时同步取消底层 Call；
 * 响应体在 Dispatchers.IO 读取，避免在主线程读网络流。
 */
internal suspend fun executeGitHubRequest(
  httpClient: OkHttpClient,
  request: Request,
): AppResult<GitHubHttpResponse> {
  val call = httpClient.newCall(request)
  val response = try {
    suspendCancellableCoroutine<Response> { continuation ->
      continuation.invokeOnCancellation {
        runCatching { call.cancel() }
      }
      call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
          if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
          if (continuation.isActive) {
            continuation.resume(response)
          } else {
            response.close()
          }
        }
      })
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    return AppResult.Failure(mapGitHubNetworkError(e))
  }
  return try {
    response.use { raw ->
      val body = if (raw.code == 204 || raw.code == 304) {
        ""
      } else {
        withContext(Dispatchers.IO) { raw.body?.string().orEmpty() }
      }
      AppResult.Success(GitHubHttpResponse(code = raw.code, headers = raw.headers, body = body))
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    AppResult.Failure(mapGitHubNetworkError(e))
  }
}

internal fun mapGitHubNetworkError(error: Throwable): AppError = when {
  error is SocketTimeoutException -> AppError.Timeout
  error is InterruptedIOException && error.message?.contains("timeout", ignoreCase = true) == true ->
    AppError.Timeout
  error is IOException -> AppError.Offline
  error is AppError -> error
  else -> AppError.Unknown(error)
}

internal fun <T> parseGitHubJson(
  json: Json,
  body: String,
  deserializer: DeserializationStrategy<T>,
): AppResult<T> {
  if (body.isBlank()) return AppResult.Failure(AppError.Validation("响应为空"))
  return try {
    AppResult.Success(json.decodeFromString(deserializer, body))
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    // 不把 SerializationException 的消息（可能包含响应片段）带进 AppError。
    AppResult.Failure(AppError.Validation("响应解析失败"))
  }
}

/**
 * 把非 2xx 响应映射成 AppError。
 *
 * - 401 → Unauthorized；404 → NotFound；422 → Http(422, message)；5xx → Http(code, message)
 * - 403/429：含 rate limit 信号（X-RateLimit-Remaining: 0、Retry-After、正文说明或 429 本身）
 *   → RateLimited(resetAt, detail)；否则 403 → Http(403, detail)
 * - resetAt 优先取 X-RateLimit-Reset（epoch 秒 → 毫秒），否则取 Retry-After（秒或 HTTP-date）
 * - detail 仅取 JSON 的 message / error_description / error 字段，截断且脱敏，不含完整正文与请求头
 */
internal fun mapGitHubHttpError(
  code: Int,
  headers: Headers,
  body: String,
  json: Json,
  now: Long,
  secrets: List<String> = emptyList(),
): AppError {
  val detail = sanitizeGitHubDetail(gitHubErrorMessage(body, json), secrets)
  return when (code) {
    401 -> AppError.Unauthorized
    403 -> if (isGitHubRateLimited(code, headers, body)) {
      AppError.RateLimited(parseGitHubResetAt(headers, now), detail)
    } else {
      AppError.Http(code, detail)
    }
    404 -> AppError.NotFound
    422 -> AppError.Http(code, detail)
    429 -> AppError.RateLimited(parseGitHubResetAt(headers, now), detail)
    else -> AppError.Http(code, detail)
  }
}

internal fun isGitHubRateLimited(code: Int, headers: Headers, body: String): Boolean {
  if (code == 429) return true
  if (!headers["Retry-After"].isNullOrBlank()) return true
  if (headers["X-RateLimit-Remaining"]?.trim() == "0") return true
  val lower = body.lowercase(Locale.ROOT)
  return lower.contains("rate limit") ||
    lower.contains("rate_limit") ||
    lower.contains("abuse detection")
}

internal fun parseGitHubResetAt(headers: Headers, now: Long): Long? {
  headers["X-RateLimit-Reset"]?.trim()?.toLongOrNull()?.let { seconds ->
    if (seconds > 0L) return seconds * 1000L
  }
  val retryAfter = headers["Retry-After"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  retryAfter.toLongOrNull()?.let { seconds ->
    return now + seconds.coerceAtLeast(0L) * 1000L
  }
  return try {
    ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
  } catch (_: Exception) {
    null
  }
}

/** 只从 JSON 错误结构提取简短 message；非 JSON 正文（HTML/纯文本）一律不展示。 */
internal fun gitHubErrorMessage(body: String, json: Json): String? {
  if (body.isBlank()) return null
  val obj = try {
    json.parseToJsonElement(body) as? JsonObject
  } catch (_: Exception) {
    null
  } ?: return null
  return obj.stringValue("message")
    ?: obj.stringValue("error_description")
    ?: obj.stringValue("error")
    ?: (obj["error"] as? JsonObject)?.stringValue("message")
}

private fun JsonObject.stringValue(key: String): String? =
  (this[key] as? JsonPrimitive)?.contentOrNull

private val GITHUB_TOKEN_REGEX =
  Regex("""(?i)\b(?:gh[pousr]_[A-Za-z0-9]{8,}|github_pat_[A-Za-z0-9_]{8,})\b""")
private val BEARER_REGEX = Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=\-]+""")
private val WHITESPACE_REGEX = Regex("""\s+""")

internal fun sanitizeGitHubDetail(
  raw: String?,
  secrets: List<String> = emptyList(),
  maxLength: Int = 200,
): String? {
  var text = raw?.trim().orEmpty()
  if (text.isEmpty()) return null
  for (secret in secrets) {
    val value = secret.trim()
    if (value.isNotEmpty()) text = text.replace(value, "[REDACTED]")
  }
  text = GITHUB_TOKEN_REGEX.replace(text, "[REDACTED]")
  text = BEARER_REGEX.replace(text, "[REDACTED]")
  text = WHITESPACE_REGEX.replace(text, " ")
  if (text.length > maxLength) {
    text = text.take((maxLength - 1).coerceAtLeast(0)).trimEnd() + "…"
  }
  return text.takeIf { it.isNotEmpty() }
}
