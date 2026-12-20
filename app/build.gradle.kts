plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.taptap.ping"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.taptap.ping"
        minSdk = 24
        targetSdk = 37
        versionCode = 11
        versionName = "1.0.10"
    }

    // Release signing: a STABLE keystore stored as GitHub Actions
    // secrets (KEYSTORE_BASE64 / KEYSTORE_PASSWORD / KEY_ALIAS /
    // KEY_PASSWORD, repo Taptap56/taptapping-apk). Same pattern as
    // TaptapNG v1.0.2+: without the env vars the build falls back to
    // the debug keystore (local builds only) — the workflow fails
    // fast when the secret is absent, so a CI build can never
    // silently ship a debug-signed APK. Keystore:
    // ~/workspace/build/taptapping-release.keystore (alias
    // taptapping, RSA 2048; password ONLY in the GitHub secrets).
    val releaseKeystorePath = System.getenv("TAPTAPPING_KEYSTORE_PATH")
    val releaseKeystorePassword = System.getenv("TAPTAPPING_KEYSTORE_PASSWORD")
    val releaseKeyAlias = System.getenv("TAPTAPPING_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("TAPTAPPING_KEY_PASSWORD")
    signingConfigs {
        if (releaseKeystorePath != null && File(releaseKeystorePath).exists() &&
            !releaseKeystorePassword.isNullOrBlank() &&
            !releaseKeyAlias.isNullOrBlank() &&
            !releaseKeyPassword.isNullOrBlank()
        ) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // The keystore is PKCS12 (generated with openssl —
                // no JDK/keytool in the dev VM).
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
            it.testLogging { showStandardStreams = true }
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.material)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.gson)

    // Onering (TLS ext 0xff00): Bouncy Castle TLS client.
    implementation(libs.bctls)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
