# aGIS Mobile — Android GIS development source 1.5.0

This is an Android Studio source project for aGIS Mobile. The current integration milestone packages embedded CPython 3.13 + NumPy 2.3.2 and the prebuilt native GDAL 3.12.4 / PROJ Android ARM64 runtime. The interface follows the supplied GeoLite Mobile reference: a green top bar, left layer contents, a large map canvas, a basemap selector and map properties in the upper-right, a select control, and a five-tab bottom navigation bar.

**This is a development source package, not a tested release.** No APK is included. The current environment does not contain the Android SDK/Gradle toolchain, so a full Android compile and device test could not be run here.

## Build a debug APK

The included GitHub Actions workflow is `.github/workflows/build-android.yml`. It downloads the previously built GDAL Android prefix and NumPy Android wheel from the `Akib-du/GDAL` releases; it does not rebuild GDAL or NumPy.

1. Upload the contents of this folder to a GitHub repository (keep `settings.gradle.kts` at the repository root).
2. Push to `main` or `master`, or manually run **Build aGIS APK** from the Actions tab.
3. Download the `aGIS-debug-apk-arm64` artifact from the successful workflow.

For a local build, install Android Studio, JDK 17, Android SDK Platform 35, Build Tools 35.0.0, NDK 27.2.12479018 and CMake 3.22.1. Open the project root in Android Studio and sync Gradle. Native GDAL/PROJ is built by CMake using vcpkg's `arm64-android` triplet.

## Implemented in source

### Map interface and basemaps

- Landscape-friendly split workspace: layer panel on the left and MapLibre map on the right.
- Green header with **Open data** and **GDB folder** actions.
- Basemap selector: OpenStreetMap, Esri World Imagery satellite tiles, or no basemap.
- Map properties panel, zoom controls, map coordinate readout, map select control and a one-tap **My place** location control.
- Bottom tabs: Map, Layers, Tools, Layout and Edit.

The online basemaps require an internet connection. OpenStreetMap and Esri attribution is included in their styles.

### Vector data

- GeoJSON import and export.
- Basic KML import/export (the KML parser currently handles Point and LineString geometries).
- GeoPackage vector layer discovery and import through GDAL/OGR, including selection when a container has multiple layers.
- Shapefile import from a ZIP archive containing the `.shp`, `.shx`, `.dbf` and `.prj` companion files (the `.prj` is needed for projection-aware placement). The archive is unpacked to app cache and read through OGR.
- File Geodatabase folder selection through Android's folder picker. The selected directory is copied to app cache and handed to OGR. Actual support depends on the native GDAL build containing the OpenFileGDB driver and on the selected folder being a valid `.gdb`.
- For OGR vector layers with a declared CRS, geometries are transformed to WGS84 before map display. A missing or invalid CRS is reported instead of silently treating projected coordinates as longitude/latitude.
- Layer list, visibility switches, rename, zoom to layer, remove layer, attribute table, add field and GeoJSON export.

### Vector editing and digitizing

- Create Point, LineString, Polygon or MultiPoint feature layers.
- Digitize points directly; digitize line and polygon vertices by tapping the map, then finish/undo/cancel from Draw or Edit.
- Select a feature from the map and edit its attributes and coordinate sequence.
- Edit features from the attribute table and delete selected or table-listed features.
- Geometry-coordinate editing is provided for Point, LineString, Polygon and MultiPoint. MultiLineString and MultiPolygon attribute values can be edited, but their geometry editor is not yet implemented.

Edits are held in the app's in-memory vector layer. This milestone does **not** write changes back into the original GeoPackage, Shapefile or File Geodatabase. Export the edited active layer as GeoJSON to persist those vector edits.

### Raster data

- GDAL raster preview generation for GDAL-readable georeferenced raster datasets, including GeoTIFF. The picker also accepts `.img` and `.vrt` paths.
- Native GDAL reads the raster bands, calculates a simple display stretch, makes an RGBA PNG preview (maximum dimension 2048 pixels), transforms the four raster corners to WGS84, and returns the georeferenced image quad.
- MapLibre's `ImageSource` and `RasterLayer` draw the imported raster over the basemap. Raster overlays can be shown/hidden, zoomed to and removed from the layer panel.
- Single-band rasters are displayed in grayscale; datasets with at least three bands use the first three bands as RGB. NoData pixels are made transparent where detected.

This is a display preview, not a full native raster rendering pipeline: no multiresolution tile pyramid, interactive band combination, colour ramp editor, histogram stretch UI, raster calculator, raster clip, raster-to-polygon or polygon-to-raster processing is included yet. A `.vrt` that references external data will only open when those referenced paths remain available after import.

### Placemark / My location

- Request runtime fine/coarse location permission.
- On Android 11/API 30 and newer, request a current GPS or network fix. On older supported Android versions, use the available last-known fix or request a single update.
- Insert a point into a dedicated `Placemarks` layer, store the source, timestamp and available accuracy, and move the map to the inserted point.
- Insert a placemark by tapping the map or at the current map centre.

Device location accuracy and availability depend on Android permissions, the device's location settings and GPS/network reception. A last-known location may be older than the current moment on older Android versions.

### Other existing functions

- `.agis` JSON project save/open for vector layers and map view.
- Vector Buffer, Clip, Merge and limited EPSG:4326/EPSG:3857 conversion.
- Basic layout workspace with map-frame/legend/north-arrow/scale-bar/text placeholders and PNG export.

## Important limitations

- `.agis` project files currently store vector data and map view only; imported raster previews are not embedded in the project. The raster preview is held in app cache.
- Raster processing tools are listed in the Analysis toolbox but are not implemented.
- Vector editing is not written back to the original native GIS dataset; export as GeoJSON after editing.
- Shapefile import currently uses ZIP staging; selecting an isolated `.shp` file is intentionally rejected because the sidecar files are required.
- File Geodatabase read support depends on the GDAL native package and OpenFileGDB driver being present. Geodatabase write support is not implemented.
- Map basemaps are online services. No offline tile-region download/cache workflow is included.
- Buffer distance uses a Web Mercator approximation and is not suitable for authoritative distance analysis across all locations. Reprojection remains limited to EPSG:4326 and EPSG:3857.
- No successful Android APK build or physical Android device test is claimed for this source package.

## Source validation performed for 1.5.0

- The updated `gdal_jni.cpp` passed a local C++17 syntax-only compile and linked into a desktop JNI shared library against the container's installed GDAL headers/libraries and JDK JNI headers.
- The desktop JNI library was exercised with a synthetic WGS84 GeoTIFF: it returned the expected four-corner WGS84 extent and generated a valid RGBA PNG preview. A synthetic projected GeoPackage was also opened through OGR and its UTM point geometry was transformed to WGS84 with its attribute field preserved. These are desktop native-engine tests, not Android runtime tests.
- Android Kotlin/API compilation, GDAL Android cross-compilation, APK packaging, and runtime behaviour still require verification in Android Studio or the included GitHub Actions workflow and then on a device.
\n\n## Current Android packaging validation\n\nThe GitHub Actions build is the verification gate for Android packaging: it must download the persistent GDAL prefix and NumPy wheel, compile the JNI library, package CPython/NumPy and produce the ARM64 debug APK. Until that workflow succeeds and the APK is installed on a physical Android device, device-level runtime behaviour is not claimed.\n