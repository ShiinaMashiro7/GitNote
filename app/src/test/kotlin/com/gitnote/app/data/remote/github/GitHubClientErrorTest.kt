package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.SearchSort
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GitHubClientErrorTest {
  private lateinit var server: MockWebServer
  private lateinit var http: OkHttpClient
  private lateinit var client: GitHubClient

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    http = testHttpClient()
    client = GitHubClient(
      httpClient = http,
      baseUrl = server.baseUrl(),
      tokenProvider = TokenProvider { TEST_TOKEN },
      timeProvider = fixedTimeProvider(),
    )
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  private fun takeRequest(): okhttp3.mockwebserver.RecordedRequest =
    server.takeRequest(2, TimeUnit.SECONDS)
      ?: throw AssertionError("Expected a request but MockWebServer did not receive one")

  @Test
  fun http401MapsToUnauthorized(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"Bad credentials","documentation_url":"https://docs.github.com"}""", code = 401))

    val error = client.getRepo("octocat", "hello-world").expectFailure()

    assertEquals(AppError.Unauthorized, error)
    assertEquals("需要登录 GitHub", error.message)
    assertFalse(error.toString().contains(TEST_TOKEN))
    assertFalse(error.toString().contains("documentation_url"))
    takeRequest()
  }

  @Test
  fun http403WithRateLimitHeadersMapsToRateLimitedWithResetSecondsToMillis(): Unit = runBlocking {
    val longMessage = "API rate limit exceeded for 203.0.113.7. " + "x".repeat(400)
    server.enqueue(
      jsonResponse(
        """{"message":"$longMessage","documentation_url":"https://docs.github.com/rest/overview/resources-in-the-rest-api#rate-limiting"}""",
        code = 403,
        headers = mapOf(
          "X-RateLimit-Limit" to "60",
          "X-RateLimit-Remaining" to "0",
          "X-RateLimit-Reset" to "1700003600",
        ),
      ),
    )

    val error = client.searchRepos("kotlin", SearchSort.BEST_MATCH, 1).expectFailure()

    val rateLimited = error as AppError.RateLimited
    assertEquals(1_700_003_600_000L, rateLimited.resetAt)
    val detail = rateLimited.detail
    assertNotNull(detail)
    assertTrue(detail!!.startsWith("API rate limit exceeded for 203.0.113.7."))
    assertTrue(detail.length <= 200)
    // 截断到 200 字符：不能带出完整长正文（400 个 x），末尾是省略号
    assertFalse(detail.contains("x".repeat(250)))
    assertTrue(detail.endsWith("…"))
    assertFalse(detail.contains("documentation_url"))
    assertFalse(error.toString().contains(TEST_TOKEN))
    takeRequest()
  }

  @Test
  fun http403SecondaryRateLimitUsesRetryAfterOrBodyWithoutHeaders(): Unit = runBlocking {
    // Retry-After 秒 → now + 秒*1000
    server.enqueue(
      jsonResponse(
        """{"message":"You have exceeded a secondary rate limit. Please wait a few minutes before you try again."}""",
        code = 403,
        headers = mapOf("Retry-After" to "60"),
      ),
    )
    val withRetryAfter = client.getRepo("octocat", "hello-world").expectFailure() as AppError.RateLimited
    assertEquals(TEST_NOW + 60_000L, withRetryAfter.resetAt)
    assertTrue(withRetryAfter.detail!!.startsWith("You have exceeded a secondary rate limit."))
    takeRequest()

    // 仅正文说明 rate limit，无头 → RateLimited(resetAt = null)
    server.enqueue(
      jsonResponse(
        """{"message":"You have exceeded a secondary rate limit."}""",
        code = 403,
      ),
    )
    val bodyOnly = client.getRepo("octocat", "hello-world").expectFailure() as AppError.RateLimited
    assertNull(bodyOnly.resetAt)
    takeRequest()
  }

  @Test
  fun http403WithoutRateLimitSignalMapsToHttp(): Unit = runBlocking {
    server.enqueue(
      jsonResponse("""{"message":"Resource not accessible by integration"}""", code = 403),
    )

    val error = client.getRepo("octocat", "hello-world").expectFailure()

    assertEquals(AppError.Http(403, "Resource not accessible by integration"), error)
    takeRequest()
  }

  @Test
  fun http429MapsToRateLimitedWithRetryAfterOrResetHeader(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        """{"message":"You have exceeded a secondary rate limit."}""",
        code = 429,
        headers = mapOf("Retry-After" to "120"),
      ),
    )
    val retryAfter = client.getRepo("octocat", "hello-world").expectFailure() as AppError.RateLimited
    assertEquals(TEST_NOW + 120_000L, retryAfter.resetAt)
    assertEquals("You have exceeded a secondary rate limit.", retryAfter.detail)
    takeRequest()

    server.enqueue(
      jsonResponse(
        """{"message":"Too many requests"}""",
        code = 429,
        headers = mapOf("X-RateLimit-Reset" to "1700003600"),
      ),
    )
    val resetHeader = client.getRepo("octocat", "hello-world").expectFailure() as AppError.RateLimited
    assertEquals(1_700_003_600_000L, resetHeader.resetAt)
    takeRequest()
  }

  @Test
  fun http422MapsToHttpWithMessage(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        """{"message":"Validation Failed","errors":[{"resource":"Search","field":"q","code":"missing"}],"documentation_url":"https://docs.github.com"}""",
        code = 422,
      ),
    )

    val error = client.searchRepos("", SearchSort.BEST_MATCH, 1).expectFailure()

    assertEquals(AppError.Http(422, "Validation Failed"), error)
    assertFalse(error.toString().contains("documentation_url"))
    takeRequest()
  }

  @Test
  fun http5xxMapsToHttpWithShortOrMissingJsonDetail(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"Server Error"}""", code = 500))
    assertEquals(
      AppError.Http(500, "Server Error"),
      client.getRepo("octocat", "hello-world").expectFailure(),
    )
    takeRequest()

    server.enqueue(jsonResponse("", code = 503))
    assertEquals(AppError.Http(503, null), client.getRepo("octocat", "hello-world").expectFailure())
    takeRequest()

    // 非 JSON 错误正文（HTML）不进入 detail
    server.enqueue(
      jsonResponse("<html><body>upstream secret-body-marker</body></html>", code = 502)
        .setHeader("Content-Type", "text/html"),
    )
    val htmlError = client.getRepo("octocat", "hello-world").expectFailure()
    assertEquals(AppError.Http(502, null), htmlError)
    assertFalse(htmlError.toString().contains("secret-body-marker"))
    takeRequest()
  }

  @Test
  fun readTimeoutMapsToTimeout(): Unit = runBlocking {
    val slowHttp = testHttpClient(readTimeoutMs = 250L, connectTimeoutMs = 1_000L, callTimeoutMs = 5_000L)
    val slowClient = GitHubClient(
      httpClient = slowHttp,
      baseUrl = server.baseUrl(),
      tokenProvider = TokenProvider { TEST_TOKEN },
      timeProvider = fixedTimeProvider(),
    )
    server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

    val error = slowClient.getRepo("octocat", "hello-world").expectFailure()

    assertEquals(AppError.Timeout, error)
    takeRequest()
  }

  @Test
  fun callTimeoutMapsToTimeout(): Unit = runBlocking {
    val callTimeoutHttp = testHttpClient(readTimeoutMs = 5_000L, connectTimeoutMs = 1_000L, callTimeoutMs = 250L)
    val callTimeoutClient = GitHubClient(
      httpClient = callTimeoutHttp,
      baseUrl = server.baseUrl(),
      tokenProvider = TokenProvider { TEST_TOKEN },
      timeProvider = fixedTimeProvider(),
    )
    server.enqueue(jsonResponse(repoJson()).setHeadersDelay(900, TimeUnit.MILLISECONDS))

    val error = callTimeoutClient.getRepo("octocat", "hello-world").expectFailure()

    assertEquals(AppError.Timeout, error)
    takeRequest()
  }

  @Test
  fun connectionRefusedMapsToOffline(): Unit = runBlocking {
    val deadServer = MockWebServer()
    deadServer.start()
    val deadBaseUrl = deadServer.baseUrl()
    deadServer.shutdown()
    val noRetryHttp = testHttpClient(readTimeoutMs = 1_000L, connectTimeoutMs = 1_000L)
      .newBuilder()
      .retryOnConnectionFailure(false)
      .build()
    val offlineClient = GitHubClient(
      httpClient = noRetryHttp,
      baseUrl = deadBaseUrl,
      tokenProvider = TokenProvider { TEST_TOKEN },
      timeProvider = fixedTimeProvider(),
    )

    val error = offlineClient.getRepo("octocat", "hello-world").expectFailure()

    assertEquals(AppError.Offline, error)
  }

  @Test
  fun invalidJsonMissingFieldsAndEmptyBodyMapToValidationWithoutLeakingBody(): Unit = runBlocking {
    server.enqueue(
      jsonResponse("""{"total_count":1,"items":[{"id":BROKEN-"leak-body-marker"}]}"""),
    )
    val malformed = client.searchRepos("kotlin", SearchSort.BEST_MATCH, 1).expectFailure()
    assertEquals(AppError.Validation("响应解析失败"), malformed)
    assertFalse(malformed.toString().contains("leak-body-marker"))
    takeRequest()

    server.enqueue(jsonResponse("""{"id":"not-a-number","full_name":"leak-body-marker-2"}"""))
    val invalidType = client.getRepo("octocat", "hello-world").expectFailure()
    assertEquals(AppError.Validation("响应解析失败"), invalidType)
    assertFalse(invalidType.toString().contains("leak-body-marker-2"))
    takeRequest()

    server.enqueue(jsonResponse("""{"items":[{"name":"no-id"}]}"""))
    val missingRequired = client.searchRepos("kotlin", SearchSort.BEST_MATCH, 1).expectFailure()
    assertEquals(AppError.Validation("响应解析失败"), missingRequired)
    takeRequest()

    server.enqueue(jsonResponse(""))
    assertEquals(
      AppError.Validation("响应为空"),
      client.getRepo("octocat", "hello-world").expectFailure(),
    )
    takeRequest()
  }

  @Test
  fun errorDetailsAreShortRedactedAndNeverContainTokenOrFullBody(): Unit = runBlocking {
    val trailing = "y".repeat(600)
    server.enqueue(
      jsonResponse(
        """{"message":"rate limit for token $TEST_TOKEN with Authorization: Bearer abc.def.ghi $trailing"}""",
        code = 403,
        headers = mapOf(
          "X-RateLimit-Remaining" to "0",
          "X-RateLimit-Reset" to "1700003600",
        ),
      ),
    )
    val rateError = client.getRepo("octocat", "hello-world").expectFailure() as AppError.RateLimited
    val rateDetail = rateError.detail
    assertNotNull(rateDetail)
    assertTrue(rateDetail!!.length <= 200)
    assertFalse(rateDetail.contains(TEST_TOKEN))
    assertFalse(rateDetail.contains("abc.def.ghi"))
    assertFalse(rateDetail.contains("y".repeat(200)))
    assertTrue(rateDetail.contains("[REDACTED]"))
    assertFalse(rateError.toString().contains(TEST_TOKEN))
    takeRequest()

    server.enqueue(
      jsonResponse(
        """{"message":"upstream error echoed $TEST_TOKEN and Bearer zzz.yyy and $trailing"}""",
        code = 500,
      ),
    )
    val httpError = client.getRepo("octocat", "hello-world").expectFailure() as AppError.Http
    val httpDetail = httpError.detail
    assertNotNull(httpDetail)
    assertTrue(httpDetail!!.length <= 200)
    assertFalse(httpDetail.contains(TEST_TOKEN))
    assertFalse(httpDetail.contains("zzz.yyy"))
    assertFalse(httpDetail.contains("y".repeat(200)))
    assertTrue(httpDetail.contains("[REDACTED]"))
    takeRequest()
  }

  @Test
  fun errorResponsesAndTokensAreNotPrintedToStandardStreams(): Unit = runBlocking {
    val captured = captureStandardStreams {
      runBlocking {
        server.enqueue(jsonResponse("""{"message":"Bad credentials"}""", code = 401))
        client.getRepo("octocat", "hello-world")

        server.enqueue(
          jsonResponse(
            """{"message":"rate limit for $TEST_TOKEN"}""",
            code = 403,
            headers = mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "1700003600"),
          ),
        )
        client.getRepo("octocat", "hello-world")

        server.enqueue(jsonResponse(repoJson()))
        client.getRepo("octocat", "hello-world")

        server.takeRequest(2, TimeUnit.SECONDS)
        server.takeRequest(2, TimeUnit.SECONDS)
        server.takeRequest(2, TimeUnit.SECONDS)
      }
    }

    assertFalse(captured.contains(TEST_TOKEN))
    assertFalse(captured.contains("Bearer"))
    assertFalse(captured.contains("Authorization"))
    assertFalse(captured.contains("Bad credentials"))
  }

  @Test
  fun invalidPagingParametersFailValidationWithoutHttpRequest(): Unit = runBlocking {
    assertTrue(client.searchRepos("x", SearchSort.BEST_MATCH, page = 0).expectFailure() is AppError.Validation)
    assertTrue(client.searchRepos("x", SearchSort.BEST_MATCH, page = 1, perPage = 101).expectFailure() is AppError.Validation)
    assertTrue(client.searchUsers("x", page = 0).expectFailure() is AppError.Validation)
    assertTrue(client.getUserRepos("octocat", AuthorRepoSort.ALL, page = 1, perPage = 0).expectFailure() is AppError.Validation)
    assertTrue(client.listStarred(page = 1, perPage = 101).expectFailure() is AppError.Validation)

    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
    assertEquals(0, server.requestCount)
  }
}
