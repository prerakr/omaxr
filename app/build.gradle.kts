plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.jetbrains.kotlin.android)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.meta.spatial.plugin)
}

android {
  namespace = "dev.omaxr"
  compileSdk = 36

  defaultConfig {
    applicationId = "dev.omaxr"
    minSdk = 34
    // Horizon OS is Android 14 (API level 34)
    targetSdk = 34
    versionCode = 1
    versionName = "0.1.0"
    ndk { abiFilters += "arm64-v8a" }
  }

  packaging {
    resources.excludes.add("META-INF/LICENSE")
    // proot and its loader are executables shipped as lib*.so: Android only lets an app exec from
    // nativeLibraryDir, and only extracts them there when legacy packaging is on.
    jniLibs.useLegacyPackaging = true
  }

  lint {
    abortOnError = false
    checkReleaseBuilds = false
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  ndkVersion = "29.0.13599879"
  externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
  buildFeatures {
    buildConfig = true
    compose = true
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.appcompat)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.commons.compress)

  implementation(libs.termux.terminal.view)
  implementation(libs.termux.terminal.emulator)

  implementation(libs.meta.spatial.sdk.base)
  implementation(libs.meta.spatial.sdk.toolkit)
  implementation(libs.meta.spatial.sdk.vr)
  implementation(libs.meta.spatial.sdk.isdk)
  implementation(libs.meta.spatial.sdk.mruk)
  implementation(libs.kotlinx.serialization.json)

  // OWL widgets: the language (vendored from Omalauncher) and Compose, which draws them.
  implementation(project(":owl"))
  implementation(libs.compose.runtime)
  implementation(libs.compose.foundation)
  implementation(libs.compose.ui)
  implementation(libs.androidsvg)

  testImplementation(libs.junit)
}

spatial { allowUsageDataCollection.set(false) }
