plugins {
    // No kotlin-android plugin: AGP 9 provides Kotlin support built in.
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.glyphifier.app"
    // 37 is required by the current AndroidX/Compose artifacts, and is the highest API
    // level AGP 9.3 supports.
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "dev.glyphifier.app"
        // 33 is the minSdkVersion declared by glyph-matrix-sdk-2.0.aar.
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            // R8 on, for size. 31 MB down to 2.6 MB.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // For BuildConfig.DEBUG — verbose per-notification logging is debug-only.
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    // Nothing's Glyph Matrix SDK. No API key required, and pinned as a submodule rather than
    // vendored into this repo — it is their binary, not ours to redistribute. Run
    // `git submodule update --init` before the first build or this path will not exist.
    implementation(files("../third_party/glyph-developer-kit/sdk/glyph-matrix-sdk-2.0.aar"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Pure-Java GIF frame decoder: gives per-frame Bitmaps *and* per-frame delays.
    implementation(libs.glide.gifdecoder)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)

    // Compose UI tests run under Robolectric in the *unit* test source set, not as instrumented
    // tests: they then need no device and ride along with `./gradlew testDebugUnitTest` like the
    // rest of the suite. ui-test-manifest supplies the activity ComposeTestRule launches into,
    // and is debug-only because it is a manifest stub that must never ship.
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
