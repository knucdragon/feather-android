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
    /** 올린 시각 (ms, 모르면 -1) — 구독 새 영상 가리기 */
    val at: Long = -1,
) {
    fun json(): JSONObject = JSONObject()
        .put("id", id).put("t", title).put("c", channel).put("cu", channelUrl)
        .put("th", thumb).put("a", avatar).put("d", duration).put("v", views).put("dt", date).put("l", live).put("at", at)

    companion object {
        fun of(o: JSONObject): Vid? {
            val id = o.optString("id")
            // '?노래 가수' = 아직 유튜브에서 찾지 않은 차트·AI 추천 곡, 'radio:방송' = 실시간 라디오 (깃털뮤직 재생 목록에서만)
            if (id.length != 11 && !(id.length > 1 && id.startsWith("?")) && Radio.of(id) == null) return null
            return Vid(
                id, o.optString("t"), o.optString("c"), o.optString("cu"), o.optString("th"), o.optString("a"),
                o.optLong("d", -1), o.optLong("v", -1), o.optString("dt"), o.optBoolean("l"), false, o.optLong("at", -1),
            )
        }
    }
}

/** 깃털뮤직 플레이리스트 (로그인 없이 이 폰에만) */
data class Plist(val id: String, val name: String, val songs: List<Vid>, val at: Long = 0) {
    fun json(): JSONObject = JSONObject().put("id", id).put("n", name).put("at", at)
        .put("s", JSONArray().also { a -> songs.forEach { a.put(it.json()) } })

    companion object {
        fun of(o: JSONObject): Plist? {
            val id = o.optString("id")
            if (id.isEmpty()) return null
            val a = o.optJSONArray("s") ?: JSONArray()
            return Plist(id, o.optString("n"), (0 until a.length()).mapNotNull { n -> a.optJSONObject(n)?.let { Vid.of(it) } }, o.optLong("at"))
        }
    }
}

/** 구독한 채널 (로그인 없이 이 폰에만) */
data class Chan(val url: String, val name: String, val avatar: String = "", val since: Long = 0) {
    fun json(): JSONObject = JSONObject().put("u", url).put("n", name).put("a", avatar).put("s", since)

    companion object {
        fun of(o: JSONObject): Chan? = o.optString("u").takeIf { it.isNotEmpty() }?.let { Chan(it, o.optString("n"), o.optString("a"), o.optLong("s", 0)) }
    }
}

/** 설정·기록·구독 (이 폰 안에만, 백업 안 함 — 깃털 튜브·카튜브끼리는 맞춤) */
object Prefs {
    private lateinit var sp: SharedPreferences
    val listeners = ArrayList<() -> Unit>()

    @Synchronized
    fun init(c: Context) {
        if (::sp.isInitialized) return
        sp = c.getSharedPreferences("tube", Context.MODE_PRIVATE)
        // 맞추기 시각이 없던 깃털 튜브(전 판에서 쓰던 것)는 카튜브가 처음 받아 가게 1로
        if (!sp.contains("syncAt")) {
            val has = !Brand.car && (sp.getString("subs", "[]") != "[]" || sp.getString("history", "[]") != "[]" || sp.all.size > 1)
            sp.edit().putLong("syncAt", if (has) 1L else 0L).apply()
        }
    }

    private fun flag(k: String, def: Boolean) = sp.getBoolean(k, def)

    /** 짧은 글 값 (깃털뮤직 차트 기억 등 — 짝 앱과 맞추지 않음) */
    fun str(k: String): String = sp.getString(k, "") ?: ""
    fun putStr(k: String, v: String) = sp.edit().putString(k, v).apply()
    private fun put(k: String, v: Boolean) {
        sp.edit().putBoolean(k, v).apply()
        touched()
        listeners.toList().forEach { it() }
    }

    // ── 깃털 튜브 ↔ 카튜브 맞추기 ──
    private val BOOLS = listOf("earphone", "carContinue", "adBlock", "bgPlay", "autoplay", "native", "passenger", "newAlert", "saver", "sb", "voice", "stableVol", "miniFloat")
    private val STRS = listOf("subs", "history", "liked", "later", "cc", "ccLast", "searches", "audioLang", "holdSpeed")
    private val LONGS = listOf("newClearedAt")
    private val INTS = listOf("quality")
    private val SETS = listOf("excludedBt", "seenBt", "sbCats")
    /** 영상을 볼 때마다 바뀌는 목록 — 따로 시각을 둬서, 짝 앱 설정을 받을 때 이쪽에서 더 최근에 본 기록을 덮어쓰지 않음 */
    private val STAMPED = listOf("history", "searches")

    private fun stamp(k: String) {
        sp.edit().putLong("at_$k", System.currentTimeMillis()).apply()
    }

    /**
     * 이쪽에서 바꿈 → 시각 찍고 짝 앱에 보냄
     * @param push false = 시각만 (영상을 볼 때마다 바뀌는 기록은 짝 앱을 깨우지 않고, 짝 앱이 열릴 때 가져감)
     */
    private fun touched(push: Boolean = true) {
        sp.edit().putLong("syncAt", System.currentTimeMillis()).apply()
        if (push) Sync.changed()
    }

    // ── 자주 읽는 목록은 한 번 풀어 둠 (칩·목록을 그릴 때마다 JSON을 다시 풀지 않게) ──
    private val vidCache = HashMap<String, List<Vid>>()
    private var subsCache: List<Chan>? = null
    private var cacheVer = 0

    private fun vids(k: String): List<Vid> {
        val v = synchronized(vidCache) { vidCache[k]?.let { return it }; cacheVer }
        val l = list(k).mapNotNull { Vid.of(it) }
        synchronized(vidCache) {
            if (v == cacheVer) vidCache[k] = l
            Unit
        }
        return l
    }

    private fun forget(k: String? = null) {
        synchronized(vidCache) {
            cacheVer++
            if (k == null) vidCache.clear() else vidCache.remove(k)
            if (k == null || k == "subs") subsCache = null
            Unit
        }
    }

    /** 짝 앱에 건넬 묶음 (at = 마지막으로 바꾼 시각) */
    fun snapshot(): android.os.Bundle {
        val o = JSONObject()
        BOOLS.forEach { if (sp.contains(it)) o.put(it, sp.getBoolean(it, true)) }
        STRS.forEach { if (sp.contains(it)) o.put(it, sp.getString(it, "")) }
        LONGS.forEach { if (sp.contains(it)) o.put(it, sp.getLong(it, 0)) }
        INTS.forEach { if (sp.contains(it)) o.put(it, sp.getInt(it, 0)) }
        SETS.forEach { k -> if (sp.contains(k)) o.put(k, JSONArray().also { a -> sp.getStringSet(k, emptySet())?.forEach { a.put(it) } }) }
        STAMPED.forEach { o.put("at_$it", sp.getLong("at_$it", 0)) }
        return android.os.Bundle().apply {
            putLong("at", sp.getLong("syncAt", 0))
            putString("data", o.toString())
        }
    }

    /** 짝 앱 것이 더 새것이면 그대로 받음 (받은 건 다시 보내지 않음) @return 받았으면 true */
    @Synchronized
    fun applyRemote(at: Long, data: String): Boolean {
        if (at <= sp.getLong("syncAt", 0)) return false
        val o = try { JSONObject(data) } catch (_: Exception) { return false }
        val oldSubs = sp.getString("subs", "[]")
        val e = sp.edit()
        BOOLS.forEach { if (o.has(it)) e.putBoolean(it, o.optBoolean(it, true)) else e.remove(it) }
        var keptMine = false
        STRS.forEach { k ->
            if (k in STAMPED) {
                // 이쪽에서 더 최근에 본 기록·검색어는 그대로 (짝 앱이 다음에 열릴 때 가져감)
                val mine = sp.getLong("at_$k", 0)
                val theirs = o.optLong("at_$k", 0)
                if (mine > theirs) {
                    keptMine = true
                    return@forEach
                }
                e.putLong("at_$k", theirs)
            }
            if (o.has(k)) e.putString(k, o.optString(k)) else e.remove(k)
        }
        LONGS.forEach { if (o.has(it)) e.putLong(it, o.optLong(it)) else e.remove(it) }
        INTS.forEach { if (o.has(it)) e.putInt(it, o.optInt(it)) else e.remove(it) }
        SETS.forEach { k ->
            val a = o.optJSONArray(k)
            if (a != null) e.putStringSet(k, (0 until a.length()).map { a.optString(it) }.toHashSet()) else e.remove(k)
        }
        // 이쪽 기록을 남겼으면 합친 것이 더 새것 → 짝 앱이 다음에 열 때 받아 감
        e.putLong("syncAt", if (keptMine) maxOf(at + 1, System.currentTimeMillis()) else at)
        e.commit()
        forget()
        if (oldSubs != sp.getString("subs", "[]")) Yt.clearFeed()
        Hub.post {
            // 짝 앱에서 바꾼 자막·소리 설정을 플레이어에도 바로 반영
            Hub.applyText()
            AudioFx.apply()
            listeners.toList().forEach { it() }
        }
        return true
    }

    /** 이어폰을 연결하면 소리를 이어폰으로 (오토에 연결돼 있어도) */
    var earphone: Boolean get() = flag("earphone", true); set(v) = put("earphone", v)
    /** 오토 연결 중 이어폰을 빼면 멈추지 않고 차로 이어서 */
    var carContinue: Boolean get() = flag("carContinue", true); set(v) = put("carContinue", v)
    var adBlock: Boolean get() = flag("adBlock", true); set(v) = put("adBlock", v)
    var bgPlay: Boolean get() = flag("bgPlay", true); set(v) = put("bgPlay", v)
    var autoplay: Boolean get() = flag("autoplay", true); set(v) = put("autoplay", v)
    /** 깃털 튜브 플레이어(이어폰 우선·오토 지원) — 끄면 유튜브 웹 플레이어 */
    var nativePlayer: Boolean get() = flag("native", true); set(v) = put("native", v)
    /** 오토 연결 중 폰 깃털 튜브는 동승자용으로 (큰 버튼·바로 전체 화면·이어폰 빠지면 멈춤) */
    var passenger: Boolean get() = flag("passenger", true); set(v) = put("passenger", v)
    /** 구독 채널 새 영상 알림 (3시간마다 확인) */
    var newAlert: Boolean get() = flag("newAlert", true); set(v) = put("newAlert", v)

    /** [모두 봤어요]를 누른 시각 — 처음엔 이 기능이 생긴 때부터 */
    var newClearedAt: Long
        get() {
            val v = sp.getLong("newClearedAt", 0)
            if (v > 0) return v
            val now = System.currentTimeMillis()
            sp.edit().putLong("newClearedAt", now).apply()
            return now
        }
        set(v) {
            sp.edit().putLong("newClearedAt", v).apply()
            touched()
            listeners.toList().forEach { it() }
        }

    /** 이미 알림을 보낸 영상 */
    var notified: Set<String>
        get() = sp.getStringSet("notified", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("notified", HashSet(v)).apply()

    /** 그 채널을 구독한 시각 (전부터 있던 구독은 0) */
    fun sinceOf(url: String, subs: List<Chan> = subs()): Long = subs.firstOrNull { same(it.url, url) }?.since ?: 0

    // ── 건너뛰기 (SponsorBlock: 사용자들이 모은 광고·인트로 구간) ──
    var sb: Boolean get() = flag("sb", true); set(v) = put("sb", v)
    /** 자동으로 건너뛸 구간 종류 (처음엔 광고·자기 홍보·구독 요청) */
    var sbCats: Set<String>
        get() = sp.getStringSet("sbCats", null)?.toSet()
            // 깃털뮤직은 뮤직비디오 속 음악 아닌 부분(드라마·대사)도 처음부터 건너뜀
            ?: if (BuildConfig.MUSIC) setOf("music_offtopic", "sponsor", "selfpromo", "interaction") else setOf("sponsor", "selfpromo", "interaction")
        set(v) {
            sp.edit().putStringSet("sbCats", HashSet(v)).apply()
            touched()
        }

    // ── 소리 다듬기 (기기가 지원할 때만) ──
    /** 목소리 또렷하게 (말소리 대역을 조금 키움) */
    var voice: Boolean get() = flag("voice", false); set(v) = put("voice", v)
    /** 소리 크기 고르게 (큰 소리는 줄이고 작은 소리는 키움) */
    var stableVol: Boolean get() = flag("stableVol", false); set(v) = put("stableVol", v)

    /** 길게 누르는 동안 빠르게 (배속) */
    var holdSpeed: Float
        get() = sp.getString("holdSpeed", null)?.toFloatOrNull()?.takeIf { it in 1.1f..4f } ?: 2f
        set(v) {
            sp.edit().putString("holdSpeed", v.toString()).apply()
            touched()
        }

    /** 더빙 오디오 언어 ("" = 원본) */
    var audioLang: String
        get() = sp.getString("audioLang", "") ?: ""
        set(v) {
            sp.edit().putString("audioLang", v).apply()
            touched()
        }

    // ── 작은 플레이어 ──
    /** 떠 있는 창 (끄면 아래 막대) */
    var miniFloat: Boolean get() = flag("miniFloat", true); set(v) = put("miniFloat", v)
    /** 떠 있는 창 크기 (화면 폭 대비) · 위치 (0~1) — 이 기기 화면 기준이라 짝 앱과 맞추지 않음 */
    var miniScale: Float
        get() = sp.getFloat("miniScale", 0.52f).coerceIn(0.35f, 0.9f)
        set(v) = sp.edit().putFloat("miniScale", v).apply()
    var miniX: Float
        get() = sp.getFloat("miniX", 1f)
        set(v) = sp.edit().putFloat("miniX", v).apply()
    var miniY: Float
        get() = sp.getFloat("miniY", 1f)
        set(v) = sp.edit().putFloat("miniY", v).apply()

    /** 모바일 데이터에서는 720p까지 */
    var saver: Boolean get() = flag("saver", true); set(v) = put("saver", v)
    var quality: Int
        get() = sp.getInt("quality", 1080)
        set(v) {
            sp.edit().putInt("quality", v).apply()
            touched()
            listeners.toList().forEach { it() }
        }

    /** 이어폰으로 치지 않을 블루투스 기기 (차량 등) */
    var excludedBt: Set<String>
        get() = sp.getStringSet("excludedBt", emptySet())?.toSet() ?: emptySet()
        set(v) {
            sp.edit().putStringSet("excludedBt", HashSet(v)).apply()
            touched()
        }
    var seenBt: Set<String>
        get() = sp.getStringSet("seenBt", emptySet())?.toSet() ?: emptySet()
        set(v) {
            sp.edit().putStringSet("seenBt", HashSet(v)).apply()
            touched()
        }

    // ── 기록 ──
    fun history(): List<Vid> = vids("history")

    fun addHistory(v: Vid) {
        // 실시간 라디오는 '최근 들은 곡'에 넣지 않음
        if (v.title.isEmpty() || Radio.isRadio(v)) return
        val old = history()
        // 같은 영상을 다시 붙이거나 반복할 때는 쓰지 않음
        if (old.firstOrNull()?.let { it.id == v.id && it.title == v.title && it.thumb == v.thumb } == true) return
        if (mKids) kidsMark(v.id)
        val l = ArrayList<Vid>()
        l.add(v)
        old.filterTo(l) { it.id != v.id }
        save("history", l.take(100).map { it.json() })
        stamp("history")
        touched(push = false)
    }

    /** 최근 본 영상에서 하나 빼기 (이어 보기 위치도) */
    fun removeHistory(id: String) {
        save("history", history().filter { it.id != id }.map { it.json() })
        clearPos(id)
        stamp("history")
        touched()
        listeners.toList().forEach { it() }
    }

    fun clearHistory() {
        sp.edit().remove("history").apply()
        forget("history")
        stamp("history")
        touched()
        listeners.toList().forEach { it() }
    }

    // ── 자막 (Captions 참고: "" 끔, "ko" 한국어 우선 …) ──
    var cc: String
        get() = sp.getString("cc", "") ?: ""
        set(v) {
            sp.edit().putString("cc", v).also { e -> if (v.isNotEmpty()) e.putString("ccLast", v) }.apply()
            touched()
        }
    /** 자막을 다시 켤 때 쓸 마지막 언어 */
    val ccLast: String get() = sp.getString("ccLast", "ko")?.ifEmpty { "ko" } ?: "ko"

    // ── 최근 검색어 ──
    fun searches(): List<String> = try {
        val a = JSONArray(sp.getString("searches", "[]"))
        (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
    } catch (_: Exception) {
        emptyList()
    }

    fun addSearch(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        val l = ArrayList<String>()
        l.add(t)
        searches().filterTo(l) { it != t }
        sp.edit().putString("searches", JSONArray(l.take(30)).toString()).apply()
        stamp("searches")
        touched(push = false)
    }

    fun removeSearch(q: String) {
        sp.edit().putString("searches", JSONArray(searches().filter { it != q }).toString()).apply()
        stamp("searches")
        touched(push = false)
    }

    // ── 이어 보기 (영상별 마지막 위치 · 썸네일 빨간 막대) — 자주 바뀌어서 짝 앱과 맞추지 않음 ──
    @Volatile
    private var resumeCache: JSONObject? = null

    private fun resume(): JSONObject = resumeCache ?: (try { JSONObject(sp.getString("resume", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }).also { resumeCache = it }

    /** 이어서 볼 위치 (ms, 없으면 0) */
    fun posOf(id: String): Long = resume().optJSONArray(id)?.optLong(0) ?: 0L

    /** 본 만큼 (0~1, 다 봤거나 안 봤으면 0) */
    fun progressOf(id: String): Float = (resume().optJSONArray(id)?.optInt(1) ?: 0) / 1000f

    @Synchronized
    fun savePos(id: String, pos: Long, dur: Long) {
        if (id.isEmpty() || dur <= 0) return
        val o = JSONObject(resume().toString())
        o.remove(id)
        // 앞 10초·끝 20초는 기록 안 함 (처음부터·다 본 영상)
        if (pos >= 10_000 && pos < dur - 20_000) o.put(id, JSONArray().put(pos).put((pos * 1000 / dur).toInt()))
        // 오래된 것부터 300개만
        if (o.length() > 300) {
            val keys = o.keys().asSequence().toList()
            keys.take(o.length() - 300).forEach { o.remove(it) }
        }
        resumeCache = o
        sp.edit().putString("resume", o.toString()).apply()
    }

    fun clearPos(id: String) {
        if (resume().has(id)) savePos(id, 0, 1)
    }

    // ── 좋아요·나중에 볼 동영상 (로그인 없이 이 폰에) ──
    fun liked(): List<Vid> = vids("liked")
    fun isLiked(id: String) = liked().any { it.id == id }
    fun toggleLike(v: Vid): Boolean = toggleIn("liked", v)
    fun later(): List<Vid> = vids("later")
    fun isLater(id: String) = later().any { it.id == id }
    fun toggleLater(v: Vid): Boolean = toggleIn("later", v)

    /** @return 목록에 들어갔으면 true */
    private fun toggleIn(k: String, v: Vid): Boolean {
        val l = vids(k).toMutableList()
        val had = l.removeAll { it.id == v.id }
        if (!had) l.add(0, v)
        if (!had && mKids) kidsMark(v.id)
        save(k, l.take(500).map { it.json() })
        touched()
        listeners.toList().forEach { it() }
        return !had
    }

    fun clearList(k: String) {
        sp.edit().remove(k).apply()
        forget(k)
        touched()
        listeners.toList().forEach { it() }
    }

    // ── 깃털뮤직: 플레이리스트 (화면 스레드에서만) ──
    private var plCache: List<Plist>? = null

    fun plists(): List<Plist> = plCache ?: list("m_lists").mapNotNull { Plist.of(it) }.also { plCache = it }
    fun plist(id: String): Plist? = plists().firstOrNull { it.id == id }

    private fun savePlists(l: List<Plist>) {
        plCache = l
        save("m_lists", l.map { it.json() })
        listeners.toList().forEach { it() }
    }

    fun newPlist(name: String, first: Vid? = null): Plist = newPlistOf(name, listOfNotNull(first))

    /** 곡 여러 개를 담은 새 플레이리스트 (한 번에 저장) */
    fun newPlistOf(name: String, songs: List<Vid>): Plist {
        val now = System.currentTimeMillis()
        val p = Plist("p" + now.toString(36), name.trim().ifEmpty { "새 플레이리스트" }.take(40), songs.distinctBy { it.id }.take(1000), now)
        // 키즈 모드에서 만든 플레이리스트는 키즈 모드 보관함에 (비어 있어도)
        if (mKids) {
            kidsMark("pl:" + p.id)
            p.songs.forEach { kidsMark(it.id) }
        }
        savePlists(listOf(p) + plists())
        return p
    }

    /** 정해진 ID의 플레이리스트 (없으면 만듦) — 오토 재생 화면 '담기'는 '🚗 차에서 담은 곡'에 */
    fun ensurePlist(id: String, name: String): Plist =
        plist(id) ?: Plist(id, name, emptyList(), System.currentTimeMillis()).also { savePlists(listOf(it) + plists()) }

    fun renamePlist(id: String, name: String) {
        val t = name.trim().take(40)
        if (t.isEmpty()) return
        savePlists(plists().map { if (it.id == id) it.copy(name = t) else it })
    }

    fun deletePlist(id: String) {
        savePlists(plists().filter { it.id != id })
    }

    /** @return false = 이미 들어 있음 */
    fun addToPlist(id: String, v: Vid): Boolean {
        val p = plist(id) ?: return false
        if (p.songs.any { it.id == v.id }) return false
        if (mKids) kidsMark(v.id)
        // 새로 담은 곡은 맨 아래 (멜론·유튜브 뮤직처럼), 많이 담아도 1000곡까지
        savePlists(plists().map { if (it.id == id) it.copy(songs = (it.songs + v).take(1000), at = System.currentTimeMillis()) else it })
        return true
    }

    fun removeFromPlist(id: String, songId: String) {
        savePlists(plists().map { if (it.id == id) it.copy(songs = it.songs.filter { s -> s.id != songId }) else it })
    }

    // ── 깃털뮤직: 셔플·반복·이어 듣기·마지막 재생 목록 ──
    var mShuffle: Boolean
        get() = sp.getBoolean("m_shuffle", false)
        set(v) = sp.edit().putBoolean("m_shuffle", v).apply()

    /** 0 반복 안 함 · 1 전체 반복 · 2 한 곡 반복 */
    var mRepeat: Int
        get() = sp.getInt("m_repeat", 0).coerceIn(0, 2)
        set(v) = sp.edit().putInt("m_repeat", v).apply()

    /** 덜 반복되는 셔플 (최근 들은 곡은 뒤로) */
    var mFresh: Boolean
        get() = sp.getBoolean("m_fresh", true)
        set(v) = sp.edit().putBoolean("m_fresh", v).apply()

    /** 곡 사이 부드럽게 (끝은 작아지고 시작은 커짐) */
    var mFade: Boolean
        get() = sp.getBoolean("m_fade", false)
        set(v) = sp.edit().putBoolean("m_fade", v).apply()

    /** 들은 곡 임시 저장 (다시 들을 때 데이터 아낌) */
    var mCache: Boolean
        get() = sp.getBoolean("m_cache", true)
        set(v) = sp.edit().putBoolean("m_cache", v).apply()

    /** 이퀄라이저: off · bass · vocal · treble · night · car */
    var eq: String
        get() = sp.getString("eq", "off") ?: "off"
        set(v) {
            sp.edit().putString("eq", v).apply()
            AudioFx.apply()
        }

    /** 깃털뮤직 소리 품질: 0 자동(와이파이 높음·데이터 보통) · 1 높음 · 2 보통 · 3 데이터 절약 */
    var mAudioQ: Int
        get() = sp.getInt("m_audioq", 0).coerceIn(0, 3)
        set(v) = sp.edit().putInt("m_audioq", v).apply()

    /** 차트 새로 받기: 0 자동(사이트가 바꿀 때 맞춰) · 1 1시간마다 · 2 하루 한 번 · 3 직접 누를 때만 */
    var mChartRefresh: Int
        get() = sp.getInt("m_chart_refresh", 0).coerceIn(0, 3)
        set(v) = sp.edit().putInt("m_chart_refresh", v).apply()

    /** 모바일 데이터에서는 차트를 3시간에 한 번만 */
    var mChartSaver: Boolean
        get() = sp.getBoolean("m_chart_saver", true)
        set(v) = sp.edit().putBoolean("m_chart_saver", v).apply()

    /** 키즈 모드 (깃털뮤직): 홈·차트·추천·검색·이어 듣기가 동요만 */
    var mKids: Boolean
        get() = sp.getBoolean("m_kids", false)
        set(v) = sp.edit().putBoolean("m_kids", v).apply()

    /** 키즈 모드에서 듣고·좋아요·담은 곡 (키즈 모드 보관함은 이 곡들만 보여 줌) — 최근 3000곡 */
    private var kidsIds: LinkedHashSet<String>? = null

    private fun kidsSet(): LinkedHashSet<String> =
        kidsIds ?: LinkedHashSet(str("m_kids_ids").split('\n').filter { it.isNotEmpty() }).also { kidsIds = it }

    @Synchronized
    fun kidsMark(id: String) {
        if (id.isEmpty()) return
        val s = kidsSet()
        if (!s.add(id)) return
        while (s.size > 3000) s.remove(s.first())
        putStr("m_kids_ids", s.joinToString("\n"))
    }

    @Synchronized
    fun kidsHas(id: String): Boolean = kidsSet().contains(id)

    /** 목록이 끝나면 비슷한 곡으로 이어 듣기 */
    var mRadio: Boolean
        get() = sp.getBoolean("m_radio", true)
        set(v) = sp.edit().putBoolean("m_radio", v).apply()

    var mQueue: String
        get() = sp.getString("m_queue", "") ?: ""
        set(v) = sp.edit().putString("m_queue", v).apply()

    // ── 구독 ──
    fun subs(): List<Chan> {
        val v = synchronized(vidCache) { subsCache?.let { return it }; cacheVer }
        val l = list("subs").mapNotNull { Chan.of(it) }
        synchronized(vidCache) {
            if (v == cacheVer) subsCache = l
            Unit
        }
        return l
    }
    fun isSub(url: String): Boolean = url.isNotEmpty() && subs().any { same(it.url, url) }

    /** @return 구독 중이 됐으면 true */
    fun toggleSub(c: Chan): Boolean {
        val l = subs().toMutableList()
        val had = l.removeAll { same(it.url, c.url) }
        if (!had) l.add(0, c.copy(since = System.currentTimeMillis()))
        save("subs", l.map { it.json() })
        touched()
        listeners.toList().forEach { it() }
        return !had
    }

    /** 여러 채널을 한꺼번에 (가져오기) — @return 새로 더한 수 */
    fun addSubs(add: List<Chan>): Int {
        val l = subs().toMutableList()
        var n = 0
        val now = System.currentTimeMillis()
        add.forEach { c -> if (c.url.isNotEmpty() && l.none { same(it.url, c.url) }) { l.add(c.copy(since = now)); n++ } }
        save("subs", l.map { it.json() })
        touched()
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
        forget(k)
    }
}
