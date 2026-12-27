package com.gitnote.app.security

/**
 * 凭证安全存储：GitHub Token / AI API Key 不进入 Room 或 DataStore。
 * Key 名使用 [AI_API_KEY]、[GITHUB_TOKEN]。
 */
interface SecretStore {
  /** 保存/覆盖明文 [value]（加密由实现负责）。 */
  suspend fun put(key: String, value: String)

  /** 读取明文；不存在、密文损坏或密钥失效时返回 null（并由实现清理坏条目）。 */
  suspend fun get(key: String): String?

  suspend fun delete(key: String)

  /** 是否存在可用凭证；对无损坏的真实实现等价于 `get(key) != null`。 */
  suspend fun has(key: String): Boolean

  /** 清除全部已存凭证（清除个人数据/重置时调用）；真实实现同时删除 Keystore 主密钥。 */
  suspend fun clearAll()

  companion object {
    const val AI_API_KEY: String = "ai_api_key"
    const val GITHUB_TOKEN: String = "github_token"
    val ALL_KEYS: List<String> = listOf(AI_API_KEY, GITHUB_TOKEN)
  }
}
