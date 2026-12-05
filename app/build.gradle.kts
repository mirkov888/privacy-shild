plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.kapt")
}

android {
    namespace = "com.mora.shield"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mora.shield"
        minSdk = 26
        targetSdk = 35
        versionCode = 27
        versionName = "3.10.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Mesin AI lokal (Llamatik/llama.cpp) hanya untuk arm64 agar APK tidak membengkak.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildFeatures {
        compose = true
    }

    // PTY asli (tab Terminal mode TUI): kode native C++ via CMake/NDK.
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    // Compile the shared Connector API v1 source in the host app.
    sourceSets["main"].java.srcDir("../sdk/src/main/java")

    signingConfigs {
        create("moraRelease") {
            val storePath = System.getenv("MORA_KEYSTORE_PATH")
            val storePass = System.getenv("MORA_KEYSTORE_PASSWORD")
            val alias = System.getenv("MORA_KEY_ALIAS")
            val keyPass = System.getenv("MORA_KEY_PASSWORD")
            if (!storePath.isNullOrBlank() && !storePass.isNullOrBlank() &&
                !alias.isNullOrBlank() && !keyPass.isNullOrBlank()) {
                storeFile = file(storePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // GitHub Actions wajib menyediakan keystore tetap. Debug fallback hanya untuk build lokal.
            signingConfig = if (System.getenv("MORA_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfigs.getByName("debug")
            } else {
                signingConfigs.getByName("moraRelease")
            }
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":location-engine"))
    val bom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Mora Core persistent storage.
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    kapt("androidx.room:room-compiler:2.7.2")

    // Mesin AI lokal on-device (llama.cpp via Llamatik, model GGUF).
    implementation("com.llamatik:library:1.10.1")

    // Mesin browser kedua: GeckoView (Firefox) — mendukung ekstensi WebExtension
    // (uBlock Origin dll.) di Browser Privasi. Repo: maven.mozilla.org.
    implementation("org.mozilla.geckoview:geckoview:140.0.20250616215311")
    testImplementation("junit:junit:4.13.2")
    // Use the real JSON-java implementation in JVM tests instead of Android SDK JSON stubs.
    testImplementation("org.json:json:20260814")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
