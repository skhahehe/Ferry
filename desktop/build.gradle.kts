import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

// ───────────── The Rust engine (core-rs), built and bound with UniFFI ─────────────

val coreDir = rootProject.layout.projectDirectory.dir("core-rs")
val os: String = System.getProperty("os.name").lowercase()
val arch: String = System.getProperty("os.arch").lowercase().let { if (it == "amd64" || it == "x86_64") "x86-64" else if (it == "arm64") "aarch64" else it }
val libFile = when {
    os.contains("mac") -> "libferry_core.dylib"
    os.contains("win") -> "ferry_core.dll"
    else -> "libferry_core.so"
}
// Where JNA looks for a native library on the classpath.
val jnaPrefix = when {
    os.contains("mac") -> "darwin-$arch"
    os.contains("win") -> "win32-$arch"
    else -> "linux-$arch"
}
val cargo = System.getenv("CARGO") ?: "cargo"
val generatedKotlin = layout.buildDirectory.dir("generated/uniffi")
val nativeResources = layout.buildDirectory.dir("generated/native")

val cargoBuild by tasks.registering(Exec::class) {
    description = "Builds the Rust engine for this computer."
    workingDir = coreDir.asFile
    commandLine(cargo, "build", "--release", "--lib")
    inputs.dir(coreDir.dir("src"))
    inputs.file(coreDir.file("Cargo.toml"))
    outputs.file(coreDir.file("target/release/$libFile"))
}

val uniffiBindings by tasks.registering(Exec::class) {
    description = "Generates Kotlin bindings for the engine."
    dependsOn(cargoBuild)
    workingDir = coreDir.asFile
    commandLine(
        cargo, "run", "--quiet", "--features", "bindgen", "--bin", "uniffi-bindgen", "--",
        "generate", "--library", "target/release/$libFile", "--language", "kotlin", "--no-format",
        "--out-dir", generatedKotlin.get().asFile.absolutePath,
    )
    inputs.file(coreDir.file("target/release/$libFile"))
    outputs.dir(generatedKotlin)
}

val copyNativeLib by tasks.registering(Copy::class) {
    dependsOn(cargoBuild)
    from(coreDir.file("target/release/$libFile"))
    into(nativeResources.map { it.dir(jnaPrefix) })
}

sourceSets.main {
    kotlin.srcDir(generatedKotlin)
    resources.srcDir(nativeResources)
}
tasks.named("compileKotlin") { dependsOn(uniffiBindings) }
tasks.named("processResources") { dependsOn(copyNativeLib) }

// ───────────── The app ─────────────

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.jna)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(libs.junit)
    testImplementation(compose.desktop.uiTestJUnit4)
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

compose.desktop {
    application {
        mainClass = "app.ferry.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Ferry"
            packageVersion = "1.0.0"
            description = "Save WhatsApp from an iPhone and put it on another"
            macOS { bundleID = "app.ferry.desktop" }
        }
    }
}
