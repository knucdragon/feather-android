package com.featherx.tube

import org.json.JSONArray

/**
 * 깃털뮤직 취향 (좋아요·싫어요) — 폰과 안드로이드 오토 재생 화면 버튼이 함께 씀
 * - 좋아요: 좋아요 목록에 담고, 듣는 중인 곡이면 비슷한 곡 세 곡을 바로 뒤에 붙임
 *   (빠른 선곡·나를 위한 믹스도 최근 좋아요한 곡을 씨앗으로 먼저 씀)
 * - 싫어요: 그 곡은 어느 목록에서든 건너뛰고, 그 가수는 추천(이어 듣기·빠른 선곡·믹스·좋아요 추천)에서 뺌
 *   (좋아요한 곡이 있는 가수는 그 곡만 빼고 가수는 그대로)
 * - 설정 '싫어요 목록'에서 되돌림
 */
object Taste {
    private const val K_SONGS = "m_dislike"
    private const val K_ARTISTS = "m_dislike_artist"

    @Volatile private var songs: List<Vid>? = null
    @Volatile private var artists: List<String>? = null
    // 빨리 찾게 (다음 곡 고를 때마다 봄)
    @Volatile private var ids: Set<String> = emptySet()
    @Volatile private var keys: Set<String> = emptySet()
    @Volatile private var artistKeys: Set<String> = emptySet()

    /** 싫어요 한 곡 (최근 것부터) */
    fun dislikedSongs(): List<Vid> = songs ?: load().also { setSongs(it) }

    /** 추천에서 뺀 가수 (최근 것부터) */
    fun blockedArtists(): List<String> = artists ?: Prefs.str(K_ARTISTS).split('\n').filter { it.isNotBlank() }.also { setArtists(it) }

    private fun setSongs(l: List<Vid>) {
        ids = l.map { it.id }.toHashSet()
        keys = l.map { key(it) }.toHashSet()
        songs = l
    }

    private fun setArtists(l: List<String>) {
        artistKeys = l.map { Match.norm(it) }.filter { it.isNotEmpty() }.toHashSet()
        artists = l
    }

    private fun load(): List<Vid> = try {
        val a = JSONArray(Prefs.str(K_SONGS).ifEmpty { "[]" })
        (0 until a.length()).mapNotNull { Vid.of(a.getJSONObject(it)) }
    } catch (_: Throwable) {
        emptyList()
    }

    private fun key(v: Vid) = Match.norm(v.title) + "|" + Match.norm(artist(v))

    /** 대표 가수 이름 (채널 이름의 'xx - Topic'·괄호 영문 이름 등은 떼고 비교) */
    private fun artist(v: Vid): String = v.channel.removeSuffix(" - Topic").substringBefore(" (").substringBefore(",").substringBefore(" & ").trim()

    private fun artistKey(v: Vid) = Match.norm(artist(v))

    /** 그 곡을 싫어요 했는지 (같은 노래의 다른 영상도) */
    fun isDisliked(v: Vid): Boolean {
        if (v.title.isEmpty() || dislikedSongs().isEmpty()) return false
        return v.id in ids || key(v) in keys
    }

    /** 추천에 넣어도 되는지 (싫어요 한 곡·뺀 가수가 아님) */
    fun ok(v: Vid): Boolean {
        if (isDisliked(v)) return false
        blockedArtists()
        val a = artistKey(v)
        return a.isEmpty() || a !in artistKeys
    }

    fun filter(l: List<Vid>): List<Vid> = if (dislikedSongs().isEmpty() && blockedArtists().isEmpty()) l else l.filter { ok(it) }

    /** 싫어요 (화면 스레드에서) — 좋아요였으면 뺌 */
    fun dislike(v: Vid) {
        if (Prefs.isLiked(v.id)) Prefs.toggleLike(v)
        val l = (listOf(v) + dislikedSongs().filter { it.id != v.id }).take(500)
        save(l)
        val a = artist(v)
        val likedArtist = Prefs.liked().any { artistKey(it) == Match.norm(a) }
        blockedArtists()
        if (a.isNotEmpty() && !likedArtist && Match.norm(a) !in artistKeys) {
            saveArtists((listOf(a) + blockedArtists()).take(300))
        }
        PlayLog.add("싫어요: ${v.title} · ${v.channel}" + if (likedArtist) " (좋아요한 가수라 곡만)" else " (가수도 추천에서 뺌)")
        Prefs.listeners.toList().forEach { it() }
    }

    fun undoSong(id: String) {
        save(dislikedSongs().filter { it.id != id })
        Prefs.listeners.toList().forEach { it() }
    }

    fun undoArtist(name: String) {
        saveArtists(blockedArtists().filter { it != name })
        Prefs.listeners.toList().forEach { it() }
    }

    /** 좋아요한 가수는 추천에서 뺀 목록에서 풀어 줌 */
    fun liked(v: Vid) {
        val a = artistKey(v)
        blockedArtists()
        if (a.isNotEmpty() && a in artistKeys) saveArtists(blockedArtists().filter { Match.norm(it) != a })
        if (isDisliked(v)) save(dislikedSongs().filter { it.id != v.id && key(it) != key(v) })
    }

    private fun save(l: List<Vid>) {
        setSongs(l)
        val a = JSONArray()
        l.forEach { a.put(it.json()) }
        Prefs.putStr(K_SONGS, a.toString())
    }

    private fun saveArtists(l: List<String>) {
        setArtists(l)
        Prefs.putStr(K_ARTISTS, l.joinToString("\n"))
    }

    /** 좋아요 추천: 이 곡과 비슷한 곡 (바탕 스레드 — 인터넷) */
    fun similar(v: Vid, exclude: Set<String>, n: Int = 3): List<Vid> {
        val real = Resolve.find(v) ?: return emptyList()
        val l = Yt.mix(real.id).ifEmpty { try { Yt.musicRelated(Yt.info(real.id)) } catch (_: Throwable) { emptyList() } }
        val seen = HashSet(exclude)
        return l.filter { it.id != real.id && ok(it) && seen.add(it.id) && seen.add(Match.norm(it.title)) }.take(n)
    }
}
