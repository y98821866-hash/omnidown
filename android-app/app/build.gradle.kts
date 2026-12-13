plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.omnidown.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.omnidown.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 200
        versionName = "2.0.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("OMNIDOWN_KEYSTORE_PATH")
            val ksPass = System.getenv("OMNIDOWN_KEYSTORE_PASS")
            val aliasName = System.getenv("OMNIDOWN_KEY_ALIAS")
            val aliasPass = System.getenv("OMNIDOWN_KEY_PASS")
            if (!ksPath.isNullOrBlank() &&
                !ksPass.isNullOrBlank() &&
                !aliasName.isNullOrBlank() &&
                !aliasPass.isNullOrBlank() &&
                file(ksPath).exists()
            ) {
                storeFile = file(ksPath)
                storePassword = ksPass
                keyAlias = aliasName
                keyPassword = aliasPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            val relSigning = signingConfigs.findByName("release")
            if (relSigning?.storeFile != null) {
                signingConfig = relSigning
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    val youtubedlVersion = "0.18.1"

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.google.code.gson:gson:2.11.0")

    implementation("io.github.junkfood02.youtubedl-android:library:$youtubedlVersion")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$youtubedlVersion")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
