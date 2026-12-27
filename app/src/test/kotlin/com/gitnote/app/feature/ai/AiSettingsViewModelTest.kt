package com.gitnote.app.feature.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * AI 设置 ViewModel 行为测试：加载/不回显 Key、校验后再保存、仅输入新 Key 才 setAiKey、
 * 保存中禁止重复提交、移除 Key、错误反馈。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AiSettingsViewModelTest {

  private val dispatcher = StandardTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private class FakeSettingsRepository(
    initial: AppSettings = AppSettings(),
  ) : FakeGitNoteRepository() {
    val settings = MutableStateFlow(initial)
    var saveResult: AppResult<Unit> = AppResult.Success(Unit)
    var keyResult: AppResult<Unit> = AppResult.Success(Unit)
    var removeThrows: Throwable? = null
    var saveGate: CompletableDeferred<Unit>? = null
    var removeGate: CompletableDeferred<Unit>? = null

    val saveCalls = mutableListOf<Triple<String, String, String>>()
    val keyCalls = mutableListOf<String>()
    var removeCalls = 0

    override fun observeSettings(): Flow<AppSettings> = settings

    override suspend fun saveAiConfig(
      baseUrl: String,
      model: String,
      targetLanguage: String,
    ): AppResult<Unit> {
      saveCalls += Triple(baseUrl, model, targetLanguage)
      saveGate?.await()
      if (saveResult is AppResult.Success) {
        settings.value =
          settings.value.copy(baseUrl = baseUrl, model = model, targetLanguage = targetLanguage)
      }
      return saveResult
    }

    override suspend fun setAiKey(apiKey: String): AppResult<Unit> {
      keyCalls += apiKey
      if (keyResult is AppResult.Success) {
        settings.value = settings.value.copy(keyConfigured = true)
      }
      return keyResult
    }

    override suspend fun removeAiKey() {
      removeCalls++
      removeGate?.await()
      removeThrows?.let { throw it }
      settings.value = settings.value.copy(keyConfigured = false)
    }
  }

  private suspend fun kotlinx.coroutines.test.TestScope.loadedViewModel(
    repo: FakeSettingsRepository,
  ): AiSettingsViewModel {
    val vm = AiSettingsViewModel(repo)
    advanceUntilIdle()
    return vm
  }

  @Test
  fun loadPopulatesFormFromSettingsAndNeverExposesSavedKey() = runTest(dispatcher) {
    val repo =
      FakeSettingsRepository(
        AppSettings(
          baseUrl = "https://api.example.com/v1",
          model = "custom-model",
          keyConfigured = true,
          targetLanguage = "en",
        ),
      )
    val vm = loadedViewModel(repo)

    val state = vm.state.value
    assertTrue(state.loaded)
    assertEquals("https://api.example.com/v1", state.baseUrl)
    assertEquals("custom-model", state.model)
    assertEquals("en", state.targetLanguage)
    assertTrue(state.keyConfigured)
    assertEquals("", state.apiKeyInput)
    assertTrue(state.canSubmit)
    assertNull(state.feedback)
  }

  @Test
  fun laterSettingsEmissionsOnlySyncKeyFlagAndDoNotClobberEdits() = runTest(dispatcher) {
    val repo = FakeSettingsRepository(AppSettings(keyConfigured = true))
    val vm = loadedViewModel(repo)

    vm.onBaseUrlChange("https://my.example.com")
    vm.onModelChange("my-model")
    assertTrue(vm.state.value.errors.hasErrors.not())

    repo.settings.value =
      AppSettings(
        baseUrl = "https://other.example.com",
        model = "other",
        keyConfigured = false,
        targetLanguage = "en",
      )
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals("https://my.example.com", state.baseUrl)
    assertEquals("my-model", state.model)
    assertEquals("zh-CN", state.targetLanguage)
    assertFalse(state.keyConfigured)
  }

  @Test
  fun invalidFormShowsFieldErrorsAndNeverCallsRepository() = runTest(dispatcher) {
    val repo = FakeSettingsRepository()
    val vm = loadedViewModel(repo)

    vm.onBaseUrlChange("http://insecure.example.com")
    vm.onModelChange("   ")
    vm.onApiKeyChange("sk-should-not-be-sent")
    vm.save()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(AiSettingsFieldError.BASE_URL_MUST_USE_HTTPS, state.errors.baseUrl)
    assertEquals(AiSettingsFieldError.MODEL_REQUIRED, state.errors.model)
    assertEquals(AiSettingsFeedback.FixFields, state.feedback)
    assertEquals(AiSettingsBusy.None, state.busy)
    assertTrue(repo.saveCalls.isEmpty())
    assertTrue(repo.keyCalls.isEmpty())

    // 编辑有误字段会清除该字段错误
    vm.onModelChange("deepseek-chat")
    assertNull(vm.state.value.errors.model)
    assertEquals(AiSettingsFieldError.BASE_URL_MUST_USE_HTTPS, vm.state.value.errors.baseUrl)
  }

  @Test
  fun saveWithoutNewKeyOnlySavesConfig() = runTest(dispatcher) {
    val repo = FakeSettingsRepository(AppSettings(keyConfigured = true, model = "old-model"))
    val vm = loadedViewModel(repo)

    vm.onBaseUrlChange("  https://api.example.com/v1  ")
    vm.onModelChange("  deepseek-chat  ")
    vm.onTargetLanguageChange("en")
    vm.save()
    advanceUntilIdle()

    assertEquals(
      listOf(Triple("https://api.example.com/v1", "deepseek-chat", "en")),
      repo.saveCalls,
    )
    assertTrue("未输入新 Key 时不得调用 setAiKey", repo.keyCalls.isEmpty())
    val state = vm.state.value
    assertEquals(AiSettingsFeedback.Saved(keySaved = false), state.feedback)
    assertEquals(AiSettingsBusy.None, state.busy)
    assertEquals("", state.apiKeyInput)
    assertTrue(state.keyConfigured)
  }

  @Test
  fun saveWithNewKeyCallsSetAiKeyAndNeverKeepsKeyInState() = runTest(dispatcher) {
    val repo = FakeSettingsRepository(AppSettings(keyConfigured = false))
    val vm = loadedViewModel(repo)

    vm.onApiKeyChange("  sk-new-secret-123  ")
    // 输入期间允许保留草稿以支持文本框编辑
    assertEquals("  sk-new-secret-123  ", vm.state.value.apiKeyInput)

    vm.save()
    advanceUntilIdle()

    assertEquals(1, repo.saveCalls.size)
    assertEquals(listOf("sk-new-secret-123"), repo.keyCalls)
    val state = vm.state.value
    assertEquals(AiSettingsFeedback.Saved(keySaved = true), state.feedback)
    assertEquals("", state.apiKeyInput)
    assertTrue(state.keyConfigured)
    assertFalse("状态中不得残留新 Key", state.toString().contains("sk-new-secret-123"))
  }

  @Test
  fun configFailureShowsErrorAndSkipsSetAiKey() = runTest(dispatcher) {
    val repo =
      FakeSettingsRepository(AppSettings(keyConfigured = false)).apply {
        saveResult = AppResult.Failure(AppError.Validation("AI Base URL 必须使用 https"))
      }
    val vm = loadedViewModel(repo)
    vm.onApiKeyChange("sk-new")

    vm.save()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(
      AiSettingsFeedback.Error(AppError.Validation("AI Base URL 必须使用 https")),
      state.feedback,
    )
    assertEquals(AiSettingsBusy.None, state.busy)
    assertTrue("配置保存失败时不得写入 Key", repo.keyCalls.isEmpty())
    assertFalse(state.keyConfigured)
    // 失败时保留草稿便于重试
    assertEquals("sk-new", state.apiKeyInput)
  }

  @Test
  fun setAiKeyFailureShowsErrorWithoutMarkingKeyConfigured() = runTest(dispatcher) {
    val repo =
      FakeSettingsRepository(AppSettings(keyConfigured = false)).apply {
        keyResult = AppResult.Failure(AppError.Validation("API Key 过长"))
      }
    val vm = loadedViewModel(repo)
    vm.onApiKeyChange("sk-too-long")

    vm.save()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(1, repo.saveCalls.size)
    assertEquals(listOf("sk-too-long"), repo.keyCalls)
    assertEquals(
      AiSettingsFeedback.Error(AppError.Validation("API Key 过长")),
      state.feedback,
    )
    assertFalse(state.keyConfigured)
    assertEquals(AiSettingsBusy.None, state.busy)
    assertEquals("sk-too-long", state.apiKeyInput)
  }

  @Test
  fun duplicateSaveWhileSavingIsIgnored() = runTest(dispatcher) {
    val repo = FakeSettingsRepository()
    val gate = CompletableDeferred<Unit>()
    repo.saveGate = gate
    val vm = loadedViewModel(repo)
    vm.onModelChange("deepseek-chat")

    vm.save()
    advanceUntilIdle()
    assertEquals(AiSettingsBusy.Saving, vm.state.value.busy)
    assertTrue(vm.state.value.saving)
    assertFalse(vm.state.value.canSubmit)
    assertEquals(1, repo.saveCalls.size)

    vm.save()
    vm.removeKey()
    advanceUntilIdle()
    assertEquals("保存中重复点击不得再次提交", 1, repo.saveCalls.size)
    assertEquals(0, repo.removeCalls)

    gate.complete(Unit)
    advanceUntilIdle()
    assertEquals(AiSettingsBusy.None, vm.state.value.busy)
    assertEquals(AiSettingsFeedback.Saved(keySaved = false), vm.state.value.feedback)
  }

  @Test
  fun removeKeyCallsRepositoryAndUpdatesState() = runTest(dispatcher) {
    val repo = FakeSettingsRepository(AppSettings(keyConfigured = true))
    val vm = loadedViewModel(repo)

    vm.removeKey()
    advanceUntilIdle()

    assertEquals(1, repo.removeCalls)
    val state = vm.state.value
    assertFalse(state.keyConfigured)
    assertEquals(AiSettingsFeedback.KeyRemoved, state.feedback)
    assertEquals(AiSettingsBusy.None, state.busy)

    // 已移除后重复点击不再调用
    vm.removeKey()
    advanceUntilIdle()
    assertEquals(1, repo.removeCalls)
  }

  @Test
  fun removeKeyFailureShowsErrorAndKeepsConfiguredFlag() = runTest(dispatcher) {
    val repo =
      FakeSettingsRepository(AppSettings(keyConfigured = true)).apply {
        removeThrows = IllegalStateException("keystore unavailable")
      }
    val vm = loadedViewModel(repo)

    vm.removeKey()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(1, repo.removeCalls)
    assertTrue(state.keyConfigured)
    assertTrue(state.feedback is AiSettingsFeedback.Error)
    assertEquals(AiSettingsBusy.None, state.busy)
  }

  @Test
  fun unsupportedTargetLanguageFallsBackToDefault() = runTest(dispatcher) {
    val repo = FakeSettingsRepository(AppSettings(targetLanguage = "fr"))
    val vm = loadedViewModel(repo)
    assertEquals("zh-CN", vm.state.value.targetLanguage)

    vm.onTargetLanguageChange("en")
    assertEquals("en", vm.state.value.targetLanguage)
    vm.onTargetLanguageChange("de")
    assertEquals("zh-CN", vm.state.value.targetLanguage)
  }
}
