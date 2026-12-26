plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.questhorror"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.questhorror"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1-template"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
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
    // Шаблон намеренно без тяжёлых зависимостей.
    // Antigravity добавит: Compose/UI, распознавание речи, speaker ID, звук.
}
