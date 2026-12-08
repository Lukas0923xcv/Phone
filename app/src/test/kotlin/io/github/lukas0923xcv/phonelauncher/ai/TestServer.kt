package io.github.lukas0923xcv.phonelauncher.ai

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * A small web server on this machine for the tests. It is written with plain sockets because the
 * unit tests compile against Android's class library, which has no web server of its own.
 * One request per connection, which is all the client needs.
 */
class TestServer(private val handle: (Request) -> Pair<Int, String>) {

    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    val port: Int get() = socket.localPort

    init {
        Thread {
            while (true) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                Thread { serve(client) }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    fun stop() {
        runCatching { socket.close() }
    }

    private fun serve(client: Socket) {
        // The client may be gone before the answer is written, which is what a cancelled request looks like.
        runCatching {
            client.use {
                val input = it.getInputStream()
                val head = readHead(input) ?: return
                val lines = head.split("\r\n")
                val first = lines[0].split(" ")
                val headers = lines.drop(1).filter { line -> ':' in line }
                    .associate { line -> line.substringBefore(':').trim().lowercase() to line.substringAfter(':').trim() }
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                val body = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = input.read(body, read, length - read)
                    if (n < 0) break
                    read += n
                }
                val request = Request(first[0], first.getOrElse(1) { "/" }.substringBefore('?'), headers, String(body, 0, read, Charsets.UTF_8))
                val (status, text) = handle(request)
                val bytes = text.toByteArray(Charsets.UTF_8)
                val answer = "HTTP/1.1 $status Test\r\ncontent-type: application/json\r\ncontent-length: ${bytes.size}\r\nconnection: close\r\n\r\n"
                it.getOutputStream().apply {
                    write(answer.toByteArray(Charsets.US_ASCII))
                    write(bytes)
                    flush()
                }
            }
        }
    }

    /** Everything up to the empty line that ends the headers, or null when the connection closed first. */
    private fun readHead(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        var matched = 0
        val end = byteArrayOf(13, 10, 13, 10)
        while (matched < 4) {
            val b = input.read()
            if (b < 0) return null
            bytes.write(b)
            matched = if (b.toByte() == end[matched]) matched + 1 else if (b == 13) 1 else 0
        }
        return String(bytes.toByteArray(), Charsets.ISO_8859_1).trimEnd()
    }
}
