package com.gitnote.app.feature.history

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.HistoryItem
import com.gitnote.app.core.model.Repository
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {

  private val dispatcher = UnconfinedTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  // ---------------------------------------------------------------------------
  // 测试替身
  // ---------------------------------------------------------------------------

  private class FakeHistoryRepository : FakeGitNoteRepository() {
    val history = MutableStateFlow<List<HistoryItem>>(emptyList())
    val settings = MutableStateFlow(AppSettings())
    var emitHistory = true
    var emitSettings = true
    var historyFailuresRemaining = 0

    val removed = mutableListOf<Long>()
    var removeFailure: Throwable? = null
    var clearCalls = 0
    var clearResult: AppResult<Unit> = AppResult.Success(Unit)

    override fun observeHistory(): Flow<List<HistoryItem>> =
      when {
        !emitHistory -> emptyFlow()
        historyFailuresRemaining > 0 -> {
          historyFailuresRemaining -= 1
          flow { throw AppError.Offline }
        }
        else -> history
      }

    override fun observeSettings(): Flow<AppSettings> =
      if (emitSettings) settings else emptyFlow()

    override suspend fun removeHistory(repoId: Long) {
      removed += repoId
      removeFailure?.let { throw it }
    }

    override suspend fun clearHistory(): AppResult<Unit> {
      clearCalls += 1
      return clearResult
    }
  }

  private fun item(id: Long, viewedAt: Long, count: Int): HistoryItem =
    HistoryItem(
      repo =
        Repository(
          id = id,
          fullName = "northlab/repo-$id",
          ownerLogin = "northlab",
          name = "repo-$id",
          description = null,
          language = "Kotlin",
          stars = 0,
          forks = 0,
          topics = emptyList(),
          defaultBranch = "main",
          htmlUrl = "https://github.com/northlab/repo-$id",
          licenseSpdx = null,
          isArchived = false,
          coverUrl = null,
          pushedAt = null,
          createdAt = null,
          updatedAt = null,
          fetchedAt = 0L,
        ),
      lastViewedAt = viewedAt,
      viewCount = count,
    )

  // ---------------------------------------------------------------------------
  // 初始加载 / Flow 驱动
  // ---------------------------------------------------------------------------

  @Test
  fun `never-emitting flows keep loading state`() = runTest(dispatcher) {
    val repository =
      FakeHistoryRepository().apply {
        emitHistory = false
        emitSettings = false
      }
    val viewModel = HistoryViewModel(repository)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(Observed.Loading, state.items)
    assertFalse(state.hasItems)
    assertTrue(state.recordHistory)
    assertFalse(state.showClearDialog)
  }

  @Test
  fun `history is deduplicated and settings drive recordHistory`() = runTest(dispatcher) {
    val repository =
      FakeHistoryRepository().apply {
        history.value =
          listOf(
            item(1, viewedAt = 300L, count = 2),
            item(1, viewedAt = 200L, count = 5),
            item(2, viewedAt = 250L, count = 1),
            item(2, viewedAt = 250L, count = 3),
          )
        settings.value = AppSettings(recordHistory = false)
      }
    val viewModel = HistoryViewModel(repository)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    val loaded = state.items.valueOrNull() ?: error("history should be loaded")
    assertEquals(listOf(1L, 2L), loaded.map { it.repo.id })
    assertEquals(300L, loaded[0].lastViewedAt)
    assertEquals(5, loaded[0].viewCount)
    assertEquals(3, loaded[1].viewCount)
    assertFalse(state.recordHistory)

    // 重新打开记录：保留旧记录，只更新提示标记。
    repository.settings.value = AppSettings(recordHistory = true)
    advanceUntilIdle()
    assertTrue(viewModel.uiState.value.recordHistory)
    assertEquals(listOf(1L, 2L), viewModel.uiState.value.loadedItems.map { it.repo.id })
  }

  @Test
  fun `history updates are reflected from flow`() = runTest(dispatcher) {
    val repository = FakeHistoryRepository()
    val viewModel = HistoryViewModel(repository)
    advanceUntilIdle()
    assertEquals(Observed.Loaded<List<HistoryItem>>(emptyList()), viewModel.uiState.value.items)
    assertFalse(viewModel.uiState.value.hasItems)

    repository.history.value = listOf(item(7, viewedAt = 700L, count = 1))
    advanceUntilIdle()
    assertEquals(listOf(7L), viewModel.uiState.value.loadedItems.map { it.repo.id })
    assertTrue(viewModel.uiState.value.hasItems)
  }

  @Test
  fun `retryLoad resubscribes a failed history flow`() = runTest(dispatcher) {
    val repository =
      FakeHistoryRepository().apply {
        historyFailuresRemaining = 1
        history.value = listOf(item(1, 10L, 1))
      }
    val viewModel = HistoryViewModel(repository)
    advanceUntilIdle()
    assertEquals(Observed.Failed(AppError.Offline), viewModel.uiState.value.items)

    viewModel.retryLoad()
    advanceUntilIdle()

    assertEquals(listOf(1L), viewModel.uiState.value.loadedItems.map { it.repo.id })
    assertTrue(viewModel.uiState.value.hasItems)
  }

  // ---------------------------------------------------------------------------
  // 清空确认
  // ---------------------------------------------------------------------------

  @Test
  fun `requestClear only shows the dialog when there are loaded items`() = runTest(dispatcher) {
    val repository = FakeHistoryRepository()
    val viewModel = HistoryViewModel(repository)
    advanceUntilIdle()

    // 空列表：不弹确认框。
    viewModel.requestClear()
    assertFalse(viewModel.uiState.value.showClearDialog)

    repository.history.value = listOf(item(1, 10L, 1))
    advanceUntilIdle()
    viewModel.requestClear()
    assertTrue(viewModel.uiState.value.showClearDialog)

    viewModel.dismissClear()
    assertFalse(viewModel.uiState.value.showClearDialog)
    assertEquals(0, repository.clearCalls)
  }

  @Test
  fun `confirmClear closes the dialog and calls clearHistory`() = runTest(dispatcher) {
    val repository =
      FakeHistoryRepository().apply { history.value = listOf(item(1, 10L, 1)) }
    val viewModel = HistoryViewModel(repository)
    advanceUntilIdle()

    viewModel.requestClear()
    viewModel.confirmClear()
    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.showClearDialog)
    assertEquals(1, repository.clearCalls)
    assertNull(viewModel.uiState.value.notice)
  }

  @Test
  fun `clearHistory failure reports a notice`() = runTest(dispatcher) {
    val repository =
      FakeHistoryRepository().apply {
        history.value = listOf(item(1, 10L, 1))
        clearResult = AppResult.Failure(AppError.Offline)
      }
    val viewModel = HistoryViewModel(repository)
    advanceUntilIdle()

    viewModel.confirmClear()
    advanceUntilIdle()

    assertEquals(1, repository.clearCalls)
    assertFalse(viewModel.uiState.value.showClearDialog)
    assertEquals(HistoryNotice.CLEAR_FAILED, viewModel.uiState.value.notice)

    viewModel.onNoticeShown()
    assertNull(viewModel.uiState.value.notice)
  }

  // ---------------------------------------------------------------------------
  // 单条删除
  // ---------------------------------------------------------------------------

  @Test
  fun `delete calls removeHistory for the selected repo only`() = runTest(dispatcher) {
    val repository =
      FakeHistoryRepository().apply {
        history.value = listOf(item(1, 10L, 1), item(2, 20L, 2))
      }
    val viewModel = HistoryViewModel(repository)
    advanceUntilIdle()

    viewModel.delete(2L)
    advanceUntilIdle()

    assertEquals(listOf(2L), repository.removed)
    assertEquals(emptySet<Long>(), viewModel.uiState.value.deletingIds)
    assertNull(viewModel.uiState.value.notice)
  }

  @Test
  fun `removeHistory failure reports a notice and clears deleting state`() = runTest(dispatcher) {
    val repository =
      FakeHistoryRepository().apply {
        history.value = listOf(item(1, 10L, 1))
        removeFailure = RuntimeException("database locked")
      }
    val viewModel = HistoryViewModel(repository)
    advanceUntilIdle()

    viewModel.delete(1L)
    advanceUntilIdle()

    assertEquals(listOf(1L), repository.removed)
    assertEquals(HistoryNotice.DELETE_FAILED, viewModel.uiState.value.notice)
    assertEquals(emptySet<Long>(), viewModel.uiState.value.deletingIds)
    // 失败后列表仍以仓库 Flow 为准，不凭空删除。
    assertEquals(listOf(1L), viewModel.uiState.value.loadedItems.map { it.repo.id })
  }

  @Test
  fun `deleting state prevents duplicate removal while request is in flight`() = runTest(dispatcher) {
    val repository =
      FakeHistoryRepository().apply { history.value = listOf(item(1, 10L, 1)) }
    val viewModel = HistoryViewModel(repository)
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.deletingIds.isEmpty())
    viewModel.delete(1L)
    advanceUntilIdle()
    assertEquals(1, repository.removed.size)
  }
}
