package com.agis.app

import org.json.JSONArray
import org.json.JSONObject
import org.locationtech.jts.geom.*
import java.util.UUID

data class GisFeature(val id:String=UUID.randomUUID().toString(), var geometry:Geometry,
                      val attributes:LinkedHashMap<String,String> = linkedMapOf())
data class GisLayer(var id:String=UUID.randomUUID().toString(), var name:String, var geometryType:String,
                    val features:MutableList<GisFeature> = mutableListOf(), var visible:Boolean=true,
                    var crs:String="EPSG:4326", val symbology:GisVectorStyle=GisVectorStyle(),
                    var sourceFormat:String="", var sourcePath:String="", var sourceUri:String="",
                    var sourceLayerName:String="", var sourceTreeUri:String="", var sourceRelativePath:String="",
                    var sourceContainerPath:String="")

data class GisVectorStyle(
    var renderer:Int=0, var attributeField:String="", var colorRamp:Int=0, var classCount:Int=5,
    var classificationMethod:String="Equal Interval", var manualBreaks:String="",
    var fillColor:String="#70A7D8", var lineColor:String="#1769AA", var pointColor:String="#D65B48",
    var outlineColor:String="#233746", var opacity:Float=0.32f, var lineWidth:Float=2.5f, var pointSize:Float=5f,
    var customColorRamp: List<String> = listOf("#440154", "#3B528B", "#21918C", "#5EC962", "#FDE725"),
    var labelsEnabled: Boolean = false,
    var labelField: String = "",
    var labelSize: Float = 12f,
    var labelColor: String = "#202020",
    var labelHaloColor: String = "#FFFFFF",
    var labelHaloWidth: Float = 1.5f,
    var labelPlacement: String = "point"
)

object GeoJson {
    private val gf=GeometryFactory()
    fun parse(s:String,name:String):GisLayer {
        val root=JSONObject(s)
        val fs=if(root.optString("type")=="Feature") JSONArray().put(root) else root.optJSONArray("features") ?: error("Expected FeatureCollection")
        val out=mutableListOf<GisFeature>()
        for(i in 0 until fs.length()) {
            val f=fs.getJSONObject(i); val g=f.optJSONObject("geometry") ?: continue
            val props=f.optJSONObject("properties") ?: JSONObject(); val attrs=linkedMapOf<String,String>()
            val it=props.keys(); while(it.hasNext()){val k=it.next();attrs[k]=props.opt(k)?.toString() ?: ""}
            out.add(GisFeature(f.opt("id")?.toString() ?: UUID.randomUUID().toString(),readGeometry(g),attrs))
        }
        return GisLayer(name=name,geometryType=out.firstOrNull()?.geometry?.geometryType ?: "Geometry",features=out)
    }
    fun encode(l:GisLayer):String {
        // Stream compact GeoJSON directly into one buffer. Building a tree of
        // JSONObject/JSONArray objects for every vertex is very expensive for
        // city-scale polygon layers (e.g. Dhaka administrative boundaries).
        val out = StringBuilder(1024 * 64)
        fun appendCoordinate(c: Coordinate) {
            out.append('[').append(c.x).append(',').append(c.y).append(']')
        }
        fun appendLine(coords: Array<Coordinate>) {
            out.append('[')
            coords.forEachIndexed { index, coordinate ->
                if (index > 0) out.append(',')
                appendCoordinate(coordinate)
            }
            out.append(']')
        }
        fun appendPolygon(polygon: Polygon) {
            out.append('[')
            appendLine(polygon.exteriorRing.coordinates)
            for (i in 0 until polygon.numInteriorRing) {
                out.append(',')
                appendLine(polygon.getInteriorRingN(i).coordinates)
            }
            out.append(']')
        }
        fun appendGeometry(geometry: Geometry) {
            out.append("{\"type\":").append(JSONObject.quote(geometry.geometryType))
                .append(",\"coordinates\":")
            when (geometry) {
                is Point -> appendCoordinate(geometry.coordinate)
                is MultiPoint -> {
                    out.append('[')
                    for (i in 0 until geometry.numGeometries) {
                        if (i > 0) out.append(',')
                        appendCoordinate(geometry.getGeometryN(i).coordinate)
                    }
                    out.append(']')
                }
                is Polygon -> appendPolygon(geometry)
                is MultiPolygon -> {
                    out.append('[')
                    for (i in 0 until geometry.numGeometries) {
                        if (i > 0) out.append(',')
                        appendPolygon(geometry.getGeometryN(i) as Polygon)
                    }
                    out.append(']')
                }
                is LineString -> appendLine(geometry.coordinates)
                is MultiLineString -> {
                    out.append('[')
                    for (i in 0 until geometry.numGeometries) {
                        if (i > 0) out.append(',')
                        appendLine(geometry.getGeometryN(i).coordinates)
                    }
                    out.append(']')
                }
                else -> error("Unsupported export ${geometry.geometryType}")
            }
            out.append('}')
        }
        out.append("{\"type\":\"FeatureCollection\",\"features\":[")
        l.features.forEachIndexed { index, feature ->
            if (index > 0) out.append(',')
            out.append("{\"type\":\"Feature\",\"id\":")
                .append(JSONObject.quote(feature.id))
                .append(",\"geometry\":")
            appendGeometry(feature.geometry)
            out.append(",\"properties\":{")
            feature.attributes.entries.forEachIndexed { fieldIndex, entry ->
                if (fieldIndex > 0) out.append(',')
                out.append(JSONObject.quote(entry.key)).append(':')
                    .append(JSONObject.quote(entry.value))
            }
            out.append("}}")
        }
        out.append("]}")
        return out.toString()
    }
    private fun readGeometry(o:JSONObject):Geometry {
        val t=o.getString("type");val a=o.optJSONArray("coordinates")
        fun c(j:JSONArray)=Coordinate(j.getDouble(0),j.getDouble(1))
        fun cs(j:JSONArray)=Array(j.length()){c(j.getJSONArray(it))}
        fun poly(j:JSONArray):Polygon {
            val shell=gf.createLinearRing(cs(j.getJSONArray(0)))
            val holes=Array(j.length()-1){gf.createLinearRing(cs(j.getJSONArray(it+1)))}
            return gf.createPolygon(shell,holes)
        }
        return when(t) {
            "Point"->gf.createPoint(c(a!!))
            "MultiPoint"->gf.createMultiPointFromCoords(cs(a!!))
            "LineString"->gf.createLineString(cs(a!!))
            "MultiLineString"->gf.createMultiLineString(Array(a!!.length()){gf.createLineString(cs(a.getJSONArray(it)))})
            "Polygon"->poly(a!!)
            "MultiPolygon"->gf.createMultiPolygon(Array(a!!.length()){poly(a.getJSONArray(it))})
            else->error("Unsupported geometry $t")
        }
    }
    private fun writeGeometry(g:Geometry):JSONObject {
        fun cj(c:Coordinate)=JSONArray().put(c.x).put(c.y)
        fun ca(cs:Array<Coordinate>)=JSONArray().also{a->cs.forEach{a.put(cj(it))}}
        return when(g) {
            is Point->JSONObject().put("type","Point").put("coordinates",cj(g.coordinate))
            is MultiPoint->JSONObject().put("type","MultiPoint").put("coordinates",JSONArray().also{a->(0 until g.numGeometries).forEach{a.put(cj(g.getGeometryN(it).coordinate))}})
            is LineString->JSONObject().put("type","LineString").put("coordinates",ca(g.coordinates))
            is Polygon->JSONObject().put("type","Polygon").put("coordinates",JSONArray().also{a->a.put(ca(g.exteriorRing.coordinates));for(i in 0 until g.numInteriorRing)a.put(ca(g.getInteriorRingN(i).coordinates))})
            is MultiLineString->JSONObject().put("type","MultiLineString").put("coordinates",JSONArray().also{a->(0 until g.numGeometries).forEach{a.put(ca(g.getGeometryN(it).coordinates))}})
            is MultiPolygon->JSONObject().put("type","MultiPolygon").put("coordinates",JSONArray().also{a->(0 until g.numGeometries).forEach{a.put(writeGeometry(g.getGeometryN(it)).getJSONArray("coordinates"))}})
            else->error("Unsupported export ${g.geometryType}")
        }
    }
}


/** A georeferenced image preview displayed as a MapLibre image/raster overlay. */
data class GisRasterClassBreak(var minimum: Double, var maximum: Double, var label: String, var color: String)

data class GisRasterLayer(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var pngPath: String,
    val topLeftLon: Double, val topLeftLat: Double,
    val topRightLon: Double, val topRightLat: Double,
    val bottomRightLon: Double, val bottomRightLat: Double,
    val bottomLeftLon: Double, val bottomLeftLat: Double,
    var visible: Boolean = true,
    val sourcePath: String = "",
    var renderer: Int = 0,
    var band: Int = 1,
    var redBand: Int = 1,
    var greenBand: Int = 2,
    var blueBand: Int = 3,
    var colorRamp: Int = 0,
    var classCount: Int = 5,
    var reverseRamp: Boolean = false,
    var rasterMin: Double = Double.NaN,
    var rasterMax: Double = Double.NaN,
    /** Highest source-derived preview dimension currently rendered for adaptive zoom. */
    var renderMaxDimension: Int = 4096,
    /** Camera zoom at which the initial full-extent preview was fitted. */
    var baseDisplayZoom: Double = Double.NaN,
    var isRenderingHigherResolution: Boolean = false,
    var customColorRamp: List<String> = listOf("#440154", "#3B528B", "#21918C", "#5EC962", "#FDE725"),
    var classBreaks: List<GisRasterClassBreak> = emptyList(),
    var classifiedLegend: Boolean = true
)
