package com.agis.app

import org.json.JSONArray
import org.json.JSONObject

/** Portable aGIS project container. Geometry and attributes are stored as GeoJSON per layer. */
object GisProject {
    private const val FORMAT = "agis-project"
    private const val VERSION = 1

    fun encode(layers: List<GisLayer>, activeLayer: Int, centerLon: Double, centerLat: Double, zoom: Double, layerOrder: List<String> = emptyList(), rasters: List<GisRasterLayer> = emptyList()): String {
        val layerArray = JSONArray()
        layers.forEach { layer ->
            layerArray.put(JSONObject()
                .put("id", layer.id)
                .put("name", layer.name)
                .put("geometryType", layer.geometryType)
                .put("visible", layer.visible)
                .put("crs", layer.crs)
                .put("sourceFormat", layer.sourceFormat)
                .put("sourcePath", layer.sourcePath)
                .put("sourceUri", layer.sourceUri)
                .put("sourceLayerName", layer.sourceLayerName)
                .put("sourceTreeUri", layer.sourceTreeUri)
                .put("sourceRelativePath", layer.sourceRelativePath)
                .put("sourceContainerPath", layer.sourceContainerPath)
                .put("symbology", JSONObject()
                    .put("renderer", layer.symbology.renderer)
                    .put("attributeField", layer.symbology.attributeField)
                    .put("colorRamp", layer.symbology.colorRamp)
                    .put("classCount", layer.symbology.classCount)
                    .put("classificationMethod", layer.symbology.classificationMethod)
                    .put("manualBreaks", layer.symbology.manualBreaks)
                    .put("fillColor", layer.symbology.fillColor)
                    .put("lineColor", layer.symbology.lineColor)
                    .put("pointColor", layer.symbology.pointColor)
                    .put("outlineColor", layer.symbology.outlineColor)
                    .put("opacity", layer.symbology.opacity.toDouble())
                    .put("lineWidth", layer.symbology.lineWidth.toDouble())
                    .put("pointSize", layer.symbology.pointSize.toDouble())
                    .put("labelsEnabled", layer.symbology.labelsEnabled)
                    .put("labelField", layer.symbology.labelField)
                    .put("labelSize", layer.symbology.labelSize.toDouble())
                    .put("labelColor", layer.symbology.labelColor)
                    .put("labelHaloColor", layer.symbology.labelHaloColor)
                    .put("labelHaloWidth", layer.symbology.labelHaloWidth.toDouble())
                    .put("labelPlacement", layer.symbology.labelPlacement)
                    .put("customColorRamp", JSONArray().also { colors -> layer.symbology.customColorRamp.forEach { colors.put(it) } }))
                .put("geojson", GeoJson.encode(layer)))
        }
        val rasterArray = JSONArray()
        rasters.forEach { raster ->
            rasterArray.put(JSONObject()
                .put("id", raster.id).put("name", raster.name).put("pngPath", raster.pngPath)
                .put("sourcePath", raster.sourcePath).put("visible", raster.visible)
                .put("topLeftLon", raster.topLeftLon).put("topLeftLat", raster.topLeftLat)
                .put("topRightLon", raster.topRightLon).put("topRightLat", raster.topRightLat)
                .put("bottomRightLon", raster.bottomRightLon).put("bottomRightLat", raster.bottomRightLat)
                .put("bottomLeftLon", raster.bottomLeftLon).put("bottomLeftLat", raster.bottomLeftLat)
                .put("renderer", raster.renderer).put("band", raster.band)
                .put("redBand", raster.redBand).put("greenBand", raster.greenBand).put("blueBand", raster.blueBand)
                .put("colorRamp", raster.colorRamp).put("classCount", raster.classCount)
                .put("reverseRamp", raster.reverseRamp)
                .put("rasterMin", if (raster.rasterMin.isFinite()) raster.rasterMin else JSONObject.NULL)
                .put("rasterMax", if (raster.rasterMax.isFinite()) raster.rasterMax else JSONObject.NULL)
                .put("renderMaxDimension", raster.renderMaxDimension)
                .put("baseDisplayZoom", if (raster.baseDisplayZoom.isFinite()) raster.baseDisplayZoom else JSONObject.NULL)
                .put("classifiedLegend", raster.classifiedLegend)
                .put("customColorRamp", JSONArray().also { colors -> raster.customColorRamp.forEach { colors.put(it) } })
                .put("classBreaks", JSONArray().also { breaks -> raster.classBreaks.forEach { item ->
                    breaks.put(JSONObject().put("minimum", item.minimum).put("maximum", item.maximum).put("label", item.label).put("color", item.color))
                } })
            )
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("activeLayer", activeLayer.coerceIn(0, (layers.size - 1).coerceAtLeast(0)))
            .put("view", JSONObject().put("longitude", centerLon).put("latitude", centerLat).put("zoom", zoom))
            .put("layers", layerArray)
            .put("rasters", rasterArray)
            .put("layerOrder", JSONArray().also { order -> layerOrder.filter { it.startsWith("V:") || it.startsWith("R:") }.forEach { order.put(it) } })
            .toString(2)
    }

    data class Loaded(val layers: MutableList<GisLayer>, val activeLayer: Int,
                      val longitude: Double, val latitude: Double, val zoom: Double,
                      val layerOrder: List<String>, val rasters: MutableList<GisRasterLayer>)

    fun decode(source: String): Loaded {
        val root = JSONObject(source)
        require(root.optString("format") == FORMAT) { "Not an aGIS project file" }
        require(root.optInt("version", -1) == VERSION) { "Unsupported aGIS project version" }
        val array = root.getJSONArray("layers")
        val layers = mutableListOf<GisLayer>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val layer = GeoJson.parse(item.getString("geojson"), item.optString("name", "Layer ${i + 1}"))
            layer.id = item.optString("id", layer.id)
            layer.name = item.optString("name", layer.name)
            layer.geometryType = item.optString("geometryType", layer.geometryType)
            layer.visible = item.optBoolean("visible", true)
            layer.crs = item.optString("crs", "EPSG:4326")
            layer.sourceFormat = item.optString("sourceFormat", "")
            layer.sourcePath = item.optString("sourcePath", "")
            layer.sourceUri = item.optString("sourceUri", "")
            layer.sourceLayerName = item.optString("sourceLayerName", "")
            layer.sourceTreeUri = item.optString("sourceTreeUri", "")
            layer.sourceRelativePath = item.optString("sourceRelativePath", "")
            layer.sourceContainerPath = item.optString("sourceContainerPath", "")
            val style = item.optJSONObject("symbology") ?: JSONObject()
            layer.symbology.renderer = style.optInt("renderer", 0).coerceIn(0, 2)
            layer.symbology.attributeField = style.optString("attributeField", "")
            layer.symbology.colorRamp = style.optInt("colorRamp", 0).coerceIn(0, 5)
            layer.symbology.classCount = style.optInt("classCount", 5).coerceIn(2, 20)
            layer.symbology.classificationMethod = style.optString("classificationMethod", "Equal Interval")
                .takeIf { it in listOf("Equal Interval", "Quantile", "Natural Breaks (Jenks)", "Standard Deviation", "Manual Interval") }
                ?: "Equal Interval"
            layer.symbology.manualBreaks = style.optString("manualBreaks", "")
            style.optJSONArray("customColorRamp")?.let { colors ->
                val saved = (0 until colors.length()).map { colors.optString(it) }
                    .filter { it.matches(Regex("#[0-9A-Fa-f]{6}")) }
                if (saved.size >= 2) layer.symbology.customColorRamp = saved
            }
            layer.symbology.fillColor = style.optString("fillColor", "#70A7D8")
            layer.symbology.lineColor = style.optString("lineColor", "#1769AA")
            layer.symbology.pointColor = style.optString("pointColor", "#D65B48")
            layer.symbology.outlineColor = style.optString("outlineColor", "#233746")
            layer.symbology.opacity = style.optDouble("opacity", 0.32).toFloat().coerceIn(0f, 1f)
            layer.symbology.lineWidth = style.optDouble("lineWidth", 2.5).toFloat().coerceIn(0.5f, 15f)
            layer.symbology.pointSize = style.optDouble("pointSize", 5.0).toFloat().coerceIn(0.5f, 15f)
            layer.symbology.labelsEnabled = style.optBoolean("labelsEnabled", false)
            layer.symbology.labelField = style.optString("labelField", "")
            layer.symbology.labelSize = style.optDouble("labelSize", 12.0).toFloat().coerceIn(8f, 36f)
            layer.symbology.labelColor = style.optString("labelColor", "#202020")
            layer.symbology.labelHaloColor = style.optString("labelHaloColor", "#FFFFFF")
            layer.symbology.labelHaloWidth = style.optDouble("labelHaloWidth", 1.5).toFloat().coerceIn(0f, 8f)
            layer.symbology.labelPlacement = style.optString("labelPlacement", "point").takeIf { it == "point" || it == "line" } ?: "point"
            layers.add(layer)
        }
        val rasters = mutableListOf<GisRasterLayer>()
        val rasterArray = root.optJSONArray("rasters")
        if (rasterArray != null) for (i in 0 until rasterArray.length()) {
            val item = rasterArray.optJSONObject(i) ?: continue
            val colorsArray = item.optJSONArray("customColorRamp")
            val colors = if (colorsArray == null) listOf("#440154", "#3B528B", "#21918C", "#5EC962", "#FDE725") else
                (0 until colorsArray.length()).map { colorsArray.optString(it) }
                    .filter { it.matches(Regex("#[0-9A-Fa-f]{6}")) }.ifEmpty { listOf("#000000", "#FFFFFF") }
            val breaksArray = item.optJSONArray("classBreaks")
            val breaks = if (breaksArray == null) emptyList() else (0 until breaksArray.length()).mapNotNull { index ->
                val b = breaksArray.optJSONObject(index) ?: return@mapNotNull null
                val low = b.optDouble("minimum", Double.NaN)
                val high = b.optDouble("maximum", Double.NaN)
                val color = b.optString("color", "#000000")
                if (low.isFinite() && high.isFinite() && high > low && color.matches(Regex("#[0-9A-Fa-f]{6}")))
                    GisRasterClassBreak(low, high, b.optString("label", "Class ${index + 1}"), color) else null
            }
            rasters.add(GisRasterLayer(
                id = item.optString("id", java.util.UUID.randomUUID().toString()),
                name = item.optString("name", "Raster ${i + 1}"), pngPath = item.optString("pngPath", ""),
                sourcePath = item.optString("sourcePath", ""), visible = item.optBoolean("visible", true),
                topLeftLon = item.optDouble("topLeftLon", 0.0), topLeftLat = item.optDouble("topLeftLat", 0.0),
                topRightLon = item.optDouble("topRightLon", 0.0), topRightLat = item.optDouble("topRightLat", 0.0),
                bottomRightLon = item.optDouble("bottomRightLon", 0.0), bottomRightLat = item.optDouble("bottomRightLat", 0.0),
                bottomLeftLon = item.optDouble("bottomLeftLon", 0.0), bottomLeftLat = item.optDouble("bottomLeftLat", 0.0),
                renderer = item.optInt("renderer", 0).coerceIn(0, 3), band = item.optInt("band", 1).coerceAtLeast(1),
                redBand = item.optInt("redBand", 1).coerceAtLeast(1), greenBand = item.optInt("greenBand", 2).coerceAtLeast(1),
                blueBand = item.optInt("blueBand", 3).coerceAtLeast(1), colorRamp = item.optInt("colorRamp", 0).coerceIn(0, 6),
                classCount = item.optInt("classCount", 5).coerceIn(2, 20), reverseRamp = item.optBoolean("reverseRamp", false),
                rasterMin = item.optDouble("rasterMin", Double.NaN), rasterMax = item.optDouble("rasterMax", Double.NaN),
                renderMaxDimension = item.optInt("renderMaxDimension", 4096).coerceIn(512, 8192),
                baseDisplayZoom = item.optDouble("baseDisplayZoom", Double.NaN),
                customColorRamp = colors, classBreaks = breaks, classifiedLegend = item.optBoolean("classifiedLegend", true)
            ))
        }
        val view = root.optJSONObject("view") ?: JSONObject()
        val orderArray = root.optJSONArray("layerOrder")
        val order = if (orderArray == null) emptyList() else (0 until orderArray.length()).map { orderArray.getString(it) }
        return Loaded(layers, root.optInt("activeLayer", 0).coerceIn(0, (layers.size - 1).coerceAtLeast(0)),
            view.optDouble("longitude", 90.41), view.optDouble("latitude", 23.81), view.optDouble("zoom", 6.0), order, rasters)
    }
}
