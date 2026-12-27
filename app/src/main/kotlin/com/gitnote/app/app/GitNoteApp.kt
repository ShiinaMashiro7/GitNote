package com.gitnote.app.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.gitnote.app.core.designsystem.theme.GitNoteTheme

@Composable
fun GitNoteApp() {
  GitNoteTheme {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      AppNavHost()
    }
  }
}
