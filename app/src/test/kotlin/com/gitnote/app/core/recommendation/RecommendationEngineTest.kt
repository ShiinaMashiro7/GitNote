package com.gitnote.app.core.recommendation

import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.model.RecommendationReason
import com.gitnote.app.core.model.Repository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 推荐算法的纯 JVM 单测：画像提取、时间衰减、画像排序、上一轮展示降权，
 * 以及发现页“所有查询都带 type”的查询约束。
 */
class RecommendationEngineTest {
  private val now = 1_800_000_000_000L

  @Test
  fun `profile extracts topic language and built-in type weights`() {
    val signals =
      listOf(
        RecommendationSignal(repo(1, topics = listOf("AI", "android"), language = "Kotlin"), 4.0),
        RecommendationSignal(repo(2, topics = listOf("ai", "machine-learning"), language = "Rust"), 1.0),
        RecommendationSignal(repo(3, topics = listOf("productivity"), language = "Go"), 3.0),
      )
    val profile = RecommendationEngine.buildProfile(signals)

    assertEquals(5.0, profile.topicWeights.getValue("ai"), 0.0001)
    assertEquals(4.0, profile.topicWeights.getValue("android"), 0.0001)
    assertEquals(4.0, profile.languageWeights.getValue("kotlin"), 0.0001)
    assertEquals(3.0, profile.languageWeights.getValue("go"), 0.0001)
    assertEquals(5.0, profile.typeWeights.getValue(DiscoverCategory.AI_TOOLS), 0.0001)
    assertEquals(3.0, profile.typeWeights.getValue(DiscoverCategory.PRODUCTIVITY), 0.0001)
    assertFalse(DiscoverCategory.DESIGN in profile.typeWeights)
    assertTrue(profile.hasSignals)
  }

  @Test
  fun `dismissed negative signal lowers topic language and type weights`() {
    val profile =
      RecommendationEngine.buildProfile(
        listOf(
          RecommendationSignal(repo(1, topics = listOf("ai", "android"), language = "Kotlin"), 4.0),
          RecommendationSignal(
            repo(2, topics = listOf("ai"), language = "Kotlin"),
            -RecommendationEngine.DISMISSED_WEIGHT,
          ),
        ),
      )

    assertEquals(3.25, profile.topicWeights.getValue("ai"), 0.0001)
    assertEquals(3.25, profile.languageWeights.getValue("kotlin"), 0.0001)
    assertEquals(3.25, profile.typeWeights.getValue(DiscoverCategory.AI_TOOLS), 0.0001)
    assertTrue(profile.hasSignals)
    assertEquals(listOf(DiscoverCategory.AI_TOOLS), RecommendationEngine.activeTypes(profile))
  }

  @Test
  fun `only negative signals are treated as cold start for active types`() {
    val profile =
      RecommendationEngine.buildProfile(
        listOf(
          RecommendationSignal(
            repo(1, topics = listOf("ai"), language = "Kotlin"),
            -RecommendationEngine.DISMISSED_WEIGHT,
          ),
        ),
      )

    assertFalse(profile.hasSignals)
    assertTrue(RecommendationEngine.activeTypes(profile).isEmpty())
  }

  @Test
  fun `active types follow profile weights and are empty without signals`() {
    val signals =
      listOf(
        RecommendationSignal(repo(1, topics = listOf("productivity")), 1.0),
        RecommendationSignal(repo(2, topics = listOf("ai")), 4.0),
      )
    assertEquals(
      listOf(DiscoverCategory.AI_TOOLS, DiscoverCategory.PRODUCTIVITY),
      RecommendationEngine.activeTypes(RecommendationEngine.buildProfile(signals)),
    )
    assertTrue(RecommendationEngine.activeTypes(RecommendationEngine.buildProfile(emptyList())).isEmpty())
  }

  @Test
  fun `topic and language match beat a higher star unrelated repository`() {
    val profile =
      RecommendationEngine.buildProfile(
        listOf(RecommendationSignal(repo(1, topics = listOf("ai", "android"), language = "Kotlin"), 4.0)),
      )
    val matching = repo(10, stars = 100, topics = listOf("ai"), language = "Kotlin", pushedAt = now)
    val unrelated = repo(11, stars = 500_000, topics = listOf("web"), language = "Python", pushedAt = now)

    assertEquals(
      listOf(10L, 11L),
      RecommendationEngine.rank(listOf(unrelated, matching), profile, now).map { it.id },
    )
  }

  @Test
  fun `high quality still wins among equally relevant candidates`() {
    val profile =
      RecommendationEngine.buildProfile(
        listOf(RecommendationSignal(repo(1, topics = listOf("ai"), language = "Kotlin"), 4.0)),
      )
    val lowStars = repo(10, stars = 50, topics = listOf("ai"), language = "Kotlin", pushedAt = now)
    val highStars = repo(11, stars = 20_000, topics = listOf("ai"), language = "Kotlin", pushedAt = now)

    assertEquals(
      listOf(11L, 10L),
      RecommendationEngine.rank(listOf(lowStars, highStars), profile, now).map { it.id },
    )
  }

  @Test
  fun `cold start blends quality and freshness instead of only total stars`() {
    val profile = RecommendationEngine.buildProfile(emptyList())
    val oldMega = repo(10, stars = 500_000, pushedAt = now - 3L * 365 * 86_400_000)
    val freshSmall = repo(11, stars = 500, pushedAt = now)

    assertEquals(
      listOf(11L, 10L),
      RecommendationEngine.rank(listOf(oldMega, freshSmall), profile, now).map { it.id },
    )
  }

  @Test
  fun `repeatedly shown candidate is discounted so a fresh one can win`() {
    val profile = RecommendationEngine.buildProfile(emptyList())
    val repeated = repo(10, stars = 500_000, pushedAt = now)
    val fresh = repo(11, stars = 100, pushedAt = now)

    assertEquals(
      listOf(11L, 10L),
      RecommendationEngine.rank(listOf(repeated, fresh), profile, now, penalizedIds = setOf(10L)).map { it.id },
    )
  }

  @Test
  fun `rank drops archived entries and keeps one row per repository id`() {
    val profile = RecommendationEngine.buildProfile(emptyList())
    val archived = repo(10, stars = 100_000, pushedAt = now, archived = true)
    val duplicate = repo(11, stars = 100, pushedAt = now)
    val duplicateAgain = duplicate.copy(stars = 300)

    assertEquals(
      listOf(11L),
      RecommendationEngine.rank(listOf(archived, duplicate, duplicateAgain), profile, now).map { it.id },
    )
  }

  @Test
  fun `history weight decays with age and grows with view count`() {
    val fresh = RecommendationEngine.historyWeight(viewCount = 1, lastViewedAt = now - 86_400_000, now = now)
    val stale =
      RecommendationEngine.historyWeight(viewCount = 1, lastViewedAt = now - 90L * 86_400_000, now = now)
    val frequent =
      RecommendationEngine.historyWeight(viewCount = 8, lastViewedAt = now - 86_400_000, now = now)

    assertTrue(fresh > stale)
    assertTrue(frequent > fresh)
    assertTrue(stale > 0.0)
    assertEquals(
      RecommendationEngine.historyWeight(1, now, now = now),
      RecommendationEngine.historyWeight(1, now + 86_400_000, now = now),
      0.0001,
    )
  }

  @Test
  fun `age in the future is clamped to zero`() {
    val fresh = RecommendationEngine.historyWeight(1, now, now = now)
    val future = RecommendationEngine.historyWeight(1, now + 30L * 86_400_000, now = now)
    assertEquals(fresh, future, 0.0001)
  }

  @Test
  fun `discover scopes are internal unique queries and every base query contains its type topic`() {
    val queries = DiscoverCategory.entries.map { FeedQueries.discoverQuery(it) }
    assertEquals(DiscoverCategory.entries.size, queries.toSet().size)
    DiscoverCategory.entries.forEachIndexed { index, category ->
      assertTrue(queries[index].startsWith(FeedQueries.RECOMMEND_QUERY_PREFIX))
      assertEquals(category, FeedQueries.discoverCategoryFor(FeedQueries.discoverQuery(category)))
      if (category == DiscoverCategory.FOR_YOU) {
        assertNull(FeedQueries.discoverTopic(category))
        assertNull(FeedQueries.discoverBaseQuery(category))
      } else {
        val topic = FeedQueries.discoverTopic(category)!!
        val query = FeedQueries.discoverBaseQuery(category)!!
        assertTrue("$category must include topic:$topic", query.contains("topic:$topic"))
        assertTrue(query.contains("archived:false"))
        assertTrue(query.contains("fork:false"))
        FeedQueries.discoverMinStars(category)?.let { stars ->
          assertTrue(query.contains("stars:>$stars"))
        }
      }
    }
    // 冷门的“生活”不设星标下限；其余类型保留明确门槛。
    assertNull(FeedQueries.discoverMinStars(DiscoverCategory.LIFESTYLE))
    assertFalse(FeedQueries.discoverBaseQuery(DiscoverCategory.LIFESTYLE)!!.contains("stars:"))
    assertNull(FeedQueries.discoverCategoryFor("topic:ai archived:false"))
    assertNull(FeedQueries.discoverCategoryFor("gitnote:recommend:unknown"))
    DiscoverCategory.entries.forEach { category ->
      val nextBatch = FeedQueries.discoverNextBatchQuery(category)
      assertEquals(category, FeedQueries.discoverNextBatchCategoryFor(nextBatch))
      assertNull(FeedQueries.discoverCategoryFor(nextBatch))
      assertNull(FeedQueries.discoverNextBatchCategoryFor(FeedQueries.discoverQuery(category)))
    }
  }

  @Test
  fun `custom category uses the normalized English topic in GitHub queries`() {
    val tag = checkNotNull(DiscoverCategory.custom("计算机视觉", " Computer-Vision "))
    assertEquals("计算机视觉", tag.customLabel)
    assertEquals("topic:computer-vision archived:false fork:false", FeedQueries.discoverBaseQuery(tag))
    assertEquals(tag, FeedQueries.discoverCategoryFor(FeedQueries.discoverQuery(tag), listOf(tag)))
    assertEquals(tag, FeedQueries.discoverNextBatchCategoryFor(FeedQueries.discoverNextBatchQuery(tag), listOf(tag)))
    assertNull(DiscoverCategory.custom("计算机视觉", "计算机视觉"))
    assertNull(DiscoverCategory.custom("计算机视觉", "vision stars:>1"))
  }

  @Test
  fun `reason prefers the strongest matching topic over language`() {
    val profile =
      RecommendationEngine.buildProfile(
        listOf(
          RecommendationSignal(repo(1, topics = listOf("ai"), language = "Kotlin"), 4.0),
          RecommendationSignal(repo(2, topics = listOf("android"), language = "Kotlin"), 1.0),
        ),
      )
    val candidate = repo(10, topics = listOf("android", "ai"), language = "Kotlin")

    assertEquals(
      RecommendationReason.Topic("ai"),
      RecommendationEngine.reasonFor(candidate, profile, DiscoverCategory.AI_TOOLS),
    )
  }

  @Test
  fun `reason falls back to matching language when no topic matches`() {
    val profile =
      RecommendationEngine.buildProfile(
        listOf(RecommendationSignal(repo(1, topics = listOf("ai"), language = "Kotlin"), 4.0)),
      )
    val candidate = repo(10, topics = listOf("web"), language = "Kotlin")

    assertEquals(
      RecommendationReason.Language("Kotlin"),
      RecommendationEngine.reasonFor(candidate, profile, DiscoverCategory.AI_TOOLS),
    )
  }

  @Test
  fun `reason falls back to the category and then honest exploration`() {
    val profile =
      RecommendationEngine.buildProfile(
        listOf(RecommendationSignal(repo(1, topics = listOf("ai"), language = "Kotlin"), 4.0)),
      )
    val unrelated = repo(10, topics = listOf("web"), language = "Rust")

    assertEquals(
      RecommendationReason.Category(DiscoverCategory.AI_TOOLS),
      RecommendationEngine.reasonFor(unrelated, profile, DiscoverCategory.AI_TOOLS),
    )
    assertEquals(
      RecommendationReason.Explore,
      RecommendationEngine.reasonFor(unrelated, RecommendationProfile(), DiscoverCategory.FOR_YOU),
    )
  }

  @Test
  fun `negative feedback is never used as a recommendation reason`() {
    val profile =
      RecommendationEngine.buildProfile(
        listOf(
          RecommendationSignal(
            repo(1, topics = listOf("ai"), language = "Kotlin"),
            -RecommendationEngine.DISMISSED_WEIGHT,
          ),
        ),
      )
    val candidate = repo(10, topics = listOf("web"), language = "Kotlin")

    assertEquals(
      RecommendationReason.Category(DiscoverCategory.AI_TOOLS),
      // 分类 tab 里仍然如实说明它来自 AI 工具；但不会把负权重的 ai 主题当成“常看”理由。
      RecommendationEngine.reasonFor(repo(11, topics = listOf("ai"), language = "Kotlin"), profile, DiscoverCategory.AI_TOOLS),
    )
    assertEquals(
      RecommendationReason.Explore,
      RecommendationEngine.reasonFor(candidate, profile, DiscoverCategory.FOR_YOU),
    )
  }

  private fun repo(
    id: Long,
    stars: Long = 100,
    topics: List<String> = emptyList(),
    language: String = "Kotlin",
    pushedAt: Long? = now,
    archived: Boolean = false,
  ): Repository =
    Repository(
      id = id,
      fullName = "owner$id/repo$id",
      ownerLogin = "owner$id",
      name = "repo$id",
      description = "repo $id",
      language = language,
      stars = stars,
      forks = 0,
      topics = topics,
      defaultBranch = "main",
      htmlUrl = "https://github.com/owner$id/repo$id",
      licenseSpdx = null,
      isArchived = archived,
      coverUrl = null,
      pushedAt = pushedAt,
      createdAt = now,
      updatedAt = now,
      fetchedAt = now,
    )
}
