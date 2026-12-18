plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.sall.pitv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sall.pitv"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }

    signingConfigs {
        create("pi") {
            storeFile = rootProject.file("pitv.keystore")
            storePassword = "pitvpitv"
            keyAlias = "pitv"
            keyPassword = "pitvpitv"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("pi")
        }
        debug {
            signingConfig = signingConfigs.getByName("pi")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            freeCompilerArgs.addAll("-Xcontext-parameters", "-opt-in=kotlin.concurrent.atomics.ExperimentalAtomicApi")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }
}

dependencies {
    val media3 = "1.8.0"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    // geo-blocked channels through a proxy (HttpURLConnection has no per-request proxy)
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    // AC3 / E-AC3 / DTS / MP2 audio, which Android doesn't decode and IPTV films often use
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:$media3+1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    // Nuvio's JavaScript scrapers (plugins), and the scripts some manga sources run
    implementation("io.github.dokar3:quickjs-kt-android:1.0.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Mangas: Mihon / Tachiyomi extensions (APKs) run against the API and the libraries Mihon
    // gives them (tachiyomix 1.6): eu.kanade.tachiyomi.* lives in this app, the rest is here
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    implementation("com.squareup.okhttp3:okhttp-brotli:5.4.0")
    implementation("com.squareup.okhttp3:okhttp-zstd:5.4.0")
    implementation("com.squareup.okio:okio:3.16.0")
    implementation("org.jsoup:jsoup:1.22.2")
    implementation("io.reactivex:rxjava:1.3.8")
    implementation("uy.kohesive.injekt:injekt-core:1.16.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json-okio:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf:1.11.0")
    implementation("androidx.preference:preference-ktx:1.2.1")
    // QR codes: an add-on's settings page and Pi TV's phone page, scanned from the TV
    implementation("com.google.zxing:core:3.5.3")
}
