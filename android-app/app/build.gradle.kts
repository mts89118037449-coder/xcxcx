import java.util.Properties
import java.security.KeyStore
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.zagruzchik.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.zagruzchik.app"
        minSdk = 24 // Android 7.0+
        // Свойство -PsaArm64Only=true оставляет только arm64-v8a для компактной тестовой сборки под современный телефон (~133 МБ).
        val arm64Only = providers.gradleProperty("saArm64Only").orNull?.toBooleanStrictOrNull() == true
        ndk { abiFilters += if (arm64Only) listOf("arm64-v8a") else listOf("arm64-v8a", "armeabi-v7a") } // v7a — для Android TV на ARM32 (см. 9.49)
        targetSdk = 35
        // Тестовые сборки Muse: номер и имя приходят из скрипта сборки
        // (~/workspace/soundaura-build/build-test-apk.sh), чтобы каждая
        // следующая сборка ставилась поверх предыдущей без удаления.
        // Без свойств — обычные значения из репозитория.
        versionCode = providers.gradleProperty("saVersionCode").orNull?.toInt() ?: 225
        versionName = providers.gradleProperty("saVersionName").orNull ?: "14.1-beta.1"
    }

    // Постоянный тестовый ключ Muse: путь приходит из скрипта сборки.
    // Без него Android генерирует случайный debug-ключ в каждой песочнице,
    // подпись меняется, и телефон требует удалить старое приложение.
    val testKeystore = providers.gradleProperty("saDebugKeystore").orNull
    if (testKeystore != null) {
        signingConfigs.create("museTest") {
            storeFile = file(testKeystore)
            storePassword = "android" // стандартный пароль debug-ключа, не релиз
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    val localSigning = file("signing.local.properties")
    if (localSigning.isFile && !providers.gradleProperty("unsignedForExternalSigning").isPresent) {
        val keys = Properties().apply { localSigning.inputStream().use { load(it) } }
        val signingFile = file(keys.getProperty("storeFile", "signing.jks"))
        val checkKey = tasks.register("verifyReleaseCertificate") {
            doLast {
                val store = KeyStore.getInstance(signingFile, keys.getProperty("storePassword").toCharArray())
                val cert = requireNotNull(store.getCertificate(keys.getProperty("keyAlias")))
                val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
                check(digest != "017d34904706ef088195bf2ce3a15b30a021d67fd295e8b20392ce728dd9c9cb") {
                    "Release signing blocked: the 218 signing key was committed to repository history."
                }
            }
        }
        tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkKey) }
        signingConfigs.create("app") {
            storeFile = signingFile
            storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias")
            keyPassword = keys.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".internal"
            // Если скрипт дал постоянный ключ — подписываем им, а не случайным.
            signingConfigs.findByName("museTest")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("app")
        }
    }

    // Python и ffmpeg внутри библиотеки должны распаковываться на устройство.
    packaging {
        dex { useLegacyPackaging = true }
        jniLibs {
            useLegacyPackaging = true
            // ИИ-апскейл LavaSR на ARM32-телевизоре всё равно не потянет:
            // не тащим туда копию ONNX Runtime, экономим размер APK.
            excludes += "lib/armeabi-v7a/libonnxruntime*.so"
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true // NewPipeExtractor пользуется новыми классами Java
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    // Профиль запуска ставится и при установке APK не из магазина: интерфейс и запуск быстрее с первого открытия.
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.8.0") // потоки SoundCloud и др. (.m3u8)
    implementation("androidx.media3:media3-datasource-okhttp:1.8.0") // Split-Routing: стриминг РФ-источников мимо VPN
    implementation("androidx.media3:media3-ui:1.8.0")
    implementation("androidx.media3:media3-session:1.8.0")
    implementation("androidx.media3:media3-cast:1.8.0") // трансляция на ТВ и колонки (Chromecast)
    implementation("androidx.mediarouter:mediarouter:1.7.0") // кнопка трансляции
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1") // YouTube Music: поиск песен с исполнителем и длительностью
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("com.github.tdlibx:td:1.8.56") // Telegram: поиск музыки через свой аккаунт
    // Локальный ИИ-апскейл LavaSR: модель считается на телефоне, без серверов.
    // Версия не выше 1.28: в новых ONNX Runtime появилась телеметрия Microsoft.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0") // Keep-Alive и HTTP/2 пул для быстрого поиска и обложек
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
