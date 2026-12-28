package com.gitnote.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.components.CoverArt
import com.gitnote.app.core.designsystem.components.LanguageLabel
import com.gitnote.app.core.designsystem.format.formatStars
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteAuthor
import com.gitnote.app.core.designsystem.theme.GitNoteGold
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoDeep
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoSoft
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMeta
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSubtle
import com.gitnote.app.core.model.RepoCard

private val RowMetaStyle =
  TextStyle(color = GitNoteMeta, fontSize = 11.5.sp, lineHeight = 16.sp)

/**
 * Library 列表行（V2 本地收藏 / GitHub Star 行的 Compose 版本）。
 *
 * 结构：
 * - 左侧 78dp 封面 [CoverArt]；
 * - 中间：仓库名 + 一行描述、`@owner` + “有更新”徽标、Star 数 + 语言 + 相对更新时间；
 * - 右侧：书签按钮（本地收藏 setSaved）与紧凑的“AI 速览”入口。
 *
 * Star 来源额外在标题右侧显示已确认星标状态：`starPending` 进度圈、`starFailed` 红点、
 * `starred == true` 金色实心星；未确认（`starred == false`）时不显示实心星，不伪造 Star 状态。
 *
 * 所有点击区域彼此独立：封面、标题/描述、作者、书签、AI 速览分别消费点击。
 */
@Composable
fun LibraryRow(
  card: RepoCard,
  showStarStatus: Boolean,
  onClick: () -> Unit,
  onAuthorClick: () -> Unit,
  onBookmarkClick: () -> Unit,
  onAiClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val repo = card.repo
  val displayName = repo.name.ifBlank { repo.fullName }
  val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
  val description = repo.description?.takeIf { it.isNotBlank() } ?: repo.fullName
  val translatedDescription =
    card.translatedDescription?.takeIf { it.isNotBlank() && it != description }
  val now = remember { System.currentTimeMillis() }
  val updatedAt = repo.pushedAt ?: repo.updatedAt

  val openLabel =
    stringResource(
      if (card.hasUpdate) R.string.library_repo_open_with_update else R.string.library_repo_open,
      displayName,
    )
  val authorLabel = stringResource(R.string.library_author_open, owner.ifBlank { displayName })
  val bookmarkLabel =
    stringResource(
      if (card.saved) R.string.library_bookmark_remove else R.string.library_bookmark_add,
      displayName,
    )
  val aiLabel = stringResource(R.string.library_ai_brief_for, displayName)
  val coverShape = RoundedCornerShape(12.dp)

  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .padding(start = 14.dp, end = 4.dp, top = 11.dp, bottom = 11.dp),
    verticalAlignment = Alignment.Top,
  ) {
    CoverArt(
      url = repo.coverUrl,
      title = displayName,
      shape = coverShape,
      modifier =
        Modifier
          .size(78.dp)
          .clip(coverShape)
          .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onClick)
          .semantics { contentDescription = openLabel },
    )
    Spacer(Modifier.width(12.dp))

    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(
          modifier =
            Modifier
              .weight(1f)
              .clip(RoundedCornerShape(8.dp))
              .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onClick)
              .padding(vertical = 2.dp),
        ) {
          Text(
            text = displayName,
            color = GitNoteInk,
            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(3.dp))
          Text(
            text = description,
            color = GitNoteSubtle,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (translatedDescription != null) {
            Spacer(Modifier.height(2.dp))
            Text(
              text = translatedDescription,
              color = GitNoteMuted,
              fontSize = 12.5.sp,
              lineHeight = 18.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        if (showStarStatus) {
          StarStatusIndicator(card = card, modifier = Modifier.padding(start = 6.dp))
        }
      }

      Spacer(Modifier.height(5.dp))

      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = stringResource(R.string.library_author_handle, owner),
          color = GitNoteAuthor,
          fontSize = 12.sp,
          lineHeight = 16.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier =
            Modifier
              .weight(1f, fill = false)
              .clip(RoundedCornerShape(6.dp))
              .clickable(role = Role.Button, onClickLabel = authorLabel, onClick = onAuthorClick)
              .padding(vertical = 2.dp),
        )
        if (card.hasUpdate) {
          Spacer(Modifier.width(6.dp))
          UpdateBadge()
        }
      }

      Spacer(Modifier.height(5.dp))

      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = GitNoteIcons.Star,
          contentDescription = null,
          tint = GitNoteMeta,
          modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(3.dp))
        Text(
          text = formatStars(repo.stars),
          color = GitNoteMeta,
          fontSize = 11.5.sp,
          lineHeight = 16.sp,
          maxLines = 1,
        )
        if (!repo.language.isNullOrBlank()) {
          Spacer(Modifier.width(8.dp))
          // 语言名吃掉剩余宽度并省略，保证右侧更新时间始终可见。
          LanguageLabel(
            language = repo.language,
            style = RowMetaStyle,
            modifier = Modifier.weight(1f, fill = false),
          )
        } else if (updatedAt != null) {
          Spacer(Modifier.weight(1f))
        }
        if (updatedAt != null) {
          Spacer(Modifier.width(6.dp))
          Text(
            text = relativeTimeLabel(relativeTime(updatedAt, now)),
            color = GitNoteMeta,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            maxLines = 1,
          )
        }
      }
    }

    Spacer(Modifier.width(2.dp))

    Column(
      modifier = Modifier.width(68.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Box(
        modifier =
          Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = bookmarkLabel, onClick = onBookmarkClick)
            .semantics { contentDescription = bookmarkLabel },
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = if (card.saved) GitNoteIcons.SavedFilled else GitNoteIcons.Saved,
          contentDescription = null,
          tint = if (card.saved) GitNoteRed else GitNoteMeta,
          modifier = Modifier.size(20.dp),
        )
      }
      AiBriefButton(onClick = onAiClick, onClickLabel = aiLabel)
    }
  }
}

/** 标题右侧的 Star 确认状态：只展示仓库 Flow 给出的服务端确认 / 进行中 / 失败状态。 */
@Composable
private fun StarStatusIndicator(card: RepoCard, modifier: Modifier = Modifier) {
  when {
    card.starPending -> {
      val label = stringResource(R.string.library_star_pending)
      CircularProgressIndicator(
        modifier = modifier.size(13.dp).semantics { contentDescription = label },
        color = GitNoteGold,
        strokeWidth = 1.5.dp,
      )
    }
    card.starFailed -> {
      val label = stringResource(R.string.library_star_failed)
      Box(modifier = modifier.size(13.dp), contentAlignment = Alignment.Center) {
        Box(
          modifier =
            Modifier
              .size(8.dp)
              .clip(CircleShape)
              .background(GitNoteRed)
              .semantics { contentDescription = label },
        )
      }
    }
    card.starred -> {
      val label = stringResource(R.string.library_star_confirmed)
      Icon(
        imageVector = GitNoteIcons.StarFilled,
        contentDescription = label,
        tint = GitNoteGold,
        modifier = modifier.size(15.dp),
      )
    }
    else -> Unit
  }
}

/** “有更新”红点 + 文案（新提交或 README 变化由仓库派生 hasUpdate 统一表达）。 */
@Composable
private fun UpdateBadge() {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(6.dp).clip(CircleShape).background(GitNoteRed))
    Spacer(Modifier.width(3.dp))
    Text(
      text = stringResource(R.string.library_update_badge),
      color = GitNoteRed,
      fontSize = 11.sp,
      lineHeight = 15.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
    )
  }
}

/** 紧凑的“AI 速览”紫色胶囊；窄屏下也能放进右侧操作列。 */
@Composable
private fun AiBriefButton(onClick: () -> Unit, onClickLabel: String) {
  Row(
    modifier =
      Modifier
        .heightIn(min = 28.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(GitNoteIndigoSoft)
        .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
        .semantics { contentDescription = onClickLabel }
        .padding(horizontal = 3.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = GitNoteIcons.Ai,
      contentDescription = null,
      tint = GitNoteIndigoDeep,
      modifier = Modifier.size(11.dp),
    )
    Spacer(Modifier.width(1.dp))
    Text(
      text = stringResource(R.string.library_ai_brief),
      color = GitNoteIndigoDeep,
      fontSize = 10.sp,
      lineHeight = 14.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
  }
}
