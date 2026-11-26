package com.featherx.browser

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 읽기 모드 — Mozilla Readability(Apache-2.0)로 본문만 뽑아 깃털 내부 화면(feather.internal/reader)에 보여 줌
 * 광고·스크립트 없이 글만 → 빠르고 가벼움. 듣기는 안드로이드 TTS
 */
object Reader {
    private var lib: String? = null

    private fun script(a: MainActivity): String {
        val l = lib ?: a.assets.open("reader/Readability.js").use { String(it.readBytes(), Charsets.UTF_8) }.also { lib = it }
        return "(function(){try{\n" + l + "\n;var d=document.cloneNode(true);var r=new Readability(d,{charThreshold:300}).parse();" +
            "if(!r||!r.content)return '';return JSON.stringify({title:r.title||document.title||'',byline:r.byline||'',site:r.siteName||location.hostname," +
            "html:r.content,text:r.textContent||'',lang:r.lang||document.documentElement.lang||''});}catch(e){return ''}})()"
    }

    fun open(a: MainActivity, t: Tab, speak: Boolean = false) {
        if (Urls.internalPage(t.url) == "reader") {
            if (speak) t.reader?.let { a.speaker.speak(it.optString("text"), it.optString("lang")) }
            return
        }
        val v = t.view ?: return
        if (!Urls.isHttp(t.url)) return
        val from = t.url
        v.evaluateJavascript(script(a)) { res ->
            val s = try { JSONArray("[$res]").optString(0, "") } catch (_: Exception) { "" }
            val o = try { if (s.isEmpty()) null else JSONObject(s) } catch (_: Exception) { null }
            if (o == null || o.optString("text").length < 200) {
                a.toast("이 페이지는 읽기 모드로 바꿀 수 없음")
                return@evaluateJavascript
            }
            o.put("url", from)
            o.put("speak", speak)
            t.reader = o
            a.go(t, "${Urls.INTERNAL}/reader")
        }
    }

    /** 본문 뽑기 (읽기 화면이면 이미 뽑아 둔 글) — 요약 등에 씀 */
    fun extract(a: MainActivity, t: Tab, done: (JSONObject?) -> Unit) {
        if (Urls.internalPage(t.url) == "reader") return done(t.reader)
        val v = t.view ?: return done(null)
        if (!Urls.isHttp(t.url)) return done(null)
        v.evaluateJavascript(script(a)) { res ->
            val s = try { JSONArray("[$res]").optString(0, "") } catch (_: Exception) { "" }
            done(try { if (s.isEmpty()) null else JSONObject(s) } catch (_: Exception) { null })
        }
    }

    /** 읽기 화면에 보낼 글 */
    fun json(t: Tab): JSONObject {
        val r = t.reader ?: return JSONObject().put("t", "reader").put("empty", true)
        return JSONObject().put("t", "reader").put("title", r.optString("title")).put("byline", r.optString("byline"))
            .put("site", r.optString("site")).put("html", r.optString("html")).put("url", r.optString("url")).put("speak", r.optBoolean("speak"))
            .put("minutes", maxOf(1, r.optString("text").length / 500))
    }
}

/** 글 읽어 주기 (안드로이드 TTS) — 처음 쓸 때 켬, 앱을 닫으면 끔 */
class Speaker(private val a: MainActivity) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: Pair<String, String>? = null
    var speaking = false
        private set

    fun speak(text: String, lang: String) {
        if (text.isBlank()) return
        val e = tts
        if (e == null) {
            pending = text to lang
            tts = TextToSpeech(a.applicationContext) { st ->
                ready = st == TextToSpeech.SUCCESS
                a.ui.post {
                    if (!ready) a.toast("이 폰에서 읽어 주기를 쓸 수 없음 (설정 › 텍스트 음성 변환)")
                    pending?.let { (t, l) -> pending = null; if (ready) speak(t, l) }
                }
            }
            return
        }
        if (!ready) { pending = text to lang; return }
        e.stop()
        val loc = if (lang.isNotBlank()) Locale.forLanguageTag(lang) else Locale.KOREAN
        if (e.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE) e.language = loc else e.language = Locale.KOREAN
        e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { if (id == "last") a.ui.post { state(false) } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { a.ui.post { state(false) } }
        })
        val max = minOf(3500, TextToSpeech.getMaxSpeechInputLength())
        val parts = chunks(text, max)
        parts.forEachIndexed { i, p -> e.speak(p, TextToSpeech.QUEUE_ADD, null, if (i == parts.size - 1) "last" else "p$i") }
        state(true)
    }

    fun stop() {
        tts?.stop()
        state(false)
    }

    /** 화면을 떠나도 계속 읽음 (알림 없이 오래 두면 안드로이드가 멈출 수 있음) */
    fun pauseIfHidden() {}

    fun shutdown() {
        tts?.shutdown()
        tts = null
    }

    private fun state(on: Boolean) {
        speaking = on
        a.sendToPages("reader", JSONObject().put("t", "reader.state").put("speaking", on))
    }

    companion object {
        /** 문장 끝에서 끊어 TTS 한 번에 넣을 수 있는 길이로 */
        fun chunks(text: String, max: Int): List<String> {
            val out = ArrayList<String>()
            val sb = StringBuilder()
            for (sentence in text.replace(Regex("\\s+"), " ").split(Regex("(?<=[.!?。…])\\s|(?<=다\\.)\\s"))) {
                if (sb.length + sentence.length + 1 > max && sb.isNotEmpty()) { out.add(sb.toString()); sb.setLength(0) }
                if (sentence.length > max) { sentence.chunked(max).forEach { out.add(it) }; continue }
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(sentence)
            }
            if (sb.isNotBlank()) out.add(sb.toString())
            return out
        }
    }
}
