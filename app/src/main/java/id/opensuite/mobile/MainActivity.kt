package id.opensuite.mobile

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.widget.*
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private fun column(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; views.forEach { addView(it) }
    }
    private fun row(vararg views: View) = LinearLayout(this).apply {
        views.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
    }
    private fun button(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
    private fun editor(h: String) = EditText(this).apply {
        hint = h; typeface = Typeface.MONOSPACE; textSize = 13f; minLines = 5
    }
    private fun output() = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 12f; setTextIsSelectable(true) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val request = editor("GET / HTTP/1.1\nHost: example.com")
        val response = output()
        val https = CheckBox(this).apply { text = "HTTPS" }
        lateinit var send: Button
        send = button("Kirim") {
            send.isEnabled = false
            val raw = request.text.toString()
            val tls = https.isChecked
            thread {
                val r = runCatching { Proxy.send(raw, tls) }.getOrElse { "Gagal: ${it.message}" }
                runOnUiThread { response.text = r; send.isEnabled = true }
            }
        }
        val repeater = column(request, row(https, send), response)

        val text = editor("Teks")
        val result = output()
        fun codec(name: String, f: (String) -> String) = button(name) {
            result.text = runCatching { f(text.text.toString()) }.getOrElse { "Input tidak valid" }
        }
        val decoder = column(
            text,
            row(codec("B64 enc") { Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) },
                codec("B64 dec") { String(Base64.decode(it, Base64.DEFAULT)) }),
            row(codec("URL enc") { URLEncoder.encode(it, "UTF-8") },
                codec("URL dec") { URLDecoder.decode(it, "UTF-8") }),
            row(codec("Hex enc") { it.toByteArray().joinToString("") { b -> "%02x".format(b) } },
                codec("Hex dec") { String(it.chunked(2).map { h -> h.toInt(16).toByte() }.toByteArray()) }),
            result
        )

        val list = column()
        lateinit var toggle: Button
        val pages = mutableListOf<View>()
        fun show(i: Int) = pages.forEachIndexed { n, v -> v.visibility = if (n == i) View.VISIBLE else View.GONE }
        fun refresh() {
            list.removeAllViews()
            Proxy.history.take(100).forEach { e ->
                list.addView(button(e.title.take(90)) {
                    request.setText(e.request)
                    response.text = e.response
                    https.isChecked = e.title.startsWith("CONNECT")
                    show(1)
                }.apply { isAllCaps = false })
            }
        }
        toggle = button(if (Proxy.running) "Stop proxy" else "Start proxy") {
            val on = toggle.text == "Start proxy"
            val i = Intent(this, ProxyService::class.java)
            if (on) startForegroundService(i) else stopService(i)
            toggle.text = if (on) "Stop proxy" else "Start proxy"
        }
        val info = TextView(this).apply { this.text = "Set proxy Wi-Fi: 127.0.0.1 port ${Proxy.PORT}" }
        val proxy = column(toggle, info, button("Hapus riwayat") { Proxy.history.clear(); refresh() }, list)

        pages += listOf(proxy, repeater, decoder)
        val tabs = row(button("Proxy") { show(0) }, button("Repeater") { show(1) }, button("Decoder") { show(2) })
        val root = column(tabs, ScrollView(this).apply { addView(column(proxy, repeater, decoder)) })
        root.fitsSystemWindows = true
        setContentView(root)
        show(0)
        Proxy.onChange = { runOnUiThread { refresh() } }
        refresh()
    }

    override fun onDestroy() { Proxy.onChange = {}; super.onDestroy() }
}
