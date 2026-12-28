package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.DeviceCode
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Device Flow 轮询结果。
 *
 * [Authorized.token] 只应由上层写入 Keystore，不得入库或打印；它的 toString() 已对 token 脱敏。
 * 其它错误（网络/HTTP/未知 OAuth 错误）统一走 AppResult.Failure，不放进本类型。
 */
sealed interface OAuthPollResult {
  data object Pending : OAuthPollResult

  data class SlowDown(val intervalSeconds: Int) : OAuthPollResult

  data class Authorized(
    val token: String,
    val scopes: String,
    val account: Account,
    /** 仅会过期的用户访问令牌响应携带；没有过期策略时为 null。 */
    val refreshToken: String? = null,
    val accessTokenExpiresAt: Long? = null,
    val refreshTokenExpiresAt: Long? = null,
  ) : OAuthPollResult {
    override fun toString(): String =
      "Authorized(token=[REDACTED], scopes=$scopes, account=$account)"
  }

  data object Denied : OAuthPollResult

  data object Expired : OAuthPollResult
}

/**
 * 刷新令牌或设备码换取的访问令牌包（不包含账号）。
 * [refreshToken] 可能为 null：旧应用的非过期令牌，或刷新响应没有轮换刷新令牌。
 */
data class OAuthToken(
  val accessToken: String,
  val scopes: String? = null,
  val refreshToken: String? = null,
  val accessTokenExpiresAt: Long? = null,
  val refreshTokenExpiresAt: Long? = null,
) {
  override fun toString(): String =
    "OAuthToken(accessToken=[REDACTED], scopes=$scopes, hasRefreshToken=${refreshToken != null})"
}

/**
 * GitHub OAuth App Device Flow 客户端。
 *
 * - startDeviceFlow：POST {oauthBaseUrl}/login/device/code，表单只含 client_id 与 scope=public_repo。
 * - pollDeviceFlow：POST {oauthBaseUrl}/login/oauth/access_token，表单只含
 *   client_id、device_code、grant_type=urn:ietf:params:oauth:grant-type:device_code（绝不含 client_secret）。
 * - 授权成功后取账号：默认用 [GitHubClient.getAuthenticatedAccount]（请求 {githubBaseUrl}/user，
 *   并把 token 响应头 X-OAuth-Scopes（缺省用响应体 scope）作为 scopesOverride 传入）；
 *   也可通过构造参数 [accountFetcher] 注入替身，便于测试。
 *
 * 注意：oauthBaseUrl 只用于两个 OAuth 端点；githubBaseUrl 用于已授权后的 GET /user。
 * 不打印 token / 请求头 / 响应正文；错误只含短错误码或短描述。
 */
class GitHubAuthClient(
  private val httpClient: OkHttpClient,
  githubBaseUrl: String = GitHubClient.DEFAULT_BASE_URL,
  oauthBaseUrl: String = DEFAULT_OAUTH_BASE_URL,
  private val json: Json = GitHubClient.defaultJson(),
  private val accountFetcher: (suspend (token: String, scopes: String) -> AppResult<Account>)? = null,
) {
  private val accountBaseUrl: String = githubBaseUrl.trim().trimEnd('/')
  private val oauthApiBaseUrl: String = oauthBaseUrl.trim().trimEnd('/')

  private val defaultGitHubClient: GitHubClient by lazy {
    GitHubClient(httpClient = httpClient, baseUrl = accountBaseUrl, json = json)
  }

  /**
   * 启动 Device Flow。请求体：`client_id=<id>&scope=public_repo`（仅此两项，无 client_secret）。
   * 成功返回 core.model.DeviceCode（verificationUri = verification_uri，
   * verificationUriComplete = verification_uri_complete ?: null）。
   */
  suspend fun startDeviceFlow(clientId: String): AppResult<DeviceCode> {
    val id = clientId.trim()
    if (id.isEmpty()) return AppResult.Failure(AppError.Validation("GitHub Client ID 未配置"))
    val url = oauthUrl(DEVICE_CODE_PATH)
      ?: return AppResult.Failure(AppError.Validation("OAuth Base URL 无效"))
    val form = FormBody.Builder()
      .add("client_id", id)
      .add("scope", DEVICE_FLOW_SCOPE)
      .build()
    val response = when (
      val result = executeGitHubRequest(httpClient, oauthPostRequest(url, form))
    ) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    val now = System.currentTimeMillis()
    if (response.code !in 200..299) return AppResult.Failure(response.toGitHubError(now))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubDeviceCodeDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    dto.error?.trim()?.takeIf { it.isNotEmpty() }?.let { error ->
      return AppResult.Failure(oauthFailure(error, dto.errorDescription, now))
    }
    val deviceCode = dto.deviceCode?.trim()?.takeIf { it.isNotEmpty() }
    val userCode = dto.userCode?.trim()?.takeIf { it.isNotEmpty() }
    val verificationUri = dto.verificationUri?.trim()?.takeIf { it.isNotEmpty() }
    if (deviceCode == null || userCode == null || verificationUri == null) {
      return AppResult.Failure(AppError.Validation("响应解析失败"))
    }
    return AppResult.Success(
      DeviceCode(
        deviceCode = deviceCode,
        userCode = userCode,
        verificationUri = verificationUri,
        verificationUriComplete = dto.verificationUriComplete?.trim()?.takeIf { it.isNotEmpty() },
        expiresInSeconds = dto.expiresIn?.takeIf { it > 0 } ?: DEFAULT_DEVICE_CODE_EXPIRES_IN_SECONDS,
        intervalSeconds = dto.interval?.takeIf { it > 0 } ?: DEFAULT_DEVICE_CODE_INTERVAL_SECONDS,
      ),
    )
  }

  /**
   * 轮询一次 token 端点。请求体：client_id、device_code、grant_type（仅此三项，无 client_secret）。
   *
   * 返回：
   * - Success(Pending) / Success(SlowDown(intervalSeconds)) / Success(Denied) / Success(Expired)
   * - Success(Authorized(token, scopes, account))：拿到 access_token 后拉取 /user；拉取失败则整体 Failure，
   *   且错误文本经过 token 脱敏（token 不出现在错误里）。
   * - Failure(Unauthorized / RateLimited / Http / Offline / Timeout / Validation / Unknown)
   */
  suspend fun pollDeviceFlow(
    clientId: String,
    deviceCode: String,
  ): AppResult<OAuthPollResult> {
    val id = clientId.trim()
    val code = deviceCode.trim()
    if (id.isEmpty()) return AppResult.Failure(AppError.Validation("GitHub Client ID 未配置"))
    if (code.isEmpty()) return AppResult.Failure(AppError.Validation("设备码为空"))
    val url = oauthUrl(ACCESS_TOKEN_PATH)
      ?: return AppResult.Failure(AppError.Validation("OAuth Base URL 无效"))
    val form = FormBody.Builder()
      .add("client_id", id)
      .add("device_code", code)
      .add("grant_type", DEVICE_GRANT_TYPE)
      .build()
    val response = when (
      val result = executeGitHubRequest(httpClient, oauthPostRequest(url, form))
    ) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    val now = System.currentTimeMillis()
    if (response.code !in 200..299) return AppResult.Failure(response.toGitHubError(now))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubTokenResponseDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    val error = dto.error?.trim()?.takeIf { it.isNotEmpty() }
    if (error != null) {
      return when (error) {
        "authorization_pending" -> AppResult.Success(OAuthPollResult.Pending)
        "slow_down" -> AppResult.Success(
          OAuthPollResult.SlowDown(dto.interval?.takeIf { it > 0 } ?: DEFAULT_SLOW_DOWN_SECONDS),
        )
        "access_denied" -> AppResult.Success(OAuthPollResult.Denied)
        "expired_token" -> AppResult.Success(OAuthPollResult.Expired)
        else -> AppResult.Failure(oauthFailure(error, dto.errorDescription, now))
      }
    }
    val token = dto.accessToken?.trim()?.takeIf { it.isNotEmpty() }
      ?: return AppResult.Failure(AppError.Validation("响应缺少 access_token"))
    // 优先沿用 token 端点的 X-OAuth-Scopes 响应头；没有时用 token 响应体的 scope。
    val scopesFromToken = response.header("X-OAuth-Scopes")
      ?: dto.scope?.trim()?.takeIf { it.isNotEmpty() }
    val refreshToken = dto.refreshToken?.trim()?.takeIf { it.isNotEmpty() }
    val accessTokenExpiresAt = expiresAt(now, dto.expiresIn)
    val refreshTokenExpiresAt = expiresAt(now, dto.refreshTokenExpiresIn)
    return when (val accountResult = fetchAccount(token, scopesFromToken)) {
      is AppResult.Success -> {
        val account = accountResult.value
        AppResult.Success(
          OAuthPollResult.Authorized(
            token = token,
            scopes = scopesFromToken ?: account.scopes,
            account = account,
            refreshToken = refreshToken,
            accessTokenExpiresAt = accessTokenExpiresAt,
            refreshTokenExpiresAt = refreshTokenExpiresAt,
          ),
        )
      }
      is AppResult.Failure -> AppResult.Failure(withoutToken(accountResult.error, token))
    }
  }

  /**
   * 使用刷新令牌换取新的访问令牌（过期用户令牌的刷新流程）。
   *
   * 请求体仅含 `client_id`、`grant_type=refresh_token`、`refresh_token`（无 client_secret）；
   * 不调用 /user。响应缺少新 refresh_token 时由调用方保留旧值；本方法不打印令牌。
   * `invalid_grant` / `bad_refresh_token` 等映射为 Unauthorized，网络/限流/HTTP 错误原样返回。
   */
  suspend fun refreshAccessToken(clientId: String, refreshToken: String): AppResult<OAuthToken> {
    val id = clientId.trim()
    val refresh = refreshToken.trim()
    if (id.isEmpty()) return AppResult.Failure(AppError.Validation("GitHub Client ID 未配置"))
    if (refresh.isEmpty()) return AppResult.Failure(AppError.Validation("刷新令牌为空"))
    val url = oauthUrl(ACCESS_TOKEN_PATH)
      ?: return AppResult.Failure(AppError.Validation("OAuth Base URL 无效"))
    val form = FormBody.Builder()
      .add("client_id", id)
      .add("grant_type", REFRESH_GRANT_TYPE)
      .add("refresh_token", refresh)
      .build()
    val response = when (
      val result = executeGitHubRequest(httpClient, oauthPostRequest(url, form))
    ) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    val now = System.currentTimeMillis()
    if (response.code !in 200..299) return AppResult.Failure(response.toGitHubError(now))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubTokenResponseDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    val error = dto.error?.trim()?.takeIf { it.isNotEmpty() }
    if (error != null) return AppResult.Failure(oauthFailure(error, dto.errorDescription, now))
    val token = dto.accessToken?.trim()?.takeIf { it.isNotEmpty() }
      ?: return AppResult.Failure(AppError.Validation("响应缺少 access_token"))
    val scopes = response.header("X-OAuth-Scopes")
      ?: dto.scope?.trim()?.takeIf { it.isNotEmpty() }
    return AppResult.Success(
      OAuthToken(
        accessToken = token,
        scopes = scopes,
        refreshToken = dto.refreshToken?.trim()?.takeIf { it.isNotEmpty() },
        accessTokenExpiresAt = expiresAt(now, dto.expiresIn),
        refreshTokenExpiresAt = expiresAt(now, dto.refreshTokenExpiresIn),
      ),
    )
  }

  private fun expiresAt(now: Long, expiresInSeconds: Int?): Long? =
    expiresInSeconds?.takeIf { it > 0 }?.let { now + it.toLong() * 1000L }

  private suspend fun fetchAccount(token: String, scopesOverride: String?): AppResult<Account> {
    val fetcher = accountFetcher
    if (fetcher != null) return fetcher(token, scopesOverride.orEmpty())
    return defaultGitHubClient.getAuthenticatedAccount(
      tokenOverride = token,
      scopesOverride = scopesOverride,
    )
  }

  private fun oauthUrl(path: String): HttpUrl? {
    val base = oauthApiBaseUrl.toHttpUrlOrNull() ?: return null
    return base.newBuilder()
      .query(null)
      .fragment(null)
      .addPathSegments(path.trimStart('/'))
      .build()
  }

  private fun oauthPostRequest(url: HttpUrl, form: FormBody): Request =
    Request.Builder()
      .url(url)
      .header("Accept", "application/json")
      .header("User-Agent", GitHubClient.USER_AGENT)
      .post(form)
      .build()

  private fun GitHubHttpResponse.toGitHubError(now: Long): AppError =
    mapGitHubHttpError(
      code = code,
      headers = headers,
      body = body,
      json = json,
      now = now,
    )

  private fun oauthFailure(code: String, description: String?, now: Long): AppError {
    val safeCode = code.trim()
    val combined = listOfNotNull(
      safeCode.takeIf { it.isNotEmpty() },
      description?.trim()?.takeIf { it.isNotEmpty() },
    ).joinToString(": ")
    val detail = sanitizeGitHubDetail(combined, maxLength = ERROR_DETAIL_MAX_LENGTH)
    return if (isUnauthorizedOAuthError(safeCode)) {
      AppError.Unauthorized
    } else {
      AppError.Validation(detail ?: "GitHub 授权失败")
    }
  }

  private fun isUnauthorizedOAuthError(code: String): Boolean =
    code.equals("incorrect_client_credentials", ignoreCase = true) ||
      code.equals("unauthorized_client", ignoreCase = true) ||
      code.equals("invalid_grant", ignoreCase = true) ||
      code.equals("bad_refresh_token", ignoreCase = true)

  /** 账号获取失败时确保 token 不出现在错误文本中（防御自定义 accountFetcher 或未知异常回显）。 */
  private fun withoutToken(error: AppError, token: String): AppError {
    fun scrub(text: String?): String? = text?.replace(token, "[REDACTED]")
    return when (error) {
      is AppError.Http -> error.copy(detail = scrub(error.detail))
      is AppError.RateLimited -> error.copy(detail = scrub(error.detail))
      is AppError.Validation -> AppError.Validation(scrub(error.reason) ?: "请求失败")
      is AppError.Unknown -> if (error.message?.contains(token) == true) {
        AppError.Validation("请求失败")
      } else {
        error
      }
      else -> error
    }
  }

  companion object {
    const val DEFAULT_OAUTH_BASE_URL: String = "https://github.com"
    const val DEVICE_FLOW_SCOPE: String = "public_repo"
    const val DEVICE_CODE_PATH: String = "/login/device/code"
    const val ACCESS_TOKEN_PATH: String = "/login/oauth/access_token"
    const val DEVICE_GRANT_TYPE: String = "urn:ietf:params:oauth:grant-type:device_code"
    const val REFRESH_GRANT_TYPE: String = "refresh_token"
    const val DEFAULT_SLOW_DOWN_SECONDS: Int = 10
    const val DEFAULT_DEVICE_CODE_EXPIRES_IN_SECONDS: Int = 900
    const val DEFAULT_DEVICE_CODE_INTERVAL_SECONDS: Int = 5
    private const val ERROR_DETAIL_MAX_LENGTH: Int = 200
  }
}
