@file:OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    applyDefaultHierarchyTemplate {
        common {
            group("commonJvm") {
                withAndroidTarget()
                withJvm()
            }
        }
    }

    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core-database"))
            implementation(project(":model-catalog"))
            implementation(project(":document-engine"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.sherpa.onnx.android)
            implementation(libs.media3.exoplayer)
            implementation(libs.media3.session)
            implementation(libs.media3.common)
            implementation(libs.androidx.core.ktx)
            implementation(libs.kotlinx.coroutines.android)
        }
        jvmMain.dependencies {
            implementation(libs.sherpa.onnx.jvm)
            val targetOsProp = (findProperty("targetOs") as String?)?.lowercase()
            val isWindowsTarget = targetOsProp == "windows" ||
                (targetOsProp == null && System.getProperty("os.name").orEmpty().lowercase().contains("win"))
            if (isWindowsTarget) {
                implementation(libs.sherpa.onnx.native.win.x64)
            } else {
                implementation(libs.sherpa.onnx.native.linux.x64)
            }
        }
        jvmTest.dependencies {
            implementation(libs.junit)
            implementation(libs.sqldelight.sqlite)
        }
        androidUnitTest.dependencies {
            implementation(libs.junit)
        }
    }
}

android {
    namespace = "com.oneread.speech"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    sourceSets {
        getByName("main") {
            java.srcDirs("src/androidMain/java")
        }
    }
    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.withType<Test>().configureEach {
    systemProperty("runTtsBenchmark", System.getProperty("runTtsBenchmark") ?: "false")
    systemProperty("runPinyinAudioTest", System.getProperty("runPinyinAudioTest") ?: "false")
    systemProperty("runExpandedVoiceEval", System.getProperty("runExpandedVoiceEval") ?: "false")
    systemProperty("runLatencyDiag", System.getProperty("runLatencyDiag") ?: "false")
    systemProperty("runSupertonicMatrix", System.getProperty("runSupertonicMatrix") ?: "false")
}
