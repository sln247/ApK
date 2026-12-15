import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.rocketisp.manager"
    minSdk = 24
    targetSdk = 36
    val versionProps = Properties().apply {
      val f = project.file("version.properties")
      if (f.exists()) f.inputStream().use { load(it) }
    }
    val propCode = versionProps.getProperty("VERSION_CODE")?.trim()?.toIntOrNull()
    val propName = versionProps.getProperty("VERSION_NAME")?.trim()?.takeIf { it.isNotBlank() }
    val resolvedVersionCode = (project.findProperty("managerVersionCode") as? String)?.toIntOrNull()
      ?: (project.findProperty("appVersionCode") as? String)?.toIntOrNull()
      ?: propCode
      ?: 3
    val resolvedVersionName = (project.findProperty("managerVersionName") as? String)?.takeIf { it.isNotBlank() }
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
    buildConfigField("String", "CUSTOMER_AUTH_URL", "\"\"")
    buildConfigField("String", "GITHUB_RELEASES_REPO", "\"$resolvedGitHubRepo\"")
    buildConfigField("String", "CLOUD_CONNECT_BASE_URL", "\"$resolvedCloudConnectUrl\"")

    val envLines = rootProject.file(".env").takeIf { it.exists() }?.readLines().orEmpty()
    fun resolveEnvConfigValue(key: String): String {
      val fromEnvFile = envLines
        .firstOrNull { line ->
          val trimmed = line.trim()
          !trimmed.startsWith("#") && trimmed.startsWith("$key=")
        }
        ?.substringAfter("=")
        ?.trim()
        ?.removeSurrounding("\"")
        ?.removeSurrounding("'")
        ?.takeIf { it.isNotBlank() }
      val raw = (project.findProperty(key) as? String)?.takeIf { it.isNotBlank() }
        ?: System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: fromEnvFile
        ?: ""
      return raw.replace("\\", "\\\\").replace("\"", "\\\"")
    }

    buildConfigField("String", "ADMIN_EMAILS", "\"${resolveEnvConfigValue("ADMIN_EMAILS")}\"")
    buildConfigField(
      "String",
      "DEFAULT_PPPOE_PORTAL_PASSWORD",
      "\"${resolveEnvConfigValue("DEFAULT_PPPOE_PORTAL_PASSWORD")}\""
    )
    buildConfigField("String", "FIRESTORE_DATABASE_ID", "\"${resolveEnvConfigValue("FIRESTORE_DATABASE_ID")}\"")
    buildConfigField("String", "MAIN_PANEL_PASSWORD", "\"${resolveEnvConfigValue("MAIN_PANEL_PASSWORD")}\"")
    buildConfigField("String", "MAIN_PANEL_USERNAME", "\"${resolveEnvConfigValue("MAIN_PANEL_USERNAME")}\"")
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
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
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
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

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
  ignoreList.add("CLOUD_CONNECT_MASTER_KEY")
  ignoreList.add("ADMIN_EMAILS")
  ignoreList.add("DEFAULT_PPPOE_PORTAL_PASSWORD")
  ignoreList.add("FIRESTORE_DATABASE_ID")
  ignoreList.add("MAIN_PANEL_PASSWORD")
  ignoreList.add("MAIN_PANEL_USERNAME")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  constraints {
    implementation("androidx.fragment:fragment:1.5.7") {
      because("Align compile classpath with runtime 1.5.7 to satisfy androidx.activity InvalidFragmentVersionForActivityResult lint check")
    }
  }
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.swiperefreshlayout)
  implementation(libs.androidx.browser)
  // implementation(libs.androidx.navigation.compose)
  // implementation(libs.androidx.room.ktx)
  // implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  // implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  // "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
