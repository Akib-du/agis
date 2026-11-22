# Building aGIS Mobile 1.5.0

## Build an APK on GitHub

The repository includes `.github/workflows/build-android.yml` at the repository root. It is configured for ARM64 Android phones.

1. Open the repository's **Actions** tab.
2. Select **Build aGIS Android APK**.
3. Choose **Run workflow** and select the `main` branch. The workflow also starts automatically when relevant files under `agis14/` are pushed to `main` or `master`.
4. When the run succeeds, open it and download the `aGIS-debug-apk-arm64` artifact.
5. Extract the downloaded ZIP and install `app-debug.apk` on an ARM64 Android device.

The workflow provisions JDK 17, Gradle 8.9, Android SDK Platform 35, Build Tools 35.0.0, NDK 27.2.12479018, and CMake 3.22.1. It builds GDAL/PROJ and SQLite support for ARM64 using the pinned vcpkg release and then runs `gradle :app:assembleDebug`.

## Local Android Studio build

Install JDK 17, Android SDK Platform 35, Build Tools 35.0.0, Android NDK 27.2.12479018, CMake 3.22.1, and vcpkg. Install GDAL with the project's custom triplet:

```bash
git clone --depth 1 --branch 2026.10.16 https://github.com/microsoft/vcpkg.git
cd vcpkg
./bootstrap-vcpkg.sh -disableMetrics
./vcpkg install "gdal[core,sqlite3]:agis-arm64-android" --overlay-triplets=/path/to/agis14/vcpkg-triplets --host-triplet=x64-linux
```

Set `VCPKG_ROOT` to the vcpkg directory and set `ANDROID_NDK_HOME` to the Android NDK directory. Open the `agis14` folder as the Android Studio project, sync Gradle, and build the debug APK.

A successful APK build still needs functional testing on a physical device: dataset picker access, supported GDAL drivers, map rendering, feature editing, location permission/current fix, and raster georeferencing should all be checked. The produced APK is a debug build, not a Play Store-signed release.
