package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.SearchSort
import java.time.Instant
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

class GitHubClientSearchTest {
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

  @Test
  fun searchRepos_mapsRepositoryFieldsAndSendsExpectedRequest() = runBlocking {
    val body = """
      {
        "total_count": 42,
        "incomplete_results": false,
        "items": [
          ${repoJson()},
          ${repoJson(id = 102, owner = "gitnote", name = "second", stars = 9, forks = 2)}
        ]
      }
    """.trimIndent()
    val link = "<${server.url("/search/repositories?page=3")}>; rel=\"next\", " +
      "<${server.url("/search/repositories?page=5")}>; rel=\"last\""
    server.enqueue(jsonResponse(body, headers = mapOf("Link" to link)))

    val page = client.searchRepos("kotlin android", SearchSort.STARS, page = 2).expectSuccess()

    assertEquals(2, page.repos.size)
    assertTrue(page.hasMore)
    assertEquals(42, page.totalCount)
    assertFalse(page.incompleteResults)

    val first = page.repos.first()
    assertEquals(101L, first.id)
    assertEquals("octocat/hello-world", first.fullName)
    assertEquals("octocat", first.ownerLogin)
    assertEquals("hello-world", first.name)
    assertEquals("示例仓库 desc", first.description)
    assertEquals("Kotlin", first.language)
    assertEquals(1234L, first.stars)
    assertEquals(56L, first.forks)
    assertEquals(listOf("android", "github"), first.topics)
    assertEquals("main", first.defaultBranch)
    assertEquals("https://github.com/octocat/hello-world", first.htmlUrl)
    assertEquals("MIT", first.licenseSpdx)
    assertTrue(first.isArchived)
    assertNull(first.coverUrl)
    assertEquals(Instant.parse("2023-11-14T22:13:20Z").toEpochMilli(), first.pushedAt)
    assertEquals(Instant.parse("2020-01-02T03:04:05Z").toEpochMilli(), first.createdAt)
    assertEquals(Instant.parse("2023-11-14T22:13:20Z").toEpochMilli(), first.updatedAt)
    assertEquals(TEST_NOW, first.fetchedAt)
    assertNull(first.etag)
    assertEquals("gitnote/second", page.repos[1].fullName)

    val request = server.takeRequest(2, TimeUnit.SECONDS)
    assertNotNull(request)
    val url = request!!.requestUrl!!
    assertEquals("GET", request.method)
    assertEquals("/search/repositories", url.encodedPath)
    assertEquals("kotlin android", url.queryParameter("q"))
    assertEquals("stars", url.queryParameter("sort"))
    assertEquals("desc", url.queryParameter("order"))
    assertEquals("2", url.queryParameter("page"))
    assertEquals("24", url.queryParameter("per_page"))
    assertEquals(GitHubClient.ACCEPT_HEADER, request.getHeader("Accept"))
    assertEquals(GitHubClient.API_VERSION, request.getHeader("X-GitHub-Api-Version"))
    assertEquals(GitHubClient.USER_AGENT, request.getHeader("User-Agent"))
    assertEquals("Bearer $TEST_TOKEN", request.getHeader("Authorization"))
    assertNull(request.getHeader("If-None-Match"))
    assertEquals(1, tokenCalls.get())
  }

  @Test
  fun searchRepos_bestMatchOmitsSortAndHandlesEmptyResult() = runBlocking {
    server.enqueue(jsonResponse("""{"total_count":0,"incomplete_results":false,"items":[]}"""))

    val page = client.searchRepos("no-such-repo-xyz", SearchSort.BEST_MATCH, page = 1).expectSuccess()

    assertTrue(page.repos.isEmpty())
    assertFalse(page.hasMore)
    assertEquals(0, page.totalCount)
    assertFalse(page.incompleteResults)

    val url = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
    assertEquals("/search/repositories", url.encodedPath)
    assertEquals("no-such-repo-xyz", url.queryParameter("q"))
    assertNull(url.queryParameter("sort"))
    assertNull(url.queryParameter("order"))
    assertEquals("1", url.queryParameter("page"))
    assertEquals("24", url.queryParameter("per_page"))
  }

  @Test
  fun searchRepos_incompleteResultsIsExposedAndUpdatedSortIsSent() = runBlocking {
    val body = """{"total_count":3,"incomplete_results":true,"items":[${repoJson()}]}"""
    val link = "<${server.url("/search/repositories?page=2")}>; rel=\"next\""
    server.enqueue(jsonResponse(body, headers = mapOf("Link" to link)))

    val page = client.searchRepos("topic:android", SearchSort.UPDATED, page = 1, perPage = 10)
      .expectSuccess()

    assertTrue(page.incompleteResults)
    assertTrue(page.hasMore) // Link rel=next 优先于 items.size(1) < perPage(10)
    assertEquals(3, page.totalCount)
    assertEquals(1, page.repos.size)

    val url = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
    assertEquals("updated", url.queryParameter("sort"))
    assertEquals("desc", url.queryParameter("order"))
    assertEquals("10", url.queryParameter("per_page"))
    assertEquals("1", url.queryParameter("page"))
  }

  @Test
  fun searchRepos_paginationFallsBackToItemCountWithoutLinkHeader() = runBlocking {
    // 无 Link 头：返回条数 >= perPage 视为可能还有下一页
    server.enqueue(jsonResponse("""{"total_count":30,"incomplete_results":false,"items":${repoItemsJson(24)}}"""))
    val fullPage = client.searchRepos("kotlin", SearchSort.BEST_MATCH, page = 1).expectSuccess()
    assertEquals(24, fullPage.repos.size)
    assertTrue(fullPage.hasMore)

    // 无 Link 头：返回条数 < perPage 视为最后一页
    server.enqueue(jsonResponse("""{"total_count":30,"incomplete_results":false,"items":${repoItemsJson(6)}}"""))
    val lastPage = client.searchRepos("kotlin", SearchSort.BEST_MATCH, page = 2).expectSuccess()
    assertEquals(6, lastPage.repos.size)
    assertFalse(lastPage.hasMore)

    assertEquals("/search/repositories", server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath)
    assertEquals("/search/repositories", server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath)
  }

  @Test
  fun searchRepos_linkHeaderWithoutNextMeansLastPage() = runBlocking {
    // 24 条整页但 Link 只有 prev/first：以 Link 为准，没有下一页
    val link = "<${server.url("/search/repositories?page=1")}>; rel=\"prev\", " +
      "<${server.url("/search/repositories?page=1")}>; rel=\"first\""
    server.enqueue(
      jsonResponse(
        """{"total_count":24,"incomplete_results":false,"items":${repoItemsJson(24)}}""",
        headers = mapOf("Link" to link),
      ),
    )
    val page = client.searchRepos("kotlin", SearchSort.BEST_MATCH, page = 2).expectSuccess()
    assertEquals(24, page.repos.size)
    assertFalse(page.hasMore)
  }

  @Test
  fun searchRepos_encodesQueryAndHonorsCustomPerPage() = runBlocking {
    server.enqueue(
      jsonResponse(
        """{"total_count":70,"incomplete_results":false,"items":${repoItemsJson(5)}}""",
        headers = mapOf("Link" to "<${server.url("/search/repositories?page=2")}>; rel=\"next\""),
      ),
    )

    val page = client.searchRepos("AI 工具 中文", SearchSort.STARS, page = 1, perPage = 30)
      .expectSuccess()

    assertEquals(5, page.repos.size)
    assertTrue(page.hasMore)
    val url = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
    assertEquals("AI 工具 中文", url.queryParameter("q"))
    assertEquals("30", url.queryParameter("per_page"))
  }

  @Test
  fun searchUsers_mapsUsersAndSendsExpectedRequest() = runBlocking {
    val body = """
      {
        "total_count": 2,
        "incomplete_results": false,
        "items": [
          {"login":"alice","id":11,"avatar_url":"https://avatars.githubusercontent.com/u/11?v=4","html_url":"https://github.com/alice"},
          {"login":"bob","id":12}
        ]
      }
    """.trimIndent()
    server.enqueue(jsonResponse(body))

    val users = client.searchUsers("octo", page = 2, perPage = 10).expectSuccess()

    assertEquals(listOf("alice", "bob"), users.map { it.login })
    val alice = users.first()
    assertEquals("https://avatars.githubusercontent.com/u/11?v=4", alice.avatarUrl)
    assertEquals("https://github.com/alice", alice.htmlUrl)
    assertNull(alice.displayName)
    assertNull(alice.bio)
    assertNull(alice.publicRepos)

    val url = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
    assertEquals("/search/users", url.encodedPath)
    assertEquals("octo", url.queryParameter("q"))
    assertEquals("2", url.queryParameter("page"))
    assertEquals("10", url.queryParameter("per_page"))
  }

  @Test
  fun searchUsers_usesDefaultPaging() = runBlocking {
    server.enqueue(jsonResponse("""{"total_count":0,"incomplete_results":false,"items":[]}"""))
    val users = client.searchUsers("nobody").expectSuccess()
    assertTrue(users.isEmpty())
    val url = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
    assertEquals("1", url.queryParameter("page"))
    assertEquals("20", url.queryParameter("per_page"))
  }

  @Test
  fun getUserRepos_mapsArrayAndSendsSortAndPaging() = runBlocking {
    val items = "[${repoJson()}, ${repoJson(id = 202, owner = "octocat", name = "second")}]"
    server.enqueue(
      jsonResponse(
        items,
        headers = mapOf("Link" to "<${server.url("/users/octocat/repos?page=2")}>; rel=\"next\""),
      ),
    )

    val page = client.getUserRepos("octocat", AuthorRepoSort.UPDATED, page = 1).expectSuccess()

    assertEquals(2, page.repos.size)
    assertTrue(page.hasMore)
    assertNull(page.totalCount)
    assertFalse(page.incompleteResults)
    assertEquals("octocat/second", page.repos[1].fullName)
    assertEquals(TEST_NOW, page.repos[0].fetchedAt)
    assertNull(page.repos[0].etag)

    val url = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
    assertEquals("/users/octocat/repos", url.encodedPath)
    assertEquals("updated", url.queryParameter("sort"))
    assertEquals("desc", url.queryParameter("direction"))
    assertEquals("1", url.queryParameter("page"))
    assertEquals("24", url.queryParameter("per_page"))
  }

  @Test
  fun getUserRepos_allOmitsSortAndFallsBackToItemCount() = runBlocking {
    server.enqueue(jsonResponse(repoItemsJson(24, owner = "octocat")))
    val full = client.getUserRepos("octocat", AuthorRepoSort.ALL, page = 1).expectSuccess()
    assertTrue(full.hasMore)

    server.enqueue(jsonResponse(repoItemsJson(2, owner = "octocat")))
    val last = client.getUserRepos("octocat", AuthorRepoSort.ALL, page = 2).expectSuccess()
    assertFalse(last.hasMore)

    val firstUrl = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
    assertEquals("/users/octocat/repos", firstUrl.encodedPath)
    assertNull(firstUrl.queryParameter("sort"))
    assertNull(firstUrl.queryParameter("direction"))
    assertEquals("1", firstUrl.queryParameter("page"))
    val secondUrl = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
    assertEquals("2", secondUrl.queryParameter("page"))
  }

  @Test
  fun getUserRepos_starsSortSendsStarsParameter() = runBlocking {
    server.enqueue(jsonResponse("[${repoJson()}]"))
    val page = client.getUserRepos("octocat", AuthorRepoSort.STARS, page = 1).expectSuccess()
    assertEquals(1, page.repos.size)
    assertFalse(page.hasMore)
    val url = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
    assertEquals("stars", url.queryParameter("sort"))
    assertEquals("desc", url.queryParameter("direction"))
  }

  @Test
  fun getUserRepos_mapsMissingOwnerDefaultBranchAndLicenseFromFullName() = runBlocking {
    val body = """
      [
        {
          "id": 7,
          "full_name": "octo/demo",
          "name": "demo",
          "stargazers_count": 9,
          "forks_count": 1,
          "topics": [],
          "is_archived": false
        }
      ]
    """.trimIndent()
    server.enqueue(jsonResponse(body))

    val page = client.getUserRepos("octo", AuthorRepoSort.ALL, page = 1).expectSuccess()
    val repo = page.repos.single()
    assertEquals(7L, repo.id)
    assertEquals("octo/demo", repo.fullName)
    assertEquals("octo", repo.ownerLogin)
    assertEquals("demo", repo.name)
    assertEquals(9L, repo.stars)
    assertEquals(1L, repo.forks)
    assertTrue(repo.topics.isEmpty())
    assertEquals("main", repo.defaultBranch)
    assertEquals("https://github.com/octo/demo", repo.htmlUrl)
    assertNull(repo.licenseSpdx)
    assertFalse(repo.isArchived)
    assertNull(repo.coverUrl)
    assertNull(repo.pushedAt)
    assertNull(repo.createdAt)
    assertNull(repo.updatedAt)
    assertEquals(TEST_NOW, repo.fetchedAt)
  }
}
