package com.agis.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher
import java.util.Locale

/**
 * Lightweight editor IntelliSense for the embedded Python environment.
 * Completions are context-aware and include live names discovered in the editor.
 */
object PythonIntelliSense {
    private data class Entry(val name: String, val detail: String = "", val callable: Boolean = false)

    private val catalogs = mapOf(
        "agis" to listOf(
            Entry("get_layer", "get_layer(name, layer_id=None) • access a Contents layer", true),
            Entry("list_layers", "list_layers() • list loaded layers", true),
            Entry("management", "management • data management tools"),
            Entry("analysis", "analysis • vector analysis tools"),
            Entry("sa", "sa • raster / spatial analyst tools"),
            Entry("conversion", "conversion • format conversion tools"),
            Entry("mapping", "mapping • map and layer helpers"),
            Entry("Raster", "Raster • raster helper")
        ),
        "agis.sa" to listOf(
            Entry("Slope", "Slope(in_raster, output=None, method='degree')", true),
            Entry("Aspect", "Aspect(in_raster, output=None)", true),
            Entry("Reclassify", "Reclassify(in_raster, remap, output=None)", true),
            Entry("RasterCalculator", "RasterCalculator(expression, output=None)", true)
        ),
        "agis.management" to listOf(
            Entry("CopyRaster", "CopyRaster(in_raster, output)", true),
            Entry("ProjectRaster", "ProjectRaster(in_raster, output, target_crs)", true),
            Entry("Resample", "Resample(in_raster, output, cell_size, method='bilinear')", true),
            Entry("Clip", "Clip(in_data, clip_geometry, output)", true),
            Entry("CalculateStatistics", "CalculateStatistics(in_raster)", true)
        ),
        "agis.analysis" to listOf(
            Entry("Buffer", "Buffer(in_features, distance, output)", true),
            Entry("Intersect", "Intersect(inputs, output)", true)
        ),
        "agis.conversion" to listOf(
            Entry("RasterToPolygon", "RasterToPolygon(in_raster, output)", true),
            Entry("PolygonToRaster", "PolygonToRaster(in_features, output, cell_size)", true)
        ),
        "agis.mapping" to listOf(
            Entry("ListLayers", "ListLayers() • list current Contents layers", true),
            Entry("GetLayer", "GetLayer(name_or_id) • retrieve a layer", true)
        ),
        "np" to listOf(
            Entry("array", "array(object, dtype=None)", true), Entry("arange", "arange(start, stop, step)", true),
            Entry("linspace", "linspace(start, stop, num=50)", true), Entry("where", "where(condition, x, y)", true),
            Entry("mean", "mean(a, axis=None)", true), Entry("min", "min(a)", true), Entry("max", "max(a)", true),
            Entry("unique", "unique(ar)", true), Entry("nan", "NaN constant")
        ),
        "pd" to listOf(
            Entry("DataFrame", "DataFrame(data)", true), Entry("read_csv", "read_csv(filepath)", true),
            Entry("read_excel", "read_excel(io)", true), Entry("concat", "concat(objs, axis=0)", true),
            Entry("merge", "merge(left, right, on=...)", true), Entry("Series", "Series(data)", true)
        ),
        "plt" to listOf(
            Entry("plot", "plot(x, y)", true), Entry("imshow", "imshow(X)", true),
            Entry("hist", "hist(x, bins=10)", true), Entry("scatter", "scatter(x, y)", true),
            Entry("title", "title(label)", true), Entry("xlabel", "xlabel(xlabel)", true),
            Entry("ylabel", "ylabel(ylabel)", true), Entry("legend", "legend()", true),
            Entry("colorbar", "colorbar()", true), Entry("show", "show()", true),
            Entry("savefig", "savefig(fname, dpi=None)", true), Entry("subplots", "subplots(nrows=1, ncols=1)", true)
        ),
        "gdal" to listOf(
            Entry("Open", "Open(filename, access=GA_ReadOnly)", true), Entry("Warp", "Warp(destNameOrDestDS, srcDSOrSrcDSTab)", true),
            Entry("Translate", "Translate(destName, srcDS)", true), Entry("DEMProcessing", "DEMProcessing(dest, src, processing)", true)
        ),
        "ogr" to listOf(
            Entry("Open", "Open(name, update=0)", true), Entry("GetDriverByName", "GetDriverByName(name)", true),
            Entry("Geometry", "Geometry(type)", true), Entry("wkbPolygon", "Polygon geometry constant")
        ),
        "rasterio" to listOf(
            Entry("open", "open(fp, mode='r')", true), Entry("mask", "mask(dataset, shapes)", true),
            Entry("features", "features • vector feature utilities"), Entry("warp", "warp • reprojection utilities")
        ),
        "numpy" to listOf(
            Entry("array", "array(object, dtype=None)", true), Entry("arange", "arange(start, stop, step)", true),
            Entry("linspace", "linspace(start, stop, num=50)", true), Entry("where", "where(condition, x, y)", true),
            Entry("mean", "mean(a, axis=None)", true), Entry("nan", "NaN constant"), Entry("random", "random • random sampling")
        ),
        "pandas" to listOf(
            Entry("DataFrame", "DataFrame(data)", true), Entry("Series", "Series(data)", true),
            Entry("read_csv", "read_csv(filepath)", true), Entry("read_excel", "read_excel(io)", true),
            Entry("concat", "concat(objs, axis=0)", true), Entry("merge", "merge(left, right, on=...)", true)
        ),
        "matplotlib" to listOf(Entry("pyplot", "pyplot • plotting interface")),
        "matplotlib.pyplot" to listOf(
            Entry("plot", "plot(x, y)", true), Entry("imshow", "imshow(X)", true), Entry("hist", "hist(x, bins=10)", true),
            Entry("scatter", "scatter(x, y)", true), Entry("title", "title(label)", true), Entry("xlabel", "xlabel(label)", true),
            Entry("ylabel", "ylabel(label)", true), Entry("colorbar", "colorbar()", true), Entry("show", "show()", true),
            Entry("savefig", "savefig(fname, dpi=None)", true), Entry("subplots", "subplots(nrows=1, ncols=1)", true)
        ),
        "os" to listOf(
            Entry("path", "path • filesystem path utilities"), Entry("listdir", "listdir(path='.')", true),
            Entry("makedirs", "makedirs(name, exist_ok=False)", true), Entry("getcwd", "getcwd()", true)
        ),
        "os.path" to listOf(
            Entry("join", "join(path, *paths)", true), Entry("exists", "exists(path)", true),
            Entry("basename", "basename(path)", true), Entry("dirname", "dirname(path)", true)
        ),
        "math" to listOf(
            Entry("sqrt", "sqrt(x)", true), Entry("sin", "sin(x)", true), Entry("cos", "cos(x)", true),
            Entry("log", "log(x)", true), Entry("pi", "π constant"), Entry("radians", "radians(x)", true)
        ),
        "json" to listOf(
            Entry("load", "load(fp)", true), Entry("loads", "loads(s)", true),
            Entry("dump", "dump(obj, fp)", true), Entry("dumps", "dumps(obj)", true)
        ),
        "rasterio.features" to listOf(
            Entry("shapes", "shapes(source, mask=None)", true), Entry("rasterize", "rasterize(shapes, out_shape)", true)
        ),
        "rasterio.warp" to listOf(
            Entry("reproject", "reproject(source, destination, ...)", true),
            Entry("calculate_default_transform", "calculate_default_transform(...)", true)
        ),
        "np.random" to listOf(
            Entry("rand", "rand(d0, d1, ...)", true), Entry("randint", "randint(low, high=None, size=None)", true),
            Entry("normal", "normal(loc=0, scale=1, size=None)", true)
        ),
        "pd.DataFrame" to listOf(
            Entry("head", "head(n=5)", true), Entry("tail", "tail(n=5)", true),
            Entry("describe", "describe()", true), Entry("info", "info()", true),
            Entry("to_csv", "to_csv(path)", true), Entry("columns", "columns • column labels"),
            Entry("shape", "shape • dimensions"), Entry("groupby", "groupby(by)", true)
        )
    )

    private val roots = listOf("agis", "np", "pd", "plt", "gdal", "ogr", "rasterio",
        "numpy", "pandas", "matplotlib", "rasterio", "os", "math", "json")
    private val builtins = listOf("print", "len", "range", "enumerate", "zip", "sum", "min", "max",
        "abs", "round", "sorted", "list", "dict", "set", "tuple", "str", "int", "float", "bool",
        "open", "type", "isinstance", "help", "dir", "enumerate", "map", "filter", "any", "all")

    fun attach(activity: Activity, editor: EditText, signatureView: TextView, onLayerShortcut: () -> Unit) {
        var popup: PopupWindow? = null
        var updating = false
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        fun currentContext(): Pair<String, String> {
            val cursor = editor.selectionStart.coerceIn(0, editor.text.length)
            val before = editor.text.substring(0, cursor)
            val path = Regex("([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*)$")
                .find(before)?.value.orEmpty()
            val parent = path.substringBeforeLast('.', "")
            val partial = path.substringAfterLast('.')
            return parent to partial
        }

        fun liveNames(): List<Entry> {
            val source = editor.text.toString()
            val found = linkedMapOf<String, Entry>()
            Regex("(?m)^\\s*(?:([A-Za-z_][A-Za-z0-9_]*)\\s*=|def\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(|class\\s+([A-Za-z_][A-Za-z0-9_]*))")
                .findAll(source).forEach { match ->
                    val name = (1..3).mapNotNull { match.groups[it]?.value }.firstOrNull()
                    if (!name.isNullOrBlank()) found[name] = Entry(name, "Defined in this Python window")
                }
            Regex("(?m)^\\s*import\\s+([A-Za-z_][A-Za-z0-9_]*)(?:\\s+as\\s+([A-Za-z_][A-Za-z0-9_]*))?")
                .findAll(source).forEach { m ->
                    val name = m.groupValues[2].ifBlank { m.groupValues[1] }
                    found[name] = Entry(name, "Imported module")
                }
            Regex("(?m)^\\s*from\\s+[A-Za-z_][A-Za-z0-9_.]*\\s+import\\s+([A-Za-z_][A-Za-z0-9_]*)(?:\\s+as\\s+([A-Za-z_][A-Za-z0-9_]*))?")
                .findAll(source).forEach { m ->
                    val name = m.groupValues[2].ifBlank { m.groupValues[1] }
                    found[name] = Entry(name, "Imported symbol")
                }
            return found.values.toList()
        }

        fun dismiss() {
            popup?.dismiss()
            popup = null
        }

        fun showCompletions(force: Boolean = false) {
            if (!editor.hasFocus()) return
            val (parent, partial) = currentContext()
            val source = editor.text.toString()
            val candidates = when {
                parent.isNotEmpty() -> catalogs[parent].orEmpty()
                else -> (roots.map { Entry(it, "Python module / aGIS namespace") } +
                    builtins.map { Entry(it, "Python built-in", it !in listOf("True", "False", "None")) } +
                    liveNames())
            }
            val matches = candidates.distinctBy { it.name }.filter {
                it.name.startsWith(partial, ignoreCase = true) && (force || partial.isNotEmpty() || parent.isNotEmpty())
            }.take(35)
            val exactSignature = catalogs[parent]?.firstOrNull { it.name.equals(partial, true) }?.detail
            signatureView.text = when {
                exactSignature != null -> exactSignature
                parent.isNotEmpty() && matches.isNotEmpty() -> matches.first().detail
                else -> "Python IntelliSense • Ctrl+Space for suggestions"
            }
            signatureView.visibility = View.VISIBLE
            if (matches.isEmpty()) { dismiss(); return }
            val list = ListView(activity).apply {
                divider = ColorDrawable(0xff405365.toInt())
                dividerHeight = dp(1)
                adapter = object : BaseAdapter() {
                    override fun getCount() = matches.size
                    override fun getItem(position: Int) = matches[position]
                    override fun getItemId(position: Int) = position.toLong()
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                        val item = matches[position]
                        val row = (convertView as? android.widget.LinearLayout) ?: android.widget.LinearLayout(activity).apply {
                            orientation = android.widget.LinearLayout.VERTICAL
                            setPadding(dp(10), dp(7), dp(10), dp(7))
                        }
                        row.removeAllViews()
                        row.addView(TextView(activity).apply {
                            text = item.name + if (item.callable) "  ( )" else ""
                            textSize = 13f; setTextColor(Color.WHITE)
                        })
                        if (item.detail.isNotBlank()) row.addView(TextView(activity).apply {
                            text = item.detail; textSize = 10f; setTextColor(0xffaebdca.toInt())
                        })
                        return row
                    }
                }
                setOnItemClickListener { _, _, position, _ ->
                    val item = matches[position]
                    val cursor = editor.selectionStart.coerceIn(0, editor.text.length)
                    var start = cursor
                    while (start > 0 && (editor.text[start - 1].isLetterOrDigit() || editor.text[start - 1] == '_')) start--
                    val suffix = if (item.callable) item.name + "(" else item.name
                    editor.text.replace(start, cursor, suffix)
                    editor.setSelection((start + suffix.length).coerceAtMost(editor.text.length))
                    dismiss()
                    editor.requestFocus()
                }
            }
            val width = (activity.resources.displayMetrics.widthPixels * 0.78f).toInt().coerceAtLeast(dp(230))
            val height = dp((matches.size.coerceAtMost(7) * 52).coerceAtLeast(70))
            dismiss()
            popup = PopupWindow(list, width, height, true).apply {
                isOutsideTouchable = true
                setBackgroundDrawable(ColorDrawable(0xff243545.toInt()))
                elevation = dp(8).toFloat()
                showAtLocation(editor, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(120))
            }
        }

        editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updating) return
                val cursor = editor.selectionStart
                if (cursor <= 0 || cursor > (s?.length ?: 0)) return
                val before = s?.subSequence(0, cursor).toString()
                if (before.endsWith("=")) {
                    editor.post { if (editor.hasFocus()) onLayerShortcut() }
                    return
                }
                val justTypedDot = before.endsWith(".")
                val token = Regex("[A-Za-z_][A-Za-z0-9_]*$").find(before)?.value.orEmpty()
                if (justTypedDot || token.length >= 2) editor.post { showCompletions() }
                else if (!justTypedDot) dismiss()
            }
        })

        editor.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_SPACE && event.isCtrlPressed) {
                val (parent, _) = currentContext()
                if (parent.isBlank()) onLayerShortcut() else showCompletions(force = true)
                true
            } else if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_ESCAPE) {
                dismiss(); true
            } else false
        }
        editor.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) dismiss()
        }
    }
}
