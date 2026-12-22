import org.jetbrains.kotlin.gradle.dsl.JvmTarget
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val luoMailNativeOutput = layout.buildDirectory.dir("generated/luoMailJniLibs")
val buildLuoMailNative by tasks.registering(Exec::class) {
    workingDir(rootProject.file("engine/luo-engine"))
    commandLine(
        "cargo", "ndk",
        "-t", "arm64-v8a",
        "-t", "armeabi-v7a",
        "-t", "x86_64",
        "-o", luoMailNativeOutput.get().asFile.absolutePath,
        "build", "--release", "-p", "luo_mail_account_trust_android"
    )
    inputs.files(
        rootProject.file("engine/luo-engine/Cargo.toml"),
        rootProject.file("engine/luo-engine/Cargo.lock"),
        fileTree(rootProject.file("engine/luo-engine/crates/luo_mail_account_trust")),
        fileTree(rootProject.file("engine/luo-engine/crates/luo_mail_account_trust_android"))
    )
    outputs.dir(luoMailNativeOutput)
}

val appVersionName = System.getenv("LUO_VERSION_NAME") ?: System.getenv("GITHUB_REF_NAME")?.removePrefix("v") ?: "1.0.0"
val versionParts = appVersionName.split(".", "-", "+").take(3).map { it.toIntOrNull() ?: 0 }
val appVersionCode = (versionParts.getOrElse(0) { 0 } * 1_000_000) + (versionParts.getOrElse(1) { 0 } * 1_000) + versionParts.getOrElse(2) { 0 }
val enableLuoAbiSplits = providers.gradleProperty("luoAbiSplits").orNull == "true"

android {
    val releaseStorePath = System.getenv("LUO_KEYSTORE_PATH")
    val releaseStorePassword = System.getenv("LUO_KEYSTORE_PASSWORD")
    val releaseKeyAlias = System.getenv("LUO_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("LUO_KEY_PASSWORD")

    signingConfigs {
        if (!releaseStorePath.isNullOrBlank() && !releaseStorePassword.isNullOrBlank() &&
            !releaseKeyAlias.isNullOrBlank() && !releaseKeyPassword.isNullOrBlank()) {
            create("release") {
                storeFile = file(releaseStorePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }
    namespace = "com.luo.apps"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.luo.apps"
        minSdk = 26
        targetSdk = 35
        ndk {
            if (!enableLuoAbiSplits) {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
            }
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = appVersionCode.coerceAtLeast(1)
        versionName = appVersionName
        val searchApiBaseUrl = System.getenv("LUO_SEARCH_API_BASE_URL") ?: ""
        val escapedSearchApiBaseUrl = searchApiBaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "LUO_SEARCH_API_BASE_URL", "\"$escapedSearchApiBaseUrl\"")
    }
    splits {
        abi {
            isEnable = enableLuoAbiSplits
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }
    sourceSets.getByName("main").jniLibs.srcDir(luoMailNativeOutput)
    buildFeatures {
        compose = true
        buildConfig = true
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (!releaseStorePath.isNullOrBlank() && !releaseStorePassword.isNullOrBlank() &&
                !releaseKeyAlias.isNullOrBlank() && !releaseKeyPassword.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

tasks.named("preBuild").configure {
    dependsOn(buildLuoMailNative)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.webkit:webkit:1.12.1")
    // MPL-2.0 native document engine: OOXML/ODF editing, PDF markup/page operations and previews.
    implementation("app.opendocument:odr-core-android:7.15.1")
    // Apache-2.0 PDFBox Android fork with additional parser hardening.
    implementation("com.dineshdev:pdfbox-android:2.0.27.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-extensions:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("androidx.camera:camera-video:1.7.0")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-ui:1.6.1")
    implementation("androidx.media3:media3-transformer:1.6.1")
    implementation("androidx.media3:media3-session:1.6.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    // ZXing Core: QR encoding/decoding primitives, Apache-2.0.
    implementation("com.google.zxing:core:3.5.4")
    // Fast on-device Latin-script OCR option for Luo MD Scanner.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Tesseract 5.5.1 Android binding for bundled offline Arabic + English OCR.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    // Pure-Java JavaScript interpreter for restricted in-app code execution (no Java bridge).
    implementation("org.mozilla:rhino:1.7.15")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
