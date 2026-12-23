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
 */
object Resolve {
    private val found = ConcurrentHashMap<String, Vid>()

    fun pending(v: Vid): Boolean = v.id.startsWith("?")

    /** 차트·AI 곡 하나 (제목·가수·앨범아트는 그대로 보여 줌) */
    fun song(title: String, artist: String, art: String = ""): Vid =
        Vid("?" + "$title $artist".trim(), title, artist, thumb = art)

    /** 백그라운드에서만 — 못 찾으면 null */
    fun find(v: Vid): Vid? {
        if (!pending(v)) return v
        found[v.id]?.let { return it }
        val q = v.id.substring(1)
        val r = try { Yt.music(q).firstOrNull { !it.live && it.id.length == 11 } } catch (_: Throwable) { null } ?: return null
        val out = r.copy(
            title = v.title.ifBlank { r.title },
            channel = v.channel.ifBlank { r.channel },
            thumb = v.thumb.ifBlank { r.thumb },
        )
        if (found.size > 2000) found.clear()
        found[v.id] = out
        return out
    }

    fun known(v: Vid): Vid? = found[v.id]
}

/** 들은 곡 임시 저장 (최대 300MB, 오래 안 들은 것부터 비움) — 다시 들을 때 데이터를 아낌 */
object MusicCache {
    const val MAX = 300L shl 20

    @Volatile
    private var cache: SimpleCache? = null
    private val keys = ConcurrentHashMap<String, String>()

    fun get(c: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(File(c.cacheDir, "music"), LeastRecentlyUsedCacheEvictor(MAX), StandaloneDatabaseProvider(c.applicationContext)).also { cache = it }
    }

    /** 재생 주소는 받을 때마다 바뀌므로 '곡 ID-형식'으로 기억 */
    fun remember(url: String, key: String) {
        if (keys.size > 400) keys.clear()
        keys[url] = key
    }

    fun key(url: String): String = keys[url] ?: url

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
