package com.gitnote.app.feature.detail

import com.gitnote.app.core.common.ReadmeMedia
import com.gitnote.app.core.model.Readme
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.Repository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Detail 图片提取、README 过期判断、Star 状态机等纯函数单测。 */
class DetailLogicTest {

  private fun repo(
    id: Long = 1L,
    htmlUrl: String = "https://github.com/owner/repo",
    coverUrl: String? = null,
    name: String = "repo",
  ): Repository =
    Repository(
      id = id,
      fullName = "owner/$name",
      ownerLogin = "owner",
      name = name,
      description = "desc",
      language = "Kotlin",
      stars = 10L,
      forks = 2L,
      topics = emptyList(),
      defaultBranch = "main",
      htmlUrl = htmlUrl,
      licenseSpdx = null,
      isArchived = false,
      coverUrl = coverUrl,
      pushedAt = null,
      createdAt = null,
      updatedAt = null,
      fetchedAt = 0L,
    )

  private fun detail(
    repo: Repository = repo(),
    readme: Readme? = null,
    starred: Boolean = false,
    starPending: Boolean = false,
    starFailed: Boolean = false,
    starTarget: Boolean? = null,
  ): RepoDetail =
    RepoDetail(
      repo = repo,
      readme = readme,
      starred = starred,
      starPending = starPending,
      starFailed = starFailed,
      starTarget = starTarget,
    )

  private fun readme(
    sha: String = "sha-1",
    fetchedAt: Long = 1_000L,
    markdown: String = "# Hello",
  ): Readme =
    Readme(
      repoId = 1L,
      contentSha = sha,
      branch = "main",
      path = "README.md",
      markdown = markdown,
      contentBytes = markdown.toByteArray(Charsets.UTF_8).size,
      isTruncated = false,
      fetchedAt = fetchedAt,
      lastUsedAt = fetchedAt,
    )

  @Test
  fun extractReadmeImages_onlyHttpsDeduplicatedAndOrdered() {
    val markdown =
      """
      # Demo

      ![Arch](https://example.com/a.png)
      ![Arch again](https://example.com/a.png)
      ![With title](https://example.com/b.png "cover")
      ![Insecure](http://example.com/c.png)
      ![Relative](./local.png)
      [Not an image](https://example.com/not-image.png)
      ![](https://example.com/d.png)

      ```md
      ![Code block](https://example.com/e.png)
      ```
      """.trimIndent()
    // 代码块与行内代码中的图片语法不计入封面轮播；其余按出现顺序去重并过滤非 https/相对地址。
    assertEquals(
      listOf(
        "https://example.com/a.png",
        "https://example.com/b.png",
        "https://example.com/d.png",
      ),
      extractReadmeImageUrls(markdown),
    )
    assertTrue(extractReadmeImageUrls(null).isEmpty())
    assertTrue(extractReadmeImageUrls("   ").isEmpty())
    assertTrue(extractReadmeImageUrls("plain text ![bad](ftp://example.com/x.png)").isEmpty())
  }

  @Test
  fun extractReadmeImages_includesHtmlImgAndResolvesRelativeAgainstBase() {
    val markdown =
      """
      [![Badge](https://img.shields.io/badge/build-passing-green)](https://example.com)
      <p align="center"><img src="docs/cover.png" alt="Cover"></p>
      ![Absolute](https://example.com/other.png)
      """.trimIndent()
    val base = ReadmeMedia.imageBaseUrl("acme", "demo", "main")
    assertEquals(
      listOf(
        "https://img.shields.io/badge/build-passing-green",
        "https://cdn.jsdelivr.net/gh/acme/demo@main/docs/cover.png",
        "https://example.com/other.png",
      ),
      extractReadmeImageUrls(markdown, base),
    )
    // 无 baseUrl 时相对地址被忽略，HTML <img> 的绝对地址仍会被识别。
    assertEquals(
      listOf(
        "https://img.shields.io/badge/build-passing-green",
        "https://example.com/other.png",
      ),
      extractReadmeImageUrls(markdown),
    )
  }

  @Test
  fun shouldRefreshReadme_missingExpiredOrFutureFetchedAt() {
    val now = 10L * README_TTL_MILLIS
    assertTrue(shouldRefreshReadme(null, now))
    assertFalse(shouldRefreshReadme(readme(fetchedAt = now), now))
    assertFalse(shouldRefreshReadme(readme(fetchedAt = now - README_TTL_MILLIS + 1), now))
    assertTrue(shouldRefreshReadme(readme(fetchedAt = now - README_TTL_MILLIS), now))
    assertTrue(shouldRefreshReadme(readme(fetchedAt = now + 1), now))
    // README 抓取后仓库又有新 push：即使 TTL 未到也视为过期。
    assertTrue(shouldRefreshReadme(readme(fetchedAt = now - 10L), now, pushedAt = now))
    assertFalse(shouldRefreshReadme(readme(fetchedAt = now - 10L), now, pushedAt = now - 20L))
  }

  @Test
  fun safeGithubUrl_requiresHttps() {
    assertEquals("https://github.com/a/b", safeGithubUrl(repo(htmlUrl = "https://github.com/a/b")))
    assertEquals(
      "https://github.com/a/b",
      safeGithubUrl(repo(htmlUrl = "  https://github.com/a/b  ")),
    )
    assertNull(safeGithubUrl(repo(htmlUrl = "http://github.com/a/b")))
    assertNull(safeGithubUrl(repo(htmlUrl = "javascript:alert(1)")))
    assertNull(safeGithubUrl(repo(htmlUrl = "")))
    assertNull(safeGithubUrl(null))
  }

  @Test
  fun starUiAction_handlesPendingFailedLoginAndToggle() {
    assertEquals(StarUiAction.Pending, starUiAction(null, loggedIn = true))
    assertEquals(
      StarUiAction.Pending,
      starUiAction(detail(starPending = true, starTarget = true), loggedIn = true),
    )
    // 本地刚提交、等待观察源更新时同样不可重复发。
    assertEquals(
      StarUiAction.Pending,
      starUiAction(detail(starred = false), loggedIn = true, submitting = true),
    )
    // 失败态优先于登录态：提供重试/取消。
    assertEquals(
      StarUiAction.Retry(true),
      starUiAction(detail(starFailed = true, starTarget = true, starred = false), loggedIn = false),
    )
    // 未登录的普通点击只请求登录。
    assertEquals(StarUiAction.RequireLogin, starUiAction(detail(starred = false), loggedIn = false))
    assertEquals(StarUiAction.RequireLogin, starUiAction(detail(starred = true), loggedIn = false))
    // 已登录：对已确认值取反。
    assertEquals(StarUiAction.Toggle(true), starUiAction(detail(starred = false), loggedIn = true))
    assertEquals(StarUiAction.Toggle(false), starUiAction(detail(starred = true), loggedIn = true))
  }

  @Test
  fun reconcileTranslation_dropsOldResultWhenReadmeShaChanges_withoutAutoRequest() {
    val current = TranslationUiState(status = TranslationStatus.SUCCESS, text = "旧译文", readmeSha = "sha-old")

    val sameReadme = reconcileTranslation(current, showTranslation = true, detail = detail(readme = readme(sha = "sha-old")))
    assertEquals(current, sameReadme.first)
    assertTrue(sameReadme.second)

    val changed = reconcileTranslation(current, showTranslation = true, detail = detail(readme = readme(sha = "sha-new")))
    assertEquals(TranslationUiState(), changed.first)
    assertEquals(TranslationStatus.IDLE, changed.first.status)
    assertTrue(changed.second)

    val noReadme = reconcileTranslation(current, showTranslation = true, detail = detail(readme = null))
    assertEquals(TranslationUiState(), noReadme.first)
    assertFalse(noReadme.second)

    val idle = TranslationUiState()
    val stillIdle = reconcileTranslation(idle, showTranslation = true, detail = detail(readme = readme(sha = "sha-1")))
    assertEquals(TranslationStatus.IDLE, stillIdle.first.status)
    assertTrue(stillIdle.second)
  }
}
