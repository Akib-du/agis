plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

val gdalPrefix = System.getenv("GDAL_PREFIX") ?: "../gdal/arm64-android-gis"
val stableKeystorePath = System.getenv("AGIS_KEYSTORE_FILE")
val stableKeystorePassword = System.getenv("AGIS_KEYSTORE_PASSWORD")
val stableKeyAlias = System.getenv("AGIS_KEY_ALIAS")
val stableKeyPassword = System.getenv("AGIS_KEY_PASSWORD")
val hasStableSigning = !stableKeystorePath.isNullOrBlank() &&
    !stableKeystorePassword.isNullOrBlank() &&
    !stableKeyAlias.isNullOrBlank() &&
    !stableKeyPassword.isNullOrBlank() &&
    file(stableKeystorePath).isFile
val requestedVersionCode = providers.gradleProperty("agisVersionCode").orNull?.toIntOrNull() ?: 3
// vcpkg relocates the GDAL and PROJ CMake package configs into share/gdal and share/proj.
val gdalConfigDir = file("$gdalPrefix/share/gdal").absolutePath
val projConfigDir = file("$gdalPrefix/share/proj").absolutePath
val sqliteIncludeDir = file("$gdalPrefix/include").absolutePath
val sqliteLibrary = file("$gdalPrefix/lib/libsqlite3.a").absolutePath

android {
    namespace = "com.agis.app"
    compileSdk = 35
    ndkVersion = "30.0.16248370"

    signingConfigs {
        if (hasStableSigning) {
            create("stable") {
                storeFile = file(stableKeystorePath!!)
                storePassword = stableKeystorePassword
                keyAlias = stableKeyAlias
                keyPassword = stableKeyPassword
            }
        }
    }

    defaultConfig {
        applicationId = "com.agis.app"
        minSdk = 24
        targetSdk = 35
        versionCode = requestedVersionCode
        versionName = "1.5.0"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DCMAKE_PREFIX_PATH=$gdalPrefix",
                    "-DGDAL_DIR=$gdalConfigDir",
                    "-DPROJ_DIR=$projConfigDir",
                    "-DSQLite3_INCLUDE_DIR=$sqliteIncludeDir",
                    "-DSQLite3_LIBRARY=$sqliteLibrary"
                )
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (hasStableSigning) {
                signingConfig = signingConfigs.getByName("stable")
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

chaquopy {
    defaultConfig {
        version = "3.13"
        pip {
            install("wheels/numpy-2.3.2-1-cp313-cp313-android_24_arm64_v8a.whl")
            install("wheels/gdal-3.12.4-cp313-cp313-android_24_arm64_v8a.whl")
            install("wheels/rasterio-1.4.3-cp313-cp313-android_24_arm64_v8a.whl")
            options("--extra-index-url", "https://chaquo.com/pypi-upstream/")
            install("pandas==2.3.2+2.g9f78ceb16d")
            install("openpyxl==3.1.5")
            install("et-xmlfile==2.0.0")
            install("wheels/matplotlib-3.11.1-cp313-cp313-android_24_arm64_v8a.whl")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.maplibre.gl:android-sdk:13.6.1")
    implementation("org.locationtech.jts:jts-core:1.20.0")
}
