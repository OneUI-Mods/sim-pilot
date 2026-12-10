plugins {
    id("com.android.application")
    id("com.diffplug.spotless")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.simpilot"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.simpilot"
        minSdk = 31
        targetSdk = 37
        versionCode = 31
        versionName = "1.11.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // 64bit arm64-v8a 端末向けのため不要 ABI の .so を除外する
            abiFilters += "arm64-v8a"
        }
    }

    androidResources {
        // 対応ロケール（英語・日本語）のみを APK に収録する
        localeFilters += listOf("en", "ja")
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
            isShrinkResources = false
        }
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            vcsInfo { include = false }
        }
    }

    packaging {
        resources {
            // 実行時に不要なメタファイルのみ除外（Coroutines の META-INF/services/kotlinx.* と assets/ は保持）
            excludes +=
                listOf(
                    "DebugProbesKt.bin",
                    "kotlin/**",
                    "META-INF/*.version",
                    "META-INF/androidx/**",
                    "META-INF/LICENSE*",
                    "META-INF/NOTICE*",
                    "META-INF/*.kotlin_module",
                    "/META-INF/{AL2.0,LGPL2.1}",
                )
        }
    }
}

spotless {
    kotlin {
        target("src/**/*.kt")
        ktfmt("0.65").kotlinlangStyle()
        trimTrailingWhitespace()
        endWithNewline()
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktfmt("0.65").kotlinlangStyle()
        trimTrailingWhitespace()
        endWithNewline()
    }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.compose.ui:ui:1.12.1")
    implementation("androidx.compose.ui:ui-tooling-preview:1.12.1")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("app.netmonster:core:1.4.0")

    debugImplementation("androidx.compose.ui:ui-tooling:1.12.1")
    testImplementation("junit:junit:4.13.2")
}

val verifyLicenseInventory by tasks.registering {
    group = "verification"
    description = "Verifies that application and runtime dependency license records are packaged."
    val requiredFiles =
        listOf(
            rootProject.file("LICENSE"),
            rootProject.file("NOTICE"),
            rootProject.file("THIRD_PARTY_NOTICES.md"),
            rootProject.file("licenses/registry.json"),
            project.file("src/main/assets/licenses/SIM-Pilot-LICENSE.txt"),
            project.file("src/main/assets/licenses/netmonster-core-LICENSE.txt"),
            project.file("src/main/assets/licenses/shizuku-LICENSE.txt"),
        )
    inputs.files(requiredFiles)
    doLast {
        requiredFiles.forEach { licenseFile ->
            check(licenseFile.isFile && licenseFile.length() > 0L) {
                "Required license record is missing: ${licenseFile.relativeTo(rootProject.projectDir)}"
            }
        }
        check(
            project
                .file("src/main/assets/licenses/netmonster-core-LICENSE.txt")
                .readText()
                .contains("Apache License"),
        )
        check(
            project
                .file("src/main/assets/licenses/shizuku-LICENSE.txt")
                .readText()
                .contains("MIT License"),
        )
    }
}

tasks.named("preBuild").configure {
    dependsOn("spotlessCheck", verifyLicenseInventory)
}
