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
    val io: ExecutorService = Executors.newFixedThreadPool(4) { r -> Thread(r, "tube-io").apply { isDaemon = true } }
    private val feedPool: ExecutorService = Executors.newFixedThreadPool(4) { r -> Thread(r, "tube-feed").apply { isDaemon = true } }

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

    /** 영상 정보 (다른 스레드에서) */
    fun info(id: String, fresh: Boolean = false): StreamInfo {
        if (!fresh) cached(id)?.let { return it }
        val i = StreamInfo.getInfo(ServiceList.YouTube, watchUrl(id))
        synchronized(cache) { cache[id] = Hit(i, System.currentTimeMillis()) }
        return i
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

    // ── 구독 새 영상 (채널마다 RSS — 가볍고 빠름) ──
    private var feedCache: Pair<Long, List<Vid>>? = null

    fun feedCached(): List<Vid>? = feedCache?.takeIf { System.currentTimeMillis() - it.first < 15 * 60_000 }?.second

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
        feedCache = System.currentTimeMillis() to out
        return out
    }

    fun clearFeed() {
        feedCache = null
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

    private var forYouCache: Pair<Long, List<Vid>>? = null

    fun forYouCached(): List<Vid>? = forYouCache?.takeIf { System.currentTimeMillis() - it.first < 10 * 60_000 }?.second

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
        forYouCache = System.currentTimeMillis() to r
        return r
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
        // 더빙 언어를 골랐으면 그 언어 먼저, 아니면 원본
        val want = Prefs.audioLang
        val audio = i.audioStreams.orEmpty()
            .filter { it.isUrl && it.itagItem != null && okDelivery(it.deliveryMethod) }
            .sortedWith(
                compareByDescending<AudioStream> { if (want.isEmpty()) orig(it) else it.audioLocale?.language == want }
                    .thenByDescending { orig(it) }
                    .thenByDescending { it.format == MediaFormat.M4A }
                    .thenByDescending { it.averageBitrate },
            ).firstOrNull()
        var video: VideoStream? = null
        if (!audioOnly) {
            val vs = i.videoOnlyStreams.orEmpty().filter { it.isUrl && it.itagItem != null && okDelivery(it.deliveryMethod) && height(it) > 0 }
            video = vs.filter { height(it) <= maxH }
                .sortedWith(compareByDescending<VideoStream> { height(it) }.thenByDescending { avc(it) })
                .firstOrNull()
                ?: vs.minByOrNull { height(it) }
        }
        val muxed = i.videoStreams.orEmpty().filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }.maxByOrNull { height(it) }
        if (audio == null && video == null && muxed == null && hls != null) return Plan(null, null, null, hls, -1)
        return Plan(video, audio, if (video == null || audio == null) muxed else null, null, i.duration)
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
