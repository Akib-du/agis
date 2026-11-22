# GDAL native engine — aGIS 1.5.0

The JNI bridge exposes:

- Raster and vector dataset inspection.
- Vector layer enumeration.
- OGR vector layer import to GeoJSON, preserving available attributes and supported geometries.
- CRS conversion to WGS84 for map display; a missing/invalid vector CRS is reported rather than assumed.
- Raster preview generation: read up to four bands, derive a simple min/max display stretch, write an RGBA PNG preview, transform the raster's four outer pixel corners to WGS84, and return the extent quad and preview dimensions.

The Kotlin map interface inserts the preview as a MapLibre `ImageSource`/`RasterLayer` overlay. Raster display remains a bounded preview capped at 2048 pixels on its longest side, not tiled multiresolution rendering or a full raster analysis engine.

Native driver availability is determined by the actual GDAL build. GeoPackage, Shapefile and File Geodatabase reading depends on the corresponding driver being present. File Geodatabase import uses Android's document-tree picker to copy the selected folder into app cache before opening it through OGR.

The native C++ source passed a local syntax-only compile against installed desktop GDAL headers. This is not a substitute for the Android arm64 native build or device validation.
