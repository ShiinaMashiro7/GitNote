package com.gitnote.app.core.common

import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.SearchSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheKeysTest {
  private val shaEmpty = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
  private val shaAbc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
  private val shaNiHao = "670d9743542cae3ea7ebe36af56bd53648b0a1126162e78d81a32934a711302e"
  private val deepSeekFingerprint = "a34e2a4708ed1c61008a151688838dcf1c44d4e7f08054633e72ba7c0b16cfc1"
  private val hex64 = Regex("[0-9a-f]{64}")

  @Test
  fun sha256Hex_matchesKnownVectors() {
    assertEquals(shaEmpty, CacheKeys.sha256Hex(""))
    assertEquals(shaAbc, CacheKeys.sha256Hex("abc"))
    assertEquals(shaNiHao, CacheKeys.sha256Hex("你好"))
    assertEquals(shaAbc, CacheKeys.sha256Hex("abc".toByteArray(Charsets.UTF_8)))
  }

  @Test
  fun normalizeQuery_trimsAndCollapsesWhitespace() {
    assertEquals("kotlin coroutines", CacheKeys.normalizeQuery("  kotlin \t\n  coroutines  "))
    assertEquals("", CacheKeys.normalizeQuery("   "))
    assertEquals("a b", CacheKeys.normalizeQuery("a b"))
  }

  @Test
  fun normalizeLogin_trimsAndLowercases() {
    assertEquals("octocat", CacheKeys.normalizeLogin("  OctoCat "))
  }

  @Test
  fun searchCanonicalString_and_key_followDocumentedFormat() {
    assertEquals(
      "v1|q=kotlin|page=1|sort=best-match|per_page=24",
      CacheKeys.searchCanonicalString("kotlin", 1, SearchSort.BEST_MATCH),
    )
    assertEquals(
      "50375214cbb7585f46c4dc1f9c51f315670fbb6590195d52a07b3c4a05ad7693",
      CacheKeys.searchCacheKey("kotlin", 1, SearchSort.BEST_MATCH),
    )
    assertEquals(
      CacheKeys.sha256Hex("v1|q=kotlin|page=2|sort=stars|per_page=50"),
      CacheKeys.searchCacheKey("kotlin", 2, SearchSort.STARS, 50),
    )
    assertEquals(
      CacheKeys.sha256Hex("v1|q=kotlin|page=3|sort=updated|per_page=24"),
      CacheKeys.searchCacheKey("kotlin", 3, SearchSort.UPDATED),
    )
  }

  @Test
  fun searchCacheKey_usesSortApiValueAndIsLowercaseHex() {
    val keys = SearchSort.entries.map { CacheKeys.searchCacheKey("repo", 1, it) }
    val expected = listOf("best-match", "stars", "updated").map {
      CacheKeys.sha256Hex("v1|q=repo|page=1|sort=$it|per_page=24")
    }
    assertEquals(expected, keys)
    assertEquals(3, keys.toSet().size)
    keys.forEach { assertTrue("expected lowercase sha256 hex: $it", hex64.matches(it)) }
  }

  @Test
  fun searchCacheKey_differsByEveryParameter() {
    val base = CacheKeys.searchCacheKey("kotlin", 1, SearchSort.BEST_MATCH, 24)
    assertNotEquals(base, CacheKeys.searchCacheKey("kotlin android", 1, SearchSort.BEST_MATCH, 24))
    assertNotEquals(base, CacheKeys.searchCacheKey("kotlin", 2, SearchSort.BEST_MATCH, 24))
    assertNotEquals(base, CacheKeys.searchCacheKey("kotlin", 1, SearchSort.STARS, 24))
    assertNotEquals(base, CacheKeys.searchCacheKey("kotlin", 1, SearchSort.BEST_MATCH, 50))
  }

  @Test
  fun authorCacheKey_usesAuthorQueryCanonicalForm() {
    assertEquals(
      "aeec49937786dfdf97e2068111d6276cfbcc53d324ccfb7c1830a5c7f8c47abf",
      CacheKeys.authorCacheKey("  OctoCat ", 1, AuthorRepoSort.STARS),
    )
    assertEquals("author:octocat", CacheKeys.authorQueryText("  OctoCat "))
    assertEquals(
      "v1|q=author:octocat|page=1|sort=stars|per_page=24",
      CacheKeys.authorCanonicalString("OctoCat", 1, AuthorRepoSort.STARS),
    )
    // 作者页与 searchCacheKey 使用同一公式，便于写入 search_page_cache 的 (query_text,page,sort,per_page) 元组。
    assertEquals(
      CacheKeys.searchCacheKey("author:octocat", 2, SearchSort.UPDATED, 30),
      CacheKeys.authorCacheKey("octocat", 2, AuthorRepoSort.UPDATED, 30),
    )
    assertNotEquals(
      CacheKeys.authorCacheKey("octocat", 1, AuthorRepoSort.ALL),
      CacheKeys.authorCacheKey("octocat", 1, AuthorRepoSort.STARS),
    )
    assertNotEquals(
      CacheKeys.searchCacheKey("octocat", 1, SearchSort.BEST_MATCH),
      CacheKeys.authorCacheKey("octocat", 1, AuthorRepoSort.ALL),
    )
    assertEquals(
      CacheKeys.authorCacheKey("octocat", 1, AuthorRepoSort.ALL),
      CacheKeys.authorCacheKey(" OctoCat ", 1, AuthorRepoSort.ALL, 24),
    )
  }

  @Test
  fun canonicalBaseUrl_and_endpointFingerprint_normalizeDeterministically() {
    assertEquals("https://api.deepseek.com", CacheKeys.canonicalBaseUrl("  https://api.deepseek.com///  "))
    // 请求/展示保留路径大小写，只有指纹按文档 lowercase。
    assertEquals("https://example.com/Api", CacheKeys.canonicalBaseUrl(" https://example.com/Api/ "))
    assertEquals(deepSeekFingerprint, CacheKeys.endpointFingerprint("https://api.deepseek.com"))
    assertEquals(deepSeekFingerprint, CacheKeys.endpointFingerprint("  HTTPS://API.DeepSeek.com/// "))
    assertEquals(deepSeekFingerprint, CacheKeys.endpointFingerprint("https://api.deepseek.com/"))
    assertNotEquals(
      CacheKeys.endpointFingerprint("https://api.deepseek.com"),
      CacheKeys.endpointFingerprint("https://api.deepseek.com/v1"),
    )
    assertTrue(hex64.matches(CacheKeys.endpointFingerprint("https://example.com")))
  }

  @Test
  fun aiCacheKey_readmeSummary_matchesDocumentedCanonicalString() {
    val canonical = "v1|readme_summary|repo=42|readme_sha=${"a".repeat(40)}|lang=zh-CN|provider=deepseek" +
      "|endpoint=$deepSeekFingerprint|model=deepseek-chat|prompt=1|preprocess=1"
    assertEquals(
      canonical,
      CacheKeys.aiCanonicalString(
        task = AiTask.README_SUMMARY,
        repoId = 42,
        readmeSha = "a".repeat(40),
        targetLanguage = "zh-CN",
        provider = "deepseek",
        endpointFingerprint = deepSeekFingerprint,
        model = "deepseek-chat",
        promptVersion = 1,
      ),
    )
    assertEquals(
      "b586bb7e74067f0e2bd1c0915eb36320d001972d491f1b98b5b69a65bf40c38d",
      CacheKeys.aiCacheKey(
        task = AiTask.README_SUMMARY,
        repoId = 42,
        readmeSha = "a".repeat(40),
        targetLanguage = "zh-CN",
        provider = "deepseek",
        endpointFingerprint = deepSeekFingerprint,
        model = "deepseek-chat",
        promptVersion = 1,
      ),
    )
    // README 任务允许显式传相同的 sourceSha。
    assertEquals(
      CacheKeys.aiCacheKey(
        task = AiTask.README_SUMMARY,
        repoId = 42,
        readmeSha = "a".repeat(40),
        targetLanguage = "zh-CN",
        provider = "deepseek",
        endpointFingerprint = deepSeekFingerprint,
        model = "deepseek-chat",
        promptVersion = 1,
      ),
      CacheKeys.aiCacheKey(
        task = AiTask.README_SUMMARY,
        repoId = 42,
        readmeSha = "a".repeat(40),
        sourceSha = "a".repeat(40),
        targetLanguage = "zh-CN",
        provider = "deepseek",
        endpointFingerprint = deepSeekFingerprint,
        model = "deepseek-chat",
        promptVersion = 1,
      ),
    )
  }

  @Test
  fun aiCacheKey_readmeTranslation_andMetaTranslation() {
    val readmeSha = "a".repeat(40)
    val translation = "v1|readme_translation|repo=42|readme_sha=$readmeSha|lang=en|provider=custom" +
      "|endpoint=$deepSeekFingerprint|model=m1|prompt=2|preprocess=3"
    assertEquals(
      CacheKeys.sha256Hex(translation),
      CacheKeys.aiCacheKey(
        task = AiTask.README_TRANSLATION,
        repoId = 42,
        readmeSha = readmeSha,
        targetLanguage = "en",
        provider = "custom",
        endpointFingerprint = deepSeekFingerprint,
        model = "m1",
        promptVersion = 2,
        preprocessVersion = 3,
      ),
    )
    val sourceSha = "b".repeat(64)
    val meta = "v1|meta_translation|repo=42|source_sha=$sourceSha|lang=en|provider=custom" +
      "|endpoint=$deepSeekFingerprint|model=m1|prompt=2|preprocess=3"
    assertEquals(
      "8ca7606149e1f1e07ad8c8eaff02f76470948789daabae9bb3c5f2bb8f8ff3c1",
      CacheKeys.aiCacheKey(
        task = AiTask.META_TRANSLATION,
        repoId = 42,
        sourceSha = sourceSha,
        targetLanguage = "en",
        provider = "custom",
        endpointFingerprint = deepSeekFingerprint,
        model = "m1",
        promptVersion = 2,
        preprocessVersion = 3,
      ),
    )
    assertEquals(
      CacheKeys.sha256Hex(meta),
      CacheKeys.aiCacheKey(
        task = AiTask.META_TRANSLATION,
        repoId = 42,
        sourceSha = sourceSha,
        targetLanguage = "en",
        provider = "custom",
        endpointFingerprint = deepSeekFingerprint,
        model = "m1",
        promptVersion = 2,
        preprocessVersion = 3,
      ),
    )
  }

  @Test
  fun aiCacheKey_changesWithEveryCacheDimension() {
    fun key(
      task: AiTask = AiTask.README_SUMMARY,
      repoId: Long = 42,
      readmeSha: String? = "a".repeat(40),
      sourceSha: String? = null,
      lang: String = "zh-CN",
      provider: String = "deepseek",
      endpoint: String = deepSeekFingerprint,
      model: String = "deepseek-chat",
      prompt: Int = 1,
      preprocess: Int = 1,
    ) = CacheKeys.aiCacheKey(
      task = task, repoId = repoId, readmeSha = readmeSha, sourceSha = sourceSha,
      targetLanguage = lang, provider = provider, endpointFingerprint = endpoint, model = model,
      promptVersion = prompt, preprocessVersion = preprocess,
    )

    val base = key()
    assertNotEquals(base, key(task = AiTask.README_TRANSLATION))
    assertNotEquals(base, key(repoId = 43))
    assertNotEquals(base, key(readmeSha = "c".repeat(40)))
    assertNotEquals(base, key(lang = "en"))
    assertNotEquals(base, key(provider = "custom"))
    assertNotEquals(base, key(endpoint = CacheKeys.endpointFingerprint("https://api.deepseek.com/v1")))
    assertNotEquals(base, key(model = "deepseek-reasoner"))
    assertNotEquals(base, key(prompt = 2))
    assertNotEquals(base, key(preprocess = 2))
    // meta 任务按 sourceSha 失效
    val meta = key(task = AiTask.META_TRANSLATION, readmeSha = null, sourceSha = "b".repeat(64))
    assertNotEquals(meta, key(task = AiTask.META_TRANSLATION, readmeSha = null, sourceSha = "c".repeat(64)))
    // README 任务与 meta 任务互不相等
    assertNotEquals(base, meta)
  }

  @Test
  fun aiCacheKey_rejectsInvalidTaskInput() {
    fun call(
      task: AiTask = AiTask.README_SUMMARY,
      readmeSha: String? = "a".repeat(40),
      sourceSha: String? = null,
    ) = CacheKeys.aiCacheKey(
      task = task, repoId = 1, readmeSha = readmeSha, sourceSha = sourceSha,
      targetLanguage = "zh-CN", provider = "deepseek", endpointFingerprint = deepSeekFingerprint,
      model = "deepseek-chat", promptVersion = 1,
    )

    assertThrows(IllegalArgumentException::class.java) { call(readmeSha = null) }
    assertThrows(IllegalArgumentException::class.java) { call(readmeSha = "  ") }
    assertThrows(IllegalArgumentException::class.java) { call(readmeSha = "a".repeat(40), sourceSha = "b".repeat(40)) }
    assertThrows(IllegalArgumentException::class.java) {
      call(task = AiTask.META_TRANSLATION, readmeSha = null, sourceSha = null)
    }
    assertThrows(IllegalArgumentException::class.java) {
      call(task = AiTask.META_TRANSLATION, readmeSha = "a".repeat(40), sourceSha = "a".repeat(40))
    }
  }

  @Test
  fun readmeBlockCacheKey_matchesDocumentedCanonicalString() {
    val blockHash = "c".repeat(64)
    val canonical = "v1|readme_translation_block|repo=42|block_sha=$blockHash|lang=zh-CN|provider=deepseek" +
      "|endpoint=$deepSeekFingerprint|model=deepseek-chat|prompt=1|preprocess=1"
    assertEquals(
      canonical,
      CacheKeys.readmeBlockCanonicalString(
        repoId = 42,
        blockHash = blockHash,
        targetLanguage = "zh-CN",
        provider = "deepseek",
        endpointFingerprint = deepSeekFingerprint,
        model = "deepseek-chat",
        promptVersion = 1,
      ),
    )
    assertEquals(
      "a297bac6247433f5a76f5fbbaf0a291aa2cd183a313442a3914f9c5d566e7e25",
      CacheKeys.readmeBlockCacheKey(
        repoId = 42,
        blockHash = blockHash,
        targetLanguage = "zh-CN",
        provider = "deepseek",
        endpointFingerprint = deepSeekFingerprint,
        model = "deepseek-chat",
        promptVersion = 1,
      ),
    )
    assertEquals(
      CacheKeys.sha256Hex(canonical),
      CacheKeys.readmeBlockCacheKey(
        repoId = 42,
        blockHash = blockHash,
        targetLanguage = "zh-CN",
        provider = "deepseek",
        endpointFingerprint = deepSeekFingerprint,
        model = "deepseek-chat",
        promptVersion = 1,
        preprocessVersion = 1,
      ),
    )
    assertTrue(hex64.matches(CacheKeys.readmeBlockCacheKey(42, blockHash, "zh-CN", "deepseek", deepSeekFingerprint, "deepseek-chat", 1)))
  }

  @Test
  fun readmeBlockCacheKey_isStableAndSensitiveToBlockAndConfigDimensions() {
    fun key(
      repoId: Long = 42,
      blockHash: String = "c".repeat(64),
      lang: String = "zh-CN",
      provider: String = "deepseek",
      endpoint: String = deepSeekFingerprint,
      model: String = "deepseek-chat",
      prompt: Int = 1,
      preprocess: Int = 1,
    ) = CacheKeys.readmeBlockCacheKey(
      repoId = repoId,
      blockHash = blockHash,
      targetLanguage = lang,
      provider = provider,
      endpointFingerprint = endpoint,
      model = model,
      promptVersion = prompt,
      preprocessVersion = preprocess,
    )

    val base = key()
    assertEquals(base, key())
    assertNotEquals(base, key(repoId = 43))
    assertNotEquals(base, key(blockHash = "d".repeat(64)))
    assertNotEquals(base, key(lang = "en"))
    assertNotEquals(base, key(provider = "custom"))
    assertNotEquals(base, key(endpoint = CacheKeys.endpointFingerprint("https://api.deepseek.com/v1")))
    assertNotEquals(base, key(model = "deepseek-reasoner"))
    assertNotEquals(base, key(prompt = 2))
    assertNotEquals(base, key(preprocess = 2))
    // 块级缓存键与整篇 README 翻译键使用不同任务命名空间，即使 source SHA 相同也不相等。
    assertNotEquals(
      base,
      CacheKeys.aiCacheKey(
        task = AiTask.README_TRANSLATION,
        repoId = 42,
        readmeSha = "c".repeat(64),
        targetLanguage = "zh-CN",
        provider = "deepseek",
        endpointFingerprint = deepSeekFingerprint,
        model = "deepseek-chat",
        promptVersion = 1,
      ),
    )
  }

  @Test
  fun readmeBlockCacheKey_rejectsInvalidInput() {
    val hash = "c".repeat(64)
    fun call(
      repoId: Long = 42,
      blockHash: String = hash,
      lang: String = "zh-CN",
      provider: String = "deepseek",
      endpoint: String = deepSeekFingerprint,
      model: String = "deepseek-chat",
      prompt: Int = 1,
      preprocess: Int = 1,
    ) = CacheKeys.readmeBlockCacheKey(
      repoId = repoId,
      blockHash = blockHash,
      targetLanguage = lang,
      provider = provider,
      endpointFingerprint = endpoint,
      model = model,
      promptVersion = prompt,
      preprocessVersion = preprocess,
    )

    assertThrows(IllegalArgumentException::class.java) { call(repoId = 0) }
    assertThrows(IllegalArgumentException::class.java) { call(blockHash = "  ") }
    assertThrows(IllegalArgumentException::class.java) { call(lang = " ") }
    assertThrows(IllegalArgumentException::class.java) { call(provider = " ") }
    assertThrows(IllegalArgumentException::class.java) { call(endpoint = " ") }
    assertThrows(IllegalArgumentException::class.java) { call(model = " ") }
    assertThrows(IllegalArgumentException::class.java) { call(prompt = 0) }
    assertThrows(IllegalArgumentException::class.java) { call(preprocess = 0) }
  }

  @Test
  fun searchAndAuthorKeys_rejectInvalidPagination() {
    assertThrows(IllegalArgumentException::class.java) { CacheKeys.searchCacheKey("q", 0, SearchSort.STARS) }
    assertThrows(IllegalArgumentException::class.java) { CacheKeys.searchCacheKey("q", 1, SearchSort.STARS, 101) }
    assertThrows(IllegalArgumentException::class.java) { CacheKeys.authorCacheKey("  ", 1, AuthorRepoSort.ALL) }
  }
}
