package com.gitnote.app.app

import android.content.Context
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.repository.DefaultGitNoteRepository
import com.gitnote.app.domain.repository.DemoDataActions

/** Release 构建不内置演示数据：入口为 null。 */
internal object DemoDataProvider {
  @Suppress("UNUSED_PARAMETER")
  fun create(
    context: Context,
    database: GitNoteDatabase,
    repository: DefaultGitNoteRepository,
  ): DemoDataActions? = null
}
