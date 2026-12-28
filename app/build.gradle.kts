plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tvnha.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tvnha.app"
        minSdk = 21
        targetSdk = 34
        // Khoá TMDB (tên + ảnh phim): CI lấy từ secret TMDB_API_KEY; không có thì app dùng tên/ảnh của nguồn phim
        buildConfigField("String", "TMDB_KEY", "\"${System.getenv("TMDB_API_KEY").orEmpty()}\"")
        // Trên GitHub: số build tăng dần theo mỗi lần chạy
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "1.0.$build"
    }

    // Khoá ký cố định (lấy từ GitHub Secrets khi build trên CI) để bản mới cài đè được bản cũ.
    // Không có biến môi trường -> dùng khoá debug (chỉ để build thử trên máy).
    val keystorePath = System.getenv("TVNHA_KEYSTORE_PATH")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storeType = "pkcs12"
                storePassword = System.getenv("TVNHA_KEYSTORE_PASSWORD")
                keyAlias = "tvnha"
                keyPassword = System.getenv("TVNHA_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystorePath != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor dùng java.nio / java.time: máy Android < 13 cần desugaring
        isCoreLibraryDesugaringEnabled = true
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.core:core:1.13.1")   // FileProvider (tự cập nhật)
    implementation("androidx.webkit:webkit:1.12.1")
    // YouTube / YouTube Music phát bằng ExoPlayer (giấy phép GPLv3: chỉ dùng trong nhà, không phát hành công khai)
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.2")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    testImplementation("junit:junit:4.13.2")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
