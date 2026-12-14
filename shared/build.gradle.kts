plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.hot.reload)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
}

kotlin {
    jvmToolchain(21)

    androidLibrary {
        namespace = "com.hereliesaz.barcodencrypt.shared"
        // Compose Multiplatform 1.13 requires compileSdk 37.1.
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 26
    }
    jvm("desktop")

    sourceSets {
        commonMain.dependencies {
            api(libs.conveyance.core)
            implementation(libs.conveyance.compose)
            // The convey UI library (package compose.conveyance): not the Conveyance SDK above.
            implementation(libs.convey)
            // api: the Android app module implements `BarcodeScanner.Surface()` and needs these types.
            api(compose.runtime)
            api(compose.foundation)
            api(compose.ui)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.room.runtime)
            implementation(libs.sqlite.bundled)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        // Android and desktop are both JVM, so one set of sources holds the crypto
        // implementation they share. The protocol itself stays in commonMain.
        val jvmCommonMain by creating {
            dependsOn(commonMain.get())
            dependencies { implementation(libs.bouncycastle) }
        }
        val jvmCommonTest by creating { dependsOn(commonTest.get()) }
        androidMain.get().dependsOn(jvmCommonMain)
        val desktopMain by getting {
            dependsOn(jvmCommonMain)
            dependencies {
                implementation(compose.desktop.currentOs)
            }
        }
        val desktopTest by getting {
            dependsOn(jvmCommonTest)
            dependencies {
                @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
                implementation(compose.uiTest)
            }
        }
    }
}

room {
    // Schemas are exported on every build and checked in, so a later version can be diffed.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    add("kspAndroid", libs.room.compiler)
    add("kspDesktop", libs.room.compiler)
}

compose.desktop {
    application {
        mainClass = "com.hereliesaz.barcodencrypt.MainKt"
    }
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = false
    }
}
