plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Keep the release keystore outside the workspace when building in CI or a sandbox.
val releaseKeystorePath = providers.gradleProperty("happKeystoreFile").orNull
    ?: System.getenv("HAPP_KEYSTORE_FILE")
    ?: "../keystore/happ.jks"

android {
    namespace = "app.happ.vpn"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.configvpn.com"
        minSdk = 23
        targetSdk = 35
        versionCode = 15
        versionName = "1.0.15"

        ndk {
            // libXray Android AAR provides Xray-core for these ABIs
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        resourceConfigurations += listOf("en", "ru")
    }

    signingConfigs {
        create("release") {
            storeFile = file(releaseKeystorePath)
            storePassword = System.getenv("HAPP_KEYSTORE_PASSWORD")
            keyAlias = "happ"
            keyPassword = System.getenv("HAPP_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/*.kotlin_module"
            )
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Xray cannot start without geoip.dat / geosite.dat; BoxService.stageXrayAssets()
// copies them from this assets folder into the APK. Fail the build early if they
// are missing instead of shipping an APK that dies with "В APK отсутствуют Xray geodata".
val geodataDir = file("src/main/assets/xray")
val requiredGeodataFiles = listOf("geoip.dat", "geosite.dat")
tasks.register("checkXrayGeodata") {
    doLast {
        val missing = requiredGeodataFiles.filterNot { name ->
            val file = File(geodataDir, name)
            file.isFile && file.length() > 0L
        }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Missing Xray geodata in $geodataDir: ${missing.joinToString()}. " +
                    "Download geoip.dat and geosite.dat (v2fly/geoip and v2fly/geosite releases, " +
                    "or the daily Loyalsoldier/v2ray-rules-dat build) and place them under " +
                    "app/src/main/assets/xray/ before building."
            )
        }
    }
}
afterEvaluate {
    tasks.named("preBuild") { dependsOn("checkXrayGeodata") }
}

dependencies {
    // Xray-core Android binding. Pinned libXray 26.9.30 uses Invoke API v3.
    implementation("io.github.homa-games:libXray:26.9.30")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.3")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // QR scanning (pure JVM decoder + CameraX capture)
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.camera:camera-core:1.4.0")
    implementation("androidx.camera:camera-camera2:1.4.0")
    implementation("androidx.camera:camera-lifecycle:1.4.0")
    implementation("androidx.camera:camera-view:1.4.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

// Bound local JVM test workers on memory-constrained CI hosts.
tasks.withType<Test>().configureEach {
    maxHeapSize = "128m"
    maxParallelForks = 1
    jvmArgs("-XX:+UseSerialGC", "-XX:ReservedCodeCacheSize=32m")
}

// Keep the small JVM regression suite bounded on constrained build machines.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    maxHeapSize = "128m"
    jvmArgs("-XX:+UseSerialGC", "-XX:ActiveProcessorCount=2", "-XX:MaxMetaspaceSize=96m", "-XX:ReservedCodeCacheSize=32m")
}
