package com.gitnote.app.security

/**
 * 凭证安全存储：GitHub Token / 刷新令牌 / 过期时间 / AI API Key 不进入 Room 或 DataStore。
 * Key 名见 [ALL_KEYS]。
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
    /** 会过期的用户访问令牌配套的刷新令牌；旧应用/非过期令牌可能没有。 */
    const val GITHUB_REFRESH_TOKEN: String = "github_refresh_token"
    /** 访问令牌过期时间（epoch 毫秒，字符串）；缺失表示非过期令牌。 */
    const val GITHUB_TOKEN_EXPIRES_AT: String = "github_token_expires_at"
    /** 刷新令牌过期时间（epoch 毫秒，字符串）；缺失表示未知。 */
    const val GITHUB_REFRESH_TOKEN_EXPIRES_AT: String = "github_refresh_token_expires_at"
    val ALL_KEYS: List<String> =
      listOf(
        AI_API_KEY,
        GITHUB_TOKEN,
        GITHUB_REFRESH_TOKEN,
        GITHUB_TOKEN_EXPIRES_AT,
        GITHUB_REFRESH_TOKEN_EXPIRES_AT,
      )
  }
}
