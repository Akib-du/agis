package com.agis.app

/** In-process snapshot shared by the map workspace and the print-layout workspace. */
object LayoutSession {
    @Volatile var vectors: List<GisLayer> = emptyList()
        private set
    @Volatile var rasters: List<GisRasterLayer> = emptyList()
        private set

    fun set(vectorLayers: List<GisLayer>, rasterLayers: List<GisRasterLayer>) {
        // Keep the workspace's live list references so layer additions/removals,
        // visibility and symbology changes can flow into an open layout.
        vectors = vectorLayers
        rasters = rasterLayers
    }
}
