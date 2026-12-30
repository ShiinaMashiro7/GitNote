package com.gitnote.app.feature.settings

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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
class TranslationSettingsViewModelTest {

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
  fun `loads engine, target language, key state and downloaded packs`() = runTest(dispatcher) {
    val repo =
      FakeTranslationRepository(
        AppSettings(
          translationEngine = TranslationEngine.LOCAL,
          targetLanguage = "en",
          keyConfigured = true,
          translateRepoDescriptions = true,
        ),
      ).apply { packs.value = setOf("zh-CN") }
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    val state = vm.state.value
    assertTrue(state.loaded)
    assertEquals(TranslationEngine.LOCAL, state.engine)
    assertEquals("en", state.targetLanguage)
    assertTrue(state.keyConfigured)
    assertTrue(state.translateDescriptions)
    assertFalse(state.packsLoading)
    assertTrue(state.packs.first { it.languageTag == "zh-CN" }.downloaded)
    assertFalse(state.packs.first { it.languageTag == "en" }.downloaded)
    assertNull(state.error)
  }

  @Test
  fun `default translation engine is local`() = runTest(dispatcher) {
    assertEquals(TranslationEngine.LOCAL, AppSettings().translationEngine)
    assertEquals(TranslationEngine.LOCAL, TranslationEngine.fromStorage(null))

    val repo = FakeTranslationRepository()
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    assertEquals(TranslationEngine.LOCAL, vm.state.value.engine)
  }

  @Test
  fun `selecting engine persists immediately and shows feedback`() = runTest(dispatcher) {
    val repo = FakeTranslationRepository(AppSettings(keyConfigured = true))
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    vm.selectEngine(TranslationEngine.AI)
    advanceUntilIdle()

    assertEquals(listOf(TranslationEngine.AI), repo.engineCalls)
    assertEquals(TranslationEngine.AI, repo.settings.value.translationEngine)
    val state = vm.state.value
    assertEquals(TranslationEngine.AI, state.engine)
    assertNull(state.pending)
    assertEquals(TranslationSettingsFeedback.EngineSaved, state.feedback)
    assertNull(state.error)

    vm.selectEngine(TranslationEngine.AI)
    advanceUntilIdle()
    assertEquals(1, repo.engineCalls.size)
  }

  @Test
  fun `engine failure keeps previous engine and surfaces error`() = runTest(dispatcher) {
    val repo = FakeTranslationRepository(AppSettings(keyConfigured = true)).apply {
      engineError = AppError.Offline
    }
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    vm.selectEngine(TranslationEngine.AI)
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(TranslationEngine.LOCAL, state.engine)
    assertNull(state.pending)
    assertEquals(AppError.Offline, state.error)
    assertNull(state.feedback)
    assertEquals(TranslationEngine.LOCAL, repo.settings.value.translationEngine)
  }

  @Test
  fun `target language selection persists and invalid language is rejected locally`() = runTest(dispatcher) {
    val repo = FakeTranslationRepository().apply { packs.value = setOf("zh-CN") }
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    vm.selectTargetLanguage("en")
    advanceUntilIdle()

    assertEquals(listOf("en"), repo.targetCalls)
    assertEquals("en", repo.settings.value.targetLanguage)
    assertEquals("en", vm.state.value.targetLanguage)
    assertEquals(TranslationSettingsFeedback.TargetLanguageSaved, vm.state.value.feedback)
    assertNull(vm.state.value.error)

    vm.selectTargetLanguage("fr")
    advanceUntilIdle()
    assertEquals(listOf("en"), repo.targetCalls)
    assertTrue((vm.state.value.error as AppError.Validation).reason.contains("仅支持"))
    assertEquals("en", vm.state.value.targetLanguage)
  }

  @Test
  fun `target language repository failure keeps previous target`() = runTest(dispatcher) {
    val repo =
      FakeTranslationRepository().apply {
        packs.value = setOf("zh-CN")
        targetResult = AppResult.Failure(AppError.Validation("保存失败"))
      }
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    vm.selectTargetLanguage("en")
    advanceUntilIdle()

    assertEquals("zh-CN", vm.state.value.targetLanguage)
    assertEquals("zh-CN", repo.settings.value.targetLanguage)
    assertEquals("保存失败", (vm.state.value.error as AppError.Validation).reason)
  }

  @Test
  fun `missing dependencies block translation settings until the language pack is downloaded`() = runTest(dispatcher) {
    val repo = FakeTranslationRepository()
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    assertFalse(vm.state.value.engineAvailable)
    assertFalse(vm.state.value.canUseEngine(TranslationEngine.AI))
    vm.selectEngine(TranslationEngine.AI)
    vm.selectTargetLanguage("en")
    vm.setTranslateDescriptions(true)
    advanceUntilIdle()

    assertTrue(repo.engineCalls.isEmpty())
    assertTrue(repo.targetCalls.isEmpty())
    assertTrue(repo.translateDescriptionsCalls.isEmpty())

    vm.downloadLanguagePack("zh-CN")
    advanceUntilIdle()
    assertTrue(vm.state.value.engineAvailable)
    vm.selectTargetLanguage("en")
    vm.setTranslateDescriptions(true)
    advanceUntilIdle()

    assertEquals(listOf("en"), repo.targetCalls)
    assertEquals(listOf(true), repo.translateDescriptionsCalls)
  }

  @Test
  fun `download language pack updates state and refreshes status`() = runTest(dispatcher) {
    val repo = FakeTranslationRepository()
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    vm.downloadLanguagePack("zh-CN")
    advanceUntilIdle()

    assertEquals(listOf("zh-CN"), repo.downloadCalls)
    assertTrue("zh-CN" in repo.packs.value)
    val pack = vm.state.value.packs.first { it.languageTag == "zh-CN" }
    assertTrue(pack.downloaded)
    assertFalse(pack.downloading)
    assertNull(vm.state.value.pending)
    assertEquals(TranslationSettingsFeedback.PackDownloaded, vm.state.value.feedback)
    assertFalse(vm.state.value.packsLoading)
  }

  @Test
  fun `download failure stops spinner and surfaces error`() = runTest(dispatcher) {
    val repo =
      FakeTranslationRepository().apply {
        downloadResult = AppResult.Failure(AppError.Validation("模型下载失败"))
      }
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    vm.downloadLanguagePack("zh-CN")
    advanceUntilIdle()

    val pack = vm.state.value.packs.first { it.languageTag == "zh-CN" }
    assertFalse(pack.downloaded)
    assertFalse(pack.downloading)
    assertFalse("zh-CN" in repo.packs.value)
    assertNull(vm.state.value.pending)
    assertEquals("模型下载失败", (vm.state.value.error as AppError.Validation).reason)
    assertNull(vm.state.value.feedback)
  }

  @Test
  fun `delete language pack removes downloaded state`() = runTest(dispatcher) {
    val repo = FakeTranslationRepository().apply { packs.value = setOf("zh-CN") }
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    vm.deleteLanguagePack("zh-CN")
    advanceUntilIdle()

    assertEquals(listOf("zh-CN"), repo.deleteCalls)
    assertFalse("zh-CN" in repo.packs.value)
    val pack = vm.state.value.packs.first { it.languageTag == "zh-CN" }
    assertFalse(pack.downloaded)
    assertFalse(pack.deleting)
    assertEquals(TranslationSettingsFeedback.PackDeleted, vm.state.value.feedback)
    assertNull(vm.state.value.pending)
  }

  @Test
  fun `busy language pack download blocks engine switch until completion`() = runTest(dispatcher) {
    val gate = CompletableDeferred<Unit>()
    val repo = FakeTranslationRepository(AppSettings(keyConfigured = true)).apply { downloadGate = gate }
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    vm.downloadLanguagePack("zh-CN")
    runCurrent()
    assertEquals(TranslationSettingsPending.LanguagePack, vm.state.value.pending)
    assertTrue(vm.state.value.packs.first { it.languageTag == "zh-CN" }.downloading)

    vm.selectEngine(TranslationEngine.AI)
    runCurrent()
    assertTrue(repo.engineCalls.isEmpty())
    assertEquals(TranslationEngine.LOCAL, vm.state.value.engine)

    gate.complete(Unit)
    advanceUntilIdle()
    assertNull(vm.state.value.pending)
    assertEquals(TranslationSettingsFeedback.PackDownloaded, vm.state.value.feedback)
    assertTrue(vm.state.value.packs.first { it.languageTag == "zh-CN" }.downloaded)
    assertTrue(repo.engineCalls.isEmpty())
  }

  @Test
  fun `built-in english pack cannot be downloaded or deleted`() = runTest(dispatcher) {
    val repo = FakeTranslationRepository()
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    vm.downloadLanguagePack("en")
    advanceUntilIdle()
    assertTrue(repo.downloadCalls.isEmpty())
    assertTrue((vm.state.value.error as AppError.Validation).reason.contains("内置"))

    vm.deleteLanguagePack("en")
    advanceUntilIdle()
    assertTrue(repo.deleteCalls.isEmpty())
    assertNull(vm.state.value.pending)
  }

  @Test
  fun `translate descriptions toggle persists and feedback reflects state`() = runTest(dispatcher) {
    val repo = FakeTranslationRepository(AppSettings(translateRepoDescriptions = true)).apply {
      packs.value = setOf("zh-CN")
    }
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()
    assertTrue(vm.state.value.translateDescriptions)

    vm.setTranslateDescriptions(false)
    advanceUntilIdle()

    assertEquals(listOf(false), repo.translateDescriptionsCalls)
    assertFalse(repo.settings.value.translateRepoDescriptions)
    val state = vm.state.value
    assertFalse(state.translateDescriptions)
    assertNull(state.pending)
    assertEquals(TranslationSettingsFeedback.TranslateDescriptionsSaved, state.feedback)
    assertNull(state.error)

    vm.setTranslateDescriptions(false)
    advanceUntilIdle()
    assertEquals(1, repo.translateDescriptionsCalls.size)
  }

  @Test
  fun `translate descriptions failure keeps previous state and surfaces error`() = runTest(dispatcher) {
    val repo = FakeTranslationRepository().apply {
      packs.value = setOf("zh-CN")
      translateDescriptionsError = AppError.Offline
    }
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    vm.setTranslateDescriptions(true)
    advanceUntilIdle()

    val state = vm.state.value
    assertFalse(state.translateDescriptions)
    assertFalse(repo.settings.value.translateRepoDescriptions)
    assertNull(state.pending)
    assertEquals(AppError.Offline, state.error)
    assertNull(state.feedback)
  }

  @Test
  fun `pack status load failure is surfaced without blocking settings`() = runTest(dispatcher) {
    val repo =
      FakeTranslationRepository().apply {
        packStatesResult = AppResult.Failure(AppError.Offline)
      }
    val vm = TranslationSettingsViewModel(repo)
    advanceUntilIdle()

    assertTrue(vm.state.value.loaded)
    assertEquals(AppError.Offline, vm.state.value.error)
    assertFalse(vm.state.value.packsLoading)
    assertEquals(TranslationEngine.LOCAL, vm.state.value.engine)
  }

  private class FakeTranslationRepository(initial: AppSettings = AppSettings()) : FakeGitNoteRepository() {
    val settings = MutableStateFlow(initial)
    val packs = MutableStateFlow<Set<String>>(emptySet())
    val engineCalls = mutableListOf<TranslationEngine>()
    val targetCalls = mutableListOf<String>()
    val downloadCalls = mutableListOf<String>()
    val deleteCalls = mutableListOf<String>()
    val translateDescriptionsCalls = mutableListOf<Boolean>()
    var engineError: Throwable? = null
    var translateDescriptionsError: Throwable? = null
    var targetResult: AppResult<Unit> = AppResult.Success(Unit)
    var downloadResult: AppResult<Unit> = AppResult.Success(Unit)
    var deleteResult: AppResult<Unit> = AppResult.Success(Unit)
    var packStatesResult: AppResult<Set<String>>? = null
    var downloadGate: CompletableDeferred<Unit>? = null

    override fun observeSettings(): Flow<AppSettings> = settings

    override suspend fun setTranslationEngine(engine: TranslationEngine) {
      engineCalls += engine
      engineError?.let { throw it }
      settings.update { it.copy(translationEngine = engine) }
    }

    override suspend fun setTranslateRepoDescriptions(enabled: Boolean) {
      translateDescriptionsCalls += enabled
      translateDescriptionsError?.let { throw it }
      settings.update { it.copy(translateRepoDescriptions = enabled) }
    }

    override suspend fun setTranslationTargetLanguage(language: String): AppResult<Unit> {
      targetCalls += language
      if (targetResult is AppResult.Success) {
        settings.update { it.copy(targetLanguage = language) }
      }
      return targetResult
    }

    override suspend fun localLanguagePackStates(): AppResult<Set<String>> =
      packStatesResult ?: AppResult.Success(packs.value)

    override suspend fun downloadLocalLanguagePack(language: String): AppResult<Unit> {
      downloadCalls += language
      downloadGate?.await()
      if (downloadResult is AppResult.Success) packs.update { it + language }
      return downloadResult
    }

    override suspend fun deleteLocalLanguagePack(language: String): AppResult<Unit> {
      deleteCalls += language
      if (deleteResult is AppResult.Success) packs.update { it - language }
      return deleteResult
    }
  }
}
