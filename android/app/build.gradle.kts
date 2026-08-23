plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// The model release this build ships. `models/<version>/` is the handoff
// contract between the AI and Android sides.
val ecosortModelVersion = "0.1.0"
val ecosortModelDir = rootProject.file("../models/$ecosortModelVersion")

android {
    namespace = "com.ecosort.app"
    // androidx.core 1.19.0 requires compiling against SDK 37+.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.ecosort.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests.all {
            // WasteCategoryTest checks the label mapping against the very
            // labels.txt this build ships, so the list cannot grow a class
            // without the mapping noticing.
            it.systemProperty("ecosort.labels", File(ecosortModelDir, "labels.txt").absolutePath)
        }
    }
}

// Committed schema history under app/schemas/ is what makes Room migrations
// reviewable; keep it in git.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // CameraX: preview + frame analysis for the scan pipeline (WBS 2.1/2.2.1).
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)   // Camera2-backed CameraProvider implementation.
    implementation(libs.androidx.camera.lifecycle) // ProcessCameraProvider, binds camera to a LifecycleOwner.
    implementation(libs.androidx.camera.view)      // PreviewView composable/View wrapper.

    // LiteRT: on-device inference for WasteDetector once the model swap lands (see ml/WasteDetector.kt).
    implementation(libs.litert)
}