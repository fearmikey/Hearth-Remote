package com.fearmikey.hearthremote.core.discovery

import com.fearmikey.hearthremote.core.api.ServiceRecord
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Asks one known host for its DNS-SD services directly (a unicast query to its mDNS port, which
 * RFC 6762 section 6.7 answers to the sender). Multicast discovery can miss a box for minutes on
 * Wi-Fi; this gets its current ports as long as the box itself can be reached.
 */
object UnicastDnsSd {
    const val MDNS_PORT = 5353

    private const val TYPE_PTR = 12
    private const val TYPE_TXT = 16
    private const val TYPE_SRV = 33
    private const val CLASS_IN = 1
    private val ROUNDS_MS = longArrayOf(300, 500, 700)

    /**
     * Blocking. Queries [host] for its Companion and AirPlay services, resending what is still
     * missing. Empty when it doesn't answer; never throws for network errors.
     */
    fun query(host: String, port: Int = MDNS_PORT): List<ServiceRecord> {
        val answers = Answers()
        try {
            val address = InetAddress.getByName(host)
            DatagramSocket().use { socket ->
                // Connected: only datagrams from this host and port are accepted.
                socket.connect(InetSocketAddress(address, port))
                val buf = ByteArray(9000)
                for (wait in ROUNDS_MS) {
                    val query = encodeQuery(answers.missing())
                    socket.send(DatagramPacket(query, query.size))
                    val deadline = System.nanoTime() + wait * 1_000_000
                    while (answers.missing().isNotEmpty()) {
                        val left = (deadline - System.nanoTime()) / 1_000_000
                        if (left <= 0) break
                        socket.soTimeout = left.toInt().coerceAtLeast(1)
                        val packet = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(packet)
                        } catch (_: SocketTimeoutException) {
                            break
                        }
                        answers.add(buf.copyOf(packet.length))
                    }
                    if (answers.missing().isEmpty()) break
                }
            }
        } catch (_: IOException) {
            // Unknown host, no route, port unreachable: whatever arrived so far still counts.
        } catch (_: SecurityException) {
            // Local network access not granted.
        }
        return answers.records(host)
    }

    internal data class Question(val name: List<String>, val type: Int)

    internal fun encodeQuery(questions: List<Question>): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v ushr 8 and 0xff); out.write(v and 0xff) }
        u16(0x4852); u16(0); u16(questions.size); u16(0); u16(0); u16(0)
        for (q in questions) {
            for (label in q.name) {
                val b = label.toByteArray(Charsets.UTF_8)
                out.write(b.size); out.write(b, 0, b.size)
            }
            out.write(0)
            u16(q.type); u16(CLASS_IN)
        }
        return out.toByteArray()
    }

    /** Collects answers over several packets. Names are label lists: an instance name may contain dots. */
    internal class Answers {
        private class Srv(val port: Int)

        private val instances = LinkedHashMap<String, List<String>>() // type -> instance's full name
        private val srv = HashMap<List<String>, Srv>()
        private val txt = HashMap<List<String>, Map<String, String>>()

        /** What to ask next: the types without an instance, and instances without port or TXT. */
        fun missing(): List<Question> = TYPES.flatMap { type ->
            val name = instances[type] ?: return@flatMap listOf(Question(type.split('.') + "local", TYPE_PTR))
            buildList {
                if (key(name) !in srv) add(Question(name, TYPE_SRV))
                if (key(name) !in txt) add(Question(name, TYPE_TXT))
            }
        }

        fun records(host: String): List<ServiceRecord> = instances.mapNotNull { (type, name) ->
            val s = srv[key(name)] ?: return@mapNotNull null
            ServiceRecord(type, name.first(), host, s.port, txt[key(name)].orEmpty())
        }

        /** Adds one response; malformed packets are dropped. */
        fun add(packet: ByteArray) {
            try {
                parse(Reader(packet))
            } catch (_: IndexOutOfBoundsException) {
            } catch (_: IllegalArgumentException) {
            }
        }

        private fun parse(r: Reader) {
            r.u16()
            require(r.u16() and 0x8000 != 0) // a response
            val questions = r.u16()
            val count = r.u16() + r.u16() + r.u16()
            repeat(questions) { r.name(); r.u16(); r.u16() }
            repeat(count) {
                val name = r.name()
                val type = r.u16()
                r.u16(); r.u16(); r.u16() // class, TTL
                val end = r.u16().let { r.pos + it }
                require(end <= r.data.size)
                when (type) {
                    TYPE_PTR -> {
                        val service = TYPES.firstOrNull { key(it.split('.') + "local") == key(name) }
                        val target = r.name()
                        if (service != null && target.size == name.size + 1) instances.putIfAbsent(service, target)
                    }
                    TYPE_SRV -> {
                        r.u16(); r.u16() // priority, weight
                        val port = r.u16()
                        if (port != 0) srv[key(name)] = Srv(port)
                    }
                    TYPE_TXT -> txt[key(name)] = r.txt(end)
                }
                r.pos = end
            }
        }

        private fun key(name: List<String>) = name.map { it.lowercase() }
    }

    private val TYPES = listOf(RecordMerger.COMPANION, RecordMerger.AIRPLAY)

    private class Reader(val data: ByteArray) {
        var pos = 0

        fun u8(): Int = data[pos++].toInt() and 0xff
        fun u16(): Int = (u8() shl 8) or u8()

        /** A possibly compressed name. Pointers must go backwards, so a loop can't happen. */
        fun name(): List<String> {
            val labels = ArrayList<String>()
            var at = pos
            var resume = -1
            var limit = at
            while (true) {
                val len = data[at].toInt() and 0xff
                when {
                    len == 0 -> { at++; break }
                    len >= 0xc0 -> {
                        val target = ((len and 0x3f) shl 8) or (data[at + 1].toInt() and 0xff)
                        if (resume < 0) resume = at + 2
                        require(target < limit)
                        limit = target
                        at = target
                    }
                    else -> {
                        require(len < 0x40 && at + 1 + len <= data.size)
                        labels += String(data, at + 1, len, Charsets.UTF_8)
                        at += 1 + len
                    }
                }
            }
            pos = if (resume >= 0) resume else at
            return labels
        }

        fun txt(end: Int): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            while (pos < end) {
                val len = u8()
                require(pos + len <= end)
                val s = String(data, pos, len, Charsets.UTF_8)
                pos += len
                val eq = s.indexOf('=')
                if (eq > 0) map.putIfAbsent(s.substring(0, eq), s.substring(eq + 1)) else if (eq < 0 && s.isNotEmpty()) map.putIfAbsent(s, "")
            }
            return map
        }
    }
}
