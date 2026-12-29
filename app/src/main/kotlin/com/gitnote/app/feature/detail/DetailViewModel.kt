package com.gitnote.app.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.DebugLog
import com.gitnote.app.core.common.debugSummary
import com.gitnote.app.core.common.getOrNull
import com.gitnote.app.core.common.runCatchingSuspend
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.TranslationReadiness
import com.gitnote.app.core.model.toUsageNotice
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 需要交给 Route/宿主处理的一次性事件。 */
sealed interface DetailEvent {
  data object RequireLogin : DetailEvent

  data object HiddenDone : DetailEvent
}

/**
 * 项目详情 ViewModel。
 *
 * - 仓库内容始终由 [GitNoteRepository.observeRepoDetail] 驱动：进入后先展示缓存，再调用
 *   [GitNoteRepository.refreshRepo]；成功后缓存观察源会推送新内容。刷新失败但仍有缓存时只标记
 *   stale，不清空页面；无缓存且失败才进入整页错误态。
 * - README 在缺失或超过 [README_TTL_MILLIS] 时调用 [GitNoteRepository.refreshReadme]；刷新失败但
 *   已有缓存 README 时保留展示并提示 stale。
 * - 首次成功展示仓库内容后调用一次 [GitNoteRepository.onDetailOpened]；登录态通过
 *   [GitNoteRepository.syncStarStatus] 对账 Star（不自动执行公开写入）。
 * - README 译文按章节分块懒翻译：只有用户切到“译文”后滑到/接近某个分块才请求该块，
 *   块级缓存按内容 hash 复用；不在进入页面时自动翻译，也不因 README 小改动丢弃未变化块的磁盘缓存。
 */
class DetailViewModel(
  private val repository: GitNoteRepository,
  private val repoId: Long,
  private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

  private val _uiState = MutableStateFlow(DetailUiState(repoId = repoId))
  val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

  private val _events = Channel<DetailEvent>(Channel.BUFFERED)
  val events: Flow<DetailEvent> = _events.receiveAsFlow()

  private var openedRecorded = false
  private var initialJob: Job? = null
  private var readmeJob: Job? = null
  private var starJob: Job? = null
  private var translationCheckJob: Job? = null
  private val blockTranslationJobs = mutableMapOf<String, Job>()
  private var translationReadmeSha: String? = null

  init {
    observeDetail()
    observeAccount()
    refreshRepoAndReadme(force = false)
  }

  private fun observeDetail() {
    viewModelScope.launch {
      repository.observeRepoDetail(repoId).collect { detail ->
        val newSha = detail?.readme?.contentSha
        // README 换版（含变为无 README）时丢弃页面上旧分块的状态与在途任务；
        // 磁盘块缓存按内容 hash 保存，不受 README SHA 变化影响，新 README 中相同内容仍可复用。
        val invalidated = translationReadmeSha != null && translationReadmeSha != newSha
        if (invalidated) {
          blockTranslationJobs.values.forEach { it.cancel() }
          blockTranslationJobs.clear()
        }
        translationReadmeSha = newSha
        _uiState.update { state ->
          state.copy(
            detail = detail,
            blockTranslations = if (invalidated) emptyMap() else state.blockTranslations,
            aiUsageNotice = if (invalidated) null else state.aiUsageNotice,
            showTranslation = if (newSha == null) false else state.showTranslation,
            translationUnavailableReason =
              if (newSha == null) null else state.translationUnavailableReason,
          )
        }
        // 缓存或刷新结果只要已经出现在页面上，就只记录一次“已打开”。
        if (detail != null && !openedRecorded) {
          openedRecorded = true
          viewModelScope.launch {
            runCatchingSuspend { repository.onDetailOpened(repoId) }
          }
        }
      }
    }
  }

  private fun observeAccount() {
    viewModelScope.launch {
      repository.observeAccount()
        .map { account -> account?.githubUserId to account?.login }
        .distinctUntilChanged { old, new -> old.first == new.first }
        .collect { (userId, login) ->
          _uiState.update { it.copy(loggedIn = userId != null, accountLogin = login) }
          if (userId != null) {
            // 登录态进入详情时对账一次；失败不阻塞页面，Star 状态保持缓存中的确认值。
            repository.syncStarStatus(repoId)
          }
        }
    }
  }

  private fun refreshRepoAndReadme(force: Boolean) {
    if (initialJob?.isActive == true) return
    _uiState.update {
      it.copy(initialRefreshDone = false, repoRefreshFailed = false, repoError = null)
    }
    initialJob =
      viewModelScope.launch {
        val repoResult = repository.refreshRepo(repoId, force = force)
        when (repoResult) {
          is AppResult.Success ->
            _uiState.update {
              it.copy(initialRefreshDone = true, repoRefreshFailed = false, repoError = null)
            }
          is AppResult.Failure ->
            _uiState.update {
              it.copy(
                initialRefreshDone = true,
                repoRefreshFailed = true,
                repoError = repoResult.error,
              )
            }
        }
        val latest = currentDetail()
        // 只有仓库内容存在时才处理 README；缓存缺失时由整页错误态负责。
        if (latest != null &&
          shouldRefreshReadme(latest.readme, clock(), pushedAt = latest.repo.pushedAt)
        ) {
          refreshReadme(force = false)
        }
      }
  }

  private suspend fun currentDetail(): RepoDetail? =
    runCatchingSuspend { repository.observeRepoDetail(repoId).first() }.getOrNull()
      ?: _uiState.value.detail

  private fun refreshReadme(force: Boolean) {
    if (readmeJob?.isActive == true) return
    _uiState.update {
      it.copy(
        readmeRefreshing = true,
        readmeChecked = false,
        readmeRefreshFailed = false,
        readmeError = null,
      )
    }
    readmeJob =
      viewModelScope.launch {
        when (val result = repository.refreshReadme(repoId, force = force)) {
          is AppResult.Success ->
            _uiState.update {
              it.copy(
                readmeRefreshing = false,
                readmeChecked = true,
                readmeRefreshFailed = false,
                readmeError = null,
              )
            }
          is AppResult.Failure ->
            _uiState.update {
              it.copy(
                readmeRefreshing = false,
                readmeChecked = true,
                readmeRefreshFailed = true,
                readmeError = result.error,
              )
            }
        }
      }
  }

  /** 整页错误态的手动重试：force=true 绕过缓存 TTL。 */
  fun retryRepo() {
    if (initialJob?.isActive == true) return
    refreshRepoAndReadme(force = true)
  }

  /** README 区域的手动重试：force=true 强制重新请求。 */
  fun retryReadme() {
    if (readmeJob?.isActive == true) return
    refreshReadme(force = true)
  }

  /** 本地收藏：与 Star 完全独立，只写本地 saved 状态。 */
  fun toggleSaved() {
    val detail = _uiState.value.detail ?: return
    if (_uiState.value.savedInProgress) return
    val target = !detail.saved
    _uiState.update { it.copy(savedInProgress = true, actionError = null) }
    viewModelScope.launch {
      val result = repository.setSaved(repoId, target)
      _uiState.update { state ->
        state.copy(
          savedInProgress = false,
          actionError =
            when (result) {
              is AppResult.Failure -> DetailActionError.SAVE
              is AppResult.Success -> state.actionError?.takeIf { it != DetailActionError.SAVE }
            },
        )
      }
    }
  }

  /** 隐藏仓库（确认由 UI 弹窗承担）：成功后发出 [DetailEvent.HiddenDone]，由 Route 调 onBack。 */
  fun hide() {
    if (_uiState.value.hideInProgress) return
    _uiState.update { it.copy(hideInProgress = true, actionError = null) }
    viewModelScope.launch {
      when (val result = repository.setHidden(repoId, true)) {
        is AppResult.Success -> {
          _uiState.update { it.copy(hideInProgress = false) }
          _events.send(DetailEvent.HiddenDone)
        }
        is AppResult.Failure ->
          _uiState.update {
            it.copy(hideInProgress = false, actionError = DetailActionError.HIDE)
          }
      }
    }
  }

  /**
   * Star 按钮点击：未登录只请求宿主打开登录；pending 不重复发；失败态走 retryStar/cancelStarRetry；
   * 其余对“已确认 Star 值”取反后调用 setStar。
   */
  fun onStarClick() {
    val state = _uiState.value
    when (val action = starUiAction(state.detail, state.loggedIn, state.starSubmitting)) {
      StarUiAction.Pending -> Unit
      StarUiAction.RequireLogin ->
        viewModelScope.launch { _events.send(DetailEvent.RequireLogin) }
      is StarUiAction.Toggle -> submitStar { repository.setStar(repoId, action.target) }
      is StarUiAction.Retry -> submitStar { repository.retryStar(repoId) }
    }
  }

  /** 失败态下用户选择“取消”：回到最后一次服务端确认的 Star 状态，不再重试。 */
  fun onStarCancel() {
    if (_uiState.value.detail?.starFailed != true) return
    submitStar {
      repository.cancelStarRetry(repoId)
      AppResult.Success(Unit)
    }
  }

  private fun submitStar(block: suspend () -> AppResult<Unit>) {
    if (starJob?.isActive == true) return
    _uiState.update { it.copy(starSubmitting = true) }
    starJob =
      viewModelScope.launch {
        try {
          block()
        } finally {
          _uiState.update { it.copy(starSubmitting = false) }
        }
      }
  }

  /**
   * 切换原文/译文。切到译文时先只读检查当前引擎的依赖（AI Key / 简体中文语言包）：
   * 缺少依赖时保持原文并记录 [DetailUiState.translationUnavailableReason] 供界面提示；
   * 依赖齐全才打开译文模式，但仍不整篇请求——具体分块由 LazyColumn 的可见项触发。
   */
  fun setShowTranslation(show: Boolean) {
    if (!show) {
      translationCheckJob?.cancel()
      translationCheckJob = null
      _uiState.update {
        it.copy(showTranslation = false, translationUnavailableReason = null)
      }
      return
    }
    val state = _uiState.value
    // 没有 README 时没有可翻译内容；已经在译文模式时不重复检查。
    if (state.detail?.readme == null || state.showTranslation) return
    translationCheckJob?.cancel()
    if (state.translationUnavailableReason != null) {
      _uiState.update { it.copy(translationUnavailableReason = null) }
    }
    translationCheckJob =
      viewModelScope.launch {
        val readiness =
          try {
            repository.translationReadiness()
          } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
          } catch (_: Throwable) {
            // 可用性检查本身异常时不误拦截，交给分块翻译请求呈现真实错误。
            TranslationReadiness.READY
          }
        if (!isActive || _uiState.value.detail?.readme == null) return@launch
        _uiState.update {
          if (readiness == TranslationReadiness.READY) {
            it.copy(showTranslation = true, translationUnavailableReason = null)
          } else {
            it.copy(showTranslation = false, translationUnavailableReason = readiness)
          }
        }
      }
  }

  /** 某个翻译分块进入可见范围/预取范围：仅当尚未加载时请求（失败块不自动重试）。 */
  fun onTranslationBlockVisible(blockHash: String, markdown: String) {
    requestTranslationBlock(blockHash, markdown, retry = false)
  }

  /** 用户点击某个失败分块的“重试”：重新请求该块。 */
  fun retryTranslationBlock(blockHash: String, markdown: String) {
    requestTranslationBlock(blockHash, markdown, retry = true)
  }

  /** 用户关闭/已展示 AI 用量小提示；只清一次性的通知，不影响任何译文或结果。 */
  fun dismissAiUsageNotice() {
    _uiState.update { it.copy(aiUsageNotice = null) }
  }

  private fun requestTranslationBlock(blockHash: String, markdown: String, retry: Boolean) {
    val state = _uiState.value
    if (!state.showTranslation) return
    if (state.detail?.readme == null) return
    if (blockHash.isBlank() || markdown.isBlank()) return
    val current = state.blockTranslations[blockHash]
    when (current?.status) {
      BlockTranslationStatus.LOADING, BlockTranslationStatus.SUCCESS -> return
      BlockTranslationStatus.ERROR -> if (!retry) return
      else -> Unit
    }
    if (blockTranslationJobs[blockHash]?.isActive == true) return
    _uiState.update {
      it.copy(
        blockTranslations =
          it.blockTranslations + (blockHash to TranslationBlockState(BlockTranslationStatus.LOADING)),
      )
    }
    val job =
      viewModelScope.launch {
        val result = repository.translateReadmeBlock(repoId, blockHash, markdown)
        blockTranslationJobs.remove(blockHash)
        _uiState.update { currentState ->
          val blockState =
            when (result) {
              is AppResult.Success ->
                if (result.value.output.isNotBlank()) {
                  DebugLog.info(
                    "翻译",
                    "块 ${blockHash.take(8)} ${if (result.value.cached) "命中缓存" else "生成成功"}",
                  )
                  TranslationBlockState(
                    status = BlockTranslationStatus.SUCCESS,
                    text = result.value.output,
                  )
                } else {
                  val error = AppError.Unknown(IllegalStateException("empty translation"))
                  DebugLog.event("翻译失败", "块 ${blockHash.take(8)}：翻译返回内容为空")
                  TranslationBlockState(status = BlockTranslationStatus.ERROR, error = error)
                }
              is AppResult.Failure -> {
                if (result.error !is AppError.Cancelled) {
                  DebugLog.event(
                    "翻译失败",
                    "块 ${blockHash.take(8)}：${result.error.debugSummary()}",
                  )
                }
                TranslationBlockState(status = BlockTranslationStatus.ERROR, error = result.error)
              }
            }
          currentState.copy(
            blockTranslations = currentState.blockTranslations + (blockHash to blockState),
            // 只有真实调用（非缓存命中）且成功非空时才给一次性用量提示；失败/缓存不提示。
            aiUsageNotice =
              if (
                result is AppResult.Success &&
                  !result.value.cached &&
                  result.value.billable &&
                  result.value.output.isNotBlank()
              ) {
                result.value.toUsageNotice()
              } else {
                currentState.aiUsageNotice
              },
          )
        }
      }
    blockTranslationJobs[blockHash] = job
  }

  companion object {
    fun factory(repository: GitNoteRepository, repoId: Long): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { DetailViewModel(repository = repository, repoId = repoId) }
      }
  }
}
