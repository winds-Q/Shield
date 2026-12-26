plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

android {
    namespace = "org.windsandroidapp.project"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "org.windsandroidapp.project"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlin {
        compilerOptions {
            jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11
        }
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    // AndroidX Compose BOM
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.foundation)
    implementation(libs.compose.runtime)

    // Android-specific
    implementation(libs.androidx.appcompat)
    implementation(libs.biometric.ktx)
    implementation(libs.security.crypto)
    implementation(libs.navigation.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodelCompose)
    implementation(libs.androidx.lifecycle.runtimeCompose)

    // SQLCipher (encrypted SQLite, no Room/KSP/KAPT needed)
    implementation(libs.sqlcipher)
    implementation(libs.androidx.sqlite.ktx)

    // Offline on-device ML Kit for ID Photo portrait segmentation
    implementation(libs.mlkit.segmentation.selfie)
    implementation(libs.androidx.exifinterface)

    // Offline PDF text extraction (PDF -> Word)
    implementation(libs.pdfbox.android)

    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
}
