import java.io.OutputStream
import java.net.URI
import java.security.DigestInputStream
import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ndkRelease = "28.2.13676358"
val minimumApi = 26

android {
    namespace = "io.github.sh_bd.kothaboard"
    compileSdk = 36
    ndkVersion = ndkRelease

    defaultConfig {
        applicationId = "io.github.sh_bd.kothaboard"
        minSdk = minimumApi
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // Stored as they are, so the app can read them through a file descriptor.
        noCompress += "model"
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

// Builds the Rust library for every ABI the app ships.
abstract class CargoBuild : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val workspace: DirectoryProperty

    @get:Internal
    abstract val cargoTarget: DirectoryProperty

    @get:Internal
    abstract val ndk: DirectoryProperty

    @get:Input
    abstract val ndkVersion: Property<String>

    @get:Input
    abstract val minSdk: Property<Int>

    // ABI to Rust target.
    @get:Input
    abstract val abis: MapProperty<String, String>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @get:Inject
    abstract val exec: ExecOperations

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun build() {
        val host = if (System.getProperty("os.name").startsWith("Mac")) "darwin-x86_64" else "linux-x86_64"
        val compilers = ndk.get().asFile.resolve("toolchains/llvm/prebuilt/$host/bin")
        check(compilers.isDirectory) { "NDK ${ndkVersion.get()} is missing: $compilers" }
        // Android Studio does not always see the shell's PATH.
        val cargo = File(cargoHome(), "bin/cargo").takeIf(File::canExecute)?.path ?: "cargo"
        val targets = abis.get()
        exec.exec {
            workingDir(workspace.get())
            commandLine(cargo, "build", "--release", "--locked", "--package", "kothaboard-android")
            args("--target-dir", cargoTarget.get().asFile.path)
            // These would silently replace the per-target flags below.
            environment.remove("RUSTFLAGS")
            environment.remove("CARGO_ENCODED_RUSTFLAGS")
            // Keeps the path of the home folder out of the library.
            val remap = "--remap-path-prefix=${cargoHome()}=/cargo"
            targets.values.forEach { target ->
                args("--target", target)
                val variable = "CARGO_TARGET_${target.uppercase().replace('-', '_')}"
                val clang = target.replace("armv7-", "armv7a-")
                environment("${variable}_LINKER", compilers.resolve("$clang${minSdk.get()}-clang").path)
                // TinyASR's 32-bit ARM code is NEON assembly.
                val neon = if (target.startsWith("armv7")) listOf("-Ctarget-feature=+neon") else emptyList()
                // The build ID tells which library a crash report is about.
                val flags = listOf("-Clink-arg=-Wl,-z,max-page-size=16384", "-Clink-arg=-Wl,--build-id", remap) + neon
                environment.remove("${variable}_RUSTFLAGS")
                // A list, because Cargo splits the environment variable at spaces.
                args("--config", "target.$target.rustflags=[${flags.joinToString { "'$it'" }}]")
            }
        }
        files.sync {
            into(output)
            targets.forEach { (abi, target) ->
                from(cargoTarget.file("$target/release/libkothaboard.so")) { into(abi) }
            }
        }
    }

    private fun cargoHome() = System.getenv("CARGO_HOME") ?: "${System.getProperty("user.home")}/.cargo"
}

// Downloads the speech models shipped inside the APK and checks them against known hashes.
abstract class DownloadModels : DefaultTask() {
    @get:Input
    abstract val baseUrl: Property<String>

    // Asset name to "remote file, SHA-256".
    @get:Input
    abstract val models: MapProperty<String, List<String>>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    // Survives "clean" so the models are not fetched again.
    @get:Internal
    abstract val cache: DirectoryProperty

    @TaskAction
    fun download() {
        val folder = cache.get().asFile.apply { mkdirs() }
        output.get().asFile.deleteRecursively()
        models.get().forEach { (asset, source) ->
            val (remote, hash) = source
            val cached = folder.resolve(hash)
            if (!cached.exists() || sha256(cached) != hash) {
                val partial = folder.resolve("$hash.part")
                logger.lifecycle("Downloading $remote")
                val connection = URI("${baseUrl.get()}/$remote").toURL().openConnection().apply {
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                }
                connection.getInputStream().use { input -> partial.outputStream().use(input::copyTo) }
                check(sha256(partial) == hash) { "$remote does not match its SHA-256" }
                check(partial.renameTo(cached)) { "Cannot save $cached" }
            }
            cached.copyTo(output.get().asFile.resolve(asset), overwrite = true)
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(file.inputStream().buffered(), digest).use { it.copyTo(OutputStream.nullOutputStream()) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TIMEOUT_MS = 30_000
    }
}

val repository = rootProject.layout.projectDirectory.dir("..")

val cargoBuild = tasks.register<CargoBuild>("cargoBuild") {
    workspace = repository
    sources.from(
        repository.files("Cargo.toml", "Cargo.lock", "rust-toolchain.toml"),
        fileTree(repository.dir("core")) { exclude("**/target/**", "examples/**") },
        fileTree(repository.dir("vendor")),
        fileTree(repository.dir("android/native")) { exclude("**/target/**") },
    )
    cargoTarget = layout.buildDirectory.dir("cargo")
    ndk = androidComponents.sdkComponents.ndkDirectory
    ndkVersion = ndkRelease
    minSdk = minimumApi
    abis = mapOf(
        "arm64-v8a" to "aarch64-linux-android",
        "armeabi-v7a" to "armv7-linux-androideabi",
        "x86_64" to "x86_64-linux-android",
    )
}

val downloadModels = tasks.register<DownloadModels>("downloadModels") {
    baseUrl = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/a0af25f631486ab93cc7dcc692123e968d31830d/models"
    models = mapOf(
        "en-ru-uk.model" to listOf("en-ru-uk.tzf.gz", "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53"),
        "bn.model" to listOf("bn.tzf.gz", "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791"),
        "silero_vad.model" to listOf("silero_vad.onnx.gz", "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"),
    )
    cache = gradle.gradleUserHomeDir.resolve("caches/kothaboard-models")
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoBuild, CargoBuild::output)
        variant.sources.assets?.addGeneratedSourceDirectory(downloadModels, DownloadModels::output)
    }
}
