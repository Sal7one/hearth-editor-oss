import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    id("com.android.library")
}

kotlin {
    androidTarget { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    iosArm64()
    iosSimulatorArm64()
    sourceSets {
        commonMain.dependencies {
            api(compose.runtime)
            api(compose.foundation)
            api(compose.material3)
            api(compose.ui)
            implementation(compose.components.resources)
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmTest.dependencies {
            implementation(compose.desktop.uiTestJUnit4)
            implementation(compose.desktop.currentOs)
        }
    }
}

tasks.named<Test>("jvmTest") {
    systemProperty("java.awt.headless", "true")
    // HearthAutomationTagTest reads screen sources outside this module. A UI-only edit must
    // invalidate the test result even when core-ui's own bytecode is unchanged.
    inputs.files(rootProject.fileTree(".") {
        include("app/src/**/*.kt", "core-ui/src/**/*.kt", "feature-*/src/**/*.kt")
    }).withPropertyName("automationTagSources").withPathSensitivity(PathSensitivity.RELATIVE)
}

android {
    namespace = "dev.hearth.core.ui"
    compileSdk = 36
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "dev.hearth.core.ui.resources"
}
