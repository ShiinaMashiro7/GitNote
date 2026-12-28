package com.gitnote.app.feature.settings

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkSettingsViewModelTest {

  private val dispatcher = UnconfinedTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `loads saved proxy into form`() = runTest(dispatcher) {
    val repo =
      FakeNetworkRepository(
        AppSettings(networkProxyEnabled = true, networkProxyHost = "127.0.0.1", networkProxyPort = 7890),
      )
    val vm = NetworkSettingsViewModel(repo)
    advanceUntilIdle()

    val state = vm.state.value
    assertTrue(state.loaded)
    assertTrue(state.enabled)
    assertEquals("127.0.0.1", state.host)
    assertEquals("7890", state.port)
    assertNull(state.error)
  }

  @Test
  fun `enabled proxy requires host and valid port before calling repository`() = runTest(dispatcher) {
    val repo = FakeNetworkRepository()
    val vm = NetworkSettingsViewModel(repo)
    advanceUntilIdle()

    vm.onEnabledChange(true)
    vm.save()
    runCurrent()
    assertTrue(repo.saveCalls.isEmpty())
    assertTrue((vm.state.value.error as AppError.Validation).reason.contains("主机"))

    vm.onHostChange("proxy.example.com")
    vm.save()
    runCurrent()
    assertTrue(repo.saveCalls.isEmpty())
    assertTrue((vm.state.value.error as AppError.Validation).reason.contains("端口"))

    vm.onHostChange("http://proxy.example.com")
    vm.onPortChange("7890")
    vm.save()
    runCurrent()
    assertTrue(repo.saveCalls.isEmpty())
    assertTrue((vm.state.value.error as AppError.Validation).reason.contains("http://"))

    vm.onHostChange("proxy.example.com")
    vm.onPortChange("70000")
    vm.save()
    runCurrent()
    assertTrue(repo.saveCalls.isEmpty())
    assertTrue((vm.state.value.error as AppError.Validation).reason.contains("65535"))
    assertFalse(vm.state.value.saved)
    assertFalse(vm.state.value.saving)
  }

  @Test
  fun `save enabled proxy trims host and persists through repository`() = runTest(dispatcher) {
    val repo = FakeNetworkRepository()
    val vm = NetworkSettingsViewModel(repo)
    advanceUntilIdle()

    vm.onEnabledChange(true)
    vm.onHostChange("  proxy.example.com  ")
    vm.onPortChange("7890")
    vm.save()
    advanceUntilIdle()

    assertEquals(listOf(Triple(true, "proxy.example.com", 7890)), repo.saveCalls)
    val state = vm.state.value
    assertFalse(state.saving)
    assertTrue(state.saved)
    assertNull(state.error)
    assertEquals("proxy.example.com", state.host)
    assertEquals("7890", state.port)
    assertTrue(repo.settings.value.networkProxyEnabled)
    assertEquals("proxy.example.com", repo.settings.value.networkProxyHost)
    assertEquals(7890, repo.settings.value.networkProxyPort)
  }

  @Test
  fun `port input keeps digits only and at most five characters`() = runTest(dispatcher) {
    val repo = FakeNetworkRepository()
    val vm = NetworkSettingsViewModel(repo)
    advanceUntilIdle()
    vm.onPortChange("ab80c90xyz12")
    assertEquals("80901", vm.state.value.port)
  }

  @Test
  fun `disabling proxy saves without requiring valid fields`() = runTest(dispatcher) {
    val repo =
      FakeNetworkRepository(
        AppSettings(networkProxyEnabled = true, networkProxyHost = "127.0.0.1", networkProxyPort = 7890),
      )
    val vm = NetworkSettingsViewModel(repo)
    advanceUntilIdle()

    vm.onEnabledChange(false)
    vm.onPortChange("x")
    vm.save()
    advanceUntilIdle()

    assertEquals(listOf(Triple(false, "127.0.0.1", 0)), repo.saveCalls)
    assertTrue(vm.state.value.saved)
    assertFalse(vm.state.value.enabled)
    assertNull(vm.state.value.error)
    assertEquals("", vm.state.value.port)
    assertFalse(repo.settings.value.networkProxyEnabled)
    assertEquals(0, repo.settings.value.networkProxyPort)
  }

  @Test
  fun `repository failure surfaces error and keeps form unpersisted`() = runTest(dispatcher) {
    val repo = FakeNetworkRepository()
    repo.saveResult = AppResult.Failure(AppError.Offline)
    val vm = NetworkSettingsViewModel(repo)
    advanceUntilIdle()
    vm.onEnabledChange(true)
    vm.onHostChange("127.0.0.1")
    vm.onPortChange("7890")
    vm.save()
    advanceUntilIdle()

    assertEquals(AppError.Offline, vm.state.value.error)
    assertFalse(vm.state.value.saved)
    assertFalse(vm.state.value.saving)
    assertFalse(repo.settings.value.networkProxyEnabled)
  }

  private class FakeNetworkRepository(initial: AppSettings = AppSettings()) : FakeGitNoteRepository() {
    val settings = MutableStateFlow(initial)
    val saveCalls = mutableListOf<Triple<Boolean, String, Int>>()
    var saveResult: AppResult<Unit> = AppResult.Success(Unit)

    override fun observeSettings(): Flow<AppSettings> = settings

    override suspend fun saveNetworkProxy(enabled: Boolean, host: String, port: Int): AppResult<Unit> {
      saveCalls += Triple(enabled, host, port)
      if (saveResult is AppResult.Success) {
        settings.value =
          settings.value.copy(
            networkProxyEnabled = enabled,
            networkProxyHost = host,
            networkProxyPort = port,
          )
      }
      return saveResult
    }
  }
}
