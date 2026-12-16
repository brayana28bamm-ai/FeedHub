package com.alonso.feedhub

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import org.json.JSONArray

data class Post(
    val id: String,
    val network: Network,
    val author: String,
    val text: String,
    val image: String?,
    val video: Boolean,
    val link: String
)

class PostAdapter(private val onClick: (Post) -> Unit) :
    ListAdapter<Post, PostAdapter.VH>(object : DiffUtil.ItemCallback<Post>() {
        override fun areItemsTheSame(a: Post, b: Post) = a.id == b.id
        override fun areContentsTheSame(a: Post, b: Post) = a == b
    }) {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val badge: TextView = v.findViewById(R.id.badge)
        val author: TextView = v.findViewById(R.id.author)
        val image: ImageView = v.findViewById(R.id.image)
        val text: TextView = v.findViewById(R.id.text)
        val videoTag: TextView = v.findViewById(R.id.videoTag)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_post, parent, false))

    override fun onBindViewHolder(h: VH, position: Int) {
        val p = getItem(position)
        h.badge.text = p.network.badge
        h.author.text = p.author
        h.text.text = p.text
        h.text.visibility = if (p.text.isBlank()) View.GONE else View.VISIBLE
        h.videoTag.visibility = if (p.video) View.VISIBLE else View.GONE
        if (p.image != null) {
            h.image.visibility = View.VISIBLE
            h.image.load(p.image) { crossfade(true) }
        } else {
            h.image.dispose()
            h.image.setImageDrawable(null)
            h.image.visibility = View.GONE
        }
        h.itemView.setOnClickListener { onClick(p) }
    }
}

object FeedJs {

    /**
     * Se inyecta en cada página. Cada 2,5 s lee las publicaciones visibles
     * (article / role=article) y las envía a la app. Si window.__fhScroll es true,
     * además baja la página sola para cargar más.
     * Si una red cambia su HTML, el lugar para ajustar es la función read().
     */
    val COLLECTOR = """
(function(){
  if (window.__fh) return;
  window.__fh = true;
  window.__fhScroll = false;
  var host = location.hostname;
  var NET = host.indexOf('instagram') >= 0 ? 'INSTAGRAM' : (host.indexOf('facebook') >= 0 ? 'FACEBOOK' : 'X');
  var seen = {}, tries = {};
  function abs(u){ try { return new URL(u, location.href).href; } catch(e){ return ''; } }
  function first(a, sel){ return a.querySelector(sel); }
  function best(a){
    var imgs = a.querySelectorAll('img'), b = null, area = 0;
    for (var i = 0; i < imgs.length; i++) {
      var m = imgs[i], w = m.naturalWidth || m.width || 0, h = m.naturalHeight || m.height || 0;
      if (w < 150 || h < 100 || !m.src || m.src.indexOf('data:') === 0) continue;
      if (w * h > area) { area = w * h; b = m; }
    }
    return b;
  }
  function longest(a, sel){
    var els = a.querySelectorAll(sel), t = '';
    for (var i = 0; i < els.length; i++) {
      var s = (els[i].innerText || '').trim();
      if (s.length > t.length) t = s;
    }
    return t;
  }
  function read(a){
    var author = '', text = '', link = '', image = '', video = false, b;
    if (NET === 'X') {
      var un = first(a, '[data-testid="User-Name"]'); if (un) author = un.innerText.split('\n')[0];
      var tt = first(a, '[data-testid="tweetText"]'); if (tt) text = tt.innerText;
      var tm = first(a, 'a[href*="/status/"] time');
      if (tm && tm.parentElement) link = abs(tm.parentElement.getAttribute('href'));
      var ph = first(a, '[data-testid="tweetPhoto"] img'); if (ph) image = ph.src;
      var v = first(a, 'video'); if (v) { video = true; if (!image && v.poster) image = v.poster; }
    } else if (NET === 'INSTAGRAM') {
      var h = first(a, 'header a');
      if (h) author = (h.innerText || h.getAttribute('href') || '').replace(/\//g, '').trim();
      var l = first(a, 'a[href*="/p/"], a[href*="/reel/"]'); if (l) link = abs(l.getAttribute('href'));
      b = best(a); if (b) image = b.src;
      text = longest(a, 'h1, span[dir="auto"]');
      if (!text && b) text = b.alt || '';
      video = !!first(a, 'video') || link.indexOf('/reel/') >= 0;
    } else {
      var hd = first(a, 'h2, h3, strong'); if (hd) author = hd.innerText.split('\n')[0];
      text = longest(a, 'div[dir="auto"]');
      var fl = first(a, 'a[href*="/posts/"], a[href*="story_fbid"], a[href*="/videos/"], a[href*="/reel/"], a[href*="permalink"]');
      if (fl) link = abs(fl.getAttribute('href'));
      b = best(a); if (b) image = b.src;
      video = !!first(a, 'video');
    }
    if (!text && !image) return null;
    var id = NET + ':' + (link || (author + '|' + text.slice(0, 80) + '|' + image.slice(-40)));
    return { id: id, author: author, text: text.slice(0, 600), image: image, video: video, link: link || location.href };
  }
  function tick(){
    var sel = NET === 'FACEBOOK' ? '[role="article"]' : 'article';
    var arts = document.querySelectorAll(sel), out = [];
    for (var i = 0; i < arts.length; i++) {
      var a = arts[i];
      if (a.parentElement && a.parentElement.closest(sel)) continue;
      var p = read(a);
      if (!p || seen[p.id]) continue;
      if (!p.image && NET !== 'X') {
        tries[p.id] = (tries[p.id] || 0) + 1;
        if (tries[p.id] < 3) continue;
      }
      seen[p.id] = 1;
      out.push(p);
    }
    if (out.length) { try { FeedBridge.posts(JSON.stringify(out)); } catch(e) {} }
    if (window.__fhScroll) window.scrollBy(0, Math.round(window.innerHeight * 0.8));
  }
  setInterval(tick, 2500);
})();
"""

    /** Oculta, en la pestaña Redes, las publicaciones que no contienen ninguna palabra clave. */
    fun filterScript(keywords: List<String>): String {
        val arr = JSONArray(keywords).toString()
        return """
(function(){
  window.__kw = $arr;
  function norm(s){ return (s || '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, ''); }
  window.__apply = function(){
    var list = document.querySelectorAll('article, [role="article"]');
    for (var i = 0; i < list.length; i++) {
      var a = list[i];
      if (!window.__kw.length) { a.style.display = ''; continue; }
      var alts = Array.prototype.map.call(a.querySelectorAll('img[alt]'), function(m){ return m.alt; }).join(' ');
      var t = norm(a.textContent + ' ' + alts);
      var ok = window.__kw.some(function(k){ return t.indexOf(k) >= 0; });
      a.style.display = ok ? '' : 'none';
    }
  };
  if (!window.__obs) {
    window.__obs = new MutationObserver(function(){
      clearTimeout(window.__t);
      window.__t = setTimeout(window.__apply, 300);
    });
    window.__obs.observe(document.body, { childList: true, subtree: true });
  }
  window.__apply();
})();
"""
    }
}
