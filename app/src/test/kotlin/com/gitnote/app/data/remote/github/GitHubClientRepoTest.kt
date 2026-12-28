package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.AuthorRepoSort
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GitHubClientRepoTest {
  private lateinit var server: MockWebServer
  private lateinit var http: OkHttpClient
  private lateinit var client: GitHubClient
  private val tokenCalls = AtomicInteger(0)

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    http = testHttpClient()
    client = GitHubClient(
      httpClient = http,
      baseUrl = server.baseUrl(),
      tokenProvider = TokenProvider {
        tokenCalls.incrementAndGet()
        TEST_TOKEN
      },
      timeProvider = fixedTimeProvider(),
    )
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  private fun anonymousClient(): GitHubClient = GitHubClient(
    httpClient = http,
    baseUrl = server.baseUrl(),
    timeProvider = fixedTimeProvider(),
  )

  private fun takeRequest(): okhttp3.mockwebserver.RecordedRequest =
    server.takeRequest(2, TimeUnit.SECONDS)
      ?: throw AssertionError("Expected a request but MockWebServer did not receive one")

  /** 构造 `GET /contents` 的根目录列表；`files` 的 type 为 file，`directories` 的 type 为 dir。 */
  private fun contentsJson(
    files: List<String> = emptyList(),
    directories: List<String> = emptyList(),
  ): String {
    val entries = mutableListOf<String>()
    files.forEach { name ->
      entries += """{"name":"$name","path":"$name","type":"file","sha":"ignored","size":1}"""
    }
    directories.forEach { name ->
      entries += """{"name":"$name","path":"$name","type":"dir"}"""
    }
    return entries.joinToString(prefix = "[", postfix = "]", separator = ",")
  }

  /** 构造 `GET /contents/{path}` 的单文件内容响应（base64，带 GitHub 风格换行）。 */
  private fun readmeContentJson(
    markdown: String,
    path: String = "README.md",
    name: String = path.substringAfterLast('/'),
    sha: String = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678",
  ): String {
    val encoded = base64WithLineBreaks(markdown, 16).replace("\n", "\\n")
    return """{"type":"file","encoding":"base64","name":"$name","path":"$path","content":"$encoded","sha":"$sha"}"""
  }

  // ---------------------------------------------------------------------------
  // User
  // ---------------------------------------------------------------------------

  @Test
  fun getUser_mapsAuthorFieldsAndSendsExpectedRequest(): Unit = runBlocking {
    server.enqueue(jsonResponse(userJson()))

    val author = client.getUser("octocat").expectSuccess()

    assertEquals("octocat", author.login)
    assertEquals("The Octocat", author.displayName)
    assertEquals("https://avatars.githubusercontent.com/u/42?v=4", author.avatarUrl)
    assertEquals("GitHub mascot", author.bio)
    assertEquals("https://github.com/octocat", author.htmlUrl)
    assertEquals(8, author.publicRepos)

    val request = takeRequest()
    assertEquals("GET", request.method)
    assertEquals("/users/octocat", request.requestUrl!!.encodedPath)
    assertEquals(GitHubClient.ACCEPT_HEADER, request.getHeader("Accept"))
    assertEquals(GitHubClient.API_VERSION, request.getHeader("X-GitHub-Api-Version"))
    assertEquals(GitHubClient.USER_AGENT, request.getHeader("User-Agent"))
    assertEquals("Bearer $TEST_TOKEN", request.getHeader("Authorization"))
  }

  @Test
  fun getUser_nullableFieldsMapToNullAnd404IsNotFound(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(userJson(name = null, avatarUrl = null, bio = null, htmlUrl = null, publicRepos = null)),
    )
    val author = client.getUser("octocat").expectSuccess()
    assertEquals("octocat", author.login)
    assertNull(author.displayName)
    assertNull(author.avatarUrl)
    assertNull(author.bio)
    assertNull(author.htmlUrl)
    assertNull(author.publicRepos)
    takeRequest()

    server.enqueue(jsonResponse("""{"message":"Not Found","documentation_url":"https://docs.github.com"}""", code = 404))
    val error = client.getUser("missing-user").expectFailure()
    assertEquals(AppError.NotFound, error)
    assertFalse(error.toString().contains("documentation_url"))
  }

  // ---------------------------------------------------------------------------
  // Repo + ETag / 304
  // ---------------------------------------------------------------------------

  @Test
  fun getRepo_mapsFieldsAndCapturesEtag(): Unit = runBlocking {
    val etag = "W/\"repo-etag-1\""
    server.enqueue(jsonResponse(repoJson(), headers = mapOf("ETag" to etag)))

    val repo = client.getRepo("octocat", "hello-world").expectSuccess()

    assertEquals(101L, repo.id)
    assertEquals("octocat/hello-world", repo.fullName)
    assertEquals("octocat", repo.ownerLogin)
    assertEquals("hello-world", repo.name)
    assertEquals("示例仓库 desc", repo.description)
    assertEquals("Kotlin", repo.language)
    assertEquals(1234L, repo.stars)
    assertEquals(56L, repo.forks)
    assertEquals(listOf("android", "github"), repo.topics)
    assertEquals("main", repo.defaultBranch)
    assertEquals("https://github.com/octocat/hello-world", repo.htmlUrl)
    assertEquals("MIT", repo.licenseSpdx)
    assertTrue(repo.isArchived)
    assertNull(repo.coverUrl)
    assertEquals(Instant.parse("2023-11-14T22:13:20Z").toEpochMilli(), repo.pushedAt)
    assertEquals(Instant.parse("2020-01-02T03:04:05Z").toEpochMilli(), repo.createdAt)
    assertEquals(Instant.parse("2023-11-14T22:13:20Z").toEpochMilli(), repo.updatedAt)
    assertEquals(TEST_NOW, repo.fetchedAt)
    assertEquals(etag, repo.etag)

    val request = takeRequest()
    assertEquals("GET", request.method)
    assertEquals("/repos/octocat/hello-world", request.requestUrl!!.encodedPath)
    assertEquals("Bearer $TEST_TOKEN", request.getHeader("Authorization"))
    assertEquals(GitHubClient.ACCEPT_HEADER, request.getHeader("Accept"))
    assertNull(request.getHeader("If-None-Match"))
  }

  @Test
  fun getRepo_anonymousOmitsAuthorizationHeader(): Unit = runBlocking {
    server.enqueue(jsonResponse(repoJson(), headers = mapOf("ETag" to "\"anon-etag\"")))

    val repo = anonymousClient().getRepo("octocat", "hello-world").expectSuccess()

    assertEquals("\"anon-etag\"", repo.etag)
    val request = takeRequest()
    assertNull(request.getHeader("Authorization"))
    assertEquals(GitHubClient.USER_AGENT, request.getHeader("User-Agent"))
  }

  @Test
  fun getRepo_tokenProviderFailureFallsBackToAnonymous(): Unit = runBlocking {
    val failingProvider = GitHubClient(
      httpClient = http,
      baseUrl = server.baseUrl(),
      tokenProvider = TokenProvider { throw IllegalStateException("keystore unavailable") },
      timeProvider = fixedTimeProvider(),
    )
    server.enqueue(jsonResponse(repoJson()))

    val repo = failingProvider.getRepo("octocat", "hello-world").expectSuccess()

    assertEquals(101L, repo.id)
    val request = takeRequest()
    assertNull(request.getHeader("Authorization"))
  }

  @Test
  fun getRepoConditional_sendsIfNoneMatchAndReturnsNotModifiedOn304(): Unit = runBlocking {
    val etag = "W/\"repo-etag-1\""
    server.enqueue(MockResponse().setResponseCode(304).setHeader("ETag", etag))

    val result = client.getRepoConditional("octocat", "hello-world", etag).expectSuccess()

    val notModified = result as GitHubConditional.NotModified
    assertEquals(etag, notModified.etag)
    assertEquals(TEST_NOW, notModified.checkedAt)

    val request = takeRequest()
    assertEquals("GET", request.method)
    assertEquals("/repos/octocat/hello-world", request.requestUrl!!.encodedPath)
    assertEquals(etag, request.getHeader("If-None-Match"))
    assertEquals("Bearer $TEST_TOKEN", request.getHeader("Authorization"))
  }

  @Test
  fun getRepoConditional_304WithoutEtagHeaderKeepsSentEtag(): Unit = runBlocking {
    val etag = "\"old-etag\""
    server.enqueue(MockResponse().setResponseCode(304))

    val result = client.getRepoConditional("octocat", "hello-world", etag).expectSuccess()

    val notModified = result as GitHubConditional.NotModified
    assertEquals(etag, notModified.etag)
    assertEquals(TEST_NOW, notModified.checkedAt)
    assertEquals(etag, takeRequest().getHeader("If-None-Match"))
  }

  @Test
  fun getRepoConditional_returnsFetchedRepositoryWithNewEtagOn200(): Unit = runBlocking {
    val oldEtag = "\"old-etag\""
    val newEtag = "\"new-etag\""
    server.enqueue(jsonResponse(repoJson(id = 303, name = "fresh"), headers = mapOf("ETag" to newEtag)))

    val result = client.getRepoConditional("octocat", "fresh", oldEtag).expectSuccess()

    val fetched = result as GitHubConditional.Fetched
    assertEquals(newEtag, fetched.etag)
    assertEquals(newEtag, fetched.value.etag)
    assertEquals(303L, fetched.value.id)
    assertEquals("octocat/fresh", fetched.value.fullName)
    assertEquals(TEST_NOW, fetched.value.fetchedAt)

    val request = takeRequest()
    assertEquals(oldEtag, request.getHeader("If-None-Match"))
    assertEquals("/repos/octocat/fresh", request.requestUrl!!.encodedPath)
  }

  @Test
  fun getRepoConditional_nullEtagSendsNoConditionalHeaderAnd200WithoutEtagHasNullEtag(): Unit = runBlocking {
    server.enqueue(jsonResponse(repoJson()))

    val result = client.getRepoConditional("octocat", "hello-world", etag = null).expectSuccess()

    val fetched = result as GitHubConditional.Fetched
    assertNull(fetched.etag)
    assertNull(fetched.value.etag)
    assertNull(takeRequest().getHeader("If-None-Match"))
  }

  @Test
  fun getRepoConditional_mapsNotFoundAndUnauthorized(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"Not Found"}""", code = 404))
    assertEquals(
      AppError.NotFound,
      client.getRepoConditional("octocat", "missing", "\"etag\"").expectFailure(),
    )
    takeRequest()

    server.enqueue(jsonResponse("""{"message":"Bad credentials"}""", code = 401))
    assertEquals(
      AppError.Unauthorized,
      client.getRepoConditional("octocat", "hello-world", null).expectFailure(),
    )
    takeRequest()
  }

  @Test
  fun getRepoById_usesRepositoriesEndpointAndMapsEtag(): Unit = runBlocking {
    val etag = "\"id-etag\""
    server.enqueue(
      jsonResponse(repoJson(id = 4242, owner = "gitnote", name = "by-id"), headers = mapOf("ETag" to etag)),
    )

    val repo = client.getRepoById(4242).expectSuccess()

    assertEquals(4242L, repo.id)
    assertEquals("gitnote/by-id", repo.fullName)
    assertEquals(etag, repo.etag)
    assertEquals(TEST_NOW, repo.fetchedAt)
    val request = takeRequest()
    assertEquals("/repositories/4242", request.requestUrl!!.encodedPath)
    assertEquals("Bearer $TEST_TOKEN", request.getHeader("Authorization"))

    server.enqueue(jsonResponse("""{"message":"Not Found"}""", code = 404))
    assertEquals(AppError.NotFound, client.getRepoById(999_999).expectFailure())
    takeRequest()
  }

  // ---------------------------------------------------------------------------
  // README
  // ---------------------------------------------------------------------------

  @Test
  fun getReadme_decodesBase64Utf8Markdown(): Unit = runBlocking {
    val sha = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678"
    val markdown = "# 标题\n\n你好，GitNote！🚀\n\n- 第一项\n- 第二项\n\n```kotlin\nval x = 1\n```\n"
    val encoded = base64WithLineBreaks(markdown, 16)
    assertTrue(encoded.contains("\n"))
    server.enqueue(jsonResponse(contentsJson(files = listOf("README.md"))))
    server.enqueue(
      jsonResponse(
        """
          {
            "type": "file",
            "encoding": "base64",
            "size": ${markdown.toByteArray(Charsets.UTF_8).size},
            "name": "README.md",
            "path": "README.md",
            "content": "${encoded.replace("\n", "\\n")}",
            "sha": "$sha",
            "url": "https://api.github.com/repos/octocat/hello-world/contents/README.md?ref=main",
            "html_url": "https://github.com/octocat/hello-world/blob/main/README.md"
          }
        """.trimIndent(),
      ),
    )

    val readme = client.getReadme("octocat", "hello-world", "main").expectSuccess()

    assertNotNull(readme)
    assertEquals(sha, readme!!.contentSha)
    assertEquals("README.md", readme.path)
    assertEquals(markdown, readme.markdown)
    assertEquals("main", readme.branch)

    val contentsRequest = takeRequest()
    assertEquals("GET", contentsRequest.method)
    assertEquals("/repos/octocat/hello-world/contents", contentsRequest.requestUrl!!.encodedPath)
    assertEquals("main", contentsRequest.requestUrl!!.queryParameter("ref"))
    assertEquals(GitHubClient.ACCEPT_HEADER, contentsRequest.getHeader("Accept"))
    assertEquals("Bearer $TEST_TOKEN", contentsRequest.getHeader("Authorization"))

    val fileRequest = takeRequest()
    assertEquals("GET", fileRequest.method)
    assertEquals("/repos/octocat/hello-world/contents/README.md", fileRequest.requestUrl!!.encodedPath)
    assertEquals("main", fileRequest.requestUrl!!.queryParameter("ref"))
    assertEquals(GitHubClient.ACCEPT_HEADER, fileRequest.getHeader("Accept"))
    assertEquals("Bearer $TEST_TOKEN", fileRequest.getHeader("Authorization"))
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }

  @Test
  fun getReadme_prefersSimplifiedChineseRootReadmeOverDefaultAndTraditional(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        contentsJson(
          files = listOf("README.md", "README.zh-TW.md", "README.zh-CN.md", "README.en.md"),
          directories = listOf("docs"),
        ),
      ),
    )
    server.enqueue(jsonResponse(readmeContentJson("# 简体中文", path = "README.zh-CN.md")))

    val readme = client.getReadme("octocat", "hello-world", "main").expectSuccess()

    assertNotNull(readme)
    assertEquals("README.zh-CN.md", readme!!.path)
    assertEquals("# 简体中文", readme.markdown)
    assertEquals("/repos/octocat/hello-world/contents", takeRequest().requestUrl!!.encodedPath)
    val fileRequest = takeRequest()
    assertEquals(
      "/repos/octocat/hello-world/contents/README.zh-CN.md",
      fileRequest.requestUrl!!.encodedPath,
    )
    assertEquals("main", fileRequest.requestUrl!!.queryParameter("ref"))
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }

  @Test
  fun getReadme_usesDefaultRootReadmeWhenNoChineseVariantExists(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        contentsJson(
          files = listOf("README.en.md", "README.rst", "README.md", "README.ja.md"),
          directories = listOf(".github", "docs"),
        ),
      ),
    )
    server.enqueue(jsonResponse(readmeContentJson("# English", path = "README.md")))

    val readme = client.getReadme("octocat", "hello-world", "main").expectSuccess()

    assertNotNull(readme)
    assertEquals("README.md", readme!!.path)
    assertEquals("# English", readme.markdown)
    takeRequest()
    assertEquals(
      "/repos/octocat/hello-world/contents/README.md",
      takeRequest().requestUrl!!.encodedPath,
    )
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }

  @Test
  fun getReadme_fallsBackToLegacyReadmeWhenRootHasNoReadmeFile(): Unit = runBlocking {
    server.enqueue(jsonResponse(contentsJson(directories = listOf(".github", "docs"))))
    server.enqueue(
      jsonResponse(readmeContentJson("# Docs README", path = ".github/README.md", name = "README.md")),
    )

    val readme = client.getReadme("octocat", "hello-world", "main").expectSuccess()

    assertNotNull(readme)
    assertEquals(".github/README.md", readme!!.path)
    assertEquals("# Docs README", readme.markdown)
    assertEquals("/repos/octocat/hello-world/contents", takeRequest().requestUrl!!.encodedPath)
    val fallback = takeRequest()
    assertEquals("/repos/octocat/hello-world/readme", fallback.requestUrl!!.encodedPath)
    assertEquals("main", fallback.requestUrl!!.queryParameter("ref"))
    assertEquals("Bearer $TEST_TOKEN", fallback.getHeader("Authorization"))
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }

  @Test
  fun getReadme_rootContents404FallsBackToLegacyReadme(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"Not Found"}""", code = 404))
    server.enqueue(jsonResponse(readmeContentJson("# Fallback", path = "README.md")))

    val readme = client.getReadme("octocat", "hello-world", "main").expectSuccess()

    assertNotNull(readme)
    assertEquals("# Fallback", readme!!.markdown)
    assertEquals("/repos/octocat/hello-world/contents", takeRequest().requestUrl!!.encodedPath)
    assertEquals("/repos/octocat/hello-world/readme", takeRequest().requestUrl!!.encodedPath)
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }

  @Test
  fun getReadme_selectedFile404FallsBackToLegacyReadme(): Unit = runBlocking {
    server.enqueue(jsonResponse(contentsJson(files = listOf("README.zh-CN.md"))))
    server.enqueue(jsonResponse("""{"message":"Not Found"}""", code = 404))
    server.enqueue(jsonResponse(readmeContentJson("# 回退", path = "README.md")))

    val readme = client.getReadme("octocat", "hello-world", "main").expectSuccess()

    assertNotNull(readme)
    assertEquals("# 回退", readme!!.markdown)
    assertEquals("/repos/octocat/hello-world/contents", takeRequest().requestUrl!!.encodedPath)
    assertEquals(
      "/repos/octocat/hello-world/contents/README.zh-CN.md",
      takeRequest().requestUrl!!.encodedPath,
    )
    assertEquals("/repos/octocat/hello-world/readme", takeRequest().requestUrl!!.encodedPath)
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }

  @Test
  fun getReadmeMeta_usesSelectedRootFileShaWithSingleRequest(): Unit = runBlocking {
    val defaultSha = "a".repeat(40)
    val chineseSha = "b".repeat(40)
    server.enqueue(
      jsonResponse(
        """[{"name":"README.md","path":"README.md","type":"file","sha":"$defaultSha"},{"name":"README.zh-CN.md","path":"README.zh-CN.md","type":"file","sha":"$chineseSha"}]""",
      ),
    )

    val sha = client.getReadmeMeta("octocat", "hello-world", "main").expectSuccess()

    assertEquals(chineseSha, sha)
    val request = takeRequest()
    assertEquals("/repos/octocat/hello-world/contents", request.requestUrl!!.encodedPath)
    assertEquals("main", request.requestUrl!!.queryParameter("ref"))
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
    assertEquals(1, server.requestCount)
  }

  @Test
  fun getReadmeMeta_fallsBackToLegacyReadmeShaOrNoReadme(): Unit = runBlocking {
    val sha = "c".repeat(40)
    server.enqueue(jsonResponse(contentsJson(directories = listOf(".github", "docs"))))
    server.enqueue(jsonResponse("""{"name":"README.md","path":".github/README.md","type":"file","sha":"$sha"}"""))
    assertEquals(sha, client.getReadmeMeta("octocat", "hello-world", "main").expectSuccess())
    assertEquals("/repos/octocat/hello-world/contents", takeRequest().requestUrl!!.encodedPath)
    assertEquals("/repos/octocat/hello-world/readme", takeRequest().requestUrl!!.encodedPath)

    server.enqueue(jsonResponse("""{"message":"Not Found"}""", code = 404))
    server.enqueue(jsonResponse("""{"message":"Not Found"}""", code = 404))
    assertNull(client.getReadmeMeta("octocat", "no-readme", "main").expectSuccess())
    assertEquals("/repos/octocat/no-readme/contents", takeRequest().requestUrl!!.encodedPath)
    assertEquals("/repos/octocat/no-readme/readme", takeRequest().requestUrl!!.encodedPath)
  }

  @Test
  fun getReadmeMeta_fetchesSelectedFileOnlyWhenRootShaIsMissing(): Unit = runBlocking {
    val sha = "d".repeat(40)
    server.enqueue(
      jsonResponse("""[{"name":"README.md","path":"README.md","type":"file"}]"""),
    )
    server.enqueue(jsonResponse("""{"name":"README.md","type":"file","sha":"$sha"}"""))

    assertEquals(sha, client.getReadmeMeta("octocat", "hello-world", "main").expectSuccess())
    assertEquals("/repos/octocat/hello-world/contents", takeRequest().requestUrl!!.encodedPath)
    assertEquals(
      "/repos/octocat/hello-world/contents/README.md",
      takeRequest().requestUrl!!.encodedPath,
    )
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }

  @Test
  fun getReadmeMeta_doesNotSwallowErrorsOrInvalidSha(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"Forbidden"}""", code = 403))
    assertTrue(client.getReadmeMeta("octocat", "hello-world", "main").expectFailure() is AppError)
    takeRequest()

    server.enqueue(jsonResponse("""[{"name":"README.md","type":"file","sha":"too-short"}]"""))
    assertEquals(
      AppError.Validation("README 校验值无效"),
      client.getReadmeMeta("octocat", "hello-world", "main").expectFailure(),
    )
    takeRequest()

    server.enqueue(jsonResponse(contentsJson(directories = listOf("docs"))))
    server.enqueue(jsonResponse("""{"message":"Server Error"}""", code = 500))
    assertTrue(client.getReadmeMeta("octocat", "hello-world", "main").expectFailure() is AppError.Http)
    takeRequest()
    takeRequest()
  }

  @Test
  fun getReadme_404ReturnsSuccessNullAndIsNotFailure(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"Not Found"}""", code = 404))
    server.enqueue(jsonResponse("""{"message":"Not Found"}""", code = 404))

    val result = client.getReadme("octocat", "no-readme", "main")

    assertTrue(result is com.gitnote.app.core.common.AppResult.Success)
    assertNull(result.expectSuccess())
    assertEquals("/repos/octocat/no-readme/contents", takeRequest().requestUrl!!.encodedPath)
    assertEquals("/repos/octocat/no-readme/readme", takeRequest().requestUrl!!.encodedPath)
  }

  @Test
  fun getReadme_rejectsNonBase64EncodingInvalidBase64AndInvalidJson(): Unit = runBlocking {
    val sha = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678"
    server.enqueue(jsonResponse(contentsJson(files = listOf("README.md"))))
    server.enqueue(
      jsonResponse("""{"encoding":"none","content":"","sha":"$sha","path":"README.md"}"""),
    )
    val encodingError = client.getReadme("octocat", "hello-world", "main").expectFailure()
    assertTrue(encodingError is AppError.Validation)
    takeRequest()
    takeRequest()

    server.enqueue(jsonResponse(contentsJson(files = listOf("README.md"))))
    server.enqueue(
      jsonResponse("""{"encoding":"base64","content":"%%%%not-base64%%%%","sha":"$sha","path":"README.md"}"""),
    )
    val decodeError = client.getReadme("octocat", "hello-world", "main").expectFailure()
    assertTrue(decodeError is AppError.Validation)
    takeRequest()
    takeRequest()

    server.enqueue(jsonResponse(contentsJson(files = listOf("README.md"))))
    server.enqueue(jsonResponse("{\"encoding\":\"base64\",\"content\":\"!!!!\",\"sha\":\"$sha\""))
    val parseError = client.getReadme("octocat", "hello-world", "main").expectFailure()
    assertEquals(AppError.Validation("响应解析失败"), parseError)
    takeRequest()
    takeRequest()
  }

  @Test
  fun getReadme_invalidRootContentsJsonFailsWithoutLegacyFallback(): Unit = runBlocking {
    server.enqueue(jsonResponse("{\"not\":\"an array\""))

    val error = client.getReadme("octocat", "hello-world", "main").expectFailure()

    assertEquals(AppError.Validation("响应解析失败"), error)
    assertEquals("/repos/octocat/hello-world/contents", takeRequest().requestUrl!!.encodedPath)
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }

  @Test
  fun getReadme_errorsAreNotSwallowedOrTurnedIntoNoReadme(): Unit = runBlocking {
    // 根目录 contents 404 之外的非 2xx 直接 Failure，不回退。
    server.enqueue(jsonResponse("""{"message":"Bad credentials"}""", code = 401))
    assertEquals(
      AppError.Unauthorized,
      client.getReadme("octocat", "hello-world", "main").expectFailure(),
    )
    takeRequest()

    server.enqueue(
      jsonResponse(
        """{"message":"API rate limit exceeded"}""",
        code = 403,
        headers = mapOf("X-RateLimit-Remaining" to "0"),
      ),
    )
    val rateLimited = client.getReadme("octocat", "hello-world", "main").expectFailure()
    assertTrue(rateLimited is AppError.RateLimited)
    takeRequest()

    server.enqueue(jsonResponse("""{"message":"Server Error"}""", code = 500))
    assertEquals(
      AppError.Http(500, "Server Error"),
      client.getReadme("octocat", "hello-world", "main").expectFailure(),
    )
    takeRequest()
    assertEquals(3, server.requestCount)

    // 选中文件内容请求的错误也不回退、不吞掉。
    server.enqueue(jsonResponse(contentsJson(files = listOf("README.md"))))
    server.enqueue(jsonResponse("""{"message":"Server Error"}""", code = 500))
    assertEquals(
      AppError.Http(500, "Server Error"),
      client.getReadme("octocat", "hello-world", "main").expectFailure(),
    )
    takeRequest()
    takeRequest()
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))

    // 旧 /readme 的非 404 错误仍返回 Failure。
    server.enqueue(jsonResponse(contentsJson()))
    server.enqueue(jsonResponse("""{"message":"Forbidden"}""", code = 403))
    val forbidden = client.getReadme("octocat", "hello-world", "main").expectFailure()
    assertEquals(AppError.Http(403, "Forbidden"), forbidden)
    takeRequest()
    takeRequest()
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }

  // ---------------------------------------------------------------------------
  // Latest commit
  // ---------------------------------------------------------------------------

  @Test
  fun getLatestCommit_mapsShaAndCommittedAtWithAuthorFallback(): Unit = runBlocking {
    val sha = "0123456789abcdef0123456789abcdef01234567"
    server.enqueue(
      jsonResponse(
        """{"sha":"$sha","commit":{"author":{"date":"2023-01-01T00:00:00Z"},"committer":{"date":"2023-01-02T03:04:05Z"},"message":"commit msg"}}""",
      ),
    )

    val commit = client.getLatestCommit("octocat", "hello-world", "main").expectSuccess()

    assertNotNull(commit)
    assertEquals(sha, commit!!.sha)
    assertEquals(Instant.parse("2023-01-02T03:04:05Z").toEpochMilli(), commit.committedAt)
    val request = takeRequest()
    assertEquals("/repos/octocat/hello-world/commits/main", request.requestUrl!!.encodedPath)
    assertEquals("Bearer $TEST_TOKEN", request.getHeader("Authorization"))

    // committer.date 缺失时回退 author.date
    server.enqueue(
      jsonResponse(
        """{"sha":"$sha","commit":{"author":{"date":"2023-01-01T00:00:00Z"},"committer":{},"message":"commit msg"}}""",
      ),
    )
    val fallback = client.getLatestCommit("octocat", "hello-world", "main").expectSuccess()
    assertEquals(Instant.parse("2023-01-01T00:00:00Z").toEpochMilli(), fallback!!.committedAt)
    takeRequest()
  }

  @Test
  fun getLatestCommit_supportsBranchNamesContainingSlash(): Unit = runBlocking {
    val sha = "0123456789abcdef0123456789abcdef01234567"
    server.enqueue(
      jsonResponse(
        """{"sha":"$sha","commit":{"author":{"date":"2023-01-01T00:00:00Z"},"committer":{"date":"2023-01-02T03:04:05Z"}}}""",
      ),
    )

    val commit = client.getLatestCommit("octocat", "hello-world", "feature/x").expectSuccess()

    assertNotNull(commit)
    val request = takeRequest()
    assertEquals("commits", request.requestUrl!!.pathSegments[3])
    assertEquals("feature/x", request.requestUrl!!.pathSegments.last())
  }

  @Test
  fun getLatestCommit_404And409ReturnSuccessNullOtherwiseErrors(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"No commit found for SHA: nope"}""", code = 404))
    assertNull(client.getLatestCommit("octocat", "hello-world", "nope").expectSuccess())
    takeRequest()

    server.enqueue(jsonResponse("""{"message":"Git Repository is empty."}""", code = 409))
    assertNull(client.getLatestCommit("octocat", "empty-repo", "main").expectSuccess())
    takeRequest()

    server.enqueue(jsonResponse("""{"message":"Server Error"}""", code = 500))
    val error = client.getLatestCommit("octocat", "hello-world", "main").expectFailure()
    assertEquals(AppError.Http(500, "Server Error"), error)
    takeRequest()
  }

  @Test
  fun getLatestCommit_invalidPayloadFailsValidation(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"sha":"","commit":{}}"""))
    assertEquals(
      AppError.Validation("响应解析失败"),
      client.getLatestCommit("octocat", "hello-world", "main").expectFailure(),
    )
    takeRequest()
  }

  // ---------------------------------------------------------------------------
  // Authenticated user / account
  // ---------------------------------------------------------------------------

  @Test
  fun getAuthenticatedUser_tokenOverrideWinsAndNullUsesProvider(): Unit = runBlocking {
    server.enqueue(jsonResponse(userJson(id = 77, login = "me", name = "Me")))
    val viaOverride = client.getAuthenticatedUser("override-token-1").expectSuccess()
    assertEquals("me", viaOverride.login)
    assertEquals("Me", viaOverride.displayName)
    assertEquals(0, tokenCalls.get())
    val firstRequest = takeRequest()
    assertEquals("/user", firstRequest.requestUrl!!.encodedPath)
    assertEquals("Bearer override-token-1", firstRequest.getHeader("Authorization"))

    server.enqueue(jsonResponse(userJson(id = 77, login = "me")))
    val viaProvider = client.getAuthenticatedUser().expectSuccess()
    assertEquals("me", viaProvider.login)
    assertEquals(1, tokenCalls.get())
    val secondRequest = takeRequest()
    assertEquals("/user", secondRequest.requestUrl!!.encodedPath)
    assertEquals("Bearer $TEST_TOKEN", secondRequest.getHeader("Authorization"))
  }

  @Test
  fun getAuthenticatedAccount_mapsHeaderScopesAndTimestamps(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        userJson(id = 99, login = "octocat", name = "The Octocat", publicRepos = 8),
        headers = mapOf("X-OAuth-Scopes" to "public_repo, read:user"),
      ),
    )

    val account = client.getAuthenticatedAccount(tokenOverride = "gho_override_token").expectSuccess()

    assertEquals(99L, account.githubUserId)
    assertEquals("octocat", account.login)
    assertEquals("The Octocat", account.displayName)
    assertEquals("https://avatars.githubusercontent.com/u/42?v=4", account.avatarUrl)
    assertEquals("public_repo, read:user", account.scopes)
    assertEquals(TEST_NOW, account.authenticatedAt)
    assertEquals(TEST_NOW, account.lastCheckedAt)
    assertNull(account.starListSyncedAt)
    val request = takeRequest()
    assertEquals("/user", request.requestUrl!!.encodedPath)
    assertEquals("Bearer gho_override_token", request.getHeader("Authorization"))

    // 无 override 且无响应头 scopes → 空字符串
    server.enqueue(jsonResponse(userJson(id = 99, login = "octocat")))
    val noScopes = client.getAuthenticatedAccount().expectSuccess()
    assertEquals("", noScopes.scopes)
    assertEquals("Bearer $TEST_TOKEN", takeRequest().getHeader("Authorization"))
  }

  @Test
  fun getAuthenticatedAccount_scopesOverrideWinsAnd401MapsUnauthorized(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(userJson(id = 99, login = "octocat"), headers = mapOf("X-OAuth-Scopes" to "read:user")),
    )
    val account = client.getAuthenticatedAccount(
      tokenOverride = "gho_override_token",
      scopesOverride = "public_repo",
    ).expectSuccess()
    assertEquals("public_repo", account.scopes)
    assertEquals("Bearer gho_override_token", takeRequest().getHeader("Authorization"))

    server.enqueue(jsonResponse("""{"message":"Bad credentials"}""", code = 401))
    val error = client.getAuthenticatedAccount(tokenOverride = "gho_bad_token").expectFailure()
    assertEquals(AppError.Unauthorized, error)
    assertFalse(error.toString().contains("gho_bad_token"))
    takeRequest()
  }

  @Test
  fun authenticatedEndpoints_withoutTokenReturnUnauthorizedWithoutHttpRequest(): Unit = runBlocking {
    val anonymous = anonymousClient()

    assertEquals(AppError.Unauthorized, anonymous.getAuthenticatedUser().expectFailure())
    assertEquals(AppError.Unauthorized, anonymous.getAuthenticatedAccount().expectFailure())
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun invalidInputsFailValidationWithoutHttpRequest(): Unit = runBlocking {
    assertEquals(AppError.Validation("用户名为空"), client.getUser("  ").expectFailure())
    assertEquals(AppError.Validation("仓库参数无效"), client.getRepo("octocat/x", "hello").expectFailure())
    assertEquals(AppError.Validation("仓库参数无效"), client.getRepo("octocat", "").expectFailure())
    assertEquals(AppError.Validation("仓库 ID 无效"), client.getRepoById(0).expectFailure())
    assertEquals(AppError.Validation("分支不能为空"), client.getReadme("octocat", "hello", " ").expectFailure())
    assertEquals(AppError.Validation("分支不能为空"), client.getLatestCommit("octocat", "hello", "").expectFailure())
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun invalidBaseUrlFailsValidationWithoutHttpRequest(): Unit = runBlocking {
    val bad = GitHubClient(httpClient = http, baseUrl = "not a url", timeProvider = fixedTimeProvider())
    val error = bad.getRepo("octocat", "hello-world").expectFailure()
    assertTrue(error is AppError.Validation)
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }
}
