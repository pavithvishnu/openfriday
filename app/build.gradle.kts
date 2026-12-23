import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Release signing: CI passes the keystore through environment variables; locally a keystore.properties file
// (not committed) can point at the same keystore. Without either, release builds fall back to the debug key.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(env: String, prop: String): String? = System.getenv(env) ?: keystoreProps.getProperty(prop)

android {
    testOptions { unitTests.isReturnDefaultValues = true }
    namespace = "app.openfriday"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.openfriday"
        minSdk = 31
        targetSdk = 36
        // The code follows from the name (0.27.1 -> 2701), so every build of a version has the same number.
        versionName = "0.27.1"
        versionCode = versionName!!.split(".").map { it.toInt() }.let { (major, minor, patch) -> major * 10_000 + minor * 100 + patch }
    }

    // Same package and key: either edition installs over the other. See core/Edition.kt.
    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
            isDefault = true
            buildConfigField("boolean", "FULL_EDITION", "false")
        }
        create("full") {
            dimension = "edition"
            buildConfigField("boolean", "FULL_EDITION", "true")
        }
    }

    signingConfigs {
        val storePath = signingValue("OPENFRIDAY_KEYSTORE_PATH", "storeFile")
        if (storePath != null) {
            create("release") {
                storeFile = file(storePath)
                storePassword = signingValue("OPENFRIDAY_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signingValue("OPENFRIDAY_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("OPENFRIDAY_KEY_PASSWORD", "keyPassword")
            }
        }
    }

    lint {
        // Errors fail the build. Left out: version nags and style-only suggestions.
        disable += setOf("UseKtx", "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The Galaxy S26 Ultra is arm64; leaving out other ABIs keeps the APK small.
            ndk { abiFilters += "arm64-v8a" }
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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

    packaging {
        resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/{AL2.0,LGPL2.1}")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core:parsing"))
    implementation(project(":core:finance"))
    implementation(project(":core:health"))
    implementation(project(":core:wearproto"))
    implementation(project(":core:home"))
    implementation(project(":core:assistant"))
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.translate)
    implementation(libs.litertlm)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.rtsp)
    implementation(libs.media3.ui)
    implementation(libs.vosk.android)
    implementation(libs.sherpa.onnx) { artifact { type = "aar" } }
    implementation(libs.commons.compress)
    implementation(libs.mediapipe.vision) { exclude(group = "com.google.ai.edge.litert", module = "litert") }
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.health.connect)
    implementation(libs.play.services.wearable)
    implementation(libs.pdfbox.android) { exclude(group = "org.bouncycastle") }

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher)
    implementation(libs.androidx.sqlite)

    implementation(libs.work.runtime)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(libs.biometric)
    implementation(libs.datastore.preferences)

    implementation(libs.coroutines.android)
    implementation(libs.coroutines.play.services)
    implementation(libs.serialization.json)
    implementation(libs.anthropic.java)
    implementation(libs.play.services.auth)
    implementation(libs.bouncycastle)
    implementation(libs.okhttp)
    implementation(libs.play.services.location)

    testImplementation(libs.junit)
}
