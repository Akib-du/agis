package com.agis.opentopo

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.graphics.Color
import android.content.Intent
import android.content.ClipData
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

class PluginMainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var apiKey: EditText
    private lateinit var south: EditText
    private lateinit var north: EditText
    private lateinit var west: EditText
    private lateinit var east: EditText
    private lateinit var demType: Spinner
    private lateinit var outputName: EditText
    private lateinit var status: TextView
    private lateinit var download: Button

    private val types = listOf("COP30", "COP90", "SRTMGL1", "SRTMGL3", "ALOS")
    private val prefs by lazy { getSharedPreferences("opentopo", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 20)
            setBackgroundColor(Color.WHITE)
        }
        root.addView(TextView(this).apply {
            text = "OpenTopography DEM Downloader"
            textSize = 21f; setTextColor(Color.rgb(25, 45, 62))
        })
        root.addView(TextView(this).apply {
            text = "Download a GeoTIFF DEM using the OpenTopography Global DEM API."
            textSize = 13f; setTextColor(Color.DKGRAY)
        })
        apiKey = edit("OpenTopography API key", prefs.getString("api_key", "") ?: "")
        apiKey.inputType =  textInputTypePassword()
        root.addView(label("API key")); root.addView(apiKey)
        root.addView(label("DEM product"))
        demType = Spinner(this).apply {
            adapter = ArrayAdapter(this@PluginMainActivity, android.R.layout.simple_spinner_dropdown_item, types)
        }
        root.addView(demType, LinearLayout.LayoutParams(-1, 48))
        root.addView(label("Area of interest (decimal degrees, WGS84)"))
        val grid = GridLayout(this).apply { columnCount = 2; useDefaultMargins = true }
        south = gridEdit("South latitude")
        north = gridEdit("North latitude")
        west = gridEdit("West longitude")
        east = gridEdit("East longitude")
        listOf(south, north, west, east).forEach { grid.addView(it, GridLayout.LayoutParams().apply { width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f) }) }
        root.addView(grid)
        root.addView(label("Output filename"))
        outputName = edit("bandarban_dem", "dem_download")
        root.addView(outputName)
        download = Button(this).apply {
            text = "Download DEM"
            setOnClickListener { startDownload() }
        }
        root.addView(download, LinearLayout.LayoutParams(-1, 52).apply { topMargin = 18 })
        status = TextView(this).apply {
            text = "Ready. Enter your API key and bounding coordinates."
            textSize = 12f; setTextColor(Color.DKGRAY); setPadding(0, 14, 0, 0)
        }
        root.addView(status)
        root.addView(TextView(this).apply {
            text = "Requires an OpenTopography API key. Data access and DEM availability are subject to OpenTopography terms and quotas."
            textSize = 11f; setTextColor(Color.GRAY); setPadding(0, 18, 0, 0)
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun textInputTypePassword(): Int = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD

    private fun label(value: String) = TextView(this).apply {
        text = value; textSize = 13f; setTextColor(Color.rgb(45, 55, 65)); setPadding(0, 13, 0, 4)
    }

    private fun edit(hintText: String, value: String = "") = EditText(this).apply {
        hint = hintText; setText(value); textSize = 14f; setSingleLine(true)
        setPadding(12, 8, 12, 8)
    }

    private fun gridEdit(hintText: String) = edit(hintText).apply {
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
    }

    private fun number(view: EditText, name: String): Double =
        view.text.toString().trim().toDoubleOrNull() ?: throw IllegalArgumentException("Enter a valid $name value.")

    private fun startDownload() {
        val key = apiKey.text.toString().trim()
        if (key.isBlank()) { message("An OpenTopography API key is required."); return }
        val bounds = try {
            val s = number(south, "south latitude")
            val n = number(north, "north latitude")
            val w = number(west, "west longitude")
            val e = number(east, "east longitude")
            require(s >= -90 && n <= 90 && s < n) { "Latitude bounds must be valid and south must be less than north." }
            require(w >= -180 && e <= 180 && w < e) { "Longitude bounds must be valid and west must be less than east." }
            require((n - s) * (e - w) <= 25.0) { "Area is too large for one request. Reduce the bounding box." }
            doubleArrayOf(s, n, w, e)
        } catch (e: Exception) { message(e.message ?: "Invalid bounding box."); return }
        val name = outputName.text.toString().trim().ifBlank { "dem_download" }
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
        prefs.edit().putString("api_key", key).apply()
        val product = types[demType.selectedItemPosition]
        download.isEnabled = false
        status.text = "Connecting to OpenTopography…"
        executor.execute {
            try {
                val query = listOf(
                    "demtype" to product, "south" to bounds[0].toString(),
                    "north" to bounds[1].toString(), "west" to bounds[2].toString(),
                    "east" to bounds[3].toString(), "outputFormat" to "GTiff", "API_Key" to key
                ).joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
                val connection = (URL("https://portal.opentopography.org/API/globaldem?$query").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30000; readTimeout = 180000; requestMethod = "GET"
                    setRequestProperty("User-Agent", "aGIS-OpenTopography-Plugin/1.0")
                }
                val code = connection.responseCode
                if (code !in 200..299) {
                    val detail = (connection.errorStream ?: connection.inputStream).bufferedReader().use { it.readText().take(900) }
                    throw IllegalStateException("OpenTopography returned HTTP $code: $detail")
                }
                val dir = File(cacheDir, "dem_exports").apply { mkdirs() }
                val file = File(dir, "$name.tif")
                connection.inputStream.use { input -> file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer); if (count < 0) break
                        total += count
                        if (total > 1024L * 1024L * 1024L) throw IllegalStateException("Download exceeded 1 GB safety limit.")
                        output.write(buffer, 0, count)
                    }
                } }
                connection.disconnect()
                val signature = ByteArray(4)
                val signatureLength = file.inputStream().use { it.read(signature) }
                val validTiff = signatureLength == 4 &&
                    ((signature[0] == 0x49.toByte() && signature[1] == 0x49.toByte() && signature[2] == 0x2a.toByte() && signature[3] == 0x00.toByte()) ||
                     (signature[0] == 0x4d.toByte() && signature[1] == 0x4d.toByte() && signature[2] == 0x00.toByte() && signature[3] == 0x2a.toByte()))
                if (file.length() < 1024 || !validTiff) {
                    file.delete()
                    throw IllegalStateException("The response is not a valid TIFF file. Check the API key, DEM type and requested area.")
                }
                runOnUiThread {
                    download.isEnabled = true
                    status.text = "Downloaded ${file.name} (${file.length() / 1024} KB). Choose aGIS to import it."
                    shareToAgis(file)
                }
            } catch (e: Exception) {
                runOnUiThread { download.isEnabled = true; status.text = "Download failed: ${e.message}" }
            }
        }
    }

    private fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun shareToAgis(file: File) {
        val uri: Uri = FileProvider.getUriForFile(this, "com.agis.opentopo.plugin.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/tiff"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Import DEM into aGIS"))
    }

    private fun message(text: String) { AlertDialog.Builder(this).setMessage(text).setPositiveButton("OK", null).show() }

    override fun onDestroy() { super.onDestroy(); executor.shutdownNow() }
}
