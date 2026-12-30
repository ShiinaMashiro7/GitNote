package com.gitnote.app.core.designsystem.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.gitnote.app.R
import com.gitnote.app.core.common.DiscoverCategory

@Composable
fun discoverCategoryLabel(category: DiscoverCategory): String =
  category.customLabel ?: stringResource(
    when (category) {
      DiscoverCategory.FOR_YOU -> R.string.feed_category_for_you
      DiscoverCategory.AI_TOOLS -> R.string.feed_category_ai_tools
      DiscoverCategory.PRODUCTIVITY -> R.string.feed_category_productivity
      DiscoverCategory.LIFESTYLE -> R.string.feed_category_lifestyle
      DiscoverCategory.DESIGN -> R.string.feed_category_design
      DiscoverCategory.DEVELOPMENT -> R.string.feed_category_development
      DiscoverCategory.FUN -> R.string.feed_category_fun
      DiscoverCategory.ANDROID -> R.string.feed_category_android
      DiscoverCategory.IOS -> R.string.feed_category_ios
      DiscoverCategory.WEB -> R.string.feed_category_web
      DiscoverCategory.BACKEND -> R.string.feed_category_backend
      DiscoverCategory.DESKTOP -> R.string.feed_category_desktop
      DiscoverCategory.AUTOMATION -> R.string.feed_category_automation
      DiscoverCategory.LLM -> R.string.feed_category_llm
      DiscoverCategory.MACHINE_LEARNING -> R.string.feed_category_machine_learning
      DiscoverCategory.DATA_ANALYSIS -> R.string.feed_category_data_analysis
      DiscoverCategory.VISUALIZATION -> R.string.feed_category_visualization
      DiscoverCategory.SELF_HOSTED -> R.string.feed_category_self_hosted
      DiscoverCategory.OPEN_DATA -> R.string.feed_category_open_data
      DiscoverCategory.EDUCATION -> R.string.feed_category_education
      DiscoverCategory.GAME -> R.string.feed_category_game
      DiscoverCategory.MUSIC -> R.string.feed_category_music
      DiscoverCategory.PHOTOGRAPHY -> R.string.feed_category_photography
      DiscoverCategory.MAPS -> R.string.feed_category_maps
      DiscoverCategory.ACCESSIBILITY -> R.string.feed_category_accessibility
      DiscoverCategory.NOTE_TAKING -> R.string.feed_category_note_taking
      DiscoverCategory.NETWORKING -> R.string.feed_category_networking
      DiscoverCategory.SMART_HOME -> R.string.feed_category_smart_home
      else -> R.string.feed_category_for_you
    },
  )
