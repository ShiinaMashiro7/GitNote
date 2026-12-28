package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.security.FakeSecretStore
import com.gitnote.app.security.SecretStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** GitHub 过期访问令牌的自动刷新、并发合并与凭证清理边界。 */
class GitHubTokenManagerTest {

  private val now = 1_800_000_000_000L
  private val secretStore = FakeSecretStore()
  private var refreshCalls = 0
  private var refreshResult: AppResult<OAuthToken> = AppResult.Success(OAuthToken("new-access"))
  private var refreshGate: CompletableDeferred<Unit>? = null
  private val manager =
    GitHubTokenManager(
      secretStore = secretStore,
      refreshToken = { refresh ->
        refreshCalls++
        refreshGate?.await()
        when (val result = refreshResult) {
          is AppResult.Success ->
            // 刷新动作必须拿到旧 refresh_token；这里只记录是否为空，不在断言中展示令牌。
            if (refresh.isBlank()) AppResult.Failure(AppError.Validation("刷新令牌为空")) else result
          is AppResult.Failure -> result
        }
      },
      timeProvider = TimeProvider { now },
    )

  private suspend fun seed(
    access: String? = "old-access",
    refresh: String? = "old-refresh",
    accessExpiresAt: Long? = null,
    refreshExpiresAt: Long? = null,
  ) {
    if (access != null) secretStore.put(SecretStore.GITHUB_TOKEN, access) else secretStore.delete(SecretStore.GITHUB_TOKEN)
    if (refresh != null) secretStore.put(SecretStore.GITHUB_REFRESH_TOKEN, refresh) else secretStore.delete(SecretStore.GITHUB_REFRESH_TOKEN)
    if (accessExpiresAt != null) {
      secretStore.put(SecretStore.GITHUB_TOKEN_EXPIRES_AT, accessExpiresAt.toString())
    } else {
      secretStore.delete(SecretStore.GITHUB_TOKEN_EXPIRES_AT)
    }
    if (refreshExpiresAt != null) {
      secretStore.put(SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT, refreshExpiresAt.toString())
    } else {
      secretStore.delete(SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT)
    }
  }

  @Test
  fun nonExpiringTokenIsReturnedWithoutRefresh() = runTest {
    seed(access = "legacy-token", refresh = null, accessExpiresAt = null)
    assertEquals("legacy-token", manager.token())
    assertEquals(0, refreshCalls)
  }

  @Test
  fun tokenOutsideRefreshWindowIsReturnedDirectly() = runTest {
    seed(access = "valid", accessExpiresAt = now + 60 * 60 * 1000L)
    assertEquals("valid", manager.token())
    assertEquals(0, refreshCalls)
  }

  @Test
  fun nearExpiryRefreshesAndPersistsRotatedTokens() = runTest {
    seed(
      access = "old-access",
      refresh = "old-refresh",
      accessExpiresAt = now + 60 * 1000L,
      refreshExpiresAt = now + 30L * 24 * 60 * 60 * 1000,
    )
    val newAccessExpiry = now + 8L * 60 * 60 * 1000
    val newRefreshExpiry = now + 30L * 24 * 60 * 60 * 1000
    refreshResult =
      AppResult.Success(
        OAuthToken(
          accessToken = "new-access",
          refreshToken = "new-refresh",
          accessTokenExpiresAt = newAccessExpiry,
          refreshTokenExpiresAt = newRefreshExpiry,
        ),
      )

    assertEquals("new-access", manager.token())
    assertEquals(1, refreshCalls)
    assertEquals("new-access", secretStore.get(SecretStore.GITHUB_TOKEN))
    assertEquals("new-refresh", secretStore.get(SecretStore.GITHUB_REFRESH_TOKEN))
    assertEquals(newAccessExpiry.toString(), secretStore.get(SecretStore.GITHUB_TOKEN_EXPIRES_AT))
    assertEquals(newRefreshExpiry.toString(), secretStore.get(SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT))
  }

  @Test
  fun refreshResponseWithoutNewRefreshTokenKeepsOldRefreshAndExpiry() = runTest {
    val oldRefreshExpiry = now + 30L * 24 * 60 * 60 * 1000
    seed(access = "old", refresh = "keep-refresh", accessExpiresAt = now + 1000L, refreshExpiresAt = oldRefreshExpiry)
    refreshResult = AppResult.Success(OAuthToken("new-access", accessTokenExpiresAt = now + 8L * 60 * 60 * 1000))

    assertEquals("new-access", manager.token())
    assertEquals("keep-refresh", secretStore.get(SecretStore.GITHUB_REFRESH_TOKEN))
    assertEquals(oldRefreshExpiry.toString(), secretStore.get(SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT))
  }

  @Test
  fun concurrentRequestsMergeIntoOneRefresh() = runTest {
    seed(access = "expired", refresh = "old-refresh", accessExpiresAt = now - 1L)
    val gate = CompletableDeferred<Unit>()
    refreshGate = gate
    refreshResult =
      AppResult.Success(
        OAuthToken("new-access", refreshToken = "new-refresh", accessTokenExpiresAt = now + 8L * 60 * 60 * 1000),
      )

    val first = async { manager.token() }
    val second = async { manager.token() }
    advanceUntilIdle()
    assertEquals(1, refreshCalls)

    gate.complete(Unit)
    assertEquals("new-access", first.await())
    assertEquals("new-access", second.await())
    assertEquals(1, refreshCalls)
  }

  @Test
  fun unauthorizedRefreshClearsAllGitHubSecrets() = runTest {
    seed(
      access = "expired",
      refresh = "bad-refresh",
      accessExpiresAt = now - 1L,
      refreshExpiresAt = now + 30L * 24 * 60 * 60 * 1000,
    )
    refreshResult = AppResult.Failure(AppError.Unauthorized)

    assertNull(manager.token())
    assertEquals(1, refreshCalls)
    for (key in listOf(
      SecretStore.GITHUB_TOKEN,
      SecretStore.GITHUB_REFRESH_TOKEN,
      SecretStore.GITHUB_TOKEN_EXPIRES_AT,
      SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT,
    )) {
      assertNull(secretStore.get(key))
    }
  }

  @Test
  fun transientRefreshFailureKeepsSecretsAndUsesStillValidAccessToken() = runTest {
    seed(
      access = "still-valid",
      refresh = "old-refresh",
      accessExpiresAt = now + 2 * 60 * 1000L,
      refreshExpiresAt = now + 30L * 24 * 60 * 60 * 1000,
    )
    refreshResult = AppResult.Failure(AppError.Offline)

    assertEquals("still-valid", manager.token())
    assertEquals(1, refreshCalls)
    assertEquals("still-valid", secretStore.get(SecretStore.GITHUB_TOKEN))
    assertEquals("old-refresh", secretStore.get(SecretStore.GITHUB_REFRESH_TOKEN))
  }

  @Test
  fun nearExpiryRefreshTokenStillUsesAccessTokenUntilItActuallyExpires() = runTest {
    seed(
      access = "still-valid",
      refresh = "old-refresh",
      accessExpiresAt = now + 2 * 60 * 1000L,
      refreshExpiresAt = now + 60 * 1000L,
    )

    assertEquals("still-valid", manager.token())
    assertEquals(0, refreshCalls)
    assertEquals("still-valid", secretStore.get(SecretStore.GITHUB_TOKEN))
    assertEquals("old-refresh", secretStore.get(SecretStore.GITHUB_REFRESH_TOKEN))
  }

  @Test
  fun expiredRefreshTokenClearsWithoutNetworkAttempt() = runTest {
    seed(
      access = "expired",
      refresh = "old-refresh",
      accessExpiresAt = now - 1L,
      refreshExpiresAt = now + 60 * 1000L,
    )
    assertNull(manager.token())
    assertEquals(0, refreshCalls)
    assertNull(secretStore.get(SecretStore.GITHUB_TOKEN))
    assertNull(secretStore.get(SecretStore.GITHUB_REFRESH_TOKEN))
  }

  @Test
  fun expiredAccessWithoutRefreshReturnsNullWithoutClearingUnknownState() = runTest {
    seed(access = "expired", refresh = null, accessExpiresAt = now - 1L)
    assertNull(manager.token())
    assertEquals(0, refreshCalls)
    assertFalse(secretStore.has(SecretStore.GITHUB_REFRESH_TOKEN))
  }
}
