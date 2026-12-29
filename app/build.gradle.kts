import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

private class PermanentDownloadException(message: String) : IOException(message)

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun downloadWithRetry(url: URL, destination: File, modelName: String, maxAttempts: Int = 4) {
    val attemptReasons = mutableListOf<String>()
    var lastFailure: IOException? = null

    for (attempt in 1..maxAttempts) {
        destination.delete()
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 30_000
            connection.readTimeout = 90_000
            connection.instanceFollowRedirects = true

            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                val reason = "HTTP $status"
                if (status in 400..499 && status !in setOf(408, 425, 429)) {
                    attemptReasons += "attempt $attempt: $reason (permanent)"
                    throw PermanentDownloadException(
                        "Permanent $reason while downloading OCR model $modelName. Attempts: ${attemptReasons.joinToString("; ")}"
                    )
                }
                throw IOException("$reason while downloading OCR model $modelName.")
            }

            connection.inputStream.use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
            return
        } catch (failure: PermanentDownloadException) {
            destination.delete()
            throw failure
        } catch (failure: IOException) {
            lastFailure = failure
            attemptReasons += "attempt $attempt: ${failure.javaClass.simpleName}: ${failure.message ?: "no message"}"
            destination.delete()
            if (attempt < maxAttempts) Thread.sleep(1_000L shl (attempt - 1))
        } finally {
            connection.disconnect()
        }
    }

    throw IOException(
        "Could not download OCR model $modelName after $maxAttempts attempts. Attempts: ${attemptReasons.joinToString("; ")}",
        lastFailure
    )
}


android {
    namespace = "ai.tesltec.app"
    compileSdk = 36

    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "ai.tesltec.app"
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 2
        versionName = "0.1.1-alpha02"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild { cmake { cppFlags += listOf("-std=c++17") } }
    }

    // Release signing is enabled only when the CI-provided private keystore is present.
    val releaseStoreFile = System.getenv("TESLTEC_UPLOAD_STORE_FILE")
    val releaseStorePassword = System.getenv("TESLTEC_UPLOAD_STORE_PASSWORD")
    val releaseKeyAlias = System.getenv("TESLTEC_UPLOAD_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("TESLTEC_UPLOAD_KEY_PASSWORD")
    val releaseSigningReady = listOf(
        releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword
    ).all { !it.isNullOrBlank() }

    if (releaseSigningReady) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }

    buildTypes {
        getByName("debug") {
            // AGP's debug variant otherwise builds llama.cpp/ggml without optimisation, which makes
            // inference many times slower. Kotlin stays debuggable; only native code is optimised.
            externalNativeBuild { cmake { arguments += "-DCMAKE_BUILD_TYPE=Release" } }
        }
        getByName("release") {
            isMinifyEnabled = false
            if (releaseSigningReady) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures { compose = true }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // Extract the PRoot ELF payload into nativeLibraryDir. Android 10+ blocks
    // execve() from writable filesDir for modern target SDKs.
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":tools"))
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}


val tessdataFastRevision = "87416418657359cb625c412a48b6e1d6d41c29bd"
val bundledOcrModels = listOf(
    Triple("eng.traineddata", 4_113_088L, "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2"),
    Triple("fas.traineddata", 431_500L, "db1c0a91208aff00d3cf1ed2c1d23f76419afd5f024688b4f71adc3f2ce4a505")
)
private val generatedOcrAssets = layout.buildDirectory.dir("generated/ocr-assets")

android.sourceSets.getByName("main").assets.srcDir(generatedOcrAssets)

val prepareOcrModels = tasks.register("prepareOcrModels") {
    inputs.property("tessdataFastRevision", tessdataFastRevision)
    outputs.dir(generatedOcrAssets)
    doLast {
        val tessdataDir = File(generatedOcrAssets.get().asFile, "tessdata")
        check(tessdataDir.mkdirs() || tessdataDir.isDirectory) {
            "Could not create the generated OCR tessdata directory."
        }
        bundledOcrModels.forEach { (name, expectedSize, expectedSha256) ->
            val destination = File(tessdataDir, name)
            if (!destination.exists() || destination.length() != expectedSize ||
                runCatching { sha256(destination) }.getOrNull() != expectedSha256
            ) {
                val temporary = File(tessdataDir, "$name.download")
                val url = URL("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/$tessdataFastRevision/$name")
                downloadWithRetry(url, temporary, name)

                check(temporary.length() == expectedSize && sha256(temporary) == expectedSha256) {
                    "OCR model integrity check failed for $name."
                }
                if (destination.exists()) check(destination.delete()) {
                    "Could not replace the invalid OCR model $name."
                }
                check(temporary.renameTo(destination)) {
                    "Could not install the verified OCR model $name."
                }
            }
        }
    }
}

tasks.named("preBuild").configure { dependsOn(prepareOcrModels) }
