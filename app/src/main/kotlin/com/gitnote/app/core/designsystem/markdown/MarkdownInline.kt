package com.gitnote.app.core.designsystem.markdown

import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.gitnote.app.core.designsystem.theme.GitNoteCodeText
import com.gitnote.app.core.designsystem.theme.GitNoteInlineCodeBackground
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.HardLineBreak
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak

/** Markdown 渲染上下文：链接打开回调与可选的外部 ImageLoader。 */
internal class MarkdownRenderContext(
  val openLink: (String) -> Unit,
  val imageLoader: ImageLoader?,
)

/** 行内图片占位描述，对应 `AnnotatedString` 的 inlineContent id。 */
internal data class MarkdownInlineImageSpec(
  val id: String,
  val url: String,
  val alt: String,
  val compact: Boolean,
  val linkUrl: String?,
)

/** 行内 AST 的构建结果：带链接注解的文本 + 需要 Compose 承载的行内图片。 */
internal data class MarkdownInlineResult(
  val text: AnnotatedString,
  val images: List<MarkdownInlineImageSpec>,
)

/**
 * 把 CommonMark 行内 AST 投影为 [AnnotatedString]：
 * 强调/粗体/删除线/行内代码/链接/HTML 纯文本/图片占位。
 * 所有链接先经过 [MarkdownUrlPolicy.sanitize]，无效链接仅保留文字。
 */
internal object MarkdownInlineBuilder {
  private const val MAX_DEPTH = 32

  private val linkStyle =
    SpanStyle(
      color = GitNoteRed,
      fontWeight = FontWeight.Medium,
      textDecoration = TextDecoration.Underline,
    )

  private val codeStyle =
    SpanStyle(
      fontFamily = FontFamily.Monospace,
      fontSize = 12.5.sp,
      background = GitNoteInlineCodeBackground,
      color = GitNoteCodeText,
    )

  fun build(
    parent: Node?,
    context: MarkdownRenderContext,
    baseStyle: SpanStyle = SpanStyle(),
    allowInlineImages: Boolean = false,
  ): MarkdownInlineResult {
    val images = mutableListOf<MarkdownInlineImageSpec>()
    val builder = AnnotatedString.Builder()
    builder.pushStyle(baseStyle)
    appendChildren(
      parent = parent,
      context = context,
      out = builder,
      images = images,
      allowInlineImages = allowInlineImages,
      enclosingLink = null,
      depth = 0,
    )
    builder.pop()
    return MarkdownInlineResult(builder.toAnnotatedString(), images)
  }

  private fun appendChildren(
    parent: Node?,
    context: MarkdownRenderContext,
    out: AnnotatedString.Builder,
    images: MutableList<MarkdownInlineImageSpec>,
    allowInlineImages: Boolean,
    enclosingLink: String?,
    depth: Int,
  ) {
    if (depth > MAX_DEPTH) {
      val literal = MarkdownText.plainText(parent)
      if (literal.isNotEmpty()) out.append(literal)
      return
    }
    var child = parent?.firstChild
    while (child != null) {
      when (child) {
        is Text -> out.append(child.literal)
        is SoftLineBreak -> out.append(' ')
        is HardLineBreak -> out.append('\n')
        is Emphasis -> {
          out.pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
          appendChildren(child, context, out, images, allowInlineImages, enclosingLink, depth + 1)
          out.pop()
        }
        is StrongEmphasis -> {
          out.pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
          appendChildren(child, context, out, images, allowInlineImages, enclosingLink, depth + 1)
          out.pop()
        }
        is Strikethrough -> {
          out.pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
          appendChildren(child, context, out, images, allowInlineImages, enclosingLink, depth + 1)
          out.pop()
        }
        is Code -> {
          out.pushStyle(codeStyle)
          out.append(child.literal)
          out.pop()
        }
        is Link -> {
          val safe = MarkdownUrlPolicy.sanitize(child.destination)
          if (safe != null) {
            val listener = LinkInteractionListener { context.openLink(safe) }
            out.pushStyle(linkStyle)
            out.withLink(
              LinkAnnotation.Url(
                url = safe,
                styles = TextLinkStyles(style = linkStyle),
                linkInteractionListener = listener,
              ),
            ) {
              appendChildren(
                parent = child,
                context = context,
                out = out,
                images = images,
                allowInlineImages = allowInlineImages,
                enclosingLink = safe,
                depth = depth + 1,
              )
            }
            out.pop()
          } else {
            appendChildren(child, context, out, images, allowInlineImages, null, depth + 1)
          }
        }
        is Image -> {
          val alt = MarkdownText.altText(child)
          val httpsUrl = MarkdownUrlPolicy.sanitizeHttps(child.destination)
          if (allowInlineImages && httpsUrl != null) {
            val id = "gn-md-img-${images.size}"
            images +=
              MarkdownInlineImageSpec(
                id = id,
                url = httpsUrl,
                alt = alt,
                compact = MarkdownText.isBadgeLikeImage(httpsUrl, alt),
                linkUrl = enclosingLink?.let(MarkdownUrlPolicy::sanitize),
              )
            if (alt.isBlank()) {
              out.appendInlineContent(id)
            } else {
              out.appendInlineContent(id, alternateText = alt)
            }
          } else {
            // 非 https 图片不加载，退化为 alt 纯文本。
            val fallback = alt.ifBlank { child.destination.orEmpty() }
            if (fallback.isNotBlank()) out.append(fallback)
          }
        }
        is HtmlInline -> out.append(child.literal)
        is HtmlBlock -> out.append(child.literal)
        is ThematicBreak -> Unit
        else ->
          appendChildren(child, context, out, images, allowInlineImages, enclosingLink, depth + 1)
      }
      child = child.next
    }
  }
}
