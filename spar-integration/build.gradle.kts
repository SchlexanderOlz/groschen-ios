import java.io.StringReader
import java.util.Properties
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

/**
 * Generates `GroschenBuildConfig.kt` with the optional local-development keys.
 *
 * The values come from the untracked `local.properties` (zero extracted keys in tracked source) and end up
 * only in this module's build directory. The task never logs them.
 */
@DisableCachingByDefault(because = "The output contains local keys")
abstract class GenerateGroschenBuildConfig : DefaultTask() {
    @get:Input
    @get:Optional
    abstract val localProperties: Property<String>

    @get:Input
    abstract val packageName: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val props = Properties()
        localProperties.orNull?.let { props.load(StringReader(it)) }

        fun literal(key: String, default: String): String {
            val raw = props.getProperty(key, default)
            val escaped = raw
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("$", "\\$")
            return "\"" + escaped + "\""
        }

        val pkg = packageName.get()
        val dir = outputDir.get().asFile.resolve(pkg.replace('.', '/'))
        dir.deleteRecursively()
        dir.mkdirs()
        dir.resolve("GroschenBuildConfig.kt").writeText(
            """
            |package $pkg
            |
            |internal object GroschenBuildConfig {
            |    const val LOCAL_CDC_API_KEY: String = ${literal("spar.cdc.apiKey", "")}
            |    const val LOCAL_CDC_JWT_API_KEY: String = ${literal("spar.cdc.jwtApiKey", "")}
            |    const val LOCAL_CDC_DOMAIN: String = ${literal("spar.cdc.domain", "eu2.gigya.com")}
            |    const val LOCAL_TOTP_AES_KEY: String = ${literal("spar.totp.aesKey", "")}
            |    const val LOCAL_TOTP_PEPPER: String = ${literal("spar.totp.pepper", "")}
            |}
            |
            """.trimMargin()
        )
    }
}

val generateGroschenBuildConfig = tasks.register<GenerateGroschenBuildConfig>("generateGroschenBuildConfig") {
    localProperties.set(
        providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText
    )
    packageName.set("org.groschen.spar")
    outputDir.set(layout.buildDirectory.dir("generated/groschenBuildConfig/kotlin"))
}

kotlin {
    android {
        namespace = "org.groschen.spar"
        compileSdk = 36
        minSdk = 28
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
        withHostTest {
            isIncludeAndroidResources = true
        }
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain {
            kotlin.srcDir(generateGroschenBuildConfig.flatMap { it.outputDir })
            dependencies {
                api(project(":core:model"))
                api(project(":core:barcode"))

                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.atomicfu)
                api(libs.kotlinx.io.core)
                api(libs.ktor.client.core)
                implementation(libs.cryptography.core)
                implementation(libs.cryptography.provider.optimal)
            }
        }
        androidMain.dependencies {
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.work.runtime.ktx)

            // Ktor 3.6.2 asks for OkHttp 5.5.1, which needs compileSdk 37. The project stays on compileSdk 36 and so on the
            // OkHttp it has always used.
            implementation("com.squareup.okhttp3:okhttp") {
                version { strictly(libs.versions.okhttp.get()) }
            }
            implementation(libs.ktor.client.okhttp)
            implementation(libs.kotlinx.coroutines.android)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.kotlin.test.junit)
            implementation(libs.google.truth)
            implementation(libs.turbine)
            implementation(libs.robolectric)
            implementation(libs.androidx.test.core)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
