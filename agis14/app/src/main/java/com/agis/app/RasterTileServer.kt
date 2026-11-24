package com.agis.app

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Local XYZ tile endpoint. MapLibre requests visible 256px tiles; Rasterio warps
 * only the requested tile from the original source and stores it in disk cache.
 */
object RasterTileServer {
    @Volatile private var port = 18765
    private val rasters = ConcurrentHashMap<String, TileRaster>()
    @Volatile private var appContext: Context? = null
    @Volatile private var serverStarted = false

    private data class TileRaster(
        val id: String, val revision: String, val sourcePath: String,
        val minLon: Double, val minLat: Double, val maxLon: Double, val maxLat: Double,
        val renderer: Int, val band: Int, val redBand: Int, val greenBand: Int, val blueBand: Int,
        val ramp: Int, val reverse: Boolean, val classCount: Int, val customColors: List<String>
    )

    @Synchronized
    private fun start(context: Context) {
        appContext = context.applicationContext
        if (serverStarted) return
        val socket = ServerSocket(0)
        port = socket.localPort
        serverStarted = true
        thread(name = "aGIS-XYZ-server", isDaemon = true) {
            try {
                while (true) {
                    val client = socket.accept()
                    thread(name = "aGIS-XYZ-request", isDaemon = true) { handle(client) }
                }
            } catch (_: Exception) {
                serverStarted = false
            }
        }
    }

    fun register(context: Context, raster: GisRasterLayer): String {
        start(context)
        // Bump renderer cache revision so old bilinear/soft tiles are never reused.
        val revision = listOf(
            "nearest-pixel-v2", raster.pngPath.hashCode(), raster.renderer, raster.band, raster.redBand,
            raster.greenBand, raster.blueBand, raster.colorRamp, raster.reverseRamp,
            raster.classCount, raster.customColorRamp.joinToString()
        ).joinToString("_").hashCode().toUInt().toString(16)
        val key = "${raster.id}/$revision"
        rasters[key] = TileRaster(
            raster.id, revision, raster.sourcePath,
            minOf(raster.topLeftLon, raster.topRightLon, raster.bottomLeftLon, raster.bottomRightLon),
            minOf(raster.topLeftLat, raster.topRightLat, raster.bottomLeftLat, raster.bottomRightLat),
            maxOf(raster.topLeftLon, raster.topRightLon, raster.bottomLeftLon, raster.bottomRightLon),
            maxOf(raster.topLeftLat, raster.topRightLat, raster.bottomLeftLat, raster.bottomRightLat),
            raster.renderer, raster.band, raster.redBand, raster.greenBand, raster.blueBand,
            raster.colorRamp, raster.reverseRamp, raster.classCount, raster.customColorRamp.toList()
        )
        return "http://127.0.0.1:$port/tilejson/$key.json"
    }

    private fun handle(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 15000
                val input = BufferedInputStream(client.getInputStream())
                val line = StringBuilder()
                while (true) {
                    val b = input.read()
                    if (b < 0 || b == 10) break
                    if (b != 13 && line.length < 4096) line.append(b.toChar())
                }
                val request = line.toString().split(" ")
                val path = request.getOrNull(1)?.substringBefore("?") ?: "/"
                while (true) {
                    val header = StringBuilder()
                    var ended = false
                    while (true) {
                        val b = input.read()
                        if (b < 0) { ended = true; break }
                        if (b == 10) break
                        if (b != 13 && header.length < 4096) header.append(b.toChar())
                    }
                    if (ended || header.isEmpty()) break
                }
                val output = BufferedOutputStream(client.getOutputStream())
                when {
                    path.startsWith("/tilejson/") -> {
                        val key = path.removePrefix("/tilejson/").removeSuffix(".json")
                        val raster = rasters[key] ?: return respond(output, 404, "Not Found", "text/plain", ByteArray(0))
                        val tileUrl = "http://127.0.0.1:$port/tiles/$key/{z}/{x}/{y}.png"
                        val json = """{"tilejson":"2.2.0","name":"aGIS local raster","scheme":"xyz","tiles":["$tileUrl"],"minzoom":0,"maxzoom":22,"tileSize":256,"bounds":[${raster.minLon},${raster.minLat},${raster.maxLon},${raster.maxLat}]}"""
                        respond(output, 200, "OK", "application/json", json.toByteArray(Charsets.UTF_8))
                    }
                    path.startsWith("/tiles/") -> {
                        val parts = path.removePrefix("/tiles/").split("/")
                        if (parts.size != 5) return respond(output, 404, "Not Found", "text/plain", ByteArray(0))
                        val key = parts[0] + "/" + parts[1]
                        val raster = rasters[key] ?: return respond(output, 404, "Not Found", "text/plain", ByteArray(0))
                        val z = parts[2].toIntOrNull() ?: return respond(output, 400, "Bad Request", "text/plain", ByteArray(0))
                        val x = parts[3].toIntOrNull() ?: return respond(output, 400, "Bad Request", "text/plain", ByteArray(0))
                        val y = parts[4].removeSuffix(".png").toIntOrNull() ?: return respond(output, 400, "Bad Request", "text/plain", ByteArray(0))
                        if (z !in 0..22 || x !in 0 until (1 shl z) || y !in 0 until (1 shl z))
                            return respond(output, 404, "Not Found", "text/plain", ByteArray(0))
                        val context = appContext ?: return respond(output, 503, "Unavailable", "text/plain", ByteArray(0))
                        val tile = File(context.cacheDir, "raster-tiles/${raster.id}/${raster.revision}/$z/$x/$y.png")
                        if (!tile.isFile || tile.length() == 0L) {
                            val result = runCatching {
                                PythonEngine.renderRasterTile(
                                    context, raster.sourcePath, z, x, y, raster.renderer, raster.band,
                                    raster.redBand, raster.greenBand, raster.blueBand, raster.ramp,
                                    raster.reverse, raster.classCount, raster.customColors, tile.absolutePath
                                )
                            }.getOrElse { "ERROR: ${it.message}" }
                            if (result != "OK" || !tile.isFile) {
                                val message = result.toByteArray(Charsets.UTF_8)
                                return respond(output, 500, "Tile Render Failed", "text/plain", message)
                            }
                        }
                        respond(output, 200, "OK", "image/png", tile.readBytes())
                    }
                    else -> respond(output, 404, "Not Found", "text/plain", ByteArray(0))
                }
            } catch (_: Exception) {
                // A client may cancel a tile request while zooming or panning.
            }
        }
    }

    private fun respond(out: BufferedOutputStream, code: Int, reason: String, type: String, body: ByteArray) {
        val header = "HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: public, max-age=31536000\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }
}
