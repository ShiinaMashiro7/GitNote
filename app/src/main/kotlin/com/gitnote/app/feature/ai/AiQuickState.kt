package com.gitnote.app.feature.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.AiResult
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.CachedAiSummary
import com.gitnote.app.core.model.SummaryFreshness
import com.gitnote.app.core.model.toUsageNotice

/**
 * AI 速览页的纯状态与 reducer。
 *
 * 主流程：
 * ```
 * CheckingCache ── 本地有速览 ──▶ Ready ──▶ 后台 Freshness (Checking → Fresh/Stale/Unknown)
 *       │  └─ 本地无速览 ──▶ Idle ──(显式点击“开始分析”)──▶ Generating ──▶ Ready / Failed
 *       └─ 本地读取失败 ──▶ Failed(CHECK_CACHE)
 * ```
 * Ready 之后用户可显式“重新分析”：保持旧结果并设置 [AiQuickUiState.regenerating]，成功替换结果和
 * 元数据、失败只设置 [AiQuickUiState.reanalysisError]。所有异步结果都带请求号，旧协程结果会被丢弃。
 * 速览是否过期由 README 原文 SHA 与生成配置判断，不比较 AI 摘要正文。
 */
enum class AiQuickRetry {
  CHECK_CACHE,
  GENERATE,
}

sealed interface AiQuickPhase {
  /** 打开时正在读取本地最新速览（纯本地查询）。 */
  data object CheckingCache : AiQuickPhase

  /** 本地无速览且已配置 Key，等待用户显式点击“开始分析”。 */
  data object Idle : AiQuickPhase

  /** 用户已点击“开始分析”，请求进行中。 */
  data object Generating : AiQuickPhase

  /** 展示结果（来自本地缓存、刚刚生成或重新分析）。 */
  data class Ready(val result: AiResult, val fromCache: Boolean) : AiQuickPhase

  /** 本地读取或首次生成失败。 */
  data class Failed(val error: AppError, val retry: AiQuickRetry) : AiQuickPhase
}

enum class AiFreshnessStatus {
  CHECKING,
  FRESH,
  STALE,
  UNKNOWN,
}

/**
 * 新鲜度界面状态。
 *
 * [readmeChanged] / [configChanged] 是黄色警告的原因；[remoteError] 仅用于 UNKNOWN，
 * 不能用它把结果误标为 STALE。[checking] 为 true 表示后台正在核对 README。
 */
data class AiFreshnessUi(
  val status: AiFreshnessStatus = AiFreshnessStatus.CHECKING,
  val readmeChanged: Boolean = false,
  val configChanged: Boolean = false,
  val remoteError: AppError? = null,
  val checking: Boolean = false,
) {
  val isStale: Boolean
    get() = status == AiFreshnessStatus.STALE
}

data class AiQuickUiState(
  val repoName: String = "",
  val keyConfigured: Boolean = false,
  val model: String = AppSettings.DEFAULT_MODEL,
  val phase: AiQuickPhase = AiQuickPhase.CheckingCache,
  /** 当前展示结果的来源元数据（生成时的 README SHA、模型、语言、时间）；空态为 null。 */
  val summary: CachedAiSummary? = null,
  val freshness: AiFreshnessUi = AiFreshnessUi(),
  /** 每次首次生成/重新分析/本地读取都会递增，用于丢弃过期协程的结果。 */
  val requestId: Long = 0L,
  /** 新鲜度检查独立编号；重新分析或重新打开时递增，使旧检查结果失效。 */
  val freshnessRequestId: Long = 0L,
  /** 用户已点击“重新分析”，旧结果仍保留在 [phase] 中。 */
  val regenerating: Boolean = false,
  /** 重新分析失败时的错误；旧结果与警告仍保留。 */
  val reanalysisError: AppError? = null,
  /**
   * 本次真实生成（非缓存）返回的用量提示；null 表示不展示 Toast。
   * 用户关闭后通过 [AiQuickAction.UsageNoticeDismissed] 置空，不影响结果状态机。
   */
  val usageNotice: AiUsageNotice? = null,
)

sealed interface AiQuickAction {
  data class RepoNameChanged(val name: String) : AiQuickAction

  data class SettingsChanged(val keyConfigured: Boolean, val model: String) : AiQuickAction

  /** 开始一次本地读取；由 reducer 分配新的 requestId 并失效旧的新鲜度检查。 */
  data object CacheCheckStarted : AiQuickAction

  data class CacheLoaded(
    val requestId: Long,
    val result: AiResult?,
    val summary: CachedAiSummary? = null,
  ) : AiQuickAction

  data class CacheFailed(val requestId: Long, val error: AppError) : AiQuickAction

  /** 用户显式请求首次生成；[requestId] 必须大于当前值。 */
  data class GenerateRequested(val requestId: Long) : AiQuickAction

  data class GenerateSucceeded(
    val requestId: Long,
    val result: AiResult,
    val summary: CachedAiSummary? = null,
  ) : AiQuickAction

  data class GenerateFailed(val requestId: Long, val error: AppError) : AiQuickAction

  /** 开始后台 README/配置核对。 */
  data object FreshnessCheckStarted : AiQuickAction

  data class FreshnessLoaded(
    val freshnessRequestId: Long,
    val freshness: SummaryFreshness,
  ) : AiQuickAction

  data class FreshnessFailed(val freshnessRequestId: Long, val error: AppError) : AiQuickAction

  /** 用户显式“重新分析”；保持 Ready 旧结果，仅进入 regenerating。 */
  data class ReanalysisRequested(val requestId: Long) : AiQuickAction

  data class ReanalysisSucceeded(
    val requestId: Long,
    val result: AiResult,
    val summary: CachedAiSummary? = null,
  ) : AiQuickAction

  data class ReanalysisFailed(val requestId: Long, val error: AppError) : AiQuickAction

  /** 用户取消首次生成，或离开/关闭页面时取消在途请求并使迟到结果失效。 */
  data object CancelRequested : AiQuickAction

  /** Toast 展示后清空一次性用量通知；只清空 [AiQuickUiState.usageNotice]。 */
  data object UsageNoticeDismissed : AiQuickAction
}

fun reduceAiQuick(state: AiQuickUiState, action: AiQuickAction): AiQuickUiState =
  when (action) {
    is AiQuickAction.RepoNameChanged -> state.copy(repoName = action.name)

    is AiQuickAction.SettingsChanged ->
      state.copy(keyConfigured = action.keyConfigured, model = action.model)

    AiQuickAction.CacheCheckStarted ->
      state.copy(
        phase = AiQuickPhase.CheckingCache,
        summary = null,
        freshness = AiFreshnessUi(),
        requestId = state.requestId + 1,
        freshnessRequestId = state.freshnessRequestId + 1,
        regenerating = false,
        reanalysisError = null,
        usageNotice = null,
      )

    is AiQuickAction.CacheLoaded -> {
      val current = state.requestId == action.requestId && state.phase == AiQuickPhase.CheckingCache
      when {
        !current -> state
        action.result != null ->
          state.copy(
            phase = AiQuickPhase.Ready(action.result, fromCache = true),
            summary = action.summary,
            freshness = AiFreshnessUi(),
            regenerating = false,
            reanalysisError = null,
            usageNotice = null,
          )
        else ->
          state.copy(
            phase = AiQuickPhase.Idle,
            summary = null,
            freshness = AiFreshnessUi(),
            regenerating = false,
            reanalysisError = null,
            usageNotice = null,
          )
      }
    }

    is AiQuickAction.CacheFailed -> {
      val current = state.requestId == action.requestId && state.phase == AiQuickPhase.CheckingCache
      if (!current) state
      else
        state.copy(
          phase = AiQuickPhase.Failed(action.error, AiQuickRetry.CHECK_CACHE),
          summary = null,
          freshness = AiFreshnessUi(),
          regenerating = false,
          reanalysisError = null,
          usageNotice = null,
        )
    }

    is AiQuickAction.GenerateRequested -> {
      val phase = state.phase
      val allowed =
        action.requestId > state.requestId &&
          (phase == AiQuickPhase.Idle ||
            (phase is AiQuickPhase.Failed && phase.retry == AiQuickRetry.GENERATE))
      if (!allowed) state
      else
        state.copy(
          phase = AiQuickPhase.Generating,
          requestId = action.requestId,
          freshnessRequestId = state.freshnessRequestId + 1,
          summary = null,
          freshness = AiFreshnessUi(),
          regenerating = false,
          reanalysisError = null,
          usageNotice = null,
        )
    }

    is AiQuickAction.GenerateSucceeded -> {
      val current = state.requestId == action.requestId && state.phase == AiQuickPhase.Generating
      if (!current) state
      else
        state.copy(
          phase = AiQuickPhase.Ready(action.result, fromCache = action.result.cached),
          summary = action.summary,
          freshness = AiFreshnessUi(status = AiFreshnessStatus.FRESH),
          regenerating = false,
          reanalysisError = null,
          // 只有真实生成且服务商确实产生了消耗才提示；缓存命中（cached=true）不弹、不提示花费。
          // 即使服务商未返回任何用量字段，也保留一个空通知，让 UI 明确说明“未返回用量信息”。
          usageNotice = if (action.result.cached) null else action.result.toUsageNotice(),
        )
    }

    is AiQuickAction.GenerateFailed -> {
      val current = state.requestId == action.requestId && state.phase == AiQuickPhase.Generating
      if (!current) state
      else
        state.copy(
          phase = AiQuickPhase.Failed(action.error, AiQuickRetry.GENERATE),
          summary = null,
          freshness = AiFreshnessUi(),
          regenerating = false,
          reanalysisError = null,
          usageNotice = null,
        )
    }

    AiQuickAction.FreshnessCheckStarted ->
      state.copy(
        freshnessRequestId = state.freshnessRequestId + 1,
        freshness =
          AiFreshnessUi(
            status = AiFreshnessStatus.CHECKING,
            checking = true,
          ),
      )

    is AiQuickAction.FreshnessLoaded -> {
      val current =
        state.freshnessRequestId == action.freshnessRequestId &&
          state.freshness.checking &&
          state.phase is AiQuickPhase.Ready &&
          !state.regenerating
      if (!current) state
      else {
        val replacement = action.freshness.replacement
        if (replacement != null) {
          state.copy(
            phase = AiQuickPhase.Ready(replacement.result, fromCache = true),
            summary = replacement,
            freshness = AiFreshnessUi(status = AiFreshnessStatus.FRESH),
          )
        } else {
          val stale = action.freshness.hasStaleReason
          state.copy(
            freshness =
              AiFreshnessUi(
                status =
                  when {
                    stale -> AiFreshnessStatus.STALE
                    action.freshness.remoteError != null -> AiFreshnessStatus.UNKNOWN
                    else -> AiFreshnessStatus.FRESH
                  },
                readmeChanged = action.freshness.readmeChanged,
                configChanged = action.freshness.configChanged,
                remoteError = action.freshness.remoteError,
                checking = false,
              ),
          )
        }
      }
    }

    is AiQuickAction.FreshnessFailed -> {
      val current =
        state.freshnessRequestId == action.freshnessRequestId &&
          state.freshness.checking &&
          state.phase is AiQuickPhase.Ready &&
          !state.regenerating
      if (!current) state
      else
        state.copy(
          freshness =
            AiFreshnessUi(
              status = AiFreshnessStatus.UNKNOWN,
              remoteError = action.error,
              checking = false,
            ),
        )
    }

    is AiQuickAction.ReanalysisRequested -> {
      val allowed =
        action.requestId > state.requestId &&
          state.phase is AiQuickPhase.Ready &&
          !state.regenerating
      if (!allowed) state
      else
        state.copy(
          requestId = action.requestId,
          freshnessRequestId = state.freshnessRequestId + 1,
          regenerating = true,
          reanalysisError = null,
          usageNotice = null,
          // 保留 freshness 的旧判断与旧结果；重新分析成功后才会替换/清除。
          freshness = state.freshness.copy(checking = false),
        )
    }

    is AiQuickAction.ReanalysisSucceeded -> {
      val current =
        state.requestId == action.requestId && state.phase is AiQuickPhase.Ready && state.regenerating
      if (!current) state
      else
        state.copy(
          phase = AiQuickPhase.Ready(action.result, fromCache = action.result.cached),
          summary = action.summary,
          freshness = AiFreshnessUi(status = AiFreshnessStatus.FRESH),
          regenerating = false,
          reanalysisError = null,
          usageNotice = if (action.result.cached) null else action.result.toUsageNotice(),
        )
    }

    is AiQuickAction.ReanalysisFailed -> {
      val current =
        state.requestId == action.requestId && state.phase is AiQuickPhase.Ready && state.regenerating
      if (!current) state
      else
        state.copy(
          regenerating = false,
          reanalysisError = action.error,
          usageNotice = null,
          // README 刷新可能已经成功而 AI 调用失败；此时不能继续声称“已是最新”。
          freshness =
            if (state.freshness.status == AiFreshnessStatus.STALE) state.freshness
            else AiFreshnessUi(status = AiFreshnessStatus.UNKNOWN),
        )
    }

    AiQuickAction.CancelRequested -> {
      when {
        state.phase == AiQuickPhase.Generating ->
          state.copy(
            phase = AiQuickPhase.Idle,
            requestId = state.requestId + 1,
            freshnessRequestId = state.freshnessRequestId + 1,
            summary = null,
            freshness = AiFreshnessUi(),
            regenerating = false,
            reanalysisError = null,
            usageNotice = null,
          )
        state.regenerating && state.phase is AiQuickPhase.Ready ->
          state.copy(
            requestId = state.requestId + 1,
            freshnessRequestId = state.freshnessRequestId + 1,
            regenerating = false,
            reanalysisError = null,
            usageNotice = null,
          )
        else -> state
      }
    }

    AiQuickAction.UsageNoticeDismissed -> state.copy(usageNotice = null)
  }
