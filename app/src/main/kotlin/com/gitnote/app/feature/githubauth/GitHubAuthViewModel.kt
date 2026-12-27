package com.gitnote.app.feature.githubauth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.runCatchingSuspend
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.DeviceCode
import com.gitnote.app.core.model.DevicePollResult
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * GitHub 授权页的不可变状态。
 *
 * [account] 非空即“已连接”（来自 observeAccount，或轮询 Success 时立即写入）；
 * [flow] 描述未连接时的设备码阶段；[showLogoutConfirm]/[logoutError] 驱动退出登录确认与错误提示。
 */
data class GitHubAuthUiState(
  val account: Account? = null,
  val flow: DeviceFlowState = DeviceFlowState.Idle,
  val loggingOut: Boolean = false,
  val showLogoutConfirm: Boolean = false,
  val logoutError: AppError? = null,
) {
  val isConnected: Boolean
    get() = account != null
}

/**
 * GitHub Device Flow 授权状态机。
 *
 * - 观察 [GitNoteRepository.observeAccount]；轮询 Success 时仓库已保存 token/account，
 *   这里同时用结果里的 account 立即进入已连接状态。
 * - 轮询循环运行在 viewModelScope：每秒递减剩余时间并刷新 UI；到达轮询间隔时调用
 *   `pollDeviceFlow`，按 intervalSeconds/SlowDown 调整下一次间隔，Pending 继续。
 * - Denied / Expired / Failure / 倒计时归零都会停止循环；离开页面（[stopPolling]）或
 *   ViewModel 销毁时取消协程并把等待中的界面恢复为初始态。
 */
class GitHubAuthViewModel(
  private val repository: GitNoteRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(GitHubAuthUiState())
  val uiState: StateFlow<GitHubAuthUiState> = _uiState.asStateFlow()

  private var pollJob: Job? = null

  /** 每次启动/停止/重新生成都会递增；旧协程的迟到结果一律丢弃。 */
  private var flowGeneration: Long = 0L

  init {
    viewModelScope.launch {
      repository.observeAccount().collect { account ->
        _uiState.update { it.copy(account = account) }
      }
    }
  }

  /**
   * 开始或重新生成设备码。
   *
   * 已连接或正在生成设备码时忽略（防止重复点击）；等待授权时调用会取消旧设备码并重新开始。
   */
  fun startDeviceFlow() {
    val state = _uiState.value
    if (state.account != null) return
    if (state.flow is DeviceFlowState.Starting) return
    pollJob?.cancel()
    pollJob = null
    val generation = ++flowGeneration
    _uiState.update {
      it.copy(
        flow = DeviceFlowState.Starting,
        showLogoutConfirm = false,
        logoutError = null,
      )
    }
    pollJob = viewModelScope.launch {
      val started = safeResult { repository.startDeviceFlow() }
      if (generation != flowGeneration) return@launch
      when (started) {
        is AppResult.Failure -> setFlowIfCurrent(generation, DeviceFlowState.Failed(started.error))
        is AppResult.Success -> runPollingLoop(started.value, generation)
      }
    }
  }

  /**
   * 离开授权页（DisposableEffect onDispose）或 ViewModel 销毁时调用：取消轮询，
   * 等待中的设备码作废并回到初始视图，避免后台继续请求 token 端点。
   */
  fun stopPolling() {
    pollJob?.cancel()
    pollJob = null
    flowGeneration++
    _uiState.update { state ->
      if (state.flow is DeviceFlowState.Starting || state.flow is DeviceFlowState.Waiting) {
        state.copy(flow = DeviceFlowState.Idle)
      } else {
        state
      }
    }
  }

  /** 打开退出登录确认框；确认前不调用仓库。 */
  fun requestLogout() {
    val state = _uiState.value
    if (state.account == null || state.loggingOut) return
    _uiState.update { it.copy(showLogoutConfirm = true, logoutError = null) }
  }

  /** 取消退出登录确认；退出请求进行中时忽略。 */
  fun cancelLogout() {
    if (_uiState.value.loggingOut) return
    _uiState.update { it.copy(showLogoutConfirm = false) }
  }

  /** 确认退出登录：调用 repository.logout()，成功后回到未连接视图。 */
  fun confirmLogout() {
    val state = _uiState.value
    if (state.loggingOut) return
    if (state.account == null) {
      _uiState.update { it.copy(showLogoutConfirm = false) }
      return
    }
    pollJob?.cancel()
    pollJob = null
    flowGeneration++
    _uiState.update { it.copy(showLogoutConfirm = false, loggingOut = true, logoutError = null) }
    viewModelScope.launch {
      when (val result = safeResult { repository.logout() }) {
        is AppResult.Success -> _uiState.update {
          it.copy(
            account = null,
            flow = DeviceFlowState.Idle,
            loggingOut = false,
            showLogoutConfirm = false,
            logoutError = null,
          )
        }
        is AppResult.Failure -> _uiState.update {
          it.copy(
            loggingOut = false,
            logoutError = result.error,
          )
        }
      }
    }
  }

  /** 关闭退出登录失败提示。 */
  fun dismissLogoutError() {
    _uiState.update { it.copy(logoutError = null) }
  }

  override fun onCleared() {
    stopPolling()
    super.onCleared()
  }

  /**
   * 单协程轮询循环：每个 tick 递减剩余秒数；计数到 0 先判过期再决定是否轮询，
   * 因此设备码过期后不会再发一次 token 请求。
   */
  private suspend fun runPollingLoop(device: DeviceCode, generation: Long) {
    var intervalSeconds = device.intervalSeconds.coerceAtLeast(MIN_INTERVAL_SECONDS)
    var remainingSeconds = device.expiresInSeconds.coerceAtLeast(0)
    val url = secureVerificationUrl(device)
    setFlowIfCurrent(
      generation,
      DeviceFlowState.Waiting(
        device = device,
        remainingSeconds = remainingSeconds,
        intervalSeconds = intervalSeconds,
        url = url,
      ),
    )
    if (generation != flowGeneration) return
    if (remainingSeconds <= 0) {
      setFlowIfCurrent(generation, DeviceFlowState.Expired)
      return
    }
    var ticksUntilPoll = intervalSeconds
    while (currentCoroutineContext().isActive && generation == flowGeneration) {
      delay(TICK_MILLIS)
      if (generation != flowGeneration) return
      remainingSeconds -= 1
      if (remainingSeconds <= 0) {
        setFlowIfCurrent(generation, DeviceFlowState.Expired)
        return
      }
      ticksUntilPoll -= 1
      if (ticksUntilPoll > 0) {
        updateWaiting(device, remainingSeconds, intervalSeconds, generation)
        continue
      }
      val result = safeResult { repository.pollDeviceFlow(device.deviceCode) }
      if (generation != flowGeneration) return
      when (result) {
        is AppResult.Failure -> {
          setFlowIfCurrent(generation, DeviceFlowState.Failed(result.error))
          return
        }
        is AppResult.Success -> when (val poll = result.value) {
          DevicePollResult.Pending -> {
            ticksUntilPoll = intervalSeconds
          }
          is DevicePollResult.SlowDown -> {
            intervalSeconds = poll.intervalSeconds.coerceAtLeast(MIN_INTERVAL_SECONDS)
            ticksUntilPoll = intervalSeconds
          }
          is DevicePollResult.Success -> {
            // 仓库已保存 token 与 account；这里立即切到已连接，不再轮询。
            _uiState.update { state ->
              state.copy(
                account = poll.account,
                flow = DeviceFlowState.Idle,
                loggingOut = false,
                showLogoutConfirm = false,
                logoutError = null,
              )
            }
            return
          }
          DevicePollResult.Denied -> {
            setFlowIfCurrent(generation, DeviceFlowState.Denied)
            return
          }
          DevicePollResult.Expired -> {
            setFlowIfCurrent(generation, DeviceFlowState.Expired)
            return
          }
        }
      }
      updateWaiting(device, remainingSeconds, intervalSeconds, generation)
    }
  }

  private fun setFlowIfCurrent(generation: Long, flow: DeviceFlowState) {
    if (generation != flowGeneration) return
    _uiState.update { it.copy(flow = flow) }
  }

  private fun updateWaiting(
    device: DeviceCode,
    remainingSeconds: Int,
    intervalSeconds: Int,
    generation: Long,
  ) {
    if (generation != flowGeneration) return
    _uiState.update { state ->
      val current = state.flow
      if (current is DeviceFlowState.Waiting && current.device.deviceCode == device.deviceCode) {
        state.copy(
          flow = current.copy(
            remainingSeconds = remainingSeconds,
            intervalSeconds = intervalSeconds,
          ),
        )
      } else {
        state
      }
    }
  }

  /** 仓库方法已返回 [AppResult]；这里只兜住意外抛出的异常，避免协程静默失败。 */
  private suspend fun <T> safeResult(block: suspend () -> AppResult<T>): AppResult<T> =
    when (val outer = runCatchingSuspend { block() }) {
      is AppResult.Success -> outer.value
      is AppResult.Failure -> outer
    }

  companion object {
    private const val TICK_MILLIS = 1_000L
    private const val MIN_INTERVAL_SECONDS = 1

    /** 手工 ViewModel 工厂，避免引入 DI 框架。 */
    fun factory(repository: GitNoteRepository): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { GitHubAuthViewModel(repository) }
      }
  }
}
