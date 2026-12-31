import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.rocketisp.customer"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.rocketisp.customer"
    minSdk = 24
    targetSdk = 36
    val versionProps = Properties().apply {
      val f = project.file("version.properties")
      if (f.exists()) f.inputStream().use { load(it) }
    }
    val propCode = versionProps.getProperty("VERSION_CODE")?.trim()?.toIntOrNull()
    val propName = versionProps.getProperty("VERSION_NAME")?.trim()?.takeIf { it.isNotBlank() }
    val resolvedVersionCode = (project.findProperty("careVersionCode") as? String)?.toIntOrNull()
      ?: (project.findProperty("appVersionCode") as? String)?.toIntOrNull()
      ?: propCode
      ?: 3
    val resolvedVersionName = (project.findProperty("careVersionName") as? String)?.takeIf { it.isNotBlank() }
      ?: (project.findProperty("appVersionName") as? String)?.takeIf { it.isNotBlank() }
      ?: propName
      ?: "1.2.0"
    val envRepo = rootProject.file(".env").takeIf { it.exists() }?.readLines()
      ?.firstOrNull { it.trim().startsWith("GITHUB_RELEASES_REPO=") }
      ?.substringAfter("=")?.trim()?.removeSurrounding("\"")?.orEmpty().orEmpty()
    val resolvedGitHubRepo = (
      (project.findProperty("githubRepo") as? String)?.takeIf { it.isNotBlank() }
        ?: System.getenv("GITHUB_RELEASES_REPO")?.takeIf { it.isNotBlank() }
        ?: envRepo
    ).replace("\"", "")
    val defaultRenderCloudUrl = "https://rocket-isp-cloud-backend.onrender.com"
    val envCloudUrl = rootProject.file(".env").takeIf { it.exists() }?.readLines()
      ?.firstOrNull { line ->
        val trimmed = line.trim()
        !trimmed.startsWith("#") && trimmed.startsWith("CLOUD_CONNECT_BASE_URL=")
      }
      ?.substringAfter("=")?.trim()?.removeSurrounding("\"")?.orEmpty().orEmpty()
    val resolvedCloudConnectUrl = (
      (project.findProperty("cloudConnectBaseUrl") as? String)?.takeIf { it.isNotBlank() }
        ?: System.getenv("CLOUD_CONNECT_BASE_URL")?.takeIf { it.isNotBlank() }
        ?: envCloudUrl.takeIf { it.isNotBlank() }
        ?: defaultRenderCloudUrl
    ).trim().trimEnd('/').replace("\"", "")
    versionCode = resolvedVersionCode
    versionName = resolvedVersionName

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    buildConfigField("String", "GITHUB_RELEASES_REPO", "\"$resolvedGitHubRepo\"")
    buildConfigField("String", "CLOUD_CONNECT_BASE_URL", "\"$resolvedCloudConnectUrl\"")
  }

  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      isShrinkResources = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        it.systemProperty(
          "robolectric.dependency.repo.url",
          "https://maven-central.storage-download.googleapis.com/maven2"
        )
        it.systemProperty("robolectric.dependency.repo.id", "maven-central")
      }
    }
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.firebase.firestore)
  implementation(libs.firebase.auth)
  implementation(libs.firebase.messaging)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
}
