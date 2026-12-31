package com.gitnote.app.core.update

import kotlinx.serialization.Serializable

@Serializable
data class UpdateManifest(
  val schema: Int = 1,
  val version: String,
  val tag: String = version,
  val title: String = "GitNote $version",
  val publishedAt: String? = null,
  val releaseUrl: String? = null,
  val notes: List<String> = emptyList(),
  val assets: List<UpdateAsset> = emptyList(),
)

@Serializable
data class UpdateAsset(
  val abi: String,
  val url: String,
  val sha256: String? = null,
)

sealed interface UpdateStatus {
  data object Disabled : UpdateStatus
  data object Idle : UpdateStatus
  data object Checking : UpdateStatus
  data class UpToDate(val manifest: UpdateManifest, val fromCache: Boolean) : UpdateStatus
  data class Available(val manifest: UpdateManifest, val fromCache: Boolean) : UpdateStatus
  data class Failed(val message: String, val cached: UpdateManifest? = null) : UpdateStatus
}
