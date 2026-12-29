package com.gitnote.app.feature.detail

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.ReadmeMedia
import com.gitnote.app.core.common.TextUtils
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.Readme
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.Repository
import com.gitnote.app.core.model.TranslationReadiness

/** README 译文缓存/生成的 TTL：超过该时长视为过期，需要重新请求。 */
const val README_TTL_MILLIS: Long = 24L * 60L * 60L * 1000L

/** 详情页动作的轻量失败分类；具体文案由 UI 映射到 strings_detail.xml。 */
enum class DetailActionError {
  SAVE,
  HIDE,
}

/** 单个翻译分块的状态；按内容 hash 索引，README 变化后相同内容仍可复用。 */
enum class BlockTranslationStatus {
  IDLE,
  LOADING,
  SUCCESS,
  ERROR,
}

/** 一个翻译分块的展示状态；成功时 [text] 为完整译文，失败时保留 [error] 供重试。 */
data class TranslationBlockState(
  val status: BlockTranslationStatus = BlockTranslationStatus.IDLE,
  val text: String? = null,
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
  /**
   * 按翻译分块内容 hash 索引的译文状态；只有用户切到“译文”后滑到/接近该分块才会加载，
   * 未加载或不可翻译的块由 UI 继续显示原文。README 变化时清空（磁盘块缓存仍按内容 hash 复用）。
   */
  val blockTranslations: Map<String, TranslationBlockState> = emptyMap(),
  /**
   * 一次性的 AI 用量提示（Toast 自动消失、无需点击）；null 表示不展示。
   * 缓存命中/失败/取消不设置；显示后由 UI 调用 dismiss 清空。
   */
  val aiUsageNotice: AiUsageNotice? = null,
  val showTranslation: Boolean = false,
  /**
   * 点击“译文”时若当前翻译引擎缺少必要依赖（AI Key 或简体中文语言包），
   * 保持原文模式并通过该字段展示原因；成功进入译文模式或切回原文时清空。
   */
  val translationUnavailableReason: TranslationReadiness? = null,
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
