package com.fearmikey.hearthremote.core.airplay

import java.io.ByteArrayOutputStream

/** Ordered, case-insensitive header list (RTSP/HTTP). */
class Headers(val entries: List<Pair<String, String>>) {
    operator fun get(name: String): String? = entries.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
    fun contains(name: String): Boolean = get(name) != null
    override fun toString(): String = entries.joinToString(", ") { "${it.first}: ${it.second}" }
}

data class HttpResponse(
    val protocol: String,
    val version: String,
    val code: Int,
    val message: String,
    val headers: Headers,
    val body: ByteArray,
) {
    override fun toString(): String = "$protocol/$version $code $message [$headers] (${body.size} bytes)"
}

data class HttpRequest(
    val method: String,
    val path: String,
    val protocol: String,
    val version: String,
    val headers: Headers,
    val body: ByteArray,
) {
    override fun toString(): String = "$method $path $protocol/$version [$headers] (${body.size} bytes)"
}

/** Non-2xx reply to an AirPlay HTTP/RTSP request. */
class AirPlayHttpException(val code: Int, message: String) : Exception(message)

/**
 * HTTP/RTSP message formatting and incremental parsing, laid out like pyatv/support/http.py
 * (_format_message, format_response, parse_response, parse_request) so requests look the same on
 * the wire: request line, User-Agent (unless given in [headers]), Content-Type, Content-Length (only
 * with a body), then the caller's headers in order.
 */
object HttpCodec {
    fun formatRequest(
        method: String,
        uri: String,
        protocol: String = "HTTP/1.1",
        userAgent: String? = null,
        contentType: String? = null,
        headers: List<Pair<String, String>> = emptyList(),
        body: ByteArray? = null,
    ): ByteArray {
        val h = Headers(headers)
        val sb = StringBuilder("$method $uri $protocol")
        if (userAgent != null && !h.contains("User-Agent")) sb.append("\r\nUser-Agent: ").append(userAgent)
        if (contentType != null) sb.append("\r\nContent-Type: ").append(contentType)
        if (body != null && body.isNotEmpty()) sb.append("\r\nContent-Length: ").append(body.size)
        for ((k, v) in headers) sb.append("\r\n").append(k).append(": ").append(v)
        sb.append("\r\n\r\n")
        val head = sb.toString().toByteArray(Charsets.UTF_8)
        return if (body != null && body.isNotEmpty()) head + body else head
    }

    fun formatResponse(
        protocol: String,
        version: String,
        code: Int,
        message: String,
        headers: List<Pair<String, String>>,
        body: ByteArray = ByteArray(0),
        serverName: String = "HearthRemote",
    ): ByteArray {
        val h = Headers(headers)
        val sb = StringBuilder("$protocol/$version $code $message\r\n")
        if (!h.contains("Server")) sb.append("Server: ").append(serverName).append("\r\n")
        for ((k, v) in headers) sb.append(k).append(": ").append(v).append("\r\n")
        if (body.isNotEmpty()) sb.append("Content-Length: ").append(body.size).append("\r\n")
        sb.append("\r\n")
        return sb.toString().toByteArray(Charsets.UTF_8) + body
    }

    private class Parsed(val firstLine: String, val headers: Headers, val body: ByteArray, val consumed: Int)

    private fun parseMessage(buf: ByteBuf): Parsed? {
        val end = buf.indexOf(CRLFCRLF)
        if (end < 0) return null
        val headText = String(buf.array(), buf.start, end - buf.start, Charsets.UTF_8)
        val lines = headText.split("\r\n")
        val headers = Headers(
            lines.drop(1).filter { it.isNotEmpty() }.map { line ->
                val i = line.indexOf(": ")
                if (i < 0) {
                    val j = line.indexOf(':')
                    if (j < 0) line to "" else line.substring(0, j) to line.substring(j + 1).trim()
                } else {
                    line.substring(0, i) to line.substring(i + 2)
                }
            },
        )
        val contentLength = headers["Content-Length"]?.trim()?.toIntOrNull() ?: 0
        val bodyStart = end + 4
        if (buf.end - bodyStart < contentLength) return null
        val body = buf.array().copyOfRange(bodyStart, bodyStart + contentLength)
        return Parsed(lines[0], headers, body, bodyStart + contentLength - buf.start)
    }

    private val RESPONSE_LINE = Regex("([^/]+)/([0-9.]+) ([0-9]+) ?(.*)")
    private val REQUEST_LINE = Regex("([A-Z_]+) ([^ ]+) ([^/]+)/([0-9.]+)")
    private val CRLFCRLF = "\r\n\r\n".toByteArray()

    /** Parses and consumes one complete response from [buf], or returns null when more data is needed. */
    fun parseResponse(buf: ByteBuf): HttpResponse? {
        val p = parseMessage(buf) ?: return null
        val m = RESPONSE_LINE.matchEntire(p.firstLine) ?: throw IllegalArgumentException("bad response line: ${p.firstLine}")
        buf.consume(p.consumed)
        val (proto, ver, code, msg) = m.destructured
        return HttpResponse(proto, ver, code.toInt(), msg, p.headers, p.body)
    }

    /** Parses and consumes one complete request from [buf], or returns null when more data is needed. */
    fun parseRequest(buf: ByteBuf): HttpRequest? {
        val p = parseMessage(buf) ?: return null
        val m = REQUEST_LINE.find(p.firstLine) ?: throw IllegalArgumentException("bad request line: ${p.firstLine}")
        buf.consume(p.consumed)
        val (method, path, proto, ver) = m.destructured
        return HttpRequest(method, path, proto, ver, p.headers, p.body)
    }
}

/** Growable byte buffer with consume-from-front, for stream parsing. */
class ByteBuf {
    private var data = ByteArray(4096)
    var start = 0
        private set
    var end = 0
        private set

    val size: Int get() = end - start

    fun array(): ByteArray = data

    fun append(b: ByteArray, off: Int = 0, len: Int = b.size) {
        if (len == 0) return
        if (end + len > data.size) {
            val live = end - start
            if (live + len <= data.size && start > 0) {
                System.arraycopy(data, start, data, 0, live)
            } else {
                val n = ByteArray(maxOf(data.size * 2, live + len))
                System.arraycopy(data, start, n, 0, live)
                data = n
            }
            start = 0
            end = live
        }
        System.arraycopy(b, off, data, end, len)
        end += len
    }

    fun consume(n: Int) {
        require(n in 0..size)
        start += n
        if (start == end) { start = 0; end = 0 }
    }

    fun take(n: Int): ByteArray {
        require(n in 0..size)
        val out = data.copyOfRange(start, start + n)
        consume(n)
        return out
    }

    fun peek(offset: Int): Int = data[start + offset].toInt() and 0xFF

    fun copy(offset: Int, len: Int): ByteArray = data.copyOfRange(start + offset, start + offset + len)

    /** Absolute index (in [array]) of [needle], or -1. */
    fun indexOf(needle: ByteArray): Int {
        outer@ for (i in start..end - needle.size) {
            for (j in needle.indices) if (data[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    fun toByteArray(): ByteArray = data.copyOfRange(start, end)
}

internal fun bytesOf(vararg parts: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    parts.forEach { out.write(it) }
    return out.toByteArray()
}
