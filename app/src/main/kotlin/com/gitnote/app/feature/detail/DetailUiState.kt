package com.gitnote.app.feature.detail

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.ReadmeMedia
import com.gitnote.app.core.common.TextUtils
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.Readme
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.Repository

/** README 译文缓存/生成的 TTL：超过该时长视为过期，需要重新请求。 */
const val README_TTL_MILLIS: Long = 24L * 60L * 60L * 1000L

/** 详情页动作的轻量失败分类；具体文案由 UI 映射到 strings_detail.xml。 */
enum class DetailActionError {
  SAVE,
  HIDE,
}

enum class TranslationStatus {
  IDLE,
  LOADING,
  SUCCESS,
  ERROR,
}

/** 译文展示状态；只保存成功且非空的生成/缓存结果。 */
data class TranslationUiState(
  val status: TranslationStatus = TranslationStatus.IDLE,
  val text: String = "",
  val readmeSha: String? = null,
  val error: AppError? = null,
)

/** 详情页 UI 状态；仓库内容来自 [GitNoteRepository.observeRepoDetail] 的 RepoDetail。 */
data class DetailUiState(
  val repoId: Long = 0L,
  val detail: RepoDetail? = null,
  val accountLogin: String? = null,
  val loggedIn: Boolean = false,
  val initialRefreshDone: Boolean = false,
  val repoRefreshFailed: Boolean = false,
  val repoError: AppError? = null,
  val readmeRefreshing: Boolean = false,
  /** README 请求至少完成过一次（成功或失败），用于区分“尚未检查”和“确认没有 README”。 */
  val readmeChecked: Boolean = false,
  val readmeRefreshFailed: Boolean = false,
  val readmeError: AppError? = null,
  val translation: TranslationUiState = TranslationUiState(),
  /**
   * 本次真实生成译文（非缓存命中）返回的用量提示；null 表示不展示弹窗。
   * 纯缓存命中、开始新翻译请求、README 变化丢弃旧译文时都会保持/置为 null。
   */
  val aiUsageNotice: AiUsageNotice? = null,
  val showTranslation: Boolean = false,
  val starSubmitting: Boolean = false,
  val savedInProgress: Boolean = false,
  val hideInProgress: Boolean = false,
  val actionError: DetailActionError? = null,
) {
  /** 首次加载且没有缓存：展示整页加载态。 */
  val showLoading: Boolean
    get() = detail == null && (!initialRefreshDone || hideInProgress)

  /** 没有缓存且刷新失败：展示整页错误态。 */
  val showError: Boolean
    get() = detail == null && initialRefreshDone && repoRefreshFailed && !hideInProgress
}

/** 点击 Star 按钮时应执行的语义动作，便于 UI 与 ViewModel 共用并由单测覆盖。 */
sealed interface StarUiAction {
  data object Pending : StarUiAction

  data object RequireLogin : StarUiAction

  data class Toggle(val target: Boolean) : StarUiAction

  data class Retry(val target: Boolean?) : StarUiAction
}

/**
 * Star 按钮状态机（纯函数）：
 * - 已确认 pending（或本地刚提交、等待观察源更新）时不可重复发送；
 * - failed 时提供重试与取消（取消回到最后确认状态）；
 * - 未登录且非 failed 时点击只请求登录；
 * - 其余情况对“已确认 Star 值”取反作为目标值。
 */
fun starUiAction(detail: RepoDetail?, loggedIn: Boolean, submitting: Boolean = false): StarUiAction =
  when {
    detail == null -> StarUiAction.Pending
    detail.starPending || submitting -> StarUiAction.Pending
    detail.starFailed -> StarUiAction.Retry(detail.starTarget)
    !loggedIn -> StarUiAction.RequireLogin
    else -> StarUiAction.Toggle(target = !detail.starred)
  }

/**
 * 从 README 中提取 https 图片地址（Markdown `![]()` 与 HTML `<img src>`，按出现顺序去重）：
 * 相对地址按 [baseUrl]（仓库 raw 根地址）解析；代码块/行内代码中的图片不计入；
 * 只接受 [TextUtils.isHttpsUrl] 通过的地址。无图/空文本返回空列表。
 */
fun extractReadmeImageUrls(markdown: String?, baseUrl: String? = null): List<String> {
  if (markdown.isNullOrBlank()) return emptyList()
  return ReadmeMedia.extractImageUrls(markdown, baseUrl)
}

/**
 * 判断是否需要在进入详情或刷新仓库后请求 README：
 * README 缺失、抓取时间超过 [ttlMillis]、fetchedAt 位于未来（时钟异常），
 * 或仓库在 README 抓取之后又有新 push（`pushedAt > readme.fetchedAt`）时刷新。
 * 后两条与数据层 refreshReadme 的过期判定保持一致。
 */
fun shouldRefreshReadme(
  readme: Readme?,
  nowMillis: Long,
  ttlMillis: Long = README_TTL_MILLIS,
  pushedAt: Long? = null,
): Boolean {
  if (readme == null) return true
  if (readme.fetchedAt > nowMillis) return true
  if (nowMillis - readme.fetchedAt >= ttlMillis) return true
  return pushedAt != null && pushedAt > readme.fetchedAt
}

/** 仅当仓库 htmlUrl 是合法 https 地址时才允许外部打开；非 https 返回 null。 */
fun safeGithubUrl(repo: Repository?): String? =
  repo?.htmlUrl?.trim()?.takeIf { TextUtils.isHttpsUrl(it) }

/**
 * 把最新观察到的 README 内容 SHA 与译文状态对齐：README 变化时丢弃旧译文，
 * 且不在查看译文时自动发起请求（由 UI 显示“生成译文”入口等待用户动作）。
 */
fun reconcileTranslation(
  current: TranslationUiState,
  showTranslation: Boolean,
  detail: RepoDetail?,
): Pair<TranslationUiState, Boolean> {
  val sha = detail?.readme?.contentSha
  if (sha == null) {
    return TranslationUiState() to false
  }
  if (current.readmeSha != null && current.readmeSha != sha) {
    return TranslationUiState() to showTranslation
  }
  return current to showTranslation
}
