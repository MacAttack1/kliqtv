import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Signing keys live outside the repository. See docs/RELEASE.md.
val keystore = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

val versionMajor = 0
val versionMinor = 1
val versionPatch = 1

android {
    namespace = "tv.kliq.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "tv.kliq.app"
        minSdk = 24
        targetSdk = 36
        versionCode = versionMajor * 10_000 + versionMinor * 100 + versionPatch
        versionName = "$versionMajor.$versionMinor.$versionPatch"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "REGISTRY_URL", "\"https://raw.githubusercontent.com/MacAttack1/kliqtv/main/registry/epg-sources.json\"")
        buildConfigField("String", "RELEASES_URL", "\"https://api.github.com/repos/MacAttack1/kliqtv/releases/latest\"")
        // Public half of Google Play's licence key pair. Safe to embed, set per developer account.
        buildConfigField("String", "PLAY_LICENSE_KEY", "\"${providers.gradleProperty("kliq.playLicenseKey").orNull.orEmpty()}\"")
    }

    // Google Play forbids apps it distributes from updating themselves, so the updater and its
    // install permission exist only in the direct build, and Play Billing only in the Play build.
    flavorDimensions += "store"
    productFlavors {
        create("play") { dimension = "store" }
        create("direct") { dimension = "store" }
    }

    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        // The release build with a debug signature, for measuring on a device. Never distributed.
        // -Pkliq.profile keeps real names, which recording a baseline profile needs. See docs/TESTING.md.
        create("benchmark") { initWith(getByName("release")); if (providers.gradleProperty("kliq.profile").isPresent) { isMinifyEnabled = false; isShrinkResources = false }; applicationIdSuffix = ".benchmark"; signingConfig = signingConfigs.getByName("debug"); matchingFallbacks += "release" }
    }

    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/*.version", "DebugProbesKt.bin") }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.maxHeapSize = "2g"; it.maxParallelForks = 2; it.systemProperty("robolectric.graphicsMode", "NATIVE"); it.systemProperty("roborazzi.test.record", "true") } } }
    sourceSets.getByName("test").assets.directories.add("$projectDir/schemas")
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
ksp { arg("room.schemaLocation", "$projectDir/schemas"); arg("room.generateKotlin", "true") }

// A Play release without the licence key could not verify any purchase, so refuse to build one.
gradle.taskGraph.whenReady {
    if (allTasks.any { it.name == "bundlePlayRelease" } && !providers.gradleProperty("kliq.playLicenseKey").isPresent) {
        throw GradleException("Set kliq.playLicenseKey before building the Play release. See docs/RELEASE.md.")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.coroutines.android)
    implementation(libs.androidx.core)
    implementation(libs.androidx.splash)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.lifecycle.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.work)
    implementation(libs.androidx.profileinstaller)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation(libs.media3.dash)
    implementation(libs.media3.rtsp)
    implementation(libs.media3.okhttp)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)
    "playImplementation"(libs.billing)

    debugImplementation(libs.compose.test.manifest)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.room.testing)
    testImplementation(libs.okhttp.mockwebserver)
}

// Both flavors export the same schema file, so their annotation processing must not overlap.
tasks.matching { it.name.startsWith("kspDirect") }.configureEach { mustRunAfter(tasks.matching { it.name.startsWith("kspPlay") }) }
