package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GitHubClientStarTest {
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

  @Test
  fun getStarStatus_204IsTrue404IsFalseAndUsesAuthenticatedGet(): Unit = runBlocking {
    server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(204))

    val starred = client.getStarStatus("octocat", "hello-world").expectSuccess()

    assertTrue(starred)
    val first = takeRequest()
    assertEquals("GET", first.method)
    assertEquals("/user/starred/octocat/hello-world", first.requestUrl!!.encodedPath)
    assertEquals("Bearer $TEST_TOKEN", first.getHeader("Authorization"))
    assertEquals(GitHubClient.ACCEPT_HEADER, first.getHeader("Accept"))
    assertEquals(GitHubClient.API_VERSION, first.getHeader("X-GitHub-Api-Version"))
    assertEquals(GitHubClient.USER_AGENT, first.getHeader("User-Agent"))

    server.enqueue(jsonResponse("""{"message":"Not Found"}""", code = 404))
    val notStarred = client.getStarStatus("octocat", "hello-world").expectSuccess()
    assertFalse(notStarred)
    assertEquals("GET", takeRequest().method)
  }

  @Test
  fun getStarStatus_401MapsUnauthorized(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"Bad credentials"}""", code = 401))

    val error = client.getStarStatus("octocat", "hello-world").expectFailure()

    assertEquals(AppError.Unauthorized, error)
    assertFalse(error.toString().contains(TEST_TOKEN))
    assertEquals("Bearer $TEST_TOKEN", takeRequest().getHeader("Authorization"))
  }

  @Test
  fun putStar_204IsSuccessAndUsesPutWithEmptyBody(): Unit = runBlocking {
    server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(204))

    val result = client.putStar("octocat", "hello-world")

    assertEquals(result, com.gitnote.app.core.common.AppResult.Success(Unit))
    val request = takeRequest()
    assertEquals("PUT", request.method)
    assertEquals("/user/starred/octocat/hello-world", request.requestUrl!!.encodedPath)
    assertEquals("Bearer $TEST_TOKEN", request.getHeader("Authorization"))
    assertEquals(GitHubClient.ACCEPT_HEADER, request.getHeader("Accept"))
    assertEquals(0L, request.bodySize)
  }

  @Test
  fun deleteStar_204IsSuccessAndUsesDelete(): Unit = runBlocking {
    server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(204))

    val result = client.deleteStar("octocat", "hello-world")

    assertEquals(result, com.gitnote.app.core.common.AppResult.Success(Unit))
    val request = takeRequest()
    assertEquals("DELETE", request.method)
    assertEquals("/user/starred/octocat/hello-world", request.requestUrl!!.encodedPath)
    assertEquals("Bearer $TEST_TOKEN", request.getHeader("Authorization"))
    assertEquals(GitHubClient.ACCEPT_HEADER, request.getHeader("Accept"))
  }

  @Test
  fun starWrites_mapFailuresAndNeverReportSuccess(): Unit = runBlocking {
    server.enqueue(
      jsonResponse("""{"message":"Resource not accessible by integration"}""", code = 403),
    )
    assertEquals(
      AppError.Http(403, "Resource not accessible by integration"),
      client.putStar("octocat", "hello-world").expectFailure(),
    )
    assertEquals("PUT", takeRequest().method)

    server.enqueue(jsonResponse("""{"message":"Bad credentials"}""", code = 401))
    assertEquals(
      AppError.Unauthorized,
      client.deleteStar("octocat", "hello-world").expectFailure(),
    )
    assertEquals("DELETE", takeRequest().method)

    server.enqueue(jsonResponse("""{"message":"Server Error"}""", code = 500))
    assertEquals(
      AppError.Http(500, "Server Error"),
      client.putStar("octocat", "hello-world").expectFailure(),
    )
    assertEquals("PUT", takeRequest().method)
  }

  @Test
  fun listStarred_paginatesWithDefaultPerPage100AndMapsRepos(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        repoItemsJson(100, owner = "octocat", startId = 5000L),
        headers = mapOf(
          "Link" to "<${server.url("/user/starred?page=2&per_page=100")}>; rel=\"next\", " +
            "<${server.url("/user/starred?page=4&per_page=100")}>; rel=\"last\"",
        ),
      ),
    )

    val firstPage = client.listStarred(page = 1).expectSuccess()

    assertEquals(100, firstPage.repos.size)
    assertTrue(firstPage.hasMore)
    assertNull(firstPage.totalCount)
    assertFalse(firstPage.incompleteResults)
    val firstRepo = firstPage.repos.first()
    assertEquals(5000L, firstRepo.id)
    assertEquals("octocat/repo-0", firstRepo.fullName)
    assertEquals(TEST_NOW, firstRepo.fetchedAt)
    assertNull(firstRepo.etag)

    val firstRequest = takeRequest()
    assertEquals("GET", firstRequest.method)
    assertEquals("/user/starred", firstRequest.requestUrl!!.encodedPath)
    assertEquals("1", firstRequest.requestUrl!!.queryParameter("page"))
    assertEquals("100", firstRequest.requestUrl!!.queryParameter("per_page"))
    assertEquals("Bearer $TEST_TOKEN", firstRequest.getHeader("Authorization"))

    // 最后一页：条数少于 100 且无 Link rel=next
    server.enqueue(jsonResponse(repoItemsJson(2, owner = "octocat", startId = 9000L)))
    val lastPage = client.listStarred(page = 2).expectSuccess()
    assertEquals(2, lastPage.repos.size)
    assertFalse(lastPage.hasMore)
    val lastRequest = takeRequest()
    assertEquals("2", lastRequest.requestUrl!!.queryParameter("page"))
    assertEquals("100", lastRequest.requestUrl!!.queryParameter("per_page"))
  }

  @Test
  fun listStarred_linkWithoutNextMeansLastPageEvenWithFullPage(): Unit = runBlocking {
    server.enqueue(
      jsonResponse(
        repoItemsJson(100, owner = "octocat"),
        headers = mapOf(
          "Link" to "<${server.url("/user/starred?page=1&per_page=100")}>; rel=\"prev\"",
        ),
      ),
    )

    val page = client.listStarred(page = 2).expectSuccess()

    assertEquals(100, page.repos.size)
    assertFalse(page.hasMore)
    takeRequest()
  }

  @Test
  fun listStarred_401MapsUnauthorized(): Unit = runBlocking {
    server.enqueue(jsonResponse("""{"message":"Requires authentication"}""", code = 401))
    assertEquals(AppError.Unauthorized, client.listStarred(page = 1).expectFailure())
    takeRequest()
  }

  @Test
  fun starEndpoints_withoutTokenReturnUnauthorizedWithoutHttpRequest(): Unit = runBlocking {
    val anonymous = anonymousClient()

    assertEquals(AppError.Unauthorized, anonymous.getStarStatus("octocat", "hello").expectFailure())
    assertEquals(AppError.Unauthorized, anonymous.putStar("octocat", "hello").expectFailure())
    assertEquals(AppError.Unauthorized, anonymous.deleteStar("octocat", "hello").expectFailure())
    assertEquals(AppError.Unauthorized, anonymous.listStarred(1).expectFailure())

    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun starEndpoints_validatePagingAndRepoTargetWithoutHttpRequest(): Unit = runBlocking {
    val pagingError = client.listStarred(page = 0).expectFailure()
    assertTrue(pagingError is AppError.Validation)
    val repoError = client.putStar("octocat", "bad/name").expectFailure()
    assertTrue(repoError is AppError.Validation)
    assertNotNull(client)
    assertNull(server.takeRequest(150, TimeUnit.MILLISECONDS))
  }
}
