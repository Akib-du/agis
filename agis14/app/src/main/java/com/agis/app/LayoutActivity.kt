package com.agis.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.*
import android.os.Bundle
import android.provider.MediaStore
import android.content.ContentValues
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import kotlin.math.min
import kotlin.math.ceil
import kotlin.math.pow
import java.util.Locale

class LayoutActivity : Activity() {
    private lateinit var page: LayoutPage
    private val items = mutableListOf<LayoutItem>()
    private var nextId = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xff202d3a.toInt()) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0xff172432.toInt()) }
        header.addView(TextView(this).apply {
            text = "aGIS  /  Print Layout Designer"; textSize = 17f; setTextColor(Color.WHITE); setPadding(14, 12, 8, 12)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(toolButton("Export PNG") { export() })
        root.addView(header)

        val ribbonHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff243647.toInt())
        }
        val tabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(4, 3, 4, 0)
            setBackgroundColor(0xff172b3b.toInt())
        }
        val ribbonScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
        }
        val ribbonContent = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(3, 2, 3, 3)
        }
        ribbonScroll.addView(ribbonContent)
        fun ribbonGroup(title: String, entries: List<Pair<String, () -> Unit>>) {
            val group = LinearLayout(this@LayoutActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(5, 0, 5, 0)
            }
            val row = LinearLayout(this@LayoutActivity).apply { orientation = LinearLayout.HORIZONTAL }
            entries.forEach { (label, action) -> row.addView(toolButton(label, action)) }
            group.addView(row)
            group.addView(TextView(this@LayoutActivity).apply {
                text = title.uppercase(Locale.ROOT)
                textSize = 9f
                gravity = Gravity.CENTER
                setTextColor(0xffa9c4d8.toInt())
                setPadding(2, 1, 2, 0)
            })
            ribbonContent.addView(group)
        }
        val tabButtons = linkedMapOf<String, TextView>()
        fun renderRibbon(tab: String) {
            ribbonContent.removeAllViews()
            tabButtons.forEach { (name, button) ->
                button.setTextColor(if (name == tab) Color.WHITE else 0xffb8c9d8.toInt())
                button.setBackgroundColor(if (name == tab) 0xff356b9a.toInt() else Color.TRANSPARENT)
            }
            when (tab) {
                "Insert" -> {
                    ribbonGroup("Map", listOf(
                        "Map Frame" to { addItem("Map Frame") }, "Legend" to { addItem("Legend") },
                        "North Arrow" to { addItem("North Arrow") }, "Scale Bar" to { addItem("Scale Bar") }
                    ))
                    ribbonGroup("Elements", listOf(
                        "Title" to { addItem("Text"); items.lastOrNull()?.text = "Map Title"; page.invalidate() },
                        "Text" to { addItem("Text") }, "Picture" to { addItem("Picture") },
                        "Shape" to { addItem("Symbol") }, "Table" to { addItem("Table") },
                        "Grid" to { configureGrid() }, "Dynamic Text" to { addItem("Text"); items.lastOrNull()?.text = "Dynamic Text"; page.invalidate() }
                    ))
                }
                "Layout" -> {
                    ribbonGroup("Navigation", listOf(
                        "Explore" to { toast("Drag the page to pan; pinch to zoom") },
                        "Activate Map" to { items.firstOrNull { it.type == "Map Frame" }?.let { page.select(it); editSelected() } }
                    ))
                    ribbonGroup("Page", listOf(
                        "Page Setup" to { configurePageSetup() }, "Guides / Rulers" to { configurePageSetup() },
                        "Export Layout" to { export() }
                    ))
                }
                "Graphics & Text" -> {
                    ribbonGroup("Draw", listOf(
                        "Rectangle" to { addItem("Rectangle") }, "Circle" to { addItem("Circle") },
                        "Line" to { addItem("Line") }, "Polygon" to { addItem("Polygon") }
                    ))
                    ribbonGroup("Arrange", listOf(
                        "Properties" to { editSelected() }, "Arrange" to { editSelected() },
                        "Delete" to { deleteSelected() }
                    ))
                }
            }
        }
        listOf("Insert", "Layout", "Graphics & Text").forEach { tab ->
            val button = TextView(this).apply {
                text = tab
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(13, 9, 13, 9)
                setTextColor(0xffb8c9d8.toInt())
                setOnClickListener { renderRibbon(tab) }
            }
            tabButtons[tab] = button
            tabStrip.addView(button)
        }
        ribbonHost.addView(tabStrip)
        ribbonHost.addView(ribbonScroll)
        root.addView(ribbonHost)
        renderRibbon("Insert")

        page = LayoutPage(this, items)
        page.onSelectionChanged = { updateSelectionLabel() }
        root.addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(10, 4, 10, 4) }
        val selection = TextView(this).apply { text = "Select an element • drag to move • drag corner to resize"; textSize = 11f; setTextColor(0xffd9e4ed.toInt()) }
        footer.addView(selection, LinearLayout.LayoutParams(0, -2, 1f))
        footer.addView(toolButton("Properties") { editSelected() })
        root.addView(footer)
        setContentView(root)

        addItem("Map Frame", false)
        addItem("Legend", false)
        addItem("North Arrow", false)
        addItem("Scale Bar", false)
        page.invalidate()
    }

    private fun toolButton(label: String, action: () -> Unit) = TextView(this).apply {
        text = label; textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        setPadding(12, 10, 12, 10); background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xff304457.toInt()); cornerRadius = 9f
        }
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(3, 4, 3, 4) }
    }

    private fun addItem(type: String, select: Boolean = true) {
        val item = LayoutItem(type)
        item.id = nextId++
        if (type == "Map Frame") item.fillColor = "#00000000"
        when (type) {
            "Map Frame" -> { item.x = 65f; item.y = 65f; item.w = 650f; item.h = 460f; item.text = "Map Frame" }
            "Legend" -> { item.x = 735f; item.y = 95f; item.w = 140f; item.h = 190f }
            "North Arrow" -> { item.x = 800f; item.y = 35f; item.w = 55f; item.h = 65f }
            "Scale Bar" -> { item.x = 80f; item.y = 550f; item.w = 250f; item.h = 48f }
            "Text" -> { item.x = 350f; item.y = 570f; item.w = 280f; item.h = 55f; item.text = "Map title" }
            "Symbol" -> { item.x = 430f; item.y = 250f; item.w = 55f; item.h = 55f; item.text = "Point symbol" }
            "Table" -> { item.x = 350f; item.y = 430f; item.w = 300f; item.h = 100f; item.text = "Attribute summary" }
        }
        items.add(item)
        if (select) page.select(item)
        page.invalidate()
    }

    private fun updateSelectionLabel() { /* selection is shown on the canvas and properties dialog */ }

    private fun configurePageSetup() {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 8, 18, 4) }
        fun label(text: String) { panel.addView(TextView(this).apply { this.text = text; textSize = 12f; setPadding(0, 8, 0, 2) }) }
        fun spinner(values: List<String>, selected: String): Spinner {
            val view = Spinner(this).apply {
                adapter = ArrayAdapter(this@LayoutActivity, android.R.layout.simple_spinner_dropdown_item, values)
                setSelection(values.indexOf(selected).coerceAtLeast(0))
            }
            panel.addView(view, LinearLayout.LayoutParams(-1, 44))
            return view
        }
        fun field(title: String, value: String): EditText {
            label(title)
            return EditText(this).apply { setSingleLine(true); setText(value) }.also { panel.addView(it, LinearLayout.LayoutParams(-1, 44)) }
        }
        val sizes = listOf("A0", "A1", "A2", "A3", "A4", "A5", "Letter", "Legal", "Custom")
        label("Paper size")
        val size = spinner(sizes, page.paperSize)
        label("Orientation")
        val orientation = spinner(listOf("Landscape", "Portrait"), page.orientation)
        label("Measurement units")
        val units = spinner(listOf("Millimetres (mm)", "Inches (in)"), page.units)
        val width = field("Page width", page.pageWidthMm.toString())
        val height = field("Page height", page.pageHeightMm.toString())
        val margin = field("Page margin", page.marginMm.toString())
        label("Page background")
        val background = spinner(listOf("White", "Off-white", "Light grey", "Transparent"), page.backgroundName)
        val dpi = field("Export resolution (DPI)", page.exportDpi.toString())
        val showMargin = CheckBox(this).apply { text = "Show page margin guides"; isChecked = page.showMargin }
        val showRulers = CheckBox(this).apply { text = "Show rulers"; isChecked = page.showRulers }
        val showGuides = CheckBox(this).apply { text = "Show center alignment guides"; isChecked = page.showGuides }
        val showGrid = CheckBox(this).apply { text = "Show layout grid"; isChecked = page.showLayoutGrid }
        val snap = CheckBox(this).apply { text = "Snap elements to grid"; isChecked = page.snapToGrid }
        panel.addView(showMargin); panel.addView(showRulers); panel.addView(showGuides); panel.addView(showGrid); panel.addView(snap)
        val gridSpacing = field("Layout grid spacing (mm)", page.gridSpacingMm.toString())
        size.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val dimensions = when (sizes[position]) {
                    "A0" -> 1189f to 841f; "A1" -> 841f to 594f; "A2" -> 594f to 420f
                    "A3" -> 420f to 297f; "A4" -> 297f to 210f; "A5" -> 210f to 148f
                    "Letter" -> 279.4f to 215.9f; "Legal" -> 355.6f to 215.9f
                    else -> null
                }
                if (dimensions != null) {
                    width.setText(dimensions.first.toString()); height.setText(dimensions.second.toString())
                    width.isEnabled = false; height.isEnabled = false
                } else { width.isEnabled = true; height.isEnabled = true }
            }
        }
        // Re-apply current dimensions when the dialog opens.
        if (page.paperSize != "Custom") {
            val dimensions = when (page.paperSize) {
                "A0" -> 1189f to 841f; "A1" -> 841f to 594f; "A2" -> 594f to 420f
                "A3" -> 420f to 297f; "A4" -> 297f to 210f; "A5" -> 210f to 148f
                "Letter" -> 279.4f to 215.9f; "Legal" -> 355.6f to 215.9f
                else -> null
            }
            dimensions?.let { width.setText(it.first.toString()); height.setText(it.second.toString()) }
            width.isEnabled = false; height.isEnabled = false
        }
        AlertDialog.Builder(this).setTitle("Page Setup")
            .setView(ScrollView(this).apply { addView(panel) })
            .setPositiveButton("Apply") { _, _ ->
                var w = width.text.toString().toFloatOrNull() ?: page.pageWidthMm
                var h = height.text.toString().toFloatOrNull() ?: page.pageHeightMm
                if (units.selectedItemPosition == 1) { w *= 25.4f; h *= 25.4f }
                if (orientation.selectedItemPosition == 0 && h > w) { val t = w; w = h; h = t }
                if (orientation.selectedItemPosition == 1 && w > h) { val t = w; w = h; h = t }
                page.paperSize = size.selectedItem.toString()
                page.orientation = orientation.selectedItem.toString()
                page.units = units.selectedItem.toString()
                page.pageWidthMm = w.coerceIn(50f, 2000f); page.pageHeightMm = h.coerceIn(50f, 2000f)
                page.pageHeight = page.pageWidth * page.pageHeightMm / page.pageWidthMm
                page.marginMm = (margin.text.toString().toFloatOrNull() ?: page.marginMm).coerceIn(0f, 100f)
                page.backgroundName = background.selectedItem.toString()
                page.pageBackgroundColor = when (page.backgroundName) {
                    "Off-white" -> 0xfffffdf5.toInt(); "Light grey" -> 0xfff0f2f4.toInt()
                    "Transparent" -> Color.TRANSPARENT; else -> Color.WHITE
                }
                page.exportDpi = (dpi.text.toString().toIntOrNull() ?: page.exportDpi).coerceIn(72, 600)
                page.showMargin = showMargin.isChecked; page.showRulers = showRulers.isChecked
                page.showGuides = showGuides.isChecked; page.showLayoutGrid = showGrid.isChecked
                page.snapToGrid = snap.isChecked
                page.gridSpacingMm = (gridSpacing.text.toString().toFloatOrNull() ?: page.gridSpacingMm).coerceIn(1f, 50f)
                page.invalidate()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun configureGrid() {
        var frame = items.firstOrNull { it.type == "Map Frame" }
        if (frame == null) { addItem("Map Frame", false); frame = items.lastOrNull { it.type == "Map Frame" } }
        val target = frame ?: return
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 8, 18, 4) }
        fun check(label: String, value: Boolean) = CheckBox(this).apply { text = label; isChecked = value }.also { panel.addView(it) }
        fun field(label: String, value: String): EditText {
            panel.addView(TextView(this).apply { text = label; textSize = 12f })
            return EditText(this).apply { setSingleLine(true); setText(value) }.also { panel.addView(it) }
        }
        val enabled = check("Enable map grid", target.showGrid)
        panel.addView(TextView(this).apply { text = "Grid type"; textSize = 12f })
        val gridType = Spinner(this).apply {
            adapter = ArrayAdapter(this@LayoutActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Graticule (Latitude / Longitude)", "Measured Grid (UTM)", "Reference Grid"))
            setSelection(listOf("Graticule", "Measured Grid", "Reference Grid").indexOf(target.gridType).coerceAtLeast(0))
        }.also { panel.addView(it, LinearLayout.LayoutParams(-1, 44)) }
        val lines = check("Show grid lines", target.gridLines)
        val labels = check("Show coordinate labels", target.showGridLabels)
        val ticks = check("Show tick marks", target.gridTicks)
        panel.addView(TextView(this).apply { text = "Grid edges"; textSize = 14f })
        val top = check("Top edge", target.gridTop)
        val bottom = check("Bottom edge", target.gridBottom)
        val left = check("Left edge", target.gridLeft)
        val right = check("Right edge", target.gridRight)
        val interval = field("Grid interval (degrees; 0 = automatic)", target.gridInterval.toString())
        val tickLength = field("Tick length", target.tickLength.toString())
        val precision = field("Coordinate decimal places (0–6)", target.gridPrecision.toString())
        val labelSize = field("Coordinate label font size", target.gridLabelSize.toString())
        AlertDialog.Builder(this).setTitle("Map Grid Properties")
            .setView(ScrollView(this).apply { addView(panel) })
            .setPositiveButton("Apply") { _, _ ->
                target.showGrid = enabled.isChecked
                target.gridType = listOf("Graticule", "Measured Grid", "Reference Grid")[gridType.selectedItemPosition]
                target.gridLines = lines.isChecked
                target.showGridLabels = labels.isChecked; target.gridTicks = ticks.isChecked
                target.gridTop = top.isChecked; target.gridBottom = bottom.isChecked
                target.gridLeft = left.isChecked; target.gridRight = right.isChecked
                target.gridInterval = interval.text.toString().toFloatOrNull()?.coerceIn(0f, 100f) ?: target.gridInterval
                target.tickLength = tickLength.text.toString().toFloatOrNull()?.coerceIn(0f, 30f) ?: target.tickLength
                target.gridPrecision = precision.text.toString().toIntOrNull()?.coerceIn(0, 6) ?: target.gridPrecision
                target.gridLabelSize = labelSize.text.toString().toFloatOrNull()?.coerceIn(6f, 24f) ?: target.gridLabelSize
                page.select(target); page.invalidate()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun enableCoordinateLabels() {
        var frame = items.firstOrNull { it.type == "Map Frame" }
        if (frame == null) {
            addItem("Map Frame", false)
            frame = items.lastOrNull { it.type == "Map Frame" }
        }
        frame?.let {
            it.showGrid = true
            it.showGridLabels = true
            it.gridInterval = 0f
            page.select(it)
            page.invalidate()
            toast("Adaptive coordinate labels enabled • configure Grid / Coordinates for edge and interval settings")
        }
    }

    private fun editSelected() {
        val item = page.selectedItem ?: run { toast("Select an element first"); return }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 8, 18, 4) }
        fun field(label: String, value: String): EditText {
            panel.addView(TextView(this).apply { text = label; textSize = 12f })
            return EditText(this).apply { setText(value); textSize = 14f; setSingleLine(true) }.also { panel.addView(it) }
        }
        val textField = field("Text / title / label", item.text)
        val symbolField = field("Symbol name (circle, square, triangle, star, arrow)", item.symbol)
        val fontField = field("Font size", item.fontSize.toString())
        val lineField = field("Outline width", item.lineWidth.toString())
        val gridField = field("Grid interval (map units / degrees)", item.gridInterval.toString())
        val colorField = field("Text / symbol color (hex, e.g. #243B53)", item.color)
        val lineColorField = field("Outline / grid color (hex)", item.lineColor)
        val fillField = field("Fill color (hex)", item.fillColor)
        val styleOptions = when (item.type) {
            "Map Frame" -> arrayOf("Neatline", "Double neatline", "Rounded frame", "No border")
            "Legend" -> arrayOf("Classic", "Compact", "Boxed", "Minimal")
            "North Arrow" -> arrayOf("Classic arrow", "Compass", "Simple")
            "Scale Bar" -> arrayOf("Alternating blocks", "Single line", "Double line")
            else -> arrayOf("Default", "Minimal", "Boxed")
        }
        panel.addView(TextView(this).apply { text = "Element style"; textSize = 12f })
        val styleSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@LayoutActivity, android.R.layout.simple_spinner_dropdown_item, styleOptions)
            setSelection(styleOptions.indexOf(item.style).coerceAtLeast(0))
        }
        panel.addView(styleSpinner)
        val gridCheck = CheckBox(this).apply { text = "Show coordinate grid inside map frame"; isChecked = item.showGrid }
        val labelsCheck = CheckBox(this).apply { text = "Show grid coordinate labels"; isChecked = item.showGridLabels }
        val boldCheck = CheckBox(this).apply { text = "Bold text"; isChecked = item.bold }
        panel.addView(gridCheck); panel.addView(labelsCheck); panel.addView(boldCheck)
        val scroll = ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this).setTitle(item.type + " properties").setView(scroll)
            .setPositiveButton("Apply") { _, _ ->
                item.text = textField.text.toString()
                item.symbol = symbolField.text.toString().trim().lowercase()
                item.fontSize = fontField.text.toString().toFloatOrNull()?.coerceIn(7f, 80f) ?: item.fontSize
                item.lineWidth = lineField.text.toString().toFloatOrNull()?.coerceIn(0f, 16f) ?: item.lineWidth
                item.gridInterval = gridField.text.toString().toFloatOrNull()?.coerceIn(0.001f, 100f) ?: item.gridInterval
                item.color = safeColor(colorField.text.toString(), item.color)
                item.lineColor = safeColor(lineColorField.text.toString(), item.lineColor)
                item.fillColor = safeColor(fillField.text.toString(), item.fillColor)
                item.style = styleSpinner.selectedItem.toString()
                item.showGrid = gridCheck.isChecked
                item.showGridLabels = labelsCheck.isChecked
                item.bold = boldCheck.isChecked
                page.invalidate()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun safeColor(value: String, fallback: String): String {
        return try { Color.parseColor(value.trim()); value.trim() } catch (_: Exception) { fallback }
    }

    private fun deleteSelected() {
        val item = page.selectedItem ?: run { toast("Select an element first"); return }
        items.remove(item); page.select(null); page.invalidate()
    }

    private fun export() {
        val bitmap = page.exportBitmap()
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "aGIS_print_layout.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) { toast("Could not create output file"); return }
        val ok = contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: false
        toast(if (ok) "High-resolution layout exported to Pictures" else "Export failed")
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

data class LayoutItem(
    val type: String,
    var x: Float = 70f,
    var y: Float = 80f,
    var w: Float = 260f,
    var h: Float = 150f,
    var id: Int = 0,
    var text: String = "",
    var symbol: String = "circle",
    var fontSize: Float = 18f,
    var color: String = "#243B53",
    var lineColor: String = "#315879",
    var fillColor: String = "#EAF1F6",
    var lineWidth: Float = 2f,
    var style: String = "Classic",
    var showGrid: Boolean = false,
    var showGridLabels: Boolean = false,
    var gridInterval: Float = 0f,
    var bold: Boolean = false,
    var gridLines: Boolean = true,
    var gridTicks: Boolean = true,
    var gridTop: Boolean = true,
    var gridBottom: Boolean = true,
    var gridLeft: Boolean = true,
    var gridRight: Boolean = true,
    var tickLength: Float = 7f,
    var gridPrecision: Int = 4,
    var gridLabelSize: Float = 10f,
    var gridType: String = "Graticule",
    var scaleDistance: Int = 1,
    var scaleUnit: String = "km"
)

class LayoutPage(context: android.content.Context, val items: MutableList<LayoutItem>) : View(context) {
    val pageWidth = 1000f
    var pageHeight = 1000f * 210f / 297f
    var pageWidthMm = 297f
    var pageHeightMm = 210f
    var paperSize = "A4"
    var orientation = "Landscape"
    var units = "Millimetres (mm)"
    var marginMm = 10f
    var backgroundName = "White"
    var pageBackgroundColor = Color.WHITE
    var exportDpi = 300
    var showMargin = true
    var showRulers = true
    var showGuides = false
    var showLayoutGrid = false
    var snapToGrid = false
    var gridSpacingMm = 5f
    private var scale = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    var selectedItem: LayoutItem? = null
        private set
    var onSelectionChanged: (() -> Unit)? = null
    private var lastX = 0f
    private var lastY = 0f
    private var resizing = false
    private val handleSize = 18f

    fun select(item: LayoutItem?) { selectedItem = item; onSelectionChanged?.invoke(); invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(0xffd7dfe5.toInt())
        scale = min(width / pageWidth, height / pageHeight).coerceAtLeast(0.1f)
        offsetX = (width - pageWidth * scale) / 2f
        offsetY = (height - pageHeight * scale) / 2f
        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scale, scale)
        canvas.drawColor(pageBackgroundColor)
        val border = Paint(3).apply { color = 0xff8b969f.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.5f }
        canvas.drawRect(1f, 1f, pageWidth - 1f, pageHeight - 1f, border)
        drawPageGuides(canvas)
        items.forEach { drawItem(canvas, it) }
        selectedItem?.let {
            val p = Paint(3).apply { color = 0xff1689df.toInt(); style = Paint.Style.STROKE; strokeWidth = 2.5f; pathEffect = android.graphics.DashPathEffect(floatArrayOf(7f, 5f), 0f) }
            canvas.drawRect(it.x, it.y, it.x + it.w, it.y + it.h, p)
            val h = Paint(3).apply { color = 0xff1689df.toInt(); style = Paint.Style.FILL }
            canvas.drawRect(it.x + it.w - handleSize, it.y + it.h - handleSize, it.x + it.w, it.y + it.h, h)
        }
        canvas.restore()
    }

    private fun paint(color: String, style: Paint.Style = Paint.Style.FILL, width: Float = 1f): Paint =
        Paint(3).apply { this.color = try { Color.parseColor(color) } catch (_: Exception) { Color.BLACK }; this.style = style; strokeWidth = width }

    private fun drawItem(c: Canvas, e: LayoutItem) {
        val line = paint(e.lineColor, Paint.Style.STROKE, e.lineWidth)
        val fill = paint(e.fillColor)
        val textPaint = paint(e.color).apply { textSize = e.fontSize; typeface = if (e.bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT }
        when (e.type) {
            "Map Frame" -> {
                if (e.style != "No border") {
                    if (e.style == "Rounded frame") c.drawRoundRect(e.x, e.y, e.x + e.w, e.y + e.h, 12f, 12f, line)
                    else c.drawRect(e.x, e.y, e.x + e.w, e.y + e.h, line)
                    if (e.style == "Double neatline") c.drawRect(e.x + 6, e.y + 6, e.x + e.w - 6, e.y + e.h - 6, line)
                }
                c.save()
                c.clipRect(e.x + 2, e.y + 2, e.x + e.w - 2, e.y + e.h - 2)
                if (Color.alpha(fill.color) > 0) c.drawRect(e.x + 2, e.y + 2, e.x + e.w - 2, e.y + e.h - 2, fill)
                drawMapContent(c, e)
                c.restore()
                if (e.text.isNotBlank()) c.drawText(e.text, e.x + 8, e.y + 22, textPaint)
            }
            "Legend" -> {
                when (e.style) {
                    "Boxed" -> c.drawRect(e.x, e.y, e.x + e.w, e.y + e.h, line)
                    "Classic" -> { c.drawRect(e.x, e.y, e.x + e.w, e.y + e.h, line); c.drawLine(e.x, e.y + 34, e.x + e.w, e.y + 34, line) }
                }
                c.drawText(if (e.text.isBlank()) "Legend" else e.text, e.x + 8, e.y + 22, textPaint)
                // Build renderer-aware legend rows from the live layer snapshot.
                data class LegendRow(
                    val title: String, val colors: List<Int>, val detail: String = "",
                    val geometry: String = "", val labelDetail: String = ""
                )
                val legendRows = mutableListOf<LegendRow>()
                LayoutSession.rasters.filter { it.visible }.forEach { raster ->
                    val rampHex = when (raster.colorRamp) {
                        1 -> listOf("#440154", "#3B528B", "#21918C", "#5EC962", "#FDE725")
                        2 -> listOf("#2850A0", "#1E96BE", "#469650", "#BEAA5A", "#96643C", "#F5F5EB")
                        3 -> listOf("#9E0142", "#D53E4F", "#F46D43", "#ABDDA4", "#66C2A5", "#3288BD")
                        4 -> listOf("#0D0887", "#7E03A8", "#CC4778", "#F89540", "#F0F921")
                        5 -> listOf("#000080", "#00FFFF", "#00FF00", "#FFFF00", "#800000")
                        6 -> raster.customColorRamp
                        else -> listOf("#000000", "#FFFFFF")
                    }.let { if (raster.reverseRamp) it.reversed() else it }
                        .mapNotNull { runCatching { Color.parseColor(it) }.getOrNull() }
                        .ifEmpty { listOf(Color.BLACK, Color.WHITE) }
                    if (raster.classifiedLegend && raster.classBreaks.isNotEmpty()) {
                        raster.classBreaks.forEachIndexed { index, item ->
                            val color = runCatching { Color.parseColor(item.color) }.getOrDefault(rampHex.getOrElse(index) { Color.GRAY })
                            legendRows.add(LegendRow(
                                raster.name, listOf(color),
                                "${item.label}  ${String.format(Locale.US, "%.4f", item.minimum)} – ${String.format(Locale.US, "%.4f", item.maximum)}"
                            ))
                        }
                    } else {
                        val range = if (raster.rasterMin.isFinite() && raster.rasterMax.isFinite())
                            "${String.format(Locale.US, "%.4f", raster.rasterMin)} – ${String.format(Locale.US, "%.4f", raster.rasterMax)}"
                        else "Raster value range"
                        legendRows.add(LegendRow(raster.name, rampHex, range))
                    }
                }
                LayoutSession.vectors.filter { it.visible }.forEach { layer ->
                    val style = layer.symbology
                    val swatch = when (layer.geometryType.lowercase()) {
                        "point", "multipoint" -> style.pointColor
                        "linestring", "multilinestring" -> style.lineColor
                        else -> style.fillColor
                    }
                    val color = runCatching { Color.parseColor(swatch) }.getOrDefault(Color.GRAY)
                    val labelDetail = if (style.labelsEnabled && style.labelField.isNotBlank())
                        "Labels: ${style.labelField}" else ""
                    legendRows.add(LegendRow(layer.name, listOf(color), style.renderer.let {
                        if (it > 0 && style.attributeField.isNotBlank()) "${style.attributeField} • ${style.classificationMethod}" else ""
                    }, layer.geometryType.lowercase(), labelDetail))
                }
                val availableHeight = (e.h - 42f).coerceAtLeast(1f)
                val rowHeight = (availableHeight / legendRows.size.coerceAtLeast(1)).coerceIn(18f, 42f)
                val labelPaint = Paint(textPaint).apply { textSize = e.fontSize.coerceAtMost(15f) }
                legendRows.forEachIndexed { i, entry ->
                    val yy = e.y + 42f + i * rowHeight
                    if (yy + rowHeight <= e.y + e.h + 1f) {
                        val swatchLeft = e.x + 10f
                        val swatchRight = e.x + 29f
                        val swatchTop = yy + 4f
                        val swatchBottom = yy + rowHeight - 4f
                        if (entry.colors.size > 1) {
                            val shader = LinearGradient(swatchLeft, swatchTop, swatchRight, swatchBottom,
                                entry.colors.toIntArray(), null, Shader.TileMode.CLAMP)
                            c.drawRect(swatchLeft, swatchTop, swatchRight, swatchBottom,
                                Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader })
                        } else {
                            val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = entry.colors.firstOrNull() ?: Color.GRAY
                                style = if (entry.geometry.contains("polygon")) Paint.Style.FILL else Paint.Style.STROKE
                                strokeWidth = 3f
                            }
                            when {
                                entry.geometry.contains("point") -> c.drawCircle((swatchLeft + swatchRight) / 2, (swatchTop + swatchBottom) / 2, 5f, symbolPaint.apply { style = Paint.Style.FILL })
                                entry.geometry.contains("line") -> c.drawLine(swatchLeft, (swatchTop + swatchBottom) / 2, swatchRight, (swatchTop + swatchBottom) / 2, symbolPaint)
                                else -> c.drawRect(swatchLeft, swatchTop, swatchRight, swatchBottom, symbolPaint)
                            }
                        }
                        val maxTextWidth = (e.w - 43f).coerceAtLeast(20f)
                        fun clipped(value: String): String {
                            var result = value
                            while (result.isNotEmpty() && labelPaint.measureText("$result…") > maxTextWidth) result = result.dropLast(1)
                            return if (result == value) value else "$result…"
                        }
                        val title = clipped(entry.title)
                        c.drawText(title, e.x + 35f, yy + min(rowHeight * 0.58f, 19f), labelPaint)
                        val detail = listOf(entry.detail, entry.labelDetail).filter { it.isNotBlank() }.joinToString(" • ")
                        if (detail.isNotBlank() && rowHeight >= 28f)
                            c.drawText(clipped(detail), e.x + 35f, yy + rowHeight - 3f,
                                Paint(labelPaint).apply { textSize = (labelPaint.textSize - 2f).coerceAtLeast(8f) })
                    }
                }
                if (legendRows.isEmpty()) c.drawText("No visible layers", e.x + 10, e.y + 55, textPaint)
            }
            "North Arrow" -> {
                c.drawRect(e.x, e.y, e.x + e.w, e.y + e.h, if (e.style == "Simple") paint(e.fillColor) else line)
                c.drawText("N", e.x + e.w / 2 - 5, e.y + 13, textPaint)
                val cx = e.x + e.w / 2
                val path = Path().apply { moveTo(cx, e.y + 20); lineTo(e.x + e.w - 8, e.y + e.h - 8); lineTo(cx, e.y + e.h - 20); lineTo(e.x + 8, e.y + e.h - 8); close() }
                c.drawPath(path, paint(e.color))
                if (e.style == "Compass") c.drawCircle(cx, e.y + e.h / 2, e.w * 0.38f, line)
            }
            "Scale Bar" -> {
                val y = e.y + 8
                val part = e.w / 4
                for (i in 0..3) c.drawRect(e.x + i * part, y, e.x + (i + 1) * part, y + 13, paint(if (i % 2 == 0) e.color else e.fillColor, Paint.Style.FILL))
                c.drawRect(e.x, y, e.x + e.w, y + 13, line)
                val units = e.scaleUnit
                val divisions = 4
                val step = e.scaleDistance.coerceAtLeast(1)
                val labels = (0..divisions).joinToString("     ") { (it * step).toString() } + " " + units
                c.drawText(labels, e.x, y + 32, textPaint)
            }
            "Text" -> {
                if (e.style == "Boxed") c.drawRect(e.x, e.y, e.x + e.w, e.y + e.h, line)
                val lines = e.text.split("\n")
                lines.forEachIndexed { i, t -> c.drawText(t, e.x + 5, e.y + e.fontSize + i * (e.fontSize + 4), textPaint) }
            }
            "Symbol" -> {
                val cx = e.x + e.w / 2; val cy = e.y + e.h / 2; val r = min(e.w, e.h) * 0.38f
                when (e.symbol) {
                    "square" -> c.drawRect(cx - r, cy - r, cx + r, cy + r, paint(e.color))
                    "triangle" -> c.drawPath(Path().apply { moveTo(cx, cy - r); lineTo(cx + r, cy + r); lineTo(cx - r, cy + r); close() }, paint(e.color))
                    "star" -> { val p = Path(); for (i in 0..9) { val a = Math.PI * i / 5 - Math.PI / 2; val rr = if (i % 2 == 0) r else r * .45f; val xx = cx + kotlin.math.cos(a).toFloat() * rr; val yy = cy + kotlin.math.sin(a).toFloat() * rr; if (i == 0) p.moveTo(xx, yy) else p.lineTo(xx, yy) }; p.close(); c.drawPath(p, paint(e.color)) }
                    else -> c.drawCircle(cx, cy, r, paint(e.color))
                }
                c.drawText(e.text, e.x, e.y + e.h + 15, textPaint)
            }
            "Table" -> {
                c.drawRect(e.x, e.y, e.x + e.w, e.y + e.h, line)
                c.drawText(e.text.ifBlank { "Table" }, e.x + 6, e.y + 20, textPaint)
                for (i in 1..3) c.drawLine(e.x, e.y + 25 + i * 18, e.x + e.w, e.y + 25 + i * 18, line)
                for (i in 1..2) c.drawLine(e.x + i * e.w / 3, e.y + 25, e.x + i * e.w / 3, e.y + e.h, line)
            }
        }
    }

    private fun utmForward(lonDeg: Double, latDeg: Double, zone: Int): Pair<Double, Double> {
        val a = 6378137.0; val ecc = 0.00669438; val k0 = 0.9996
        val lat = Math.toRadians(latDeg); val lon = Math.toRadians(lonDeg)
        val lon0 = Math.toRadians(((zone - 1) * 6 - 180 + 3).toDouble())
        val ep2 = ecc / (1.0 - ecc)
        val n = a / kotlin.math.sqrt(1.0 - ecc * kotlin.math.sin(lat).pow(2))
        val t = kotlin.math.tan(lat).pow(2); val c = ep2 * kotlin.math.cos(lat).pow(2)
        val aa = kotlin.math.cos(lat) * (lon - lon0)
        val m = a * ((1 - ecc / 4 - 3 * ecc.pow(2) / 64 - 5 * ecc.pow(3) / 256) * lat
            - (3 * ecc / 8 + 3 * ecc.pow(2) / 32 + 45 * ecc.pow(3) / 1024) * kotlin.math.sin(2 * lat)
            + (15 * ecc.pow(2) / 256 + 45 * ecc.pow(3) / 1024) * kotlin.math.sin(4 * lat)
            - (35 * ecc.pow(3) / 3072) * kotlin.math.sin(6 * lat))
        val e = 500000 + k0 * n * (aa + (1 - t + c) * aa.pow(3) / 6 + (5 - 18*t + t*t + 72*c - 58*ep2) * aa.pow(5) / 120)
        var north = k0 * (m + n * kotlin.math.tan(lat) * (aa*aa/2 + (5-t+9*c+4*c*c)*aa.pow(4)/24 + (61-58*t+t*t+600*c-330*ep2)*aa.pow(6)/720))
        if (latDeg < 0) north += 10000000.0
        return e to north
    }

    private fun utmInverse(easting: Double, northingInput: Double, zone: Int, northHemisphere: Boolean): Pair<Double, Double> {
        val a = 6378137.0; val ecc = 0.00669438; val k0 = 0.9996
        val ep2 = ecc / (1.0 - ecc)
        val x = easting - 500000.0
        var y = northingInput
        if (!northHemisphere) y -= 10000000.0
        val m = y / k0
        val mu = m / (a * (1 - ecc/4 - 3*ecc*ecc/64 - 5*ecc*ecc*ecc/256))
        val e1 = (1 - kotlin.math.sqrt(1-ecc)) / (1 + kotlin.math.sqrt(1-ecc))
        val j1 = 3*e1/2 - 27*e1.pow(3)/32
        val j2 = 21*e1*e1/16 - 55*e1.pow(4)/32
        val j3 = 151*e1.pow(3)/96
        val j4 = 1097*e1.pow(4)/512
        val fp = mu + j1*kotlin.math.sin(2*mu) + j2*kotlin.math.sin(4*mu) + j3*kotlin.math.sin(6*mu) + j4*kotlin.math.sin(8*mu)
        val c1 = ep2 * kotlin.math.cos(fp).pow(2); val t1 = kotlin.math.tan(fp).pow(2)
        val n1 = a / kotlin.math.sqrt(1 - ecc*kotlin.math.sin(fp).pow(2))
        val r1 = a*(1-ecc) / (1-ecc*kotlin.math.sin(fp).pow(2)).pow(1.5)
        val d = x/(n1*k0)
        val lat = fp - (n1*kotlin.math.tan(fp)/r1) * (d*d/2 - (5+3*t1+10*c1-4*c1*c1-9*ep2)*d.pow(4)/24 + (61+90*t1+298*c1+45*t1*t1-252*ep2-3*c1*c1)*d.pow(6)/720)
        val lon0 = Math.toRadians(((zone - 1)*6 - 180 + 3).toDouble())
        val lon = lon0 + (d - (1+2*t1+c1)*d.pow(3)/6 + (5-2*c1+28*t1-3*c1*c1+8*ep2+24*t1*t1)*d.pow(5)/120)/kotlin.math.cos(fp)
        return Math.toDegrees(lon) to Math.toDegrees(lat)
    }

    private fun drawMapContent(c: Canvas, frame: LayoutItem) {
        val rasterLayers = LayoutSession.rasters.filter { it.visible }
        val vectorLayers = LayoutSession.vectors.filter { it.visible }
        val allCoords = mutableListOf<Pair<Double, Double>>()
        rasterLayers.forEach { r ->
            allCoords.add(r.topLeftLon to r.topLeftLat); allCoords.add(r.topRightLon to r.topRightLat)
            allCoords.add(r.bottomRightLon to r.bottomRightLat); allCoords.add(r.bottomLeftLon to r.bottomLeftLat)
        }
        vectorLayers.forEach { layer -> layer.features.forEach { feature ->
            feature.geometry.coordinates.forEach { allCoords.add(it.x to it.y) }
        } }
        if (allCoords.isEmpty()) {
            val p = paint("#718096").apply { textSize = 17f; textAlign = Paint.Align.CENTER }
            c.drawText("No visible map layers", frame.x + frame.w / 2f, frame.y + frame.h / 2f, p)
            return
        }
        val minLon = allCoords.minOf { it.first }; val maxLon = allCoords.maxOf { it.first }
        val minLat = allCoords.minOf { it.second }; val maxLat = allCoords.maxOf { it.second }
        val lonSpan = (maxLon - minLon).coerceAtLeast(1e-9)
        val latSpan = (maxLat - minLat).coerceAtLeast(1e-9)
        val pad = 8f
        val left = frame.x + pad; val top = frame.y + pad
        val width = frame.w - pad * 2; val height = frame.h - pad * 2
        fun sx(lon: Double) = left + ((lon - minLon) / lonSpan * width).toFloat()
        fun sy(lat: Double) = top + ((maxLat - lat) / latSpan * height).toFloat()
        c.save()
        c.clipRect(left, top, left + width, top + height)
        rasterLayers.forEach { raster ->
            val bitmap = runCatching { BitmapFactory.decodeFile(raster.pngPath) }.getOrNull() ?: return@forEach
            val rLeft = listOf(raster.topLeftLon, raster.bottomLeftLon).minOrNull() ?: minLon
            val rRight = listOf(raster.topRightLon, raster.bottomRightLon).maxOrNull() ?: maxLon
            val rTop = listOf(raster.topLeftLat, raster.topRightLat).maxOrNull() ?: maxLat
            val rBottom = listOf(raster.bottomLeftLat, raster.bottomRightLat).minOrNull() ?: minLat
            val dst = RectF(sx(rLeft), sy(rTop), sx(rRight), sy(rBottom))
            val alpha = Paint(3).apply { isFilterBitmap = true; this.alpha = 255 }
            c.drawBitmap(bitmap, null, dst, alpha)
            bitmap.recycle()
        }
        vectorLayers.forEachIndexed { index, layer ->
            val color = intArrayOf(0xffd95f59.toInt(), 0xff247ba0.toInt(), 0xff6a994e.toInt(), 0xff8f5da2.toInt(), 0xffe09f3e.toInt())[index % 5]
            layer.features.forEach { feature ->
                val g = feature.geometry
                val path = Path()
                val coords = g.coordinates
                if (coords.isNotEmpty()) {
                    path.moveTo(sx(coords[0].x), sy(coords[0].y))
                    for (i in 1 until coords.size) path.lineTo(sx(coords[i].x), sy(coords[i].y))
                    if (g.geometryType.contains("Polygon")) path.close()
                    val isPolygon = g.geometryType.contains("Polygon")
                    val p = Paint(3).apply {
                        this.color = color
                        style = if (isPolygon) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
                        strokeWidth = if (isPolygon) 1.3f else 2.2f
                        if (isPolygon) alpha = 85
                    }
                    c.drawPath(path, p)
                }
            }
        }
        if (frame.showGrid) {
            val lonSpanForGrid = (maxLon - minLon).coerceAtLeast(1e-9)
            val latSpanForGrid = (maxLat - minLat).coerceAtLeast(1e-9)
            fun niceStep(span: Double): Double {
                val raw = span / 5.0
                val power = 10.0.pow(kotlin.math.floor(kotlin.math.log10(raw.coerceAtLeast(1e-12))))
                val fraction = raw / power
                val nice = when { fraction <= 1.5 -> 1.0; fraction <= 3.5 -> 2.0; fraction <= 7.5 -> 5.0; else -> 10.0 }
                return nice * power
            }
            val lonInterval = if (frame.gridInterval <= 0f) niceStep(lonSpanForGrid).coerceAtLeast(0.000001) else frame.gridInterval.toDouble()
            val latInterval = if (frame.gridInterval <= 0f) niceStep(latSpanForGrid).coerceAtLeast(0.000001) else frame.gridInterval.toDouble()
            val gridPaint = paint(frame.lineColor, Paint.Style.STROKE, 0.8f).apply { alpha = 175 }
            val tickPaint = paint(frame.lineColor, Paint.Style.STROKE, 1.4f)
            val labelPaint = paint(frame.color).apply { textSize = frame.gridLabelSize; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); setShadowLayer(2f, 0f, 0f, Color.WHITE) }
            val tick = frame.tickLength
            when (frame.gridType) {
                "Measured Grid" -> {
                    val centerLon=(minLon+maxLon)/2.0; val centerLat=(minLat+maxLat)/2.0
                    val zone=(((centerLon+180.0)/6.0).toInt()+1).coerceIn(1,60)
                    val corners=listOf(utmForward(minLon,minLat,zone),utmForward(minLon,maxLat,zone),utmForward(maxLon,minLat,zone),utmForward(maxLon,maxLat,zone))
                    val minE=corners.minOf{it.first}; val maxE=corners.maxOf{it.first}; val minN=corners.minOf{it.second}; val maxN=corners.maxOf{it.second}
                    val requestedStep = frame.gridInterval.toDouble()
                    val step = if (requestedStep <= 0.0) niceStep(maxOf(maxE - minE, maxN - minN)).coerceAtLeast(100.0) else if (requestedStep < 100.0) 1000.0 else requestedStep
                    var e=ceil(minE/step)*step; var guard=0
                    while(e<=maxE+step*1e-8 && guard++<300){
                        val path=Path()
                        for(j in 0..24){val n=minN+(maxN-minN)*j/24.0;val ll=utmInverse(e,n,zone,centerLat>=0);val px=sx(ll.first);val py=sy(ll.second);if(j==0)path.moveTo(px,py)else path.lineTo(px,py)}
                        if(frame.gridLines)c.drawPath(path,gridPaint)
                        val llb=utmInverse(e,minN,zone,centerLat>=0);val llt=utmInverse(e,maxN,zone,centerLat>=0);val xb=sx(llb.first);val xt=sx(llt.first)
                        if(frame.gridTicks){if(frame.gridBottom)c.drawLine(xb,top+height-tick,xb,top+height,tickPaint);if(frame.gridTop)c.drawLine(xt,top,xt,top+tick,tickPaint)}
                        val label=e.toLong().toString()+" E"
                        if(frame.showGridLabels){if(frame.gridBottom)c.drawText(label,(xb-labelPaint.measureText(label)/2).coerceIn(left,left+width-labelPaint.measureText(label)),top+height-4f,labelPaint);if(frame.gridTop)c.drawText(label,(xt-labelPaint.measureText(label)/2).coerceIn(left,left+width-labelPaint.measureText(label)),top+labelPaint.textSize+2f,labelPaint)}
                        e+=step
                    }
                    var n=ceil(minN/step)*step;guard=0
                    while(n<=maxN+step*1e-8 && guard++<300){
                        val path=Path()
                        for(j in 0..24){val lon=minLon+(maxLon-minLon)*j/24.0;val u=utmForward(lon,centerLat,zone);val ll=utmInverse(u.first,n,zone,centerLat>=0);val px=sx(ll.first);val py=sy(ll.second);if(j==0)path.moveTo(px,py)else path.lineTo(px,py)}
                        if(frame.gridLines)c.drawPath(path,gridPaint)
                        val l=utmInverse(utmForward(minLon,centerLat,zone).first,n,zone,centerLat>=0);val r=utmInverse(utmForward(maxLon,centerLat,zone).first,n,zone,centerLat>=0);val yl=sy(l.second);val yr=sy(r.second)
                        if(frame.gridTicks){if(frame.gridLeft)c.drawLine(left,yl,left+tick,yl,tickPaint);if(frame.gridRight)c.drawLine(left+width-tick,yr,left+width,yr,tickPaint)}
                        val label=n.toLong().toString()+" N"
                        if(frame.showGridLabels){if(frame.gridLeft)c.drawText(label,left+3f,(yl-3f).coerceAtLeast(top+8f),labelPaint);if(frame.gridRight)c.drawText(label,left+width-labelPaint.measureText(label)-3f,(yr-3f).coerceAtLeast(top+8f),labelPaint)}
                        n+=step
                    }
                }
                "Reference Grid" -> {
                    val divisions=4
                    for(i in 0..divisions){val x=left+width*i/divisions;val y=top+height*i/divisions
                        if(frame.gridLines){c.drawLine(x,top,x,top+height,gridPaint);c.drawLine(left,y,left+width,y,gridPaint)}
                        if(frame.gridTicks){if(frame.gridTop)c.drawLine(x,top,x,top+tick,tickPaint);if(frame.gridBottom)c.drawLine(x,top+height-tick,x,top+height,tickPaint);if(frame.gridLeft)c.drawLine(left,y,left+tick,y,tickPaint);if(frame.gridRight)c.drawLine(left+width-tick,y,left+width,y,tickPaint)}
                        val col=('A'.code+i).toChar().toString();val row=(divisions-i).toString()
                        if(frame.showGridLabels){if(frame.gridTop)c.drawText(col,x-4f,top+labelPaint.textSize+2f,labelPaint);if(frame.gridBottom)c.drawText(col,x-4f,top+height-4f,labelPaint);if(frame.gridLeft)c.drawText(row,left+3f,y-3f,labelPaint);if(frame.gridRight)c.drawText(row,left+width-labelPaint.measureText(row)-3f,y-3f,labelPaint)}
                    }
                }
                else -> {
val gridPaint = paint(frame.lineColor, Paint.Style.STROKE, 0.8f).apply { alpha = 175 }
            val tickPaint = paint(frame.lineColor, Paint.Style.STROKE, 1.4f)
            val labelPaint = paint(frame.color).apply {
                textSize = frame.gridLabelSize
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setShadowLayer(2f, 0f, 0f, Color.WHITE)
            }
            val tick = frame.tickLength
            var longitude = ceil(minLon / lonInterval - 1e-9) * lonInterval
            var guard = 0
            while (longitude <= maxLon + lonInterval * 1e-8 && guard++ < 500) {
                val x = sx(longitude)
                if (frame.gridLines) c.drawLine(x, top, x, top + height, gridPaint)
                if (frame.gridTicks) {
                    if (frame.gridTop) c.drawLine(x, top, x, top + tick, tickPaint)
                    if (frame.gridBottom) c.drawLine(x, top + height - tick, x, top + height, tickPaint)
                }
                if (frame.showGridLabels) {
                    val label = String.format(Locale.US, "%.${frame.gridPrecision}f°%s", kotlin.math.abs(longitude), if (longitude < 0) "W" else "E")
                    if (frame.gridBottom) c.drawText(label, (x + 3f).coerceAtMost(left + width - 65f), top + height - 4f, labelPaint)
                    if (frame.gridTop) c.drawText(label, (x + 3f).coerceAtMost(left + width - 65f), top + labelPaint.textSize + 2f, labelPaint)
                }
                longitude += lonInterval
            }
            var latitude = ceil(minLat / latInterval - 1e-9) * latInterval
            guard = 0
            while (latitude <= maxLat + latInterval * 1e-8 && guard++ < 500) {
                val y = sy(latitude)
                if (frame.gridLines) c.drawLine(left, y, left + width, y, gridPaint)
                if (frame.gridTicks) {
                    if (frame.gridLeft) c.drawLine(left, y, left + tick, y, tickPaint)
                    if (frame.gridRight) c.drawLine(left + width - tick, y, left + width, y, tickPaint)
                }
                if (frame.showGridLabels) {
                    val label = String.format(Locale.US, "%.${frame.gridPrecision}f°%s", kotlin.math.abs(latitude), if (latitude < 0) "S" else "N")
                    if (frame.gridLeft) c.drawText(label, left + 3f, (y - 3f).coerceAtLeast(top + 8f), labelPaint)
                    if (frame.gridRight) c.drawText(label, left + width - labelPaint.measureText(label) - 3f, (y - 3f).coerceAtLeast(top + 8f), labelPaint)
                }
                latitude += latInterval
            }
                }
            }
        }
        c.restore()
    }

    private fun drawPageGuides(canvas: Canvas) {
        val marginX = marginMm * pageWidth / pageWidthMm
        val marginY = marginMm * pageHeight / pageHeightMm
        if (showMargin && marginX > 0f && marginY > 0f) {
            val p = Paint(3).apply { color = 0xff4f91c7.toInt(); style = Paint.Style.STROKE; strokeWidth = 1f; pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f, 5f), 0f) }
            canvas.drawRect(marginX, marginY, pageWidth - marginX, pageHeight - marginY, p)
        }
        if (showLayoutGrid) {
            val spacing = (gridSpacingMm * pageWidth / pageWidthMm).coerceAtLeast(2f)
            val p = Paint(3).apply { color = 0x228090a0; strokeWidth = 0.7f }
            var x = spacing
            while (x < pageWidth) { canvas.drawLine(x, 0f, x, pageHeight, p); x += spacing }
            var y = spacing
            while (y < pageHeight) { canvas.drawLine(0f, y, pageWidth, y, p); y += spacing }
        }
        if (showGuides) {
            val p = Paint(3).apply { color = 0xffd28b35.toInt(); strokeWidth = 1f; pathEffect = android.graphics.DashPathEffect(floatArrayOf(10f, 6f), 0f) }
            canvas.drawLine(pageWidth / 2f, 0f, pageWidth / 2f, pageHeight, p)
            canvas.drawLine(0f, pageHeight / 2f, pageWidth, pageHeight / 2f, p)
        }
        if (showRulers) {
            val p = Paint(3).apply { color = 0xff526170.toInt(); strokeWidth = 1f; textSize = 11f }
            val step = (50f * pageWidth / pageWidthMm).coerceAtLeast(20f)
            var x = 0f
            while (x <= pageWidth) { canvas.drawLine(x, 0f, x, 7f, p); if (x > 0f) canvas.drawText(String.format(Locale.US, "%.0f", x * pageWidthMm / pageWidth), x + 2f, 19f, p); x += step }
            var y = 0f
            while (y <= pageHeight) { canvas.drawLine(0f, y, 7f, y, p); y += step }
        }
    }

    fun exportBitmap(): Bitmap {
        val outWidth = (pageWidthMm / 25.4f * exportDpi).toInt().coerceIn(300, 12000)
        val outHeight = (pageHeightMm / 25.4f * exportDpi).toInt().coerceIn(300, 12000)
        val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(pageBackgroundColor)
        canvas.save()
        canvas.scale(outWidth / pageWidth, outHeight / pageHeight)
        val border = paint("#8B969F", Paint.Style.STROKE, 1.5f)
        canvas.drawRect(1f, 1f, pageWidth - 1f, pageHeight - 1f, border)
        // Page guides are editor aids and are intentionally omitted from the exported artwork.
        items.forEach { drawItem(canvas, it) }
        canvas.restore()
        return bitmap
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = (event.x - offsetX) / scale
        val y = (event.y - offsetY) / scale
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = items.lastOrNull { x >= it.x && x <= it.x + it.w && y >= it.y && y <= it.y + it.h }
                if (hit != null) {
                    select(hit)
                    // Detect the resize handle on the newly hit item (not the previously selected one).
                    val handle = (handleSize / scale).coerceAtLeast(22f)
                    resizing = x >= hit.x + hit.w - handle && y >= hit.y + hit.h - handle
                } else {
                    select(null)
                    resizing = false
                }
                lastX = x; lastY = y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val item = selectedItem ?: return true
                val dx = x - lastX; val dy = y - lastY
                if (resizing) {
                    item.w = (item.w + dx).coerceIn(35f, pageWidth - item.x)
                    item.h = (item.h + dy).coerceIn(30f, pageHeight - item.y)
                } else {
                    var nx = item.x + dx
                    var ny = item.y + dy
                    if (snapToGrid) {
                        val spacing = (gridSpacingMm * pageWidth / pageWidthMm).coerceAtLeast(2f)
                        nx = kotlin.math.round(nx / spacing) * spacing
                        ny = kotlin.math.round(ny / spacing) * spacing
                    }
                    item.x = nx.coerceIn(0f, pageWidth - item.w)
                    item.y = ny.coerceIn(0f, pageHeight - item.h)
                }
                lastX = x; lastY = y; invalidate(); return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { resizing = false; return true }
        }
        return true
    }
}