package com.gitnote.app.debug

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 仅 debug 构建打包的演示目录，来源为 design/v2/prototype/app.js 的样例项目。 */
@Serializable
data class DemoCatalog(
  val source: String = "",
  val generatedAt: String = "",
  val authors: List<DemoAuthor> = emptyList(),
  val projects: List<DemoProject> = emptyList(),
  val languageColors: Map<String, String> = emptyMap(),
)

@Serializable
data class DemoAuthor(
  val key: String,
  val login: String,
  val displayName: String,
  val bio: String,
  val avatar: String,
)

@Serializable
data class DemoProject(
  val localId: Int,
  val name: String,
  val ownerLogin: String,
  val art: String,
  val language: String,
  val stars: Long,
  val hoursAgo: Double,
  val tags: List<String>,
  val caption: String,
  val descriptionEn: String,
  val descriptionZh: String,
  val readmeEn: String,
  val readmeZh: String,
  val requires: String,
  val caution: String,
  val command: String,
  val ranks: List<Long> = emptyList(),
) {
  /** 演示详情页使用的 README 文本（Markdown，不包含需要联网加载的图片）。 */
  fun readmeMarkdown(): String =
    buildString {
      appendLine("# $name")
      appendLine()
      appendLine(descriptionEn)
      appendLine()
      appendLine(descriptionZh)
      appendLine()
      appendLine(readmeEn)
      appendLine()
      appendLine(readmeZh)
      appendLine()
      appendLine("## 主要功能")
      appendLine()
      appendLine("- $readmeZh")
      appendLine("- 支持 ${tags.joinToString("、")} 场景")
      appendLine()
      appendLine("## 适合谁")
      appendLine()
      appendLine("想用更轻量的方式把开源项目变成日常工具的人。")
      appendLine()
      appendLine("## 运行方式 · $requires")
      appendLine()
      appendLine("```bash")
      appendLine(command)
      appendLine("```")
      appendLine()
      appendLine("## 使用前留意")
      appendLine()
      appendLine(caution)
    }
}

object DemoCatalogLoader {
  private val json = Json { ignoreUnknownKeys = true }

  fun load(context: Context): DemoCatalog =
    context.assets.open("demo_catalog.json").bufferedReader(Charsets.UTF_8).use { reader ->
      json.decodeFromString(DemoCatalog.serializer(), reader.readText())
    }
}
