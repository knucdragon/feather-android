package com.featherx.tube

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * 라디오 '지금 방송' (프로그램 이름·방송 시간·프로그램 그림) — 방송사가 웹·앱에 내주는 공식 편성 정보
 * - 하루 편성을 통째로 주는 곳(MBC·CBS·SBS)은 받아 둔 편성으로 계산하고 날이 바뀌거나 빈 시간이면 다시 받음
 * - 지금(과 다음) 방송만 주는 곳(KBS·EBS·극동방송·TBN·BBS)은 지금 방송이 끝나면 다시 받음
 * - 같은 곳은 1분에 한 번까지, 못 받으면 3분 뒤 (휴대폰 데이터·배터리 아끼려고)
 * - YTN·국악방송·TBS·경인방송·대구 지역 방송 등은 편성 정보를 받을 곳이 없어 방송 이름만
 */
object RadioNow {
    /** @param key 방송사 프로그램 번호 (SBS 선곡표용, 없으면 null) */
    class Show(val title: String, val start: Long, val end: Long, val image: String?, val key: String? = null) {
        /** 예: 18:05~20:00 */
        fun range(): String = "${hm(start)}~${hm(end)}"
        fun on(now: Long = System.currentTimeMillis()) = now in start until end
    }

    private val KST: ZoneId = ZoneId.of("Asia/Seoul")
    private const val DAYS = "월화수목금토일"

    /** 방송 ID → 받아 둔 편성 (시작 순) */
    private val slots = ConcurrentHashMap<String, List<Show>>()
    /** 받는 곳 → 마지막으로 받으러 간 때 / 실패한 때 */
    private val tried = ConcurrentHashMap<String, Long>()
    private val failed = ConcurrentHashMap<String, Long>()
    private val busy = ConcurrentHashMap.newKeySet<String>()
    private val keyTried = ConcurrentHashMap<String, Long>()
    private val pool = Executors.newFixedThreadPool(3, PlayLog.threads("radio-now"))

    /** 편성이 바뀌면 (다른 스레드에서 부름) */
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun hm(t: Long): String = Instant.ofEpochMilli(t).atZone(KST).let { "%02d:%02d".format(it.hour, it.minute) }

    /** 지금 방송 (모르면 null) — 'radio:방송ID' 또는 방송ID */
    fun get(id: String?): Show? {
        val sid = id?.removePrefix(Radio.PREFIX)?.substringBefore('@') ?: return null
        val now = System.currentTimeMillis()
        return slots[sid]?.firstOrNull { it.on(now) }
    }

    /** 지금 방송이 끝나는 때 (모르면 null) */
    fun endsAt(id: String?): Long? = get(id)?.end

    // ── 방송 → 받는 곳 ──
    private val KBS = mapOf("kbs-1r" to "21", "kbs-2r" to "22", "kbs-3r" to "23", "kbs-1fm" to "24", "kbs-2fm" to "25", "kbs-hm" to "26")
    private val MBC = mapOf("mbc-sfm" to "STFM", "mbc-fm4u" to "FM4U", "mbc-chm" to "CHAM")
    private val SBS = mapOf("sbs-power" to "power", "sbs-love" to "love", "sbs-gorilla" to "dmb")
    private val CBS = mapOf("cbs-sfm" to "fm", "cbs-mfm" to "musicfm")
    private val TBN = mapOf(
        "busan" to 2, "gwangju" to 3, "daegu" to 4, "daejeon" to 5, "gyeongin" to 6, "gangwon" to 7, "jeonbuk" to 8,
        "ulsan" to 9, "gyeongnam" to 10, "kyungbuk" to 11, "jeju" to 12, "chungbuk" to 13, "chungnam" to 14,
    )

    private fun provider(sid: String): String? = when {
        sid in KBS -> "kbs"
        sid in MBC -> "mbc"
        sid in SBS -> "sbs"
        sid in CBS -> "cbs"
        sid == "ebs-fm" -> "ebs"
        sid == "febc" -> "febc"
        sid == "bbs" -> "bbs"
        sid.startsWith("tbn-") && sid.removePrefix("tbn-") in TBN -> "tbn:" + sid.removePrefix("tbn-")
        else -> null
    }

    /** 편성 정보를 받을 수 있는 방송인지 */
    fun known(id: String?): Boolean = id?.removePrefix(Radio.PREFIX)?.substringBefore('@')?.let { provider(it) } != null

    /**
     * 이 방송들의 편성을 필요하면 받아 둠 (바탕에서, 다 받으면 listeners)
     * 이미 지금 방송을 알면 받지 않음
     */
    fun want(ids: Collection<String>) {
        val sids = ids.map { it.removePrefix(Radio.PREFIX).substringBefore('@') }.filter { provider(it) != null }
        if (sids.isNotEmpty()) pool.execute { plan(sids) }
    }

    private fun plan(sids: List<String>) {
        if (loadDisk()) listeners.forEach { runCatching { it() } }
        val now = System.currentTimeMillis()
        // SBS는 프로그램 번호(선곡표용)가 없으면 (이전 판이 남긴 편성) 10분에 한 번 다시
        val need = sids.filter { sid ->
            val s = get(sid) ?: return@filter true
            if (s.key != null || provider(sid) != "sbs") return@filter false
            if (now - (keyTried[sid] ?: 0L) < 600_000L) return@filter false
            keyTried[sid] = now
            true
        }.mapNotNull { provider(it) }.distinct()
        for (p in need) {
            if (now - (tried[p] ?: 0L) < 60_000L) continue
            if (now - (failed[p] ?: 0L) < 180_000L) continue
            if (!busy.add(p)) continue
            tried[p] = now
            pool.execute {
                try {
                    val got = fetch(p)
                    var changed = false
                    for ((sid, l) in got) {
                        val old = slots[sid]
                        if (old == null || old.map { it.title to it.start } != l.map { it.title to it.start }) changed = true
                        slots[sid] = l
                    }
                    failed.remove(p)
                    saveDisk()
                    if (changed) listeners.forEach { runCatching { it() } }
                } catch (e: Throwable) {
                    failed[p] = System.currentTimeMillis()
                    PlayLog.add("라디오 편성 못 받음: $p · ${e.javaClass.simpleName}")
                } finally {
                    busy.remove(p)
                }
            }
        }
    }

    // ── 받아 둔 편성은 파일로 (앱을 다시 켜도 MBC·CBS처럼 큰 편성표를 다시 받지 않게) ──
    @Volatile private var loaded = false

    private fun file(): java.io.File? = Net.ctx?.let { java.io.File(it.cacheDir, "radio_now.txt") }

    /** 처음 한 번 파일에서 (지금 방송이 있으면 true) */
    @Synchronized
    private fun loadDisk(): Boolean {
        if (loaded) return false
        loaded = true
        val f = file() ?: return false
        if (!f.exists()) return false
        val lo = System.currentTimeMillis() - 86_400_000L
        val got = HashMap<String, MutableList<Show>>()
        try {
            f.readLines().forEach { line ->
                val c = line.split('\t')
                if (c.size < 5) return@forEach
                val s = Show(c[3], c[1].toLongOrNull() ?: return@forEach, c[2].toLongOrNull() ?: return@forEach, c[4].ifEmpty { null }, c.getOrNull(5)?.ifEmpty { null })
                if (s.end > lo) got.getOrPut(c[0]) { ArrayList() } += s
            }
        } catch (_: Throwable) {
            return false
        }
        var any = false
        for ((sid, l) in got) {
            if (slots.putIfAbsent(sid, l.sortedBy { it.start }) == null && get(sid) != null) any = true
        }
        return any
    }

    @Synchronized
    private fun saveDisk() {
        val f = file() ?: return
        try {
            val sb = StringBuilder()
            for ((sid, l) in slots) for (s in l) {
                sb.append(sid).append('\t').append(s.start).append('\t').append(s.end).append('\t')
                    .append(s.title.replace('\t', ' ').replace('\n', ' ')).append('\t').append(s.image.orEmpty()).append('\t').append(s.key.orEmpty()).append('\n')
            }
            val tmp = java.io.File(f.path + ".tmp")
            tmp.writeText(sb.toString())
            tmp.renameTo(f)
        } catch (_: Throwable) {
        }
    }

    // ── 받기·읽기 (바탕 스레드) ──
    internal fun text(url: String): String {
        val c = Net.open(url, 10_000)
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 shl 10)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 3 shl 20) throw IOException("너무 큼")
                }
                out.toString("UTF-8")
            }
        } finally {
            c.disconnect()
        }
    }

    /** "1805" · "18:05" · "18050000"(시분초+1/100초) → 그날 그 시각 (24:00은 다음 날 0시) */
    private fun at(date: LocalDate, raw: String): Long? {
        val s = raw.trim().let { if (':' in it) it.split(':').let { p -> if (p.size != 2) return null else p[0].padStart(2, '0') + p[1] } else it }
        if (s.length != 4 && s.length != 8 || s.any { !it.isDigit() }) return null
        val h = s.substring(0, 2).toInt()
        val m = s.substring(2, 4).toInt()
        if (h > 24 || m > 59) return null
        return date.atStartOfDay(KST).plusHours(h.toLong()).plusMinutes(m.toLong()).toInstant().toEpochMilli()
    }

    private fun show(date: LocalDate, start: String, end: String, title: String?, image: String?, key: String? = null): Show? {
        val t = title?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val a = at(date, start) ?: return null
        var b = at(date, end) ?: return null
        if (b <= a) b += 86_400_000L
        if (b - a > 86_400_000L) return null
        return Show(t.take(80), a, b, image?.takeIf { it.startsWith("https://") }, key?.takeIf { it.isNotBlank() && it.all { c -> c.isLetterOrDigit() } })
    }

    private fun today(): LocalDate = ZonedDateTime.now(KST).toLocalDate()

    private fun date8(s: String): LocalDate? = if (s.length == 8 && s.all { it.isDigit() }) LocalDate.of(s.take(4).toInt(), s.substring(4, 6).toInt(), s.substring(6).toInt()) else null

    private fun JSONObject.str(k: String): String = optString(k).takeIf { it != "null" }.orEmpty()

    /** 받는 곳의 주소 */
    private fun url(p: String): String = when {
        p == "kbs" -> "https://static.api.kbs.co.kr/mediafactory/v1/schedule/onair_now?local_station_code=00&channel_code=21,22,23,24,25,26"
        p == "mbc" -> "https://miniapi.imbc.com/Schedule/schedulelist"
        p == "sbs" -> "https://static.apis.sbs.co.kr/radio-api/gorealra/1.0/main/section/common"
        p == "cbs" -> "https://cbs.co.kr/schedule/all/ajax"
        p == "ebs" -> "https://www.ebs.co.kr/onair/cururentOnair.json?channelCd=RADIO&nowDate="
        p == "febc" -> "https://seoul.febc.net/api/stream/current?channelId=175"
        p == "bbs" -> "https://www.bbs.or.kr/HOME2/?ACT=ONAIR&pType=RADIO"
        p.startsWith("tbn:") -> "https://www.tbn.or.kr/onair/tbnlive.tbn?area_code=${TBN[p.removePrefix("tbn:")]}"
        else -> throw IOException("모르는 곳: $p")
    }

    private fun fetch(p: String): Map<String, List<Show>> = parse(p, text(url(p)), today(), System.currentTimeMillis())

    /** 받은 편성 → 방송별 편성 (어제~내일) */
    internal fun parse(p: String, body: String, d: LocalDate, now: Long): Map<String, List<Show>> {
        val out = HashMap<String, MutableList<Show>>()
        fun add(sid: String, s: Show?) {
            if (s != null) out.getOrPut(sid) { ArrayList() } += s
        }
        when {
            p == "kbs" -> {
                val a = JSONArray(body)
                for (i in 0 until a.length()) {
                    val ch = a.optJSONObject(i) ?: continue
                    if (ch.str("local_station_code") != "00") continue
                    val sid = KBS.entries.firstOrNull { it.value == ch.str("channel_code") }?.key ?: continue
                    val rows = ch.optJSONArray("schedules") ?: continue
                    for (j in 0 until rows.length()) {
                        val r = rows.optJSONObject(j) ?: continue
                        val day = date8(r.str("program_planned_date")) ?: continue
                        add(sid, show(day, r.str("program_planned_start_time"), r.str("program_planned_end_time"), r.str("program_title"), r.str("image_w")))
                    }
                }
            }
            p == "mbc" -> {
                // 한 주 편성: 어제·오늘·내일 요일에 맞는 것
                val a = JSONArray(body)
                for (day in listOf(d.minusDays(1), d, d.plusDays(1))) {
                    val w = DAYS[day.dayOfWeek.value - 1]
                    for (i in 0 until a.length()) {
                        val r = a.optJSONObject(i) ?: continue
                        val sid = MBC.entries.firstOrNull { it.value == r.str("Channel") }?.key ?: continue
                        if (w !in r.str("LiveDays")) continue
                        add(sid, show(day, r.str("StartTime"), r.str("EndTime"), r.str("ProgramTitle"), r.str("MiniAppPicture").ifEmpty { r.str("ThumbnailPicture") }))
                    }
                }
            }
            p == "sbs" -> {
                val sch = JSONObject(body).optJSONObject("schedule") ?: JSONObject()
                for ((sid, key) in SBS) {
                    val rows = sch.optJSONArray(key) ?: continue
                    for (i in 0 until rows.length()) {
                        val r = rows.optJSONObject(i) ?: continue
                        val img = r.optJSONObject("onair")?.str("image")
                        // 오늘 편성표 (자정 넘어 끝나는 것은 어제 시작으로도)
                        for (day in listOf(d, d.minusDays(1))) add(sid, show(day, r.str("start_time"), r.str("end_time"), r.str("title"), img, r.str("vod_id")))
                    }
                }
            }
            p == "cbs" -> {
                val j = JSONObject(body)
                for ((sid, key) in CBS) {
                    val rows = j.optJSONArray(key) ?: continue
                    for (i in 0 until rows.length()) {
                        val r = rows.optJSONObject(i) ?: continue
                        val day = runCatching { LocalDate.parse(r.str("date")) }.getOrNull() ?: continue
                        val prog = r.optJSONObject("program")
                        val title = r.str("title").ifEmpty { r.str("name") }.ifEmpty { prog?.str("name").orEmpty() }
                        val im = prog?.optJSONObject("image")
                        val path = listOf("radioProfil", "mobileTop", "mainTop").map { im?.str(it).orEmpty() }.firstOrNull { it.startsWith("/data/") }
                        add(sid, show(day, r.str("startTime"), r.str("endTime"), title, path?.let { "https://cbs.co.kr$it" }))
                    }
                }
            }
            p == "ebs" -> {
                val r = JSONObject(body).optJSONObject("nowProgram")
                if (r != null && r.str("channelCode") == "RADIO") {
                    val day = date8(r.str("onairDate")) ?: d
                    val th = r.str("programThumbnail").takeIf { it.startsWith("/public/courses/") }
                    add("ebs-fm", show(day, r.str("start"), r.str("end"), r.str("title"), th?.let { "https://static.ebs.co.kr/images$it" }))
                }
            }
            p == "febc" -> {
                val r = JSONObject(body)
                val poster = r.str("poster").takeIf { it.startsWith("/") }?.let { "https://seoul.febc.net$it" }
                for (day in listOf(d, d.minusDays(1))) add("febc", show(day, r.str("startTime"), r.str("endTime"), r.str("title"), poster))
            }
            p == "bbs" -> {
                val b = body
                val title = Regex("""<h4 id="ProgramNamePage">(.*?)</h4>""", RegexOption.DOT_MATCHES_ALL).find(b)?.groupValues?.get(1)?.trim()
                val tm = Regex("""id="BroadCastTimePage">.*?(\d{1,2}:\d{2})\s*[-~]\s*(\d{1,2}:\d{2})""", RegexOption.DOT_MATCHES_ALL).find(b)
                if (title != null && tm != null && '<' !in title) for (day in listOf(d, d.minusDays(1))) add("bbs", show(day, tm.groupValues[1], tm.groupValues[2], title, null))
            }
            p.startsWith("tbn:") -> {
                val region = p.removePrefix("tbn:")
                val b = body
                if ("playTbnAlive('$region')" !in b) throw IOException("다른 지역 응답")
                val title = Regex("""<b id="forumName">(.*?)</b>""", RegexOption.DOT_MATCHES_ALL).find(b)?.groupValues?.get(1)?.trim()
                val tm = Regex("""방송시간\s*:\s*(\d{1,2}:\d{2})\s*~\s*(\d{1,2}:\d{2})""").find(b)
                if (title != null && tm != null && '<' !in title) for (day in listOf(d, d.minusDays(1))) add("tbn-$region", show(day, tm.groupValues[1], tm.groupValues[2], title, null))
            }
        }
        // 어제~내일만, 같은 시작 시각은 하나만
        val lo = now - 86_400_000L
        val hi = lo + 3 * 86_400_000L
        return out.mapValues { (_, l) -> merge(l.filter { it.end > lo && it.start < hi }.distinctBy { it.start }.sortedBy { it.start }) }
    }

    /** 이어지는 같은 방송은 하나로 (KBS는 한 방송을 30분·1시간씩 나눠 줌 → 18:31~19:00 대신 18:31~19:30) */
    private fun merge(l: List<Show>): List<Show> {
        val out = ArrayList<Show>()
        for (s in l) {
            val p = out.lastOrNull()
            if (p != null && p.title == s.title && p.end == s.start) out[out.size - 1] = Show(p.title, p.start, s.end, p.image ?: s.image, p.key ?: s.key)
            else out += s
        }
        return out
    }
}
