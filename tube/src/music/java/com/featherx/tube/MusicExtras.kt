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
    /** 유튜브 뮤직 안드로이드 앱 — 가사를 시간과 함께 줌 */
    private const val APP_VER = "7.21.50"

    fun call(endpoint: String, extra: JSONObject, app: Boolean = false): JSONObject? {
        val client = if (app) {
            JSONObject().put("clientName", "ANDROID_MUSIC").put("clientVersion", APP_VER).put("androidSdkVersion", 34).put("hl", "ko").put("gl", "KR")
        } else {
            JSONObject().put("clientName", "WEB_REMIX").put("clientVersion", VER).put("hl", "ko").put("gl", "KR")
        }
        val body = extra.put("context", JSONObject().put("client", client))
        val headers = if (app) {
            mapOf("User-Agent" to "com.google.android.apps.youtube.music/$APP_VER (Linux; U; Android 14) gzip", "X-YouTube-Client-Name" to "21", "X-YouTube-Client-Version" to APP_VER)
        } else {
            mapOf("Origin" to "https://music.youtube.com", "Referer" to "https://music.youtube.com/", "X-YouTube-Client-Name" to "67", "X-YouTube-Client-Version" to VER)
        }
        val r = Net.postJson("https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false", body.toString(), headers) ?: return null
        return try { JSONObject(r) } catch (_: Exception) { null }
    }
}

/** 국내 음원 사이트에 물을 때 머리글 */
private val PC = mapOf(
    "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
    "Accept-Language" to "ko-KR,ko;q=0.9",
)

/** HTML 조각 → 글 (주석·태그 빼고) */
private fun clean(s: String): String =
    Html.fromHtml(s.replace(Regex("<!--[\\s\\S]*?-->"), "").replace(Regex("<[^>]+>"), " "), Html.FROM_HTML_MODE_LEGACY).toString()
        .replace('\u00a0', ' ').replace(Regex("\\s+"), " ").trim()

/** '03:27' → 207초 */
private fun secs(t: String): Long {
    val p = t.trim().split(":").mapNotNull { it.trim().toLongOrNull() }
    return when (p.size) {
        2 -> p[0] * 60 + p[1]
        3 -> p[0] * 3600 + p[1] * 60 + p[2]
        else -> -1
    }
}

/**
 * 가사 — 시간이 붙은 가사(따라 흐르는 가사)를 먼저, 가벼운 곳부터
 * 1. 지니 (차트에서 온 곡이라 곡 번호를 알 때 — 1~2KB)
 * 2. 유튜브 뮤직 앱 가사 (LyricFind·Musixmatch, 재생하는 곡 그대로 — 시간 붙음)
 * 3. 지니 검색 → 지니 가사 (국내 곡 대부분 시간 붙음)
 * 4. LRCLIB (누구나 올리는 공개 가사 모음 — 해외 곡)
 * 5. 시간 없는 가사: 유튜브 뮤직 → 멜론
 * 한 번 받은 가사는 폰에 기억 (못 찾은 기록은 사흘만)
 */
object Lyrics {
    class Line(val ms: Long, val text: String)
    class Result(val lines: List<Line>, val synced: Boolean, val source: String)

    private val mem = LruCache<String, Result>(30)
    private var dir: File? = null
    private const val UA = "FeatherMusic/0.1 (https://github.com/knucdragon/feather-android)"

    fun init(c: Context) {
        // 가사 찾는 곳이 늘어서 예전 '못 찾음' 기록은 버림 (한 번만, 백그라운드에서)
        val old = File(c.cacheDir, "lyrics")
        if (old.exists()) Yt.io.execute { old.deleteRecursively() }
        dir = File(c.cacheDir, "lyrics2").apply { mkdirs() }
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
        val ex = Resolve.extra(v.id)
        val genieId = Regex("g(\\d+)").find(ex)?.groupValues?.get(1)
        val melonId = Regex("m(\\d+)").find(ex)?.groupValues?.get(1)
        var r: Result? = genieId?.let { genie(it) }
        var plain: Result? = null
        if (r == null) {
            val y = try { ytm(v.id) } catch (_: Throwable) { null }
            if (y?.synced == true) r = y else plain = y
        }
        if (r == null) r = try { genieSearch(track, artist) } catch (_: Throwable) { null }
        if (r == null) r = lrclib(track, artist, durSec)?.takeIf { it.synced || plain == null }
        if (r == null) r = plain ?: melonId?.let { melon(it) }
        android.util.Log.d("tube-lyrics", "$track / $artist → ${r?.let { "${it.source} ${it.lines.size}줄 ${if (it.synced) "시간 있음" else "시간 없음"}" } ?: "없음"}")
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

    // ── 지니: 곡 번호 → 시간 붙은 가사 ('밀리초': '가사 한 줄') ──
    private fun genie(id: String): Result? {
        val (_, body) = Http.get("https://dn.genie.co.kr/app/purchase/get_msl.asp?songid=$id&callback=GenieCallBack", PC + ("Referer" to "https://www.genie.co.kr/"), 1 shl 20)
        body ?: return null
        val a = body.indexOf('{')
        val b = body.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        val o = try { JSONObject(body.substring(a, b + 1)) } catch (_: Exception) { return null }
        val lines = ArrayList<Line>()
        val it = o.keys()
        while (it.hasNext()) {
            val k = it.next()
            val ms = k.toLongOrNull() ?: continue
            lines += Line(ms, clean(o.optString(k)))
        }
        if (lines.size < 3) return null
        return Result(lines.sortedBy { it.ms }, true, "지니")
    }

    /** 지니에서 곡 찾기 → 시간 붙은 가사 */
    private fun genieSearch(track: String, artist: String): Result? {
        if (track.isBlank()) return null
        val (_, html) = Http.get("https://www.genie.co.kr/search/searchSong?query=" + Http.enc("$track $artist".trim()), PC + ("Referer" to "https://www.genie.co.kr/"))
        html ?: return null
        val rows = html.split("<tr class=\"list\"").drop(1).take(8).mapNotNull { r ->
            val b = r.substringBefore("</tr>")
            val sid = Regex("songid=\"(\\d+)\"").find(b)?.groupValues?.get(1) ?: return@mapNotNull null
            // 제목 칸 안에는 'TITLE'(타이틀곡) 표시가 들어 있어 빼고 읽음
            val t = Regex("class=\"title ellipsis\"[^>]*>([\\s\\S]*?)</a>").find(b)?.groupValues?.get(1)
                ?.replace(Regex("<span class=\"icon[^\"]*\">[^<]*</span>"), " ")?.let { clean(it) } ?: return@mapNotNull null
            val a = Regex("class=\"artist ellipsis\"[^>]*>([\\s\\S]*?)</a>").find(b)?.groupValues?.get(1)?.let { clean(it) }.orEmpty()
            Triple(sid, t, a)
        }
        val p = Match.pick(track, artist, -1, rows.map { Match.Cand(it.second, it.third, -1) })
        return rows.getOrNull(p.index)?.let { genie(it.first) }
    }

    /** 멜론 (곡 번호를 알 때) — 시간 없는 가사 */
    private fun melon(id: String): Result? {
        val (_, body) = Http.get("https://www.melon.com/song/lyricInfo.json?songId=$id", PC + ("Referer" to "https://www.melon.com/"), 1 shl 20)
        val lyric = try { JSONObject(body ?: return null).optString("lyric") } catch (_: Exception) { return null }
        if (lyric.isBlank()) return null
        return Result(lyric.split(Regex("(?i)<br\\s*/?>")).map { Line(-1, clean(it)) }, false, "멜론")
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

    /**
     * 유튜브 뮤직 가사: 곡의 가사 번호(MPLY…)를 찾아, 유튜브 뮤직 안드로이드 앱 방식으로 받으면 시간이 붙어 옴
     * 시간이 없으면 시간 없는 가사로
     */
    private fun ytm(id: String): Result? {
        if (id.length != 11) return null
        val next = Ytm.call("next", JSONObject().put("videoId", id)) ?: return null
        val bid = Regex("\"browseId\":\"(MPLY[^\"]+)\"").find(next.toString())?.groupValues?.get(1) ?: return null
        Ytm.call("browse", JSONObject().put("browseId", bid), app = true)?.let { j ->
            val data = findKey(j, "timedLyricsData") as? JSONArray
            if (data != null && data.length() >= 3) {
                val src = (findKey(j, "sourceMessage") as? String).orEmpty().removePrefix("출처:").removePrefix("Source:").trim().ifBlank { "유튜브 뮤직" }
                val timed = (0 until data.length()).mapNotNull { k ->
                    val o = data.optJSONObject(k) ?: return@mapNotNull null
                    val ms = o.optJSONObject("cueRange")?.optString("startTimeMilliseconds")?.toLongOrNull()
                    Line(ms ?: -1, o.optString("lyricLine"))
                }
                if (timed.all { it.ms >= 0 }) return Result(timed.sortedBy { it.ms }, true, src)
                return Result(timed.map { Line(-1, it.text) }, false, src)
            }
        }
        val br = Ytm.call("browse", JSONObject().put("browseId", bid)) ?: return null
        val shelf = findKey(br, "musicDescriptionShelfRenderer") as? JSONObject ?: return null
        val text = runsText(shelf.optJSONObject("description"))
        if (text.isBlank()) return null
        val src = runsText(shelf.optJSONObject("footer")).removePrefix("출처:").removePrefix("Source:").trim().ifBlank { "유튜브 뮤직" }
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
 * 인기 차트 TOP100 (공개된 차트 페이지·목록을 읽음 — 로그인 없음)
 * - 멜론 TOP100(24시간+1시간) · 지니 실시간 · 벅스 실시간 · FLO 24시간 · 스포티파이 한국 일간(kworb 집계) · 애플 뮤직 한국 인기곡 · 유튜브 뮤직 한국 인기곡(주간)
 * - 깃털 종합: 위 7개 차트를 이용자 수만큼 반영해 다시 매긴 TOP100 (Match.score)
 * 곡은 틀 차례가 오면 유튜브 뮤직에서 찾음 · 차트마다 정한 시간 동안은 다시 받지 않음 (폰에 기억)
 */
object Charts {
    class Entry(val rank: Int, val v: Vid, val change: String, val ranks: Map<String, Int> = emptyMap(), val score: Double = -1.0)
    class Kind(val key: String, val name: String, val about: String)

    val KINDS = listOf(
        Kind("all", "깃털 종합", "7개 차트를 이용자 수만큼 반영해 다시 매김"),
        Kind("melon", "멜론", "TOP100 · 24시간+1시간 · 매시 갱신"),
        Kind("genie", "지니", "실시간 TOP200 중 100위 · 매시 갱신"),
        Kind("bugs", "벅스", "실시간 · 매시 갱신"),
        Kind("flo", "FLO", "24시간 집계 · 매시 갱신"),
        Kind("spotify", "스포티파이", "한국 일간 · 하루 한 번 (kworb 집계)"),
        Kind("apple", "애플 뮤직", "한국 인기곡 · 매일 오후 4~5시"),
        Kind("youtube", "유튜브 뮤직", "한국 인기곡 TOP100 · 매주 월요일 새벽"),
    )

    /** 키즈 모드: 동요 차트 (멜론 '어린이/태교'·지니 '동요/태교' 일간) */
    val KIDS_KINDS = listOf(
        Kind("kall", "동요 종합", "멜론·지니 동요 차트를 이용자 수만큼 반영해 다시 매김"),
        Kind("kmelon", "멜론 동요", "어린이/태교 일간 TOP100 · 하루 한 번"),
        Kind("kgenie", "지니 동요", "동요/태교 일간 TOP100 · 하루 한 번"),
    )

    /** 멜론 장르 일간 TOP100 (오토 '장르' 탭) */
    val GENRE_KINDS = listOf(
        "0100" to "발라드", "0200" to "댄스", "0300" to "랩/힙합", "0400" to "R&B/Soul", "0500" to "인디",
        "0600" to "록/메탈", "0700" to "트로트", "0800" to "포크/블루스", "0900" to "POP", "1500" to "OST",
    ).map { (c, n) -> Kind("mg$c", n, "멜론 $n 일간 TOP100 · 하루 한 번") }

    /** 종합차트에 넣는 차트 (국내 차트를 앞에 — 한글 제목·가수 이름이 먼저 자리 잡게) */
    val SOURCES = listOf("melon", "genie", "flo", "bugs", "apple", "spotify", "youtube")
    val KIDS_SOURCES = listOf("kmelon", "kgenie")

    /** 지금 보여 줄 차트 종류 (키즈 모드면 동요 차트만) */
    fun kinds(): List<Kind> = if (Prefs.mKids) KIDS_KINDS else KINDS

    /** 종합 차트 이름 */
    fun allKey(): String = if (Prefs.mKids) "kall" else "all"

    fun name(kind: String): String = (KINDS + KIDS_KINDS + GENRE_KINDS).firstOrNull { it.key == kind }?.name ?: kind
    fun about(kind: String): String = (KINDS + KIDS_KINDS + GENRE_KINDS).firstOrNull { it.key == kind }?.about.orEmpty()

    /** 동요 차트의 바탕 차트 (무게·차트별 순위 표시는 멜론·지니로) */
    private fun base(k: String) = when (k) {
        "kmelon" -> "melon"
        "kgenie" -> "genie"
        else -> k
    }

    /**
     * 받아 둔 차트: 받은 때 · 차트에 적힌 기준 시각 · 곡들
     * (종합은 basis 대신 src에 그때 넣은 차트들)
     */
    class Snap(val at: Long, val basis: Long, val list: List<Entry>, val src: String = "")

    private var dir: File? = null
    private val mem = java.util.concurrent.ConcurrentHashMap<String, Snap>()
    /** 받는 동안 사이트에서 읽은 기준 시각 */
    private val seenBasis = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** 못 받은 때 (15분 동안은 다시 두드리지 않음) */
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val pool = java.util.concurrent.Executors.newFixedThreadPool(3) { r -> Thread(r, "tube-chart").apply { isDaemon = true } }

    fun init(c: Context) {
        dir = File(c.cacheDir, "charts").apply { mkdirs() }
    }

    /** 기억해 둔 차트 (오래돼도) — 화면 스레드 OK */
    fun cached(kind: String): List<Entry> = snap(kind)?.list.orEmpty()

    /** 받은 때·기준 시각 — 화면 스레드 OK */
    fun snap(kind: String): Snap? = mem[kind] ?: readDisk(kind)?.also { mem[kind] = it }

    /** 화면에 보일 기준 ('22:00 기준 · 3분 전 받음') */
    fun stamp(kind: String): String {
        val now = System.currentTimeMillis()
        if (kind == "all" || kind == "kall") {
            val s = snap(kind) ?: return ""
            val src = s.src.split(',').filter { it.isNotEmpty() }
            return (if (kind == "all") SOURCES else KIDS_SOURCES).filter { it in src }.joinToString(" · ") { k ->
                val x = snap(k)
                name(k) + " " + ChartClock.shortText(k, x?.basis ?: 0, x?.at ?: 0, now)
            } + " · " + ChartClock.ago(s.at, now).removeSuffix(" 받음") + " 계산"
        }
        val s = snap(kind) ?: return ""
        return listOf(ChartClock.basisText(kind, s.basis, s.at, now), ChartClock.ago(s.at, now)).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** 사이트가 새 순위를 냈을 때인지 (설정 '차트 새로 받기'에 따라) */
    private fun due(kind: String, s: Snap?): Boolean {
        val now = System.currentTimeMillis()
        failedAt[kind]?.let { if (now - it < 15 * 60_000L) return false }
        if (s == null || s.list.isEmpty()) return true
        val saver = Prefs.mChartSaver && !Net.unmetered()
        return ChartClock.due(kind, Prefs.mChartRefresh, saver, s.at, s.basis, now)
    }

    private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /**
     * 백그라운드에서만 — 같은 차트를 두 곳에서 동시에 물으면 한 번만 받음
     * @param force ↻ 새로 받기 (1분 안에 또 누르면 기억해 둔 것)
     */
    fun get(kind: String, force: Boolean = false): List<Entry> {
        if (kind == "all") return synchronized(locks.getOrPut(kind) { Any() }) { combined("all", SOURCES, force) }
        if (kind == "kall") return synchronized(locks.getOrPut(kind) { Any() }) { combined("kall", KIDS_SOURCES, force) }
        val s = snap(kind)
        if (!force && !due(kind, s)) return s?.list.orEmpty()
        return synchronized(locks.getOrPut(kind) { Any() }) {
            val again = snap(kind)
            val recent = again != null && again.list.isNotEmpty() && System.currentTimeMillis() - again.at < 60_000L
            if ((force && recent) || (!force && !due(kind, again))) again?.list.orEmpty() else load(kind, again)
        }
    }

    private fun load(kind: String, have: Snap?): List<Entry> {
        val now = System.currentTimeMillis()
        seenBasis.remove(kind)
        val l = try {
            if (kind.startsWith("mg")) melon("https://www.melon.com/chart/day/index.htm?classCd=GN" + kind.removePrefix("mg"), kind)
            else when (kind) {
                "melon" -> melon()
                "genie" -> genie()
                "bugs" -> bugs()
                "flo" -> flo()
                "spotify" -> spotify()
                "apple" -> apple()
                "youtube" -> youtube()
                "kmelon" -> melon("https://www.melon.com/chart/day/index.htm?classCd=GN2200", "kmelon")
                "kgenie" -> genie("kgenie") { pg -> "https://www.genie.co.kr/chart/genre?ditc=D&genrecode=M0900&pg=$pg" }
                else -> emptyList()
            }
        } catch (e: Throwable) {
            android.util.Log.w("tube-chart", "$kind 실패", e)
            emptyList()
        }
        // 폰 시계보다 앞선 기준은 믿지 않음 (시계가 틀린 폰)
        val basis = (seenBasis[kind] ?: 0L).takeIf { it <= now + 10 * 60_000L } ?: 0L
        android.util.Log.d(
            "tube-chart",
            "$kind ${l.size}곡 ${System.currentTimeMillis() - now}ms 기준 ${ChartClock.basisText(kind, basis, now, now)}: " +
                l.take(3).joinToString(" | ") { "${it.rank} ${it.v.title} / ${it.v.channel} ${it.change}" },
        )
        if (l.isEmpty()) {
            failedAt[kind] = now
            return have?.list.orEmpty()
        }
        failedAt.remove(kind)
        val s = Snap(now, basis, l)
        mem[kind] = s
        writeDisk(kind, s)
        return l
    }

    // ── 깃털 종합: 7개 차트를 같은 곡끼리 묶어 점수를 매김 (Match.group·Match.score) ──
    // 인터넷에서 받지 않음 — 차트가 하나라도 새로 오면 폰에서 다시 셈
    // 동요 종합(kall)은 멜론·지니 동요 차트로 같은 방법 (차트 하나만 와도 셈)
    private fun combined(key: String, sources: List<String>, force: Boolean): List<Entry> {
        val futures = sources.map { k -> k to pool.submit<List<Entry>> { get(k, force) } }
        val got = futures.associate { (k, f) -> k to (try { f.get(45, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Throwable) { emptyList() }) }
        val loaded = got.filterValues { it.isNotEmpty() }.keys
        val old = snap(key)
        if (loaded.size < (if (key == "kall") 1 else 2)) return old?.list.orEmpty()
        val src = sources.filter { it in loaded }.joinToString(",")
        val newest = loaded.maxOf { snap(it)?.at ?: 0L }
        if (old != null && old.list.isNotEmpty() && old.src == src && old.at >= newest) return old.list
        val lists = sources.filter { it in loaded }.map { k ->
            got.getValue(k).map { e ->
                val (t, a) = if (k == "youtube") Match.videoTitle(e.v.title, e.v.channel) else e.v.title to e.v.channel
                Match.Item(base(k), e.rank, t, a, e.v.duration, e)
            }
        }
        val groups = Match.score(Match.group(lists), loaded.map { base(it) }.toSet()).take(100)
        // 보여 줄 제목·가수는 국내 차트 것 먼저, 앨범아트는 큰 그림을 주는 곳 먼저
        val show = listOf("melon", "genie", "flo", "bugs", "apple", "spotify", "youtube")
        val artOrder = listOf("melon", "flo", "genie", "bugs", "apple", "youtube")
        val vids = groups.map { g ->
            val first = show.firstNotNullOf { g.items[it] }
            val e = first.tag as Entry
            if (g.items.size == 1 && g.items.containsKey("youtube")) return@map e.v.copy(title = first.title, channel = first.artist)
            val art = artOrder.firstNotNullOfOrNull { k -> (g.items[k]?.tag as? Entry)?.v?.thumb?.takeIf { it.isNotEmpty() } }.orEmpty()
            // 곡 길이는 음원 길이를 주는 곳만 (유튜브 차트는 뮤직비디오 길이일 수 있어 뺌)
            val dur = listOf("flo", "spotify").firstNotNullOfOrNull { k -> g.items[k]?.dur?.takeIf { it > 0 } } ?: -1L
            val ex = g.items.values.map { Resolve.extra((it.tag as Entry).v.id) }.filter { it.isNotEmpty() }.joinToString(" ")
            Resolve.song(first.title, first.artist, art, dur, ex)
        }
        val changes = withChange(key, vids)
        val out = groups.mapIndexed { i, g -> Entry(i + 1, vids[i], changes[i].change, g.items.mapValues { it.value.rank }, g.score) }
        val s = Snap(System.currentTimeMillis(), 0L, out, src)
        mem[key] = s
        writeDisk(key, s)
        android.util.Log.d("tube-chart", "$key ${out.size}곡 ($src): " + out.take(3).joinToString(" | ") { "${it.rank} ${it.v.title}" })
        return out
    }

    // ── 멜론 ──
    // 키즈 모드 '멜론 동요'는 일간 어린이/태교 차트 (같은 줄 모양, 기준은 날짜만)
    private fun melon(url: String = "https://www.melon.com/chart/index.htm", key: String = "melon"): List<Entry> {
        val (_, html) = Http.get(url, PC + ("Referer" to "https://www.melon.com/"))
        html ?: return emptyList()
        // 기준 시각: <span class="year">2026.12.23</span> … <span class="hour">19:00</span> (일간은 날짜만)
        val ymd = (Regex("<span class=\"year\">\\s*(\\d{4})\\.(\\d{2})\\.(\\d{2})").find(html)
            ?: Regex("calendar_prid[\\s\\S]{0,600}?(\\d{4})\\.(\\d{2})\\.(\\d{2})").find(html))?.groupValues
        val hh = Regex("<span class=\"hour\">\\s*(\\d{1,2}):00").find(html)?.groupValues?.get(1)?.toIntOrNull()
        if (ymd != null && (hh != null || key != "melon")) seenBasis[key] = ChartClock.kst(ymd[1].toInt(), ymd[2].toInt(), ymd[3].toInt(), hh ?: 0)
        val out = ArrayList<Entry>()
        val rows = html.split("<tr class=\"lst").drop(1)
        for (r in rows) {
            val body = r.substringBefore("</tr>")
            val rank = Regex("<span class=\"rank\\s*\">\\s*(\\d+)\\s*</span>").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val title = Regex("class=\"ellipsis rank01\"[\\s\\S]*?<a[^>]*>([^<]+)</a>").find(body)?.groupValues?.get(1)?.let { clean(it) } ?: continue
            val artBlock = Regex("class=\"ellipsis rank02\"([\\s\\S]*?)</div>").find(body)?.groupValues?.get(1).orEmpty()
            val artist = Regex("<span class=\"checkEllipsis\"[^>]*>([\\s\\S]*?)</span>").find(artBlock)?.groupValues?.get(1)?.let { clean(it) }
                ?: Regex("<a[^>]*>([^<]+)</a>").find(artBlock)?.groupValues?.get(1)?.let { clean(it) }
                ?: ""
            val img = Regex("<img[^>]+src=\"(https://cdnimg\\.melon\\.co\\.kr[^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
            val sid = Regex("data-song-no=\"(\\d+)\"").find(body)?.groupValues?.get(1)
            val tag = Regex("<span[^>]*class=\"rank_wrap\"[^>]*>").find(body)?.value.orEmpty()
            val how = Regex("title=\"([^\"]*)\"").find(tag)?.groupValues?.get(1).orEmpty()
            val change = when {
                how.contains("상승") -> "▲" + (Regex("(\\d+)").find(how)?.value ?: "")
                how.contains("하락") -> "▼" + (Regex("(\\d+)").find(how)?.value ?: "")
                how.contains("진입") -> "NEW"
                else -> "–"
            }
            out += Entry(rank, Resolve.song(title, artist, Yt.bigArt(img, 300), ex = sid?.let { "m$it" }.orEmpty()), change)
            if (out.size >= 100) break
        }
        return out.sortedBy { it.rank }
    }

    // ── 지니 (한 쪽에 50곡 → 두 쪽) ──
    // 키즈 모드 '지니 동요'는 장르 차트 동요/태교 (줄이 <tr class="list rank-1" songId=…>, 기준은 날짜만)
    private fun genie(key: String = "genie", url: (Int) -> String = { pg -> "https://www.genie.co.kr/chart/top200?ditc=D&rtm=Y&pg=$pg" }): List<Entry> {
        val out = ArrayList<Entry>()
        for (pg in 1..2) {
            val (_, html) = Http.get(url(pg), PC + ("Referer" to "https://www.genie.co.kr/chart/top200"))
            html ?: break
            // 기준 시각: 쪽 넘김 주소의 ymd=20261223&hh=19 (장르 차트는 ymd=20261222만)
            if (pg == 1) {
                val g = Regex("ymd=(\\d{4})(\\d{2})(\\d{2})&(?:amp;)?hh=(\\d{1,2})").find(html)?.groupValues
                val d = Regex("ymd=(\\d{4})(\\d{2})(\\d{2})").find(html)?.groupValues
                if (g != null && key == "genie") seenBasis[key] = ChartClock.kst(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt())
                else if (d != null && key != "genie") seenBasis[key] = ChartClock.kst(d[1].toInt(), d[2].toInt(), d[3].toInt(), 0)
            }
            for (r in html.split(Regex("<tr class=\"list[\" ]")).drop(1)) {
                val b = r.substringBefore("</tr>")
                val sid = Regex("(?i)songid=\"(\\d+)\"").find(b)?.groupValues?.get(1) ?: continue
                val rank = Regex("<td class=\"number\">\\s*(\\d+)").find(b)?.groupValues?.get(1)?.toIntOrNull() ?: continue
                val title = Regex("class=\"title ellipsis\"[^>]*>([\\s\\S]*?)</a>").find(b)?.groupValues?.get(1)?.let { clean(it) } ?: continue
                val artist = Regex("class=\"artist ellipsis\"[^>]*>([\\s\\S]*?)</a>").find(b)?.groupValues?.get(1)?.let { clean(it) }.orEmpty()
                val img = Regex("<img[^>]*?\\ssrc=\"((?:https?:)?//image\\.genie\\.co\\.kr[^\"]+)\"").find(b)?.groupValues?.get(1)
                    ?.let { (if (it.startsWith("//")) "https:$it" else it).substringBefore("/dims/") }.orEmpty()
                val ch = Regex("<span class=\"rank-(up|down|new|none)\">\\s*(\\d*)").find(b)?.groupValues
                val change = when (ch?.get(1)) {
                    "up" -> "▲" + ch[2]
                    "down" -> "▼" + ch[2]
                    "new" -> "NEW"
                    else -> "–"
                }
                out += Entry(rank, Resolve.song(title, artist, Yt.bigArt(img, 200), ex = "g$sid"), change)
            }
        }
        return out.distinctBy { it.rank }.sortedBy { it.rank }.take(100)
    }

    // ── 벅스 (해외에서는 막혀 있어 시험 서버에서 확인 못 함 — 국내 폰에서는 열림) ──
    private fun bugs(): List<Entry> {
        val (_, html) = Http.get("https://music.bugs.co.kr/chart/track/realtime/total", PC + ("Referer" to "https://music.bugs.co.kr/"))
        html ?: return emptyList()
        // 기준 시각 (주소에 chartdate=20261223&charthour=19 가 있으면) — 없으면 받은 시각으로
        val cd = Regex("chartdate=(\\d{4})(\\d{2})(\\d{2})").find(html)?.groupValues
        val ch = Regex("charthour=(\\d{1,2})").find(html)?.groupValues?.get(1)?.toIntOrNull()
        if (cd != null && ch != null) seenBasis["bugs"] = ChartClock.kst(cd[1].toInt(), cd[2].toInt(), cd[3].toInt(), ch)
        val out = ArrayList<Entry>()
        for (r in html.split(Regex("<tr[\\s>]")).drop(1)) {
            val b = r.substringBefore("</tr>")
            val tid = Regex("trackid=\"(\\d+)\"").find(b)?.groupValues?.get(1) ?: continue
            val rank = Regex("<div class=\"ranking\">\\s*<strong>(\\d+)</strong>").find(b)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val title = Regex("<p class=\"title\"[^>]*>[\\s\\S]*?<a[^>]*>([\\s\\S]*?)</a>").find(b)?.groupValues?.get(1)?.let { clean(it) } ?: continue
            val artist = Regex("<p class=\"artist\"[^>]*>[\\s\\S]*?<a[^>]*>([\\s\\S]*?)</a>").find(b)?.groupValues?.get(1)?.let { clean(it) }.orEmpty()
            val img = Regex("class=\"thumbnail\"[\\s\\S]*?<img[^>]+src=\"([^\"]+)\"").find(b)?.groupValues?.get(1)?.substringBefore("?").orEmpty()
            val ch = Regex("<p class=\"change\\s+(up|down|new|none)[^\"]*\">[\\s\\S]*?(?:<em>(\\d+)</em>)?").find(b)?.groupValues
            val change = when (ch?.get(1)) {
                "up" -> "▲" + ch[2]
                "down" -> "▼" + ch[2]
                "new" -> "NEW"
                else -> "–"
            }
            out += Entry(rank, Resolve.song(title, artist, Yt.bigArt(img, 200), ex = "b$tid"), change)
            if (out.size >= 100) break
        }
        return out.distinctBy { it.rank }.sortedBy { it.rank }
    }

    // ── FLO (공개 목록 JSON — 곡 길이도 줌) ──
    private fun flo(): List<Entry> {
        val h = PC + mapOf("Referer" to "https://www.music-flo.com/browse", "Accept" to "application/json")
        val body = Http.get("https://www.music-flo.com/api/meta/v1/chart/track/1?size=100", h).second
            ?: Http.get("https://www.music-flo.com/api/display/v1/browser/chart/1/track/list?size=100", h).second
            ?: return emptyList()
        val data = JSONObject(body).optJSONObject("data") ?: return emptyList()
        val tl = data.optJSONArray("trackList") ?: return emptyList()
        // 기준 시각: updateDateTime '2026-12-23 19:01:05' + basedOnUpdate '19시 기준'
        Regex("(\\d{4})-(\\d{2})-(\\d{2}) (\\d{2}):").find(data.optString("updateDateTime"))?.groupValues?.let { g ->
            val h = Regex("(\\d{1,2})시").find(data.optString("basedOnUpdate"))?.groupValues?.get(1)?.toIntOrNull() ?: g[4].toInt()
            // 밤 0시에 '23시 기준'을 올리면 전날 23시
            val b = ChartClock.kst(g[1].toInt(), g[2].toInt(), g[3].toInt(), h)
            seenBasis["flo"] = if (h > g[4].toInt()) b - 24 * 3_600_000L else b
        }
        val out = ArrayList<Entry>()
        for (i in 0 until minOf(100, tl.length())) {
            val t = tl.optJSONObject(i) ?: continue
            val title = t.optString("name").trim()
            if (title.isEmpty()) continue
            val artist = t.optJSONObject("representationArtist")?.optString("name").orEmpty()
            val imgs = t.optJSONObject("album")?.optJSONArray("imgList")
            val img = (0 until (imgs?.length() ?: 0)).mapNotNull { imgs?.optJSONObject(it) }.let { l ->
                (l.firstOrNull { it.optInt("size") == 200 } ?: l.lastOrNull())?.optString("url")
            }.orEmpty()
            val rk = t.optJSONObject("rank")
            val badge = rk?.optInt("rankBadge") ?: 0
            val change = when {
                rk?.optString("newYn") == "Y" -> "NEW"
                badge > 0 -> "▲$badge"
                badge < 0 -> "▼${-badge}"
                else -> "–"
            }
            out += Entry(i + 1, Resolve.song(title, artist, img, dur = secs(t.optString("playTime"))), change)
        }
        return out
    }

    // ── 스포티파이: kworb.net의 한국 일간 차트 (스포티파이 공식 차트는 로그인 필요) + 공식 'Top 50 - South Korea'에서 곡 길이 ──
    private fun spotify(): List<Entry> {
        val html = Http.get("https://kworb.net/spotify/country/kr_daily.html", PC).second ?: return emptyList()
        // 기준 날짜: 'Spotify Daily Chart - South Korea - 2026/12/21'
        Regex("South Korea - (\\d{4})/(\\d{2})/(\\d{2})").find(html)?.groupValues?.let { g ->
            seenBasis["spotify"] = ChartClock.utcDay(g[1].toInt(), g[2].toInt(), g[3].toInt())
        }
        val durs = HashMap<String, Long>()
        val durByTitle = HashMap<String, Long>()
        try {
            val emb = Http.get("https://open.spotify.com/embed/playlist/37i9dQZEVXbNxXF4SkHj9F", PC).second.orEmpty()
            val m = Regex("<script id=\"__NEXT_DATA__\"[^>]*>([\\s\\S]*?)</script>").find(emb)
            if (m != null) {
                val tl = (findKey(JSONObject(m.groupValues[1]), "trackList") as? JSONArray) ?: JSONArray()
                for (k in 0 until tl.length()) {
                    val t = tl.optJSONObject(k) ?: continue
                    val d = t.optLong("duration") / 1000
                    if (d <= 0) continue
                    durs[t.optString("uri").substringAfterLast(':')] = d
                    Match.titleKeys(t.optString("title")).firstOrNull()?.let { durByTitle[it] = d }
                }
            }
        } catch (_: Throwable) {
        }
        val out = ArrayList<Entry>()
        for (row in Regex("<tr[^>]*>([\\s\\S]*?)</tr>").findAll(html)) {
            val tds = Regex("<td[^>]*>([\\s\\S]*?)</td>").findAll(row.groupValues[1]).map { it.groupValues[1] }.toList()
            if (tds.size < 3) continue
            val rank = tds[0].trim().toIntOrNull() ?: continue
            val cell = tds[2]
            val tr = Regex("<a href=\"\\.\\./track/([^\".]+)\\.html\">([\\s\\S]*?)</a>").find(cell) ?: continue
            val artists = Regex("<a href=\"\\.\\./artist/[^\"]+\">([\\s\\S]*?)</a>").findAll(cell.substring(0, tr.range.first)).map { clean(it.groupValues[1]) }.toList()
            val title = clean(tr.groupValues[2])
            val d: Long = durs[tr.groupValues[1]] ?: Match.titleKeys(title).firstOrNull()?.let { durByTitle[it] } ?: -1L
            val c = clean(tds[1])
            val change = when {
                c.startsWith("+") -> "▲" + c.drop(1)
                c.startsWith("-") -> "▼" + c.drop(1)
                c.equals("NEW", true) || c.equals("RE", true) -> "NEW"
                else -> "–"
            }
            out += Entry(rank, Resolve.song(title, artists.joinToString(", "), "", dur = d), change)
            if (out.size >= 100) break
        }
        return borrowArt(out)
    }

    // ── 애플 뮤직: 애플이 공개하는 한국 '인기곡' 목록 (JSON) ──
    private fun apple(): List<Entry> {
        val body = Http.get("https://rss.applemarketingtools.com/api/v2/kr/music/most-played/100/songs.json", PC).second ?: return emptyList()
        val a = JSONObject(body).optJSONObject("feed")?.optJSONArray("results") ?: return emptyList()
        seenBasis["apple"] = ChartClock.appleBasis(System.currentTimeMillis())
        val l = (0 until minOf(100, a.length())).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Resolve.song(o.optString("name"), o.optString("artistName"), Yt.bigArt(o.optString("artworkUrl100"), 200))
        }
        return withChange("apple", l)
    }

    /** 오르내림을 알려 주지 않는 차트: 지난번 순위와 비교 (순위가 바뀐 때만 '지난번'을 바꿈) */
    private fun withChange(kind: String, l: List<Vid>, key: (Vid) -> String = { Match.norm(it.title) + "|" + Match.norm(it.channel) }): List<Entry> {
        val keys = l.map(key)
        val prev = Prefs.str("m_${kind}_prev").split("\n").filter { it.isNotEmpty() }
        val out = l.mapIndexed { i, v ->
            val before = prev.indexOf(keys[i])
            val change = when {
                prev.isEmpty() -> "–"
                before < 0 -> "NEW"
                before > i -> "▲${before - i}"
                before < i -> "▼${i - before}"
                else -> "–"
            }
            Entry(i + 1, v, change)
        }
        val now = keys.joinToString("\n")
        if (Prefs.str("m_${kind}_now") != now) {
            Prefs.putStr("m_${kind}_prev", Prefs.str("m_${kind}_now").ifEmpty { now })
            Prefs.putStr("m_${kind}_now", now)
        }
        return out
    }

    /** 앨범아트를 안 주는 차트(스포티파이)는 다른 차트에 있는 같은 곡의 그림을 빌림 (인터넷 안 씀) */
    private fun borrowArt(l: List<Entry>): List<Entry> {
        val pool = listOf("melon", "flo", "genie", "apple").flatMap { cached(it) }.filter { it.v.thumb.isNotEmpty() }
        if (pool.isEmpty()) return l
        val byTitle = HashMap<String, MutableList<Vid>>()
        pool.forEach { e -> Match.titleKeys(e.v.title).forEach { k -> byTitle.getOrPut(k) { ArrayList() } += e.v } }
        return l.map { e ->
            if (e.v.thumb.isNotEmpty()) return@map e
            val ak = Match.artistKeys(e.v.channel)
            val hit = Match.titleKeys(e.v.title).flatMap { byTitle[it].orEmpty() }.firstOrNull { Match.artistSim(ak, Match.artistKeys(it.channel)) >= 0.8 }
            if (hit == null) e else Entry(e.rank, e.v.copy(thumb = hit.thumb), e.change, e.ranks, e.score)
        }
    }

    // ── 유튜브 뮤직 ──
    private const val YT_CHART = "PL4fGSI1pDJn6jXS_Tv_N9B8Z0HTRVJE0m"

    private fun youtube(): List<Entry> {
        val id = Prefs.str("m_ytchart_id2").ifEmpty { YT_CHART }
        // 유튜브 뮤직 화면 그대로 받으면 한글 제목·가수·길이가 옴, 안 되면 유튜브 재생목록으로
        var l = try { ytmPlaylist(id) } catch (_: Throwable) { emptyList() }
        if (l.isEmpty()) l = Yt.playlist(id)
        if (l.isEmpty()) {
            val found = chartPlaylist()
            if (found != null && found != id) l = try { ytmPlaylist(found) } catch (_: Throwable) { emptyList() }.ifEmpty { Yt.playlist(found) }
        }
        if (l.isEmpty()) return emptyList()
        seenBasis["youtube"] = ChartClock.youtubeLatest(System.currentTimeMillis())
        return withChange("yt2", l.take(100)) { it.id }
    }

    /** 유튜브 뮤직 재생목록 화면 (WEB_REMIX) → 곡들 */
    private fun ytmPlaylist(id: String): List<Vid> {
        val j = Ytm.call("browse", JSONObject().put("browseId", "VL$id")) ?: return emptyList()
        val out = ArrayList<Vid>()
        fun walk(o: Any?) {
            when (o) {
                is JSONObject -> {
                    val r = o.optJSONObject("musicResponsiveListItemRenderer")
                    if (r != null) {
                        item(r)?.let { out += it }
                        return
                    }
                    val it = o.keys()
                    while (it.hasNext()) walk(o.opt(it.next()))
                }
                is JSONArray -> for (i in 0 until o.length()) walk(o.opt(i))
            }
        }
        walk(j)
        return out.distinctBy { it.id }
    }

    private fun item(r: JSONObject): Vid? {
        val flex = r.optJSONArray("flexColumns") ?: return null
        fun col(i: Int): JSONObject? = flex.optJSONObject(i)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")
        val title = runsText(col(0)).trim().ifEmpty { return null }
        val vid = (findKey(col(0), "videoId") ?: findKey(r.optJSONObject("overlay"), "videoId") ?: findKey(r, "videoId")) as? String ?: return null
        if (vid.length != 11) return null
        val artist = runsText(col(1)).substringBefore(" • ").trim()
        val fixed = r.optJSONArray("fixedColumns")?.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")?.optJSONObject("text")
        val dur = secs(runsText(fixed))
        val thumbs = findKey(r.optJSONObject("thumbnail"), "thumbnails") as? JSONArray
        val thumb = thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
        return Vid(vid, title, artist, thumb = thumb, duration = dur)
    }

    /** '인기곡 TOP 100: 대한민국' 재생목록 ID 찾기 (기본 ID가 안 될 때만, 일주일 기억) */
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

    private fun readDisk(kind: String): Snap? = try {
        val f = File(dir ?: return null, "$kind.json")
        if (!f.exists()) {
            null
        } else {
            val j = JSONObject(f.readText())
            val a = j.getJSONArray("e")
            Snap(
                j.getLong("at"),
                j.optLong("b"),
                (0 until a.length()).mapNotNull { k ->
                    val e = a.getJSONObject(k)
                    Vid.of(e.getJSONObject("v"))?.let { v ->
                        e.optString("x").takeIf { it.isNotEmpty() }?.let { Resolve.note(v.id, it) }
                        val rk = e.optJSONObject("k")
                        val ranks = HashMap<String, Int>()
                        rk?.keys()?.forEach { key -> ranks[key] = rk.optInt(key) }
                        Entry(e.getInt("r"), v, e.optString("c", "–"), ranks, e.optDouble("s", -1.0))
                    }
                },
                j.optString("src"),
            )
        }
    } catch (_: Exception) {
        null
    }

    private fun writeDisk(kind: String, s: Snap) {
        try {
            val a = JSONArray()
            s.list.forEach { e ->
                val o = JSONObject().put("r", e.rank).put("c", e.change).put("v", e.v.json())
                Resolve.extra(e.v.id).takeIf { it.isNotEmpty() }?.let { o.put("x", it) }
                if (e.ranks.isNotEmpty()) o.put("k", JSONObject().also { k -> e.ranks.forEach { (src, r) -> k.put(src, r) } })
                if (e.score >= 0) o.put("s", e.score)
                a.put(o)
            }
            File(dir ?: return, "$kind.json").writeText(JSONObject().put("at", s.at).put("b", s.basis).put("src", s.src).put("e", a).toString())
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
        sp.edit().remove("access").remove("refresh").remove("exp").remove("email").remove("model").remove("idt").apply()
    }

    @Volatile
    private var pending: ServerSocket? = null

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }

    /**
     * 설치마다 하나 (ChatGPT가 이 폰의 깃털뮤직을 알아보게) — 'urn:uuid:<UUID>' 형식이어야 받아 줌
     * (0.1.1.33까지는 UUID만 보내 'Invalid authorize request · ext_agent_host_id'로 막힘 → 같은 UUID에 앞머리만 붙여 그대로 씀)
     */
    private fun hostId(): String {
        val old = sp.getString("host", null).orEmpty().trim()
        if (old.startsWith("urn:uuid:") || old.startsWith("urn:ietf:params:oauth:jwk-thumbprint:") || old.startsWith("did:key:")) return old
        val id = "urn:uuid:" + (if (UUID_RE.matches(old)) old.lowercase() else UUID.randomUUID().toString())
        sp.edit().putString("host", id).apply()
        return id
    }

    private val UUID_RE = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    /**
     * 로그인 시작 (화면 스레드) — 결과는 화면 스레드로 done(성공, 알림 말)
     */
    fun login(a: Activity, done: (Boolean, String) -> Unit) {
        // 앞서 열어 둔 받는 곳은 닫음 (다시 누른 경우 — 1455 자리를 비움)
        pending?.let { try { it.close() } catch (_: Exception) {} }
        // 받는 곳: OpenAI 안내대로 127.0.0.1:1455 먼저, 쓰고 있으면 빈 자리 (주소는 숫자만 바뀌어도 됨)
        val lo = InetAddress.getByName("127.0.0.1")
        val server = try { ServerSocket(1455, 4, lo) } catch (_: Exception) {
            try { ServerSocket(0, 4, lo) } catch (e: Exception) {
                done(false, "로그인 준비를 하지 못했어요")
                return
            }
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
        if (saved.isEmpty()) {
            b.appendQueryParameter("agent_name_hint", "깃털뮤직")
        } else {
            // 다시 로그인: 지난번 계정 알려 줌 (주소는 기록에 남기지 않음)
            if (email().isNotEmpty()) b.appendQueryParameter("login_hint", email())
            sp.getString("idt", "").orEmpty().takeIf { it.isNotEmpty() }?.let { b.appendQueryParameter("id_token_hint", it) }
        }
        pending = server
        Thread {
            val r = waitCallback(server, state)
            // 새로 로그인을 시작해 닫힌 것이면 알리지 않음
            if (r == null && pending !== server) return@Thread
            if (pending === server) pending = null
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
            pending = null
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
        j.optString("id_token").takeIf { it.isNotEmpty() }?.let { sp.edit().putString("idt", it).apply() }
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
