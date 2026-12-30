package com.gitnote.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscoverQueriesTest {
  @Test
  fun `built-in channels query GitHub topics without Star thresholds`() {
    assertEquals("archived:false fork:false", FeedQueries.discoverBaseQuery(DiscoverCategory.FOR_YOU))
    val channels = DiscoverCategory.entries.filter { it != DiscoverCategory.FOR_YOU }
    val queries = channels.map { FeedQueries.discoverQuery(it) }
    assertEquals(channels.size, queries.toSet().size)
    for (category in channels) {
      assertEquals("topic:${category.topic} archived:false fork:false", FeedQueries.discoverBaseQuery(category))
      val query = FeedQueries.discoverQuery(category)
      val nextBatch = FeedQueries.discoverNextBatchQuery(category)
      assertEquals(category, FeedQueries.discoverCategoryFor(query))
      assertEquals(category, FeedQueries.discoverNextBatchCategoryFor(nextBatch))
      assertNull(FeedQueries.discoverCategoryFor(nextBatch))
      assertNull(FeedQueries.discoverNextBatchCategoryFor(query))
    }
    assertNull(FeedQueries.discoverCategoryFor("topic:ai archived:false"))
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

}
