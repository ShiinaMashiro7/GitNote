package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.HotPeriod
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GitHubClientTrendingTest {
  private lateinit var server: MockWebServer
  private lateinit var client: GitHubClient
  private val tokenCalls = AtomicInteger(0)

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    client =
      GitHubClient(
        httpClient = testHttpClient(),
        baseUrl = server.baseUrl(),
        tokenProvider = TokenProvider {
          tokenCalls.incrementAndGet()
          "ghp_trending_test_token_should_not_be_sent"
        },
        timeProvider = fixedTimeProvider(),
        webBaseUrl = server.baseUrl(),
      )
  }

  @After
  fun tearDown() {
    server.shutdown()
  }

  private fun htmlResponse(html: String, code: Int = 200): MockResponse =
    MockResponse().setResponseCode(code).setHeader("Content-Type", "text/html; charset=utf-8").setBody(html)

  private val sampleHtml =
    """
    <article class="Box-row">
      <h2><a href="/octocat/hello-world">octocat / hello-world</a></h2>
      <p class="col-9 color-fg-muted my-1 tmp-pr-4">My &amp; first &lt;repo&gt;</p>
      <span itemprop="programmingLanguage">Kotlin</span>
      <a href="/octocat/hello-world/stargazers">12,345</a>
      <a href="/octocat/hello-world/forks">67</a>
      <span data-hydro-click="{&quot;repository_id&quot;:42}">1,234 stars today</span>
    </article>
    """.trimIndent()

  @Test
  fun getTrending_daily_parsesPage_andSendsHtmlRequestWithoutApiAuthOrToken() = runBlocking {
    server.enqueue(htmlResponse(sampleHtml))

    val repos = client.getTrending(HotPeriod.TODAY).expectSuccess()

    assertEquals(1, repos.size)
    val repo = repos.single()
    assertEquals(42L, repo.id)
    assertEquals("octocat/hello-world", repo.fullName)
    assertEquals("My & first <repo>", repo.description)
    assertEquals("Kotlin", repo.language)
    assertEquals(12_345L, repo.stars)
    assertEquals(67L, repo.forks)
    assertEquals(1_234L, repo.starsInPeriod)

    val request = server.takeRequest(1, TimeUnit.SECONDS)!!
    assertEquals("GET", request.method)
    assertEquals("/trending?since=daily", request.path)
    assertTrue(request.getHeader("Accept").orEmpty().startsWith("text/html"))
    assertEquals("GitNote-Android", request.getHeader("User-Agent"))
    // 抓网页不走 API：不带 API 版本头，也不读取/发送 GitHub token。
    assertNull(request.getHeader("Authorization"))
    assertNull(request.getHeader("X-GitHub-Api-Version"))
    assertEquals(0, tokenCalls.get())
  }

  @Test
  fun getTrending_mapsWeekAndMonthToSinceQuery() = runBlocking {
    server.enqueue(htmlResponse(sampleHtml))
    server.enqueue(htmlResponse(sampleHtml))

    assertEquals(1, client.getTrending(HotPeriod.WEEK).expectSuccess().size)
    assertEquals(1, client.getTrending(HotPeriod.MONTH).expectSuccess().size)

    assertEquals("/trending?since=weekly", server.takeRequest(1, TimeUnit.SECONDS)!!.path)
    assertEquals("/trending?since=monthly", server.takeRequest(1, TimeUnit.SECONDS)!!.path)
  }

  @Test
  fun getTrending_all_returnsValidationWithoutRequest() = runBlocking {
    val result = client.getTrending(HotPeriod.ALL)

    assertTrue(result is AppResult.Failure && result.error is AppError.Validation)
    assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS))
  }

  @Test
  fun getTrending_non2xxAndUnparseableHtml_returnFailure() = runBlocking {
    server.enqueue(htmlResponse("<html>not found</html>", code = 404))
    assertEquals(AppError.NotFound, client.getTrending(HotPeriod.TODAY).expectFailure())

    server.enqueue(htmlResponse("<html><body>layout changed</body></html>"))
    val parsed = client.getTrending(HotPeriod.TODAY).expectFailure()
    assertTrue(parsed is AppError.Validation)
  }
}
