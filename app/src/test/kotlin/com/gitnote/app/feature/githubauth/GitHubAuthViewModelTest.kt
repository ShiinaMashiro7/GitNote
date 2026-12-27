package com.gitnote.app.feature.githubauth

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.DeviceCode
import com.gitnote.app.core.model.DevicePollResult
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GitHubAuthViewModel 轮询状态机测试：虚拟时间驱动倒计时/轮询间隔，
 * 覆盖 Pending、SlowDown、Success、Denied、Expired、Failure、倒计时归零、
 * 重新生成、离开取消、重复点击防护与退出登录确认。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GitHubAuthViewModelTest {

  private fun authTest(block: suspend TestScope.() -> Unit) = runTest {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    try {
      block()
    } finally {
      Dispatchers.resetMain()
    }
  }

  /** 推进虚拟时间到下一整秒并执行到点的任务（tick 与 delay 均按整秒调度）。 */
  private fun TestScope.tick(seconds: Int) {
    advanceTimeBy(seconds * 1_000L)
    runCurrent()
  }

  @Test
  fun `start failure stops without polling`() = authTest {
    val repo = AuthFakeRepository().apply { startResult = AppResult.Failure(AppError.NotConfigured) }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()

    assertEquals(1, repo.startCalls)
    assertEquals(DeviceFlowState.Failed(AppError.NotConfigured), vm.uiState.value.flow)
    assertFalse(vm.uiState.value.isConnected)
    tick(30)
    assertTrue(repo.polledCodes.isEmpty())
  }

  @Test
  fun `validation failure from start is exposed as failed state`() = authTest {
    val repo =
      AuthFakeRepository().apply {
        startResult = AppResult.Failure(AppError.Validation("GitHub Client ID 未配置"))
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()

    assertEquals(
      DeviceFlowState.Failed(AppError.Validation("GitHub Client ID 未配置")),
      vm.uiState.value.flow,
    )
    assertTrue(repo.polledCodes.isEmpty())
  }

  @Test
  fun `polls at interval and connects on success`() = authTest {
    val account = testAccount()
    val repo =
      AuthFakeRepository().apply {
        startResult = AppResult.Success(testDevice(expiresInSeconds = 20, intervalSeconds = 3))
        pollResults.addLast(AppResult.Success(DevicePollResult.Pending))
        pollResults.addLast(AppResult.Success(DevicePollResult.SlowDown(5)))
        pollResults.addLast(AppResult.Success(DevicePollResult.Success(account)))
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()
    val waiting = vm.uiState.value.flow as DeviceFlowState.Waiting
    assertEquals("device-1", waiting.device.deviceCode)
    assertEquals(USER_CODE, waiting.device.userCode)
    assertEquals(20, waiting.remainingSeconds)
    assertEquals(3, waiting.intervalSeconds)
    assertEquals(VERIFICATION_COMPLETE_URL, waiting.url)

    tick(2)
    assertTrue(repo.polledCodes.isEmpty())
    assertEquals(18, (vm.uiState.value.flow as DeviceFlowState.Waiting).remainingSeconds)

    tick(1) // t=3s：第一次轮询 Pending
    assertEquals(listOf("device-1"), repo.polledCodes)
    assertEquals(17, (vm.uiState.value.flow as DeviceFlowState.Waiting).remainingSeconds)

    tick(2) // 仍按 3s 间隔等待
    assertEquals(1, repo.polledCodes.size)
    tick(1) // t=6s：SlowDown(5)
    assertEquals(2, repo.polledCodes.size)
    val slowed = vm.uiState.value.flow as DeviceFlowState.Waiting
    assertEquals(5, slowed.intervalSeconds)
    assertEquals(14, slowed.remainingSeconds)

    tick(4) // 新间隔 5s 尚未到
    assertEquals(2, repo.polledCodes.size)
    tick(1) // t=11s：Success
    assertEquals(3, repo.polledCodes.size)

    val state = vm.uiState.value
    assertEquals(account, state.account)
    assertTrue(state.isConnected)
    assertEquals(DeviceFlowState.Idle, state.flow)

    tick(30)
    assertEquals(3, repo.polledCodes.size)
  }

  @Test
  fun `countdown expiry stops polling before another request`() = authTest {
    val repo =
      AuthFakeRepository().apply {
        startResult = AppResult.Success(testDevice(expiresInSeconds = 4, intervalSeconds = 2))
        pollResults.addLast(AppResult.Success(DevicePollResult.Pending))
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()
    tick(2)
    assertEquals(1, repo.polledCodes.size)
    assertEquals(2, (vm.uiState.value.flow as DeviceFlowState.Waiting).remainingSeconds)

    tick(1)
    assertEquals(1, (vm.uiState.value.flow as DeviceFlowState.Waiting).remainingSeconds)

    tick(1) // t=4s：倒计时归零，先判过期，不再发轮询
    assertEquals(DeviceFlowState.Expired, vm.uiState.value.flow)
    assertEquals(1, repo.polledCodes.size)

    tick(20)
    assertEquals(1, repo.polledCodes.size)
  }

  @Test
  fun `already expired device code shows expired without polling`() = authTest {
    val repo =
      AuthFakeRepository().apply {
        startResult = AppResult.Success(testDevice(expiresInSeconds = 0, intervalSeconds = 3))
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()

    assertEquals(DeviceFlowState.Expired, vm.uiState.value.flow)
    tick(10)
    assertTrue(repo.polledCodes.isEmpty())
  }

  @Test
  fun `denied stops polling and exposes denied state`() = authTest {
    val repo =
      AuthFakeRepository().apply {
        pollResults.addLast(AppResult.Success(DevicePollResult.Denied))
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()
    tick(3)

    assertEquals(DeviceFlowState.Denied, vm.uiState.value.flow)
    assertNull(vm.uiState.value.account)
    tick(20)
    assertEquals(1, repo.polledCodes.size)
  }

  @Test
  fun `expired poll result stops polling`() = authTest {
    val repo =
      AuthFakeRepository().apply {
        pollResults.addLast(AppResult.Success(DevicePollResult.Expired))
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()
    tick(3)

    assertEquals(DeviceFlowState.Expired, vm.uiState.value.flow)
    tick(20)
    assertEquals(1, repo.polledCodes.size)
  }

  @Test
  fun `poll failure exposes error and stops polling`() = authTest {
    val repo =
      AuthFakeRepository().apply {
        pollResults.addLast(AppResult.Failure(AppError.Offline))
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()
    tick(3)

    assertEquals(DeviceFlowState.Failed(AppError.Offline), vm.uiState.value.flow)
    tick(20)
    assertEquals(1, repo.polledCodes.size)
  }

  @Test
  fun `regenerate cancels previous device code and starts a new flow`() = authTest {
    val repo =
      AuthFakeRepository().apply {
        startResult = AppResult.Success(testDevice(deviceCode = "device-1", expiresInSeconds = 30, intervalSeconds = 2))
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()
    tick(2)
    assertEquals(listOf("device-1"), repo.polledCodes)

    repo.startResult =
      AppResult.Success(
        testDevice(
          deviceCode = "device-2",
          userCode = "WXYZ-9876",
          expiresInSeconds = 30,
          intervalSeconds = 2,
        ),
      )
    vm.startDeviceFlow()
    runCurrent()

    val waiting = vm.uiState.value.flow as DeviceFlowState.Waiting
    assertEquals("device-2", waiting.device.deviceCode)
    assertEquals("WXYZ-9876", waiting.device.userCode)
    assertEquals(30, waiting.remainingSeconds)
    assertEquals(2, repo.startCalls)

    tick(1)
    assertEquals(listOf("device-1"), repo.polledCodes) // 旧设备码不再被轮询
    tick(1)
    assertEquals(listOf("device-1", "device-2"), repo.polledCodes)

    // 结束前取消仍在等待的轮询协程，避免测试清理阶段在 Main 被重置后恢复。
    vm.stopPolling()
    runCurrent()
  }

  @Test
  fun `stop polling cancels waiting flow and allows a fresh start`() = authTest {
    val repo =
      AuthFakeRepository().apply {
        startResult = AppResult.Success(testDevice(expiresInSeconds = 30, intervalSeconds = 2))
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()
    assertTrue(vm.uiState.value.flow is DeviceFlowState.Waiting)

    vm.stopPolling()
    runCurrent()
    assertEquals(DeviceFlowState.Idle, vm.uiState.value.flow)

    tick(10)
    assertTrue(repo.polledCodes.isEmpty())

    vm.startDeviceFlow()
    runCurrent()
    assertTrue(vm.uiState.value.flow is DeviceFlowState.Waiting)
    tick(2)
    assertEquals(1, repo.polledCodes.size)

    // 结束前取消仍在等待的轮询协程，避免测试清理阶段在 Main 被重置后恢复。
    vm.stopPolling()
    runCurrent()
  }

  @Test
  fun `stop polling while starting discards late device code`() = authTest {
    val gate = CompletableDeferred<AppResult<DeviceCode>>()
    val repo = AuthFakeRepository().apply { startGate = gate }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()
    assertEquals(DeviceFlowState.Starting, vm.uiState.value.flow)

    vm.startDeviceFlow() // 正在生成设备码时忽略重复点击
    runCurrent()
    assertEquals(1, repo.startCalls)

    vm.stopPolling()
    runCurrent()
    assertEquals(DeviceFlowState.Idle, vm.uiState.value.flow)

    gate.complete(AppResult.Success(testDevice()))
    runCurrent()
    assertEquals(DeviceFlowState.Idle, vm.uiState.value.flow)
    tick(10)
    assertTrue(repo.polledCodes.isEmpty())
  }

  @Test
  fun `stop polling does not allow a stale success to connect`() = authTest {
    val gate = CompletableDeferred<AppResult<DevicePollResult>>()
    val repo =
      AuthFakeRepository().apply {
        startResult = AppResult.Success(testDevice(expiresInSeconds = 30, intervalSeconds = 2))
        pollGate = gate
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()
    tick(2)
    assertEquals(1, repo.polledCodes.size)

    vm.stopPolling()
    runCurrent()
    gate.complete(AppResult.Success(DevicePollResult.Success(testAccount())))
    runCurrent()

    assertEquals(DeviceFlowState.Idle, vm.uiState.value.flow)
    assertNull(vm.uiState.value.account)
    assertFalse(vm.uiState.value.isConnected)
  }

  @Test
  fun `observed account switches to connected state`() = authTest {
    val repo = AuthFakeRepository()
    val vm = GitHubAuthViewModel(repo)
    runCurrent()
    assertFalse(vm.uiState.value.isConnected)

    repo.account.value = testAccount("octocat")
    runCurrent()

    assertEquals("octocat", vm.uiState.value.account?.login)
    assertEquals("public_repo", vm.uiState.value.account?.scopes)
    assertTrue(vm.uiState.value.isConnected)
  }

  @Test
  fun `start is ignored while already connected`() = authTest {
    val repo = AuthFakeRepository().apply { account.value = testAccount() }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.startDeviceFlow()
    runCurrent()

    assertEquals(0, repo.startCalls)
    assertTrue(vm.uiState.value.isConnected)
    assertEquals(DeviceFlowState.Idle, vm.uiState.value.flow)
  }

  @Test
  fun `logout requires confirmation and returns to disconnected view`() = authTest {
    val account = testAccount()
    val repo = AuthFakeRepository().apply { this.account.value = account }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()
    assertTrue(vm.uiState.value.isConnected)

    vm.requestLogout()
    assertEquals(true, vm.uiState.value.showLogoutConfirm)
    assertEquals(0, repo.logoutCalls)

    vm.cancelLogout()
    assertFalse(vm.uiState.value.showLogoutConfirm)
    assertEquals(0, repo.logoutCalls)

    vm.requestLogout()
    vm.confirmLogout()
    runCurrent()

    assertEquals(1, repo.logoutCalls)
    val state = vm.uiState.value
    assertNull(state.account)
    assertFalse(state.isConnected)
    assertEquals(DeviceFlowState.Idle, state.flow)
    assertFalse(state.showLogoutConfirm)
    assertFalse(state.loggingOut)
    assertNull(state.logoutError)
  }

  @Test
  fun `logout failure keeps account connected and surfaces error`() = authTest {
    val repo =
      AuthFakeRepository().apply {
        account.value = testAccount()
        logoutResult = AppResult.Failure(AppError.Offline)
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.requestLogout()
    vm.confirmLogout()
    runCurrent()

    val state = vm.uiState.value
    assertEquals(1, repo.logoutCalls)
    assertEquals(AppError.Offline, state.logoutError)
    assertEquals("linyu", state.account?.login)
    assertFalse(state.loggingOut)
    assertFalse(state.showLogoutConfirm)

    vm.dismissLogoutError()
    assertNull(vm.uiState.value.logoutError)
  }

  @Test
  fun `logout is not repeated while in flight`() = authTest {
    val gate = CompletableDeferred<AppResult<Unit>>()
    val repo =
      AuthFakeRepository().apply {
        account.value = testAccount()
        logoutGate = gate
      }
    val vm = GitHubAuthViewModel(repo)
    runCurrent()

    vm.requestLogout()
    vm.confirmLogout()
    runCurrent()
    assertTrue(vm.uiState.value.loggingOut)

    vm.requestLogout()
    vm.cancelLogout()
    vm.confirmLogout()
    runCurrent()
    assertEquals(1, repo.logoutCalls)
    assertTrue(vm.uiState.value.loggingOut)

    gate.complete(AppResult.Success(Unit))
    runCurrent()
    assertNull(vm.uiState.value.account)
    assertFalse(vm.uiState.value.loggingOut)
  }
}

private const val USER_CODE = "ABCD-1234"
private const val VERIFICATION_COMPLETE_URL = "https://github.com/login/device?user_code=ABCD-1234"

private fun testDevice(
  deviceCode: String = "device-1",
  userCode: String = USER_CODE,
  expiresInSeconds: Int = 20,
  intervalSeconds: Int = 3,
  verificationUri: String = "https://github.com/login/device",
  verificationUriComplete: String? = VERIFICATION_COMPLETE_URL,
) = DeviceCode(
  deviceCode = deviceCode,
  userCode = userCode,
  verificationUri = verificationUri,
  verificationUriComplete = verificationUriComplete,
  expiresInSeconds = expiresInSeconds,
  intervalSeconds = intervalSeconds,
)

private fun testAccount(login: String = "linyu") =
  Account(
    githubUserId = 42L,
    login = login,
    displayName = "林屿",
    avatarUrl = null,
    scopes = "public_repo",
    authenticatedAt = 1L,
    lastCheckedAt = 2L,
  )

private class AuthFakeRepository : FakeGitNoteRepository() {
  val account = MutableStateFlow<Account?>(null)

  var startResult: AppResult<DeviceCode> = AppResult.Success(testDevice())
  var startCalls = 0
  var startGate: CompletableDeferred<AppResult<DeviceCode>>? = null

  val polledCodes = mutableListOf<String>()
  val pollResults = ArrayDeque<AppResult<DevicePollResult>>()
  var pollGate: CompletableDeferred<AppResult<DevicePollResult>>? = null

  var logoutResult: AppResult<Unit> = AppResult.Success(Unit)
  var logoutCalls = 0
  var logoutGate: CompletableDeferred<AppResult<Unit>>? = null

  override fun observeAccount(): Flow<Account?> = account

  override suspend fun startDeviceFlow(): AppResult<DeviceCode> {
    startCalls++
    return startGate?.await() ?: startResult
  }

  override suspend fun pollDeviceFlow(deviceCode: String): AppResult<DevicePollResult> {
    polledCodes += deviceCode
    val gate = pollGate
    if (gate != null) return gate.await()
    return pollResults.removeFirstOrNull() ?: AppResult.Success(DevicePollResult.Pending)
  }

  override suspend fun logout(): AppResult<Unit> {
    logoutCalls++
    val result = logoutGate?.await() ?: logoutResult
    if (result is AppResult.Success) account.value = null
    return result
  }
}
