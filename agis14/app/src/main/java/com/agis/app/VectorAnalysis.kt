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
    fun reproject(l:GisLayer,target:String):GisLayer {
        require((l.crs=="EPSG:4326"&&target=="EPSG:3857")||(l.crs=="EPSG:3857"&&target=="EPSG:4326")){"Supported: EPSG:4326 ↔ EPSG:3857"}
        val forward=target=="EPSG:3857"
        return GisLayer(name="${l.name}_$target",geometryType=l.geometryType,crs=target,
            features=l.features.map{GisFeature(geometry=transform(it.geometry,forward),attributes=LinkedHashMap(it.attributes))}.toMutableList())
    }
    private fun transform(input:Geometry,forward:Boolean):Geometry {
        val g=input.copy()
        g.apply(CoordinateFilter{c->
            if(forward){val lon=c.x.coerceIn(-180.0,180.0);val lat=c.y.coerceIn(-85.0511,85.0511);c.x=6378137*Math.toRadians(lon);c.y=6378137*ln(tan(Math.PI/4+Math.toRadians(lat)/2))}
            else{c.x=Math.toDegrees(c.x/6378137);c.y=Math.toDegrees(2*atan(exp(c.y/6378137))-Math.PI/2)}
        });g.geometryChanged();return g
    }
}
