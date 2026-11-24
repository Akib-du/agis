package com.agis.app

import android.content.Context
import java.io.File

/** JNI bridge to the GDAL/OGR + PROJ runtime. Native binaries are built for arm64-v8a. */
object GdalEngine {
    @Volatile private var loadError: String? = null
    val available: Boolean
    init {
        var ok = false
        try { System.loadLibrary("agis_gdal"); ok = true }
        catch (e: UnsatisfiedLinkError) { loadError = e.message ?: "Native GDAL library unavailable" }
        available = ok
    }

    external fun nativeConfigureDataPaths(gdalDataPath: String, projDataPath: String)
    external fun nativeInspect(path: String): String
    external fun nativeDrivers(): String
    external fun nativeVectorLayers(path: String): String
    external fun nativeReadVector(path: String, layerName: String): String
    external fun nativeRenderRaster(path: String, outputPngPath: String, band: Int, renderer: Int, ramp: Int, reverse: Boolean, customColors: String, classCount: Int, maxDimension: Int): String


    external fun nativeRenderRasterTile(
        path: String, outputPngPath: String, z: Int, x: Int, y: Int,
        band: Int, redBand: Int, greenBand: Int, blueBand: Int,
        renderer: Int, ramp: Int, reverse: Boolean, customColors: String, classCount: Int
    ): String

    fun renderRasterTile(
        path: String, outputPngPath: String, z: Int, x: Int, y: Int,
        band: Int, redBand: Int, greenBand: Int, blueBand: Int,
        renderer: Int, ramp: Int, reverse: Boolean, customColors: String, classCount: Int
    ): String {
        check(available) { status() }
        val result = nativeRenderRasterTile(
            path, outputPngPath, z, x, y, band, redBand, greenBand, blueBand,
            renderer, ramp, reverse, customColors, classCount
        )
        check(result == "OK") { result }
        return result
    }

    /** Copy GDAL/PROJ resource databases from APK assets into writable app storage. */
    fun initialize(context: Context) {
        if (!available) return
        val app = context.applicationContext
        val gdalDir = File(app.filesDir, "gdal-data")
        val projDir = File(app.filesDir, "proj-data")
        val marker = File(app.filesDir, ".agis-native-data-ready")
        if (!marker.exists()) {
            copyAssetTree(app, "gdal-data", gdalDir)
            copyAssetTree(app, "proj-data", projDir)
            marker.writeText("GDAL/PROJ data copied")
        }
        nativeConfigureDataPaths(gdalDir.absolutePath, projDir.absolutePath)
    }

    private fun copyAssetTree(context: Context, assetPath: String, output: File) {
        val children = context.assets.list(assetPath) ?: emptyArray()
        if (children.isNotEmpty()) {
            output.mkdirs()
            children.forEach { child -> copyAssetTree(context, "$assetPath/$child", File(output, child)) }
        } else {
            output.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                output.outputStream().use { target -> input.copyTo(target) }
            }
        }
    }

    fun status(): String = if (available) "GDAL native engine loaded\n\nSupported drivers:\n${nativeDrivers()}"
        else "GDAL native engine is not loaded.\n${loadError ?: "Native GDAL unavailable"}"
    fun inspect(path: String): String = if (available) nativeInspect(path) else status()
    fun vectorLayers(path: String): List<String> = if (available) nativeVectorLayers(path).split('\n').filter { it.isNotBlank() } else emptyList()
    fun readVector(path: String, layerName: String = ""): String {
        check(available) { "GDAL native engine is unavailable: ${loadError ?: "unknown error"}" }
        return nativeReadVector(path, layerName).also { check(!it.startsWith("ERROR:")) { it } }
    }
    fun renderRaster(
        path: String, outputPngPath: String, band: Int = 1, renderer: Int = 0,
        ramp: Int = 0, reverse: Boolean = false, customColors: List<String> = emptyList(), classCount: Int = 5,
        maxDimension: Int = 4096
    ): String {
        check(available) { "GDAL native engine is unavailable: ${loadError ?: "unknown error"}" }
        val encodedColors = customColors.joinToString(",") { it.removePrefix("#") }
        return nativeRenderRaster(path, outputPngPath, band, renderer, ramp, reverse, encodedColors, classCount, maxDimension.coerceIn(512, 8192))
            .also { check(!it.startsWith("ERROR:")) { it } }
    }
}
