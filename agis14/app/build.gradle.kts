plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val vcpkgRoot = System.getenv("VCPKG_ROOT") ?: "../vcpkg"
val vcpkgInstalledDir = file("$vcpkgRoot/installed/agis-arm64-android").absolutePath
// The vcpkg GDAL port installs its package config in the lowercase share/gdal directory.
val gdalConfigDir = file("$vcpkgInstalledDir/share/gdal").absolutePath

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
                // Point CMake directly to the config exported by vcpkg's GDAL port.
                arguments += listOf(
                    "-DCMAKE_PREFIX_PATH=$vcpkgInstalledDir",
                    "-DGDAL_DIR=$gdalConfigDir"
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
