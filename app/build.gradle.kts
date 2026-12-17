import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.j3pf.outlookbridge"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.j3pf.outlookbridge"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val keystorePropertiesFile = rootProject.file("keystore.properties")
    val keystoreProperties = Properties().apply {
        if (keystorePropertiesFile.isFile) {
            keystorePropertiesFile.inputStream().use(::load)
        }
    }

    fun signingValue(propKey: String, envKey: String): String? =
        System.getenv(envKey)?.takeIf { it.isNotBlank() }
            ?: keystoreProperties.getProperty(propKey)?.takeIf { it.isNotBlank() }

    fun resolveStoreFile(rawPath: String): File {
        val expanded = if (rawPath == "~" || rawPath.startsWith("~/") || rawPath.startsWith("~\\")) {
            System.getProperty("user.home") + rawPath.substring(1)
        } else {
            rawPath
        }
        val candidate = File(expanded)
        return if (candidate.isAbsolute) candidate else rootProject.file(expanded)
    }

    val releaseStorePath = signingValue("storeFile", "OUTLOOK_BRIDGE_STORE_FILE")
    val releaseStorePassword = signingValue("storePassword", "OUTLOOK_BRIDGE_STORE_PASSWORD")
    val releaseKeyAlias = signingValue("keyAlias", "OUTLOOK_BRIDGE_KEY_ALIAS")
    val releaseKeyPassword = signingValue("keyPassword", "OUTLOOK_BRIDGE_KEY_PASSWORD")

    val releaseStoreFile = releaseStorePath?.let(::resolveStoreFile)
    val hasValidReleaseSigning =
        releaseStoreFile != null &&
            releaseStoreFile.isFile &&
            releaseStorePassword != null &&
            releaseKeyAlias != null &&
            releaseKeyPassword != null

    signingConfigs {
        if (hasValidReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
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

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.ui.test.junit4)
}

gradle.taskGraph.whenReady {
    val needsReleaseSignature = allTasks.any { task ->
        task.project == project &&
            task.name in setOf("assembleRelease", "packageRelease", "bundleRelease", "signReleaseBundle")
    }
    if (needsReleaseSignature && android.signingConfigs.findByName("release") == null) {
        throw GradleException(
            "Missing valid release signing configuration. " +
                "Copy keystore.properties.example to keystore.properties (or set OUTLOOK_BRIDGE_STORE_FILE, " +
                "OUTLOOK_BRIDGE_STORE_PASSWORD, OUTLOOK_BRIDGE_KEY_ALIAS, OUTLOOK_BRIDGE_KEY_PASSWORD) " +
                "and verify that the keystore file exists."
        )
    }
}
