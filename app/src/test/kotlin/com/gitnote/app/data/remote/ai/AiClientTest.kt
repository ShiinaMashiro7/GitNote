package com.gitnote.app.data.remote.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AiClientTest {
  private lateinit var server: MockWebServer
  private lateinit var http: OkHttpClient
  private lateinit var aiClient: AiClient

  private val apiKey = "sk-test-secret-key-1234567890"

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    http = aiTestHttpClient()
    aiClient = AiClient(httpClient = http, json = AiClient.defaultJson())
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  private fun connection(
    baseUrl: String = server.url("/v1/").toString(),
    model: String = "deepseek-chat",
    key: String = apiKey,
  ): AiConnection = AiConnection(baseUrl = baseUrl, model = model, apiKey = key)

  private fun takeRequest(): RecordedRequest =
    server.takeRequest(2, TimeUnit.SECONDS)
      ?: throw AssertionError("Expected a request but MockWebServer did not receive one")

  private fun <T> AppResult<T>.success(): T = when (this) {
    is AppResult.Success -> value
    is AppResult.Failure -> throw AssertionError("Expected Success but was Failure($error)")
  }

  private fun AppResult<*>.failure(): AppError = when (this) {
    is AppResult.Failure -> error
    is AppResult.Success -> throw AssertionError("Expected Failure but was Success($value)")
  }

  private fun chatJson(
    content: String = "这是摘要 ✅\n- 要点",
    promptTokens: Int? = 120,
    completionTokens: Int? = 45,
    costUsd: Double? = null,
  ): String = buildJsonObject {
    put("id", "chatcmpl-1")
    put("object", "chat.completion")
    putJsonArray("choices") {
      addJsonObject {
        put("index", 0)
        putJsonObject("message") {
          put("role", "assistant")
          put("content", content)
        }
        put("finish_reason", "stop")
      }
    }
    if (promptTokens != null || completionTokens != null) {
      putJsonObject("usage") {
        if (promptTokens != null) put("prompt_tokens", promptTokens)
        if (completionTokens != null) put("completion_tokens", completionTokens)
        put("total_tokens", (promptTokens ?: 0) + (completionTokens ?: 0))
        if (costUsd != null) put("cost", costUsd)
      }
    }
  }.toString()

  // ---------------------------------------------------------------------------
  // 请求构造与成功解析
  // ---------------------------------------------------------------------------

  @Test
  fun chat_postsOpenAiCompatibleRequestAndParsesResponse(): Unit = runBlocking {
    val content = "这是摘要 ✅\n- 要点"
    server.enqueue(aiJsonResponse(chatJson(content = content, promptTokens = 120, completionTokens = 45)))
    val systemPrompt = "系统提示：你是摘要助手"
    val userPrompt = "用户 README 内容：\n# Demo\n正文"

    val response = aiClient.chat(connection(), systemPrompt, userPrompt).success()

    assertEquals(content, response.content)
    assertEquals(120, response.tokensIn)
    assertEquals(45, response.tokensOut)
    assertNull(response.costUsd)

    val request = takeRequest()
    assertEquals("POST", request.method)
    assertEquals("/v1/chat/completions", request.requestUrl!!.encodedPath)
    assertEquals("Bearer $apiKey", request.getHeader("Authorization"))
    assertEquals("application/json", request.getHeader("Content-Type"))
    assertEquals("application/json", request.getHeader("Accept"))
    assertEquals(AiClient.USER_AGENT, request.getHeader("User-Agent"))

    val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
    assertEquals("deepseek-chat", body["model"]!!.jsonPrimitive.content)
    assertTrue(body.containsKey("stream"))
    assertFalse(body["stream"]!!.jsonPrimitive.boolean)
    val messages = body["messages"]!!.jsonArray
    assertEquals(2, messages.size)
    assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
    assertEquals(systemPrompt, messages[0].jsonObject["content"]!!.jsonPrimitive.content)
    assertEquals("user", messages[1].jsonObject["role"]!!.jsonPrimitive.content)
    assertEquals(userPrompt, messages[1].jsonObject["content"]!!.jsonPrimitive.content)
    assertEquals(setOf("model", "messages", "stream"), body.keys)
  }

  @Test
  fun chat_normalizesBaseUrlVariantsToSingleChatCompletionsEndpoint(): Unit = runBlocking {
    val fullEndpoint = server.url("/v1/chat/completions").toString()
    val trailingSlash = "  ${server.url("/v1/")}  "
    val root = server.url("/").toString()
    repeat(3) { server.enqueue(aiJsonResponse(chatJson(content = "ok"))) }

    assertEquals("ok", aiClient.chat(connection(baseUrl = fullEndpoint), "s", "u").success().content)
    assertEquals("ok", aiClient.chat(connection(baseUrl = trailingSlash), "s", "u").success().content)
    assertEquals("ok", aiClient.chat(connection(baseUrl = root), "s", "u").success().content)

    val paths = (1..3).map { takeRequest().requestUrl!!.encodedPath }
    assertEquals(
      listOf("/v1/chat/completions", "/v1/chat/completions", "/chat/completions"),
      paths,
    )
  }

  @Test
  fun chat_successWithoutUsageLeavesTokensNull(): Unit = runBlocking {
    server.enqueue(
      aiJsonResponse("""{"choices":[{"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}"""),
    )

    val response = aiClient.chat(connection(), "s", "u").success()

    assertEquals("ok", response.content)
    assertNull(response.tokensIn)
    assertNull(response.tokensOut)
    assertNull(response.costUsd)
    takeRequest()
  }

  @Test
  fun chat_parsesProviderReportedCostFromUsage(): Unit = runBlocking {
    server.enqueue(
      aiJsonResponse(chatJson(promptTokens = 1000, completionTokens = 250, costUsd = 0.0012345)),
    )

    val response = aiClient.chat(connection(), "s", "u").success()

    assertEquals(1000, response.tokensIn)
    assertEquals(250, response.tokensOut)
    assertEquals(0.0012345, response.costUsd!!, 1e-12)
    takeRequest()
  }

  @Test
  fun chat_ignoresNegativeOrNonFiniteCost(): Unit = runBlocking {
    server.enqueue(
      aiJsonResponse(chatJson(promptTokens = 10, completionTokens = 5, costUsd = -0.5)),
    )
    assertNull(aiClient.chat(connection(), "s", "u").success().costUsd)
    takeRequest()
  }

  // ---------------------------------------------------------------------------
  // Base URL 规范化 / 校验 / 指纹
  // ---------------------------------------------------------------------------

  @Test
  fun normalizeBaseUrl_handlesDefaultCustomFullEndpointAndTrailingSlashes() {
    assertEquals("https://api.deepseek.com", aiClient.normalizeBaseUrl("https://api.deepseek.com"))
    assertEquals("https://api.deepseek.com", aiClient.normalizeBaseUrl("https://api.deepseek.com/"))
    assertEquals("https://api.deepseek.com", aiClient.normalizeBaseUrl("  https://api.deepseek.com/  "))
    assertEquals(
      "https://api.deepseek.com",
      aiClient.normalizeBaseUrl("https://api.deepseek.com/chat/completions"),
    )
    assertEquals(
      "https://api.deepseek.com",
      aiClient.normalizeBaseUrl("https://api.deepseek.com/chat/completions/"),
    )
    assertEquals("https://host/v1", aiClient.normalizeBaseUrl("https://host/v1"))
    assertEquals("https://host/v1", aiClient.normalizeBaseUrl("https://host/v1/"))
    assertEquals("https://host/v1", aiClient.normalizeBaseUrl("https://host/v1///"))
    assertEquals("https://host/v1", aiClient.normalizeBaseUrl("https://host/v1/chat/completions"))
    assertEquals(
      "https://host/v1",
      aiClient.normalizeBaseUrl("  https://host/v1/chat/completions/  "),
    )
    assertEquals("", aiClient.normalizeBaseUrl("   "))
    assertEquals("", aiClient.normalizeBaseUrl(""))
  }

  @Test
  fun validateBaseUrl_enforcesHttpsAndRejectsInvalidInputs() {
    fun ok(url: String) {
      assertTrue("expected valid: $url", aiClient.validateBaseUrl(url) is AppResult.Success)
    }

    fun bad(url: String, allowHttpForTests: Boolean = false) {
      val error = aiClient.validateBaseUrl(url, allowHttpForTests).failure()
      assertTrue("expected Validation for $url but was $error", error is AppError.Validation)
    }

    ok("https://api.deepseek.com")
    ok("https://api.deepseek.com/")
    ok(" https://host/v1/chat/completions ")
    ok("https://host:8443/openai/v1")

    bad("")
    bad("   ")
    bad("http://api.deepseek.com")
    bad("http://localhost:8080/v1")
    bad("ftp://host/v1")
    bad("not a url")
    bad("https://host/v1?x=1")
    bad("https://host/v1#frag")

    assertTrue(
      aiClient.validateBaseUrl("http://localhost:8080/v1", allowHttpForTests = true) is AppResult.Success,
    )
    assertTrue(
      aiClient.validateBaseUrl("http://127.0.0.1:1234/v1/chat/completions", allowHttpForTests = true) is AppResult.Success,
    )
    bad("ftp://localhost:8080/v1", allowHttpForTests = true)
  }

  @Test
  fun endpointFingerprint_matchesSha256OfNormalizedLowercaseBaseUrl() {
    // sha256("https://api.deepseek.com")
    val expectedDefault = "a34e2a4708ed1c61008a151688838dcf1c44d4e7f08054633e72ba7c0b16cfc1"
    // sha256("https://host/v1")
    val expectedCustom = "ac9155fdf06567ceee29a98db867db2edc2fa762db23011b047faf504e08c1f5"

    assertEquals(expectedDefault, aiClient.endpointFingerprint("https://api.deepseek.com"))
    assertEquals(
      expectedDefault,
      aiClient.endpointFingerprint("  https://API.DeepSeek.com/  "),
    )
    assertEquals(
      expectedDefault,
      aiClient.endpointFingerprint("https://api.deepseek.com/chat/completions"),
    )
    assertEquals(
      expectedDefault,
      aiClient.endpointFingerprint("https://api.deepseek.com/chat/completions/"),
    )
    assertEquals(expectedCustom, aiClient.endpointFingerprint("https://host/v1"))
    assertEquals(expectedCustom, aiClient.endpointFingerprint("https://host/v1/"))
    assertEquals(expectedCustom, aiClient.endpointFingerprint("https://host/v1/chat/completions/"))

    val fingerprint = aiClient.endpointFingerprint("https://host/v1")
    assertEquals(64, fingerprint.length)
    assertTrue(Regex("[0-9a-f]{64}").matches(fingerprint))
    assertTrue(fingerprint == fingerprint.lowercase())

    assertFalse(fingerprint == aiClient.endpointFingerprint("https://host/v2"))
    assertFalse(fingerprint == aiClient.endpointFingerprint("https://api.deepseek.com"))
    assertEquals(expectedCustom, aiClient.endpointFingerprint("https://host/v1/whatever-should-not-matter".replace("/whatever-should-not-matter", "")))
  }

  @Test
  fun aiConnection_toStringRedactsApiKey() {
    val connection = connection(baseUrl = "https://api.deepseek.com", model = "deepseek-chat")

    val text = connection.toString()

    assertFalse(text.contains(apiKey))
    assertTrue(text.contains("[REDACTED]"))
    assertTrue(text.contains("https://api.deepseek.com"))
    assertTrue(text.contains("deepseek-chat"))
    assertEquals(apiKey, connection.apiKey)
  }

  // ---------------------------------------------------------------------------
  // 错误映射与脱敏
  // ---------------------------------------------------------------------------

  @Test
  fun chat_401MapsToUnauthorizedWithoutLeakingKey(): Unit = runBlocking {
    server.enqueue(
      aiJsonResponse(
        """{"error":{"message":"Incorrect API key provided: $apiKey","type":"invalid_request_error","code":"invalid_api_key"}}""",
        code = 401,
      ),
    )

    var error: AppError? = null
    val captured = captureStreams {
      runBlocking {
        error = aiClient.chat(connection(), "s", "u").failure()
      }
    }

    assertEquals(AppError.Unauthorized, error)
    assertFalse(error.toString().contains(apiKey))
    assertFalse(captured.contains(apiKey))
    assertFalse(captured.contains("Bearer"))
    assertFalse(captured.contains("Incorrect API key"))
    val request = takeRequest()
    assertEquals("Bearer $apiKey", request.getHeader("Authorization"))
  }

  @Test
  fun chat_429MapsToRateLimitedWithRetryAfterOrResetHeader(): Unit = runBlocking {
    val before = System.currentTimeMillis()
    server.enqueue(
      aiJsonResponse(
        """{"error":{"message":"Rate limit reached for requests","type":"requests"}}""",
        code = 429,
        headers = mapOf("Retry-After" to "30"),
      ),
    )
    val retryAfterError = aiClient.chat(connection(), "s", "u").failure() as AppError.RateLimited
    val after = System.currentTimeMillis()
    val resetAt = retryAfterError.resetAt
    assertNotNull(resetAt)
    assertTrue(resetAt!! >= before + 30_000L)
    assertTrue(resetAt <= after + 30_000L)
    assertEquals("Rate limit reached for requests", retryAfterError.detail)
    takeRequest()

    server.enqueue(
      aiJsonResponse(
        """{"error":{"message":"Rate limit reached"}}""",
        code = 429,
      ),
    )
    val noHeaders = aiClient.chat(connection(), "s", "u").failure() as AppError.RateLimited
    assertNull(noHeaders.resetAt)
    assertEquals("Rate limit reached", noHeaders.detail)
    takeRequest()

    server.enqueue(
      aiJsonResponse(
        """{"error":{"message":"Rate limit reached"}}""",
        code = 429,
        headers = mapOf("x-ratelimit-reset" to "1700003600"),
      ),
    )
    val resetHeader = aiClient.chat(connection(), "s", "u").failure() as AppError.RateLimited
    assertEquals(1_700_003_600_000L, resetHeader.resetAt)
    takeRequest()
  }

  @Test
  fun chat_otherHttpErrorsMapToHttpWithShortSanitizedDetail(): Unit = runBlocking {
    server.enqueue(aiJsonResponse("""{"error":{"message":"Internal server error"}}""", code = 500))
    assertEquals(AppError.Http(500, "Internal server error"), aiClient.chat(connection(), "s", "u").failure())
    takeRequest()

    server.enqueue(aiJsonResponse("""{"error":{"message":"Model not found"}}""", code = 400))
    assertEquals(AppError.Http(400, "Model not found"), aiClient.chat(connection(), "s", "u").failure())
    takeRequest()

    server.enqueue(aiJsonResponse("""{"error":{"message":"Forbidden"}}""", code = 403))
    assertEquals(AppError.Http(403, "Forbidden"), aiClient.chat(connection(), "s", "u").failure())
    takeRequest()

    // 非 JSON 错误正文不进入 detail
    server.enqueue(
      aiJsonResponse("<html>secret-body-marker</html>", code = 502)
        .setHeader("Content-Type", "text/html"),
    )
    val htmlError = aiClient.chat(connection(), "s", "u").failure()
    assertEquals(AppError.Http(502, null), htmlError)
    assertFalse(htmlError.toString().contains("secret-body-marker"))
    takeRequest()

    // 超长 + 回显 key / 其它 sk- key / Bearer → 截断并脱敏
    val tail = "q".repeat(500)
    server.enqueue(
      aiJsonResponse(
        """{"error":{"message":"upstream error for key $apiKey and sk-another-secret-key-999 with Bearer abc.def $tail"}}""",
        code = 500,
      ),
    )
    val redacted = aiClient.chat(connection(), "s", "u").failure() as AppError.Http
    val detail = redacted.detail
    assertNotNull(detail)
    assertTrue(detail!!.length <= 200)
    assertFalse(detail.contains(apiKey))
    assertFalse(detail.contains("sk-another-secret-key-999"))
    assertFalse(detail.contains("abc.def"))
    assertFalse(detail.contains("q".repeat(250)))
    assertTrue(detail.endsWith("…"))
    assertTrue(detail.contains("[REDACTED]"))
    takeRequest()
  }

  @Test
  fun chat_promptOrReadmeEchoedInUpstreamErrorIsRedacted(): Unit = runBlocking {
    val systemPrompt = "SYSTEM_PROMPT_SECRET_42"
    val readmeSentence = "README_SENTENCE_SECRET: 这里是不应外泄的 README 内容。"
    val userPrompt = "请总结 README：\n$readmeSentence\n（结束）"
    val body = buildJsonObject {
      putJsonObject("error") {
        put("message", "invalid request; prompt was: $systemPrompt / $userPrompt ; key $apiKey")
        put("type", "invalid_request_error")
      }
    }.toString()
    server.enqueue(aiJsonResponse(body, code = 400))

    val error = aiClient.chat(connection(), systemPrompt, userPrompt).failure() as AppError.Http

    assertEquals(400, error.code)
    val detail = error.detail
    assertNotNull(detail)
    assertFalse(detail!!.contains("SYSTEM_PROMPT_SECRET_42"))
    assertFalse(detail.contains("README_SENTENCE_SECRET"))
    assertFalse(detail.contains(apiKey))
    assertTrue(detail.contains("[REDACTED]"))
    assertTrue(detail.length <= 200)
    takeRequest()
  }

  @Test
  fun chat_emptyOrMissingContentFailsValidation(): Unit = runBlocking {
    val bodies = listOf(
      """{"choices":[{"message":{"role":"assistant","content":""}}]}""",
      """{"choices":[{"message":{"role":"assistant","content":"   \n\t"}}]}""",
      """{"choices":[]}""",
      """{"choices":[{"message":{"role":"assistant"}}]}""",
      """{"choices":[{"message":{"role":"assistant","content":null}}]}""",
      """{}""",
      """{"choices":null}""",
    )
    for (body in bodies) {
      server.enqueue(aiJsonResponse(body))
      val error = aiClient.chat(connection(), "s", "u").failure()
      assertEquals("body=$body", AppError.Validation("AI 返回内容为空"), error)
      takeRequest()
    }
  }

  @Test
  fun chat_tooLongOutputFailsWithoutTruncating(): Unit = runBlocking {
    assertEquals(200_000, AiClient.DEFAULT_MAX_OUTPUT_CHARS)

    // 超过自定义上限：失败，不返回截断
    server.enqueue(aiJsonResponse(chatJson(content = "12345678901")))
    assertEquals(
      AppError.Validation("AI 输出超过长度上限"),
      aiClient.chat(connection(), "s", "u", maxOutputChars = 10).failure(),
    )
    takeRequest()

    // 恰好等于上限：成功并保留完整内容
    server.enqueue(aiJsonResponse(chatJson(content = "0123456789")))
    val exact = aiClient.chat(connection(), "s", "u", maxOutputChars = 10).success()
    assertEquals("0123456789", exact.content)
    takeRequest()

    // 默认上限 200_000：200_001 字符失败
    val tooLong = "a".repeat(AiClient.DEFAULT_MAX_OUTPUT_CHARS + 1)
    server.enqueue(aiJsonResponse(chatJson(content = tooLong, promptTokens = null, completionTokens = null)))
    assertEquals(
      AppError.Validation("AI 输出超过长度上限"),
      aiClient.chat(connection(), "s", "u").failure(),
    )
    takeRequest()
  }

  @Test
  fun chat_invalidJsonAndEmptyBodyFailValidationWithoutLeakingBody(): Unit = runBlocking {
    server.enqueue(
      aiJsonResponse("""{"choices":[{"message":{"content":"UNIQUE_OUTPUT_MARKER_PARTIAL"""),
    )
    val malformed = aiClient.chat(connection(), "s", "u").failure()
    assertEquals(AppError.Validation("响应解析失败"), malformed)
    assertFalse(malformed.toString().contains("UNIQUE_OUTPUT_MARKER_PARTIAL"))
    takeRequest()

    server.enqueue(aiJsonResponse(""))
    assertEquals(
      AppError.Validation("响应为空"),
      aiClient.chat(connection(), "s", "u").failure(),
    )
    takeRequest()
  }

  @Test
  fun chat_networkTimeoutMapsToTimeout(): Unit = runBlocking {
    val slowAi = AiClient(
      httpClient = aiTestHttpClient(readTimeoutMs = 250L, callTimeoutMs = 5_000L),
    )
    server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

    val error = slowAi.chat(connection(), "s", "u").failure()

    assertEquals(AppError.Timeout, error)
    takeRequest()
  }

  @Test
  fun chat_callTimeoutMapsToTimeout(): Unit = runBlocking {
    val callTimeoutAi = AiClient(
      httpClient = aiTestHttpClient(readTimeoutMs = 5_000L, callTimeoutMs = 250L),
    )
    server.enqueue(aiJsonResponse(chatJson(content = "late")).setHeadersDelay(900, TimeUnit.MILLISECONDS))

    val error = callTimeoutAi.chat(connection(), "s", "u").failure()

    assertEquals(AppError.Timeout, error)
    takeRequest()
  }

  @Test
  fun chat_connectionFailureMapsToOffline(): Unit = runBlocking {
    val deadServer = MockWebServer()
    deadServer.start()
    val deadBaseUrl = deadServer.url("/v1").toString()
    deadServer.shutdown()
    val offlineHttp = aiTestHttpClient(readTimeoutMs = 1_000L, connectTimeoutMs = 1_000L)
      .newBuilder()
      .retryOnConnectionFailure(false)
      .build()
    val offlineAi = AiClient(offlineHttp)

    val error = offlineAi.chat(connection(baseUrl = deadBaseUrl), "s", "u").failure()

    assertEquals(AppError.Offline, error)
  }

  @Test
  fun chat_validatesInputsWithoutHttpRequest(): Unit = runBlocking {
    assertEquals(AppError.NoAiKey, aiClient.chat(connection(key = "   "), "s", "u").failure())
    assertEquals(
      AppError.Validation("AI 模型不能为空"),
      aiClient.chat(connection(model = "  "), "s", "u").failure(),
    )
    assertEquals(
      AppError.Validation("输出长度上限无效"),
      aiClient.chat(connection(), "s", "u", maxOutputChars = 0).failure(),
    )
    for (baseUrl in listOf("", "   ", "not a url", "ftp://host/v1", "https://host/v1?x=1", "https://host/v1#frag")) {
      val error = aiClient.chat(connection(baseUrl = baseUrl), "s", "u").failure()
      assertTrue("baseUrl=$baseUrl -> $error", error is AppError.Validation)
    }
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun chat_doesNotLogKeyPromptOrReadmeToStandardStreams(): Unit = runBlocking {
    val systemMarker = "SYSTEM_STREAM_MARKER_123"
    val readmeMarker = "README_STREAM_MARKER_456"
    val captured = captureStreams {
      runBlocking {
        server.enqueue(aiJsonResponse(chatJson(content = "摘要输出")))
        val ok = aiClient.chat(connection(), systemMarker, "README: $readmeMarker").success()
        assertEquals("摘要输出", ok.content)
        takeRequest()

        val errorBody = buildJsonObject {
          putJsonObject("error") {
            put("message", "failed with key $apiKey, prompt $systemMarker and $readmeMarker")
          }
        }.toString()
        server.enqueue(aiJsonResponse(errorBody, code = 500))
        val error = aiClient.chat(connection(), systemMarker, "README: $readmeMarker").failure()
        assertTrue(error is AppError.Http)
        takeRequest()
      }
    }

    assertFalse(captured.contains(apiKey))
    assertFalse(captured.contains(systemMarker))
    assertFalse(captured.contains(readmeMarker))
    assertFalse(captured.contains("摘要输出"))
    assertFalse(captured.contains("Bearer"))
    assertFalse(captured.contains("Authorization"))
  }

  // ---- /models ----

  @Test
  fun `listModels parses OpenAI data array sends bearer and cleans ids`() = runBlocking {
    server.enqueue(
      aiJsonResponse(
        """{"object":"list","data":[{"id":"deepseek-chat"},{"id":" deepseek-reasoner "},{"id":"deepseek-chat"},{"id":"bad model"},{"id":"${"x".repeat(101)}"},{"name":"only-name"}]}""",
      ),
    )
    val models = aiClient.listModels(server.url("/v1/").toString(), apiKey).success()
    assertEquals(listOf("deepseek-chat", "deepseek-reasoner", "only-name"), models)
    val request = takeRequest()
    assertEquals("GET", request.method)
    assertEquals("/v1/models", request.path)
    assertEquals("Bearer $apiKey", request.getHeader("Authorization"))
    assertEquals("application/json", request.getHeader("Accept"))
    assertEquals(AiClient.USER_AGENT, request.getHeader("User-Agent"))
  }

  @Test
  fun `listModels accepts models array and top level array`() = runBlocking {
    server.enqueue(aiJsonResponse("""{"models":[{"name":"models/gemini-pro"},{"id":"gemini-1.5-flash"}]}"""))
    assertEquals(
      listOf("models/gemini-pro", "gemini-1.5-flash"),
      aiClient.listModels(server.url("/v1").toString(), apiKey).success(),
    )
    takeRequest()
    server.enqueue(aiJsonResponse("""["qwen-max","qwen-plus",{"id":"qwen-turbo"}]"""))
    assertEquals(
      listOf("qwen-max", "qwen-plus", "qwen-turbo"),
      aiClient.listModels(server.url("/v1/chat/completions").toString(), apiKey).success(),
    )
    assertEquals("/v1/models", takeRequest().path)
  }

  @Test
  fun `listModels rejects missing key and invalid base url without sending request`() = runBlocking {
    assertEquals(AppError.NoAiKey, aiClient.listModels(server.url("/v1/").toString(), "   ").failure())
    assertTrue(
      aiClient.listModels("ftp://example.com/v1", apiKey).failure() is AppError.Validation,
    )
    assertEquals(0, server.requestCount)
  }

  @Test
  fun `listModels maps 401 404 and rate limit without leaking key`() = runBlocking {
    server.enqueue(
      aiJsonResponse(
        """{"error":{"message":"Incorrect API key provided: $apiKey"}}""",
        code = 401,
      ),
    )
    assertEquals(AppError.Unauthorized, aiClient.listModels(server.url("/v1/").toString(), apiKey).failure())
    takeRequest()

    server.enqueue(aiJsonResponse("""{"error":{"message":"Not Found"}}""", code = 404))
    val notFound = aiClient.listModels(server.url("/v1/").toString(), apiKey).failure()
    assertTrue(notFound is AppError.Http && notFound.code == 404)
    assertFalse((notFound as AppError.Http).detail.orEmpty().contains(apiKey))
    takeRequest()

    server.enqueue(aiJsonResponse("""{"error":{"message":"slow down"}}""", code = 429))
    val limited = aiClient.listModels(server.url("/v1/").toString(), apiKey).failure()
    assertTrue(limited is AppError.RateLimited)
    takeRequest()
    Unit
  }

  @Test
  fun `listModels returns validation failures for empty or malformed body`() = runBlocking {
    server.enqueue(aiJsonResponse("""{"data":[]}"""))
    assertTrue(aiClient.listModels(server.url("/v1/").toString(), apiKey).failure() is AppError.Validation)
    takeRequest()

    server.enqueue(aiJsonResponse("""{"data":[{"id":"   "},{"id":"a b"}]}"""))
    assertTrue(aiClient.listModels(server.url("/v1/").toString(), apiKey).failure() is AppError.Validation)
    takeRequest()

    server.enqueue(aiJsonResponse("not json"))
    assertTrue(aiClient.listModels(server.url("/v1/").toString(), apiKey).failure() is AppError.Validation)
    takeRequest()

    server.enqueue(aiJsonResponse(""))
    assertTrue(aiClient.listModels(server.url("/v1/").toString(), apiKey).failure() is AppError.Validation)
    takeRequest()
    Unit
  }
}

private fun aiTestHttpClient(
  readTimeoutMs: Long = 3_000L,
  connectTimeoutMs: Long = 3_000L,
  callTimeoutMs: Long = 15_000L,
): OkHttpClient = OkHttpClient.Builder()
  .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
  .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
  .writeTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
  .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
  .build()

private fun aiJsonResponse(
  body: String,
  code: Int = 200,
  headers: Map<String, String> = emptyMap(),
): MockResponse = MockResponse()
  .setResponseCode(code)
  .setHeader("Content-Type", "application/json; charset=utf-8")
  .apply { headers.forEach { (name, value) -> setHeader(name, value) } }
  .setBody(body)

private inline fun captureStreams(block: () -> Unit): String {
  val originalOut = System.out
  val originalErr = System.err
  val buffer = ByteArrayOutputStream()
  val stream = PrintStream(buffer, true, "UTF-8")
  try {
    System.setOut(stream)
    System.setErr(stream)
    block()
  } finally {
    System.setOut(originalOut)
    System.setErr(originalErr)
    stream.flush()
  }
  return buffer.toString("UTF-8")
}
