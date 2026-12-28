package id.opensuite.mobile

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.*
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.concurrent.thread

private val BG = Color.parseColor("#0F1115")
private val CARD = Color.parseColor("#1A1E27")
private val TEXT = Color.parseColor("#E8EAF0")
private val MUTED = Color.parseColor("#8B93A7")
private val ACCENT = Color.parseColor("#FF7A45")
private val GREEN = Color.parseColor("#3DD68C")
private val RED = Color.parseColor("#FF5C6C")

class MainActivity : Activity() {
    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()
    @Volatile private var attacking = false

    private fun shape(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = 12.dp.toFloat() }
    private fun LinearLayout.add(v: View, w: Int = -1, weight: Float = 0f) = v.also {
        addView(it, LinearLayout.LayoutParams(w, -2, weight).apply { setMargins(4.dp, 4.dp, 4.dp, 4.dp) })
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row(vararg v: View) = LinearLayout(this).apply { v.forEach { add(it, 0, 1f) } }
    private fun label(t: String, color: Int = TEXT, size: Float = 14f) =
        TextView(this).apply { text = t; setTextColor(color); textSize = size }
    private fun button(t: String, color: Int = CARD, f: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; background = shape(color); minHeight = 48.dp
        setTextColor(if (color == CARD) TEXT else BG); setOnClickListener { f() }
    }
    private fun field(h: String, lines: Int = 6) = EditText(this).apply {
        hint = h; minLines = lines; gravity = Gravity.TOP; textSize = 13f; typeface = Typeface.MONOSPACE
        setTextColor(TEXT); setHintTextColor(MUTED); background = shape(CARD)
        setPadding(12.dp, 12.dp, 12.dp, 12.dp)
    }
    private fun viewer() = label("Respons akan tampil di sini", MUTED, 12f).apply {
        typeface = Typeface.MONOSPACE; setTextIsSelectable(true)
        background = shape(CARD); setPadding(12.dp, 12.dp, 12.dp, 12.dp)
    }
    private fun card(head: String, sub: String, color: Int, f: () -> Unit) = column().apply {
        background = shape(CARD); setPadding(12.dp, 10.dp, 12.dp, 10.dp)
        addView(label(head, color, 12f).apply { typeface = Typeface.DEFAULT_BOLD })
        addView(label(sub, TEXT, 13f).apply { maxLines = 2 })
        setOnClickListener { f() }
    }
    private fun send(raw: String, tls: Boolean) =
        runCatching { Proxy.send(raw, tls) }.getOrElse { "Gagal: ${it.message}" }

    override fun onCreate(state: Bundle?) {
        setTheme(android.R.style.Theme_Material_NoActionBar)
        super.onCreate(state)
        val pages = List(5) { column().apply { setPadding(8.dp, 8.dp, 8.dp, 24.dp) } }
        val names = listOf("Proxy", "Intercept", "Repeater", "Intruder", "Decoder")
        val heading = label(names[0], TEXT, 22f).apply { setPadding(16.dp, 16.dp, 16.dp, 8.dp) }
        val navs = mutableListOf<Button>()
        val scroll = ScrollView(this)
        fun show(i: Int) {
            heading.text = names[i]
            pages.forEachIndexed { n, p -> p.visibility = if (n == i) View.VISIBLE else View.GONE }
            navs.forEachIndexed { n, b -> b.setTextColor(if (n == i) ACCENT else MUTED) }
            scroll.scrollTo(0, 0)
        }

        // Repeater
        val request = field("GET / HTTP/1.1\nHost: example.com")
        val response = viewer()
        val https = CheckBox(this).apply { text = "HTTPS"; setTextColor(TEXT) }
        lateinit var go: Button
        go = button("Kirim", ACCENT) {
            go.isEnabled = false; response.text = "Mengirim…"
            val raw = request.text.toString(); val tls = https.isChecked
            thread { val r = send(raw, tls); runOnUiThread { response.text = r; go.isEnabled = true } }
        }
        pages[2].apply { add(request); add(row(https, go)); add(response) }

        // Proxy + riwayat
        val search = field("Cari URL atau metode", 1)
        val list = column()
        val power = Switch(this).apply {
            text = "Proxy 127.0.0.1:${Proxy.PORT}"; setTextColor(TEXT); isChecked = Proxy.running; minHeight = 48.dp
            setOnCheckedChangeListener { _, on ->
                val i = Intent(this@MainActivity, ProxyService::class.java)
                if (on) startForegroundService(i) else stopService(i)
            }
        }
        fun history() {
            list.removeAllViews()
            val q = search.text.toString()
            val items = Proxy.history.filter { it.title.contains(q, true) }.take(100)
            if (items.isEmpty()) list.add(label("Belum ada trafik. Nyalakan proxy, lalu set proxy Wi-Fi ke 127.0.0.1:${Proxy.PORT}.", MUTED))
            items.forEach { e ->
                val code = e.response.split(" ").getOrNull(1)?.toIntOrNull()
                val color = when { code == null -> MUTED; code < 400 -> GREEN; else -> RED }
                list.add(card("${e.title.substringBefore(' ')}  ${code ?: ""}", e.title.substringAfter(' '), color) {
                    request.setText(e.request); response.text = e.response
                    https.isChecked = e.title.startsWith("CONNECT"); show(2)
                })
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = history()
        })
        pages[0].apply { add(power); add(search); add(button("Hapus riwayat") { Proxy.history.clear(); history() }); add(list) }

        // Intercept
        val editor = field("Request yang ditahan muncul di sini", 10)
        val status = label("", MUTED)
        var current: Held? = null
        fun queue() {
            val next = Proxy.held.firstOrNull()
            if (next !== current) { current = next; editor.setText(next?.request ?: "") }
            status.text = "Antrean: ${Proxy.held.size} (batas tunggu 120 detik, hanya HTTP)"
        }
        val catchSwitch = Switch(this).apply {
            text = "Tahan request"; setTextColor(TEXT); isChecked = Proxy.intercept; minHeight = 48.dp
            setOnCheckedChangeListener { _, on ->
                Proxy.intercept = on
                if (!on) Proxy.held.forEach { it.release(it.request) }
            }
        }
        pages[1].apply {
            add(catchSwitch); add(status); add(editor)
            add(row(button("Buang", RED) { current?.release(null) },
                button("Teruskan", GREEN) { current?.release(editor.text.toString()) }))
        }

        // Intruder
        val template = field("GET /?id=§1§ HTTP/1.1\nHost: example.com")
        val payloads = field("Payload, satu per baris (maks. 100)", 4)
        val tls2 = CheckBox(this).apply { text = "HTTPS"; setTextColor(TEXT) }
        val results = column()
        val marker = Regex("§[^§]*§")
        pages[3].apply {
            add(label("Apit bagian yang diganti dengan §. Uji hanya target yang diizinkan.", MUTED))
            add(template)
            add(button("Apit teks terpilih dengan §") {
                val a = minOf(template.selectionStart, template.selectionEnd).coerceAtLeast(0)
                val b = maxOf(template.selectionStart, template.selectionEnd).coerceAtLeast(0)
                template.text.insert(b, "§"); template.text.insert(a, "§")
            })
            add(payloads)
            add(row(tls2, button("Stop") { attacking = false }, button("Mulai", ACCENT) {
                val t = template.text.toString()
                val words = payloads.text.lines().filter { it.isNotEmpty() }.take(100)
                val tls = tls2.isChecked
                if (attacking || words.isEmpty() || !marker.containsMatchIn(t))
                    Toast.makeText(this@MainActivity, "Cek penanda § dan payload", Toast.LENGTH_SHORT).show()
                else {
                    attacking = true; results.removeAllViews()
                    thread {
                        for (w in words) {
                            if (!attacking) break
                            val raw = marker.replace(t) { w }
                            val r = send(raw, tls)
                            runOnUiThread {
                                results.add(card("${r.split(" ").getOrNull(1) ?: "ERR"}  •  ${r.length} karakter", w, ACCENT) {
                                    request.setText(raw); response.text = r; https.isChecked = tls; show(2)
                                })
                            }
                        }
                        attacking = false
                    }
                }
            }))
            add(results)
        }

        // Decoder
        val input = field("Teks masukan", 4)
        val output = viewer().apply { text = "Hasil" }
        fun codec(n: String, f: (String) -> String) = button(n) {
            output.setTextColor(TEXT)
            output.text = runCatching { f(input.text.toString()) }.getOrElse { "Input tidak valid" }
        }
        pages[4].apply {
            add(input)
            add(row(codec("Base64 encode") { Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) },
                codec("Base64 decode") { String(Base64.decode(it, Base64.DEFAULT)) }))
            add(row(codec("URL encode") { URLEncoder.encode(it, "UTF-8") },
                codec("URL decode") { URLDecoder.decode(it, "UTF-8") }))
            add(row(codec("Hex encode") { it.toByteArray().joinToString("") { b -> "%02x".format(b) } },
                codec("Hex decode") { String(it.chunked(2).map { h -> h.toInt(16).toByte() }.toByteArray()) }))
            add(output)
        }

        val nav = LinearLayout(this).apply { setBackgroundColor(CARD) }
        names.forEachIndexed { i, n ->
            val b = button(n) { show(i) }.apply { textSize = 11f; setPadding(0, 0, 0, 0); minWidth = 0; minimumWidth = 0 }
            navs += b
            nav.addView(b, LinearLayout.LayoutParams(0, 56.dp, 1f))
        }
        scroll.addView(column().apply { pages.forEach { addView(it) } })
        setContentView(column().apply {
            setBackgroundColor(BG); fitsSystemWindows = true
            addView(heading)
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(nav)
        })
        Proxy.onChange = { runOnUiThread { history(); queue() } }
        history(); queue(); show(0)
    }

    override fun onDestroy() { attacking = false; Proxy.onChange = {}; super.onDestroy() }
}
