import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

fun semverToVersionCode(version: String): Int {
    val core = version.removePrefix("v").substringBefore("-")
    val parts = core.split(".").mapNotNull { it.toIntOrNull() }
    val major = parts.getOrElse(0) { 0 }
    val minor = parts.getOrElse(1) { 1 }
    val patch = parts.getOrElse(2) { 0 }
    return major * 10_000 + minor * 100 + patch
}

val appVersionName = providers.gradleProperty("VERSION_NAME").orElse("1.17.0").get()
val baseVersionCode = providers.gradleProperty("VERSION_CODE")
    .map { it.toInt() }
    .orElse(semverToVersionCode(appVersionName))
    .get()
// Distinct Google Play versionCode track for Wear OS (same applicationId, higher offset)
val wearVersionCode = providers.gradleProperty("WEAR_VERSION_CODE")
    .map { it.toInt() }
    .orElse(200_000 + baseVersionCode)
    .get()

val defaultExternalSigningProps = File(
    System.getProperty("user.home"),
    ".config/danstvremote/android/signing.properties"
)
val signingPropsFile = providers.environmentVariable("DANSTVREMOTE_SIGNING_PROPS")
    .orNull
    ?.takeIf { it.isNotBlank() }
    ?.let(::file)
    ?: if (defaultExternalSigningProps.exists()) {
        defaultExternalSigningProps
    } else {
        rootProject.file("signing.properties")
    }
val signingProps = Properties().apply {
    if (signingPropsFile.exists()) {
        signingPropsFile.inputStream().use { load(it) }
    }
}
val releaseStoreFile = providers.environmentVariable("ANDROID_KEYSTORE_PATH")
    .orElse(signingProps.getProperty("storeFile") ?: "")
    .get()
val releaseStorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD")
    .orElse(signingProps.getProperty("storePassword") ?: "")
    .get()
val releaseKeyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS")
    .orElse(signingProps.getProperty("keyAlias") ?: "")
    .get()
val releaseKeyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD")
    .orElse(signingProps.getProperty("keyPassword") ?: "")
    .get()
val hasReleaseSigning = releaseStoreFile.isNotBlank()
    && file(releaseStoreFile).exists()
    && releaseStorePassword.isNotBlank()
    && releaseKeyAlias.isNotBlank()
    && releaseKeyPassword.isNotBlank()

android {
    namespace = "com.americandigitalservices.danstvremote.wear"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.americandigitalservices.DansTVRemote"
        minSdk = 30
        targetSdk = 36
        versionCode = wearVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            vcsInfo {
                include = false
            }
            ndk {
                debugSymbolLevel = "FULL"
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.wear.compose.foundation)
    implementation(libs.androidx.wear.compose.material)
    implementation(libs.androidx.wear.compose.ui.tooling)

    implementation(libs.androidx.wear.tiles)
    implementation(libs.androidx.wear.protolayout)
    implementation(libs.androidx.wear.protolayout.material)
    implementation(libs.androidx.wear.protolayout.expression)
    implementation(libs.androidx.wear.watchface.complications.data.source.ktx)
    implementation(libs.kotlinx.coroutines.guava)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
