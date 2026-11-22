package com.agis.app

/** JNI bridge to the GDAL/OGR + PROJ runtime. Native binaries must be built for the device ABI. */
object GdalEngine {
    @Volatile private var loadError: String? = null
    val available: Boolean
    init {
        var ok = false
        try { System.loadLibrary("agis_gdal"); ok = true }
        catch (e: UnsatisfiedLinkError) { loadError = e.message ?: "Native GDAL library unavailable" }
        available = ok
    }
    external fun nativeInspect(path: String): String
    external fun nativeDrivers(): String
    external fun nativeVectorLayers(path: String): String
    external fun nativeReadVector(path: String, layerName: String): String
    external fun nativeRenderRaster(path: String, outputPngPath: String): String
    fun status(): String = if (available) "GDAL native engine loaded\n\nSupported drivers:\n${nativeDrivers()}" else "GDAL native engine is not loaded.\n$loadError\n\nBuild/install the arm64-v8a native runtime before using OGR import."
    fun inspect(path: String): String = if (available) nativeInspect(path) else status()
    fun vectorLayers(path: String): List<String> = if (available) nativeVectorLayers(path).split('\n').filter { it.isNotBlank() } else emptyList()
    fun readVector(path: String, layerName: String = ""): String {
        check(available) { "GDAL native engine is unavailable: ${loadError ?: "unknown error"}" }
        return nativeReadVector(path, layerName).also { check(!it.startsWith("ERROR:")) { it } }
    }
    fun renderRaster(path: String, outputPngPath: String): String {
        check(available) { "GDAL native engine is unavailable: ${loadError ?: "unknown error"}" }
        return nativeRenderRaster(path, outputPngPath).also { check(!it.startsWith("ERROR:")) { it } }
    }
}
