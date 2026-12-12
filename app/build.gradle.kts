import java.util.Properties

// The thin Android shell around :shared. It owns the manifest, the launcher activity, the
// composition root, and the camera scanner. Everything else is in :shared.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// ---- Versioning -------------------------------------------------------------------------------
// version.properties is the single source: versionName = major.minor.patch, versionCode = versionBuild.
// Nothing increments it during a build. Run `./gradlew bumpVersionBuild` (and commit the file) to
// move versionCode on, or pass -PversionBuild=N to set it for one build (the central release
// workflows do this with the Play version code, which can differ from the file's value).
// A missing file, or a value that is not a number, is a build error.
val versionFile = rootProject.file("version.properties")
if (!versionFile.exists()) {
    // A missing file used to mean versionCode 1 and versionName 0.0.0: a build that Play would take
    // as a first upload and then refuse every real one after it.
    throw GradleException("version.properties is missing. It is the only source of versionName and versionCode; restore it (git checkout version.properties).")
}
val versionProps = Properties().apply { versionFile.inputStream().use { load(it) } }

fun versionNumber(name: String): Int = versionProps.getProperty(name)?.trim()?.toIntOrNull()
    ?: throw GradleException("version.properties: $name must be a whole number")

val fileVersionBuild = versionNumber("versionBuild")
val overrideVersionBuild = providers.gradleProperty("versionBuild").orNull?.let { raw ->
    val n = raw.trim().toIntOrNull()?.takeIf { it >= 1 }
        ?: throw GradleException("-PversionBuild must be a whole number of at least 1, got '$raw'")
    // The central release workflows own the Play version code and pass it here. It need not be
    // above the file's value: that value is the four-part build number, a different counter.
    n
}
val appVersionCode = overrideVersionBuild ?: fileVersionBuild
val appVersionName = listOf("versionMajor", "versionMinor", "versionPatch")
    .joinToString(".") { versionNumber(it).toString() }

tasks.register("bumpVersionBuild") {
    group = "versioning"
    description = "Adds one to versionBuild (the Play versionCode) in version.properties. Never runs as part of a build."
    doLast {
        // Edited in place so the comment at the top of the file survives.
        val text = versionFile.readText()
        val line = Regex("^versionBuild=(\\d+)\\s*$", RegexOption.MULTILINE)
        val current = line.find(text)?.groupValues?.get(1)?.toInt()
            ?: throw GradleException("version.properties has no versionBuild=<number> line")
        val next = current + 1
        versionFile.writeText(line.replace(text, "versionBuild=$next"))
        println("versionBuild is now $next")
    }
}

// ---- Release signing --------------------------------------------------------------------------
// Values come from the environment (CI), then keystore.properties, then local.properties. When none
// is configured, release builds are signed with the debug key so `assembleRelease` and
// `bundleRelease` still work without secrets (CI compile checks, local builds); Play rejects such a
// bundle. A release workflow passes -Prelease.requireSigning=true (or sets CI_RELEASE=true), which
// turns that fallback into a build failure, so a debug-signed artifact cannot come out of it.
fun propertiesFile(name: String) = Properties().apply {
    val file = rootProject.file(name)
    if (file.exists()) file.inputStream().use { load(it) }
}

val keystoreProps = propertiesFile("keystore.properties")
val localProps = propertiesFile("local.properties")

fun signingValue(envKey: String, propKey: String): String? =
    sequenceOf(System.getenv(envKey), keystoreProps.getProperty(propKey), localProps.getProperty(propKey))
        .firstOrNull { !it.isNullOrBlank() }

// The central Play workflow exports the keystore as KEYSTORE_FILE and the GitHub one as both
// KEYSTORE_FILE and KEYSTORE_PATH, so either name is read. A blank key value falls back to the
// store value, as the central workflows do.
val storePath = signingValue("KEYSTORE_PATH", "storeFile") ?: System.getenv("KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
val storePass = signingValue("KEYSTORE_PASSWORD", "storePassword")
val keyAliasValue = signingValue("KEY_ALIAS", "keyAlias")
val keyPass = signingValue("KEY_PASSWORD", "keyPassword") ?: storePass
val releaseSigned = listOf(storePath, storePass, keyAliasValue, keyPass).all { !it.isNullOrBlank() }

val requireSigning = providers.gradleProperty("release.requireSigning").orNull == "true" ||
    System.getenv("CI_RELEASE") == "true"

val verifyReleaseSigning = tasks.register("verifyReleaseSigning") {
    group = "verification"
    description = "Fails when release signing is required (-Prelease.requireSigning=true or CI_RELEASE=true) and none is configured."
    doLast {
        if (requireSigning && !releaseSigned) {
            throw GradleException(
                "Release signing is required but not configured. Provide the four signing values " +
                    "(KEYSTORE_PATH or KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD, or keystore.properties), " +
                    "or drop -Prelease.requireSigning / CI_RELEASE for a debug-signed build.",
            )
        }
    }
}

tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
    dependsOn(verifyReleaseSigning)
}

android {
    namespace = "com.hereliesaz.barcodencrypt"
    // Compose Multiplatform 1.13 (used by :shared) requires compileSdk 37.1.
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "com.hereliesaz.barcodencrypt"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        if (releaseSigned) {
            create("release") {
                storeFile = file(storePath!!)
                storePassword = storePass
                keyAlias = keyAliasValue
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseSigned) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    // BuildConfig carries versionName and versionCode (both from version.properties) to the About line.
    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/versions/**/OSGI-INF/MANIFEST.MF"
        }
    }

    // No baseline: every finding is fixed or suppressed in place with a reason.
    lint {
        abortOnError = true
        checkDependencies = false
    }
}

dependencies {
    implementation(project(":shared"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    // The camera, bound to the lifecycle, and the bundled (offline) barcode model.
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)

    testImplementation(libs.junit)
}
