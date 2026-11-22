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

    fun calculate(context: Context, values: List<List<Double>>): String = try {
        start(context)
        val rows = values.map { row -> row.map { it } }
        Python.getInstance().getModule("agis_runtime")
            .callAttr("array_calculation", rows).toString()
    } catch (e: Exception) {
        "NumPy calculation failed: " + e.message
    }
}
