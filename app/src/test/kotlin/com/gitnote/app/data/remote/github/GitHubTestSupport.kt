package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.TimeProvider
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

internal const val TEST_NOW: Long = 1_700_000_000_000L
internal const val TEST_TOKEN: String = "gho_test_secret_token_1234567890"

internal fun testHttpClient(
  readTimeoutMs: Long = 3_000L,
  connectTimeoutMs: Long = 3_000L,
  callTimeoutMs: Long = 15_000L,
): OkHttpClient = OkHttpClient.Builder()
  .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
  .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
  .writeTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
  .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
  .build()

internal fun fixedTimeProvider(now: Long = TEST_NOW): TimeProvider = TimeProvider { now }

internal fun MockWebServer.baseUrl(): String = url("/").toString().trimEnd('/')

internal fun jsonResponse(
  body: String,
  code: Int = 200,
  headers: Map<String, String> = emptyMap(),
): MockResponse = MockResponse()
  .setResponseCode(code)
  .setHeader("Content-Type", "application/json; charset=utf-8")
  .apply { headers.forEach { (name, value) -> setHeader(name, value) } }
  .setBody(body)

internal fun RecordedRequest.formParams(): Map<String, String> {
  val raw = body.readUtf8()
  if (raw.isEmpty()) return emptyMap()
  return raw.split("&").associate { pair ->
    val index = pair.indexOf('=')
    val key = if (index >= 0) pair.substring(0, index) else pair
    val value = if (index >= 0) pair.substring(index + 1) else ""
    URLDecoder.decode(key, "UTF-8") to URLDecoder.decode(value, "UTF-8")
  }
}

internal fun repoJson(
  id: Long = 101L,
  owner: String = "octocat",
  name: String = "hello-world",
  stars: Long = 1234L,
  forks: Long = 56L,
  includeOwner: Boolean = true,
  includeDefaultBranch: Boolean = true,
  includeHtmlUrl: Boolean = true,
  includeLicense: Boolean = true,
  archived: Boolean = true,
): String = buildString {
  append("{")
  append("\"id\":$id,")
  append("\"name\":\"$name\",")
  append("\"full_name\":\"$owner/$name\",")
  if (includeOwner) {
    append("\"owner\":{\"login\":\"$owner\",\"id\":$id,\"avatar_url\":\"https://avatars.githubusercontent.com/u/$id\"},")
  }
  append("\"description\":\"示例仓库 desc\",")
  append("\"language\":\"Kotlin\",")
  append("\"stargazers_count\":$stars,")
  append("\"forks_count\":$forks,")
  append("\"topics\":[\"android\",\"github\"],")
  if (includeDefaultBranch) append("\"default_branch\":\"main\",")
  if (includeHtmlUrl) append("\"html_url\":\"https://github.com/$owner/$name\",")
  if (includeLicense) append("\"license\":{\"key\":\"mit\",\"name\":\"MIT License\",\"spdx_id\":\"MIT\"},")
  append("\"is_archived\":$archived,")
  append("\"pushed_at\":\"2023-11-14T22:13:20Z\",")
  append("\"created_at\":\"2020-01-02T03:04:05Z\",")
  append("\"updated_at\":\"2023-11-14T22:13:20Z\"")
  append("}")
}

internal fun repoItemsJson(
  count: Int,
  owner: String = "octocat",
  startId: Long = 1000L,
): String = (0 until count).joinToString(prefix = "[", postfix = "]", separator = ",") { index ->
  repoJson(id = startId + index, owner = owner, name = "repo-$index")
}

internal fun userJson(
  id: Long = 42L,
  login: String = "octocat",
  name: String? = "The Octocat",
  avatarUrl: String? = "https://avatars.githubusercontent.com/u/42?v=4",
  bio: String? = "GitHub mascot",
  htmlUrl: String? = "https://github.com/octocat",
  publicRepos: Int? = 8,
): String {
  val fields = mutableListOf<String>()
  fields += "\"id\":$id"
  fields += "\"login\":\"$login\""
  name?.let { fields += "\"name\":\"$it\"" }
  avatarUrl?.let { fields += "\"avatar_url\":\"$it\"" }
  bio?.let { fields += "\"bio\":\"$it\"" }
  htmlUrl?.let { fields += "\"html_url\":\"$it\"" }
  publicRepos?.let { fields += "\"public_repos\":$it" }
  return fields.joinToString(prefix = "{", postfix = "}", separator = ",")
}

/** 模拟 GitHub base64 内容里的换行（GitHub 通常每 60 字符换行）。 */
internal fun base64WithLineBreaks(text: String, lineLength: Int = 16): String =
  Base64.getMimeEncoder(lineLength.coerceAtLeast(4), "\n".toByteArray(Charsets.UTF_8))
    .encodeToString(text.toByteArray(Charsets.UTF_8))

internal fun <T> AppResult<T>.expectSuccess(): T = when (this) {
  is AppResult.Success -> value
  is AppResult.Failure -> throw AssertionError("Expected Success but was Failure($error)")
}

internal fun AppResult<*>.expectFailure(): AppError = when (this) {
  is AppResult.Failure -> error
  is AppResult.Success -> throw AssertionError("Expected Failure but was Success($value)")
}

/** 捕获 System.out / System.err，用于断言网络层不向标准输出打印敏感信息。 */
internal inline fun captureStandardStreams(block: () -> Unit): String {
  val originalOut = System.out
  val originalErr = System.err
  val buffer = ByteArrayOutputStream()
  val stream = PrintStream(buffer, true, "UTF-8")
  try {
    System.setOut(stream)
    System.setErr(stream)
    block()
  } finally {
    System.setOut(originalOut)
    System.setErr(originalErr)
    stream.flush()
  }
  return buffer.toString("UTF-8")
}

internal fun sha256Hex(text: String): String {
  val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
  val result = StringBuilder(digest.size * 2)
  for (byte in digest) {
    val value = byte.toInt() and 0xFF
    result.append(((value ushr 4) and 0x0F).toString(16))
    result.append((value and 0x0F).toString(16))
  }
  return result.toString()
}
