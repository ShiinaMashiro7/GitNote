package com.gitnote.app.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gitnote.app.core.common.TextUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** README 换 SHA 级联旧 AI 缓存、AI 缓存 key 查找/touch/insert、组合外键与 upsert 不误删缓存。 */
@RunWith(AndroidJUnit4::class)
class ReadmeAndAiCacheTest {
  private lateinit var context: Context
  private lateinit var db: GitNoteDatabase

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = GitNoteDatabase.buildInMemory(context)
  }

  @After
  fun tearDown() {
    db.close()
  }

  private suspend fun seedRepos(vararg ids: Long) {
    for (id in ids) db.repoDao().insertRepo(Fixtures.repo(id))
  }

  @Test
  fun saveReadme_insertsAndSameShaUpdatesWithoutTouchingAiCache(): Unit = runBlocking {
    seedRepos(1)
    val t = Fixtures.T0
    db.readmeDao().saveReadme(
      Fixtures.readme(1, Fixtures.README_SHA_A, markdown = "# A", fetchedAt = t, lastUsedAt = t + 5),
    )
    var r = db.readmeDao().getReadme(1)!!
    assertEquals(Fixtures.README_SHA_A, r.contentSha)
    assertEquals("# A", r.markdownText)
    assertEquals(3, r.contentBytes)
    assertEquals("README.md", r.readmePath)
    assertEquals("main", r.branch)
    assertFalse(r.isTruncated)
    assertEquals(t, r.fetchedAt)
    assertEquals(t + 5, r.lastUsedAt)
    assertEquals(1, db.readmeDao().countReadmes())
    assertEquals(r, db.readmeDao().observeReadme(1).first())
    assertEquals(Fixtures.README_SHA_A, db.readmeDao().getReadmeSha(1))

    val summary = Fixtures.aiSummary("1".repeat(64), 1, Fixtures.README_SHA_A)
    val translation = Fixtures.aiTranslation("2".repeat(64), 1, Fixtures.README_SHA_A)
    val meta = Fixtures.aiMeta("3".repeat(64), 1)
    db.aiCacheDao().insert(summary)
    db.aiCacheDao().insert(translation)
    db.aiCacheDao().insert(meta)

    // 刷新到同一 SHA：原地更新文本/时间；last_used_at 取新旧最大值，不回退
    db.readmeDao().saveReadme(
      Fixtures.readme(
        1, Fixtures.README_SHA_A, path = "docs/README.md", markdown = "# A2",
        fetchedAt = t + 10, lastUsedAt = t + 2,
      ),
    )
    r = db.readmeDao().getReadme(1)!!
    assertEquals("# A2", r.markdownText)
    assertEquals(4, r.contentBytes)
    assertEquals("docs/README.md", r.readmePath)
    assertEquals(t + 10, r.fetchedAt)
    // last_used_at = max(旧 t+5, 新 t+2, 新 fetched_at t+10) = t+10，保持 last_used_at >= fetched_at
    assertEquals(t + 10, r.lastUsedAt)
    assertEquals(1, db.readmeDao().countReadmes())
    // 同 SHA 刷新不清 AI 缓存
    assertEquals("总结", db.aiCacheDao().findOutput(summary.cacheKey))
    assertEquals("translated", db.aiCacheDao().findOutput(translation.cacheKey))
    assertEquals("标题翻译", db.aiCacheDao().findOutput(meta.cacheKey))

    // last_used_at 前进
    db.readmeDao().saveReadme(
      Fixtures.readme(1, Fixtures.README_SHA_A, markdown = "# A3", fetchedAt = t + 10, lastUsedAt = t + 30),
    )
    r = db.readmeDao().getReadme(1)!!
    assertEquals(t + 30, r.lastUsedAt)
    assertEquals(4, r.contentBytes)
    assertEquals(1, db.readmeDao().touchReadme(1, t + 40))
    assertEquals(t + 40, db.readmeDao().getReadme(1)!!.lastUsedAt)
    assertEquals(0, db.readmeDao().touchReadme(999, t + 40))

    // 截断标记与字节数一致写入（多字节文本以 TextUtils 的结果为准）
    val truncated = TextUtils.truncateReadme("你好" + "x".repeat(20), maxCodePoints = 2, maxBytes = 100)
    assertTrue(truncated.isTruncated)
    db.readmeDao().saveReadme(
      Fixtures.readme(
        1, Fixtures.README_SHA_A, markdown = truncated.text, contentBytes = truncated.contentBytes,
        isTruncated = truncated.isTruncated, fetchedAt = t + 50, lastUsedAt = t + 50,
      ),
    )
    r = db.readmeDao().getReadme(1)!!
    assertTrue(r.isTruncated)
    assertEquals("你好", r.markdownText)
    assertEquals(6, r.contentBytes)
    assertEquals(t + 50, r.lastUsedAt)
  }

  @Test
  fun saveReadme_changedSha_deletesOldRow_cascadesOldReadmeAiCache_keepsMeta(): Unit = runBlocking {
    seedRepos(1, 2)
    val t = Fixtures.T0
    db.readmeDao().saveReadme(Fixtures.readme(1, Fixtures.README_SHA_A, markdown = "# A"))
    val summaryA = Fixtures.aiSummary("1".repeat(64), 1, Fixtures.README_SHA_A)
    val translationA = Fixtures.aiTranslation("2".repeat(64), 1, Fixtures.README_SHA_A)
    val meta = Fixtures.aiMeta("3".repeat(64), 1)
    db.aiCacheDao().insert(summaryA)
    db.aiCacheDao().insert(translationA)
    db.aiCacheDao().insert(meta)

    // 换 SHA：同事务先删旧 README 行（组合外键级联旧 README 类 AI 结果）再插入新行
    db.readmeDao().saveReadme(Fixtures.readme(1, Fixtures.README_SHA_B, markdown = "# B"))
    assertEquals(Fixtures.README_SHA_B, db.readmeDao().getReadme(1)!!.contentSha)
    assertEquals("# B", db.readmeDao().getReadme(1)!!.markdownText)
    assertEquals(1, db.readmeDao().countReadmes())
    assertNull(db.aiCacheDao().find(summaryA.cacheKey))
    assertNull(db.aiCacheDao().find(translationA.cacheKey))
    assertNotNull(db.aiCacheDao().find(meta.cacheKey)) // meta_translation 不依赖 README
    assertEquals(1, db.aiCacheDao().count())

    // 旧 SHA 的 AI 行不再允许写入（组合外键要求匹配当前 README）
    assertThrows(SQLiteConstraintException::class.java) {
      runBlocking { db.aiCacheDao().insert(summaryA) }
    }
    assertNull(db.aiCacheDao().find(summaryA.cacheKey))

    // 新 SHA 的 README 类 AI 结果可正常写入并命中
    val summaryB = summaryA.copy(
      cacheKey = "9".repeat(64),
      readmeSha = Fixtures.README_SHA_B,
      sourceSha = Fixtures.README_SHA_B,
      outputText = "新总结",
    )
    db.aiCacheDao().insert(summaryB)
    assertEquals("新总结", db.aiCacheDao().findOutput(summaryB.cacheKey))

    // 删除 README：级联 README 类 AI，meta 保留
    assertEquals(1, db.readmeDao().deleteReadme(1))
    assertNull(db.readmeDao().getReadme(1))
    assertNull(db.aiCacheDao().find(summaryB.cacheKey))
    assertNotNull(db.aiCacheDao().find(meta.cacheKey))
    assertEquals(1, db.aiCacheDao().count())
    // 再次刷新 README 不受旧 AI 行影响
    db.readmeDao().saveReadme(Fixtures.readme(1, Fixtures.README_SHA_A))
    assertEquals(1, db.readmeDao().countReadmes())
    assertNotNull(db.aiCacheDao().find(meta.cacheKey))
    RawSql.assertForeignKeyCheckClean(db)

    // 删除 repo_cache：其 README 与全部 AI（含 meta）级联删除（这里 repo 2 无用户数据）
    runBlocking { db.readmeDao().saveReadme(Fixtures.readme(2, Fixtures.README_SHA_A)) }
    val meta2 = Fixtures.aiMeta("4".repeat(64), 2)
    db.aiCacheDao().insert(meta2)
    assertEquals(1, db.repoDao().deleteRepo(2))
    assertNull(db.readmeDao().getReadme(2))
    assertNull(db.aiCacheDao().find(meta2.cacheKey))
    RawSql.assertForeignKeyCheckClean(db)
  }

  @Test
  fun aiCache_findAndTouch_insertAndReplace_byCacheKey(): Unit = runBlocking {
    seedRepos(1)
    val t = Fixtures.T0
    val key = "a".repeat(64)
    val meta = Fixtures.aiMeta(key, 1, createdAt = t, lastUsedAt = t + 5, outputText = " 摘要 ")
    db.aiCacheDao().insert(meta)
    assertEquals(" 摘要 ", db.aiCacheDao().findOutput(key))

    // 命中即 touch：last_used_at 前移；返回完整行
    val hit = db.aiCacheDao().findAndTouch(key, t + 20)
    assertEquals(meta.copy(lastUsedAt = t + 20), hit)
    assertEquals(t + 20, db.aiCacheDao().find(key)!!.lastUsedAt)

    // 传入更早的 now 不回退 last_used_at（避免破坏 last_used_at >= created_at）
    assertEquals(t + 20, db.aiCacheDao().findAndTouch(key, t + 10)!!.lastUsedAt)
    assertEquals(t + 20, db.aiCacheDao().find(key)!!.lastUsedAt)
    assertNull(db.aiCacheDao().findAndTouch("missing", t + 30))
    assertEquals(0, db.aiCacheDao().touch("missing", t + 30))

    // 同一 cache_key 重写为 REPLACE
    db.aiCacheDao().insert(meta.copy(outputText = "new", tokensIn = 5, tokensOut = 6))
    val row = db.aiCacheDao().find(key)!!
    assertEquals("new", row.outputText)
    assertEquals(5, row.tokensIn)
    assertEquals(6, row.tokensOut)
    assertEquals(t + 5, row.lastUsedAt)
    assertEquals(1, db.aiCacheDao().count())

    // 从未 touch 过的旧 created_at 行，findAndTouch 不会把 last_used_at 写小
    val olderKey = "b".repeat(64)
    db.aiCacheDao().insert(Fixtures.aiMeta(olderKey, 1, createdAt = t + 100, lastUsedAt = t + 100))
    assertEquals(t + 100, db.aiCacheDao().findAndTouch(olderKey, t + 50)!!.lastUsedAt)
    assertEquals(t + 100, db.aiCacheDao().find(olderKey)!!.lastUsedAt)
  }

  @Test
  fun aiCache_meta_translation_doesNotNeedReadme_andDeleteHelpersWork(): Unit = runBlocking {
    seedRepos(1, 2)
    // 没有任何 README 的仓库也能写 meta_translation（readme_sha = NULL，组合外键跳过）
    val meta1 = Fixtures.aiMeta("1".repeat(64), 1)
    val meta2 = Fixtures.aiMeta("2".repeat(64), 2)
    db.aiCacheDao().insert(meta1)
    db.aiCacheDao().insert(meta2)
    assertEquals(2, db.aiCacheDao().count())

    assertEquals(1, db.aiCacheDao().delete(meta1.cacheKey))
    assertNull(db.aiCacheDao().find(meta1.cacheKey))
    assertEquals(0, db.aiCacheDao().delete(meta1.cacheKey))
    assertEquals(1, db.aiCacheDao().deleteForRepo(2))
    assertEquals(0, db.aiCacheDao().count())
    RawSql.assertForeignKeyCheckClean(db)
  }

  @Test
  fun upsertRepo_doesNotCascadeDeleteReadmeOrAiCache(): Unit = runBlocking {
    seedRepos(1)
    val t = Fixtures.T0
    db.readmeDao().saveReadme(Fixtures.readme(1, Fixtures.README_SHA_A))
    val summary = Fixtures.aiSummary("4".repeat(64), 1, Fixtures.README_SHA_A)
    val meta = Fixtures.aiMeta("5".repeat(64), 1)
    db.aiCacheDao().insert(summary)
    db.aiCacheDao().insert(meta)

    // 按 repo_id upsert：不能用 INSERT OR REPLACE（会触发 ON DELETE CASCADE 删掉 README/AI）
    db.repoDao().upsertRepo(
      Fixtures.repo(1, description = "New description", stars = 999, fetchedAt = t + 100, etag = "W/\"new\""),
    )
    val repo = db.repoDao().getRepo(1)!!
    assertEquals("New description", repo.description)
    assertEquals(999, repo.stargazersCount)
    assertEquals(t + 100, repo.fetchedAt)
    assertEquals("W/\"new\"", repo.etag)
    assertNotNull(db.readmeDao().getReadme(1))
    assertNotNull(db.aiCacheDao().find(summary.cacheKey))
    assertNotNull(db.aiCacheDao().find(meta.cacheKey))
    assertEquals(2, db.aiCacheDao().count())

    // 批量 upsert：既更新既有仓库又插入新仓库；缓存仍保留
    db.repoDao().upsertRepos(
      listOf(
        Fixtures.repo(1, description = "Batch updated", fetchedAt = t + 200),
        Fixtures.repo(2, fullName = "owner/batch", repoName = "batch", htmlUrl = "https://github.com/owner/batch"),
      ),
    )
    assertEquals("Batch updated", db.repoDao().getRepo(1)!!.description)
    assertNotNull(db.repoDao().getRepo(2))
    assertNotNull(db.readmeDao().getReadme(1))
    assertNotNull(db.aiCacheDao().find(summary.cacheKey))
    assertEquals(2, db.repoDao().countRepos())
  }
}
