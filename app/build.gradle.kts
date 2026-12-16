import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.net.URL
import java.util.zip.ZipInputStream
import java.util.zip.GZIPOutputStream

val luoInstrumentAssets = layout.buildDirectory.dir("generated/luoInstrumentAssets")
val downloadLuoInstrumentFactorySamples by tasks.registering {
    outputs.dir(luoInstrumentAssets)
    doLast {
        val output = luoInstrumentAssets.get().asFile
        output.deleteRecursively()
        val packs = listOf(
            Triple("meta-piano", "https://github.com/facebookincubator/Meta-open-sound/releases/download/meta-piano-v1.0.0/meta-open-sound-meta-piano-ogg.zip", "systems/instruments/meta-piano"),
            Triple("meta-nylon-guitar", "https://github.com/facebookincubator/Meta-open-sound/releases/download/meta-nylon-guitar-v1.0.0/meta-open-sound-meta-nylon-guitar-ogg.zip", "systems/instruments/meta-nylon-guitar"),
        )
        packs.forEach { (packId, archiveUrl, sourcePath) ->
            val packDir = output.resolve("luo-instruments/$packId")
            val oggDir = packDir.resolve("ogg")
            oggDir.mkdirs()
            val archive = temporaryDir.resolve("$packId.zip")
            URL(archiveUrl).openStream().use { input ->
                archive.outputStream().use { target -> input.copyTo(target) }
            }
            var extracted = 0
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.substringAfterLast('/').endsWith(".ogg", ignoreCase = true)) {
                        val name = entry.name.substringAfterLast('/')
                        require(name.matches(Regex("[A-Za-z0-9_.-]+"))) { "Unsafe sample filename in $packId: $name" }
                        oggDir.resolve(name).outputStream().buffered().use { zip.copyTo(it) }
                        extracted++
                    }
                    zip.closeEntry()
                }
            }
            check(extracted > 0) { "No OGG samples were found in the $packId factory archive." }
            val rawBase = "https://raw.githubusercontent.com/facebookincubator/Meta-open-sound/main/$sourcePath"
            URL("$rawBase/$packId.sfz").openStream().bufferedReader().use { reader ->
                packDir.resolve("map.sfz").writeText(reader.readText())
            }
            URL("$rawBase/LICENSE").openStream().bufferedReader().use { reader ->
                packDir.resolve("LICENSE.txt").writeText(reader.readText())
            }
            packDir.resolve("SOURCE.txt").writeText(
                "Meta Open Sound / $packId\nSource: https://github.com/facebookincubator/Meta-open-sound\n" +
                    "Release archive: $archiveUrl\nFactory samples are bundled with Luo Instruments.\n"
            )
            check(oggDir.listFiles()?.isNotEmpty() == true) { "Factory pack $packId is empty." }
        }
        val wavSamples = output.walkTopDown().filter { it.isFile && it.extension.equals("wav", ignoreCase = true) }.toList()
        wavSamples.forEach { source ->
            val compressed = source.resolveSibling(source.name + "z")
            source.inputStream().buffered().use { input ->
                GZIPOutputStream(compressed.outputStream().buffered()).use { gzip -> input.copyTo(gzip) }
            }
            check(compressed.isFile && compressed.length() > 0L) { "Failed to compress factory sample: ${source.name}" }
            check(source.delete()) { "Failed to remove uncompressed factory sample: ${source.name}" }
        }
        val compressedWavSamples = output.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".wavz", ignoreCase = true) }
            .toList()
        check(compressedWavSamples.size == wavSamples.size) {
            "WAV compression count mismatch: expected ${wavSamples.size}, found ${compressedWavSamples.size}."
        }
        output.walkTopDown().filter { it.isFile && it.extension.equals("sfz", ignoreCase = true) }.forEach { map ->
            // Use a non-special extension so AAPT does not transparently unwrap gzip data.
            // The runtime explicitly inflates .wavz assets into the app cache before SoundPool loads them.
            val mapText = map.readText().replace(Regex("""(?i)\.wav\b"""), ".wavz")
            map.writeText(mapText)
            check(!Regex("""(?i)sample\s*=\s*[^\s]+\.wav\b""").containsMatchIn(mapText)) {
                "SFZ sample paths were not migrated to .wavz: ${map.relativeTo(output)}"
            }
            var defaultPath = ""
            mapText.lineSequence().forEach { line ->
                val clean = line.substringBefore("//").trim()
                Regex("""default_path\s*=\s*([^\s]+)""").find(clean)?.let {
                    defaultPath = it.groupValues[1]
                }
                Regex("""sample\s*=\s*([^\s]+)""").find(clean)?.let { match ->
                    val sample = match.groupValues[1]
                    val mappedFile = File(map.parentFile, defaultPath).resolve(sample).canonicalFile
                    val packagedSource = mappedFile
                    check(packagedSource.toPath().startsWith(map.parentFile.canonicalFile.toPath()) && packagedSource.isFile) {
                        "SFZ sample source is missing after compression: ${map.relativeTo(output)} -> $sample"
                    }
                }
            }
        }
        println("Compressed and verified ${compressedWavSamples.size} lossless WAV samples into gzip assets.")
    }
}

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

downloadLuoInstrumentFactorySamples.configure {
    // Bump when generated asset transformation changes; Gradle otherwise reuses stale raw WAV outputs.
    inputs.property("sampleAssetCompressionVersion", "gzip-v5-piano-guitar-only")
}

val appVersionName = System.getenv("LUO_VERSION_NAME") ?: System.getenv("GITHUB_REF_NAME")?.removePrefix("v") ?: "1.0.0"
val versionParts = appVersionName.split(".", "-", "+").take(3).map { it.toIntOrNull() ?: 0 }
val appVersionCode = (versionParts.getOrElse(0) { 0 } * 1_000_000) + (versionParts.getOrElse(1) { 0 } * 1_000) + versionParts.getOrElse(2) { 0 }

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
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = appVersionCode.coerceAtLeast(1)
        versionName = appVersionName
        val searchApiBaseUrl = System.getenv("LUO_SEARCH_API_BASE_URL") ?: ""
        val escapedSearchApiBaseUrl = searchApiBaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "LUO_SEARCH_API_BASE_URL", "\"$escapedSearchApiBaseUrl\"")
    }
    sourceSets.getByName("main").jniLibs.srcDir(luoMailNativeOutput)
    sourceSets.getByName("main").assets.srcDir(luoInstrumentAssets)
    androidResources {
        noCompress.clear()
        noCompress += "ogg"
    }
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
    dependsOn(downloadLuoInstrumentFactorySamples)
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
    implementation("androidx.webkit:webkit:1.12.1")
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
    // Pure-Java JavaScript interpreter for restricted in-app code execution (no Java bridge).
    implementation("org.mozilla:rhino:1.7.15")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
