import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "club.touchtech.openmemeband"
    buildToolsVersion = "37.0.0"
    // 37.1: Compose 1.13 needs the API 37 minor release to compile against. targetSdk stays 37.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.healthtraxk.app"
        minSdk = 29
        targetSdk = 37
        // CI numbers nightly and stable builds alike by commit count, so either channel updates the other.
        versionCode = System.getenv("OMB_VERSION_CODE")?.toIntOrNull() ?: 75
        // Stable version in source. Nightly CI auto-bumps past the latest v* tag and appends "-alpha<n>".
        val baseVersionName = "0.12.0"
        versionName = System.getenv("OMB_VERSION_NAME")?.ifBlank { null } ?: baseVersionName
        // The channel a CI build is published on, "stable" or "nightly" (see .github/workflows). It is
        // the updater's starting channel; empty (local and pull-request builds) turns the updater off.
        val channel = ""
        buildConfigField("String", "UPDATE_CHANNEL", "\"$channel\"")
    }

    signingConfigs {
        getByName("debug") {
            // A shared debug key here (gitignored) lets your debug builds update each other across
            // machines. Without it, debug builds use the machine's own default debug key.
            val shared = file("debug.keystore")
            if (shared.isFile) {
                storeFile = shared
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        // The release key exists only as CI secrets (nightly builds in ci.yml, releases in release.yml).
        // Without it, release builds are unsigned.
        System.getenv("OMB_RELEASE_KEYSTORE")?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = System.getenv("OMB_RELEASE_STORE_PASSWORD")
                keyAlias = System.getenv("OMB_RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("OMB_RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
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

    sourceSets {
        // CI puts the signed band apps here (bandapps/omb-nav.rpk) before assembling; local builds
        // without them just don't offer the bundled install.
        getByName("main") {
            assets.directories.add("build/generated/bandapps")
            // Filled by bundleLicenses below.
            assets.directories.add("build/generated/licenses")
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // The render tests draw real screens, with their texts and fonts.
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.useJUnitPlatform()
            // The phone's own parts, as the tests have them. Looked at as a test, one that hides a class of Android's stops them all.
            it.exclude("**/Shadow*.class")
            // The machines that run this are in UTC, where a wrong time zone gives the right hour.
            it.systemProperty("user.timezone", "America/Sao_Paulo")
            // Each process takes some of the classes. With all of them in one, the 512 MB that Gradle gives it by default
            // ran out near the 950th test. One processor is left for the rest of the build.
            it.maxHeapSize = "1536m"
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
            // Two engines run here (Jupiter, and vintage for Robolectric): the log shows that both did.
            it.testLogging.events("passed", "failed", "skipped")
            // What was on the screen when a test failed. GitHub keeps this log and nothing else.
            it.testLogging.exceptionFormat = TestExceptionFormat.FULL
            // -PtestPart=2 runs one part of the tests: GitHub runs them all at once, each on a machine of its own.
            // The last part has every class that test-parts.txt doesn't name, so a new one is never left out.
            providers.gradleProperty("testPart").orNull?.toInt()?.let { part ->
                val listed = file("test-parts.txt").readLines().filterNot { line -> line.startsWith("#") }
                    .associate { line -> line.substringAfter(' ') to line.substringBefore(' ').toInt() }
                val last = listed.values.max() + 1
                it.exclude { file -> !file.isDirectory && (listed[file.name.substringBefore('.')] ?: last) != part }
            }
        }
    }
}

// The licences ask for their texts to travel with every copy, so the APK carries them in assets/licenses.
val bundleLicenses = tasks.register<Sync>("bundleLicenses") {
    from(rootProject.file("LICENSE")) { rename { "GPL-3.0.txt" } }
    from(rootProject.file("NOTICE"))
    from(rootProject.file("docs/licenses"))
    // Sync empties its target first; the extra level keeps "licenses/" as the folder inside assets.
    into(layout.buildDirectory.dir("generated/licenses/licenses"))
}

tasks.named("preBuild") { dependsOn(bundleLicenses) }

dependencies {
    implementation(project(":protocol"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.datastore.preferences)
    implementation(libs.core.ktx)
    implementation(libs.health.connect)
    implementation(libs.work.runtime)
    // Reads the password-protected Mi Fitness export (ZipCrypto or AES). Apache-2.0.
    implementation(libs.zip4j)
    implementation(libs.google.auth)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)

    testImplementation(kotlin("test"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit4)
    testImplementation(libs.coroutines.test)
    // Without its own dependencies: they would pull another version of the client in.
    testImplementation(libs.health.connect.testing) { isTransitive = false }
    testRuntimeOnly(libs.junit.vintage.engine)
    testImplementation("org.json:json:20250107")
}
