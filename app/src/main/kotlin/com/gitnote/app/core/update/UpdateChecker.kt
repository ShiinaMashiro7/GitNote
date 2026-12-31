package com.gitnote.app.core.update

import android.content.Context
import android.os.Build
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/** Reads the small source-controlled manifest and keeps the last valid result for offline use. */
class UpdateChecker(
  context: Context,
  private val httpClient: OkHttpClient,
  private val manifestUrl: String,
  private val currentVersion: String,
  private val tokenProvider: suspend () -> String? = { null },
) {
  private val preferences =
    context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
  private val json = Json { ignoreUnknownKeys = true; isLenient = true }
  private val mutex = Mutex()
  private val _status = MutableStateFlow(initialStatus())
  val status: StateFlow<UpdateStatus> = _status.asStateFlow()

  suspend fun check(force: Boolean = false) {
    if (manifestUrl.isBlank()) {
      _status.value = UpdateStatus.Disabled
      return
    }
    val now = System.currentTimeMillis()
    if (!force && now - preferences.getLong(KEY_LAST_CHECKED, 0L) < CHECK_INTERVAL_MS) return
    mutex.withLock {
      if (_status.value is UpdateStatus.Checking) return
      _status.value = UpdateStatus.Checking
      val cached = cachedManifest()
      val result = fetch(cached)
      when (result) {
        is AppResult.Success -> {
          preferences.edit().putLong(KEY_LAST_CHECKED, now).apply()
          val value = result.value.manifest
          if (value != null) saveManifest(value, result.value.etag) else cached?.let { saveManifest(it, result.value.etag) }
          val latest = value ?: cached
          _status.value = latest?.let { statusFor(it, fromCache = false) } ?: UpdateStatus.Idle
        }
        is AppResult.Failure -> {
          val latest = cached
          _status.value =
            if (latest != null) statusFor(latest, fromCache = true)
            else UpdateStatus.Failed(result.error.message ?: "检查更新失败")
        }
      }
    }
  }

  fun preferredAsset(manifest: UpdateManifest): UpdateAsset? {
    val supported = Build.SUPPORTED_ABIS.toList()
    return supported.firstNotNullOfOrNull { abi -> manifest.assets.firstOrNull { it.abi == abi } }
      ?: manifest.assets.firstOrNull { it.abi == "universal" }
  }

  private suspend fun fetch(cached: UpdateManifest?): AppResult<FetchResult> =
    try {
      val url = manifestUrl.trim()
      if (!url.startsWith("https://")) return AppResult.Failure(AppError.Validation("更新地址必须使用 HTTPS"))
      val requestBuilder =
        Request.Builder()
          .url(url)
          .header("Accept", "application/json")
          .header("Cache-Control", "no-cache")
          .header("User-Agent", "GitNote-Android/$currentVersion")
      preferences.getString(KEY_ETAG, null)?.let { requestBuilder.header("If-None-Match", it) }
      tokenProvider()?.takeIf { it.isNotBlank() }?.let { requestBuilder.header("Authorization", "Bearer $it") }
      val response = withContext(Dispatchers.IO) { httpClient.newCall(requestBuilder.build()).execute() }
      response.use { raw ->
        when {
          raw.code == 304 -> AppResult.Success(FetchResult(null, raw.header("ETag") ?: preferences.getString(KEY_ETAG, null)))
          raw.code in 200..299 -> {
            val body = raw.body?.string().orEmpty()
            if (body.length > MAX_MANIFEST_BYTES) return AppResult.Failure(AppError.Validation("更新清单过大"))
            val manifest = json.decodeFromString<UpdateManifest>(body)
            validate(manifest)
            AppResult.Success(FetchResult(manifest, raw.header("ETag")))
          }
          raw.code == 403 || raw.code == 429 -> AppResult.Failure(AppError.RateLimited(detail = "更新清单请求受限"))
          else -> AppResult.Failure(AppError.Http(raw.code))
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      AppResult.Failure(AppError.Offline)
    } catch (_: Exception) {
      AppResult.Failure(AppError.Validation("更新清单解析失败"))
    }

  private fun validate(manifest: UpdateManifest) {
    require(manifest.schema == 1) { "不支持的更新清单版本" }
    require(parseVersion(manifest.version) != null) { "版本号无效" }
    require(manifest.assets.size <= 16) { "更新文件过多" }
    manifest.assets.forEach { asset ->
      require(asset.abi in SUPPORTED_ASSET_NAMES) { "更新文件架构无效" }
      require(asset.url.startsWith("https://")) { "更新文件地址必须使用 HTTPS" }
      asset.sha256?.let { require(it.matches(SHA256_PATTERN)) { "更新文件校验值无效" } }
    }
  }

  private fun initialStatus(): UpdateStatus {
    if (manifestUrl.isBlank()) return UpdateStatus.Disabled
    return cachedManifest()?.let { statusFor(it, fromCache = true) } ?: UpdateStatus.Idle
  }

  private fun statusFor(manifest: UpdateManifest, fromCache: Boolean): UpdateStatus =
    if (isNewer(manifest.version, currentVersion)) {
      UpdateStatus.Available(manifest, fromCache)
    } else {
      UpdateStatus.UpToDate(manifest, fromCache)
    }

  private fun cachedManifest(): UpdateManifest? =
    preferences.getString(KEY_MANIFEST, null)?.let { raw -> runCatching { json.decodeFromString<UpdateManifest>(raw) }.getOrNull() }

  private fun saveManifest(manifest: UpdateManifest, etag: String?) {
    preferences.edit()
      .putString(KEY_MANIFEST, json.encodeToString(UpdateManifest.serializer(), manifest))
      .apply { if (etag == null) remove(KEY_ETAG) else putString(KEY_ETAG, etag) }
      .apply()
  }

  private data class FetchResult(val manifest: UpdateManifest?, val etag: String?)

  companion object {
    private const val PREFERENCES_NAME = "gitnote_update_cache"
    private const val KEY_MANIFEST = "manifest"
    private const val KEY_ETAG = "etag"
    private const val KEY_LAST_CHECKED = "last_checked"
    private const val CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000L
    private const val MAX_MANIFEST_BYTES = 512 * 1024
    private val SHA256_PATTERN = Regex("[0-9a-fA-F]{64}")
    private val SUPPORTED_ASSET_NAMES = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64", "universal")

    fun parseVersion(raw: String): List<Int>? =
      raw.trim().removePrefix("v").substringBefore('-').split('.').takeIf { it.size == 3 }
        ?.map { it.toIntOrNull() ?: return null }

    fun isNewer(candidate: String, current: String): Boolean {
      val next = parseVersion(candidate) ?: return false
      val installed = parseVersion(current) ?: return false
      return next.zip(installed).firstOrNull { it.first != it.second }?.let { it.first > it.second } ?: false
    }
  }
}
