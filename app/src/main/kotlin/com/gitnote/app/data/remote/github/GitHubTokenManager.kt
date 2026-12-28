package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.security.SecretStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * GitHub 访问令牌提供者：在令牌临近过期时用刷新令牌换取新令牌，并持久化新值。
 *
 * - 只读写 [SecretStore]；不直接发 HTTP，刷新动作由注入的 [refreshToken]（生产为
 *   [GitHubAuthClient.refreshAccessToken] + 公共 Client ID）完成，便于 JVM 单测。
 * - 非过期令牌（没有 `expires_in`）沿用旧行为；会过期的令牌在到期前 5 分钟开始刷新。
 * - 并发请求通过 Mutex 合并；刷新失败时，只有令牌确实已过期才返回 null，未真正过期仍可继续使用。
 * - 仅在刷新被 GitHub 明确拒绝（invalid_grant 等 Unauthorized）时清理本机 GitHub 凭证；
 *   离线/超时/限流等临时错误保留凭证，下次请求可重试。
 * - 任何日志/异常文案都不包含令牌。
 */
class GitHubTokenManager(
  private val secretStore: SecretStore,
  private val refreshToken: suspend (String) -> AppResult<OAuthToken>,
  private val timeProvider: TimeProvider = TimeProvider.System,
) {
  private val mutex = Mutex()

  /** 读取可用访问令牌；必要时刷新。返回 null 表示当前没有可用的已登录令牌。 */
  suspend fun token(): String? {
    val now = timeProvider.now()
    val access = secretStore.get(SecretStore.GITHUB_TOKEN)?.trim()?.takeIf { it.isNotEmpty() }
    val expiresAt = readExpiry(SecretStore.GITHUB_TOKEN_EXPIRES_AT)
    if (isUsable(access, expiresAt, now)) return access

    return mutex.withLock {
      val lockedNow = timeProvider.now()
      val lockedAccess =
        secretStore.get(SecretStore.GITHUB_TOKEN)?.trim()?.takeIf { it.isNotEmpty() }
      val lockedExpiresAt = readExpiry(SecretStore.GITHUB_TOKEN_EXPIRES_AT)
      if (isUsable(lockedAccess, lockedExpiresAt, lockedNow)) return@withLock lockedAccess

      val refresh = secretStore.get(SecretStore.GITHUB_REFRESH_TOKEN)
      if (refresh.isNullOrBlank()) return@withLock null
      val hardExpired = lockedExpiresAt != null && lockedNow >= lockedExpiresAt
      val refreshExpiresAt = readExpiry(SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT)
      if (refreshExpiresAt != null && lockedNow >= refreshExpiresAt - REFRESH_SKEW_MS) {
        // 刷新令牌已到期/即将到期：访问令牌确实过期才清理；仍可用则先继续使用到它过期。
        if (hardExpired) {
          clearGitHubSecrets()
          return@withLock null
        }
        return@withLock lockedAccess
      }

      when (val refreshed = refreshToken(refresh)) {
        is AppResult.Success -> {
          val value = refreshed.value
          persist(value, previousRefresh = refresh)
          value.accessToken
        }
        is AppResult.Failure -> {
          if (refreshed.error == AppError.Unauthorized) {
            clearGitHubSecrets()
          }
          if (!hardExpired) lockedAccess else null
        }
      }
    }
  }

  private fun isUsable(access: String?, expiresAt: Long?, now: Long): Boolean {
    if (access.isNullOrEmpty()) return false
    if (expiresAt == null) return true
    return now < expiresAt - REFRESH_SKEW_MS
  }

  private suspend fun persist(token: OAuthToken, previousRefresh: String) {
    secretStore.put(SecretStore.GITHUB_TOKEN, token.accessToken)
    val refresh = token.refreshToken ?: previousRefresh
    secretStore.put(SecretStore.GITHUB_REFRESH_TOKEN, refresh)
    val accessExpiresAt = token.accessTokenExpiresAt
    if (accessExpiresAt != null) {
      secretStore.put(SecretStore.GITHUB_TOKEN_EXPIRES_AT, accessExpiresAt.toString())
    } else {
      secretStore.delete(SecretStore.GITHUB_TOKEN_EXPIRES_AT)
    }
    val refreshExpiresAt =
      token.refreshTokenExpiresAt
        ?: if (token.refreshToken != null) {
          null
        } else {
          readExpiry(SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT)
        }
    if (refreshExpiresAt != null) {
      secretStore.put(SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT, refreshExpiresAt.toString())
    } else {
      secretStore.delete(SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT)
    }
  }

  private suspend fun readExpiry(key: String): Long? =
    secretStore.get(key)?.trim()?.toLongOrNull()

  private suspend fun clearGitHubSecrets() {
    for (key in GITHUB_SECRET_KEYS) {
      try {
        secretStore.delete(key)
      } catch (_: Exception) {
        // 清理尽量继续，单个条目失败不阻塞其它凭证删除。
      }
    }
  }

  companion object {
    /** 访问令牌/刷新令牌到期前提前刷新的时间窗。 */
    private const val REFRESH_SKEW_MS = 5 * 60 * 1000L

    private val GITHUB_SECRET_KEYS =
      listOf(
        SecretStore.GITHUB_TOKEN,
        SecretStore.GITHUB_REFRESH_TOKEN,
        SecretStore.GITHUB_TOKEN_EXPIRES_AT,
        SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT,
      )
  }
}
