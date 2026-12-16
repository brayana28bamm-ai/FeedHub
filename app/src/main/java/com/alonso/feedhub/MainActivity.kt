package com.alonso.feedhub

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.tabs.TabLayout
import org.json.JSONArray
import java.text.Normalizer

enum class Network(val title: String, val badge: String, val home: String) {
    INSTAGRAM("Instagram", "IG", "https://www.instagram.com/"),
    FACEBOOK("Facebook", "FB", "https://m.facebook.com/"),
    X("X", "X", "https://x.com/home")
}

/**
 * query = palabra para la búsqueda de X (pestaña Redes).
 * keywords = palabras que se buscan en el texto de cada publicación (feed unificado y Redes).
 */
data class Topic(val label: String, val query: String?, val keywords: List<String>)

// Edita esta lista para añadir o cambiar filtros y sus palabras clave.
private val TOPICS = listOf(
    Topic("Todo", null, emptyList()),
    Topic(
        "Noticias", "noticias",
        listOf("noticia", "urgente", "ultima hora", "gobierno", "presidente", "policia", "breaking", "informa", "reporte")
    ),
    Topic(
        "Finanzas", "finanzas",
        listOf("finanzas", "inversion", "bolsa", "acciones", "bitcoin", "cripto", "dolar", "banco", "ahorro", "mercado")
    ),
    Topic(
        "Economía", "economía",
        listOf("economia", "inflacion", "pib", "banxico", "tasa de interes", "empleo", "aranceles", "precios", "salario")
    ),
    Topic(
        "Chistes", "chistes",
        listOf("chiste", "jaja", "jeje", "meme", "risa", "humor", "gracioso", "comedia", "😂", "🤣")
    ),
    Topic(
        "Tendencias", "tendencias",
        listOf("tendencia", "viral", "trending", "reto", "challenge", "tiktok")
    )
)

private val ALLOWED_HOSTS = listOf(
    "instagram.com", "facebook.com", "fb.com", "x.com", "twitter.com", "meta.com"
)

private const val MAX_PER_NET = 150

private fun norm(s: String): String =
    Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

class MainActivity : AppCompatActivity() {

    private val webViews = mutableMapOf<Network, WebView>()
    private val loadedUrl = mutableMapOf<Network, String>()
    private val allPosts = LinkedHashMap<String, Post>()

    private var current = Network.INSTAGRAM
    private var topic = TOPICS.first()
    private var reels = false
    private var feedMode = true

    private lateinit var toggle: MaterialButtonToggleGroup
    private lateinit var tabs: TabLayout
    private lateinit var btnReels: Button
    private lateinit var btnRefresh: Button
    private lateinit var feedPanel: View
    private lateinit var status: TextView
    private lateinit var adapter: PostAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val stage = findViewById<FrameLayout>(R.id.stage)
        val chips = findViewById<ChipGroup>(R.id.chips)
        val list = findViewById<RecyclerView>(R.id.feed)
        toggle = findViewById(R.id.modeToggle)
        tabs = findViewById(R.id.tabs)
        btnReels = findViewById(R.id.btnReels)
        btnRefresh = findViewById(R.id.btnRefresh)
        feedPanel = findViewById(R.id.feedPanel)
        status = findViewById(R.id.status)

        adapter = PostAdapter { openPost(it) }
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        // Un WebView por red, apilados bajo el feed. Siguen cargando aunque no se vean.
        Network.values().forEachIndexed { i, n ->
            val wv = WebView(this)
            wv.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            setupWebView(wv, n)
            stage.addView(wv, i)
            webViews[n] = wv
            tabs.addTab(tabs.newTab().setText(n.title))
        }

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                current = Network.values()[tab.position]
                if (!feedMode) {
                    webViews.getValue(current).bringToFront()
                    refresh()
                }
            }
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })

        TOPICS.forEachIndexed { i, t ->
            val chip = Chip(this).apply {
                text = t.label
                isCheckable = true
                tag = t
                id = View.generateViewId()
            }
            chips.addView(chip)
            if (i == 0) chip.isChecked = true
        }
        chips.setOnCheckedStateChangeListener { group, ids ->
            val id = ids.firstOrNull() ?: return@setOnCheckedStateChangeListener
            topic = group.findViewById<Chip>(id).tag as Topic
            if (feedMode) renderFeed() else refresh()
        }

        btnReels.setOnClickListener { reels = !reels; updateButtons(); refresh() }
        btnRefresh.setOnClickListener { reloadFeed() }

        toggle.addOnButtonCheckedListener { _, id, checked ->
            if (checked) {
                feedMode = id == R.id.btnModeFeed
                applyMode()
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = webViews.getValue(current)
                when {
                    !feedMode && wv.canGoBack() -> wv.goBack()
                    !feedMode -> toggle.check(R.id.btnModeFeed)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        updateButtons()
        toggle.check(R.id.btnModeFeed)
    }

    inner class Bridge(private val n: Network) {
        @JavascriptInterface
        fun posts(json: String) {
            runOnUiThread { onPosts(n, json) }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(wv: WebView, n: Network) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            // Quitamos "; wv" para que las redes no traten esto como un WebView embebido.
            userAgentString = userAgentString.replace("; wv", "")
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.addJavascriptInterface(Bridge(n), "FeedBridge")
        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView, request: WebResourceRequest
            ): Boolean {
                val host = request.url.host ?: return false
                if (ALLOWED_HOSTS.any { host == it || host.endsWith(".$it") }) return false
                startActivity(Intent(Intent.ACTION_VIEW, request.url))
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                view.evaluateJavascript(FeedJs.COLLECTOR, null)
                view.evaluateJavascript("window.__fhScroll=$feedMode;", null)
                applyRedesFilter(n)
            }
        }
    }

    // ---------- modos y navegación ----------

    private fun applyMode() {
        tabs.visibility = if (feedMode) View.GONE else View.VISIBLE
        btnReels.visibility = if (feedMode) View.GONE else View.VISIBLE
        btnRefresh.visibility = if (feedMode) View.VISIBLE else View.GONE
        feedPanel.visibility = if (feedMode) View.VISIBLE else View.GONE
        if (feedMode) feedPanel.bringToFront() else webViews.getValue(current).bringToFront()
        Network.values().forEach { setScroll(it, feedMode) }
        refresh()
        renderFeed()
    }

    private fun urlFor(n: Network): String {
        if (feedMode) return n.home
        val q = topic.query
        if (reels) {
            return when (n) {
                Network.INSTAGRAM -> "https://www.instagram.com/reels/"
                Network.FACEBOOK -> "https://m.facebook.com/watch/"
                Network.X -> "https://x.com/search?q=" +
                    Uri.encode("${q ?: ""} filter:native_video lang:es") + "&f=live"
            }
        }
        if (q != null && n == Network.X) {
            return "https://x.com/search?q=" + Uri.encode("$q lang:es") + "&f=live"
        }
        return n.home
    }

    private fun refresh() {
        Network.values().forEach { n ->
            if (feedMode || n == current) {
                val url = urlFor(n)
                if (loadedUrl[n] != url) {
                    loadedUrl[n] = url
                    webViews.getValue(n).loadUrl(url)
                }
            }
        }
        applyRedesFilter()
    }

    private fun reloadFeed() {
        allPosts.clear()
        Network.values().forEach { loadedUrl.remove(it) }
        refresh()
        renderFeed()
    }

    private fun openPost(p: Post) {
        current = p.network
        toggle.check(R.id.btnModeNets)
        tabs.getTabAt(p.network.ordinal)?.select()
        webViews.getValue(p.network).bringToFront()
        loadedUrl[p.network] = p.link
        webViews.getValue(p.network).loadUrl(p.link)
    }

    private fun updateButtons() {
        btnReels.text = if (reels) "Reels: SÍ" else "Reels: NO"
    }

    // ---------- filtros ----------

    private fun applyRedesFilter(n: Network) {
        // En X el filtro lo hace su buscador. En Instagram y Facebook se ocultan
        // las publicaciones sin palabras clave, solo en la pestaña Redes.
        val kws = if (!feedMode && !reels && n != Network.X) topic.keywords.map(::norm) else emptyList()
        webViews.getValue(n).evaluateJavascript(FeedJs.filterScript(kws), null)
    }

    private fun applyRedesFilter() = Network.values().forEach { applyRedesFilter(it) }

    private fun setScroll(n: Network, on: Boolean) {
        webViews.getValue(n).evaluateJavascript("window.__fhScroll=$on;", null)
    }

    // ---------- feed unificado ----------

    private fun onPosts(n: Network, json: String) {
        try {
            if (allPosts.values.count { it.network == n } >= MAX_PER_NET) {
                setScroll(n, false)
                return
            }
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id")
                if (id.isEmpty() || allPosts.containsKey(id)) continue
                val img = o.optString("image").takeIf { it.startsWith("http") }
                val link = o.optString("link").takeIf { it.startsWith("http") } ?: n.home
                allPosts[id] = Post(
                    id, n,
                    o.optString("author").take(80),
                    o.optString("text").take(600),
                    img, o.optBoolean("video"), link
                )
            }
            renderFeed()
        } catch (_: Exception) {
            // JSON mal formado: se ignora.
        }
    }

    private fun renderFeed() {
        val kws = topic.keywords.map(::norm)
        val shown = allPosts.values.filter { p ->
            kws.isEmpty() || norm(p.author + " " + p.text).let { t -> kws.any { t.contains(it) } }
        }
        adapter.submitList(shown.toList())
        val counts = Network.values().joinToString(" · ") { n ->
            "${n.badge} ${allPosts.values.count { it.network == n }}"
        }
        status.text = if (shown.isEmpty()) {
            "Cargando… Si no aparece nada, inicia sesión en la pestaña Redes. ($counts)"
        } else {
            "${shown.size} publicaciones ($counts recolectadas)"
        }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        webViews.values.forEach { it.onPause() }
    }

    override fun onResume() {
        super.onResume()
        webViews.values.forEach { it.onResume() }
    }

    override fun onDestroy() {
        webViews.values.forEach { it.destroy() }
        super.onDestroy()
    }
}
