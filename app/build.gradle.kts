plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.cardsigner"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "dev.cardsigner"
        // 31: the Bluetooth permissions without location (BLUETOOTH_ADVERTISE, BLUETOOTH_CONNECT)
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.0.1"
    }

    androidResources { localeFilters += listOf("en", "mt") }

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
            excludes += "/META-INF/LICENSE.md"
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)

    // The ID card over NFC: PACE (JMRTD), then the signing commands (card/)
    implementation(libs.jmrtd)
    implementation(libs.scuba.android)
    implementation(libs.bouncycastle.prov)
    implementation(libs.bouncycastle.util)

    // The computer's QR code: CameraX and zxing, no Google Play services
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.zxing.core)
    implementation(libs.guava)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
