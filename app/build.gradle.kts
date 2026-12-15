plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.magicbuckets"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "dev.magicbuckets"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "0.7.0"
        // Xert's app ID for this partner app (public, not a secret). Set
        // xert.clientId in gradle.properties once Xert approves the app.
        val clientId = (project.findProperty("xert.clientId") as String?).orEmpty()
        // Wrapped in String.valueOf so it isn't a compile-time constant: Kotlin
        // copies constants into the code that uses them, and an incremental
        // build would keep the old ID after it changes.
        buildConfigField("String", "XERT_CLIENT_ID", "String.valueOf(\"$clientId\")")

        // The Karoo 3 is 64-bit ARM; 32-bit ARM for older Android devices.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Xert's engine library is licensed to this app and kept out of git
    // (src/main/cpp/xert/). Build the bridge to it only when it's there:
    // without it the app works the same, just without live fill.
    if (file("src/main/cpp/xert/include/xert_engine.h").exists()) {
        ndkVersion = "27.2.12479018"
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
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
    implementation("io.hammerhead:karoo-ext:1.1.9")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
    // Phone sign-in: a tiny web server on the Karoo and a QR code pointing at it.
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // real org.json for parsing tests
}
