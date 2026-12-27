package com.featherx.tube

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 키즈 모드 동요 추천 (깃털뮤직)
 * - 주제마다 유튜브 뮤직 '노래'를 찾아 짧은 동요만 남김 (한 시간짜리 모음·메들리·노래방 반주는 뺌)
 * - 3일 동안 폰에 기억 — 홈을 열 때 처음 보이는 주제부터 차례로 받음 (한꺼번에 받지 않음)
 * - 이어 듣기: 동요 종합 차트와 받아 둔 추천 곡에서만 (다른 노래로 넘어가지 않게)
 */
object KidsRec {
    class Shelf(val emoji: String, val title: String, val q: String)

    val SHELVES = listOf(
        Shelf("🦈", "핑크퐁 인기 동요", "핑크퐁 인기동요"),
        Shelf("🐧", "뽀로로와 친구들", "뽀로로 동요"),
        Shelf("🚌", "타요 · 탈것 동요", "타요 동요"),
        Shelf("🐣", "베베핀 동요", "베베핀 동요"),
        Shelf("📺", "만화 주제가", "어린이 만화 주제가"),
        Shelf("🦖", "공룡 동요", "공룡 동요"),
        Shelf("🔤", "영어 동요", "영어 동요"),
        Shelf("💃", "율동 동요", "율동 동요"),
        Shelf("🎒", "전래 · 교과서 동요", "전래 동요"),
        Shelf("🌙", "꿀잠 자장가", "자장가 동요"),
    )

    private const val KEEP = 3 * 86_400_000L
    /** 동요 모음·긴 영상·반주 (한 곡이 아닌 것) */
    private val BAD = Regex("(?i)모음|메들리|medley|연속|이어\\s*(듣기|보기)|\\d+\\s*(분|시간)|\\bhours?\\b|full\\s*album|노래방|반주|\\bmr\\b|\\binst")
    private var dir: File? = null
    /** 추천 받기는 한 번에 하나씩, 낮은 우선순위로 (곡 미리 받기와 안 겹치게 따로) */
    val worker: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor(PlayLog.threads("tube-kids", Thread.MIN_PRIORITY))
    private val mem = java.util.concurrent.ConcurrentHashMap<String, List<Vid>>()

    fun init(c: Context) {
        dir = File(c.cacheDir, "kids").apply { mkdirs() }
        // 일반 모드 홈에서 동요를 가려낼 목록을 미리 (바탕에서)
        worker.execute { known() }
    }

    private fun file(s: Shelf): File? = dir?.let { File(it, Integer.toHexString(s.q.hashCode()) + ".json") }

    /** 기억해 둔 곡 (오래돼도) — 화면 스레드 OK */
    fun cached(s: Shelf): List<Vid> = mem[s.q] ?: read(s)?.second.orEmpty().also { if (it.isNotEmpty()) mem[s.q] = it }

    private fun read(s: Shelf): Pair<Long, List<Vid>>? = try {
        val f = file(s)
        if (f == null || !f.exists()) null
        else {
            val j = JSONObject(f.readText())
            val a = j.getJSONArray("l")
            j.getLong("at") to (0 until a.length()).mapNotNull { Vid.of(a.getJSONObject(it)) }
        }
    } catch (_: Exception) {
        null
    }

    /** 백그라운드에서만 — 3일 안에 받았으면 그대로 */
    fun get(s: Shelf): List<Vid> {
        val have = read(s)
        if (have != null && have.second.isNotEmpty() && System.currentTimeMillis() - have.first < KEEP) return have.second.also { mem[s.q] = it }
        val l = pick(Yt.musicSongs(s.q))
        if (l.isEmpty()) return have?.second.orEmpty()
        mem[s.q] = l
        try {
            val a = JSONArray()
            l.forEach { a.put(it.json()) }
            file(s)?.writeText(JSONObject().put("at", System.currentTimeMillis()).put("l", a).toString())
        } catch (_: Exception) {
        }
        android.util.Log.d("tube-kids", "${s.title} ${l.size}곡: " + l.take(3).joinToString(" | ") { "${it.title} (${it.duration}s)" })
        return l
    }

    /** 짧은 한 곡만 (20초~6분), 같은 노래는 하나만 */
    fun pick(l: List<Vid>): List<Vid> {
        val seen = HashSet<String>()
        return l.filter { v ->
            (v.duration <= 0 || v.duration in 20..360) && !BAD.containsMatchIn(v.title) && seen.add(Match.norm(v.title))
        }.take(20)
    }

    /** 키즈 모드 검색어: '동요'를 붙여 찾음 (이미 동요·자장가·키즈 말이 있으면 그대로) */
    fun query(q: String): String =
        if (Regex("동요|자장가|키즈|kids|핑크퐁|뽀로로|타요|베베핀|티니핑|아기상어", RegexOption.IGNORE_CASE).containsMatchIn(q)) q else "$q 동요"

    // ── 일반 모드와 나누기: 일반 모드 홈·추천(빠른 선곡·믹스·다시 듣기·1년 전 오늘·AI DJ)에는 동요를 안 보여 줌 ──
    /** 동요임이 분명한 말 (스트레이 키즈처럼 '키즈'만 든 이름은 빼고) */
    private val WORDS = Regex("(?i)동요|자장가|핑크퐁|pinkfong|아기\\s*상어|baby\\s*shark|뽀로로|pororo|꼬마버스|tayo|베베핀|bebefinn|티니핑|콩순이|로보카\\s*폴리|robocar|코코멜론|cocomelon|nursery\\s*rhyme")
    @Volatile private var knownSet: Set<String> = emptySet()
    @Volatile private var knownAt = 0L
    @Volatile private var building = false

    /** 동요 차트·동요 추천에 든 곡 (ID와 제목) — 5분마다 새로, 화면 스레드에선 받아 둔 것만 (파일 읽기는 바탕에서) */
    private fun known(): Set<String> {
        val now = System.currentTimeMillis()
        if (knownAt > 0 && now - knownAt < 300_000L) return knownSet
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            if (!building) {
                building = true
                worker.execute {
                    try { known() } finally { building = false }
                }
            }
            return knownSet
        }
        val s = HashSet<String>()
        try {
            (Charts.KIDS_KINDS.flatMap { k -> Charts.cached(k.key).map { it.v } } + SHELVES.flatMap { cached(it) }).forEach { v ->
                s += v.id
                Match.norm(v.title).takeIf { it.length >= 2 }?.let { s += it }
            }
        } catch (_: Throwable) {
        }
        knownSet = s
        knownAt = now
        return s
    }

    /** 동요인지: 키즈 모드에서 들은·담은 곡, 동요 차트·추천에 든 곡, 동요 이름이 든 곡 */
    fun isKids(v: Vid): Boolean =
        Prefs.kidsHas(v.id) || WORDS.containsMatchIn(v.title) || WORDS.containsMatchIn(v.channel) ||
            known().let { v.id in it || Match.norm(v.title) in it }

    /** 일반 모드 홈·추천에 보일 곡: 동요와 싫어요 한 곡·추천에서 뺀 가수를 빼고 */
    fun notKids(l: List<Vid>): List<Vid> = l.filter { !isKids(it) && Taste.ok(it) }

    /**
     * 일반 모드 '나를 위한 믹스'·빠른 선곡 씨앗: 최근 좋아요한 두 곡을 먼저(좋아요하면 그 곡과 비슷한 곡으로 큐레이션), 그다음 많이 들은 곡
     * 동요·싫어요는 빼고, 같은 가수는 하나만
     */
    fun seeds(limit: Int = 6): List<Vid> {
        val seen = HashSet<String>()
        return (Prefs.liked().take(2) + Plays.seeds(30)).filter { !isKids(it) && Taste.ok(it) && seen.add(it.channel.ifEmpty { it.id }) }.take(limit)
    }

    /** AI DJ에 알려 줄 많이 들은 가수 (동요 가수 빼고) */
    fun artists(): List<String> {
        val kidsArtists = Plays.seeds(60).filter { isKids(it) }.map { it.channel }.toSet()
        return Plays.topArtists(16).filter { it !in kidsArtists && !WORDS.containsMatchIn(it) }.take(8)
    }

    /** 이어 듣기에 붙일 동요 (동요 종합 차트 + 받아 둔 추천 곡에서, 지금 목록에 없는 것) */
    fun pool(exclude: Set<String>): List<Vid> {
        val chart = Charts.cached("kall").map { it.v }
        val rec = SHELVES.flatMap { cached(it) }
        return (chart + rec).filter { it.id !in exclude && Match.norm(it.title) !in exclude }.distinctBy { Match.norm(it.title) }.shuffled().take(15)
    }
}
