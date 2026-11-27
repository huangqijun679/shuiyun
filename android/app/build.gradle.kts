import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.shuiyun"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "io.github.shuiyun"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 个人自用：直接用调试证书签名，装到手机即可
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true }
    packaging { resources.excludes += "/META-INF/**" }
}

// 打包前先用 cargo-ndk 编译 Rust 核心（和桌面版共用 src/api.rs）
val cargoNdk = tasks.register<Exec>("cargoNdk") {
    workingDir = file("../core")
    val sdk = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.reader()?.use { load(it) } }
        .getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME")
    environment("ANDROID_NDK_HOME", "$sdk/ndk/27.2.12479018")
    commandLine(
        "${System.getProperty("user.home")}/.cargo/bin/cargo", "ndk",
        "-t", "arm64-v8a", "-t", "x86_64", "-P", "29",
        "-o", "../app/src/main/jniLibs", "build", "--release"
    )
}
tasks.named("preBuild") { dependsOn(cargoNdk) }

dependencies {
    val bom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("io.github.kyant0:backdrop:2.0.1")
}
