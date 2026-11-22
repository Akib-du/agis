plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val vcpkgRoot = System.getenv("VCPKG_ROOT") ?: "../vcpkg"
val vcpkgInstalledDir = file("$vcpkgRoot/installed/agis-arm64-android").absolutePath
// vcpkg relocates the GDAL and PROJ CMake package configs into share/gdal and share/proj.
val gdalConfigDir = file("$vcpkgInstalledDir/share/gdal").absolutePath
val projConfigDir = file("$vcpkgInstalledDir/share/proj").absolutePath
// GDAL's FindSQLite3 module does not automatically search vcpkg's include/lib directories
// unless the vcpkg CMake toolchain is loaded. Pass the installed static SQLite paths directly.
val sqliteIncludeDir = file("$vcpkgInstalledDir/include").absolutePath
val sqliteLibrary = file("$vcpkgInstalledDir/lib/libsqlite3.a").absolutePath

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
                // GDAL's config calls find_dependency(PROJ), and PROJ calls
                // find_dependency(SQLite3). Supply all three package locations explicitly.
                arguments += listOf(
                    "-DCMAKE_PREFIX_PATH=$vcpkgInstalledDir",
                    "-DGDAL_DIR=$gdalConfigDir",
                    "-DPROJ_DIR=$projConfigDir",
                    "-DSQLite3_INCLUDE_DIR=$sqliteIncludeDir",
                    "-DSQLite3_LIBRARY=$sqliteLibrary"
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
