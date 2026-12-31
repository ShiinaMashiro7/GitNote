import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
}

val defaultAppVersionCode = 2
val defaultAppVersionName = "0.0.2"

val localProperties = Properties().apply {
  val file = rootProject.file("local.properties")
  if (file.exists()) file.inputStream().use { load(it) }
}

// Host builds may use local.properties or Gradle properties. CI/container builds
// inject the same values through environment variables; environment wins.
fun buildConfigValue(envName: String, propertyName: String): String =
  listOf(
    providers.environmentVariable(envName).orNull,
    localProperties.getProperty(propertyName),
    providers.gradleProperty(propertyName).orNull,
  ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()

val appVersionName =
  buildConfigValue("GITNOTE_VERSION_NAME", "gitnote.versionName").ifEmpty { defaultAppVersionName }
val appVersionCode =
  buildConfigValue("GITNOTE_VERSION_CODE", "gitnote.versionCode").let { raw ->
    if (raw.isEmpty()) {
      defaultAppVersionCode
    } else {
      raw.toIntOrNull()?.takeIf { it > 0 }
        ?: throw GradleException("GitNote: versionCode 必须是正整数：$raw")
    }
  }

val githubClientIdValue =
  buildConfigValue("GITNOTE_GITHUB_CLIENT_ID", "gitnote.githubClientId")
val githubClientId =
  githubClientIdValue
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

val updateManifestUrl =
  buildConfigValue("GITNOTE_UPDATE_MANIFEST_URL", "gitnote.updateManifestUrl")
    .ifEmpty { "https://raw.githubusercontent.com/ShiinaMashiro7/GitNote/main/update.json" }
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

val releaseStoreFile =
  buildConfigValue("GITNOTE_RELEASE_STORE_FILE", "gitnote.releaseStoreFile")
val releaseStorePassword =
  buildConfigValue("GITNOTE_RELEASE_STORE_PASSWORD", "gitnote.releaseStorePassword")
val releaseKeyAlias =
  buildConfigValue("GITNOTE_RELEASE_KEY_ALIAS", "gitnote.releaseKeyAlias")
val releaseKeyPassword =
  buildConfigValue("GITNOTE_RELEASE_KEY_PASSWORD", "gitnote.releaseKeyPassword")
val releaseSigningValues =
  listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
val hasReleaseSigning = releaseSigningValues.all { it.isNotEmpty() }

if (releaseSigningValues.any { it.isNotEmpty() } && !hasReleaseSigning) {
  throw GradleException(
    "GitNote: release 签名配置不完整。请填写全部四项 gitnote.release* 属性，或全部留空以使用本机 debug 密钥。"
  )
}
if (hasReleaseSigning && !rootProject.file(releaseStoreFile).isFile) {
  throw GradleException("GitNote: 找不到 release 密钥库：${rootProject.file(releaseStoreFile).absolutePath}")
}

android {
  namespace = "com.gitnote.app"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.gitnote.app"
    minSdk = 26
    targetSdk = 36
    versionCode = appVersionCode
    versionName = appVersionName
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    buildConfigField("String", "GITHUB_CLIENT_ID", "\"$githubClientId\"")
    buildConfigField("String", "UPDATE_MANIFEST_URL", "\"$updateManifestUrl\"")
  }

  signingConfigs {
    if (hasReleaseSigning) {
      create("release") {
        storeFile = rootProject.file(releaseStoreFile)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }

  buildTypes {
    debug {
      buildConfigField("boolean", "DEMO_SEED_AVAILABLE", "true")
    }
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      buildConfigField("boolean", "DEMO_SEED_AVAILABLE", "false")
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // A fresh clone has no release keystore. Fall back to the local debug
      // keystore so the release APK is still installable for self-built use;
      // official publishing must provide its own release signing configuration.
      signingConfig = if (hasReleaseSigning) {
        signingConfigs.getByName("release")
      } else {
        signingConfigs.getByName("debug")
      }
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    aidl = false
    buildConfig = true
    shaders = false
  }

  // Produce installable APKs per ABI plus one universal fallback APK.
  splits {
    abi {
      isEnable = true
      reset()
      include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
      isUniversalApk = true
    }
  }

  packaging {
    jniLibs {
      // Keep native libraries uncompressed and 16 KB page aligned in the APK.
      // Do not add `keepDebugSymbols` here: with AGP 9.1.1 it made 64-bit split/universal
      // APKs drop the AAR's libtranslate_jni.so during packaging, breaking ML Kit on arm64/x86_64.
      useLegacyPackaging = false
    }
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }

  sourceSets["androidTest"].assets.directories.add("$projectDir/schemas")

  sourceSets {
    getByName("test").kotlin.directories.add("src/sharedTest/kotlin")
    getByName("androidTest").kotlin.directories.add("src/sharedTest/kotlin")
  }
}

kotlin {
  // Build with JDK 21 while keeping the app's Java/Kotlin bytecode target at 17.
  jvmToolchain(21)
  compilerOptions {
    jvmTarget.set(JvmTarget.JVM_17)
  }
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)

  // Compose
  implementation(libs.androidx.compose.foundation)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  debugImplementation(libs.androidx.compose.ui.tooling)

  // Room / DataStore
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)
  implementation(libs.androidx.datastore.preferences)

  // Networking / serialization
  implementation(libs.okhttp)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.commonmark)
  implementation(libs.commonmark.ext.gfm.tables)
  implementation(libs.commonmark.ext.gfm.strikethrough)

  // On-device translation (ML Kit; models are downloaded on demand, not bundled)
  implementation(libs.mlkit.translate)

  // Images
  implementation(libs.coil.compose)
  implementation(libs.coil.network.okhttp)
  implementation(libs.coil.svg)

  // Local tests
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.okhttp.mockwebserver)
  testImplementation(libs.turbine)

  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  androidTestImplementation(libs.androidx.navigation.testing)
  androidTestImplementation(libs.androidx.room.testing)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)
  androidTestImplementation(libs.okhttp.mockwebserver)
}

fun buildSummaryText(buildType: String, signing: String): String {
  val loginStatus =
    if (githubClientIdValue.isNotEmpty()) {
      "已配置 Client ID"
    } else {
      "未配置 Client ID（应用内 GitHub 登录与 Star 不可用）"
    }
  return listOf(
    "[GitNote] 构建摘要",
    "  版本: $appVersionName ($appVersionCode)",
    "  类型: $buildType",
    "  签名: $signing",
    "  GitHub 登录: $loginStatus",
    "  本地配置模板: local.properties.example",
  ).joinToString("\n")
}

val printDebugBuildSummary = tasks.register("printDebugBuildSummary") {
  group = "help"
  description = "Prints the debug build configuration summary."
  val summary = buildSummaryText("debug", "debug 密钥")
  doLast {
    logger.lifecycle(summary)
  }
}

val printReleaseBuildSummary = tasks.register("printReleaseBuildSummary") {
  group = "help"
  description = "Prints the release build configuration summary."
  val signing =
    if (hasReleaseSigning) {
      "发布密钥库"
    } else {
      "本机 debug 密钥（产物可直接安装，仅用于本地使用，不是官方发布签名）"
    }
  val summary = buildSummaryText("release", signing)
  doLast {
    logger.lifecycle(summary)
  }
}

tasks.matching { it.name == "assembleDebug" }.configureEach {
  finalizedBy(printDebugBuildSummary)
}
tasks.matching { it.name == "assembleRelease" }.configureEach {
  finalizedBy(printReleaseBuildSummary)
}
