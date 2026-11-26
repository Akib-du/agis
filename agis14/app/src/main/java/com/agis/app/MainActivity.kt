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
import android.graphics.PointF
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import org.json.JSONArray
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
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.geojson.FeatureCollection
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.Coordinate
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.pow

class MainActivity : Activity() {
    private lateinit var mapView: MapView
    private var map: MapLibreMap? = null
    private val layers = mutableListOf<GisLayer>()
    private val rasters = mutableListOf<GisRasterLayer>()
    // Top-to-bottom Contents order shared by raster and vector layers.
    private val layerOrder = mutableListOf<String>()
    private val vectorStyleIds = mutableMapOf<String, Pair<List<String>, List<String>>>()
    private var active = 0
    private lateinit var contents: LinearLayout
    private lateinit var ribbonPanel: LinearLayout
    private lateinit var status: TextView
    private lateinit var toolProgressView: LinearLayout
    private lateinit var toolProgressLabel: TextView
    private val rasterStyleIds = mutableMapOf<String, Pair<String, String>>()
    private lateinit var coordinateReadout: TextView
    private var mode: String? = null
    private val sketch = mutableListOf<LatLng>()
    private var pendingDocument: String? = null
    private var currentProjectUri: Uri? = null
    private val undoHistory = ArrayDeque<String>()
    private val redoHistory = ArrayDeque<String>()
    private var selectedLayer = -1
    private var selectedFeature = -1
    private var pendingSketchType: String? = null
    private var activeEditSubTab: String = "Create"
    private var pendingVertexIndex = -1
    private var dragHandleIndex = -1
    private var dragStartPoint: LatLng? = null
    private var dragOriginalGeometry: Geometry? = null
    private var dragStartRadius = 1.0
    private var pendingExportFile: File? = null
    private var pendingRasterOutput: File? = null
    private var pendingWebMapFile: File? = null
    private val webMapSaveCode = 28
    private var currentBasemap = "Satellite imagery"
    private var pendingStopEditingAfterSave = false
    private var editSessionSnapshot: String? = null
    private var editSessionActive = false
    private var lastSketchTapTime = 0L
    private var lastSketchTapX = 0f
    private var lastSketchTapY = 0f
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

    private val uiBg = 0xff1f2b38.toInt()
    private val uiPanel = 0xff243545.toInt()
    private val uiPanel2 = 0xff2b3b4b.toInt()
    private val uiText = 0xffe5edf4.toInt()
    private val uiMuted = 0xffaebdca.toInt()
    private val uiBlue = 0xff3988c8.toInt()
    private var activeRibbonTab = "Map"
    private lateinit var tabButtons: MutableMap<String, TextView>
    private lateinit var leftPanel: LinearLayout
    private lateinit var rightPanel: LinearLayout
    private lateinit var workspace: LinearLayout

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private var pendingExternalRaster: Uri? = null
    private var pendingImageryPolygon: List<LatLng>? = null
    private var pendingTrainingClass: String? = null
    private var trainingDrawingActive: Boolean = false
    private var pendingSignatureText: String? = null
    private val signatureSaveCode = 29
    private val offlineBasemapCode = 30
    private val advancedFileCode = 31
    private var pendingAdvancedFileTool: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingExternalRaster = if (intent?.action == Intent.ACTION_SEND) intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) else null
        MapLibre.getInstance(this)
        GdalEngine.initialize(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(uiBg) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(10), 0); setBackgroundColor(0xff1c2733.toInt())
        }
        header.addView(TextView(this).apply {
            text = "🌐  aGIS"; textSize = 18f; setTextColor(uiText); setTypeface(null, 1)
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        listOf("＋" to { newProject() }, "↶" to { undo() }, "↷" to { redo() },
            "▣" to { saveProject() }, "⚙" to { mapProperties() }).forEach { (symbol, action) -> header.addView(headerIcon(symbol, action)) }
        root.addView(header)

        val ribbon = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xff202d3a.toInt()) }
        val tabScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(4), dp(8), dp(2)) }
        tabButtons = mutableMapOf()
        listOf("Map", "Insert", "Analysis", "Imagery", "Data", "Edit", "View", "Share", "Help").forEach { tab ->
            val button = TextView(this).apply {
                text = tab; textSize = 13f; gravity = Gravity.CENTER; setTextColor(uiText)
                setPadding(dp(13), dp(8), dp(13), dp(8))
                background = rounded(if (tab == "Map") uiBlue else uiPanel2, dp(7))
                setOnClickListener { showRibbonTab(tab) }
                layoutParams = LinearLayout.LayoutParams(-2, dp(36)).apply { setMargins(dp(3), dp(1), dp(3), dp(1)) }
            }
            tabButtons[tab] = button; tabs.addView(button)
        }
        tabScroll.addView(tabs); ribbon.addView(tabScroll)
        ribbonPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(2), dp(5), dp(3))
        }
        ribbon.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(ribbonPanel) },
            LinearLayout.LayoutParams(-1, dp(76)))
        root.addView(ribbon)

        workspace = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(uiBg) }
        leftPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(9), dp(7), dp(7), dp(5)); setBackgroundColor(uiPanel)
        }
        leftPanel.addView(panelHeading("Contents"))
        leftPanel.addView(TextView(this).apply {
            text = "Layers"; textSize = 12f; setTextColor(uiMuted); setPadding(dp(2), dp(5), 0, dp(4))
        })
        val quickActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quickActions.addView(smallButton("＋ Data") { openData() })
        quickActions.addView(smallButton("📁 Folder") { openGdbFolder() })
        leftPanel.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(quickActions) })
        contents = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(3), 0, dp(3)) }
        leftPanel.addView(ScrollView(this).apply { addView(contents) }, LinearLayout.LayoutParams(-1, 0, 1f))
        leftPanel.addView(panelHeading("Catalog"))
        leftPanel.addView(catalogRow("Data Sources") { openData() })
        leftPanel.addView(catalogRow("Add Data Folder") { openGdbFolder() })
        val screenWidthDp = resources.configuration.screenWidthDp.coerceAtLeast(600)
        val initialLeftWidth = (screenWidthDp * 0.22f).toInt().coerceIn(140, 220)
        val initialRightWidth = (screenWidthDp * 0.25f).toInt().coerceIn(160, 240)
        workspace.addView(leftPanel, LinearLayout.LayoutParams(dp(initialLeftWidth), -1))
        val leftGrip = splitter()
        workspace.addView(leftGrip, LinearLayout.LayoutParams(dp(16), -1))

        val mapFrame = FrameLayout(this)
        mapView = MapView(this)
        mapFrame.addView(mapView, FrameLayout.LayoutParams(-1, -1))
        val mapControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(0xdd243545.toInt(), dp(8))
        }
        mapControls.addView(mapControl("+", 34) { map?.animateCamera(CameraUpdateFactory.zoomIn()) })
        mapControls.addView(mapControl("−", 34) { map?.animateCamera(CameraUpdateFactory.zoomOut()) })
        mapFrame.addView(mapControls, FrameLayout.LayoutParams(-2, -2, Gravity.LEFT or Gravity.TOP).apply {
            leftMargin = dp(7); topMargin = dp(7)
        })
        mapFrame.addView(mapControl("⌖", 42) { currentLocation() },
            FrameLayout.LayoutParams(dp(42), dp(42), Gravity.RIGHT or Gravity.TOP).apply { rightMargin = dp(8); topMargin = dp(8) })
        coordinateReadout = TextView(this).apply {
            text = "EPSG:4326  •  Coordinates"; textSize = 10f; setTextColor(0xff31575b.toInt())
            setPadding(dp(8), dp(5), dp(8), dp(5)); background = rounded(0xe8ffffff.toInt(), dp(6))
        }
        mapFrame.addView(coordinateReadout, FrameLayout.LayoutParams(-2, -2, Gravity.LEFT or Gravity.BOTTOM).apply {
            leftMargin = dp(8); bottomMargin = dp(8)
        })
        toolProgressView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(10), dp(7), dp(12), dp(7))
            background = rounded(0xee1c2b38.toInt(), dp(9))
            elevation = dp(8).toFloat()
        }
        toolProgressView.addView(ProgressBar(this).apply { isIndeterminate = true },
            LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(8) })
        toolProgressLabel = TextView(this).apply {
            text = "Processing…"; textSize = 11f; setTextColor(Color.WHITE); maxLines = 1
        }
        toolProgressView.addView(toolProgressLabel)
        mapFrame.addView(toolProgressView, FrameLayout.LayoutParams(-2, -2, Gravity.RIGHT or Gravity.BOTTOM).apply {
            rightMargin = dp(8); bottomMargin = dp(8)
        })
        workspace.addView(mapFrame, LinearLayout.LayoutParams(0, -1, 1f))
        val rightGrip = splitter()
        workspace.addView(rightGrip, LinearLayout.LayoutParams(dp(16), -1))
        rightPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(9), dp(7), dp(8), dp(5)); setBackgroundColor(uiPanel)
        }
        rightPanel.addView(panelHeading("Geoprocessing"))
        val search = EditText(this).apply {
            hint = "Search geoprocessing tools..."; textSize = 12f; setSingleLine(true)
            setTextColor(uiText); setHintTextColor(uiMuted)
            setPadding(dp(7), dp(7), dp(7), dp(7)); setBackgroundColor(0xff304354.toInt())
        }
        rightPanel.addView(search, LinearLayout.LayoutParams(-1, dp(42)))
        val toolList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rightPanel.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(toolList)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        fun renderToolList(query: String = "") {
            toolList.removeAllViews()
            val q = query.trim().lowercase(Locale.ROOT)
            val catalog = geoprocessingCatalog().filter {
                q.isBlank() || it.first.lowercase(Locale.ROOT).contains(q) ||
                    it.second.lowercase(Locale.ROOT).contains(q) || it.third.lowercase(Locale.ROOT).contains(q)
            }
            if (catalog.isEmpty()) {
                toolList.addView(TextView(this).apply {
                    text = "No matching tools. Try Buffer, Dissolve, Intersect, Reclassify or Raster Calculator."
                    textSize = 11f; setTextColor(uiMuted); setPadding(dp(5), dp(12), dp(5), dp(8))
                })
                return
            }
            catalog.groupBy { it.first }.forEach { (category, tools) ->
                toolList.addView(TextView(this).apply {
                    text = category.uppercase(Locale.ROOT); textSize = 10f; setTypeface(null, 1)
                    setTextColor(0xff83b9df.toInt()); setPadding(dp(4), dp(12), dp(3), dp(4))
                })
                tools.forEach { (_, name, description) ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(7), dp(6), dp(6), dp(6))
                        background = rounded(uiPanel2, dp(5)); isClickable = true
                        setOnClickListener { runGeoprocessingTool(name) }
                    }
                    row.addView(TextView(this).apply {
                        text = name; textSize = 12f; setTextColor(uiText); setTypeface(null, 1)
                    })
                    row.addView(TextView(this).apply {
                        text = description; textSize = 9f; setTextColor(uiMuted); maxLines = 2
                    })
                    toolList.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                        setMargins(0, dp(2), 0, dp(3))
                    })
                }
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderToolList(s?.toString().orEmpty()) }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        renderToolList()
        workspace.addView(rightPanel, LinearLayout.LayoutParams(dp(initialRightWidth), -1))
        root.addView(workspace, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, dp(9), 0); setBackgroundColor(0xff1b2732.toInt())
        }
        bottom.addView(TextView(this).apply {
            text = "Attribute Table"; textSize = 12f; setTextColor(uiText); setPadding(0, dp(9), 0, dp(9))
            setOnClickListener { showTable() }
        }, LinearLayout.LayoutParams(0, dp(34), 1f))
        listOf("Console" to { message("Console is ready") }, "Log" to { message("No new log entries") },
            "Results" to { message("No geoprocessing results yet") }).forEach { (label, action) ->
            bottom.addView(TextView(this).apply {
                text = label; textSize = 12f; setTextColor(uiText); setPadding(dp(7), dp(8), dp(7), dp(8))
                setOnClickListener { action() }
            })
        }
        root.addView(bottom)
        status = TextView(this).apply {
            text = "Ready"; textSize = 10f; setTextColor(uiMuted); setPadding(dp(9), dp(3), dp(9), dp(3))
            setBackgroundColor(0xff202d3a.toInt())
        }
        root.addView(status)
        setContentView(root)
        showRibbonTab("Map")
        attachPanelResizing(leftGrip, leftPanel, true)
        attachPanelResizing(rightGrip, rightPanel, false)

        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { m ->
            map = m
            m.setStyle(Style.Builder().fromJson(basemapStyle("Satellite imagery"))) {
                m.cameraPosition = CameraPosition.Builder().target(LatLng(23.81, 90.41)).zoom(6.0).build()
                render()
                importSharedRasterIfPending()
                mapView.setOnTouchListener { _, event -> handleMapDrawingTouch(event) || handleMapEditTouch(event) }
                m.addOnMapClickListener { p ->
                    coordinateReadout.text = String.format(Locale.US, "%.5f, %.5f", p.latitude, p.longitude)
                    when (mode) {
                        "Identify" -> identify(p)
                        "Select" -> selectFeatureAt(p)
                        "MoveFeature" -> moveSelectedFeatureTo(p)
                        "MoveVertex" -> moveSelectedVertexAt(p)
                        "AddVertex" -> addVertexAt(p)
                        "DeleteVertex" -> deleteVertexAt(p)
                        "Place" -> { addPlacemarkAt(p, "Map tap"); mode = null }
                        "Point" -> { pushUndo(); addGeometry(listOf(p), if (layers.getOrNull(active)?.geometryType == "MultiPoint") "MultiPoint" else "Point"); mode = null }
                        "MultiPoint", "Line", "Polygon" -> { sketch.add(p); renderSketchOverlay(); status.text = "$mode sketch: " + sketch.size + " vertices • Edit > Finish Sketch" }
                        "ImageryAOI" -> { sketch.add(p); renderSketchOverlay(); status.text = "Imagery AOI: " + sketch.size + " vertices • Data > Download Imagery to finish" }
                        else -> { }
                    }
                    true
                }
            }
        }
        refresh()
    }

    private fun rounded(color: Int, radius: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = radius.toFloat() }

    private fun headerIcon(symbol: String, action: () -> Unit) = TextView(this).apply {
        text = symbol; textSize = 20f; gravity = Gravity.CENTER; setTextColor(uiText)
        setPadding(dp(5), 0, dp(5), 0); setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(dp(30), dp(40))
    }

    private fun panelHeading(label: String) = TextView(this).apply {
        text = label; textSize = 14f; setTypeface(null, 1); setTextColor(uiText)
        setPadding(0, dp(5), 0, dp(8))
    }

    private fun catalogRow(label: String, action: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(uiText); setPadding(dp(2), dp(7), dp(2), dp(7))
        setOnClickListener { action() }
    }

    private fun splitter() = FrameLayout(this).apply {
        setBackgroundColor(0xff304252.toInt())
        isClickable = true
        addView(View(context).apply {
            setBackgroundColor(0xff83b9df.toInt())
        }, FrameLayout.LayoutParams(dp(3), dp(42), Gravity.CENTER))
        contentDescription = "Drag to resize panel"
    }

    private fun attachPanelResizing(grip: View, panel: LinearLayout, left: Boolean) {
        var lastX = 0f
        grip.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX
                    grip.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - lastX
                    lastX = event.rawX
                    val lp = panel.layoutParams as LinearLayout.LayoutParams
                    val available = workspace.width.coerceAtLeast(dp(480))
                    val maxWidth = (available * 0.36f).toInt().coerceAtMost(dp(320))
                    val minWidth = dp(112)
                    lp.width = (lp.width + if (left) dx.toInt() else -dx.toInt())
                        .coerceIn(minWidth, maxWidth.coerceAtLeast(minWidth))
                    lp.weight = 0f
                    panel.layoutParams = lp
                    workspace.requestLayout()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    grip.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                else -> false
            }
        }
    }

    private fun smallButton(label: String, action: () -> Unit) = TextView(this).apply {
        text = label; textSize = 11f; gravity = Gravity.CENTER; setTextColor(uiText)
        minWidth = dp(58); minHeight = dp(34); setPadding(dp(7), dp(5), dp(7), dp(5))
        background = rounded(uiPanel2, dp(5)); setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-2, dp(34)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
    }

    private fun mapControl(label: String, height: Int, action: () -> Unit) = TextView(this).apply {
        text = label; textSize = 18f; gravity = Gravity.CENTER; setTextColor(uiText)
        minWidth = dp(36); setPadding(dp(4), dp(3), dp(4), dp(3))
        background = rounded(0xdd243545.toInt(), dp(5)); setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(height)).apply { setMargins(dp(1), dp(1), dp(1), dp(1)) }
    }

    private fun ribbonTool(symbol: String, label: String, action: () -> Unit) {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(7), dp(3), dp(7), dp(2))
            background = rounded(0x00202d3a, dp(4)); setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(-2, dp(69)).apply { setMargins(dp(2), 0, dp(2), 0) }
        }
        item.addView(TextView(this).apply {
            text = symbol; textSize = 23f; gravity = Gravity.CENTER
            setTextColor(if (symbol in listOf("＋", "✚", "⬡")) 0xff62c58a.toInt() else 0xffd8e5ef.toInt())
        }, LinearLayout.LayoutParams(-1, dp(38)))
        item.addView(TextView(this).apply { text = label; textSize = 10f; gravity = Gravity.CENTER; setTextColor(uiText); maxLines = 1 })
        ribbonPanel.addView(item)
    }

    private fun showRibbonTab(tab: String) {
        if (!::ribbonPanel.isInitialized) return
        activeRibbonTab = tab
        tabButtons.forEach { (name, button) -> button.background = rounded(if (name == tab) uiBlue else uiPanel2, dp(7)) }
        ribbonPanel.removeAllViews()
        if (tab == "Edit") {
            val subTabs = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(5), dp(2), dp(5), dp(2))
            }
            listOf("Create", "Modify", "Attributes").forEach { subTab ->
                val button = TextView(this).apply {
                    text = subTab
                    textSize = 11f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setPadding(dp(14), dp(7), dp(14), dp(7))
                    background = rounded(if (activeEditSubTab == subTab) uiBlue else uiPanel2, dp(6))
                    setOnClickListener { activeEditSubTab = subTab; showRibbonTab("Edit") }
                }
                subTabs.addView(button, LinearLayout.LayoutParams(-2, dp(32)).apply {
                    setMargins(dp(3), dp(2), dp(3), dp(2))
                })
            }
            ribbonPanel.addView(subTabs)
        }
        val tools: List<Triple<String, String, () -> Unit>> = when (tab) {
            "Map" -> listOf(
                Triple("＋", "New Project") { newProject() },
                Triple("📂", "Open Project") { openProject() },
                Triple("↶", "Undo") { undo() },
                Triple("↷", "Redo") { redo() },
                Triple("▣", "Save") { saveProject() },
                Triple("➤", "Select") { mode = "Select"; status.text = "Tap a feature to select it" },
                Triple("✥", "Explore") { mode = null; status.text = "Explore map" },
                Triple("＋", "Zoom In") { map?.animateCamera(CameraUpdateFactory.zoomIn()) },
                Triple("－", "Zoom Out") { map?.animateCamera(CameraUpdateFactory.zoomOut()) },
                Triple("✋", "Pan") { mode = null; status.text = "Pan map by dragging" },
                Triple("◎", "Full Extent") { map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(23.81, 90.41), 6.0)) },
                Triple("⌁", "Measure") { message("Measure tool will be added in a later update") },
                Triple("ⓘ", "Identify") { mode = "Identify"; status.text = "Tap a feature to identify" },
                Triple("🎨", "Symbology") { if (layers.isNotEmpty()) showVectorSymbology(layers[active.coerceIn(layers.indices)]) else message("Load a vector layer first") },
                Triple("＋", "Add Data") { openData() }
            )
            "Insert" -> listOf(
                Triple("▣", "New Map") { message("Map view is already open") }, Triple("▤", "Layout") { showLayout() },
                Triple("T", "Text") { message("Add text in Layout view") }, Triple("▧", "Picture") { message("Add picture in Layout view") },
                Triple("↗", "Arrow") { message("Add arrow in Layout view") }, Triple("↔", "Scale Bar") { showLayout() },
                Triple("▥", "Chart") { message("Chart insertion is not yet available") }, Triple("▦", "Table") { showTable() }
            )
            "Analysis" -> listOf(
                Triple("⬡", "Buffer") { buffer() }, Triple("▱", "Clip") { clip() }, Triple("⊗", "Intersect") { analysisMenu() },
                Triple("∪", "Union") { analysisMenu() }, Triple("⛓", "Spatial Join") { analysisMenu() },
                Triple("◈", "Dissolve") { analysisMenu() }, Triple("Σ", "Proximity") { analysisMenu() },
                Triple("◉", "NDI Calculation") { ndiCalculationDialog() }, Triple("▤", "Statistics") { rasterToolbox() },
                Triple("⌨", "Python Window") { showPythonWindow() }, Triple("⌄", "More") { analysisMenu() }
            )
            "Imagery" -> listOf(
                Triple("▧", "Calculator") { rasterToolbox() }, Triple("▥", "Reclassify") { rasterToolbox() },
                Triple("◉", "NDI Calculation") { ndiCalculationDialog() }, Triple("▦", "Supervised Classification") { supervisedClassificationDialog() },
                Triple("▤", "Training Sample Manager") { trainingSampleManager() }, Triple("☼", "Enhancement") { rasterToolbox() },
                Triple("▩", "Composite Raster") { compositeRasterStackDialog() }, Triple("🛰", "Download Imagery") { openSatelliteImageryDialog() },
                Triple("🎨", "Symbology") { chooseRasterSymbology() }, Triple("⌄", "More") { rasterToolbox() }
            )
            "Data" -> listOf(
                Triple("＋", "Add Data") { openData() }, Triple("🌐", "Download DEM") { openOpenTopographyDialog() }, Triple("🛰", "Download Imagery") { openSatelliteImageryDialog() }, Triple("📁", "Add Folder") { openGdbFolder() },
                Triple("▤", "Geodatabase") { openGdbFolder() }, Triple("⇧", "Export") { conversionToolbox() },
                Triple("⇩", "Import") { openData() }, Triple("◉", "Project") { saveProject() },
                Triple("⚙", "Data Management") { conversionToolbox() }, Triple("⌄", "More") { conversionToolbox() }
            )
            "Edit" -> {
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(5), dp(2), dp(5), dp(3)) }
                if (editSessionActive) {
                    actions.addView(smallButton("Cancel Editing") { confirmCancelEditing() })
                    actions.addView(smallButton("Save and Stop Editing") { saveAndStopEditing() })
                } else actions.addView(smallButton("Start Editing") { beginEditingSession() })
                ribbonPanel.addView(actions)
                when (activeEditSubTab) {
                "Create" -> listOf(
                    Triple("＋", "Create Layer") { createFeatures() },
                    Triple("●", "Point") { beginSketch("Point") },
                    Triple("••", "MultiPoint") { beginSketch("MultiPoint") },
                    Triple("／", "Line") { beginSketch("Line") },
                    Triple("⬠", "Polygon") { beginSketch("Polygon") },
                    Triple("✓", "Finish Sketch") { finishSketch() },
                    Triple("↶", "Undo Vertex") { if (sketch.isNotEmpty()) { sketch.removeAt(sketch.lastIndex); renderSketchOverlay(); status.text = "Last sketch vertex removed" } },
                    Triple("✕", "Cancel Sketch") { cancelSketch() }
                )
                "Modify" -> listOf(
                    Triple("➤", "Select Features") { mode = "Select"; status.text = "Tap a feature to select it" },
                    Triple("✥", "Move") { beginMapEdit("DragFeature", "Drag selected feature to move") },
                    Triple("⟳", "Rotate") { message("Rotate tool is not yet available") },
                    Triple("⛶", "Scale") { scaleSelectedFeature() },
                    Triple("＋", "Add Vertex") { mode = "AddVertex"; status.text = "Tap a line or polygon edge to add a vertex" },
                    Triple("－", "Delete Vertex") { mode = "DeleteVertex"; status.text = "Tap a vertex to delete it" },
                    Triple("✕", "Delete Feature") { deleteSelectedFeature() },
                    Triple("⋈", "Merge") { merge() },
                    Triple("⌄", "Vertex Edit") { beginMapEdit("DragVertex", "Drag a yellow vertex handle to edit geometry") },
                    Triple("⇧", "Export Layer") { exportFeatures() }
                )
                else -> listOf(
                    Triple("▦", "Attribute Table") { showTable() },
                    Triple("✎", "Edit Attributes") { editSelectedFeature() },
                    Triple("⇧", "Export Features") { exportFeatures() },
                    Triple("＋", "Add Field") { addField() }
                )
            }
            }
            "View" -> listOf(
                Triple("☷", "Contents") { leftPanel.visibility = View.VISIBLE }, Triple("▱", "Catalog") { openGdbFolder() },
                Triple("⚙", "Geoprocessing") { rightPanel.visibility = View.VISIBLE }, Triple("▦", "Table") { showTable() },
                Triple("▤", "Layout") { showLayout() }, Triple("◉", "Basemap") { mapMenu() },
                Triple("◎", "Coordinate System") { mapProperties() }
            )
            "Share" -> listOf(
                Triple("⇧", "Export Map") { showLayout() }, Triple("▤", "Export Layout") { showLayout() },
                Triple("⇧", "Export Data") { conversionToolbox() }, Triple("▣", "Package Project") { saveProject() },
                Triple("◎", "Share Map") { exportWebMap() },
                Triple("◉", "Web Map (HTML)") { exportWebMap() },
                Triple("▤", "Print") { showLayout() }
            )
            else -> listOf(
                Triple("ⓘ", "About aGIS") { message("aGIS • A mobile GIS workspace for viewing, managing, analysing and exporting spatial data.") },
                Triple("▤", "Getting Started") { message("GETTING STARTED\n\n1. Open Data to add raster or vector datasets.\n2. Use Contents to manage layer visibility, order and symbology.\n3. Use Analysis and Imagery for GIS and raster processing tools.\n4. Use Insert or View > Layout to create and export map layouts.\n5. Use Share or Data > Export to export maps and datasets.") },
                Triple("⌕", "Supported Data") { message("VECTOR\nGeoJSON, KML, GeoPackage, Shapefile (ZIP with companion files), and File Geodatabase.\n\nRASTER\nGeoTIFF, TIFF, IMG and VRT.\n\nRaster export supports GeoTIFF, PNG, JPEG and VRT.") }
            )
        }
        tools.forEach { (symbol, label, action) -> ribbonTool(symbol, label, action) }
        status.text = "$tab tools"
    }
    private fun menu(title: String, items: List<String>, action: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(items.toTypedArray()) { _, index -> action(index) }.show()
    }

    private fun openOfflineBasemap() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/vnd.sqlite3", "application/octet-stream"))
        }, offlineBasemapCode)
    }

    private fun setBasemap(choice: String) {
        currentBasemap = choice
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
        "OpenStreetMap basemap", "Satellite imagery", "Offline MBTiles basemap…", "No basemap", "Identify feature",
        "Select and edit feature", "Add placemark", "Go to My location", "Map properties", "GDAL engine status", "Python GIS runtime status"
    )) {
        when (it) {
            0 -> setBasemap("OpenStreetMap"); 1 -> setBasemap("Satellite imagery"); 2 -> openOfflineBasemap(); 3 -> setBasemap("None")
            4 -> { mode = "Identify"; status.text = "Tap a feature to identify" }
            5 -> { mode = "Select"; status.text = "Tap a feature to select and edit" }
            6 -> placemarkMenu(); 7 -> currentLocation(); 8 -> mapProperties(); 9 -> message(GdalEngine.status()); 10 -> message(PythonEngine.numpyStatus(this))
        }
    }

    private fun mapProperties() {
        val camera = map?.cameraPosition
        val target = camera?.target
        val details = "Center: ${target?.latitude ?: "—"}, ${target?.longitude ?: "—"}\nZoom: ${camera?.zoom ?: "—"}\n\nVector layers: ${layers.size}\nRaster overlays: ${rasters.size}\nGDAL: ${if (GdalEngine.available) "Loaded" else "Not loaded"}"
        AlertDialog.Builder(this).setTitle("Map properties").setMessage(details).setPositiveButton("OK", null).show()
    }

    private fun projectMenu() = menu("Project", listOf("New project", "Open project (.agis)", "Save", "Save As…", "Open data", "Save active vector layer as GeoJSON", "Layer list")) {
        when (it) {
            0 -> newProject()
            1 -> openProject()
            2 -> saveProject()
            3 -> saveProjectAs()
            4 -> openData()
            5 -> saveGeoJson()
            6 -> showContents()
        }
    }

    private fun newProject() {
        AlertDialog.Builder(this).setTitle("Create new project?")
            .setMessage("This will clear the current map layers and start a blank project. Save your current project first if you need it.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("New Project") { _, _ ->
                layers.clear(); rasters.clear(); layerOrder.clear(); active = 0; selectedLayer = -1; selectedFeature = -1
                sketch.clear(); mode = null; currentProjectUri = null
                undoHistory.clear(); redoHistory.clear()
                map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(23.81, 90.41), 6.0))
                render(); refresh(); status.text = "New blank project"
            }.show()
    }

    private fun projectSnapshot(): String {
        val camera = map?.cameraPosition
        val target = camera?.target ?: LatLng(23.81, 90.41)
        syncLayerOrder()
        return GisProject.encode(layers, active, target.longitude, target.latitude, camera?.zoom ?: 6.0, layerOrder, rasters)
    }

    private fun pushUndo() {
        undoHistory.addLast(projectSnapshot())
        while (undoHistory.size > 50) undoHistory.removeFirst()
        redoHistory.clear()
    }

    private fun restoreProjectSnapshot(snapshot: String) {
        val loaded = GisProject.decode(snapshot)
        layers.clear(); layers.addAll(loaded.layers)
        rasters.clear(); rasters.addAll(loaded.rasters)
        layerOrder.clear(); layerOrder.addAll(loaded.layerOrder); syncLayerOrder()
        active = loaded.activeLayer
        selectedLayer = -1; selectedFeature = -1
        sketch.clear(); mode = null
        render(); refresh()
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(loaded.latitude, loaded.longitude), loaded.zoom))
    }

    private fun undo() {
        if (undoHistory.isEmpty()) { status.text = "Nothing to undo"; return }
        redoHistory.addLast(projectSnapshot())
        restoreProjectSnapshot(undoHistory.removeLast())
        status.text = "Undo completed"
    }

    private fun redo() {
        if (redoHistory.isEmpty()) { status.text = "Nothing to redo"; return }
        undoHistory.addLast(projectSnapshot())
        restoreProjectSnapshot(redoHistory.removeLast())
        status.text = "Redo completed"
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
            3 -> rasterToolbox()
            4 -> rasterToolbox()
            5 -> rasterToPolygonTool()
            6 -> vectorToRasterTool()
            7 -> saveKml(); 8 -> openData(); 9 -> reproject()
        }
    }

    private fun createLayer() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 4, 16, 4) }
        val name = EditText(this).apply { setText("New_Features"); hint = "Feature class name" }
        val type = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Point", "MultiPoint", "LineString", "MultiLineString", "Polygon", "MultiPolygon"))
            setSelection(when (pendingSketchType) {
                "Line" -> 2; "MultiLineString" -> 3; "Polygon" -> 4; "MultiPolygon" -> 5
                "MultiPoint" -> 1; else -> 0
            })
        }
        box.addView(name); box.addView(type)
        AlertDialog.Builder(this).setTitle("Create Feature Class").setView(box)
            .setPositiveButton("Create") { _, _ ->
                val geometryType = type.selectedItem.toString()
                layers.add(GisLayer(name = name.text.toString().ifBlank { "New_Features" }, geometryType = geometryType))
                active = layers.lastIndex; refresh()
                val pending = pendingSketchType
                val sketchMode = pending ?: when (geometryType) {
                    "Point" -> "Point"
                    "MultiPoint" -> "MultiPoint"
                    "LineString", "MultiLineString" -> "Line"
                    "Polygon", "MultiPolygon" -> "Polygon"
                    else -> null
                }
                pendingSketchType = null
                sketch.clear()
                mode = sketchMode
                status.text = when (sketchMode) {
                    "Point" -> "Created ${layers[active].name} • tap map to place a point"
                    "MultiPoint" -> "Created ${layers[active].name} • tap map to add points, then Edit > Finish Sketch"
                    "Line" -> "Created ${layers[active].name} • tap map to add line vertices, then Edit > Finish Sketch"
                    "Polygon" -> "Created ${layers[active].name} • tap map to add polygon vertices, then Edit > Finish Sketch"
                    else -> "Created ${layers[active].name} • choose a drawing tool"
                }
            }.setNegativeButton("Cancel") { _, _ -> pendingSketchType = null }.show()
    }

    private fun createFeatures() {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(6), dp(16), dp(4)) }
        val name = EditText(this).apply { setText("New_Features"); hint = "Feature class name"; setSingleLine(true) }
        val geometry = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Point", "MultiPoint", "LineString", "MultiLineString", "Polygon", "MultiPolygon"))
        }
        panel.addView(TextView(this).apply { text = "FEATURE CLASS NAME"; textSize = 10f; setTextColor(uiMuted) })
        panel.addView(name)
        panel.addView(TextView(this).apply { text = "GEOMETRY TYPE"; textSize = 10f; setTextColor(uiMuted); setPadding(0, dp(8), 0, 0) })
        panel.addView(geometry)
        AlertDialog.Builder(this).setTitle("Create Features")
            .setMessage("Create a new editable layer, then digitize directly on the map.")
            .setView(panel).setNegativeButton("Cancel", null)
            .setPositiveButton("Create and Digitize") { _, _ ->
                pushUndo()
                val type = geometry.selectedItem.toString()
                val sketchType = when (type) {
                    "Point" -> "Point"
                    "MultiPoint" -> "MultiPoint"
                    "LineString", "MultiLineString" -> "Line"
                    else -> "Polygon"
                }
                layers.add(GisLayer(name = name.text.toString().trim().ifBlank { "New_Features" }, geometryType = type))
                active = layers.lastIndex; selectedLayer = active; selectedFeature = -1
                sketch.clear(); mode = sketchType; refresh(); render()
                status.text = "Digitizing $type in ${layers[active].name} • tap map; Finish Sketch to save"
            }.show()
    }

    private fun beginSketch(type: String) {
        if (layers.isEmpty()) { pendingSketchType = type; createLayer(); return }
        val geometryType = layers[active].geometryType
        val expected = when (type) {
            "Point" -> listOf("Point")
            "MultiPoint" -> listOf("MultiPoint")
            "Line" -> listOf("LineString", "MultiLineString")
            "Polygon" -> listOf("Polygon", "MultiPolygon")
            else -> emptyList()
        }
        if (geometryType !in expected) {
            message("Active layer geometry is $geometryType. Choose a compatible layer or use Edit > Create Features.")
            return
        }
        mode = if (type == "Point" && geometryType == "MultiPoint") "MultiPoint" else type
        sketch.clear()
        lastSketchTapTime = 0L
        status.text = if (mode == "Point") "Tap map once to create a point" else "Tap to add vertices • double-tap to finish $type (or use Finish Sketch)"
    }

    private fun finishSketch(): Boolean {
        val drawingMode = mode
        val layer = layers.getOrNull(active)
        if (layer == null) {
            message("No active vector layer. Create or select a layer first.")
            return false
        }
        val vertices = sketch.toList()
        val outputType = when (drawingMode) {
            "MultiPoint" -> if (vertices.isNotEmpty()) "MultiPoint" else null
            "Line" -> if (vertices.size >= 2) layer.geometryType else null
            "Polygon" -> if (vertices.size >= 3) layer.geometryType else null
            else -> null
        }
        if (outputType == null) {
            status.text = when (drawingMode) {
                "MultiPoint" -> "Add at least one point before finishing"
                "Line" -> "A line needs at least two vertices"
                "Polygon" -> "A polygon needs at least three vertices"
                else -> "No active sketch to finish"
            }
            return false
        }
        if (outputType !in listOf("MultiPoint", "LineString", "MultiLineString", "Polygon", "MultiPolygon")) {
            status.text = "The active layer geometry is not compatible with this sketch"
            return false
        }
        pushUndo()
        sketch.clear()
        mode = null
        lastSketchTapTime = 0L
        renderSketchOverlay()
        addGeometry(vertices, outputType)
        if (drawingMode == "Polygon" && trainingDrawingActive && pendingTrainingClass != null) {
            mode = "Polygon"
            sketch.clear()
            status.text = "Sample saved • class: ${pendingTrainingClass} • draw the next polygon"
        } else {
            status.text = "Feature committed to ${layer.name} • ready to save"
        }
        return true
    }

    private fun beginEditingSession() {
        if (editSessionActive) return
        if (layers.isEmpty()) { message("Load or create a vector layer before starting an edit session."); return }
        editSessionSnapshot = projectSnapshot()
        editSessionActive = true
        undoHistory.clear(); redoHistory.clear()
        status.text = "Editing session started • select and edit multiple features"
        showRibbonTab("Edit")
    }

    private fun confirmCancelEditing() {
        if (!editSessionActive || editSessionSnapshot == null) return
        AlertDialog.Builder(this).setTitle("Cancel Editing?")
            .setMessage("All changes made since this edit session started will be discarded. Original datasets have not been changed.")
            .setNegativeButton("Continue Editing", null)
            .setPositiveButton("Cancel Editing") { _, _ -> cancelEditingSession() }.show()
    }

    private fun cancelEditingSession() {
        val snapshot = editSessionSnapshot ?: return
        restoreProjectSnapshot(snapshot)
        editSessionSnapshot = null
        editSessionActive = false
        undoHistory.clear(); redoHistory.clear()
        mode = null; sketch.clear()
        status.text = "Editing cancelled • all session changes discarded"
        showRibbonTab("Edit")
    }

    private fun stopEditing() {
        mode = null
        pendingVertexIndex = -1
        dragHandleIndex = -1
        dragStartPoint = null
        dragOriginalGeometry = null
        lastSketchTapTime = 0L
        renderSketchOverlay(); render()
        editSessionSnapshot = null
        editSessionActive = false
        undoHistory.clear(); redoHistory.clear()
        status.text = "Editing saved • source dataset updated"
        showRibbonTab("Edit")
    }

    private fun saveAndStopEditing() {
        if (!editSessionActive) { message("Start an edit session first."); return }
        if (sketch.isNotEmpty() && !finishSketch()) { status.text = "Finish or cancel the current sketch before saving."; return }
        val writable = layers.filter { it.sourceFormat == "Shapefile" || it.sourceFormat == "FileGDB" }
        if (writable.isEmpty()) {
            message("No source Shapefile or File Geodatabase is linked to the current layers. Use Export to create a dataset for new or unsupported layers.")
            return
        }
        val unsupported = layers.count { it.sourcePath.isNotBlank() && it.sourceFormat !in listOf("Shapefile", "FileGDB") }
        val newLayers = layers.count { it.sourcePath.isBlank() }
        val note = "This will overwrite the original source dataset(s), not just the aGIS project." +
            (if (newLayers + unsupported > 0) "\n\n$newLayers new/project-only and $unsupported unsupported layer(s) will not be written." else "") +
            "\n\nContinue?"
        AlertDialog.Builder(this).setTitle("Save and Stop Editing").setMessage(note)
            .setNegativeButton("Keep Editing", null)
            .setPositiveButton("Overwrite Original") { _, _ -> writeEditSessionToSources(writable) }.show()
    }

    private fun writeEditSessionToSources(sourceLayers: List<GisLayer>) {
        status.text = "Preparing source dataset updates…"
        showToolProgress("Writing original vector datasets")
        Thread {
            val result = runCatching {
                val shpGroups = sourceLayers.filter { it.sourceFormat == "Shapefile" }.groupBy { it.sourceUri }
                val gdbGroups = sourceLayers.filter { it.sourceFormat == "FileGDB" }.groupBy { it.sourceTreeUri + "|" + it.sourceRelativePath }
                val stagedShp = mutableListOf<Triple<Uri, File, File>>()
                val stagedGdb = mutableListOf<Triple<DocumentFile, File, File>>()
                shpGroups.forEach { (uriText, group) ->
                    require(uriText.isNotBlank()) { "Shapefile source URI missing; re-import the ZIP." }
                    group.forEach { layer ->
                        require(File(layer.sourcePath).isFile) { "Cached source Shapefile missing; re-import " + layer.name }
                        PythonEngine.overwriteVectorLayer(this, layer.sourcePath, layer.sourceLayerName, GeoJson.encode(layer))
                    }
                    val folder = group.first().sourceContainerPath
                    require(folder.isNotBlank() && File(folder).isDirectory) { "Extracted Shapefile source folder missing." }
                    val output = File(cacheDir, "shp_write_" + System.currentTimeMillis() + ".zip")
                    PythonEngine.zipVectorFolder(this, folder, output.absolutePath)
                    val backup = File(cacheDir, "shp_backup_" + System.currentTimeMillis() + ".zip")
                    val uri = Uri.parse(uriText)
                    contentResolver.openInputStream(uri)?.use { input -> backup.outputStream().use { input.copyTo(it) } }
                        ?: throw IllegalStateException("Could not back up the original Shapefile ZIP.")
                    stagedShp.add(Triple(uri, output, backup))
                }
                gdbGroups.forEach { (_, group) ->
                    val first = group.first()
                    require(first.sourceTreeUri.isNotBlank() && first.sourceRelativePath.isNotBlank()) { "Original FileGDB folder reference missing." }
                    val local = File(first.sourcePath)
                    require(local.isDirectory) { "Cached File Geodatabase missing; re-import it." }
                    val backupDir = File(cacheDir, "gdb_backup_" + System.currentTimeMillis()).apply { mkdirs() }
                    local.copyRecursively(File(backupDir, local.name), overwrite = true)
                    group.forEach { layer -> PythonEngine.overwriteVectorLayer(this, layer.sourcePath, layer.sourceLayerName, GeoJson.encode(layer)) }
                    val root = DocumentFile.fromTreeUri(this, Uri.parse(first.sourceTreeUri))
                        ?: throw IllegalStateException("Original FileGDB folder permission unavailable.")
                    val target = findDocumentPath(root, first.sourceRelativePath)
                        ?: throw IllegalStateException("Original .gdb folder could not be found.")
                    stagedGdb.add(Triple(target, local, File(backupDir, local.name)))
                }
                stagedShp.forEach { (uri, output, backup) ->
                    try { replaceDocument(uri, output) } catch (e: Exception) { runCatching { replaceDocument(uri, backup) }; throw e }
                }
                stagedGdb.forEach { (target, local, backup) ->
                    try { syncDirectoryToDocument(local, target) } catch (e: Exception) { runCatching { syncDirectoryToDocument(backup, target) }; throw e }
                }
                "Updated " + stagedShp.size + " Shapefile ZIP(s) and " + stagedGdb.size + " File Geodatabase(s)."
            }
            runOnUiThread {
                hideToolProgress()
                result.onSuccess { stopEditing(); status.text = it; message(it + "\n\nEditing session closed.") }
                    .onFailure {
                        status.text = "Source update failed • editing session remains active"
                        message("Could not complete source update. Editing remains active. Reload the source if the storage provider reported a partial write.\n\n" + it.message)
                    }
            }
        }.start()
    }

    private fun replaceDocument(uri: Uri, source: File) {
        val output = contentResolver.openOutputStream(uri, "wt")
            ?: throw IllegalStateException("Original Shapefile ZIP is not writable.")
        output.use { target -> source.inputStream().use { it.copyTo(target) }; target.flush() }
    }

    private fun findDocumentPath(root: DocumentFile, relativePath: String): DocumentFile? {
        var current: DocumentFile = root
        relativePath.split('/').filter { it.isNotBlank() }.forEach { part ->
            current = current.findFile(part) ?: current.listFiles().firstOrNull {
                (it.name ?: "").replace(Regex("[^A-Za-z0-9._-]"), "_") == part
            } ?: return null
        }
        return current
    }

    private fun syncDirectoryToDocument(source: File, target: DocumentFile) {
        require(source.isDirectory && target.isDirectory) { "FileGDB source or destination folder unavailable." }
        source.listFiles()?.forEach { file ->
            val existing = target.findFile(file.name)
            if (file.isDirectory) {
                val child = existing ?: target.createDirectory(file.name)
                    ?: throw IllegalStateException("Could not create FileGDB folder " + file.name)
                syncDirectoryToDocument(file, child)
            } else {
                val document = existing ?: target.createFile("application/octet-stream", file.name)
                    ?: throw IllegalStateException("Could not create FileGDB file " + file.name)
                val output = contentResolver.openOutputStream(document.uri, "wt")
                    ?: throw IllegalStateException("Could not write FileGDB file " + file.name)
                output.use { stream -> file.inputStream().use { it.copyTo(stream) }; stream.flush() }
            }
        }
    }

    private fun cancelSketch() {
        sketch.clear()
        mode = null
        renderSketchOverlay()
        status.text = if (editSessionActive) "Sketch cancelled • edit session remains active" else "Sketch cancelled"
    }


    private fun handleMapDrawingTouch(event: MotionEvent): Boolean {
        val drawingMode = mode ?: return false
        if (drawingMode != "Point" && drawingMode != "MultiPoint" && drawingMode != "Line" && drawingMode != "Polygon") return false
        val projection = map?.projection ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> return true
            MotionEvent.ACTION_UP -> {
                val point = projection.fromScreenLocation(PointF(event.x, event.y))
                coordinateReadout.text = String.format(Locale.US, "%.6f, %.6f", point.latitude, point.longitude)
                if (drawingMode == "Line" || drawingMode == "Polygon") {
                    val elapsed = event.eventTime - lastSketchTapTime
                    val distance = kotlin.math.hypot((event.x - lastSketchTapX).toDouble(), (event.y - lastSketchTapY).toDouble())
                    if (lastSketchTapTime > 0L && elapsed in 1..350 && distance <= dp(42)) {
                        lastSketchTapTime = 0L
                        if (finishSketch()) return true
                    }
                    lastSketchTapTime = event.eventTime
                    lastSketchTapX = event.x
                    lastSketchTapY = event.y
                }
                when (drawingMode) {
                    "Point" -> {
                        if (active !in layers.indices) {
                            status.text = "No active feature layer. Use Edit > Create Layer first."
                            mode = null
                        } else {
                            val layerType = layers[active].geometryType
                            if (layerType !in listOf("Point", "MultiPoint")) {
                                message("The active layer is $layerType. Create or select a Point layer first.")
                                mode = null
                            } else {
                                pushUndo()
                                addGeometry(listOf(point), if (layerType == "MultiPoint") "MultiPoint" else "Point")
                                mode = null
                                status.text = "Point feature created"
                            }
                        }
                    }
                    "MultiPoint", "Line", "Polygon" -> {
                        sketch.add(point)
                        renderSketchOverlay()
                        status.text = "$drawingMode digitizing • ${sketch.size} vertices • tap Finish Sketch to save"
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }

    private fun renderSketchOverlay() {
        val style = map?.style ?: return
        runCatching { style.removeLayer("agis_sketch_points") }
        runCatching { style.removeLayer("agis_sketch_line") }
        runCatching { style.removeLayer("agis_sketch_fill") }
        runCatching { style.removeSource("agis_sketch_source") }
        if (sketch.isEmpty()) return
        val features = org.json.JSONArray()
        fun addFeature(type: String, coordinates: org.json.JSONArray) {
            features.put(JSONObject().put("type", "Feature")
                .put("geometry", JSONObject().put("type", type).put("coordinates", coordinates))
                .put("properties", JSONObject()))
        }
        val points = org.json.JSONArray()
        sketch.forEach { p ->
            points.put(JSONObject().put("type", "Feature")
                .put("geometry", JSONObject().put("type", "Point")
                    .put("coordinates", org.json.JSONArray().put(p.longitude).put(p.latitude)))
                .put("properties", JSONObject()))
        }
        val lineCoords = org.json.JSONArray()
        sketch.forEach { p -> lineCoords.put(org.json.JSONArray().put(p.longitude).put(p.latitude)) }
        if (sketch.size >= 2) addFeature("LineString", lineCoords)
        if (mode == "Polygon" && sketch.size >= 3) {
            val ring = org.json.JSONArray()
            sketch.forEach { p -> ring.put(org.json.JSONArray().put(p.longitude).put(p.latitude)) }
            ring.put(org.json.JSONArray().put(sketch.first().longitude).put(sketch.first().latitude))
            addFeature("Polygon", org.json.JSONArray().put(ring))
        }
        for (i in 0 until points.length()) features.put(points.getJSONObject(i))
        val collection = JSONObject().put("type", "FeatureCollection").put("features", features).toString()
        style.addSource(GeoJsonSource("agis_sketch_source", collection))
        if (mode == "Polygon" && sketch.size >= 3) {
            style.addLayer(FillLayer("agis_sketch_fill", "agis_sketch_source").withProperties(
                PropertyFactory.fillColor("#42A5F5"), PropertyFactory.fillOpacity(0.22f)))
        }
        if (sketch.size >= 2) {
            style.addLayer(LineLayer("agis_sketch_line", "agis_sketch_source").withProperties(
                PropertyFactory.lineColor("#FFB020"), PropertyFactory.lineWidth(3.5f)))
        }
        style.addLayer(CircleLayer("agis_sketch_points", "agis_sketch_source").withProperties(
            PropertyFactory.circleColor("#FFFFFF"), PropertyFactory.circleStrokeColor("#E58B19"),
            PropertyFactory.circleStrokeWidth(2f), PropertyFactory.circleRadius(5f)))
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
            "MultiLineString" -> factory.createMultiLineString(arrayOf(factory.createLineString(coordinates)))
            "MultiPolygon" -> {
                val closed = if (coordinates.first().equals2D(coordinates.last())) coordinates else coordinates + coordinates.first()
                factory.createMultiPolygon(arrayOf(factory.createPolygon(factory.createLinearRing(closed))))
            }
            else -> return
        }
        val attributes = linkedMapOf("id" to (layers[active].features.size + 1).toString())
        pendingTrainingClass?.let { attributes["class_name"] = it }
        layers[active].features.add(GisFeature(geometry = geometry, attributes = attributes))
        if (pendingTrainingClass != null) {
            status.text = if (trainingDrawingActive) "Training polygon added • class: ${pendingTrainingClass} • draw the next polygon or Stop Drawing"
                else "Training polygon added • class: ${pendingTrainingClass}"
            if (!trainingDrawingActive) pendingTrainingClass = null
        }
        render(); refresh()
    }

    private fun openData() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/geo+json", "application/json", "application/vnd.google-earth.kml+xml", "application/geopackage+sqlite3", "image/tiff", "application/zip", "application/octet-stream"))
        }, openCode)
    }

    private fun openGdbFolder() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), gdbCode)
    }

    private fun openProject() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "application/json"))
        }, projectOpenCode)
    }

    private fun saveProject() {
        // Never serialize a transient sketch overlay: commit it to the vector layer first.
        if (sketch.isNotEmpty() && !finishSketch()) {
            status.text = "Cannot save yet: finish the current line/polygon with a double tap or Finish Sketch."
            return
        }
        pendingDocument = projectSnapshot()
        val uri = currentProjectUri
        if (uri != null) {
            try {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(pendingDocument!!.toByteArray()) }
                status.text = "Edits saved to project • ${displayName(uri)}"
                if (pendingStopEditingAfterSave) {
                    pendingStopEditingAfterSave = false
                    stopEditing()
                }
            } catch (e: Exception) {
                pendingStopEditingAfterSave = false
                message("Could not save project. Use Save As to choose another location.\\n\\n${e.message}")
            }
        } else saveProjectAs()
    }

    private fun saveProjectAs() {
        pendingDocument = projectSnapshot()
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            // Android document providers reliably create JSON documents with this MIME type.
            // Keep the requested native filename; JSON is only the internal serialization.
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "aGIS_Project.agis")
        }, projectSaveCode)
    }

    private fun saveGeoJson() {
        if (layers.isEmpty()) { message("No vector layer to export"); return }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/geo+json"; putExtra(Intent.EXTRA_TITLE, "${layers[active].name}.geojson")
        }, saveCode)
    }

    private fun exportFeatures() {
        if (layers.isEmpty()) { message("Create or load a vector layer first"); return }
        if (layers[active].features.isEmpty()) { message("The active layer has no features to export"); return }
        menu("Export ${layers[active].name}", listOf("Shapefile (.zip)", "File Geodatabase (.gdb as ZIP)", "GeoJSON")) { choice ->
            when (choice) {
                0 -> exportVectorAs("Shapefile")
                1 -> exportVectorAs("FileGDB")
                2 -> saveGeoJson()
            }
        }
    }

    private fun exportVectorAs(format: String) {
        if (layers.isEmpty()) { message("Create or load a vector layer first"); return }
        val layer = layers[active]
        if (layer.features.isEmpty()) { message("The active layer has no features to export"); return }
        val featureCount = layer.features.size
        status.text = "Preparing $format export • $featureCount features…"
        showToolProgress("Exporting $featureCount features")
        Thread {
            val result = runCatching {
                val outDir = File(cacheDir, "vector_export_${System.currentTimeMillis()}").apply { mkdirs() }
                val path = PythonEngine.exportVector(this, GeoJson.encode(layer), layer.name, outDir.absolutePath, format)
                File(path).also { check(it.exists() && it.length() > 0L) { "$format export produced no output file" } }
            }
            runOnUiThread {
                result.onSuccess { file ->
                    pendingExportFile = file
                    val suffix = if (format == "Shapefile") "_shapefile.zip" else "_FileGDB.zip"
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, layer.name + suffix)
                    }, exportCode)
                    status.text = "$format export ready • choose where to save"
                }.onFailure {
                    hideToolProgress()
                    status.text = "$format export failed"
                    message("Could not export ${layer.name}.\\n\\n${it.message}")
                }
            }
        }.start()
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
        if (resultCode != RESULT_OK || data == null) {
            if (requestCode == projectSaveCode && pendingStopEditingAfterSave) {
                pendingStopEditingAfterSave = false
                status.text = "Save cancelled • editing remains active"
            }
            return
        }
        if (requestCode == openCode && data.clipData != null && data.clipData!!.itemCount > 0) {
            val selectedUris = (0 until data.clipData!!.itemCount).map { data.clipData!!.getItemAt(it).uri }
            selectedUris.forEach { selectedUri ->
                runCatching {
                    val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    contentResolver.takePersistableUriPermission(selectedUri, flags)
                }
                importDataUri(selectedUri)
            }
            return
        }
        val uri = data.data ?: return
        try {
            when (requestCode) {
                projectSaveCode -> {
                    val output = contentResolver.openOutputStream(uri, "wt")
                        ?: throw IllegalStateException("The selected location did not provide a writable file")
                    output.use {
                        it.write((pendingDocument ?: "{}").toByteArray(Charsets.UTF_8))
                        it.flush()
                    }
                    runCatching {
                        val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        contentResolver.takePersistableUriPermission(uri, flags)
                    }
                    currentProjectUri = uri
                    status.text = "Edits saved to project • ${displayName(uri)}"
                    if (pendingStopEditingAfterSave) {
                        pendingStopEditingAfterSave = false
                        stopEditing()
                    }
                }
                projectOpenCode -> {
                    runCatching {
                        val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        contentResolver.takePersistableUriPermission(uri, flags)
                    }
                    val input = contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Could not read the selected project file")
                    val loaded = input.bufferedReader(Charsets.UTF_8).use { GisProject.decode(it.readText()) }
                    layers.clear(); layers.addAll(loaded.layers); active = loaded.activeLayer.coerceIn(0, (layers.size - 1).coerceAtLeast(0))
                    rasters.clear(); rasters.addAll(loaded.rasters); layerOrder.clear(); layerOrder.addAll(loaded.layerOrder); syncLayerOrder(); currentProjectUri = uri
                    undoHistory.clear(); redoHistory.clear()
                    render(); refresh()
                    map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(loaded.latitude, loaded.longitude), loaded.zoom))
                    status.text = "Project opened • ${layers.size} vector and ${rasters.size} raster layers"
                }
                saveCode -> { contentResolver.openOutputStream(uri)!!.use { it.write(GeoJson.encode(layers[active]).toByteArray()) }; status.text = "GeoJSON exported" }
                webMapSaveCode -> { val source = pendingWebMapFile ?: error("Web map HTML output is missing"); contentResolver.openOutputStream(uri)!!.use { output -> source.inputStream().use { it.copyTo(output) } }; status.text = "Web map HTML exported: ${displayName(uri)}"; pendingWebMapFile = null }
                exportCode -> { val source = pendingExportFile ?: error("Export output is missing"); contentResolver.openOutputStream(uri)!!.use { output -> source.inputStream().use { it.copyTo(output) } }; status.text = "Export saved: ${displayName(uri)}"; pendingExportFile = null }
                rasterSaveCode -> { val source = pendingRasterOutput ?: error("Raster output is missing"); contentResolver.openOutputStream(uri)!!.use { output -> source.inputStream().use { it.copyTo(output) } }; status.text = "Raster output saved: ${displayName(uri)}"; pendingRasterOutput = null }
                signatureSaveCode -> { contentResolver.openOutputStream(uri)!!.use { it.write((pendingSignatureText ?: "{}").toByteArray(Charsets.UTF_8)) }; pendingSignatureText = null; status.text = "Training signature JSON exported: ${displayName(uri)}" }
                kmlCode -> { contentResolver.openOutputStream(uri)!!.use { it.write((pendingDocument ?: "").toByteArray()) }; status.text = "KML exported" }
                offlineBasemapCode -> {
                    val name = displayName(uri)
                    val local = copyUriToCache(uri, name)
                    val style = OfflineBasemapServer.load(this, local)
                    currentBasemap = "Offline MBTiles"
                    map?.setStyle(Style.Builder().fromJson(style)) { render() }
                    status.text = "Offline basemap loaded • $name"
                }
                advancedFileCode -> {
                    val tool = pendingAdvancedFileTool
                    pendingAdvancedFileTool = ""
                    runAdvancedFileTool(uri, tool)
                }
                openCode -> {
                    runCatching {
                        val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        contentResolver.takePersistableUriPermission(uri, flags)
                    }
                    importDataUri(uri)
                }
                gdbCode -> {
                    runCatching {
                        val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        contentResolver.takePersistableUriPermission(uri, flags)
                    }
                    importGdbTree(uri)
                }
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
                            else importOgrDataset(shape.absolutePath, shape.nameWithoutExtension,
                                sourceFormat = "Shapefile", sourceUri = uri, sourceContainerPath = directory.absolutePath)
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

    private fun importOgrDataset(path: String, display: String, sourceFormat: String = "",
                                  sourceUri: Uri? = null, sourceContainerPath: String = "") {
        if (!GdalEngine.available) { message("OGR vector import needs the native GDAL engine.\n\n${GdalEngine.status()}"); return }
        val names = GdalEngine.vectorLayers(path)
        if (names.isEmpty()) { message("GDAL did not find a readable vector layer in $display. Confirm the format and required files."); return }
        fun readLayer(layerName: String) {
            status.text = "Reading vector layer $layerName…"
            Thread {
                try {
                    val imported = GeoJson.parse(GdalEngine.readVector(path, layerName), layerName)
                    imported.crs = "EPSG:4326"
                    imported.sourceFormat = sourceFormat
                    imported.sourcePath = path
                    imported.sourceUri = sourceUri?.toString() ?: ""
                    imported.sourceLayerName = layerName
                    imported.sourceContainerPath = sourceContainerPath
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
        zoomToImportedLayer(layer)
        status.text = "Added vector layer ${layer.name} • ${layer.features.size} features"
    }



    private fun openOpenTopographyDialog() {
        val prefs = getSharedPreferences("opentopography", MODE_PRIVATE)
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(4)) }
        fun field(hintText: String, value: String = "", numeric: Boolean = false): EditText {
            val e = EditText(this).apply {
                hint = hintText; setSingleLine(true); textSize = 14f
                setText(value); setTextColor(uiText); setHintTextColor(uiMuted)
                setPadding(dp(9), dp(7), dp(9), dp(7))
                setBackgroundColor(uiPanel2)
                if (numeric) inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            }
            panel.addView(e, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(7) })
            return e
        }
        fun label(value: String) {
            panel.addView(TextView(this).apply {
                text = value; textSize = 12f; setTextColor(uiMuted); setPadding(0, dp(8), 0, dp(4))
            })
        }
        label("OpenTopography API key")
        val key = field("Enter API key", prefs.getString("api_key", "") ?: "")
        key.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        label("DEM product")
        val products = listOf("COP30", "SRTMGL1", "SRTMGL3", "AW3D30 (ALOS 30m)")
        val product = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, products)
            setSelection(prefs.getInt("product_index", 0).coerceIn(products.indices))
        }
        panel.addView(product, LinearLayout.LayoutParams(-1, dp(46)))
        label("Area of interest · WGS84 decimal degrees")
        val south = field("South latitude", "", true)
        val north = field("North latitude", "", true)
        val west = field("West longitude", "", true)
        val east = field("East longitude", "", true)
        fun useCurrentMapExtent(showMessage: Boolean = true) {
            val currentMap = map
            if (currentMap == null) {
                if (showMessage) message("Map is not ready yet. Please try again.")
                return
            }
            try {
                val region = currentMap.projection.visibleRegion
                val corners = listOf(region.farLeft, region.farRight, region.nearLeft, region.nearRight)
                    .filterNotNull()
                require(corners.size == 4) { "The map has not finished calculating its visible extent. Please try again." }
                val southValue = corners.minOf { it.latitude }
                val northValue = corners.maxOf { it.latitude }
                val westValue = corners.minOf { it.longitude }
                val eastValue = corners.maxOf { it.longitude }
                require(northValue > southValue && eastValue > westValue) {
                    "The current map view crosses the 180° meridian. Zoom or pan to a non-wrapping extent."
                }
                south.setText(String.format(Locale.US, "%.6f", southValue))
                north.setText(String.format(Locale.US, "%.6f", northValue))
                west.setText(String.format(Locale.US, "%.6f", westValue))
                east.setText(String.format(Locale.US, "%.6f", eastValue))
                if (showMessage) status.text = "AOI updated from current map extent"
            } catch (e: Exception) {
                if (showMessage) message("Could not read the current map extent: ${e.message}")
            }
        }
        val extentButton = Button(this).apply {
            text = "Use Current Map Extent"
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(uiBlue)
            setOnClickListener { useCurrentMapExtent(true) }
        }
        panel.addView(extentButton, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(5) })
        useCurrentMapExtent(false)
        val grid = GridLayout(this).apply { columnCount = 2 }
        listOf(south, north, west, east).forEach { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            grid.addView(view, GridLayout.LayoutParams().apply {
                width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(2), dp(2), dp(5), dp(2))
            })
        }
        panel.addView(grid)
        label("Output filename")
        val filename = field("dem_download", "dem_download")
        val dialog = AlertDialog.Builder(this).setTitle("Download DEM · OpenTopography")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val api = key.text.toString().trim()
                val bounds = try {
                    val s = south.text.toString().trim().toDouble()
                    val n = north.text.toString().trim().toDouble()
                    val w = west.text.toString().trim().toDouble()
                    val e = east.text.toString().trim().toDouble()
                    require(api.isNotBlank()) { "An OpenTopography API key is required." }
                    require(s >= -90 && n <= 90 && s < n) { "Latitude bounds are invalid." }
                    require(w >= -180 && e <= 180 && w < e) { "Longitude bounds are invalid." }
                    require((n - s) * (e - w) <= 25.0) { "Area is too large for one request. Reduce the bounding box." }
                    doubleArrayOf(s, n, w, e)
                } catch (e: Exception) {
                    message(e.message ?: "Check the API key and bounding coordinates."); return@setOnClickListener
                }
                val safeName = filename.text.toString().trim().ifBlank { "dem_download" }
                    .replace(Regex("[^A-Za-z0-9_-]"), "_")
                val productName = listOf("COP30", "SRTMGL1", "SRTMGL3", "AW3D30")[product.selectedItemPosition]
                prefs.edit().putString("api_key", api).putInt("product_index", product.selectedItemPosition).apply()
                dialog.dismiss()
                downloadOpenTopographyDem(api, productName, bounds, safeName)
            }
        }
        dialog.show()
    }

    private fun downloadOpenTopographyDem(apiKey: String, product: String, bounds: DoubleArray, name: String) {
        showToolProgress("Connecting to OpenTopography…")
        status.text = "Downloading $product DEM from OpenTopography…"
        Thread {
            try {
                fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())
                val params = listOf(
                    "demtype" to product, "south" to bounds[0].toString(),
                    "north" to bounds[1].toString(), "west" to bounds[2].toString(),
                    "east" to bounds[3].toString(), "outputFormat" to "GTiff", "API_Key" to apiKey
                ).joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
                val connection = (URL("https://portal.opentopography.org/API/globaldem?$params").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30000; readTimeout = 180000; requestMethod = "GET"
                    setRequestProperty("User-Agent", "aGIS-Mobile/1.0")
                }
                val code = connection.responseCode
                if (code !in 200..299) {
                    val detail = (connection.errorStream ?: connection.inputStream).bufferedReader().use { it.readText().take(900) }
                    throw IllegalStateException("OpenTopography HTTP $code: $detail")
                }
                val dir = File(getExternalFilesDir(null), "DEM").apply { mkdirs() }
                val output = File(dir, "$name.tif")
                connection.inputStream.use { input -> output.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024); var total = 0L
                    while (true) {
                        val count = input.read(buffer); if (count < 0) break
                        total += count
                        if (total > 1024L * 1024L * 1024L) throw IllegalStateException("Download exceeded 1 GB safety limit.")
                        out.write(buffer, 0, count)
                    }
                } }
                connection.disconnect()
                val sig = ByteArray(4)
                val count = output.inputStream().use { it.read(sig) }
                val valid = count == 4 && (
                    (sig[0] == 0x49.toByte() && sig[1] == 0x49.toByte() && sig[2] == 0x2a.toByte() && sig[3] == 0x00.toByte()) ||
                    (sig[0] == 0x4d.toByte() && sig[1] == 0x4d.toByte() && sig[2] == 0x00.toByte() && sig[3] == 0x2a.toByte()))
                if (output.length() < 1024 || !valid) {
                    output.delete()
                    throw IllegalStateException("Response is not a valid GeoTIFF. Check API key, DEM product and AOI.")
                }
                runOnUiThread {
                    hideToolProgress()
                    status.text = "DEM downloaded • ${output.name} • importing raster…"
                    importRaster(output, "OpenTopography $product")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    hideToolProgress()
                    status.text = "OpenTopography download failed"
                    message("DEM download failed:\n\n${e.message}")
                }
            }
        }.start()
    }


    private fun openSatelliteImageryDialog() {
        if (mode == "ImageryAOI") {
            if (sketch.size < 3) { message("Draw at least three polygon vertices first."); return }
            pendingImageryPolygon = sketch.toList()
            sketch.clear(); mode = null; renderSketchOverlay()
            status.text = "Polygon AOI captured"
        }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14),dp(6),dp(14),dp(4)) }
        fun label(t:String) { panel.addView(TextView(this).apply { text=t; textSize=11f; setTextColor(uiMuted); setPadding(0,dp(7),0,dp(3)) }) }
        fun field(h:String,v:String,n:Boolean=false):EditText {
            val e=EditText(this).apply { hint=h; setText(v); setSingleLine(true); textSize=13f; setTextColor(uiText); setHintTextColor(uiMuted); setPadding(dp(8),dp(5),dp(8),dp(5)); setBackgroundColor(uiPanel2) }
            if(n) e.inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            panel.addView(e,LinearLayout.LayoutParams(-1,dp(42))); return e
        }
        label("SATELLITE")
        val sat=Spinner(this)
        val satNames=listOf("Sentinel-2 L2A","Landsat 7 C2 L1","Landsat 7 C2 L2","Landsat 9 C2 L1","Landsat 9 C2 L2")
        sat.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,satNames)
        panel.addView(sat,LinearLayout.LayoutParams(-1,dp(42)))
        label("FROM DATE (YYYY-MM-DD)"); val from=field("2020-01-01","2020-01-01")
        label("TO DATE (YYYY-MM-DD)"); val to=field("YYYY-MM-DD",java.text.SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date()))
        label("MAX CLOUD COVER (%)"); val cloud=field("0–100","20",true)
        label("AOI")
        val aoi=Spinner(this)
        aoi.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("Current map extent","Draw polygon on map"))
        panel.addView(aoi,LinearLayout.LayoutParams(-1,dp(42)))
        if (pendingImageryPolygon != null) aoi.setSelection(1)
        panel.addView(TextView(this).apply { text="Search uses the AOI to find intersecting scenes. Downloads are original full scene tiles."; textSize=10f; setTextColor(uiMuted); setPadding(0,dp(6),0,dp(4)) })
        val d=AlertDialog.Builder(this).setTitle("Satellite Imagery Downloader").setView(ScrollView(this).apply { addView(panel) }).setNegativeButton("Cancel",null).setPositiveButton("Search scenes",null).create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val a=from.text.toString().trim(); val b=to.text.toString().trim(); val c=cloud.text.toString().toDoubleOrNull()
                if(!Regex("\\d{4}-\\d{2}-\\d{2}").matches(a) || !Regex("\\d{4}-\\d{2}-\\d{2}").matches(b) || a>b) { message("Enter valid From/To dates in YYYY-MM-DD format."); return@setOnClickListener }
                if(c==null || c !in 0.0..100.0) { message("Cloud cover must be 0–100%."); return@setOnClickListener }
                if(aoi.selectedItemPosition==1 && pendingImageryPolygon==null) {
                    d.dismiss(); sketch.clear(); mode="ImageryAOI"; renderSketchOverlay()
                    status.text="Draw AOI polygon; tap Data > Download Imagery again to finish"
                    return@setOnClickListener
                }
                val geom=try { if(aoi.selectedItemPosition==1) polygonGeoJson(pendingImageryPolygon!!) else currentMapExtentGeoJson() } catch(e:Exception) { message(e.message ?: "AOI error"); return@setOnClickListener }
                d.dismiss(); searchSatelliteScenes(sat.selectedItemPosition,a,b,c,geom)
            }
        }
        d.show()
    }

    private fun polygonGeoJson(points:List<LatLng>):org.json.JSONObject {
        require(points.size>=3) { "A polygon needs at least three vertices." }
        // Remove adjacent duplicate taps and a duplicated closing point before building GeoJSON.
        val clean=mutableListOf<LatLng>()
        points.forEach { p ->
            val previous=clean.lastOrNull()
            if(previous==null || kotlin.math.abs(previous.latitude-p.latitude)>1e-9 ||
                kotlin.math.abs(previous.longitude-p.longitude)>1e-9) clean.add(p)
        }
        if(clean.size>1 && kotlin.math.abs(clean.first().latitude-clean.last().latitude)<=1e-9 &&
            kotlin.math.abs(clean.first().longitude-clean.last().longitude)<=1e-9) clean.removeAt(clean.lastIndex)
        require(clean.distinctBy { String.format(Locale.US,"%.8f,%.8f",it.longitude,it.latitude) }.size>=3) {
            "AOI needs at least three distinct vertices. Remove repeated points and draw the polygon again."
        }
        // Check polygon topology with JTS so self-crossing/zero-area rings never reach the STAC API.
        val coords=clean.map { Coordinate(it.longitude,it.latitude) }.toMutableList()
        coords.add(coords.first().copy())
        val factory=GeometryFactory()
        val polygon=factory.createPolygon(factory.createLinearRing(coords.toTypedArray()))
        val validity=org.locationtech.jts.operation.valid.IsValidOp(polygon)
        require(validity.isValid && polygon.area>1e-12) {
            "Invalid AOI polygon: ${validity.validationError?.message ?: "polygon has zero area"}. Draw a simple polygon without crossing or overlapping edges."
        }
        // GeoJSON right-hand rule: counter-clockwise exterior ring.
        val signedArea=(0 until coords.size-1).sumOf { i ->
            coords[i].x*coords[i+1].y-coords[i+1].x*coords[i].y
        }
        val ordered=if(signedArea<0) clean.reversed() else clean
        val ring=org.json.JSONArray()
        ordered.forEach { ring.put(org.json.JSONArray().put(it.longitude).put(it.latitude)) }
        val first=ordered.first()
        ring.put(org.json.JSONArray().put(first.longitude).put(first.latitude))
        return org.json.JSONObject().put("type","Polygon").put("coordinates",org.json.JSONArray().put(ring))
    }

    private fun currentMapExtentGeoJson():org.json.JSONObject {
        val r=map?.projection?.visibleRegion ?: error("Map is not ready.")
        val p=listOf(r.farLeft,r.nearLeft,r.nearRight,r.farRight).filterNotNull()
        require(p.size==4) { "Could not read map extent corners." }
        return polygonGeoJson(p)
    }

    private fun searchSatelliteScenes(si:Int, from:String, to:String, maxCloud:Double, geom:org.json.JSONObject) {
        showToolProgress("Searching satellite catalogue…")
        Thread {
            try {
                val isSentinel=si==0
                val isL1=si==1 || si==3
                val platform=if(si==1 || si==2) "landsat-7" else "landsat-9"
                val collection=if(isSentinel) "sentinel-2-l2a" else if(isL1) "landsat-c2-l1" else "landsat-c2-l2"
                val q=org.json.JSONObject().put("eo:cloud_cover",org.json.JSONObject().put("lte",maxCloud))
                if(!isSentinel) q.put("platform",org.json.JSONObject().put("eq",platform))
                val body=org.json.JSONObject().put("collections",org.json.JSONArray().put(collection)).put("intersects",geom)
                    .put("datetime",from+"T00:00:00Z/"+to+"T23:59:59Z").put("query",q).put("limit",40)
                val api=if(isL1) "https://planetarycomputer.microsoft.com/api/stac/v1/search" else "https://earth-search.aws.element84.com/v1/search"
                val c=URL(api).openConnection() as HttpURLConnection
                c.requestMethod="POST"; c.connectTimeout=30000; c.readTimeout=60000; c.doOutput=true
                c.setRequestProperty("Content-Type","application/json"); c.setRequestProperty("Accept","application/geo+json")
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code=c.responseCode; val raw=(if(code in 200..299)c.inputStream else c.errorStream).bufferedReader().use { it.readText() }; c.disconnect()
                if(code !in 200..299) error("STAC HTTP "+code+": "+raw.take(600))
                val fs=org.json.JSONObject(raw).optJSONArray("features") ?: org.json.JSONArray()
                val scenes=(0 until fs.length()).map { fs.getJSONObject(it) }
                runOnUiThread {
                    hideToolProgress()
                    if(scenes.isEmpty()) { message("No scenes found. Widen the date range or increase cloud cover."); return@runOnUiThread }
                    chooseSatelliteScene(scenes,si,geom)
                }
            } catch(e:Exception) { runOnUiThread { hideToolProgress(); message("Satellite search failed:\n"+e.message) } }
        }.start()
    }

    private fun chooseSatelliteScene(scenes:List<org.json.JSONObject>, si:Int, aoi:org.json.JSONObject) {
        val scroll=ScrollView(this)
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(10),dp(6),dp(10),dp(8)) }
        scroll.addView(list)
        val dialog=AlertDialog.Builder(this).setTitle("Found "+scenes.size+" scenes • preview and choose")
            .setView(scroll).setNegativeButton("Close",null).create()
        scenes.forEach { scene ->
            val props=scene.optJSONObject("properties") ?: org.json.JSONObject()
            val assets=scene.optJSONObject("assets") ?: org.json.JSONObject()
            val previewKeys=listOf("thumbnail","rendered_preview","visual","overview")
            var previewUrl:String?=null
            for(k in previewKeys) {
                val href=assets.optJSONObject(k)?.optString("href","")
                if(!href.isNullOrBlank() && href.startsWith("https://")) { previewUrl=href; break }
            }
            val row=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
                setPadding(dp(6),dp(6),dp(6),dp(6)); background=rounded(uiPanel2,dp(7)); isClickable=true
            }
            val image=ImageView(this).apply {
                setBackgroundColor(0xff344656.toInt()); scaleType=ImageView.ScaleType.CENTER_CROP
            }
            row.addView(image,LinearLayout.LayoutParams(dp(112),dp(78)).apply { rightMargin=dp(9) })
            val info=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
            val date=props.optString("datetime").take(10)
            val cloud=props.optDouble("eo:cloud_cover",Double.NaN)
            val cloudText=if(cloud.isNaN()) "Cloud n/a" else String.format(Locale.US,"%.1f%% cloud",cloud)
            info.addView(TextView(this).apply { text=scene.optString("id"); textSize=11f; setTextColor(uiText); setTypeface(null,1); maxLines=2 })
            info.addView(TextView(this).apply { text="$date  •  $cloudText"; textSize=10f; setTextColor(uiMuted); setPadding(0,dp(4),0,0) })
            info.addView(TextView(this).apply { text=props.optString("platform").uppercase(Locale.ROOT)+"  •  Tap to select"; textSize=9f; setTextColor(0xff83b9df.toInt()); setPadding(0,dp(3),0,0) })
            row.addView(info,LinearLayout.LayoutParams(0,-2,1f))
            row.setOnClickListener { dialog.dismiss(); chooseSatelliteBands(scene,si,aoi) }
            list.addView(row,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(6) })
            val thumbnailUrl=previewUrl
            if(thumbnailUrl!=null) Thread {
                val bitmap=runCatching {
                    val conn=URL(resolveSatelliteAssetUrl(thumbnailUrl)).openConnection() as HttpURLConnection
                    conn.connectTimeout=15000; conn.readTimeout=30000
                    conn.inputStream.use { BitmapFactory.decodeStream(it) }.also { conn.disconnect() }
                }.getOrNull()
                if(bitmap!=null) runOnUiThread { if(!isFinishing) image.setImageBitmap(bitmap) }
            }.start()
        }
        dialog.show()
    }

    private fun chooseSatelliteBands(scene:org.json.JSONObject, si:Int, aoi:org.json.JSONObject) {
        val bands=if(si==0) listOf("coastal","blue","green","red","rededge1","rededge2","rededge3","nir","nir08","nir09","swir16","swir22","scl")
            else listOf("coastal","blue","green","red","nir08","swir16","swir22","lwir11","qa_pixel","qa_radsat")
        val checked=BooleanArray(bands.size) { bands[it] in listOf("red","green","blue","nir","swir16") }
        AlertDialog.Builder(this).setTitle("Select bands").setMultiChoiceItems(bands.toTypedArray(),checked) { _,i,v -> checked[i]=v }
            .setNegativeButton("Cancel",null).setPositiveButton("Download") { _,_ ->
                val selected=bands.indices.filter { checked[it] }.map { bands[it] }
                if(selected.isEmpty()) { message("Select at least one band."); return@setPositiveButton }
                // Bands are downloaded and clipped sequentially; do not impose an arbitrary six-band cap.
                downloadSatelliteScene(scene,selected,aoi)
            }.show()
    }

    private fun resolveSatelliteAssetUrl(href:String):String {
        if(!href.contains(".blob.core.windows.net",true)) return href
        val endpoint="https://planetarycomputer.microsoft.com/api/sas/v1/sign?href="+URLEncoder.encode(href,"UTF-8")
        val connection=URL(endpoint).openConnection() as HttpURLConnection
        connection.connectTimeout=20000; connection.readTimeout=30000
        val code=connection.responseCode
        val raw=(if(code in 200..299) connection.inputStream else connection.errorStream).bufferedReader().use { it.readText() }
        connection.disconnect()
        if(code !in 200..299) error("Could not authorize Planetary Computer asset (HTTP $code): "+raw.take(250))
        return runCatching { org.json.JSONObject(raw).optString("href").takeIf { it.isNotBlank() } ?: raw.trim().trim('"') }.getOrElse { raw.trim().trim('"') }
    }

    private fun downloadSatelliteScene(scene:org.json.JSONObject, bands:List<String>, aoi:org.json.JSONObject) {
        showToolProgress("Downloading and clipping satellite bands…")
        Thread {
            try {
                val id=scene.optString("id","scene").replace(Regex("[^A-Za-z0-9_-]"),"_")
                val props=scene.optJSONObject("properties") ?: org.json.JSONObject()
                val date=props.optString("datetime","").take(10)
                val assets=scene.optJSONObject("assets") ?: error("Scene assets are missing.")
                val dir=File(getExternalFilesDir(null),"SatelliteImagery/"+id).apply { mkdirs() }
                val files=mutableListOf<Pair<File,String>>()
                bands.forEachIndexed { bandIndex, band ->
                    val asset=assets.optJSONObject(band) ?: error("Band "+band+" is unavailable in this scene.")
                    val rawHref=asset.optString("href","")
                    require(rawHref.startsWith("https://")) { "No HTTPS URL for band "+band }
                    showToolProgress("Preparing band ${bandIndex+1}/${bands.size}: $band")
                    val href=resolveSatelliteAssetUrl(rawHref)
                    val out=File(dir,id+"_"+band+".tif")
                    val clipped=File(dir,id+"_"+band+"_AOI.tif")
                    val feature=org.json.JSONObject()
                        .put("type","Feature")
                        .put("geometry",aoi)
                        .put("properties",org.json.JSONObject())

                    // COG assets support HTTP range reads: try clipping directly from the
                    // remote asset so only AOI-overlapping blocks need to cross the network.
                    showToolProgress("Reading AOI window ${bandIndex+1}/${bands.size}: $band…")
                    val remoteClipped=runCatching {
                        PythonEngine.rasterClipByLayer(
                            this, "/vsicurl/"+href, clipped.absolutePath, feature.toString(), "mask"
                        )
                        clipped.exists() && clipped.length()>1024
                    }.getOrDefault(false)

                    if(!remoteClipped) {
                        clipped.delete()
                        showToolProgress("Downloading full source for fallback • $band")
                        val c=URL(href).openConnection() as HttpURLConnection
                        c.connectTimeout=30000; c.readTimeout=300000
                        if(c.responseCode !in 200..299) error("HTTP ${c.responseCode} while downloading "+band)
                        val expected=c.contentLengthLong
                        var lastUi=0L
                        c.inputStream.use { input -> out.outputStream().use { output ->
                            val buf=ByteArray(128*1024); var total=0L
                            while(true) {
                                val n=input.read(buf); if(n<0) break
                                total+=n
                                if(total>2L*1024*1024*1024) error("Band exceeds 2 GB limit")
                                output.write(buf,0,n)
                                if(total-lastUi>=1024L*1024L) {
                                    lastUi=total
                                    val mb=total/1048576.0
                                    val label=if(expected>0) "Band ${bandIndex+1}/${bands.size} • $band • %.1f / %.1f MB (%d%%)".format(Locale.US,mb,expected/1048576.0,(total*100/expected).coerceIn(0,100))
                                        else "Band ${bandIndex+1}/${bands.size} • $band • %.1f MB downloaded".format(Locale.US,mb)
                                    showToolProgress(label)
                                }
                            }
                        } }
                        c.disconnect()
                        val sig=ByteArray(4); val n=out.inputStream().use { it.read(sig) }
                        val valid=n==4 && ((sig[0]==0x49.toByte() && sig[1]==0x49.toByte() && sig[2]==0x2a.toByte() && sig[3]==0.toByte()) || (sig[0]==0x4d.toByte() && sig[1]==0x4d.toByte() && sig[2]==0.toByte() && sig[3]==0x2a.toByte()))
                        if(!valid || out.length()<1024) { out.delete(); error("Band "+band+" is not a valid TIFF."); }
                        showToolProgress("Clipping downloaded band ${bandIndex+1}/${bands.size}: $band…")
                        PythonEngine.rasterClipByLayer(
                            this, out.absolutePath, clipped.absolutePath, feature.toString(), "mask"
                        )
                        if(!clipped.exists() || clipped.length()<1024) {
                            clipped.delete()
                            error("AOI clipping failed for band $band; no unclipped image was imported.")
                        }
                        out.delete()
                    }
                    if(!clipped.exists() || clipped.length()<1024)
                        error("AOI clip produced no usable pixels for band $band.")

                    files.add(clipped to (date+" "+id+" "+band+" AOI"))
                }
                runOnUiThread {
                    hideToolProgress()
                    files.forEach { importRaster(it.first,it.second) }
                    message("Downloaded and AOI-clipped "+files.size+" GeoTIFF band(s). Only pixels inside your AOI are kept in the output rasters.")
                }
            } catch(e:Exception) { runOnUiThread { hideToolProgress(); message("Satellite download failed:\n"+e.message) } }
        }.start()
    }


    private fun importSharedRasterIfPending() {
        val uri = pendingExternalRaster ?: return
        pendingExternalRaster = null
        try {
            val file = File(cacheDir, "OpenTopography_DEM_${System.currentTimeMillis()}.tif")
            contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
                ?: throw IllegalStateException("Could not open the shared GeoTIFF.")
            importRaster(file, "OpenTopography DEM")
            status.text = "OpenTopography DEM received and added to Contents"
        } catch (e: Exception) {
            message("Could not import shared DEM: ${e.message}")
        }
    }

    private fun importRaster(file: File, displayName: String) {
        if (!GdalEngine.available) { message("Raster display requires the native GDAL engine.\n\n${GdalEngine.status()}"); return }
        status.text = "Rendering raster preview with GDAL…"
        showToolProgress("Loading raster layer")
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
                    bottomLeftLon = bl.getDouble(0), bottomLeftLat = bl.getDouble(1),
                    rasterMin = metadata.optDouble("minValue", Double.NaN),
                    rasterMax = metadata.optDouble("maxValue", Double.NaN)
                )
                runOnUiThread {
                    rasters.add(overlay); render(); refresh()
                    zoomRaster(overlay)
                    status.text = "Raster displayed • ${metadata.optInt("width")} × ${metadata.optInt("height")} preview pixels • Rasterio ${if (rasterioReady) "OK" else "ERROR"}"
                    hideToolProgress()
                }
            } catch (e: Exception) {
                val details = runCatching { GdalEngine.inspect(file.absolutePath) }.getOrElse { e.message ?: "Raster import error" }
                runOnUiThread { hideToolProgress(); message("Raster could not be rendered.\n\n${e.message}\n\n$details") }
            }
        }.start()
    }

    private fun importGdbTree(treeUri: Uri) = importDataFolderTree(treeUri)

    private fun importDataFolderTree(treeUri: Uri) {
        val rootDoc = DocumentFile.fromTreeUri(this, treeUri) ?: error("Could not open the selected folder")
        val rootName = rootDoc.name ?: "Selected folder"
        status.text = "Scanning folder for Shapefiles and File Geodatabases…"
        Thread {
            try {
                val target = File(cacheDir, "vector_folder_" + System.currentTimeMillis()).apply { mkdirs() }
                val copied = copyDocumentTree(rootDoc, target)
                val allDirs = copied.walkTopDown().filter { it.isDirectory }.toList()
                val gdbDirs = allDirs.filter { it.name.endsWith(".gdb", true) }.sortedBy { it.absolutePath }
                val shpFiles = copied.walkTopDown().filter { file ->
                    file.isFile && file.extension.equals("shp", true) &&
                        file.parentFile?.let { parent -> parent.walkUpTo(copied).none { it.name.endsWith(".gdb", true) } } == true
                }.sortedBy { it.absolutePath }.toList()
                val entries = mutableListOf<Pair<String, String>>()
                val diagnostics = mutableListOf<String>()
                gdbDirs.forEach { gdb ->
                    val names = GdalEngine.vectorLayers(gdb.absolutePath)
                    if (names.isEmpty()) diagnostics.add(gdb.name + ": " + GdalEngine.inspect(gdb.absolutePath))
                    names.forEach { layerName -> entries.add(gdb.absolutePath to layerName) }
                }
                shpFiles.forEach { shp ->
                    val names = GdalEngine.vectorLayers(shp.absolutePath)
                    if (names.isEmpty()) diagnostics.add(shp.name + ": " + GdalEngine.inspect(shp.absolutePath))
                    names.forEach { layerName -> entries.add(shp.absolutePath to layerName) }
                }
                runOnUiThread {
                    if (entries.isEmpty()) {
                        message("No readable Shapefile or File Geodatabase layers were found in '" + rootName +
                            "'. Shapefiles need their .shp, .shx and .dbf companion files in the same folder.\n\n" +
                            diagnostics.joinToString("\n\n") + "\n\nAvailable GDAL drivers:\n" + GdalEngine.nativeDrivers())
                    } else showGdbLayerPicker(entries, gdbDirs.size + shpFiles.size, treeUri, copied)
                }
            } catch (e: Exception) { runOnUiThread { message("Could not scan selected data folder: " + e.message) } }
        }.start()
    }

    private fun File.walkUpTo(root: File): Sequence<File> = generateSequence(this) { current ->
        if (current == root) null else current.parentFile
    }

    private fun showGdbLayerPicker(entries: List<Pair<String, String>>, gdbCount: Int, treeUri: Uri, copiedRoot: File) {
        val selected = BooleanArray(entries.size) { true }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 6, 12, 6) }
        panel.addView(TextView(this).apply { text = "Found " + gdbCount + " vector dataset(s) and " + entries.size + " layer(s). All layers are selected."; textSize = 13f; setTextColor(0xff26352d.toInt()); setPadding(4, 5, 4, 10) })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        entries.forEachIndexed { index, entry ->
            list.addView(CheckBox(this).apply {
                text = File(entry.first).name + " / " + entry.second; textSize = 12f; isChecked = true; setPadding(4, 5, 4, 5)
                setOnCheckedChangeListener { _, checked -> selected[index] = checked }
            })
        }
        panel.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 420))
        AlertDialog.Builder(this).setTitle("Load vector layers").setView(panel)
            .setPositiveButton("Load selected") { _, _ ->
                val chosen = entries.filterIndexed { index, _ -> selected[index] }
                if (chosen.isEmpty()) message("Select at least one layer.") else importGdbLayersSequentially(chosen, treeUri, copiedRoot)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun importGdbLayersSequentially(entries: List<Pair<String, String>>, treeUri: Uri, copiedRoot: File) {
        status.text = "Importing " + entries.size + " selected GDB layer(s)…"
        Thread {
            val imported = mutableListOf<GisLayer>()
            val failures = mutableListOf<String>()
            entries.forEachIndexed { index, entry ->
                try {
                    val json = GdalEngine.readVector(entry.first, entry.second)
                    val layer = GeoJson.parse(json, File(entry.first).nameWithoutExtension + "_" + entry.second)
                    layer.crs = "EPSG:4326"
                    layer.sourceFormat = if (File(entry.first).extension.equals("shp", true)) "ShapefileFolder" else "FileGDB"
                    layer.sourcePath = entry.first
                    layer.sourceLayerName = entry.second
                    layer.sourceTreeUri = treeUri.toString()
                    layer.sourceRelativePath = File(entry.first).relativeTo(copiedRoot).path
                    imported.add(layer)
                } catch (e: Exception) { failures.add(File(entry.first).name + " / " + entry.second + ": " + e.message) }
                runOnUiThread { status.text = "Reading GDB layers " + (index + 1) + "/" + entries.size + "…" }
            }
            runOnUiThread {
                imported.forEach { layers.add(it) }
                if (imported.isNotEmpty()) {
                    active = layers.lastIndex
                    // Zoom to the combined extent when several GDB layers are loaded together.
                    val allFeatures = imported.flatMap { it.features }
                    val combined = GisLayer(name = "Imported extent", geometryType = "GeometryCollection", features = allFeatures.toMutableList())
                    zoomToImportedLayer(combined)
                }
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
        val added = (rasters.map { layerToken(it) } + layers.map { layerToken(it) }).filter { it !in layerOrder }
        added.asReversed().forEach { layerOrder.add(0, it) }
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
        // Rebuild vector overlays so removed/reordered layers cannot leave stale map layers.
        vectorStyleIds.values.forEach { (sources, styleLayers) ->
            styleLayers.forEach { runCatching { style.removeLayer(it) } }
            sources.forEach { runCatching { style.removeSource(it) } }
        }
        vectorStyleIds.clear()
        val activeRasterIds = rasters.map { it.id }.toSet()
        rasterStyleIds.keys.filter { it !in activeRasterIds }.forEach { id ->
            rasterStyleIds.remove(id)?.let { previous ->
                runCatching { style.removeLayer(previous.second) }
                runCatching { style.removeSource(previous.first) }
            }
        }
        layerOrder.asReversed().forEach { token ->
            val id = token.substringAfter(':')
            if (token.startsWith("R:")) {
                rasters.firstOrNull { it.id == id }?.let { renderRasterLayer(style, it) }
            } else {
                val index = layers.indexOfFirst { it.id == id }
                if (index >= 0) renderVectorLayer(style, index, layers[index])
            }
        }
        runCatching { style.removeLayer("agis_selected_line"); style.removeLayer("agis_selected_fill"); style.removeSource("agis_selected_source") }
        runCatching { style.removeLayer("agis_vertex_handles"); style.removeSource("agis_vertex_handles_source") }
        if (selectedLayer in layers.indices && selectedFeature in layers[selectedLayer].features.indices) {
            val feature = layers[selectedLayer].features[selectedFeature]
            val selectedJson = GeoJson.encode(GisLayer(name = "selected", geometryType = feature.geometry.geometryType,
                features = mutableListOf(feature.copy(geometry = feature.geometry.copy()))))
            style.addSource(GeoJsonSource("agis_selected_source", FeatureCollection.fromJson(selectedJson)))
            style.addLayer(FillLayer("agis_selected_fill", "agis_selected_source").withProperties(
                PropertyFactory.fillColor("#F39C35"), PropertyFactory.fillOpacity(0.2f)))
            style.addLayer(LineLayer("agis_selected_line", "agis_selected_source").withProperties(
                PropertyFactory.lineColor("#E34B35"), PropertyFactory.lineWidth(4f)))
            if (mode == "DragVertex") {
                val handles = org.json.JSONArray()
                feature.geometry.coordinates.forEachIndexed { index, coordinate ->
                    val geometry = org.json.JSONObject().put("type", "Point")
                        .put("coordinates", org.json.JSONArray().put(coordinate.x).put(coordinate.y))
                    handles.put(org.json.JSONObject().put("type", "Feature").put("id", index)
                        .put("geometry", geometry).put("properties", org.json.JSONObject().put("vertex", index + 1)))
                }
                val collection = org.json.JSONObject().put("type", "FeatureCollection").put("features", handles).toString()
                style.addSource(GeoJsonSource("agis_vertex_handles_source", collection))
                style.addLayer(CircleLayer("agis_vertex_handles", "agis_vertex_handles_source").withProperties(
                    PropertyFactory.circleColor("#FFD43B"), PropertyFactory.circleStrokeColor("#24352C"),
                    PropertyFactory.circleStrokeWidth(2f), PropertyFactory.circleRadius(7f)))
            }
        }
        if (sketch.isNotEmpty()) renderSketchOverlay()
    }

    private fun renderRasterLayer(style: Style, raster: GisRasterLayer) {
        val previous = rasterStyleIds[raster.id]
        if (previous != null) {
            runCatching { style.removeLayer(previous.second) }
            runCatching { style.removeSource(previous.first) }
        }
        if (!raster.visible) { rasterStyleIds.remove(raster.id); return }
        val suffix = raster.pngPath.hashCode().toUInt().toString(16)
        val sourceId = "agis_raster_source_${raster.id}_$suffix"
        val layerId = "agis_raster_layer_${raster.id}_$suffix"
        val tileJsonUrl = RasterTileServer.register(this, raster)
        val tileSource = RasterSource(sourceId, tileJsonUrl, 256).apply {
            isVolatile = false
            maxOverscaleFactorForParentTiles = 4
        }
        style.addSource(tileSource)
        style.addLayer(RasterLayer(layerId, sourceId).withProperties(
            PropertyFactory.rasterResampling("nearest"),
            PropertyFactory.rasterFadeDuration(0f)
        ))
        rasterStyleIds[raster.id] = sourceId to layerId
    }

    private fun renderVectorLayer(style: Style, index: Int, layer: GisLayer) {
        val id = layer.id
        val sourceId = "agis_vector_source_$id"
        val fillId = "agis_vector_fill_$id"
        val lineId = "agis_vector_line_$id"
        val pointSourceId = "agis_vector_point_source_$id"
        val pointId = "agis_vector_point_$id"
        val labelId = "agis_vector_label_$id"
        if (!layer.visible) return

        val source = GeoJsonSource(sourceId, FeatureCollection.fromJson(GeoJson.encode(layer)))
        style.addSource(source)
        val sym = layer.symbology
        val fillColorExpression = vectorColorExpression(layer, sym.fillColor)
        val lineColorExpression = vectorColorExpression(layer, sym.lineColor)
        style.addLayer(FillLayer(fillId, sourceId).withProperties(
            PropertyFactory.fillColor(fillColorExpression), PropertyFactory.fillOpacity(sym.opacity),
            PropertyFactory.fillOutlineColor(sym.outlineColor)))
        style.addLayer(LineLayer(lineId, sourceId).withProperties(
            PropertyFactory.lineColor(lineColorExpression), PropertyFactory.lineWidth(sym.lineWidth),
            PropertyFactory.lineOpacity(sym.opacity)))

        val pointFeatures = layer.features.filter {
            it.geometry is org.locationtech.jts.geom.Point ||
                it.geometry is org.locationtech.jts.geom.MultiPoint
        }
        if (sym.labelsEnabled && sym.labelField.isNotBlank() && layer.features.any { it.attributes.containsKey(sym.labelField) }) {
            style.addLayer(SymbolLayer(labelId, sourceId).withProperties(
                PropertyFactory.textField(Expression.get(sym.labelField)),
                PropertyFactory.textSize(sym.labelSize),
                PropertyFactory.textColor(sym.labelColor),
                PropertyFactory.textHaloColor(sym.labelHaloColor),
                PropertyFactory.textHaloWidth(sym.labelHaloWidth),
                PropertyFactory.textAllowOverlap(false),
                PropertyFactory.symbolPlacement(sym.labelPlacement)
            ))
        }
        val sources = mutableListOf(sourceId)
        val styleLayers = mutableListOf(fillId, lineId)
        if (sym.labelsEnabled && sym.labelField.isNotBlank() && layer.features.any { it.attributes.containsKey(sym.labelField) }) styleLayers.add(labelId)
        if (pointFeatures.isNotEmpty()) {
            val pointOnlyLayer = GisLayer(
                id = layer.id, name = layer.name + "_points", geometryType = "Point",
                features = pointFeatures.toMutableList(), visible = layer.visible,
                crs = layer.crs, symbology = layer.symbology
            )
            style.addSource(GeoJsonSource(pointSourceId, FeatureCollection.fromJson(GeoJson.encode(pointOnlyLayer))))
            val pointColorExpression = vectorColorExpression(layer, sym.pointColor)
            style.addLayer(CircleLayer(pointId, pointSourceId).withProperties(
                PropertyFactory.circleColor(pointColorExpression), PropertyFactory.circleRadius(sym.pointSize),
                PropertyFactory.circleOpacity(sym.opacity), PropertyFactory.circleStrokeColor(sym.outlineColor),
                PropertyFactory.circleStrokeWidth(1.2f)))
            sources.add(pointSourceId)
            styleLayers.add(pointId)
        }
        vectorStyleIds[layer.id] = sources to styleLayers
    }

    private fun attachLayerDrag(row: View, token: String) {
        fun enable(view: View) {
            view.tag = token
            view.setOnLongClickListener {
                val clip = ClipData.newPlainText("aGIS layer", token)
                view.startDragAndDrop(clip, View.DragShadowBuilder(row), null, 0)
                true
            }
            view.setOnDragListener { _, event ->
                when (event.action) {
                    android.view.DragEvent.ACTION_DRAG_ENTERED -> { row.setBackgroundColor(0x554b91c7); true }
                    android.view.DragEvent.ACTION_DRAG_EXITED -> { row.setBackgroundColor(Color.TRANSPARENT); true }
                    android.view.DragEvent.ACTION_DROP -> {
                        row.setBackgroundColor(Color.TRANSPARENT)
                        val from = event.clipData.getItemAt(0).text?.toString()
                        val to = view.tag as? String
                        if (from != null && to != null) moveLayerToken(from, to, event.y > view.height / 2f)
                        true
                    }
                    android.view.DragEvent.ACTION_DRAG_ENDED -> { row.setBackgroundColor(Color.TRANSPARENT); true }
                    else -> true
                }
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) enable(view.getChildAt(i))
        }
        enable(row)
    }

    private fun refresh() {
        contents.removeAllViews()
        syncLayerOrder()
        if (layerOrder.isEmpty()) {
            contents.addView(TextView(this).apply {
                text = "No data loaded.\nUse Add Data to load vector or raster datasets."
                textSize = 11f; setTextColor(uiMuted); setPadding(dp(5), dp(10), dp(5), dp(10))
            })
            return
        }
        contents.addView(TextView(this).apply {
            text = "CONTENTS  •  Long-press and drag to reorder"
            textSize = 10f; setTextColor(uiMuted); setPadding(dp(4), dp(7), dp(4), dp(5)); setTypeface(null, 1)
        })
        layerOrder.forEach { token ->
            val id = token.substringAfter(':')
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(3), dp(2), dp(3)); background = rounded(uiPanel2, dp(4))
            }
            if (token.startsWith("R:")) {
                val raster = rasters.firstOrNull { it.id == id } ?: return@forEach
                row.addView(CheckBox(this).apply {
                    isChecked = raster.visible
                    setOnCheckedChangeListener { _, visible -> raster.visible = visible; render() }
                })
                row.addView(TextView(this).apply {
                    text = "▧  ${raster.name}"; textSize = 10f; setTextColor(uiText); setPadding(dp(3), dp(3), dp(3), dp(3))
                    setOnClickListener { zoomRaster(raster) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(smallButton("Style") { showRasterSymbology(raster) })
                row.addView(smallButton("⋮") {
                    menu(raster.name, listOf("Symbology", "Layer Properties", "Clear Selection", "Rename raster", "Export raster", "Zoom to raster", "Remove raster")) { action ->
                        when (action) {
                            0 -> showRasterSymbology(raster)
                            1 -> showRasterProperties(raster)
                            2 -> clearFeatureSelection()
                            3 -> renameRaster(raster)
                            4 -> exportRaster(raster)
                            5 -> zoomRaster(raster)
                            6 -> { rasters.remove(raster); syncLayerOrder(); render(); refresh() }
                        }
                    }
                })
            } else {
                val index = layers.indexOfFirst { it.id == id }
                val layer = layers.getOrNull(index) ?: return@forEach
                row.addView(CheckBox(this).apply {
                    isChecked = layer.visible
                    setOnCheckedChangeListener { _, visible -> layer.visible = visible; render() }
                })
                val vectorSwatch = View(this).apply {
                    val style = layer.symbology
                    val color = runCatching { Color.parseColor(when (layer.geometryType.lowercase()) {
                        "point", "multipoint" -> style.pointColor
                        "linestring", "multilinestring" -> style.lineColor
                        else -> style.fillColor
                    }) }.getOrDefault(0xff70a7d8.toInt())
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = if (layer.geometryType.lowercase() in setOf("point", "multipoint"))
                            android.graphics.drawable.GradientDrawable.OVAL else android.graphics.drawable.GradientDrawable.RECTANGLE
                        setColor(color)
                        setStroke(dp(1), runCatching { Color.parseColor(style.outlineColor) }.getOrDefault(0xff233746.toInt()))
                        cornerRadius = dp(2).toFloat()
                    }
                    alpha = style.opacity.coerceIn(0.15f, 1f)
                    setOnClickListener { showVectorSymbology(layer) }
                }
                row.addView(vectorSwatch, LinearLayout.LayoutParams(dp(17), dp(17)).apply {
                    gravity = Gravity.CENTER_VERTICAL; setMargins(dp(2), 0, dp(5), 0)
                })
                row.addView(TextView(this).apply {
                    text = "${layer.name}  ·  ${layer.features.size}  ·  ${layer.geometryType}"
                    textSize = 11f; setTypeface(null, 1); setTextColor(uiText); maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END; includeFontPadding = false
                    setPadding(dp(3), 0, dp(3), 0)
                    setOnClickListener { active = index; selectedLayer = index; status.text = "Active layer: ${layer.name}" }
                }, LinearLayout.LayoutParams(0, dp(30), 1f))
                row.addView(smallButton("⋮") { active = index; layerMenu() })
            }
            attachLayerDrag(row, token)
            contents.addView(row, LinearLayout.LayoutParams(-1, dp(34)).apply { setMargins(0, 0, 0, dp(2)) })
            if (token.startsWith("R:")) {
                val raster = rasters.firstOrNull { it.id == id }
                if (raster != null) contents.addView(rasterLegendView(raster), LinearLayout.LayoutParams(-1, dp(66)).apply {
                    setMargins(dp(34), 0, dp(4), dp(5))
                })
            }
        }
    }

    private fun rasterLegendView(raster: GisRasterLayer): View {
        val colors = when (raster.colorRamp) {
            1 -> listOf(0xff440154.toInt(), 0xff3b528b.toInt(), 0xff21918c.toInt(), 0xff5ec962.toInt(), 0xfffde725.toInt())
            2 -> listOf(0xff2850a0.toInt(), 0xff1e96be.toInt(), 0xff469650.toInt(), 0xffbeaa5a.toInt(), 0xff96643c.toInt(), 0xfff5f5eb.toInt())
            3 -> listOf(0xff9e0142.toInt(), 0xffd53e4f.toInt(), 0xfff46d43.toInt(), 0xffabdda4.toInt(), 0xff66c2a5.toInt(), 0xff3288bd.toInt())
            4 -> listOf(0xff0d0887.toInt(), 0xff7e03a8.toInt(), 0xffcc4778.toInt(), 0xfff89540.toInt(), 0xfff0f921.toInt())
            5 -> listOf(0xff000080.toInt(), 0xff00ffff.toInt(), 0xff00ff00.toInt(), 0xffffff00.toInt(), 0xff800000.toInt())
            6 -> raster.customColorRamp.mapNotNull { runCatching { android.graphics.Color.parseColor(it) }.getOrNull() }.ifEmpty { listOf(Color.BLACK, Color.WHITE) }
            else -> listOf(Color.BLACK, Color.WHITE)
        }.let { if (raster.reverseRamp) it.reversed() else it }
        val bar = View(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, colors.toIntArray()
            ).apply { cornerRadius = dp(1).toFloat(); setStroke(dp(1), 0xff9aa5ad.toInt()) }
        }
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, 0, 0) }
        labels.addView(TextView(this).apply {
            text = if (raster.rasterMax.isFinite()) String.format(Locale.US, "%.6f", raster.rasterMax) else "Max: —"
            textSize = 10f; setTextColor(uiText)
        })
        labels.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        labels.addView(TextView(this).apply {
            text = if (raster.rasterMin.isFinite()) String.format(Locale.US, "%.6f", raster.rasterMin) else "Min: —"
            textSize = 10f; setTextColor(uiText)
        })
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(bar, LinearLayout.LayoutParams(dp(22), dp(58)))
            addView(labels, LinearLayout.LayoutParams(0, dp(58), 1f))
        }
    }

    private fun renameRaster(raster: GisRasterLayer) {
        val input = EditText(this).apply {
            setText(raster.name)
            setSelection(text.length)
            hint = "Raster layer name"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Rename raster layer")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isBlank()) {
                    message("Raster layer name cannot be empty")
                } else {
                    raster.name = newName
                    refresh()
                    status.text = "Raster layer renamed to $newName"
                }
            }
            .show()
    }

    private fun exportRaster(raster: GisRasterLayer) {
        if (raster.sourcePath.isBlank() || !File(raster.sourcePath).exists()) {
            message("Original raster source is unavailable. Re-add the source raster before exporting.")
            return
        }
        menu("Export raster • \${raster.name}", listOf("GeoTIFF (.tif)", "PNG (.png)", "JPEG (.jpg)", "VRT (.vrt)")) { format ->
            val drivers = listOf("GTiff", "PNG", "JPEG", "VRT")
            val extensions = listOf("tif", "png", "jpg", "vrt")
            val safeName = raster.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "Raster" }
            status.text = "Exporting \${raster.name}…"
            runRasterJob("\${safeName}_Export", extensions[format]) { output ->
                PythonEngine.rasterConvert(this, raster.sourcePath, output.absolutePath, drivers[format])
            }
        }
    }

    private fun showContents() {
        syncLayerOrder()
        val names = layerOrder.mapNotNull { token ->
            val id = token.substringAfter(':')
            if (token.startsWith("R:")) rasters.firstOrNull { it.id == id }?.let { "Raster • ${it.name}" }
            else layers.firstOrNull { it.id == id }?.let { "Vector • ${it.name} (${it.features.size})" }
        }
        if (names.isEmpty()) { message("No layers loaded"); return }
        menu("Layers", names) { index ->
            val token = layerOrder[index]
            val id = token.substringAfter(':')
            if (token.startsWith("R:")) rasters.firstOrNull { it.id == id }?.let { zoomRaster(it) }
            else { active = layers.indexOfFirst { it.id == id }.coerceAtLeast(0); showTable() }
        }
    }

    private fun layerMenu() = menu(layers[active].name, listOf("Symbology", "Labeling • Add / Edit", "Remove labels", "Attribute table", "Layer Properties", "Clear Selection", "Rename", "Export GeoJSON", "Export Shapefile (.zip)", "Zoom to layer", "Create feature", "Remove layer")) {
        when (it) {
            0 -> showVectorSymbology(layers[active])
            1 -> showLabelingEditor(layers[active])
            2 -> { layers[active].symbology.labelsEnabled = false; render(); refresh(); status.text = "Labels removed • ${layers[active].name}" }
            3 -> showTable()
            4 -> showVectorProperties(layers[active])
            5 -> clearFeatureSelection()
            6 -> { val input = EditText(this).apply { setText(layers[active].name) }; AlertDialog.Builder(this).setTitle("Rename layer").setView(input).setPositiveButton("Save") { _, _ -> layers[active].name = input.text.toString(); refresh() }.show() }
            7 -> saveGeoJson()
            8 -> exportVectorAs("Shapefile")
            9 -> zoomLayer()
            10 -> beginSketch(when (layers[active].geometryType) { "Point", "MultiPoint" -> "Point"; "Polygon" -> "Polygon"; else -> "Line" })
            11 -> { layers.removeAt(active); active = (active - 1).coerceAtLeast(0); selectedLayer = -1; selectedFeature = -1; render(); refresh() }
        }
    }

    private fun showLabelingEditor(layer: GisLayer) {
        val style = layer.symbology
        val fields = layer.features.flatMap { it.attributes.keys }.distinct()
        if (fields.isEmpty()) { message("This layer has no attribute fields to use as labels."); return }
        val labelPanelText = 0xff202a25.toInt()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(4))
            setBackgroundColor(Color.WHITE)
        }
        val enabled = CheckBox(this).apply { text = "Enable labels"; isChecked = style.labelsEnabled; setTextColor(labelPanelText) }
        panel.addView(enabled)
        panel.addView(TextView(this).apply { text = "Label field"; setTextColor(labelPanelText); textSize = 12f })
        val field = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, fields)
            setSelection(fields.indexOf(style.labelField).coerceAtLeast(0))
        }
        panel.addView(field, LinearLayout.LayoutParams(-1, dp(44)))
        panel.addView(TextView(this).apply { text = "Font size"; setTextColor(labelPanelText); textSize = 12f })
        val size = SeekBar(this).apply { max = 28; progress = (style.labelSize - 8f).toInt().coerceIn(1, 28) }
        panel.addView(size)
        val paletteNames = listOf("Charcoal", "White", "Red", "Blue", "Green", "Purple", "Orange")
        val palette = listOf("#202020", "#FFFFFF", "#D32F2F", "#1565C0", "#2E7D32", "#6A1B9A", "#F57C00")
        panel.addView(TextView(this).apply { text = "Text color"; setTextColor(labelPanelText); textSize = 12f })
        val textColor = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, paletteNames)
            setSelection(palette.indexOf(style.labelColor).coerceAtLeast(0))
        }
        panel.addView(textColor, LinearLayout.LayoutParams(-1, dp(44)))
        panel.addView(TextView(this).apply { text = "Halo / outline color"; setTextColor(labelPanelText); textSize = 12f })
        val haloColor = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, paletteNames)
            setSelection(palette.indexOf(style.labelHaloColor).coerceAtLeast(0))
        }
        panel.addView(haloColor, LinearLayout.LayoutParams(-1, dp(44)))
        val halo = CheckBox(this).apply { text = "White label halo"; isChecked = style.labelHaloColor.equals("#FFFFFF", true); setTextColor(labelPanelText) }
        panel.addView(halo)
        panel.addView(TextView(this).apply { text = "Label placement"; setTextColor(labelPanelText); textSize = 12f })
        val placement = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Automatic (points / polygons)", "Along lines"))
            setSelection(if (style.labelPlacement == "line") 1 else 0)
        }
        panel.addView(placement, LinearLayout.LayoutParams(-1, dp(44)))
        AlertDialog.Builder(this).setTitle("Labeling • ${layer.name}")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancel", null)
            .setNeutralButton(if (style.labelsEnabled) "Remove labels" else "Reset", null)
            .setPositiveButton("Apply", null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        style.labelsEnabled = enabled.isChecked
                        style.labelField = field.selectedItem.toString()
                        style.labelSize = 8f + size.progress
                        style.labelColor = palette[textColor.selectedItemPosition]
                        style.labelHaloColor = if (halo.isChecked) "#FFFFFF" else palette[haloColor.selectedItemPosition]
                        style.labelHaloWidth = 1.5f
                        style.labelPlacement = if (placement.selectedItemPosition == 1) "line" else "point"
                        render(); refresh()
                        status.text = if (style.labelsEnabled) "Labels enabled • ${layer.name}" else "Labels disabled • ${layer.name}"
                        dialog.dismiss()
                    }
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        style.labelsEnabled = false
                        render(); refresh(); dialog.dismiss()
                    }
                }
                dialog.show()
            }
    }

    private fun clearFeatureSelection() {
        selectedLayer = -1
        selectedFeature = -1
        render()
        refresh()
        status.text = "Feature selection cleared"
    }

    private fun showVectorProperties(layer: GisLayer) {
        val fields = layer.features.flatMap { it.attributes.keys }.distinct()
        val extent = layer.features.mapNotNull { feature ->
            runCatching { feature.geometry.envelopeInternal }.getOrNull()
        }.takeIf { it.isNotEmpty() }
        val bounds = extent?.let { boxes ->
            listOf(boxes.minOf { it.minX }, boxes.minOf { it.minY }, boxes.maxOf { it.maxX }, boxes.maxOf { it.maxY })
        }
        val details = buildString {
            appendLine("SOURCE")
            appendLine("Storage: In-memory vector layer")
            appendLine("Original file path: Not retained by this import session")
            appendLine()
            appendLine("STATISTICS")
            appendLine("Feature count: ${layer.features.size}")
            appendLine("Geometry type: ${layer.geometryType}")
            appendLine("Attribute field count: ${fields.size}")
            appendLine("Attribute fields: ${fields.joinToString().ifBlank { "None" }}")
            appendLine("Extent (min X, min Y, max X, max Y): ${bounds?.joinToString { String.format(Locale.US, "%.6f", it) } ?: "Unavailable"}")
            appendLine()
            appendLine("METADATA")
            appendLine("Layer name: ${layer.name}")
            appendLine("Layer ID: ${layer.id}")
            appendLine("Feature attributes are held in the current project memory.")
            appendLine()
            appendLine("SPATIAL REFERENCE")
            appendLine("Coordinate reference system: ${layer.crs}")
            appendLine("Map display coordinates: longitude / latitude")
        }
        showPropertiesDialog(layer.name, details)
    }

    private fun showRasterProperties(raster: GisRasterLayer) {
        val source = raster.sourcePath
        status.text = "Reading raster layer properties…"
        Thread {
            val inspect = if (source.isNotBlank() && File(source).exists())
                runCatching { GdalEngine.inspect(source) }.getOrElse { "GDAL inspection failed: ${it.message}" }
            else "Original raster source is unavailable."
            val metadata = if (source.isNotBlank() && File(source).exists())
                runCatching { PythonEngine.rasterioMetadata(this, source) }.getOrElse { "Rasterio metadata failed: ${it.message}" }
            else "Unavailable"
            val statistics = if (source.isNotBlank() && File(source).exists())
                runCatching { PythonEngine.rasterStatistics(this, source) }.getOrElse { "Statistics failed: ${it.message}" }
            else "Unavailable"
            runOnUiThread {
                val details = buildString {
                    appendLine("SOURCE")
                    appendLine("File: ${source.ifBlank { "Unavailable" }}")
                    appendLine("Preview: ${raster.pngPath}")
                    appendLine()
                    appendLine("STATISTICS")
                    appendLine(statistics)
                    appendLine()
                    appendLine("METADATA")
                    appendLine(metadata)
                    val resolution = runCatching {
                        val meta = JSONObject(metadata)
                        val pixelSize = meta.optJSONArray("resolution")
                        if (pixelSize != null && pixelSize.length() >= 2) {
                            val unit = meta.optString("resolution_units", "map units per pixel")
                            "X: ${pixelSize.optDouble(0)} • Y: ${pixelSize.optDouble(1)} $unit"
                        } else "Unavailable"
                    }.getOrDefault("Unavailable")
                    appendLine()
                    appendLine("SPATIAL RESOLUTION")
                    appendLine("Pixel size: $resolution")
                    appendLine()
                    appendLine("GDAL DATASET INSPECTION")
                    appendLine(inspect)
                    appendLine()
                    appendLine("SPATIAL REFERENCE")
                    appendLine("CRS and geotransform details are included in the GDAL / Rasterio metadata above.")
                }
                showPropertiesDialog(raster.name, details)
                status.text = "Layer properties loaded • ${raster.name}"
            }
        }.start()
    }

    private fun showPropertiesDialog(title: String, details: String) {
        val body = TextView(this).apply {
            text = details
            textSize = 12f
            setTextColor(0xff243545.toInt())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val scroll = ScrollView(this).apply { addView(body) }
        AlertDialog.Builder(this).setTitle("Layer Properties • $title")
            .setView(scroll).setPositiveButton("Close", null).show()
    }

    private fun ensureIdField(layer: GisLayer) {
        val field = when {
            layer.features.any { it.attributes.containsKey("ID") } -> "ID"
            layer.features.any { it.attributes.containsKey("id") } -> "id"
            else -> "ID"
        }
        layer.features.forEachIndexed { index, feature ->
            if (feature.attributes[field].isNullOrBlank()) feature.attributes[field] = (index + 1).toString()
        }
    }

    private fun showTable() {
        if (layers.isEmpty()) { message("No vector layer loaded"); return }
        active = active.coerceIn(0, layers.lastIndex)
        val layer = layers[active]
        ensureIdField(layer)
        val fields = linkedSetOf<String>().apply { add("ID"); layer.features.forEach { addAll(it.attributes.keys) } }.toList()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(0xfff5f7fa.toInt())
        }
        val toolbar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val count = TextView(this).apply {
            text = "${layer.features.size} records  •  ${fields.size} fields"
            textSize = 12f; setTextColor(0xff526579.toInt()); setPadding(dp(6), dp(8), dp(8), dp(8))
        }
        toolbar.addView(count, LinearLayout.LayoutParams(0, -2, 1f))
        fun tableAction(label: String, action: () -> Unit) = Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            setTextColor(0xffffffff.toInt())
            background = rounded(0xff356b9a.toInt(), dp(6))
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { action() }
        }
        toolbar.addView(tableAction("+ Field") { addField() })
        toolbar.addView(tableAction("Calculate") { calculateGeometryField() })
        panel.addView(toolbar)
        val horizontal = HorizontalScrollView(this).apply { isFillViewport = true; isHorizontalScrollBarEnabled = true }
        val table = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun cell(text: String, header: Boolean): TextView = TextView(this).apply {
            this.text = text; textSize = if (header) 11f else 12f
            setTextColor(if (header) 0xff263b50.toInt() else 0xff34495e.toInt())
            setTypeface(null, if (header) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            minWidth = dp(112)
            setBackgroundColor(if (header) 0xffe8eef4.toInt() else 0xffffffff.toInt())
        }
        val headerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fields.forEach { headerRow.addView(cell(it, true)) }
        table.addView(headerRow)
        layer.features.forEachIndexed { rowIndex, feature ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isClickable = true }
            fields.forEach { field -> row.addView(cell(feature.attributes[field] ?: "", false)) }
            row.setBackgroundColor(if (rowIndex % 2 == 0) 0xffffffff.toInt() else 0xfff3f6f9.toInt())
            row.setOnClickListener {
                selectedLayer = active; selectedFeature = rowIndex
                editFeature(active, rowIndex)
            }
            table.addView(row)
        }
        horizontal.addView(table); panel.addView(horizontal, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = TextView(this).apply {
            text = "Tap a record to edit  •  Changes are applied to the active layer"
            textSize = 10f; setTextColor(0xff718096.toInt()); setPadding(dp(6), dp(8), dp(6), dp(2))
        }
        panel.addView(footer)
        val scroll = ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this).setTitle("${layer.name}  |  Attribute Table")
            .setView(scroll).setPositiveButton("Done", null).show()
    }

    private fun addField() {
        if (layers.isEmpty()) { message("No vector layer is active"); return }
        val layer = layers[active]
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(4)) }
        val name = EditText(this).apply { hint = "Field name"; isSingleLine = true }
        val types = listOf("Text", "Integer", "Long Integer", "Float", "Double", "Date", "Boolean")
        val type = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, types) }
        val length = EditText(this).apply { hint = "Text length (optional)"; inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        panel.addView(TextView(this).apply { text = "Field name"; textSize = 12f; setTextColor(0xff526579.toInt()) })
        panel.addView(name); panel.addView(TextView(this).apply { text = "Data type"; textSize = 12f; setTextColor(0xff526579.toInt()) })
        panel.addView(type); panel.addView(length)
        AlertDialog.Builder(this).setTitle("Add Field").setView(panel)
            .setPositiveButton("Add field", null).setNegativeButton("Cancel", null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val key = name.text.toString().trim()
                        if (key.isBlank() || key in layer.features.flatMap { it.attributes.keys }.toSet()) {
                            name.error = if (key.isBlank()) "Field name required" else "Field already exists"
                            return@setOnClickListener
                        }
                        pushUndo()
                        val selectedType = types[type.selectedItemPosition]
                        layer.features.forEach { feature ->
                            feature.attributes[key] = when (selectedType) {
                                "Integer", "Long Integer", "Float", "Double" -> "0"
                                "Boolean" -> "false"
                                else -> ""
                            }
                        }
                        dialog.dismiss()
                        showTable()
                        status.text = "Field '$key' ($selectedType) added to ${layer.name}"
                    }
                }
                dialog.show()
            }
    }

    private fun calculateGeometryField() {
        if (layers.isEmpty()) return
        val layer = layers[active]
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(4)) }
        val operations = listOf("Area (m²)", "Area (hectares)", "Area (km²)", "Length (m)", "Length (km)", "Perimeter (m)", "X coordinate", "Y coordinate", "Feature ID")
        val operation = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, operations) }
        val fieldName = EditText(this).apply { setText("Shape_Area"); hint = "Output field name" }
        panel.addView(TextView(this).apply { text = "Geometry calculation"; textSize = 12f; setTextColor(0xff526579.toInt()) })
        panel.addView(operation); panel.addView(TextView(this).apply { text = "Output field"; textSize = 12f; setTextColor(0xff526579.toInt()) }); panel.addView(fieldName)
        AlertDialog.Builder(this).setTitle("Calculate Geometry")
            .setMessage("Area and length are calculated from feature coordinates. For geographic layers, geodesic measurements are approximated on the WGS84 ellipsoid.")
            .setView(panel).setPositiveButton("Calculate", null).setNegativeButton("Cancel", null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val key = fieldName.text.toString().trim()
                        if (key.isBlank()) { fieldName.error = "Output field name required"; return@setOnClickListener }
                        pushUndo()
                        val op = operations[operation.selectedItemPosition]
                        layer.features.forEachIndexed { index, feature ->
                            val g = feature.geometry
                            val value = when (op) {
                                "Area (m²)" -> geometryAreaSquareMeters(g)
                                "Area (hectares)" -> geometryAreaSquareMeters(g) / 10000.0
                                "Area (km²)" -> geometryAreaSquareMeters(g) / 1_000_000.0
                                "Length (m)" -> geometryLengthMeters(g)
                                "Length (km)" -> geometryLengthMeters(g) / 1000.0
                                "Perimeter (m)" -> if (g is org.locationtech.jts.geom.Polygon) geometryLengthMeters(g.boundary) else geometryLengthMeters(g)
                                "X coordinate" -> g.centroid.x
                                "Y coordinate" -> g.centroid.y
                                else -> (index + 1).toDouble()
                            }
                            feature.attributes[key] = if (op == "Feature ID") (index + 1).toString() else String.format(Locale.US, "%.6f", value)
                        }
                        dialog.dismiss(); showTable(); status.text = "Calculated $op into '$key'"
                    }
                }
                dialog.show()
            }
    }

    private fun geometryLengthMeters(geometry: Geometry): Double {
        var total = 0.0
        fun segment(a: Coordinate, b: Coordinate): Double {
            val rad = Math.PI / 180.0
            val lat1 = a.y * rad; val lat2 = b.y * rad
            val dLat = (b.y - a.y) * rad; val dLon = (b.x - a.x) * rad
            val h = kotlin.math.sin(dLat / 2).let { it * it } +
                kotlin.math.cos(lat1) * kotlin.math.cos(lat2) *
                kotlin.math.sin(dLon / 2).let { it * it }
            return 6371008.8 * 2.0 * kotlin.math.asin(kotlin.math.sqrt(h.coerceIn(0.0, 1.0)))
        }
        val coords = geometry.coordinates
        for (i in 1 until coords.size) total += segment(coords[i - 1], coords[i])
        return total
    }

    private fun geometryAreaSquareMeters(geometry: Geometry): Double {
        if (geometry !is org.locationtech.jts.geom.Polygon && geometry !is org.locationtech.jts.geom.MultiPolygon) return 0.0
        fun ringArea(ring: Array<Coordinate>): Double {
            if (ring.size < 4) return 0.0
            val rad = Math.PI / 180.0; var sum = 0.0
            for (i in 0 until ring.size - 1) {
                val lon1 = ring[i].x * rad; val lon2 = ring[i + 1].x * rad
                val lat1 = ring[i].y * rad; val lat2 = ring[i + 1].y * rad
                sum += (lon2 - lon1) * (2.0 + kotlin.math.sin(lat1) + kotlin.math.sin(lat2))
            }
            return kotlin.math.abs(sum * 6371008.8 * 6371008.8 / 2.0)
        }
        fun polygonArea(poly: org.locationtech.jts.geom.Polygon): Double {
            var area = ringArea(poly.exteriorRing.coordinates)
            for (i in 0 until poly.numInteriorRing) area -= ringArea(poly.getInteriorRingN(i).coordinates)
            return area.coerceAtLeast(0.0)
        }
        return when (geometry) {
            is org.locationtech.jts.geom.Polygon -> polygonArea(geometry)
            is org.locationtech.jts.geom.MultiPolygon -> (0 until geometry.numGeometries).sumOf { polygonArea(geometry.getGeometryN(it) as org.locationtech.jts.geom.Polygon) }
            else -> 0.0
        }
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
                pushUndo()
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
        pushUndo()
        layers[selectedLayer].features.removeAt(selectedFeature); active = selectedLayer
        selectedFeature = -1; render(); refresh(); status.text = "Selected feature deleted"
    }

    private fun deleteFeature() {
        if (layers.isEmpty() || layers[active].features.isEmpty()) { message("No feature to delete"); return }
        menu("Delete feature from ${layers[active].name}", layers[active].features.mapIndexed { i, f -> "${i + 1}: ${f.geometry.geometryType} ${f.attributes}" }) {
            pushUndo()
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
        mode = if (editSessionActive) "Select" else null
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
        val providerOrder = if (hasFine) listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            else listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        val enabled = providerOrder.filter { candidate ->
            runCatching { manager.isProviderEnabled(candidate) }.getOrDefault(false)
        }
        if (enabled.isEmpty()) { message("Enable GPS or network location on the device, then try again."); return }
        // First use the best cached fix so the map responds immediately; do not block on a cold GPS fix.
        val cached = enabled.mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
        if (cached != null) {
            locationFix(cached)
            status.text = "Showing last known location • updating in background…"
        } else status.text = "Getting device location…"
        // Request a fresh network/GPS fix asynchronously; the cached location above is already shown.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val provider = enabled.first()
            try {
                manager.getCurrentLocation(provider, null, ContextCompat.getMainExecutor(this)) { location ->
                    if (location != null && (cached == null || location.time >= cached.time)) locationFix(location)
                    else if (cached == null) useLastKnownLocation(manager, provider)
                }
            } catch (e: SecurityException) { if (cached == null) status.text = "Location permission is required" }
        } else if (cached == null) {
            try {
                manager.requestSingleUpdate(enabled.first(), object : LocationListener {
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

    private fun zoomToImportedLayer(layer: GisLayer) {
        val envelope=layer.features.mapNotNull { it.geometry.envelopeInternal.takeIf { env -> !env.isNull && env.minX.isFinite() && env.maxX.isFinite() && env.minY.isFinite() && env.maxY.isFinite() } }
            .reduceOrNull { a,b -> a.expandToInclude(b); a } ?: return
        val span=maxOf(envelope.width,envelope.height)
        if(span<1e-8) map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng((envelope.minY + envelope.maxY) / 2.0,(envelope.minX + envelope.maxX) / 2.0),15.0))
        else {
            val bounds=LatLngBounds.from(envelope.maxY,envelope.maxX,envelope.minY,envelope.minX)
            map?.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds,70))
        }
    }

    /**
     * Re-render visible source rasters at a higher source-derived resolution after zooming in.
     * The first fit-to-raster camera position is the baseline; each full zoom level doubles
     * the preview dimension, capped at 8192 to keep Android memory use bounded.
     */
    private fun refreshRasterResolutionForZoom() {
        val currentZoom = map?.cameraPosition?.zoom ?: return
        val candidates = rasters.filter { it.visible && it.sourcePath.isNotBlank() && File(it.sourcePath).isFile }
        candidates.forEach { raster ->
            if (!raster.baseDisplayZoom.isFinite()) {
                raster.baseDisplayZoom = currentZoom
                return@forEach
            }
            if (raster.isRenderingHigherResolution) return@forEach
            val zoomLevels = (currentZoom - raster.baseDisplayZoom).toInt().coerceIn(0, 1)
            val targetDimension = 4096 * (1 shl zoomLevels)
            if (targetDimension <= raster.renderMaxDimension) return@forEach

            raster.isRenderingHigherResolution = true
            Thread {
                val output = File(cacheDir, "${raster.id}_adaptive_${targetDimension}_${System.currentTimeMillis()}.png")
                try {
                    GdalEngine.renderRaster(
                        raster.sourcePath, output.absolutePath, raster.band, raster.renderer,
                        raster.colorRamp, raster.reverseRamp, raster.customColorRamp, raster.classCount,
                        targetDimension, raster.redBand, raster.greenBand, raster.blueBand, raster.classBreaks
                    )
                    runOnUiThread {
                        raster.isRenderingHigherResolution = false
                        if (rasters.any { it.id == raster.id } && output.isFile) {
                            val previousPreview = File(raster.pngPath)
                            raster.pngPath = output.absolutePath
                            raster.renderMaxDimension = targetDimension
                            render()
                            previousPreview.delete()
                            status.text = "Raster refreshed • ${targetDimension} px adaptive preview"
                        } else {
                            output.delete()
                        }
                    }
                } catch (error: Exception) {
                    output.delete()
                    runOnUiThread {
                        raster.isRenderingHigherResolution = false
                        status.text = "Adaptive raster refresh failed • ${error.message ?: "GDAL error"}"
                    }
                }
            }.start()
        }
    }

    private fun zoomRaster(raster: GisRasterLayer) {
        // Reset the adaptive-render baseline so the fitted raster extent becomes zoom level zero.
        raster.baseDisplayZoom = Double.NaN
        val north = maxOf(raster.topLeftLat, raster.topRightLat, raster.bottomRightLat, raster.bottomLeftLat)
        val south = minOf(raster.topLeftLat, raster.topRightLat, raster.bottomRightLat, raster.bottomLeftLat)
        val east = maxOf(raster.topLeftLon, raster.topRightLon, raster.bottomRightLon, raster.bottomLeftLon)
        val west = minOf(raster.topLeftLon, raster.topRightLon, raster.bottomRightLon, raster.bottomLeftLon)
        map?.animateCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(north, east, south, west), 50))
    }


    private fun showVectorProcessingDialog(
        title: String,
        needsSecondInput: Boolean = false,
        outputDefault: String,
        parameterLabel: String? = null,
        parameterOptions: List<String> = emptyList(),
        numericDefault: String? = null,
        execute: (GisLayer, GisLayer?, String, String?, Int) -> GisLayer
    ) {
        if (layers.isEmpty()) { message("Load a vector layer first"); return }
        if (needsSecondInput && layers.size < 2) { message("$title requires at least two vector layers"); return }

        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(4)) }
        fun addLabel(label: String) {
            panel.addView(TextView(this).apply {
                text = label; textSize = 11f; setTypeface(null, 1); setTextColor(uiMuted)
                setPadding(0, dp(9), 0, dp(4))
            })
        }
        fun layerSpinner(prompt: String, excluded: Int? = null): Spinner {
            val choices = listOf(prompt) + layers.indices.filter { it != excluded }.map {
                "${layers[it].name}  •  ${layers[it].geometryType}  •  ${layers[it].features.size} features"
            }
            return Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, choices)
                setSelection(0)
            }
        }

        addLabel("INPUT LAYER")
        val inputSpinner = layerSpinner("— Select input layer —")
        panel.addView(inputSpinner, LinearLayout.LayoutParams(-1, dp(48)))

        var secondSpinner: Spinner? = null
        if (needsSecondInput) {
            addLabel(if (title == "Clip") "CLIP / MASK LAYER" else "SECOND INPUT LAYER")
            secondSpinner = layerSpinner("— Select second layer —")
            panel.addView(secondSpinner, LinearLayout.LayoutParams(-1, dp(48)))
        }

        var numericInput: EditText? = null
        var optionSpinner: Spinner? = null
        if (parameterLabel != null && numericDefault != null) {
            addLabel(parameterLabel)
            numericInput = EditText(this).apply {
                setText(numericDefault); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                setSingleLine(true); textSize = 14f; setTextColor(uiText); setPadding(dp(8), dp(5), dp(8), dp(5))
                setBackgroundColor(0xff304354.toInt())
            }
            panel.addView(numericInput, LinearLayout.LayoutParams(-1, dp(46)))
        } else if (parameterLabel != null && parameterOptions.isNotEmpty()) {
            addLabel(parameterLabel)
            optionSpinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, parameterOptions)
            }
            panel.addView(optionSpinner, LinearLayout.LayoutParams(-1, dp(48)))
        }

        addLabel("OUTPUT LAYER")
        val outputName = EditText(this).apply {
            setText(outputDefault); hint = "Output layer name"; setSingleLine(true); textSize = 14f
            setTextColor(uiText); setPadding(dp(8), dp(5), dp(8), dp(5)); setBackgroundColor(0xff304354.toInt())
        }
        panel.addView(outputName, LinearLayout.LayoutParams(-1, dp(46)))
        panel.addView(TextView(this).apply {
            text = "The result will be added to the current project as a new vector layer."
            textSize = 10f; setTextColor(uiMuted); setPadding(0, dp(7), 0, dp(2))
        })

        val dialog = AlertDialog.Builder(this).setTitle("$title • Parameters")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancel", null).setPositiveButton("Run", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val firstPosition = inputSpinner.selectedItemPosition
                if (firstPosition <= 0) { message("Select an input layer before running $title"); return@setOnClickListener }
                val firstIndex = firstPosition - 1
                val secondIndex = if (secondSpinner != null) {
                    val position = secondSpinner.selectedItemPosition
                    if (position <= 0) { message("Select the second input layer before running $title"); return@setOnClickListener }
                    val available = layers.indices.filter { it != firstIndex }
                    available.getOrNull(position - 1) ?: run {
                        message("Invalid second input layer"); return@setOnClickListener
                    }
                } else null
                val name = outputName.text.toString().trim()
                if (name.isBlank()) { message("Enter an output layer name"); return@setOnClickListener }
                val parameter = numericInput?.text?.toString()?.trim() ?: optionSpinner?.selectedItemPosition?.toString()
                if (numericInput != null && (parameter.isNullOrBlank() || parameter.toDoubleOrNull() == null || parameter.toDouble() <= 0.0)) {
                    message("Enter a valid positive value for $parameterLabel"); return@setOnClickListener
                }
                try {
                    val result = execute(layers[firstIndex], secondIndex?.let { layers[it] }, name, parameter, optionSpinner?.selectedItemPosition ?: 0)
                    result.name = name
                    pushUndo()
                    layers.add(result); active = layers.lastIndex
                    selectedLayer = -1; selectedFeature = -1
                    render(); refresh()
                    status.text = "$title completed • $name • ${result.features.size} feature(s)"
                    dialog.dismiss()
                } catch (e: Exception) { message(e.message ?: "$title failed") }
            }
        }
        dialog.show()
    }

    private fun buffer() {
        showVectorProcessingDialog("Buffer", outputDefault = "Buffer_Output",
            parameterLabel = "BUFFER DISTANCE (METRES)", numericDefault = "100") { input, _, _, parameter, _ ->
            VectorAnalysis.buffer(input, parameter!!.toDouble())
        }
    }

    private fun clip() {
        showVectorProcessingDialog("Clip", needsSecondInput = true, outputDefault = "Clip_Output") { input, mask, _, _, _ ->
            require(mask != null) { "Select a clip mask layer" }
            require(mask.geometryType.contains("Polygon", true)) { "Clip mask must be a polygon layer" }
            VectorAnalysis.clip(input, mask)
        }
    }

    private fun merge() {
        showVectorProcessingDialog("Merge", needsSecondInput = true, outputDefault = "Merge_Output") { input, second, _, _, _ ->
            require(second != null) { "Select the second input layer" }
            VectorAnalysis.merge(input, second)
        }
    }

    private fun reproject() {
        showVectorProcessingDialog("Reproject", outputDefault = "Reproject_Output",
            parameterLabel = "TARGET COORDINATE SYSTEM", parameterOptions = listOf("EPSG:3857", "EPSG:4326")) { input, _, _, _, choice ->
            VectorAnalysis.reproject(input, if (choice == 0) "EPSG:3857" else "EPSG:4326")
        }
    }

    private fun vectorColorExpression(layer: GisLayer, fallback: String): Expression {
        val sym = layer.symbology
        if (fallback.equals("#00000000", true)) return Expression.color(Color.TRANSPARENT)
        if (sym.renderer == 0 || sym.attributeField.isBlank()) return Expression.color(Color.parseColor(fallback))
        val field = sym.attributeField
        val values = layer.features.mapNotNull { it.attributes[field]?.takeIf { v -> v.isNotBlank() } }.distinct()
        val rampColors = vectorRampColors(sym.colorRamp, sym.customColorRamp)
        if (sym.renderer == 1) {
            val args = mutableListOf<Expression>(Expression.get(field))
            values.take(12).forEachIndexed { index, value ->
                args.add(Expression.literal(value))
                args.add(Expression.color(Color.parseColor(rampColors[index % rampColors.size])))
            }
            args.add(Expression.color(Color.parseColor(fallback)))
            return Expression("match", *args.toTypedArray())
        }
        val numeric = layer.features.mapNotNull { it.attributes[field]?.toDoubleOrNull()?.takeIf { value -> value.isFinite() } }
        if (numeric.isEmpty()) return Expression.color(Color.parseColor(fallback))
        val min = numeric.minOrNull() ?: return Expression.color(Color.parseColor(fallback))
        val max = numeric.maxOrNull() ?: return Expression.color(Color.parseColor(fallback))
        if (max <= min) return Expression.color(Color.parseColor(rampColors.last()))
        val breaks = vectorClassificationBreaks(numeric, sym.classCount, sym.classificationMethod, sym.manualBreaks)
        val args = mutableListOf<Expression>(Expression.color(Color.parseColor(rampColors.first())))
        breaks.forEachIndexed { index, threshold ->
            val classPosition = (index + 1).toFloat() / (breaks.size + 1).toFloat()
            val colorIndex = (classPosition * (rampColors.size - 1)).toInt().coerceIn(rampColors.indices)
            args.add(Expression.literal(threshold))
            args.add(Expression.color(Color.parseColor(rampColors[colorIndex])))
        }
        return Expression("step", Expression("to-number", Expression.get(field)), *args.toTypedArray())
    }

    private fun vectorClassificationBreaks(
        values: List<Double>,
        requestedClasses: Int,
        method: String,
        manualBreakText: String
    ): List<Double> {
        val sorted = values.filter { it.isFinite() }.sorted()
        if (sorted.size < 2 || sorted.first() >= sorted.last()) return emptyList()
        val classes = requestedClasses.coerceIn(2, 20)
        val min = sorted.first()
        val max = sorted.last()
        return when (method) {
            "Quantile" -> (1 until classes).map { classIndex ->
                val position = classIndex.toDouble() * (sorted.size - 1) / classes
                val lower = position.toInt().coerceIn(0, sorted.lastIndex)
                val upper = (lower + 1).coerceAtMost(sorted.lastIndex)
                sorted[lower] + (sorted[upper] - sorted[lower]) * (position - lower)
            }.distinct().sorted()
            "Natural Breaks (Jenks)" -> jenksBreaks(sorted, classes)
            "Standard Deviation" -> {
                val mean = sorted.average()
                val variance = sorted.sumOf { value -> (value - mean).pow(2) } / sorted.size.toDouble()
                val standardDeviation = kotlin.math.sqrt(variance)
                (1 until classes).map { index -> mean + (index - classes / 2.0) * standardDeviation }
                    .distinct().sorted()
            }
            "Manual Interval" -> manualBreakText.split(",").mapNotNull { it.trim().toDoubleOrNull() }
                .filter { it.isFinite() && it > min && it < max }.distinct().sorted()
            else -> (1 until classes).map { index -> min + (max - min) * index / classes }
        }
    }

    private fun jenksBreaks(sortedValues: List<Double>, requestedClasses: Int): List<Double> {
        // Cap the dynamic-programming input to keep large vector layers responsive.
        val sorted = if (sortedValues.size <= 512) sortedValues else
            List(512) { index -> sortedValues[(index.toLong() * (sortedValues.lastIndex) / 511L).toInt()] }
        val n = sorted.size
        val k = requestedClasses.coerceIn(2, n)
        val lower = Array(n + 1) { IntArray(k + 1) }
        val variance = Array(n + 1) { DoubleArray(k + 1) { Double.POSITIVE_INFINITY } }
        for (classes in 1..k) {
            lower[1][classes] = 1
            variance[1][classes] = 0.0
        }
        for (length in 2..n) {
            var sum = 0.0
            var sumSquares = 0.0
            for (window in 1..length) {
                val start = length - window + 1
                val value = sorted[start - 1]
                sum += value
                sumSquares += value * value
                val withinClassVariance = sumSquares - sum * sum / window.toDouble()
                if (start > 1) {
                    for (classIndex in 2..k) {
                        val candidate = withinClassVariance + variance[start - 1][classIndex - 1]
                        if (candidate < variance[length][classIndex]) {
                            lower[length][classIndex] = start
                            variance[length][classIndex] = candidate
                        }
                    }
                }
            }
            lower[length][1] = 1
            variance[length][1] = sumSquares - sum * sum / length.toDouble()
        }
        val breaks = mutableListOf<Double>()
        var cursor = n
        for (classIndex in k downTo 2) {
            val start = lower[cursor][classIndex].coerceIn(1, cursor)
            if (start > 1) breaks.add(sorted[start - 2])
            cursor = (start - 1).coerceAtLeast(1)
        }
        return breaks.distinct().sorted()
    }

    private fun vectorRampColors(index: Int, customColors: List<String> = emptyList()): List<String> = when (index) {
        0 -> listOf("#9E0142", "#D53E4F", "#F46D43", "#ABDDA4", "#3288BD")
        1 -> listOf("#440154", "#3B528B", "#21918C", "#5EC962", "#FDE725")
        2 -> listOf("#2850A0", "#1E96BE", "#469650", "#BEAA5A", "#F5F5EB")
        3 -> listOf("#0D0887", "#7E03A8", "#CC4778", "#F89540", "#F0F921")
        5 -> customColors.takeIf { it.size >= 2 } ?: listOf("#440154", "#FDE725")
        else -> listOf("#313695", "#4575B4", "#FFFFBF", "#F46D43", "#A50026")
    }

    private fun addPalettePreview(container: LinearLayout, colors: List<String>): LinearLayout {
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), dp(3), dp(2), dp(3))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xfff4f6f8.toInt())
                setStroke(dp(1), 0xffc7d0d8.toInt())
                cornerRadius = dp(5).toFloat()
            }
        }
        colors.forEach { color ->
            strip.addView(View(this).apply {
                setBackgroundColor(Color.parseColor(color))
                contentDescription = color
            }, LinearLayout.LayoutParams(0, dp(22), 1f))
        }
        container.addView(strip, LinearLayout.LayoutParams(-1, dp(32)).apply {
            topMargin = dp(2); bottomMargin = dp(5)
        })
        return strip
    }

    private fun showColorPalettePicker(currentColor: String, onPick: (String) -> Unit) {
        val presets=listOf(
            "#FFFFFF","#D9D9D9","#808080","#202020","#000000",
            "#F44336","#E91E63","#9C27B0","#673AB7","#3F51B5",
            "#2196F3","#03A9F4","#00BCD4","#009688","#4CAF50",
            "#8BC34A","#CDDC39","#FFEB3B","#FFC107","#FF9800",
            "#795548","#607D8B","#0B3D91","#00695C","#7B1FA2"
        )
        var hsv=FloatArray(3)
        Color.colorToHSV(Color.parseColor(currentColor),hsv)
        val content=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(14),dp(8),dp(14),dp(8)); setBackgroundColor(uiPanel) }
        val preview=View(this).apply { background=rounded(Color.HSVToColor(hsv),dp(8)) }
        content.addView(preview,LinearLayout.LayoutParams(-1,dp(38)))
        content.addView(TextView(this).apply { text="COLOR WHEEL";textSize=11f;setTextColor(uiMuted);setPadding(0,dp(8),0,dp(4)) })
        val wheel=object:View(this) {
            val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            val bounds=android.graphics.RectF()
            override fun onDraw(canvas:android.graphics.Canvas) {
                super.onDraw(canvas)
                val cx=width/2f; val cy=height/2f; val radius=(minOf(width,height)/2f-dp(12))
                paint.style=android.graphics.Paint.Style.STROKE;paint.strokeWidth=dp(28).toFloat()
                paint.shader=android.graphics.SweepGradient(cx,cy,intArrayOf(
                    Color.RED,Color.MAGENTA,Color.BLUE,Color.CYAN,Color.GREEN,Color.YELLOW,Color.RED
                ),null)
                canvas.drawCircle(cx,cy,radius-dp(14),paint);paint.shader=null
                val angle=Math.toRadians(hsv[0].toDouble())
                val sx=cx+ kotlin.math.cos(angle).toFloat()*(radius-dp(14))
                val sy=cy+ kotlin.math.sin(angle).toFloat()*(radius-dp(14))
                paint.style=android.graphics.Paint.Style.FILL;paint.color=Color.WHITE
                canvas.drawCircle(sx,sy,dp(8).toFloat(),paint);paint.color=Color.BLACK
                paint.style=android.graphics.Paint.Style.STROKE;paint.strokeWidth=dp(2).toFloat()
                canvas.drawCircle(sx,sy,dp(8).toFloat(),paint)
            }
            override fun onTouchEvent(event:android.view.MotionEvent):Boolean {
                if(event.action==android.view.MotionEvent.ACTION_DOWN||event.action==android.view.MotionEvent.ACTION_MOVE) {
                    val dx=event.x-width/2f;val dy=event.y-height/2f
                    hsv[0]=((Math.toDegrees(kotlin.math.atan2(dy.toDouble(),dx.toDouble()))+360.0)%360.0).toFloat()
                    preview.setBackgroundColor(Color.HSVToColor(hsv));invalidate();return true
                }
                return true
            }
        }
        content.addView(wheel,LinearLayout.LayoutParams(-1,dp(190)))
        fun slider(label:String,index:Int) {
            content.addView(TextView(this).apply{text=label;textSize=10f;setTextColor(uiMuted)})
            content.addView(SeekBar(this).apply {
                max=1000;progress=(hsv[index]*1000).toInt().coerceIn(0,1000)
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seek:SeekBar?,value:Int,fromUser:Boolean) {
                        hsv[index]=value/1000f;preview.setBackgroundColor(Color.HSVToColor(hsv));wheel.invalidate()
                    }
                    override fun onStartTrackingTouch(seek:SeekBar?) {}
                    override fun onStopTrackingTouch(seek:SeekBar?) {}
                })
            })
        }
        slider("SATURATION",1);slider("BRIGHTNESS",2)
        content.addView(TextView(this).apply{text="READY-MADE PALETTE";textSize=11f;setTextColor(uiMuted);setPadding(0,dp(8),0,dp(4))})
        presets.chunked(5).forEach { rowColors ->
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
            rowColors.forEach { color ->
                row.addView(View(this).apply {
                    background=rounded(Color.parseColor(color),dp(5));isClickable=true
                    setOnClickListener { hsv=FloatArray(3).also { Color.colorToHSV(Color.parseColor(color),it) };preview.setBackgroundColor(Color.parseColor(color));wheel.invalidate() }
                },LinearLayout.LayoutParams(0,dp(34),1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})
            }
            content.addView(row)
        }
        AlertDialog.Builder(this).setTitle("Choose custom color").setView(ScrollView(this).apply{addView(content)})
            .setNeutralButton("No Color") { _, _ -> onPick("#00000000") }
            .setNegativeButton("Cancel",null).setPositiveButton("Apply color") { _,_ -> onPick(String.format(Locale.US,"#%06X",0xFFFFFF and Color.HSVToColor(hsv))) }.show()
    }

    private fun showCustomRampEditor(initialColors: List<String>, onApply: (List<String>) -> Unit) {
        val colors = initialColors.toMutableList().ifEmpty { mutableListOf("#440154", "#FDE725") }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(uiPanel)
        }
        val previewBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val stopsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(TextView(this).apply {
            text = "CUSTOM COLOR RAMP"; textSize = 11f; setTypeface(null, 1)
            setTextColor(uiMuted); setPadding(0, dp(4), 0, dp(4))
        })
        panel.addView(previewBox, LinearLayout.LayoutParams(-1, dp(38)))
        panel.addView(TextView(this).apply {
            text = "COLOR STOPS • evenly spaced from minimum to maximum value"
            textSize = 10f; setTypeface(null, 1); setTextColor(uiMuted)
            setPadding(0, dp(12), 0, dp(5))
        })
        panel.addView(stopsBox)
        fun updatePreview() {
            previewBox.removeAllViews()
            val strip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = rounded(0xffdce3e9.toInt(), dp(5))
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            colors.forEach { color ->
                strip.addView(View(this).apply { setBackgroundColor(Color.parseColor(color)) },
                    LinearLayout.LayoutParams(0, dp(28), 1f))
            }
            previewBox.addView(strip)
        }
        var renderStops: () -> Unit = {}
        fun editStop(index: Int) {
            showColorPalettePicker(colors[index]) { selectedColor ->
                colors[index] = selectedColor
                updatePreview()
                renderStops()
            }
        }
        renderStops = {
            stopsBox.removeAllViews()
            colors.forEachIndexed { index, color ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(3), 0, dp(3))
                }
                row.addView(TextView(this).apply {
                    text = "Stop ${index + 1}"; textSize = 12f; setTextColor(uiText)
                }, LinearLayout.LayoutParams(0, dp(40), 1f))
                val swatch = TextView(this).apply {
                    text = ""
                    gravity = Gravity.CENTER
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(Color.parseColor(color))
                        setStroke(dp(1), 0xffaeb8c2.toInt())
                        cornerRadius = dp(5).toFloat()
                    }
                    setOnClickListener { editStop(index) }
                    contentDescription = "Tap to choose a color from the palette"
                }
                row.addView(swatch, LinearLayout.LayoutParams(dp(48), dp(36)))
                row.addView(smallButton("Choose color") { editStop(index) })
                row.addView(smallButton("×") {
                    if (colors.size > 2) {
                        colors.removeAt(index); renderStops(); updatePreview()
                    } else message("A color ramp needs at least two color stops.")
                })
                stopsBox.addView(row)
            }
        }
        panel.addView(smallButton("+ Add color stop") {
            if (colors.size >= 12) message("A custom ramp can contain up to 12 color stops.")
            else {
                colors.add("#FFFFFF")
                renderStops(); updatePreview()
            }
        }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(7) })
        updatePreview()
        renderStops()
        val dialog = AlertDialog.Builder(this).setTitle("Customize Color Ramp")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancel", null).setPositiveButton("Apply ramp", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (colors.size < 2) {
                    message("Add at least two color stops.")
                    return@setOnClickListener
                }
                onApply(colors.toList())
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showVectorSymbology(layer: GisLayer) {
        val sym = layer.symbology
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
            setBackgroundColor(uiPanel)
        }
        fun heading(label: String) {
            panel.addView(TextView(this).apply {
                text = label.uppercase(Locale.ROOT); textSize = 11f; setTextColor(0xff9db5c8.toInt())
                setTypeface(null, 1); setPadding(0, dp(9), 0, dp(3))
            })
        }
        fun spinner(label: String, items: List<String>, selected: Int): Spinner {
            heading(label)
            return Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
                setSelection(selected.coerceIn(items.indices))
            }.also { panel.addView(it, LinearLayout.LayoutParams(-1, dp(42))) }
        }
        val geometry = layer.geometryType.lowercase(Locale.ROOT)
        val isPoint = geometry.contains("point")
        val isPolygon = geometry.contains("polygon")
        val renderer = spinner("Primary symbology", listOf("Single Symbol", "Unique Values", "Graduated Colors"), sym.renderer)
        val fields = layer.features.flatMap { it.attributes.keys }.distinct().ifEmpty { listOf("(No attributes)") }
        val field = spinner(if (sym.renderer == 2) "Value field (numeric)" else "Value field", fields,
            fields.indexOf(sym.attributeField).coerceAtLeast(0))
        val classificationMethods = listOf("Equal Interval", "Quantile", "Natural Breaks (Jenks)", "Standard Deviation", "Manual Interval")
        val classificationMethod = spinner("Classification method", classificationMethods,
            classificationMethods.indexOf(sym.classificationMethod).coerceAtLeast(0))
        heading("Number of classes (2–20)")
        val classCountInput = EditText(this).apply {
            setText(sym.classCount.toString()); hint = "Enter class count"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true); textSize = 14f; setTextColor(uiText)
            setPadding(dp(8), dp(5), dp(8), dp(5)); setBackgroundColor(0xff304354.toInt())
        }
        panel.addView(classCountInput, LinearLayout.LayoutParams(-1, dp(44)))
        heading("Manual class breaks • comma-separated")
        val manualBreaksInput = EditText(this).apply {
            setText(sym.manualBreaks); hint = "Example: 10, 25, 50, 100"
            setSingleLine(true); textSize = 13f; setTextColor(uiText)
            setPadding(dp(8), dp(5), dp(8), dp(5)); setBackgroundColor(0xff304354.toInt())
        }
        panel.addView(manualBreaksInput, LinearLayout.LayoutParams(-1, dp(44)))
        fun updateClassificationControls() {
            val graduated = renderer.selectedItemPosition == 2
            classificationMethod.isEnabled = graduated
            classCountInput.isEnabled = graduated
            manualBreaksInput.isEnabled = graduated && classificationMethod.selectedItemPosition == 4
        }
        updateClassificationControls()
        classificationMethod.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                manualBreaksInput.isEnabled = renderer.selectedItemPosition == 2 && position == 4
            }
        }
        val ramps = listOf("Spectral", "Viridis", "Terrain", "Plasma", "RdYlBu", "Custom…")
        var customRampColors = sym.customColorRamp.toList()
        val ramp = spinner("Color scheme", ramps, sym.colorRamp)
        val vectorRampPreview = addPalettePreview(panel, vectorRampColors(sym.colorRamp, customRampColors))
        fun updateVectorRampPreview(position: Int) {
            vectorRampPreview.removeAllViews()
            vectorRampColors(position, customRampColors).forEach { color ->
                vectorRampPreview.addView(View(this@MainActivity).apply { setBackgroundColor(Color.parseColor(color)) },
                    LinearLayout.LayoutParams(0, dp(22), 1f))
            }
        }
        ramp.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateVectorRampPreview(position)
            }
        }
        panel.addView(smallButton("Customize color ramp…") {
            showCustomRampEditor(customRampColors) { edited ->
                customRampColors = edited
                ramp.setSelection(5)
                updateVectorRampPreview(5)
            }
        }, LinearLayout.LayoutParams(-1, dp(40)))
        var selectedBaseColor=if(isPoint) sym.pointColor else if(isPolygon) sym.fillColor else sym.lineColor
        var selectedOutlineColor=sym.outlineColor
        fun colorControl(title:String, initial:String, onChange:(String)->Unit):View {
            var currentColor=initial
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            row.addView(TextView(this).apply{text=title;textSize=12f;setTextColor(uiText)},LinearLayout.LayoutParams(0,dp(44),1f))
            val swatch=TextView(this).apply {
                gravity=Gravity.CENTER
                textSize=9f
                setTextColor(0xff263442.toInt())
                text = if (currentColor.equals("#00000000", true)) "No Color" else ""
                background=rounded(if (currentColor.equals("#00000000", true)) 0xffe4e8ec.toInt() else Color.parseColor(currentColor),dp(7))
            }
            row.addView(swatch,LinearLayout.LayoutParams(dp(62),dp(34)).apply{rightMargin=dp(8)})
            row.addView(smallButton("Color wheel") {
                showColorPalettePicker(currentColor) { color ->
                    currentColor=color
                    val transparent = color.equals("#00000000", true)
                    swatch.text = if (transparent) "No Color" else ""
                    swatch.setBackgroundColor(if (transparent) 0xffe4e8ec.toInt() else Color.parseColor(color))
                    onChange(color)
                }
            })
            return row
        }
        panel.addView(colorControl(if(isPoint) "Marker fill" else if(isPolygon) "Polygon fill" else "Line color",selectedBaseColor) { selectedBaseColor=it })
        panel.addView(colorControl("Outline / stroke color",selectedOutlineColor) { selectedOutlineColor=it })
        heading("Opacity • ${(sym.opacity * 100).toInt()}%")
        val opacity = SeekBar(this).apply { max = 100; progress = (sym.opacity * 100).toInt() }
        panel.addView(opacity, LinearLayout.LayoutParams(-1, dp(36)))
        heading(if (isPoint) "Marker size" else "Line width")
        val thickness = SeekBar(this).apply {
            max = 30
            progress = if (isPoint) (sym.pointSize * 2).toInt().coerceIn(1, 30) else (sym.lineWidth * 2).toInt().coerceIn(1, 30)
        }
        panel.addView(thickness, LinearLayout.LayoutParams(-1, dp(36)))
        val outlineRow = TextView(this).apply {
            text = if (isPolygon) "Polygon outline enabled" else if (isPoint) "Marker outline enabled" else "Stroke styling enabled"
            textSize = 11f; setTextColor(uiText); setPadding(0, dp(4), 0, dp(4))
        }
        panel.addView(outlineRow)
        renderer.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                field.isEnabled = position != 0
                ramp.isEnabled = position != 0
                updateClassificationControls()
            }
        }
        val dialog = AlertDialog.Builder(this).setTitle("Symbology  /  ${layer.name}")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancel", null).setNeutralButton("Reset", null)
            .setPositiveButton("Apply", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val chosenRenderer = renderer.selectedItemPosition
                val chosenField = if (chosenRenderer == 0 || fields.firstOrNull() == "(No attributes)") "" else field.selectedItem.toString()
                val enteredClassCount = classCountInput.text.toString().trim().toIntOrNull()
                val chosenMethod = classificationMethod.selectedItem.toString()
                val enteredManualBreaks = manualBreaksInput.text.toString().trim()
                if (chosenRenderer == 2) {
                    if (enteredClassCount == null || enteredClassCount !in 2..20) {
                        message("Enter a class number between 2 and 20.")
                        return@setOnClickListener
                    }
                    val numericValues = layer.features.mapNotNull { it.attributes[chosenField]?.toDoubleOrNull()?.takeIf { value -> value.isFinite() } }
                    if (numericValues.size < 2 || numericValues.minOrNull() == numericValues.maxOrNull()) {
                        message("Graduated Colors requires at least two different numeric values in the selected field.")
                        return@setOnClickListener
                    }
                    if (chosenMethod == "Manual Interval") {
                        val tokens = enteredManualBreaks.split(",").map { it.trim() }
                        val parsed = tokens.map { it.toDoubleOrNull() }
                        val breaks = parsed.filterNotNull()
                        val minValue = numericValues.minOrNull()!!
                        val maxValue = numericValues.maxOrNull()!!
                        if (tokens.size != enteredClassCount - 1 || parsed.any { it == null } ||
                            breaks.size != enteredClassCount - 1 || breaks != breaks.sorted() ||
                            breaks.distinct().size != breaks.size || breaks.any { it <= minValue || it >= maxValue }) {
                            message("Enter exactly ${enteredClassCount - 1} increasing break values, each between the field minimum and maximum.")
                            return@setOnClickListener
                        }
                    }
                }
                pushUndo()
                sym.renderer = chosenRenderer
                sym.attributeField = chosenField
                sym.colorRamp = ramp.selectedItemPosition
                if (chosenRenderer == 2) {
                    sym.classCount = enteredClassCount ?: sym.classCount
                    sym.classificationMethod = chosenMethod
                    sym.manualBreaks = enteredManualBreaks
                }
                sym.customColorRamp = customRampColors
                if (isPoint) sym.pointColor = selectedBaseColor else if (isPolygon) sym.fillColor = selectedBaseColor else sym.lineColor = selectedBaseColor
                sym.outlineColor = selectedOutlineColor
                sym.opacity = opacity.progress / 100f
                if (isPoint) sym.pointSize = (thickness.progress.coerceAtLeast(1) / 2f)
                else sym.lineWidth = (thickness.progress.coerceAtLeast(1) / 2f)
                render(); refresh()
                status.text = "${layer.name} • ${listOf("Single Symbol", "Unique Values", "Graduated Colors")[sym.renderer]} applied"
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                pushUndo()
                sym.renderer = 0; sym.attributeField = ""; sym.colorRamp = 0; sym.classCount = 5
                sym.classificationMethod = "Equal Interval"; sym.manualBreaks = ""
                sym.fillColor = "#70A7D8"; sym.lineColor = "#1769AA"; sym.pointColor = "#D65B48"
                sym.outlineColor = "#233746"; sym.opacity = 0.32f; sym.lineWidth = 2.5f; sym.pointSize = 5f
                dialog.dismiss(); render(); refresh()
            }
        }
        dialog.show()
    }

    private fun chooseRasterSymbology() {
        if (rasters.isEmpty()) { message("Load a raster first"); return }
        menu("Choose raster • Symbology", rasters.map { it.name }) { index -> showRasterSymbology(rasters[index]) }
    }

    private fun showToolProgress(label: String) {
        runOnUiThread {
            if (::toolProgressView.isInitialized) {
                toolProgressLabel.text = label
                toolProgressView.visibility = View.VISIBLE
            }
        }
    }

    private fun hideToolProgress() {
        runOnUiThread {
            if (::toolProgressView.isInitialized) toolProgressView.visibility = View.GONE
        }
    }

    private fun showRasterSymbology(raster: GisRasterLayer) {
        if (raster.sourcePath.isBlank() || !File(raster.sourcePath).exists()) {
            message("Original raster source is unavailable. Re-add the source raster."); return
        }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(4)) }
        panel.setBackgroundColor(Color.WHITE)
        val dialogText = 0xff243342.toInt()
        val dialogMuted = 0xff526575.toInt()
        fun heading(text: String) {
            panel.addView(TextView(this).apply {
                this.text = text; textSize = 12f; setTextColor(dialogMuted); setTypeface(null, 1)
                setPadding(0, dp(8), 0, dp(3))
            })
        }
        fun spinner(label: String, values: List<String>, selected: Int): Spinner {
            heading(label)
            val adapter = object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_spinner_item, values) {
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                    return (super.getView(position, convertView, parent) as TextView).apply {
                        setTextColor(dialogText); textSize = 14f; setPadding(dp(8), dp(6), dp(8), dp(6))
                    }
                }
                override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                    return (super.getDropDownView(position, convertView, parent) as TextView).apply {
                        setTextColor(dialogText); textSize = 14f; setBackgroundColor(Color.WHITE)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                    }
                }
            }.also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            return Spinner(this).apply { this.adapter = adapter; setSelection(selected.coerceIn(values.indices)) }
                .also { panel.addView(it, LinearLayout.LayoutParams(-1, dp(44))) }
        }

        val bandCount = runCatching {
            GdalEngine.inspect(raster.sourcePath).lineSequence()
                .firstOrNull { it.startsWith("Bands:") }?.substringAfter(":")?.trim()?.toInt() ?: 1
        }.getOrDefault(1).coerceAtLeast(1)
        val hasRgbBands = bandCount >= 3
        val rendererOptions = if (hasRgbBands)
            listOf("Multiband RGB (automatic)", "Singleband pseudocolor", "Singleband grayscale", "Classify (Equal Interval)")
        else listOf("Singleband pseudocolor", "Singleband grayscale", "Classify (Equal Interval)")
        val rendererSelection = if (hasRgbBands) raster.renderer.coerceIn(0, 3) else (raster.renderer - 1).coerceIn(0, 2)
        val renderer = spinner("RENDERER", rendererOptions, rendererSelection)
        val band = spinner("BAND", (1..bandCount).map { "Band $it" }, raster.band - 1)
        val channelOptions = (1..bandCount).map { "Band $it" }
        val redChannel = spinner("RED CHANNEL", channelOptions, raster.redBand - 1)
        val greenChannel = spinner("GREEN CHANNEL", channelOptions, raster.greenBand - 1)
        val blueChannel = spinner("BLUE CHANNEL", channelOptions, raster.blueBand - 1)
        fun updateRgbControls() {
            val show = hasRgbBands && renderer.selectedItemPosition == 0
            listOf(redChannel, greenChannel, blueChannel).forEach { it.visibility = if (show) View.VISIBLE else View.GONE }
        }

        val classCounts = listOf(3, 5, 7, 9, 12)
        val classes = spinner("CLASSES", classCounts.map { it.toString() },
            classCounts.indexOf(raster.classCount).let { if (it < 0) 1 else it })
        heading("LEGEND DISPLAY")
        val classMode = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val classifyOnly = RadioButton(this).apply {
            id = View.generateViewId(); text = "Classify • numbers only"; textSize = 11f; setTextColor(dialogText)
        }
        val classified = RadioButton(this).apply {
            id = View.generateViewId(); text = "Classified • ranges + labels"; textSize = 11f; setTextColor(dialogText)
        }
        classMode.addView(classifyOnly, RadioGroup.LayoutParams(0, -2, 1f))
        classMode.addView(classified, RadioGroup.LayoutParams(0, -2, 1f))
        classMode.check(if (raster.classifiedLegend) classified.id else classifyOnly.id)
        panel.addView(classMode, LinearLayout.LayoutParams(-1, -2))

        val ramps = listOf("Gray", "Viridis", "Terrain", "Spectral", "Plasma", "Jet", "Custom…")
        val predefinedRasterRamps = listOf(
            listOf("#000000", "#FFFFFF"),
            listOf("#440154", "#3B528B", "#21918C", "#5EC962", "#FDE725"),
            listOf("#2850A0", "#1E96BE", "#469650", "#BEAA5A", "#F5F5EB"),
            listOf("#9E0142", "#D53E4F", "#F46D43", "#ABDDA4", "#3288BD"),
            listOf("#0D0887", "#7E03A8", "#CC4778", "#F89540", "#F0F921"),
            listOf("#000080", "#00FFFF", "#00FF00", "#FFFF00", "#800000")
        )
        var customRasterRampColors = raster.customColorRamp.toList()
        fun rasterColors(position: Int): List<String> =
            if (position == 6) customRasterRampColors else predefinedRasterRamps[position]
        fun classColor(index: Int, count: Int, palette: List<String>, reversed: Boolean): String {
            val colors = if (reversed) palette.reversed() else palette
            val colorIndex = (index.toFloat() / (count - 1).coerceAtLeast(1) * (colors.size - 1))
                .toInt().coerceIn(colors.indices)
            return colors[colorIndex]
        }
        val ramp = spinner("COLOR SCHEME", ramps, raster.colorRamp)
        val reverse = CheckBox(this).apply {
            text = "Reverse color ramp"; isChecked = raster.reverseRamp; setTextColor(dialogText)
        }
        val rasterRampPreview = addPalettePreview(panel,
            rasterColors(raster.colorRamp.coerceIn(ramps.indices)).let { if (reverse.isChecked) it.reversed() else it })
        panel.addView(reverse)
        val classBreaksPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(5), dp(4), dp(5))
        }
        panel.addView(classBreaksPanel, LinearLayout.LayoutParams(-1, -2))
        val minimumFields = mutableListOf<EditText>()
        val maximumFields = mutableListOf<EditText>()
        val labelFields = mutableListOf<EditText>()

        fun numericEdit(value: Double, hintText: String): EditText = EditText(this).apply {
            setText(String.format(Locale.US, "%.6f", value)); hint = hintText
            textSize = 10f; setTextColor(dialogText); setHintTextColor(dialogMuted); setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            setPadding(dp(4), 0, dp(4), 0)
        }
        fun defaultBreaks(count: Int): List<GisRasterClassBreak> {
            val minimum = raster.rasterMin.takeIf { it.isFinite() } ?: 0.0
            val maximum = raster.rasterMax.takeIf { it.isFinite() && it > minimum } ?: (minimum + 1.0)
            val span = maximum - minimum
            val palette = rasterColors(ramp.selectedItemPosition)
            return (0 until count).map { index ->
                val low = minimum + span * index / count
                val high = if (index == count - 1) maximum else minimum + span * (index + 1) / count
                GisRasterClassBreak(low, high, "Class ${index + 1}",
                    classColor(index, count, palette, reverse.isChecked))
            }
        }
        val initialCount = classes.selectedItem?.toString()?.toIntOrNull() ?: 5
        var workingBreaks: List<GisRasterClassBreak> =
            if (raster.classBreaks.size == initialCount) raster.classBreaks.toList() else defaultBreaks(initialCount)

        fun updateClassBreakPreview(reset: Boolean = false) {
            val classRenderer = if (hasRgbBands) renderer.selectedItemPosition == 3 else renderer.selectedItemPosition == 2
            val count = classes.selectedItem?.toString()?.toIntOrNull() ?: 5
            classes.visibility = if (classRenderer) View.VISIBLE else View.GONE
            classMode.visibility = if (classRenderer) View.VISIBLE else View.GONE
            classBreaksPanel.visibility = if (classRenderer) View.VISIBLE else View.GONE
            if (!classRenderer) return
            if (reset || workingBreaks.size != count) workingBreaks = defaultBreaks(count)
            val palette = rasterColors(ramp.selectedItemPosition)
            workingBreaks = workingBreaks.mapIndexed { index, item ->
                item.copy(color = classColor(index, count, palette, reverse.isChecked))
            }
            classBreaksPanel.removeAllViews()
            minimumFields.clear(); maximumFields.clear(); labelFields.clear()

            if (classifyOnly.isChecked) {
                workingBreaks.forEachIndexed { index, item ->
                    classBreaksPanel.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(3), 0, dp(3))
                        addView(View(this@MainActivity).apply { setBackgroundColor(Color.parseColor(item.color)) },
                            LinearLayout.LayoutParams(dp(20), dp(18)))
                        addView(TextView(this@MainActivity).apply {
                            text = "Class ${index + 1}"; textSize = 11f; setTextColor(dialogText)
                            setPadding(dp(8), 0, 0, 0)
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                    }, LinearLayout.LayoutParams(-1, dp(26)))
                }
            } else {
                classBreaksPanel.addView(TextView(this).apply {
                    text = "Edit class minimum, maximum and label. Keep ranges continuous and ordered."
                    textSize = 10f; setTextColor(dialogMuted); setPadding(0, 0, 0, dp(4))
                })
                workingBreaks.forEachIndexed { index, item ->
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    row.addView(TextView(this).apply {
                        text = (index + 1).toString(); textSize = 11f; setTextColor(dialogText); gravity = Gravity.CENTER
                    }, LinearLayout.LayoutParams(dp(22), dp(42)))
                    row.addView(View(this).apply { setBackgroundColor(Color.parseColor(item.color)) },
                        LinearLayout.LayoutParams(dp(12), dp(16)).apply { setMargins(0, 0, dp(4), 0) })
                    val low = numericEdit(item.minimum, "Min")
                    val high = numericEdit(item.maximum, "Max")
                    val label = EditText(this).apply {
                        setText(item.label); hint = "Label"; textSize = 10f
                        setTextColor(dialogText); setHintTextColor(dialogMuted); setSingleLine(true)
                        setPadding(dp(4), 0, dp(4), 0)
                    }
                    minimumFields.add(low); maximumFields.add(high); labelFields.add(label)
                    row.addView(low, LinearLayout.LayoutParams(0, dp(42), 0.9f))
                    row.addView(high, LinearLayout.LayoutParams(0, dp(42), 0.9f))
                    row.addView(label, LinearLayout.LayoutParams(0, dp(42), 1.25f))
                    classBreaksPanel.addView(row, LinearLayout.LayoutParams(-1, dp(42)))
                }
            }
        }

        renderer.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateRgbControls(); updateClassBreakPreview()
            }
        }
        classes.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateClassBreakPreview(true)
            }
        }
        classMode.setOnCheckedChangeListener { _, _ -> updateClassBreakPreview() }
        fun updateRasterRampPreview(position: Int) {
            rasterRampPreview.removeAllViews()
            val displayColors = rasterColors(position).let { if (reverse.isChecked) it.reversed() else it }
            displayColors.forEach { color ->
                rasterRampPreview.addView(View(this@MainActivity).apply { setBackgroundColor(Color.parseColor(color)) },
                    LinearLayout.LayoutParams(0, dp(22), 1f))
            }
        }
        ramp.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateRasterRampPreview(position); updateClassBreakPreview()
                // Selecting a color ramp must use a color renderer, not RGB/grayscale.
                if (hasRgbBands && (renderer.selectedItemPosition == 0 || renderer.selectedItemPosition == 2))
                    renderer.setSelection(1)
                else if (!hasRgbBands && renderer.selectedItemPosition == 1)
                    renderer.setSelection(0)
            }
        }
        panel.addView(smallButton("Customize color ramp…") {
            showCustomRampEditor(customRasterRampColors) { edited ->
                customRasterRampColors = edited; ramp.setSelection(6)
                updateRasterRampPreview(6); updateClassBreakPreview()
                if (hasRgbBands && (renderer.selectedItemPosition == 0 || renderer.selectedItemPosition == 2))
                    renderer.setSelection(1)
                else if (!hasRgbBands && renderer.selectedItemPosition == 1)
                    renderer.setSelection(0)
            }
        }, LinearLayout.LayoutParams(-1, dp(40)))
        reverse.setOnCheckedChangeListener { _, _ ->
            updateRasterRampPreview(ramp.selectedItemPosition); updateClassBreakPreview()
        }
        updateRgbControls()
        updateClassBreakPreview()

        val dialog = AlertDialog.Builder(this).setTitle("Raster Symbology • ${raster.name}")
            .setView(ScrollView(this).apply { addView(panel) }).setNegativeButton("Cancel", null)
            .setNeutralButton("Reset", null).setPositiveButton("Apply", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newRenderer = if (hasRgbBands) renderer.selectedItemPosition else renderer.selectedItemPosition + 1
                val newBand = band.selectedItemPosition + 1
                val newRamp = ramp.selectedItemPosition
                val newReverse = reverse.isChecked
                val newClassCount = classes.selectedItem.toString().toIntOrNull() ?: 5
                val newRedBand = (redChannel.selectedItemPosition + 1).coerceIn(1, bandCount)
                val newGreenBand = (greenChannel.selectedItemPosition + 1).coerceIn(1, bandCount)
                val newBlueBand = (blueChannel.selectedItemPosition + 1).coerceIn(1, bandCount)
                var finalBreaks = workingBreaks

                if (newRenderer == 3 && classified.isChecked) {
                    val edited = workingBreaks.mapIndexed { index, item ->
                        val low = minimumFields.getOrNull(index)?.text?.toString()?.trim()?.toDoubleOrNull()
                        val high = maximumFields.getOrNull(index)?.text?.toString()?.trim()?.toDoubleOrNull()
                        val label = labelFields.getOrNull(index)?.text?.toString()?.trim()
                        if (low == null || high == null || !low.isFinite() || !high.isFinite() ||
                            high <= low || label.isNullOrBlank()) {
                            message("Invalid Class ${index + 1}. Enter valid minimum, maximum and a non-empty label.")
                            return@setOnClickListener
                        }
                        item.copy(minimum = low, maximum = high, label = label)
                    }
                    for (index in 1 until edited.size) {
                        val previous = edited[index - 1]
                        val current = edited[index]
                        val tolerance = maxOf(1e-9,
                            maxOf(kotlin.math.abs(previous.maximum), kotlin.math.abs(current.minimum)) * 1e-9)
                        if (kotlin.math.abs(previous.maximum - current.minimum) > tolerance) {
                            message("Class ranges must be continuous and ordered. Check Class ${index} maximum and Class ${index + 1} minimum.")
                            return@setOnClickListener
                        }
                    }
                    if ((raster.rasterMin.isFinite() && edited.first().minimum > raster.rasterMin) ||
                        (raster.rasterMax.isFinite() && edited.last().maximum < raster.rasterMax)) {
                        message("The first and last class must cover the raster minimum and maximum.")
                        return@setOnClickListener
                    }
                    finalBreaks = edited
                }

                dialog.dismiss()
                status.text = "Applying raster symbology…"
                showToolProgress("Applying raster symbology")
                Thread {
                    try {
                        val output = File(cacheDir, "agis_" + raster.id + "_style_" + System.currentTimeMillis() + ".png")
                        val renderBreaks = if (newRenderer == 3) finalBreaks else emptyList()
                        val renderInfo = JSONObject(GdalEngine.renderRaster(
                            raster.sourcePath, output.absolutePath, newBand, newRenderer, newRamp, newReverse,
                            if (newRamp == 6) customRasterRampColors else emptyList(), newClassCount,
                            raster.renderMaxDimension, newRedBand, newGreenBand, newBlueBand, renderBreaks
                        ))
                        check(output.exists() && output.length() > 0L) { "GDAL did not create the styled raster preview." }
                        val previousPreview = raster.pngPath
                        raster.pngPath = output.absolutePath
                        raster.renderer = newRenderer; raster.band = newBand; raster.redBand = newRedBand
                        raster.greenBand = newGreenBand; raster.blueBand = newBlueBand
                        raster.colorRamp = newRamp; raster.classCount = newClassCount; raster.reverseRamp = newReverse
                        raster.customColorRamp = customRasterRampColors
                        raster.classBreaks = if (newRenderer == 3) finalBreaks else emptyList()
                        raster.classifiedLegend = classified.isChecked
                        runOnUiThread {
                            render(); refresh()
                            status.text = "${raster.name} • ${listOf("RGB $newRedBand-$newGreenBand-$newBlueBand", "Singleband pseudocolor", "Singleband grayscale", "Classified equal interval")[newRenderer]} • ${ramps[newRamp]}"
                            hideToolProgress()
                            if (renderInfo.optInt("width") <= 0) message("Symbology generated, but GDAL returned unusual preview dimensions.")
                            if (previousPreview.startsWith(cacheDir.absolutePath) && previousPreview != output.absolutePath)
                                File(previousPreview).delete()
                        }
                    } catch (e: Exception) {
                        runOnUiThread { hideToolProgress(); message("Could not apply raster symbology:\n${e.message}") }
                    }
                }.start()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                renderer.setSelection(if (hasRgbBands) 0 else 1)
                band.setSelection(0); redChannel.setSelection(0)
                greenChannel.setSelection(minOf(1, channelOptions.lastIndex))
                blueChannel.setSelection(minOf(2, channelOptions.lastIndex))
                ramp.setSelection(0); reverse.isChecked = false
                classMode.check(classifyOnly.id)
                workingBreaks = defaultBreaks(classes.selectedItem.toString().toIntOrNull() ?: 5)
                updateClassBreakPreview()
            }
        }
    }

    private fun runRasterToolDirect(toolName: String) {
        if (rasters.isEmpty()) { message("Load a raster dataset first"); return }
        menu("Choose input raster • $toolName", rasters.map { it.name }) { index ->
            val raster = rasters[index]
            if (raster.sourcePath.isBlank() || !File(raster.sourcePath).exists()) {
                message("Original raster source is unavailable. Re-add the source raster.")
                return@menu
            }
            when (toolName) {
                "Raster Calculator" -> rasterExpression(raster)
                "Reclassify" -> rasterReclassifyDialog(raster)
                "Clip Raster" -> rasterClipLayerDialog(raster)
                "Resample Raster" -> rasterResampleDialog(raster)
                "Band Statistics" -> Thread {
                    val result = runCatching { PythonEngine.rasterStatistics(this, raster.sourcePath) }
                        .getOrElse { "Statistics failed: ${it.message}" }
                    runOnUiThread { message(result) }
                }.start()
                "Raster Format Conversion" -> menu("Output format", listOf("GeoTIFF", "PNG", "JPEG", "VRT")) { format ->
                    val drivers = listOf("GTiff", "PNG", "JPEG", "VRT")
                    val ext = listOf("tif", "png", "jpg", "vrt")[format]
                    runRasterJob("Converted_Raster", ext) { output ->
                        PythonEngine.rasterConvert(this, raster.sourcePath, output.absolutePath, drivers[format])
                    }
                }
            }
        }
    }

    private fun geoprocessingCatalog(): List<Triple<String,String,String>> = listOf(
        Triple("Analysis Tools", "Buffer", "Create distance-based polygon buffers."),
        Triple("Analysis Tools", "Clip", "Extract features inside a polygon mask."),
        Triple("Analysis Tools", "Intersect", "Create overlapping features and transfer attributes."),
        Triple("Analysis Tools", "Union", "Overlay polygon layers and preserve all areas."),
        Triple("Analysis Tools", "Erase", "Remove areas covered by an erase layer."),
        Triple("Analysis Tools", "Identity", "Split input features and transfer overlay attributes."),
        Triple("Analysis Tools", "Dissolve", "Merge features by an optional attribute."),
        Triple("Analysis Tools", "Spatial Join", "Transfer attributes from intersecting features."),
        Triple("Analysis Tools", "Near", "Calculate nearest feature ID and distance."),
        Triple("Analysis Tools", "Merge", "Combine features from two vector layers."),
        Triple("Spatial Analyst", "Fill", "Fill DEM sinks using Priority-Flood hydrology."),
        Triple("Spatial Analyst", "Flow Direction", "Calculate D8 flow direction (powers-of-two codes)."),
        Triple("Spatial Analyst", "Flow Accumulation", "Calculate upstream contributing-cell counts."),
        Triple("Spatial Analyst", "Watershed", "Delineate the upstream basin for a map-coordinate pour point."),
        Triple("Spatial Analyst", "Stream Order", "Calculate Strahler stream order from a DEM."),
        Triple("Spatial Analyst", "Distance Accumulation", "Calculate Euclidean distance from non-zero source cells."),
        Triple("Spatial Analyst", "Cost Distance", "Calculate 8-neighbour accumulated friction cost."),
        Triple("Spatial Analyst", "IDW Interpolation", "Interpolate point attributes using inverse-distance weighting."),
        Triple("Spatial Analyst", "Kriging Interpolation", "Ordinary exponential-covariance kriging on point samples."),
        Triple("Spatial Analyst", "Nearest Neighbor Interpolation", "Interpolate the nearest point sample."),
        Triple("Spatial Analyst", "Focal Statistics", "Calculate moving-window raster statistics."),
        Triple("Spatial Analyst", "Block Statistics", "Aggregate raster cells into non-overlapping blocks."),
        Triple("Spatial Analyst", "Zonal Statistics", "Summarize raster cells within polygon zones."),
        Triple("Spatial Analyst", "Weighted Overlay", "Combine two aligned rasters using percentage weights."),
        Triple("Spatial Analyst", "Raster Calculator", "Evaluate raster map algebra expressions."),
        Triple("Spatial Analyst", "Reclassify", "Reclassify raster values using histogram or manual breaks."),
        Triple("Spatial Analyst", "Clip Raster", "Clip raster by vector boundary or extent."),
        Triple("Spatial Analyst", "Resample Raster", "Change raster cell size."),
        Triple("Spatial Analyst", "Band Statistics", "Calculate raster band statistics."),
        Triple("Spatial Statistics", "Global Moran's I", "Measure global spatial autocorrelation."),
        Triple("Spatial Statistics", "Getis-Ord Gi*", "Calculate feature-level hot spot z-scores."),
        Triple("Spatial Statistics", "Local Moran's I", "Calculate local spatial autocorrelation statistics."),
        Triple("Spatial Statistics", "OLS", "Fit ordinary least-squares regression from numeric fields."),
        Triple("Spatial Statistics", "GWR", "Fit Gaussian-kernel geographically weighted regression."),
        Triple("Spatial Statistics", "Forest-based ML", "Train a NumPy CART random forest on numeric feature attributes."),
        Triple("3D Analyst", "Viewshed", "Calculate visible and non-visible DEM cells from an observer."),
        Triple("3D Analyst", "Line of Sight", "Test terrain obstruction between two map coordinates."),
        Triple("3D Analyst", "Create TIN", "Triangulate point samples using GDAL Delaunay triangulation."),
        Triple("3D Analyst", "LAS/LAZ Processing", "Inspect or convert point-cloud data when a GDAL driver is installed."),
        Triple("Network Analyst", "Route", "Find a shortest path through a line network."),
        Triple("Network Analyst", "Closest Facility", "Find the lowest-cost facility along a line network."),
        Triple("Network Analyst", "Service Area", "Extract network edges reachable within a cost threshold."),
        Triple("Network Analyst", "OD Cost Matrix", "Calculate all point-to-point network costs."),
        Triple("Network Analyst", "Location-Allocation", "Allocate demand points to a selected set of facilities."),
        Triple("Data Management", "Define Projection", "Assign a coordinate reference system without transforming coordinates."),
        Triple("Data Management", "Repair Geometry", "Repair invalid vector geometries with OGR MakeValid."),
        Triple("Data Management", "Feature To Point", "Create representative interior points for input features."),
        Triple("Data Management", "Feature To Polygon", "Polygonize closed linework."),
        Triple("Conversion", "Raster To Point", "Convert valid raster cells to point features."),
        Triple("Conversion", "Raster To Polyline", "Create contour polylines from a continuous raster."),
        Triple("Conversion", "Excel To Table", "Convert an Excel worksheet to UTF-8 CSV."),
        Triple("Conversion", "CAD Conversion", "Convert a supported CAD dataset to GeoPackage."),
        Triple("Conversion", "Vector To CAD (DXF)", "Export the selected vector layer to DXF when supported."),
        Triple("Conversion", "Raster to Polygon", "Convert raster regions to polygon features."),
        Triple("Conversion", "Polygon to Raster", "Rasterize vector features to GeoTIFF."),
        Triple("Conversion", "Raster Format Conversion", "Convert raster datasets to GeoTIFF, PNG, JPEG or VRT."),
        Triple("Conversion", "Vector to Shapefile", "Export a Shapefile package."),
        Triple("Conversion", "Vector to FileGDB", "Export a FileGDB package."),
        Triple("Conversion", "Vector to GeoJSON", "Export GeoJSON."),
        Triple("Conversion", "Vector to KML", "Export KML."),
        Triple("Image Analyst", "NDI Calculation", "Calculate common multispectral indices."),
        Triple("Image Analyst", "Composite Raster", "Stack selected raster bands into a multiband GeoTIFF.")
    )

    private fun runGeoprocessingTool(name: String) {
        when (name) {
            "Add Field" -> showTable()
            "Calculate Geometry Attributes" -> { if (layers.isEmpty()) message("Load a vector layer first") else showTable() }
            "Buffer" -> buffer()
            "Clip" -> clip()
            "Merge", "Append" -> merge()
            "Reproject", "Project" -> reproject()
            "Intersect" -> intersectLayers()
            "Dissolve" -> dissolveLayer()
            "Union" -> showVectorProcessingDialog("Union", needsSecondInput = true, outputDefault = "Union_Output") { a,b,_,_,_-> require(b!=null); VectorAnalysis.union(a,b) }
            "Erase" -> showVectorProcessingDialog("Erase", needsSecondInput = true, outputDefault = "Erase_Output") { a,b,_,_,_-> require(b!=null); VectorAnalysis.erase(a,b) }
            "Identity" -> showVectorProcessingDialog("Identity", needsSecondInput = true, outputDefault = "Identity_Output") { a,b,_,_,_-> require(b!=null); VectorAnalysis.identity(a,b) }
            "Spatial Join" -> showVectorProcessingDialog("Spatial Join", needsSecondInput = true, outputDefault = "SpatialJoin_Output") { a,b,_,_,_-> require(b!=null); VectorAnalysis.spatialJoin(a,b) }
            "Near" -> showVectorProcessingDialog("Near", needsSecondInput = true, outputDefault = "Near_Output") { a,b,_,_,_-> require(b!=null); VectorAnalysis.near(a,b) }
            "Raster Calculator", "Reclassify", "Clip Raster", "Resample Raster", "Band Statistics",
            "Raster Format Conversion" -> rasterToolbox()
            "NDI Calculation" -> ndiCalculationDialog()
            "Composite Raster" -> compositeRasterStackDialog()
            "Raster to Polygon" -> rasterToPolygonTool()
            "Polygon to Raster" -> vectorToRasterTool()
            "Vector to Shapefile" -> exportVector("Shapefile")
            "Vector to FileGDB" -> exportVector("FileGDB")
            "Vector to GeoJSON" -> saveGeoJson()
            "Vector to KML" -> saveKml()
            "Excel To Table", "CAD Conversion", "LAS/LAZ Processing" -> startAdvancedFileTool(name)
            "Calculate Geometry" -> {
                if (layers.isEmpty()) message("Load a vector layer first")
                else {
                    val layer = layers[active]
                    val areas = layer.features.sumOf { runCatching { it.geometry.area }.getOrDefault(0.0) }
                    val lengths = layer.features.sumOf { runCatching { it.geometry.length }.getOrDefault(0.0) }
                    message("Layer: \${layer.name}\\nFeatures: \${layer.features.size}\\nGeometry: \${layer.geometryType}\\nCRS: \${layer.crs}\\nTotal planar area: \${areas}\\nTotal length: \${lengths}")
                }
            }
            else -> advancedProcessingDialog(name)
        }
    }

    private fun advancedProcessingDialog(toolName: String) {
        val rasterTools = setOf("Fill", "Flow Direction", "Flow Accumulation", "Watershed", "Stream Order",
            "Distance Accumulation", "Cost Distance", "Focal Statistics", "Block Statistics", "Viewshed",
            "Line of Sight", "Zonal Statistics", "Raster To Point", "Raster To Polyline", "Weighted Overlay")
        val networkTools = setOf("Route", "Closest Facility", "Service Area", "OD Cost Matrix", "Location-Allocation")
        val needsRaster = toolName in rasterTools
        val needsVector = toolName !in setOf("Fill", "Flow Direction", "Flow Accumulation", "Watershed",
            "Stream Order", "Distance Accumulation", "Cost Distance", "Focal Statistics",
            "Block Statistics", "Viewshed", "Line of Sight", "Raster To Point", "Raster To Polyline")
        val needsSecondVector = toolName in setOf("Closest Facility", "OD Cost Matrix", "Location-Allocation")
        val needsSecondRaster = toolName == "Cost Distance"
        if (needsRaster && rasters.none { it.sourcePath.isNotBlank() && File(it.sourcePath).exists() }) {
            message("Load a readable source raster before running $toolName"); return
        }
        if (needsVector && layers.isEmpty()) { message("Load a vector layer before running $toolName"); return }
        if (needsSecondVector && layers.size < 2) { message("$toolName requires a second point layer"); return }
        if (needsSecondRaster && rasters.count { it.sourcePath.isNotBlank() && File(it.sourcePath).exists() } < 2) {
            message("Cost Distance requires a source raster and a separate cost/friction raster"); return
        }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        fun label(value: String) {
            panel.addView(TextView(this).apply {
                text = value.uppercase(Locale.ROOT); textSize = 10f; setTypeface(null, 1)
                setTextColor(0xff799bb7.toInt()); setPadding(0, dp(9), 0, dp(4))
            })
        }
        fun spinner(items: List<String>): Spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
        }
        val vectorSpinner = if (needsVector) {
            label(if (toolName in networkTools) "NETWORK / INPUT VECTOR" else "INPUT VECTOR")
            spinner(layers.map { it.name }).also { panel.addView(it, LinearLayout.LayoutParams(-1, dp(46))) }
        } else null
        val secondVectorSpinner = if (needsSecondVector) {
            label(if (toolName == "Closest Facility") "FACILITY POINT LAYER" else "SECOND / DEMAND POINT LAYER")
            spinner(layers.map { it.name }).also { panel.addView(it, LinearLayout.LayoutParams(-1, dp(46))) }
        } else null
        val rasterChoices = rasters.filter { it.sourcePath.isNotBlank() && File(it.sourcePath).exists() }
        val weightedOverlay = toolName == "Weighted Overlay"
        val selectedWeightedRasters = mutableListOf<GisRasterLayer>()
        val rasterSpinner = if (needsRaster && !weightedOverlay) {
            label(if (toolName == "Zonal Statistics") "VALUE RASTER" else "INPUT RASTER / DEM")
            spinner(rasterChoices.map { it.name }).also { panel.addView(it, LinearLayout.LayoutParams(-1, dp(46))) }
        } else null
        if (weightedOverlay) {
            label("INPUT RASTERS • SELECT MULTIPLE")
            lateinit var chooseRasters: TextView
            chooseRasters = smallButton("Choose rasters (0 selected)") {
                val checked = BooleanArray(rasterChoices.size) { i -> selectedWeightedRasters.any { it.id == rasterChoices[i].id } }
                AlertDialog.Builder(this).setTitle("Weighted Overlay • Input rasters")
                    .setMultiChoiceItems(rasterChoices.map { it.name }.toTypedArray(), checked) { _, which, isChecked ->
                        val layer = rasterChoices[which]
                        if (isChecked && selectedWeightedRasters.none { it.id == layer.id }) selectedWeightedRasters.add(layer)
                        if (!isChecked) selectedWeightedRasters.removeAll { it.id == layer.id }
                    }.setPositiveButton("Done") { _, _ ->
                        chooseRasters.text = "Choose rasters (${selectedWeightedRasters.size} selected)"
                    }.setNegativeButton("Cancel", null).show()
            }
            panel.addView(chooseRasters, LinearLayout.LayoutParams(-1, dp(46)))
        }
        val secondRasterSpinner = if (needsSecondRaster) {
            label("COST / FRICTION RASTER")
            spinner(rasterChoices.map { it.name }).also { panel.addView(it, LinearLayout.LayoutParams(-1, dp(46))) }
        } else null
        label("NUMERIC FIELD (IF REQUIRED)")
        val field = EditText(this).apply {
            hint = "e.g. POPULATION or ELEVATION"; setSingleLine(true); textSize = 13f
            setTextColor(uiText); setHintTextColor(uiMuted); setPadding(dp(8), dp(7), dp(8), dp(7))
            setBackgroundColor(0xff304354.toInt())
        }
        panel.addView(field, LinearLayout.LayoutParams(-1, dp(44)))
        label("TOOL PARAMETERS")
        val parameterHint = when (toolName) {
            "Watershed" -> "x=90.40; y=23.80"
            "Viewshed" -> "x=90.40; y=23.80; observer_height=1.7; target_height=0; max_distance=0"
            "Line of Sight" -> "start_x=90.40; start_y=23.80; end_x=90.50; end_y=23.90"
            "Route" -> "start_x=90.40; start_y=23.80; end_x=90.50; end_y=23.90; cost_field=MINUTES"
            "Closest Facility" -> "start_x=90.40; start_y=23.80; cost_field=MINUTES"
            "Service Area" -> "start_x=90.40; start_y=23.80; max_cost=1000; cost_field=MINUTES"
            "OD Cost Matrix" -> "cost_field=MINUTES"
            "Location-Allocation" -> "facilities=90.40,23.80|90.50,23.90; facility_count=1; cost_field=MINUTES"
            "Focal Statistics", "Block Statistics" -> "stat=mean; window=3"
            "Weighted Overlay" -> "weights=50,50; from=1; to=5; by=1; ranks=1,2,3,4,5|5,4,3,2,1; output_classes=5"
            "Stream Order" -> "stream_threshold=1000 (upstream cells; increase to remove minor channels)"
            "IDW Interpolation" -> "method=IDW; cell_size=30 (projected) or 0.0003 (geographic); power=2; buffer=2 cells"
            "Kriging Interpolation" -> "method=kriging; cell_size=30 (projected) or 0.0003 (geographic); range=auto"
            "Nearest Neighbor Interpolation" -> "method=nearest; cell_size=30 (projected) or 0.0003 (geographic); buffer=2 cells"
            "OLS", "GWR" -> "weights=queen; predictors=FIELD_A,FIELD_B; bandwidth=0.1"
            "Forest-based ML" -> "target_field=CLASS; predictors=FIELD_A,FIELD_B"
            "Create TIN" -> "field=ELEVATION"
            "Define Projection" -> "crs=EPSG:32646"
            "Raster To Polyline" -> "interval=10"
            "Raster To Point" -> "maximum=100000"
            "Zonal Statistics" -> "field=ZONE_ID"
            else -> "cost_field=; stat=mean; window=3"
        }
        val parameters = EditText(this).apply {
            hint = parameterHint
            if (toolName == "Stream Order") setText("stream_threshold=1000")
            minLines = 2; maxLines = 5; textSize = 12f
            setTextColor(uiText); setHintTextColor(uiMuted); typeface = android.graphics.Typeface.MONOSPACE
            setPadding(dp(8), dp(7), dp(8), dp(7)); setBackgroundColor(0xff304354.toInt())
        }
        panel.addView(parameters, LinearLayout.LayoutParams(-1, dp(94)))
        panel.addView(TextView(this).apply {
            text = "Use semicolon-separated key=value pairs. Coordinate parameters are longitude/latitude; point layers are transformed to the selected network CRS. Network lines must be noded at junctions. Raster outputs keep the source grid and CRS."
            textSize = 10f; setTextColor(uiMuted); setPadding(0, dp(7), 0, dp(2))
        })
        val dialog = AlertDialog.Builder(this).setTitle("$toolName • Parameters")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancel", null).setPositiveButton("Run", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val inputIndex = vectorSpinner?.selectedItemPosition ?: 0
                val secondIndex = secondVectorSpinner?.selectedItemPosition ?: 0
                val raster = rasterSpinner?.let { rasterChoices.getOrNull(it.selectedItemPosition) }
                val secondRaster = secondRasterSpinner?.let { rasterChoices.getOrNull(it.selectedItemPosition) }
                if (needsRaster && !weightedOverlay && raster == null) { message("Select an input raster"); return@setOnClickListener }
                if (weightedOverlay && selectedWeightedRasters.size < 2) {
                    message("Select at least two input rasters"); return@setOnClickListener
                }
                if (needsVector && inputIndex !in layers.indices) { message("Select an input vector layer"); return@setOnClickListener }
                if (needsSecondVector && (secondIndex !in layers.indices || secondIndex == inputIndex)) {
                    message("Select a different second input layer"); return@setOnClickListener
                }
                if (needsSecondRaster && (secondRaster == null || secondRaster.sourcePath == raster?.sourcePath)) {
                    message("Select a different cost raster"); return@setOnClickListener
                }
                val opts = JSONObject()
                field.text.toString().trim().takeIf { it.isNotBlank() }?.let { value ->
                    when (toolName) {
                        "IDW Interpolation", "Kriging Interpolation", "Nearest Neighbor Interpolation",
                        "Zonal Statistics", "Global Moran's I", "Getis-Ord Gi*", "Local Moran's I", "OLS", "GWR",
                        "Create TIN" -> opts.put("field", value)
                        "Forest-based ML" -> opts.put("target_field", value)
                    }
                }
                parameters.text.toString().split(";").forEach { token ->
                    val p = token.trim(); val eq = p.indexOf('=')
                    if (eq > 0) opts.put(p.substring(0, eq).trim(), p.substring(eq + 1).trim())
                }
                if (weightedOverlay) {
                    val weights = opts.optString("weights").split(",").mapNotNull { it.trim().toDoubleOrNull() }
                    if (weights.size != selectedWeightedRasters.size || weights.any { !it.isFinite() || it < 0.0 } || weights.sum() <= 0.0) {
                        message("Enter one non-negative weight per selected raster; total must be greater than zero"); return@setOnClickListener
                    }
                    val from = opts.optString("from", "1").toDoubleOrNull()
                    val to = opts.optString("to", "5").toDoubleOrNull()
                    val by = opts.optString("by", "1").toDoubleOrNull()
                    val outputClasses = opts.optString("output_classes", "5").toIntOrNull()
                    if (from == null || to == null || by == null || by <= 0 || to < from || outputClasses == null || outputClasses !in 2..255) {
                        message("Check From, To, By and output_classes (2–255)"); return@setOnClickListener
                    }
                    val expectedCount = kotlin.math.floor((to - from) / by + 1e-8).toInt() + 1
                    val rankGroups = opts.optString("ranks").split("|")
                    if (rankGroups.size != selectedWeightedRasters.size || rankGroups.any { group ->
                        group.split(",").mapNotNull { it.trim().toDoubleOrNull() }.size != expectedCount
                    }) {
                        message("Provide one rank per input class for each raster; separate raster rank lists with |"); return@setOnClickListener
                    }
                }
                if (toolName == "Define Projection" && !opts.has("crs")) opts.put("crs", "EPSG:4326")
                if (toolName in setOf("IDW Interpolation", "Kriging Interpolation", "Nearest Neighbor Interpolation") && !opts.has("crs")) {
                    opts.put("crs", layers[inputIndex].crs)
                }
                if (needsVector) opts.put("input_crs", layers[inputIndex].crs)
                if (needsSecondVector) opts.put("second_input_crs", layers[secondIndex].crs)
                if (toolName in networkTools && needsVector) opts.put("network_crs", layers[inputIndex].crs)
                val ext = if (toolName == "Vector To CAD (DXF)") "dxf" else "tif"
                val output = File(cacheDir, "agis_advanced_${System.currentTimeMillis()}.$ext")
                val inputJson = vectorSpinner?.let { GeoJson.encode(layers[inputIndex]) } ?: ""
                val secondJson = secondVectorSpinner?.let { GeoJson.encode(layers[secondIndex]) } ?: ""
                val advancedRasterPath = if (weightedOverlay) JSONArray().apply {
                    selectedWeightedRasters.forEach { put(it.sourcePath) }
                }.toString() else raster?.sourcePath ?: ""
                val inputLayer = vectorSpinner?.let { layers[inputIndex] }
                dialog.dismiss()
                status.text = "$toolName running…"; showToolProgress("$toolName processing")
                Thread {
                    val result = runCatching {
                        PythonEngine.advancedTool(this, toolName, inputJson, secondJson,
                            advancedRasterPath, secondRaster?.sourcePath ?: "", opts.toString(), output.absolutePath)
                    }
                    runOnUiThread {
                        hideToolProgress()
                        result.onSuccess { raw ->
                            try {
                                val payload = JSONObject(raw)
                                when (payload.optString("kind")) {
                                    "raster" -> {
                                        val file = File(payload.getString("path"))
                                        importRaster(file, file.nameWithoutExtension)
                                        showAdvancedOutputSave(file, toolName, "image/tiff")
                                        status.text = "$toolName completed • raster output added"
                                    }
                                    "vector" -> {
                                        val layer = GeoJson.parse(payload.getString("geojson"), "${toolName.replace(' ', '_')}_Output")
                                        layer.crs = payload.optString("crs", inputLayer?.crs ?: "EPSG:4326")
                                        pushUndo(); layers.add(layer); active = layers.lastIndex
                                        selectedLayer = -1; selectedFeature = -1
                                        render(); refresh()
                                        status.text = "$toolName completed • ${layer.features.size} output feature(s)"
                                        message("$toolName completed\nOutput features: ${layer.features.size}")
                                    }
                                    "table" -> {
                                        val rows = payload.optJSONArray("rows") ?: org.json.JSONArray()
                                        val text = buildString {
                                            append(payload.optString("title", toolName)).append("\nRows: ").append(rows.length()).append("\n\n")
                                            for (i in 0 until minOf(rows.length(), 80)) append(rows.getJSONObject(i).toString()).append('\n')
                                            if (rows.length() > 80) append("\nFirst 80 rows shown. Save CSV for complete results.")
                                        }
                                        val csv = File(cacheDir, "agis_${toolName.replace(Regex("[^A-Za-z0-9]"), "_")}_${System.currentTimeMillis()}.csv")
                                        if (rows.length() > 0) {
                                            val headers = rows.getJSONObject(0).keys().asSequence().toList()
                                            csv.bufferedWriter().use { writer ->
                                                writer.append(headers.joinToString(",")).append('\n')
                                                for (i in 0 until rows.length()) {
                                                    val obj = rows.getJSONObject(i)
                                                    writer.append(headers.joinToString(",") { h ->
                                                        val v = obj.opt(h)?.toString() ?: ""
                                                        "\"" + v.replace("\"", "\"\"") + "\""
                                                    }).append('\n')
                                                }
                                            }
                                        }
                                        val view = TextView(this).apply {
                                            this.text = text; textSize = 11f; setTextColor(uiText)
                                            setPadding(dp(12), dp(10), dp(12), dp(10)); typeface = android.graphics.Typeface.MONOSPACE
                                        }
                                        AlertDialog.Builder(this).setTitle("$toolName • Result")
                                            .setView(ScrollView(this).apply { addView(view) })
                                            .setPositiveButton("Save CSV") { _, _ -> showAdvancedOutputSave(csv, toolName, "text/csv") }
                                            .setNegativeButton("Close", null).show()
                                        status.text = "$toolName completed • ${rows.length()} row(s)"
                                    }
                                    "file" -> {
                                        val file = File(payload.getString("path"))
                                        if (file.extension.equals("gpkg", true)) importOgrDataset(file.absolutePath, file.name)
                                        else showAdvancedOutputSave(file, toolName, "application/octet-stream")
                                        status.text = "$toolName completed"
                                    }
                                    else -> message(payload.toString(2))
                                }
                            } catch (e: Exception) {
                                status.text = "$toolName result could not be displayed"
                                message("$toolName failed while reading its result:\n${e.message}")
                            }
                        }.onFailure {
                            status.text = "$toolName failed"
                            message("$toolName failed:\n${it.message}")
                        }
                    }
                }.start()
            }
        }
        dialog.show()
    }

    private fun showAdvancedOutputSave(file: File, label: String, mimeType: String) {
        pendingRasterOutput = file
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = mimeType; putExtra(Intent.EXTRA_TITLE, file.name)
        }, rasterSaveCode)
    }

    private fun startAdvancedFileTool(tool: String) {
        pendingAdvancedFileTool = tool
        val types = when (tool) {
            "Excel To Table" -> arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
            "CAD Conversion" -> arrayOf("application/dxf", "application/octet-stream")
            else -> arrayOf("application/octet-stream")
        }
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_MIME_TYPES, types)
        }, advancedFileCode)
    }

    private fun runAdvancedFileTool(uri: Uri, tool: String) {
        val name = displayName(uri)
        status.text = "Reading $name…"; showToolProgress("$tool running")
        Thread {
            val result = runCatching {
                val input = copyUriToCache(uri, name)
                val extension = when (tool) {
                    "Excel To Table" -> "csv"
                    "CAD Conversion", "LAS/LAZ Processing" -> "gpkg"
                    else -> "bin"
                }
                val output = File(cacheDir, "agis_${tool.replace(Regex("[^A-Za-z0-9]"), "_")}_${System.currentTimeMillis()}.$extension")
                val opts = JSONObject().put("input_file", input.absolutePath)
                    .put("driver", if (tool == "CAD Conversion") "DXF" else "LAS").put("operation", "inspect")
                PythonEngine.advancedTool(this, tool, "", "", "", "", opts.toString(), output.absolutePath)
            }
            runOnUiThread {
                hideToolProgress()
                result.onSuccess { raw ->
                    try {
                        val payload = JSONObject(raw)
                        when (payload.optString("kind")) {
                            "file" -> {
                                val output = File(payload.getString("path"))
                                if (output.extension.equals("gpkg", true)) importOgrDataset(output.absolutePath, output.name)
                                else showAdvancedOutputSave(output, tool, "text/csv")
                                status.text = "$tool completed • ${payload.opt("rows") ?: "output ready"}"
                            }
                            "table" -> message(payload.toString(2))
                            else -> message(payload.toString(2))
                        }
                    } catch (e: Exception) { message("$tool output error:\n${e.message}") }
                }.onFailure { message("$tool failed:\n${it.message}"); status.text = "$tool failed" }
            }
        }.start()
    }

    private fun dissolveLayer() {
        val fields = layers.getOrNull(active)?.features?.flatMap { it.attributes.keys }?.distinct().orEmpty()
        showVectorProcessingDialog("Dissolve", outputDefault = "Dissolve_Output",
            parameterLabel = "DISSOLVE FIELD", parameterOptions = listOf("Dissolve all features") + fields) { input, _, _, _, choice ->
            VectorAnalysis.dissolve(input, if (choice == 0) null else fields.getOrNull(choice - 1))
        }
    }

    private fun intersectLayers() {
        showVectorProcessingDialog("Intersect", needsSecondInput = true, outputDefault = "Intersect_Output") { input, second, _, _, _ ->
            require(second != null) { "Select the second input layer" }
            VectorAnalysis.intersect(input, second)
        }
    }


    private fun rasterCompositeDialog() {
        if(rasters.size<3) { message("Load at least three single-band rasters (Red, Green and Blue) first."); return }
        val available=rasters.filter { it.sourcePath.isNotBlank() && File(it.sourcePath).exists() }
        if(available.size<3) { message("At least three available raster source files are required."); return }
        fun selector(defaultIndex:Int):Spinner {
            val s=Spinner(this)
            s.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,available.map { it.name })
            s.setSelection(defaultIndex.coerceIn(0,available.lastIndex))
            return s
        }
        val red=selector(0); val green=selector(1); val blue=selector(2)
        val panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(8),dp(16),dp(8)) }
        fun addBand(label:String, spinner:Spinner) {
            panel.addView(TextView(this).apply { text=label; textSize=12f; setTextColor(uiMuted); setPadding(0,dp(7),0,dp(3)) })
            panel.addView(spinner,LinearLayout.LayoutParams(-1,dp(42)))
        }
        addBand("RED CHANNEL",red); addBand("GREEN CHANNEL",green); addBand("BLUE CHANNEL",blue)
        panel.addView(TextView(this).apply {
            text="Creates a 3-band RGB GeoTIFF. Inputs are aligned to the Red raster grid; use matching scenes and resolutions for best results."
            textSize=10f; setTextColor(uiMuted); setPadding(0,dp(10),0,dp(4))
        })
        AlertDialog.Builder(this).setTitle("Raster Band Composite (RGB)").setView(panel)
            .setNegativeButton("Cancel",null).setPositiveButton("Create composite") { _,_ ->
                val selections=listOf(red.selectedItemPosition,green.selectedItemPosition,blue.selectedItemPosition)
                if(selections.distinct().size!=3) { message("Choose three different raster layers."); return@setPositiveButton }
                val rr=available[selections[0]]; val gg=available[selections[1]]; val bb=available[selections[2]]
                runRasterJob("RGB_Band_Composite","tif") { output ->
                    PythonEngine.rasterComposite(this,rr.sourcePath,gg.sourcePath,bb.sourcePath,output.absolutePath)
                }
            }.show()
    }

    private fun ndiCalculationDialog() {
        if (rasters.isEmpty()) { message("Load imagery rasters first."); return }
        val available = rasters.filter { it.sourcePath.isNotBlank() && File(it.sourcePath).exists() }
        if (available.isEmpty()) { message("No readable raster source is available. Re-add the imagery."); return }
        val bandNames = listOf("Blue", "Green", "Red", "RedEdge", "NIR", "SWIR1", "SWIR2")
        val indices = listOf("NDVI", "NDBI", "NDMI", "NDWI", "MNDWI", "BSI", "EVI", "SAVI", "GNDVI", "NDRE", "NBR", "NDSI", "UI", "NDTI", "NBR2", "AWEI_sh", "AWEI_nsh", "BAI", "IBI", "NIRv", "VARI", "NDGI", "RVI")
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)); setBackgroundColor(0xffffffff.toInt()) }
        val scroll = ScrollView(this).apply { setBackgroundColor(0xffffffff.toInt()); addView(panel) }
        val selectors = linkedMapOf<String, Spinner>()
        val bandNumbers = linkedMapOf<String, EditText>()
        panel.addView(TextView(this).apply { text = "INPUT BAND MAPPING"; textSize = 11f; setTypeface(null, 1); setTextColor(0xff17232e.toInt()) })
        bandNames.forEach { band ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply { text = band; textSize = 11f; setTypeface(null, 1); setTextColor(0xff263746.toInt()) }, LinearLayout.LayoutParams(dp(68), -2))
            val spinnerItems = listOf("— Not assigned —") + available.map { it.name }
            val spinnerAdapter = object : ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, spinnerItems
            ) {
                private fun styleItem(view: View): View {
                    (view as? TextView)?.apply {
                        setTextColor(0xff17232e.toInt())
                        textSize = 12f
                        setPadding(dp(8), dp(7), dp(8), dp(7))
                    }
                    return view
                }
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    styleItem(super.getView(position, convertView, parent))
                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                    styleItem(super.getDropDownView(position, convertView, parent))
            }.also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            val spinner = Spinner(this).apply {
                adapter = spinnerAdapter
                background = rounded(0xfff4f6f8.toInt(), dp(5))
            }
            selectors[band] = spinner
            val normalizedNames = available.map { it.name.lowercase().replace(Regex("[^a-z0-9]+"), " ") }
            val aliases = when (band) {
                "Blue" -> listOf("blue", "band 2", "b2")
                "Green" -> listOf("green", "band 3", "b3")
                "Red" -> listOf("red", "band 4", "b4")
                "RedEdge" -> listOf("rededge", "red edge", "band 5", "b5")
                "NIR" -> listOf("nir", "near infrared", "band 8", "band 8a", "b8")
                "SWIR1" -> listOf("swir1", "swir 1", "band 11", "b11")
                else -> listOf("swir2", "swir 2", "band 12", "b12")
            }
            val autoMatch = normalizedNames.indexOfFirst { name ->
                aliases.any { alias -> name.contains(alias) }
            }
            if (autoMatch >= 0) spinner.setSelection(autoMatch + 1)
            row.addView(spinner, LinearLayout.LayoutParams(0, dp(42), 1f))
            val bandNo = EditText(this).apply {
                setText("1"); hint = "Band"; textSize = 11f; inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setSingleLine(true); setTextColor(0xff17232e.toInt()); setHintTextColor(0xff667788.toInt()); setBackground(rounded(0xfff4f6f8.toInt(), dp(5)))
            }
            bandNumbers[band] = bandNo
            row.addView(bandNo, LinearLayout.LayoutParams(dp(48), dp(40)).apply { leftMargin = dp(5) })
            panel.addView(row)
        }
        panel.addView(TextView(this).apply { text = "SELECT INDICES (MULTI-SELECT)"; textSize = 11f; setTypeface(null, 1); setTextColor(0xff17232e.toInt()); setPadding(0, dp(12), 0, dp(5)) })
        val checks = linkedMapOf<String, CheckBox>()
        indices.forEach { index ->
            val check = CheckBox(this).apply { text = index; textSize = 12f; setTextColor(0xff17232e.toInt()); isChecked = index in listOf("NDVI", "NDBI", "NDMI", "NDWI", "MNDWI", "BSI") }
            checks[index] = check; panel.addView(check)
        }
        val outputName = EditText(this).apply { setText("Spectral_Indices"); hint = "Output folder name"; setTextColor(0xff17232e.toInt()); setHintTextColor(0xff667788.toInt()); setBackground(rounded(0xfff4f6f8.toInt(), dp(5))) }
        panel.addView(TextView(this).apply { text = "OUTPUT PREFIX"; textSize = 10f; setTextColor(0xff526579.toInt()); setPadding(0, dp(8), 0, dp(2)) })
        panel.addView(outputName)
        AlertDialog.Builder(this).setTitle("NDI Calculation").setView(scroll)
            .setNegativeButton("Cancel", null).setPositiveButton("Run") { _, _ ->
                val selected = checks.filterValues { it.isChecked }.keys.toList()
                if (selected.isEmpty()) { message("Select at least one index."); return@setPositiveButton }
                val inputs = JSONObject()
                for (band in bandNames) {
                    val idx = selectors[band]!!.selectedItemPosition
                    if (idx > 0) {
                        val layer = available[idx - 1]
                        val number = bandNumbers[band]!!.text.toString().toIntOrNull() ?: 1
                        inputs.put(band, JSONObject().put("path", layer.sourcePath).put("band", number))
                    }
                }
                val folder = File(cacheDir, "agis_ndi_${System.currentTimeMillis()}").apply { mkdirs() }
                status.text = "Calculating ${selected.size} spectral indices…"; showToolProgress("Calculating spectral indices")
                Thread {
                    val result = runCatching { PythonEngine.calculateSpectralIndices(this, inputs.toString(), org.json.JSONArray(selected).toString(), folder.absolutePath) }
                    runOnUiThread {
                        hideToolProgress()
                        result.onSuccess {
                            selected.forEach { name ->
                                val file = File(folder, "$name.tif")
                                if (file.exists() && file.length() > 0L) importRaster(file, "${outputName.text.toString().ifBlank { "Spectral_Indices" }}_$name")
                            }
                            status.text = "NDI Calculation complete • ${selected.size} output raster(s) added"
                        }.onFailure { status.text = "NDI calculation failed"; message("NDI Calculation failed:\n${it.message}") }
                    }
                }.start()
            }.show()
    }

    private fun compositeRasterStackDialog() {
        val available = rasters.filter { it.sourcePath.isNotBlank() && File(it.sourcePath).exists() }
        if (available.size < 2) { message("Load at least two raster inputs before creating a composite stack."); return }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val output = EditText(this).apply { setText("Composite_Stack"); hint = "Output raster name"; setTextColor(uiText) }
        panel.addView(TextView(this).apply { text = "INPUT RASTERS / BANDS"; textSize = 11f; setTypeface(null, 1); setTextColor(0xff83b9df.toInt()) })
        val controls = available.mapIndexed { i, raster ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val check = CheckBox(this).apply {
                text = raster.name
                textSize = 11f; setTextColor(uiText); isChecked = i < 2
            }
            row.addView(check, LinearLayout.LayoutParams(0, dp(44), 1f))
            val band = EditText(this).apply {
                setText("1"); hint = "Band"; textSize = 11f
                inputType = android.text.InputType.TYPE_CLASS_NUMBER; setSingleLine(true)
                setTextColor(uiText); setBackgroundColor(0xff304354.toInt())
            }
            row.addView(band, LinearLayout.LayoutParams(dp(58), dp(40)))
            panel.addView(row)
            Pair(check, band)
        }
        panel.addView(TextView(this).apply {
            text = "Select any number of input layers and enter the band number for each. Inputs are reprojected/resampled to the first selected raster grid. Use the same scene and resolution where possible."
            textSize = 10f; setTextColor(uiMuted); setPadding(0, dp(8), 0, dp(5))
        })
        panel.addView(TextView(this).apply { text = "OUTPUT NAME"; textSize = 10f; setTextColor(uiMuted) })
        panel.addView(output)
        AlertDialog.Builder(this).setTitle("Composite Raster • Band Stack")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancel", null).setPositiveButton("Run") { _, _ ->
                val chosen = controls.indices.filter { controls[it].first.isChecked }
                if (chosen.size < 2) { message("Select at least two input rasters."); return@setPositiveButton }
                val inputs = org.json.JSONArray()
                for (i in chosen) {
                    val band = controls[i].second.text.toString().toIntOrNull() ?: 1
                    if (band < 1) { message("Band numbers must be 1 or greater."); return@setPositiveButton }
                    inputs.put(JSONObject().put("path", available[i].sourcePath).put("band", band).put("name", available[i].name + " • Band " + band))
                }
                val file = File(cacheDir, "agis_composite_${System.currentTimeMillis()}.tif")
                status.text = "Stacking ${chosen.size} raster bands…"; showToolProgress("Building raster stack")
                Thread {
                    val result = runCatching { PythonEngine.rasterCompositeStack(this, inputs.toString(), file.absolutePath) }
                    runOnUiThread {
                        hideToolProgress()
                        result.onSuccess { importRaster(file, output.text.toString().ifBlank { "Composite_Stack" }); status.text = "Composite raster created • ${chosen.size} bands" }
                            .onFailure { status.text = "Composite failed"; message("Composite Raster failed:\n${it.message}") }
                    }
                }.start()
            }.show()
    }

    private fun supervisedClassificationDialog() {
        val available = rasters.filter { it.sourcePath.isNotBlank() && File(it.sourcePath).exists() }
        if (available.isEmpty()) { message("Load an input satellite imagery raster first."); return }
        val polygonLayers = layers.filter { it.features.any { f -> f.geometry.geometryType in listOf("Polygon", "MultiPolygon") } }
        if (polygonLayers.isEmpty()) { message("Load or digitize polygon training samples first. Use Training Sample Manager to create them."); return }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        fun heading(text: String) { panel.addView(TextView(this).apply { this.text = text; textSize = 10f; setTextColor(0xff83b9df.toInt()); setPadding(0, dp(8), 0, dp(3)) }) }
        fun spinner(items: List<String>) = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items) }
        heading("INPUT IMAGERY")
        val rasterSpinner = spinner(available.map { it.name }); panel.addView(rasterSpinner)
        heading("TRAINING SAMPLE POLYGON LAYER")
        val sampleSpinner = spinner(polygonLayers.map { it.name }); panel.addView(sampleSpinner)
        heading("CLASS FIELD")
        val fields = polygonLayers.first().features.flatMap { it.attributes.keys }.distinct()
        val fieldSpinner = spinner(fields.ifEmpty { listOf("class_name") }); panel.addView(fieldSpinner)
        sampleSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val values = polygonLayers[position].features.flatMap { it.attributes.keys }.distinct().ifEmpty { listOf("class_name") }
                fieldSpinner.adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, values)
            }
        }
        heading("CLASSIFICATION METHOD")
        val method = spinner(listOf("Random Forest", "Support Vector Machine (SVM)", "Maximum Likelihood")); panel.addView(method)
        heading("OUTPUT RASTER")
        val output = EditText(this).apply { setText("Supervised_LULC"); setTextColor(uiText) }; panel.addView(output)
        AlertDialog.Builder(this).setTitle("Supervised Classification").setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancel", null).setPositiveButton("Run") { _, _ ->
                val raster = available[rasterSpinner.selectedItemPosition]
                val samples = polygonLayers[sampleSpinner.selectedItemPosition]
                val field = fieldSpinner.selectedItem?.toString().orEmpty()
                if (field.isBlank() || samples.features.any { it.attributes[field].isNullOrBlank() }) {
                    message("The selected class field must contain a class value for every training polygon."); return@setPositiveButton
                }
                val file = File(cacheDir, "agis_lulc_${System.currentTimeMillis()}.tif")
                val geoJson = GeoJson.encode(samples)
                val methodName = method.selectedItem.toString()
                status.text = "Training ${methodName} classifier…"; showToolProgress("Supervised classification running")
                Thread {
                    val result = runCatching { PythonEngine.supervisedClassification(this, raster.sourcePath, geoJson, field, methodName, file.absolutePath) }
                    runOnUiThread {
                        hideToolProgress()
                        result.onSuccess { importRaster(file, output.text.toString().ifBlank { "Supervised_LULC" }); status.text = "Supervised classification complete • output added" }
                            .onFailure { status.text = "Classification failed"; message("Supervised classification failed:\n${it.message}") }
                    }
                }.start()
            }.show()
    }

    private fun trainingSampleManager() {
        if (layers.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Training Sample Manager")
                .setMessage("Load an existing polygon training-sample Shapefile/GeoPackage using Add Data or create a new polygon sample layer.")
                .setPositiveButton("Load from file") { _, _ -> openData() }
                .setNeutralButton("Create sample layer") { _, _ -> createTrainingSampleLayer() }
                .setNegativeButton("Browse Shapefile folder") { _, _ -> openGdbFolder() }.show()
            return
        }
        val polygonLayers = layers.filter { it.features.any { f -> f.geometry.geometryType in listOf("Polygon", "MultiPolygon") } }
        val choices = listOf("Create new training sample layer") + polygonLayers.map { it.name }
        AlertDialog.Builder(this).setTitle("Training Sample Manager")
            .setItems(choices.toTypedArray()) { _, which ->
                if (which == 0) createTrainingSampleLayer() else openTrainingSampleManager(polygonLayers[which - 1])
            }.setNegativeButton("Load existing samples") { _, _ -> openGdbFolder() }.show()
    }

    private fun createTrainingSampleLayer() {
        val existing = layers.firstOrNull { it.name == "Training_Samples" && it.geometryType in listOf("Polygon", "MultiPolygon") }
        val layer = existing ?: GisLayer(name = "Training_Samples", geometryType = "Polygon").also { layers.add(it) }
        active = layers.indexOf(layer); selectedLayer = active; selectedFeature = -1
        val className = EditText(this).apply { hint = "Class name (e.g. Water, Forest, Built-up)"; setTextColor(uiText) }
        AlertDialog.Builder(this).setTitle("Draw Training Polygon").setMessage("Enter the land-cover class, then digitize a polygon on the map.")
            .setView(className).setNegativeButton("Cancel", null).setPositiveButton("Start drawing") { _, _ ->
                val value = className.text.toString().trim()
                if (value.isBlank()) { message("Enter a class name first."); return@setPositiveButton }
                pendingTrainingClass = value
                trainingDrawingActive = true
                active = layers.indexOf(layer).coerceAtLeast(0)
                sketch.clear(); mode = "Polygon"; refresh(); render()
                status.text = "Training samples • $value • draw polygon, finish it, then draw the next one. Use Stop Drawing when done."
            }.show()
    }

    private fun openTrainingSampleManager(layer: GisLayer) {
        active = layers.indexOf(layer).coerceAtLeast(0)
        val fields = layer.features.flatMap { it.attributes.keys }.distinct()
        val field = fields.firstOrNull { it.equals("class_name", true) || it.equals("class", true) } ?: fields.firstOrNull() ?: "class_name"
        val palette = listOf(0xffb45f83.toInt(), 0xff2d83bd.toInt(), 0xff20b9a8.toInt(), 0xff69a843.toInt(), 0xffe0a52f.toInt(), 0xff9b59b6.toInt(), 0xffd66b43.toInt(), 0xff7186a6.toInt())
        val classes = layer.features.map { it.attributes[field].orEmpty() }.filter { it.isNotBlank() }.distinct().sorted()
        val dialog = android.app.Dialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            setBackgroundColor(0xfff3f5f7.toInt())
        }
        val titleBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(4), dp(4)); setBackgroundColor(0xffe3e8ed.toInt())
        }
        titleBar.addView(TextView(this).apply {
            text = "▦  Training Sample Manager"; textSize = 15f
            setTextColor(0xff263746.toInt()); setTypeface(null, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, dp(38), 1f))
        titleBar.addView(TextView(this).apply {
            text = "✕"; textSize = 20f; gravity = Gravity.CENTER; setTextColor(0xff405363.toInt())
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(dp(38), dp(38)))
        root.addView(titleBar)
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(4)); setBackgroundColor(0xfff8fafb.toInt())
        }
        fun toolButton(symbol: String, label: String, action: () -> Unit) {
            toolbar.addView(TextView(this).apply {
                text = symbol; textSize = 19f; gravity = Gravity.CENTER
                setTextColor(0xff30495c.toInt()); background = rounded(0xffe8edf1.toInt(), dp(4))
                contentDescription = label; setOnClickListener { action() }
            }, LinearLayout.LayoutParams(dp(38), dp(36)).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        fun reopen(action: () -> Unit) { dialog.dismiss(); action() }
        toolButton("＋", "Create training polygon") { reopen { createTrainingSampleLayer() } }
        toolButton("▣", "Load existing samples") { reopen { openData() } }
        toolButton("▤", "Export training Shapefile") { reopen { exportVector("Shapefile") } }
        toolButton("↻", "Refresh class list") { reopen { openTrainingSampleManager(layer) } }
        toolButton("✎", "Rename class") { reopen { chooseTrainingClass(layer, field, classes) { old -> promptText("Rename class", old) { new -> layer.features.filter { it.attributes[field] == old }.forEach { it.attributes[field] = new }; refresh(); openTrainingSampleManager(layer) } } } }
        toolButton("⇄", "Merge classes") { reopen { mergeTrainingClasses(layer, field, classes) } }
        toolButton("−", "Delete class") { reopen { chooseTrainingClass(layer, field, classes) { cls -> AlertDialog.Builder(this).setMessage("Delete all polygons in class '$cls'?").setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ -> layer.features.removeAll { it.attributes[field] == cls }; refresh(); openTrainingSampleManager(layer) }.show() } } }
        toolButton("⑂", "Split class") { reopen { splitTrainingClass(layer, field, classes) } }
        toolButton("Σ", "Export signatures") { reopen { exportTrainingSignatures(layer, field) } }
        toolButton("■", "Stop drawing samples") { trainingDrawingActive = false; pendingTrainingClass = null; mode = null; sketch.clear(); renderSketchOverlay(); status.text = "Training sample drawing stopped"; dialog.dismiss() }
        root.addView(toolbar)
        root.addView(View(this).apply { setBackgroundColor(0xffb7c2cc.toInt()) }, LinearLayout.LayoutParams(-1, dp(1)))
        val tableScroll = HorizontalScrollView(this).apply { isFillViewport = true }
        val table = android.widget.TableLayout(this).apply { isStretchAllColumns = true; setBackgroundColor(0xffffffff.toInt()) }
        val header = android.widget.TableRow(this).apply { setBackgroundColor(0xffe8edf1.toInt()) }
        listOf("ID", "Class Name", "Value", "Color", "Count").forEach { name ->
            header.addView(TextView(this).apply {
                text = name; textSize = 11f; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(0xff263746.toInt()); gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(7), dp(8), dp(7), dp(8))
            })
        }
        table.addView(header)
        classes.forEachIndexed { index, cls ->
            val count = layer.features.count { it.attributes[field] == cls }
            val value = layer.features.firstOrNull { it.attributes[field] == cls }?.attributes
                ?.entries?.firstOrNull { it.key.equals("value", true) || it.key.equals("class_value", true) }?.value
                ?: (index + 1).toString()
            val row = android.widget.TableRow(this).apply {
                setBackgroundColor(if (index % 2 == 0) 0xffffffff.toInt() else 0xfff5f7f9.toInt())
                setOnClickListener { chooseTrainingClass(layer, field, classes) { selected -> promptText("Class: $selected", selected) { renamed -> layer.features.filter { it.attributes[field] == selected }.forEach { it.attributes[field] = renamed }; refresh(); dialog.dismiss(); openTrainingSampleManager(layer) } } }
            }
            listOf((index + 1).toString(), cls, value, "", count.toString()).forEachIndexed { col, text ->
                val cell = TextView(this).apply {
                    this.text = text; textSize = 11f; setTextColor(0xff263746.toInt())
                    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(7), dp(7), dp(7), dp(7))
                    if (col == 3) {
                        this.text = "      "
                        background = rounded(palette[index % palette.size], dp(2))
                        setPadding(dp(4), dp(5), dp(4), dp(5))
                    }
                    minWidth = when (col) { 0 -> dp(34); 1 -> dp(150); 2 -> dp(60); 3 -> dp(48); else -> dp(55) }
                }
                row.addView(cell)
            }
            table.addView(row)
            table.addView(View(this).apply { setBackgroundColor(0xffe3e8ed.toInt()) }, android.widget.TableLayout.LayoutParams(-1, dp(1)))
        }
        if (classes.isEmpty()) {
            table.addView(android.widget.TableRow(this).apply {
                addView(TextView(this@MainActivity).apply { text = "No training classes yet. Use + to draw polygon samples."; setTextColor(0xff526575.toInt()); setPadding(dp(12), dp(18), dp(12), dp(18)) },
                    android.widget.TableRow.LayoutParams(-1, -2))
            })
        }
        tableScroll.addView(table)
        root.addView(tableScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(TextView(this).apply {
            text = "Layer: ${layer.name}    •    Class field: $field    •    Total polygons: ${layer.features.size}"
            textSize = 10f; setTextColor(0xff526575.toInt()); setPadding(dp(6), dp(7), dp(6), dp(2))
        })
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setOnShowListener {
            val width = (resources.displayMetrics.widthPixels * 0.72f).toInt().coerceAtLeast(dp(430)).coerceAtMost(resources.displayMetrics.widthPixels - dp(24))
            val height = (resources.displayMetrics.heightPixels * 0.68f).toInt().coerceAtLeast(dp(300)).coerceAtMost(resources.displayMetrics.heightPixels - dp(40))
            dialog.window?.setLayout(width, height)
        }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.72f).toInt().coerceAtLeast(dp(430)).coerceAtMost(resources.displayMetrics.widthPixels - dp(24)),
            (resources.displayMetrics.heightPixels * 0.68f).toInt().coerceAtLeast(dp(300)).coerceAtMost(resources.displayMetrics.heightPixels - dp(40))
        )
    }

    private fun exportTrainingSignatures(layer: GisLayer, field: String) {
        val available = rasters.filter { it.sourcePath.isNotBlank() && File(it.sourcePath).exists() }
        if (available.isEmpty()) { message("Load the imagery raster used for training before exporting spectral signatures."); return }
        AlertDialog.Builder(this).setTitle("Source imagery for signatures")
            .setItems(available.map { it.name }.toTypedArray()) { _, which ->
                val raster = available[which]
                val outputName = "training_signatures.json"
                status.text = "Calculating spectral signatures…"; showToolProgress("Calculating training signatures")
                val geoJson = GeoJson.encode(layer)
                Thread {
                    val result = runCatching { PythonEngine.trainingSignatureJson(this, raster.sourcePath, geoJson, field) }
                    runOnUiThread {
                        hideToolProgress()
                        result.onSuccess { content ->
                            pendingSignatureText = content
                            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"
                                putExtra(Intent.EXTRA_TITLE, outputName)
                            }, signatureSaveCode)
                        }.onFailure { message("Could not calculate spectral signatures:\n${it.message}") }
                    }
                }.start()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun chooseTrainingClass(layer: GisLayer, field: String, values: List<String>, action: (String) -> Unit) {
        if (values.isEmpty()) { message("No training classes found in '$field'."); return }
        AlertDialog.Builder(this).setTitle("Select class").setItems(values.toTypedArray()) { _, which -> action(values[which]) }.setNegativeButton("Cancel", null).show()
    }

    private fun promptText(title: String, initial: String, action: (String) -> Unit) {
        val input = EditText(this).apply { setText(initial); setSelection(text.length) }
        AlertDialog.Builder(this).setTitle(title).setView(input).setNegativeButton("Cancel", null)
            .setPositiveButton("Apply") { _, _ -> val value = input.text.toString().trim(); if (value.isNotBlank()) action(value) }.show()
    }

    private fun mergeTrainingClasses(layer: GisLayer, field: String, values: List<String>) {
        if (values.size < 2) { message("At least two classes are needed to merge."); return }
        val selected = BooleanArray(values.size)
        AlertDialog.Builder(this).setTitle("Select classes to merge").setMultiChoiceItems(values.toTypedArray(), selected) { _, which, checked -> selected[which] = checked }
            .setNegativeButton("Cancel", null).setPositiveButton("Next") { _, _ ->
                val chosen = values.indices.filter { selected[it] }.map { values[it] }
                if (chosen.size < 2) { message("Select at least two classes."); return@setPositiveButton }
                promptText("New merged class name", chosen.joinToString("_")) { merged ->
                    layer.features.filter { it.attributes[field] in chosen }.forEach { it.attributes[field] = merged }
                    refresh(); openTrainingSampleManager(layer)
                }
            }.show()
    }

    private fun splitTrainingClass(layer: GisLayer, field: String, values: List<String>) {
        chooseTrainingClass(layer, field, values) { source ->
            val candidates = layer.features.filter { it.attributes[field] == source }
            val checked = BooleanArray(candidates.size)
            AlertDialog.Builder(this).setTitle("Select polygons to split from '$source'")
                .setMultiChoiceItems(Array(candidates.size) { "Polygon ${it + 1}" }, checked) { _, which, value -> checked[which] = value }
                .setNegativeButton("Cancel", null).setPositiveButton("Next") { _, _ ->
                    val ids = candidates.indices.filter { checked[it] }
                    if (ids.isEmpty() || ids.size == candidates.size) { message("Select some, but not all, polygons to create a separate class."); return@setPositiveButton }
                    promptText("New class name", source + "_2") { target -> ids.forEach { candidates[it].attributes[field] = target }; refresh(); openTrainingSampleManager(layer) }
                }.show()
        }
    }

    private fun rasterToolbox() = menu("Raster Processing Toolbox", listOf(
        "Raster Calculator (band A expression)", "Reproject raster", "Resample raster",
        "Band statistics", "Clip raster by vector layer (extent / polygon mask)", "Convert raster format (GeoTIFF / PNG / JPEG / VRT)",
        "Raster Reclassify (histogram / manual breaks)", "NDI Calculation", "Composite Raster"
    )) { choice ->
        if (choice == 7) { ndiCalculationDialog(); return@menu }
        if (choice == 8) { compositeRasterStackDialog(); return@menu }
        if (rasters.isEmpty()) { message("Load a raster dataset first"); return@menu }
        menu("Choose input raster", rasters.map { it.name }) { index ->
            val raster = rasters[index]
            if (raster.sourcePath.isBlank() || !File(raster.sourcePath).exists()) message("Original raster source is unavailable. Re-add the source raster.")
            else when (choice) {
                0 -> rasterExpression(raster)
                1 -> rasterReprojectDialog(raster)
                2 -> rasterResampleDialog(raster)
                3 -> Thread { val result = runCatching { PythonEngine.rasterStatistics(this, raster.sourcePath) }.getOrElse { "Statistics failed: ${it.message}" }; runOnUiThread { message(result) } }.start()
                4 -> rasterClipLayerDialog(raster)
                5 -> menu("Output format", listOf("GeoTIFF", "PNG", "JPEG", "VRT")) { format ->
                    val drivers = listOf("GTiff", "PNG", "JPEG", "VRT")
                    val ext = listOf("tif", "png", "jpg", "vrt")[format]
                    runRasterJob("Converted_Raster", ext) { output -> PythonEngine.rasterConvert(this, raster.sourcePath, output.absolutePath, drivers[format]) }
                }
                6 -> rasterReclassifyDialog(raster)
            }
        }
    }



    private fun rasterReclassifyDialog(raster: GisRasterLayer) {
        if (raster.sourcePath.isBlank() || !File(raster.sourcePath).exists()) {
            message("Original raster source is unavailable. Re-add the source raster.")
            return
        }
        status.text = "Reading raster histogram…"
        Thread {
            val histogram = runCatching { PythonEngine.rasterHistogram(this, raster.sourcePath) }
            runOnUiThread {
                val raw = histogram.getOrNull()
                if (raw == null) {
                    message("Could not calculate raster histogram:\n\${histogram.exceptionOrNull()?.message}")
                    status.text = "Histogram failed"
                    return@runOnUiThread
                }
                try {
                    val data = JSONObject(raw)
                    val min = data.getDouble("min")
                    val max = data.getDouble("max")
                    val bins = data.getJSONArray("bins")
                    val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(6)) }
                    fun heading(label: String) {
                        panel.addView(TextView(this).apply {
                            text = label.uppercase(Locale.ROOT); textSize = 11f
                            setTextColor(0xff9db5c8.toInt()); setTypeface(null, 1); setPadding(0, dp(9), 0, dp(4))
                        })
                    }
                    heading("SOURCE RASTER")
                    panel.addView(TextView(this).apply {
                        text = String.format(Locale.US, "%s\\nMinimum: %.6f   Maximum: %.6f", raster.name, min, max)
                        textSize = 12f; setTextColor(uiText); setPadding(0, dp(3), 0, dp(4))
                    })
                    heading("HISTOGRAM • 20 BINS")
                    val histogramText = buildString {
                        for (i in 0 until bins.length()) {
                            val item = bins.getJSONObject(i)
                            append(String.format(Locale.US, "%10.4f – %10.4f  |  %d",
                                item.getDouble("from"), item.getDouble("to"), item.getLong("count")))
                            if (i < bins.length() - 1) append('\n')
                        }
                    }
                    panel.addView(TextView(this).apply {
                        text = histogramText; textSize = 10f; typeface = android.graphics.Typeface.MONOSPACE
                        setTextColor(uiText); setPadding(dp(7), dp(7), dp(7), dp(7)); background = rounded(0xff304354.toInt(), dp(6))
                    })
                    heading("CLASSIFICATION METHOD")
                    val method = Spinner(this).apply {
                        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                            listOf("Equal interval (histogram range)", "Quantile (histogram frequency)", "Manual break values"))
                    }
                    panel.addView(method, LinearLayout.LayoutParams(-1, dp(44)))
                    heading("NUMBER OF CLASSES")
                    val classCount = EditText(this).apply {
                        setText("5"); inputType = android.text.InputType.TYPE_CLASS_NUMBER; setSingleLine(true); textSize = 14f; hint = "e.g. 5"
                    }
                    panel.addView(classCount, LinearLayout.LayoutParams(-1, dp(44)))
                    heading("MANUAL BREAK VALUES • OPTIONAL")
                    val breaks = EditText(this).apply {
                        hint = "e.g. 10, 25, 50, 100  (N−1 breaks)"
                        textSize = 13f; minLines = 2; maxLines = 3
                        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    }
                    panel.addView(breaks, LinearLayout.LayoutParams(-1, dp(70)))
                    panel.addView(TextView(this).apply {
                        text = "Histogram methods derive class boundaries from valid pixel frequencies. Manual mode uses your break values. Output pixel values are class IDs 1…N; NoData remains NoData."
                        textSize = 11f; setTextColor(uiMuted); setPadding(0, dp(7), 0, dp(4))
                    })
                    method.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                            breaks.isEnabled = position == 2
                            classCount.isEnabled = true
                        }
                    }
                    val dialog = AlertDialog.Builder(this).setTitle("Raster Reclassify • " + raster.name)
                        .setView(ScrollView(this).apply { addView(panel) }).setNegativeButton("Cancel", null)
                        .setPositiveButton("Run", null).create()
                    dialog.setOnShowListener {
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                            val count = classCount.text.toString().toIntOrNull()
                            val manualBreaks = breaks.text.toString().trim()
                            val mode = when (method.selectedItemPosition) { 1 -> "quantile"; 2 -> "manual"; else -> "equal" }
                            if (count == null || count !in 2..255) {
                                message("Enter a class number from 2 to 255"); return@setOnClickListener
                            }
                            if (mode == "manual") {
                                val enteredBreaks = manualBreaks.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                                if (enteredBreaks.size != count - 1) {
                                    message("For $count classes, enter exactly ${count - 1} break values."); return@setOnClickListener
                                }
                            }
                            dialog.dismiss()
                            val safe = raster.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "Raster" }
                            runRasterJob(safe + "_Reclassified", "tif") { output ->
                                PythonEngine.rasterReclassify(this, raster.sourcePath, output.absolutePath, mode, count ?: 0, manualBreaks)
                            }
                        }
                    }
                    dialog.show()
                    status.text = "Histogram ready • " + data.optInt("valid_pixels") + " valid pixels"
                } catch (e: Exception) {
                    message("Could not display histogram:\\n" + e.message)
                    status.text = "Histogram display failed"
                }
            }
        }.start()
    }

    private fun rasterClipLayerDialog(raster: GisRasterLayer) {
        if (layers.isEmpty()) {
            message("Load a polygon shapefile or vector layer first. Shapefile layers can be loaded through Add Data.")
            return
        }
        menu("Choose clip shapefile / vector layer", layers.map { it.name }) { layerIndex ->
            val layer = layers[layerIndex]
            if (layer.features.isEmpty()) {
                message("The selected vector layer has no features")
                return@menu
            }
            menu("Clip method • ${layer.name}", listOf(
                "Output extent of layer (rectangular crop)",
                "Clip by polygon shape (outside becomes NoData)"
            )) { method ->
                val modeName = if (method == 0) "extent" else "mask"
                val geoJson = GeoJson.encode(layer)
                runRasterJob(
                    if (method == 0) "Raster_Clip_Extent" else "Raster_Clip_Mask", "tif"
                ) { output ->
                    PythonEngine.rasterClipByLayer(
                        this, raster.sourcePath, output.absolutePath, geoJson, modeName
                    )
                }
            }
        }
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

    private fun showPythonWindow() {
        val layerItems = mutableListOf<Triple<String, String, String>>()
        fun syncPythonLayers() {
            layerItems.clear()
            val vectorDir = File(cacheDir, "python_layers").apply { mkdirs() }
            rasters.forEach { raster ->
                val path = raster.sourcePath.ifBlank { raster.pngPath }
                if (path.isNotBlank()) layerItems.add(Triple(raster.name, "Raster", path))
            }
            layers.forEach { layer ->
                val file = File(vectorDir, "${layer.id}.geojson")
                runCatching { file.writeText(GeoJson.encode(layer), Charsets.UTF_8) }
                if (file.exists()) layerItems.add(Triple(layer.name, "Vector", file.absolutePath))
            }
            val payload = org.json.JSONArray()
            rasters.forEach { raster ->
                val path = raster.sourcePath.ifBlank { raster.pngPath }
                if (path.isNotBlank()) payload.put(JSONObject()
                    .put("id", raster.id).put("name", raster.name).put("type", "Raster")
                    .put("path", path).put("crs", ""))
            }
            layers.forEach { layer ->
                val file = File(vectorDir, "${layer.id}.geojson")
                if (file.exists()) payload.put(JSONObject()
                    .put("id", layer.id).put("name", layer.name).put("type", "Vector")
                    .put("path", file.absolutePath).put("crs", layer.crs)
                    .put("geometry_type", layer.geometryType))
            }
            PythonEngine.setPythonLayers(this, payload.toString())
        }

        syncPythonLayers()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(0xff1f2b38.toInt())
        }
        panel.addView(TextView(this).apply {
            text = "Python 3.13 • persistent session • NumPy, Pandas, Matplotlib, GDAL/OGR, Rasterio"
            textSize = 11f; setTextColor(uiMuted); setPadding(0, 0, 0, dp(7))
        })
        val editor = EditText(this).apply {
            setText("# aGIS Python Window\nimport numpy as np\nimport pandas as pd\nimport matplotlib.pyplot as plt\nfrom osgeo import gdal, ogr\nimport rasterio\n")
            textSize = 13f; setTextColor(0xffe5edf4.toInt()); setHintTextColor(uiMuted)
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = Gravity.TOP or Gravity.START; minLines = 8; maxLines = 18
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(dp(9), dp(8), dp(9), dp(8))
            background = rounded(0xff17222d.toInt(), dp(6))
        }
        panel.addView(editor, LinearLayout.LayoutParams(-1, dp(230)))
        val signatureHint = TextView(this).apply {
            text = "Python IntelliSense • type agis. / np. / pd. / plt. or press Ctrl+Space"
            textSize = 10f; setTextColor(0xff83b9df.toInt())
            setPadding(dp(7), dp(5), dp(7), dp(5))
            setBackgroundColor(0xff243545.toInt())
        }
        panel.addView(signatureHint, LinearLayout.LayoutParams(-1, dp(30)))
        val output = TextView(this).apply {
            text = "Output will appear here."; textSize = 11f
            setTextColor(uiText); setPadding(dp(8), dp(7), dp(8), dp(7))
            setTextIsSelectable(true); setBackgroundColor(0xff17222d.toInt())
        }
        val outputScroll = ScrollView(this).apply { addView(output) }
        panel.addView(TextView(this).apply {
            text = "OUTPUT"; textSize = 10f; setTypeface(null, 1)
            setTextColor(0xff83b9df.toInt()); setPadding(0, dp(9), 0, dp(4))
        })
        panel.addView(outputScroll, LinearLayout.LayoutParams(-1, dp(100)))
        val plotPreview = ImageView(this).apply {
            visibility = View.GONE
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xff17222d.toInt())
        }
        panel.addView(plotPreview, LinearLayout.LayoutParams(-1, dp(210)))

        fun insertAtCursor(value: String) {
            val startPos = minOf(editor.selectionStart, editor.selectionEnd).coerceAtLeast(0)
            val endPos = maxOf(editor.selectionStart, editor.selectionEnd).coerceAtLeast(startPos)
            editor.text.replace(startPos, endPos, value)
            editor.setSelection(startPos + value.length)
            editor.requestFocus()
        }
        fun showLayerSuggestions() {
            syncPythonLayers()
            if (layerItems.isEmpty()) {
                message("No raster or vector layers are currently available in Contents.")
                return
            }
            var layerDialog: AlertDialog? = null
            val list = ListView(this).apply {
                divider = android.graphics.drawable.ColorDrawable(0xff405365.toInt())
                dividerHeight = dp(1)
                adapter = object : android.widget.BaseAdapter() {
                    override fun getCount() = layerItems.size
                    override fun getItem(position: Int) = layerItems[position]
                    override fun getItemId(position: Int) = position.toLong()
                    override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup?): View {
                        val item = layerItems[position]
                        return (convertView as? TextView ?: TextView(this@MainActivity).apply {
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            setTextColor(Color.WHITE); textSize = 13f
                        }).apply { text = (if (item.second == "Raster") "▧  " else "▤  ") + item.first + "  •  " + item.second }
                    }
                }
                setOnItemClickListener { _, _, position, _ ->
                    val item = layerItems[position]
                    val id = if (item.second == "Raster") rasters.firstOrNull { it.name == item.first && (it.sourcePath.ifBlank { it.pngPath }) == item.third }?.id
                        else layers.firstOrNull { it.name == item.first && File(File(cacheDir, "python_layers"), "${it.id}.geojson").absolutePath == item.third }?.id
                    if (id != null) insertAtCursor("agis.get_layer(${JSONObject.quote(item.first)}, layer_id=${JSONObject.quote(id)})")
                    else insertAtCursor("agis.get_layer(${JSONObject.quote(item.first)})")
                    layerDialog?.dismiss()
                }
            }
            layerDialog = AlertDialog.Builder(this).setTitle("Insert Contents Layer")
                .setView(list.apply { layoutParams = LinearLayout.LayoutParams(-1, dp(300)) })
                .setNegativeButton("Close", null).create()
            layerDialog?.show()
            layerDialog?.window?.setLayout((resources.displayMetrics.widthPixels * 0.82).toInt(), dp(420))
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
        }
        actions.addView(smallButton("Insert Layer") { showLayerSuggestions() })
        actions.addView(smallButton("Clear output") { output.text = ""; plotPreview.setImageDrawable(null); plotPreview.visibility = View.GONE })
        actions.addView(smallButton("Run") {
            syncPythonLayers()
            val code = editor.text.toString()
            output.text = "Running…"
            plotPreview.visibility = View.GONE
            status.text = "Python code executing…"
            Thread {
                val result = runCatching { PythonEngine.executePython(this, code) }
                    .getOrElse { PythonEngine.PythonRunResult("Python error: ${it.javaClass.simpleName}: ${it.message}", null) }
                val bitmap = result.plotPath?.let { path -> runCatching { BitmapFactory.decodeFile(path) }.getOrNull() }
                runOnUiThread {
                    output.text = result.output
                    if (bitmap != null) {
                        plotPreview.setImageBitmap(bitmap)
                        plotPreview.visibility = View.VISIBLE
                    } else {
                        plotPreview.setImageDrawable(null)
                        plotPreview.visibility = View.GONE
                    }
                    status.text = if (result.output.startsWith("Traceback")) "Python execution failed" else "Python execution finished"
                }
            }.start()
        })
        panel.addView(actions, LinearLayout.LayoutParams(-1, dp(44)))
        val dialog = AlertDialog.Builder(this).setTitle("Python Window").setView(panel)
            .setNegativeButton("Close", null).create()
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), -2)
        PythonIntelliSense.attach(this, editor, signatureHint) {
            showLayerSuggestions()
        }
    }

    private fun rasterExpression(raster: GisRasterLayer) {
        if (rasters.isEmpty()) { message("Load at least one raster first"); return }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 8)
        }
        fun heading(label: String) {
            panel.addView(TextView(this).apply {
                text = label; textSize = 13f; setTextColor(0xff24445f.toInt())
                setPadding(0, 12, 0, 5); typeface = android.graphics.Typeface.DEFAULT_BOLD
            })
        }
        heading("INPUT RASTERS  •  choose a dataset and band for each variable")
        val rasterNames = rasters.map { it.name }
        val rows = linkedMapOf<String, Pair<Spinner, EditText>>()
        val rowContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (i in 0 until minOf(8, rasters.size.coerceAtLeast(3))) {
            val variable = ('A'.code + i).toChar().toString()
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply {
                text = variable; textSize = 15f; typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(0xff1677bd.toInt()); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(34), dp(46)))
            val spinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, rasterNames)
                val preferred = when {
                    variable == "A" -> rasters.indexOf(raster).coerceAtLeast(0)
                    i < rasters.size -> i
                    else -> 0
                }
                setSelection(preferred)
            }
            row.addView(spinner, LinearLayout.LayoutParams(0, dp(48), 1f))
            val band = EditText(this).apply {
                setText("1"); hint = "Band"; textSize = 13f
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                gravity = Gravity.CENTER
                setPadding(4, 2, 4, 2)
            }
            row.addView(band, LinearLayout.LayoutParams(dp(62), dp(48)))
            rowContainer.addView(row)
            rows[variable] = spinner to band
        }
        panel.addView(rowContainer)
        heading("AUTOMATIC RASTER ALIGNMENT")
        val resampling = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf(
                "Bilinear • continuous imagery / indices",
                "Nearest neighbour • categorical classes",
                "Cubic • smooth continuous surfaces"
            ))
            setSelection(0)
        }
        panel.addView(resampling, LinearLayout.LayoutParams(-1, dp(44)))
        panel.addView(TextView(this).apply {
            text = "All inputs are automatically aligned to raster A's CRS, cell size, extent and pixel grid."
            textSize = 10f; setTextColor(0xff526779.toInt()); setPadding(4, 2, 4, 6)
        })
        heading("EXPRESSION  •  use A, B, C... and functions below")
        val expression = EditText(this).apply {
            setText(if (rasters.size >= 2) "(A - B) / (A + B)" else "A * 1.0")
            hint = "(A - B) / (A + B)"
            textSize = 14f
            gravity = Gravity.TOP or Gravity.START
            minLines = 4
            maxLines = 7
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(12, 10, 12, 10)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xfff1f5f8.toInt()); cornerRadius = dp(7).toFloat()
                setStroke(dp(1), 0xffaab9c6.toInt())
            }
        }
        panel.addView(expression, LinearLayout.LayoutParams(-1, dp(112)))
        heading("FUNCTIONS")
        val categories = listOf("Math", "Trigonometry", "Conditional", "Boolean / Comparison", "Raster / NoData")
        val functionSets = mapOf(
            "Math" to listOf("sqrt()", "log()", "log10()", "exp()", "abs()", "power(,)", "minimum(,)", "maximum(,)", "floor()", "ceil()", "round()"),
            "Trigonometry" to listOf("sin()", "cos()", "tan()", "arcsin()", "arccos()", "arctan()", "sinh()", "cosh()"),
            "Conditional" to listOf("Con(,,)", "where(,,)", "clip(,,)"),
            "Boolean / Comparison" to listOf(">", ">=", "<", "<=", "==", "!=", "&", "|"),
            "Raster / NoData" to listOf("IsNull()", "isnull()")
        )
        val functionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val categorySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, categories)
        }
        functionRow.addView(categorySpinner, LinearLayout.LayoutParams(-1, dp(46)))
        panel.addView(functionRow)
        val functionButtons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(functionButtons)
        fun insertAtCursor(value: String) {
            val start = expression.selectionStart.coerceAtLeast(0)
            val end = expression.selectionEnd.coerceAtLeast(start)
            expression.text.replace(start, end, value)
            val cursor = start + value.length
            expression.setSelection(cursor.coerceAtMost(expression.text.length))
            expression.requestFocus()
        }
        fun refreshFunctions(category: String) {
            functionButtons.removeAllViews()
            val items = functionSets[category] ?: emptyList()
            items.chunked(3).forEach { group ->
                val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                group.forEach { item ->
                    val button = TextView(this).apply {
                        text = item; textSize = 12f; gravity = Gravity.CENTER
                        setTextColor(0xff173b59.toInt()); setPadding(8, 9, 8, 9)
                        background = android.graphics.drawable.GradientDrawable().apply {
                            setColor(0xffe5edf4.toInt()); cornerRadius = dp(5).toFloat()
                        }
                        setOnClickListener { insertAtCursor(item) }
                    }
                    line.addView(button, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                        setMargins(3, 3, 3, 3)
                    })
                }
                functionButtons.addView(line)
            }
        }
        categorySpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                refreshFunctions(categories[position])
            }
        }
        refreshFunctions(categories.first())
        heading("OPERATORS")
        val operators = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("+", "-", "*", "/", "**", "(", ")", ">", ">=", "&", "|").forEach { op ->
            val button = TextView(this).apply {
                text = op; textSize = 13f; gravity = Gravity.CENTER
                setTextColor(0xff173b59.toInt()); setPadding(7, 9, 7, 9)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xffe5edf4.toInt()); cornerRadius = dp(5).toFloat()
                }
                setOnClickListener { insertAtCursor(op) }
            }
            operators.addView(button, LinearLayout.LayoutParams(0, dp(38), 1f).apply { setMargins(2, 2, 2, 2) })
        }
        panel.addView(operators)
        heading("SYNTAX & EXAMPLES")
        panel.addView(TextView(this).apply {
            text = "NDVI: (A - B) / (A + B)\nEVI: 2.5 * ((A - B) / (A + 6 * B - 7.5 * C + 1))\nThreshold: Con(A > 0.3, 1, 0)\nNoData test: IsNull(A)\nInputs must share the same CRS, cell size, extent and pixel alignment."
            textSize = 11f; setTextColor(0xff526779.toInt()); setPadding(4, 4, 4, 8)
        })
        heading("OUTPUT")
        val outputName = EditText(this).apply { setText("Raster_Calculator"); hint = "Output raster name" }
        panel.addView(outputName)
        val scroll = ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this).setTitle("Raster Calculator • Map Algebra").setView(scroll)
            .setPositiveButton("Run") { _, _ ->
                try {
                    val inputs = JSONObject()
                    rows.forEach { (key, controls) ->
                        val selected = rasters.getOrNull(controls.first.selectedItemPosition)
                            ?: throw IllegalArgumentException("Choose a raster for input $key.")
                        if (selected.sourcePath.isBlank()) {
                            throw IllegalArgumentException("Input $key has no readable raster source path.")
                        }
                        val bandNumber = controls.second.text.toString().toIntOrNull()
                            ?: throw IllegalArgumentException("Enter a valid band number for input $key.")
                        if (bandNumber < 1) throw IllegalArgumentException("Band number for input $key must be at least 1.")
                        inputs.put(key, JSONObject().put("path", selected.sourcePath).put("band", bandNumber))
                    }
                    val expr = expression.text.toString().trim()
                    if (expr.isBlank()) { message("Enter a raster expression"); return@setPositiveButton }
                    runRasterJob(outputName.text.toString().ifBlank { "Raster_Calculator" }, "tif") { output ->
                        PythonEngine.rasterCalculatorMulti(this, inputs.toString(), expr, output.absolutePath, when (resampling.selectedItemPosition) {
                            1 -> "nearest"
                            2 -> "cubic"
                            else -> "bilinear"
                        })
                    }
                } catch (e: Exception) {
                    message("Raster Calculator input error: ${e.message}")
                }
            }.setNegativeButton("Cancel", null).show()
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
        showToolProgress(name.replace('_', ' ') + " running")
        Thread {
            val result = runCatching { job(output); output }
            runOnUiThread {
                result.onSuccess { file ->
                    status.text = "Raster processing complete • loading output layer…"
                    if (extension.lowercase(Locale.ROOT) in listOf("tif", "tiff", "img", "vrt", "png", "jpg", "jpeg")) {
                        importRaster(file, file.nameWithoutExtension)
                    }
                    pendingRasterOutput = file
                    hideToolProgress()
                    AlertDialog.Builder(this).setTitle("Raster processing complete")
                        .setMessage("Output automatically added to Contents when it is a supported raster.\n\nOutput: ${file.name}\n\nYou can export it from the layer options.")
                        .setPositiveButton("OK") { _, _ -> pendingRasterOutput = null }
                        .setNeutralButton("Export file") { _, _ ->
                            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"
                                putExtra(Intent.EXTRA_TITLE, file.name)
                            }, rasterSaveCode)
                        }.show()
                    status.text = "Raster processing completed • output added to Contents"
                }.onFailure { hideToolProgress(); message("Raster processing failed:\n${it.message}"); status.text = "Raster processing failed" }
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
        showToolProgress("Exporting vector dataset")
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
                    hideToolProgress()
                }.onFailure { hideToolProgress(); message("${format} export failed:\n${it.message}"); status.text = "Export failed" }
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


    private fun handleMapEditTouch(event: MotionEvent): Boolean {
        if (mode != "DragFeature" && mode != "DragVertex" && mode != "DragResize") return false
        if (selectedLayer !in layers.indices || selectedFeature !in layers[selectedLayer].features.indices) return false
        val projection = map?.projection ?: return false
        val feature = layers[selectedLayer].features[selectedFeature]
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val original = feature.geometry.copy()
                val start = projection.fromScreenLocation(PointF(event.x, event.y))
                if (mode == "DragVertex") {
                    val nearest = original.coordinates.mapIndexed { index, coordinate ->
                        val screen = projection.toScreenLocation(LatLng(coordinate.y, coordinate.x))
                        Pair(index, kotlin.math.hypot((screen.x - event.x).toDouble(), (screen.y - event.y).toDouble()))
                    }.minByOrNull { it.second }
                    if (nearest == null || nearest.second > 34.0) return false
                    dragHandleIndex = nearest.first
                } else {
                    val hit = GeometryFactory().createPoint(Coordinate(start.longitude, start.latitude))
                    val tolerance = (0.00015 * 2.0.pow(12.0 - (map?.cameraPosition?.zoom ?: 10.0))).coerceIn(0.00003, 0.015)
                    if (original.distance(hit) > tolerance) return false
                }
                pushUndo()
                dragStartPoint = start
                dragOriginalGeometry = original
                if (mode == "DragResize") {
                    val center = original.centroid.coordinate
                    val screen = projection.toScreenLocation(LatLng(center.y, center.x))
                    dragStartRadius = kotlin.math.hypot((event.x - screen.x).toDouble(), (event.y - screen.y).toDouble()).coerceAtLeast(1.0)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val start = dragStartPoint ?: return true
                val original = dragOriginalGeometry ?: return true
                val current = projection.fromScreenLocation(PointF(event.x, event.y))
                val updated = original.copy()
                when (mode) {
                    "DragVertex" -> {
                        var index = 0
                        val target = dragHandleIndex
                        val last = updated.coordinates.lastIndex
                        updated.apply(org.locationtech.jts.geom.CoordinateFilter { coordinate ->
                            if (index == target || (target == 0 && index == last) || (target == last && index == 0)) {
                                coordinate.x = current.longitude
                                coordinate.y = current.latitude
                            }
                            index++
                        })
                    }
                    "DragFeature" -> {
                        val dx = current.longitude - start.longitude
                        val dy = current.latitude - start.latitude
                        updated.apply(org.locationtech.jts.geom.CoordinateFilter { c -> c.x += dx; c.y += dy })
                    }
                    "DragResize" -> {
                        val center = original.centroid.coordinate
                        val screen = projection.toScreenLocation(LatLng(center.y, center.x))
                        val radius = kotlin.math.hypot((event.x - screen.x).toDouble(), (event.y - screen.y).toDouble())
                        val factor = (radius / dragStartRadius).coerceIn(0.01, 100.0)
                        updated.apply(org.locationtech.jts.geom.CoordinateFilter { c ->
                            c.x = center.x + (c.x - center.x) * factor
                            c.y = center.y + (c.y - center.y) * factor
                        })
                    }
                }
                updated.geometryChanged()
                feature.geometry = updated
                render()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragStartPoint = null
                dragOriginalGeometry = null
                dragHandleIndex = -1
                render()
                status.text = "Map geometry edited in memory. Export the layer to save the changes."
                return true
            }
        }
        return false
    }


    private fun hasSelectedFeature(): Boolean =
        selectedLayer in layers.indices && selectedFeature in layers[selectedLayer].features.indices

    private fun addVertexAt(point: LatLng) {
        if (!hasSelectedFeature()) { mode = null; message("Select a feature first"); return }
        val feature = layers[selectedLayer].features[selectedFeature]
        val polygon = feature.geometry as? org.locationtech.jts.geom.Polygon
        val line = if (polygon != null) polygon.exteriorRing as org.locationtech.jts.geom.LineString
                   else feature.geometry as? org.locationtech.jts.geom.LineString
        if (line == null) { message("Add vertex supports LineString and Polygon boundaries"); mode = null; return }
        val coordinates = line.coordinates.toMutableList()
        val query = Coordinate(point.longitude, point.latitude)
        var segment = 0
        var minDistance = Double.MAX_VALUE
        for (i in 0 until coordinates.size - 1) {
            val distance = org.locationtech.jts.geom.LineSegment(coordinates[i], coordinates[i + 1]).distance(query)
            if (distance < minDistance) { minDistance = distance; segment = i }
        }
        val tolerance = (0.00015 * 2.0.pow(12.0 - (map?.cameraPosition?.zoom ?: 10.0))).coerceIn(0.00003, 0.015)
        if (minDistance > tolerance) { status.text = "Tap closer to a line segment or polygon boundary"; mode = null; return }
        pushUndo()
        coordinates.add(segment + 1, query)
        val factory = GeometryFactory()
        val ring = if (polygon != null) {
            if (!coordinates.first().equals2D(coordinates.last())) coordinates.add(coordinates.first())
            factory.createLinearRing(coordinates.toTypedArray())
        } else null
        feature.geometry = if (polygon != null) {
            factory.createPolygon(ring!!,
                Array(polygon.numInteriorRing) { i -> factory.createLinearRing(polygon.getInteriorRingN(i).coordinates) })
        } else factory.createLineString(coordinates.toTypedArray())
        mode = null
        render()
        status.text = "Vertex added • export the layer to save the edit"
    }

    private fun deleteVertexAt(point: LatLng) {
        if (!hasSelectedFeature()) { mode = null; message("Select a feature first"); return }
        val feature = layers[selectedLayer].features[selectedFeature]
        val polygon = feature.geometry as? org.locationtech.jts.geom.Polygon
        val line = if (polygon != null) polygon.exteriorRing as org.locationtech.jts.geom.LineString
                   else feature.geometry as? org.locationtech.jts.geom.LineString
        if (line == null) { message("Delete vertex supports LineString and Polygon boundaries"); mode = null; return }
        val coordinates = line.coordinates.toMutableList()
        val query = Coordinate(point.longitude, point.latitude)
        val index = coordinates.indices.minByOrNull { coordinates[it].distance(query) } ?: return
        val tolerance = (0.00015 * 2.0.pow(12.0 - (map?.cameraPosition?.zoom ?: 10.0))).coerceIn(0.00003, 0.015)
        if (coordinates[index].distance(query) > tolerance) { status.text = "Tap closer to a vertex"; mode = null; return }
        val closed = polygon != null
        if (coordinates.size < if (closed) 5 else 3) {
            message("Cannot delete vertex: geometry would become invalid")
            mode = null
            return
        }
        val actual = if (closed && index == coordinates.lastIndex) 0 else index
        pushUndo()
        coordinates.removeAt(actual)
        if (closed) coordinates[coordinates.lastIndex] = coordinates.first()
        val factory = GeometryFactory()
        feature.geometry = if (closed) {
            val shell = factory.createLinearRing(coordinates.toTypedArray())
            factory.createPolygon(shell,
                Array(polygon!!.numInteriorRing) { i -> factory.createLinearRing(polygon.getInteriorRingN(i).coordinates) })
        } else factory.createLineString(coordinates.toTypedArray())
        mode = null
        render()
        status.text = "Vertex deleted • export the layer to save the edit"
    }

    private fun moveSelectedFeatureTo(destination: LatLng) {
        if (selectedLayer !in layers.indices || selectedFeature !in layers[selectedLayer].features.indices) { mode = null; message("Select a feature first"); return }
        val geometry = layers[selectedLayer].features[selectedFeature].geometry
        pushUndo()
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
        pushUndo()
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
                pushUndo()
                val center = geometry.centroid.coordinate
                geometry.apply(org.locationtech.jts.geom.CoordinateFilter { coordinate ->
                    coordinate.x = center.x + (coordinate.x - center.x) * scale
                    coordinate.y = center.y + (coordinate.y - center.y) * scale
                })
                geometry.geometryChanged(); render(); refresh(); status.text = "Feature resized by factor $scale"
            }.setNegativeButton("Cancel", null).show()
    }

    private fun exportWebMap() {
        val camera = map?.cameraPosition
        val center = camera?.target ?: LatLng(23.81, 90.41)
        val zoom = camera?.zoom ?: 6.0
        status.text = "Preparing standalone HTML web map…"
        showToolProgress("Building web map HTML")
        Thread {
            val result = runCatching {
                val html = WebMapExporter.build(layers.toList(), rasters.toList(),
                    center.latitude, center.longitude, zoom, currentBasemap)
                File(cacheDir, "aGIS_Web_Map_${System.currentTimeMillis()}.html").apply {
                    writeText(html, Charsets.UTF_8)
                }
            }
            runOnUiThread {
                result.onSuccess { file ->
                    pendingWebMapFile = file
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "text/html"
                        putExtra(Intent.EXTRA_TITLE, "aGIS_Web_Map.html")
                    }, webMapSaveCode)
                    status.text = "Web map ready • choose where to save the HTML file"
                    hideToolProgress()
                }.onFailure {
                    hideToolProgress()
                    status.text = "Web map export failed"
                    message("Could not create web map HTML.\\n\\n${it.message}")
                }
            }
        }.start()
    }

    private fun showLayout() { LayoutSession.set(layers, rasters); startActivity(Intent(this, LayoutActivity::class.java)) }
    private fun message(text: String) { AlertDialog.Builder(this).setMessage(text).setPositiveButton("OK", null).show() }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); mapView.onResume() }
    override fun onPause() { mapView.onPause(); super.onPause() }
    override fun onStop() { mapView.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onDestroy() { mapView.onDestroy(); super.onDestroy() }
}
