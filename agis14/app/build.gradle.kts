plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val vcpkgRoot = System.getenv("VCPKG_ROOT") ?: "../vcpkg"
val vcpkgInstalledDir = file("$vcpkgRoot/installed/agis-arm64-android").absolutePath
// vcpkg relocates the GDAL and PROJ CMake package configs into share/gdal and share/proj.
val gdalConfigDir = file("$vcpkgInstalledDir/share/gdal").absolutePath
val projConfigDir = file("$vcpkgInstalledDir/share/proj").absolutePath

android {
    namespace = "com.agis.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.agis.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 3
        versionName = "1.5.0"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                // GDAL's config calls find_dependency(PROJ), so both package directories
                // must be explicit for Android CMake to resolve the vcpkg exports.
                arguments += listOf(
                    "-DCMAKE_PREFIX_PATH=$vcpkgInstalledDir",
                    "-DGDAL_DIR=$gdalConfigDir",
                    "-DPROJ_DIR=$projConfigDir"
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.maplibre.gl:android-sdk:13.6.1")
    implementation("org.locationtech.jts:jts-core:1.20.0")
}
