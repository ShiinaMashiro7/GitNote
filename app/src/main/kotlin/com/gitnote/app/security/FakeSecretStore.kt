package com.gitnote.app.security

import java.util.concurrent.ConcurrentHashMap

/**
 * 内存 SecretStore（测试/演示用）：不加密、不持久化，仅模拟接口语义。
 * 不能用于保存真实凭证。
 */
class FakeSecretStore(
  initial: Map<String, String> = emptyMap(),
) : SecretStore {
  private val values = ConcurrentHashMap<String, String>()

  init {
    values.putAll(initial)
  }

  override suspend fun put(key: String, value: String) {
    require(key.isNotBlank()) { "secret key must not be blank" }
    values[key] = value
  }

  override suspend fun get(key: String): String? = values[key]

  override suspend fun delete(key: String) {
    values.remove(key)
  }

  override suspend fun has(key: String): Boolean = values.containsKey(key)

  override suspend fun clearAll() {
    values.clear()
  }

  /** 测试断言用快照。 */
  fun snapshot(): Map<String, String> = values.toMap()
}
