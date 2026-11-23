package com.agis.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ClipData
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.BitmapFactory
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.geojson.FeatureCollection
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.Coordinate
import java.io.File
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.pow

class MainActivity : Activity() {
    private lateinit var mapView: MapView
    private var map: MapLibreMap? = null
    private val layers = mutableListOf<GisLayer>()
    private val rasters = mutableListOf<GisRasterLayer>()
    // Unified top-to-bottom Contents order; IDs remain stable when lists are reordered.
    private val layerOrder = mutableListOf<String>()
    private var active = 0
    private lateinit var contents: LinearLayout
    private lateinit var ribbonPanel: LinearLayout
    private lateinit var status: TextView
    private lateinit var coordinateReadout: TextView
    private var mode: String? = null
    private val sketch = mutableListOf<LatLng>()
    private var pendingDocument: String? = null
    private var selectedLayer = -1
    private var selectedFeature = -1
    private var pendingSketchType: String? = null
    private var pendingVertexIndex = -1
    private var pendingExportFile: File? = null
    private var pendingRasterOutput: File? = null
    private val openCode = 20
    private val saveCode = 21
    private val kmlCode = 22
    private val projectOpenCode = 23
    private val projectSaveCode = 24
    private val gdbCode = 25
    private val exportCode = 26
    private val rasterSaveCode = 27
    private val locationPermissionCode = 77
    private val blankStyle = """{"version":8,"name":"aGIS Blank","glyphs":"https://demotiles.maplibre.org/font/{fontstack}/{range}.pbf","sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#e9efed"}}]}"""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        GdalEngine.initialize(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 0, 8, 0)
            setBackgroundColor(0xff176b4b.toInt())
        }
        header.addView(TextView(this).apply {
            text = "aGIS Mobile"; textSize = 18f; setTextColor(Color.WHITE); setTypeface(null, 1)
        }, LinearLayout.LayoutParams(0, 52, 1f))
        header.addView(headerButton("+ Open data") { openData() })
        header.addView(headerButton("+ GDB folder") { openGdbFolder() })
        root.addView(header)
        val ribbon = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xffeef3f0.toInt()) }
        val tabStrip = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(5, 3, 5, 3) }
        listOf("Project", "Map", "Layer", "Edit", "Analysis", "Raster", "Convert", "Export", "Layout").forEach { tab ->
            tabs.addView(smallButton(tab) { showRibbonTab(tab) }.apply { textSize = 12f; minWidth = 76; minHeight = 42 })
        }
        tabStrip.addView(tabs); ribbon.addView(tabStrip)
        ribbonPanel = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(5, 3, 5, 3) }
        ribbon.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = true; addView(ribbonPanel) }, LinearLayout.LayoutParams(-1, 54))
        root.addView(ribbon)

        val work = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.WHITE) }
        val sidebar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(9, 8, 8, 5)
            setBackgroundColor(Color.WHITE)
        }
        sidebar.addView(TextView(this).apply {
            text = "Layers"; textSize = 16f; setTextColor(0xff202a25.toInt()); setTypeface(null, 1); setPadding(2, 3, 2, 7)
        })
        val quickActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quickActions.addView(smallButton("Add vector") { openData() })
        quickActions.addView(smallButton("Add raster") { openData() })
        quickActions.addView(smallButton("Save project") { saveProject() })
        sidebar.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = true; addView(quickActions) })
        sidebar.addView(CheckBox(this).apply {
            text = "Show basemap"; textSize = 11f; setTextColor(0xff333333.toInt()); isChecked = true
            setOnCheckedChangeListener { _, checked -> setBasemap(if (checked) "OpenStreetMap" else "None") }
        })
        contents = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(1, 3, 1, 3) }
        sidebar.addView(ScrollView(this).apply { addView(contents) }, LinearLayout.LayoutParams(-1, 0, 1f))
        work.addView(sidebar, LinearLayout.LayoutParams(0, -1, 0.28f))

        val mapFrame = FrameLayout(this)
        mapView = MapView(this)
        mapFrame.addView(mapView, FrameLayout.LayoutParams(-1, -1))

        val zoomPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(5, 5, 5, 5) }
        zoomPanel.addView(mapControl("+", 34) { map?.animateCamera(CameraUpdateFactory.zoomIn()) })
        zoomPanel.addView(mapControl("−", 34) { map?.animateCamera(CameraUpdateFactory.zoomOut()) })
        mapFrame.addView(zoomPanel, FrameLayout.LayoutParams(-2, -2, Gravity.LEFT or Gravity.TOP))
        mapFrame.addView(mapControl("Draw", 42) { drawMenu() },
            FrameLayout.LayoutParams(78, 46, Gravity.LEFT or Gravity.TOP).apply { topMargin = 82; leftMargin = 5 })
        mapFrame.addView(mapControl("My\nplace", 44) { currentLocation() },
            FrameLayout.LayoutParams(78, 48, Gravity.LEFT or Gravity.TOP).apply { topMargin = 128; leftMargin = 5 })

        val topRight = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(7, 6, 7, 6); setBackgroundColor(0xf5ffffff.toInt()); elevation = 5f
        }
        val baseBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        baseBox.addView(TextView(this).apply { text = "Basemap"; textSize = 10f; setTextColor(0xff444444.toInt()) })
        val basemap = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("OpenStreetMap", "Satellite imagery", "None"))
            setSelection(1)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    setBasemap(listOf("OpenStreetMap", "Satellite imagery", "None")[position])
                }
            }
        }
        baseBox.addView(basemap, LinearLayout.LayoutParams(150, 38))
        topRight.addView(baseBox)
        topRight.addView(smallButton("Map properties ⚙") { mapProperties() })
        mapFrame.addView(topRight, FrameLayout.LayoutParams(-2, -2, Gravity.RIGHT or Gravity.TOP))
        mapFrame.addView(mapControl("▧\nSelect", 54) {
            mode = "Select"; status.text = "Select mode • tap a vector feature to edit it"
        }, FrameLayout.LayoutParams(78, 56, Gravity.RIGHT or Gravity.TOP).apply { topMargin = 78; rightMargin = 7 })

        coordinateReadout = TextView(this).apply {
            text = "Map coordinates appear here"; textSize = 9f; setTextColor(0xff39433e.toInt())
            setPadding(8, 4, 8, 4); setBackgroundColor(0xdfffffff.toInt())
        }
        mapFrame.addView(coordinateReadout, FrameLayout.LayoutParams(-2, -2, Gravity.LEFT or Gravity.BOTTOM).apply { leftMargin = 7; bottomMargin = 6 })
        work.addView(mapFrame, LinearLayout.LayoutParams(0, -1, 0.72f))
        root.addView(work, LinearLayout.LayoutParams(-1, 0, 1f))

        status = TextView(this).apply {
            text = "Ready • Add vector or raster data, or place a marker at My location"
            textSize = 10f; setTextColor(0xff56615b.toInt()); setPadding(9, 4, 9, 4); setBackgroundColor(Color.WHITE)
        }
        root.addView(status)
        showRibbonTab("Map")

        setContentView(root)

        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { m ->
            map = m
            m.setStyle(Style.Builder().fromJson(basemapStyle("Satellite imagery"))) {
                m.cameraPosition = CameraPosition.Builder().target(LatLng(23.81, 90.41)).zoom(6.0).build()
                render()
                m.addOnMapClickListener { p ->
                    coordinateReadout.text = String.format(Locale.US, "%.5f, %.5f", p.latitude, p.longitude)
                    when (mode) {
                        "Identify" -> identify(p)
                        "Select" -> selectFeatureAt(p)
                        "MoveFeature" -> moveSelectedFeatureTo(p)
                        "MoveVertex" -> moveSelectedVertexAt(p)
                        "Place" -> { addPlacemarkAt(p, "Map tap"); mode = null }
                        "Point" -> { addGeometry(listOf(p), if (layers.getOrNull(active)?.geometryType == "MultiPoint") "MultiPoint" else "Point"); mode = null }
                        "Line", "Polygon" -> { sketch.add(p); status.text = "$mode sketch: ${sketch.size} vertices • Edit > Finish sketch" }
                        else -> { /* Plain map tap only updates coordinates; Identify is an explicit tool. */ }
                    }
                    true
                }
            }
        }
        refresh()
    }

    private fun headerButton(label: String, action: () -> Unit) = TextView(this).apply {
        text = label; textSize = 11f; gravity = Gravity.CENTER; setTextColor(0xff176b4b.toInt())
        setPadding(10, 8, 10, 8); setBackgroundColor(Color.WHITE); setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-2, 38).apply { setMargins(4, 4, 0, 4) }
    }

    private fun smallButton(label: String, action: () -> Unit) = TextView(this).apply {
        text = label; textSize = 12f; gravity = Gravity.CENTER; setTextColor(0xff244b38.toInt())
        minWidth = 76; minHeight = 42; setPadding(10, 7, 10, 7)
        setBackgroundResource(android.R.drawable.btn_default); setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-2, 44).apply { setMargins(3, 2, 3, 2) }
    }

    private fun mapControl(label: String, height: Int, action: () -> Unit) = TextView(this).apply {
        text = label; textSize = 12f; gravity = Gravity.CENTER; setTextColor(0xff26352d.toInt())
        minWidth = 60; setPadding(5, 4, 5, 4)
        setBackgroundResource(android.R.drawable.btn_default); setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(60, height).apply { setMargins(2, 2, 2, 2) }
    }

    private fun showRibbonTab(tab: String) {
        if (!::ribbonPanel.isInitialized) return
        ribbonPanel.removeAllViews()
        val tools: List<Pair<String, () -> Unit>> = when (tab) {
            "Project" -> listOf("New" to { layers.clear(); rasters.clear(); active = 0; render(); refresh(); status.text = "New project" }, "Open project" to { openProject() }, "Save project" to { saveProject() }, "Open data" to { openData() })
            "Map" -> listOf("Identify" to { mode = "Identify"; status.text = "Identify mode: tap a feature" }, "Select" to { mode = "Select"; status.text = "Select mode: tap a feature" }, "OpenStreetMap" to { setBasemap("OpenStreetMap") }, "Satellite" to { setBasemap("Satellite imagery") }, "No basemap" to { setBasemap("None") }, "My location" to { currentLocation() }, "Map properties" to { mapProperties() })
            "Layer" -> listOf("Add vector / raster" to { openData() }, "Add GDB folder" to { openGdbFolder() }, "Attribute table" to { showTable() }, "Refresh layers" to { refresh() }, "Save active layer" to { if (layers.isNotEmpty()) saveGeoJson() else message("No vector layer is active") })
            "Edit" -> listOf("Select feature" to { mode = "Select"; status.text = "Tap a feature on the map to select it" }, "Edit attributes" to { editSelectedFeature() }, "Move feature" to { beginMapEdit("MoveFeature", "Tap destination to move selected feature") }, "Move vertex" to { beginMapEdit("MoveVertex", "Tap a vertex, then tap its new location") }, "Resize / scale" to { scaleSelectedFeature() }, "Create feature class" to { createLayer() }, "Add field" to { addField() }, "Delete selected" to { deleteSelectedFeature() }, "Finish sketch" to { finishSketch() })
            "Analysis" -> listOf("Buffer" to { buffer() }, "Clip" to { clip() }, "Merge" to { merge() }, "Reproject vector" to { reproject() })
            "Raster" -> listOf("Raster toolbox" to { rasterToolbox() })
            "Convert" -> listOf("Conversion toolbox" to { conversionToolbox() })
            "Export" -> listOf("Export Shapefile" to { exportVector("Shapefile") }, "Export FileGDB feature class" to { exportVector("FileGDB") }, "Export GeoJSON" to { saveGeoJson() }, "Export KML" to { saveKml() })
            "Layout" -> listOf("Open layout" to { showLayout() })
            else -> emptyList()
        }
        tools.forEach { (label, action) -> ribbonPanel.addView(smallButton(label, action)) }
        status.text = "$tab tools"
    }
    private fun menu(title: String, items: List<String>, action: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(items.toTypedArray()) { _, index -> action(index) }.show()
    }

    private fun setBasemap(choice: String) {
        map?.setStyle(Style.Builder().fromJson(basemapStyle(choice))) { render() }
        if (::status.isInitialized) status.text = "$choice basemap selected"
    }

    private fun basemapStyle(choice: String): String = when (choice) {
        "OpenStreetMap" -> """{"version":8,"name":"OpenStreetMap","glyphs":"https://demotiles.maplibre.org/font/{fontstack}/{range}.pbf","sources":{"base":{"type":"raster","tiles":["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],"tileSize":256,"attribution":"© OpenStreetMap contributors"}},"layers":[{"id":"base","type":"raster","source":"base"}]}"""
        "Satellite imagery" -> """{"version":8,"name":"Esri World Imagery","glyphs":"https://demotiles.maplibre.org/font/{fontstack}/{range}.pbf","sources":{"base":{"type":"raster","tiles":["https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"],"tileSize":256,"attribution":"Tiles © Esri"}},"layers":[{"id":"base","type":"raster","source":"base"}]}"""
        else -> blankStyle
    }

    private fun drawMenu() = menu("Draw / digitize", listOf("Point", "Line", "Polygon", "Finish current sketch", "Undo last vertex", "Cancel sketch", "Insert placemark")) {
        when (it) {
            0 -> beginSketch("Point"); 1 -> beginSketch("Line"); 2 -> beginSketch("Polygon")
            3 -> finishSketch(); 4 -> { if (sketch.isNotEmpty()) sketch.removeAt(sketch.lastIndex) }
            5 -> { sketch.clear(); mode = null; status.text = "Sketch cancelled" }; 6 -> placemarkMenu()
        }
    }

    private fun mapMenu() = menu("Map", listOf(
        "OpenStreetMap basemap", "Satellite imagery", "No basemap", "Identify feature",
        "Select and edit feature", "Add placemark", "Go to My location", "Map properties", "GDAL engine status", "Python GIS runtime status"
    )) {
        when (it) {
            0 -> setBasemap("OpenStreetMap"); 1 -> setBasemap("Satellite imagery"); 2 -> setBasemap("None")
            3 -> { mode = "Identify"; status.text = "Tap a feature to identify" }
            4 -> { mode = "Select"; status.text = "Tap a feature to select and edit" }
            5 -> placemarkMenu(); 6 -> currentLocation(); 7 -> mapProperties(); 8 -> message(GdalEngine.status()); 9 -> message(PythonEngine.numpyStatus(this))
        }
    }

    private fun mapProperties() {
        val camera = map?.cameraPosition
        val target = camera?.target
        val details = "Center: ${target?.latitude ?: "—"}, ${target?.longitude ?: "—"}\nZoom: ${camera?.zoom ?: "—"}\n\nVector layers: ${layers.size}\nRaster overlays: ${rasters.size}\nGDAL: ${if (GdalEngine.available) "Loaded" else "Not loaded"}"
        AlertDialog.Builder(this).setTitle("Map properties").setMessage(details).setPositiveButton("OK", null).show()
    }

    private fun projectMenu() = menu("Project", listOf("New project", "Open project (.agis)", "Save project (.agis)", "Open data", "Save active vector layer as GeoJSON", "Layer list")) {
        when (it) {
            0 -> { layers.clear(); rasters.clear(); active = 0; render(); refresh(); status.text = "New project" }
            1 -> openProject(); 2 -> saveProject(); 3 -> openData(); 4 -> saveGeoJson(); 5 -> showContents()
        }
    }

    private fun editMenu() = menu("Edit", listOf(
        "Create feature class", "Add field to active layer", "Edit selected feature", "Attribute table",
        "Delete selected feature", "Delete feature from active layer", "Finish sketch", "Undo vertex", "Cancel sketch", "Add placemark at My location"
    )) {
        when (it) {
            0 -> createLayer(); 1 -> addField(); 2 -> editSelectedFeature(); 3 -> showTable();
            4 -> deleteSelectedFeature(); 5 -> deleteFeature(); 6 -> finishSketch()
            7 -> { if (sketch.isNotEmpty()) sketch.removeAt(sketch.lastIndex); status.text = "Last sketch vertex removed" }
            8 -> { sketch.clear(); mode = null; status.text = "Sketch cancelled" }
            9 -> currentLocation()
        }
    }

    private fun analysisMenu() = menu("Analysis toolbox", listOf(
        "Buffer", "Clip", "Merge", "Raster Calculator", "Raster Clip", "Raster to Polygon", "Polygon to Raster", "Layer to KML", "KML to Layer", "Reprojection"
    )) {
        when (it) {
            0 -> buffer(); 1 -> clip(); 2 -> merge()
            3, 4, 5, 6 -> message("Raster files can now be displayed as georeferenced overlays. Raster Calculator, Raster Clip, Raster-to-Polygon and Polygon-to-Raster processing are not implemented in this build.")
            7 -> saveKml(); 8 -> openData(); 9 -> reproject()
        }
    }

    private fun createLayer() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 4, 16, 4) }
        val name = EditText(this).apply { setText("New_Features"); hint = "Feature class name" }
        val type = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Point", "LineString", "Polygon", "MultiPoint"))
            setSelection(when (pendingSketchType) { "Line" -> 1; "Polygon" -> 2; else -> 0 })
        }
        box.addView(name); box.addView(type)
        AlertDialog.Builder(this).setTitle("Create Feature Class").setView(box)
            .setPositiveButton("Create") { _, _ ->
                val geometryType = type.selectedItem.toString()
                layers.add(GisLayer(name = name.text.toString().ifBlank { "New_Features" }, geometryType = geometryType))
                active = layers.lastIndex; refresh()
                val pending = pendingSketchType
                if (pending != null) {
                    mode = pending
                    pendingSketchType = null
                    status.text = "Created ${layers[active].name} • tap map to digitize $pending"
                } else status.text = "Created ${layers[active].name} • choose a drawing tool"
            }.setNegativeButton("Cancel") { _, _ -> pendingSketchType = null }.show()
    }

    private fun beginSketch(type: String) {
        if (layers.isEmpty()) { pendingSketchType = type; createLayer(); return }
        val expected = when (type) { "Point" -> listOf("Point", "MultiPoint"); "Line" -> listOf("LineString"); "Polygon" -> listOf("Polygon"); else -> emptyList() }
        if (layers[active].geometryType !in expected) {
            message("The active layer is ${layers[active].geometryType}. Create or activate a compatible feature class before drawing $type features.")
            return
        }
        mode = type; sketch.clear(); status.text = "Tap map to add $type vertices • Edit > Finish sketch"
    }

    private fun finishSketch() {
        when (mode) {
            "Line" -> if (sketch.size >= 2) addGeometry(sketch.toList(), "LineString") else { status.text = "A line needs at least two vertices"; return }
            "Polygon" -> if (sketch.size >= 3) addGeometry(sketch.toList(), "Polygon") else { status.text = "A polygon needs at least three vertices"; return }
            else -> { status.text = "No active line/polygon sketch"; return }
        }
        sketch.clear(); mode = null; status.text = "Feature saved to ${layers[active].name}"
    }

    private fun addGeometry(points: List<LatLng>, type: String) {
        if (layers.isEmpty()) { message("Create a feature class first"); return }
        val factory = GeometryFactory()
        val coordinates = points.map { Coordinate(it.longitude, it.latitude) }.toTypedArray()
        val geometry = when (type) {
            "Point" -> factory.createPoint(coordinates.first())
            "LineString" -> factory.createLineString(coordinates)
            "Polygon" -> {
                val closed = if (coordinates.first().equals2D(coordinates.last())) coordinates else coordinates + coordinates.first()
                factory.createPolygon(factory.createLinearRing(closed))
            }
            "MultiPoint" -> factory.createMultiPointFromCoords(coordinates)
            else -> return
        }
        layers[active].features.add(GisFeature(geometry = geometry, attributes = linkedMapOf("id" to (layers[active].features.size + 1).toString())))
        render(); refresh()
    }

    private fun openData() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/geo+json", "application/json", "application/vnd.google-earth.kml+xml", "application/geopackage+sqlite3", "image/tiff", "application/zip", "application/octet-stream"))
        }, openCode)
    }

    private fun openGdbFolder() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), gdbCode)
    }

    private fun openProject() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "application/json" }, projectOpenCode)
    }

    private fun saveProject() {
        val camera = map?.cameraPosition
        val target = camera?.target ?: LatLng(23.81, 90.41)
        syncLayerOrder()
        pendingDocument = GisProject.encode(layers, active, target.longitude, target.latitude, camera?.zoom ?: 6.0, layerOrder)
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"; putExtra(Intent.EXTRA_TITLE, "aGIS_Project.agis")
        }, projectSaveCode)
    }

    private fun saveGeoJson() {
        if (layers.isEmpty()) { message("No vector layer to export"); return }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/geo+json"; putExtra(Intent.EXTRA_TITLE, "${layers[active].name}.geojson")
        }, saveCode)
    }

    private fun saveKml() {
        if (layers.isEmpty()) return
        pendingDocument = buildString {
            append("<?xml version=\"1.0\"?><kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>")
            layers[active].features.forEach { feature ->
                val geometry = feature.geometry
                if (geometry.geometryType == "Point") append("<Placemark><Point><coordinates>${geometry.coordinate.x},${geometry.coordinate.y},0</coordinates></Point></Placemark>")
                else {
                    val coords = geometry.coordinates.joinToString(" ") { "${it.x},${it.y},0" }
                    append("<Placemark><LineString><coordinates>$coords</coordinates></LineString></Placemark>")
                }
            }
            append("</Document></kml>")
        }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/vnd.google-earth.kml+xml"; putExtra(Intent.EXTRA_TITLE, "${layers[active].name}.kml")
        }, kmlCode)
    }

    @Deprecated("Legacy document picker callback is retained for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        val uri = data.data ?: return
        try {
            when (requestCode) {
                projectSaveCode -> { contentResolver.openOutputStream(uri)!!.use { it.write((pendingDocument ?: "{}").toByteArray()) }; status.text = "Project saved (vector layers and map view)" }
                projectOpenCode -> {
                    val loaded = contentResolver.openInputStream(uri)!!.bufferedReader().use { GisProject.decode(it.readText()) }
                    layers.clear(); layers.addAll(loaded.layers); active = loaded.activeLayer.coerceIn(0, (layers.size - 1).coerceAtLeast(0))
                    rasters.clear(); layerOrder.clear(); layerOrder.addAll(loaded.layerOrder); syncLayerOrder(); render(); refresh()
                    map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(loaded.latitude, loaded.longitude), loaded.zoom))
                    status.text = "Project opened • ${layers.size} vector layers (raster previews are not yet stored in .agis projects)"
                }
                saveCode -> { contentResolver.openOutputStream(uri)!!.use { it.write(GeoJson.encode(layers[active]).toByteArray()) }; status.text = "GeoJSON exported" }
                exportCode -> { val source = pendingExportFile ?: error("Export output is missing"); contentResolver.openOutputStream(uri)!!.use { output -> source.inputStream().use { it.copyTo(output) } }; status.text = "Export saved: ${displayName(uri)}"; pendingExportFile = null }
                rasterSaveCode -> { val source = pendingRasterOutput ?: error("Raster output is missing"); contentResolver.openOutputStream(uri)!!.use { output -> source.inputStream().use { it.copyTo(output) } }; status.text = "Raster output saved: ${displayName(uri)}"; pendingRasterOutput = null }
                kmlCode -> { contentResolver.openOutputStream(uri)!!.use { it.write((pendingDocument ?: "").toByteArray()) }; status.text = "KML exported" }
                openCode -> importDataUri(uri)
                gdbCode -> importGdbTree(uri)
            }
        } catch (e: Exception) {
            status.text = "File operation failed: ${e.message}"
            message("Could not complete this operation.\n\n${e.message ?: "Unknown error"}")
        }
    }

    private fun displayName(uri: Uri): String {
        var name = uri.lastPathSegment ?: "Imported"
        val cursor: Cursor? = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        cursor?.use { if (it.moveToFirst()) name = it.getString(0) ?: name }
        return name
    }

    private fun copyUriToCache(uri: Uri, name: String): File {
        val safeName = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
        val out = File(cacheDir, "import_${System.currentTimeMillis()}_$safeName")
        contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { output -> input.copyTo(output) } }
        return out
    }

    private fun importDataUri(uri: Uri) {
        val name = displayName(uri)
        val lower = name.lowercase(Locale.ROOT)
        status.text = "Opening $name…"
        Thread {
            try {
                val local = copyUriToCache(uri, name)
                when {
                    lower.endsWith(".geojson") || lower.endsWith(".json") -> {
                        val layer = GeoJson.parse(local.readText(), name)
                        runOnUiThread { addImportedVector(layer) }
                    }
                    lower.endsWith(".kml") -> {
                        val layer = parseKml(local.readText(), name)
                        runOnUiThread { addImportedVector(layer) }
                    }
                    lower.endsWith(".gpkg") -> runOnUiThread { importOgrDataset(local.absolutePath, name) }
                    lower.endsWith(".zip") -> {
                        val directory = File(cacheDir, "shp_${System.currentTimeMillis()}").apply { mkdirs() }
                        unzipSafely(local, directory)
                        val shape = directory.walkTopDown().firstOrNull { it.isFile && it.extension.equals("shp", true) }
                        runOnUiThread {
                            if (shape == null) message("No .shp file was found in this ZIP. For shapefile import, ZIP the .shp, .shx, .dbf and .prj companion files together.")
                            else importOgrDataset(shape.absolutePath, shape.nameWithoutExtension)
                        }
                    }
                    lower.endsWith(".tif") || lower.endsWith(".tiff") || lower.endsWith(".img") || lower.endsWith(".vrt") ->
                        runOnUiThread { importRaster(local, name) }
                    lower.endsWith(".shp") -> runOnUiThread {
                        message("A shapefile normally needs its .shx, .dbf and .prj sidecar files. Please select a ZIP containing the complete shapefile set.")
                    }
                    else -> {
                        val info = if (GdalEngine.available) GdalEngine.inspect(local.absolutePath) else GdalEngine.status()
                        runOnUiThread { message("Unsupported or unrecognised dataset type: $name\n\n$info") }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "File import failed: ${e.message}"; message("Could not import $name.\n\n${e.message}") }
            }
        }.start()
    }

    private fun unzipSafely(zipFile: File, target: File) {
        val rootPath = target.canonicalPath + File.separator
        ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val out = File(target, entry.name).canonicalFile
                require(out.path.startsWith(rootPath)) { "Unsafe path in ZIP archive" }
                if (entry.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { output -> zip.copyTo(output) }
                }
                zip.closeEntry(); entry = zip.nextEntry
            }
        }
    }

    private fun importOgrDataset(path: String, display: String) {
        if (!GdalEngine.available) { message("OGR vector import needs the native GDAL engine.\n\n${GdalEngine.status()}"); return }
        val names = GdalEngine.vectorLayers(path)
        if (names.isEmpty()) { message("GDAL did not find a readable vector layer in $display. Confirm the format and required files."); return }
        fun readLayer(layerName: String) {
            status.text = "Reading vector layer $layerName…"
            Thread {
                try {
                    val imported = GeoJson.parse(GdalEngine.readVector(path, layerName), layerName)
                    imported.crs = "EPSG:4326"
                    runOnUiThread {
                        addImportedVector(imported)
                        status.text = "Imported ${imported.name} • ${imported.features.size} features • transformed to WGS84 for map display"
                    }
                } catch (e: Exception) { runOnUiThread { message("Vector import failed: ${e.message}") } }
            }.start()
        }
        if (names.size == 1) readLayer(names.first()) else menu("Choose vector layer • $display", names) { index -> readLayer(names[index]) }
    }

    private fun addImportedVector(layer: GisLayer) {
        layers.add(layer); active = layers.lastIndex; render(); refresh()
        status.text = "Added vector layer ${layer.name} • ${layer.features.size} features"
    }

    private fun importRaster(file: File, displayName: String) {
        if (!GdalEngine.available) { message("Raster display requires the native GDAL engine.\n\n${GdalEngine.status()}"); return }
        status.text = "Rendering raster preview with GDAL…"
        Thread {
            try {
                val png = File(cacheDir, "${file.nameWithoutExtension}_${System.currentTimeMillis()}_preview.png")
                val metadata = JSONObject(GdalEngine.renderRaster(file.absolutePath, png.absolutePath))
                // Independently exercise the embedded Rasterio binding on the original source dataset.
                val rasterioDetails = PythonEngine.rasterioMetadata(this, file.absolutePath)
                val rasterioReady = !rasterioDetails.startsWith("Rasterio metadata failed:")
                val tl = metadata.getJSONArray("topLeft"); val tr = metadata.getJSONArray("topRight")
                val br = metadata.getJSONArray("bottomRight"); val bl = metadata.getJSONArray("bottomLeft")
                val overlay = GisRasterLayer(
                    name = displayName, pngPath = png.absolutePath, sourcePath = file.absolutePath,
                    topLeftLon = tl.getDouble(0), topLeftLat = tl.getDouble(1),
                    topRightLon = tr.getDouble(0), topRightLat = tr.getDouble(1),
                    bottomRightLon = br.getDouble(0), bottomRightLat = br.getDouble(1),
                    bottomLeftLon = bl.getDouble(0), bottomLeftLat = bl.getDouble(1)
                )
                runOnUiThread {
                    rasters.add(overlay); render(); refresh()
                    val centerLon = (overlay.topLeftLon + overlay.topRightLon + overlay.bottomRightLon + overlay.bottomLeftLon) / 4.0
                    val centerLat = (overlay.topLeftLat + overlay.topRightLat + overlay.bottomRightLat + overlay.bottomLeftLat) / 4.0
                    map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(centerLat, centerLon), 12.0))
                    status.text = "Raster displayed • ${metadata.optInt("width")} × ${metadata.optInt("height")} preview pixels • Rasterio ${if (rasterioReady) "OK" else "ERROR"}"
                }
            } catch (e: Exception) {
                val details = runCatching { GdalEngine.inspect(file.absolutePath) }.getOrElse { e.message ?: "Raster import error" }
                runOnUiThread { message("Raster could not be rendered.\n\n${e.message}\n\n$details") }
            }
        }.start()
    }

    private fun importGdbTree(treeUri: Uri) {
        val rootDoc = DocumentFile.fromTreeUri(this, treeUri) ?: error("Could not open the selected folder")
        val rootName = rootDoc.name ?: "Selected folder"
        status.text = "Copying folder and searching for all File Geodatabases…"
        Thread {
            try {
                val target = File(cacheDir, "gdb_" + System.currentTimeMillis()).apply { mkdirs() }
                val copied = copyDocumentTree(rootDoc, target)
                val gdbDirs = copied.walkTopDown().filter { it.isDirectory && it.name.endsWith(".gdb", true) }.sortedBy { it.absolutePath }.toList()
                if (gdbDirs.isEmpty()) {
                    runOnUiThread { message("No .gdb folder was found inside '" + rootName + "'. Select the parent folder containing one or more .gdb folders.") }
                    return@Thread
                }
                val entries = mutableListOf<Pair<String, String>>()
                val diagnostics = mutableListOf<String>()
                gdbDirs.forEach { gdb ->
                    val names = GdalEngine.vectorLayers(gdb.absolutePath)
                    if (names.isEmpty()) diagnostics.add(gdb.name + ": " + GdalEngine.inspect(gdb.absolutePath))
                    names.forEach { layerName -> entries.add(gdb.absolutePath to layerName) }
                }
                runOnUiThread {
                    if (entries.isEmpty()) message("Found " + gdbDirs.size + " GDB folder(s), but GDAL found no vector layers.\n\n" + diagnostics.joinToString("\n\n") + "\n\nAvailable drivers:\n" + GdalEngine.nativeDrivers())
                    else showGdbLayerPicker(entries, gdbDirs.size)
                }
            } catch (e: Exception) { runOnUiThread { message("Could not scan File Geodatabase folder: " + e.message) } }
        }.start()
    }

    private fun showGdbLayerPicker(entries: List<Pair<String, String>>, gdbCount: Int) {
        val selected = BooleanArray(entries.size) { true }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 6, 12, 6) }
        panel.addView(TextView(this).apply { text = "Found " + gdbCount + " GDB folder(s) and " + entries.size + " vector layer(s). All layers are selected."; textSize = 13f; setTextColor(0xff26352d.toInt()); setPadding(4, 5, 4, 10) })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        entries.forEachIndexed { index, entry ->
            list.addView(CheckBox(this).apply {
                text = File(entry.first).name + " / " + entry.second; textSize = 12f; isChecked = true; setPadding(4, 5, 4, 5)
                setOnCheckedChangeListener { _, checked -> selected[index] = checked }
            })
        }
        panel.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 420))
        AlertDialog.Builder(this).setTitle("Load File Geodatabase layers").setView(panel)
            .setPositiveButton("Load selected") { _, _ ->
                val chosen = entries.filterIndexed { index, _ -> selected[index] }
                if (chosen.isEmpty()) message("Select at least one layer.") else importGdbLayersSequentially(chosen)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun importGdbLayersSequentially(entries: List<Pair<String, String>>) {
        status.text = "Importing " + entries.size + " selected GDB layer(s)…"
        Thread {
            val imported = mutableListOf<GisLayer>()
            val failures = mutableListOf<String>()
            entries.forEachIndexed { index, entry ->
                try {
                    val json = GdalEngine.readVector(entry.first, entry.second)
                    val layer = GeoJson.parse(json, File(entry.first).nameWithoutExtension + "_" + entry.second)
                    layer.crs = "EPSG:4326"
                    imported.add(layer)
                } catch (e: Exception) { failures.add(File(entry.first).name + " / " + entry.second + ": " + e.message) }
                runOnUiThread { status.text = "Reading GDB layers " + (index + 1) + "/" + entries.size + "…" }
            }
            runOnUiThread {
                imported.forEach { layers.add(it) }
                if (imported.isNotEmpty()) active = layers.lastIndex
                render(); refresh()
                status.text = "Loaded " + imported.size + "/" + entries.size + " GDB layers"
                if (failures.isNotEmpty()) message("Loaded " + imported.size + " layer(s); " + failures.size + " failed:\n\n" + failures.joinToString("\n\n"))
            }
        }.start()
    }
    private fun copyDocumentTree(document: DocumentFile, parent: File): File {
        val name = (document.name ?: "folder").replace(Regex("[^A-Za-z0-9._-]"), "_")
        val destination = File(parent, name)
        if (document.isDirectory) {
            destination.mkdirs()
            document.listFiles().forEach { child -> copyDocumentTree(child, destination) }
        } else {
            contentResolver.openInputStream(document.uri)?.use { input -> destination.outputStream().use { output -> input.copyTo(output) } }
        }
        return destination
    }

    private fun parseKml(source: String, name: String): GisLayer {
        val factory = GeometryFactory(); val features = mutableListOf<GisFeature>()
        val regex = Regex("<(Point|LineString)>.*?<coordinates>(.*?)</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        regex.findAll(source).forEach { match ->
            val coords = match.groupValues[2].trim().split(Regex("\\s+")).mapNotNull { token ->
                val values = token.split(",")
                if (values.size < 2) null else runCatching { Coordinate(values[0].toDouble(), values[1].toDouble()) }.getOrNull()
            }
            if (coords.isNotEmpty()) {
                val geometry = if (match.groupValues[1].equals("Point", true)) factory.createPoint(coords.first())
                    else if (coords.size >= 2) factory.createLineString(coords.toTypedArray()) else null
                if (geometry != null) features.add(GisFeature(geometry = geometry))
            }
        }
        return GisLayer(name = name, geometryType = features.firstOrNull()?.geometry?.geometryType ?: "Geometry", features = features)
    }

    private fun importVectorFromDirectory(path: String) = importOgrDataset(path, File(path).name)

    private fun layerToken(raster: GisRasterLayer) = "R:${raster.id}"
    private fun layerToken(layer: GisLayer) = "V:${layer.id}"

    private fun syncLayerOrder() {
        val valid = (rasters.map { layerToken(it) } + layers.map { layerToken(it) }).toSet()
        layerOrder.removeAll { it !in valid }
        val newlyAdded = (rasters.map { layerToken(it) } + layers.map { layerToken(it) }).filter { it !in layerOrder }
        newlyAdded.forEach { token -> layerOrder.add(0, token) }
    }

    private fun moveLayerToken(source: String, target: String, insertAfter: Boolean) {
        if (source == target || source !in layerOrder || target !in layerOrder) return
        layerOrder.remove(source)
        var destination = layerOrder.indexOf(target)
        if (destination < 0) destination = layerOrder.size
        if (insertAfter) destination++
        layerOrder.add(destination.coerceIn(0, layerOrder.size), source)
        render()
        refresh()
        status.text = "Layer drawing order updated"
    }

    private fun render() {
        val style = map?.style ?: return
        syncLayerOrder()
        // Remove previous overlays first so the Contents order is also the map drawing order.
        layerOrder.asReversed().forEach { token ->
            val id = token.substringAfter(':')
            if (token.startsWith("R:")) {
                runCatching { style.removeLayer("agis_raster_layer_$id") }
                runCatching { style.removeSource("agis_raster_source_$id") }
            } else {
                listOf("label", "point", "line", "fill").forEach { part -> runCatching { style.removeLayer("agis_vector_${part}_$id") } }
                runCatching { style.removeSource("agis_vector_source_$id") }
            }
        }
        layerOrder.asReversed().forEach { token ->
            val id = token.substringAfter(':')
            if (token.startsWith("R:")) {
                val raster = rasters.firstOrNull { it.id == id } ?: return@forEach
                if (!raster.visible) return@forEach
                val bitmap = BitmapFactory.decodeFile(raster.pngPath) ?: return@forEach
                val quad = LatLngQuad(
                    LatLng(raster.topLeftLat, raster.topLeftLon), LatLng(raster.topRightLat, raster.topRightLon),
                    LatLng(raster.bottomRightLat, raster.bottomRightLon), LatLng(raster.bottomLeftLat, raster.bottomLeftLon)
                )
                val sourceId = "agis_raster_source_$id"
                style.addSource(ImageSource(sourceId, quad, bitmap))
                style.addLayer(RasterLayer("agis_raster_layer_$id", sourceId))
            } else {
                val layer = layers.firstOrNull { it.id == id } ?: return@forEach
                if (!layer.visible) return@forEach
                val sourceId = "agis_vector_source_$id"
                style.addSource(GeoJsonSource(sourceId, FeatureCollection.fromJson(GeoJson.encode(layer))))
                style.addLayer(FillLayer("agis_vector_fill_$id", sourceId).withProperties(PropertyFactory.fillColor("#70A7D8"), PropertyFactory.fillOpacity(0.32f)))
                style.addLayer(LineLayer("agis_vector_line_$id", sourceId).withProperties(PropertyFactory.lineColor("#1769AA"), PropertyFactory.lineWidth(2.5f)))
                style.addLayer(CircleLayer("agis_vector_point_$id", sourceId).withProperties(PropertyFactory.circleColor("#D65B48"), PropertyFactory.circleRadius(5f)))
                if (layer.labelsVisible && layer.labelField.isNotBlank() && layer.features.any { it.attributes.containsKey(layer.labelField) }) {
                    val labelProperties = mutableListOf(
                        PropertyFactory.textField(Expression.get(layer.labelField)),
                        PropertyFactory.textSize(layer.labelTextSize),
                        PropertyFactory.textColor(layer.labelTextColor),
                        PropertyFactory.textHaloColor(layer.labelHaloColor),
                        PropertyFactory.textHaloWidth(layer.labelHaloWidth),
                        PropertyFactory.textAllowOverlap(false),
                        PropertyFactory.textIgnorePlacement(false)
                    )
                    if (layer.labelPlacement == "line" || layer.features.any { it.geometry.geometryType.contains("Line") }) {
                        labelProperties.add(PropertyFactory.symbolPlacement("line"))
                    }
                    style.addLayer(SymbolLayer("agis_vector_label_$id", sourceId).withProperties(*labelProperties.toTypedArray()))
                }
            }
        }
    }

    private fun attachLayerDrag(row: View, token: String) {
        row.tag = token
        fun enableDrag(view: View) {
            view.setOnLongClickListener {
                val clip = ClipData.newPlainText("aGIS layer", token)
                view.startDragAndDrop(clip, View.DragShadowBuilder(row), null, 0)
                true
            }
            if (view is ViewGroup) for (index in 0 until view.childCount) enableDrag(view.getChildAt(index))
        }
        enableDrag(row)
        row.setOnDragListener { view, event ->
            when (event.action) {
                android.view.DragEvent.ACTION_DRAG_ENTERED -> { view.setBackgroundColor(0x333b9b75); true }
                android.view.DragEvent.ACTION_DRAG_EXITED -> { view.setBackgroundColor(Color.TRANSPARENT); true }
                android.view.DragEvent.ACTION_DROP -> {
                    view.setBackgroundColor(Color.TRANSPARENT)
                    val from = event.clipData.getItemAt(0).text?.toString()
                    val to = view.tag as? String
                    if (from != null && to != null) moveLayerToken(from, to, event.y > view.height / 2f)
                    true
                }
                android.view.DragEvent.ACTION_DRAG_ENDED -> { view.setBackgroundColor(Color.TRANSPARENT); true }
                else -> true
            }
        }
    }

    private fun refresh() {
        contents.removeAllViews()
        syncLayerOrder()
        if (layerOrder.isEmpty()) {
            contents.addView(TextView(this).apply { text = "No data loaded.\nUse + Open data to add GeoJSON, KML, GeoPackage, ZIP Shapefile or GeoTIFF."; textSize = 11f; setTextColor(0xff69746e.toInt()); setPadding(5, 10, 5, 10) })
            return
        }
        contents.addView(TextView(this).apply {
            text = "CONTENTS  •  Long-press and drag to reorder"; textSize = 10f
            setTextColor(0xff526159.toInt()); setPadding(4, 7, 4, 5); setTypeface(null, 1)
        })
        layerOrder.forEach { token ->
            val id = token.substringAfter(':')
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(2, 3, 2, 3) }
            if (token.startsWith("R:")) {
                val raster = rasters.firstOrNull { it.id == id } ?: return@forEach
                row.addView(CheckBox(this).apply { isChecked = raster.visible; setOnCheckedChangeListener { _, visible -> raster.visible = visible; render() } })
                row.addView(TextView(this).apply {
                    text = "▧  ${raster.name}\n    georeferenced raster"; textSize = 10f; setTextColor(0xff31423a.toInt()); setPadding(3, 3, 3, 3)
                    setOnClickListener { zoomRaster(raster) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(smallButton("⋮") { menu(raster.name, listOf("Zoom to raster", "Remove raster")) { action ->
                    if (action == 0) zoomRaster(raster) else { rasters.remove(raster); syncLayerOrder(); render(); refresh() }
                } })
            } else {
                val layerIndex = layers.indexOfFirst { it.id == id }
                val layer = layers.getOrNull(layerIndex) ?: return@forEach
                row.addView(CheckBox(this).apply { isChecked = layer.visible; setOnCheckedChangeListener { _, visible -> layer.visible = visible; render() } })
                row.addView(TextView(this).apply {
                    text = "■  ${layer.name}\n    ${layer.features.size} features · ${layer.geometryType}"; textSize = 10f; setTextColor(0xff31423a.toInt()); setPadding(3, 3, 3, 3)
                    setOnClickListener { active = layerIndex; selectedLayer = layerIndex; showTable() }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(smallButton("Table") { active = layerIndex; selectedLayer = layerIndex; showTable() })
                row.addView(smallButton("⋮") { active = layerIndex; layerMenu() })
            }
            attachLayerDrag(row, token)
            contents.addView(row)
        }
    }

    private fun showContents() {
        val names = rasters.map { "Raster • ${it.name}" } + layers.map { "Vector • ${it.name} (${it.features.size})" }
        if (names.isEmpty()) { message("No layers loaded"); return }
        menu("Layers", names) { index ->
            if (index < rasters.size) zoomRaster(rasters[index]) else { active = index - rasters.size; showTable() }
        }
    }

    private fun layerMenu() = menu(layers[active].name, listOf("Attribute table", "Rename", "Export GeoJSON", "Zoom to layer", "Create feature", "Label settings", "Remove layer")) {
        when (it) {
            0 -> showTable()
            1 -> { val input = EditText(this).apply { setText(layers[active].name) }; AlertDialog.Builder(this).setTitle("Rename layer").setView(input).setPositiveButton("Save") { _, _ -> layers[active].name = input.text.toString(); refresh() }.show() }
            2 -> saveGeoJson(); 3 -> zoomLayer()
            4 -> beginSketch(when (layers[active].geometryType) { "Point", "MultiPoint" -> "Point"; "Polygon" -> "Polygon"; else -> "Line" })
            5 -> showLabelSettings(active)
            6 -> { layers.removeAt(active); active = (active - 1).coerceAtLeast(0); selectedLayer = -1; selectedFeature = -1; render(); refresh() }
        }
    }

    private fun showLabelSettings(layerIndex: Int) {
        val layer = layers.getOrNull(layerIndex) ?: return
        val fields = layer.features.flatMap { it.attributes.keys }.distinct()
        if (fields.isEmpty()) { message("This layer has no attribute fields. Add a field and values before enabling labels."); return }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 12, 18, 8); setBackgroundColor(Color.WHITE) }
        fun heading(value: String) {
            panel.addView(TextView(this).apply { text = value; textSize = 12f; setTextColor(0xff202a25.toInt()); setPadding(0, 8, 0, 3); setTypeface(null, 1) })
        }
        val enabled = CheckBox(this).apply { text = "Enable labels"; setTextColor(0xff202a25.toInt()); isChecked = layer.labelsVisible }
        heading("Label visibility"); panel.addView(enabled)
        heading("Label field")
        val fieldSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, fields)
            setSelection(fields.indexOf(layer.labelField).takeIf { it >= 0 } ?: 0)
        }
        panel.addView(fieldSpinner)
        heading("Font size")
        val sizeValue = TextView(this).apply { setTextColor(0xff202a25.toInt()); text = "${layer.labelTextSize.toInt()} sp" }
        panel.addView(sizeValue)
        val size = SeekBar(this).apply {
            max = 20; progress = (layer.labelTextSize.toInt() - 8).coerceIn(0, 20)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { sizeValue.text = "${progress + 8} sp" }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        panel.addView(size)
        val paletteNames = listOf("Black", "White", "Dark green", "Navy", "Red", "Yellow")
        val paletteColors = listOf("#202020", "#FFFFFF", "#176B4B", "#173B70", "#C62828", "#F9D648")
        heading("Font color")
        val fontColor = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, paletteNames)
            setSelection(paletteColors.indexOf(layer.labelTextColor).coerceAtLeast(0))
        }
        panel.addView(fontColor)
        heading("Halo / outline color")
        val haloColor = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, paletteNames)
            setSelection(paletteColors.indexOf(layer.labelHaloColor).coerceAtLeast(1))
        }
        panel.addView(haloColor)
        heading("Halo width")
        val haloValue = TextView(this).apply { setTextColor(0xff202a25.toInt()); text = String.format(Locale.US, "%.1f", layer.labelHaloWidth) }
        panel.addView(haloValue)
        val halo = SeekBar(this).apply {
            max = 50; progress = (layer.labelHaloWidth * 10).toInt().coerceIn(0, 50)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { haloValue.text = String.format(Locale.US, "%.1f", progress / 10f) }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        panel.addView(halo)
        heading("Placement")
        val placement = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Automatic", "Along lines"))
            setSelection(if (layer.labelPlacement == "line") 1 else 0)
        }
        panel.addView(placement)
        val scroll = ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this).setTitle("Label settings • ${layer.name}").setView(scroll)
            .setPositiveButton("Apply") { _, _ ->
                layer.labelsVisible = enabled.isChecked
                layer.labelField = fieldSpinner.selectedItem.toString()
                layer.labelTextSize = (size.progress + 8).toFloat()
                layer.labelTextColor = paletteColors[fontColor.selectedItemPosition]
                layer.labelHaloColor = paletteColors[haloColor.selectedItemPosition]
                layer.labelHaloWidth = halo.progress / 10f
                layer.labelPlacement = if (placement.selectedItemPosition == 1) "line" else "point"
                render(); refresh()
                status.text = if (layer.labelsVisible) "Labels enabled for ${layer.name}" else "Labels disabled for ${layer.name}"
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showTable() {
        if (layers.isEmpty()) return
        val layer = layers[active]
        val items = layer.features.mapIndexed { index, feature ->
            "${index + 1}. ${feature.geometry.geometryType}  ${feature.attributes.entries.take(2).joinToString { "${it.key}=${it.value}" }}"
        }
        if (items.isEmpty()) { message("${layer.name} has no features"); return }
        AlertDialog.Builder(this).setTitle("${layer.name} • Attribute table")
            .setItems(items.toTypedArray()) { _, index -> selectedLayer = active; selectedFeature = index; editFeature(active, index) }
            .setNegativeButton("Close", null).setNeutralButton("Add field") { _, _ -> addField() }.show()
    }

    private fun addField() {
        if (layers.isEmpty()) { message("No vector layer is active"); return }
        val input = EditText(this).apply { hint = "New field name" }
        AlertDialog.Builder(this).setTitle("Add attribute field").setView(input).setPositiveButton("Add") { _, _ ->
            val key = input.text.toString().trim()
            if (key.isNotEmpty()) { layers[active].features.forEach { it.attributes.putIfAbsent(key, "") }; showTable() }
        }.show()
    }

    private fun editSelectedFeature() {
        if (selectedLayer in layers.indices && selectedFeature in layers[selectedLayer].features.indices) editFeature(selectedLayer, selectedFeature)
        else if (layers.isNotEmpty()) { active = active.coerceIn(0, layers.lastIndex); showTable() }
        else message("Load or create a vector layer first")
    }

    private fun editFeature(layerIndex: Int, featureIndex: Int) {
        val layer = layers[layerIndex]; val feature = layer.features[featureIndex]
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 5, 12, 5) }
        val attributeInputs = linkedMapOf<String, EditText>()
        feature.attributes.forEach { (key, value) ->
            panel.addView(TextView(this).apply { text = key; textSize = 10f; setTextColor(0xff526159.toInt()) })
            val input = EditText(this).apply { setText(value); textSize = 13f; isSingleLine = true }
            panel.addView(input); attributeInputs[key] = input
        }
        val geometryCoordinates = if (feature.geometry is org.locationtech.jts.geom.Polygon)
            (feature.geometry as org.locationtech.jts.geom.Polygon).exteriorRing.coordinates
            else feature.geometry.coordinates
        val coordInput = EditText(this).apply {
            setText(geometryCoordinates.joinToString("\n") { "${it.x}, ${it.y}" })
            hint = "longitude, latitude (one coordinate per line)"; textSize = 12f; minLines = 2; maxLines = 7
        }
        panel.addView(TextView(this).apply { text = "Geometry coordinates • ${feature.geometry.geometryType}"; textSize = 10f; setTextColor(0xff526159.toInt()); setPadding(0, 7, 0, 1) })
        panel.addView(coordInput)
        val scroll = ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this).setTitle("Edit feature ${featureIndex + 1}").setView(scroll)
            .setPositiveButton("Save changes") { _, _ ->
                attributeInputs.forEach { (key, input) -> feature.attributes[key] = input.text.toString() }
                val updated = rebuildGeometry(feature.geometry, coordInput.text.toString())
                if (updated != null) feature.geometry = updated
                selectedLayer = layerIndex; selectedFeature = featureIndex
                render(); refresh(); status.text = "Feature updated in ${layer.name}"
            }.setNegativeButton("Cancel", null).show()
    }

    private fun rebuildGeometry(original: Geometry, raw: String): Geometry? {
        val type = original.geometryType
        val coordinates = raw.lines().mapNotNull { line ->
            val values = line.trim().split(Regex("[,\\s]+"))
            if (values.size < 2) null else runCatching { Coordinate(values[0].toDouble(), values[1].toDouble()) }.getOrNull()
        }
        if (coordinates.isEmpty()) return null
        val factory = GeometryFactory()
        return runCatching {
            when (type) {
                "Point" -> factory.createPoint(coordinates.first())
                "LineString" -> if (coordinates.size >= 2) factory.createLineString(coordinates.toTypedArray()) else null
                "Polygon" -> if (coordinates.size >= 3) {
                    val closed = if (coordinates.first().equals2D(coordinates.last())) coordinates else coordinates + coordinates.first()
                    val shell = factory.createLinearRing(closed.toTypedArray())
                    val holes = if (original is org.locationtech.jts.geom.Polygon)
                        Array(original.numInteriorRing) { i -> factory.createLinearRing(original.getInteriorRingN(i).coordinates) }
                        else emptyArray()
                    factory.createPolygon(shell, holes)
                } else null
                "MultiPoint" -> factory.createMultiPointFromCoords(coordinates.toTypedArray())
                else -> null
            }
        }.getOrNull()
    }

    private fun deleteSelectedFeature() {
        if (selectedLayer !in layers.indices || selectedFeature !in layers[selectedLayer].features.indices) {
            message("Select a feature on the map or from the attribute table first"); return
        }
        layers[selectedLayer].features.removeAt(selectedFeature); active = selectedLayer
        selectedFeature = -1; render(); refresh(); status.text = "Selected feature deleted"
    }

    private fun deleteFeature() {
        if (layers.isEmpty() || layers[active].features.isEmpty()) { message("No feature to delete"); return }
        menu("Delete feature from ${layers[active].name}", layers[active].features.mapIndexed { i, f -> "${i + 1}: ${f.geometry.geometryType} ${f.attributes}" }) {
            layers[active].features.removeAt(it); selectedFeature = -1; render(); refresh()
        }
    }

    private fun identify(point: LatLng) {
        val query = GeometryFactory().createPoint(Coordinate(point.longitude, point.latitude))
        val hit = layers.flatMapIndexed { layerIndex, layer -> layer.features.mapIndexed { featureIndex, feature -> Triple(layerIndex, featureIndex, feature) } }
            .firstOrNull { (_, _, feature) -> feature.geometry.distance(query) < 0.001 }
        if (hit == null) status.text = "No vector feature near ${point.latitude}, ${point.longitude}"
        else {
            val (layerIndex, featureIndex, feature) = hit
            status.text = "${layers[layerIndex].name} • ${feature.attributes}"
            AlertDialog.Builder(this).setTitle("Identify result").setMessage("Layer: ${layers[layerIndex].name}\nGeometry: ${feature.geometry.geometryType}\nAttributes:\n${feature.attributes.entries.joinToString("\n") { "${it.key}: ${it.value}" }}")
                .setPositiveButton("Edit") { _, _ -> active = layerIndex; selectedLayer = layerIndex; selectedFeature = featureIndex; editFeature(layerIndex, featureIndex) }
                .setNegativeButton("Close", null).show()
        }
    }

    private fun selectFeatureAt(point: LatLng) {
        val query = GeometryFactory().createPoint(Coordinate(point.longitude, point.latitude))
        val tolerance = (0.0002 * 2.0.pow(12.0 - (map?.cameraPosition?.zoom ?: 10.0))).coerceIn(0.00004, 0.02)
        var best: Triple<Int, Int, Double>? = null
        layers.forEachIndexed { layerIndex, layer -> layer.features.forEachIndexed { featureIndex, feature ->
            val distance = feature.geometry.distance(query)
            if (distance <= tolerance && (best == null || distance < best!!.third)) best = Triple(layerIndex, featureIndex, distance)
        } }
        if (best == null) { status.text = "No vector feature found near the tapped location"; return }
        selectedLayer = best!!.first; selectedFeature = best!!.second; active = selectedLayer
        status.text = "Selected ${layers[selectedLayer].name} • feature ${selectedFeature + 1}"
        mode = null
        render()
    }

    private fun placemarkMenu() = menu("Insert placemark", listOf("Add at My location (GPS/network)", "Tap map to place", "Place at map centre")) {
        when (it) {
            0 -> currentLocation()
            1 -> { ensurePlacemarkLayer(); mode = "Place"; status.text = "Tap the map to insert a placemark" }
            2 -> { val center = map?.cameraPosition?.target; if (center != null) addPlacemarkAt(center, "Map centre") }
        }
    }

    private fun ensurePlacemarkLayer(): Int {
        var index = layers.indexOfFirst { it.name == "Placemarks" && it.geometryType == "Point" }
        if (index < 0) { layers.add(GisLayer(name = "Placemarks", geometryType = "Point")); index = layers.lastIndex }
        active = index
        return index
    }

    private fun addPlacemarkAt(point: LatLng, source: String, location: Location? = null) {
        val layerIndex = ensurePlacemarkLayer()
        val attrs = linkedMapOf("name" to "Placemark ${layers[layerIndex].features.size + 1}", "source" to source,
            "created" to Date().toString())
        if (location != null) attrs["accuracy_m"] = String.format(Locale.US, "%.1f", location.accuracy)
        layers[layerIndex].features.add(GisFeature(
            geometry = GeometryFactory().createPoint(Coordinate(point.longitude, point.latitude)), attributes = attrs
        ))
        render(); refresh()
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(point, 15.0))
        status.text = "Placemark inserted • ${String.format(Locale.US, "%.5f, %.5f", point.latitude, point.longitude)}"
    }

    private fun currentLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), locationPermissionCode)
            return
        }
        val manager = getSystemService(LOCATION_SERVICE) as LocationManager
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val providerOrder = if (hasFine) listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            else listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        val provider = providerOrder.firstOrNull { candidate ->
            runCatching { manager.isProviderEnabled(candidate) }.getOrDefault(false) &&
                (candidate != LocationManager.GPS_PROVIDER || hasFine)
        }
        if (provider == null) { message("Enable GPS or network location on the device, then try again."); return }
        status.text = "Getting a fresh device location…"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                manager.getCurrentLocation(provider, null, ContextCompat.getMainExecutor(this)) { location ->
                    if (location != null) locationFix(location) else useLastKnownLocation(manager, provider)
                }
            } catch (e: SecurityException) { status.text = "Location permission is required" }
        } else {
            val lastKnown = runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            if (lastKnown != null) { locationFix(lastKnown); return }
            try {
                manager.requestSingleUpdate(provider, object : LocationListener {
                    override fun onLocationChanged(location: Location) { locationFix(location) }
                    @Deprecated("Deprecated by Android") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }, Looper.getMainLooper())
            } catch (e: Exception) { status.text = "Could not request current location: ${e.message}" }
        }
    }

    private fun useLastKnownLocation(manager: LocationManager, provider: String) {
        val location = runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            ?: runCatching { manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
        if (location != null) locationFix(location)
        else status.text = "Waiting for a location fix… keep the app open outdoors or near a window"
    }

    private fun locationFix(location: Location) {
        val point = LatLng(location.latitude, location.longitude)
        addPlacemarkAt(point, "My location", location)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == locationPermissionCode) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) currentLocation()
            else status.text = "Location permission denied • allow location to use My location placemarks"
        }
    }

    private fun zoomLayer() {
        if (layers.isEmpty() || layers[active].features.isEmpty()) return
        val envelopes = layers[active].features.map { it.geometry.envelopeInternal }
        val bounds = LatLngBounds.from(envelopes.maxOf { it.maxY }, envelopes.maxOf { it.maxX }, envelopes.minOf { it.minY }, envelopes.minOf { it.minX })
        map?.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 70))
    }

    private fun zoomRaster(raster: GisRasterLayer) {
        val north = maxOf(raster.topLeftLat, raster.topRightLat, raster.bottomRightLat, raster.bottomLeftLat)
        val south = minOf(raster.topLeftLat, raster.topRightLat, raster.bottomRightLat, raster.bottomLeftLat)
        val east = maxOf(raster.topLeftLon, raster.topRightLon, raster.bottomRightLon, raster.bottomLeftLon)
        val west = minOf(raster.topLeftLon, raster.topRightLon, raster.bottomRightLon, raster.bottomLeftLon)
        map?.animateCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(north, east, south, west), 50))
    }

    private fun buffer() {
        if (layers.isEmpty()) return
        val input = EditText(this).apply { setText("100"); inputType = 2 }
        AlertDialog.Builder(this).setTitle("Buffer distance (metres)").setView(input).setPositiveButton("Run") { _, _ ->
            try { layers.add(VectorAnalysis.buffer(layers[active], input.text.toString().toDouble())); active = layers.lastIndex; render(); refresh() }
            catch (e: Exception) { message(e.message ?: "Buffer failed") }
        }.show()
    }

    private fun clip() {
        if (layers.size < 2) { message("Clip needs an input layer and a mask layer"); return }
        menu("Select mask layer", layers.map { it.name }) { try { layers.add(VectorAnalysis.clip(layers[active], layers[it])); active = layers.lastIndex; render(); refresh() } catch (e: Exception) { message(e.message ?: "Clip failed") } }
    }

    private fun merge() {
        if (layers.size < 2) { message("Merge needs at least two vector layers"); return }
        menu("Merge with", layers.map { it.name }) { try { layers.add(VectorAnalysis.merge(layers[active], layers[it])); active = layers.lastIndex; render(); refresh() } catch (e: Exception) { message(e.message ?: "Merge failed") } }
    }

    private fun reproject() {
        if (layers.isEmpty()) return
        menu("Target CRS", listOf("EPSG:3857", "EPSG:4326")) { try { layers.add(VectorAnalysis.reproject(layers[active], if (it == 0) "EPSG:3857" else "EPSG:4326")); active = layers.lastIndex; render(); refresh() } catch (e: Exception) { message(e.message ?: "Reprojection failed") } }
    }


    private fun rasterToolbox() = menu("Raster Processing Toolbox", listOf(
        "Raster Calculator (band A expression)", "Reproject raster", "Resample raster",
        "Band statistics", "Clip raster by map-coordinate bounds", "Convert raster format (GeoTIFF / PNG / JPEG / VRT)"
    )) { choice ->
        if (rasters.isEmpty()) { message("Load a raster dataset first"); return@menu }
        menu("Choose input raster", rasters.map { it.name }) { index ->
            val raster = rasters[index]
            if (raster.sourcePath.isBlank() || !File(raster.sourcePath).exists()) message("Original raster source is unavailable. Re-add the source raster.")
            else when (choice) {
                0 -> rasterExpression(raster)
                1 -> rasterReprojectDialog(raster)
                2 -> rasterResampleDialog(raster)
                3 -> Thread { val result = runCatching { PythonEngine.rasterStatistics(this, raster.sourcePath) }.getOrElse { "Statistics failed: ${it.message}" }; runOnUiThread { message(result) } }.start()
                4 -> rasterClipDialog(raster)
                5 -> menu("Output format", listOf("GeoTIFF", "PNG", "JPEG", "VRT")) { format ->
                    val drivers = listOf("GTiff", "PNG", "JPEG", "VRT")
                    val ext = listOf("tif", "png", "jpg", "vrt")[format]
                    runRasterJob("Converted_Raster", ext) { output -> PythonEngine.rasterConvert(this, raster.sourcePath, output.absolutePath, drivers[format]) }
                }
            }
        }
    }


    private fun rasterClipDialog(raster: GisRasterLayer) {
        val fields = listOf("Min X", "Min Y", "Max X", "Max Y").map { label ->
            EditText(this).apply { hint = label; inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED }
        }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 5, 14, 5) }
        fields.forEach { panel.addView(it) }
        AlertDialog.Builder(this).setTitle("Clip raster by bounds")
            .setMessage("Enter bounds in the input raster CRS")
            .setView(panel).setPositiveButton("Clip") { _, _ ->
                val bounds = runCatching { fields.map { it.text.toString().toDouble() } }.getOrNull()
                if (bounds == null) { message("Enter all four numeric bounds"); return@setPositiveButton }
                runRasterJob("Raster_Clip", "tif") { output ->
                    PythonEngine.rasterClip(this, raster.sourcePath, output.absolutePath, bounds)
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun rasterToPolygonTool() {
        if (rasters.isEmpty()) { message("Load a raster first"); return }
        menu("Raster to Polygon • choose raster", rasters.map { it.name }) { index ->
            val raster = rasters[index]
            val output = File(cacheDir, "raster_polygon_${System.currentTimeMillis()}.gpkg")
            Thread {
                val result = runCatching { PythonEngine.rasterToPolygon(this, raster.sourcePath, output.absolutePath); output }
                runOnUiThread { result.onSuccess { importOgrDataset(it.absolutePath, it.name) }.onFailure { message("Raster-to-polygon failed:\n${it.message}") } }
            }.start()
        }
    }

    private fun vectorToRasterTool() {
        if (layers.isEmpty()) { message("Load a vector layer first"); return }
        val pixel = EditText(this).apply { setText("0.001"); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL }
        AlertDialog.Builder(this).setTitle("Vector to Raster")
            .setMessage("Pixel size in the vector CRS units (active layer is EPSG:4326 unless otherwise stated)")
            .setView(pixel).setPositiveButton("Rasterize") { _, _ ->
                val size = runCatching { pixel.text.toString().toDouble() }.getOrNull()
                if (size == null || size <= 0) { message("Enter a positive pixel size"); return@setPositiveButton }
                val json = GeoJson.encode(layers[active])
                runRasterJob("Vector_Rasterized", "tif") { output ->
                    PythonEngine.vectorToRaster(this, json, output.absolutePath, size)
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun rasterExpression(raster: GisRasterLayer) {
        val expression = EditText(this).apply { setText("A * 1.0"); hint = "Expression using A (band 1)" }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 8, 16, 4) }
        panel.addView(TextView(this).apply { text = "Use A for band 1. Examples: A * 0.0001, (A - 0.2) / (A + 0.2), A > 0.3"; textSize = 12f })
        panel.addView(expression)
        AlertDialog.Builder(this).setTitle("Raster Calculator").setView(panel)
            .setPositiveButton("Run") { _, _ -> runRasterJob("Raster_Calculator", "tif") { output ->
                PythonEngine.rasterCalculator(this, raster.sourcePath, expression.text.toString(), output.absolutePath)
            } }.setNegativeButton("Cancel", null).show()
    }

    private fun rasterReprojectDialog(raster: GisRasterLayer) {
        val crs = EditText(this).apply { setText("EPSG:32646"); hint = "Target CRS, e.g. EPSG:4326" }
        AlertDialog.Builder(this).setTitle("Reproject raster").setMessage("Enter target CRS").setView(crs)
            .setPositiveButton("Run") { _, _ -> runRasterJob("Reprojected_Raster", "tif") { output ->
                PythonEngine.rasterReproject(this, raster.sourcePath, output.absolutePath, crs.text.toString().trim())
            } }.setNegativeButton("Cancel", null).show()
    }

    private fun rasterResampleDialog(raster: GisRasterLayer) {
        val scale = EditText(this).apply { setText("0.5"); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL }
        AlertDialog.Builder(this).setTitle("Resample raster").setMessage("Output size factor (0.5 = half width and height; 2 = double)").setView(scale)
            .setPositiveButton("Run") { _, _ -> runRasterJob("Resampled_Raster", "tif") { output ->
                PythonEngine.rasterResample(this, raster.sourcePath, output.absolutePath, scale.text.toString().toDouble())
            } }.setNegativeButton("Cancel", null).show()
    }

    private fun runRasterJob(name: String, extension: String, job: (File) -> String) {
        val output = File(cacheDir, "agis_${System.currentTimeMillis()}_${name.replace(Regex("[^A-Za-z0-9_-]"), "_")}.$extension")
        status.text = "Processing raster…"
        Thread {
            val result = runCatching { job(output); output }
            runOnUiThread {
                result.onSuccess { file ->
                    pendingRasterOutput = file
                    AlertDialog.Builder(this).setTitle("Raster processing complete")
                        .setMessage("Output: ${file.name}\n\nAdd to map or export to device storage.")
                        .setPositiveButton("Add to map") { _, _ -> if (extension in listOf("tif", "tiff", "img", "vrt")) importRaster(file, file.name); pendingRasterOutput = null }
                        .setNeutralButton("Export file") { _, _ ->
                            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"
                                putExtra(Intent.EXTRA_TITLE, file.name)
                            }, rasterSaveCode)
                        }.setNegativeButton("Close", null).show()
                    status.text = "Raster processing completed"
                }.onFailure { message("Raster processing failed:\n${it.message}"); status.text = "Raster processing failed" }
            }
        }.start()
    }

    private fun conversionToolbox() = menu("Conversion Toolbox", listOf(
        "Vector → Shapefile (ZIP)", "Vector → FileGDB feature class (ZIP)",
        "Vector → GeoJSON", "Vector → KML", "Raster format conversion",
        "Raster → Polygon (GeoPackage)", "Vector → Raster (GeoTIFF)"
    )) {
        when (it) {
            0 -> exportVector("Shapefile")
            1 -> exportVector("FileGDB")
            2 -> saveGeoJson()
            3 -> saveKml()
            4 -> rasterToolbox()
            5 -> rasterToPolygonTool()
            6 -> vectorToRasterTool()
        }
    }

    private fun exportVector(format: String) {
        if (layers.isEmpty()) { message("Load or create a vector layer first"); return }
        val layer = layers[active]
        status.text = "Preparing ${format} export…"
        Thread {
            val result = runCatching {
                val dir = File(cacheDir, "vector_export_${System.currentTimeMillis()}").apply { mkdirs() }
                File(PythonEngine.exportVector(this, GeoJson.encode(layer), layer.name, dir.absolutePath, format))
            }
            runOnUiThread {
                result.onSuccess { file ->
                    pendingExportFile = file
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, file.name)
                    }, exportCode)
                    status.text = "${format} package ready • choose where to save"
                }.onFailure { message("${format} export failed:\n${it.message}"); status.text = "Export failed" }
            }
        }.start()
    }

    private fun beginMapEdit(editMode: String, instruction: String) {
        if (selectedLayer !in layers.indices || selectedFeature !in layers.getOrNull(selectedLayer)?.features.orEmpty().indices) {
            message("First use Edit > Select feature and tap a feature on the map.")
            return
        }
        mode = editMode
        pendingVertexIndex = -1
        status.text = instruction
    }

    private fun moveSelectedFeatureTo(destination: LatLng) {
        if (selectedLayer !in layers.indices || selectedFeature !in layers[selectedLayer].features.indices) { mode = null; message("Select a feature first"); return }
        val geometry = layers[selectedLayer].features[selectedFeature].geometry
        val center = geometry.centroid.coordinate
        val dx = destination.longitude - center.x
        val dy = destination.latitude - center.y
        geometry.apply(org.locationtech.jts.geom.CoordinateFilter { coordinate -> coordinate.x += dx; coordinate.y += dy })
        geometry.geometryChanged()
        mode = null; render(); refresh(); status.text = "Feature moved on map"
    }

    private fun moveSelectedVertexAt(point: LatLng) {
        if (selectedLayer !in layers.indices || selectedFeature !in layers[selectedLayer].features.indices) { mode = null; message("Select a feature first"); return }
        val geometry = layers[selectedLayer].features[selectedFeature].geometry
        val query = Coordinate(point.longitude, point.latitude)
        val tolerance = (0.00015 * 2.0.pow(12.0 - (map?.cameraPosition?.zoom ?: 10.0))).coerceIn(0.00002, 0.01)
        if (pendingVertexIndex < 0) {
            val coords = geometry.coordinates
            val nearest = coords.indices.minByOrNull { coords[it].distance(query) }
            if (nearest == null || coords[nearest].distance(query) > tolerance) { status.text = "No vertex close to tap. Zoom in and tap a vertex."; return }
            pendingVertexIndex = nearest
            status.text = "Vertex ${nearest + 1} selected • tap its new location"
            return
        }
        val target = geometry.coordinates[pendingVertexIndex].copy()
        geometry.apply(org.locationtech.jts.geom.CoordinateFilter { coordinate ->
            if (coordinate.equals2D(target)) { coordinate.x = point.longitude; coordinate.y = point.latitude }
        })
        geometry.geometryChanged(); pendingVertexIndex = -1; mode = null; render(); refresh()
        status.text = "Vertex moved on map"
    }

    private fun scaleSelectedFeature() {
        if (selectedLayer !in layers.indices || selectedFeature !in layers.getOrNull(selectedLayer)?.features.orEmpty().indices) { message("Select a feature on the map first"); return }
        val factor = EditText(this).apply { setText("1.5"); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL }
        AlertDialog.Builder(this).setTitle("Resize selected feature")
            .setMessage("0.5 shrinks to half; 2.0 doubles size. Scaling is around the feature centroid.")
            .setView(factor).setPositiveButton("Apply") { _, _ ->
                val scale = runCatching { factor.text.toString().toDouble() }.getOrNull()
                if (scale == null || scale <= 0.0 || scale > 100.0) { message("Enter a scale factor greater than 0 and at most 100"); return@setPositiveButton }
                val geometry = layers[selectedLayer].features[selectedFeature].geometry
                val center = geometry.centroid.coordinate
                geometry.apply(org.locationtech.jts.geom.CoordinateFilter { coordinate ->
                    coordinate.x = center.x + (coordinate.x - center.x) * scale
                    coordinate.y = center.y + (coordinate.y - center.y) * scale
                })
                geometry.geometryChanged(); render(); refresh(); status.text = "Feature resized by factor $scale"
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showLayout() { startActivity(Intent(this, LayoutActivity::class.java)) }
    private fun message(text: String) { AlertDialog.Builder(this).setMessage(text).setPositiveButton("OK", null).show() }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); mapView.onResume() }
    override fun onPause() { mapView.onPause(); super.onPause() }
    override fun onStop() { mapView.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onDestroy() { mapView.onDestroy(); super.onDestroy() }
}
