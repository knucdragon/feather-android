package com.featherx.tube

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 깃털뮤직 들은 기록 — 30초 넘게 들은 곡만 (결산·1년 전 오늘·맞춤 믹스에 씀, 이 폰에만)
 * - log.tsv: 날짜(yyyyMMdd) ⇥ 곡 ID  (한 줄 20바이트쯤 — 몇 년 들어도 가벼움)
 * - meta.tsv: 곡 ID ⇥ 곡 정보(JSON) — 처음 들은 곡만 덧붙임
 */
object Plays {
    private var dir: File? = null
    private val meta = HashMap<String, Vid>()
    private var loaded = false
    private val lock = Any()

    fun init(c: Context) {
        dir = File(c.filesDir, "plays").apply { mkdirs() }
    }

    fun today(): Int = day(Calendar.getInstance())

    fun day(c: Calendar): Int = SimpleDateFormat("yyyyMMdd", Locale.US).format(c.time).toInt()

    private fun load() {
        if (loaded) return
        loaded = true
        val f = File(dir ?: return, "meta.tsv")
        if (!f.exists()) return
        try {
            f.forEachLine { line ->
                val t = line.indexOf('\t')
                if (t > 0) Vid.of(JSONObject(line.substring(t + 1)))?.let { meta[it.id] = it }
            }
        } catch (_: Throwable) {
        }
    }

    /** 들은 곡 하나 (백그라운드에서 씀) */
    fun add(v: Vid) {
        if (v.id.length != 11 || dir == null) return
        val d = today()
        Yt.io.execute {
            synchronized(lock) {
                try {
                    load()
                    val root = dir ?: return@synchronized
                    if (!meta.containsKey(v.id)) {
                        meta[v.id] = v
                        File(root, "meta.tsv").appendText(v.id + "\t" + v.json().toString().replace("\n", " ") + "\n")
                    }
                    File(root, "log.tsv").appendText("$d\t${v.id}\n")
                } catch (_: Throwable) {
                }
            }
        }
    }

    /** (날짜, 곡 ID) 모두 — 백그라운드에서만 */
    private fun entries(): List<Pair<Int, String>> = synchronized(lock) {
        load()
        val f = File(dir ?: return emptyList(), "log.tsv")
        if (!f.exists()) return emptyList()
        val out = ArrayList<Pair<Int, String>>()
        try {
            f.forEachLine { line ->
                val t = line.indexOf('\t')
                if (t == 8) line.substring(0, 8).toIntOrNull()?.let { out += it to line.substring(9) }
            }
        } catch (_: Throwable) {
        }
        out
    }

    data class Count(val v: Vid, val n: Int)

    /** from~to(yyyyMMdd, 둘 다 포함) 사이 많이 들은 곡 — 백그라운드에서만 */
    fun top(from: Int, to: Int, limit: Int = 50): List<Count> {
        val n = HashMap<String, Int>()
        entries().forEach { (d, id) -> if (d in from..to) n[id] = (n[id] ?: 0) + 1 }
        return synchronized(lock) {
            n.entries.sortedByDescending { it.value }.mapNotNull { e -> meta[e.key]?.let { Count(it, e.value) } }.take(limit)
        }
    }

    /** 1년 전 오늘 (그날 없으면 앞뒤 사흘) — 백그라운드에서만 */
    fun yearAgo(): List<Vid> {
        val c = Calendar.getInstance()
        c.add(Calendar.YEAR, -1)
        val all = entries()
        for (spread in 0..3) {
            val days = HashSet<Int>()
            for (k in -spread..spread) {
                val x = c.clone() as Calendar
                x.add(Calendar.DAY_OF_MONTH, k)
                days += day(x)
            }
            val ids = LinkedHashSet<String>()
            all.forEach { (d, id) -> if (d in days) ids += id }
            if (ids.isNotEmpty()) return synchronized(lock) { ids.mapNotNull { meta[it] } }
        }
        return emptyList()
    }

    /** 맞춤 믹스 씨앗: 최근 30일 많이 들은 곡 (가수가 겹치지 않게) — 백그라운드에서만 */
    fun seeds(limit: Int = 6): List<Vid> {
        val c = Calendar.getInstance()
        val to = day(c)
        c.add(Calendar.DAY_OF_MONTH, -30)
        val seen = HashSet<String>()
        return top(day(c), to, 60).map { it.v }.filter { seen.add(it.channel.ifEmpty { it.id }) }.take(limit)
    }

    /** 많이 들은 가수 (AI DJ가 취향을 알게) — 백그라운드에서만 */
    fun topArtists(limit: Int = 8): List<String> {
        val c = Calendar.getInstance()
        val to = day(c)
        c.add(Calendar.DAY_OF_MONTH, -90)
        val n = LinkedHashMap<String, Int>()
        top(day(c), to, 300).forEach { x -> if (x.v.channel.isNotBlank()) n[x.v.channel] = (n[x.v.channel] ?: 0) + x.n }
        return n.entries.sortedByDescending { it.value }.map { it.key }.take(limit)
    }

    fun clear() {
        Yt.io.execute {
            synchronized(lock) {
                meta.clear()
                dir?.listFiles()?.forEach { it.delete() }
            }
        }
    }
}

/**
 * 차트·AI 추천 곡('?노래 가수')을 유튜브 뮤직 노래로 — 틀 차례가 올 때만 찾음 (100곡을 한꺼번에 찾지 않음)
 * - 유튜브 뮤직 '노래' 검색 결과 8개 중 제목·가수·길이가 맞는 원곡을 고름 (Match.pick)
 *   1시간 반복·커버·라이브·노래방·다른 노래는 거름 — 맞는 게 없으면 일반 동영상 검색에서 같은 기준으로
 * - 찾은 결과는 폰에 기억 (30일) — 차트를 다시 틀면 검색 없이 바로
 * - 차트에서 온 곡 번호(지니 등)는 가사 찾기에 씀
 */
object Resolve {
    private const val VER = "m1"
    private const val KEEP = 30 * 86_400_000L
    private val found = ConcurrentHashMap<String, Vid>()
    private val at = ConcurrentHashMap<String, Long>()
    /** 곡 → 차트 곡 번호 ('g123 m456' = 지니 123·멜론 456) */
    private val extra = ConcurrentHashMap<String, String>()
    private var file: File? = null
    @Volatile
    private var loaded = false
    private val lock = Any()

    fun init(c: Context) {
        file = File(c.filesDir, "resolve.tsv")
        // 기억해 둔 결과를 미리 읽어 둠 (차트 곡을 누르면 검색 없이 바로) — 앱이 다 열린 뒤에
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Yt.pre.execute { load() } }, 4000)
    }

    fun pending(v: Vid): Boolean = v.id.startsWith("?")

    /** 차트·AI 곡 하나 (제목·가수·앨범아트는 그대로 보여 줌, 아는 길이는 고를 때 씀) */
    fun song(title: String, artist: String, art: String = "", dur: Long = -1, ex: String = ""): Vid {
        val v = Vid("?" + "$title $artist".trim(), title, artist, thumb = art, duration = dur)
        note(v.id, ex)
        return v
    }

    /** 곡 번호 더하기 — 멜론·지니 차트에 같은 곡이 있으면 둘 다 남김 ('m…'·'g…' 한 개씩) */
    fun note(id: String, ex: String) {
        if (ex.isBlank()) return
        extra.merge(id, tidy(ex)) { a, b -> tidy("$a $b") }
    }

    /** 'm1 g2 m1' → 'm1 g2' (사이트마다 하나) */
    private fun tidy(s: String): String {
        val m = LinkedHashMap<Char, String>()
        s.split(' ').filter { it.length > 1 }.forEach { m[it[0]] = it }
        return m.values.joinToString(" ")
    }

    /** 차트 곡 번호 (지니 'g…'·멜론 'm…') — 없으면 빈 글 */
    fun extra(id: String): String = extra[id].orEmpty()

    fun known(v: Vid): Vid? = found[v.id]

    private fun load() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val f = file ?: return
            if (!f.exists()) return
            val now = System.currentTimeMillis()
            try {
                f.forEachLine { line ->
                    val c = line.split('\t')
                    if (c.size < 5 || c[0] != VER) return@forEachLine
                    val t = c[1].toLongOrNull() ?: return@forEachLine
                    if (now - t > KEEP) return@forEachLine
                    val v = try { Vid.of(JSONObject(c[3])) } catch (_: Exception) { null } ?: return@forEachLine
                    found[c[2]] = v
                    at[c[2]] = t
                    note(v.id, c[4])
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun save(key: String, v: Vid, ex: String) {
        val f = file ?: return
        synchronized(lock) {
            try {
                val now = System.currentTimeMillis()
                val line = "$VER\t$now\t$key\t${v.json().toString().replace("\t", " ").replace("\n", " ")}\t$ex\n"
                // 너무 길어지면 최근 것만 남겨 다시 씀
                if (f.length() > 400_000) {
                    val keep = found.entries.sortedByDescending { at[it.key] ?: 0 }.take(1500)
                    f.writeText(keep.joinToString("") { e ->
                        "$VER\t${at[e.key] ?: now}\t${e.key}\t${e.value.json().toString().replace("\t", " ").replace("\n", " ")}\t${extra(e.value.id)}\n"
                    })
                }
                f.appendText(line)
            } catch (_: Throwable) {
            }
        }
    }

    /** 백그라운드에서만 — 못 찾으면 null */
    fun find(v: Vid): Vid? {
        if (!pending(v)) return v
        found[v.id]?.let { return it }
        load()
        found[v.id]?.let { hit ->
            extra[v.id]?.let { note(hit.id, it) }
            return hit
        }
        val q = v.id.substring(1)
        val title = v.title.ifBlank { q }
        val t0 = System.currentTimeMillis()
        var r = choose(try { Yt.musicSongs(q) } catch (_: Throwable) { emptyList() }, title, v.channel, v.duration, "노래")
        if (r == null) r = choose(try { Yt.search(q) } catch (_: Throwable) { emptyList() }, title, v.channel, v.duration, "동영상")
        android.util.Log.d("tube-resolve", "$q → ${r?.let { "${it.id} ${it.title} / ${it.channel} (${it.duration}s)" } ?: "못 찾음"} ${System.currentTimeMillis() - t0}ms")
        r ?: return null
        val out = r.copy(
            title = v.title.ifBlank { r.title },
            channel = v.channel.ifBlank { r.channel },
            thumb = v.thumb.ifBlank { r.thumb },
        )
        if (found.size > 3000) found.clear()
        found[v.id] = out
        at[v.id] = System.currentTimeMillis()
        val ex = extra[v.id].orEmpty()
        note(out.id, ex)
        save(v.id, out, ex)
        return out
    }

    private fun choose(l: List<Vid>, title: String, artist: String, dur: Long, kind: String): Vid? {
        val c = l.filter { !it.live && it.id.length == 11 }.take(10)
        if (c.isEmpty()) return null
        // 동영상은 '가수 - 제목 | 군더더기' 모양을 다듬어 맞춰 봄 (거를 말은 원래 제목에서)
        val p = Match.pick(title, artist, dur, c.map { v ->
            if (kind == "동영상") Match.videoTitle(v.title, v.channel).let { (t, a) -> Match.Cand(t, a, v.duration, v.title) }
            else Match.Cand(v.title, v.channel, v.duration)
        })
        android.util.Log.d("tube-resolve", "  $kind ${c.size}개 중 ${p.index} (${p.score}) ${p.why}")
        return c.getOrNull(p.index)
    }
}

/** 들은 곡 임시 저장 (최대 300MB, 오래 안 들은 것부터 비움) — 다시 들을 때 데이터를 아낌 */
object MusicCache {
    const val MAX = 300L shl 20

    @Volatile
    private var cache: SimpleCache? = null
    /** 재생 주소 → 저장 이름 (최근 400개, 오래된 것부터 잊음 — 듣는 중인 곡 이름이 갑자기 사라지지 않게) */
    private val keys = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 400
    }

    fun get(c: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(File(c.cacheDir, "music"), LeastRecentlyUsedCacheEvictor(MAX), StandaloneDatabaseProvider(c.applicationContext)).also { cache = it }
    }

    /**
     * 재생 주소는 받을 때마다 바뀌므로 '곡 ID-형식-바이트 수'로 기억
     * - 같은 형식 번호라도 소리 크기를 고른 판(DRC)은 다른 파일 → 바이트 수로 나눔 (섞이면 곡 중간에 깨지거나 멈춤)
     */
    fun remember(url: String, key: String) {
        synchronized(keys) { keys[url] = key }
    }

    fun key(url: String): String = synchronized(keys) { keys[url] } ?: url

    fun used(): Long = try { cache?.cacheSpace ?: 0L } catch (_: Throwable) { 0L }

    fun clear() {
        val c = cache ?: return
        Yt.io.execute {
            try {
                c.keys.toList().forEach { c.removeResource(it) }
            } catch (_: Throwable) {
            }
        }
    }
}
