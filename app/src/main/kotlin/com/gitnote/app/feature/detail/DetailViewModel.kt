package com.gitnote.app.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.getOrNull
import com.gitnote.app.core.common.runCatchingSuspend
import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.RepoDetail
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
 * - README 译文只在用户切到“译文”后查询缓存/生成，不在进入页面时自动请求。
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
  private var translationJob: Job? = null

  init {
    observeDetail()
    observeAccount()
    refreshRepoAndReadme(force = false)
  }

  private fun observeDetail() {
    viewModelScope.launch {
      repository.observeRepoDetail(repoId).collect { detail ->
        _uiState.update { state ->
          val (translation, showTranslation) =
            reconcileTranslation(state.translation, state.showTranslation, detail)
          // README 变化/缺失导致旧译文被丢弃时，旧译文对应的用量提示也一并清掉，避免残留。
          val translationInvalidated = translation != state.translation
          state.copy(
            detail = detail,
            translation = translation,
            showTranslation = showTranslation,
            aiUsageNotice = if (translationInvalidated) null else state.aiUsageNotice,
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

  /** 切换原文/译文；只有切到译文时才查询缓存并按需生成，进入页面时不会自动请求。 */
  fun setShowTranslation(show: Boolean) {
    _uiState.update { it.copy(showTranslation = show) }
    if (show) requestTranslation()
  }

  fun retryTranslation() {
    if (_uiState.value.translation.status == TranslationStatus.LOADING) return
    requestTranslation()
  }

  /** 用户关闭“翻译完成”的用量提示框；不影响译文展示。 */
  fun dismissAiUsageNotice() {
    _uiState.update { it.copy(aiUsageNotice = null) }
  }

  private fun requestTranslation() {
    val state = _uiState.value
    val detail = state.detail ?: return
    val readme = detail.readme ?: return
    val sha = readme.contentSha
    val current = state.translation
    if (current.readmeSha == sha &&
      (current.status == TranslationStatus.SUCCESS || current.status == TranslationStatus.LOADING)
    ) {
      return
    }
    if (translationJob?.isActive == true) return
    _uiState.update {
      it.copy(
        translation = TranslationUiState(status = TranslationStatus.LOADING, readmeSha = sha),
        // 开始任何新翻译请求（含重试）都先清掉上一次的用量提示，避免提示与本次结果错配。
        aiUsageNotice = null,
      )
    }
    translationJob =
      viewModelScope.launch {
        val cachedResult = repository.findCachedAi(AiTask.README_TRANSLATION, repoId)
        // 只有本次真正调用 generateAi 且返回非缓存、非空结果时才提示用量；
        // 纯缓存命中（包括缓存内容自带 tokens/cost）不提示，因为没有产生本次消耗。
        var generatedNotice: AiUsageNotice? = null
        val result: AppResult<String> =
          when (cachedResult) {
            is AppResult.Success -> {
              val cached = cachedResult.value
              if (cached != null && cached.output.isNotBlank()) {
                AppResult.Success(cached.output)
              } else {
                when (val generated = repository.generateAi(AiTask.README_TRANSLATION, repoId)) {
                  is AppResult.Success -> {
                    if (!generated.value.cached && generated.value.output.isNotBlank()) {
                      generatedNotice = generated.value.toUsageNotice()
                    }
                    AppResult.Success(generated.value.output)
                  }
                  is AppResult.Failure -> generated
                }
              }
            }
            is AppResult.Failure -> cachedResult
          }
        // README 在请求期间已变化时丢弃旧结果，避免把旧译文展示到新 README 上；
        // 此时也不更新 aiUsageNotice（请求开始时已清空，旧提示不会残留）。
        if (_uiState.value.detail?.readme?.contentSha != sha) return@launch
        _uiState.update { currentState ->
          currentState.copy(
            translation =
              when (result) {
                is AppResult.Success ->
                  if (result.value.isNotBlank()) {
                    TranslationUiState(
                      status = TranslationStatus.SUCCESS,
                      text = result.value,
                      readmeSha = sha,
                    )
                  } else {
                    TranslationUiState(
                      status = TranslationStatus.ERROR,
                      readmeSha = sha,
                      error = AppError.Unknown(IllegalStateException("empty translation")),
                    )
                  }
                is AppResult.Failure ->
                  TranslationUiState(
                    status = TranslationStatus.ERROR,
                    readmeSha = sha,
                    error = result.error,
                  )
              },
            aiUsageNotice =
              if (result is AppResult.Success && result.value.isNotBlank()) {
                generatedNotice
              } else {
                null
              },
          )
        }
      }
  }

  companion object {
    fun factory(repository: GitNoteRepository, repoId: Long): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { DetailViewModel(repository = repository, repoId = repoId) }
      }
  }
}
