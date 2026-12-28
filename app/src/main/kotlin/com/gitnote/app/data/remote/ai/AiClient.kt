package com.gitnote.app.data.remote.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 用户配置的 OpenAI 兼容端点。
 * [apiKey] 只会进入 Authorization: Bearer 请求头，不写日志、错误文本或返回模型；toString 默认也不应被打印。
 */
data class AiConnection(
  val baseUrl: String,
  val model: String,
  val apiKey: String,
) {
  /** 防止上层误把连接对象打进日志；apiKey 仍可通过属性读取用于请求。 */
  override fun toString(): String = "AiConnection(baseUrl=$baseUrl, model=$model, apiKey=[REDACTED])"
}

/**
 * AI 非流式完整输出；[tokensIn]/[tokensOut] 来自 usage，供应商未返回时为 null。
 * [costUsd] 来自 usage.cost（OpenRouter 等提供计费信息的服务商），以 USD 计；未返回时为 null。
 */
data class AiResponse(
  val content: String,
  val tokensIn: Int? = null,
  val tokensOut: Int? = null,
  val costUsd: Double? = null,
)

/**
 * OpenAI 兼容 Chat Completions 客户端。
 *
 * 请求：POST `{normalizeBaseUrl(baseUrl)}/chat/completions`，
 * JSON `{model, messages:[{role:"system",content},{role:"user",content}], stream:false}`，
 * 头 `Authorization: Bearer <apiKey>`、`Content-Type: application/json`。
 *
 * 响应：choices[0].message.content 必须存在且非空白，且长度不超过 maxOutputChars；
 * 否则返回 Failure(Validation(...))，不返回截断内容。usage.prompt_tokens / completion_tokens → tokensIn / tokensOut。
 *
 * 错误：401 → Unauthorized；429 → RateLimited（尽量解析 Retry-After / x-ratelimit-reset）；
 * 其它非 2xx → Http(code, 短 detail)；超时 → Timeout；其它 IOException → Offline；
 * 解析失败 → Validation("响应解析失败")。detail 只取 JSON 的 error.message / message，截断到 200 字符并脱敏 key。
 *
 * Base URL 规范化：trim → 去掉尾部 `/` → 反复去掉尾部 `/chat/completions`。
 * chat() 为便于 MockWebServer 测试不强制 https；生产保存配置前请调用 [validateBaseUrl]（默认要求 https）。
 */
class AiClient(
  private val httpClient: OkHttpClient,
  private val json: Json = defaultJson(),
) {
  /**
   * 规范化 Base URL（不含 `/chat/completions` 后缀、无尾斜杠）：
   * - `" https://api.deepseek.com/ "` → `"https://api.deepseek.com"`
   * - `"https://host/v1/"` → `"https://host/v1"`
   * - `"https://host/v1/chat/completions/"` → `"https://host/v1"`
   * - 空白输入 → `""`
   */
  fun normalizeBaseUrl(baseUrl: String): String {
    var normalized = baseUrl.trim().trimEnd('/')
    while (normalized.endsWith(CHAT_COMPLETIONS_PATH, ignoreCase = true)) {
      normalized = normalized.dropLast(CHAT_COMPLETIONS_PATH.length).trimEnd('/')
    }
    return normalized
  }

  /**
   * 校验 Base URL 是否可用于生产配置：非空、可解析为 http(s) URL、有 host、无 query/fragment，
   * 且默认必须为 https。`allowHttpForTests=true` 时允许 http（仅用于本地 MockWebServer / 本地模型）。
   * 注意：是否允许 http 也可由上层结合构建类型再决定；默认必须是安全默认值 false。
   */
  fun validateBaseUrl(
    baseUrl: String,
    allowHttpForTests: Boolean = false,
  ): AppResult<Unit> = validateBaseUrlInternal(baseUrl, allowHttp = allowHttpForTests)

  private fun validateBaseUrlInternal(baseUrl: String, allowHttp: Boolean): AppResult<Unit> {
    val normalized = normalizeBaseUrl(baseUrl)
    if (normalized.isEmpty()) {
      return AppResult.Failure(AppError.Validation("AI Base URL 不能为空"))
    }
    val url = normalized.toHttpUrlOrNull()
      ?: return AppResult.Failure(AppError.Validation("AI Base URL 格式无效"))
    if (url.host.isBlank()) {
      return AppResult.Failure(AppError.Validation("AI Base URL 格式无效"))
    }
    if (url.query != null || url.fragment != null) {
      return AppResult.Failure(AppError.Validation("AI Base URL 不能包含查询参数或片段"))
    }
    val scheme = url.scheme.lowercase(Locale.ROOT)
    if (scheme == "https" || (allowHttp && scheme == "http")) return AppResult.Success(Unit)
    return AppResult.Failure(AppError.Validation("AI Base URL 必须使用 https"))
  }

  /**
   * 端点指纹 = `sha256(lowercase(normalizeBaseUrl(baseUrl)))` 的小写十六进制（64 字符）。
   *
   * 与数据库设计 6.1 的 `sha256(lowercase(trimTrailingSlash(trim(baseUrl))))` 一致，
   * 并额外先去掉末尾 `/chat/completions`：因此用户填 `https://host/v1` 与填完整端点
   * `https://host/v1/chat/completions` 会得到同一个指纹（它们请求的是同一个端点）。
   * 不包含 API Key 与模型名；换 Key 不改变指纹。
   */
  fun endpointFingerprint(baseUrl: String): String {
    val normalized = normalizeBaseUrl(baseUrl).lowercase(Locale.ROOT)
    val digest = MessageDigest.getInstance("SHA-256")
      .digest(normalized.toByteArray(Charsets.UTF_8))
    val result = StringBuilder(digest.size * 2)
    for (byte in digest) {
      val value = byte.toInt() and 0xFF
      result.append(HEX_DIGITS[value ushr 4]).append(HEX_DIGITS[value and 0x0F])
    }
    return result.toString()
  }

  /**
   * 发送一次完整（非流式）Chat Completions 请求。
   *
   * @param connection baseUrl 可为裸域名、带 `/v1` 的 base、或用户误填的完整 `/chat/completions` 端点
   * @param maxOutputChars 输出字符上限（默认 200_000）；超过即 Failure(Validation)，不截断
   */
  suspend fun chat(
    connection: AiConnection,
    systemPrompt: String,
    userPrompt: String,
    maxOutputChars: Int = DEFAULT_MAX_OUTPUT_CHARS,
  ): AppResult<AiResponse> {
    if (maxOutputChars <= 0) {
      return AppResult.Failure(AppError.Validation("输出长度上限无效"))
    }
    when (val validation = validateBaseUrlInternal(connection.baseUrl, allowHttp = true)) {
      is AppResult.Failure -> return validation
      is AppResult.Success -> Unit
    }
    val model = connection.model.trim()
    if (model.isEmpty()) return AppResult.Failure(AppError.Validation("AI 模型不能为空"))
    val apiKey = connection.apiKey.trim()
    if (apiKey.isEmpty()) return AppResult.Failure(AppError.NoAiKey)

    val endpointUrl = "${normalizeBaseUrl(connection.baseUrl)}$CHAT_COMPLETIONS_PATH".toHttpUrlOrNull()
      ?: return AppResult.Failure(AppError.Validation("AI Base URL 无效"))
    val payload = ChatRequest(
      model = model,
      messages = listOf(
        ChatMessage(role = "system", content = systemPrompt),
        ChatMessage(role = "user", content = userPrompt),
      ),
      stream = false,
    )
    val request = Request.Builder()
      .url(endpointUrl)
      .header("Authorization", "Bearer $apiKey")
      .header("Content-Type", "application/json")
      .header("Accept", "application/json")
      .header("User-Agent", USER_AGENT)
      // 用 ByteArray 构造请求体，Content-Type 精确为 application/json（不自动追加 charset）。
      .post(
        json.encodeToString(ChatRequest.serializer(), payload)
          .toByteArray(Charsets.UTF_8)
          .toRequestBody(JSON_MEDIA_TYPE),
      )
      .build()

    val response = when (val result = execute(request)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code !in 200..299) {
      // 上游错误若回显 API Key / Prompt / README 内容，先在 detail 中脱敏再返回。
      return AppResult.Failure(mapHttpError(response, apiKey, listOf(systemPrompt, userPrompt)))
    }
    val dto = when (val parsed = parseChatResponse(response.body)) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    val content = dto.choices.firstOrNull()?.message?.content
    if (content.isNullOrBlank()) {
      return AppResult.Failure(AppError.Validation("AI 返回内容为空"))
    }
    if (content.length > maxOutputChars) {
      return AppResult.Failure(AppError.Validation("AI 输出超过长度上限"))
    }
    return AppResult.Success(
      AiResponse(
        content = content,
        tokensIn = dto.usage?.promptTokens?.takeIf { it >= 0 },
        tokensOut = dto.usage?.completionTokens?.takeIf { it >= 0 },
        costUsd = dto.usage?.cost?.takeIf { it.isFinite() && it >= 0.0 },
      ),
    )
  }

  /**
   * 获取当前端点的可用模型列表：`GET {normalizeBaseUrl(baseUrl)}/models`。
   *
   * - 请求头只带 `Authorization: Bearer <apiKey>`、`Accept: application/json` 与 UA；不发送 prompt。
   * - 兼容 OpenAI 风格 `{"data":[{"id":"..."}]}`、`{"models":[{"id"|"name":"..."}]}`，
   *   以及顶层字符串/对象数组。
   * - 返回值已 trim、去重并过滤掉不可作为模型名使用的项（空、超过 100 字符、含空白或控制字符），
   *   最多 [MAX_MODELS_COUNT] 条；顺序保持服务商返回顺序。
   * - 错误映射与 [chat] 一致，detail 已对 API Key 脱敏；绝不记录 Key 或响应原文。
   */
  suspend fun listModels(baseUrl: String, apiKey: String): AppResult<List<String>> {
    val key = apiKey.trim()
    if (key.isEmpty()) return AppResult.Failure(AppError.NoAiKey)
    when (val validation = validateBaseUrlInternal(baseUrl, allowHttp = true)) {
      is AppResult.Failure -> return validation
      is AppResult.Success -> Unit
    }
    val endpointUrl = "${normalizeBaseUrl(baseUrl)}$MODELS_PATH".toHttpUrlOrNull()
      ?: return AppResult.Failure(AppError.Validation("AI Base URL 无效"))
    val request = Request.Builder()
      .url(endpointUrl)
      .header("Authorization", "Bearer $key")
      .header("Accept", "application/json")
      .header("User-Agent", USER_AGENT)
      .get()
      .build()
    val response = when (val result = execute(request)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code !in 200..299) {
      // 模型列表响应一般不含 prompt，但错误正文可能回显 Key；统一脱敏。
      return AppResult.Failure(mapHttpError(response, key))
    }
    return parseModelsResponse(response.body)
  }

  private fun parseModelsResponse(body: String): AppResult<List<String>> {
    if (body.isBlank()) return AppResult.Failure(AppError.Validation("响应为空"))
    val root = try {
      json.parseToJsonElement(body)
    } catch (_: Exception) {
      return AppResult.Failure(AppError.Validation("响应解析失败"))
    }
    val rawIds = mutableListOf<String>()
    fun addObjectId(element: Any?) {
      val obj = element as? JsonObject ?: return
      val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
      val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
      (id ?: name)?.let { rawIds += it }
    }
    fun addArrayModels(array: JsonArray) {
      for (element in array) {
        when (element) {
          is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }?.let { rawIds += it }
          is JsonObject -> addObjectId(element)
          else -> Unit
        }
      }
    }
    when (root) {
      is JsonArray -> addArrayModels(root)
      is JsonObject -> {
        when {
          root["data"] is JsonArray -> addArrayModels(root["data"] as JsonArray)
          root["models"] is JsonArray -> addArrayModels(root["models"] as JsonArray)
          else -> addObjectId(root)
        }
      }
      else -> return AppResult.Failure(AppError.Validation("服务未返回模型列表"))
    }
    val models = rawIds
      .asSequence()
      .map { it.trim() }
      .filter { id ->
        id.isNotEmpty() &&
          id.length <= MODEL_ID_MAX_LENGTH &&
          id.none { it.isWhitespace() || it.isISOControl() }
      }
      .distinct()
      .take(MAX_MODELS_COUNT)
      .toList()
    if (models.isEmpty()) return AppResult.Failure(AppError.Validation("服务未返回可用模型"))
    return AppResult.Success(models)
  }

  // ---------------------------------------------------------------------------
  // HTTP / 错误映射
  // ---------------------------------------------------------------------------

  private suspend fun execute(request: Request): AppResult<AiHttpResponse> {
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
      return AppResult.Failure(mapNetworkError(e))
    }
    return try {
      response.use { raw ->
        val body = withContext(Dispatchers.IO) { raw.body?.string().orEmpty() }
        AppResult.Success(AiHttpResponse(code = raw.code, headers = raw.headers, body = body))
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppResult.Failure(mapNetworkError(e))
    }
  }

  private fun mapNetworkError(error: Throwable): AppError = when {
    error is SocketTimeoutException -> AppError.Timeout
    error is InterruptedIOException && error.message?.contains("timeout", ignoreCase = true) == true ->
      AppError.Timeout
    error is IOException -> AppError.Offline
    error is AppError -> error
    else -> AppError.Unknown(error)
  }

  private fun mapHttpError(
    response: AiHttpResponse,
    apiKey: String,
    secrets: List<String> = emptyList(),
  ): AppError {
    val detail = sanitizeAiDetail(aiErrorMessage(response.body), apiKey, secrets)
    return when (response.code) {
      401 -> AppError.Unauthorized
      429 -> AppError.RateLimited(resetAt = parseRetryAt(response.headers), detail = detail)
      else -> AppError.Http(response.code, detail)
    }
  }

  private fun parseRetryAt(headers: Headers): Long? {
    val retryAfter = headers["Retry-After"]?.trim()?.takeIf { it.isNotEmpty() }
    if (retryAfter != null) {
      retryAfter.toLongOrNull()?.let { seconds ->
        return System.currentTimeMillis() + seconds.coerceAtLeast(0L) * 1000L
      }
      try {
        return ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME)
          .toInstant()
          .toEpochMilli()
      } catch (_: Exception) {
        // 继续尝试 x-ratelimit-reset
      }
    }
    headers["x-ratelimit-reset"]?.trim()?.toLongOrNull()?.let { seconds ->
      if (seconds > 0L) return seconds * 1000L
    }
    return null
  }

  private fun parseChatResponse(body: String): AppResult<ChatResponse> {
    if (body.isBlank()) return AppResult.Failure(AppError.Validation("响应为空"))
    return try {
      AppResult.Success(json.decodeFromString(ChatResponse.serializer(), body))
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // 不把 SerializationException 的消息（可能包含输出片段）带进 AppError。
      AppResult.Failure(AppError.Validation("响应解析失败"))
    }
  }

  private fun aiErrorMessage(body: String): String? {
    if (body.isBlank()) return null
    val obj = try {
      json.parseToJsonElement(body) as? JsonObject
    } catch (_: Exception) {
      null
    } ?: return null
    val errorField = obj["error"]
    val nestedMessage = ((errorField as? JsonObject)?.get("message") as? JsonPrimitive)
      ?.contentOrNull
      ?.takeIf { it.isNotBlank() }
    val directMessage = (obj["message"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    val errorText = (errorField as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    return nestedMessage ?: directMessage ?: errorText
  }

  private fun sanitizeAiDetail(
    raw: String?,
    apiKey: String,
    secrets: List<String> = emptyList(),
    maxLength: Int = ERROR_DETAIL_MAX_LENGTH,
  ): String? {
    var text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    if (apiKey.isNotEmpty()) text = text.replace(apiKey, "[REDACTED]")
    for (secret in secrets) {
      // 过短的 prompt 片段（如 "s"）会误伤正常错误文案，仅脱敏足够长的文本。
      if (secret.length >= MIN_REDACT_SECRET_LENGTH) text = text.replace(secret, "[REDACTED]")
    }
    text = SK_KEY_REGEX.replace(text, "[REDACTED]")
    text = BEARER_REGEX.replace(text, "[REDACTED]")
    text = WHITESPACE_REGEX.replace(text, " ")
    if (text.length > maxLength) {
      text = text.take((maxLength - 1).coerceAtLeast(0)).trimEnd() + "…"
    }
    return text.takeIf { it.isNotEmpty() }
  }

  private data class AiHttpResponse(
    val code: Int,
    val headers: Headers,
    val body: String,
  )

  companion object {
    const val DEFAULT_BASE_URL: String = "https://api.deepseek.com"
    const val DEFAULT_MODEL: String = "deepseek-chat"
    const val CHAT_COMPLETIONS_PATH: String = "/chat/completions"
    const val MODELS_PATH: String = "/models"
    const val DEFAULT_MAX_OUTPUT_CHARS: Int = 200_000
    const val MAX_MODELS_COUNT: Int = 300
    const val MODEL_ID_MAX_LENGTH: Int = 100
    const val USER_AGENT: String = "GitNote-Android"

    private const val ERROR_DETAIL_MAX_LENGTH: Int = 200
    private const val MIN_REDACT_SECRET_LENGTH: Int = 12
    private const val HEX_DIGITS: String = "0123456789abcdef"
    private val JSON_MEDIA_TYPE = "application/json".toMediaType()

    private val SK_KEY_REGEX = Regex("""(?i)\bsk-[A-Za-z0-9_\-]{8,}\b""")
    private val BEARER_REGEX = Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=\-]+""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    /** AI 客户端默认 Json：忽略未知字段、宽松读取、null 回退默认值（不启用 encodeDefaults）。 */
    fun defaultJson(): Json = Json {
      ignoreUnknownKeys = true
      isLenient = true
      explicitNulls = false
      coerceInputValues = true
    }
  }
}

@Serializable
private data class ChatMessage(
  val role: String,
  val content: String,
)

@Serializable
private data class ChatRequest(
  val model: String,
  val messages: List<ChatMessage>,
  val stream: Boolean,
)

@Serializable
private data class ChatUsage(
  @SerialName("prompt_tokens") val promptTokens: Int? = null,
  @SerialName("completion_tokens") val completionTokens: Int? = null,
  /** 部分服务商（OpenRouter 等）在 usage 中返回本次费用，单位 USD；未返回为 null。 */
  val cost: Double? = null,
)

@Serializable
private data class ChatMessageContent(
  val role: String? = null,
  val content: String? = null,
)

@Serializable
private data class ChatChoice(
  val message: ChatMessageContent? = null,
  @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
private data class ChatResponse(
  val choices: List<ChatChoice> = emptyList(),
  val usage: ChatUsage? = null,
)
