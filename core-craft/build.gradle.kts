plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val craftProfile = providers.gradleProperty("hearth.craftRelease")
    .map { if (it == "true") "release" else "dev" }
    .orElse("dev")
val craftOutput = layout.buildDirectory.dir(
    craftProfile.map { if (it == "release") "generated/craft-release" else "generated/craft" },
)
val craftNdk = "${System.getenv("ANDROID_HOME") ?: "${System.getProperty("user.home")}/Library/Android/sdk"}/ndk/27.0.12077973"
// The GitHub debug runtime supplies the UniFFI library only. Always build
// the separate snapshot bridge, including when buildCraftNative is excluded.
val craftExtrasOutput = layout.buildDirectory.dir(craftProfile.map { "generated/craft-extras-$it" })
val buildCraftExtras = tasks.register<Exec>("buildCraftExtras") {
    inputs.files(rootProject.fileTree("backends/craft-extras") { exclude("**/target/**") })
    inputs.file(rootProject.file("scripts/build-craft-extras.py"))
    inputs.property("craftProfile", craftProfile)
    inputs.property("craftNdk", craftNdk)
    outputs.dir(craftExtrasOutput)
    commandLine("python3", rootProject.file("scripts/build-craft-extras.py"),
        "--ndk", craftNdk,
        "--output", craftExtrasOutput.get().asFile,
        "--profile", craftProfile.get())
}
val verifyCraftSources = tasks.register<Exec>("verifyCraftSources") {
    commandLine("python3", rootProject.file("scripts/craft-backends.py"), "verify")
    // No outputs: verify pinned checkouts and dirtiness even when native artifacts are cached.
}
val buildCraftNative = tasks.register<Exec>("buildCraftNative") {
    dependsOn(verifyCraftSources)
    inputs.files(rootProject.fileTree("backends/craft-native") { exclude("**/target/**") })
    inputs.file(rootProject.file("backends/craft/sources.lock.json"))
    inputs.file(rootProject.file("scripts/build-craft-backends.py"))
    inputs.property("craftProfile", craftProfile)
    outputs.dir(craftOutput)
    commandLine("python3", rootProject.file("scripts/build-craft-backends.py"),
        "--ndk", craftNdk,
        "--output", craftOutput.get().asFile,
        "--profile", craftProfile.get())
}

android {
    namespace = "dev.hearth.craft"
    compileSdk = 36
    defaultConfig { minSdk = 29; consumerProguardFiles("consumer-rules.pro") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // A previous source build may have left different bindings and JNI files on disk.
    if (!project.extra.has("hearthPinnedCraft")) {
        sourceSets.getByName("main").java.srcDir(craftOutput.map { it.dir("kotlin") })
        sourceSets.getByName("main").jniLibs.srcDir(craftOutput.map { it.dir("jni") })
    }
    sourceSets.getByName("main").jniLibs.srcDir(craftExtrasOutput)
}
kotlin { jvmToolchain(17) }
tasks.named("preBuild") { dependsOn(buildCraftNative, buildCraftExtras) }
tasks.matching { it.name.startsWith("compile") && it.name.endsWith("Kotlin") }.configureEach { dependsOn(buildCraftNative) }

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    testImplementation("junit:junit:4.13.2")
}
