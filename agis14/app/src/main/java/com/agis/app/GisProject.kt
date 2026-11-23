package com.agis.app

import org.json.JSONArray
import org.json.JSONObject

/** Portable aGIS project container. Geometry and attributes are stored as GeoJSON per layer. */
object GisProject {
    private const val FORMAT = "agis-project"
    private const val VERSION = 1

    fun encode(layers: List<GisLayer>, activeLayer: Int, centerLon: Double, centerLat: Double, zoom: Double, layerOrder: List<String> = emptyList()): String {
        val layerArray = JSONArray()
        layers.forEach { layer ->
            layerArray.put(JSONObject()
                .put("id", layer.id)
                .put("name", layer.name)
                .put("geometryType", layer.geometryType)
                .put("visible", layer.visible)
                .put("crs", layer.crs)
                .put("labelsVisible", layer.labelsVisible)
                .put("labelField", layer.labelField)
                .put("labelTextSize", layer.labelTextSize.toDouble())
                .put("labelTextColor", layer.labelTextColor)
                .put("labelHaloColor", layer.labelHaloColor)
                .put("labelHaloWidth", layer.labelHaloWidth.toDouble())
                .put("labelPlacement", layer.labelPlacement)
                .put("geojson", GeoJson.encode(layer)))
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("activeLayer", activeLayer.coerceIn(0, (layers.size - 1).coerceAtLeast(0)))
            .put("view", JSONObject().put("longitude", centerLon).put("latitude", centerLat).put("zoom", zoom))
            .put("layers", layerArray)
            .put("layerOrder", JSONArray().also { order -> layerOrder.filter { it.startsWith("V:") }.forEach { order.put(it) } })
            .toString(2)
    }

    data class Loaded(val layers: MutableList<GisLayer>, val activeLayer: Int,
                      val longitude: Double, val latitude: Double, val zoom: Double,
                      val layerOrder: List<String>)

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
            layer.labelsVisible = item.optBoolean("labelsVisible", false)
            layer.labelField = item.optString("labelField", "")
            layer.labelTextSize = item.optDouble("labelTextSize", 12.0).toFloat()
            layer.labelTextColor = item.optString("labelTextColor", "#202020")
            layer.labelHaloColor = item.optString("labelHaloColor", "#FFFFFF")
            layer.labelHaloWidth = item.optDouble("labelHaloWidth", 1.5).toFloat()
            layer.labelPlacement = item.optString("labelPlacement", "point")
            layers.add(layer)
        }
        val view = root.optJSONObject("view") ?: JSONObject()
        val orderArray = root.optJSONArray("layerOrder")
        val order = if (orderArray == null) emptyList() else (0 until orderArray.length()).map { orderArray.getString(it) }
        return Loaded(layers, root.optInt("activeLayer", 0).coerceIn(0, (layers.size - 1).coerceAtLeast(0)),
            view.optDouble("longitude", 90.41), view.optDouble("latitude", 23.81), view.optDouble("zoom", 6.0), order)
    }
}
