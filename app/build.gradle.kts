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
        versionCode = 11
        versionName = "1.0.0"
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

    // The release key lives outside the repo; its location and passwords come
    // from ~/.gradle/gradle.properties (mb.release.*). Without them, release
    // builds fall back to the debug key, which is fine for local testing but
    // must never be published: riders couldn't update to a differently
    // signed build without uninstalling.
    val releaseStore = project.findProperty("mb.release.storeFile") as String?
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = project.findProperty("mb.release.storePassword") as String?
                keyAlias = project.findProperty("mb.release.keyAlias") as String?
                keyPassword = project.findProperty("mb.release.keyPassword") as String?
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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

// Files for a GitHub release: the signed APK and the manifest.json that the
// Karoo reads to offer updates (see io.hammerhead.karooext.MANIFEST_URL in
// AndroidManifest.xml). Run ./gradlew publishFiles, then attach everything in
// app/build/release/ to a GitHub release tagged v<versionName>.
val publishFiles by tasks.registering {
    dependsOn("assembleRelease")
    val outDir = layout.buildDirectory.dir("release")
    doLast {
        check(project.findProperty("mb.release.storeFile") != null) {
            "No release key (mb.release.* in ~/.gradle/gradle.properties); won't publish a debug-signed APK."
        }
        check(file("src/main/cpp/xert/include/xert_engine.h").exists()) {
            "Xert's engine isn't in src/main/cpp/xert/; a public build needs live fill."
        }
        check((project.findProperty("xert.clientId") as String?).orEmpty().isNotBlank()) {
            "No xert.clientId set."
        }
        val dir = outDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val cfg = android.defaultConfig
        val base = "https://github.com/geeceeee/magic-buckets-karoo"
        file("build/outputs/apk/release/app-release.apk").copyTo(dir.resolve("magic-buckets.apk"))
        file("../docs/images/icon.png").copyTo(dir.resolve("magic-buckets.png"))
        val notes = (project.findProperty("releaseNotes") as String?) ?: "Version ${cfg.versionName}."
        fun q(v: String) = groovy.json.JsonOutput.toJson(v)
        dir.resolve("manifest.json").writeText(
            """
            |{
            |  "label": "Magic Buckets Data Field",
            |  "packageName": ${q(cfg.applicationId!!)},
            |  "iconUrl": "$base/releases/latest/download/magic-buckets.png",
            |  "latestApkUrl": "$base/releases/latest/download/magic-buckets.apk",
            |  "latestVersion": ${q(cfg.versionName!!)},
            |  "latestVersionCode": ${cfg.versionCode},
            |  "developer": "geeceeee",
            |  "description": ${q("A data field showing today's Xert Magic Buckets (Low, High and Peak XSS targets), filling as you ride. Works with Xert: needs a Xert account with a subscription or trial.")},
            |  "releaseNotes": ${q(notes)},
            |  "screenshotUrls": ["https://raw.githubusercontent.com/geeceeee/magic-buckets-karoo/main/docs/images/readme-banner.jpg"],
            |  "tags": ["performance"]
            |}
            |""".trimMargin()
        )
        println("Release files in ${dir.path}")
    }
}
