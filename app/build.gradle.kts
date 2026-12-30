import groovy.json.JsonSlurper
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Automation snapshots, batch recipes and command traces identify the verified engine revision.
val craftLock = providers.fileContents(rootProject.layout.projectDirectory.file("backends/craft/sources.lock.json")).asText
val craftSources = (JsonSlurper().parseText(craftLock.get()) as Map<*, *>)["sources"] as List<*>
fun craftRevision(id: String): String {
    val source = craftSources.filterIsInstance<Map<*, *>>().single { it["id"] == id }
    // Report the source revision of the library that actually shipped in this variant.
    val key = if (project.extra.has("hearthPinnedCraft")) "release014Revision" else "revision"
    val revision = source[key] as String
    require(revision.matches(Regex("[0-9a-f]{40}")))
    return "\"$revision\""
}

// Local opt-in only: codec binaries and their distribution terms remain external.
val ffmpegAndroidRoot = providers.gradleProperty("hearth.ffmpegAndroidRoot")
    .orElse(providers.environmentVariable("HEARTH_FFMPEG_ANDROID_ROOT"))
    .orNull?.takeIf { it.isNotBlank() }?.let { file(it).canonicalFile }
// Keep an explicit opt-out for compatibility investigations.
val projectBundleAvailable = providers.gradleProperty("hearth.projectBundle").orNull != "false"
// A phone accepts an update only from the key that signed the build it already has, and an
// uninstall to change keys deletes the person's projects and models. The machine's default
// debug key can be replaced by other work, so this may pin the key Hearth Editor is signed
// with: -Phearth.editorDebugKeystore, HEARTH_EDITOR_DEBUG_KEYSTORE, or the same key in the
// ignored local.properties. Unset, the machine's default debug key is used as before.
val editorDebugKeystore = (providers.gradleProperty("hearth.editorDebugKeystore")
    .orElse(providers.environmentVariable("HEARTH_EDITOR_DEBUG_KEYSTORE")).orNull
    ?: rootProject.file("local.properties").takeIf { it.isFile }?.let { local ->
        Properties().apply { local.inputStream().use { load(it) } }.getProperty("hearth.editorDebugKeystore")
    })?.takeIf { it.isNotBlank() }?.let { file(it) }
// Store signing material outside Git. Supply release settings with Gradle properties
// or the ignored local.properties file. Required properties include hearth.releaseKeystore,
// hearth.releaseStorePassword, hearth.releaseKeyAlias, hearth.releaseKeyPassword. Without them
// the release build is left unsigned.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun releaseSetting(name: String): String? =
    (providers.gradleProperty(name).orNull ?: localProperties.getProperty(name))?.takeIf { it.isNotBlank() }
val releaseKeystore = releaseSetting("hearth.releaseKeystore")?.let { file(it) }
// The direct-file adapter is opt-in until its exact APK has a device import/output journey.
val directLinkAvailable = providers.gradleProperty("hearth.directLink").orNull == "true"
val videoTrimAvailable = ffmpegAndroidRoot != null
val generateTrimTestFixture = tasks.register<Exec>("generateTrimTestFixture") {
    inputs.file(rootProject.file("scripts/generate-trim-fixture.py"))
    outputs.dir(layout.buildDirectory.dir("generated/trim-test-assets"))
    commandLine("python3", rootProject.file("scripts/generate-trim-fixture.py").absolutePath)
}
val stagedFfmpeg = ffmpegAndroidRoot?.let { root ->
    tasks.register<Sync>("stageFfmpegRuntime") {
        from(root.resolve("src/main/jniLibs")) {
            include(listOf("avformat", "avcodec", "avfilter", "swscale", "swresample", "avutil")
                .map { "arm64-v8a/lib$it.so" })
        }
        into(layout.buildDirectory.dir("generated/ffmpeg-jni"))
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

val releaseNoticesDir = layout.buildDirectory.dir("generated/release-notices")
val releaseNotices by tasks.registering(Sync::class) {
    into(releaseNoticesDir)
    into("notices/hearth") {
        from(
            rootProject.file("LICENSE"),
            rootProject.file("THIRD_PARTY_NOTICES.md"),
            rootProject.file("TRADEMARKS.md"),
        )
        from(rootProject.file("third_party/notices")) { include("**/*.txt", "**/*.tsv", "**/*.md", "**/*.LICENSE") }
    }
}

android {
    namespace = "com.sal7one.heartheditor"
    compileSdk = 36
    ndkVersion = "27.0.12077973"
    defaultConfig {
        applicationId = "com.sal7one.heartheditor"
        minSdk = 29
        targetSdk = 36
        versionCode = 6
        versionName = "0.1.5-rc1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "PHOTOCRAFT_REVISION", craftRevision("photocraft"))
        buildConfigField("String", "FILMCRAFT_REVISION", craftRevision("filmcraft"))
        buildConfigField("boolean", "VIDEO_TRIM_AVAILABLE", videoTrimAvailable.toString())
        buildConfigField("boolean", "PROJECT_BUNDLE_AVAILABLE", projectBundleAvailable.toString())
        buildConfigField("boolean", "DIRECT_LINK_AVAILABLE", directLinkAvailable.toString())
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DHEARTH_BUILD_MEDIA=${if (videoTrimAvailable) "ON" else "OFF"}",
                    "-DHEARTH_BUILD_JNI=ON", "-DBUILD_TESTING=OFF",
                    "-DANDROID_STL=${if (videoTrimAvailable) "c++_shared" else "c++_static"}")
                targets += listOf("hearth_photo", "hearth_photo_binding")
                if (ffmpegAndroidRoot != null) {
                    arguments += "-DHEARTH_FFMPEG_ANDROID_ROOT=${ffmpegAndroidRoot.absolutePath}"
                    targets += "hearth_video_binding"
                }
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("../CMakeLists.txt")
            version = "3.22.1"
        }
    }
    if (editorDebugKeystore != null) {
        check(editorDebugKeystore.isFile) { "hearth.editorDebugKeystore does not exist: $editorDebugKeystore" }
        // The standard, public credentials of every Android debug keystore.
        signingConfigs.getByName("debug") {
            storeFile = editorDebugKeystore
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    if (releaseKeystore != null) {
        check(releaseKeystore.isFile) { "hearth.releaseKeystore does not exist: $releaseKeystore" }
        signingConfigs.create("release") {
            storeFile = releaseKeystore
            storePassword = releaseSetting("hearth.releaseStorePassword")
            keyAlias = releaseSetting("hearth.releaseKeyAlias")
            keyPassword = releaseSetting("hearth.releaseKeyPassword")
        }
    }
    buildTypes {
        // No shrinking: the generated UniFFI and JNA bindings are reached by reflection.
        getByName("release") {
            applicationIdSuffix = ".release"
            isDebuggable = false
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { jniLibs { useLegacyPackaging = false } }
    sourceSets.getByName("release").assets.srcDir(releaseNoticesDir)
    // Task-backed source preserves the generation dependency for both asset merge and lint.
    sourceSets.getByName("androidTest").assets.srcDir(generateTrimTestFixture.map { it.outputs.files.singleFile })
    if (stagedFfmpeg != null) {
        sourceSets.getByName("main").jniLibs.srcDir(stagedFfmpeg.map { it.destinationDir })
    }
}

val verifyReleaseNotices by tasks.registering(Exec::class) {
    dependsOn("packageRelease")
    commandLine(
        "python3", rootProject.file("scripts/check-release-notices.py"),
        "--apk-dir", layout.buildDirectory.dir("outputs/apk/release").get().asFile,
    )
}
tasks.configureEach {
    if (name == "preReleaseBuild") dependsOn(releaseNotices)
    if (name == "assembleRelease") dependsOn(verifyReleaseNotices)
}
if (stagedFfmpeg != null) tasks.named("preBuild") { dependsOn(stagedFfmpeg) }

dependencies {
    implementation(project(":core-craft"))
    implementation(project(":feature-craft"))
    implementation(project(":feature-workshop"))
    implementation(project(":core-common"))
    implementation(project(":core-navigation"))
    implementation(project(":core-model"))
    implementation(project(":core-data"))
    implementation(project(":core-ui"))
    implementation(project(":feature-home"))
    implementation(project(":feature-photo"))
    implementation(project(":feature-compare"))
    implementation(project(":feature-video"))
    implementation(project(":feature-intake"))
    implementation(project(":feature-export"))
    implementation(project(":feature-settings"))
    implementation(project(":feature-workflows"))
    implementation(project(":editor-core"))
    implementation(project(":core-automation"))
    implementation(project(":core-ai-models"))
    implementation(project(":native-bindings"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core:1.15.0")
    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
