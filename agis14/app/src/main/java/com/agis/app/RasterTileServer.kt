package com.agis.app

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** On-demand loopback XYZ tile endpoint; generated PNG tiles are cached locally. */
class RasterTileServer(private val cacheRoot: File) {
    private data class Config(
        val path: String, val band: Int, val redBand: Int, val greenBand: Int, val blueBand: Int,
        val renderer: Int, val ramp: Int,
        val reverse: Boolean, val customColors: String, val classCount: Int,
        val cacheKey: String
    )
    private val configs = ConcurrentHashMap<String, Config>()
    private val tileLocks = ConcurrentHashMap<String, Any>()
    private val workers = Executors.newFixedThreadPool(4)
    @Volatile private var server: ServerSocket? = null
    @Volatile private var running = false
    private var port: Int = -1

    @Synchronized fun start() {
        if (running) return
        val socket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        server = socket
        port = socket.localPort
        running = true
        Thread({
            while (running) {
                try {
                    val client = socket.accept()
                    workers.execute { serve(client) }
                } catch (_: Exception) {
                    if (running) Thread.sleep(20)
                }
            }
        }, "agis-raster-tile-server").apply { isDaemon = true }.start()
    }

    fun register(raster: GisRasterLayer): String {
        start()
        val source = File(raster.sourcePath)
        val signature = listOf(
            raster.sourcePath, raster.band, raster.redBand, raster.greenBand, raster.blueBand,
            raster.renderer, raster.colorRamp,
            raster.reverseRamp, raster.classCount, raster.customColorRamp.joinToString(","),
            source.lastModified(), source.length()
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
        configs[raster.id] = Config(
            raster.sourcePath, raster.band, raster.redBand, raster.greenBand, raster.blueBand,
            raster.renderer, raster.colorRamp,
            raster.reverseRamp, raster.customColorRamp.joinToString(","),
            raster.classCount, digest
        )
        return "http://127.0.0.1:$port/${raster.id}/{z}/{x}/{y}.png"
    }

    fun unregister(layerId: String) { configs.remove(layerId) }

    private fun serve(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 15000
            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
            val request = reader.readLine() ?: return
            while (true) {
                val header = reader.readLine() ?: break
                if (header.isEmpty()) break
            }
            val path = request.split(" ").getOrNull(1) ?: return
            val parts = path.trim('/').split('/')
            if (parts.size != 4 || !parts[3].endsWith(".png")) {
                respond(client, 404, "text/plain", ByteArray(0)); return
            }
            val config = configs[parts[0]] ?: run {
                respond(client, 404, "text/plain", ByteArray(0)); return
            }
            val z = parts[1].toIntOrNull()
            val x = parts[2].toIntOrNull()
            val y = parts[3].removeSuffix(".png").toIntOrNull()
            if (z == null || x == null || y == null || z !in 0..22 ||
                x !in 0 until (1 shl z) || y !in 0 until (1 shl z)) {
                respond(client, 404, "text/plain", ByteArray(0)); return
            }
            val tile = File(cacheRoot, "${config.cacheKey}/$z/$x/$y.png")
            val lock = tileLocks.computeIfAbsent(tile.absolutePath) { Any() }
            val ready = synchronized(lock) {
                if (tile.isFile && tile.length() > 32L) true
                else {
                    tile.parentFile?.mkdirs()
                    val result = runCatching {
                        GdalEngine.renderRasterTile(
                            config.path, tile.absolutePath, z, x, y, config.band,
                            config.redBand, config.greenBand, config.blueBand, config.renderer, config.ramp, config.reverse,
                            config.customColors, config.classCount
                        )
                    }.getOrElse { "ERROR: ${it.message}" }
                    if (result == "OK" && tile.isFile && tile.length() > 32L) true
                    else { tile.delete(); false }
                }
            }
            if (ready) respond(client, 200, "image/png", tile.readBytes())
            else respond(client, 204, "image/png", ByteArray(0))
        }
    }

    private fun respond(socket: Socket, code: Int, type: String, body: ByteArray) {
        val label = when (code) { 200 -> "OK"; 204 -> "No Content"; else -> "Not Found" }
        val out = socket.getOutputStream()
        out.write("HTTP/1.1 $code $label\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: public, max-age=31536000\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }

    @Synchronized fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
        workers.shutdownNow()
    }
}
