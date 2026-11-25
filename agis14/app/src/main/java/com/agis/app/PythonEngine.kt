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

    fun rasterCalculator(context: Context, input: String, expression: String, output: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_calculator", input, expression, output).toString()
    }

    fun rasterReproject(context: Context, input: String, output: String, crs: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_reproject", input, output, crs).toString()
    }

    fun rasterResample(context: Context, input: String, output: String, scale: Double): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_resample", input, output, scale).toString()
    }

    fun rasterStatistics(context: Context, input: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_statistics", input).toString()
    }

    fun rasterConvert(context: Context, input: String, output: String, driver: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_convert", input, output, driver).toString()
    }


    fun rasterHistogram(context: Context, input: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime").callAttr("raster_histogram_json", input).toString()
    }

    fun rasterReclassify(context: Context, input: String, output: String, method: String,
                         classCount: Int, breaks: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_reclassify", input, output, method, classCount, breaks).toString()
    }

    fun rasterClip(context: Context, input: String, output: String, bounds: List<Double>): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_clip_bounds", input, output, bounds[0], bounds[1], bounds[2], bounds[3]).toString()
    }

    fun rasterToPolygon(context: Context, input: String, output: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_to_polygon", input, output).toString()
    }

    fun vectorToRaster(context: Context, geojson: String, output: String, pixelSize: Double): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("vector_to_raster", geojson, output, pixelSize).toString()
    }

    fun exportVector(context: Context, geojson: String, name: String, outputDir: String, format: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("export_vector_geojson", geojson, name, outputDir, format).toString()
    }

    fun overwriteVectorLayer(context: Context, sourcePath: String, layerName: String, geojson: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("overwrite_vector_layer", sourcePath, layerName, geojson).toString()
    }

    fun zipVectorFolder(context: Context, folderPath: String, outputPath: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("zip_vector_folder", folderPath, outputPath).toString()
    }

    fun rasterClipByLayer(context: Context, input: String, output: String,
                          geoJson: String, mode: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_clip_by_geojson", input, output, geoJson, mode).toString()
    }

    fun rasterCalculatorMulti(context: Context, inputsJson: String, expression: String,
                              output: String, resampling: String = "bilinear"): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_calculator_multi", inputsJson, expression, output, resampling).toString()
    }

    @Synchronized
    fun renderRasterTile(context: Context, sourcePath: String, z: Int, x: Int, y: Int,
                         renderer: Int, band: Int, redBand: Int, greenBand: Int, blueBand: Int,
                         ramp: Int, reverse: Boolean, classCount: Int, customColors: List<String>,
                         outputPath: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime").callAttr(
            "render_xyz_raster_tile", sourcePath, z, x, y, renderer, band,
            redBand, greenBand, blueBand, ramp, reverse, classCount,
            customColors, outputPath
        ).toString()
    }

    fun rasterComposite(context: Context, red: String, green: String, blue: String, output: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_composite_rgb", red, green, blue, output).toString()
    }

    fun calculateSpectralIndices(context: Context, inputsJson: String, selectedJson: String, outputDir: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("calculate_spectral_indices", inputsJson, selectedJson, outputDir).toString()
    }

    fun rasterCompositeStack(context: Context, inputsJson: String, output: String, resampling: String = "bilinear"): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("raster_composite_stack", inputsJson, output, resampling).toString()
    }

    fun supervisedClassification(context: Context, raster: String, trainingGeoJson: String,
                                 classField: String, method: String, output: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("supervised_classification", raster, trainingGeoJson, classField, method, output).toString()
    }

    fun trainingSignatureJson(context: Context, raster: String, trainingGeoJson: String, classField: String): String {
        start(context)
        return Python.getInstance().getModule("agis_runtime")
            .callAttr("training_signature_json", raster, trainingGeoJson, classField).toString()
    }

    fun setPythonLayers(context: Context, layersJson: String) {
        start(context)
        Python.getInstance().getModule("agis_runtime")
            .callAttr("set_layer_registry", layersJson)
    }

    fun advancedTool(context: Context, tool: String, inputGeoJson: String,
                     secondGeoJson: String, rasterPath: String, secondRasterPath: String,
                     optionsJson: String, outputPath: String): String {
        start(context)
        return Python.getInstance().getModule("agis_advanced").callAttr(
            "run_advanced_tool", tool, inputGeoJson, secondGeoJson,
            rasterPath, secondRasterPath, optionsJson, outputPath
        ).toString()
    }

    data class PythonRunResult(val output: String, val plotPath: String?)

    fun executePython(context: Context, code: String): PythonRunResult {
        start(context)
        val module = Python.getInstance().getModule("agis_runtime")
        val output = module.callAttr("execute_python", code).toString()
        val plot = module.callAttr("consume_last_plot_path").toString()
            .takeUnless { it.isBlank() || it == "None" }
        return PythonRunResult(output, plot)
    }
}