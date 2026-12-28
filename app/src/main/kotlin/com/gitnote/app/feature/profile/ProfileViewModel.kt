package com.gitnote.app.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.runCatchingSuspend
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.CacheStats
import com.gitnote.app.core.model.ReadmePreloadProgress
import com.gitnote.app.core.model.ReadmePreloadSummary
import com.gitnote.app.domain.repository.DemoDataActions
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 正在执行的本地数据操作；同一时间只允许一个，避免并发清理互相覆盖。 */
enum class ProfileBusy {
  REFRESH_STATS,
  CLEAR_CACHE,
  CLEAR_PERSONAL_DATA,
  LOAD_DEMO,
  CLEAR_DEMO,
  SAVE_HISTORY,
  PRELOAD,
}

/** 需要 AlertDialog 二次确认的操作。 */
enum class ProfileConfirmation {
  CLEAR_CACHE,
  CLEAR_PERSONAL_DATA,
  CLEAR_DEMO_DATA,
}

/** 操作完成后用于结果/错误提示的内容；文案由界面层按资源映射。 */
sealed interface ProfileNotice {
  data object CacheCleared : ProfileNotice
  data object PersonalDataCleared : ProfileNotice
  data object DemoDataLoaded : ProfileNotice
  data object DemoDataCleared : ProfileNotice
  data class Error(val error: AppError) : ProfileNotice
}

/**
 * “我的”页不可变状态。
 *
 * [savedCount]/[historyCount]/[hiddenCount]/[starCount]/[settings] 来自仓库 Flow，
 * [cacheStats] 由 [ProfileViewModel.refreshStats] 主动读取，[aiCacheCount] 即 AI 缓存数。
 */
data class ProfileUiState(
  val account: Account? = null,
  val savedCount: Int = 0,
  val historyCount: Int = 0,
  val hiddenCount: Int = 0,
  val starCount: Int = 0,
  val settings: AppSettings = AppSettings(),
  val cacheStats: CacheStats? = null,
  val statsLoading: Boolean = false,
  val statsError: AppError? = null,
  val busy: ProfileBusy? = null,
  val historyTogglePending: Boolean = false,
  val debugLogTogglePending: Boolean = false,
  val demoAvailable: Boolean = false,
  val pendingConfirmation: ProfileConfirmation? = null,
  val notice: ProfileNotice? = null,
  /** 正在进行的 README/图片预加载进度；不在预加载时为 null。 */
  val preloadProgress: ReadmePreloadProgress? = null,
  /** 最近一次预加载的汇总；重新开始预加载或清缓存时清空。 */
  val preloadSummary: ReadmePreloadSummary? = null,
  val preloadError: AppError? = null,
) {
  /** AI 速览/翻译的本地缓存条数。 */
  val aiCacheCount: Int
    get() = cacheStats?.aiResultCount ?: 0
}

/**
 * “我的”页状态持有者。
 *
 * - 合并观察账号、本地收藏、历史、设置、隐藏项目、GitHub Star，以及主动读取的 [CacheStats]。
 * - 清理缓存、清除个人数据、清除演示数据均先进入 [ProfileUiState.pendingConfirmation]，
 *   只有 [confirmConfirmation] 才真正调用仓库；[cancelConfirmation] 不产生副作用。
 * - 每个写操作结束后重新读取 [GitNoteRepository.cacheStats]，并在 [ProfileUiState.notice] 展示结果/错误。
 */
class ProfileViewModel(
  private val repository: GitNoteRepository,
  private val demoData: DemoDataActions? = null,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ProfileUiState(demoAvailable = demoData?.available == true))
  val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

  init {
    observeCountsAndSettings()
    observeAccount()
    refreshStats()
  }

  private fun observeCountsAndSettings() {
    viewModelScope.launch {
      combine(
        repository.observeSavedRepos(),
        repository.observeHistory(),
        repository.observeSettings(),
        repository.observeHiddenRepos(),
        repository.observeStarRepos(),
      ) { saved, history, settings, hidden, starred ->
        ProfileCounts(
          savedCount = saved.size,
          historyCount = history.size,
          hiddenCount = hidden.size,
          starCount = starred.size,
          settings = settings,
        )
      }.collect { counts ->
        _uiState.update {
          it.copy(
            savedCount = counts.savedCount,
            historyCount = counts.historyCount,
            hiddenCount = counts.hiddenCount,
            starCount = counts.starCount,
            settings = counts.settings,
          )
        }
      }
    }
  }

  private fun observeAccount() {
    viewModelScope.launch {
      repository.observeAccount().collect { account ->
        _uiState.update { it.copy(account = account) }
      }
    }
  }

  /** 手动刷新缓存占用/统计；其它操作执行期间不重复触发。 */
  fun refreshStats() {
    if (_uiState.value.busy != null) return
    _uiState.update { it.copy(busy = ProfileBusy.REFRESH_STATS, statsLoading = true, statsError = null) }
    viewModelScope.launch {
      applyStats(safeResult { repository.cacheStats() })
      _uiState.update {
        it.copy(
          statsLoading = false,
          busy = if (it.busy == ProfileBusy.REFRESH_STATS) null else it.busy,
        )
      }
    }
  }

  /** 打开“清理缓存”确认框；确认前不调用仓库。 */
  fun requestClearCache() {
    if (_uiState.value.busy != null) return
    _uiState.update { it.copy(pendingConfirmation = ProfileConfirmation.CLEAR_CACHE) }
  }

  /** 打开“清除个人数据”确认框；确认前不调用仓库。 */
  fun requestClearPersonalData() {
    if (_uiState.value.busy != null) return
    _uiState.update { it.copy(pendingConfirmation = ProfileConfirmation.CLEAR_PERSONAL_DATA) }
  }

  /** 仅当演示数据可用时打开“清除演示数据”确认框。 */
  fun requestClearDemoData() {
    val state = _uiState.value
    if (state.busy != null || !state.demoAvailable) return
    _uiState.update { it.copy(pendingConfirmation = ProfileConfirmation.CLEAR_DEMO_DATA) }
  }

  /** 取消确认框；正在执行操作时忽略。 */
  fun cancelConfirmation() {
    if (_uiState.value.busy != null) return
    _uiState.update { it.copy(pendingConfirmation = null) }
  }

  /** 确认当前确认框对应的操作。 */
  fun confirmConfirmation() {
    val state = _uiState.value
    val confirmation = state.pendingConfirmation ?: return
    if (state.busy != null) return
    when (confirmation) {
      ProfileConfirmation.CLEAR_CACHE ->
        runConfirmedAction(
          busy = ProfileBusy.CLEAR_CACHE,
          action = { repository.clearCaches() },
          onSuccess = ProfileNotice.CacheCleared,
        )
      ProfileConfirmation.CLEAR_PERSONAL_DATA ->
        runConfirmedAction(
          busy = ProfileBusy.CLEAR_PERSONAL_DATA,
          action = { repository.clearPersonalData() },
          onSuccess = ProfileNotice.PersonalDataCleared,
        )
      ProfileConfirmation.CLEAR_DEMO_DATA -> {
        val actions = demoData ?: run {
          _uiState.update { it.copy(pendingConfirmation = null) }
          return
        }
        runConfirmedAction(
          busy = ProfileBusy.CLEAR_DEMO,
          action = { actions.clearDemoData() },
          onSuccess = ProfileNotice.DemoDataCleared,
        )
      }
    }
  }

  /** 载入演示数据；仅 demoData.available 时可用。 */
  fun loadDemoData() {
    val actions = demoData ?: return
    val state = _uiState.value
    if (!state.demoAvailable || state.busy != null) return
    _uiState.update { it.copy(busy = ProfileBusy.LOAD_DEMO) }
    viewModelScope.launch {
      val notice = when (val result = safeResult { actions.loadDemoData() }) {
        is AppResult.Success -> {
          reloadStats()
          ProfileNotice.DemoDataLoaded
        }
        is AppResult.Failure -> ProfileNotice.Error(result.error)
      }
      _uiState.update {
        it.copy(
          busy = if (it.busy == ProfileBusy.LOAD_DEMO) null else it.busy,
          notice = notice,
        )
      }
    }
  }

  /** 记录浏览历史开关：写入仓库；成功后由 observeSettings 回写状态，失败则提示。 */
  fun setRecordHistory(enabled: Boolean) {
    val state = _uiState.value
    if (state.historyTogglePending || state.busy != null) return
    if (state.settings.recordHistory == enabled) return
    _uiState.update { it.copy(historyTogglePending = true) }
    viewModelScope.launch {
      val error = when (val result = runCatchingSuspend { repository.setRecordHistory(enabled) }) {
        is AppResult.Success -> null
        is AppResult.Failure -> result.error
      }
      _uiState.update {
        it.copy(
          historyTogglePending = false,
          notice = if (error != null) ProfileNotice.Error(error) else it.notice,
        )
      }
    }
  }

  /** debug 构建的调试日志开关：写入设置；开关开启/关闭由应用根观察设置后同步到日志总线。 */
  fun setDebugLoggingEnabled(enabled: Boolean) {
    val state = _uiState.value
    if (state.debugLogTogglePending || state.busy != null) return
    if (state.settings.debugLoggingEnabled == enabled) return
    _uiState.update { it.copy(debugLogTogglePending = true) }
    viewModelScope.launch {
      val error = when (val result = runCatchingSuspend { repository.setDebugLoggingEnabled(enabled) }) {
        is AppResult.Success -> null
        is AppResult.Failure -> result.error
      }
      _uiState.update {
        it.copy(
          debugLogTogglePending = false,
          notice = if (error != null) ProfileNotice.Error(error) else it.notice,
        )
      }
    }
  }

  /**
   * 手动预加载一批 README 与图片（最多 8 个缺失/过期仓库）。期间占用 [ProfileUiState.busy]，
   * 按钮与其他清理/加载操作互斥；进度写入 [ProfileUiState.preloadProgress]。
   * 批次内部的 README/图片错误会汇总在 [ProfileUiState.preloadSummary]（并写错误日志），
   * 只有整批无法执行（如仓库抛异常）才写 [ProfileUiState.preloadError]。
   */
  fun preloadReadmes() {
    val state = _uiState.value
    if (state.busy != null) return
    _uiState.update {
      it.copy(
        busy = ProfileBusy.PRELOAD,
        preloadProgress = null,
        preloadSummary = null,
        preloadError = null,
      )
    }
    viewModelScope.launch {
      val result =
        safeResult {
          repository.preloadReadmesAndImages { progress ->
            _uiState.update { it.copy(preloadProgress = progress) }
          }
        }
      when (result) {
        is AppResult.Success -> {
          reloadStats()
          _uiState.update {
            it.copy(
              busy = if (it.busy == ProfileBusy.PRELOAD) null else it.busy,
              preloadProgress = null,
              preloadSummary = result.value,
              preloadError = null,
            )
          }
        }
        is AppResult.Failure ->
          _uiState.update {
            it.copy(
              busy = if (it.busy == ProfileBusy.PRELOAD) null else it.busy,
              preloadProgress = null,
              preloadError = result.error,
            )
          }
      }
    }
  }

  /** 关闭结果/错误提示框。 */
  fun dismissNotice() {
    _uiState.update { it.copy(notice = null) }
  }

  private fun runConfirmedAction(
    busy: ProfileBusy,
    action: suspend () -> AppResult<Unit>,
    onSuccess: ProfileNotice,
  ) {
    val resetPreload = busy == ProfileBusy.CLEAR_CACHE || busy == ProfileBusy.CLEAR_PERSONAL_DATA
    _uiState.update { it.copy(busy = busy) }
    viewModelScope.launch {
      val notice = when (val result = safeResult { action() }) {
        is AppResult.Success -> {
          reloadStats()
          onSuccess
        }
        is AppResult.Failure -> ProfileNotice.Error(result.error)
      }
      _uiState.update {
        it.copy(
          busy = if (it.busy == busy) null else it.busy,
          pendingConfirmation = null,
          notice = notice,
          preloadProgress = if (resetPreload) null else it.preloadProgress,
          preloadSummary = if (resetPreload) null else it.preloadSummary,
          preloadError = if (resetPreload) null else it.preloadError,
        )
      }
    }
  }

  /** 操作后的统计重读：不改变 busy，只更新缓存统计与错误。 */
  private suspend fun reloadStats() {
    _uiState.update { it.copy(statsLoading = true) }
    applyStats(safeResult { repository.cacheStats() })
    _uiState.update { it.copy(statsLoading = false) }
  }

  private fun applyStats(result: AppResult<CacheStats>) {
    when (result) {
      is AppResult.Success -> _uiState.update { it.copy(cacheStats = result.value, statsError = null) }
      is AppResult.Failure -> _uiState.update { it.copy(statsError = result.error) }
    }
  }

  /** 仓库方法已返回 [AppResult]；这里只兜住意外抛出的异常，避免协程静默失败。 */
  private suspend fun <T> safeResult(block: suspend () -> AppResult<T>): AppResult<T> =
    when (val outer = runCatchingSuspend { block() }) {
      is AppResult.Success -> outer.value
      is AppResult.Failure -> outer
    }

  private data class ProfileCounts(
    val savedCount: Int,
    val historyCount: Int,
    val hiddenCount: Int,
    val starCount: Int,
    val settings: AppSettings,
  )

  companion object {
    /** 手工 ViewModel 工厂，避免引入 DI 框架。 */
    fun factory(repository: GitNoteRepository, demoData: DemoDataActions?): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { ProfileViewModel(repository, demoData) }
      }
  }
}
