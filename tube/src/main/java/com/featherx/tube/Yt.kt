package com.featherx.tube

import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.feed.FeedInfo
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 유튜브 정보 (NewPipe Extractor)
 * - 영상 정보는 3시간 동안 기억 (재생 주소는 6시간쯤 지나면 만료)
 * - 화면·오토·플레이어가 같은 정보를 두 번 받지 않게 한 곳에서
 */
object Yt {
    val io: ExecutorService = Executors.newFixedThreadPool(4, PlayLog.threads("tube-io"))
    /** 재생에 바로 필요한 일 (재생 주소 풀기·차례 온 차트 곡 찾기) — 가사·차트 받기에 밀리지 않게 따로 */
    val fast: ExecutorService = Executors.newFixedThreadPool(2, PlayLog.threads("tube-play", Thread.NORM_PRIORITY + 1))
    /** 미리 받아 두기 (다음다음 곡) — 하나씩 천천히 */
    val pre: ExecutorService = Executors.newSingleThreadExecutor(PlayLog.threads("tube-pre", Thread.MIN_PRIORITY))
    private val feedPool: ExecutorService = Executors.newFixedThreadPool(4, PlayLog.threads("tube-feed"))

    private val ID = Regex("(?:[?&]v=|youtu\\.be/|/shorts/|/live/|/embed/|/v/)([A-Za-z0-9_-]{11})")
    private val BARE = Regex("^[A-Za-z0-9_-]{11}$")

    fun idOf(s: String?): String? {
        if (s.isNullOrEmpty()) return null
        ID.find(s)?.let { return it.groupValues[1] }
        return if (BARE.matches(s)) s else null
    }

    fun watchUrl(id: String) = "https://www.youtube.com/watch?v=$id"
    fun mwebWatch(id: String) = "https://m.youtube.com/watch?v=$id"
    fun thumb(id: String) = "https://i.ytimg.com/vi/$id/mqdefault.jpg"

    /** 원하는 폭에 가장 가까운 그림 주소 */
    fun image(list: List<Image>?, want: Int): String {
        if (list.isNullOrEmpty()) return ""
        val known = list.filter { it.width > 0 }
        val pick = if (known.isEmpty()) list.last() else known.filter { it.width >= want }.minByOrNull { it.width } ?: known.maxByOrNull { it.width }!!
        val u = pick.url ?: return ""
        return if (u.startsWith("//")) "https:$u" else u
    }

    // ── 영상 정보 ──
    private class Hit(val info: StreamInfo, val at: Long)

    private val cache = object : LinkedHashMap<String, Hit>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Hit>?): Boolean = size > 40
    }
    private const val TTL = 3 * 60 * 60 * 1000L

    fun cached(id: String): StreamInfo? = synchronized(cache) {
        cache[id]?.takeIf { System.currentTimeMillis() - it.at < TTL }?.info
    }

    /** 같은 영상을 여러 곳(화면·플레이어·자동재생)에서 동시에 물으면 한 번만 받음 */
    private val inflight = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /** 영상 정보 (다른 스레드에서) */
    fun info(id: String, fresh: Boolean = false): StreamInfo {
        if (!fresh) cached(id)?.let { return it }
        val lock = inflight.getOrPut(id) { Any() }
        synchronized(lock) {
            try {
                // 기다리는 동안 다른 쪽이 받아 왔으면 그것을
                if (!fresh) cached(id)?.let { return it }
                val i = fetchInfo(id)
                synchronized(cache) { cache[id] = Hit(i, System.currentTimeMillis()) }
                return i
            } finally {
                inflight.remove(id, lock)
            }
        }
    }

    /**
     * 기본 통로(NewPipe) → 안 되면 두 번째 통로(어린이용 영상 등, [AltPlayer])
     * - 두 번째 통로로만 열린 영상은 다음부터 바로 그쪽으로 (요청 한 번 아낌)
     */
    private fun fetchInfo(id: String): StreamInfo {
        var altErr: Throwable? = null
        if (AltPlayer.knows(id)) {
            try { return AltPlayer.info(id) } catch (e: Throwable) { altErr = e }
        }
        val first = try {
            StreamInfo.getInfo(ServiceList.YouTube, watchUrl(id))
        } catch (e: Throwable) {
            if (!AltPlayer.worth(e)) throw e
            val e2 = altErr ?: try { return AltPlayer.info(id) } catch (x: Throwable) { x }
            e.addSuppressed(e2)
            throw Blocked(e, e2)
        }
        // 정보는 왔는데 재생 형식이 하나도 없을 때도 한 번 더
        val empty = first.audioStreams.isNullOrEmpty() && first.videoStreams.isNullOrEmpty() &&
            first.videoOnlyStreams.isNullOrEmpty() && first.hlsUrl.isNullOrEmpty()
        if (!empty || altErr != null) return first
        return try { AltPlayer.info(id) } catch (_: Throwable) { first }
    }

    /** 기본·두 번째 통로 모두 못 연 영상 (대개 '어린이용' 지정 영상) — 알림 문구를 따로 쓰려고 */
    class Blocked(first: Throwable, second: Throwable) :
        org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException(
            "두 통로 모두 막힘 · ${first.message} / ${second.message}", first,
        ) {
        /** 두 번째 통로가 '봇 확인(로그인)'을 요구했는지 */
        val loginWall = second is org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
    }

    fun forget(id: String) {
        synchronized(cache) { cache.remove(id) }
    }

    private fun live(t: StreamType?) = t == StreamType.LIVE_STREAM || t == StreamType.AUDIO_LIVE_STREAM

    fun vid(i: StreamInfo): Vid = Vid(
        id = i.id,
        title = i.name ?: "",
        channel = i.uploaderName ?: "",
        channelUrl = i.uploaderUrl ?: "",
        thumb = image(i.thumbnails, 480).ifEmpty { thumb(i.id) },
        avatar = image(i.uploaderAvatars, 88),
        duration = i.duration,
        views = i.viewCount,
        date = i.textualUploadDate ?: "",
        live = live(i.streamType),
    )

    fun vid(s: StreamInfoItem): Vid? {
        val id = idOf(s.url) ?: return null
        return Vid(
            id = id,
            title = s.name ?: "",
            channel = s.uploaderName ?: "",
            channelUrl = s.uploaderUrl ?: "",
            thumb = image(s.thumbnails, 480).ifEmpty { thumb(id) },
            avatar = image(s.uploaderAvatars, 88),
            duration = s.duration,
            views = s.viewCount,
            date = s.textualUploadDate ?: "",
            live = live(s.streamType),
            short = s.isShortFormContent,
        )
    }

    /** 다음 동영상 (쇼츠는 뺌) */
    fun related(i: StreamInfo): List<Vid> =
        i.relatedItems.orEmpty().filterIsInstance<StreamInfoItem>().mapNotNull { vid(it) }.filter { !it.short }

    fun search(q: String): List<Vid> {
        val yt = ServiceList.YouTube
        val h = yt.searchQHFactory.fromQuery(q, listOf("videos"), "")
        return SearchInfo.getInfo(yt, h).relatedItems.orEmpty().filterIsInstance<StreamInfoItem>().mapNotNull { vid(it) }.filter { !it.short }
    }

    // ── 깃털뮤직 ──
    /** 유튜브 뮤직 앨범아트(정사각)는 작은 그림 주소로 옴 → 큰 그림으로 */
    private val ART_SIZE = Regex("=(w\\d+-h\\d+|s\\d+)[^/=]*$")

    fun bigArt(u: String, px: Int = 544): String = when {
        (u.contains("googleusercontent.com") || u.contains("ggpht.com")) && ART_SIZE.containsMatchIn(u) -> u.replace(ART_SIZE, "=w$px-h$px-l90-rj")
        // 멜론 앨범아트: .../melon/resize/120/... → 원하는 크기
        u.contains("melon.co.kr") && MELON_SIZE.containsMatchIn(u) -> u.replace(MELON_SIZE, "/resize/$px")
        // 지니: ..._140x140.JPG (200·600만 있음)
        u.contains("genie.co.kr") && GENIE_SIZE.containsMatchIn(u) -> u.replace(GENIE_SIZE) { m -> val n = if (px <= 200) 200 else 600; "_${n}x$n.${m.groupValues[1]}" }
        // FLO: /dims/resize/200x200/
        u.contains("music-flo.com") && FLO_SIZE.containsMatchIn(u) -> u.replace(FLO_SIZE) { val n = step(px, intArrayOf(75, 140, 200, 350, 500, 1000)); "/dims/resize/${n}x$n/" }
        // 벅스: /album/images/200/
        u.contains("bugsm.co.kr") && BUGS_SIZE.containsMatchIn(u) -> u.replace(BUGS_SIZE) { "/images/${step(px, intArrayOf(50, 130, 200, 350, 500, 1000))}/" }
        // 애플: /100x100bb.jpg
        u.contains("mzstatic.com") && APPLE_SIZE.containsMatchIn(u) -> u.replace(APPLE_SIZE, "/${px}x${px}bb.jpg")
        else -> u
    }

    private val MELON_SIZE = Regex("/resize/\\d+")
    private val GENIE_SIZE = Regex("_\\d+x\\d+\\.(JPG|jpg|PNG|png)")
    private val FLO_SIZE = Regex("/dims/resize/\\d+x\\d+/")
    private val BUGS_SIZE = Regex("/images/\\d+/")
    private val APPLE_SIZE = Regex("/\\d+x\\d+bb\\.(jpg|png|webp)")

    /** 원하는 크기보다 큰 것 중 가장 작은 크기 */
    private fun step(px: Int, sizes: IntArray): Int = sizes.firstOrNull { it >= px } ?: sizes.last()

    /** 정사각 앨범아트인지 (아니면 영상 썸네일 → 가운데를 잘라 씀) */
    fun squareArt(u: String): Boolean = listOf("googleusercontent.com", "ggpht.com", "melon.co.kr", "genie.co.kr", "music-flo.com", "bugsm.co.kr", "mzstatic.com", "sbs.co.kr/radio/playlist/").any { u.contains(it) }

    /** 앨범아트 주소: 정사각 그림이 있으면 그것, 없으면 영상 썸네일(검은 띠 없는 것) */
    fun art(v: Vid, big: Boolean = false): String =
        if (v.thumb.startsWith(Radio.ART)) (if (big) v.thumb + "?big" else v.thumb)
        else if (squareArt(v.thumb)) bigArt(v.thumb, if (big) 720 else 226)
        else if (big) "https://i.ytimg.com/vi/${v.id}/hq720.jpg" else thumb(v.id)

    /** 음악 검색: 유튜브 뮤직 '노래' (앨범아트·가수 이름), 못 찾으면 일반 동영상 검색 */
    fun music(q: String): List<Vid> = musicSongs(q).ifEmpty { search(q) }

    /** 유튜브 뮤직 '노래'만 (길이·가수 이름 포함) */
    fun musicSongs(q: String): List<Vid> {
        val yt = ServiceList.YouTube
        return try {
            val h = yt.searchQHFactory.fromQuery(q, listOf("music_songs"), "")
            SearchInfo.getInfo(yt, h).relatedItems.orEmpty().filterIsInstance<StreamInfoItem>()
                .mapNotNull { s -> vid(s)?.let { v -> v.copy(thumb = bigArt(image(s.thumbnails, 120).ifEmpty { v.thumb }), short = false) } }
                .filter { !it.live }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** 이어 듣기에 붙일 비슷한 곡 (실시간·쇼츠·한 시간짜리 모음은 뺌) */
    fun musicRelated(i: StreamInfo): List<Vid> =
        related(i).filter { !it.live && (it.duration <= 0 || it.duration in 60..900) }

    /** 유튜브 믹스: 그 곡으로 만든 재생목록 (비슷한 노래 20여 곡, 실시간·쇼츠·긴 모음 뺌) */
    fun mix(id: String): List<Vid> = try {
        val pi = org.schabi.newpipe.extractor.playlist.PlaylistInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id&list=RD$id")
        pi.relatedItems.orEmpty().mapNotNull { vid(it) }
            .filter { it.id != id && !it.live && !it.short && (it.duration <= 0 || it.duration in 60..900) }
    } catch (_: Throwable) {
        emptyList()
    }

    /** 유튜브 재생목록의 곡들 (인기 차트 등) */
    fun playlist(id: String): List<Vid> = try {
        val pi = org.schabi.newpipe.extractor.playlist.PlaylistInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/playlist?list=$id")
        val out = ArrayList<Vid>()
        pi.relatedItems.orEmpty().mapNotNullTo(out) { vid(it) }
        var page = pi.nextPage
        // 100곡까지 (한 번에 다 안 오면 다음 쪽)
        while (out.size < 100 && page != null) {
            val more = org.schabi.newpipe.extractor.playlist.PlaylistInfo.getMoreItems(ServiceList.YouTube, "https://www.youtube.com/playlist?list=$id", page)
            more.items.orEmpty().mapNotNullTo(out) { vid(it) }
            page = more.nextPage
        }
        out.take(100)
    } catch (_: Throwable) {
        emptyList()
    }

    /** 인기 음악 (유튜브 인기 목록 중 음악, 없으면 빈 목록) */
    fun hotMusic(fresh: Boolean = false): List<Vid> {
        val id = kiosks().firstOrNull { it.contains("music", true) } ?: return emptyList()
        return kiosk(id, fresh)
    }

    // ── 목록 기억 (앱을 껐다 켜도 홈·구독이 바로 뜨고, 유튜브에 같은 걸 또 묻지 않게) ──
    private var dir: java.io.File? = null

    fun init(c: android.content.Context) {
        dir = java.io.File(c.cacheDir, "lists")
    }

    private class Saved(val at: Long, val key: String, val list: List<Vid>)

    private fun readSaved(name: String): Saved? = try {
        val f = java.io.File(dir ?: throw IllegalStateException(), "$name.json")
        if (!f.exists()) null else {
            val o = org.json.JSONObject(f.readText())
            val a = o.getJSONArray("l")
            Saved(o.optLong("at"), o.optString("k"), (0 until a.length()).mapNotNull { n -> a.optJSONObject(n)?.let { Vid.of(it) } })
        }
    } catch (_: Throwable) {
        null
    }

    private val saveLock = Any()

    private fun writeSaved(name: String, at: Long, key: String, l: List<Vid>) {
        val d = dir ?: return
        synchronized(saveLock) {
            try {
                d.mkdirs()
                val a = org.json.JSONArray()
                l.forEach { a.put(it.json()) }
                val tmp = java.io.File(d, "$name.tmp")
                tmp.writeText(org.json.JSONObject().put("at", at).put("k", key).put("l", a).toString())
                if (!tmp.renameTo(java.io.File(d, "$name.json"))) tmp.delete()
            } catch (_: Throwable) {
            }
        }
    }

    private const val STALE_MAX = 2 * 24 * 60 * 60 * 1000L

    // ── 구독 새 영상 (채널마다 RSS — 가볍고 빠름) ──
    @Volatile
    private var feedCache: Saved? = null
    @Volatile
    private var feedRead = false

    /** 구독 목록이 바뀌면 기억해 둔 새 영상도 버림 */
    private fun subsKey(chs: List<Chan> = Prefs.subs()): String = chs.map { it.url.substringAfterLast('/') }.sorted().joinToString(",").hashCode().toString()

    private fun feedMem(): Saved? {
        if (feedCache == null && !feedRead) {
            feedRead = true
            readSaved("feed")?.let { s -> if (s.key == subsKey()) feedCache = s }
        }
        return feedCache
    }

    /** 15분 안에 받은 구독 새 영상 (없으면 null → 새로 받아야 함) */
    fun feedCached(): List<Vid>? = feedMem()?.takeIf { System.currentTimeMillis() - it.at < 15 * 60_000 }?.list

    /** 오래됐어도 일단 보여 줄 목록 (새로 받는 동안) */
    fun feedStale(): List<Vid>? = feedMem()?.takeIf { System.currentTimeMillis() - it.at < STALE_MAX }?.list

    fun feed(chs: List<Chan>, fresh: Boolean = false): List<Vid> {
        if (!fresh) feedCached()?.let { return it }
        if (chs.isEmpty()) return emptyList()
        val jobs = chs.map { c ->
            feedPool.submit<List<Pair<Long, Vid>>> {
                try {
                    FeedInfo.getInfo(ServiceList.YouTube, c.url).relatedItems.orEmpty().take(15).mapNotNull { s ->
                        val v = vid(s) ?: return@mapNotNull null
                        val at = try { s.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() ?: 0L } catch (_: Throwable) { 0L }
                        at to v.copy(channel = v.channel.ifEmpty { c.name }, channelUrl = c.url, avatar = v.avatar.ifEmpty { c.avatar }, at = if (at > 0) at else -1)
                    }
                } catch (_: Throwable) {
                    emptyList()
                }
            }
        }
        val all = jobs.flatMap { j -> try { j.get(25, TimeUnit.SECONDS) } catch (_: Throwable) { emptyList() } }
        val out = all.sortedByDescending { it.first }.map { it.second }.filter { !it.short }.distinctBy { it.id }.take(80)
        val s = Saved(System.currentTimeMillis(), subsKey(chs), out)
        feedCache = s
        writeSaved("feed", s.at, s.key, out)
        return out
    }

    fun clearFeed() {
        feedCache = null
        feedRead = true
        try { dir?.let { java.io.File(it, "feed.json").delete() } } catch (_: Throwable) {}
    }

    /** 채널 주소(@핸들·/c/·/user/ 등)를 구독용 정식 주소(/channel/UC…)·이름·프로필로 (다른 스레드에서) */
    fun channel(url: String, nameHint: String = ""): Chan {
        val u = if (url.startsWith("/")) "https://www.youtube.com$url" else url
        return try {
            val i = ChannelInfo.getInfo(ServiceList.YouTube, u)
            val id = i.id ?: ""
            Chan(if (id.startsWith("UC")) "https://www.youtube.com/channel/$id" else (i.url ?: u), i.name ?: nameHint, image(i.avatars, 88))
        } catch (_: Throwable) {
            Chan(u, nameHint)
        }
    }

    fun isChannelUrl(u: String): Boolean = Regex("youtube\\.com/(@[^/?#]+|channel/UC[\\w-]+|c/[^/?#]+|user/[^/?#]+)").containsMatchIn(u)

    // ── 홈: 인기(키오스크)·맞춤 추천 ──
    /** 유튜브 인기 목록 종류 (실시간·음악·게임·팟캐스트·영화) — 없어진 '인기 급상승'은 뺌 */
    fun kiosks(): List<String> = try {
        ServiceList.YouTube.kioskList.availableKiosks.filter { !it.equals("Trending", true) }
            .sortedBy { k -> listOf("music", "gaming", "live", "podcast", "movie").indexOfFirst { k.contains(it, true) }.let { if (it < 0) 9 else it } }
    } catch (_: Throwable) {
        emptyList()
    }

    fun kioskLabel(id: String): Pair<String, String> = when {
        id.contains("music", true) -> "🎵" to "음악"
        id.contains("gaming", true) -> "🎮" to "게임"
        id.contains("live", true) -> "🔴" to "실시간"
        id.contains("podcast", true) -> "🎙️" to "팟캐스트"
        id.contains("movie", true) -> "🎬" to "영화·예고편"
        else -> "📺" to id
    }

    private val kioskCache = HashMap<String, Pair<Long, List<Vid>>>()

    fun kiosk(id: String, fresh: Boolean = false): List<Vid> {
        synchronized(kioskCache) { kioskCache[id]?.let { if (!fresh && System.currentTimeMillis() - it.first < 30 * 60_000) return it.second } }
        val yt = ServiceList.YouTube
        val url = yt.kioskList.getListLinkHandlerFactoryByType(id).fromId(id).url
        val l = KioskInfo.getInfo(yt, url).relatedItems.orEmpty().filterIsInstance<StreamInfoItem>().mapNotNull { vid(it) }.filter { !it.short }
        synchronized(kioskCache) { kioskCache[id] = System.currentTimeMillis() to l }
        return l
    }

    @Volatile
    private var forYouCache: Saved? = null
    @Volatile
    private var forYouRead = false

    /** 맞춤 추천의 바탕 (최근 본 영상 4개) — 그대로면 다시 받지 않음 */
    private fun histKey(): String = Prefs.history().take(4).joinToString(",") { it.id }

    private fun forYouMem(): Saved? {
        if (forYouCache == null && !forYouRead) {
            forYouRead = true
            forYouCache = readSaved("foryou")
        }
        return forYouCache
    }

    /** 최근 본 영상이 그대로이고 3시간 안에 만든 맞춤 추천 (없으면 null → 새로 만들어야 함) */
    fun forYouCached(): List<Vid>? = forYouMem()?.takeIf { System.currentTimeMillis() - it.at < 3 * 60 * 60_000L && it.key == histKey() }?.list

    /** 오래됐어도 일단 보여 줄 맞춤 추천 (새로 만드는 동안) */
    fun forYouStale(): List<Vid>? = forYouMem()?.takeIf { System.currentTimeMillis() - it.at < STALE_MAX }?.list

    /** 맞춤 추천: 최근 본 영상들의 '다음 동영상'을 번갈아 섞음 (이미 본 영상은 뺌) */
    fun forYou(fresh: Boolean = false): List<Vid> {
        if (!fresh) forYouCached()?.let { return it }
        val hist = Prefs.history()
        if (hist.isEmpty()) return emptyList()
        val seen = hist.map { it.id }.toHashSet()
        val jobs = hist.take(4).map { h -> feedPool.submit<List<Vid>> { try { related(info(h.id)) } catch (_: Throwable) { emptyList() } } }
        val lists = jobs.map { j -> try { j.get(25, TimeUnit.SECONDS) } catch (_: Throwable) { emptyList() } }
        val out = LinkedHashMap<String, Vid>()
        var i = 0
        while (out.size < 60) {
            var any = false
            for (l in lists) {
                if (i < l.size) {
                    any = true
                    val v = l[i]
                    if (v.id !in seen) out.putIfAbsent(v.id, v)
                }
            }
            if (!any) break
            i++
        }
        val r = out.values.toList()
        // 하나도 못 받았으면(인터넷·유튜브 막힘) 기억하지 않고 다음에 다시
        if (r.isEmpty()) return forYouStale() ?: r
        val key = hist.take(4).joinToString(",") { it.id }
        val s = Saved(System.currentTimeMillis(), key, r)
        forYouCache = s
        writeSaved("foryou", s.at, key, r)
        return r
    }

    /** 새 주소로 바꿔도 계속 거절(403)당한 영상 ([StreamFix]) — 앱이 켜져 있는 동안 HLS로 */
    private val refused = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun useHls(id: String) {
        if (cached(id)?.hlsUrl.isNullOrEmpty()) return
        if (refused.size > 300) refused.clear()
        refused[id] = true
        PlayLog.add("재생 주소가 계속 거절됨 → HLS 통로로")
    }

    // ── 재생 계획: 어떤 영상·소리 주소를 받을지 ──
    class Plan(val video: VideoStream?, val audio: AudioStream?, val muxed: VideoStream?, val hls: String?, val dur: Long)

    private fun okDelivery(d: DeliveryMethod?) = d == DeliveryMethod.PROGRESSIVE_HTTP || d == DeliveryMethod.DASH
    private fun orig(a: AudioStream) = a.audioTrackType == null || a.audioTrackType == AudioTrackType.ORIGINAL
    fun height(v: VideoStream): Int = v.height.takeIf { it > 0 }
        ?: Regex("(\\d+)p").find(v.resolution ?: "")?.groupValues?.get(1)?.toIntOrNull() ?: 0
    private fun avc(v: VideoStream) = (v.itagItem?.codec ?: "").lowercase(Locale.ROOT).startsWith("avc")

    fun plan(i: StreamInfo, audioOnly: Boolean, maxH: Int): Plan {
        val hls = i.hlsUrl?.takeIf { it.isNotEmpty() }
        if (live(i.streamType) && hls != null) return Plan(null, null, null, hls, -1)
        // 바로 받는 주소가 여러 번 거절당한 영상은 HLS 통로로
        if (hls != null && refused.containsKey(i.id)) return Plan(null, null, null, hls, i.duration)
        // 더빙 언어를 골랐으면 그 언어 먼저, 아니면 원본
        val want = Prefs.audioLang
        val audio0 = i.audioStreams.orEmpty()
            .filter { it.isUrl && it.itagItem != null && okDelivery(it.deliveryMethod) }
            .sortedWith(
                compareByDescending<AudioStream> { if (want.isEmpty()) orig(it) else it.audioLocale?.language == want }
                    .thenByDescending { orig(it) }
                    .thenByDescending { it.format == MediaFormat.M4A }
                    .thenByDescending { it.averageBitrate },
            ).firstOrNull()
        val audio = if (BuildConfig.MUSIC && audioOnly) musicAudio(i, audio0) else audio0
        var video: VideoStream? = null
        if (!audioOnly) {
            val vs = i.videoOnlyStreams.orEmpty().filter { it.isUrl && it.itagItem != null && okDelivery(it.deliveryMethod) && height(it) > 0 }
            video = vs.filter { height(it) <= maxH }
                .sortedWith(compareByDescending<VideoStream> { height(it) }.thenByDescending { avc(it) })
                .firstOrNull()
                ?: vs.minByOrNull { height(it) }
        }
        val muxed = i.videoStreams.orEmpty().filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .let { l -> l.filter { height(it) <= maxH }.maxByOrNull { height(it) } ?: l.minByOrNull { height(it) } }
        if (audio == null && video == null && muxed == null && hls != null) return Plan(null, null, null, hls, -1)
        // 합쳐진 주소는 따로 받을 영상·소리가 모자랄 때만 (소리만 듣기에 소리가 있으면 쓰지 않음)
        val needMuxed = if (audioOnly) audio == null else video == null || audio == null
        return Plan(if (needMuxed && muxed != null) null else video, if (needMuxed && muxed != null) null else audio, if (needMuxed) muxed else null, null, i.duration)
    }

    /** 깃털뮤직 소리 품질별로 고른 형식 (곡 ID → 'Opus 160kbps') — 재생 화면에 보여 줌 */
    val audioLabel = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * 깃털뮤직 소리 고르기 (유튜브 무료 기준: Opus 약 50~160kbps, AAC 48·128kbps — 256kbps는 프리미엄 전용이라 없음)
     * 높음 = 가장 높은 비트레이트(보통 Opus 160kbps) · 보통 = AAC 128kbps · 절약 = 가장 낮은 것(약 50kbps)
     * 자동 = 와이파이에서 높음, 모바일 데이터에서 보통
     */
    private fun musicAudio(i: StreamInfo, first: AudioStream?): AudioStream? {
        val all = i.audioStreams.orEmpty().filter { it.isUrl && it.itagItem != null && okDelivery(it.deliveryMethod) }
        val pool = all.filter { orig(it) }.ifEmpty { all }
        if (pool.isEmpty()) return first
        val q = Prefs.mAudioQ.let { if (it == 0) (if (Net.unmetered()) 1 else 2) else it }
        fun kbps(a: AudioStream) = a.averageBitrate.takeIf { it > 0 } ?: ((a.itagItem?.bitrate ?: 0) / 1000)
        val pick = when (q) {
            1 -> pool.maxWithOrNull(compareBy<AudioStream> { kbps(it) }.thenBy { it.format != MediaFormat.M4A })
            3 -> pool.filter { kbps(it) > 0 }.minByOrNull { kbps(it) } ?: pool.first()
            else -> pool.filter { it.format == MediaFormat.M4A }.maxByOrNull { kbps(it) } ?: pool.maxByOrNull { kbps(it) }
        } ?: first
        if (pick != null) {
            val codec = if (pick.format == MediaFormat.M4A) "AAC" else if ((pick.itagItem?.codec ?: "").contains("opus", true) || pick.format == MediaFormat.WEBMA_OPUS) "Opus" else (pick.format?.getName() ?: "")
            if (audioLabel.size > 200) audioLabel.clear()
            audioLabel[i.id] = "$codec ${kbps(pick)}kbps"
        }
        return pick
    }

    /** 검색어 추천 (유튜브 추천 주소) */
    fun suggest(q: String): List<String> {
        if (q.isBlank()) return emptyList()
        val u = "https://suggestqueries-clients6.youtube.com/complete/search?client=youtube&ds=yt&hl=ko&gl=kr&q=" + java.net.URLEncoder.encode(q, "UTF-8")
        val t = Net.text(u) ?: return emptyList()
        return try {
            val a = org.json.JSONArray(t.substring(t.indexOf('['), t.lastIndexOf(']') + 1))
            val list = a.getJSONArray(1)
            (0 until minOf(list.length(), 10)).mapNotNull { n -> list.optJSONArray(n)?.optString(0)?.takeIf { it.isNotEmpty() } }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/** 숫자·시간을 유튜브 앱처럼 */
object Fmt {
    private fun one(d: Double): String {
        val f = Math.floor(d * 10) / 10
        return if (f >= 10 || f == Math.floor(f)) f.toLong().toString() else String.format(Locale.US, "%.1f", f)
    }

    fun num(n: Long): String = when {
        n < 0 -> ""
        n < 1000 -> n.toString()
        n < 10_000 -> one(n / 1000.0) + "천"
        n < 100_000_000 -> one(n / 10_000.0) + "만"
        else -> one(n / 100_000_000.0) + "억"
    }

    fun views(n: Long): String = if (n < 0) "" else "조회수 ${num(n)}회"
    fun subs(n: Long): String = if (n < 0) "" else "구독자 ${num(n)}명"

    fun dur(sec: Long): String {
        if (sec <= 0) return ""
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun meta(v: Vid, withChannel: Boolean = true): String =
        listOf(if (withChannel) v.channel else "", if (v.live) "🔴 실시간" else Fmt.views(v.views), date(v))
            .filter { it.isNotEmpty() }.joinToString(" · ")

    /** 올린 때: '3시간 전'처럼 (RSS의 2026-12-06T02:00:20+00:00 같은 날짜도) */
    fun date(v: Vid): String {
        if (v.at > 0) return ago(v.at)
        val d = v.date
        // 2026-12-06T02:00:20+00:00 (RSS·재생 정보) / 2026-12-06 (날짜만)
        if (Regex("^\\d{4}-\\d{2}-\\d{2}T").containsMatchIn(d)) {
            val ms = try { java.time.OffsetDateTime.parse(d).toInstant().toEpochMilli() } catch (_: Exception) { 0L }
            if (ms > 0) return ago(ms)
        } else if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(d)) {
            val ms = try { java.time.LocalDate.parse(d).atStartOfDay(java.time.ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli() } catch (_: Exception) { 0L }
            if (ms > 0) return if (System.currentTimeMillis() - ms < 86_400_000L) "오늘" else ago(ms)
        }
        return d
    }

    fun ago(ms: Long): String {
        val s = (System.currentTimeMillis() - ms) / 1000
        return when {
            s < 60 -> "방금 전"
            s < 3600 -> "${s / 60}분 전"
            s < 86400 -> "${s / 3600}시간 전"
            s < 86400 * 7 -> "${s / 86400}일 전"
            s < 86400 * 30 -> "${s / (86400 * 7)}주 전"
            s < 86400 * 365 -> "${s / (86400 * 30)}개월 전"
            else -> "${s / (86400 * 365)}년 전"
        }
    }
}
