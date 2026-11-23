package com.agis.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Builds a self-contained HTML document for an interactive Leaflet web map.
 * Leaflet and basemap tiles are loaded online; local vector/raster data is embedded.
 */
object WebMapExporter {
    fun build(
        layers: List<GisLayer>,
        rasters: List<GisRasterLayer>,
        latitude: Double,
        longitude: Double,
        zoom: Double,
        basemap: String
    ): String {
        val vectorItems = JSONArray()
        layers.forEachIndexed { index, layer ->
            val style = layer.symbology
            vectorItems.put(JSONObject()
                .put("name", layer.name.ifBlank { "Vector layer ${index + 1}" })
                .put("visible", layer.visible)
                .put("geojson", JSONObject(GeoJson.encode(layer)))
                .put("style", JSONObject()
                    .put("fillColor", style.fillColor)
                    .put("lineColor", style.lineColor)
                    .put("pointColor", style.pointColor)
                    .put("outlineColor", style.outlineColor)
                    .put("opacity", style.opacity.toDouble().coerceIn(0.0, 1.0))
                    .put("lineWidth", style.lineWidth.toDouble().coerceAtLeast(0.5))
                    .put("pointSize", style.pointSize.toDouble().coerceAtLeast(2.0))
                )
            )
        }

        val rasterItems = JSONArray()
        rasters.forEachIndexed { index, raster ->
            val image = File(raster.pngPath)
            if (!image.isFile || image.length() <= 0L) return@forEachIndexed
            val encoded = Base64.encodeToString(image.readBytes(), Base64.NO_WRAP)
            rasterItems.put(JSONObject()
                .put("name", raster.name.ifBlank { "Raster layer ${index + 1}" })
                .put("visible", raster.visible)
                .put("image", "data:image/png;base64," + encoded)
                .put("bounds", JSONArray()
                    .put(JSONArray().put(raster.bottomLeftLat).put(raster.bottomLeftLon))
                    .put(JSONArray().put(raster.topRightLat).put(raster.topRightLon)))
            )
        }

        val payload = JSONObject()
            .put("title", "aGIS Web Map")
            .put("center", JSONArray().put(latitude).put(longitude))
            .put("zoom", zoom.coerceIn(1.0, 20.0))
            .put("basemap", basemap)
            .put("vectors", vectorItems)
            .put("rasters", rasterItems)

        return """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>aGIS Web Map</title>
<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" integrity="sha256-p4NxAoJBhIIN+hmNHrzRCf9tD/miZyoHS5obTRR9BMY=" crossorigin="">
<style>
html,body,#map{height:100%;width:100%;margin:0;padding:0}
body{font-family:Arial,Helvetica,sans-serif}
.map-title{position:absolute;z-index:1000;top:12px;left:50%;transform:translateX(-50%);background:#fff;padding:9px 15px;border-radius:7px;box-shadow:0 1px 7px #0003;font-weight:700;color:#243545;max-width:70%;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.leaflet-popup-content{max-height:260px;overflow:auto}
.feature-table{border-collapse:collapse;font-size:12px;max-width:280px}
.feature-table td{padding:4px 6px;border-bottom:1px solid #e5e7eb;overflow-wrap:anywhere}
.feature-table td:first-child{font-weight:700;color:#34495e}
.leaflet-control-layers{max-height:55vh;overflow:auto}
</style>
</head>
<body>
<div id="map"></div><div class="map-title">aGIS Web Map</div>
<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js" integrity="sha256-20nQCchB9co0qIjJZRGuk2/Z9VM+kNiyxNV1lvTlZBo=" crossorigin=""></script>
<script>
const DATA = $payload;
document.querySelector('.map-title').textContent = DATA.title;
const map = L.map('map', {preferCanvas:true}).setView(DATA.center, DATA.zoom);
const baseLayers = {
  'OpenStreetMap': L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {maxZoom:19, attribution:'© OpenStreetMap contributors'}),
  'Satellite imagery': L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}', {maxZoom:19, attribution:'Tiles © Esri'})
};
const initialBase = DATA.basemap === 'OpenStreetMap' ? 'OpenStreetMap' : 'Satellite imagery';
baseLayers[initialBase].addTo(map);
const overlays = {};
function esc(value) {
  return String(value === null || value === undefined ? '' : value).replace(/[&<>"']/g, function(c) {
    return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];
  });
}
DATA.vectors.forEach(function(item) {
  const s = item.style || {};
  const layer = L.geoJSON(item.geojson, {
    style: function(feature) {
      const type = feature && feature.geometry ? feature.geometry.type : '';
      return {color:s.lineColor || '#1769AA', weight:s.lineWidth || 2.5,
        fillColor:s.fillColor || '#70A7D8', fillOpacity:s.opacity === undefined ? 0.32 : s.opacity};
    },
    pointToLayer: function(feature, latlng) {
      return L.circleMarker(latlng, {radius:s.pointSize || 5, color:s.outlineColor || '#233746',
        weight:1, fillColor:s.pointColor || '#D65B48', fillOpacity:0.9});
    },
    onEachFeature: function(feature, featureLayer) {
      const props = feature && feature.properties ? feature.properties : {};
      const rows = Object.keys(props).map(function(key) {
        return '<tr><td>' + esc(key) + '</td><td>' + esc(props[key]) + '</td></tr>';
      }).join('');
      if (rows) featureLayer.bindPopup('<table class="feature-table">' + rows + '</table>');
    }
  });
  overlays[item.name] = layer;
  if (item.visible) layer.addTo(map);
});
DATA.rasters.forEach(function(item) {
  const layer = L.imageOverlay(item.image, item.bounds, {opacity:1, interactive:true});
  overlays[item.name] = layer;
  if (item.visible) layer.addTo(map);
});
L.control.layers(baseLayers, overlays, {collapsed:false}).addTo(map);
L.control.scale({metric:true, imperial:false}).addTo(map);
if (DATA.vectors.length && DATA.vectors.some(function(v){return v.visible;})) {
  const visibleBounds = [];
  DATA.vectors.forEach(function(v) {
    if (!v.visible) return;
    const temp = L.geoJSON(v.geojson);
    if (temp.getLayers().length && temp.getBounds().isValid()) visibleBounds.push(temp.getBounds());
  });
  if (visibleBounds.length) {
    let bounds = visibleBounds[0];
    for (let i=1;i<visibleBounds.length;i++) bounds = bounds.extend(visibleBounds[i]);
    if (bounds.isValid()) map.fitBounds(bounds, {padding:[24,24], maxZoom:DATA.zoom});
  }
}
</script>
</body>
</html>"""
    }
}
