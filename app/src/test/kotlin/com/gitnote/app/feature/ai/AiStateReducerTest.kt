package com.gitnote.app.feature.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.AiResult
import com.gitnote.app.core.model.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯状态 reducer 与表单校验规则的单测（不依赖 Android / 仓库实现）。 */
class AiStateReducerTest {

  // ---- AI 速览 reducer ----

  @Test
  fun cacheHitMarksResultCachedAndStaleRequestIsIgnored() {
    var state = AiQuickUiState()
    state = reduceAiQuick(state, AiQuickAction.CacheCheckStarted)
    val firstRequest = state.requestId
    state = reduceAiQuick(state, AiQuickAction.CacheCheckStarted)
    val secondRequest = state.requestId
    assertEquals(AiQuickPhase.CheckingCache, state.phase)
    assertTrue(secondRequest > firstRequest)

    // 旧请求的结果必须被丢弃
    val stale = reduceAiQuick(state, AiQuickAction.CacheLoaded(firstRequest, AiResult("# 旧", cached = true)))
    assertEquals(state, stale)

    val hit = AiResult("# 雪线\n\n- 要点", cached = true)
    state = reduceAiQuick(state, AiQuickAction.CacheLoaded(secondRequest, hit))
    assertEquals(AiQuickPhase.Ready(hit, fromCache = true), state.phase)
  }

  @Test
  fun cacheMissIsIdleAndCacheFailureIsRetryable() {
    var state = AiQuickUiState()
    state = reduceAiQuick(state, AiQuickAction.CacheCheckStarted)
    val miss = reduceAiQuick(state, AiQuickAction.CacheLoaded(state.requestId, null))
    assertEquals(AiQuickPhase.Idle, miss.phase)

    state = reduceAiQuick(state, AiQuickAction.CacheCheckStarted)
    val failed = reduceAiQuick(state, AiQuickAction.CacheFailed(state.requestId, AppError.Offline))
    assertEquals(AiQuickPhase.Failed(AppError.Offline, AiQuickRetry.CHECK_CACHE), failed.phase)

    // 缓存检查失败后不能直接“生成”，重试应回到 CheckingCache
    val ignored = reduceAiQuick(failed, AiQuickAction.GenerateRequested(failed.requestId + 1))
    assertEquals(failed, ignored)
    val retried = reduceAiQuick(failed, AiQuickAction.CacheCheckStarted)
    assertEquals(AiQuickPhase.CheckingCache, retried.phase)
  }

  @Test
  fun generateTransitionsFromIdleToReadyAndFailureCanRetry() {
    var state = AiQuickUiState(phase = AiQuickPhase.Idle, keyConfigured = true)
    state = reduceAiQuick(state, AiQuickAction.GenerateRequested(state.requestId + 1))
    val requestId = state.requestId
    assertEquals(AiQuickPhase.Generating, state.phase)

    // 生成中的重复点击不会开启新请求
    val duplicate = reduceAiQuick(state, AiQuickAction.GenerateRequested(requestId + 1))
    assertEquals(state, duplicate)

    val failed = reduceAiQuick(state, AiQuickAction.GenerateFailed(requestId, AppError.Timeout))
    assertEquals(AiQuickPhase.Failed(AppError.Timeout, AiQuickRetry.GENERATE), failed.phase)

    val retryId = failed.requestId + 1
    state = reduceAiQuick(failed, AiQuickAction.GenerateRequested(retryId))
    assertEquals(AiQuickPhase.Generating, state.phase)
    val result = AiResult("## 摘要", cached = false)
    state = reduceAiQuick(state, AiQuickAction.GenerateSucceeded(retryId, result))
    assertEquals(AiQuickPhase.Ready(result, fromCache = false), state.phase)
  }

  @Test
  fun cancelInvalidatesInFlightGeneration() {
    var state = AiQuickUiState(phase = AiQuickPhase.Idle, keyConfigured = true, requestId = 3L)
    state = reduceAiQuick(state, AiQuickAction.GenerateRequested(4L))
    assertEquals(AiQuickPhase.Generating, state.phase)

    val cancelled = reduceAiQuick(state, AiQuickAction.CancelRequested)
    assertEquals(AiQuickPhase.Idle, cancelled.phase)
    assertTrue(cancelled.requestId > 4L)

    // 取消后才到达的协程结果被丢弃，不会变成“已生成”或“失败”
    val lateSuccess = reduceAiQuick(cancelled, AiQuickAction.GenerateSucceeded(4L, AiResult("半成品", false)))
    assertEquals(cancelled, lateSuccess)
    val lateFailure = reduceAiQuick(cancelled, AiQuickAction.GenerateFailed(4L, AppError.Offline))
    assertEquals(cancelled, lateFailure)

    // 非生成态下取消是 no-op
    assertEquals(cancelled, reduceAiQuick(cancelled, AiQuickAction.CancelRequested))
  }

  @Test
  fun settingsAndRepoNameUpdateWithoutChangingPhase() {
    var state = AiQuickUiState(phase = AiQuickPhase.CheckingCache, requestId = 2L)
    state = reduceAiQuick(state, AiQuickAction.RepoNameChanged("daylight"))
    state =
      reduceAiQuick(
        state,
        AiQuickAction.SettingsChanged(keyConfigured = true, model = "custom-model"),
      )
    assertEquals("daylight", state.repoName)
    assertTrue(state.keyConfigured)
    assertEquals("custom-model", state.model)
    assertEquals(AiQuickPhase.CheckingCache, state.phase)
    assertEquals(2L, state.requestId)
  }

  @Test
  fun generatedResultReportsFromCacheOnlyWhenRepositorySaysSo() {
    var state = AiQuickUiState(phase = AiQuickPhase.Idle, keyConfigured = true)
    val fresh = AiResult("新生成", cached = false)
    state = reduceAiQuick(state, AiQuickAction.GenerateRequested(1L))
    state = reduceAiQuick(state, AiQuickAction.GenerateSucceeded(1L, fresh))
    assertEquals(AiQuickPhase.Ready(fresh, fromCache = false), state.phase)

    val cached = AiResult("缓存", cached = true)
    var other = AiQuickUiState(phase = AiQuickPhase.Idle, keyConfigured = true)
    other = reduceAiQuick(other, AiQuickAction.GenerateRequested(1L))
    other = reduceAiQuick(other, AiQuickAction.GenerateSucceeded(1L, cached))
    assertEquals(AiQuickPhase.Ready(cached, fromCache = true), other.phase)
  }

  // ---- AI 设置 reducer ----

  @Test
  fun settingsLoadPopulatesFormOnceAndNeverClobbersEdits() {
    val initial =
      AppSettings(
        baseUrl = "https://api.deepseek.com",
        model = "deepseek-chat",
        keyConfigured = true,
        targetLanguage = "en",
      )
    var state = AiSettingsUiState()
    state = reduceAiSettings(state, AiSettingsAction.SettingsLoaded(initial))
    assertTrue(state.loaded)
    assertEquals("en", state.targetLanguage)
    assertTrue(state.keyConfigured)
    assertEquals("", state.apiKeyInput)

    state = reduceAiSettings(state, AiSettingsAction.BaseUrlChanged("https://example.com/v1"))
    state = reduceAiSettings(state, AiSettingsAction.ModelChanged("my-model"))
    state =
      reduceAiSettings(
        state,
        AiSettingsAction.SettingsLoaded(
          initial.copy(baseUrl = "https://other.example.com", model = "other", keyConfigured = false),
        ),
      )
    assertEquals("https://example.com/v1", state.baseUrl)
    assertEquals("my-model", state.model)
    assertFalse(state.keyConfigured)
  }

  @Test
  fun targetLanguageIsNormalizedToSupportedWhitelist() {
    var state = AiSettingsUiState()
    state = reduceAiSettings(state, AiSettingsAction.TargetLanguageChanged("en"))
    assertEquals("en", state.targetLanguage)
    state = reduceAiSettings(state, AiSettingsAction.TargetLanguageChanged("fr"))
    assertEquals("zh-CN", state.targetLanguage)
    state = reduceAiSettings(state, AiSettingsAction.TargetLanguageChanged("  en  "))
    assertEquals("en", state.targetLanguage)
    assertEquals("zh-CN", AiSettingsRules.normalizeTargetLanguage(""))
  }

  @Test
  fun savingClearsFeedbackAndKeyInputAfterSuccess() {
    var state = AiSettingsUiState(loaded = true, keyConfigured = false)
    state = reduceAiSettings(state, AiSettingsAction.ApiKeyChanged("sk-new-key"))
    state = reduceAiSettings(state, AiSettingsAction.SaveRequested)
    assertTrue(state.saving)
    assertFalse(state.canSubmit)
    // 保存中忽略重复请求
    assertEquals(state, reduceAiSettings(state, AiSettingsAction.SaveRequested))

    state = reduceAiSettings(state, AiSettingsAction.SaveSucceeded(keySaved = true))
    assertEquals(AiSettingsBusy.None, state.busy)
    assertEquals("", state.apiKeyInput)
    assertTrue(state.keyConfigured)
    assertEquals(AiSettingsFeedback.Saved(keySaved = true), state.feedback)

    // 成功提示后编辑字段会清除提示与对应字段错误
    state = reduceAiSettings(state, AiSettingsAction.ModelChanged("next-model"))
    assertNull(state.feedback)
  }

  @Test
  fun saveFailureKeepsKeyDraftForRetryAndShowsError() {
    var state = AiSettingsUiState(loaded = true)
    state = reduceAiSettings(state, AiSettingsAction.ApiKeyChanged("sk-new-key"))
    state = reduceAiSettings(state, AiSettingsAction.SaveRequested)
    val error = AppError.Validation("AI Base URL 必须使用 https")
    state = reduceAiSettings(state, AiSettingsAction.SaveFailed(error))
    assertEquals(AiSettingsBusy.None, state.busy)
    assertEquals(AiSettingsFeedback.Error(error), state.feedback)
    assertEquals("sk-new-key", state.apiKeyInput)
    assertFalse(state.keyConfigured)
  }

  @Test
  fun removeKeyRequiresConfiguredKeyAndReportsResult() {
    var state = AiSettingsUiState(loaded = true, keyConfigured = false)
    // 未配置 Key 时不启动移除
    assertEquals(state, reduceAiSettings(state, AiSettingsAction.RemoveKeyRequested))

    state = state.copy(keyConfigured = true)
    state = reduceAiSettings(state, AiSettingsAction.RemoveKeyRequested)
    assertTrue(state.removingKey)
    assertFalse(state.canSubmit)
    state = reduceAiSettings(state, AiSettingsAction.RemoveKeySucceeded)
    assertFalse(state.keyConfigured)
    assertEquals(AiSettingsFeedback.KeyRemoved, state.feedback)
    assertEquals(AiSettingsBusy.None, state.busy)
  }

  // ---- 纯校验规则 ----

  @Test
  fun baseUrlValidationRequiresHttpsHostAndNoQuery() {
    assertNull(validateAiSettingsForm("https://api.deepseek.com", "deepseek-chat").baseUrl)
    assertNull(validateAiSettingsForm("  https://api.deepseek.com/v1/  ", "m").baseUrl)
    assertEquals(
      AiSettingsFieldError.BASE_URL_REQUIRED,
      validateAiSettingsForm("   ", "m").baseUrl,
    )
    assertEquals(
      AiSettingsFieldError.BASE_URL_MUST_USE_HTTPS,
      validateAiSettingsForm("http://api.deepseek.com", "m").baseUrl,
    )
    assertEquals(
      AiSettingsFieldError.BASE_URL_INVALID,
      validateAiSettingsForm("ftp://api.deepseek.com", "m").baseUrl,
    )
    assertEquals(
      AiSettingsFieldError.BASE_URL_INVALID,
      validateAiSettingsForm("not a url", "m").baseUrl,
    )
    assertEquals(
      AiSettingsFieldError.BASE_URL_INVALID,
      validateAiSettingsForm("https://api.deepseek.com?x=1", "m").baseUrl,
    )
    assertEquals(
      AiSettingsFieldError.BASE_URL_INVALID,
      validateAiSettingsForm("https://api.deepseek.com#frag", "m").baseUrl,
    )
    assertEquals(
      AiSettingsFieldError.BASE_URL_INVALID,
      validateAiSettingsForm("https://", "m").baseUrl,
    )
  }

  @Test
  fun modelValidationRequiresNameWithinLimitWithoutWhitespace() {
    assertNull(validateAiSettingsForm("https://api.deepseek.com", "  deepseek-chat  ").model)
    assertEquals(
      AiSettingsFieldError.MODEL_REQUIRED,
      validateAiSettingsForm("https://api.deepseek.com", "   ").model,
    )
    assertEquals(
      AiSettingsFieldError.MODEL_TOO_LONG,
      validateAiSettingsForm("https://api.deepseek.com", "m".repeat(AiSettingsRules.MODEL_MAX_LENGTH + 1)).model,
    )
    assertEquals(
      AiSettingsFieldError.MODEL_INVALID,
      validateAiSettingsForm("https://api.deepseek.com", "deepseek chat").model,
    )
    assertNull(validateAiSettingsForm("https://api.deepseek.com", "m".repeat(AiSettingsRules.MODEL_MAX_LENGTH)).model)
  }
}
