import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

plugins { id("com.android.application") version "9.0.0" }

val sherpaAar = rootProject.layout.buildDirectory.file("dependencies/sherpa-onnx-2.0.4.aar")
val prepareSherpaOnnx by tasks.registering {
    val offline = gradle.startParameter.isOffline
    val artifact = sherpaAar
    val size = 58_117_176L
    val sha256 = "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc"
    outputs.file(artifact)
    inputs.property("sha256", sha256)
    doLast {
        fun valid(file: File): Boolean {
            if (!file.isFile || file.length() != size) return false
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) } == sha256
        }
        val target = artifact.get().asFile
        if (valid(target)) return@doLast
        check(!offline) { "Run prepareSherpaOnnx online once to cache the official sherpa-onnx Android library." }
        target.parentFile.mkdirs()
        val partial = File(target.parentFile, "${target.name}.part")
        try {
            val connection = URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar")
                .toURL().openConnection().apply {
                    connectTimeout = 30_000
                    readTimeout = 60_000
                }
            connection.getInputStream().use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        written += count
                        check(written <= size) { "The sherpa-onnx Android download is larger than expected." }
                        output.write(buffer, 0, count)
                    }
                }
            }
            check(valid(partial)) { "The sherpa-onnx Android library failed verification." }
            Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            partial.delete()
        }
    }
}

dependencies {
    implementation(files(sherpaAar).builtBy(prepareSherpaOnnx))
}

android {
    namespace = "ir.hesabyar.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    ndkVersion = "28.2.13676358"
    packaging {
        jniLibs.excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    defaultConfig {
        applicationId = "ir.hesabyar.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 14
        versionName = "1.3.9"
        testInstrumentationRunner = "ir.hesabyar.app.AppChecks"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild {
            cmake {
                providers.gradleProperty("assistantNativeSources").orNull?.let {
                    arguments += listOf("-DFETCHCONTENT_SOURCE_DIR_LLAMA=$it/llama", "-DFETCHCONTENT_SOURCE_DIR_WHISPER=$it/whisper")
                }
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
