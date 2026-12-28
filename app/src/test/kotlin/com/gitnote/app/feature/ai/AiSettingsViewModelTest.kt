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
    var modelsResult: AppResult<List<String>> = AppResult.Success(emptyList())
    var fetchGate: CompletableDeferred<Unit>? = null

    val saveCalls = mutableListOf<Triple<String, String, String>>()
    val keyCalls = mutableListOf<String>()
    val fetchCalls = mutableListOf<Pair<String, String?>>()
    var removeCalls = 0

    override fun observeSettings(): Flow<AppSettings> = settings

    override suspend fun fetchAiModels(baseUrl: String, apiKey: String?): AppResult<List<String>> {
      fetchCalls += baseUrl to apiKey
      fetchGate?.await()
      return modelsResult
    }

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

  // ---- 获取模型 ----

  @Test
  fun fetchModelsWithoutAnyKeyDoesNotCallRepositoryAndShowsPrompt() = runTest(dispatcher) {
    val repo = FakeSettingsRepository(AppSettings(keyConfigured = false))
    val vm = loadedViewModel(repo)
    vm.onBaseUrlChange("https://api.example.com/v1")
    vm.onModelChange("my-model")

    vm.fetchModels()
    advanceUntilIdle()

    assertTrue("无 Key 时不得发起网络请求", repo.fetchCalls.isEmpty())
    val state = vm.state.value
    assertEquals(AiModelsError.MissingApiKey, state.modelsError)
    assertFalse(state.modelsLoading)
    assertEquals(AiSettingsBusy.None, state.busy)
    assertTrue(state.canSubmit)
    assertEquals("my-model", state.model)

    // 输入新 Key 后提示清除；再次获取会带上本次新 Key
    repo.modelsResult = AppResult.Success(listOf("m1"))
    vm.onApiKeyChange("sk-new")
    assertNull(vm.state.value.modelsError)
    vm.fetchModels()
    advanceUntilIdle()
    assertEquals(listOf("https://api.example.com/v1" to "sk-new"), repo.fetchCalls)
    assertEquals(listOf("m1"), vm.state.value.availableModels)
  }

  @Test
  fun fetchModelsWithSavedKeyPassesNullKeyShowsListAndSelectionFillsModel() = runTest(dispatcher) {
    val repo =
      FakeSettingsRepository(AppSettings(keyConfigured = true)).apply {
        modelsResult = AppResult.Success(listOf("deepseek-chat", "deepseek-reasoner"))
      }
    val vm = loadedViewModel(repo)
    vm.onBaseUrlChange("  https://api.example.com/v1  ")
    vm.onModelChange("my-manual-model")

    vm.fetchModels()
    advanceUntilIdle()

    assertEquals(
      listOf<Pair<String, String?>>("https://api.example.com/v1" to null),
      repo.fetchCalls,
    )
    val state = vm.state.value
    assertEquals(listOf("deepseek-chat", "deepseek-reasoner"), state.availableModels)
    assertTrue("成功后应展开模型选择列表", state.modelPickerOpen)
    assertNull(state.modelsError)
    assertFalse(state.modelsLoading)
    assertEquals(AiSettingsBusy.None, state.busy)
    assertEquals("不得覆盖用户已输入的模型名", "my-manual-model", state.model)

    vm.selectModel("deepseek-reasoner")
    val selected = vm.state.value
    assertEquals("deepseek-reasoner", selected.model)
    assertFalse("点选后收起列表", selected.modelPickerOpen)
    assertNull(selected.modelsError)
    assertNull(selected.errors.model)
    assertEquals(
      "列表保留以便再次选择",
      listOf("deepseek-chat", "deepseek-reasoner"),
      selected.availableModels,
    )
  }

  @Test
  fun fetchModelsWithNewKeySendsTrimmedKeyWithoutSavingOrExposingIt() = runTest(dispatcher) {
    val repo =
      FakeSettingsRepository(AppSettings(keyConfigured = false)).apply {
        modelsResult = AppResult.Success(listOf("m1"))
      }
    val vm = loadedViewModel(repo)
    vm.onApiKeyChange("  sk-fetch-only-secret  ")

    vm.fetchModels()
    advanceUntilIdle()

    assertEquals(
      listOf<Pair<String, String?>>(AppSettings.DEFAULT_BASE_URL to "sk-fetch-only-secret"),
      repo.fetchCalls,
    )
    assertTrue("获取模型不得写入 Key", repo.keyCalls.isEmpty())
    assertTrue(repo.saveCalls.isEmpty())
    assertFalse("获取模型不得把 Key 标记为已保存", vm.state.value.keyConfigured)
    assertEquals(
      "获取不应清空用户输入的新 Key 草稿",
      "  sk-fetch-only-secret  ",
      vm.state.value.apiKeyInput,
    )
    val state = vm.state.value
    assertNull(state.modelsError)
    assertEquals(listOf("m1"), state.availableModels)
    // 模型列表/错误中不应出现 Key 内容
    assertFalse(state.modelsError.toString().contains("sk-fetch-only-secret"))
    assertFalse(state.availableModels.toString().contains("sk-fetch-only-secret"))
  }

  @Test
  fun fetchModelsEmptyListShowsEmptyErrorAndKeepsManualModel() = runTest(dispatcher) {
    val repo =
      FakeSettingsRepository(AppSettings(keyConfigured = true)).apply {
        modelsResult = AppResult.Success(emptyList())
      }
    val vm = loadedViewModel(repo)
    vm.onModelChange("manual-model")

    vm.fetchModels()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(AiModelsError.Empty, state.modelsError)
    assertTrue(state.availableModels.isEmpty())
    assertFalse(state.modelPickerOpen)
    assertEquals("manual-model", state.model)
    assertEquals(AiSettingsBusy.None, state.busy)
    assertTrue(state.canSubmit)
  }

  @Test
  fun fetchModelsFailureMapsErrorAndAllowsRetry() = runTest(dispatcher) {
    val repo =
      FakeSettingsRepository(AppSettings(keyConfigured = true)).apply {
        modelsResult = AppResult.Failure(AppError.Unauthorized)
      }
    val vm = loadedViewModel(repo)
    vm.onModelChange("manual-model")

    vm.fetchModels()
    advanceUntilIdle()

    val failed = vm.state.value
    assertEquals(AiModelsError.Api(AppError.Unauthorized), failed.modelsError)
    assertFalse(failed.modelPickerOpen)
    assertTrue(failed.availableModels.isEmpty())
    assertEquals("manual-model", failed.model)
    assertEquals(AiSettingsBusy.None, failed.busy)
    assertTrue(failed.canSubmit)

    // 失败后可重试
    repo.modelsResult = AppResult.Success(listOf("m1", "m2"))
    vm.fetchModels()
    advanceUntilIdle()
    assertEquals(2, repo.fetchCalls.size)
    assertEquals(listOf("m1", "m2"), vm.state.value.availableModels)
    assertNull(vm.state.value.modelsError)
    assertTrue(vm.state.value.modelPickerOpen)
  }

  @Test
  fun baseUrlChangeClearsModelsAndErrors() = runTest(dispatcher) {
    val repo =
      FakeSettingsRepository(AppSettings(keyConfigured = true)).apply {
        modelsResult = AppResult.Success(listOf("m1", "m2"))
      }
    val vm = loadedViewModel(repo)
    vm.fetchModels()
    advanceUntilIdle()
    assertEquals(2, vm.state.value.availableModels.size)
    assertTrue(vm.state.value.modelPickerOpen)

    vm.onBaseUrlChange("https://other.example.com/v1")
    var state = vm.state.value
    assertTrue(state.availableModels.isEmpty())
    assertNull(state.modelsError)
    assertFalse(state.modelPickerOpen)

    // 失败提示同样会随 Base URL 变化清空
    repo.modelsResult = AppResult.Failure(AppError.Offline)
    vm.fetchModels()
    advanceUntilIdle()
    assertEquals(AiModelsError.Api(AppError.Offline), vm.state.value.modelsError)
    vm.onBaseUrlChange("https://third.example.com/v1")
    state = vm.state.value
    assertNull(state.modelsError)
    assertTrue(state.availableModels.isEmpty())
    assertTrue(state.canSubmit)
  }

  @Test
  fun baseUrlChangeDuringFetchCancelsLoadingAndIgnoresStaleResult() = runTest(dispatcher) {
    val repo = FakeSettingsRepository(AppSettings(keyConfigured = true))
    val gate = CompletableDeferred<Unit>()
    repo.fetchGate = gate
    repo.modelsResult = AppResult.Success(listOf("old-host-model"))
    val vm = loadedViewModel(repo)

    vm.fetchModels()
    advanceUntilIdle()
    assertTrue(vm.state.value.modelsLoading)
    assertEquals(AiSettingsBusy.FetchingModels, vm.state.value.busy)

    vm.onBaseUrlChange("https://other.example.com/v1")
    val changed = vm.state.value
    assertEquals(AiSettingsBusy.None, changed.busy)
    assertFalse(changed.modelsLoading)
    assertTrue("Base URL 变化后应允许重新操作", changed.canSubmit)

    gate.complete(Unit)
    advanceUntilIdle()
    val state = vm.state.value
    assertTrue("旧地址的过期结果不得写入新地址", state.availableModels.isEmpty())
    assertNull(state.modelsError)
    assertFalse(state.modelPickerOpen)
    assertEquals("https://other.example.com/v1", state.baseUrl)
  }

  @Test
  fun duplicateFetchWhileLoadingIsIgnoredAndSaveRemoveAreBlocked() = runTest(dispatcher) {
    val repo = FakeSettingsRepository(AppSettings(keyConfigured = true))
    val gate = CompletableDeferred<Unit>()
    repo.fetchGate = gate
    repo.modelsResult = AppResult.Success(listOf("m1"))
    val vm = loadedViewModel(repo)

    vm.fetchModels()
    advanceUntilIdle()
    assertTrue(vm.state.value.modelsLoading)
    assertFalse(vm.state.value.canSubmit)

    vm.fetchModels()
    vm.save()
    vm.removeKey()
    advanceUntilIdle()

    assertEquals("加载中重复获取不得再次请求", 1, repo.fetchCalls.size)
    assertTrue("加载中不得保存配置", repo.saveCalls.isEmpty())
    assertTrue(repo.keyCalls.isEmpty())
    assertEquals("加载中不得移除 Key", 0, repo.removeCalls)
    assertEquals(AiSettingsBusy.FetchingModels, vm.state.value.busy)

    gate.complete(Unit)
    advanceUntilIdle()
    assertEquals(AiSettingsBusy.None, vm.state.value.busy)
    assertEquals(listOf("m1"), vm.state.value.availableModels)
    assertTrue(vm.state.value.modelPickerOpen)
  }

  @Test
  fun fetchWhileSavingIsIgnoredAndSaveFlowStillWorks() = runTest(dispatcher) {
    val repo = FakeSettingsRepository(AppSettings(keyConfigured = false))
    val saveGate = CompletableDeferred<Unit>()
    repo.saveGate = saveGate
    repo.modelsResult = AppResult.Success(listOf("m1"))
    val vm = loadedViewModel(repo)
    vm.onApiKeyChange("sk-new-secret")

    vm.save()
    advanceUntilIdle()
    assertEquals(AiSettingsBusy.Saving, vm.state.value.busy)
    vm.fetchModels()
    advanceUntilIdle()
    assertTrue("保存中不得获取模型", repo.fetchCalls.isEmpty())

    saveGate.complete(Unit)
    advanceUntilIdle()
    val saved = vm.state.value
    assertEquals(AiSettingsFeedback.Saved(keySaved = true), saved.feedback)
    assertEquals("", saved.apiKeyInput)
    assertTrue(saved.keyConfigured)
    assertTrue(repo.fetchCalls.isEmpty())

    // 保存完成后获取模型：未输入新 Key，传 null 由仓库回退已保存的 Key
    vm.fetchModels()
    advanceUntilIdle()
    assertEquals(
      listOf<Pair<String, String?>>(AppSettings.DEFAULT_BASE_URL to null),
      repo.fetchCalls,
    )
    assertEquals(listOf("m1"), vm.state.value.availableModels)
    assertFalse(vm.state.value.saving)
    assertEquals(AiSettingsBusy.None, vm.state.value.busy)
    assertNull("开始获取模型后旧的保存成功横幅应清除", vm.state.value.feedback)
  }

  @Test
  fun invalidBaseUrlShowsFieldErrorWithoutFetching() = runTest(dispatcher) {
    val repo = FakeSettingsRepository(AppSettings(keyConfigured = true))
    val vm = loadedViewModel(repo)
    vm.onBaseUrlChange("http://insecure.example.com")
    vm.onApiKeyChange("sk-new")

    vm.fetchModels()
    advanceUntilIdle()

    assertTrue(repo.fetchCalls.isEmpty())
    val state = vm.state.value
    assertEquals(AiSettingsFieldError.BASE_URL_MUST_USE_HTTPS, state.errors.baseUrl)
    assertNull(state.modelsError)
    assertEquals(AiSettingsFeedback.FixFields, state.feedback)
    assertEquals(AiSettingsBusy.None, state.busy)
    assertFalse(state.modelsLoading)
    assertEquals("sk-new", state.apiKeyInput)
  }

  @Test
  fun fetchModelsFillsFirstModelOnlyWhenModelFieldIsBlank() = runTest(dispatcher) {
    val repo =
      FakeSettingsRepository(AppSettings(keyConfigured = true)).apply {
        modelsResult = AppResult.Success(listOf("first-model", "second-model"))
      }
    val vm = loadedViewModel(repo)
    vm.onModelChange("   ")
    vm.save()
    advanceUntilIdle()
    assertEquals(AiSettingsFieldError.MODEL_REQUIRED, vm.state.value.errors.model)
    assertTrue(repo.saveCalls.isEmpty())

    vm.fetchModels()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals("first-model", state.model)
    assertNull("回填首个模型后应清除模型字段错误", state.errors.model)
    assertEquals(listOf("first-model", "second-model"), state.availableModels)
    assertTrue(state.modelPickerOpen)
    assertEquals(AiSettingsBusy.None, state.busy)
    assertNull(state.modelsError)
  }
}
