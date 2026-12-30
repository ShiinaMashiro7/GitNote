package com.gitnote.app.domain.repository

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.common.HotPeriod
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.AiResult
import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.Author
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.CacheStats
import com.gitnote.app.core.model.CachedAiSummary
import com.gitnote.app.core.model.DeviceCode
import com.gitnote.app.core.model.DevicePollResult
import com.gitnote.app.core.model.HistoryItem
import com.gitnote.app.core.model.PageResult
import com.gitnote.app.core.model.Readme
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.Repository
import com.gitnote.app.core.model.SearchSort
import com.gitnote.app.core.model.SummaryFreshness
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.core.model.TranslationReadiness
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * GitNote 的唯一数据入口。所有界面通过 ViewModel/UseCase 调用这里；Room 是读取源，
 * 网络成功后才在事务中写库；凭证只在实现内部读取，不向 UI 暴露。
 */
interface GitNoteRepository {
  // ---- 发现 / 热门 / 搜索 ----
  /** 观察某查询指定页的本地结果（hidden=1 的仓库已过滤），按页内 position 排序。 */
  fun observeFeed(query: String, sort: SearchSort, page: Int): Flow<List<RepoCard>>

  /** 网络刷新一页并写库；同一查询并发刷新应合并，force=false 时遵循缓存 TTL。 */
  suspend fun refreshFeed(
    query: String,
    sort: SearchSort,
    page: Int,
    force: Boolean = false,
  ): AppResult<PageResult>

  /** 观察 GitHub Trending 榜单（每日/每周/每月）；ALL 没有对应榜单，返回空流。 */
  fun observeTrending(period: HotPeriod): Flow<List<RepoCard>>

  /**
   * 抓取 GitHub Trending 页面并写入本地缓存；没有分页，[PageResult.hasMore] 恒为 false。
   *
   * ALL 返回 Validation（不请求网络）；force=false 时遵循 15 分钟搜索页缓存 TTL。
   * 解析失败、网络/限流等错误返回 Failure，不清空旧缓存。新出现的仓库只写入页面可见的摘要字段，
   * `fetchedAt=0`，打开详情时会再补拉完整仓库元数据；已有仓库保留默认分支、封面、ETag 等字段。
   */
  suspend fun refreshTrending(period: HotPeriod, force: Boolean = false): AppResult<PageResult>

  suspend fun searchUsers(query: String): AppResult<List<Author>>

  suspend fun fetchAuthor(login: String): AppResult<Author>

  /** 作者仓库列表由 /users/{login}/repos 缓存而来；UI 可在已加载页上再做语言/搜索/名称排序。 */
  fun observeAuthorRepos(login: String, sort: AuthorRepoSort): Flow<List<RepoCard>>

  suspend fun refreshAuthorRepos(
    login: String,
    sort: AuthorRepoSort,
    page: Int,
    force: Boolean = false,
  ): AppResult<PageResult>

  // ---- 详情 / 历史 / 更新已读 ----
  fun observeRepoDetail(repoId: Long): Flow<RepoDetail?>

  suspend fun refreshRepo(repoId: Long, force: Boolean = false): AppResult<Repository>

  /** README 返回 null 表示仓库没有 README（有效结果）；网络失败返回 Failure。 */
  suspend fun refreshReadme(repoId: Long, force: Boolean = false): AppResult<Readme?>

  /** 成功展示详情后调用：按设置记录历史，并把已检查更新标记为已读。 */
  suspend fun onDetailOpened(repoId: Long)

  // ---- 本地收藏 / 隐藏 / 历史 ----
  fun observeSavedRepos(): Flow<List<RepoCard>>

  fun observeStarRepos(): Flow<List<RepoCard>>

  /**
   * 底部“收藏”角标的实时数量：本地收藏或 GitHub Star 中有更新的仓库数（同一仓库只计一次）。
   * 打开详情标记已读后减少，后续更新检查发现新的 commit/README SHA 后再增加。
   */
  fun observeLibraryUpdateCount(): Flow<Int>

  fun observeHiddenRepos(): Flow<List<RepoCard>>

  fun observeHistory(): Flow<List<HistoryItem>>

  suspend fun setSaved(repoId: Long, saved: Boolean): AppResult<Unit>

  suspend fun setHidden(repoId: Long, hidden: Boolean): AppResult<Unit>

  /**
   * 推荐里的“不感兴趣”：只记录推荐负反馈，不改变 Library 的隐藏列表。
   * 该仓库本身以后不再进入推荐，其主题/语言/type 作为轻微负向画像信号参与下一次推荐会话。
   */
  suspend fun dismissRecommendation(repoId: Long): AppResult<Unit>

  /** 撤销“不感兴趣”：恢复该仓库作为候选的资格，并移除对应的负向画像信号。 */
  suspend fun restoreRecommendation(repoId: Long): AppResult<Unit>

  /** 观察设置里“喜好设置”的有序类型数组；空数组表示自动推断。 */
  fun observeSelectedInterests(): Flow<List<DiscoverCategory>> = flowOf(emptyList())

  /**
   * 保存“喜好设置”的有序选择并丢弃当前推荐会话，使下一次“推荐”立即按新范围取候选。
   * 空数组表示恢复自动推断；最多 4 个类型；不影响主页频道数组与直接点分类 tab 的范围。
   */
  suspend fun setSelectedInterests(categories: List<DiscoverCategory>): AppResult<Unit> = AppResult.Success(Unit)

  /** 观察主页顶部频道数组（有序、不含“推荐”）；只影响主页 tab，不影响推荐算法。 */
  fun observeHomeChannels(): Flow<List<DiscoverCategory>> = flowOf(FeedQueries.DEFAULT_HOME_CHANNELS)

  /** 保存主页频道数组及其顺序，“推荐”固定显示。 */
  suspend fun setHomeChannels(channels: List<DiscoverCategory>): AppResult<Unit> = AppResult.Success(Unit)

  fun observeCustomTags(): Flow<List<DiscoverCategory>> = flowOf(emptyList())

  suspend fun addCustomTag(tag: DiscoverCategory): AppResult<Unit> =
    AppResult.Failure(AppError.Validation("无法添加标签"))

  suspend fun translateDiscoverTag(label: String): AppResult<String> =
    AppResult.Failure(AppError.NotConfigured)

  suspend fun removeHistory(repoId: Long)

  suspend fun clearHistory(): AppResult<Unit>

  // ---- 设置 ----
  fun observeSettings(): Flow<AppSettings>

  suspend fun setOnboardingCompleted(completed: Boolean)

  suspend fun completeOnboarding(interests: List<DiscoverCategory>, recordHistory: Boolean): AppResult<Unit> =
    AppResult.Failure(AppError.NotConfigured)

  suspend fun setRecordHistory(enabled: Boolean)

  /** 仅 debug 构建生效的调试日志开关；设置持久化，release 下不会输出。 */
  suspend fun setDebugLoggingEnabled(enabled: Boolean)

  /** 保存 App 内 HTTP 代理；启用时校验主机与端口，关闭时始终允许保存以便直接停用。 */
  suspend fun saveNetworkProxy(enabled: Boolean, host: String, port: Int): AppResult<Unit>

  /** 切换 README 翻译引擎（AI / 本地）；只影响后续翻译请求，已缓存译文不删除。 */
  suspend fun setTranslationEngine(engine: TranslationEngine)

  /** 设置全局默认翻译语言（AI 速览/翻译与本地翻译共用）；仅支持 zh-CN / en。 */
  suspend fun setTranslationTargetLanguage(language: String): AppResult<Unit>

  /** 开关“预翻译仓库描述”：只影响列表卡片是否自动翻译 description；不预生成 README/AI 速览。 */
  suspend fun setTranslateRepoDescriptions(enabled: Boolean)

  suspend fun addRecentSearch(query: String)

  suspend fun clearRecentSearches()

  // ---- GitHub 账号 / Device Flow / Star ----
  fun observeAccount(): Flow<Account?>

  suspend fun startDeviceFlow(): AppResult<DeviceCode>

  suspend fun pollDeviceFlow(deviceCode: String): AppResult<DevicePollResult>

  suspend fun refreshAccount(): AppResult<Account>

  suspend fun logout(): AppResult<Unit>

  /** 登录后按需 GET 对账单个仓库的 Star 状态；未登录返回 Unauthorized。 */
  suspend fun syncStarStatus(repoId: Long): AppResult<Unit>

  /** 把页面上“已确认 Star 值”改为目标值；成功后返回，失败时保留 failed 状态供重试。 */
  suspend fun setStar(repoId: Long, target: Boolean): AppResult<Unit>

  /** 重试当前 failed 的目标；无 failed 行返回 Success(Unit)。 */
  suspend fun retryStar(repoId: Long): AppResult<Unit>

  /** 取消失败重试，回到最后一次服务端确认状态。 */
  suspend fun cancelStarRetry(repoId: Long)

  /** 打开 Star 页/手动刷新时完整同步 GET /user/starred；部分失败不得删星标或写同步标记。 */
  suspend fun refreshStarredRepos(force: Boolean = false): AppResult<Unit>

  // ---- 更新检查 ----
  /** 检查被追踪仓库（本地收藏/已确认 Star）的 commit SHA + README SHA；返回成功检查数量。 */
  suspend fun refreshUpdates(force: Boolean = false): AppResult<Int>

  // ---- AI ----
  suspend fun saveAiConfig(baseUrl: String, model: String): AppResult<Unit>

  suspend fun setAiKey(apiKey: String): AppResult<Unit>

  suspend fun removeAiKey()

  /**
   * 获取 AI 端点当前可用的模型列表（OpenAI 兼容 `GET {baseUrl}/models`）。
   *
   * @param baseUrl 用户在设置页填写的 Base URL（必须为 https）。
   * @param apiKey 本次新输入的 Key；为 null/空时使用已保存的 Key。仅用于本次请求，不落盘、不记录。
   */
  suspend fun fetchAiModels(baseUrl: String, apiKey: String? = null): AppResult<List<String>>

  /**
   * 按当前模型/端点/README SHA 等查缓存；未命中返回 Success(null)。
   * README 摘要/翻译在 README 尚未加载时会先按需补拉（不要求 AI Key）：补拉失败原样返回，
   * 仓库确实没有 README 时返回 `Validation(AppError.README_MISSING)`。
   */
  suspend fun findCachedAi(task: AiTask, repoId: Long): AppResult<AiResult?>

  /**
   * 未命中时调用 AI；完整非空成功才缓存。取消/失败/空输出不得写缓存。
   * README 摘要/翻译在 Key/Base URL 校验通过后、计算缓存键前，若 README 尚未加载会先按需补拉：
   * 补拉失败原样返回，仓库确实没有 README 时返回 `Validation(AppError.README_MISSING)`；
   * 已存在的 README 不额外刷新。
   */
  suspend fun generateAi(task: AiTask, repoId: Long): AppResult<AiResult>

  /**
   * 只读本地最新一份 README 速览（不要求 README 已缓存、不发起 GitHub/AI 请求）。
   *
   * 优先返回与当前 README + 当前配置完全匹配的速览；否则返回当前目标语言下最新生成的一份，
   * 由 [configMatchesCurrent] 标明是否与当前配置一致。历史其他语言不参与主结果。
   */
  suspend fun latestCachedSummary(repoId: Long): AppResult<CachedAiSummary?>

  /**
   * 校验一份本地速览是否仍然适用。
   *
   * 顺序：先用本地当前 README SHA 与生成时的 `readme_sha` 比较；相同再轻量读取远端 README
   * 文件 SHA（只取 SHA，不下载正文，结果在内存中节流复用）。不调用 AI，不比较 AI 摘要正文。
   * 远端失败返回 [SummaryFreshness.remoteError]，而不是把结果误标为过期。
   */
  suspend fun checkSummaryFreshness(
    repoId: Long,
    cached: CachedAiSummary,
  ): AppResult<SummaryFreshness>

  /**
   * 用户显式点击“重新分析”：强制刷新 README（[forceReadmeRefresh]=true 时）并绕过 AI 缓存，
   * 用当前配置重新调用模型。成功后写入新缓存；失败不删除内存中正在展示的旧结果。
   */
  suspend fun regenerateSummary(
    repoId: Long,
    forceReadmeRefresh: Boolean,
  ): AppResult<AiResult>

  /**
   * 懒翻译单个 README 片段（块级缓存，不要求 README 行已存在，也不依赖整篇 README SHA）。
   *
   * @param blockHash 片段内容的 SHA-256（[MarkdownTranslationSection.contentHash] / `CacheKeys.sha256Hex(markdown)`）；
   *   同时作为缓存行的 source_sha 与缓存键的一部分。
   * @param markdown 片段原文；超过输入上限时直接返回 Validation，不截断。
   * 缓存命中返回 `cached=true` 且不记录用量；仅真实调用成功、输出非空且占位符完整还原时写入缓存并累计用量。
   */
  suspend fun translateReadmeBlock(repoId: Long, blockHash: String, markdown: String): AppResult<AiResult>

  /**
   * 只翻译单个仓库的 description（不含仓库名、README、AI 速览），使用当前翻译引擎与全局目标语言。
   *
   * AI 模式校验 Key 与 Base URL，真实调用成功后写入 `ai_result_cache`（task_kind=meta_translation）
   * 并计入 AI 用量；本地模式使用 ML Kit，缓存结果 `billable=false` 且不计用量。缓存命中不重复请求。
   * 配置变化（引擎/目标语言/模型/端点/Key 是否配置）由调用方按缓存键区分，避免误用旧译文。
   */
  suspend fun translateRepoDescription(repoId: Long, description: String): AppResult<AiResult>

  // ---- 本地离线翻译语言包（ML Kit） ----
  /** 已下载语言包（App 语言标签集合，如 zh-CN / en）。 */
  suspend fun localLanguagePackStates(): AppResult<Set<String>>

  /**
   * 只读检查当前翻译引擎是否具备发起翻译所需的依赖，不发起网络、AI 或模型调用。
   *
   * AI 引擎检查 API Key 是否已配置；本地引擎检查简体中文语言包是否已下载。
   * 检查本身失败（例如无法读取设置/语言包状态）时返回 [TranslationReadiness.READY]，
   * 交给真正的翻译请求给出具体错误，避免误拦截。
   */
  suspend fun translationReadiness(): TranslationReadiness

  /** 下载语言包；用户主动触发，不强制 Wi-Fi。下载由 Google Play 服务处理，不走 App 的 HTTP 代理。 */
  suspend fun downloadLocalLanguagePack(language: String): AppResult<Unit>

  /** 删除语言包；已缓存的译文不删除。 */
  suspend fun deleteLocalLanguagePack(language: String): AppResult<Unit>

  // ---- 缓存 / 个人数据 ----
  suspend fun clearCaches(): AppResult<Unit>

  /** 清除个人数据：用户表、缓存、DataStore 设置与 Keystore 凭证；实现还必须让 UI 能清 Coil。 */
  suspend fun clearPersonalData(): AppResult<Unit>

  suspend fun cacheStats(): AppResult<CacheStats>
}

/** 仅 debug 构建提供的演示数据入口；Release 中不显示、不播种。 */
interface DemoDataActions {
  val available: Boolean
  suspend fun loadDemoData(): AppResult<Unit>
  suspend fun clearDemoData(): AppResult<Unit>
}
