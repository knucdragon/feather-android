package com.featherx.tube

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * 라디오 '지금 나오는 곡' — 방송사가 자기 앱·누리집에 실시간으로 내주는 선곡 정보
 * - MBC: 미니(mini) 앱이 15초마다 보는 '지금 곡' (곡을 자동으로 알아봄 — 곡이 나올 때만 있고 말할 때는 비어 있음)
 * - SBS: 고릴라·프로그램 누리집의 오늘 선곡표 (곡이 시작하면 바로 올라옴, 앨범 그림 있음)
 * - KBS·CBS·EBS 등은 실시간 선곡 정보를 내주지 않음 (방송이 끝난 뒤 게시판 선곡표뿐)
 * - 듣고 있는 방송 하나만, 재생 중일 때만 봄 (MBC 20초·SBS 40초마다, 못 받으면 1분 뒤)
 * - 들으면서 나온 곡은 '라디오에서 나온 곡'으로 남김 (최근 100곡 — 나중에 찾아 듣기)
 */
object RadioSong {
    class Song(val sid: String, val title: String, val artist: String, val image: String?, val start: Long, val end: Long, val prog: String?) {
        /** 예: 아틀란티스 소녀 · 보아 */
        fun line(): String = if (artist.isEmpty()) title else "$title · $artist"
        /** 그림 (없으면 방송 그림, 주변에서 찾은 곡은 빈칸) */
        fun art(): String = image ?: if (sid == AROUND) "" else Radio.ART + sid
        fun key(): String = "$title|$artist".lowercase()
    }

    private val KST: ZoneId = ZoneId.of("Asia/Seoul")
    /** MBC '지금 곡'의 채널 이름 (방송 ID → 받은 값) */
    private val MBC = mapOf("mbc-sfm" to listOf("STFM", "SFM"), "mbc-fm4u" to listOf("FM4U", "MFM"), "mbc-chm" to listOf("CHAM", "CHM"))
    private val SBS = setOf("sbs-power", "sbs-love", "sbs-gorilla")
    private const val HIST_MAX = 100

    /** 곡이 바뀌면 (메인 스레드) */
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor(PlayLog.threads("radio-song"))
    @Volatile private var watching: String? = null
    @Volatile private var cur: Song? = null
    private var gen = 0
    private var lastFail = ""
    /** SBS: 지금 프로그램 번호를 아직 모름 (io 스레드에서만) */
    @Volatile private var noShow = false
    @Volatile private var soonTries = 0

    private fun norm(id: String): String = id.removePrefix(Radio.PREFIX).substringBefore('@')

    /** 지금 곡 정보를 받을 수 있는 방송인지 */
    fun known(id: String?): Boolean = id != null && norm(id).let { it in MBC || it in SBS }

    /** 이 방송에서 지금 나오는 곡 (말하는 중이거나 모르면 null) */
    fun get(id: String?): Song? {
        val s = cur ?: return null
        if (id == null || s.sid != norm(id)) return null
        return if (System.currentTimeMillis() > s.end) null else s
    }

    /** 듣고 있는 방송 (재생 중일 때만, 아니면 null) — 같은 방송이면 아무것도 안 함 */
    fun watch(id: String?) {
        val sid = id?.let { norm(it) }?.takeIf { known(it) }
        if (sid == watching) return
        watching = sid
        soonTries = 0
        gen++
        main.removeCallbacks(tick)
        if (cur != null) {
            cur = null
            fire()
        }
        if (sid != null) main.post(tick)
    }

    private val tick = Runnable { poll() }

    private fun poll() {
        val sid = watching ?: return
        val g = gen
        io.execute {
            var wait = 60_000L
            try {
                val s = fetch(sid)
                wait = when {
                    // 편성(프로그램 번호)을 받는 중 — 조금 뒤 다시 (세 번까지)
                    noShow && soonTries++ < 3 -> 8_000L
                    sid in MBC -> 20_000L
                    else -> 40_000L
                }
                if (!noShow) soonTries = 0
                lastFail = ""
                main.post { if (g == gen) set(s) }
            } catch (e: Throwable) {
                val why = "${sid}:${e.javaClass.simpleName}"
                if (why != lastFail) PlayLog.add("라디오 지금 곡 못 받음: $why")
                lastFail = why
            } finally {
                main.post {
                    if (g == gen && watching == sid) {
                        main.removeCallbacks(tick)
                        main.postDelayed(tick, wait)
                    }
                }
            }
        }
    }

    private fun set(s: Song?) {
        val old = cur
        if (s?.key() == old?.key() && kotlin.math.abs((s?.start ?: 0L) - (old?.start ?: 0L)) < 60_000L) {
            // 같은 곡 — 끝 시각만 늘어남 (SBS 시작 시각은 1초쯤 흔들리기도 함)
            if (s != null) cur = s
            return
        }
        cur = s
        if (s != null) {
            PlayLog.add("라디오 지금 곡: ${s.sid} · ${s.line()}")
            remember(s)
        }
        fire()
    }

    internal fun fire() = listeners.forEach { runCatching { it() } }

    /** 소리로 찾은 곡 (KBS·CBS 등 — [RadioTap]): 끝을 알 수 없어 보통 곡 길이(3분 반)만큼만 보여 줌 */
    fun found(id: String, h: SongFinder.Hit) {
        val now = System.currentTimeMillis()
        val left = (210_000L - h.offsetMs).coerceIn(45_000L, 210_000L)
        val s = Song(norm(id), h.title, h.artist, h.image, now - h.offsetMs.coerceIn(0L, 600_000L), now + left, null)
        cur = s
        remember(s)
        fire()
        main.postDelayed({
            if (cur === s) {
                cur = null
                fire()
            }
        }, left + 500)
    }

    /** 주변에서 찾은 곡의 방송 자리 */
    const val AROUND = "around"

    /** 메인 화면 '이 음악 뭐지?'로 찾은 곡 — 목록에만 남김 */
    fun heardAround(h: SongFinder.Hit) = remember(Song(AROUND, h.title, h.artist, h.image, System.currentTimeMillis(), 0L, null))

    // ── 받기·읽기 ──
    private fun fetch(sid: String): Song? {
        val now = System.currentTimeMillis()
        noShow = false
        if (sid in MBC) return parseMbc(RadioNow.text("https://miniapi.imbc.com/music/somitem?rtype=json"), now)[sid]
        // SBS: 지금 방송(프로그램)의 오늘 선곡표 — 프로그램 번호는 편성에서
        val show = RadioNow.get(sid)
        val key = show?.key
        if (show == null || key == null) {
            noShow = true
            RadioNow.want(listOf(sid))
            return null
        }
        val day = java.time.Instant.ofEpochMilli(show.start).atZone(KST).toLocalDate()
        val d8 = "%04d%02d%02d".format(day.year, day.monthValue, day.dayOfMonth)
        return parseSbs(sid, cached("https://apis.sbs.co.kr/radio-api/playlist/$key/$d8"), now, show.title)
    }

    // SBS 선곡표는 프로그램 하루치(곡마다 가사 포함 — 압축해 15KB쯤)라 바뀌지 않았으면 다시 안 받음 (ETag → 304)
    private var lastUrl: String? = null
    private var lastTag: String? = null
    private var lastBody: String? = null

    /** 받기 (io 스레드) — 지난번과 같은 주소면 '바뀌었을 때만' */
    private fun cached(url: String): String {
        val c = Net.open(url, 10_000)
        try {
            val tag = lastTag
            if (url == lastUrl && tag != null) c.setRequestProperty("If-None-Match", tag)
            val code = c.responseCode
            val keep = lastBody
            if (code == 304 && url == lastUrl && keep != null) return keep
            if (code !in 200..299) throw java.io.IOException("HTTP $code")
            val body = c.inputStream.use { st ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 shl 10)
                while (true) {
                    val n = st.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 2 shl 20) throw java.io.IOException("너무 큼")
                }
                out.toString("UTF-8")
            }
            lastUrl = url
            lastTag = c.getHeaderField("ETag")
            lastBody = body
            return body
        } finally {
            c.disconnect()
        }
    }

    /** "2026-12-29 19:35:20" · 20261229193520 → 그 시각 (한국 시간) */
    private fun time(raw: String): Long? {
        val d = raw.filter { it.isDigit() }
        if (d.length != 14) return null
        return try {
            LocalDateTime.of(d.take(4).toInt(), d.substring(4, 6).toInt(), d.substring(6, 8).toInt(), d.substring(8, 10).toInt(), d.substring(10, 12).toInt(), d.substring(12, 14).toInt())
                .atZone(KST).toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    /** 곡 이름·가수 다듬기 — 방송용 표시(*CLEAN 등)·겹친 빈칸 */
    private fun tidy(s: String): String = s.replace(Regex("""\s*\*\s*(CLEAN|EDIT|RADIO EDIT|INST\.?)\b.*$""", RegexOption.IGNORE_CASE), "")
        .replace(" ; ", ", ").replace(Regex("""\s+"""), " ").trim()

    private fun JSONObject.str(k: String): String = optString(k).takeIf { it != "null" }.orEmpty()

    /** MBC '지금 곡' → 방송별 곡 ('♬곡 이름 - 가수', 20분 넘게 지난 것은 버림) */
    internal fun parseMbc(body: String, now: Long): Map<String, Song> {
        val out = HashMap<String, Song>()
        val a = JSONArray(body.trim().ifEmpty { "[]" })
        for (i in 0 until a.length()) {
            val r = a.optJSONObject(i) ?: continue
            val ch = r.str("Channel").uppercase()
            val sid = MBC.entries.firstOrNull { ch in it.value }?.key ?: continue
            val at = time(r.str("RegDate")) ?: continue
            if (now - at > 20 * 60_000L || at - now > 10 * 60_000L) continue
            val raw = r.str("SomItem").trim().trimStart('♬', '♪', '♩', ' ')
            if (raw.isEmpty()) continue
            val k = raw.indexOf(" - ")
            val title = tidy(if (k > 0) raw.substring(0, k) else raw)
            val artist = tidy(if (k > 0) raw.substring(k + 3) else "")
            if (title.isEmpty()) continue
            out[sid] = Song(sid, title.take(100), artist.take(100), null, at, at + 20 * 60_000L, null)
        }
        return out
    }

    /**
     * SBS 오늘 선곡표 → 지금 곡 (마지막 곡이 아직 안 끝났을 때만)
     * 끝 시각(END_TIME)은 곡이 나오는 동안 30초쯤마다 늘어남 → 45초 넘게 안 늘었으면 끝난 것
     * 받은 곡은 다음에 받을 때까지(+75초) 지금 곡으로 둠
     */
    internal fun parseSbs(sid: String, body: String, now: Long, prog: String?): Song? {
        val a = JSONObject(body).optJSONObject("data")?.optJSONArray("playlist") ?: return null
        var best: JSONObject? = null
        var bestAt = 0L
        for (i in 0 until a.length()) {
            val r = a.optJSONObject(i) ?: continue
            if (r.str("DISPLAY_YN") == "N") continue
            val st = time(r.str("START_TIME")) ?: continue
            if (st > now + 60_000L) continue
            if (st >= bestAt) {
                best = r
                bestAt = st
            }
        }
        val r = best ?: return null
        val en = time(r.str("END_TIME"))?.takeIf { it >= bestAt } ?: bestAt
        if (now > en + 45_000L) return null
        val title = tidy(r.str("SONG_TITLE"))
        if (title.isEmpty()) return null
        val artist = tidy(r.str("DISPLAY_NAME").ifEmpty { r.str("ARTIST_NAME") })
        val img = r.str("ALBUM_IMG").takeIf { it.startsWith("https://") }
        return Song(sid, title.take(100), artist.take(100), img, bestAt, maxOf(en, now) + 75_000L, prog)
    }

    // ── 라디오에서 나온 곡 (파일에 최근 100곡) ──
    private val hist = ArrayList<Song>()
    @Volatile private var histLoaded = false
    /** 목록이 바뀌면 (메인 스레드) */
    val histListeners = CopyOnWriteArrayList<() -> Unit>()

    private fun histFile(): File? = Net.ctx?.let { File(it.filesDir, "radio_songs.tsv") }

    private fun loadHist() {
        if (histLoaded) return
        synchronized(hist) {
            if (histLoaded) return
            histLoaded = true
            try {
                histFile()?.takeIf { it.exists() }?.readLines()?.forEach { line ->
                    val c = line.split('\t')
                    if (c.size < 6) return@forEach
                    val at = c[1].toLongOrNull() ?: return@forEach
                    hist += Song(c[0], c[2], c[3], c[4].ifEmpty { null }, at, at, c[5].ifEmpty { null })
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun saveHist(l: List<Song>) {
        val f = histFile() ?: return
        try {
            val sb = StringBuilder()
            fun c(s: String?) = s.orEmpty().replace('\t', ' ').replace('\n', ' ')
            for (s in l) sb.append(s.sid).append('\t').append(s.start).append('\t').append(c(s.title)).append('\t').append(c(s.artist))
                .append('\t').append(c(s.image)).append('\t').append(c(s.prog)).append('\n')
            val tmp = File(f.path + ".tmp")
            tmp.writeText(sb.toString())
            tmp.renameTo(f)
        } catch (_: Throwable) {
        }
    }

    /** 새로 나온 곡 하나 (같은 곡이 30분 안에 또 나오면 그대로) */
    private fun remember(s: Song) {
        io.execute {
            loadHist()
            val prog = RadioNow.get(s.sid)?.title ?: s.prog
            val snap: List<Song> = synchronized(hist) {
                val dup = hist.firstOrNull { it.key() == s.key() }
                if (dup != null && kotlin.math.abs(s.start - dup.start) < 30 * 60_000L) null
                else {
                    hist.add(0, Song(s.sid, s.title, s.artist, s.image, s.start, s.start, prog))
                    while (hist.size > HIST_MAX) hist.removeAt(hist.size - 1)
                    ArrayList(hist)
                }
            } ?: return@execute
            saveHist(snap)
            main.post { histListeners.forEach { runCatching { it() } } }
        }
    }

    /** 라디오에서 나온 곡 (최근 것부터) — 파일을 읽으므로 처음엔 바탕 스레드에서 부르는 게 좋음 */
    fun history(): List<Song> {
        loadHist()
        return synchronized(hist) { ArrayList(hist) }
    }

    /** 처음 한 번 파일을 미리 읽어 둠 (바탕에서) */
    fun warm() {
        if (!histLoaded) io.execute { loadHist(); main.post { histListeners.forEach { runCatching { it() } } } }
    }

    fun clearHistory() {
        io.execute {
            loadHist()
            synchronized(hist) { hist.clear() }
            saveHist(emptyList())
            main.post { histListeners.forEach { runCatching { it() } } }
        }
    }

    /** 나온 곡 → 깃털뮤직 곡 (누르면 유튜브 뮤직에서 찾아 재생 — 차트 곡과 같은 방식, 앨범 그림이 없으면 방송 그림) */
    fun vids(l: List<Song> = history()): List<Vid> = l.distinctBy { it.key() }.map { Resolve.song(it.title, it.artist, it.art()) }

    /** 방송 이름 · 시각 (예: SBS 파워FM · 19:33) */
    fun where(s: Song): String = listOfNotNull(if (s.sid == AROUND) "주변에서 찾음" else Radio.of(Radio.PREFIX + s.sid)?.name, RadioNow.hm(s.start)).joinToString(" · ")
}
