package com.gitnote.app.security

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** FakeSecretStore 的纯 JVM 单测（真实 Keystore 实现在 androidTest 中验证）。 */
class FakeSecretStoreTest {
  @Test
  fun putGetHasDelete_roundTrip() = runTest {
    val store = FakeSecretStore()
    assertNull(store.get(SecretStore.AI_API_KEY))
    assertFalse(store.has(SecretStore.AI_API_KEY))

    store.put(SecretStore.AI_API_KEY, "sk-test")
    assertEquals("sk-test", store.get(SecretStore.AI_API_KEY))
    assertTrue(store.has(SecretStore.AI_API_KEY))
    assertNull(store.get(SecretStore.GITHUB_TOKEN))

    store.put(SecretStore.GITHUB_TOKEN, "ghp_test")
    assertEquals("ghp_test", store.get(SecretStore.GITHUB_TOKEN))
    assertEquals(mapOf(SecretStore.AI_API_KEY to "sk-test", SecretStore.GITHUB_TOKEN to "ghp_test"), store.snapshot())

    // 覆盖写入
    store.put(SecretStore.AI_API_KEY, "sk-rotated")
    assertEquals("sk-rotated", store.get(SecretStore.AI_API_KEY))
    assertEquals(2, store.snapshot().size)

    // 删除只影响指定 key
    store.delete(SecretStore.AI_API_KEY)
    assertNull(store.get(SecretStore.AI_API_KEY))
    assertFalse(store.has(SecretStore.AI_API_KEY))
    assertEquals("ghp_test", store.get(SecretStore.GITHUB_TOKEN))
    store.delete("missing") // no-op

    // clearAll
    store.clearAll()
    assertNull(store.get(SecretStore.GITHUB_TOKEN))
    assertFalse(store.has(SecretStore.GITHUB_TOKEN))
    assertTrue(store.snapshot().isEmpty())
  }

  @Test
  fun initialValuesAndKeyConstants() = runTest {
    val store = FakeSecretStore(mapOf(SecretStore.AI_API_KEY to "sk-init"))
    assertEquals("sk-init", store.get(SecretStore.AI_API_KEY))
    assertFalse(store.has(SecretStore.GITHUB_TOKEN))

    assertEquals("ai_api_key", SecretStore.AI_API_KEY)
    assertEquals("github_token", SecretStore.GITHUB_TOKEN)
    assertEquals("github_refresh_token", SecretStore.GITHUB_REFRESH_TOKEN)
    assertEquals("github_token_expires_at", SecretStore.GITHUB_TOKEN_EXPIRES_AT)
    assertEquals("github_refresh_token_expires_at", SecretStore.GITHUB_REFRESH_TOKEN_EXPIRES_AT)
    assertEquals(
      listOf(
        "ai_api_key",
        "github_token",
        "github_refresh_token",
        "github_token_expires_at",
        "github_refresh_token_expires_at",
      ),
      SecretStore.ALL_KEYS,
    )
  }

  @Test
  fun blankKeyIsRejected() = runTest {
    val store = FakeSecretStore()
    assertThrows(IllegalArgumentException::class.java) {
      kotlinx.coroutines.runBlocking { store.put("  ", "value") }
    }
    assertFalse(store.snapshot().containsKey("  "))
  }

  @Test
  fun storesEmptyValueVerbatim_andSnapshotIsIsolated() = runTest {
    val delta = FakeSecretStore()
    delta.put("k", "")
    assertEquals("", delta.get("k"))
    assertTrue(delta.has("k"))
    val snapshot = delta.snapshot()
    delta.put("k2", "v")
    assertFalse(snapshot.containsKey("k2")) // snapshot 是副本
  }
}
