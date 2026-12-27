plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.questhorror"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.questhorror"
        minSdk = 26
        targetSdk = 35
        versionCode = 21
        versionName = "2.1.0"

        // Собираем компактный arm64 APK под современные Android-телефоны.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // Не сжимаем архив офлайн-модели Vosk и аудиоассеты для мгновенной загрузки.
    androidResources {
        noCompress += listOf("zip", "ogg", "wav")
    }

    // Постоянный релизный ключ (хранится вне репозитория, чтобы обновления ставились поверх).
    val releaseKs = File(System.getProperty("user.home"), ".gemini/config/questhorror-release.keystore")
    signingConfigs {
        if (releaseKs.isFile) {
            create("release") {
                storeFile = releaseKs
                storePassword = System.getenv("QH_STORE_PASS") ?: "questhorror2026"
                keyAlias = System.getenv("QH_KEY_ALIAS") ?: "questhorror"
                keyPassword = System.getenv("QH_KEY_PASS") ?: "questhorror2026"
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // Один форк и скромный heap настраиваются ниже через tasks.withType<Test>. 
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
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Офлайн-распознавание русской речи (Vosk + JNA).
    implementation("com.alphacephei:vosk-android:0.3.75")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("com.google.zxing:core:3.5.3")

    // JVM unit-тесты без эмулятора.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}


tasks.withType<Test> {
    maxParallelForks = 1
    maxHeapSize = "640m"
}
