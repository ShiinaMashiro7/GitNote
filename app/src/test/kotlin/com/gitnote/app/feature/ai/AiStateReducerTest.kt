package com.gitnote.app.feature.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.AiResult
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.CachedAiSummary
import com.gitnote.app.core.model.SummaryFreshness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

  // ---- AI 速览：本次用量提示 ----

  @Test
  fun freshGenerationSetsUsageNotice_andDismissOnlyClearsNotice() {
    val expected = AiUsageNotice(tokensIn = 120, tokensOut = 30, costUsd = 0.000123)
    var state = AiQuickUiState(phase = AiQuickPhase.Idle, keyConfigured = true)
    state = reduceAiQuick(state, AiQuickAction.GenerateRequested(1L))
    state =
      reduceAiQuick(
        state,
        AiQuickAction.GenerateSucceeded(
          1L,
          AiResult("新生成", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
        ),
      )
    assertEquals(expected, state.usageNotice)
    assertEquals(150L, state.usageNotice?.totalTokens)
    val ready = state.phase as AiQuickPhase.Ready
    assertEquals("新生成", ready.result.output)
    assertFalse(ready.fromCache)

    val dismissed = reduceAiQuick(state, AiQuickAction.UsageNoticeDismissed)
    assertNull(dismissed.usageNotice)
    // 关闭提示不影响结果、相位与请求代号
    assertEquals(state.phase, dismissed.phase)
    assertEquals(state.requestId, dismissed.requestId)
    assertEquals(state.repoName, dismissed.repoName)
    // 已关闭时再次关闭为 no-op
    assertEquals(dismissed, reduceAiQuick(dismissed, AiQuickAction.UsageNoticeDismissed))
  }

  @Test
  fun cachedGenerationNeverShowsUsageNotice_evenIfCacheCarriesUsageFields() {
    val cachedResult =
      AiResult("缓存", cached = true, tokensIn = 999, tokensOut = 111, costUsd = 1.0)
    var state = AiQuickUiState(phase = AiQuickPhase.Idle, keyConfigured = true)
    state = reduceAiQuick(state, AiQuickAction.GenerateRequested(1L))
    state = reduceAiQuick(state, AiQuickAction.GenerateSucceeded(1L, cachedResult))
    assertEquals(AiQuickPhase.Ready(cachedResult, fromCache = true), state.phase)
    assertNull(state.usageNotice)
  }

  @Test
  fun freshGenerationWithoutProviderUsage_stillCreatesNoticeWithUnknownFields() {
    var state = AiQuickUiState(phase = AiQuickPhase.Idle, keyConfigured = true)
    state = reduceAiQuick(state, AiQuickAction.GenerateRequested(1L))
    state = reduceAiQuick(state, AiQuickAction.GenerateSucceeded(1L, AiResult("新生成", cached = false)))
    // 弹窗必须仍然出现（通知非 null），由 UI 说明“服务商未返回本次用量信息”。
    assertNotNull(state.usageNotice)
    assertEquals(AiUsageNotice(tokensIn = null, tokensOut = null, costUsd = null), state.usageNotice)
    assertNull(state.usageNotice?.totalTokens)
  }

  @Test
  fun freshGenerationWithPartialUsageOnlyTotalsReturnedFields() {
    var state = AiQuickUiState(phase = AiQuickPhase.Idle, keyConfigured = true)
    state = reduceAiQuick(state, AiQuickAction.GenerateRequested(1L))
    state =
      reduceAiQuick(
        state,
        AiQuickAction.GenerateSucceeded(1L, AiResult("新生成", cached = false, tokensOut = 42)),
      )
    assertEquals(AiUsageNotice(tokensIn = null, tokensOut = 42, costUsd = null), state.usageNotice)
    assertEquals(42L, state.usageNotice?.totalTokens)
  }

  @Test
  fun newCacheCheckAndGenerationRequestClearPreviousUsageNotice_andStaleSuccessCannotRestoreIt() {
    val oldNotice = AiUsageNotice(tokensIn = 10, tokensOut = 20, costUsd = 0.5)
    var state =
      AiQuickUiState(
        phase = AiQuickPhase.CheckingCache,
        requestId = 7L,
        usageNotice = oldNotice,
      )
    state = reduceAiQuick(state, AiQuickAction.CacheCheckStarted)
    assertNull(state.usageNotice)
    assertEquals(8L, state.requestId)

    state = reduceAiQuick(state, AiQuickAction.CacheLoaded(8L, null))
    assertEquals(AiQuickPhase.Idle, state.phase)
    assertNull(state.usageNotice)

    state = reduceAiQuick(state, AiQuickAction.GenerateRequested(9L))
    assertNull(state.usageNotice)
    // 过期代号的成功结果被完整丢弃，不会把旧提示带回来
    val stale =
      reduceAiQuick(
        state,
        AiQuickAction.GenerateSucceeded(8L, AiResult("迟到", cached = false, tokensIn = 1, tokensOut = 1)),
      )
    assertEquals(state, stale)
    assertNull(stale.usageNotice)
  }

  @Test
  fun cacheHitCacheFailureAndCancelClearPreviousUsageNotice() {
    val oldNotice = AiUsageNotice(tokensIn = 10, tokensOut = 20, costUsd = 0.5)

    val hit =
      reduceAiQuick(
        AiQuickUiState(phase = AiQuickPhase.CheckingCache, requestId = 3L, usageNotice = oldNotice),
        AiQuickAction.CacheLoaded(3L, AiResult("缓存", cached = true)),
      )
    assertNull(hit.usageNotice)

    val cacheFailed =
      reduceAiQuick(
        AiQuickUiState(phase = AiQuickPhase.CheckingCache, requestId = 3L, usageNotice = oldNotice),
        AiQuickAction.CacheFailed(3L, AppError.Offline),
      )
    assertNull(cacheFailed.usageNotice)

    val generating =
      AiQuickUiState(phase = AiQuickPhase.Generating, requestId = 4L, usageNotice = oldNotice)
    val cancelled = reduceAiQuick(generating, AiQuickAction.CancelRequested)
    assertEquals(AiQuickPhase.Idle, cancelled.phase)
    assertNull(cancelled.usageNotice)

    val failed = reduceAiQuick(generating, AiQuickAction.GenerateFailed(4L, AppError.Timeout))
    assertEquals(AiQuickPhase.Failed(AppError.Timeout, AiQuickRetry.GENERATE), failed.phase)
    assertNull(failed.usageNotice)
  }

  // ---- AI 速览：新鲜度与重新分析 ----

  private fun readyState(result: AiResult = AiResult("旧速览", cached = true)): AiQuickUiState {
    var state = reduceAiQuick(AiQuickUiState(), AiQuickAction.CacheCheckStarted)
    state = reduceAiQuick(state, AiQuickAction.CacheLoaded(state.requestId, result))
    state = reduceAiQuick(state, AiQuickAction.FreshnessCheckStarted)
    state =
      reduceAiQuick(
        state,
        AiQuickAction.FreshnessLoaded(state.freshnessRequestId, SummaryFreshness()),
      )
    return state
  }

  @Test
  fun freshnessLoadedMarksStaleWithReasonAndUnknownDoesNotPretendExpired() {
    val staleBase = readyState()
    var state = reduceAiQuick(staleBase, AiQuickAction.FreshnessCheckStarted)
    state =
      reduceAiQuick(
        state,
        AiQuickAction.FreshnessLoaded(state.freshnessRequestId, SummaryFreshness(readmeChanged = true)),
      )
    assertEquals(AiFreshnessStatus.STALE, state.freshness.status)
    assertTrue(state.freshness.readmeChanged)
    assertTrue(state.phase is AiQuickPhase.Ready)

    val unknownBase = readyState()
    var unknown = reduceAiQuick(unknownBase, AiQuickAction.FreshnessCheckStarted)
    unknown =
      reduceAiQuick(
        unknown,
        AiQuickAction.FreshnessLoaded(
          unknown.freshnessRequestId,
          SummaryFreshness(remoteError = AppError.Offline),
        ),
      )
    assertEquals(AiFreshnessStatus.UNKNOWN, unknown.freshness.status)
    assertFalse(unknown.freshness.isStale)

    // 过期检查编号的结果不能覆盖当前状态
    val before = unknown
    val late = reduceAiQuick(unknown, AiQuickAction.FreshnessLoaded(1L, SummaryFreshness(readmeChanged = true)))
    assertEquals(before, late)
  }

  @Test
  fun freshnessReplacementSwitchesToNewCachedResultAndClearsWarning() {
    var state = reduceAiQuick(readyState(), AiQuickAction.FreshnessCheckStarted)
    val replacement =
      CachedAiSummary(
        cacheKey = "new",
        result = AiResult("新速览", cached = true),
        readmeSha = "b".repeat(40),
        model = "m",
        targetLanguage = "zh-CN",
        provider = "p",
        endpointFingerprint = "e",
        promptVersion = 1,
        preprocessVersion = 1,
        createdAt = 2L,
        configMatchesCurrent = true,
      )
    state =
      reduceAiQuick(
        state,
        AiQuickAction.FreshnessLoaded(
          state.freshnessRequestId,
          SummaryFreshness(readmeChanged = true, replacement = replacement),
        ),
      )
    assertEquals(AiQuickPhase.Ready(replacement.result, fromCache = true), state.phase)
    assertEquals(replacement, state.summary)
    assertEquals(AiFreshnessStatus.FRESH, state.freshness.status)
  }

  @Test
  fun reanalysisKeepsOldResultWhileRunning_andFailurePreservesItAsUnknown() {
    val base = readyState()
    val oldPhase = base.phase
    var state = reduceAiQuick(base, AiQuickAction.ReanalysisRequested(base.requestId + 1))
    assertTrue(state.regenerating)
    assertEquals(oldPhase, state.phase)

    val requestId = state.requestId
    // 重复点击不会开启新请求
    assertEquals(state, reduceAiQuick(state, AiQuickAction.ReanalysisRequested(requestId + 1)))

    state = reduceAiQuick(state, AiQuickAction.ReanalysisFailed(requestId, AppError.Offline))
    assertFalse(state.regenerating)
    assertEquals(oldPhase, state.phase)
    assertEquals(AppError.Offline, state.reanalysisError)
    assertEquals(AiFreshnessStatus.UNKNOWN, state.freshness.status)
    assertNull(state.usageNotice)
  }

  @Test
  fun reanalysisSuccessReplacesResultAndClearsFreshness() {
    val base = readyState()
    var state = reduceAiQuick(base, AiQuickAction.ReanalysisRequested(base.requestId + 1))
    val requestId = state.requestId
    val freshResult = AiResult("新速览", cached = false, tokensIn = 10, tokensOut = 5)
    state =
      reduceAiQuick(
        state,
        AiQuickAction.ReanalysisSucceeded(requestId, freshResult),
      )
    assertEquals(AiQuickPhase.Ready(freshResult, fromCache = false), state.phase)
    assertEquals(AiFreshnessStatus.FRESH, state.freshness.status)
    assertFalse(state.regenerating)
    assertNull(state.reanalysisError)
    assertNotNull(state.usageNotice)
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

  // ---- AI 设置：获取模型列表 ----

  @Test
  fun fetchModelsWithoutKeyShowsMissingKeyPromptWithoutLoading() {
    var state = AiSettingsUiState(loaded = true, keyConfigured = false)
    val blocked = reduceAiSettings(state, AiSettingsAction.FetchModelsRequested)
    assertEquals(AiModelsError.MissingApiKey, blocked.modelsError)
    assertFalse(blocked.modelsLoading)
    assertEquals(AiSettingsBusy.None, blocked.busy)
    assertTrue(blocked.canSubmit)
    assertTrue(blocked.availableModels.isEmpty())
    assertEquals(state.modelsRequestId, blocked.modelsRequestId)

    // 未配置 Key 但输入了新 Key：提示清除并开始获取
    state = reduceAiSettings(blocked, AiSettingsAction.ApiKeyChanged("sk-new"))
    assertNull(state.modelsError)
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsRequested)
    assertTrue(state.modelsLoading)
    assertEquals(AiSettingsBusy.FetchingModels, state.busy)
    assertFalse(state.canSubmit)
    assertTrue(state.modelsRequestId > blocked.modelsRequestId)
  }

  @Test
  fun fetchModelsSuccessOpensPickerAndSelectionFillsModelAndClearsErrors() {
    var state = AiSettingsUiState(loaded = true, keyConfigured = true, model = "manual-model")
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsRequested)
    val requestId = state.modelsRequestId
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsSucceeded(requestId, listOf("m1", "m2")))
    assertEquals(listOf("m1", "m2"), state.availableModels)
    assertTrue(state.modelPickerOpen)
    assertNull(state.modelsError)
    assertFalse(state.modelsLoading)
    assertTrue(state.canSubmit)
    assertEquals("不得覆盖用户已输入的模型名", "manual-model", state.model)
    assertEquals("成功获取不算模型字段校验错误", null, state.errors.model)

    // 已结束的请求/过期代号的结果被忽略
    assertEquals(
      state,
      reduceAiSettings(state, AiSettingsAction.FetchModelsSucceeded(requestId, listOf("stale"))),
    )
    assertEquals(
      state,
      reduceAiSettings(state, AiSettingsAction.FetchModelsSucceeded(requestId - 1, listOf("stale"))),
    )

    state = reduceAiSettings(state, AiSettingsAction.ModelSelected("m2"))
    assertEquals("m2", state.model)
    assertFalse(state.modelPickerOpen)
    assertNull(state.modelsError)
    assertNull(state.errors.model)
    assertEquals("列表保留，便于再次展开选择", listOf("m1", "m2"), state.availableModels)

    // 手动输入仍然有效，并清掉模型列表错误
    var withError =
      reduceAiSettings(
        AiSettingsUiState(loaded = true, keyConfigured = true, model = "m1"),
        AiSettingsAction.FetchModelsRequested,
      )
    withError =
      reduceAiSettings(
        withError,
        AiSettingsAction.FetchModelsFailed(withError.modelsRequestId, AppError.Offline),
      )
    val edited = reduceAiSettings(withError, AiSettingsAction.ModelChanged("typed-by-hand"))
    assertEquals("typed-by-hand", edited.model)
    assertNull(edited.modelsError)
    assertNull(edited.errors.model)
  }

  @Test
  fun fetchModelsEmptyAndFailureShowErrorNearModelField() {
    var state = AiSettingsUiState(loaded = true, keyConfigured = true, model = "manual-model")
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsRequested)
    val empty =
      reduceAiSettings(
        state,
        AiSettingsAction.FetchModelsSucceeded(state.modelsRequestId, emptyList()),
      )
    assertEquals(AiModelsError.Empty, empty.modelsError)
    assertTrue(empty.availableModels.isEmpty())
    assertFalse(empty.modelPickerOpen)
    assertEquals(AiSettingsBusy.None, empty.busy)
    assertEquals("manual-model", empty.model)
    assertTrue(empty.canSubmit)

    state = reduceAiSettings(empty, AiSettingsAction.FetchModelsRequested)
    val failed =
      reduceAiSettings(
        state,
        AiSettingsAction.FetchModelsFailed(state.modelsRequestId, AppError.Unauthorized),
      )
    assertEquals(AiModelsError.Api(AppError.Unauthorized), failed.modelsError)
    assertFalse(failed.modelPickerOpen)
    assertTrue(failed.availableModels.isEmpty())
    assertEquals(AiSettingsBusy.None, failed.busy)
    assertEquals("manual-model", failed.model)
    assertTrue(failed.canSubmit)

    // 过期代号的失败被忽略
    val fresh =
      AiSettingsUiState(
        loaded = true,
        keyConfigured = true,
        busy = AiSettingsBusy.FetchingModels,
        modelsRequestId = 5L,
      )
    assertEquals(fresh, reduceAiSettings(fresh, AiSettingsAction.FetchModelsFailed(4L, AppError.Offline)))
  }

  @Test
  fun fetchModelsWhenModelBlankFillsFirstReturnedModel() {
    var state =
      AiSettingsUiState(
        loaded = true,
        keyConfigured = true,
        model = "   ",
        errors = AiSettingsValidationErrors(model = AiSettingsFieldError.MODEL_REQUIRED),
      )
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsRequested)
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsSucceeded(state.modelsRequestId, listOf("first", "second")))
    assertEquals("first", state.model)
    assertNull(state.errors.model)
    assertEquals(listOf("first", "second"), state.availableModels)
    assertTrue(state.modelPickerOpen)
  }

  @Test
  fun baseUrlChangeClearsModelsErrorsAndInvalidatesInFlightFetch() {
    var state = AiSettingsUiState(loaded = true, keyConfigured = true, model = "m")
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsRequested)
    val requestId = state.modelsRequestId
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsSucceeded(requestId, listOf("m1", "m2")))
    assertTrue(state.modelPickerOpen)

    val changed = reduceAiSettings(state, AiSettingsAction.BaseUrlChanged("https://other.example.com/v1"))
    assertTrue(changed.availableModels.isEmpty())
    assertNull(changed.modelsError)
    assertFalse(changed.modelPickerOpen)
    assertTrue(changed.modelsRequestId > requestId)
    // 旧请求结果到达时被丢弃
    assertEquals(
      changed,
      reduceAiSettings(changed, AiSettingsAction.FetchModelsSucceeded(requestId, listOf("old"))),
    )

    // 错误也会随 Base URL 变化清空
    var failing = AiSettingsUiState(loaded = true, keyConfigured = true)
    failing = reduceAiSettings(failing, AiSettingsAction.FetchModelsRequested)
    failing =
      reduceAiSettings(
        failing,
        AiSettingsAction.FetchModelsFailed(failing.modelsRequestId, AppError.Offline),
      )
    assertEquals(AiModelsError.Api(AppError.Offline), failing.modelsError)
    val cleared = reduceAiSettings(failing, AiSettingsAction.BaseUrlChanged("https://third.example.com/v1"))
    assertNull(cleared.modelsError)

    // 获取中修改 Base URL：加载态终止、允许重新操作，旧请求结果/失败都被忽略
    var loading = AiSettingsUiState(loaded = true, keyConfigured = true)
    loading = reduceAiSettings(loading, AiSettingsAction.FetchModelsRequested)
    val oldId = loading.modelsRequestId
    assertTrue(loading.modelsLoading)
    val cancelled = reduceAiSettings(loading, AiSettingsAction.BaseUrlChanged("https://new.example.com"))
    assertFalse(cancelled.modelsLoading)
    assertEquals(AiSettingsBusy.None, cancelled.busy)
    assertTrue(cancelled.canSubmit)
    assertEquals(
      cancelled,
      reduceAiSettings(cancelled, AiSettingsAction.FetchModelsSucceeded(oldId, listOf("old"))),
    )
    assertEquals(
      cancelled,
      reduceAiSettings(cancelled, AiSettingsAction.FetchModelsFailed(oldId, AppError.Timeout)),
    )
  }

  @Test
  fun fetchingModelsBlocksSaveRemoveAndDuplicateFetch() {
    var state = AiSettingsUiState(loaded = true, keyConfigured = true)
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsRequested)
    assertTrue(state.modelsLoading)
    val loading = state
    assertEquals("加载中重复获取应被忽略", loading, reduceAiSettings(loading, AiSettingsAction.FetchModelsRequested))
    assertEquals("加载中不得保存", loading, reduceAiSettings(loading, AiSettingsAction.SaveRequested))
    assertEquals("加载中不得移除 Key", loading, reduceAiSettings(loading, AiSettingsAction.RemoveKeyRequested))

    // 保存中同样不允许开始获取
    var saving = AiSettingsUiState(loaded = true, keyConfigured = true)
    saving = reduceAiSettings(saving, AiSettingsAction.SaveRequested)
    assertTrue(saving.saving)
    assertEquals(saving, reduceAiSettings(saving, AiSettingsAction.FetchModelsRequested))
    assertFalse(saving.modelsLoading)

    // 移除中同样不允许开始获取
    var removing = AiSettingsUiState(loaded = true, keyConfigured = true)
    removing = reduceAiSettings(removing, AiSettingsAction.RemoveKeyRequested)
    assertTrue(removing.removingKey)
    assertEquals(removing, reduceAiSettings(removing, AiSettingsAction.FetchModelsRequested))
    assertFalse(removing.modelsLoading)
  }

  @Test
  fun modelPickerDismissedOnlyClosesTheList() {
    var state = AiSettingsUiState(loaded = true, keyConfigured = true, model = "m")
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsRequested)
    state = reduceAiSettings(state, AiSettingsAction.FetchModelsSucceeded(state.modelsRequestId, listOf("m1", "m2")))
    val closed = reduceAiSettings(state, AiSettingsAction.ModelPickerDismissed)
    assertFalse(closed.modelPickerOpen)
    assertEquals(listOf("m1", "m2"), closed.availableModels)
    assertEquals(state.model, closed.model)
    // 已收起时再次收起为 no-op
    assertEquals(closed, reduceAiSettings(closed, AiSettingsAction.ModelPickerDismissed))
  }

  @Test
  fun exposedBaseUrlRuleMatchesFormValidation() {
    assertNull(validateAiBaseUrl("https://api.deepseek.com/v1"))
    assertEquals(
      AiSettingsFieldError.BASE_URL_REQUIRED,
      validateAiBaseUrl("   "),
    )
    assertEquals(
      AiSettingsFieldError.BASE_URL_INVALID,
      validateAiBaseUrl("https://api.deepseek.com?x=1"),
    )
  }
}
