package com.featherx.tube

import android.content.Context
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

/**
 * 깃털뮤직 안드로이드 오토 목록 (재생 서비스가 부름)
 * 탭(오토가 보통 4개까지): 🏠 홈(빠른 선곡·믹스·차트·장르·다시 듣기) · 📻 라디오 · 📚 보관함 · 🧸 키즈 모드
 *   5개면 🏆 차트(+장르)를 따로, 6개면 🎼 장르도 따로
 * 키즈 모드면: 동요 홈 · 동요 차트(+동요 추천) · 보관함(동요만) · 🎵 일반 모드 (라디오 없음)
 *   5개면 🧸 동요 추천을 따로
 * 목록마다 맨 위 '🔀 섞어 듣기', 차트 곡은 '1위 · 가수'처럼 순위를 보여 줌
 * 맨 끝 탭 '🧸 키즈 모드'(키즈면 '🎵 일반 모드') + 오토 재생 화면 버튼(오토 연결 중에만)
 * 인터넷이 드는 목록(차트·믹스)은 열 때만 받고, 받아 둔 건 그대로 씀
 */
object AutoMusic {
    const val HOME = "m_home"
    const val CHARTS = "m_charts"
    const val GENRES = "m_genre"
    const val KIDS = "m_kidsrec"
    const val LIB = "m_lib"
    const val RECENT = "recent"
    const val LIKED = "m_liked"
    const val LISTS = "m_lists"
    /** 실시간 라디오 (방송사별 묶음 — 고른 방송의 묶음이 재생 목록) */
    const val RADIO = "m_radio"
    /** 라디오에서 나온 곡 (MBC·SBS 실시간 선곡 — 들으면서 나온 곡) */
    const val ONAIR = "m_onair"
    /** 보관함 옆 '🧸 키즈 모드' / '🎵 일반 모드' 탭 */
    const val MODE_TAB = "m_mode"

    /** 오토가 보여 줄 수 있는 탭 수 (오토가 알려 줌, 보통 4) — 모자라면 차트·장르·동요 추천을 다른 탭 안으로 */
    @Volatile var rootLimit = 4

    private const val BROWSABLE = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
    private const val PLAYABLE = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
    private const val GROUP = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT"
    private const val LIST = 1
    private const val GRID = 2

    /** 오토 목록 결과: 보여 줄 항목 + 고른 곡부터 이어 들을 곡들(목록 이름별) */
    class Page(val items: List<MediaItem>, val lists: Map<String, List<Vid>> = emptyMap())

    private var inited = false

    fun init(c: Context) {
        if (inited) return
        inited = true
        Charts.init(c)
        KidsRec.init(c)
        CarNow.init(c)
        // 오토로만 켠 경우(폰 화면을 안 염)에도 키즈 모드 이어 듣기는 동요로
        if (Mq.radioFrom == null) Mq.radioFrom = { ex -> if (Prefs.mKids) KidsRec.pool(ex) else null }
    }

    // ── 키즈 모드 켜고 끄기 (오토 목록 맨 위 항목 · 오토 재생 화면 버튼 · 폰 화면이 함께 씀) ──
    /** 오토 목록 항목 ID — 누르면 지금과 반대로 바꾸고 바로 틂 */
    const val MODE = "mode:kids"

    /** 폰 화면이 열려 있으면 화면도 맞춤 */
    val kidsListeners = ArrayList<() -> Unit>()

    fun setKids(on: Boolean) {
        if (Prefs.mKids == on) return
        Prefs.mKids = on
        PlayLog.add(if (on) "키즈 모드 켬" else "키즈 모드 끔")
        PlaybackService.refresh?.invoke()
        kidsListeners.toList().forEach { it() }
    }

    /** 바꾼 뒤 바로 틀 곡 — 키즈면 동요 빠른 선곡, 아니면 빠른 선곡 (바탕 스레드, 인터넷이 들 수 있음) */
    fun startList(): List<Vid> = try { quick() } catch (_: Throwable) { emptyList() }

    /** 오토 재생 화면 버튼 (오토에 연결돼 있을 때만 — 폰 잠금 화면에서 아이가 끄지 않게) */
    fun modeButton(): androidx.media3.session.CommandButton? {
        if (!CarState.connected) return null
        val kids = Prefs.mKids
        return androidx.media3.session.CommandButton.Builder(androidx.media3.session.CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(if (kids) R.drawable.ic_aa_music else R.drawable.ic_aa_kids)
            .setDisplayName(if (kids) "키즈 모드 끄기" else "키즈 모드 켜기")
            .setSessionCommand(androidx.media3.session.SessionCommand(PlaybackService.CMD_KIDS, Bundle.EMPTY))
            .build()
    }

    fun toggleLyrics() = CarNow.toggle()

    private fun cmd(icon: Int, name: String, action: String) = androidx.media3.session.CommandButton.Builder(androidx.media3.session.CommandButton.ICON_UNDEFINED)
        .setCustomIconResId(icon)
        .setDisplayName(name)
        .setSessionCommand(androidx.media3.session.SessionCommand(action, Bundle.EMPTY))
        .build()

    /**
     * 오토 재생 화면 버튼 (오토에 연결돼 있을 때만)
     * 노래: ♡ 좋아요(비슷한 곡 큐레이션) · 👎 싫어요(넘기고 비슷한 곡 덜) · 가사 보기 · 🧸 키즈 모드
     * 라디오: ☆ 즐겨찾기 · 🧸 키즈 모드
     */
    fun carButtons(): List<androidx.media3.session.CommandButton> {
        if (!CarState.connected) return emptyList()
        val v = Mq.current()
        val out = ArrayList<androidx.media3.session.CommandButton>()
        if (v != null && Radio.isRadio(v)) {
            val fav = Radio.isFav(v.id)
            out += cmd(if (fav) R.drawable.ic_star else R.drawable.ic_star_o, if (fav) "즐겨찾기 빼기" else "즐겨찾기", PlaybackService.CMD_FAV)
            if (RadioTap.usable(v.id)) out += cmd(R.drawable.ic_search, "곡 찾기", PlaybackService.CMD_FIND)
        } else if (v != null && !Resolve.pending(v)) {
            val liked = Prefs.isLiked(v.id)
            out += cmd(if (liked) R.drawable.ic_heart else R.drawable.ic_heart_o, if (liked) "좋아요 취소" else "좋아요", PlaybackService.CMD_LIKE)
            out += cmd(R.drawable.ic_thumb_down, "싫어요", PlaybackService.CMD_DISLIKE)
            out += cmd(if (Prefs.mCarLyrics) R.drawable.ic_lyrics else R.drawable.ic_lyrics_off, if (Prefs.mCarLyrics) "가사 끄기" else "가사 보기", PlaybackService.CMD_LYRIC)
        }
        modeButton()?.let { out += it }
        return out
    }

    /** 버튼이 바뀌었는지 (같으면 다시 보내지 않음) */
    fun carSig(): String {
        if (!CarState.connected) return "off"
        val v = Mq.current()
        return "${Prefs.mKids}|${v?.id}|" + when {
            v == null -> ""
            Radio.isRadio(v) -> "r${Radio.isFav(v.id)}"
            Resolve.pending(v) -> "p"
            else -> "${Prefs.isLiked(v.id)}|${Prefs.mCarLyrics}"
        }
    }

    private fun modeItem(): MediaItem {
        val kids = Prefs.mKids
        val art = android.net.Uri.parse("android.resource://${BuildConfig.APPLICATION_ID}/" + (if (kids) R.drawable.aa_kids_off else R.drawable.aa_kids_on))
        val ex = Bundle().apply { putString(GROUP, "🧸 키즈 모드") }
        return MediaItem.Builder()
            .setMediaId(MODE)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(if (kids) "🎵 키즈 모드 끄기" else "🧸 키즈 모드 켜기")
                    .setSubtitle(if (kids) "누르면 모든 화면이 원래대로 · 빠른 선곡 재생" else "누르면 모든 화면이 동요로 · 동요 바로 재생")
                    .setArtworkUri(art)
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
                    .setExtras(ex)
                    .build(),
            )
            .build()
    }

    private val mixes = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Vid>>>()

    // ── 항목 만들기 ──
    private fun folder(id: String, title: String, sub: String, art: String = "", children: Int = LIST, group: String? = null): MediaItem {
        val ex = Bundle().apply {
            putInt(BROWSABLE, children)
            putInt(PLAYABLE, children)
            group?.let { putString(GROUP, it) }
        }
        val md = MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(sub)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            .setExtras(ex)
        if (art.isNotEmpty()) md.setArtworkUri(ArtProvider.uri(art))
        return MediaItem.Builder().setMediaId(id).setMediaMetadata(md.build()).build()
    }

    private fun song(v: Vid, audioOnly: Boolean, group: String? = null, sub: String? = null): MediaItem {
        val it = Hub.item(v, audioOnly)
        val ex = Bundle(it.mediaMetadata.extras ?: Bundle())
        group?.let { g -> ex.putString(GROUP, g) }
        val md = it.mediaMetadata.buildUpon().setExtras(ex)
            .setMediaType(if (Radio.isRadio(v)) MediaMetadata.MEDIA_TYPE_RADIO_STATION else MediaMetadata.MEDIA_TYPE_MUSIC)
        sub?.let { s -> md.setSubtitle(s) }
        return it.buildUpon().setMediaMetadata(md.build()).build()
    }

    /** 목록 맨 위 '🔀 섞어 듣기' — 누르면 그 목록을 섞어서 */
    private fun shuffleItem(key: String, n: Int): MediaItem = MediaItem.Builder()
        .setMediaId("shuffle:$key")
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle("🔀 섞어 듣기").setSubtitle("${n}곡").setIsPlayable(true).setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST).build(),
        )
        .build()

    // ── 뿌리: 탭 — 보관함 옆 맨 끝은 늘 키즈 모드 바꾸기 탭 ──
    /** 키즈: 동요 추천 탭을 따로 둘 자리가 있는지 */
    private val kidsTab: Boolean get() = rootLimit >= 5
    /** 일반: 차트 탭을 따로 (없으면 홈 안에) */
    private val chartsTab: Boolean get() = rootLimit >= 5
    /** 일반: 장르 탭을 따로 (없으면 차트 탭, 차트 탭도 없으면 홈 안에) */
    private val genresTab: Boolean get() = rootLimit >= 6

    fun root(): List<MediaItem> = if (Prefs.mKids) listOfNotNull(
        folder(HOME, "🏠 동요 홈", "빠른 선곡 · 다시 듣기", children = GRID),
        folder(CHARTS, "🏆 동요 차트", if (kidsTab) "멜론 · 지니 동요" else "멜론 · 지니 동요 · 동요 추천"),
        if (kidsTab) folder(KIDS, "🧸 동요 추천", "핑크퐁 · 뽀로로 · 자장가", children = GRID) else null,
        folder(LIB, "📚 보관함", "좋아요 · 최근 · 플레이리스트"),
        folder(MODE_TAB, "🎵 일반 모드", "키즈 모드 끄기", children = GRID),
    ) else listOfNotNull(
        folder(HOME, "🏠 홈", if (chartsTab) "빠른 선곡 · 믹스 · 다시 듣기" else "빠른 선곡 · 믹스 · 차트 · 장르", children = GRID),
        if (chartsTab) folder(CHARTS, "🏆 차트", if (genresTab) "깃털 종합 · 멜론 · 지니 · 스포티파이 …" else "차트 · 장르") else null,
        if (genresTab) folder(GENRES, "🎼 장르", "발라드 · 댄스 · 힙합 · 트로트 …") else null,
        folder(RADIO, "📻 라디오", "교통방송 · KBS · MBC · SBS 실시간", children = GRID),
        folder(LIB, "📚 보관함", "좋아요 · 최근 · 플레이리스트"),
        folder(MODE_TAB, "🧸 키즈 모드", "동요만 듣기", children = GRID),
    )

    /** 차트 폴더들 (그 묶음 제목) */
    private fun chartFolders(group: String?): List<MediaItem> = Charts.kinds().map { k ->
        folder("chart:${k.key}", "${k.name} TOP100", k.about, Charts.cached(k.key).firstOrNull()?.v?.thumb.orEmpty(), group = group)
    }

    private fun genreFolders(group: String?): List<MediaItem> = Charts.GENRE_KINDS.map { k ->
        folder("chart:${k.key}", k.name, "멜론 ${k.name} 일간 TOP100", Charts.cached(k.key).firstOrNull()?.v?.thumb.orEmpty(), group = group)
    }

    /**
     * 라디오 탭: ⭐ 즐겨찾기 · 🕘 최근 들은 방송(바로 재생) + 방송사 묶음 폴더 — 운전 중엔 목록이 짧아야 해서 묶음으로
     * 즐겨찾기·최근 칸은 'radio:방송@fav'처럼 어느 칸인지 붙여 둠 → 고르면 그 칸끼리 ⏮⏭ (같은 방송이 방송사 묶음에도 있어서)
     */
    private fun radioPage(): Page {
        val out = ArrayList<MediaItem>()
        val lists = HashMap<String, List<Vid>>()
        val favs = Radio.favs().map { Radio.vid(it) }
        if (favs.isNotEmpty()) {
            lists["radio:fav"] = favs
            favs.forEach { out += radioItem(it, "fav", "⭐ 즐겨찾기") }
        }
        val recent = Radio.recent().filter { s -> favs.none { it.id == Radio.PREFIX + s.id } }.take(4).map { Radio.vid(it) }
        // 칸 부제에 지금 방송 (받아 두면 오토 목록을 다시 그림)
        RadioNow.want((favs + recent).map { it.id })
        if (recent.isNotEmpty()) {
            lists["radio:recent"] = recent
            recent.forEach { out += radioItem(it, "recent", "🕘 최근 들은 방송") }
        }
        // 라디오에서 나온 곡 (나중에 찾아 듣기) — 들은 적이 있을 때만
        val heard = RadioSong.history()
        heard.firstOrNull()?.let { last ->
            out += folder(ONAIR, "🎵 라디오·찾은 곡", "${heard.distinctBy { it.key() }.size}곡 · 방금 ${last.line()}", last.art(), LIST, "🎵 나온 곡")
        }
        Radio.GROUPS.forEachIndexed { i, g ->
            val l = Radio.ALL.filter { it.group == g }
            out += folder("rg:$i", g, l.take(3).joinToString(" · ") { it.ch } + " …", Radio.ART + l.first().id, GRID, "📡 방송사별")
        }
        return Page(out, lists)
    }

    private fun kidsOnly(l: List<Vid>) = if (Prefs.mKids) l.filter { Prefs.kidsHas(it.id) } else l

    /** 빠른 선곡 (폰 홈과 같은 것 — 폰에서 만든 걸 그대로, 없으면 종합 차트 위쪽) */
    private fun quick(): List<Vid> {
        if (Prefs.mKids) return Charts.get("kall").take(20).map { it.v }.ifEmpty { KidsRec.get(KidsRec.SHELVES.first()) }
        try {
            val j = org.json.JSONObject(Prefs.str("m_quick"))
            val a = j.getJSONArray("l")
            val l = KidsRec.notKids((0 until a.length()).mapNotNull { Vid.of(a.getJSONObject(it)) })
            if (l.isNotEmpty()) return l
        } catch (_: Exception) {
        }
        return Charts.get("all").take(20).map { it.v }
    }

    /** 백그라운드에서 — 인터넷이 들 수 있음 */
    fun children(parentId: String, audioOnly: Boolean): Page? {
        val kids = Prefs.mKids
        return when {
            parentId == HOME -> {
                val out = ArrayList<MediaItem>()
                val lists = HashMap<String, List<Vid>>()
                val q = quick()
                if (q.isNotEmpty()) {
                    lists["home:quick"] = q
                    q.take(8).forEach { out += song(it, audioOnly, "⚡ 빠른 선곡") }
                }
                if (!kids) {
                    val seeds = KidsRec.seeds(6).ifEmpty { KidsRec.notKids(Prefs.liked()).take(6) }
                    seeds.forEach { s -> out += folder("mix:${s.id}", "${s.title} 믹스", s.channel, s.thumb, LIST, "🎛️ 나를 위한 믹스") }
                    if (chartsTab) {
                        out += folder("chart:all", "깃털 종합 TOP100", "7개 차트 종합", Charts.cached("all").firstOrNull()?.v?.thumb.orEmpty(), LIST, "🏆 인기 차트")
                        out += folder("chart:melon", "멜론 TOP100", "매시 갱신", Charts.cached("melon").firstOrNull()?.v?.thumb.orEmpty(), LIST, "🏆 인기 차트")
                    } else {
                        // 탭이 4개뿐인 오토: 차트·장르를 홈 안에 (라디오 탭에 자리를 내줌)
                        out += chartFolders("🏆 차트")
                        out += genreFolders("🎼 장르")
                    }
                } else {
                    KidsRec.SHELVES.take(4).forEachIndexed { i, sh ->
                        out += folder("kr:$i", "${sh.emoji} ${sh.title}", "동요 추천", KidsRec.cached(sh).firstOrNull()?.thumb.orEmpty(), LIST, "🧸 동요 추천")
                    }
                }
                // 다시 듣기: 키즈 모드면 동요만, 일반 모드면 동요 빼고
                val hist = (if (kids) kidsOnly(Prefs.history()) else KidsRec.notKids(Prefs.history())).take(20)
                if (hist.isNotEmpty()) {
                    lists["home:recent"] = hist
                    hist.take(8).forEach { out += song(it, audioOnly, "🕘 다시 듣기") }
                }
                Page(out, lists)
            }
            parentId == CHARTS -> {
                val out = ArrayList<MediaItem>()
                // 장르(키즈면 동요 추천) 탭이 따로 없으면 차트 탭 아래에
                val more = if (kids) !kidsTab else !genresTab
                out += chartFolders(if (!more) null else if (kids) "🏆 동요 차트" else "🏆 차트")
                if (more && !kids) out += genreFolders("🎼 장르")
                if (more && kids) KidsRec.SHELVES.forEachIndexed { i, sh ->
                    out += folder("kr:$i", "${sh.emoji} ${sh.title}", "동요 추천", KidsRec.cached(sh).firstOrNull()?.thumb.orEmpty(), group = "🧸 동요 추천")
                }
                Page(out)
            }
            parentId == RADIO -> if (kids) Page(emptyList()) else radioPage()
            parentId.startsWith("rg:") -> {
                val g = Radio.GROUPS.getOrNull(parentId.removePrefix("rg:").toIntOrNull() ?: -1) ?: return Page(emptyList())
                val l = Radio.vids(g)
                RadioNow.want(l.map { it.id })
                Page(l.map { song(it, true) }, mapOf(parentId to l))
            }
            parentId == ONAIR -> songs(ONAIR, RadioSong.vids(), audioOnly)
            parentId == MODE_TAB -> Page(listOf(modeItem()))
            parentId == GENRES -> Page(genreFolders(null))
            parentId == KIDS -> Page(
                KidsRec.SHELVES.mapIndexed { i, sh -> folder("kr:$i", "${sh.emoji} ${sh.title}", "동요 추천", KidsRec.cached(sh).firstOrNull()?.thumb.orEmpty()) },
            )
            parentId == LIB -> Page(
                listOf(
                    folder(RECENT, if (kids) "🕘 최근 들은 동요" else "🕘 최근 들은 곡", "다시 듣기", children = GRID),
                    folder(LIKED, if (kids) "❤️ 좋아하는 동요" else "❤️ 좋아요 표시한 곡", "${kidsOnly(Prefs.liked()).size}곡", children = GRID),
                    folder(LISTS, "📂 내 플레이리스트", "${lists().size}개"),
                ),
            )
            parentId == RECENT -> songs(RECENT, kidsOnly(Prefs.history()).take(60), audioOnly)
            parentId == LIKED -> songs(LIKED, kidsOnly(Prefs.liked()).take(200), audioOnly)
            parentId == LISTS -> Page(lists().map { folder("pl:" + it.id, it.name, "${it.songs.size}곡", it.songs.firstOrNull()?.thumb.orEmpty(), GRID) })
            parentId.startsWith("pl:") -> songs(parentId, Prefs.plist(parentId.removePrefix("pl:"))?.songs?.take(300).orEmpty(), audioOnly)
            parentId.startsWith("chart:") -> {
                val kind = parentId.removePrefix("chart:")
                val l = Charts.get(kind)
                val vids = l.map { it.v }
                Page(
                    (if (vids.isEmpty()) emptyList() else listOf(shuffleItem(parentId, vids.size))) +
                        l.map { e -> song(e.v, audioOnly, sub = "${e.rank}위 · ${e.v.channel}") },
                    mapOf(parentId to vids),
                )
            }
            parentId.startsWith("mix:") -> {
                val id = parentId.removePrefix("mix:")
                val now = System.currentTimeMillis()
                val l = mixes[id]?.takeIf { now - it.first < 3_600_000L }?.second
                    ?: Yt.mix(id).also { if (it.isNotEmpty()) mixes[id] = now to it }
                songs(parentId, Taste.filter(l), audioOnly)
            }
            parentId.startsWith("kr:") -> {
                val sh = KidsRec.SHELVES.getOrNull(parentId.removePrefix("kr:").toIntOrNull() ?: -1) ?: return Page(emptyList())
                songs(parentId, KidsRec.get(sh), audioOnly)
            }
            else -> null
        }
    }

    private fun radioItem(v: Vid, from: String, group: String): MediaItem =
        song(v, true, group).buildUpon().setMediaId(v.id + "@" + from).build()

    private fun songs(key: String, l: List<Vid>, audioOnly: Boolean): Page =
        Page((if (l.size > 1) listOf(shuffleItem(key, l.size)) else emptyList()) + l.map { song(it, audioOnly) }, mapOf(key to l))

    private fun lists(): List<Plist> = Prefs.plists().let { l ->
        if (!Prefs.mKids) l else l.filter { p -> Prefs.kidsHas("pl:" + p.id) || (p.songs.isNotEmpty() && p.songs.all { Prefs.kidsHas(it.id) }) }
    }

    /** 시험용: 오토 목록을 한 번씩 열어 로그로 (UpdateTest처럼 셸만) */
    fun dump(audioOnly: Boolean = true) {
        val log = { m: String -> android.util.Log.d("tube-auto", m) }
        log("뿌리: " + root().joinToString(" | ") { it.mediaMetadata.title.toString() })
        for (tab in root()) {
            val p = children(tab.mediaId, audioOnly) ?: continue
            log("[${tab.mediaMetadata.title}] ${p.items.size}개: " + p.items.take(14).joinToString(" | ") { i ->
                val g = i.mediaMetadata.extras?.getString(GROUP)
                (if (g != null) "($g) " else "") + i.mediaMetadata.title + (if (i.mediaMetadata.isBrowsable == true) "▸" else "")
            })
            // 탭 안 첫 폴더 하나씩 더 열어 봄 (차트·장르·믹스)
            p.items.filter { it.mediaMetadata.isBrowsable == true }.take(if (tab.mediaId == GENRES) 3 else 2).forEach { f ->
                val c = children(f.mediaId, audioOnly)
                log("  ${f.mediaMetadata.title} → ${c?.items?.size ?: -1}개: " + c?.items?.take(4)?.joinToString(" | ") { "${it.mediaMetadata.title} / ${it.mediaMetadata.subtitle}" })
            }
        }
    }
}

/** 시험용: 셸만 보낼 수 있음 — 오토 목록(탭·첫 폴더)을 한 번씩 열어 로그('tube-auto')로 */
class AutoTest : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, i: android.content.Intent) {
        if (i.action != "com.featherx.tube.TEST_AUTO") return
        // 오토 연결 흉내 (재생 화면 '키즈 모드' 버튼 시험) — 깃털뮤직엔 TestReceiver가 없어서 여기서
        if (i.hasExtra("car")) {
            CarState.set(i.getBooleanExtra("car", false))
            return
        }
        // 1분에서 막히는 주소 흉내 + 오토 가사: 한 곡을 틀고 5초마다 위치·오토 글자 기록
        i.getStringExtra("play")?.let { id ->
            StreamFix.testCap = i.getLongExtra("cap", 0L)
            if (!Prefs.mCarLyrics) CarNow.toggle()
            Mq.start(listOf(Vid(id, i.getStringExtra("t") ?: id, i.getStringExtra("a") ?: "")), 0)
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            // 긴 글이 좌우로 움직이는지: 처음 40초는 0.5초마다 바뀐 글자만
            var last = ""
            for (k in 1..80) h.postDelayed({
                val now = "${CarText.title ?: "-"} | ${CarText.sub}"
                if (now != last) android.util.Log.i("tube-slide", now)
                last = now
            }, k * 500L)
            for (k in 1..22) h.postDelayed({
                val p = Hub.peek()
                android.util.Log.i("tube-cap", "${k * 5}초: 위치=${(p?.currentPosition ?: -1) / 1000} 받아 둔 곳=${(p?.bufferedPosition ?: -1) / 1000} 상태=${p?.playbackState} 오류=${p?.playerError?.errorCodeName} · ${CarText.title ?: "-"} | ${CarText.sub}")
                if (k == 22) {
                    StreamFix.testCap = 0L
                    if (Prefs.mCarLyrics) CarNow.toggle()
                }
            }, k * 5000L)
            return
        }
        AutoMusic.init(c)
        // 앱이 열려 있을 때만 쓰는 시험이라 끝날 때까지 프로세스가 살아 있음
        Yt.io.execute {
            try { AutoMusic.dump() } catch (e: Throwable) { android.util.Log.w("tube-auto", "실패", e) }
        }
    }
}
