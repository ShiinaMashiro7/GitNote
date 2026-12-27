package com.gitnote.app.feature.hidden

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.Repository
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HiddenReposViewModel 状态测试：观察列表、空态、恢复显示、失败提示与加载错误重试。 */
@OptIn(ExperimentalCoroutinesApi::class)
class HiddenReposViewModelTest {

  private fun hiddenTest(block: suspend TestScope.() -> Unit) = runTest {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    try {
      block()
    } finally {
      Dispatchers.resetMain()
    }
  }

  @Test
  fun `observes hidden repos and clears loading on first emission`() = hiddenTest {
    val repo =
      HiddenFakeRepository().apply {
        hidden.value = listOf(hiddenCard(1, "Pulse"), hiddenCard(2, "Daylight"))
      }
    val vm = HiddenReposViewModel(repo)
    assertTrue(vm.uiState.value.loading)

    runCurrent()

    val state = vm.uiState.value
    assertEquals(listOf(1L, 2L), state.repos.map { it.repo.id })
    assertEquals(listOf("Pulse", "Daylight"), state.repos.map { it.repo.name })
    assertFalse(state.loading)
    assertNull(state.loadError)
    assertTrue(state.restoringIds.isEmpty())
    assertNull(state.message)
    assertEquals(1, repo.observeCalls)
  }

  @Test
  fun `empty hidden list becomes empty state`() = hiddenTest {
    val vm = HiddenReposViewModel(HiddenFakeRepository())
    runCurrent()

    val state = vm.uiState.value
    assertFalse(state.loading)
    assertTrue(state.repos.isEmpty())
    assertNull(state.loadError)
    assertNull(state.message)
  }

  @Test
  fun `restore calls setHidden false and removes item when flow updates`() = hiddenTest {
    val repo =
      HiddenFakeRepository().apply {
        hidden.value = listOf(hiddenCard(1, "Pulse"), hiddenCard(2, "Daylight"))
      }
    val vm = HiddenReposViewModel(repo)
    runCurrent()

    vm.restore(repoId = 1L)
    runCurrent()

    assertEquals(listOf(1L to false), repo.setHiddenCalls)
    assertEquals(listOf(2L), vm.uiState.value.repos.map { it.repo.id })
    assertTrue(vm.uiState.value.restoringIds.isEmpty())
    assertNull(vm.uiState.value.message)
  }

  @Test
  fun `restore failure keeps item and exposes retryable message`() = hiddenTest {
    val repo =
      HiddenFakeRepository().apply {
        hidden.value = listOf(hiddenCard(1, "Pulse"))
        setHiddenResult = AppResult.Failure(AppError.Offline)
      }
    val vm = HiddenReposViewModel(repo)
    runCurrent()

    vm.restore(1L)
    runCurrent()

    val failed = vm.uiState.value
    assertEquals(listOf(1L), failed.repos.map { it.repo.id })
    assertTrue(failed.restoringIds.isEmpty())
    val message = failed.message as HiddenReposMessage.RestoreFailed
    assertEquals(1L, message.repoId)
    assertEquals("Pulse", message.repoName)
    assertEquals(AppError.Offline, message.error)

    vm.dismissMessage()
    assertNull(vm.uiState.value.message)

    repo.setHiddenResult = AppResult.Success(Unit)
    vm.restore(1L)
    runCurrent()

    assertNull(vm.uiState.value.message)
    assertEquals(listOf(1L to false, 1L to false), repo.setHiddenCalls)
    assertTrue(vm.uiState.value.repos.isEmpty())
    assertTrue(vm.uiState.value.restoringIds.isEmpty())
  }

  @Test
  fun `restore ignores duplicate taps while in flight`() = hiddenTest {
    val gate = CompletableDeferred<AppResult<Unit>>()
    val repo =
      HiddenFakeRepository().apply {
        hidden.value = listOf(hiddenCard(1, "Pulse"))
        setHiddenGate = gate
      }
    val vm = HiddenReposViewModel(repo)
    runCurrent()

    vm.restore(1L)
    runCurrent()
    assertTrue(1L in vm.uiState.value.restoringIds)

    vm.restore(1L)
    runCurrent()
    assertEquals(1, repo.setHiddenCalls.size)
    assertEquals(1L in vm.uiState.value.restoringIds, true)

    gate.complete(AppResult.Success(Unit))
    runCurrent()
    assertTrue(vm.uiState.value.restoringIds.isEmpty())
    assertTrue(vm.uiState.value.repos.isEmpty())
  }

  @Test
  fun `observe failure exposes load error and retry reloads`() = hiddenTest {
    val repo = HiddenFakeRepository().apply { observeError = AppError.Offline }
    val vm = HiddenReposViewModel(repo)
    runCurrent()

    val failed = vm.uiState.value
    assertFalse(failed.loading)
    assertEquals(AppError.Offline, failed.loadError)
    assertTrue(failed.repos.isEmpty())
    assertEquals(1, repo.observeCalls)

    repo.observeError = null
    repo.hidden.value = listOf(hiddenCard(7, "Echo"))
    vm.retry()
    runCurrent()

    val state = vm.uiState.value
    assertNull(state.loadError)
    assertEquals(listOf(7L), state.repos.map { it.repo.id })
    assertFalse(state.loading)
    assertEquals(2, repo.observeCalls)
  }
}

private class HiddenFakeRepository : FakeGitNoteRepository() {
  val hidden = MutableStateFlow<List<RepoCard>>(emptyList())
  var observeError: AppError? = null
  var observeCalls = 0

  val setHiddenCalls = mutableListOf<Pair<Long, Boolean>>()
  var setHiddenResult: AppResult<Unit> = AppResult.Success(Unit)
  var setHiddenGate: CompletableDeferred<AppResult<Unit>>? = null

  override fun observeHiddenRepos(): Flow<List<RepoCard>> = flow {
    observeCalls++
    observeError?.let { throw it }
    emitAll(hidden)
  }

  override suspend fun setHidden(repoId: Long, hidden: Boolean): AppResult<Unit> {
    setHiddenCalls += repoId to hidden
    val gate = setHiddenGate
    val result = if (gate != null) gate.await() else setHiddenResult
    if (result is AppResult.Success) {
      this.hidden.value = this.hidden.value.filterNot { it.repo.id == repoId }
    }
    return result
  }
}

private fun hiddenCard(id: Long, name: String) =
  RepoCard(
    repo =
      Repository(
        id = id,
        fullName = "owner/$name",
        ownerLogin = "owner",
        name = name,
        description = "description $id",
        language = "Kotlin",
        stars = 10L + id,
        forks = 1L,
        topics = emptyList(),
        defaultBranch = "main",
        htmlUrl = "https://github.com/owner/$name",
        licenseSpdx = null,
        isArchived = false,
        coverUrl = null,
        pushedAt = null,
        createdAt = null,
        updatedAt = null,
        fetchedAt = 0L,
      ),
    hidden = true,
  )
