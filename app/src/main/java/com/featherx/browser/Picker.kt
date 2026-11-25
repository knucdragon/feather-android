package com.featherx.browser

/** 요소 숨기기 — 페이지에서 가릴 부분을 눌러 고르면 그 사이트에서 계속 숨김 (사이트 설정에서 되살림) */
object Picker {
    private var js: String? = null

    fun start(a: MainActivity, t: Tab) {
        val v = t.view ?: return
        val host = Urls.hostOf(t.url) ?: return
        val code = js ?: a.assets.open("picker/picker.js").use { String(it.readBytes(), Charsets.UTF_8) }.also { js = it }
        v.evaluateJavascript(code, null)
        poll(a, t, Urls.site(host), 0)
    }

    /** 고른 결과를 0.4초마다 확인 (2분까지) */
    private fun poll(a: MainActivity, t: Tab, site: String, n: Int) {
        if (n > 300) return
        a.ui.postDelayed({
            val v = t.view ?: return@postDelayed
            v.evaluateJavascript("(function(){var p=window.__fbPick||'';window.__fbPick='';return p;})()") { r ->
                val s = try { org.json.JSONArray("[$r]").optString(0, "") } catch (_: Exception) { "" }
                when {
                    s.isEmpty() || s == "null" -> poll(a, t, site, n + 1)
                    s == "-" -> {}
                    s.length in 1..300 && !s.contains('{') && !s.contains('}') -> {
                        val list = a.hidden.getOrPut(site) { ArrayList() }
                        if (s !in list) list.add(s)
                        a.saveHidden()
                        a.toast("숨김 — 사이트 설정에서 되살릴 수 있음")
                    }
                }
            }
        }, 400)
    }
}
