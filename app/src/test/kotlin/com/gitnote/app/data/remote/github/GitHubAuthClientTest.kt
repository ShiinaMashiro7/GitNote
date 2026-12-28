package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.Account
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GitHubAuthClientTest {
  private lateinit var server: MockWebServer
  private lateinit var http: OkHttpClient
  private lateinit var authClient: GitHubAuthClient

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    http = testHttpClient()
    authClient = GitHubAuthClient(
      httpClient = http,
      githubBaseUrl = server.baseUrl(),
      oauthBaseUrl = server.baseUrl(),
      json = GitHubClient.defaultJson(),
    )
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  private fun takeRequest(): okhttp3.mockwebserver.RecordedRequest =
    server.takeRequest(2, TimeUnit.SECONDS)
      ?: throw AssertionError("Expected a request but MockWebServer did not receive one")

  // ---------------------------------------------------------------------------
  // startDeviceFlow
  // ---------------------------------------------------------------------------

  @Test
  fun startDeviceFlow_postsOnlyClientIdAndPublicRepoScope(): Unit = runBlocking {
    val body = """
      {
        "device_code": "dev-code-123",
        "user_code": "ABCD-1234",
        "verification_uri": "https://github.com/login/device",
        "verification_uri_complete": "https://github.com/login/device?user_code=ABCD-1234",
        "expires_in": 900,
        "interval": 5
      }
    """.trimIndent()
    server.enqueue(jsonResponse(body))

    val code = authClient.startDeviceFlow("client-id-123").expectSuccess()

    assertEquals("dev-code-123", code.deviceCode)
    assertEquals("ABCD-1234", code.userCode)
    assertEquals("https://github.com/login/device", code.verificationUri)
    assertEquals("https://github.com/login/device?user_code=ABCD-1234", code.verificationUriComplete)
    assertEquals(900, code.expiresInSeconds)
    assertEquals(5, code.intervalSeconds)

    val request = takeRequest()
    assertEquals("POST", request.method)
    assertEquals("/login/device/code", request.requestUrl!!.encodedPath)
    assertEquals("application/json", request.getHeader("Accept"))
    assertEquals(GitHubClient.USER_AGENT, request.getHeader("User-Agent"))
    assertTrue(
      request.getHeader("Content-Type").orEmpty()
        .startsWith("application/x-www-form-urlencoded"),
    )
    assertNull(request.getHeader("Authorization"))

    val params = request.formParams()
    assertEquals(setOf("client_id", "scope"), params.keys)
    assertEquals("client-id-123", params["client_id"])
    assertEquals("public_repo", params["scope"])
    assertFalse(params.containsKey("client_secret"))
    assertEquals(1, server.requestCount)
  }

  @Test
  fun startDeviceFlow_handlesMissingOptionalFieldsWithDefaults(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        """{"device_code":"d","user_code":"U-1","verification_uri":"https://github.com/login/device","expires_in":600}""",
      ),
    )

    val code = authClient.startDeviceFlow("cid").expectSuccess()

    assertEquals("d", code.deviceCode)
    assertEquals("U-1", code.userCode)
    assertNull(code.verificationUriComplete)
    assertEquals(600, code.expiresInSeconds)
    assertEquals(GitHubAuthClient.DEFAULT_DEVICE_CODE_INTERVAL_SECONDS, code.intervalSeconds)
    takeRequest()
  }

  @Test
  fun startDeviceFlow_mapsHttpAndOAuthErrors(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"Server Error"}""", code = 500))
    assertEquals(
      AppError.Http(500, "Server Error"),
      authClient.startDeviceFlow("cid").expectFailure(),
    )
    assertEquals("/login/device/code", takeRequest().requestUrl!!.encodedPath)

    server.enqueue(
      jsonResponse("""{"error":"device_flow_disabled","error_description":"Device flow is disabled for this app."}"""),
    )
    val disabled = authClient.startDeviceFlow("cid").expectFailure()
    assertTrue(disabled is AppError.Validation)
    assertTrue((disabled as AppError.Validation).reason.contains("device_flow_disabled"))
    takeRequest()

    server.enqueue(jsonResponse("""{"error":"unauthorized_client","error_description":"bad client"}"""))
    assertEquals(AppError.Unauthorized, authClient.startDeviceFlow("cid").expectFailure())
    takeRequest()

    server.enqueue(jsonResponse("""{"interval":5}"""))
    assertEquals(
      AppError.Validation("响应解析失败"),
      authClient.startDeviceFlow("cid").expectFailure(),
    )
    takeRequest()

    server.enqueue(jsonResponse("""{"device_code": """))
    assertEquals(
      AppError.Validation("响应解析失败"),
      authClient.startDeviceFlow("cid").expectFailure(),
    )
    takeRequest()
  }

  // ---------------------------------------------------------------------------
  // pollDeviceFlow：非终态
  // ---------------------------------------------------------------------------

  @Test
  fun pollDeviceFlow_pendingPostsExpectedFormWithoutClientSecret(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        """{"error":"authorization_pending","error_description":"The authorization request is still pending.","error_uri":"https://docs.github.com"}""",
      ),
    )

    val result = authClient.pollDeviceFlow("client-id-123", "dev-code-123").expectSuccess()

    assertEquals(OAuthPollResult.Pending, result)
    val request = takeRequest()
    assertEquals("POST", request.method)
    assertEquals("/login/oauth/access_token", request.requestUrl!!.encodedPath)
    assertEquals("application/json", request.getHeader("Accept"))
    assertEquals(GitHubClient.USER_AGENT, request.getHeader("User-Agent"))
    assertTrue(
      request.getHeader("Content-Type").orEmpty()
        .startsWith("application/x-www-form-urlencoded"),
    )
    assertNull(request.getHeader("Authorization"))

    val params = request.formParams()
    assertEquals(setOf("client_id", "device_code", "grant_type"), params.keys)
    assertEquals("client-id-123", params["client_id"])
    assertEquals("dev-code-123", params["device_code"])
    assertEquals(GitHubAuthClient.DEVICE_GRANT_TYPE, params["grant_type"])
    assertEquals("urn:ietf:params:oauth:grant-type:device_code", params["grant_type"])
    assertFalse(params.containsKey("client_secret"))
    assertEquals(1, server.requestCount)
  }

  @Test
  fun pollDeviceFlow_slowDownDeniedExpiredAreSuccessfulStates(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"error":"slow_down","interval":10,"error_description":"slow down"}"""))
    assertEquals(
      OAuthPollResult.SlowDown(10),
      authClient.pollDeviceFlow("cid", "dev").expectSuccess(),
    )
    takeRequest()

    server.enqueue(jsonResponse("""{"error":"slow_down"}"""))
    assertEquals(
      OAuthPollResult.SlowDown(GitHubAuthClient.DEFAULT_SLOW_DOWN_SECONDS),
      authClient.pollDeviceFlow("cid", "dev").expectSuccess(),
    )
    takeRequest()

    server.enqueue(jsonResponse("""{"error":"access_denied","error_description":"The user denied your request."}"""))
    assertEquals(OAuthPollResult.Denied, authClient.pollDeviceFlow("cid", "dev").expectSuccess())
    takeRequest()

    server.enqueue(jsonResponse("""{"error":"expired_token","error_description":"The device code has expired."}"""))
    assertEquals(OAuthPollResult.Expired, authClient.pollDeviceFlow("cid", "dev").expectSuccess())
    takeRequest()

    assertEquals(4, server.requestCount)
  }

  // ---------------------------------------------------------------------------
  // pollDeviceFlow：授权成功 + 账号获取
  // ---------------------------------------------------------------------------

  @Test
  fun pollDeviceFlow_authorizedFetchesAccountFromUserEndpoint(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        """{"access_token":"gho_device_secret_token_123","token_type":"bearer","scope":"public_repo"}""",
      ),
    )
    server.enqueue(
      jsonResponse(
        userJson(id = 123456, login = "octocat", name = "The Octocat", publicRepos = 8),
        headers = mapOf("X-OAuth-Scopes" to "public_repo"),
      ),
    )
    val before = System.currentTimeMillis()

    val result = authClient.pollDeviceFlow("client-id-123", "dev-code-123").expectSuccess()

    val authorized = result as OAuthPollResult.Authorized
    assertEquals("gho_device_secret_token_123", authorized.token)
    assertEquals("public_repo", authorized.scopes)
    assertEquals(123456L, authorized.account.githubUserId)
    assertEquals("octocat", authorized.account.login)
    assertEquals("The Octocat", authorized.account.displayName)
    assertEquals("https://avatars.githubusercontent.com/u/42?v=4", authorized.account.avatarUrl)
    assertEquals("public_repo", authorized.account.scopes)
    assertTrue(authorized.account.authenticatedAt >= before)
    assertTrue(authorized.account.lastCheckedAt >= authorized.account.authenticatedAt)
    assertNull(authorized.account.starListSyncedAt)

    // token 即使出现在 toString 输出中也必须被脱敏
    assertFalse(authorized.toString().contains("gho_device_secret_token_123"))
    assertTrue(authorized.toString().contains("[REDACTED]"))

    val tokenRequest = takeRequest()
    assertEquals("POST", tokenRequest.method)
    assertEquals("/login/oauth/access_token", tokenRequest.requestUrl!!.encodedPath)
    assertFalse(tokenRequest.formParams().containsKey("client_secret"))

    val userRequest = takeRequest()
    assertEquals("GET", userRequest.method)
    assertEquals("/user", userRequest.requestUrl!!.encodedPath)
    assertEquals("Bearer gho_device_secret_token_123", userRequest.getHeader("Authorization"))
    assertEquals(GitHubClient.ACCEPT_HEADER, userRequest.getHeader("Accept"))
    assertEquals(GitHubClient.USER_AGENT, userRequest.getHeader("User-Agent"))
    assertEquals(2, server.requestCount)
  }

  @Test
  fun pollDeviceFlow_authorizedPrefersTokenScopesAndFallsBackToUserHeader(): Unit = runBlocking {
    // Case 1：token 响应头 X-OAuth-Scopes 覆盖 /user 的响应头
    server.enqueue(
      jsonResponse(
        """{"access_token":"gho_token_a","token_type":"bearer"}""",
        headers = mapOf("X-OAuth-Scopes" to "public_repo"),
      ),
    )
    server.enqueue(
      jsonResponse(
        userJson(id = 11, login = "alice"),
        headers = mapOf("X-OAuth-Scopes" to "read:user"),
      ),
    )
    val first = authClient.pollDeviceFlow("cid", "dev").expectSuccess() as OAuthPollResult.Authorized
    assertEquals("public_repo", first.scopes)
    assertEquals("public_repo", first.account.scopes)
    takeRequest()
    takeRequest()

    // Case 2：token 响应没有 scope/响应头 → 使用 /user 的 X-OAuth-Scopes
    server.enqueue(jsonResponse("""{"access_token":"gho_token_b","token_type":"bearer"}"""))
    server.enqueue(
      jsonResponse(
        userJson(id = 12, login = "bob"),
        headers = mapOf("X-OAuth-Scopes" to "public_repo, read:user"),
      ),
    )
    val second = authClient.pollDeviceFlow("cid", "dev").expectSuccess() as OAuthPollResult.Authorized
    assertEquals("public_repo, read:user", second.account.scopes)
    assertEquals("public_repo, read:user", second.scopes)
    takeRequest()
    takeRequest()

    // Case 3：token 响应体 scope 作为 scopesOverride
    server.enqueue(jsonResponse("""{"access_token":"gho_token_c","scope":"public_repo"}"""))
    server.enqueue(
      jsonResponse(
        userJson(id = 13, login = "carol"),
        headers = mapOf("X-OAuth-Scopes" to "read:user"),
      ),
    )
    val third = authClient.pollDeviceFlow("cid", "dev").expectSuccess() as OAuthPollResult.Authorized
    assertEquals("public_repo", third.account.scopes)
    assertEquals("public_repo", third.scopes)
    takeRequest()
    takeRequest()

    assertEquals(6, server.requestCount)
  }

  @Test
  fun pollDeviceFlow_authorizedAccountFetchFailureReturnsFailureWithoutToken(): Unit = runBlocking {
    val token = "gho_super_secret_token_for_failure_test"
    server.enqueue(jsonResponse("""{"access_token":"$token","token_type":"bearer","scope":"public_repo"}"""))
    server.enqueue(jsonResponse("""{"message":"Server Error"}""", code = 500))

    var failure: AppError? = null
    val captured = captureStandardStreams {
      runBlocking {
        failure = authClient.pollDeviceFlow("cid", "dev").expectFailure()
      }
    }

    assertEquals(AppError.Http(500, "Server Error"), failure)
    assertFalse(failure.toString().contains(token))
    assertFalse(captured.contains(token))
    assertFalse(captured.contains("Bearer"))
    assertFalse(captured.contains("Authorization"))

    takeRequest()
    val userRequest = takeRequest()
    assertEquals("/user", userRequest.requestUrl!!.encodedPath)
    assertEquals("Bearer $token", userRequest.getHeader("Authorization"))
    assertEquals(2, server.requestCount)
  }

  @Test
  fun pollDeviceFlow_customAccountFetcherIsUsedAndFailuresPropagateRedacted(): Unit = runBlocking {
    var seenToken: String? = null
    var seenScopes: String? = null
    val fakeAccount = Account(
      githubUserId = 5L,
      login = "fake",
      displayName = "Fake User",
      avatarUrl = null,
      scopes = "public_repo",
      authenticatedAt = 1L,
      lastCheckedAt = 2L,
      starListSyncedAt = null,
    )
    val fetcherClient = GitHubAuthClient(
      httpClient = http,
      githubBaseUrl = "http://127.0.0.1:1", // accountFetcher 注入后不会被使用
      oauthBaseUrl = server.baseUrl(),
      json = GitHubClient.defaultJson(),
      accountFetcher = { token, scopes ->
        seenToken = token
        seenScopes = scopes
        AppResult.Success(fakeAccount)
      },
    )
    server.enqueue(jsonResponse("""{"access_token":"gho_fetcher_token","token_type":"bearer","scope":"public_repo"}"""))

    val authorized = fetcherClient.pollDeviceFlow("cid", "dev").expectSuccess() as OAuthPollResult.Authorized

    assertEquals("gho_fetcher_token", authorized.token)
    assertEquals("public_repo", authorized.scopes)
    assertEquals(fakeAccount, authorized.account)
    assertEquals("gho_fetcher_token", seenToken)
    assertEquals("public_repo", seenScopes)
    takeRequest()
    assertEquals(1, server.requestCount) // 没有额外请求 /user

    // fetcher 返回失败 → 原样传播
    val failingFetcherClient = GitHubAuthClient(
      httpClient = http,
      githubBaseUrl = "http://127.0.0.1:1",
      oauthBaseUrl = server.baseUrl(),
      accountFetcher = { _, _ -> AppResult.Failure(AppError.Http(503, "upstream down")) },
    )
    server.enqueue(jsonResponse("""{"access_token":"gho_fail_token","scope":"public_repo"}"""))
    assertEquals(
      AppError.Http(503, "upstream down"),
      failingFetcherClient.pollDeviceFlow("cid", "dev").expectFailure(),
    )
    takeRequest()

    // fetcher 错误里若回显 token，也必须被脱敏
    val leakyFetcherClient = GitHubAuthClient(
      httpClient = http,
      githubBaseUrl = "http://127.0.0.1:1",
      oauthBaseUrl = server.baseUrl(),
      accountFetcher = { token, _ -> AppResult.Failure(AppError.Validation("boom $token")) },
    )
    server.enqueue(jsonResponse("""{"access_token":"gho_leaky_token","scope":"public_repo"}"""))
    val leakyError = leakyFetcherClient.pollDeviceFlow("cid", "dev").expectFailure()
    assertTrue(leakyError is AppError.Validation)
    assertFalse(leakyError.toString().contains("gho_leaky_token"))
    assertTrue((leakyError as AppError.Validation).reason.contains("[REDACTED]"))
    takeRequest()
  }

  // ---------------------------------------------------------------------------
  // pollDeviceFlow：错误映射 / 脱敏 / 输入校验
  // ---------------------------------------------------------------------------

  @Test
  fun pollDeviceFlow_mapsHttpRateLimitAndUnknownOAuthErrors(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"Server Error"}""", code = 500))
    assertEquals(
      AppError.Http(500, "Server Error"),
      authClient.pollDeviceFlow("cid", "dev").expectFailure(),
    )
    takeRequest()

    server.enqueue(
      jsonResponse(
        """{"message":"API rate limit exceeded"}""",
        code = 429,
        headers = mapOf(
          "X-RateLimit-Remaining" to "0",
          "X-RateLimit-Reset" to "1700003600",
        ),
      ),
    )
    val rateLimited = authClient.pollDeviceFlow("cid", "dev").expectFailure() as AppError.RateLimited
    assertEquals(1_700_003_600_000L, rateLimited.resetAt)
    assertEquals("API rate limit exceeded", rateLimited.detail)
    takeRequest()

    server.enqueue(
      jsonResponse("""{"error":"incorrect_client_credentials","error_description":"The client_id is invalid."}"""),
    )
    assertEquals(
      AppError.Unauthorized,
      authClient.pollDeviceFlow("cid", "dev").expectFailure(),
    )
    takeRequest()

    server.enqueue(
      jsonResponse("""{"error":"unsupported_grant_type","error_description":"${"z".repeat(400)}"}"""),
    )
    val unsupported = authClient.pollDeviceFlow("cid", "dev").expectFailure()
    assertTrue(unsupported is AppError.Validation)
    val reason = (unsupported as AppError.Validation).reason
    assertTrue(reason.startsWith("unsupported_grant_type: "))
    assertTrue(reason.length <= 200)
    takeRequest()

    server.enqueue(jsonResponse("""{"token_type":"bearer","scope":"public_repo"}"""))
    assertEquals(
      AppError.Validation("响应缺少 access_token"),
      authClient.pollDeviceFlow("cid", "dev").expectFailure(),
    )
    takeRequest()

    server.enqueue(jsonResponse("""{"access_token": """))
    assertEquals(
      AppError.Validation("响应解析失败"),
      authClient.pollDeviceFlow("cid", "dev").expectFailure(),
    )
    takeRequest()
  }

  @Test
  fun pollDeviceFlow_doesNotPrintTokenOrSecretToStandardStreams(): Unit = runBlocking {
    val token = "gho_log_capture_secret_987654"
    val captured = captureStandardStreams {
      runBlocking {
        server.enqueue(jsonResponse("""{"access_token":"$token","token_type":"bearer","scope":"public_repo"}"""))
        server.enqueue(
          jsonResponse(
            userJson(id = 21, login = "dave"),
            headers = mapOf("X-OAuth-Scopes" to "public_repo"),
          ),
        )
        val result = authClient.pollDeviceFlow("cid", "dev").expectSuccess() as OAuthPollResult.Authorized
        assertEquals(token, result.token)
        takeRequest()
        takeRequest()
      }
    }

    assertFalse(captured.contains(token))
    assertFalse(captured.contains("Bearer"))
    assertFalse(captured.contains("Authorization"))
    assertFalse(captured.contains("client_secret"))
    assertFalse(captured.contains("gho_"))
  }

  @Test
  fun pollDeviceFlow_authorizedParsesExpiringTokenFieldsWithoutSecret(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        """{"access_token":"gho_expiring_access","token_type":"bearer","scope":"public_repo","refresh_token":"ghr_refresh_1","expires_in":28800,"refresh_token_expires_in":15811200}""",
      ),
    )
    server.enqueue(
      jsonResponse(
        userJson(id = 7, login = "octocat"),
        headers = mapOf("X-OAuth-Scopes" to "public_repo"),
      ),
    )
    val before = System.currentTimeMillis()
    val authorized =
      authClient.pollDeviceFlow("cid", "dev").expectSuccess() as OAuthPollResult.Authorized
    val after = System.currentTimeMillis()

    assertEquals("gho_expiring_access", authorized.token)
    assertEquals("ghr_refresh_1", authorized.refreshToken)
    assertNotNull(authorized.accessTokenExpiresAt)
    assertNotNull(authorized.refreshTokenExpiresAt)
    assertTrue(authorized.accessTokenExpiresAt!! in (before + 28_800_000L)..(after + 28_800_000L))
    assertTrue(
      authorized.refreshTokenExpiresAt!! in (before + 15_811_200_000L)..(after + 15_811_200_000L),
    )
    assertFalse(authorized.toString().contains("gho_expiring_access"))
    assertFalse(authorized.toString().contains("ghr_refresh_1"))

    val tokenRequest = takeRequest()
    assertEquals("/login/oauth/access_token", tokenRequest.requestUrl!!.encodedPath)
    assertFalse(tokenRequest.formParams().containsKey("client_secret"))
    assertFalse(tokenRequest.formParams().containsKey("refresh_token"))
    assertEquals("/user", takeRequest().requestUrl!!.encodedPath)
  }

  @Test
  fun refreshAccessToken_postsRefreshGrantAndParsesRotatedTokens(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        """{"access_token":"gho_new_access","token_type":"bearer","scope":"public_repo","refresh_token":"ghr_new_refresh","expires_in":28800,"refresh_token_expires_in":15811200}""",
        headers = mapOf("X-OAuth-Scopes" to "public_repo"),
      ),
    )
    val before = System.currentTimeMillis()
    val token = authClient.refreshAccessToken("client-id-123", "ghr_old_refresh").expectSuccess()
    val after = System.currentTimeMillis()

    assertEquals("gho_new_access", token.accessToken)
    assertEquals("ghr_new_refresh", token.refreshToken)
    assertEquals("public_repo", token.scopes)
    assertTrue(token.accessTokenExpiresAt!! in (before + 28_800_000L)..(after + 28_800_000L))
    assertTrue(
      token.refreshTokenExpiresAt!! in (before + 15_811_200_000L)..(after + 15_811_200_000L),
    )
    assertFalse(token.toString().contains("gho_new_access"))
    assertFalse(token.toString().contains("ghr_new_refresh"))

    val request = takeRequest()
    assertEquals("POST", request.method)
    assertEquals("/login/oauth/access_token", request.requestUrl!!.encodedPath)
    assertNull(request.getHeader("Authorization"))
    val params = request.formParams()
    assertEquals(setOf("client_id", "grant_type", "refresh_token"), params.keys)
    assertEquals("client-id-123", params["client_id"])
    assertEquals("refresh_token", params["grant_type"])
    assertEquals("ghr_old_refresh", params["refresh_token"])
    assertFalse(params.containsKey("client_secret"))
    assertEquals(1, server.requestCount)
  }

  @Test
  fun refreshAccessToken_mapsInvalidGrantAndHttpErrors(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"error":"invalid_grant","error_description":"The refresh token is invalid."}"""))
    assertEquals(AppError.Unauthorized, authClient.refreshAccessToken("cid", "bad").expectFailure())
    takeRequest()

    server.enqueue(jsonResponse("""{"error":"bad_refresh_token"}"""))
    assertEquals(AppError.Unauthorized, authClient.refreshAccessToken("cid", "bad").expectFailure())
    takeRequest()

    server.enqueue(jsonResponse("""{"message":"Server Error"}""", code = 500))
    assertEquals(
      AppError.Http(500, "Server Error"),
      authClient.refreshAccessToken("cid", "refresh").expectFailure(),
    )
    takeRequest()

    server.enqueue(jsonResponse("""{"token_type":"bearer"}"""))
    assertEquals(
      AppError.Validation("响应缺少 access_token"),
      authClient.refreshAccessToken("cid", "refresh").expectFailure(),
    )
    takeRequest()
  }

  @Test
  fun refreshAccessToken_validatesInputsWithoutRequest(): Unit = runBlocking {
    assertTrue(authClient.refreshAccessToken("  ", "refresh").expectFailure() is AppError.Validation)
    assertTrue(authClient.refreshAccessToken("cid", "  ").expectFailure() is AppError.Validation)
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun oauthRequests_validateBlankInputsAndInvalidBaseUrlWithoutHttpRequest(): Unit = runBlocking {
    assertTrue(authClient.startDeviceFlow("  ").expectFailure() is AppError.Validation)
    assertEquals(
      AppError.Validation("GitHub Client ID 未配置"),
      authClient.pollDeviceFlow("", "dev").expectFailure(),
    )
    assertEquals(
      AppError.Validation("设备码为空"),
      authClient.pollDeviceFlow("cid", "  ").expectFailure(),
    )

    val invalidClient = GitHubAuthClient(
      httpClient = http,
      githubBaseUrl = server.baseUrl(),
      oauthBaseUrl = "not a url",
      json = GitHubClient.defaultJson(),
    )
    assertTrue(invalidClient.startDeviceFlow("cid").expectFailure() is AppError.Validation)
    assertTrue(invalidClient.pollDeviceFlow("cid", "dev").expectFailure() is AppError.Validation)

    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
    assertEquals(0, server.requestCount)
    assertNotNull(http)
  }
}
