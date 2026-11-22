# Building aGIS Mobile 1.5.0

The included GitHub Actions workflow is `.github/workflows/android.yml`.

For local Android Studio builds, install:
- JDK 17
- Android SDK Platform 35 and Build Tools 35.0.0
- Android NDK 27.2.12479018
- CMake 3.22.1

Open this folder as an Android Studio project, sync Gradle and run **Build > Build Bundle(s) / APK(s) > Build APK(s)**. The project CMake configuration expects vcpkg with the `arm64-android` triplet and GDAL installed. The workflow installs GDAL for that triplet and then runs `:app:assembleDebug`.

A successful APK build still needs functional testing on a physical device: dataset picker access, supported GDAL drivers, map rendering, feature editing, location permission/current fix and raster georeferencing should all be checked.
