import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
}

kotlin {
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    androidTarget { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    iosArm64()
    iosSimulatorArm64()
    sourceSets {
        val commonMain by getting
        val jvmAndroidMain by creating { dependsOn(commonMain) }
        val jvmMain by getting { dependsOn(jvmAndroidMain) }
        val androidMain by getting { dependsOn(jvmAndroidMain) }
        val commonTest by getting { dependencies { implementation(kotlin("test")) } }
        val jvmTest by getting
    }
}

android {
    namespace = "dev.hearth.nativecore"
    compileSdk = 36
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.named<Test>("jvmTest") {
    val nativeRoot = file("../../build/host")
    systemProperty("hearth.native.binding.path",
        nativeRoot.resolve(System.mapLibraryName("hearth_binding")).absolutePath)
    systemProperty("hearth.native.fixture.path",
        nativeRoot.resolve(System.mapLibraryName("hearth_fixture_asr")).absolutePath)
    systemProperty("hearth.native.text.fixture.path",
        nativeRoot.resolve(System.mapLibraryName("hearth_fixture_text")).absolutePath)
    systemProperty("hearth.native.video.binding.path",
        nativeRoot.resolve(System.mapLibraryName("hearth_video_binding")).absolutePath)
    systemProperty("hearth.native.photo.binding.path",
        nativeRoot.resolve(System.mapLibraryName("hearth_photo_binding")).absolutePath)
}
