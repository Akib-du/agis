package com.agis.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Serves local MBTiles as an XYZ source so basemaps work without network access. */
object OfflineBasemapServer {
    @Volatile private var db: SQLiteDatabase? = null
    @Volatile private var socket: ServerSocket? = null
    @Volatile private var port = 0

    @Synchronized
    fun load(context: Context, source: File): String {
        require(source.isFile) { "MBTiles file not found" }
        db?.close()
        db = SQLiteDatabase.openDatabase(source.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        val database = db ?: error("Could not open MBTiles database")
        val tables = database.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='tiles'", null)
        require(tables.use { it.moveToFirst() }) { "Invalid MBTiles database: tiles table missing" }
        val title = runCatching {
            database.rawQuery("SELECT value FROM metadata WHERE name='name'", null).use { c ->
                if (c.moveToFirst()) c.getString(0) else source.nameWithoutExtension
            }
        }.getOrDefault(source.nameWithoutExtension).replace("\"", "")
        if (socket == null) {
            val server = ServerSocket(0)
            socket = server
            port = server.localPort
            thread(name = "aGIS-MBTiles-server", isDaemon = true) {
                while (!server.isClosed) {
                    runCatching { server.accept() }.onSuccess { client ->
                        thread(name = "aGIS-MBTiles-tile", isDaemon = true) { serve(client) }
                    }
                }
            }
        }
        return """{"version":8,"name":"$title","sources":{"offline":{"type":"raster","tiles":["http://127.0.0.1:$port/tiles/{z}/{x}/{y}.png"],"tileSize":256,"attribution":"Offline MBTiles"}},"layers":[{"id":"offline-basemap","type":"raster","source":"offline"}]}"""
    }

    private fun serve(client: Socket) {
        client.use { s ->
            try {
                s.soTimeout = 10000
                val input = BufferedInputStream(s.getInputStream())
                val line = StringBuilder()
                while (true) {
                    val ch = input.read()
                    if (ch < 0 || ch == 10) break
                    if (ch != 13 && line.length < 2048) line.append(ch.toChar())
                }
                val path = line.toString().split(" ").getOrNull(1)?.substringBefore("?").orEmpty()
                val parts = path.split("/")
                val z = parts.getOrNull(2)?.toIntOrNull()
                val x = parts.getOrNull(3)?.toIntOrNull()
                val y = parts.getOrNull(4)?.removeSuffix(".png")?.toIntOrNull()
                val bytes = if (z != null && x != null && y != null && z in 0..22 && x >= 0 && y >= 0 && x < (1 shl z) && y < (1 shl z)) {
                    val tmsY = (1 shl z) - 1 - y
                    db?.rawQuery("SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?",
                        arrayOf(z.toString(), x.toString(), tmsY.toString()))?.use { c ->
                        if (c.moveToFirst()) c.getBlob(0) else null
                    }
                } else null
                val out = BufferedOutputStream(s.getOutputStream())
                val body = bytes ?: ByteArray(0)
                val code = if (bytes == null) "404 Not Found" else "200 OK"
                out.write("HTTP/1.1 $code\r\nContent-Type: image/png\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                out.write(body)
                out.flush()
            } catch (_: Exception) { }
        }
    }
}
