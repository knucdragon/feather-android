package com.featherx.browser

import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/** 주소창 도우미 — 빠른 검색 엔진 칩, 검색어 추천(검색 엔진 제안), 미리 연결 */
object Suggest {
    private val warmed = LinkedHashMap<String, Long>()
    @Volatile private var seq = 0

    /** 주소창을 누르는 순간 검색 엔진에 미리 연결 */
    fun warm(a: MainActivity) = preconnect(a, a.prefs.engine.searchUrl("x"))

    /** 갈 곳에 미리 연결 (지원하면 웹 엔진이 직접, 아니면 DNS만) — 같은 곳은 1분에 한 번 */
    fun preconnect(a: MainActivity, url: String) {
        val host = Urls.hostOf(url) ?: return
        val now = System.currentTimeMillis()
        if ((warmed[host] ?: 0) > now - 60_000) return
        warmed[host] = now
        if (warmed.size > 40) warmed.remove(warmed.keys.first())
        val origin = (if (url.startsWith("http://")) "http://" else "https://") + host
        if (Wk.preconnect(origin, a.active?.secret == true)) return
        a.bg.execute { try { InetAddress.getByName(host) } catch (_: Exception) {} }
    }

    private val fetched = LinkedHashMap<String, Long>()
    private var later: Runnable? = null

    /** 곧 열 주소를 미리 받아 둠 (방문한 적 있는 https 주소만, 같은 주소는 1분에 한 번) — 설정 '미리 불러오기' */
    fun prefetch(a: MainActivity, url: String) {
        if (!a.prefs.prefetch || a.saverOn || a.active?.secret == true || !url.startsWith("https://")) return
        val now = System.currentTimeMillis()
        if ((fetched[url] ?: 0) > now - 60_000) return
        fetched[url] = now
        if (fetched.size > 20) fetched.remove(fetched.keys.first())
        if (!Wk.prefetch(url, false)) preconnect(a, url)
    }

    /**
     * 주소창에서 손을 멈추면(0.4초) 맨 위 방문 기록 주소를 미리 받음
     * 자주 가는 곳(직접 친 적 2번↑ 또는 방문 5번↑)이면 이 탭 뒤에서 미리 그려 둠 → 누르는 순간 바뀜
     */
    fun prefetchLater(a: MainActivity, url: String, typed: String, strong: Boolean = false) {
        later?.let { a.ui.removeCallbacks(it) }
        later = Runnable {
            if (!a.urlBar.hasFocus() || a.urlBar.text.toString().trim() != typed) return@Runnable
            if (strong && prerender(a, url)) return@Runnable
            prefetch(a, url)
        }.also { a.ui.postDelayed(it, 400) }
    }

    private var pre: Pair<String, android.os.CancellationSignal>? = null

    private fun prerender(a: MainActivity, url: String): Boolean {
        val t = a.active ?: return false
        val v = t.view ?: return false
        if (!a.prefs.prefetch || a.saverOn || t.secret || !url.startsWith("https://")) return false
        if (pre?.first == url) return true
        cancelPrerender()
        val c = Wk.prerender(v, url) ?: return false
        pre = url to c
        // 주소창을 닫고도 그 주소로 가지 않으면 그려 둔 것을 버림 (메모리)
        return true
    }

    /** 미리 그린 것 버리기 — 같은 주소를 열었으면 이미 화면이 된 뒤라 영향 없음 */
    fun cancelPrerender() {
        pre?.second?.let { try { it.cancel() } catch (_: Exception) {} }
        pre = null
    }

    /** 주소창을 닫은 뒤 다른 곳으로 갔거나 아무 데도 안 갔으면 버림 */
    fun dropPrerenderLater(a: MainActivity) {
        val p = pre ?: return
        a.ui.postDelayed({ if (pre === p && a.active?.url != p.first) cancelPrerender() }, 5_000)
    }

    /** 첫 줄 아래에 검색 엔진 칩 (네이버·구글·유튜브·나무위키 … + 사용자가 더한 엔진) */
    fun engineChips(a: MainActivity, text: String) {
        val row = LinearLayout(a)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(a.dp(12), a.dp(2), a.dp(12), a.dp(6))
        val all = Engines.QUICK + Engines.custom(a.prefs).map { it.name to it.template }
        for ((name, tpl) in all) {
            val c = TextView(a)
            c.text = name
            c.textSize = 13.5f
            c.typeface = a.fontSemi
            c.setTextColor(a.getColor(R.color.text2))
            c.background = a.getDrawable(R.drawable.omni_bg)
            c.setPadding(a.dp(14), a.dp(7), a.dp(14), a.dp(7))
            c.setOnClickListener { a.submitUrl(text, template = tpl) }
            row.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = a.dp(6) })
        }
        val sc = HorizontalScrollView(a)
        sc.isHorizontalScrollBarEnabled = false
        sc.addView(row)
        sc.tag = "chips"
        a.suggestList.addView(sc, minOf(1, a.suggestList.childCount))
    }

    /** 검색 엔진의 검색어 추천 (150ms 기다렸다가, 마지막 입력만) */
    fun remote(a: MainActivity, text: String) {
        val my = ++seq
        val engine = a.prefs.engine
        val url = when (engine) {
            Engine.GOOGLE -> "https://suggestqueries.google.com/complete/search?client=firefox&hl=ko&q="
            Engine.DAUM -> "https://suggest.search.daum.net/sushi/opensearch/pc?q="
            Engine.BING -> "https://api.bing.com/osjson.aspx?query="
            else -> "https://ac.search.naver.com/nx/ac?con=1&frm=nv&ans=2&r_format=json&r_enc=UTF-8&r_unicode=0&t_koreng=1&run=2&rev=4&q_enc=UTF-8&st=100&q="
        } + Urls.encode(text)
        a.ui.postDelayed({
            if (my != seq) return@postDelayed
            a.net.execute {
                val list = try { fetch(url) } catch (_: Exception) { emptyList() }
                a.ui.post {
                    if (my != seq || a.suggestBox.visibility != View.VISIBLE) return@post
                    var at = a.suggestList.childCount.coerceAtMost(2)
                    for (s in list.filter { !it.equals(text, true) }.take(4)) {
                        a.addSuggest("🔎", s, "", engine.searchUrl(s), at++)
                    }
                }
            }
        }, 150)
    }

    private fun fetch(url: String): List<String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 3000
        c.readTimeout = 3000
        try {
            if (c.responseCode != 200) return emptyList()
            return parse(c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    /** OpenSearch 형식(["검색어",["추천"…]])과 네이버 형식({"items":[[["추천"]…]]}) */
    fun parse(body: String): List<String> {
        val t = body.trim()
        val out = ArrayList<String>()
        if (t.startsWith("[")) {
            val a = JSONArray(t).optJSONArray(1) ?: return out
            for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) }
        } else if (t.startsWith("{")) {
            val items = JSONObject(t).optJSONArray("items")?.optJSONArray(0) ?: return out
            for (i in 0 until items.length()) {
                val e = items.opt(i)
                val s = if (e is JSONArray) e.optString(0) else e?.toString() ?: ""
                if (s.isNotBlank()) out.add(s)
            }
        }
        return out.take(8)
    }
}
