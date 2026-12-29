import java.util.zip.ZipFile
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
        // What the latest-debug release offers: the same app as debug, so that each one installs over the other and keeps the
        // data. Android never compiles an app that can be debugged: that one opens later and takes twice the processor.
        create("published") {
            initWith(getByName("debug"))
            versionNameSuffix = null
            isDebuggable = false
            // Lets a computer on the cable measure where the time goes (simpleperf, perfetto), without opening the app's files.
            isProfileable = true
            // Leaves out the code and the pictures of the libraries that the app never uses, which are three quarters of what it carries.
            // The tests run on the whole app: something that is only called by its name, and that src/published/keepRules doesn't keep,
            // is missing in this one alone. tools/phone opens every page of it on a real Android.
            optimization { enable = true }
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
        // The app's name on the phone.
        getByName("published") { res.directories.add("src/debug/res") }
        // What the tests of :protocol make up too.
        getByName("test") { kotlin.directories.add("../protocol/src/pretend/kotlin") }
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
            // -PtestClock runs them as if it were another day or hour (tools/ci/clock.sh). On GitHub it is always the same one.
            providers.gradleProperty("testClock").orNull?.let { clock ->
                it.environment("LD_PRELOAD", clock)
                // Gradle doesn't look at the environment: without this, another hour would get the results of the last one.
                it.inputs.property("testClock", clock)
            }
            // A window gets the size that it asks for. By itself Robolectric gives each the whole screen, and there is room on it for
            // what a question can't hold on a phone, where Android gives it 320 dp (config_prefDialogWidth).
            it.systemProperty("robolectric.windowManager.useRequestedSize", "true")
            // Each process takes some of the classes. With all of them in one, the 512 MB that Gradle gives it by default
            // ran out near the 950th test. One processor is left for the rest of the build.
            it.maxHeapSize = "1536m"
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
            // Two engines run here (Jupiter, and vintage for Robolectric): the log shows that both did.
            it.testLogging.events("passed", "failed", "skipped")
            // What was on the screen when a test failed, in the log that GitHub keeps.
            it.testLogging.exceptionFormat = TestExceptionFormat.FULL
            // -PtestPart=2 runs one part of the tests: GitHub runs them all at once, each on a machine of its own. There
            // tools/ci/test_parts.py makes test-parts.txt. The last part has every class that it doesn't name, so none is left out.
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

// While Android installs an app it compiles what the APK lists in assets/art-profile/baseline.prof (since the last update of Android 14).
// Without the list, each new version runs slowly until the phone compiles it, at night. The Android plugin makes the list, from the
// libraries' own and src/published/baselineProfiles, and leaves it beside the APK, where only an install from a computer finds it.
abstract class EmbedProfile : DefaultTask() {
    @get:InputFiles abstract val made: ConfigurableFileCollection
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction
    fun embed() {
        // The plugin writes one list for each version of the format: 0 is the one since Android 12.
        val metadata = made.asFileTree.single { it.name == ".dm" && it.parentFile.name == "0" }
        val list = assets.file("art-profile/baseline.prof").get().asFile
        list.parentFile.mkdirs()
        ZipFile(metadata).use { zip -> list.writeBytes(zip.getInputStream(zip.getEntry("primary.prof")).readBytes()) }
    }
}

androidComponents {
    onVariants(selector().withBuildType("published")) { variant ->
        val embed = tasks.register<EmbedProfile>("embedPublishedProfile") { made.from(tasks.named("compilePublishedArtProfile")) }
        variant.sources.assets!!.addGeneratedSourceDirectory(embed, EmbedProfile::assets)
    }
}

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
