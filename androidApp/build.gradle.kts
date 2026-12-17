import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val configuredAppId = (findProperty("groschen.applicationId") as? String)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: "org.example.groschen"

require(!configuredAppId.startsWith("at.spar") && !configuredAppId.contains(".spar.")) {
    "Application ID must be under an independent developer namespace and must never impersonate SPAR (got '$configuredAppId')."
}

val sparDefaultEnabled = ((findProperty("groschen.sparIntegrationDefaultEnabled") as? String)
    ?.toBooleanStrictOrNull()) ?: true

android {
    namespace = "org.groschen.app"
    compileSdk { version = release(37) { minorApiLevel = 1 } } // 37.1: Compose Multiplatform 1.13

    defaultConfig {
        applicationId = configuredAppId
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-alpha"

        buildConfigField("boolean", "SPAR_INTEGRATION_DEFAULT_ENABLED", sparDefaultEnabled.toString())
        buildConfigField("String", "CONFIGURED_APPLICATION_ID", "\"$configuredAppId\"")
    }

    // F-Droid reproducible-build requirement: omit Google's encrypted dependency metadata block
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":spar-integration"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.jetbrains.lifecycle.viewmodel.compose)

    implementation(libs.compose.runtime)
    implementation(libs.compose.ui)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
