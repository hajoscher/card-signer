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

// ── Licences (mocks L1–L3) ──
// For each variant: the libraries it really contains, each matched to an entry of licences.json,
// written with their versions to assets/licenses/libraries.json; the app's own licence (LICENSE)
// goes along. A library that matches no entry fails the build, so the list can't go stale.

abstract class LicencesTask : DefaultTask() {
    @get:Input abstract val modules: ListProperty<String>
    @get:InputFile abstract val catalogue: RegularFileProperty
    @get:InputFile abstract val appLicence: RegularFileProperty
    @get:Input abstract val appVersion: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        @Suppress("UNCHECKED_CAST")
        val entries = (groovy.json.JsonSlurper().parse(catalogue.get().asFile) as Map<String, Any>)["entries"] as List<Map<String, Any>>
        fun matches(pattern: String, module: String) =
            Regex(pattern.split("*").joinToString(".*") { Regex.escape(it) }).matches(module)
        val found = entries.associate { it["id"] as String to sortedSetOf<String>() }
        val unmatched = mutableListOf<String>()
        for (m in modules.get()) {
            val (group, name, version) = m.split(":")
            val entry = entries.firstOrNull { e -> (e["modules"] as? List<*>)?.any { matches(it as String, "$group:$name") } == true }
            if (entry == null) unmatched += m else found.getValue(entry["id"] as String) += m
        }
        if (unmatched.isNotEmpty()) throw GradleException(
            "Libraries without a licence entry in app/licences.json: ${unmatched.joinToString()}. Add them, with their licence text, before building.")
        val out = entries.filter { it["font"] == true || found.getValue(it["id"] as String).isNotEmpty() }.map { e ->
            val mods = found.getValue(e["id"] as String)
            e.filterKeys { it != "modules" } + mapOf(
                "versions" to mods.map { it.substringAfterLast(":") }.distinct(),
                "members" to mods.toList(), // shown in L3 only for "list" entries; tools/lgpl-sources.sh reads the rest
            )
        }
        val dir = outputDir.get().asFile.resolve("licenses").apply { mkdirs() }
        dir.resolve("libraries.json").writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(
            mapOf("app" to mapOf("version" to appVersion.get(), "licence" to "EUPL-1.2", "text" to "EUPL-1.2.txt",
                "source" to "https://github.com/hajoscher/card-signer"), "entries" to out))))
        appLicence.get().asFile.copyTo(dir.resolve("EUPL-1.2.txt"), overwrite = true)
    }
}

/** group:name:version of every module a configuration resolves to (BOMs included: they match their group's entry). */
fun modulesOf(c: Configuration): Provider<List<String>> = c.incoming.resolutionResult.rootComponent.map { root ->
    val modules = sortedSetOf<String>()
    val seen = HashSet<org.gradle.api.artifacts.component.ComponentIdentifier>()
    val todo = ArrayDeque(listOf(root))
    while (todo.isNotEmpty()) {
        val component = todo.removeLast()
        if (!seen.add(component.id)) continue
        (component.id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier)?.let { modules += "${it.group}:${it.module}:${it.version}" }
        component.dependencies.filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>().forEach { todo += it.selected }
    }
    modules.toList()
}

androidComponents {
    onVariants { variant ->
        val task = tasks.register<LicencesTask>("${variant.name}Licences") {
            modules.set(modulesOf(variant.runtimeConfiguration))
            catalogue.set(layout.projectDirectory.file("licences.json"))
            appLicence.set(rootProject.layout.projectDirectory.file("LICENSE"))
            appVersion.set(variant.outputs.first().versionName.orElse(""))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, LicencesTask::outputDir)
    }
}
