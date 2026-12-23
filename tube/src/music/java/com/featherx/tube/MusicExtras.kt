package com.featherx.tube

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Html
import android.util.Base64
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

/** 깃털뮤직에서만 쓰는 인터넷 받기 (머리글을 직접 정함) */
private object Http {
    fun get(url: String, headers: Map<String, String> = emptyMap(), limit: Int = 3 shl 20): Pair<Int, String?> = try {
        val c = Net.open(url)
        try {
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val code = c.responseCode
            if (code !in 200..299) code to null else code to read(c, limit)
        } finally {
            c.disconnect()
        }
    } catch (_: Exception) {
        -1 to null
    }

    fun read(c: HttpURLConnection, limit: Int): String? = c.inputStream.use { s ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = s.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) return null
            out.write(buf, 0, n)
        }
        out.toString("UTF-8")
    }

    /** 폼으로 보내고 (응답 코드, 본문) — 실패 응답 본문도 돌려줌 */
    fun postForm(url: String, form: Map<String, String>): Pair<Int, String?> = try {
        val c = Net.open(url)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.setRequestProperty("Accept", "application/json")
            val body = form.entries.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val s = if (code in 200..299) c.inputStream else c.errorStream
            code to s?.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    } catch (_: Exception) {
        -1 to null
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

/** JSON 안에서 이름이 같은 첫 값 찾기 (유튜브 응답은 깊고 모양이 자주 바뀌어서) */
private fun findKey(o: Any?, key: String): Any? {
    when (o) {
        is JSONObject -> {
            if (o.has(key)) return o.get(key)
            val it = o.keys()
            while (it.hasNext()) findKey(o.opt(it.next()), key)?.let { r -> return r }
        }
        is JSONArray -> for (i in 0 until o.length()) findKey(o.opt(i), key)?.let { r -> return r }
    }
    return null
}

private fun runsText(o: JSONObject?): String {
    val runs = o?.optJSONArray("runs") ?: return o?.optString("simpleText").orEmpty()
    return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }
}

/** 유튜브 뮤직 내부 요청 (가사·차트) */
private object Ytm {
    private const val VER = "1.20251210.01.00"

    fun call(endpoint: String, extra: JSONObject): JSONObject? {
        val body = extra.put(
            "context",
            JSONObject().put("client", JSONObject().put("clientName", "WEB_REMIX").put("clientVersion", VER).put("hl", "ko").put("gl", "KR")),
        )
        val r = Net.postJson(
            "https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false",
            body.toString(),
            mapOf("Origin" to "https://music.youtube.com", "Referer" to "https://music.youtube.com/", "X-YouTube-Client-Name" to "67", "X-YouTube-Client-Version" to VER),
        ) ?: return null
        return try { JSONObject(r) } catch (_: Exception) { null }
    }
}

/**
 * 가사: LRCLIB(누구나 쓰는 공개 가사 모음 — 시간이 붙은 가사)에서 먼저, 없으면 유튜브 뮤직 가사(시간 없음)
 * 한 번 받은 가사는 폰에 기억 (다시 받지 않음)
 */
object Lyrics {
    class Line(val ms: Long, val text: String)
    class Result(val lines: List<Line>, val synced: Boolean, val source: String)

    private val mem = LruCache<String, Result>(30)
    private var dir: File? = null
    private const val UA = "FeatherMusic/0.1 (https://github.com/knucdragon/feather-android)"

    fun init(c: Context) {
        dir = File(c.cacheDir, "lyrics").apply { mkdirs() }
    }

    fun cached(id: String): Result? = mem.get(id)

    /** 백그라운드에서만 — 없으면 null */
    fun get(v: Vid, durSec: Long): Result? {
        mem.get(v.id)?.let { return it }
        readDisk(v.id)?.let {
            if (it.lines.isEmpty()) return null
            mem.put(v.id, it)
            return it
        }
        val (track, artist) = names(v)
        val r = lrclib(track, artist, durSec) ?: ytm(v.id)
        writeDisk(v.id, r)
        if (r != null) mem.put(v.id, r)
        return r
    }

    /** 영상 제목에서 노래 제목·가수 뽑기 ([MV]·(Official…) 같은 군더더기 빼기) */
    fun names(v: Vid): Pair<String, String> {
        var t = v.title
        var a = v.channel.replace(" - Topic", "").replace("VEVO", "").replace(Regex("(?i)official"), "").trim()
        t = t.replace(Regex("\\[[^\\]]*\\]"), " ")
            .replace(Regex("(?i)\\((official|lyric|lyrics|audio|mv|m/v|live|가사|뮤직비디오|visualizer)[^)]*\\)"), " ")
            .replace(Regex("(?i)\\b(official (music )?video|m/v|mv|lyric video|official audio)\\b"), " ")
        val dash = t.indexOf(" - ")
        if (dash > 0) {
            a = t.substring(0, dash).trim()
            t = t.substring(dash + 3)
        }
        t = t.replace(Regex("[|｜].*$"), "").replace(Regex("\\s+"), " ").trim()
        return t to a
    }

    private fun lrclib(track: String, artist: String, dur: Long): Result? {
        if (track.isBlank()) return null
        val h = mapOf("User-Agent" to UA)
        val base = "https://lrclib.net/api"
        val exact = "$base/get?track_name=${Http.enc(track)}&artist_name=${Http.enc(artist)}" + (if (dur > 0) "&duration=$dur" else "")
        Http.get(exact, h).second?.let { s -> parseLrclib(try { JSONObject(s) } catch (_: Exception) { null })?.let { return it } }
        // 비슷한 것 찾기: 길이가 비슷한 것 중 시간 붙은 가사 먼저
        for (url in listOf("$base/search?track_name=${Http.enc(track)}&artist_name=${Http.enc(artist)}", "$base/search?q=${Http.enc("$track $artist".trim())}")) {
            val arr = Http.get(url, h).second?.let { try { JSONArray(it) } catch (_: Exception) { null } } ?: continue
            val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .filter { dur <= 0 || it.optDouble("duration", 0.0) <= 0 || kotlin.math.abs(it.optDouble("duration") - dur) <= 4 }
            val pick = list.firstOrNull { !it.optString("syncedLyrics").isNullOrBlank() && it.optString("syncedLyrics") != "null" } ?: list.firstOrNull()
            parseLrclib(pick)?.let { return it }
        }
        return null
    }

    private fun parseLrclib(o: JSONObject?): Result? {
        o ?: return null
        val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
        if (synced != null) {
            val lines = parseLrc(synced)
            if (lines.size >= 3) return Result(lines, true, "LRCLIB")
        }
        val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" } ?: return null
        return Result(plain.lines().map { Line(-1, it) }, false, "LRCLIB")
    }

    private val TAG = Regex("\\[(\\d+):(\\d+)(?:[.:](\\d+))?]")

    fun parseLrc(s: String): List<Line> {
        val out = ArrayList<Line>()
        s.lines().forEach { raw ->
            val tags = TAG.findAll(raw).toList()
            if (tags.isEmpty()) return@forEach
            val text = raw.substring(tags.last().range.last + 1).trim()
            tags.forEach { m ->
                val frac = m.groupValues[3]
                val f = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100
                    2 -> frac.toLong() * 10
                    else -> frac.take(3).toLong()
                }
                out += Line(m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + f, text)
            }
        }
        return out.sortedBy { it.ms }
    }

    private fun ytm(id: String): Result? {
        val next = Ytm.call("next", JSONObject().put("videoId", id)) ?: return null
        val bid = Regex("\"browseId\":\"(MPLY[^\"]+)\"").find(next.toString())?.groupValues?.get(1) ?: return null
        val br = Ytm.call("browse", JSONObject().put("browseId", bid)) ?: return null
        val shelf = findKey(br, "musicDescriptionShelfRenderer") as? JSONObject ?: return null
        val text = runsText(shelf.optJSONObject("description"))
        if (text.isBlank()) return null
        val src = runsText(shelf.optJSONObject("footer")).ifBlank { "유튜브 뮤직" }
        return Result(text.lines().map { Line(-1, it) }, false, src)
    }

    private fun readDisk(id: String): Result? = try {
        val f = File(dir ?: return null, "$id.json")
        if (!f.exists()) {
            null
        } else {
            val j = JSONObject(f.readText())
            // 못 찾은 기록은 사흘만 (그 사이 가사가 올라올 수 있음)
            if (j.optBoolean("none") && System.currentTimeMillis() - j.optLong("at") > 3 * 86_400_000L) {
                null
            } else {
                val a = j.optJSONArray("l") ?: JSONArray()
                Result((0 until a.length()).map { a.getJSONArray(it).let { x -> Line(x.getLong(0), x.getString(1)) } }, j.optBoolean("s"), j.optString("src"))
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun writeDisk(id: String, r: Result?) {
        try {
            val d = dir ?: return
            val j = if (r == null) {
                JSONObject().put("none", true).put("at", System.currentTimeMillis())
            } else {
                JSONObject().put("s", r.synced).put("src", r.source).put("l", JSONArray().also { a -> r.lines.forEach { a.put(JSONArray().put(it.ms).put(it.text)) } })
            }
            File(d, "$id.json").writeText(j.toString())
        } catch (_: Exception) {
        }
    }
}

/**
 * 인기 차트 TOP100
 * - 멜론: 공개 차트 페이지(24시간 집계)를 읽음 — 곡은 틀 차례가 오면 유튜브 뮤직에서 찾음
 * - 유튜브 뮤직: 유튜브가 만드는 '인기곡 TOP 100: 대한민국'(주간) 재생목록
 * 30분 동안은 다시 받지 않음 (폰에 기억)
 */
object Charts {
    class Entry(val rank: Int, val v: Vid, val change: String)

    private var dir: File? = null
    private val mem = HashMap<String, Pair<Long, List<Entry>>>()

    fun init(c: Context) {
        dir = File(c.cacheDir, "charts").apply { mkdirs() }
    }

    /** 기억해 둔 차트 (오래돼도) — 화면 스레드 OK */
    fun cached(kind: String): List<Entry> = mem[kind]?.second ?: readDisk(kind)?.second.orEmpty()

    /** 백그라운드에서만 */
    fun get(kind: String, fresh: Boolean = false): List<Entry> {
        val now = System.currentTimeMillis()
        val have = mem[kind] ?: readDisk(kind)?.also { mem[kind] = it }
        if (!fresh && have != null && now - have.first < 30 * 60_000L && have.second.isNotEmpty()) return have.second
        val l = try { if (kind == "melon") melon() else youtube() } catch (_: Throwable) { emptyList() }
        if (l.isEmpty()) return have?.second.orEmpty()
        mem[kind] = now to l
        writeDisk(kind, now, l)
        return l
    }

    // ── 멜론 ──
    private fun melon(): List<Entry> {
        val (_, html) = Http.get(
            "https://www.melon.com/chart/index.htm",
            mapOf(
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                "Accept-Language" to "ko-KR,ko;q=0.9",
                "Referer" to "https://www.melon.com/",
            ),
        )
        html ?: return emptyList()
        val out = ArrayList<Entry>()
        val rows = html.split("<tr class=\"lst").drop(1)
        for (r in rows) {
            val body = r.substringBefore("</tr>")
            val rank = Regex("<span class=\"rank\\s*\">\\s*(\\d+)\\s*</span>").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val title = Regex("class=\"ellipsis rank01\"[\\s\\S]*?<a[^>]*>([^<]+)</a>").find(body)?.groupValues?.get(1)?.let { unhtml(it) } ?: continue
            val artBlock = Regex("class=\"ellipsis rank02\"([\\s\\S]*?)</div>").find(body)?.groupValues?.get(1).orEmpty()
            val artist = Regex("<span class=\"checkEllipsis\"[^>]*>([\\s\\S]*?)</span>").find(artBlock)?.groupValues?.get(1)?.let { unhtml(it.replace(Regex("<[^>]+>"), "")) }
                ?: Regex("<a[^>]*>([^<]+)</a>").find(artBlock)?.groupValues?.get(1)?.let { unhtml(it) }
                ?: ""
            val img = Regex("<img[^>]+src=\"(https://cdnimg\\.melon\\.co\\.kr[^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
            val tag = Regex("<span[^>]*class=\"rank_wrap\"[^>]*>").find(body)?.value.orEmpty()
            val how = Regex("title=\"([^\"]*)\"").find(tag)?.groupValues?.get(1).orEmpty()
            val change = when {
                how.contains("상승") -> "▲" + (Regex("(\\d+)").find(how)?.value ?: "")
                how.contains("하락") -> "▼" + (Regex("(\\d+)").find(how)?.value ?: "")
                how.contains("진입") -> "NEW"
                else -> "–"
            }
            out += Entry(rank, Resolve.song(title.trim(), artist.replace(Regex("\\s+"), " ").trim(), Yt.bigArt(img, 300)), change)
            if (out.size >= 100) break
        }
        return out.sortedBy { it.rank }
    }

    private fun unhtml(s: String): String = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().trim()

    // ── 유튜브 뮤직 ──
    private fun youtube(): List<Entry> {
        val id = chartPlaylist() ?: return emptyList()
        val l = Yt.playlist(id)
        if (l.isEmpty()) return emptyList()
        // 지난번 순위와 비교해 오르내림
        val prev = Prefs.str("m_ytchart_prev").split(",").filter { it.isNotEmpty() }
        val out = l.mapIndexed { i, v ->
            val before = prev.indexOf(v.id)
            val change = when {
                prev.isEmpty() -> "–"
                before < 0 -> "NEW"
                before > i -> "▲${before - i}"
                before < i -> "▼${i - before}"
                else -> "–"
            }
            Entry(i + 1, v, change)
        }
        val ids = l.joinToString(",") { it.id }
        // 주간 차트라 목록이 바뀐 때만 '지난번'을 바꿈
        if (Prefs.str("m_ytchart_now") != ids) {
            Prefs.putStr("m_ytchart_prev", Prefs.str("m_ytchart_now").ifEmpty { ids })
            Prefs.putStr("m_ytchart_now", ids)
        }
        return out
    }

    /** '인기곡 TOP 100: 대한민국' 재생목록 ID 찾기 (일주일 기억) */
    private fun chartPlaylist(): String? {
        val saved = Prefs.str("m_ytchart_id2")
        val at = Prefs.str("m_ytchart_at2").toLongOrNull() ?: 0L
        if (saved.isNotEmpty() && System.currentTimeMillis() - at < 7 * 86_400_000L) return saved
        val found = try { fromCharts() } catch (_: Throwable) { null } ?: try { fromSearch() } catch (_: Throwable) { null }
        android.util.Log.d("tube-chart", "유튜브 차트 재생목록: $found")
        if (found != null) {
            Prefs.putStr("m_ytchart_id2", found)
            Prefs.putStr("m_ytchart_at2", System.currentTimeMillis().toString())
            return found
        }
        return saved.ifEmpty { null }
    }

    /** 유튜브 뮤직 '차트' 화면에서 */
    private fun fromCharts(): String? {
        val j = Ytm.call("browse", JSONObject().put("browseId", "FEmusic_charts").put("formData", JSONObject().put("selectedValues", JSONArray().put("KR")))) ?: return null
        val cands = ArrayList<Pair<String, String>>()
        collect(j, cands)
        android.util.Log.d("tube-chart", "차트 화면 후보: " + cands.joinToString(" | ") { it.first + "=" + it.second })
        // 노래 차트만 (동영상·뮤직비디오·트렌딩 차트는 뺌), 맞는 게 없으면 검색으로
        return cands.filter { isSongChart(it.first) }.maxByOrNull { if (it.first.contains("100")) 2 else 1 }?.second
    }

    fun isSongChart(title: String): Boolean {
        val s = title.lowercase()
        if (listOf("video", "동영상", "뮤직비디오", "mv", "trending", "인기 급상승", "급상승").any { s.contains(it) }) return false
        return (s.contains("100") || s.contains("top")) && (s.contains("song") || s.contains("곡") || s.contains("노래")) ||
            s.contains("인기곡") || s.contains("인기 곡")
    }

    /** (제목, 재생목록 ID) 모으기 — 그림 칸(musicTwoRowItemRenderer)마다 */
    private fun collect(o: Any?, out: ArrayList<Pair<String, String>>) {
        when (o) {
            is JSONObject -> {
                o.optJSONObject("musicTwoRowItemRenderer")?.let { r ->
                    val title = runsText(r.optJSONObject("title"))
                    val bid = (findKey(r.optJSONObject("navigationEndpoint"), "browseId") as? String).orEmpty()
                    if (bid.startsWith("VLPL")) out += title to bid.removePrefix("VL")
                }
                val it = o.keys()
                while (it.hasNext()) collect(o.opt(it.next()), out)
            }
            is JSONArray -> for (i in 0 until o.length()) collect(o.opt(i), out)
        }
    }

    /** 안 되면 검색으로 */
    private fun fromSearch(): String? {
        val yt = org.schabi.newpipe.extractor.ServiceList.YouTube
        for (q in listOf("Top 100 Songs South Korea", "인기곡 Top 100 대한민국")) {
            val h = yt.searchQHFactory.fromQuery(q, listOf("playlists"), "")
            val items = try {
                org.schabi.newpipe.extractor.search.SearchInfo.getInfo(yt, h).relatedItems.orEmpty()
                    .filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>()
            } catch (_: Throwable) {
                emptyList()
            }
            android.util.Log.d("tube-chart", "검색 후보: " + items.joinToString(" | ") { "${it.name} (${it.uploaderName})" })
            val pick = items.firstOrNull { p ->
                val up = p.uploaderName.orEmpty()
                (up.contains("YouTube", true) || up.contains("유튜브")) && p.name.contains("100") &&
                    (p.name.contains("Korea", true) || p.name.contains("대한민국") || p.name.contains("한국")) &&
                    !p.name.contains("Video", true) && !p.name.contains("동영상")
            } ?: continue
            Uri.parse(pick.url).getQueryParameter("list")?.let { return it }
        }
        return null
    }

    private fun readDisk(kind: String): Pair<Long, List<Entry>>? = try {
        val f = File(dir ?: return null, "$kind.json")
        if (!f.exists()) {
            null
        } else {
            val j = JSONObject(f.readText())
            val a = j.getJSONArray("e")
            j.getLong("at") to (0 until a.length()).mapNotNull { k ->
                val e = a.getJSONObject(k)
                Vid.of(e.getJSONObject("v"))?.let { Entry(e.getInt("r"), it, e.optString("c", "–")) }
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun writeDisk(kind: String, at: Long, l: List<Entry>) {
        try {
            val a = JSONArray()
            l.forEach { a.put(JSONObject().put("r", it.rank).put("c", it.change).put("v", it.v.json())) }
            File(dir ?: return, "$kind.json").writeText(JSONObject().put("at", at).put("e", a).toString())
        } catch (_: Exception) {
        }
    }
}

/**
 * AI DJ — 'ChatGPT로 로그인'(Sign in with ChatGPT)으로 본인 ChatGPT 요금제 사용량을 씀 (API 키 없음)
 * 1. 폰 안에 잠깐 받는 곳(127.0.0.1)을 열고 브라우저로 ChatGPT 로그인·허락
 * 2. 돌아온 코드를 토큰으로 바꿔 이 폰에만 저장
 * 3. 기분·상황을 말하면 ChatGPT가 노래 20곡을 골라 줌 → 틀 차례가 오면 유튜브 뮤직에서 찾음
 */
object Ai {
    private const val AUTH = "https://auth.openai.com/api/accounts/authorize"
    private const val TOKEN = "https://auth.openai.com/api/accounts/oauth/token"
    private const val API = "https://api.openai.com/v1"
    private const val SCOPE = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
    private const val PATH = "/auth/callback"

    private lateinit var sp: android.content.SharedPreferences
    private val main = Handler(Looper.getMainLooper())
    private val rnd = SecureRandom()

    fun init(c: Context) {
        sp = c.getSharedPreferences("ai", Context.MODE_PRIVATE)
    }

    fun signedIn(): Boolean = sp.getString("refresh", "").orEmpty().isNotEmpty() || sp.getString("access", "").orEmpty().isNotEmpty()
    fun email(): String = sp.getString("email", "").orEmpty()

    fun logout() {
        sp.edit().remove("access").remove("refresh").remove("exp").remove("email").remove("model").apply()
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }

    /** 설치마다 하나 (ChatGPT가 이 폰의 깃털뮤직을 알아보게) */
    private fun hostId(): String = sp.getString("host", null) ?: UUID.randomUUID().toString().also { sp.edit().putString("host", it).apply() }

    /**
     * 로그인 시작 (화면 스레드) — 결과는 화면 스레드로 done(성공, 알림 말)
     */
    fun login(a: Activity, done: (Boolean, String) -> Unit) {
        val server = try { ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")) } catch (e: Exception) {
            done(false, "로그인 준비를 하지 못했어요")
            return
        }
        val redirect = "http://127.0.0.1:${server.localPort}$PATH"
        val verifier = b64(random(48))
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val state = b64(random(24))
        val nonce = b64(random(24))
        val saved = sp.getString("client", "").orEmpty()
        val b = Uri.parse(AUTH).buildUpon()
            .appendQueryParameter("client_id", saved.ifEmpty { "dynamic_agent_client" })
            .appendQueryParameter("ext_agent_host_id", hostId())
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", redirect)
            .appendQueryParameter("scope", SCOPE)
            .appendQueryParameter("resource", "$API")
            .appendQueryParameter("state", state)
            .appendQueryParameter("nonce", nonce)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
        if (saved.isEmpty()) b.appendQueryParameter("agent_name_hint", "깃털뮤직")
        else if (email().isNotEmpty()) b.appendQueryParameter("login_hint", email())
        Thread {
            val r = waitCallback(server, state)
            val result: Pair<Boolean, String> = if (r == null) {
                false to "로그인을 마치지 못했어요"
            } else if (r["error"] != null) {
                false to (if (r["error"] == "access_denied") "로그인을 취소했어요" else "ChatGPT가 로그인을 받아 주지 않았어요 (${r["error"]})")
            } else {
                exchange(r, saved, verifier, redirect, nonce)
            }
            main.post { done(result.first, result.second) }
        }.start()
        try {
            a.startActivity(Intent(Intent.ACTION_VIEW, b.build()))
        } catch (_: Exception) {
            try { server.close() } catch (_: Exception) {}
            done(false, "브라우저를 열지 못했어요")
        }
    }

    /** 브라우저가 돌아올 때까지 (5분) — 돌아오면 '깃털뮤직으로 돌아가기' 페이지를 보여 줌 */
    private fun waitCallback(server: ServerSocket, state: String): Map<String, String>? {
        try {
            server.soTimeout = 5 * 60_000
            repeat(6) {
                val s = server.accept()
                s.use { sock ->
                    sock.soTimeout = 10_000
                    val line = sock.getInputStream().bufferedReader().readLine().orEmpty()
                    val target = line.split(" ").getOrNull(1).orEmpty()
                    val u = Uri.parse("http://127.0.0.1$target")
                    val ok = u.path == PATH
                    val page = if (ok) PAGE else "<html><body></body></html>"
                    val bytes = page.toByteArray(Charsets.UTF_8)
                    val head = "HTTP/1.1 ${if (ok) 200 else 404} OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().apply {
                        write(head.toByteArray(Charsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                    if (ok) {
                        val q = u.queryParameterNames.associateWith { u.getQueryParameter(it).orEmpty() }
                        if (q["state"] != state) return mapOf("error" to "state")
                        return q
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            try { server.close() } catch (_: Exception) {}
        }
        return null
    }

    private val PAGE = """<!doctype html><html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>깃털뮤직</title><style>body{font-family:sans-serif;text-align:center;padding:48px 20px;color:#191f28}a{display:inline-block;margin-top:20px;padding:14px 26px;border-radius:24px;background:#7950F2;color:#fff;text-decoration:none;font-weight:700}</style></head>
<body><div style="font-size:48px">🎧</div><h2>ChatGPT 연결을 마쳤어요</h2><p>깃털뮤직으로 돌아가 AI DJ를 써 보세요</p>
<a href="intent://ai#Intent;scheme=feathermusic;package=com.featherx.music;end">깃털뮤직으로 돌아가기</a>
<script>setTimeout(function(){location.href="intent://ai#Intent;scheme=feathermusic;package=com.featherx.music;end"},400)</script></body></html>"""

    private fun exchange(q: Map<String, String>, saved: String, verifier: String, redirect: String, nonce: String): Pair<Boolean, String> {
        val issued = q["client_id"].orEmpty()
        if (saved.isNotEmpty() && issued.isNotEmpty() && issued != saved) return false to "다른 앱의 로그인 응답이라 받지 않았어요"
        val client = issued.ifEmpty { saved }
        if (client.isEmpty() || client == "dynamic_agent_client") return false to "ChatGPT가 이 앱을 등록해 주지 않았어요"
        val code = q["code"].orEmpty()
        if (code.isEmpty()) return false to "로그인 코드를 받지 못했어요"
        val (st, body) = Http.postForm(
            TOKEN,
            mapOf(
                "grant_type" to "authorization_code",
                "client_id" to client,
                "code" to code,
                "code_verifier" to verifier,
                "redirect_uri" to redirect,
                "resource" to API,
            ),
        )
        val j = body?.let { try { JSONObject(it) } catch (_: Exception) { null } }
        if (st !in 200..299 || j == null || j.optString("access_token").isEmpty()) {
            return false to "로그인을 마치지 못했어요 (${j?.optString("error_description")?.ifEmpty { null } ?: j?.optString("error") ?: st})"
        }
        val scope = j.optString("scope")
        if (scope.isNotEmpty() && !scope.contains("chatgpt.tokens.use.direct")) {
            return false to "ChatGPT 사용량 쓰기를 허락하지 않아 AI DJ를 쓸 수 없어요"
        }
        val claims = idClaims(j.optString("id_token"))
        if (claims != null && claims.optString("nonce").isNotEmpty() && claims.optString("nonce") != nonce) return false to "로그인 확인에 실패했어요"
        save(j, client)
        claims?.optString("email")?.takeIf { it.isNotEmpty() }?.let { sp.edit().putString("email", it).apply() }
        return true to "ChatGPT에 연결했어요" + (email().takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: "")
    }

    private fun idClaims(t: String): JSONObject? = try {
        val p = t.split(".")[1]
        JSONObject(String(Base64.decode(p, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), Charsets.UTF_8))
    } catch (_: Exception) {
        null
    }

    private fun save(j: JSONObject, client: String) {
        val e = sp.edit()
            .putString("client", client)
            .putString("access", j.optString("access_token"))
            .putLong("exp", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000)
        // 새로 받는 토큰은 늘 함께 바꿈 (갱신 토큰도 바뀜)
        j.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { e.putString("refresh", it) }
        e.apply()
    }

    /** 쓸 수 있는 토큰 (만료가 가까우면 새로) — 백그라운드에서만, 실패하면 null */
    @Synchronized
    private fun token(): String? {
        val access = sp.getString("access", "").orEmpty()
        if (access.isNotEmpty() && sp.getLong("exp", 0) - 60_000 > System.currentTimeMillis()) return access
        val refresh = sp.getString("refresh", "").orEmpty()
        val client = sp.getString("client", "").orEmpty()
        if (refresh.isEmpty() || client.isEmpty()) return null
        val (st, body) = Http.postForm(TOKEN, mapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to client, "resource" to API))
        val j = body?.let { try { JSONObject(it) } catch (_: Exception) { null } }
        if (st !in 200..299 || j == null || j.optString("access_token").isEmpty()) {
            if (st in 400..499) logout()
            return null
        }
        save(j, client)
        return j.optString("access_token")
    }

    class Mix(val title: String, val comment: String, val songs: List<Vid>)
    class AiError(msg: String) : Exception(msg)

    /** 이 계정이 쓸 수 있는 모델 (빠른 'mini'를 먼저) — 백그라운드에서만 */
    private fun model(t: String, fresh: Boolean = false): String? {
        if (!fresh) sp.getString("model", null)?.let { return it }
        val (_, body) = Http.get("$API/models", mapOf("Authorization" to "Bearer $t"))
        val j = body?.let { try { JSONObject(it) } catch (_: Exception) { null } } ?: return null
        val names = ArrayList<String>()
        j.optJSONArray("models")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { m -> if (m.optString("visibility", "list") == "list") names += m.optString("slug").ifEmpty { m.optString("id") } }
        }
        j.optJSONArray("data")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optString("id")?.let { names += it } }
        val pick = names.filter { it.isNotEmpty() }.let { l -> l.firstOrNull { it.contains("mini") } ?: l.firstOrNull() } ?: return null
        sp.edit().putString("model", pick).apply()
        return pick
    }

    private const val INSTR = "너는 음악 앱 '깃털뮤직'의 DJ야. 사용자가 말한 기분·상황·장르·시대에 맞는, 실제로 발매된 노래를 골라. " +
        "반드시 JSON 하나로만 답해(설명 글 없이): {\"title\":\"믹스 이름(15자 이내)\",\"comment\":\"DJ 한마디(40자 이내, 해요체)\",\"songs\":[{\"title\":\"노래 제목\",\"artist\":\"가수\"}]} " +
        "노래는 20곡, 같은 가수는 두 곡까지. 요청에 나라·언어가 없으면 한국 노래를 중심으로 섞어. 없는 노래를 지어내지 마. " +
        "노래 제목과 가수 이름은 음원 사이트에 실제로 쓰는 표기로 써."

    /** 백그라운드에서만 — 실패하면 AiError (알림 말) */
    fun dj(prompt: String, taste: List<String>): Mix {
        val t = token() ?: throw AiError("ChatGPT에 다시 로그인해 주세요")
        var m = model(t) ?: throw AiError("쓸 수 있는 ChatGPT 모델을 찾지 못했어요")
        val ask = prompt.trim() + (if (taste.isNotEmpty()) "\n\n(참고: 내가 자주 듣는 가수 — ${taste.joinToString(", ")}. 요청과 맞을 때만 반영)" else "")
        val text: String = try {
            respond(t, m, ask)
        } catch (e: AiError) {
            // 모델이 바뀌었을 수 있음 → 한 번 다시
            if (e.message?.contains("model") != true) throw e
            m = model(t, fresh = true) ?: throw e
            respond(t, m, ask)
        }
        val from = text.indexOf('{')
        val to = text.lastIndexOf('}')
        if (from < 0 || to <= from) throw AiError("AI DJ의 답을 읽지 못했어요. 다시 해 주세요")
        val j = try { JSONObject(text.substring(from, to + 1)) } catch (_: Exception) { throw AiError("AI DJ의 답을 읽지 못했어요. 다시 해 주세요") }
        val a = j.optJSONArray("songs") ?: JSONArray()
        val seen = HashSet<String>()
        val songs = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .mapNotNull { o ->
                val title = o.optString("title").trim()
                val artist = o.optString("artist").trim()
                if (title.isEmpty() || !seen.add("$title|$artist".lowercase())) null else Resolve.song(title, artist)
            }
        if (songs.isEmpty()) throw AiError("AI DJ가 노래를 고르지 못했어요. 다르게 말해 주세요")
        return Mix(j.optString("title").ifBlank { "AI DJ 믹스" }, j.optString("comment"), songs)
    }

    /** Responses API (스트림으로 받음, 저장하지 않음) */
    private fun respond(t: String, model: String, ask: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("instructions", INSTR)
            .put("input", JSONArray().put(JSONObject().put("role", "user").put("content", ask)))
            .put("store", false)
            .put("stream", true)
        val c = Net.open("$API/responses", 120_000)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", "text/event-stream")
            c.setRequestProperty("Authorization", "Bearer $t")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code !in 200..299) {
                val err = c.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                throw AiError(errorText(code, err))
            }
            val sb = StringBuilder()
            var done = false
            c.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val ev = try { JSONObject(data) } catch (_: Exception) { continue }
                    when (ev.optString("type")) {
                        "response.output_text.delta" -> sb.append(ev.optString("delta"))
                        "response.completed" -> {
                            done = true
                        }
                        "response.failed", "response.incomplete", "error" -> {
                            val code2 = (findKey(ev, "code") as? String).orEmpty()
                            val msg = (findKey(ev, "message") as? String).orEmpty()
                            throw AiError(errorText(0, "$code2 $msg"))
                        }
                    }
                }
            }
            if (!done && sb.isEmpty()) throw AiError("AI DJ의 답이 중간에 끊겼어요")
            return sb.toString()
        } finally {
            c.disconnect()
        }
    }

    private fun errorText(code: Int, err: String): String = when {
        err.contains("usage_limit") || err.contains("usage_unavailable") -> "ChatGPT 요금제 사용량을 다 써서 지금은 AI DJ를 쓸 수 없어요"
        code == 401 -> {
            sp.edit().remove("access").apply()
            "ChatGPT에 다시 로그인해 주세요"
        }
        err.contains("model") -> "model: 이 모델을 쓸 수 없어요"
        code == 429 -> "ChatGPT가 바빠요. 잠시 뒤에 다시 해 주세요"
        else -> "AI DJ가 답하지 못했어요" + (if (code > 0) " ($code)" else "")
    }
}
