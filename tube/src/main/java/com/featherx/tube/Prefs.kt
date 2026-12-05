package com.featherx.tube

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** 영상 한 편 (목록·기록·재생 목록에 같이 씀) */
data class Vid(
    val id: String,
    val title: String,
    val channel: String = "",
    val channelUrl: String = "",
    val thumb: String = "",
    val avatar: String = "",
    val duration: Long = -1,
    val views: Long = -1,
    val date: String = "",
    val live: Boolean = false,
    val short: Boolean = false,
) {
    fun json(): JSONObject = JSONObject()
        .put("id", id).put("t", title).put("c", channel).put("cu", channelUrl)
        .put("th", thumb).put("a", avatar).put("d", duration).put("v", views).put("dt", date).put("l", live)

    companion object {
        fun of(o: JSONObject): Vid? {
            val id = o.optString("id")
            if (id.length != 11) return null
            return Vid(
                id, o.optString("t"), o.optString("c"), o.optString("cu"), o.optString("th"), o.optString("a"),
                o.optLong("d", -1), o.optLong("v", -1), o.optString("dt"), o.optBoolean("l"),
            )
        }
    }
}

/** 구독한 채널 (로그인 없이 이 폰에만) */
data class Chan(val url: String, val name: String, val avatar: String = "") {
    fun json(): JSONObject = JSONObject().put("u", url).put("n", name).put("a", avatar)

    companion object {
        fun of(o: JSONObject): Chan? = o.optString("u").takeIf { it.isNotEmpty() }?.let { Chan(it, o.optString("n"), o.optString("a")) }
    }
}

/** 설정·기록·구독 (이 폰 안에만, 백업 안 함) */
object Prefs {
    private lateinit var sp: SharedPreferences
    val listeners = ArrayList<() -> Unit>()

    fun init(c: Context) {
        sp = c.getSharedPreferences("tube", Context.MODE_PRIVATE)
    }

    private fun flag(k: String, def: Boolean) = sp.getBoolean(k, def)
    private fun put(k: String, v: Boolean) {
        sp.edit().putBoolean(k, v).apply()
        listeners.toList().forEach { it() }
    }

    /** 이어폰을 연결하면 소리를 이어폰으로 (오토에 연결돼 있어도) */
    var earphone: Boolean get() = flag("earphone", true); set(v) = put("earphone", v)
    /** 오토 연결 중 이어폰을 빼면 멈추지 않고 차로 이어서 */
    var carContinue: Boolean get() = flag("carContinue", true); set(v) = put("carContinue", v)
    var adBlock: Boolean get() = flag("adBlock", true); set(v) = put("adBlock", v)
    var bgPlay: Boolean get() = flag("bgPlay", true); set(v) = put("bgPlay", v)
    var autoplay: Boolean get() = flag("autoplay", true); set(v) = put("autoplay", v)
    /** 깃튜브 플레이어(이어폰 우선·오토 지원) — 끄면 유튜브 웹 플레이어 */
    var nativePlayer: Boolean get() = flag("native", true); set(v) = put("native", v)
    /** 오토 연결 중 폰 깃튜브는 동승자용으로 (큰 버튼·바로 전체 화면·이어폰 빠지면 멈춤) */
    var passenger: Boolean get() = flag("passenger", true); set(v) = put("passenger", v)
    /** 모바일 데이터에서는 720p까지 */
    var saver: Boolean get() = flag("saver", true); set(v) = put("saver", v)
    var quality: Int
        get() = sp.getInt("quality", 1080)
        set(v) {
            sp.edit().putInt("quality", v).apply()
            listeners.toList().forEach { it() }
        }

    /** 이어폰으로 치지 않을 블루투스 기기 (차량 등) */
    var excludedBt: Set<String>
        get() = sp.getStringSet("excludedBt", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("excludedBt", HashSet(v)).apply()
    var seenBt: Set<String>
        get() = sp.getStringSet("seenBt", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("seenBt", HashSet(v)).apply()

    // ── 기록 ──
    fun history(): List<Vid> = list("history").mapNotNull { Vid.of(it) }

    fun addHistory(v: Vid) {
        if (v.title.isEmpty()) return
        val l = ArrayList<Vid>()
        l.add(v)
        history().filterTo(l) { it.id != v.id }
        save("history", l.take(100).map { it.json() })
    }

    fun clearHistory() {
        sp.edit().remove("history").apply()
        listeners.toList().forEach { it() }
    }

    // ── 구독 ──
    fun subs(): List<Chan> = list("subs").mapNotNull { Chan.of(it) }
    fun isSub(url: String): Boolean = url.isNotEmpty() && subs().any { same(it.url, url) }

    /** @return 구독 중이 됐으면 true */
    fun toggleSub(c: Chan): Boolean {
        val l = subs().toMutableList()
        val had = l.removeAll { same(it.url, c.url) }
        if (!had) l.add(0, c)
        save("subs", l.map { it.json() })
        listeners.toList().forEach { it() }
        return !had
    }

    /** 여러 채널을 한꺼번에 (가져오기) — @return 새로 더한 수 */
    fun addSubs(add: List<Chan>): Int {
        val l = subs().toMutableList()
        var n = 0
        add.forEach { c -> if (c.url.isNotEmpty() && l.none { same(it.url, c.url) }) { l.add(c); n++ } }
        save("subs", l.map { it.json() })
        listeners.toList().forEach { it() }
        return n
    }

    private fun same(a: String, b: String) = a.substringAfterLast('/') == b.substringAfterLast('/')

    private fun list(k: String): List<JSONObject> = try {
        val a = JSONArray(sp.getString(k, "[]"))
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    } catch (_: Exception) {
        emptyList()
    }

    private fun save(k: String, l: List<JSONObject>) {
        val a = JSONArray()
        l.forEach { a.put(it) }
        sp.edit().putString(k, a.toString()).apply()
    }
}
