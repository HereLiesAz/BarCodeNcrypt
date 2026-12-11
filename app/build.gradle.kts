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
// move versionCode on, or pass -PversionBuild=N (for example from CI) to override it for one build.
val versionFile = rootProject.file("version.properties")
val versionProps = Properties().apply {
    if (versionFile.exists()) versionFile.inputStream().use { load(it) }
}
val appVersionCode = (providers.gradleProperty("versionBuild").orNull ?: versionProps.getProperty("versionBuild", "1")).toInt()
val appVersionName = listOf("versionMajor", "versionMinor", "versionPatch")
    .joinToString(".") { versionProps.getProperty(it, "0") }

tasks.register("bumpVersionBuild") {
    group = "versioning"
    description = "Adds one to versionBuild (the Play versionCode) in version.properties. Never runs as part of a build."
    doLast {
        val props = Properties().apply { versionFile.inputStream().use { load(it) } }
        val next = props.getProperty("versionBuild", "0").toInt() + 1
        props.setProperty("versionBuild", next.toString())
        versionFile.outputStream().use { props.store(it, "versionBuild is the Play versionCode; raise it with: ./gradlew bumpVersionBuild") }
        println("versionBuild is now $next")
    }
}

// ---- Release signing --------------------------------------------------------------------------
// Values come from the environment (CI), then keystore.properties, then local.properties. When none
// is configured, release builds are signed with the debug key so `assembleRelease` and
// `bundleRelease` still work without secrets; Play rejects such a bundle, so it cannot ship by accident.
fun propertiesFile(name: String) = Properties().apply {
    val file = rootProject.file(name)
    if (file.exists()) file.inputStream().use { load(it) }
}

val keystoreProps = propertiesFile("keystore.properties")
val localProps = propertiesFile("local.properties")

fun signingValue(envKey: String, propKey: String): String? =
    sequenceOf(System.getenv(envKey), keystoreProps.getProperty(propKey), localProps.getProperty(propKey))
        .firstOrNull { !it.isNullOrBlank() }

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

    val storePath = signingValue("KEYSTORE_PATH", "storeFile")
    val storePass = signingValue("KEYSTORE_PASSWORD", "storePassword")
    val keyAliasValue = signingValue("KEY_ALIAS", "keyAlias")
    val keyPass = signingValue("KEY_PASSWORD", "keyPassword")
    val releaseSigned = listOf(storePath, storePass, keyAliasValue, keyPass).all { !it.isNullOrBlank() }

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
