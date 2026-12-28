package com.gitnote.app.core.designsystem.markdown

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.SubcomposeAsyncImage
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteBody
import com.gitnote.app.core.designsystem.theme.GitNoteCodeBackground
import com.gitnote.app.core.designsystem.theme.GitNoteCodeBorder
import com.gitnote.app.core.designsystem.theme.GitNoteCodeText
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSubtle
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.designsystem.theme.GitNoteTextStyles
import kotlinx.coroutines.delay
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Document
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.ThematicBreak

private const val MAX_BLOCK_DEPTH = 32

/**
 * 安全、原生的 Markdown 渲染器（CommonMark 0.33 + GFM tables / strikethrough）。
 *
 * 特性：
 * - 直接渲染 AST 为 Compose 组件，不使用 WebView，不解析或执行原始 HTML/脚本。
 *   README 中常见的 HTML 会先经纯 Kotlin 的 [MarkdownHtmlPreprocessor] 规范化为等价
 *   Markdown（段落/容器、h1-h6、a、img、br、b/strong、i/em、del/s/strike、code/kbd、pre、
 *   details/summary、ul/ol/li、blockquote、hr、table/tr/td/th、sub/sup/span 等），
 *   script/style/svg/iframe/object/embed 等整段丢弃，HTML 注释丢弃，命名与数字实体解码；
 *   围栏代码块与行内代码保持原样，`<https://...>` / `<email>` 自动链接不受影响。
 *   未处理的畸形 HTML 片段仍只作为纯文本显示，绝不执行。
 * - 标题 1-6 级、段落、强调/粗体/删除线、行内代码、围栏/缩进代码块（等宽、横向滚动、
 *   浅灰底、复制按钮）、引用（左侧珊瑚竖线）、有序/无序嵌套列表、链接、图片、
 *   分隔线、GFM 表格（横向滚动）。
 * - 链接仅允许 http/https/mailto/tel；无效/相对链接按纯文本显示。校验通过后默认交给
 *   `LocalUriHandler.openUri`，若提供 [onLinkClick] 则回调优先。异常会被捕获，不会崩溃。
 * - 图片只加载解析后的 https 地址（Coil `SubcomposeAsyncImage`），失败/非 https 显示 alt 文案；
 *   徽章类图片按小尺寸展示，普通图片按全宽、最大 320dp 高展示。
 * - [baseUrl] 用于把 Markdown 图片与 HTML `<img>` 的相对地址解析为图片 CDN 的 https 地址；
 *   为 null 时保持原行为（仅已是 `https://` 的图片可加载，相对地址回退 alt）。
 * - 预处理与解析结果通过 `remember(markdown)` 缓存，长 README 只处理一次；布局为普通
 *   Column（非 LazyColumn），可嵌入任何滚动容器。
 * - 解析异常时降级为纯文本 [Text]，不崩溃。
 *
 * 本组件不添加水平内边距；请在调用处传入 `modifier = Modifier.padding(horizontal = 18.dp)`。
 *
 * @param markdown 原始 Markdown 文本（来自仓库 README 等不可信来源），可混合 HTML。
 * @param modifier 作用于最外层 Column（或降级文本）。
 * @param onLinkClick 自定义安全链接点击回调；为 null 时使用系统 UriHandler。
 * @param imageLoader 可选的外部 ImageLoader；为 null 时使用 Coil 单例，绝不在此新建。
 * @param baseUrl 图片 CDN 根地址（通常由 ReadmeMedia.imageBaseUrl 生成，如
 *   `https://cdn.jsdelivr.net/gh/o/r@main/`），用于解析图片相对地址；为 null 时保持原有行为。
 */
@Composable
fun MarkdownView(
  markdown: String,
  modifier: Modifier = Modifier,
  onLinkClick: ((String) -> Unit)? = null,
  imageLoader: ImageLoader? = null,
  baseUrl: String? = null,
) {
  val prepared = remember(markdown) { MarkdownHtmlPreprocessor.toMarkdown(markdown) }
  val root = remember(prepared) { GitNoteMarkdownParser.parseOrNull(prepared) }
  val normalizedBaseUrl = baseUrl?.trim()?.takeIf { it.isNotEmpty() }
  val uriHandler = LocalUriHandler.current
  val latestOnLinkClick = rememberUpdatedState(onLinkClick)
  val openLink: (String) -> Unit =
    remember(uriHandler) {
      { rawUrl ->
        val safe = MarkdownUrlPolicy.sanitize(rawUrl)
        if (safe != null) {
          val callback = latestOnLinkClick.value
          if (callback != null) {
            callback(safe)
          } else {
            runCatching { uriHandler.openUri(safe) }
          }
        }
      }
    }
  if (root == null) {
    Text(
      text = markdown,
      style = GitNoteTextStyles.MarkdownBody,
      modifier = modifier,
    )
    return
  }
  val renderContext =
    remember(openLink, imageLoader, normalizedBaseUrl) {
      MarkdownRenderContext(openLink, imageLoader, normalizedBaseUrl)
    }
  Column(modifier = modifier.fillMaxWidth()) {
    MarkdownBlocks(
      parent = root,
      context = renderContext,
      depth = 0,
      compact = false,
    )
  }
}

@Composable
private fun MarkdownBlocks(
  parent: Node?,
  context: MarkdownRenderContext,
  depth: Int,
  compact: Boolean,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxWidth()) {
    var child = parent?.firstChild
    while (child != null) {
      key(child) {
        MarkdownBlock(node = child, context = context, depth = depth, compact = compact)
      }
      child = child.next
    }
  }
}

@Composable
private fun MarkdownBlock(
  node: Node,
  context: MarkdownRenderContext,
  depth: Int,
  compact: Boolean,
) {
  if (depth > MAX_BLOCK_DEPTH) {
    val text = remember(node) { MarkdownText.plainText(node).trim() }
    if (text.isNotEmpty()) {
      Text(
        text = text,
        style = GitNoteTextStyles.MarkdownBody,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
      )
    }
    return
  }
  when (node) {
    is Document -> MarkdownBlocks(node, context, depth + 1, compact)
    is Heading -> MarkdownHeading(node, context)
    is Paragraph -> MarkdownParagraph(node, context, compact)
    is FencedCodeBlock -> MarkdownCodeBlock(node.literal, node.info, compact)
    is IndentedCodeBlock -> MarkdownCodeBlock(node.literal, null, compact)
    is BlockQuote -> MarkdownBlockQuote(node, context, depth, compact)
    is BulletList -> MarkdownList(node, context, depth, compact)
    is OrderedList -> MarkdownList(node, context, depth, compact)
    is ThematicBreak ->
      HorizontalDivider(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp),
        color = GitNoteLine,
        thickness = 1.dp,
      )
    is HtmlBlock -> MarkdownHtmlBlock(node, compact)
    is TableBlock -> MarkdownTable(node, context, compact)
    is ListItem -> MarkdownBlocks(node, context, depth + 1, compact = true)
    else -> MarkdownBlocks(node, context, depth + 1, compact)
  }
}

@Composable
private fun MarkdownHeading(node: Heading, context: MarkdownRenderContext) {
  val inline = remember(node, context) {
    MarkdownInlineBuilder.build(node, context, allowInlineImages = false)
  }
  Text(
    text = inline.text,
    style = headingStyle(node.level),
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(
          top = if (node.level <= 2) 8.dp else 4.dp,
          bottom = if (node.level <= 2) 10.dp else 8.dp,
        ),
  )
}

private fun headingStyle(level: Int): TextStyle =
  when (level) {
    1 ->
      TextStyle(
        color = GitNoteInk,
        fontSize = 25.sp,
        lineHeight = 33.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.65).sp,
      )
    2 ->
      TextStyle(
        color = GitNoteInk,
        fontSize = 21.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.45).sp,
      )
    3 ->
      TextStyle(
        color = GitNoteInk,
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp,
      )
    4 ->
      TextStyle(
        color = GitNoteInk,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
      )
    5 ->
      TextStyle(
        color = GitNoteSubtle,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
      )
    else ->
      TextStyle(
        color = GitNoteMuted,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp,
      )
  }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarkdownParagraph(
  node: Paragraph,
  context: MarkdownRenderContext,
  compact: Boolean,
) {
  val bottom = if (compact) 4.dp else 12.dp
  val refs = remember(node) { MarkdownText.inlineImageItems(node) }
  if (refs != null) {
    val single = refs.singleOrNull()
    when {
      single != null &&
        !MarkdownText.isBadgeLikeImage(context.resolveImageUrl(single.url), single.alt) -> {
        MarkdownBlockImage(ref = single, context = context, modifier = Modifier.padding(bottom = bottom))
      }
      refs.all { MarkdownText.isBadgeLikeImage(context.resolveImageUrl(it.url), it.alt) } -> {
        FlowRow(
          modifier = Modifier.fillMaxWidth().padding(bottom = bottom),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          refs.forEach { ref ->
            key(ref) { MarkdownLinkedImage(ref = ref, context = context, badge = true) }
          }
        }
      }
      else -> {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = bottom)) {
          refs.forEach { ref ->
            key(ref) {
              if (MarkdownText.isBadgeLikeImage(context.resolveImageUrl(ref.url), ref.alt)) {
                FlowRow(
                  modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  MarkdownLinkedImage(ref = ref, context = context, badge = true)
                }
              } else {
                MarkdownBlockImage(
                  ref = ref,
                  context = context,
                  modifier = Modifier.padding(bottom = 6.dp),
                )
              }
            }
          }
        }
      }
    }
    return
  }
  val inline = remember(node, context) {
    MarkdownInlineBuilder.build(node, context, allowInlineImages = true)
  }
  val inlineContent = rememberInlineContent(inline, context)
  Text(
    text = inline.text,
    inlineContent = inlineContent,
    style = GitNoteTextStyles.MarkdownBody,
    modifier = Modifier.fillMaxWidth().padding(bottom = bottom),
  )
}

@Composable
private fun MarkdownBlockQuote(
  node: BlockQuote,
  context: MarkdownRenderContext,
  depth: Int,
  compact: Boolean,
) {
  val barColor = GitNoteRed.copy(alpha = 0.65f)
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(bottom = if (compact) 6.dp else 12.dp)
        .drawBehind {
          val barWidth = 3.dp.toPx()
          drawRoundRect(
            color = barColor,
            topLeft = Offset.Zero,
            size = Size(barWidth, size.height),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
          )
        }
        .padding(start = 14.dp),
  ) {
    // 代码块与引用里的段落不留过多空隙；首尾各保留少量呼吸感。
    Spacer(Modifier.height(2.dp))
    MarkdownBlocks(node, context, depth + 1, compact = true)
  }
}

@Composable
private fun MarkdownHtmlBlock(node: HtmlBlock, compact: Boolean) {
  val literal = remember(node) { node.literal.trim() }
  if (literal.isNotEmpty()) {
    Text(
      text = literal,
      style =
        GitNoteTextStyles.MarkdownCode.copy(
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 18.sp,
        ),
      modifier = Modifier.fillMaxWidth().padding(bottom = if (compact) 4.dp else 10.dp),
    )
  }
}

@Composable
private fun MarkdownCodeBlock(
  code: String,
  info: String?,
  compact: Boolean,
) {
  val language = remember(info) { info?.trim()?.substringBefore(' ')?.take(24).orEmpty() }
  val normalized = remember(code) { code.trimEnd('\n') }
  val clipboardContext = LocalContext.current
  var copied by remember(normalized) { mutableStateOf(false) }
  val copyLabel = stringResource(R.string.gn_md_copy_code)
  val copiedLabel = stringResource(R.string.gn_md_copied)
  LaunchedEffect(copied) {
    if (copied) {
      delay(1600)
      copied = false
    }
  }
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(bottom = if (compact) 6.dp else 12.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(GitNoteCodeBackground)
        .border(1.dp, GitNoteCodeBorder, RoundedCornerShape(12.dp)),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = language,
        style = GitNoteTextStyles.MarkdownCode.copy(color = GitNoteMuted, fontSize = 11.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Row(
        modifier =
          Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClickLabel = copyLabel) {
              copyToClipboard(clipboardContext, normalized)
              copied = true
            }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = if (copied) GitNoteIcons.Check else GitNoteIcons.Copy,
          contentDescription = null,
          tint = if (copied) GitNoteRed else GitNoteMuted,
          modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
          text = if (copied) copiedLabel else copyLabel,
          color = if (copied) GitNoteRed else GitNoteMuted,
          fontSize = 11.sp,
          lineHeight = 15.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
        )
      }
    }
    SelectionContainer {
      Text(
        text = normalized,
        style = GitNoteTextStyles.MarkdownCode,
        softWrap = false,
        modifier =
          Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 11.dp),
      )
    }
  }
}

private fun copyToClipboard(context: Context, text: String) {
  val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
  runCatching { manager.setPrimaryClip(ClipData.newPlainText("GitNote", text)) }
}

@Composable
private fun MarkdownList(
  node: ListBlock,
  context: MarkdownRenderContext,
  depth: Int,
  compact: Boolean,
) {
  val orderedNode = node as? OrderedList
  val ordered = orderedNode != null
  val start = orderedNode?.markerStartNumber ?: 1
  val delimiter = orderedNode?.markerDelimiter?.takeIf { it.isNotBlank() } ?: "."
  Column(
    modifier = Modifier.fillMaxWidth().padding(bottom = if (compact) 4.dp else 10.dp),
  ) {
    var item = node.firstChild
    var index = 0
    while (item != null) {
      if (item is ListItem) {
        key(item) {
          MarkdownListItem(
            item = item,
            marker = if (ordered) "${start + index}$delimiter" else "•",
            context = context,
            depth = depth,
          )
        }
        index++
      }
      item = item.next
    }
  }
}

@Composable
private fun MarkdownListItem(
  item: ListItem,
  marker: String,
  context: MarkdownRenderContext,
  depth: Int,
) {
  Row(modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
    Text(
      text = marker,
      style =
        GitNoteTextStyles.MarkdownBody.copy(
          fontWeight = FontWeight.SemiBold,
          color = if (marker == "•") GitNoteRed else GitNoteInk,
        ),
      maxLines = 1,
      softWrap = false,
      modifier = Modifier.widthIn(min = 22.dp).padding(end = 4.dp),
    )
    Column(modifier = Modifier.weight(1f)) {
      MarkdownBlocks(item, context, depth + 1, compact = true)
    }
  }
}

// ---- 图片 ----

private enum class MarkdownImageVariant { BLOCK, BADGE, INLINE }

@Composable
private fun MarkdownLinkedImage(
  ref: MarkdownImageRef,
  context: MarkdownRenderContext,
  badge: Boolean,
) {
  val link = MarkdownUrlPolicy.sanitize(ref.linkUrl)
  val openLabel = stringResource(R.string.gn_action_open)
  val baseModifier =
    if (link != null) {
      Modifier
        .clip(RoundedCornerShape(if (badge) 4.dp else 8.dp))
        .clickable(role = Role.Button, onClickLabel = openLabel) { context.openLink(link) }
    } else {
      Modifier
    }
  val httpsUrl = context.resolveImageUrl(ref.url)
  Box(modifier = baseModifier) {
    if (httpsUrl == null) {
      MarkdownImageFallback(
        alt = ref.alt,
        compact = badge,
        large = !badge,
      )
    } else {
      MarkdownAsyncImage(
        url = httpsUrl,
        alt = ref.alt,
        imageLoader = context.imageLoader,
        variant = if (badge) MarkdownImageVariant.BADGE else MarkdownImageVariant.BLOCK,
        modifier = if (badge) Modifier else Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
private fun MarkdownBlockImage(
  ref: MarkdownImageRef,
  context: MarkdownRenderContext,
  modifier: Modifier = Modifier,
) {
  val link = MarkdownUrlPolicy.sanitize(ref.linkUrl)
  val openLabel = stringResource(R.string.gn_action_open)
  val containerModifier =
    if (link != null) {
      modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .clickable(role = Role.Button, onClickLabel = openLabel) { context.openLink(link) }
    } else {
      modifier.fillMaxWidth()
    }
  val httpsUrl = context.resolveImageUrl(ref.url)
  Box(modifier = containerModifier) {
    if (httpsUrl == null) {
      MarkdownImageFallback(alt = ref.alt, modifier = Modifier.fillMaxWidth(), large = true)
    } else {
      MarkdownAsyncImage(
        url = httpsUrl,
        alt = ref.alt,
        imageLoader = context.imageLoader,
        variant = MarkdownImageVariant.BLOCK,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
private fun MarkdownAsyncImage(
  url: String,
  alt: String,
  imageLoader: ImageLoader?,
  variant: MarkdownImageVariant,
  modifier: Modifier = Modifier,
) {
  val description = alt.ifBlank { null }
  val sizedModifier =
    when (variant) {
      MarkdownImageVariant.BLOCK -> modifier.fillMaxWidth().heightIn(min = 96.dp, max = 320.dp)
      MarkdownImageVariant.BADGE -> modifier.heightIn(min = 20.dp, max = 26.dp).widthIn(max = 220.dp)
      MarkdownImageVariant.INLINE -> modifier.fillMaxSize()
    }
  val loadingSlot: @Composable () -> Unit = { MarkdownImageLoading(variant) }
  val errorSlot: @Composable () -> Unit = {
    MarkdownImageFallback(
      alt = alt,
      compact = variant != MarkdownImageVariant.BLOCK,
    )
  }
  if (imageLoader != null) {
    SubcomposeAsyncImage(
      model = url,
      contentDescription = description,
      imageLoader = imageLoader,
      modifier = sizedModifier,
      contentScale = ContentScale.Fit,
      loading = { loadingSlot() },
      error = { errorSlot() },
    )
  } else {
    SubcomposeAsyncImage(
      model = url,
      contentDescription = description,
      modifier = sizedModifier,
      contentScale = ContentScale.Fit,
      loading = { loadingSlot() },
      error = { errorSlot() },
    )
  }
}

@Composable
private fun MarkdownImageLoading(variant: MarkdownImageVariant) {
  val modifier =
    when (variant) {
      MarkdownImageVariant.BLOCK -> Modifier.fillMaxWidth().height(140.dp)
      MarkdownImageVariant.BADGE -> Modifier.width(88.dp).height(24.dp)
      MarkdownImageVariant.INLINE -> Modifier.fillMaxSize()
    }
  val shape = RoundedCornerShape(if (variant == MarkdownImageVariant.BLOCK) 12.dp else 4.dp)
  Box(
    modifier = modifier.clip(shape).background(GitNoteSoft),
    contentAlignment = Alignment.Center,
  ) {
    if (variant == MarkdownImageVariant.BLOCK) {
      Text(
        text = stringResource(R.string.gn_state_loading),
        color = GitNoteMuted,
        fontSize = 12.sp,
        lineHeight = 17.sp,
      )
    }
  }
}

@Composable
private fun MarkdownImageFallback(
  alt: String,
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  large: Boolean = false,
) {
  val label = alt.ifBlank { stringResource(R.string.gn_md_image_alt_fallback) }
  val shape = RoundedCornerShape(if (compact) 6.dp else 10.dp)
  Box(
    modifier =
      modifier
        .then(if (compact) Modifier else Modifier.fillMaxWidth())
        .then(if (large) Modifier.heightIn(min = 48.dp) else Modifier)
        .clip(shape)
        .background(GitNoteSoft)
        .border(1.dp, GitNoteLine, shape)
        .padding(
          horizontal = if (compact) 6.dp else 12.dp,
          vertical = if (compact) 2.dp else 10.dp,
        ),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      color = GitNoteMuted,
      fontSize = if (compact) 10.5.sp else 12.sp,
      lineHeight = if (compact) 14.sp else 18.sp,
      maxLines = if (compact) 1 else 3,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun rememberInlineContent(
  result: MarkdownInlineResult,
  context: MarkdownRenderContext,
): Map<String, InlineTextContent> {
  if (result.images.isEmpty()) return emptyMap()
  return remember(result, context) {
    result.images.associate { image ->
      image.id to
        InlineTextContent(
          placeholder =
            Placeholder(
              width = if (image.compact) 86.sp else 200.sp,
              height = if (image.compact) 22.sp else 112.sp,
              placeholderVerticalAlign = PlaceholderVerticalAlign.Center,
            ),
        ) {
          MarkdownInlineImage(image = image, context = context)
        }
    }
  }
}

@Composable
private fun MarkdownInlineImage(
  image: MarkdownInlineImageSpec,
  context: MarkdownRenderContext,
) {
  val link = MarkdownUrlPolicy.sanitize(image.linkUrl)
  val openLabel = stringResource(R.string.gn_action_open)
  val base =
    if (link != null) {
      Modifier
        .fillMaxSize()
        .clip(RoundedCornerShape(4.dp))
        .clickable(role = Role.Button, onClickLabel = openLabel) { context.openLink(link) }
    } else {
      Modifier.fillMaxSize()
    }
  Box(modifier = base) {
    MarkdownAsyncImage(
      url = image.url,
      alt = image.alt,
      imageLoader = context.imageLoader,
      variant = MarkdownImageVariant.INLINE,
      modifier = Modifier.fillMaxSize(),
    )
  }
}

// ---- GFM 表格 ----

private class MarkdownTableRowData(
  val cells: List<TableCell>,
  val header: Boolean,
)

private class MarkdownTableData(
  val rows: List<MarkdownTableRowData>,
  val columnWidths: List<Dp>,
)

@Composable
private fun MarkdownTable(
  node: TableBlock,
  context: MarkdownRenderContext,
  compact: Boolean,
) {
  val table = remember(node) { collectTable(node) }
  if (table.rows.isEmpty()) return
  val totalWidth = table.columnWidths.fold(0.dp) { acc, width -> acc + width }
  Box(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(bottom = if (compact) 6.dp else 12.dp)
        .clip(RoundedCornerShape(10.dp))
        .border(1.dp, GitNoteLine, RoundedCornerShape(10.dp))
        .background(GitNoteSurface),
  ) {
    Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
      Column(modifier = Modifier.width(totalWidth)) {
        table.rows.forEachIndexed { index, row ->
          MarkdownTableRowView(row = row, widths = table.columnWidths, context = context, depth = 0)
          if (index < table.rows.lastIndex) {
            HorizontalDivider(color = GitNoteLine, thickness = 1.dp)
          }
        }
      }
    }
  }
}

@Composable
private fun MarkdownTableRowView(
  row: MarkdownTableRowData,
  widths: List<Dp>,
  context: MarkdownRenderContext,
  depth: Int,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .background(if (row.header) GitNoteSoft else GitNoteSurface),
  ) {
    widths.forEachIndexed { column, width ->
      val cell = row.cells.getOrNull(column)
      Box(
        modifier = Modifier.width(width).padding(horizontal = 10.dp, vertical = 8.dp),
      ) {
        if (cell != null) {
          val inline = remember(cell, context, row.header) {
            MarkdownInlineBuilder.build(
              parent = cell,
              context = context,
              baseStyle =
                if (row.header) {
                  SpanStyle(fontWeight = FontWeight.SemiBold, color = GitNoteInk)
                } else {
                  SpanStyle(color = GitNoteBody)
                },
              allowInlineImages = false,
            )
          }
          Text(
            text = inline.text,
            style =
              GitNoteTextStyles.MarkdownBody.copy(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = if (row.header) GitNoteInk else GitNoteBody,
                fontWeight = if (row.header) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = cell.textAlign(),
              ),
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }
  }
}

private fun TableCell.textAlign(): TextAlign =
  when (alignment) {
    TableCell.Alignment.CENTER -> TextAlign.Center
    TableCell.Alignment.RIGHT -> TextAlign.End
    else -> TextAlign.Start
  }

private fun collectTable(table: TableBlock): MarkdownTableData {
  val rows = mutableListOf<MarkdownTableRowData>()
  var section = table.firstChild
  while (section != null) {
    if (section is TableHead || section is TableBody) {
      val isHead = section is TableHead
      var rowNode = section.firstChild
      while (rowNode != null) {
        if (rowNode is TableRow) {
          val cells = mutableListOf<TableCell>()
          val headerCell = mutableListOf<Boolean>()
          var cellNode = rowNode.firstChild
          while (cellNode != null) {
            if (cellNode is TableCell) {
              cells += cellNode
              headerCell += cellNode.isHeader
            }
            cellNode = cellNode.next
          }
          rows +=
            MarkdownTableRowData(
              cells = cells,
              header = isHead || headerCell.any { it },
            )
        }
        rowNode = rowNode.next
      }
    }
    section = section.next
  }
  val columns = rows.maxOfOrNull { it.cells.size } ?: 0
  if (rows.isEmpty() || columns == 0) return MarkdownTableData(emptyList(), emptyList())
  val widths =
    List(columns) { column ->
      val maxUnits = rows.maxOf { row -> displayUnits(MarkdownText.plainText(row.cells.getOrNull(column))) }
      (maxUnits * 8.2f + 24f).coerceIn(84f, 240f).dp
    }
  return MarkdownTableData(rows, widths)
}

/** 以“半角=1、CJK/全角=2”估算文本宽度，用于给表格列分配稳定的初始宽度。 */
private fun displayUnits(text: String): Int {
  val trimmed = text.trim()
  if (trimmed.isEmpty()) return 0
  var units = 0
  var index = 0
  while (index < trimmed.length) {
    val codePoint = trimmed.codePointAt(index)
    units += if (codePoint > 0x2E7F) 2 else 1
    index += Character.charCount(codePoint)
  }
  return units
}
