import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun escapeBuildConfig(raw: String): String =
    "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "org.groschen.spar"
    compileSdk = 36

    defaultConfig {
        minSdk = 28

        // Zero extracted keys in tracked source; optionally read from untracked local.properties for private local dev.
        buildConfigField("String", "LOCAL_CDC_API_KEY", escapeBuildConfig(localProps.getProperty("spar.cdc.apiKey", "")))
        buildConfigField("String", "LOCAL_CDC_JWT_API_KEY", escapeBuildConfig(localProps.getProperty("spar.cdc.jwtApiKey", "")))
        buildConfigField("String", "LOCAL_CDC_DOMAIN", escapeBuildConfig(localProps.getProperty("spar.cdc.domain", "eu2.gigya.com")))
        buildConfigField("String", "LOCAL_TOTP_AES_KEY", escapeBuildConfig(localProps.getProperty("spar.totp.aesKey", "")))
        buildConfigField("String", "LOCAL_TOTP_PEPPER", escapeBuildConfig(localProps.getProperty("spar.totp.pepper", "")))
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core:model"))
    api(project(":core:barcode"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.sqlite.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.google.truth)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
