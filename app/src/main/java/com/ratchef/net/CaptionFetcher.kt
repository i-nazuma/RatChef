package com.ratchef.net

import android.text.Html
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the caption of a public Instagram post/reel without an account or API.
 *
 * Instagram has no public API for this, so it works the way a browser does. Signed out, it loads the
 * public embed page and falls back to the page's og:description tag. Signed in (your own login, see
 * InstagramSession), it first asks for the post's data like instagram.com does. If Instagram changes
 * its pages, this returns null and the app asks you to paste the caption instead.
 */
object CaptionFetcher {

    private val INSTAGRAM = Regex(
        """https?://(?:www\.|m\.)?instagram\.com/(?:[\w.]+/)?(reels?|p|tv)/([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val ANY_URL = Regex("""https?://\S+""")

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/128.0.0.0 Safari/537.36"

    private val YOUTUBE = Regex(
        """https?://(?:www\.|m\.)?(?:youtube\.com/(?:shorts/|watch\?(?:[^ ]*&)?v=|live/)|youtu\.be/)([A-Za-z0-9_-]{11})""",
        RegexOption.IGNORE_CASE,
    )

    /** YouTube video id (Shorts, watch or youtu.be links), or null. */
    fun youtubeId(text: String): String? = YOUTUBE.find(text)?.groupValues?.get(1)

    fun youtubeUrl(id: String) = "https://www.youtube.com/watch?v=$id"

    /**
     * The video's description (where creators often put the recipe). Blocking; call from Dispatchers.IO.
     * The SOCS cookie is YouTube's own "consent answered" cookie; without it EU requests get a consent page.
     */
    fun youtubeDescription(id: String): String? {
        val html = runCatching {
            get(youtubeUrl(id), extra = mapOf("Cookie" to "SOCS=CAI"))
        }.getOrNull() ?: return null
        Regex(""""shortDescription"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(html)?.let { m ->
            val text = runCatching { JSONObject("{\"t\":\"${m.groupValues[1]}\"}").getString("t") }.getOrNull()
            if (!text.isNullOrBlank()) return text
        }
        return fromOgDescription(html)
    }

    /** Shortcode of an Instagram post/reel link, or null. */
    fun instagramCode(text: String): String? = INSTAGRAM.find(text)?.groupValues?.get(2)

    fun instagramEmbedUrl(code: String) = "https://www.instagram.com/p/$code/embed/captioned/"

    /** Plain page download for recipe websites. Blocking; call from Dispatchers.IO. */
    fun fetchHtml(url: String): String = get(url)

    /**
     * Run inside the rendered embed page: the caption from the page's data (contextJSON →
     * gql_data.shortcode_media), else from the classic caption markup. Empty string = not there (yet).
     */
    val EMBED_JS = """(function(){
      function clean(t){return (t||'').replace(/[\u2063\u2800]/g,'').trim();}
      function fromMedia(sm){var e=sm&&sm.edge_media_to_caption&&sm.edge_media_to_caption.edges;
        if(e&&e.length&&e[0].node&&e[0].node.text) return e[0].node.text;
        if(sm&&sm.caption) return typeof sm.caption==='string'?sm.caption:sm.caption.text; return '';}
      var ss=document.querySelectorAll('script');
      for(var i=0;i<ss.length;i++){var s=ss[i].textContent||''; if(s.indexOf('contextJSON')<0&&s.indexOf('edge_media_to_caption')<0) continue;
        try{var m=s.match(/"contextJSON"\s*:\s*("(?:[^"\\]|\\.)*")/);
          if(m){var ctx=JSON.parse(JSON.parse(m[1])); var t=fromMedia(ctx.gql_data&&ctx.gql_data.shortcode_media)||fromMedia(ctx.media||ctx);
            if(t) return clean(t);}}catch(e){}
        try{var m2=s.match(/edge_media_to_caption\\?"\s*:\s*\{\\?"edges\\?"\s*:\s*\[\{\\?"node\\?"\s*:\s*\{\\?"text\\?"\s*:\s*\\?"((?:[^"\\]|\\.)*?)\\?"\s*[,}]/);
          if(m2){var raw=m2[1]; try{raw=JSON.parse('"'+raw+'"');}catch(e){} try{raw=JSON.parse('"'+raw+'"');}catch(e){} if(raw) return clean(raw);}}catch(e){}
      }
      var c=document.querySelector('.Caption');
      if(c){var t=c.innerText; var u=c.querySelector('.CaptionUsername'); if(u) t=t.replace(u.innerText,'');
        var cc=c.querySelector('.CaptionComments'); if(cc) t=t.replace(cc.innerText,''); t=clean(t); if(t.length>10) return t;}
      return '';
    })()"""

    /** One comment under a post. */
    data class IgComment(val user: String, val text: String, val time: Long, val pinned: Boolean)

    /** What the embed page gave: caption, the creator's username and the comments it could see. */
    data class IgPost(val caption: String?, val owner: String?, val comments: List<IgComment>) {
        /** Comments the creator wrote under their own post: pinned first, then oldest first. */
        fun creatorComments(): List<String> {
            val o = owner?.lowercase() ?: return emptyList()
            return comments.filter { it.user.lowercase() == o }
                .sortedWith(compareByDescending<IgComment> { it.pinned }.thenBy { it.time })
                .map { it.text }
                .distinct()
        }
    }

    /**
     * Run inside the rendered embed page: caption and owner as in [EMBED_JS], plus comments. Comments
     * come from the page's own data, and, while you are signed in, from the comment list instagram.com
     * itself loads (same page, your login cookie). Returns JSON {c, o, k:[{u,t,ts,p}]}, or "" while
     * the page is still loading. The comment request gets ~6 s; without login it just fails.
     */
    fun embedPostJs(code: String): String = """(function(){
      var W=window, ID='${mediaId(code) ?: ""}';
      if(!W.__rc){ W.__rc={n:0,api:null};
        if(ID){ try{ fetch('/api/v1/media/'+ID+'/comments/?can_support_threading=true&permalink_enabled=false',
            {credentials:'include',headers:{'X-IG-App-ID':'$IG_WEB_APP_ID','X-Requested-With':'XMLHttpRequest','Accept':'application/json'}})
          .then(function(r){return r.ok?r.json():{};}).then(function(j){W.__rc.api=j||{};}).catch(function(){W.__rc.api={};});
        }catch(e){W.__rc.api={};} } else W.__rc.api={};
      }
      W.__rc.n++;
      var cap=${EMBED_JS.trim()};
      var owner='', ks=[], seen={};
      function add(u,t,ts,p){ if(!u||!t) return; var k=u+'|'+t; if(seen[k]) return; seen[k]=1; ks.push({u:u,t:t,ts:ts||0,p:!!p}); }
      var ss=document.querySelectorAll('script');
      for(var i=0;i<ss.length;i++){var s=ss[i].textContent||''; if(s.indexOf('contextJSON')<0) continue;
        try{var m=s.match(/"contextJSON"\s*:\s*("(?:[^"\\]|\\.)*")/); if(!m) continue; var ctx=JSON.parse(JSON.parse(m[1]));
          var sm=ctx.gql_data&&ctx.gql_data.shortcode_media; if(sm&&sm.owner&&sm.owner.username) owner=sm.owner.username;
          (function walk(o,d){ if(!o||typeof o!=='object'||d>9) return;
            if(typeof o.text==='string'&&o.owner&&o.owner.username&&o!==sm) add(o.owner.username,o.text,o.created_at,o.is_pinned||o.pinned);
            for(var k in o) if(o.hasOwnProperty(k)) walk(o[k],d+1); })(ctx,0);
        }catch(e){}
      }
      if(!owner){ var ue=document.querySelector('.CaptionUsername, .UsernameText, .Username'); if(ue) owner=(ue.innerText||'').trim(); }
      var api=W.__rc.api;
      if(api&&api.comments){ for(var j=0;j<api.comments.length;j++){ var c=api.comments[j];
        add(c.user&&c.user.username, c.text, c.created_at, c.is_pinned||c.pinned||(api.pinned_comment_id&&String(c.pk)===String(api.pinned_comment_id))); }
        if(!owner&&api.caption&&api.caption.user) owner=api.caption.user.username; }
      if(api===null && W.__rc.n<9) return '';
      if(!cap && !ks.length) return '';
      return JSON.stringify({c:cap,o:owner,k:ks});
    })()"""

    /** Reads what [embedPostJs] returned. */
    fun parsePost(json: String): IgPost? = runCatching {
        val o = JSONObject(json)
        val list = o.optJSONArray("k")
        val comments = (0 until (list?.length() ?: 0)).mapNotNull { i ->
            val c = list!!.optJSONObject(i) ?: return@mapNotNull null
            IgComment(c.optString("u"), c.optString("t"), c.optLong("ts"), c.optBoolean("p"))
        }
        IgPost(o.optString("c").takeIf { it.isNotBlank() }, o.optString("o").takeIf { it.isNotBlank() }, comments)
    }.getOrNull()

    /** Run inside the full post page (with your login): caption from the page's description tags. */
    val PAGE_JS = """(function(){
      var m=document.querySelector('meta[property="og:description"]')||document.querySelector('meta[name="description"]');
      var t=m?m.getAttribute('content'):''; if(t&&t.length>20) return t;
      var h=document.querySelector('article h1, main h1'); return h&&h.innerText.length>20?h.innerText:'';
    })()"""

    /** Rendered page as HTML, once it looks like it holds a recipe. */
    const val HTML_WHEN_RECIPE_JS = """(function(){var h=document.documentElement.outerHTML;
      return (h.indexOf('ld+json')>=0&&/Recipe/.test(h))||/wprm-recipe-ingredient|tasty-recipes-ingredients|mv-create-ingredients/.test(h)?h:'';})()"""

    const val HTML_JS = "document.documentElement.outerHTML"

    /** og:description text "12 likes, 3 comments - user on May 1, 2025: "caption"" -> just the caption. */
    fun captionFromDescription(text: String): String? {
        val quoted = Regex("""^.*?:\s*[“"](.*)[”"]\.?\s*$""", RegexOption.DOT_MATCHES_ALL).find(text)
        return (quoted?.groupValues?.get(1) ?: text).trim().takeIf { it.length > 10 }
    }

    /** Pulls the reel link out of whatever was shared ("Check out this reel https://…?igsh=…"). */
    fun extractUrl(text: String): String? {
        INSTAGRAM.find(text)?.let { m ->
            val type = m.groupValues[1].lowercase().let { if (it == "reels") "reel" else it }
            return "https://www.instagram.com/$type/${m.groupValues[2]}/"
        }
        return ANY_URL.find(text)?.value?.trimEnd('.', ',', ')', '"')
    }

    /** True when the shared text is (almost) only a link, i.e. there is no caption to parse. */
    fun isJustALink(text: String): Boolean {
        val url = ANY_URL.find(text)?.value ?: return false
        return text.replace(url, "").trim().length < 40
    }

    /**
     * Blocking; call from Dispatchers.IO. Returns null if no caption could be found.
     * [cookies] is your own Instagram login (see InstagramSession); null = not signed in.
     */
    fun fetch(url: String, cookies: String? = null, csrf: String? = null): String? {
        val ig = INSTAGRAM.find(url)
        if (ig != null) {
            val code = ig.groupValues[2]
            // Signed in: ask for the post's data the same way instagram.com does in your browser.
            if (cookies != null) {
                runCatching { fromMediaInfo(code, cookies, csrf) }.getOrNull()?.let { return it }
            }
            val embed = runCatching { get("https://www.instagram.com/p/$code/embed/captioned/", cookies) }.getOrNull()
            embed?.let { html -> fromEmbed(html) ?: fromJson(html) }?.let { return it }
        }
        val page = runCatching { get(url, cookies) }.getOrNull() ?: return null
        return fromJson(page) ?: fromOgDescription(page)
    }

    /** Instagram's public web app id, sent by instagram.com itself with every request. */
    private const val IG_WEB_APP_ID = "936619743392459"
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    /** Shortcode ("C9xYz…") -> numeric media id. */
    internal fun mediaId(shortcode: String): String? {
        var id = java.math.BigInteger.ZERO
        val sixtyFour = java.math.BigInteger.valueOf(64)
        for (c in shortcode.take(11)) {
            val idx = ALPHABET.indexOf(c)
            if (idx < 0) return null
            id = id.multiply(sixtyFour).add(java.math.BigInteger.valueOf(idx.toLong()))
        }
        return id.toString()
    }

    private fun fromMediaInfo(code: String, cookies: String, csrf: String?): String? {
        val id = mediaId(code) ?: return null
        val json = get(
            "https://www.instagram.com/api/v1/media/$id/info/",
            cookies,
            extra = buildMap {
                put("X-IG-App-ID", IG_WEB_APP_ID)
                put("X-Requested-With", "XMLHttpRequest")
                put("Referer", "https://www.instagram.com/")
                put("Accept", "application/json")
                if (csrf != null) put("X-CSRFToken", csrf)
            },
        )
        val item = JSONObject(json).optJSONArray("items")?.optJSONObject(0) ?: return null
        val text = item.optJSONObject("caption")?.optString("text")
        return text?.trim()?.takeIf { it.length > 10 }
    }

    private fun get(url: String, cookies: String? = null, extra: Map<String, String> = emptyMap()): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml")
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9,de;q=0.8")
            if (cookies != null) conn.setRequestProperty("Cookie", cookies)
            extra.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            return conn.inputStream.use { stream ->
                val bytes = stream.readBytes()
                String(bytes.copyOf(minOf(bytes.size, 4_000_000)), Charsets.UTF_8)
            }
        } finally {
            conn.disconnect()
        }
    }

    /** <div class="Caption"><a class="CaptionUsername">user</a><br/>caption text…<div class="CaptionComments"> */
    private fun fromEmbed(html: String): String? {
        val m = Regex("""class="Caption"[^>]*>(.*?)<div class="CaptionComments"""", RegexOption.DOT_MATCHES_ALL)
            .find(html)
            ?: Regex("""class="Caption"[^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL).find(html)
            ?: return null
        val inner = m.groupValues[1]
            .replace(Regex("""<a[^>]*class="CaptionUsername"[^>]*>.*?</a>""", RegexOption.DOT_MATCHES_ALL), "")
        return htmlToText(inner).takeIf { it.length > 10 }
    }

    /** Caption embedded as JSON: "edge_media_to_caption":{"edges":[{"node":{"text":"…"}}]} */
    private fun fromJson(html: String): String? {
        val patterns = listOf(
            Regex(""""edge_media_to_caption"\s*:\s*\{\s*"edges"\s*:\s*\[\s*\{\s*"node"\s*:\s*\{\s*"text"\s*:\s*"((?:[^"\\]|\\.)*)""""),
            Regex(""""caption"\s*:\s*\{[^{}]*?"text"\s*:\s*"((?:[^"\\]|\\.)*)""""),
        )
        for (p in patterns) {
            val raw = p.find(html)?.groupValues?.get(1) ?: continue
            val text = runCatching { JSONObject("{\"t\":\"$raw\"}").getString("t") }.getOrNull()
            if (!text.isNullOrBlank() && text.length > 10) return text
        }
        return null
    }

    /** og:description looks like: 1,234 likes, 56 comments - user on May 1, 2025: "caption…". */
    private fun fromOgDescription(html: String): String? {
        val m = Regex("""<meta[^>]+property="og:description"[^>]+content="([^"]*)"""").find(html)
            ?: Regex("""<meta[^>]+content="([^"]*)"[^>]+property="og:description"""").find(html)
            ?: return null
        val text = htmlToText(m.groupValues[1].replace("\n", "<br>"))
        val quoted = Regex("""^.*?:\s*[“"](.*)[”"]\.?\s*$""", RegexOption.DOT_MATCHES_ALL).find(text)
        return (quoted?.groupValues?.get(1) ?: text).trim().takeIf { it.length > 10 }
    }

    private fun htmlToText(html: String): String =
        Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString()
            .replace(' ', ' ')
            .trim()
}
