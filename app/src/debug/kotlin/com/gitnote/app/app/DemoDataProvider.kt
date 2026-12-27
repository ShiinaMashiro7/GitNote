package com.gitnote.app.app

import android.content.Context
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.repository.DefaultGitNoteRepository
import com.gitnote.app.debug.DebugDemoDataActions
import com.gitnote.app.domain.repository.DemoDataActions

/** 仅 debug 构建可用：演示数据入口。release 源集提供返回 null 的同名实现。 */
internal object DemoDataProvider {
  fun create(
    context: Context,
    database: GitNoteDatabase,
    repository: DefaultGitNoteRepository,
  ): DemoDataActions? = DebugDemoDataActions(context, database)
}
