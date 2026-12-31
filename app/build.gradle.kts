import com.android.build.api.artifact.SingleArtifact

plugins {
    id("com.android.application")
}

val cmakeVersion = "4.1.2"

android {
    namespace = "dev.roelstevens.musikeys"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "dev.roelstevens.musikeys"
        minSdk = 31
        targetSdk = 37
        // The release workflow passes its run number, so each release has a higher code than the last
        val build = providers.gradleProperty("versionCode").orNull?.toInt() ?: 1
        versionCode = build
        versionName = "0.1.$build"

        // One processor type keeps the file small; every phone with Android 12 that we support has it
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake { arguments += "-DANDROID_STL=c++_shared" }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = cmakeVersion
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            // A test build installs next to the release instead of replacing it
            applicationIdSuffix = ".debug"
            externalNativeBuild {
                cmake {
                    // The C++ is optimised here too, or the speed checks on the phone mean nothing
                    arguments += listOf("-DCMAKE_BUILD_TYPE=RelWithDebInfo", "-DMUSIKEYS_AUTOPLAY=ON")
                }
            }
        }
    }

    packaging {
        resources {
            // The Kotlin compiler's own metadata: the app never reads it at runtime
            excludes += "kotlin/**"
        }
    }

    buildFeatures {
        prefab = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        warningsAsErrors = true
        // These would fail the build when a newer version comes out, with no change of ours
        disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        // A phone game that is played upright, built for 64-bit ARM only: no other orientation, no ChromeOS build
        disable += listOf("LockedOrientationActivity", "DiscouragedApi", "ChromeOsAbiSupport")
    }
}

kotlin {
    compilerOptions {
        allWarningsAsErrors = true
    }
}

dependencies {
    constraints {
        // Minimums for lint's own tool classpath, which resolves older versions than the build classpath;
        // jose4j and jdom2 do not resolve there, and httpclient is already new enough on the build classpath
        add("androidLintTool", "org.bouncycastle:bcprov-jdk18on:1.87")
        add("androidLintTool", "org.bouncycastle:bcpkix-jdk18on:1.87")
        add("androidLintTool", "org.bouncycastle:bcutil-jdk18on:1.87")
        add("androidLintTool", "com.google.guava:guava:33.8.0-jre")
        add("androidLintTool", "org.apache.commons:commons-lang3:3.22.0")
        add("androidLintTool", "org.apache.httpcomponents:httpclient:4.5.14")
    }
    implementation("com.google.oboe:oboe:1.11.2")
    implementation("androidx.games:games-frame-pacing:2.3.0-beta01")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}

// The game rules, song clock, mixer and song files also run as a normal program on this computer
val sdkDirectory = androidComponents.sdkComponents.sdkDirectory
val hostTestDirectory = layout.buildDirectory.dir("host-test")
val windows = System.getProperty("os.name").startsWith("Windows")

fun cmakeTool(name: String): String =
    sdkDirectory.get().file("cmake/$cmakeVersion/bin/$name${if (windows) ".exe" else ""}").asFile.path

// Each step declares its inputs and outputs, so the C++ tests do not run again when nothing changed.
// The tests read the song files and the piano samples at run time, so the assets are inputs of the run.
val hostTestDir = hostTestDirectory.get().asFile.path
val hostTestExe = file("$hostTestDir/${if (windows) "Release/" else ""}rules_test${if (windows) ".exe" else ""}")

val hostTestConfigure = tasks.register<Exec>("hostTestConfigure") {
    val source = file("src/test/cpp").path
    inputs.file("src/test/cpp/CMakeLists.txt")
    inputs.property("cmakeVersion", cmakeVersion)
    outputs.file("$hostTestDir/CMakeCache.txt")
    doFirst { commandLine(cmakeTool("cmake"), "-S", source, "-B", hostTestDir, "-DCMAKE_BUILD_TYPE=Release") }
    commandLine("cmake")
}
val hostTestBuild = tasks.register<Exec>("hostTestBuild") {
    dependsOn(hostTestConfigure)
    inputs.files(fileTree("src/test/cpp"), fileTree("src/main/cpp") { include("**/*.h") })
    inputs.file("$hostTestDir/CMakeCache.txt")
    outputs.file(hostTestExe)
    doFirst { commandLine(cmakeTool("cmake"), "--build", hostTestDir, "--config", "Release") }
    commandLine("cmake")
}
val hostTest = tasks.register<Exec>("hostTest") {
    dependsOn(hostTestBuild)
    // CTestTestfile.cmake lists the tests that ctest runs
    inputs.files(hostTestExe, "$hostTestDir/CTestTestfile.cmake", fileTree("src/main/assets"))
    outputs.file("$hostTestDir/Testing/Temporary/LastTest.log")
    // --verbose puts each test's time in the log, also when all pass
    doFirst { commandLine(cmakeTool("ctest"), "--test-dir", hostTestDir, "-C", "Release", "--verbose") }
    commandLine("ctest")
}

// The unit tests read these files outside the tested code, so a change to one of them alone runs them again
tasks.withType<Test>().configureEach {
    inputs.files(
        file("../THIRD-PARTY.md"),
        file("../tools/tunes"),
        file("../tools/pieces"),
        file("src/main/assets"),
        file("src/main/res"),
        file("src/main/cpp/core/game.h"),
    )
}

// The app has no permissions at all, also not one that a library adds (no internet, no BLUETOOTH_CONNECT)
abstract class CheckNoPermissions : DefaultTask() {
    @get:InputFile
    abstract val manifest: RegularFileProperty

    @TaskAction
    fun check() {
        val text = manifest.get().asFile.readText()
        val tags = Regex("<uses-permission\\b[^>]*>").findAll(text).map { it.value }.toList()
        if (tags.isEmpty()) return
        val names = tags.mapNotNull { tag -> Regex("android:name=\"([^\"]+)\"").find(tag)?.groupValues?.get(1) }
        throw GradleException("The merged manifest asks for ${names.toSet()}. Remove the library or permission that adds it.")
    }
}

androidComponents {
    onVariants { variant ->
        val task = tasks.register<CheckNoPermissions>("check${variant.name.replaceFirstChar { it.uppercase() }}NoPermissions") {
            manifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
        }
        tasks.named("check") { dependsOn(task) }
    }
}

tasks.named("check") { dependsOn(hostTest) }

// The song files come from tools/midi_to_song.py: on CI the build fails when the two no longer match.
// Not on your own computer, where a new song is not committed yet
val checkSongFiles = tasks.register<Exec>("checkSongFiles") {
    onlyIf { System.getenv("CI") != null }
    workingDir = rootDir
    val fix = "The song files do not match the converter: run python tools/midi_to_song.py and commit what it changes"
    // --intent-to-add: so a new file that was not committed shows in the diff too
    commandLine(
        "bash", "-c",
        "python3 tools/midi_to_song.py > /dev/null && git add --intent-to-add . && " +
            "{ git diff --exit-code || { echo '$fix' >&2; exit 1; }; }",
    )
}
tasks.named("check") { dependsOn(checkSongFiles) }
