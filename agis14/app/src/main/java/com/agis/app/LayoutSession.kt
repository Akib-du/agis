package com.agis.app

/** In-process snapshot shared by the map workspace and the print-layout workspace. */
object LayoutSession {
    @Volatile var vectors: List<GisLayer> = emptyList()
        private set
    @Volatile var rasters: List<GisRasterLayer> = emptyList()
        private set

    fun set(vectorLayers: List<GisLayer>, rasterLayers: List<GisRasterLayer>) {
        vectors = vectorLayers.toList()
        rasters = rasterLayers.toList()
    }
}
