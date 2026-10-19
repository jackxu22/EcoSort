plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    // Runs after Android's resource merge step and rewrites values.xml with the
    // project id / api key from app/google-services.json. Must be applied in the
    // module that owns the JSON file.
    alias(libs.plugins.google.services)
}

// The model release this build ships. `models/<version>/` is the handoff
// contract between the AI and Android sides; the three files below are copied
// into assets at build time rather than duplicated into the source tree, so
// there is exactly one copy of the weights in git (via LFS) and no way for the
// asset to drift from the card that describes it.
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
        // Keep targetSdk aligned with compileSdk (API 37) so the app opts into
        // the latest platform behaviors instead of running under the
        // compatibility modes Android applies to lower targetSdk values.
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Shared team debug key, committed at app/debug.keystore so every
        // developer and CI run produces the same certificate fingerprint that
        // Firebase OAuth (and the Google Sign-In client ids) is configured
        // against. These are the stock Android debug credentials -- "android" /
        // "androiddebugkey" are public defaults, not a secret -- and this key
        // signs debug builds only; release keeps its own separate config.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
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
    androidResources {
        // LiteRT memory-maps the model straight out of the APK. A compressed
        // asset cannot be mapped, and the failure surfaces as an opaque native
        // error rather than "your model is compressed".
        noCompress += "tflite"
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

/**
 * Stages `models/<version>/` into the APK under `assets/ecosort/`, so the
 * weights exist once in git (through LFS) instead of being duplicated into
 * app/src/main/assets and drifting from the card that describes them.
 *
 * AGP owns [outputDirectory] -- it is wired by `addGeneratedSourceDirectory`
 * below and must not be set here. That wiring is also what carries the task
 * dependency: the older `sourceSets.assets.srcDir(provider)` route is rejected
 * outright by AGP, because a plain source set cannot say whether a directory
 * is generated or hand-written.
 */
abstract class StageModelAssets : DefaultTask() {

    @get:InputDirectory
    abstract val modelDirectory: DirectoryProperty

    /** Directory within assets/, so the app reads `ecosort/model_card.json`. */
    @get:Input
    abstract val assetSubdirectory: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun stage() {
        val source = modelDirectory.get().asFile
        val weights = File(source, WEIGHTS)
        check(weights.isFile) {
            "$weights is missing. models/ ships the weights through Git LFS; run `git lfs pull`."
        }
        // An un-smudged LFS pointer is ~130 bytes of text and copies happily.
        // Without this check the APK builds, installs, and only fails when the
        // interpreter tries to parse the pointer as a flatbuffer.
        check(weights.length() > 1_000_000) {
            "$weights is ${weights.length()} bytes -- that is a Git LFS pointer, not a model. " +
                "Run `git lfs pull`."
        }

        val target = File(outputDirectory.get().asFile, assetSubdirectory.get())
        target.deleteRecursively()
        target.mkdirs()
        for (name in listOf(WEIGHTS, "labels.txt", "model_card.json")) {
            val file = File(source, name)
            check(file.isFile) { "$file is missing; models/${source.name}/ is incomplete." }
            file.copyTo(File(target, name), overwrite = true)
        }
    }

    private companion object {
        const val WEIGHTS = "ecosort.tflite"
    }
}

androidComponents {
    onVariants { variant ->
        val stage = tasks.register<StageModelAssets>(
            "stage${variant.name.replaceFirstChar { it.uppercase() }}ModelAssets"
        ) {
            description = "Stages models/$ecosortModelVersion into the ${variant.name} assets."
            modelDirectory.set(ecosortModelDir)
            assetSubdirectory.set("ecosort")
        }
        variant.sources.assets?.addGeneratedSourceDirectory(
            stage,
            StageModelAssets::outputDirectory,
        )
    }
}

// Committed schema history under app/schemas/ is what makes Room migrations
// reviewable; keep it in git. The Room Gradle plugin also copies this directory
// into the androidTest APK's assets (task `copyRoomSchemasToAndroidTestAssets`),
// which is where `MigrationTestHelper` reads the v1/v2 schemas from when
// `Migration2To3Test` validates the upgrade path -- so no separate
// `sourceSets { androidTest.assets }` entry is needed, and adding one would pack
// every schema into the test APK twice.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    // Declared on the app itself, not just on androidTest, and that is the point:
    // AGP resolves debugAndroidTestRuntimeClasspath under "consistent resolution",
    // which copies whatever debugRuntimeClasspath picked into the test classpath as
    // a *strict* constraint. room-migration 2.8.5 (reached through room-testing)
    // parses app/schemas/*.json with serialization-json 1.8.1, while savedstate and
    // lifecycle-viewmodel-savedstate drag serialization-core in at 1.7.3 -- so the
    // strict constraint pinned core to 1.7.3 under a 1.8.1 json, and
    // MigrationTestHelper died with AbstractMethodError on
    // GeneratedSerializer.typeParametersSerializers() before reaching any SQL.
    // A per-configuration force loses that fight, because the strict constraint is
    // applied after it; aligning the BOM here lifts the whole graph to 1.8.1, so
    // the version that gets copied down is the one room-migration was built with.
    implementation(platform(libs.kotlinx.serialization.bom))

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

    // WorkManager drives the cloud sync engine (SCRUM-98): CoroutineWorker and
    // the scheduling policies live in work-runtime itself since 2.9.0.
    implementation(libs.androidx.work.runtime)

    // DataStore Preferences: persists the Scan tab's Quick/Learn toggle
    // (SCRUM-61) across app restarts.
    implementation(libs.androidx.datastore.preferences)

    // Coil: loads the Daily Quiz's remote question images from cloud storage
    // (WBS 2.4.4, SCRUM-60).
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // The recycle-point map: MapLibre draws it, fused location finds the
    // user, geofire turns coordinates into the geohash Firestore range-queries on.
    implementation(libs.maplibre.android.sdk)
    implementation(libs.play.services.location)
    implementation(libs.geofire.android.common)

    testImplementation(libs.junit)
    testImplementation(libs.mockito.core)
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

    // Firebase: the BoM pins every firebase-* artifact to a single tested
    // combination, so auth/firestore are declared without an explicit version.
    // google-services plugin (applied above) turns app/google-services.json into
    // the string resources FirebaseApp.initializeApp() consumes at startup.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    // Bridges Firestore's Task<T> into suspend functions used by the sync engine.
    implementation(libs.kotlinx.coroutines.play.services)

    // Android Credential Manager: modern Google Sign-In without the legacy
    // play-services-auth SDK. credentials-play-services-auth provides the
    // GetGoogleIdOption provider on devices without the native Credential
    // Manager system service (API < 34).
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
}
