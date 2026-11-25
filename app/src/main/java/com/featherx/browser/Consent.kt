package com.featherx.browser

import android.content.res.AssetManager
import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import org.json.JSONObject
import java.lang.ref.SoftReference

/**
 * 쿠키 동의창 자동 거절 — DuckDuckGo autoconsent(MPL-2.0, assets/consent)
 * 페이지마다 작은 감지기만 돌고, 동의창이 보이거나 그 사이트 전용 규칙이 있을 때만 본체와 규칙을 넣음
 * (모든 페이지에 200KB 본체·280KB 규칙을 넣지 않아 빠르고 메모리를 덜 씀)
 * 가능하면 페이지와 따로 떨어진 실행 공간에서 돌려 페이지가 건드리지 못하게 함
 */
object Consent {
    const val NAME = "fbAc"

    private class Spec(val pattern: String, val json: String) {
        val re: Regex? by lazy { try { Regex(pattern) } catch (_: Exception) { null } }
    }

    private var assets: AssetManager? = null
    private val byKey = HashMap<String, ArrayList<Spec>>()
    private val anyHost = ArrayList<Spec>()
    @Volatile private var specLoaded = false
    private var bundle: SoftReference<String>? = null
    private var generic: SoftReference<String>? = null
    private var strings: SoftReference<String>? = null
    private var grules: SoftReference<String>? = null
    /** 본체 읽기는 규칙 해석과 다른 잠금 (UI가 규칙 해석을 기다리지 않게) */
    private val bundleLock = Any()

    fun init(a: AssetManager) { assets = a }

    private fun text(name: String): String = assets?.open("consent/$name")?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""

    val detector: String by lazy { try { text("detect.js") } catch (_: Exception) { "" } }

    /** autoconsent 본체 (200KB) — 뒤 스레드에서 읽음 */
    fun bundleJs(): String = synchronized(bundleLock) { bundle?.get() ?: text("ac.js").also { bundle = SoftReference(it) } }

    private fun cached(ref: SoftReference<String>?, name: String, keep: (SoftReference<String>) -> Unit): String =
        ref?.get() ?: text(name).also { keep(SoftReference(it)) }

    @Synchronized private fun loadSpecs() {
        if (specLoaded) return
        for (line in text("specific.txt").lineSequence()) {
            val f = line.split('\t', limit = 3)
            if (f.size < 3) continue
            val s = Spec(f[1], f[2])
            for (k in f[0].split(',')) if (k == "*") anyHost.add(s) else byKey.getOrPut(k) { ArrayList() }.add(s)
        }
        specLoaded = true
    }

    /** 이 주소에 맞는 사이트 전용 규칙 (JSON 조각들) */
    @Synchronized fun specific(url: String): List<String> {
        loadSpecs()
        val host = Urls.hostOf(url) ?: return emptyList()
        val out = ArrayList<String>()
        val cand = Shield.suffixes(host).flatMap { byKey[it] ?: emptyList() } + anyHost
        for (s in cand) if (s.re?.containsMatchIn(url) == true && s.json !in out) out.add(s.json)
        return out
    }

    /** initResp 메시지 — 설정 + 규칙 (사이트 전용 규칙이 맞으면 문자열 전체, 아니면 일반 규칙 문자열만) */
    @Synchronized fun initResp(url: String, mainWorld: Boolean): String {
        val spec = specific(url)
        val cfg = "{\"enabled\":true,\"autoAction\":\"optOut\",\"disabledCmps\":[],\"enablePrehide\":true,\"enableCosmeticRules\":true," +
            "\"enableGeneratedRules\":true,\"detectRetries\":20,\"isMainWorld\":$mainWorld,\"prehideTimeout\":2000,\"enableHeuristicDetection\":false," +
            "\"enablePopupMutationObserver\":false,\"visualTest\":false,\"performanceLoggingEnabled\":false,\"logs\":{\"lifecycle\":false," +
            "\"rulesteps\":false,\"detectionsteps\":false,\"evals\":false,\"errors\":false,\"messages\":false,\"waits\":false}}"
        val gr = cached(grules, "grules.txt") { grules = it }
        if (spec.isEmpty()) {
            val g = generic?.get() ?: ("{\"v\":1,\"s\":" + text("gstrings.json") + ",\"r\":[" + gr + "]}").also { generic = SoftReference(it) }
            return "{\"type\":\"initResp\",\"config\":$cfg,\"rules\":{\"compact\":$g}}"
        }
        return "{\"type\":\"initResp\",\"config\":$cfg,\"rules\":{\"compact\":{\"v\":1,\"s\":" + cached(strings, "strings.json") { strings = it } + ",\"r\":[" +
            gr + "," + spec.joinToString(",") + "]}}}"
    }

    /** 본체 넣기 — 감지기가 있는 공간(틀·실행 공간)에, 안 되면 주 프레임 페이지 공간에 */
    private fun inject(v: WebView, reply: JavaScriptReplyProxy, iso: Boolean, js: String) {
        if (js.isEmpty()) return
        if (!(iso && Wk.runIn(reply, js))) v.evaluateJavascript(js, null)
    }

    /** 본체는 뒤 스레드에서 읽고(처음 한 번 200KB) 화면 스레드에서는 넣기만 */
    private fun injectLater(a: MainActivity, t: Tab, v: WebView, reply: JavaScriptReplyProxy, iso: Boolean) {
        a.io.execute {
            val js = try { bundleJs() } catch (_: Exception) { "" }
            a.ui.post { if (t.view === v) inject(v, reply, iso, js) }
        }
    }

    /**
     * 감지기·본체가 보낸 메시지 처리 (UI 스레드)
     * 'cmp' = 동의창 보임 · 'dcl 주소' = 문서 준비 (사이트 전용 규칙 확인) · JSON = autoconsent 메시지
     */
    fun onMessage(a: MainActivity, t: Tab, v: WebView, data: String, origin: Uri, main: Boolean, reply: JavaScriptReplyProxy, iso: Boolean) {
        if (!main || !a.prefs.cookieAuto || !t.shieldOn) return
        val host = origin.host ?: return
        if (host in a.prefs.shieldOff) return
        when {
            data == "cmp" -> injectLater(a, t, v, reply, iso)
            data.startsWith("dcl ") -> {
                val url = data.substring(4)
                a.io.execute {
                    val hit = try { specific(url).isNotEmpty() } catch (_: Exception) { false }
                    if (hit) {
                        val js = try { bundleJs() } catch (_: Exception) { "" }
                        a.ui.post { if (t.view === v) inject(v, reply, iso, js) }
                    }
                }
            }
            data.startsWith("{") -> {
                val m = try { JSONObject(data) } catch (_: Exception) { return }
                when (m.optString("type")) {
                    "init" -> {
                        val url = m.optString("url")
                        a.io.execute {
                            val r = try { initResp(url, !iso) } catch (_: Exception) { null } ?: return@execute
                            a.ui.post { if (t.view === v) try { reply.postMessage(r) } catch (_: Exception) {} }
                        }
                    }
                    // 페이지 공간에서만 볼 수 있는 값 확인 (주 프레임)
                    "eval" -> {
                        val id = m.optString("id")
                        val code = m.optString("code")
                        v.evaluateJavascript("(function(){try{return !!($code)}catch(e){return false}})()") { r ->
                            try { reply.postMessage("{\"type\":\"evalResp\",\"id\":" + JSONObject.quote(id) + ",\"result\":" + (r == "true") + "}") } catch (_: Exception) {}
                        }
                    }
                    "optOutResult" -> if (m.optBoolean("result") && !t.consentDone) {
                        a.prefs.addConsent()
                        t.consentDone = true
                    }
                }
            }
        }
    }
}
