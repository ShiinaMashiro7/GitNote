package com.gitnote.app.feature.author

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.Author
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.Repository
import java.util.Locale

/** 作者页排序栏的四个入口；排序只发生在已载入的仓库上。 */
enum class AuthorSortTab {
  STARS,
  UPDATED,
  NAME,
  ALL,
}

/**
 * 当前排序：选中的列 + 方向。
 * 默认最热/最近更新为降序，名称为升序；[AuthorSortTab.ALL] 保持仓库缓存给出的顺序。
 */
data class AuthorSort(
  val tab: AuthorSortTab = AuthorSortTab.STARS,
  val descending: Boolean = true,
) {
  companion object {
    fun defaultFor(tab: AuthorSortTab): AuthorSort =
      when (tab) {
        AuthorSortTab.STARS -> AuthorSort(tab, descending = true)
        AuthorSortTab.UPDATED -> AuthorSort(tab, descending = true)
        AuthorSortTab.NAME -> AuthorSort(tab, descending = false)
        AuthorSortTab.ALL -> AuthorSort(tab, descending = true)
      }
  }
}

/**
 * 点击某个排序 tab：点当前列则反转方向，点其他列则切到该列默认方向。
 * “全部”不区分方向，重复点击保持不变。
 */
fun AuthorSort.toggled(tab: AuthorSortTab): AuthorSort =
  when {
    tab == AuthorSortTab.ALL -> AuthorSort(tab = AuthorSortTab.ALL, descending = true)
    tab == this.tab -> copy(descending = !descending)
    else -> AuthorSort.defaultFor(tab)
  }

/** 最近更新时间：优先 pushedAt，缺失时回退 updatedAt，两者都缺失返回 null。 */
fun effectiveUpdatedAt(repo: Repository): Long? = repo.pushedAt ?: repo.updatedAt

/** 名称比较：忽略大小写，再用原始名称与 repoId 兜底，保证同值顺序稳定。 */
private val RepoNameComparator: Comparator<RepoCard> =
  compareBy<RepoCard> { it.repo.name.lowercase(Locale.ROOT) }
    .thenBy { it.repo.name }
    .thenBy { it.repo.id }

/** 时间比较：缺失值无论升序还是降序都排在最后。 */
private fun compareUpdatedAt(a: Long?, b: Long?, descending: Boolean): Int =
  when {
    a == null && b == null -> 0
    a == null -> 1
    b == null -> -1
    descending -> b.compareTo(a)
    else -> a.compareTo(b)
  }

/**
 * 对单个仓库组合排序键与名称稳定键；两个仓库在所有键上都相等时返回 0（由调用方稳定排序保持原序）。
 * 同值时始终按名称升序兜底（即使主键反转为降序）。
 */
fun compareAuthorRepos(a: RepoCard, b: RepoCard, sort: AuthorSort): Int {
  val primary =
    when (sort.tab) {
      AuthorSortTab.STARS -> {
        val byStars = a.repo.stars.compareTo(b.repo.stars)
        if (sort.descending) -byStars else byStars
      }
      AuthorSortTab.UPDATED -> compareUpdatedAt(effectiveUpdatedAt(a.repo), effectiveUpdatedAt(b.repo), sort.descending)
      AuthorSortTab.NAME -> {
        val byName = RepoNameComparator.compare(a, b)
        if (sort.descending) -byName else byName
      }
      AuthorSortTab.ALL -> 0
    }
  if (primary != 0) return primary
  if (sort.tab == AuthorSortTab.ALL) return 0
  return RepoNameComparator.compare(a, b)
}

/** 在已载入的仓库上本地排序；不修改入参。 */
fun sortAuthorRepos(cards: List<RepoCard>, sort: AuthorSort): List<RepoCard> {
  if (sort.tab == AuthorSortTab.ALL) return cards
  return cards.sortedWith { a, b -> compareAuthorRepos(a, b, sort) }
}

/**
 * 作者内搜索与语言筛选（排序前应用）：
 * 关键词忽略大小写与首尾空白，匹配名称、fullName、描述与 topics；语言精确匹配（忽略大小写）。
 */
fun filterAuthorRepos(cards: List<RepoCard>, query: String, language: String?): List<RepoCard> {
  val keyword = query.trim().removePrefix("@").lowercase(Locale.ROOT)
  val selectedLanguage = language?.trim()?.takeIf { it.isNotEmpty() }
  return cards.filter { card ->
    val repo = card.repo
    val matchesLanguage = selectedLanguage == null || repo.language?.equals(selectedLanguage, ignoreCase = true) == true
    val matchesKeyword =
      keyword.isEmpty() ||
        repo.name.lowercase(Locale.ROOT).contains(keyword) ||
        repo.fullName.lowercase(Locale.ROOT).contains(keyword) ||
        repo.description?.lowercase(Locale.ROOT)?.contains(keyword) == true ||
        repo.topics.any { it.lowercase(Locale.ROOT).contains(keyword) }
    matchesLanguage && matchesKeyword
  }
}

/** 已载入仓库里出现过的语言（去重、忽略大小写、按字母排序），用于渲染语言筛选胶囊。 */
fun availableLanguages(cards: List<RepoCard>): List<String> =
  cards
    .mapNotNull { it.repo.language?.trim()?.takeIf(String::isNotEmpty) }
    .distinctBy { it.lowercase(Locale.ROOT) }
    .sortedBy { it.lowercase(Locale.ROOT) }

/** 作者页 UI 状态。固定文案由 Composable 映射到 strings_detail.xml，不在状态里存中文。 */
data class AuthorUiState(
  val login: String,
  val author: Author? = null,
  val profileLoading: Boolean = true,
  val profileFailed: Boolean = false,
  val profileError: AppError? = null,
  val repos: List<RepoCard> = emptyList(),
  val loadedCount: Int = 0,
  val query: String = "",
  val language: String? = null,
  val sort: AuthorSort = AuthorSort(),
  val hasMore: Boolean = false,
  val loading: Boolean = true,
  val loadingMore: Boolean = false,
  val loadMoreFailed: Boolean = false,
  /** 加载更多失败的具体原因；页脚据此区分超时与离线等。 */
  val loadMoreError: AppError? = null,
  val refreshFailed: Boolean = false,
  val refreshError: AppError? = null,
  val initialLoadDone: Boolean = false,
) {
  val languages: List<String>
    get() = availableLanguages(repos)

  val hasActiveFilters: Boolean
    get() = query.isNotBlank() || language != null

  /** 筛选后、排序后的可见仓库列表。 */
  val visibleRepos: List<RepoCard>
    get() = sortAuthorRepos(filterAuthorRepos(repos, query, language), sort)

  /** 仓库列表是否已有缓存内容可展示。 */
  val hasRepos: Boolean
    get() = repos.isNotEmpty()
}
