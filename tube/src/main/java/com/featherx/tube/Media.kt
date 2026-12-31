package com.featherx.tube

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeOtfDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * 유튜브 영상 주소(videoplayback) 받기 — NewPipe 플레이어와 같은 방식
 * - 범위를 주소에 붙이고(&range=) 요청 번호(&rn=)를 붙여 POST로 받음 (유튜브 앱처럼)
 * - 주소를 만든 쪽(visionOS·어린이용 통로 등)에 맞는 이름표(User-Agent)
 * - 받는 도중 주소를 거절(403)하면 새 주소로 바꿔 그 자리부터 ([StreamFix])
 */
class YtDataSource(private val up: HttpDataSource, private val rangeParam: Boolean) : DataSource {
    private var rn = 0L

    override fun addTransferListener(transferListener: TransferListener) = up.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.uri.path?.startsWith("/videoplayback") != true) return up.open(dataSpec)
        val first = dataSpec.uri.toString()
        var url = StreamFix.current(first)
        var n = 0
        while (true) {
            try {
                val cap = StreamFix.testCap
                if (cap > 0 && url == first && dataSpec.position >= cap) {
                    throw HttpDataSource.InvalidResponseCodeException(403, "test", null, emptyMap(), dataSpec, ByteArray(0))
                }
                return openAt(url, dataSpec)
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode != 403 && e.responseCode != 410) throw e
                try { up.close() } catch (_: IOException) { }
                if (n >= StreamFix.TRIES) {
                    StreamFix.gaveUp(first)
                    throw e
                }
                n++
                url = try {
                    StreamFix.renew(first, url, n)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.InterruptedIOException()
                } ?: throw e
            }
        }
    }

    private fun openAt(s: String, dataSpec: DataSpec): Long {
        val b = StringBuilder(s)
        if (!s.contains("&rn=") && !s.contains("?rn=")) b.append("&rn=").append(rn++)
        val pos = dataSpec.position
        val len = dataSpec.length
        val unset = C.LENGTH_UNSET.toLong()
        val ranged = rangeParam && (pos != 0L || len != unset)
        if (ranged) {
            b.append("&range=").append(pos).append('-')
            if (len != unset) b.append(pos + len - 1)
        }
        val headers = HashMap(dataSpec.httpRequestHeaders)
        headers["User-Agent"] = when {
            YoutubeParsingHelper.isVisionOsStreamingUrl(s) -> YoutubeParsingHelper.getVisionOsUserAgent(null)
            AltPlayer.isOurs(s) -> AltPlayer.UA
            else -> Net.UA
        }
        if (YoutubeParsingHelper.isWebStreamingUrl(s)) {
            headers["Origin"] = "https://www.youtube.com"
            headers["Referer"] = "https://www.youtube.com/"
        }
        val spec = dataSpec.buildUpon()
            .setUri(Uri.parse(b.toString()))
            .apply { if (ranged) setPosition(0).setLength(unset) }
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(byteArrayOf(0x78, 0))
            .setHttpRequestHeaders(headers)
            .build()
        val n = up.open(spec)
        return if (ranged && len != unset) len else n
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = up.read(buffer, offset, length)
    override fun getUri(): Uri? = up.uri
    override fun getResponseHeaders(): Map<String, List<String>> = up.responseHeaders
    override fun close() = up.close()
}

/** 바꾼 미디어 정보(제목·썸네일)를 그대로 유지 */
private class ItemTimeline(t: Timeline, private val item: MediaItem) : ForwardingTimeline(t) {
    override fun getWindow(windowIndex: Int, window: Timeline.Window, defaultPositionProjectionUs: Long): Timeline.Window {
        super.getWindow(windowIndex, window, defaultPositionProjectionUs)
        window.mediaItem = item
        return window
    }
}

/**
 * 실시간 라디오: 어디서부터 들을지 (방송 창 안)
 * - 방송사 HLS 창은 15~40초 (조각 3~5개), 플레이어 기본값은 창 맨 앞이나 실시간 끝 가까이에 서서
 *   받아 둘 소리가 몇 초밖에 없거나(휴대폰 인터넷이 잠깐만 느려도 끊김) 뒤로 여유가 없어 창 밖으로 밀려남
 * - 그래서 창 끝(실시간)에서 '창 − 여유'만큼 뒤에서 시작: 여유 = 조각 하나와 창의 1/4 중 큰 쪽
 *   (예: 교통방송·SBS 파워FM 30초 창 → 10초 지점, 앞으로 20초를 받아 둠 / KBS 20초 창 → 5초 지점, 앞으로 15초)
 * - 빠르기 조절(실시간 따라잡기)은 끔 — 소리가 미세하게 빨라졌다 느려졌다 하지 않게
 */
private class LiveTimeline(t: Timeline, private val item: MediaItem) : ForwardingTimeline(t) {
    override fun getWindow(windowIndex: Int, window: Timeline.Window, defaultPositionProjectionUs: Long): Timeline.Window {
        super.getWindow(windowIndex, window, defaultPositionProjectionUs)
        window.mediaItem = item
        val dur = window.durationUs
        if (!window.isLive() || dur == C.TIME_UNSET || dur <= 0) return window
        val seg = ((window.manifest as? HlsManifest)?.mediaPlaylist?.targetDurationUs ?: 0L).takeIf { it > 0 } ?: 4_000_000L
        val slack = maxOf(seg, dur / 4).coerceAtMost(dur)
        window.defaultPositionUs = slack
        val offsetMs = (dur - slack) / 1000
        window.liveConfiguration = MediaItem.LiveConfiguration.Builder()
            .setTargetOffsetMs(offsetMs)
            .setMinOffsetMs(0)
            .setMaxOffsetMs(dur / 1000)
            .setMinPlaybackSpeed(1f)
            .setMaxPlaybackSpeed(1f)
            .build()
        return window
    }
}

/**
 * tube://영상ID — 재생할 차례가 되면 그때 주소를 풀어 붙임
 * (재생 주소는 몇 시간 뒤 만료되므로 미리 풀어 두지 않음. 자동재생·오토 재생 목록도 같은 방식)
 * radio://방송ID — 깃털뮤직 실시간 라디오: 틀 때마다 방송사 공식 주소를 새로 받아 HLS로
 */
class LazySource(private var item: MediaItem, private val f: TubeSourceFactory) : CompositeMediaSource<Int>() {
    private var child: MediaSource? = null
    private var error: IOException? = null
    private var gen = 0
    private var childTimeline: Timeline? = null

    override fun getMediaItem(): MediaItem = item

    /**
     * 라디오: 주소가 같으면 편성 정보(지금 방송 제목·그림)만 바꿈 — 다시 받지 않아 소리가 안 끊김
     * (주소를 새로 받아야 할 때는 Hub.radioItem(fresh)가 주소를 바꿔서 옴)
     */
    override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean =
        item.localConfiguration?.uri?.scheme == "radio" && mediaItem.mediaId == item.mediaId &&
            mediaItem.localConfiguration?.uri == item.localConfiguration?.uri

    override fun updateMediaItem(mediaItem: MediaItem) {
        item = mediaItem
        childTimeline?.let { refreshSourceInfo(wrap(it)) }
    }

    private fun wrap(t: Timeline): Timeline =
        if (item.localConfiguration?.uri?.scheme == "radio") LiveTimeline(t, item) else ItemTimeline(t, item)

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        val h = Handler(Looper.myLooper() ?: Looper.getMainLooper())
        val g = ++gen
        val id = item.mediaId
        if (item.localConfiguration?.uri?.scheme == "radio") {
            Yt.fast.execute {
                val r = runCatching { f.radio(Radio.resolve(id), item) }
                h.post { attach(g, id, r) }
            }
            return
        }
        val audioOnly = item.localConfiguration?.uri?.getQueryParameter("m") == "a"
        Yt.fast.execute {
            // 자막은 켰을 때만 받음 (못 받으면 자막 없이 재생)
            val cc = if (audioOnly) "" else Prefs.cc
            var sub: Captions.Track? = null
            val r = runCatching {
                val i = Yt.info(id)
                if (cc.isNotEmpty()) sub = try { Captions.fetch(i, cc) } catch (_: Throwable) { null }
                f.build(i, Yt.plan(i, audioOnly, Hub.maxHeight()), item, sub)
            }
            h.post {
                if (g != gen) return@post
                if (cc.isNotEmpty() && r.isSuccess) Hub.post { Hub.subNotice?.invoke(id, sub?.label) }
                attach(g, id, r)
            }
        }
    }

    /** 받은 미디어를 붙이거나, 못 받았으면 그 까닭을 플레이어 오류로 */
    private fun attach(g: Int, id: String, r: Result<MediaSource>) {
        if (g != gen) return
        r.onSuccess { c ->
            child = c
            prepareChildSource(0, c)
        }.onFailure { e ->
            Hub.noteError(id, e)
            error = e as? IOException ?: IOException(e.message ?: e.javaClass.simpleName, e)
        }
    }

    override fun maybeThrowSourceInfoRefreshError() {
        error?.let { throw it }
        super.maybeThrowSourceInfoRefreshError()
    }

    override fun onChildSourceInfoRefreshed(childSourceId: Int?, mediaSource: MediaSource, newTimeline: Timeline) {
        childTimeline = newTimeline
        refreshSourceInfo(wrap(newTimeline))
    }

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        child?.createPeriod(id, allocator, startPositionUs) ?: throw IllegalStateException("not prepared")

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        child?.releasePeriod(mediaPeriod)
    }

    override fun releaseSourceInternal() {
        gen++
        child = null
        childTimeline = null
        error = null
        super.releaseSourceInternal()
    }
}

/** 플레이어가 미디어를 만들 때: tube:// 은 깃털 튜브 방식, 나머지는 기본 */
class TubeSourceFactory(ctx: Context) : MediaSource.Factory {
    private val http: DefaultHttpDataSource.Factory = DefaultHttpDataSource.Factory()
        .setDefaultRequestProperties(mapOf("User-Agent" to Net.UA))
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(20_000)
        .setAllowCrossProtocolRedirects(true)
        .setKeepPostFor302Redirects(true)
    private val appCtx: Context = ctx.applicationContext

    // 깃털뮤직: 들은 곡 임시 저장 (같은 곡을 다시 들으면 저장해 둔 소리부터) — 설정은 곡을 받을 때마다 확인
    private fun cached(up: DataSource.Factory): DataSource.Factory {
        if (!BuildConfig.MUSIC) return up
        var cf: DataSource.Factory? = null
        return DataSource.Factory {
            if (!Prefs.mCache) {
                up.createDataSource()
            } else {
                val f = cf ?: try {
                    androidx.media3.datasource.cache.CacheDataSource.Factory()
                        .setCache(MusicCache.get(appCtx))
                        .setUpstreamDataSourceFactory(up)
                        .setCacheKeyFactory { spec -> MusicCache.key(spec.uri.toString()) }
                        .setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                } catch (_: Throwable) {
                    null
                }.also { cf = it }
                f?.createDataSource() ?: up.createDataSource()
            }
        }
    }

    private val dashDs = cached(DataSource.Factory { YtDataSource(http.createDataSource(), true) })
    private val progDs = cached(DataSource.Factory { YtDataSource(http.createDataSource(), false) })
    private val dash = DashMediaSource.Factory(dashDs)
    private val prog = ProgressiveMediaSource.Factory(progDs)
    private val hls = HlsMediaSource.Factory(http).setAllowChunklessPreparation(true)
    private val fallback = DefaultMediaSourceFactory(ctx)
    private val subParsers = DefaultSubtitleParserFactory()

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        fallback.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        fallback.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun getSupportedTypes(): IntArray = fallback.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource =
        when (mediaItem.localConfiguration?.uri?.scheme) {
            "tube", "radio" -> LazySource(mediaItem, this)
            else -> fallback.createMediaSource(mediaItem)
        }

    /** 실시간 라디오 (다른 스레드에서) — 임시 저장 없이 바로 받음 */
    fun radio(url: String, item: MediaItem): MediaSource {
        val mi = MediaItem.Builder().setMediaId(item.mediaId).setUri(url)
            .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build())
            .build()
        return if (url.contains(".m3u8")) hls.createMediaSource(mi) else ProgressiveMediaSource.Factory(http).createMediaSource(mi)
    }

    /** 재생 계획 → 실제 미디어 (다른 스레드에서) */
    fun build(i: StreamInfo, p: Yt.Plan, item: MediaItem, sub: Captions.Track? = null): MediaSource {
        val base = media(i, p, item)
        if (sub == null) return base
        // 자막: 영상 길이는 영상 쪽(앞) 기준, 자막은 덧붙이기만
        return MergingMediaSource(false, false, base, subSource(sub))
    }

    /** 받아 둔 자막(WebVTT)을 읽으며 바로 풀어 붙임 */
    private fun subSource(t: Captions.Track): MediaSource {
        val fmt = Format.Builder()
            .setSampleMimeType(MimeTypes.TEXT_VTT)
            .setLanguage(t.lang)
            .setLabel(t.label)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        val ef = ExtractorsFactory { arrayOf<Extractor>(SubtitleExtractor(subParsers.create(fmt), fmt)) }
        val bytes = t.bytes
        return ProgressiveMediaSource.Factory({ ByteArrayDataSource(bytes) }, ef)
            .createMediaSource(MediaItem.fromUri("https://tube.sub/${t.lang}.vtt"))
    }

    private fun media(i: StreamInfo, p: Yt.Plan, item: MediaItem): MediaSource {
        p.hls?.let { u ->
            return hls.createMediaSource(item.buildUpon().setUri(u).setMimeType(MimeTypes.APPLICATION_M3U8).build())
        }
        // 영상·소리 중 하나가 따로 없으면 둘이 합쳐진 주소 하나로 (영상만·소리만 나오지 않게)
        listOfNotNull(p.muxed, p.video, p.audio).forEach { StreamFix.remember(i.id, it) }
        p.muxed?.let { return prog.createMediaSource(item.buildUpon().setUri(it.content).setMimeType(null).build()) }
        val parts = ArrayList<MediaSource>()
        p.video?.let { parts += part(it, i.duration, item) }
        p.audio?.let { parts += part(it, i.duration, if (parts.isEmpty()) item else null) }
        if (parts.isEmpty()) throw IOException("재생할 수 있는 형식을 찾지 못했어요")
        return if (parts.size == 1) parts[0] else MergingMediaSource(true, true, *parts.toTypedArray())
    }

    private fun part(s: Stream, dur: Long, item: MediaItem?): MediaSource {
        val base = (item?.buildUpon() ?: MediaItem.Builder()).setUri(s.content)
        val itag = s.itagItem ?: return prog.createMediaSource(base.setMimeType(null).build())
        if (BuildConfig.MUSIC && Prefs.mCache && item != null) {
            MusicCache.remember(s.content, "${item.mediaId}-${itag.id}-${itag.contentLength}" + (if (itag.isDrc == true) "-drc" else ""))
        }
        val manifest: String? = try {
            when (s.deliveryMethod) {
                DeliveryMethod.PROGRESSIVE_HTTP -> YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(s.content, itag, dur)
                DeliveryMethod.DASH -> YoutubeOtfDashManifestCreator.fromOtfStreamingUrl(s.content, itag, dur)
                else -> null
            }
        } catch (e: Exception) {
            if (s.deliveryMethod == DeliveryMethod.DASH) throw IOException("OTF 정보를 만들지 못했어요", e)
            null
        }
        if (manifest == null) return prog.createMediaSource(base.setMimeType(null).build())
        val m = DashManifestParser().parse(Uri.parse(s.content), ByteArrayInputStream(manifest.toByteArray(Charsets.UTF_8)))
        return dash.createMediaSource(m, base.setMimeType(MimeTypes.APPLICATION_MPD).build())
    }
}
