package com.alonso.feedhub

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.tabs.TabLayout

enum class Network(val title: String, val home: String) {
    INSTAGRAM("Instagram", "https://www.instagram.com/"),
    FACEBOOK("Facebook", "https://m.facebook.com/"),
    X("X", "https://x.com/home")
}

/** query = palabra para buscar en Facebook/X, tag = hashtag para Instagram. null = feed normal. */
data class Topic(val label: String, val query: String?, val tag: String?)

// Edita esta lista para añadir o cambiar tus filtros.
private val TOPICS = listOf(
    Topic("Todo", null, null),
    Topic("Noticias", "noticias", "noticias"),
    Topic("Finanzas", "finanzas", "finanzas"),
    Topic("Economía", "economía", "economia"),
    Topic("Chistes", "chistes", "chistes"),
    Topic("Tendencias", "tendencias", "tendencias")
)

private val ALLOWED_HOSTS = listOf(
    "instagram.com", "facebook.com", "fb.com", "x.com", "twitter.com", "meta.com"
)

class MainActivity : AppCompatActivity() {

    private val webViews = mutableMapOf<Network, WebView>()
    private val loadedUrl = mutableMapOf<Network, String>()

    private var current = Network.INSTAGRAM
    private var topic = TOPICS.first()
    private var reels = false
    private var split = false

    private lateinit var btnReels: Button
    private lateinit var btnSplit: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val container = findViewById<LinearLayout>(R.id.container)
        val tabs = findViewById<TabLayout>(R.id.tabs)
        val chips = findViewById<ChipGroup>(R.id.chips)
        btnReels = findViewById(R.id.btnReels)
        btnSplit = findViewById(R.id.btnSplit)

        // Un WebView por red; comparten cookies, así que la sesión se conserva.
        Network.values().forEach { n ->
            val wv = WebView(this)
            wv.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            setupWebView(wv)
            container.addView(wv)
            webViews[n] = wv
            tabs.addTab(tabs.newTab().setText(n.title))
        }

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                current = Network.values()[tab.position]
                refresh()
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
            refresh()
        }

        btnReels.setOnClickListener { reels = !reels; updateButtons(); refresh() }
        btnSplit.setOnClickListener { split = !split; updateButtons(); refresh() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = webViews.getValue(current)
                if (wv.canGoBack()) {
                    wv.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        updateButtons()
        refresh()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(wv: WebView) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            // Quitamos "; wv" para que las redes no traten esto como un WebView embebido.
            userAgentString = userAgentString.replace("; wv", "")
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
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
        }
    }

    private fun urlFor(n: Network): String {
        val q = topic.query
        val tag = topic.tag
        if (reels) {
            return when (n) {
                Network.INSTAGRAM -> "https://www.instagram.com/reels/"
                Network.FACEBOOK -> "https://m.facebook.com/watch/"
                Network.X -> "https://x.com/search?q=" +
                    Uri.encode("${q ?: ""} filter:native_video lang:es") + "&f=live"
            }
        }
        if (q == null || tag == null) return n.home
        return when (n) {
            Network.INSTAGRAM -> "https://www.instagram.com/explore/tags/$tag/"
            Network.FACEBOOK -> "https://m.facebook.com/search/posts/?q=" + Uri.encode(q)
            Network.X -> "https://x.com/search?q=" + Uri.encode("$q lang:es") + "&f=live"
        }
    }

    private fun refresh() {
        Network.values().forEach { n ->
            val wv = webViews.getValue(n)
            val show = split || n == current
            wv.visibility = if (show) View.VISIBLE else View.GONE
            if (show) {
                val url = urlFor(n)
                if (loadedUrl[n] != url) {
                    loadedUrl[n] = url
                    wv.loadUrl(url)
                }
            }
        }
    }

    private fun updateButtons() {
        btnReels.text = if (reels) "Reels: SÍ" else "Reels: NO"
        btnSplit.text = if (split) "Ver las 3: SÍ" else "Ver las 3: NO"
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
