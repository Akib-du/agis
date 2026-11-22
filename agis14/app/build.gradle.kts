plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val vcpkgRoot = System.getenv("VCPKG_ROOT") ?: "../vcpkg"

android {
    namespace = "com.agis.app"
    compileSdk = 35
    defaultConfig { applicationId = "com.agis.app"; minSdk = 24; targetSdk = 35; versionCode = 3; versionName = "1.5.0"; ndk { abiFilters += listOf("arm64-v8a") } }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1"; arguments += "-DCMAKE_TOOLCHAIN_FILE=$vcpkgRoot/scripts/buildsystems/vcpkg.cmake", "-DVCPKG_TARGET_TRIPLET=arm64-android" } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.maplibre.gl:android-sdk:13.6.1")
    implementation("org.locationtech.jts:jts-core:1.20.0")
}
