package com.gitnote.app.core.designsystem.markdown

import java.util.Locale
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text
import org.commonmark.parser.Parser

/**
 * CommonMark 0.33 AST 解析器（启用 GFM tables 与 strikethrough）。
 * 只解析为 AST，不渲染 HTML、不执行任何脚本或指令。线程安全，AST 可复用。
 */
object GitNoteMarkdownParser {
  private val parser: Parser by lazy {
    Parser.builder()
      .extensions(listOf(TablesExtension.create(), StrikethroughExtension.create()))
      .build()
  }

  /** 解析失败（异常）时返回 null，由调用方降级为纯文本。 */
  fun parseOrNull(markdown: String): Node? =
    try {
      parser.parse(markdown)
    } catch (_: Exception) {
      null
    }

  /** 解析 Markdown；异常时向上抛出，仅建议在需要显式错误处理的场景使用。 */
  fun parse(markdown: String): Node = parser.parse(markdown)
}

/** 段落中的图片引用；[linkUrl] 非空表示图片被链接包裹。 */
internal data class MarkdownImageRef(
  val url: String?,
  val alt: String,
  val linkUrl: String?,
)

/**
 * 纯 JVM 的 AST 文本投影/图片识别工具（不依赖 Compose，便于单测）。
 */
internal object MarkdownText {
  /**
   * 纯文本投影：Text/Code 取字面量，图片取 alt，换行折叠为空格/换行，
   * HTML 保留原始字面量（仅作为文本，绝不解释为标签）。
   */
  fun plainText(node: Node?): String {
    val out = StringBuilder()
    appendPlain(node, out)
    return out.toString()
  }

  private fun appendPlain(node: Node?, out: StringBuilder) {
    var child = node?.firstChild
    while (child != null) {
      when (child) {
        is Text -> out.append(child.literal)
        is Code -> out.append(child.literal)
        is FencedCodeBlock -> out.append(child.literal)
        is IndentedCodeBlock -> out.append(child.literal)
        is HtmlBlock -> out.append(child.literal)
        is HtmlInline -> out.append(child.literal)
        is SoftLineBreak -> out.append(' ')
        is HardLineBreak -> out.append('\n')
        else -> appendPlain(child, out)
      }
      child = child.next
    }
  }

  /** 图片的 alt 文案（CommonMark 中为 Image 的子内联节点）。 */
  fun altText(image: Image): String = plainText(image)

  /**
   * 若段落只包含图片（可被链接包裹）与空白/换行，返回按顺序排列的图片列表；
   * 段落里混有文字或其他内联元素时返回 null。
   */
  fun inlineImageItems(paragraph: Node): List<MarkdownImageRef>? {
    val items = mutableListOf<MarkdownImageRef>()
    var child = paragraph.firstChild
    while (child != null) {
      when (child) {
        is Image -> items += MarkdownImageRef(child.destination, altText(child), null)
        is Link -> {
          val linked = collectLinkedImages(child) ?: return null
          items += linked
        }
        is Text -> if (child.literal.isNotBlank()) return null
        is SoftLineBreak, is HardLineBreak -> Unit
        else -> return null
      }
      child = child.next
    }
    return items.takeIf { it.isNotEmpty() }
  }

  private fun collectLinkedImages(link: Link): List<MarkdownImageRef>? {
    val items = mutableListOf<MarkdownImageRef>()
    val destination = link.destination
    var child = link.firstChild
    while (child != null) {
      when (child) {
        is Image -> items += MarkdownImageRef(child.destination, altText(child), destination)
        is Text -> if (child.literal.isNotBlank()) return null
        is SoftLineBreak, is HardLineBreak -> Unit
        else -> return null
      }
      child = child.next
    }
    return items.takeIf { it.isNotEmpty() }
  }

  /**
   * 常见徽章（shields.io、badgen、codecov 等）启发式识别：
   * 徽章按小尺寸行内展示，普通截图按全宽块级展示。
   */
  fun isBadgeLikeImage(url: String?, alt: String): Boolean {
    val lower = url?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (lower.isEmpty()) return false
    val badgeHosts =
      listOf(
        "img.shields.io",
        "shields.io",
        "badgen.net",
        "badge.fury.io",
        "codecov.io",
        "coveralls.io",
        "api.codacy.com",
        "travis-ci.org",
        "travis-ci.com",
        "circleci.com",
        "api.netlify.com",
        "sonarcloud.io",
        "github.com",
      )
    if (badgeHosts.any { host -> lower.contains("://$host/") || lower.startsWith("https://$host") || lower.startsWith("http://$host") }) {
      // github.com 有很多普通图片；只把 badge/workflow 徽章视为徽章。
      if (!lower.contains("github.com/")) return true
      if (lower.contains("/badge") || lower.contains("/workflows/") || lower.contains("/actions/workflows/")) return true
    }
    if (lower.contains("badge.svg") || lower.contains("/badge/") || lower.contains("/badges/")) return true
    val altLower = alt.lowercase(Locale.ROOT)
    return lower.endsWith(".svg") &&
      listOf("badge", "license", "build", "version", "coverage", "download", "status").any { altLower.contains(it) }
  }
}
