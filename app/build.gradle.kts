plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
  namespace = "vn.logan.taivideo"
  compileSdk = 35
  defaultConfig {
    applicationId = "vn.logan.taivideo"
    minSdk = 29
    targetSdk = 35
    versionCode = 11
    versionName = "1.10"
    buildConfigField("String", "UPDATE_BASE", "\"" + (System.getenv("TV_UPDATE_BASE") ?: "https://raw.githubusercontent.com/nguyenduclong93/tai-video/main/apk/") + "\"")
    manifestPlaceholders["cleartext"] = if (System.getenv("TV_UPDATE_BASE") != null) "true" else "false"
    System.getenv("TV_VCODE")?.let { versionCode = it.toInt() }
  }
  buildFeatures { buildConfig = true }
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
  implementation("androidx.work:work-runtime-ktx:2.9.1")
  testImplementation("junit:junit:4.13.2")
  testImplementation("org.json:json:20240303")
}
