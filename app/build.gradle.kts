plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
  namespace = "vn.logan.taivideo"
  compileSdk = 35
  defaultConfig {
    applicationId = "vn.logan.taivideo"
    minSdk = 29
    targetSdk = 35
    versionCode = 3
    versionName = "1.2"
  }
  signingConfigs {
    create("rel") {
      storeFile = file(System.getenv("TV_KEYSTORE") ?: "release.jks")
      storePassword = System.getenv("TV_PASS"); keyAlias = "taivideo"; keyPassword = System.getenv("TV_PASS")
    }
  }
  buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("rel") } }
  splits { abi { isEnable = true; reset(); include("arm64-v8a", "x86_64"); isUniversalApk = false } }
  packaging { jniLibs { useLegacyPackaging = true } }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
  kotlinOptions { jvmTarget = "17" }
}
dependencies {
  implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
  implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
  implementation("androidx.core:core-ktx:1.13.1")
}
