import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
    id("com.google.devtools.ksp")
    id("app.cash.paparazzi") version "1.3.4"
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystorePropertiesFile.inputStream().use { stream -> keystoreProperties.load(stream) }
}

fun signingValue(envName: String, propertyName: String): String? {
    val fromEnv = System.getenv(envName)
    if (!fromEnv.isNullOrBlank()) return fromEnv
    val fromFile = keystoreProperties.getProperty(propertyName)
    return fromFile?.takeIf { value -> value.isNotBlank() }
}

android {
    namespace = "app.ridgelink"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.ridgelink"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "0.5.4"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("preview") {
            // Public preview key for app.ridgelink.debug only. Not a release key.
            val previewStore = System.getenv("PREVIEW_KEYSTORE")
            val previewStorePass = System.getenv("PREVIEW_KEYSTORE_PASSWORD")
            val previewAlias = System.getenv("PREVIEW_KEY_ALIAS")
            val previewKeyPass = System.getenv("PREVIEW_KEY_PASSWORD")
            if (!previewStore.isNullOrBlank() &&
                !previewStorePass.isNullOrBlank() &&
                !previewAlias.isNullOrBlank() &&
                !previewKeyPass.isNullOrBlank()
            ) {
                storeFile = rootProject.file(previewStore)
                storePassword = previewStorePass
                keyAlias = previewAlias
                keyPassword = previewKeyPass
            } else {
                storeFile = rootProject.file("preview/ridgelink-preview.keystore")
                storePassword = "ridgelink-preview"
                keyAlias = "ridgelink-preview"
                keyPassword = "ridgelink-preview"
            }
        }
        create("release") {
            val storePath = signingValue("RIDGELINK_KEYSTORE", "storeFile")
            val storePass = signingValue("RIDGELINK_KEYSTORE_PASSWORD", "storePassword")
            val alias = signingValue("RIDGELINK_KEY_ALIAS", "keyAlias")
            val keyPass = signingValue("RIDGELINK_KEY_PASSWORD", "keyPassword")
            if (storePath != null && storePass != null && alias != null && keyPass != null) {
                storeFile = rootProject.file(storePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            val releaseSigning = signingConfigs.getByName("release")
            if (releaseSigning.storeFile != null) {
                signingConfig = releaseSigning
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            signingConfig = signingConfigs.getByName("preview")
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":protocol-meshtastic"))
    implementation(project(":protocol-meshcore"))
    implementation(project(":protocol-reticulum"))

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.core:core-ktx:1.15.0")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.maplibre.gl:android-sdk:11.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.mik3y:usb-serial-for-android:3.8.1")
    implementation("com.google.zxing:core:3.5.3")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
