package com.titanvps.app

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A tiny HTTP/1.1 server on 127.0.0.1 for tests that need a real connection: one request per
 * connection, answered by [handler]. Plain sockets only, so the JVM tests need nothing extra.
 */
class LocalHttpServer : Closeable {

    /** [length] false: no Content-Length, the body ends when the connection closes. */
    class Response(
        val code: Int,
        val body: ByteArray = ByteArray(0),
        val headers: Map<String, String> = emptyMap(),
        val length: Boolean = true,
    )

    /** A request as it came; header names in lower case. */
    class Request(val method: String, val path: String, val headers: Map<String, String>)

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    val requests = CopyOnWriteArrayList<Request>()

    @Volatile
    var handler: (Request) -> Response = { Response(404) }

    init {
        thread(isDaemon = true, name = "local-http") {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    break
                }
                runCatching { client.use(::serve) }
            }
        }
    }

    fun url(path: String) = "http://127.0.0.1:$port$path"

    private fun serve(client: Socket) {
        client.soTimeout = 10_000
        val input = client.getInputStream().buffered()
        val (method, path) = readLine(input)?.split(' ')?.takeIf { it.size >= 2 } ?: return
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: return
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        val request = Request(method, path, headers)
        requests += request
        val r = handler(request)
        val head = buildString {
            append("HTTP/1.1 ${r.code} Test\r\n")
            if (r.length) append("Content-Length: ${r.body.size}\r\n")
            r.headers.forEach { (k, v) -> append("$k: $v\r\n") }
            append("Connection: close\r\n\r\n")
        }
        val out = client.getOutputStream()
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        if (method != "HEAD") out.write(r.body)
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return null
            if (c == '\n'.code) return line.toString().removeSuffix("\r")
            line.append(c.toChar())
        }
    }

    override fun close() = socket.close()
}
