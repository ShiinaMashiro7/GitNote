package com.gitnote.app.feature.githubauth

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.DeviceCode
import java.util.Locale

/** 设备码授权流程的界面阶段；与轮询协程解耦，便于纯逻辑测试。 */
sealed interface DeviceFlowState {
  /** 尚未发起授权，展示说明与“连接 GitHub”。 */
  data object Idle : DeviceFlowState

  /** 正在调用 startDeviceFlow 获取设备码。 */
  data object Starting : DeviceFlowState

  /** 已拿到设备码，正在倒计时并按间隔轮询。 */
  data class Waiting(
    val device: DeviceCode,
    val remainingSeconds: Int,
    val intervalSeconds: Int,
    /** 仅当验证地址为 https 时非空；优先 verificationUriComplete。 */
    val url: String?,
  ) : DeviceFlowState

  /** 用户在 GitHub 拒绝授权。 */
  data object Denied : DeviceFlowState

  /** 设备码超过有效期。 */
  data object Expired : DeviceFlowState

  /** 启动或轮询失败；需要展示合适文案并停止轮询。 */
  data class Failed(val error: AppError) : DeviceFlowState
}

private const val HTTPS_PREFIX = "https://"

/**
 * 选出可以交给系统浏览器打开的验证地址：优先 verificationUriComplete，
 * 其次 verificationUri；仅接受 https://，拒绝 http、javascript、空白或带控制字符的地址。
 */
fun secureVerificationUrl(device: DeviceCode): String? =
  listOfNotNull(device.verificationUriComplete, device.verificationUri)
    .asSequence()
    .map { it.trim() }
    .firstOrNull(::isHttpsUrl)

private fun isHttpsUrl(candidate: String): Boolean {
  if (!candidate.startsWith(HTTPS_PREFIX, ignoreCase = true)) return false
  if (candidate.length <= HTTPS_PREFIX.length) return false
  if (candidate.any { it.isWhitespace() || it.isISOControl() }) return false
  return true
}

/** 将剩余秒数格式化为倒计时：小于 1 小时为 mm:ss，否则 h:mm:ss。 */
fun formatCountdown(totalSeconds: Int): String {
  val seconds = totalSeconds.coerceAtLeast(0)
  val hours = seconds / 3600
  val minutes = (seconds % 3600) / 60
  val secs = seconds % 60
  return if (hours > 0) {
    String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
  } else {
    String.format(Locale.US, "%02d:%02d", minutes, secs)
  }
}
