package com.agis.app

import org.locationtech.jts.geom.*
import org.locationtech.jts.operation.union.UnaryUnionOp
import kotlin.math.*

object VectorAnalysis {
    fun buffer(l:GisLayer,distanceMeters:Double):GisLayer {
        require(distanceMeters>0)
        val out=l.features.map{f->
            val projected=transform(f.geometry,true)
            GisFeature(geometry=transform(projected.buffer(distanceMeters,12),false),
                attributes=LinkedHashMap(f.attributes).apply{put("buffer_m",distanceMeters.toString())})
        }.toMutableList()
        return GisLayer(name="${l.name}_Buffer",geometryType="Polygon",features=out)
    }
    fun clip(input:GisLayer,mask:GisLayer):GisLayer {
        require(mask.features.isNotEmpty())
        val union=UnaryUnionOp.union(mask.features.map{it.geometry})
        val out=input.features.mapNotNull{f->val g=f.geometry.intersection(union);if(g.isEmpty)null else GisFeature(geometry=g,attributes=LinkedHashMap(f.attributes))}.toMutableList()
        return GisLayer(name="${input.name}_Clip",geometryType=out.firstOrNull()?.geometry?.geometryType ?: "Geometry",features=out)
    }
    fun merge(a:GisLayer,b:GisLayer):GisLayer {
        require(a.crs==b.crs){"CRS mismatch"}
        return GisLayer(name="${a.name}_${b.name}_Merge",geometryType=if(a.geometryType==b.geometryType)a.geometryType else "Geometry",
            features=(a.features+b.features).map{GisFeature(geometry=it.geometry.copy(),attributes=LinkedHashMap(it.attributes))}.toMutableList())
    }
    fun dissolve(l:GisLayer, field:String?=null):GisLayer {
        require(l.features.isNotEmpty()) { "Input layer has no features" }
        val groups = if (field.isNullOrBlank()) mapOf("All features" to l.features)
            else l.features.groupBy { it.attributes[field] ?: "" }
        val out = groups.map { (key, features) ->
            val geometry = UnaryUnionOp.union(features.map { it.geometry })
            val attrs = linkedMapOf<String,String>()
            if (!field.isNullOrBlank()) attrs[field] = key
            GisFeature(geometry=geometry, attributes=attrs)
        }.toMutableList()
        return GisLayer(name="${l.name}_Dissolve",geometryType=out.firstOrNull()?.geometry?.geometryType ?: l.geometryType,crs=l.crs,features=out)
    }
    fun intersect(a:GisLayer,b:GisLayer):GisLayer {
        require(a.crs==b.crs) { "Input layers must use the same CRS" }
        require(a.features.isNotEmpty() && b.features.isNotEmpty()) { "Both layers must contain features" }
        val out = mutableListOf<GisFeature>()
        for (left in a.features) for (right in b.features) {
            val geometry = left.geometry.intersection(right.geometry)
            if (!geometry.isEmpty) {
                val attrs = LinkedHashMap<String,String>()
                left.attributes.forEach { (k,v) -> attrs[if (k in right.attributes) "input_$k" else k] = v }
                right.attributes.forEach { (k,v) -> attrs[if (k in left.attributes) "overlay_$k" else k] = v }
                out.add(GisFeature(geometry=geometry,attributes=attrs))
            }
        }
        return GisLayer(name="${a.name}_Intersect",geometryType=out.firstOrNull()?.geometry?.geometryType ?: "Geometry",crs=a.crs,features=out)
    }
    fun reproject(l:GisLayer,target:String):GisLayer {
        require((l.crs=="EPSG:4326"&&target=="EPSG:3857")||(l.crs=="EPSG:3857"&&target=="EPSG:4326")){"Supported: EPSG:4326 ↔ EPSG:3857"}
        val forward=target=="EPSG:3857"
        return GisLayer(name="${l.name}_$target",geometryType=l.geometryType,crs=target,
            features=l.features.map{GisFeature(geometry=transform(it.geometry,forward),attributes=LinkedHashMap(it.attributes))}.toMutableList())
    }
    fun union(a:GisLayer,b:GisLayer):GisLayer {
        require(a.crs==b.crs) { "Input layers must use the same CRS" }
        require(a.features.isNotEmpty() && b.features.isNotEmpty())
        val out=mutableListOf<GisFeature>()
        for(left in a.features) for(right in b.features) {
            val g=left.geometry.intersection(right.geometry)
            if(!g.isEmpty) {
                val attrs=LinkedHashMap<String,String>()
                left.attributes.forEach{(k,v)->attrs[if(k in right.attributes) "input_$k" else k]=v}
                right.attributes.forEach{(k,v)->attrs[if(k in left.attributes) "overlay_$k" else k]=v}
                out.add(GisFeature(geometry=g,attributes=attrs))
            }
        }
        val all=UnaryUnionOp.union(a.features.map{it.geometry}+b.features.map{it.geometry})
        val covered=if(out.isEmpty()) all.factory.createGeometryCollection() else UnaryUnionOp.union(out.map{it.geometry})
        val remainder=all.difference(covered)
        if(!remainder.isEmpty) out.add(GisFeature(geometry=remainder,attributes=linkedMapOf()))
        return GisLayer(name="${a.name}_Union",geometryType=out.firstOrNull()?.geometry?.geometryType ?: "Geometry",crs=a.crs,features=out)
    }
    fun erase(input:GisLayer,eraseLayer:GisLayer):GisLayer {
        require(input.crs==eraseLayer.crs) { "Input layers must use the same CRS" }
        require(eraseLayer.features.isNotEmpty())
        val mask=UnaryUnionOp.union(eraseLayer.features.map{it.geometry})
        val out=input.features.mapNotNull { f ->
            val g=f.geometry.difference(mask)
            if(g.isEmpty) null else GisFeature(geometry=g,attributes=LinkedHashMap(f.attributes))
        }.toMutableList()
        return GisLayer(name="${input.name}_Erase",geometryType=out.firstOrNull()?.geometry?.geometryType ?: input.geometryType,crs=input.crs,features=out)
    }
    fun identity(input:GisLayer,overlay:GisLayer):GisLayer {
        require(input.crs==overlay.crs) { "Input layers must use the same CRS" }
        val out=mutableListOf<GisFeature>()
        for(left in input.features) {
            var covered:Geometry?=null
            for(right in overlay.features) {
                val g=left.geometry.intersection(right.geometry)
                if(!g.isEmpty) {
                    val attrs=LinkedHashMap(left.attributes)
                    right.attributes.forEach{(k,v)->attrs[if(k in attrs) "overlay_$k" else k]=v}
                    out.add(GisFeature(geometry=g,attributes=attrs))
                    covered=if(covered==null) g else covered.union(g)
                }
            }
            val rest=if(covered==null) left.geometry else left.geometry.difference(covered)
            if(!rest.isEmpty) out.add(GisFeature(geometry=rest,attributes=LinkedHashMap(left.attributes)))
        }
        return GisLayer(name="${input.name}_Identity",geometryType=out.firstOrNull()?.geometry?.geometryType ?: input.geometryType,crs=input.crs,features=out)
    }
    fun spatialJoin(target:GisLayer,join:GisLayer):GisLayer {
        require(target.crs==join.crs) { "Input layers must use the same CRS" }
        val out=target.features.map { feature ->
            val match=join.features.firstOrNull { it.geometry.intersects(feature.geometry) }
            val attrs=LinkedHashMap(feature.attributes)
            match?.attributes?.forEach{(k,v)->attrs[if(k in attrs) "join_$k" else k]=v}
            attrs["JOIN_COUNT"]=if(match==null) "0" else "1"
            GisFeature(geometry=feature.geometry.copy(),attributes=attrs)
        }.toMutableList()
        return GisLayer(name="${target.name}_SpatialJoin",geometryType=target.geometryType,crs=target.crs,features=out)
    }
    fun near(input:GisLayer,nearLayer:GisLayer):GisLayer {
        require(input.crs==nearLayer.crs) { "Input layers must use the same CRS" }
        require(nearLayer.features.isNotEmpty())
        val out=input.features.map { feature ->
            val nearest=nearLayer.features.minByOrNull { it.geometry.distance(feature.geometry) }!!
            val attrs=LinkedHashMap(feature.attributes)
            attrs["NEAR_DIST"]=feature.geometry.distance(nearest.geometry).toString()
            attrs["NEAR_ID"]=nearest.id
            GisFeature(geometry=feature.geometry.copy(),attributes=attrs)
        }.toMutableList()
        return GisLayer(name="${input.name}_Near",geometryType=input.geometryType,crs=input.crs,features=out)
    }
    private fun transform(input:Geometry,forward:Boolean):Geometry {
        val g=input.copy()
        g.apply(CoordinateFilter{c->
            if(forward){val lon=c.x.coerceIn(-180.0,180.0);val lat=c.y.coerceIn(-85.0511,85.0511);c.x=6378137*Math.toRadians(lon);c.y=6378137*ln(tan(Math.PI/4+Math.toRadians(lat)/2))}
            else{c.x=Math.toDegrees(c.x/6378137);c.y=Math.toDegrees(2*atan(exp(c.y/6378137))-Math.PI/2)}
        });g.geometryChanged();return g
    }
}
