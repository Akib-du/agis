# aGIS project format (.agis)

The current `.agis` file is a JSON project container (format version 1) storing: vector layers as GeoJSON, attributes, geometry type, layer visibility, CRS label, active vector-layer index, map centre and zoom.

Raster overlays are currently session/cache layers and are **not** embedded or referenced in `.agis` files. Import raster files again after reopening a project.

Editing vector features changes the in-memory aGIS layer. Export the edited layer as GeoJSON to persist those edits; this milestone does not write back to the original GeoPackage, Shapefile or File Geodatabase.
