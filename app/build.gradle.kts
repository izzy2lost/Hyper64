import java.util.Properties

plugins {
    id("com.android.application")
}

// Release signing: keystore.properties in the project root (gitignored) with storeFile,
// storePassword, keyAlias and keyPassword. Without it, assembleRelease produces an unsigned APK.
val releaseKeystorePropertiesFile = rootProject.file("keystore.properties")
val releaseKeystoreProperties = Properties().apply {
    if (releaseKeystorePropertiesFile.isFile) {
        releaseKeystorePropertiesFile.inputStream().use { load(it) }
    }
}
val hasReleaseKeystore = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    .all { !releaseKeystoreProperties.getProperty(it).isNullOrBlank() }

// scripts/build_mame_core.sh writes the MAME libretro core into this jniLibs folder.
val mameLibDir = layout.buildDirectory.dir("mame/jniLibs").get().asFile

android {
    namespace = "com.izzy2lost.hyper64"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.izzy2lost.hyper64"
        minSdk = 28
        targetSdk = 37
        versionCode = 2
        versionName = "1.0.0"

        ndk {
            // The bundled MAME core is ARM64 only.
            abiFilters += "arm64-v8a"
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DMAME_LIB_DIR=${mameLibDir.path}",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                )
            }
        }
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(releaseKeystoreProperties.getProperty("storeFile"))
                storePassword = releaseKeystoreProperties.getProperty("storePassword")
                keyAlias = releaseKeystoreProperties.getProperty("keyAlias")
                keyPassword = releaseKeystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Installs beside the release app, whose games and settings it leaves alone.
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
            // MAME is unplayable unoptimised; the bridge is always built -O3.
            externalNativeBuild {
                cmake {
                    arguments += "-DCMAKE_BUILD_TYPE=Release"
                }
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            isJniDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseKeystore) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add(mameLibDir.path)
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.30.3"
        }
    }

    androidResources {
        // Preview videos are played straight from the APK, which needs them stored uncompressed.
        noCompress += "mp4"
    }

    packaging {
        jniLibs {
            // Compressed in the APK and extracted on install: the MAME core shrinks a lot.
            useLegacyPackaging = true
        }
    }
}

// Single-driver (hng64) MAME libretro core, compiled from third_party/mame. The first build takes
// a while; MAME's own object files persist in third_party/mame/build, so later builds only relink.
// Pass -Phyper64.rebuildCore to rebuild after changing the MAME source.
val buildMameCore = tasks.register<Exec>("buildMameCore") {
    group = "native"
    description = "Builds the Hyper Neo Geo 64-only MAME libretro core for arm64-v8a."
    val outFile = File(mameLibDir, "arm64-v8a/libmame.so")
    val rebuild = providers.gradleProperty("hyper64.rebuildCore").isPresent
    val ndkDir = androidComponents.sdkComponents.ndkDirectory
    // Re-run when the build script, compiler profile or MAME patches change, or on request.
    inputs.file(rootProject.file("scripts/build_mame_core.sh"))
    inputs.file(rootProject.file("scripts/profile/hng64.profdata"))
    inputs.dir(rootProject.file("patches/mame"))
    outputs.file(outFile)
    outputs.upToDateWhen { !rebuild }
    workingDir = rootDir
    doFirst { environment("ANDROID_NDK_HOME", ndkDir.get().asFile.path) }
    commandLine("bash", "${rootDir}/scripts/build_mame_core.sh", outFile.path)
}

tasks.named("preBuild") {
    dependsOn(buildMameCore)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
