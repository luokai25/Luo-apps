import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream
import java.util.zip.GZIPOutputStream

val luoInstrumentAssets = layout.buildDirectory.dir("generated/luoInstrumentAssets")
val vcslCommit = "c1ea7bcc3c7309650ab0da9d15c9cd1fbc4a4c7e"
val vcslMarimbaSamples = listOf(
            "Marimba_hit_Outrigger_B2_loud_01.wav" to "e3b63f301191c679cea1eaa61a99d3baa9c3fbfe",
            "Marimba_hit_Outrigger_B2_med_01.wav" to "c936311bb0a094e7a6625f3c8a4914754242583d",
            "Marimba_hit_Outrigger_B2_soft_01.wav" to "a8d92ac62a6008d29c60d6fb39674f77cfe6ca57",
            "Marimba_hit_Outrigger_B4_loud_01.wav" to "cf36d9cae6614613c17069accbaa46594846c113",
            "Marimba_hit_Outrigger_B4_med_01.wav" to "9393bece679f9d698a8b8acf81be463c07247576",
            "Marimba_hit_Outrigger_B4_soft_01.wav" to "e6935a398d8cec04a8e23c58c78d44a9ac066620",
            "Marimba_hit_Outrigger_C2_loud_01.wav" to "155e036d3aa04fba9d3389e2cdf3accec9842e01",
            "Marimba_hit_Outrigger_C2_med_01.wav" to "8d18c94d5945941574e44563a60908d9f8c11430",
            "Marimba_hit_Outrigger_C2_soft_01.wav" to "f5411b5221bb5edf59430031c827251b87ff3f5c",
            "Marimba_hit_Outrigger_C4_loud_01.wav" to "fe3ec22b99ed4afdd007d0107d925669e7e1d4c9",
            "Marimba_hit_Outrigger_C4_med_01.wav" to "85c657dd0a8f58808efad5e9184d5b9124285512",
            "Marimba_hit_Outrigger_C4_soft_01.wav" to "6ccd29800db58963dd91136ea426b895d703bb22",
            "Marimba_hit_Outrigger_C6_loud_01.wav" to "aa3b9670477cf7d6825cb9e6e3c9446acffa95ee",
            "Marimba_hit_Outrigger_C6_med_01.wav" to "f5c95434f42f07fecdbd4f3e3a6a737d81cdd45a",
            "Marimba_hit_Outrigger_C6_soft_01.wav" to "87474094e8bb8834cb656645f99bd34eb2f241cb",
            "Marimba_hit_Outrigger_F1_loud_01.wav" to "cc5b73c4c0b50ca64a0c484f17d37e825957de50",
            "Marimba_hit_Outrigger_F1_med_01.wav" to "21df93be7915e72dabe9189001262c62b436355f",
            "Marimba_hit_Outrigger_F1_soft_01.wav" to "b275da060dd37cfc2f2d00c2a86d7f0c3a045ad8",
            "Marimba_hit_Outrigger_F3_loud_01.wav" to "646d1490ead56eaf0db10c96ac352c80d3275736",
            "Marimba_hit_Outrigger_F3_med_01.wav" to "2c74c56eba169268ec3e74bc2de31fb282716a58",
            "Marimba_hit_Outrigger_F3_soft_01.wav" to "520e49115bc66a7f3a57a09ba8999abd02e7a7b0",
            "Marimba_hit_Outrigger_F5_loud_01.wav" to "fadca10c6d332115fa9f586cc37245a008a8a859",
            "Marimba_hit_Outrigger_F5_med_01.wav" to "215d4dfb83636c70a5997ac65cb3acf201c53dc5",
            "Marimba_hit_Outrigger_F5_soft_01.wav" to "224aabf1687b4eabb9bdd2ddac75683220a901a1",
            "Marimba_hit_Outrigger_G2_loud_01.wav" to "b73a4b8febfdeb8e86ab13edabd1e663caebd378",
            "Marimba_hit_Outrigger_G2_med_01.wav" to "f27193e84ff36d8c16ddc4a59bc89acc79d426ae",
            "Marimba_hit_Outrigger_G2_soft_01.wav" to "0f80a5f6acd14427015b71b62a6ce9ab9177ddfb",
            "Marimba_hit_Outrigger_G4_loud_01.wav" to "3c6ea81532f6924112581140e8f530e6cc45739d",
            "Marimba_hit_Outrigger_G4_med_01.wav" to "be84c27de4fea671b78c82591aa6d6f98c06619e",
            "Marimba_hit_Outrigger_G4_soft_01.wav" to "2aa39578faced00688851f5705857170aa656055"
)
val vcslDarbukaSamples = listOf(
            "Darbuka_1_hit_vl1_rr1.wav" to "2fff6fabad83af96915d42ba49acf4c4974660c7",
            "Darbuka_1_hit_vl1_rr2.wav" to "a3bf8cdd9b19f568f76296ae74aa03ed50cee5a0",
            "Darbuka_1_hit_vl2_rr1.wav" to "3d649d5d643ff1be9df55322e6babfbf95eb671c",
            "Darbuka_1_hit_vl2_rr2.wav" to "87b6a617f788153000779be0bd3ee4b0631734a8",
            "Darbuka_2_hit_vl1_rr1.wav" to "26615d39a241c80321ea23d30d3b94dd4965fc0a",
            "Darbuka_2_hit_vl1_rr2.wav" to "6d9cd1d5df968343be0903b2f98273815b0ec28d",
            "Darbuka_2_hit_vl2_rr1.wav" to "dfe1a99231d1bf3ac9fdc782c27e010e840b3efb",
            "Darbuka_2_hit_vl2_rr2.wav" to "2efcc10161913699627e3069aece67d4fd2bb5f7",
            "Darbuka_3_hit_vl1_rr1.wav" to "faaa4121344eb518874bb44d82eb85595ffb95b2",
            "Darbuka_3_hit_vl1_rr2.wav" to "5e2063611823a3dcd1cf720634ef7ad6533a64b5",
            "Darbuka_3_hit_vl2_rr1.wav" to "718228b0c3be6042359c21d7703017cc6c57de83",
            "Darbuka_3_hit_vl2_rr2.wav" to "e1937bb2321212b339af46ad82c8efa328d5461a",
            "Darbuka_4_hit_vl1_rr1.wav" to "fce89433d5620c5766010dcfa8b23f7ede6c9a17",
            "Darbuka_4_hit_vl1_rr2.wav" to "033331180d6de4f1ec8c2e1a106eac57a90be5d7",
            "Darbuka_4_hit_vl2_rr1.wav" to "fc179d5d5c76b4a93d4d2cb29a664da14d4bbde8",
            "Darbuka_4_hit_vl2_rr2.wav" to "1b44ea0a82eb0ca6d584fb78ee24f87196d42cff",
            "Darbuka_5_hit_vl1_rr1.wav" to "a26b08a3ebb9b1c81e371a6f1d34fc8c45682868",
            "Darbuka_5_hit_vl1_rr2.wav" to "3b5ef56004ecc9747b3546f67f79175f68ce4094",
            "Darbuka_5_hit_vl2_rr1.wav" to "a02b1f7d5b9f8274be5efec3aed31de0eb6e19af",
            "Darbuka_5_hit_vl2_rr2.wav" to "ad6e359c4b0dbed0eff0ea1e9b2f2d6f60faf8a8"
)

val downloadLuoInstrumentFactorySamples by tasks.registering {
    outputs.dir(luoInstrumentAssets)
    doLast {
        val output = luoInstrumentAssets.get().asFile
        output.deleteRecursively()
        val packs = listOf(
            Triple("meta-piano", "https://github.com/facebookincubator/Meta-open-sound/releases/download/meta-piano-v1.0.0/meta-open-sound-meta-piano-ogg.zip", "systems/instruments/meta-piano"),
            Triple("meta-nylon-guitar", "https://github.com/facebookincubator/Meta-open-sound/releases/download/meta-nylon-guitar-v1.0.0/meta-open-sound-meta-nylon-guitar-ogg.zip", "systems/instruments/meta-nylon-guitar"),
            Triple("meta-steel-guitar", "https://github.com/facebookincubator/Meta-open-sound/releases/download/meta-steel-guitar-v1.0.0/meta-open-sound-meta-steel-guitar-ogg.zip", "systems/instruments/meta-steel-guitar")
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
        val vcsBase = "https://raw.githubusercontent.com/sgossner/VCSL/$vcslCommit"
        fun downloadAndVerifyVcsFile(url: String, destination: java.io.File, expectedGitSha: String) {
            destination.parentFile.mkdirs()
            val connection = URL(url).openConnection().apply {
                connectTimeout = 20_000
                readTimeout = 120_000
            }
            connection.getInputStream().use { input ->
                destination.outputStream().buffered().use { target -> input.copyTo(target) }
            }
            val digest = MessageDigest.getInstance("SHA-1")
            digest.update("blob ${destination.length()}".toByteArray(Charsets.UTF_8))
            digest.update(byteArrayOf(0))
            destination.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            check(actual == expectedGitSha) { "VCSL source checksum mismatch for ${destination.name}: expected $expectedGitSha, got $actual" }
        }
        val vcsLicense = output.resolve("luo-instruments/vcsl/LICENSE.txt")
        downloadAndVerifyVcsFile("$vcsBase/LICENSE", vcsLicense, "0e259d42c996742e9e3cba14c677129b2c1b6311")
        val vcsExecutor = Executors.newFixedThreadPool(6)
        try {
            fun installVcsPack(
                packId: String,
                sourcePath: String,
                sampleManifest: List<Pair<String, String>>,
                mapText: String
            ) {
                val packDir = output.resolve("luo-instruments/$packId")
                val wavDir = packDir.resolve("wav")
                wavDir.mkdirs()
                val futures = sampleManifest.map { (fileName, expectedSha) ->
                    vcsExecutor.submit {
                        downloadAndVerifyVcsFile("$vcsBase/$sourcePath/$fileName", wavDir.resolve(fileName), expectedSha)
                    }
                }
                futures.forEach { it.get() }
                packDir.resolve("map.sfz").writeText(mapText)
                packDir.resolve("LICENSE.txt").writeBytes(vcsLicense.readBytes())
                packDir.resolve("SOURCE.txt").writeText(buildString {
                    appendLine("Versilian Community Sample Library / $packId")
                    appendLine("Source: https://github.com/sgossner/VCSL")
                    appendLine("Commit: $vcslCommit")
                    appendLine("License: CC0-1.0")
                    appendLine("Only the curated sample files listed in the Luo Apps build manifest are bundled.")
                })
                check(wavDir.listFiles()?.size == sampleManifest.size) { "VCSL pack $packId is incomplete." }
            }
            val marimbaRoots = listOf(
                Triple("F1", 29, 21..32), Triple("C2", 36, 33..39), Triple("G2", 43, 40..45),
                Triple("B2", 47, 46..50), Triple("F3", 53, 51..56), Triple("C4", 60, 57..63),
                Triple("G4", 67, 64..69), Triple("B4", 71, 70..74), Triple("F5", 77, 75..80),
                Triple("C6", 84, 81..108)
            )
            val marimbaLayers = listOf(Triple("soft", 1, 42), Triple("med", 43, 85), Triple("loud", 86, 127))
            val marimbaMap = buildString {
                appendLine("<control>")
                appendLine("default_path=wav/")
                marimbaLayers.forEach { layer ->
                    appendLine()
                    appendLine("<group> lovel=${layer.second} hivel=${layer.third}")
                    marimbaRoots.forEach { root ->
                        appendLine("<region> lokey=${root.third.first} hikey=${root.third.last} pitch_keycenter=${root.second} sample=Marimba_hit_Outrigger_${root.first}_${layer.first}_01.wav")
                    }
                }
            }
            val darbukaMap = buildString {
                appendLine("<control>")
                appendLine("default_path=wav/")
                listOf(Triple("vl1", 1, 63), Triple("vl2", 64, 127)).forEach { layer ->
                    appendLine()
                    appendLine("<group> lovel=${layer.second} hivel=${layer.third}")
                    for (hit in 1..5) {
                        val note = 48 + (hit - 1) * 3
                        for (roundRobin in 1..2) {
                            appendLine("<region> key=$note sample=Darbuka_${hit}_hit_${layer.first}_rr${roundRobin}.wav")
                        }
                    }
                }
            }
            installVcsPack("vcsl-marimba", "Idiophones/Struck%20Idiophones/Marimba", vcslMarimbaSamples, marimbaMap)
            installVcsPack("vcsl-darbuka", "Membranophones/Struck%20Membranophones/Darbuka", vcslDarbukaSamples, darbukaMap)
        } finally {
            vcsExecutor.shutdownNow()
        }
        val wavSamples = output.walkTopDown().filter { it.isFile && it.extension.equals("wav", ignoreCase = true) }.toList()
        wavSamples.forEach { source ->
            val compressed = source.resolveSibling(source.name + ".gz")
            source.inputStream().buffered().use { input ->
                GZIPOutputStream(compressed.outputStream().buffered()).use { gzip -> input.copyTo(gzip) }
            }
            check(compressed.isFile && compressed.length() > 0L) { "Failed to compress factory sample: ${source.name}" }
            check(source.delete()) { "Failed to remove uncompressed factory sample: ${source.name}" }
        }
        val compressedWavSamples = output.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".wav.gz", ignoreCase = true) }
            .toList()
        check(compressedWavSamples.size == wavSamples.size) {
            "WAV compression count mismatch: expected ${wavSamples.size}, found ${compressedWavSamples.size}."
        }
        output.walkTopDown().filter { it.isFile && it.extension.equals("sfz", ignoreCase = true) }.forEach { map ->
            // AAPT strips the .gz suffix when packaging gzip assets. Keep SFZ paths as .wav;
            // Android's AssetManager exposes the packaged asset under that original name.
            val mapText = map.readText()
            check(!mapText.contains(".wav.gz", ignoreCase = true)) {
                "SFZ maps must use .wav paths because AAPT removes the .gz suffix: ${map.relativeTo(output)}"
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
                    val packagedSource = if (sample.endsWith(".wav", ignoreCase = true)) {
                        File(mappedFile.path + ".gz")
                    } else mappedFile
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
    inputs.property("sampleAssetCompressionVersion", "gzip-v3-aapt-strips-gz-suffix")
    inputs.property("vcslCommit", vcslCommit)
    inputs.property("vcslSampleManifest", (vcslMarimbaSamples + vcslDarbukaSamples).joinToString("|") { "${it.first}:${it.second}" })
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
