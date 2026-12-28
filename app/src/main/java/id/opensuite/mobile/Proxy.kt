package id.opensuite.mobile

import java.io.*
import java.net.*
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

data class Entry(val title: String, val request: String, var response: String = "")

class Held(val request: String) {
    val latch = java.util.concurrent.CountDownLatch(1)
    @Volatile var result: String? = null
    fun release(r: String?) { result = r; latch.countDown() }
}

object Proxy {
    @Volatile var intercept = false
    val held = CopyOnWriteArrayList<Held>()

    private fun rebuild(raw: String): ByteArray {
        val p = raw.split("\n\n", limit = 2)
        val body = p.getOrElse(1) { "" }.toByteArray()
        val head = p[0].trim().split("\n").filter { !it.startsWith("Content-Length:", true) }.toMutableList()
        if (body.isNotEmpty()) head += "Content-Length: ${body.size}"
        return head.joinToString("\r\n", postfix = "\r\n\r\n").toByteArray() + body
    }

    const val PORT = 8080
    val history = CopyOnWriteArrayList<Entry>()
    var onChange: () -> Unit = {}
    private var server: ServerSocket? = null
    val running get() = server != null

    fun start() {
        if (running) return
        val s = try { ServerSocket(PORT, 50, InetAddress.getByName("127.0.0.1")) } catch (e: IOException) { return }
        server = s
        thread {
            while (!s.isClosed) {
                try { val c = s.accept(); thread { runCatching { c.use(::handle) } } } catch (e: IOException) { break }
            }
        }
    }

    fun stop() { server?.close(); server = null }

    private fun readHead(i: InputStream): String {
        val b = StringBuilder()
        while (!b.endsWith("\r\n\r\n") && b.length < 65536) {
            val c = i.read(); if (c < 0) break; b.append(c.toChar())
        }
        return b.toString()
    }

    private fun add(e: Entry) {
        history.add(0, e)
        while (history.size > 200) history.removeAt(history.size - 1)
        onChange()
    }

    private fun pipe(i: InputStream, o: OutputStream, keep: ByteArrayOutputStream? = null) {
        val buf = ByteArray(8192)
        while (true) {
            val n = i.read(buf); if (n < 0) break
            o.write(buf, 0, n); o.flush()
            if (keep != null && keep.size() < 65536) keep.write(buf, 0, n)
        }
    }

    private fun handle(client: Socket) {
        val input = client.getInputStream()
        val head = readHead(input)
        val lines = head.trimEnd().split("\r\n")
        val first = lines[0].split(" ")
        if (first.size < 3) return
        if (first[0] == "CONNECT") {
            // HTTPS diteruskan apa adanya (belum didekripsi)
            val u = URI("https://" + first[1])
            Socket(u.host, u.port).use { remote ->
                add(Entry("CONNECT ${first[1]}", "GET / HTTP/1.1\nHost: ${u.host}\n\n", "Terowongan HTTPS, isi terenkripsi."))
                client.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                thread { runCatching { pipe(input, remote.getOutputStream()) }; runCatching { remote.close() } }
                pipe(remote.getInputStream(), client.getOutputStream())
            }
            return
        }
        val url = URI(first[1])
        if (lines.any { it.startsWith("Transfer-Encoding:", true) }) {
            client.getOutputStream().write("HTTP/1.1 411 Length Required\r\nContent-Length: 0\r\n\r\n".toByteArray()); return
        }
        val length = lines.firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
        if (length > 1_000_000) return
        val body = ByteArray(length)
        DataInputStream(input).readFully(body)
        val path = (url.rawPath.ifEmpty { "/" }) + (url.rawQuery?.let { "?$it" } ?: "")
        val drop = listOf("connection:", "proxy-connection:", "accept-encoding:")
        val headers = lines.drop(1).filter { l -> drop.none { l.startsWith(it, true) } }
        val request = (listOf("${first[0]} $path ${first[2]}") + headers + "Accept-Encoding: identity" + "Connection: close")
            .joinToString("\r\n", postfix = "\r\n\r\n")
        var out = request.toByteArray(Charsets.ISO_8859_1) + body
        var shown = request.replace("\r\n", "\n") + String(body)
        if (intercept) {
            val h = Held(shown); held.add(h); onChange()
            h.latch.await(120, java.util.concurrent.TimeUnit.SECONDS)
            held.remove(h); onChange()
            val edited = h.result ?: return
            if (edited != shown) { out = rebuild(edited); shown = edited }
        }
        val entry = Entry("${first[0]} ${first[1]}", shown)
        add(entry)
        Socket(url.host, if (url.port < 0) 80 else url.port).use { remote ->
            remote.getOutputStream().apply { write(out); flush() }
            val copy = ByteArrayOutputStream()
            try { pipe(remote.getInputStream(), client.getOutputStream(), copy) }
            finally { entry.response = copy.toString("UTF-8"); onChange() }
        }
    }

    /** Repeater: kirim ulang request mentah. */
    fun send(raw: String, https: Boolean): String {
        val parts = raw.replace("\r\n", "\n").split("\n\n", limit = 2)
        val lines = parts[0].trim().split("\n")
        val host = lines.firstOrNull { it.startsWith("Host:", true) }?.substringAfter(':')?.trim()
            ?: return "Header Host wajib ada."
        val u = URI("http://$host")
        val port = if (u.port > 0) u.port else if (https) 443 else 80
        val body = parts.getOrElse(1) { "" }.toByteArray()
        val skip = listOf("connection:", "content-length:", "accept-encoding:")
        val head = lines.filter { l -> skip.none { l.startsWith(it, true) } }.toMutableList()
        head += "Accept-Encoding: identity"
        head += "Connection: close"
        if (body.isNotEmpty()) head += "Content-Length: ${body.size}"
        val socket = Socket()
        socket.connect(InetSocketAddress(u.host, port), 10000)
        val s = if (!https) socket else
            ((SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(socket, u.host, port, true) as SSLSocket).apply {
                sslParameters = sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            }
        s.use {
            it.soTimeout = 15000
            it.getOutputStream().apply { write(head.joinToString("\r\n", postfix = "\r\n\r\n").toByteArray()); write(body); flush() }
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (out.size() < 200_000) { val n = it.getInputStream().read(buf); if (n < 0) break; out.write(buf, 0, n) }
            return out.toString("UTF-8")
        }
    }
}
