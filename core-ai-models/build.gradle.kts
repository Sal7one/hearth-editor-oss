plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// Opt-in research runtime. Normal Hearth APKs do not include or enable it.
val d3Prototype = providers.gradleProperty("hearth.d3Prototype").map { it == "true" }.getOrElse(false)
val d3Experimental = providers.gradleProperty("hearth.d3Experimental").map { it == "true" }.getOrElse(false)
val d3LlamaSource = providers.gradleProperty("hearth.d3LlamaSource").orNull
val hearthGlslc = providers.gradleProperty("hearth.glslc").orNull
require(!d3Experimental || d3Prototype) { "D3 experimental inference requires hearth.d3Prototype=true" }

android {
    namespace = "dev.hearth.core.ai.models"
    compileSdk = 36
    ndkVersion = "27.0.12077973"
    buildFeatures { buildConfig = true }
    defaultConfig {
        minSdk = 28
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField("boolean", "D3_PROTOTYPE_BUILT", d3Prototype.toString())
        buildConfigField("boolean", "D3_EXPERIMENTAL_ENABLED", d3Experimental.toString())
        if (d3Prototype) {
            require(!d3LlamaSource.isNullOrBlank()) { "Set hearth.d3LlamaSource to the pinned llama.cpp checkout" }
            ndk { abiFilters += "arm64-v8a" }
            externalNativeBuild {
                cmake {
                    arguments += "-DHEARTH_LLAMA_SOURCE=$d3LlamaSource"
                    if (!hearthGlslc.isNullOrBlank()) {
                        arguments += "-DHEARTH_GLSLC=$hearthGlslc"
                    }
                    // Build the JNI adapter, all 7 runtime-scored ARM64 CPU ISA backend variants
                    // (armv8.0 -> armv8.6+i8mm -> armv9.0+sve2 -> armv9.2+sme), PLUS dynamic
                    // Vulkan 1.4 compute (OpSDot + cooperative matrix) and Adreno OpenCL DP4A/MoE.
                    targets += listOf(
                        "hearth_d3",
                        "ggml-cpu-android_armv8.0_1",
                        "ggml-cpu-android_armv8.2_1",
                        "ggml-cpu-android_armv8.2_2",
                        "ggml-cpu-android_armv8.6_1",
                        "ggml-cpu-android_armv9.0_1",
                        "ggml-cpu-android_armv9.2_1",
                        "ggml-cpu-android_armv9.2_2",
                        "ggml-vulkan",
                        "ggml-opencl",
                    )
                }
            }
        }
    }
    if (d3Prototype) externalNativeBuild {
        cmake {
            version = "3.22.1"
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core-automation"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    runtimeOnly("com.google.ai.edge.litertlm:litertlm-android:0.19.1") {
        exclude(group = "org.jetbrains.kotlin")
        exclude(group = "org.jetbrains.kotlinx")
    }
    runtimeOnly("org.jetbrains.kotlin:kotlin-reflect:2.2.0")
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
