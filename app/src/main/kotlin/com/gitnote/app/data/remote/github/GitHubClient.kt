package com.gitnote.app.data.remote.github

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.HotPeriod
import com.gitnote.app.core.common.ReadmePreference
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.Author
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.Repository
import com.gitnote.app.core.model.SearchSort
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 由上层注入的 Token 提供者（通常从 Android Keystore 读取）。
 * 实现方与调用方都不得打印 token；本客户端只把它放进 Authorization 请求头。
 */
fun interface TokenProvider {
  suspend fun token(): String?
}

/**
 * GitHub REST 客户端（公共读取 + 登录态读取 + Star 读写）。
 *
 * 约定：
 * - 成功/失败统一返回 [AppResult]；错误文本不含 token、请求头或响应正文。
 * - 公开接口在 tokenProvider 有值时也会带 Authorization（更高配额）；没有 token 时不带。
 * - 需要登录的接口（/user、/user/starred...）在没有 token 时直接返回 Unauthorized，不发请求。
 * - 仓库详情支持 ETag 条件请求：用 [getRepoConditional] 传上次保存的 etag；
 *   304 返回 [GitHubConditional.NotModified]，由上层只刷新 fetchedAt 与 etag。
 * - 分页结果（[GitHubPage]）的 hasMore 优先看 `Link rel="next"`，没有 Link 头时回退 `items.size >= perPage`。
 */
class GitHubClient(
  private val httpClient: OkHttpClient,
  baseUrl: String = DEFAULT_BASE_URL,
  private val tokenProvider: TokenProvider? = null,
  private val timeProvider: TimeProvider = TimeProvider.System,
  private val json: Json = defaultJson(),
  /** GitHub 网页（Trending 等）的根地址；仅抓取 HTML 时使用，不带 API Accept/Authorization。 */
  webBaseUrl: String = DEFAULT_WEB_BASE_URL,
) {
  private val apiBaseUrl: String = baseUrl.trim().trimEnd('/')
  private val webBaseRoot: String = webBaseUrl.trim().trimEnd('/')

  // ---------------------------------------------------------------------------
  // 发现 / 搜索 / 作者
  // ---------------------------------------------------------------------------

  /**
   * 搜索仓库：GET /search/repositories?q=...&page=...&per_page=...
   * BEST_MATCH 不发送 sort/order；STARS/UPDATED 追加 `sort=stars|updated&order=desc`。
   * 返回 [GitHubPage]（含 totalCount、incompleteResults、Link/条数推断的 hasMore）。
   */
  suspend fun searchRepos(
    query: String,
    sort: SearchSort,
    page: Int,
    perPage: Int = DEFAULT_PER_PAGE,
  ): AppResult<GitHubPage> {
    validatePaging(page, perPage)?.let { return AppResult.Failure(it) }
    val params = buildList {
      add("q" to query)
      when (sort) {
        SearchSort.BEST_MATCH -> Unit
        SearchSort.STARS -> {
          add("sort" to "stars")
          add("order" to "desc")
        }
        SearchSort.UPDATED -> {
          add("sort" to "updated")
          add("order" to "desc")
        }
      }
      add("page" to page.toString())
      add("per_page" to perPage.toString())
    }
    val url = urlFor(listOf("search", "repositories"), params) ?: return invalidBaseUrlFailure()
    val token = resolveToken(null)
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubSearchReposDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return mapPage(
      items = dto.items,
      totalCount = dto.totalCount,
      incompleteResults = dto.incompleteResults,
      perPage = perPage,
      response = response,
    )
  }

  /**
   * 获取 GitHub Trending 仓库榜单：GET {webBaseUrl}/trending?since=daily|weekly|monthly。
   *
   * 这是网页 HTML 抓取（GitHub 没有官方 Trending API），只请求每日/每周/每月；
   * [HotPeriod.ALL] 没有对应榜单，直接返回 Validation。响应不是 2xx、解析不到任何仓库时返回 Failure，
   * 上层据此保留旧缓存。请求故意不携带 API Accept / Authorization，避免把网页请求伪装成 REST。
   */
  suspend fun getTrending(period: HotPeriod): AppResult<List<TrendingRepo>> {
    val since =
      when (period) {
        HotPeriod.TODAY -> "daily"
        HotPeriod.WEEK -> "weekly"
        HotPeriod.MONTH -> "monthly"
        HotPeriod.ALL -> return AppResult.Failure(AppError.Validation("GitHub Trending 没有“总共”榜"))
      }
    val base = webBaseRoot.toHttpUrlOrNull() ?: return AppResult.Failure(AppError.Validation("GitHub 网页地址无效"))
    val url =
      base.newBuilder()
        .query(null)
        .fragment(null)
        .addPathSegment("trending")
        .addQueryParameter("since", since)
        .build()
    val request =
      Request.Builder()
        .url(url)
        .header("Accept", "text/html,application/xhtml+xml")
        .header("User-Agent", USER_AGENT)
        .get()
        .build()
    val response =
      when (val result = executeGitHubRequest(httpClient, request)) {
        is AppResult.Failure -> return result
        is AppResult.Success -> result.value
      }
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token = null))
    val repos = GitHubTrendingParser.parse(response.body)
    if (repos.isEmpty()) {
      return AppResult.Failure(AppError.Validation("GitHub Trending 页面解析失败（可能页面结构已调整）"))
    }
    return AppResult.Success(repos)
  }

  /** 搜索用户：GET /search/users?q=...（返回 items 中的 Author 列表）。 */
  suspend fun searchUsers(
    query: String,
    page: Int = 1,
    perPage: Int = 20,
  ): AppResult<List<Author>> {
    validatePaging(page, perPage)?.let { return AppResult.Failure(it) }
    val url = urlFor(
      listOf("search", "users"),
      listOf("q" to query, "page" to page.toString(), "per_page" to perPage.toString()),
    ) ?: return invalidBaseUrlFailure()
    val token = resolveToken(null)
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubSearchUsersDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return parseMapped { dto.items.map { it.toAuthorOrThrow() } }
  }

  /** 用户资料：GET /users/{login}。404 → NotFound。 */
  suspend fun getUser(login: String): AppResult<Author> {
    validateLogin(login)?.let { return AppResult.Failure(it) }
    val url = urlFor(listOf("users", login.trim())) ?: return invalidBaseUrlFailure()
    val token = resolveToken(null)
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubUserDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return parseMapped { dto.toAuthorOrThrow() }
  }

  /**
   * 作者仓库：GET /users/{login}/repos?page=...&per_page=...
   *
   * GitHub 该端点只原生支持 created / updated / pushed / full_name：
   * - [AuthorRepoSort.ALL]：不发送 sort（GitHub 默认顺序）。
   * - [AuthorRepoSort.UPDATED]：sort=updated&direction=desc。
   * - [AuthorRepoSort.STARS]：按枚举 apiValue 发送 sort=stars&direction=desc；
   *   注意 GitHub 当前会接受但忽略 `sort=stars`（仍返回默认顺序），
   *   真正的全局“最热”排序需由 Repository 用 Search API（q=user:login&sort=stars）或本地排序实现。
   * 返回数组；hasMore 优先 Link rel="next"，否则 items.size >= perPage。
   */
  suspend fun getUserRepos(
    login: String,
    sort: AuthorRepoSort,
    page: Int,
    perPage: Int = DEFAULT_PER_PAGE,
  ): AppResult<GitHubPage> {
    validatePaging(page, perPage)?.let { return AppResult.Failure(it) }
    validateLogin(login)?.let { return AppResult.Failure(it) }
    val params = buildList {
      when (sort) {
        AuthorRepoSort.ALL -> Unit
        AuthorRepoSort.STARS -> {
          add("sort" to "stars")
          add("direction" to "desc")
        }
        AuthorRepoSort.UPDATED -> {
          add("sort" to "updated")
          add("direction" to "desc")
        }
      }
      add("page" to page.toString())
      add("per_page" to perPage.toString())
    }
    val url = urlFor(listOf("users", login.trim(), "repos"), params) ?: return invalidBaseUrlFailure()
    val token = resolveToken(null)
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val items = when (
      val parsed = parseGitHubJson(
        json,
        response.body,
        ListSerializer(GitHubRepoDto.serializer()),
      )
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return mapPage(
      items = items,
      totalCount = null,
      incompleteResults = false,
      perPage = perPage,
      response = response,
    )
  }

  // ---------------------------------------------------------------------------
  // 仓库详情 / ETag 条件请求
  // ---------------------------------------------------------------------------

  /** 仓库详情：GET /repos/{owner}/{repo}；返回值的 etag 为响应头 ETag（缺省 null）。 */
  suspend fun getRepo(owner: String, repo: String): AppResult<Repository> {
    return when (val result = fetchRepo(owner, repo, etag = null)) {
      is AppResult.Success -> when (val conditional = result.value) {
        is GitHubConditional.Fetched -> AppResult.Success(conditional.value)
        is GitHubConditional.NotModified -> AppResult.Failure(AppError.Validation("意外的 304 响应"))
      }
      is AppResult.Failure -> result
    }
  }

  /**
   * 带 ETag 的仓库详情：GET /repos/{owner}/{repo} + `If-None-Match: etag`。
   *
   * - 304 → Success(GitHubConditional.NotModified(etag = 响应 ETag ?: 传入 etag, checkedAt = now))
   * - 200 → Success(GitHubConditional.Fetched(value = Repository(含 etag), etag = 响应 ETag))
   * - 404/401/限流/5xx 等 → Failure(AppError)
   */
  suspend fun getRepoConditional(
    owner: String,
    repo: String,
    etag: String?,
  ): AppResult<GitHubConditional<Repository>> = fetchRepo(owner, repo, etag)

  /** 按 GitHub 数字仓库 ID 取详情：GET /repositories/{repoId}；返回值带响应 ETag。 */
  suspend fun getRepoById(repoId: Long): AppResult<Repository> {
    if (repoId <= 0L) return AppResult.Failure(AppError.Validation("仓库 ID 无效"))
    val url = urlFor(listOf("repositories", repoId.toString())) ?: return invalidBaseUrlFailure()
    val token = resolveToken(null)
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubRepoDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    val fetchedAt = timeProvider.now()
    val etag = response.etag()
    return parseMapped { dto.toRepository(fetchedAt = fetchedAt, etag = etag) }
  }

  // ---------------------------------------------------------------------------
  // README / 最新 commit
  // ---------------------------------------------------------------------------

  /**
   * README：优先选择仓库根目录的中文 README，再回退默认 README 与旧的 /readme 行为。
   *
   * 1. `GET /repos/{owner}/{repo}/contents?ref={branch}` 取根目录条目；只把 `type == "file"` 的
   *    name 交给 [ReadmePreference.choose]（简体中文 > 繁体中文 > 默认 README）。
   * 2. 选中文件后 `GET /repos/{owner}/{repo}/contents/{name 分段}?ref={branch}` 取内容，
   *    解析为 [GitHubReadmeDto] 并用 [decodeReadme] 校验 sha/encoding/base64。
   * 3. 根目录没有可识别的 README（包括只有 `.github`/`docs` 目录）、根目录 contents 404、
   *    或选中文件内容请求 404 时，回退到 `GET /repos/{owner}/{repo}/readme?ref={branch}`
   *    以保留 `.github/README.md`、`docs/README.md` 等旧行为。
   *
   * 404 回退后仍没有 README → Success(null)。其它错误（401/403 限流/5xx/网络/非法 JSON/
   * 编码不支持/解码失败）→ Failure，不静默当成“无 README”。
   */
  suspend fun getReadme(owner: String, repo: String, branch: String): AppResult<GitHubReadme?> {
    validateRepoTarget(owner, repo)?.let { return AppResult.Failure(it) }
    val ref = branch.trim()
    if (ref.isEmpty()) return AppResult.Failure(AppError.Validation("分支不能为空"))
    val normalizedOwner = owner.trim()
    val normalizedRepo = repo.trim()
    val token = resolveToken(null)

    val contentsUrl = urlFor(
      listOf("repos", normalizedOwner, normalizedRepo, "contents"),
      listOf("ref" to ref),
    ) ?: return invalidBaseUrlFailure()
    val contentsResponse = when (val result = get(contentsUrl, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    // 根目录列表 404（空仓库/分支不存在等）→ 回退旧的 /readme，由它决定是 Success(null) 还是错误。
    if (contentsResponse.code == 404) {
      return fetchReadmeFallback(normalizedOwner, normalizedRepo, ref, token)
    }
    if (contentsResponse.code !in 200..299) {
      return AppResult.Failure(errorFor(contentsResponse, token))
    }
    val rootEntries = when (
      val parsed = parseGitHubJson(
        json,
        contentsResponse.body,
        ListSerializer(GitHubContentDto.serializer()),
      )
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    val selectedName = ReadmePreference.choose(
      rootEntries.filter { it.type == "file" }.mapNotNull { it.name },
    ) ?: return fetchReadmeFallback(normalizedOwner, normalizedRepo, ref, token)

    // 选中文件位于仓库根目录；按 "/" 分段交给 addPathSegment，逐段正确编码。
    val fileUrl = urlFor(
      listOf("repos", normalizedOwner, normalizedRepo, "contents") + selectedName.split('/'),
      listOf("ref" to ref),
    ) ?: return invalidBaseUrlFailure()
    val fileResponse = when (val result = get(fileUrl, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    // 列表与内容请求之间文件被删 → 回退旧 /readme（可能找到 .github 或 docs 下的 README）。
    if (fileResponse.code == 404) {
      return fetchReadmeFallback(normalizedOwner, normalizedRepo, ref, token)
    }
    if (fileResponse.code !in 200..299) {
      return AppResult.Failure(errorFor(fileResponse, token))
    }
    val dto = when (
      val parsed = parseGitHubJson(json, fileResponse.body, GitHubReadmeDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return decodeReadme(dto, branch = ref)
  }

  /**
   * 轻量读取 README 当前 SHA，用于 AI 速览新鲜度校验；不下载 README 正文、不写本地缓存。
   *
   * 选择顺序与 [getReadme] 保持一致：先根目录 contents 选 README 并直接取该条目的 `sha`；
   * 根目录无 README/404 或选中文件没有 `sha` 时回退 `/readme`，仍只解析 `sha`。
   * 成功返回 SHA；`Success(null)` 表示仓库没有 README；其它错误原样返回（不误报为无 README）。
   * 常见情况只消耗 1 次 GitHub 请求（根目录列表或 `/readme`）。
   */
  suspend fun getReadmeMeta(owner: String, repo: String, branch: String): AppResult<String?> {
    validateRepoTarget(owner, repo)?.let { return AppResult.Failure(it) }
    val ref = branch.trim()
    if (ref.isEmpty()) return AppResult.Failure(AppError.Validation("分支不能为空"))
    val normalizedOwner = owner.trim()
    val normalizedRepo = repo.trim()
    val token = resolveToken(null)

    val contentsUrl = urlFor(
      listOf("repos", normalizedOwner, normalizedRepo, "contents"),
      listOf("ref" to ref),
    ) ?: return invalidBaseUrlFailure()
    val contentsResponse = when (val result = get(contentsUrl, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (contentsResponse.code == 404) {
      return fetchReadmeMetaFallback(normalizedOwner, normalizedRepo, ref, token)
    }
    if (contentsResponse.code !in 200..299) {
      return AppResult.Failure(errorFor(contentsResponse, token))
    }
    val rootEntries = when (
      val parsed = parseGitHubJson(
        json,
        contentsResponse.body,
        ListSerializer(GitHubContentDto.serializer()),
      )
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    val files = rootEntries.filter { it.type == "file" }
    val selectedName = ReadmePreference.choose(files.mapNotNull { it.name })
      ?: return fetchReadmeMetaFallback(normalizedOwner, normalizedRepo, ref, token)
    val rootSha = files.firstOrNull { it.name == selectedName }?.sha?.trim()
    if (!rootSha.isNullOrEmpty()) return validateReadmeMetaSha(rootSha)
    // 根目录条目缺少 sha 时，只请求选中文件以取 sha；仍不读取/解码正文。
    val fileUrl = urlFor(
      listOf("repos", normalizedOwner, normalizedRepo, "contents") + selectedName.split('/'),
      listOf("ref" to ref),
    ) ?: return invalidBaseUrlFailure()
    val fileResponse = when (val result = get(fileUrl, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (fileResponse.code == 404) {
      return fetchReadmeMetaFallback(normalizedOwner, normalizedRepo, ref, token)
    }
    if (fileResponse.code !in 200..299) {
      return AppResult.Failure(errorFor(fileResponse, token))
    }
    val dto = when (
      val parsed = parseGitHubJson(json, fileResponse.body, GitHubReadmeDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return validateReadmeMetaSha(dto.sha)
  }

  private suspend fun fetchReadmeMetaFallback(
    owner: String,
    repo: String,
    ref: String,
    token: String?,
  ): AppResult<String?> {
    val url = urlFor(
      listOf("repos", owner, repo, "readme"),
      listOf("ref" to ref),
    ) ?: return invalidBaseUrlFailure()
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code == 404) return AppResult.Success(null)
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubReadmeDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return validateReadmeMetaSha(dto.sha)
  }

  private fun validateReadmeMetaSha(raw: String?): AppResult<String?> {
    val sha = raw?.trim().orEmpty()
    if (sha.length !in 40..64) return AppResult.Failure(AppError.Validation("README 校验值无效"))
    return AppResult.Success(sha)
  }

  /** 旧的 README 端点：`GET /repos/{owner}/{repo}/readme?ref={branch}`；404 → Success(null)。 */
  private suspend fun fetchReadmeFallback(
    owner: String,
    repo: String,
    ref: String,
    token: String?,
  ): AppResult<GitHubReadme?> {
    val url = urlFor(
      listOf("repos", owner, repo, "readme"),
      listOf("ref" to ref),
    ) ?: return invalidBaseUrlFailure()
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code == 404) return AppResult.Success(null)
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubReadmeDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return decodeReadme(dto, branch = ref)
  }

  /**
   * 分支最新 commit：GET /repos/{owner}/{repo}/commits/{branch}。
   * 404（分支不存在）与 409（空仓库）→ Success(null)；其它错误 → Failure。
   * committedAt 优先取 commit.committer.date，缺失时回退 commit.author.date（epoch 毫秒）。
   */
  suspend fun getLatestCommit(
    owner: String,
    repo: String,
    branch: String,
  ): AppResult<GitHubCommit?> {
    validateRepoTarget(owner, repo)?.let { return AppResult.Failure(it) }
    val ref = branch.trim()
    if (ref.isEmpty()) return AppResult.Failure(AppError.Validation("分支不能为空"))
    val url = urlFor(listOf("repos", owner.trim(), repo.trim(), "commits", ref))
      ?: return invalidBaseUrlFailure()
    val token = resolveToken(null)
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code == 404 || response.code == 409) return AppResult.Success(null)
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubCommitDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return parseMapped {
      val sha = dto.sha?.trim().orEmpty()
      if (sha.isEmpty()) throw IllegalArgumentException("missing commit sha")
      val committedAt = parseGitHubTime(dto.commit?.committer?.date)
        ?: parseGitHubTime(dto.commit?.author?.date)
        ?: throw IllegalArgumentException("missing commit date")
      GitHubCommit(sha = sha, committedAt = committedAt)
    }
  }

  // ---------------------------------------------------------------------------
  // Star
  // ---------------------------------------------------------------------------

  /** GET /user/starred/{owner}/{repo}：204（及任意 2xx）→ true，404 → false；需登录。 */
  suspend fun getStarStatus(owner: String, repo: String): AppResult<Boolean> {
    validateRepoTarget(owner, repo)?.let { return AppResult.Failure(it) }
    val token = resolveToken(null) ?: return AppResult.Failure(AppError.Unauthorized)
    val url = urlFor(listOf("user", "starred", owner.trim(), repo.trim()))
      ?: return invalidBaseUrlFailure()
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    return when {
      response.code in 200..299 -> AppResult.Success(true)
      response.code == 404 -> AppResult.Success(false)
      else -> AppResult.Failure(errorFor(response, token))
    }
  }

  /** PUT /user/starred/{owner}/{repo}：204/2xx → Success(Unit)；幂等；需登录。 */
  suspend fun putStar(owner: String, repo: String): AppResult<Unit> {
    validateRepoTarget(owner, repo)?.let { return AppResult.Failure(it) }
    val token = resolveToken(null) ?: return AppResult.Failure(AppError.Unauthorized)
    val url = urlFor(listOf("user", "starred", owner.trim(), repo.trim()))
      ?: return invalidBaseUrlFailure()
    val request = newRequest(url, token).put(EMPTY_BODY).build()
    val response = when (val result = executeGitHubRequest(httpClient, request)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    return if (response.code in 200..299) {
      AppResult.Success(Unit)
    } else {
      AppResult.Failure(errorFor(response, token))
    }
  }

  /** DELETE /user/starred/{owner}/{repo}：204/2xx → Success(Unit)；幂等；需登录。 */
  suspend fun deleteStar(owner: String, repo: String): AppResult<Unit> {
    validateRepoTarget(owner, repo)?.let { return AppResult.Failure(it) }
    val token = resolveToken(null) ?: return AppResult.Failure(AppError.Unauthorized)
    val url = urlFor(listOf("user", "starred", owner.trim(), repo.trim()))
      ?: return invalidBaseUrlFailure()
    val request = newRequest(url, token).delete().build()
    val response = when (val result = executeGitHubRequest(httpClient, request)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    return if (response.code in 200..299) {
      AppResult.Success(Unit)
    } else {
      AppResult.Failure(errorFor(response, token))
    }
  }

  /**
   * 当前账号完整 Star 列表的一页：GET /user/starred?page=...&per_page=...（默认 per_page=100）。
   * 响应为仓库数组；hasMore 继续按 Link rel="next" / 条数推断。需登录。
   */
  suspend fun listStarred(page: Int, perPage: Int = 100): AppResult<GitHubPage> {
    validatePaging(page, perPage)?.let { return AppResult.Failure(it) }
    val token = resolveToken(null) ?: return AppResult.Failure(AppError.Unauthorized)
    val url = urlFor(
      listOf("user", "starred"),
      listOf("page" to page.toString(), "per_page" to perPage.toString()),
    ) ?: return invalidBaseUrlFailure()
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val items = when (
      val parsed = parseGitHubJson(
        json,
        response.body,
        ListSerializer(GitHubRepoDto.serializer()),
      )
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return mapPage(
      items = items,
      totalCount = null,
      incompleteResults = false,
      perPage = perPage,
      response = response,
    )
  }

  // ---------------------------------------------------------------------------
  // 登录账号
  // ---------------------------------------------------------------------------

  /**
   * 当前登录用户资料：GET /user。tokenOverride 非空时优先于 tokenProvider；
   * 无 token 或 401 → Unauthorized。
   */
  suspend fun getAuthenticatedUser(tokenOverride: String? = null): AppResult<Author> {
    val token = resolveToken(tokenOverride) ?: return AppResult.Failure(AppError.Unauthorized)
    val url = urlFor(listOf("user")) ?: return invalidBaseUrlFailure()
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubUserDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    return parseMapped { dto.toAuthorOrThrow() }
  }

  /**
   * 当前登录账号：GET /user → Account（不含 token）。
   *
   * scopes 取值：scopesOverride（非空）→ 响应头 X-OAuth-Scopes → ""。
   * authenticatedAt 与 lastCheckedAt 都取 TimeProvider.now()；starListSyncedAt 为 null（由 Repository 登录时初始化）。
   * 无 token 或 401 → Unauthorized。
   */
  suspend fun getAuthenticatedAccount(
    tokenOverride: String? = null,
    scopesOverride: String? = null,
  ): AppResult<Account> {
    val token = resolveToken(tokenOverride) ?: return AppResult.Failure(AppError.Unauthorized)
    val url = urlFor(listOf("user")) ?: return invalidBaseUrlFailure()
    val response = when (val result = get(url, token)) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubUserDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    val scopes = scopesOverride?.trim()?.takeIf { it.isNotEmpty() }
      ?: response.header("X-OAuth-Scopes").orEmpty()
    val now = timeProvider.now()
    return parseMapped { dto.toAccountOrThrow(scopes = scopes, now = now) }
  }

  // ---------------------------------------------------------------------------
  // 内部实现
  // ---------------------------------------------------------------------------

  private suspend fun fetchRepo(
    owner: String,
    repo: String,
    etag: String?,
  ): AppResult<GitHubConditional<Repository>> {
    validateRepoTarget(owner, repo)?.let { return AppResult.Failure(it) }
    val url = urlFor(listOf("repos", owner.trim(), repo.trim())) ?: return invalidBaseUrlFailure()
    val token = resolveToken(null)
    val builder = newRequest(url, token)
    val sentEtag = etag?.trim()?.takeIf { it.isNotEmpty() }
    if (sentEtag != null) builder.header("If-None-Match", sentEtag)
    val response = when (val result = executeGitHubRequest(httpClient, builder.get().build())) {
      is AppResult.Success -> result.value
      is AppResult.Failure -> return result
    }
    if (response.code == 304) {
      return AppResult.Success(
        GitHubConditional.NotModified(
          etag = response.etag() ?: sentEtag,
          checkedAt = timeProvider.now(),
        ),
      )
    }
    if (response.code !in 200..299) return AppResult.Failure(errorFor(response, token))
    val dto = when (
      val parsed = parseGitHubJson(json, response.body, GitHubRepoDto.serializer())
    ) {
      is AppResult.Success -> parsed.value
      is AppResult.Failure -> return parsed
    }
    val responseEtag = response.etag()
    val fetchedAt = timeProvider.now()
    val repository = when (
      val mapped = parseMapped { dto.toRepository(fetchedAt = fetchedAt, etag = responseEtag) }
    ) {
      is AppResult.Success -> mapped.value
      is AppResult.Failure -> return mapped
    }
    return AppResult.Success(GitHubConditional.Fetched(value = repository, etag = responseEtag))
  }

  private fun mapPage(
    items: List<GitHubRepoDto>,
    totalCount: Int?,
    incompleteResults: Boolean,
    perPage: Int,
    response: GitHubHttpResponse,
  ): AppResult<GitHubPage> {
    val fetchedAt = timeProvider.now()
    return parseMapped {
      val repos = items.map { it.toRepository(fetchedAt = fetchedAt) }
      val hasMore = linkHasNext(response.header("Link")) ?: (items.size >= perPage)
      GitHubPage(
        repos = repos,
        hasMore = hasMore,
        totalCount = totalCount,
        incompleteResults = incompleteResults,
      )
    }
  }

  private fun decodeReadme(dto: GitHubReadmeDto, branch: String): AppResult<GitHubReadme> {
    val sha = dto.sha?.trim()?.takeIf { it.isNotEmpty() }
      ?: return AppResult.Failure(AppError.Validation("响应解析失败"))
    val encoding = dto.encoding?.trim()?.takeIf { it.isNotEmpty() } ?: "base64"
    if (!encoding.equals("base64", ignoreCase = true)) {
      return AppResult.Failure(AppError.Validation("README 内容编码不受支持"))
    }
    val content = dto.content
      ?: return AppResult.Failure(AppError.Validation("响应解析失败"))
    val markdown = try {
      val compact = content.filterNot { it.isWhitespace() }
      String(Base64.getDecoder().decode(compact), Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
      return AppResult.Failure(AppError.Validation("README 解码失败"))
    }
    val path = dto.path?.trim()?.takeIf { it.isNotEmpty() }
      ?: dto.name?.trim()?.takeIf { it.isNotEmpty() }
      ?: "README.md"
    return AppResult.Success(
      GitHubReadme(contentSha = sha, path = path, markdown = markdown, branch = branch),
    )
  }

  private suspend fun resolveToken(override: String?): String? {
    if (override != null) return override.trim().takeIf { it.isNotEmpty() }
    val provider = tokenProvider ?: return null
    return try {
      provider.token()?.trim()?.takeIf { it.isNotEmpty() }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // 读取凭证失败时按游客处理：公开接口仍可访问，需要登录的接口会得到 Unauthorized。
      null
    }
  }

  private fun urlFor(
    pathSegments: List<String>,
    query: List<Pair<String, String>> = emptyList(),
  ): HttpUrl? {
    val base = apiBaseUrl.toHttpUrlOrNull() ?: return null
    val builder = base.newBuilder().query(null).fragment(null)
    pathSegments.forEach { builder.addPathSegment(it) }
    query.forEach { (name, value) -> builder.addQueryParameter(name, value) }
    return builder.build()
  }

  private fun newRequest(url: HttpUrl, token: String?): Request.Builder {
    val builder = Request.Builder()
      .url(url)
      .header("Accept", ACCEPT_HEADER)
      .header("X-GitHub-Api-Version", API_VERSION)
      .header("User-Agent", USER_AGENT)
    if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
    return builder
  }

  private suspend fun get(url: HttpUrl, token: String?): AppResult<GitHubHttpResponse> =
    executeGitHubRequest(httpClient, newRequest(url, token).get().build())

  private fun errorFor(response: GitHubHttpResponse, token: String?): AppError =
    mapGitHubHttpError(
      code = response.code,
      headers = response.headers,
      body = response.body,
      json = json,
      now = timeProvider.now(),
      secrets = listOfNotNull(token),
    )

  private fun invalidBaseUrlFailure(): AppResult.Failure =
    AppResult.Failure(AppError.Validation("GitHub Base URL 无效"))

  private fun validatePaging(page: Int, perPage: Int): AppError? =
    if (page < 1 || perPage !in 1..MAX_PER_PAGE) AppError.Validation("分页参数无效") else null

  private fun validateLogin(login: String): AppError? =
    if (login.trim().isEmpty()) AppError.Validation("用户名为空") else null

  private fun validateRepoTarget(owner: String, repo: String): AppError? {
    val normalizedOwner = owner.trim()
    val normalizedRepo = repo.trim()
    return if (
      normalizedOwner.isEmpty() ||
      normalizedRepo.isEmpty() ||
      normalizedOwner.contains('/') ||
      normalizedRepo.contains('/')
    ) {
      AppError.Validation("仓库参数无效")
    } else {
      null
    }
  }

  private inline fun <T> parseMapped(block: () -> T): AppResult<T> =
    try {
      AppResult.Success(block())
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // 映射失败（缺字段/非法 id 等）不把 DTO 内容或异常消息带给上层。
      AppResult.Failure(AppError.Validation("响应解析失败"))
    }

  companion object {
    const val DEFAULT_BASE_URL: String = "https://api.github.com"
    const val DEFAULT_WEB_BASE_URL: String = "https://github.com"
    const val API_VERSION: String = "2022-11-28"
    const val ACCEPT_HEADER: String = "application/vnd.github+json"
    const val USER_AGENT: String = "GitNote-Android"
    const val DEFAULT_PER_PAGE: Int = 24
    const val MAX_PER_PAGE: Int = 100

    private val EMPTY_BODY = ByteArray(0).toRequestBody(null)

    /** GitHub 客户端默认 Json：忽略未知字段、宽松读取、null 回退默认值。 */
    fun defaultJson(): Json = Json {
      ignoreUnknownKeys = true
      isLenient = true
      explicitNulls = false
      coerceInputValues = true
    }
  }
}
