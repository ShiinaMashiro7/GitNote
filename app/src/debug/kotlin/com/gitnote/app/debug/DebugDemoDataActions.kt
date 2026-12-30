package com.gitnote.app.debug

import android.content.Context
import androidx.room.withTransaction
import com.gitnote.app.BuildConfig
import com.gitnote.app.app.DemoArtInterceptor
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.CacheKeys
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.common.HotPeriod
import com.gitnote.app.core.common.TextUtils
import com.gitnote.app.core.model.SearchSort
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.local.ReadmeCacheEntity
import com.gitnote.app.data.local.RepoCacheEntity
import com.gitnote.app.data.local.RepoHistoryEntity
import com.gitnote.app.data.local.SearchPageCacheEntity
import com.gitnote.app.domain.repository.DemoDataActions
import kotlinx.coroutines.CancellationException

/**
 * 仅 debug 构建的演示数据：使用 V2 原型的 14 个项目填充缓存式界面，
 * 不改账号/Star、不写真实网络结果。演示仓库 ID 位于 9_000_000_001..9_000_000_014，
 * "清除演示数据"只删除该区间及其搜索页缓存，不触碰用户的真实收藏/历史/设置。
 *
 * 数据全部来自 [DemoCatalog]（design/v2/prototype/app.js 提取）；"有更新"等状态是为展示 UI
 * 而构造的演示值，不代表真实 GitHub 数据。
 */
class DebugDemoDataActions(
  context: Context,
  private val db: GitNoteDatabase,
) : DemoDataActions {
  private val catalog: DemoCatalog by lazy { DemoCatalogLoader.load(context.applicationContext) }

  override val available: Boolean = BuildConfig.DEMO_SEED_AVAILABLE

  override suspend fun loadDemoData(): AppResult<Unit> =
    try {
      db.withTransaction {
        clearInternal()
        seed(catalog)
      }
      AppResult.Success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppResult.Failure(AppError.Unknown(e))
    }

  override suspend fun clearDemoData(): AppResult<Unit> =
    try {
      db.withTransaction { clearInternal() }
      AppResult.Success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      AppResult.Failure(AppError.Unknown(e))
    }

  private suspend fun seed(catalog: DemoCatalog) {
    val now = System.currentTimeMillis()
    val projects = catalog.projects.sortedBy { it.localId }
    val projectsById = projects.associateBy { it.localId }

    // 1) 仓库元数据
    db.repoDao().upsertRepos(projects.map { it.toEntity(now) })

    // 2) README（Markdown 文本；外侧以 SHA-256 前 40 位充当演示 content_sha）
    val readmeSha = mutableMapOf<Int, String>()
    for (p in projects) {
      val markdown = p.readmeMarkdown()
      val sha = CacheKeys.sha256Hex(markdown).take(40)
      readmeSha[p.localId] = sha
      db.readmeDao().saveReadme(
        ReadmeCacheEntity(
          repoId = demoRepoId(p.localId),
          contentSha = sha,
          branch = BRANCH,
          readmePath = "README.md",
          markdownText = markdown,
          contentBytes = TextUtils.utf8ByteCount(markdown),
          isTruncated = false,
          fetchedAt = now,
          lastUsedAt = now,
        ),
      )
    }

    // 3) 发现 7 个分类页与热门 4 个时间榜页（按已有演示项目本地筛选/排序，均为第 1 页）
    val byStars = projects.sortedByDescending { it.stars }
    for (category in DiscoverCategory.entries) {
      val selected =
        when (category) {
          DiscoverCategory.FOR_YOU -> byStars
          DiscoverCategory.AI_TOOLS -> byStars.filter { TAG_AI in it.tags }
          DiscoverCategory.PRODUCTIVITY -> byStars.filter { TAG_PRODUCTIVITY in it.tags }
          DiscoverCategory.LIFESTYLE -> byStars.filter { TAG_LIFESTYLE in it.tags }
          DiscoverCategory.DESIGN -> byStars.filter { TAG_DESIGN in it.tags }
          DiscoverCategory.DEVELOPMENT -> byStars.filter { TAG_DEVELOPMENT in it.tags }
          DiscoverCategory.FUN -> byStars.filter { TAG_FUN in it.tags }
          else -> continue
        }
      seedPage(
        query = FeedQueries.discoverQuery(category),
        sort = FeedQueries.discoverSort(category),
        repoIds = selected.map { demoRepoId(it.localId) },
        now = now,
      )
    }
    for (period in HotPeriod.entries) {
      seedPage(
        query = FeedQueries.hotQuery(period, now),
        sort = FeedQueries.hotSort(period),
        repoIds = byStars.map { demoRepoId(it.localId) },
        now = now,
      )
    }

    // 4) 本地收藏（V2 初始顺序 0,10,5,2,1,8,7,6）；越靠前 saved_at 越新
    val savedOrder = listOf(0, 10, 5, 2, 1, 8, 7, 6)
    savedOrder.forEachIndexed { index, localId ->
      db.localStateDao().setSaved(demoRepoId(localId), true, now - index * 60_000L)
    }

    // 5) 更新追踪：为演示“有新提交/README 更新”的仓库先写入旧基线，再写入新值，seen 保留旧值。
    val updatedIds = setOf(0, 10, 1, 3)
    for (localId in savedOrder) {
      val repoId = demoRepoId(localId)
      val sha = readmeSha[localId]
      if (localId in updatedIds) {
        // 追踪行由 setSaved 创建（created_at = now - index*60s），检查时间不能早于它：
        // 两次成功检查都用当前时间，第一次把 seen 设为旧 SHA，第二次把 latest 换成新 SHA。
        db.updateStateDao().applySuccessfulCheck(
          repoId = repoId,
          latestSha = demoSha("old", localId),
          latestCommitAt = now - 86_400_000L,
          latestReadmeSha = sha,
          now = now,
        )
        db.updateStateDao().applySuccessfulCheck(
          repoId = repoId,
          latestSha = demoSha("new", localId),
          latestCommitAt = now - 600_000L,
          latestReadmeSha = sha,
          now = now,
        )
      } else {
        db.updateStateDao().applySuccessfulCheck(
          repoId = repoId,
          latestSha = demoSha("cur", localId),
          latestCommitAt = now - 3_600_000L,
          latestReadmeSha = sha,
          now = now,
        )
      }
    }

    // 6) 最近看过（V2 初始历史 [2,4,3,0,6,5]，查看次数 1/2/3 循环）
    val historyIds = listOf(2, 4, 3, 0, 6, 5)
    val historyAgesMinutes = listOf(5L, 26L, 60L, 24L * 60L, 24L * 60L, 3L * 24L * 60L)
    historyIds.forEachIndexed { index, localId ->
      if (localId !in projectsById) return@forEachIndexed
      val lastViewedAt = now - historyAgesMinutes[index] * 60_000L
      db.historyDao().insertHistory(
        RepoHistoryEntity(
          repoId = demoRepoId(localId),
          firstViewedAt = lastViewedAt - 86_400_000L,
          lastViewedAt = lastViewedAt,
          viewCount = index % 3 + 1,
        ),
      )
    }
  }

  private suspend fun seedPage(query: String, sort: SearchSort, repoIds: List<Long>, now: Long) {
    val normalized = CacheKeys.normalizeQuery(query)
    val key = CacheKeys.searchCacheKey(normalized, 1, sort, FeedQueries.PER_PAGE)
    val page =
      SearchPageCacheEntity(
        cacheKey = key,
        queryText = normalized,
        page = 1,
        sort = sort.apiValue,
        perPage = FeedQueries.PER_PAGE,
        totalCount = repoIds.size,
        incompleteResults = false,
        fetchedAt = now,
        expiresAt = now + DEMO_FEED_TTL_MS,
      )
    db.searchDao().replacePageWithRepoIds(page, repoIds)
  }

  /** 只清理演示仓库（ID 区间）及其搜索页缓存、README、AI 缓存、历史、更新与本地状态。 */
  private suspend fun clearInternal() {
    val raw = db.openHelper.writableDatabase
    val args = arrayOf(DEMO_ID_START.toString(), DEMO_ID_END.toString())
    // 先删除引用了演示仓库的搜索页（级联清理 search_page_item）；不要留下空壳缓存页。
    raw.execSQL(
      "DELETE FROM search_page_cache WHERE cache_key IN " +
        "(SELECT DISTINCT cache_key FROM search_page_item WHERE repo_id BETWEEN ? AND ?)",
      args,
    )
    raw.execSQL("DELETE FROM repo_history WHERE repo_id BETWEEN ? AND ?", args)
    raw.execSQL("DELETE FROM repo_update_state WHERE repo_id BETWEEN ? AND ?", args)
    raw.execSQL("DELETE FROM star_state WHERE repo_id BETWEEN ? AND ?", args)
    raw.execSQL("DELETE FROM repo_note WHERE repo_id BETWEEN ? AND ?", args)
    raw.execSQL("DELETE FROM local_repo_state WHERE repo_id BETWEEN ? AND ?", args)
    // ai_result_cache 与 readme_cache 通过外键级联清理；显式删除更直观（兼容外键关闭的测试库）。
    raw.execSQL("DELETE FROM ai_result_cache WHERE repo_id BETWEEN ? AND ?", args)
    raw.execSQL("DELETE FROM readme_cache WHERE repo_id BETWEEN ? AND ?", args)
    raw.execSQL("DELETE FROM repo_cache WHERE repo_id BETWEEN ? AND ?", args)
  }

  private fun DemoProject.toEntity(now: Long): RepoCacheEntity {
    val pushedAt = now - (hoursAgo * 3_600_000.0).toLong()
    return RepoCacheEntity(
      repoId = demoRepoId(localId),
      fullName = "$ownerLogin/$name",
      ownerLogin = ownerLogin,
      repoName = name,
      description = descriptionZh,
      language = language,
      stargazersCount = stars,
      forksCount = (stars / 9).coerceAtLeast(0),
      topicsJson = TextUtils.encodeTopics(tags),
      defaultBranch = BRANCH,
      htmlUrl = "https://github.com/$ownerLogin/$name",
      licenseSpdx = "MIT",
      isArchived = false,
      coverUrl = DemoArtInterceptor.url(art),
      pushedAt = pushedAt,
      createdAt = now - 420L * 86_400_000L,
      updatedAt = pushedAt,
      fetchedAt = now,
      etag = null,
    )
  }

  private fun demoSha(kind: String, localId: Int): String =
    CacheKeys.sha256Hex("demo-$kind-$localId").take(40)

  companion object {
    const val DEMO_ID_START: Long = 9_000_000_001L
    const val DEMO_ID_END: Long = 9_000_000_099L
    private const val BRANCH = "main"
    private const val DEMO_FEED_TTL_MS: Long = 24 * 60 * 60 * 1000L
    private const val TAG_AI = "AI"
    private const val TAG_PRODUCTIVITY = "效率"
    private const val TAG_LIFESTYLE = "生活"
    private const val TAG_DESIGN = "设计"
    private const val TAG_DEVELOPMENT = "开发"
    private const val TAG_FUN = "趣味"

    fun demoRepoId(localId: Int): Long = DEMO_ID_START + localId.toLong()
  }
}
