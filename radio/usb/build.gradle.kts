// SPDX-License-Identifier: GPL-2.0-or-later
import com.altnautica.gcs.buildlogic.AdosSdk

plugins {
    alias(libs.plugins.ados.android.library)
}

android {
    ndkVersion = AdosSdk.NDK
    defaultConfig {
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures { aidl = true }
}

// libados_radiod.so, the RTL8812EU driver the :radio process loads: taken
// prebuilt from `ados.radiodJniLibs` (arm64-v8a/ and x86_64/), or built from
// the radio driver checkout at `ados.radiodDir` (default: ADOSRadioDriver
// beside this repository) with `ados.radiodToolchain` as its Rust toolchain
// when set. The build script runs under `ados.bash`, default Git for
// Windows' bash on Windows (the system `bash` there is WSL's, which does not
// see this environment) and `bash` elsewhere.
abstract class BuildRadiod : Exec() {
    @get:OutputDirectory
    abstract val outDir: DirectoryProperty
}

val prebuiltRadiod = providers.gradleProperty("ados.radiodJniLibs")
val radiodDir = providers.gradleProperty("ados.radiodDir")
    .orElse(rootProject.layout.projectDirectory.dir("../ADOSRadioDriver").asFile.path)
val radiodToolchain = providers.gradleProperty("ados.radiodToolchain")
val bash = providers.gradleProperty("ados.bash").orElse(
    providers.environmentVariable("ProgramFiles")
        .map { "$it/Git/bin/bash.exe" }
        .filter { System.getProperty("os.name").startsWith("Windows") && File(it).exists() }
        .orElse("bash"),
)

androidComponents.onVariants { variant ->
    val jni = variant.sources.jniLibs ?: return@onVariants
    if (prebuiltRadiod.isPresent) {
        jni.addStaticSourceDirectory(prebuiltRadiod.get())
        return@onVariants
    }
    val ndk = androidComponents.sdkComponents.ndkDirectory
    val build = tasks.register<BuildRadiod>("buildRadiod${variant.name.replaceFirstChar { it.uppercase() }}") {
        description = "Builds libados_radiod.so for every ABI from the radio driver checkout."
        val dir = file(radiodDir.get())
        workingDir(dir)
        inputs.files(
            fileTree(dir) { include("crates/**/*.rs", "crates/**/Cargo.toml", "Cargo.toml", "Cargo.lock", "scripts/build-android.sh") },
        )
        radiodToolchain.orNull?.let { environment("RUSTUP_TOOLCHAIN", it) }
        commandLine(bash.get(), "scripts/build-android.sh")
        argumentProviders.add(CommandLineArgumentProvider { listOf(outDir.get().asFile.absolutePath) })
        environment("ANDROID_NDK_HOME", ndk.get().asFile.absolutePath)
    }
    jni.addGeneratedSourceDirectory(build, BuildRadiod::outDir)
}

dependencies {
    implementation(libs.androidx.core.ktx)
}
