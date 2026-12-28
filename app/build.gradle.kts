import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
}

val localProperties = Properties().apply {
  val file = rootProject.file("local.properties")
  if (file.exists()) file.inputStream().use { load(it) }
}
val githubClientId =
  (localProperties.getProperty("gitnote.githubClientId")
    ?: providers.gradleProperty("gitnote.githubClientId").orNull
    ?: "").trim().replace("\\", "\\\\").replace("\"", "\\\"")

// Release signing is optional and never committed. Put the four `gitnote.release*`
// properties in local.properties (or Gradle properties) to produce an installable
// signed APK; without them the release build remains unsigned for CI compatibility.
fun signingProperty(name: String): String =
  (localProperties.getProperty(name) ?: providers.gradleProperty(name).orNull).orEmpty().trim()

val releaseStoreFile = signingProperty("gitnote.releaseStoreFile")
val releaseStorePassword = signingProperty("gitnote.releaseStorePassword")
val releaseKeyAlias = signingProperty("gitnote.releaseKeyAlias")
val releaseKeyPassword = signingProperty("gitnote.releaseKeyPassword")
val hasReleaseSigning =
  releaseStoreFile.isNotEmpty() &&
    releaseStorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty()

android {
  namespace = "com.gitnote.app"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.gitnote.app"
    minSdk = 26
    targetSdk = 36
    versionCode = 9
    versionName = "0.7.2"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    buildConfigField("String", "GITHUB_CLIENT_ID", "\"$githubClientId\"")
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
      isMinifyEnabled = false
      buildConfigField("boolean", "DEMO_SEED_AVAILABLE", "false")
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      if (hasReleaseSigning) {
        signingConfig = signingConfigs.getByName("release")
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

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }

  sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")

  sourceSets {
    getByName("test").kotlin.srcDir("src/sharedTest/kotlin")
    getByName("androidTest").kotlin.srcDir("src/sharedTest/kotlin")
  }
}

kotlin {
  jvmToolchain(17)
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
