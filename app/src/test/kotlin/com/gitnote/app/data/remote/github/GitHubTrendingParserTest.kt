package com.gitnote.app.data.remote.github

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubTrendingParserTest {

  @Test
  fun parsesRepoFieldsDescriptionEntitiesAndPeriodStars() {
    val html =
      """
      <html><body>
      <article class="Box-row">
        <div class="float-right"><a href="/login?return_to=%2F0xOwner%2Fagent-tool" data-hydro-click="{&quot;payload&quot;:{&quot;repository_id&quot;:1219400421}}">Star</a></div>
        <h2 class="h3 lh-condensed">
          <a href="/0xOwner/agent-tool"><span class="text-normal">0xOwner /</span> agent-tool</a>
        </h2>
        <p class="col-9 color-fg-muted my-1 tmp-pr-4"> Fast &amp; simple &lt;tool&gt; <a href="/x">for agents</a> &#39;now&#39; </p>
        <div class="f6">
          <span><span itemprop="programmingLanguage">Python</span></span>
          <a href="/0xOwner/agent-tool/stargazers"><svg viewBox="0 0 16 16"><path d="M8 .25 12345678901234567890"/></svg> 9,951</a>
          <a href="/0xOwner/agent-tool/forks"><svg viewBox="0 0 16 16"><path d="M5 5.372 98765432109876543210"/></svg> 877</a>
        </div>
        <span>1,490 stars today</span>
      </article>
      <article class="Box-row">
        <h2><a href="/Thysrael/Horizon">Thysrael / Horizon</a></h2>
        <span data-hydro-click="{&quot;repository_id&quot;:1162410458}">hot</span>
        <span itemprop="programmingLanguage">Kotlin</span>
        <a href="/Thysrael/Horizon/stargazers">22,087</a>
        <a href="/Thysrael/Horizon/forks">2,917</a>
        <span>4,365 stars this week</span>
      </article>
      </body></html>
      """.trimIndent()
    val repos = GitHubTrendingParser.parse(html)
    assertEquals(2, repos.size)

    val first = repos[0]
    assertEquals(1219400421L, first.id)
    assertEquals("0xOwner/agent-tool", first.fullName)
    assertEquals("0xOwner", first.ownerLogin)
    assertEquals("agent-tool", first.name)
    assertEquals("Fast & simple <tool> for agents 'now'", first.description)
    assertEquals("Python", first.language)
    assertEquals(9_951L, first.stars)
    assertEquals(877L, first.forks)
    assertEquals(1_490L, first.starsInPeriod)

    val second = repos[1]
    assertEquals(1162410458L, second.id)
    assertEquals("Thysrael/Horizon", second.fullName)
    assertNull(second.description)
    assertEquals("Kotlin", second.language)
    assertEquals(22_087L, second.stars)
    assertEquals(2_917L, second.forks)
    assertEquals(4_365L, second.starsInPeriod)
  }

  @Test
  fun skipsArticlesWithoutRepositoryIdOrTwoSegmentRepoLink() {
    val html =
      """
      <article class="Box-row">
        <h2><a href="/valid/repo">valid / repo</a></h2>
        <a href="/valid/repo/stargazers">1,000</a>
        <span>10 stars today</span>
      </article>
      <article class="Box-row">
        <h2><a href="/login?return_to=%2Fnot%2Frepo">Sign in</a></h2>
        <span data-hydro-click="{&quot;repository_id&quot;:999}">x</span>
      </article>
      """.trimIndent()
    assertTrue(GitHubTrendingParser.parse(html).isEmpty())
  }

  @Test
  fun emptyOrUnrelatedHtml_returnsEmptyListInsteadOfThrowing() {
    assertTrue(GitHubTrendingParser.parse("").isEmpty())
    assertTrue(GitHubTrendingParser.parse("<html><body>No trending data</body></html>").isEmpty())
  }

  @Test
  fun handlesMonthlyLabelAndAvoidsDoubleDecodingEntities() {
    val html =
      """
      <article class="Box-row">
        <h2><a href="/a/b">a / b</a></h2>
        <p class="col-9 color-fg-muted my-1 tmp-pr-4">A &amp;lt;tag&amp;gt; and &#x1F600;</p>
        <a href="/a/b/stargazers">123</a>
        <a href="/a/b/forks">4</a>
        <span data-hydro-click="{&quot;record_id&quot;:55}">2,000 stars this month</span>
      </article>
      """.trimIndent()
    val repo = GitHubTrendingParser.parse(html).single()
    assertEquals(55L, repo.id)
    assertEquals("A &lt;tag&gt; and 😀", repo.description)
    assertEquals(2_000L, repo.starsInPeriod)
  }
}
