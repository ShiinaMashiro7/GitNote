package com.gitnote.app.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.format.formatStars
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteAuthor
import com.gitnote.app.core.designsystem.theme.GitNoteGold
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMeta
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSubtle
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.designsystem.theme.GitNoteTranslucentChip
import com.gitnote.app.core.designsystem.theme.GitNoteTranslucentChipBorder
import com.gitnote.app.core.model.RepoCard

private val CardMetaStyle =
  TextStyle(color = GitNoteMeta, fontSize = 11.5.sp, lineHeight = 16.sp)

/**
 * V2 双列 feed 仓库卡片（约 290dp 高，封面固定 158dp）。
 *
 * 布局自上而下：
 * 1. 封面 [CoverArt]（158dp）+ 覆盖其上的“有更新”徽标、左下角“AI 速览”入口；
 * 2. 标题、2 行描述（`subtitle ?: repo.description ?: repo.fullName`）、Star 数（完整数字 + 本地分组）、语言色点；
 * 3. 底行：可点击 `@ownerLogin`、Star 同步/失败小指示、书签按钮（已收藏为珊瑚填充）。
 *
 * 点击区域彼此独立：封面、标题/描述、AI 入口、作者、书签分别消费点击，互不触发。
 * 卡片本身不包含收藏/导航逻辑，全部由回调驱动。封面和标题/描述区域支持长按回调；
 * 不再渲染任何常驻“更多（三点）”入口。
 *
 * @param subtitle 上游可传入中文用途/摘要，优先于 `repo.description` 展示。
 * @param onLongClick 长按封面或标题/描述时触发；发现页用它弹出“不感兴趣”操作框。
 *   作者、书签、AI 速览按钮仍保持各自点击行为，不触发长按回调。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RepoCardView(
  card: RepoCard,
  onClick: () -> Unit,
  onAuthorClick: () -> Unit,
  onBookmarkClick: () -> Unit,
  onAiClick: () -> Unit,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  onLongClick: (() -> Unit)? = null,
) {
  val repo = card.repo
  val displayName = repo.name.ifBlank { repo.fullName }
  val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
  val description =
    subtitle?.takeIf { it.isNotBlank() }
      ?: repo.description?.takeIf { it.isNotBlank() }
      ?: repo.fullName
  val translatedDescription =
    if (subtitle.isNullOrBlank()) {
      card.translatedDescription?.takeIf { it.isNotBlank() && it != description }
    } else {
      null
    }
  val openLabel = stringResource(R.string.gn_repo_open, displayName)
  val authorLabel = stringResource(R.string.gn_author_open, owner.ifBlank { displayName })
  val bookmarkLabel =
    stringResource(
      if (card.saved) R.string.gn_bookmark_remove else R.string.gn_bookmark_add,
      displayName,
    )
  val aiLabel = stringResource(R.string.gn_ai_brief_for, displayName)
  val aiText = stringResource(R.string.gn_ai_brief)
  val hasUpdateLabel = stringResource(R.string.gn_repo_has_update)
  val coverDescription =
    if (card.hasUpdate) stringResource(R.string.gn_repo_open_with_update, displayName) else openLabel
  val starPendingLabel = stringResource(R.string.gn_star_pending)
  val starFailedLabel = stringResource(R.string.gn_star_failed)

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(13.dp),
    color = GitNoteSurface,
    contentColor = GitNoteInk,
    shadowElevation = 1.dp,
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      // ---- 封面区 ----
      Box(modifier = Modifier.fillMaxWidth().height(158.dp)) {
        CoverArt(
          url = repo.coverUrl,
          title = displayName,
          modifier = Modifier.matchParentSize(),
          shape = RectangleShape,
        )
        // 封面点击区（不包含 AI 入口的点击范围）。
        Box(
          modifier =
            Modifier
              .matchParentSize()
              .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
              )
              .semantics { contentDescription = coverDescription },
        )
        if (card.hasUpdate || card.recommendationReason != null) {
          Column(
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            if (card.hasUpdate) {
              Row(
                modifier =
                  Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(GitNoteSurface.copy(alpha = 0.94f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clearAndSetSemantics {},
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(GitNoteRed))
                Spacer(Modifier.width(4.dp))
                Text(
                  text = hasUpdateLabel,
                  color = GitNoteRed,
                  fontSize = 10.5.sp,
                  lineHeight = 14.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                )
              }
            }
            card.recommendationReason?.let { reason -> RecommendationReasonBadge(reason) }
          }
        }
        // AI 速览小入口：封面左下角，半透明深色胶囊。
        Row(
          modifier =
            Modifier
              .align(Alignment.BottomStart)
              .padding(8.dp)
              .heightIn(min = 26.dp)
              .clip(RoundedCornerShape(20.dp))
              .background(GitNoteTranslucentChip)
              .border(1.dp, GitNoteTranslucentChipBorder, RoundedCornerShape(20.dp))
              .clickable(role = Role.Button, onClickLabel = aiLabel, onClick = onAiClick)
              .padding(start = 7.dp, end = 9.dp, top = 4.dp, bottom = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = GitNoteIcons.Ai,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(14.dp),
          )
          Spacer(Modifier.width(4.dp))
          Text(
            text = aiText,
            color = Color.White,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
          )
        }
      }

      // ---- 标题 / 描述 / meta ----
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .combinedClickable(
              role = Role.Button,
              onClick = onClick,
              onLongClick = onLongClick,
            )
            .padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 2.dp),
      ) {
        Text(
          text = displayName,
          color = GitNoteInk,
          fontSize = 16.sp,
          lineHeight = 20.sp,
          fontWeight = FontWeight.Bold,
          letterSpacing = (-0.4).sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = description,
          color = GitNoteSubtle,
          fontSize = 13.sp,
          lineHeight = 19.sp,
          fontWeight = FontWeight.Medium,
          minLines = 2,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (translatedDescription != null) {
          Spacer(Modifier.height(2.dp))
          Text(
            text = translatedDescription,
            color = GitNoteMuted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = if (card.starred) GitNoteIcons.StarFilled else GitNoteIcons.Star,
            contentDescription = null,
            tint = if (card.starred) GitNoteGold else GitNoteMeta,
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
            LanguageLabel(language = repo.language, style = CardMetaStyle)
          }
        }
      }

      // ---- 作者 / Star 状态 / 书签 ----
      Row(
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          modifier =
            Modifier
              .weight(1f)
              .heightIn(min = 42.dp)
              .clip(RoundedCornerShape(12.dp))
              .clickable(role = Role.Button, onClickLabel = authorLabel, onClick = onAuthorClick)
              .padding(horizontal = 4.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "@$owner",
            color = GitNoteAuthor,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (card.starPending) {
          CircularProgressIndicator(
            modifier = Modifier.size(11.dp).semantics { contentDescription = starPendingLabel },
            color = GitNoteMuted,
            strokeWidth = 1.5.dp,
          )
          Spacer(Modifier.width(5.dp))
        } else if (card.starFailed) {
          Box(
            modifier =
              Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(GitNoteRed)
                .semantics { contentDescription = starFailedLabel },
          )
          Spacer(Modifier.width(5.dp))
        }
        Box(
          modifier =
            Modifier
              .size(42.dp)
              .clip(CircleShape)
              .clickable(role = Role.Button, onClick = onBookmarkClick)
              .semantics { contentDescription = bookmarkLabel },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = if (card.saved) GitNoteIcons.SavedFilled else GitNoteIcons.Saved,
            contentDescription = null,
            tint = if (card.saved) GitNoteRed else Color(0xFF656772),
            modifier = Modifier.size(20.dp),
          )
        }
      }
    }
  }
}
