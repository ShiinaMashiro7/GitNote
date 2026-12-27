package com.gitnote.app.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 平台 Android Keystore 实现（API 26+，不使用已弃用的 EncryptedSharedPreferences）：
 * - 主密钥：AndroidKeyStore 中不可导出的 AES-256-GCM 密钥（别名 [keyAlias]）；
 * - 密文与 IV：每次加密随机生成 IV，密文/IV 以 Base64 分别存入应用私有 SharedPreferences；
 * - 损坏处理：`get` 遇到坏 Base64、错误 IV/认证标签或缺失条目时返回 null 并删除坏条目；
 *   主密钥丢失/失效时清空全部密文条目并删除 alias，下一次 `put` 重新生成主密钥。
 * 该 SharedPreferences 的密文不应被云备份到新设备（恢复后无法解密会要求用户重新输入）。
 */
class AndroidKeystoreSecretStore(
  context: Context,
  private val prefsName: String = DEFAULT_PREFS_NAME,
  private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : SecretStore {
  private val appContext: Context = context.applicationContext
  private val prefs: SharedPreferences by lazy {
    appContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
  }
  private val lock = Any()

  override suspend fun put(key: String, value: String) {
    require(key.isNotBlank()) { "secret key must not be blank" }
    withContext(Dispatchers.IO) {
      synchronized(lock) {
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        // 每次加密使用新随机 IV；密文与 IV 一起保存。
        val committed = prefs.edit()
          .putString(ciphertextKey(key), Base64.encodeToString(ciphertext, Base64.NO_WRAP))
          .putString(ivKey(key), Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
          .commit()
        check(committed) { "failed to persist encrypted secret" }
      }
    }
  }

  override suspend fun get(key: String): String? {
    if (key.isBlank()) return null
    return withContext(Dispatchers.IO) {
      synchronized(lock) {
        val ciphertextRaw = prefs.getString(ciphertextKey(key), null)
        if (ciphertextRaw == null) {
          if (prefs.contains(ivKey(key))) prefs.edit().remove(ivKey(key)).commit()
          return@withContext null
        }
        val ivRaw = prefs.getString(ivKey(key), null)
        if (ivRaw == null) {
          removeEntry(key)
          return@withContext null
        }
        val secretKey = loadKeyOrNull()
        if (secretKey == null) {
          // 主密钥丢失（恢复到新设备/被清除）或不可恢复：全部密文都不可用，清理坏条目。
          wipeAllEntries()
          return@withContext null
        }
        try {
          val iv = Base64.decode(ivRaw, Base64.NO_WRAP)
          val ciphertext = Base64.decode(ciphertextRaw, Base64.NO_WRAP)
          val cipher = Cipher.getInstance(TRANSFORMATION)
          cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
          String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: KeyPermanentlyInvalidatedException) {
          deleteMasterKey()
          wipeAllEntries()
          null
        } catch (e: UnrecoverableKeyException) {
          deleteMasterKey()
          wipeAllEntries()
          null
        } catch (e: GeneralSecurityException) {
          // AEADBadTagException / InvalidAlgorithmParameterException 等：仅删除这一条坏密文。
          removeEntry(key)
          null
        } catch (e: IllegalArgumentException) {
          // Base64 解码失败或 IV 长度非法。
          removeEntry(key)
          null
        }
      }
    }
  }

  override suspend fun delete(key: String) {
    if (key.isBlank()) return
    withContext(Dispatchers.IO) {
      synchronized(lock) { removeEntry(key) }
    }
  }

  override suspend fun has(key: String): Boolean = get(key) != null

  override suspend fun clearAll() {
    withContext(Dispatchers.IO) {
      synchronized(lock) {
        wipeAllEntries()
        deleteMasterKey()
      }
    }
  }

  // ---- 内部实现（均在 lock 内调用） ----

  private fun removeEntry(key: String) {
    prefs.edit().remove(ciphertextKey(key)).remove(ivKey(key)).commit()
  }

  private fun wipeAllEntries() {
    val editor = prefs.edit()
    for (name in prefs.all.keys) {
      if (name.startsWith(CIPHERTEXT_PREFIX) || name.startsWith(IV_PREFIX)) editor.remove(name)
    }
    editor.commit()
  }

  private fun loadKeyOrNull(): SecretKey? = try {
    val keyStore = keyStore()
    if (!keyStore.containsAlias(keyAlias)) {
      null
    } else {
      keyStore.getKey(keyAlias, null) as? SecretKey
    }
  } catch (e: UnrecoverableKeyException) {
    deleteMasterKey()
    wipeAllEntries()
    null
  } catch (e: GeneralSecurityException) {
    null
  }

  private fun getOrCreateKey(): SecretKey {
    val keyStore = keyStore()
    val existing = try {
      if (keyStore.containsAlias(keyAlias)) keyStore.getKey(keyAlias, null) as? SecretKey else null
    } catch (e: UnrecoverableKeyException) {
      // 旧密钥已不可恢复：删除 alias 与旧密文，重建主密钥。
      deleteMasterKey()
      wipeAllEntries()
      null
    }
    if (existing != null) return existing
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    generator.init(
      KeyGenParameterSpec.Builder(
        keyAlias,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
      )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(KEY_SIZE_BITS)
        .setRandomizedEncryptionRequired(true)
        .build(),
    )
    return generator.generateKey()
  }

  private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

  private fun deleteMasterKey() {
    runCatching { keyStore().deleteEntry(keyAlias) }
  }

  companion object {
    const val ANDROID_KEYSTORE: String = "AndroidKeyStore"
    const val DEFAULT_PREFS_NAME: String = "gitnote_secrets"
    const val DEFAULT_KEY_ALIAS: String = "gitnote_secret_master_key"

    internal const val CIPHERTEXT_PREFIX: String = "ciphertext_"
    internal const val IV_PREFIX: String = "iv_"

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val KEY_SIZE_BITS = 256

    internal fun ciphertextKey(key: String): String = CIPHERTEXT_PREFIX + key

    internal fun ivKey(key: String): String = IV_PREFIX + key
  }
}
