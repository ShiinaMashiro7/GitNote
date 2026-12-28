package com.gitnote.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.network.NetworkProxyRules
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NetworkSettingsUiState(
  val loaded: Boolean = false,
  val enabled: Boolean = false,
  val host: String = "",
  val port: String = "",
  val saving: Boolean = false,
  /** 最近一次操作错误；输入校验失败也放在这里。 */
  val error: AppError? = null,
  val saved: Boolean = false,
)

/**
 * 网络设置 ViewModel：
 * - 首次观察设置时回填已保存的代理（只读取一次，避免正在编辑时被其它设置流更新覆盖）。
 * - 启用时必须通过 [NetworkProxyRules] 校验；关闭时始终允许保存，方便直接停用。
 * - 保存后由 AppContainer 观察 DataStore 更新动态 ProxySelector，无需重启。
 */
class NetworkSettingsViewModel(
  private val repository: GitNoteRepository,
) : ViewModel() {

  private val _state = MutableStateFlow(NetworkSettingsUiState())
  val state: StateFlow<NetworkSettingsUiState> = _state.asStateFlow()

  init {
    viewModelScope.launch {
      val result = runSettingsCall { AppResult.Success(repository.observeSettings().first()) }
      when (result) {
        is AppResult.Success -> {
          val settings = result.value
          _state.update {
            it.copy(
              loaded = true,
              enabled = settings.networkProxyEnabled,
              host = settings.networkProxyHost,
              port = if (settings.networkProxyPort in 1..65535) settings.networkProxyPort.toString() else "",
              error = null,
            )
          }
        }
        is AppResult.Failure -> _state.update { it.copy(loaded = true, error = result.error) }
      }
    }
  }

  fun onEnabledChange(enabled: Boolean) {
    if (_state.value.saving) return
    _state.update { it.copy(enabled = enabled, error = null, saved = false) }
  }

  fun onHostChange(host: String) {
    if (_state.value.saving) return
    _state.update { it.copy(host = host, error = null, saved = false) }
  }

  fun onPortChange(port: String) {
    if (_state.value.saving) return
    // 只允许数字，最多 5 位；空字符串允许（表示未填写）。
    val digits = port.filter { it.isDigit() }.take(5)
    _state.update { it.copy(port = digits, error = null, saved = false) }
  }

  fun save() {
    val current = _state.value
    if (current.saving) return
    val host = current.host.trim()
    var portValue = 0
    var error: AppError? = null
    if (current.enabled) {
      val portText = current.port.trim()
      // 先校验主机（端口先传合法占位值），再校验端口，让表单错误顺序与界面字段顺序一致。
      val hostProblem = NetworkProxyRules.validate(host, 1)
      if (hostProblem != null) {
        error = AppError.Validation(hostProblem)
      } else if (portText.isEmpty()) {
        error = AppError.Validation("端口不能为空")
      } else {
        val parsed = portText.toIntOrNull()
        if (parsed == null) {
          error = AppError.Validation("端口必须是数字")
        } else {
          portValue = parsed
          NetworkProxyRules.validate(host, portValue)?.let { error = AppError.Validation(it) }
        }
      }
    } else {
      val parsed = current.port.trim().toIntOrNull()
      // 关闭代理时不阻塞用户；只有合法端口才保留，便于之后再次启用时回填。
      portValue = if (parsed != null && parsed in 1..65535) parsed else 0
    }
    if (error != null) {
      _state.update { it.copy(error = error, saved = false) }
      return
    }

    _state.update { it.copy(saving = true, error = null, saved = false) }
    viewModelScope.launch {
      val result = runSettingsCall { repository.saveNetworkProxy(current.enabled, host, portValue) }
      when (result) {
        is AppResult.Success ->
          _state.update {
            it.copy(
              saving = false,
              host = host,
              port = if (portValue > 0) portValue.toString() else "",
              saved = true,
              error = null,
            )
          }
        is AppResult.Failure ->
          _state.update { it.copy(saving = false, error = result.error, saved = false) }
      }
    }
  }

  companion object {
    fun factory(repository: GitNoteRepository): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { NetworkSettingsViewModel(repository) }
      }
  }
}
