import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The upload key for Google Play: keystore.properties (not in git), made by tools/make-upload-key.sh.
// Without it, release builds come out unsigned (fine for F-Droid, which signs them itself).
val upload = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "dev.cardsigner"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "io.github.hajoscher.cardsigner"
        // 31: the dev build's Bluetooth permissions without location (BLUETOOTH_ADVERTISE, BLUETOOTH_CONNECT)
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }

    // play: what Google Play gets. It signs PDFs on the phone; NFC is its only permission.
    // dev: adds signing for a computer (QR code, Bluetooth, docs/PROTOCOL.md) for tests with a
    // program you trust. It is never uploaded to Play: the phone signs hashes it can't show, so
    // any web page could ask for a signature on a document the person never saw.
    flavorDimensions += "edition"
    productFlavors {
        create("play") {
            dimension = "edition"
            isDefault = true
            buildConfigField("boolean", "COMPUTER_LINK", "false")
        }
        create("dev") {
            dimension = "edition"
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            buildConfigField("boolean", "COMPUTER_LINK", "true")
        }
    }

    signingConfigs {
        if (upload != null) create("upload") {
            storeFile = rootProject.file(upload.getProperty("storeFile"))
            storePassword = upload.getProperty("storePassword")
            keyAlias = upload.getProperty("keyAlias")
            keyPassword = upload.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // No R8 for now: JMRTD, SCUBA and Bouncy Castle find classes by name, and the size gain is small.
            isMinifyEnabled = false
            if (upload != null) signingConfig = signingConfigs.getByName("upload")
        }
    }

    // The dependency list Google Play reads goes into the bundle only; APKs stay free of the
    // signed blob, which F-Droid can't check.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = true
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

    testOptions {
        unitTests.isIncludeAndroidResources = true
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

    // Signing a PDF on the phone (mocks F1–F7): PDFBox for the PDF, Bouncy Castle for its CMS
    implementation(libs.pdfbox.android) {
        exclude(group = "org.bouncycastle") // the same classes as bcprov/bcpkix-jdk18on above, newer
    }
    implementation(libs.bouncycastle.pkix)

    // dev only, the computer's QR code: CameraX and zxing, no Google Play services
    "devImplementation"(libs.camera.camera2)
    "devImplementation"(libs.camera.lifecycle)
    "devImplementation"(libs.camera.view)
    "devImplementation"(libs.zxing.core)
    "devImplementation"(libs.guava)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.robolectric)
}
