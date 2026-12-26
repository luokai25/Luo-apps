import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.URL
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val androidNdkVersion = "27.2.12479018"
val manropeGeneratedRes = layout.buildDirectory.dir("generated/manrope/res")
val downloadManropeFont by tasks.registering {
    val fontFile = manropeGeneratedRes.map { it.file("font/manrope.ttf") }
    outputs.file(fontFile)
    doLast {
        val target = fontFile.get().asFile
        if (!target.isFile || target.length() < 10_000L) {
            target.parentFile.mkdirs()
            val fontUrl = URL("https://raw.githubusercontent.com/google/fonts/main/ofl/manrope/Manrope%5Bwght%5D.ttf")
            var lastFailure: Exception? = null
            var downloaded = false
            for (attempt in 0 until 5) {
                val temporary = target.resolveSibling("${target.name}.download")
                try {
                    val connection = fontUrl.openConnection().apply {
                        connectTimeout = 15_000
                        readTimeout = 30_000
                    }
                    connection.getInputStream().use { input ->
                        temporary.outputStream().use { output -> input.copyTo(output) }
                    }
                    check(temporary.isFile && temporary.length() > 10_000L) {
                        "Manrope font download returned an invalid file."
                    }
                    temporary.copyTo(target, overwrite = true)
                    temporary.delete()
                    downloaded = true
                    break
                } catch (failure: Exception) {
                    lastFailure = failure
                    temporary.delete()
                    if (attempt < 4) Thread.sleep(1_000L shl attempt)
                }
            }
            check(downloaded) {
                "Manrope font download failed after 5 attempts: ${lastFailure?.message}"
            }
        }
        check(target.isFile && target.length() > 10_000L) {
            "Manrope font download failed or returned an invalid file."
        }
    }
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
    ndkVersion = androidNdkVersion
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
    sourceSets.getByName("main").res.srcDir(manropeGeneratedRes)
    buildFeatures {
        compose = true
        buildConfig = true
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

/*
 * The ODR Android AAR currently ships libodr_jni.so with roughly 148 MB of
 * DWARF/debug-symbol sections. AGP's built-in strip task reports that it
 * cannot strip this prebuilt library, so remove its DWARF data and non-runtime
 * static symbols after AGP has assembled the native-libs staging tree.
 * Keep this in the release pipeline; never mutate the dependency cache.
 */
tasks.matching { it.name == "stripReleaseDebugSymbols" }.configureEach {
    doLast {
        val ndkHome = listOfNotNull(
            System.getenv("ANDROID_NDK_HOME"),
            System.getenv("ANDROID_NDK_ROOT"),
            System.getenv("ANDROID_SDK_ROOT")?.let { "$it/ndk/$androidNdkVersion" },
            System.getenv("ANDROID_HOME")?.let { "$it/ndk/$androidNdkVersion" }
        ).map(::file).firstOrNull { it.isDirectory }
            ?: error("Android NDK $androidNdkVersion is required to strip release native symbols.")
        val llvmStrip = ndkHome.resolve("toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip")
        check(llvmStrip.isFile) { "NDK llvm-strip was not found at $llvmStrip" }

        val nativeOutput = layout.buildDirectory
            .dir("intermediates/stripped_native_libs/release")
            .get().asFile
        val odrLibraries = nativeOutput.walkTopDown()
            .filter { it.isFile && it.name == "libodr_jni.so" }
            .toList()
        check(odrLibraries.isNotEmpty()) {
            "Could not find libodr_jni.so in the release native-library staging directory: $nativeOutput"
        }

        odrLibraries.forEach { library ->
            providers.exec {
                // Drop DWARF plus non-runtime static symbols; llvm-strip preserves the
                // dynamic symbol table used by JNI name-based method resolution.
            commandLine(llvmStrip.absolutePath, "--strip-debug", "--strip-unneeded", library.absolutePath)
            }.result.get().assertNormalExitValue()
            check(library.length() < 32L * 1024L * 1024L) {
                "ODR native library still contains unexpected debug data after stripping: ${library.length()} bytes"
            }
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(buildLuoMailNative, downloadManropeFont)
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
    // Play Services delivers the Latin OCR model on demand instead of bundling it into every ABI APK.
    // Luo Scanner retains bundled Tesseract ara+eng as its offline fallback.
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.2")
    // Tesseract 5.5.1 Android binding for bundled offline Arabic + English OCR.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    // Pure-Java JavaScript interpreter for restricted in-app code execution (no Java bridge).
    // Embedded interpreter only: runtime artifact omits Rhino shell/debugger tooling.
    implementation("org.mozilla:rhino-runtime:1.7.15.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
