package com.agis.app

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

/** Embedded CPython bridge for the packaged NumPy, GDAL/osgeo and Rasterio stack. */
object PythonEngine {
    @Synchronized
    private fun start(context: Context) {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
        }
    }

    fun numpyStatus(context: Context): String = try {
        start(context)
        Python.getInstance()
            .getModule("agis_runtime")
            .callAttr("numpy_status")
            .toString()
    } catch (e: Exception) {
        "Python / NumPy is unavailable.\n" + e.javaClass.simpleName + ": " + e.message
    }


    fun rasterioMetadata(context: Context, path: String): String = try {
        start(context)
        Python.getInstance().getModule("agis_runtime")
            .callAttr("rasterio_metadata", path).toString()
    } catch (e: Exception) {
        "Rasterio metadata failed: " + e.javaClass.simpleName + ": " + e.message
    }

    fun rasterStatistics(context: Context, path: String): String = try {
        start(context)
        Python.getInstance().getModule("agis_runtime").callAttr("raster_statistics", path).toString()
    } catch (e: Exception) {
        "Raster statistics failed: " + e.javaClass.simpleName + ": " + e.message
    }

    fun runRasterTool(context: Context, action: String, inputPath: String, outputPath: String,
                      options: String = ""): String = try {
        start(context)
        val module = Python.getInstance().getModule("agis_runtime")
        when (action) {
            "calculator" -> module.callAttr("raster_calculate", inputPath, outputPath, options).toString()
            "reclassify" -> module.callAttr("raster_reclassify", inputPath, outputPath, options.toInt()).toString()
            "clip" -> {
                val p = options.split(",").map { it.trim().toDouble() }
                require(p.size == 4) { "Enter west,south,east,north" }
                module.callAttr("raster_clip_bounds", inputPath, outputPath, p[0], p[1], p[2], p[3]).toString()
            }
            "resample" -> {
                val p = options.split(",").map { it.trim().toInt() }
                require(p.size == 2) { "Enter output width,height" }
                module.callAttr("raster_resample", inputPath, outputPath, p[0], p[1]).toString()
            }
            "slope", "aspect", "hillshade" -> module.callAttr("raster_terrain", inputPath, outputPath, action).toString()
            "raster-convert" -> module.callAttr("raster_convert", inputPath, outputPath).toString()
            "raster-to-polygon" -> module.callAttr("raster_to_polygon", inputPath, outputPath).toString()
            "vector-convert" -> module.callAttr("vector_convert", inputPath, outputPath).toString()
            "polygon-to-raster" -> module.callAttr("polygon_to_raster", inputPath, outputPath, options.toDouble()).toString()
            else -> error("Unknown GIS processing tool: $action")
        }
    } catch (e: Exception) {
        throw IllegalStateException("GIS tool '$action' failed: " + e.javaClass.simpleName + ": " + e.message, e)
    }

    fun calculate(context: Context, values: List<List<Double>>): String = try {
        start(context)
        val rows = values.map { row -> row.map { it } }
        Python.getInstance().getModule("agis_runtime")
            .callAttr("array_calculation", rows).toString()
    } catch (e: Exception) {
        "NumPy calculation failed: " + e.message
    }
}
