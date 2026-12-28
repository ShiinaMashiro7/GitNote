package com.gitnote.app.feature.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.AiResult
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.toUsageNotice

/**
 * AI 速览 Sheet 的纯状态与 reducer。
 *
 * 状态机：
 * ```
 * CheckingCache ── 命中缓存 ──▶ Ready(fromCache=true)
 *       │  └─ 未命中 ──▶ Idle ──(用户显式点击生成)──▶ Generating ──成功──▶ Ready(fromCache=false)
 *       └─ 失败 ──▶ Failed(CHECK_CACHE)                └─失败/取消──▶ Failed(GENERATE) / Idle
 * ```
 * 只有显式点击“生成速览”/“重试”才会进入 [AiQuickPhase.Generating]；缓存检查和生成结果都带
 * [AiQuickUiState.requestId]，过期协程的结果会被 reducer 丢弃（取消后尤其重要）。
 */
enum class AiQuickRetry {
  CHECK_CACHE,
  GENERATE,
}

sealed interface AiQuickPhase {
  /** 打开时正在检查本地缓存。 */
  data object CheckingCache : AiQuickPhase

  /** 无缓存且已配置 Key，等待用户显式点击“生成速览”。 */
  data object Idle : AiQuickPhase

  /** 用户已点击生成，请求进行中。 */
  data object Generating : AiQuickPhase

  /** 展示结果（来自缓存或刚刚生成）；只读。 */
  data class Ready(val result: AiResult, val fromCache: Boolean) : AiQuickPhase

  /** 缓存检查或生成失败。 */
  data class Failed(val error: AppError, val retry: AiQuickRetry) : AiQuickPhase
}

data class AiQuickUiState(
  val repoName: String = "",
  val keyConfigured: Boolean = false,
  val model: String = AppSettings.DEFAULT_MODEL,
  val phase: AiQuickPhase = AiQuickPhase.CheckingCache,
  /** 每次发起或取消请求都会递增，用于丢弃过期协程的结果。 */
  val requestId: Long = 0L,
  /**
   * 本次真实生成（非缓存）返回的用量提示；null 表示不展示 Toast。
   * 用户关闭后通过 [AiQuickAction.UsageNoticeDismissed] 置空，不影响结果状态机。
   */
  val usageNotice: AiUsageNotice? = null,
)

sealed interface AiQuickAction {
  data class RepoNameChanged(val name: String) : AiQuickAction

  data class SettingsChanged(val keyConfigured: Boolean, val model: String) : AiQuickAction

  /** 开始一次缓存检查；由 reducer 分配新的 requestId。 */
  data object CacheCheckStarted : AiQuickAction

  data class CacheLoaded(val requestId: Long, val result: AiResult?) : AiQuickAction

  data class CacheFailed(val requestId: Long, val error: AppError) : AiQuickAction

  /** 用户显式请求生成；[requestId] 必须大于当前值。 */
  data class GenerateRequested(val requestId: Long) : AiQuickAction

  data class GenerateSucceeded(val requestId: Long, val result: AiResult) : AiQuickAction

  data class GenerateFailed(val requestId: Long, val error: AppError) : AiQuickAction

  /** 用户取消或离开/关闭 Sheet；只对进行中的生成生效，并使在途结果失效。 */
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
        requestId = state.requestId + 1,
        usageNotice = null,
      )

    is AiQuickAction.CacheLoaded -> {
      val current = state.requestId == action.requestId && state.phase == AiQuickPhase.CheckingCache
      when {
        !current -> state
        action.result != null ->
          state.copy(
            phase = AiQuickPhase.Ready(action.result, fromCache = true),
            usageNotice = null,
          )
        else -> state.copy(phase = AiQuickPhase.Idle, usageNotice = null)
      }
    }

    is AiQuickAction.CacheFailed -> {
      val current = state.requestId == action.requestId && state.phase == AiQuickPhase.CheckingCache
      if (!current) state
      else
        state.copy(
          phase = AiQuickPhase.Failed(action.error, AiQuickRetry.CHECK_CACHE),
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
          usageNotice = null,
        )
    }

    is AiQuickAction.GenerateSucceeded -> {
      val current = state.requestId == action.requestId && state.phase == AiQuickPhase.Generating
      if (!current) state
      else
        state.copy(
          phase = AiQuickPhase.Ready(action.result, fromCache = action.result.cached),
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
          usageNotice = null,
        )
    }

    AiQuickAction.CancelRequested -> {
      if (state.phase != AiQuickPhase.Generating) state
      else
        state.copy(
          phase = AiQuickPhase.Idle,
          requestId = state.requestId + 1,
          usageNotice = null,
        )
    }

    AiQuickAction.UsageNoticeDismissed -> state.copy(usageNotice = null)
  }
