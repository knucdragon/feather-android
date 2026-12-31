package com.featherx.tube

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener

/**
 * 플레이어는 하나 — 폰 화면·오토 화면·알림·오토 목록이 모두 같은 플레이어를 씀
 * (재생 서비스가 세션을 열고, 화면은 영상만 붙였다 뗌)
 */
object Hub {
    private var p: ExoPlayer? = null
    private val main = Handler(Looper.getMainLooper())
    private lateinit var appCtx: Context

    /** 영상을 그릴 화면 수 (폰·오토) — 0이면 소리만 받아 데이터를 아낌 */
    var surfaces = 0
        private set

    /** 마지막 재생 오류 (진단 복사용) */
    var lastError: String? = null
        private set
    val errorListeners = ArrayList<(String, Throwable) -> Unit>()

    /** 첫 화면(프레임)을 그린 영상 ID — 다음 영상으로 넘어갈 때 썸네일을 덮을지 정함 */
    @Volatile
    var framedId: String? = null
        private set
    val frameListeners = ArrayList<(String) -> Unit>()

    /** 직접 고른 화질 (0 = 자동) */
    var manualHeight = 0

    /** 자막을 받아 붙였을 때 (영상 ID, 자막 이름 — 못 받았으면 null) */
    var subNotice: ((String, String?) -> Unit)? = null

    // ── 이어 보기 위치 저장 (재생 중 10초마다, 멈출 때) ──
    private var lastId: String? = null
    private val saver: Runnable = object : Runnable {
        override fun run() {
            savePos()
            if (p?.isPlaying == true) main.postDelayed(this, 10_000)
        }
    }

    fun savePos() {
        val pl = p ?: return
        val m = pl.currentMediaItem ?: return
        if (pl.isCurrentMediaItemLive) return
        val d = pl.duration
        if (d <= 0 || d == C.TIME_UNSET) return
        Prefs.savePos(m.mediaId, pl.currentPosition, d)
    }

    // ── 건너뛰기 (SponsorBlock) ──
    /** 지금 영상의 구간 (받는 중이거나 없으면 빈 목록) */
    var segs: List<Sb.Seg> = emptyList()
        private set
    private var segsFor: String? = null
    /** 되돌리기를 눌러 이번엔 건너뛰지 않을 구간 */
    private val keepSegs = HashSet<String>()
    /** 사용자가 구간 한가운데로 옮겨 들어간 구간 (그 구간을 벗어날 때까지만 그대로 둠) */
    private var passOver: String? = null
    private var sbLastPos = -1L
    val segListeners = ArrayList<(String) -> Unit>()
    /** 구간을 건너뛰었을 때 (화면이 있으면 '되돌리기' 알림) */
    val skipListeners = ArrayList<(Sb.Seg) -> Unit>()
    private val sbTick: Runnable = object : Runnable {
        override fun run() {
            checkSkip()
            if (p?.isPlaying == true && segs.isNotEmpty()) main.postDelayed(this, 250)
        }
    }

    private fun loadSegs(id: String) {
        if (segsFor == id) return
        segsFor = id
        segs = emptyList()
        keepSegs.clear()
        passOver = null
        sbLastPos = -1L
        if (!Prefs.sb || Radio.isRadio(id)) {
            segListeners.toList().forEach { it(id) }
            return
        }
        Sb.cached(id)?.let {
            segs = it
            segListeners.toList().forEach { l -> l(id) }
            return
        }
        Yt.io.execute {
            val l = Sb.load(id)
            main.post {
                if (segsFor != id) return@post
                segs = l
                segListeners.toList().forEach { it(id) }
                if (p?.isPlaying == true) {
                    main.removeCallbacks(sbTick)
                    main.post(sbTick)
                }
            }
        }
    }

    /** 고른 종류의 구간에 들어서면 끝으로 넘김 (사용자가 구간 한가운데로 옮긴 경우는 그대로 둠) */
    private fun checkSkip() {
        val pl = p ?: return
        if (!Prefs.sb || segs.isEmpty()) return
        val pos = pl.currentPosition
        val last = sbLastPos
        sbLastPos = pos
        val cats = Prefs.sbCats
        val seg = segs.firstOrNull { it.cat in cats && it.uuid !in keepSegs && pos >= it.start && pos < it.end - 300 }
        if (seg == null) {
            passOver = null
            return
        }
        if (seg.uuid == passOver) return
        // 자연스럽게 들어섰을 때만 (바로 전 위치가 구간 시작 근처 이전), 처음 시작부터 구간이면 그대로 넘김
        // 다시 앞으로 돌려 보거나 반복 재생으로 또 들어서면 또 건너뜀 (유튜브 SponsorBlock처럼)
        val natural = if (last < 0) pos - seg.start < 3000 else last <= seg.start + 600 && last >= seg.start - 3000
        if (!natural) {
            passOver = seg.uuid
            return
        }
        val d = pl.duration
        pl.seekTo(if (d > 0) minOf(seg.end, d - 200) else seg.end)
        sbLastPos = seg.end
        skipListeners.toList().forEach { it(seg) }
    }

    /** 방금 건너뛴 구간을 다시 봄 */
    fun undoSkip(seg: Sb.Seg) {
        keepSegs += seg.uuid
        p?.seekTo(seg.start)
        sbLastPos = seg.start
    }

    /** 건너뛰기 설정을 바꿨을 때 */
    fun refreshSegs() {
        val id = p?.currentMediaItem?.mediaId ?: return
        segsFor = null
        loadSegs(id)
    }

    /** 잠자기 타이머: 멈출 시각 (0 = 없음) / 이 영상 끝나면 멈춤 */
    var sleepAt = 0L
        private set
    var sleepAtEnd = false
        private set
    private val sleepRun = Runnable {
        p?.pause()
        sleepAt = 0
    }

    /** [소리만] 모드 (화면이 있어도 영상 트랙을 받지 않음) */
    var audioOnlyMode = false
        private set

    /** 마지막으로 재생·멈춤이 바뀐 시각 (짝 앱에 보던 영상 넘길 때) */
    var activeAt = 0L
        private set

    fun player(ctx: Context): ExoPlayer = p ?: create(ctx.applicationContext).also { p = it }
    fun peek(): ExoPlayer? = p

    fun released() {
        if (BuildConfig.MUSIC) Mq.unhook()
        AudioOut.detach()
        AudioFx.detach()
        p = null
    }

    /**
     * 버퍼 — 빨리 시작하고(1초 모이면 바로), 가볍게 받고(20~45초만 앞서), ⏪ 10초는 다시 받지 않게(15초 남김)
     * 기본값은 2.5초 모여야 시작·늘 50초 앞서 받기·뒤는 버림
     */
    private fun loadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(20_000, 45_000, 1_000, 2_500)
        .setBackBuffer(15_000, true)
        .build()

    private fun create(ctx: Context): ExoPlayer {
        appCtx = ctx
        val pl = ExoPlayer.Builder(ctx, (if (BuildConfig.MUSIC) RadioTap.renderers(ctx) else DefaultRenderersFactory(ctx)).setEnableDecoderFallback(true))
            .setLoadControl(loadControl())
            .setMediaSourceFactory(TubeSourceFactory(ctx))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(if (BuildConfig.MUSIC) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        pl.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // 끝까지 보고 넘어간 영상은 이어 보기 위치를 지움
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) lastId?.let { Prefs.clearPos(it) }
                lastId = mediaItem?.mediaId
                // 같은 영상 반복·다음 영상: 처음부터 다시 봄 (반복할 때 인트로도 건너뛰게)
                sbLastPos = -1L
                passOver = null
                mediaItem?.let { loadSegs(it.mediaId) }
                mediaItem?.let { Prefs.addHistory(vidOf(it)) }
                // 소리만 받던 항목(오토 목록에서 넣은 것 등)으로 넘어갔는데 화면에서 보는 중이면 영상까지
                if (mediaItem != null && isAudioOnly(mediaItem) && surfaces > 0 && !audioOnlyMode) main.post { upgradeToVideo() }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                activeAt = System.currentTimeMillis()
                main.removeCallbacks(saver)
                main.removeCallbacks(sbTick)
                if (isPlaying) {
                    main.postDelayed(saver, 10_000)
                    main.post(sbTick)
                } else {
                    savePos()
                    AppUpdate.onPaused()
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) pl.currentMediaItem?.let { Prefs.clearPos(it.mediaId) }
                // 지금 영상이 재생 준비를 마친 뒤에 다음 영상을 붙임 (시작을 늦추지 않게)
                if (state == Player.STATE_READY) {
                    val n = pendingNext
                    val id = pl.currentMediaItem?.mediaId
                    if (n != null && id != null && pendingFor == id) {
                        pendingNext = null
                        ensureNext(id, n)
                    }
                }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                // 사용자가 옮기면 그 자리 기준으로 다시 봄
                if (reason == Player.DISCONTINUITY_REASON_SEEK) sbLastPos = -2L
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                AudioFx.attach(audioSessionId)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // 잠자기 타이머 '이 영상 끝나면': 한 번 멈추면 풀어 줌
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && sleepAtEnd) {
                    sleepAtEnd = false
                    pl.pauseAtEndOfMediaItems = false
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val id = pl.currentMediaItem?.mediaId ?: ""
                lastError = "${error.errorCodeName}: ${error.cause?.message ?: error.message}"
                // 재생 주소 만료·거절(403)은 받는 쪽(StreamFix)이 먼저 새 주소로 바꿈
                // 그래도 안 돼 여기까지 오면 한 번은 HLS 통로(없으면 새 주소)로 그 자리부터
                if (id.isNotEmpty() && expired(error) && renewed[id]?.let { System.currentTimeMillis() - it < 60_000 } != true) {
                    renewed[id] = System.currentTimeMillis()
                    PlayLog.add("재생 주소 만료 → 새로 받아 그 자리부터")
                    Yt.useHls(id)
                    Yt.forget(id)
                    reload(play = true)
                    return
                }
                errorListeners.toList().forEach { it(id, error) }
            }
        })
        // 어느 영상의 첫 화면이 그려졌는지 (자동재생으로 넘어갈 때 이 알림이 '넘어감' 알림보다 먼저 올 수 있음)
        pl.addAnalyticsListener(object : AnalyticsListener {
            override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                val t = eventTime.timeline
                val id = if (!t.isEmpty && eventTime.windowIndex < t.windowCount) t.getWindow(eventTime.windowIndex, Timeline.Window()).mediaItem.mediaId else pl.currentMediaItem?.mediaId
                if (id.isNullOrEmpty()) return
                framedId = id
                frameListeners.toList().forEach { it(id) }
            }
        })
        AudioOut.attach(ctx, pl)
        PlayLog.attach(pl)
        // 깃털뮤직: 재생 순서(셔플·반복·이어 듣기)를 맞춤
        if (BuildConfig.MUSIC) Mq.hook(pl)
        applyVideo(pl)
        applyText(pl)
        AudioFx.attach(pl.audioSessionId)
        return pl
    }

    fun noteError(id: String, e: Throwable) {
        lastError = "[$id] ${e.javaClass.simpleName}: ${e.message}"
    }

    /** 주소를 새로 받은 영상 → 시각 (같은 영상을 1분 안에 또 고치지는 않음) */
    private val renewed = HashMap<String, Long>()

    private fun expired(e: PlaybackException): Boolean {
        var c: Throwable? = e.cause
        while (c != null) {
            if (c is HttpDataSource.InvalidResponseCodeException) return c.responseCode == 403 || c.responseCode == 410
            c = c.cause
        }
        return false
    }

    // ── 미디어 항목 ──
    /** @param fresh 같은 영상이라도 새로 풀게 (화질·자막을 바꿨을 때) */
    /** @param big 지금 재생할 곡 (깃털뮤직: 오토 재생 화면·알림에 크게 나오므로 큰 앨범아트) */
    fun item(v: Vid, audioOnly: Boolean = false, fresh: Boolean = false, queued: Boolean = false, big: Boolean = false): MediaItem {
        if (Radio.isRadio(v)) return radioItem(v, fresh, big || fresh)
        val extras = Bundle().apply {
            putString("cu", v.channelUrl)
            putString("th", v.thumb)
            putString("a", v.avatar)
            putLong("d", v.duration)
            putLong("v", v.views)
            putString("dt", v.date)
        }
        val art = v.thumb.ifEmpty { Yt.thumb(v.id) }
        // 깃털뮤직 오토: 앨범아트가 120px짜리라 흐렸음 → 목록은 300px, 재생 화면은 720px (영상 썸네일이면 hq720, 없으면 hqdefault)
        val artUri = when {
            !BuildConfig.MUSIC -> ArtProvider.uri(art)
            Yt.squareArt(v.thumb) -> ArtProvider.uri(Yt.bigArt(v.thumb, if (big) 720 else 300))
            big && v.id.length == 11 -> ArtProvider.uri("https://i.ytimg.com/vi/${v.id}/hq720.jpg", "https://i.ytimg.com/vi/${v.id}/hqdefault.jpg")
            else -> ArtProvider.uri(art)
        }
        return MediaItem.Builder()
            .setMediaId(v.id)
            .setUri("tube://${v.id}?m=${if (audioOnly) "a" else "av"}" + (if (queued) "&q=1" else "") + (if (fresh) "&r=${System.nanoTime()}" else ""))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(v.title)
                    .setArtist(v.channel)
                    .setDisplayTitle(v.title)
                    .setSubtitle(v.channel)
                    .setArtworkUri(artUri)
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO)
                    .setExtras(extras)
                    .build(),
            )
            .build()
    }

    /**
     * 깃털뮤직 실시간 라디오 항목 (radio://방송ID — 틀 때 주소를 받음)
     * @param playing 지금 듣는 방송: 제목 = 지금 방송(프로그램), 부제 = '방송 이름 · 18:05~20:00', 그림 = 프로그램 그림
     *                목록(오토 칸): 제목 = 방송 이름, 부제 = 지금 방송
     * @param fresh 주소를 새로 받게 (같은 주소면 플레이어가 편성 정보만 바꾸고 다시 받지 않음)
     */
    fun radioItem(v: Vid, fresh: Boolean = false, playing: Boolean = false): MediaItem {
        val st = Radio.of(v.id)
        val name = st?.name ?: v.title
        val show = RadioNow.get(v.id)
        val extras = Bundle().apply {
            putString("th", v.thumb)
            putBoolean("l", true)
        }
        // 듣는 중이고 곡이 나오면: 제목 = 곡, 부제 = 가수 · 프로그램 (MBC·SBS — 방송사가 실시간 선곡 정보를 줌)
        val song = if (playing) RadioSong.get(v.id) else null
        val title = when {
            song != null -> song.title
            playing && show != null -> show.title
            else -> name
        }
        val status = if (playing) RadioTap.status(v.id) else null
        val sub = when {
            status != null -> "🎵 $status"
            song != null -> listOf(song.artist, show?.title ?: name).filter { it.isNotEmpty() }.joinToString(" · ")
            playing && show != null -> "$name · ${show.range()}"
            show != null -> show.title
            else -> st?.sub ?: v.channel
        }
        // 곡 앨범 그림 → 프로그램 그림 → 방송 그림 (없거나 못 받으면 다음 것)
        val art = when {
            song?.image != null -> ArtProvider.uri(song.image, v.thumb)
            playing && show?.image != null -> ArtProvider.uri(show.image, v.thumb)
            else -> ArtProvider.uri(v.thumb)
        }
        return MediaItem.Builder()
            .setMediaId(v.id)
            .setUri("radio://${v.id.removePrefix(Radio.PREFIX)}?m=a" + if (fresh) "&f=${System.nanoTime()}" else "")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(sub)
                    .setDisplayTitle(title)
                    .setSubtitle(sub)
                    .setStation(name)
                    .setArtworkUri(art)
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                    .setExtras(extras)
                    .build(),
            )
            .build()
    }

    fun vidOf(m: MediaItem): Vid {
        val md = m.mediaMetadata
        val x = md.extras
        return Vid(
            id = m.mediaId,
            title = md.title?.toString() ?: "",
            channel = md.artist?.toString() ?: "",
            channelUrl = x?.getString("cu") ?: "",
            thumb = x?.getString("th") ?: "",
            avatar = x?.getString("a") ?: "",
            duration = x?.getLong("d", -1) ?: -1,
            views = x?.getLong("v", -1) ?: -1,
            date = x?.getString("dt") ?: "",
        )
    }

    fun isAudioOnly(m: MediaItem?): Boolean = m?.localConfiguration?.uri?.getQueryParameter("m") == "a"

    /** 사용자가 대기열에 넣은 영상인지 (자동재생으로 붙은 것과 구분) */
    fun isQueued(m: MediaItem?): Boolean = m?.localConfiguration?.uri?.getQueryParameter("q") == "1"

    /** 재생 준비가 끝나면 붙일 다음 영상 (자동재생) */
    private var pendingNext: Vid? = null
    private var pendingFor: String? = null

    /** 지금 바로 재생 (대기열은 그대로 두고, 자동재생 다음 영상은 재생 준비가 끝난 뒤에 붙임) */
    fun play(ctx: Context, v: Vid, next: List<Vid> = emptyList(), startMs: Long = 0) {
        val pl = player(ctx)
        manualHeight = 0
        val keep = ArrayList<MediaItem>()
        val idx = pl.currentMediaItemIndex
        if (idx >= 0) for (i in idx + 1 until pl.mediaItemCount) {
            val m = pl.getMediaItemAt(i)
            if (isQueued(m) && m.mediaId != v.id) keep += m
        }
        val items = ArrayList<MediaItem>()
        items.add(item(v))
        items.addAll(keep)
        pendingNext = if (keep.isEmpty()) next.firstOrNull { it.id != v.id } else null
        pendingFor = v.id
        pl.setMediaItems(items, 0, if (startMs > 0) startMs else C.TIME_UNSET)
        pl.prepare()
        pl.play()
    }

    /** 자동재생: 지금 영상이 마지막이면 다음 동영상 하나를 뒤에 붙임 (대기열이 있으면 대기열 먼저) */
    fun ensureNext(nowId: String, next: Vid?) {
        val pl = p ?: return
        if (next == null || !Prefs.autoplay) return
        if (pl.currentMediaItem?.mediaId != nowId) return
        // 아직 재생 준비 중이면 준비가 끝난 뒤에
        if (pl.playbackState != Player.STATE_READY) {
            pendingNext = next
            pendingFor = nowId
            return
        }
        val idx = pl.currentMediaItemIndex
        val audio = isAudioOnly(pl.currentMediaItem)
        if (idx == pl.mediaItemCount - 1) pl.addMediaItem(item(next, audio))
        else if (idx + 2 == pl.mediaItemCount) {
            // 뒤에 붙은 영상이 대기열이면 그대로, 자동으로 붙은 영상이 다르거나 소리만/영상 방식이 다르면 바꿈
            val after = pl.getMediaItemAt(idx + 1)
            if (!isQueued(after) && (after.mediaId != next.id || isAudioOnly(after) != audio)) pl.replaceMediaItem(idx + 1, item(next, audio))
        }
    }

    /** 자동재생을 끄면 뒤에 자동으로 붙은 영상을 뺌 (대기열은 남김) */
    fun trimNext() {
        val pl = p ?: return
        pendingNext = null
        val idx = pl.currentMediaItemIndex
        if (idx < 0) return
        for (i in pl.mediaItemCount - 1 downTo idx + 1) if (!isQueued(pl.getMediaItemAt(i))) pl.removeMediaItem(i)
    }

    // ── 대기열 ──
    /** @param next true면 바로 다음, false면 대기열 끝 — @return 재생 중인 게 없어 넣지 못했으면 false */
    fun enqueue(v: Vid, next: Boolean): Boolean {
        val pl = p ?: return false
        if (pl.currentMediaItem == null || pl.playbackState == Player.STATE_IDLE) return false
        val idx = pl.currentMediaItemIndex
        // 자동으로 붙은 다음 영상은 빼고 대기열 뒤에 다시 붙음
        for (i in pl.mediaItemCount - 1 downTo idx + 1) {
            val m = pl.getMediaItemAt(i)
            if (!isQueued(m) || m.mediaId == v.id) pl.removeMediaItem(i)
        }
        val audio = isAudioOnly(pl.currentMediaItem)
        val pos = if (next) idx + 1 else pl.mediaItemCount
        pl.addMediaItem(pos, item(v, audio, queued = true))
        return true
    }

    /** 대기열 (지금 영상 뒤에 사용자가 넣은 영상들) — (플레이어 목록 위치, 영상) */
    fun queue(): List<Pair<Int, Vid>> {
        val pl = p ?: return emptyList()
        val idx = pl.currentMediaItemIndex
        if (idx < 0) return emptyList()
        return (idx + 1 until pl.mediaItemCount).map { it to pl.getMediaItemAt(it) }.filter { isQueued(it.second) }.map { it.first to vidOf(it.second) }
    }

    fun unqueue(index: Int) {
        val pl = p ?: return
        if (index in 0 until pl.mediaItemCount && index != pl.currentMediaItemIndex) pl.removeMediaItem(index)
    }

    // ── 화질·영상 켜기 ──
    fun maxHeight(): Int {
        if (manualHeight > 0) return manualHeight
        val q = Prefs.quality
        if (!Prefs.saver) return q
        return try {
            val cm = appCtx.getSystemService(ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            val metered = caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            if (metered) minOf(q, 720) else q
        } catch (_: Exception) {
            q
        }
    }

    fun surfaceOn() {
        surfaces++
        p?.let { applyVideo(it) }
    }

    fun surfaceOff() {
        surfaces = maxOf(0, surfaces - 1)
        p?.let { applyVideo(it) }
    }

    /** [소리만] 켜기·끄기 */
    fun setAudioOnly(on: Boolean) {
        audioOnlyMode = on
        p?.let { applyVideo(it) }
    }

    /** 보는 화면이 없거나 [소리만]이면 영상 트랙을 꺼서 소리만 받음 (다시 보면 그 자리부터 영상) */
    private fun applyVideo(pl: ExoPlayer) {
        val off = surfaces == 0 || audioOnlyMode
        val cur = pl.trackSelectionParameters
        if (cur.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO) == off) return
        pl.trackSelectionParameters = cur.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, off).build()
    }

    /** 소리만 받던 영상(오토에서 고른 것)을 화면에서 보면 영상까지 다시 받음 */
    fun upgradeToVideo() {
        val pl = p ?: return
        if (audioOnlyMode) return
        val idx = pl.currentMediaItemIndex
        // 뒤에 붙은 영상도 소리만이면 같이 바꿈 (자동재생 때 썸네일만 나오지 않게)
        if (idx >= 0 && idx + 1 < pl.mediaItemCount && isAudioOnly(pl.getMediaItemAt(idx + 1))) {
            val n = pl.getMediaItemAt(idx + 1)
            pl.replaceMediaItem(idx + 1, item(vidOf(n), false, queued = isQueued(n)))
        }
        val m = pl.currentMediaItem ?: return
        if (!isAudioOnly(m)) return
        val pos = pl.currentPosition
        val v = vidOf(m)
        pl.replaceMediaItem(idx, item(v, false))
        pl.seekTo(idx, pos)
        pl.prepare()
    }

    /** 지금 영상을 그 자리에서 다시 풀어 붙임 (화질·자막을 바꿨을 때·주소가 만료됐을 때, 뒤에 붙은 영상도) */
    fun reload(play: Boolean = false) {
        val pl = p ?: return
        val m = pl.currentMediaItem ?: return
        val idx = pl.currentMediaItemIndex
        val pos = pl.currentPosition
        if (idx + 1 < pl.mediaItemCount) {
            val n = pl.getMediaItemAt(idx + 1)
            pl.replaceMediaItem(idx + 1, keepTag(item(vidOf(n), isAudioOnly(n), true, isQueued(n)), n))
        }
        // 깃털뮤직: 재생 순서 표(Slot)를 그대로 — 빠지면 다음 곡이 안 붙어 이 곡 끝에서 멈춤
        pl.replaceMediaItem(idx, keepTag(item(vidOf(m), isAudioOnly(m), true, isQueued(m)), m))
        // 실시간 라디오는 지금 방송(실시간 위치)부터
        if (Radio.isRadio(m.mediaId)) pl.seekToDefaultPosition(idx) else pl.seekTo(idx, pos)
        pl.prepare()
        if (play) pl.play()
    }

    /** 다시 풀어 붙일 때 표(Slot)와 그림(큰 앨범아트)은 그대로 */
    private fun keepTag(nu: MediaItem, old: MediaItem): MediaItem {
        val b = nu.buildUpon()
        old.localConfiguration?.tag?.let { b.setTag(it) }
        old.mediaMetadata.artworkUri?.let { b.setMediaMetadata(nu.mediaMetadata.buildUpon().setArtworkUri(it).build()) }
        return b.build()
    }

    /** 자막 켜기·끄기 (끌 때는 다시 받지 않고 숨기기만) */
    fun applyText(pl: ExoPlayer? = p) {
        pl ?: return
        val off = Prefs.cc.isEmpty()
        val cur = pl.trackSelectionParameters
        if (cur.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) == off) return
        pl.trackSelectionParameters = cur.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, off).build()
    }

    fun hasText(): Boolean = p?.currentTracks?.containsType(C.TRACK_TYPE_TEXT) == true

    /** 동영상 반복 */
    var loop: Boolean
        get() = p?.repeatMode == Player.REPEAT_MODE_ONE
        set(v) {
            p?.repeatMode = if (v) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }

    /** 잠자기 타이머: 분(0 끔, -1 이 영상 끝나면) */
    fun setSleep(minutes: Int) {
        main.removeCallbacks(sleepRun)
        sleepAt = 0
        sleepAtEnd = false
        p?.pauseAtEndOfMediaItems = false
        when {
            minutes > 0 -> {
                sleepAt = System.currentTimeMillis() + minutes * 60_000L
                main.postDelayed(sleepRun, minutes * 60_000L)
            }
            minutes == -1 -> {
                sleepAtEnd = true
                p?.pauseAtEndOfMediaItems = true
            }
        }
    }

    fun stop() {
        p?.let {
            it.stop()
            it.clearMediaItems()
        }
    }

    // ── 영상을 그리는 화면들 (폰·오토, 나중에 보인 화면이 영상을 가져감) ──
    private val screens = ArrayList<MainActivity>()

    fun screenStarted(a: MainActivity) {
        screens.remove(a)
        screens.add(a)
    }

    /** 화면이 가려지면 (예: 출발해서 오토가 깃털 튜브를 가림) 남은 화면이 영상을 이어받음 */
    fun screenStopped(a: MainActivity) {
        val wasTop = screens.lastOrNull() === a
        screens.remove(a)
        if (wasTop) screens.lastOrNull()?.reclaimVideo()
    }

    /** 오토 연결 중 폰에서 영상을 크게 보고 있음 = 동승자가 보는 중 */
    fun passengerWatching(): Boolean = CarState.connected && Prefs.passenger &&
        screens.any { !it.isCar && (it.watch.mode == Watch.Mode.EXPANDED || it.watch.mode == Watch.Mode.FULL) }

    /** 짝 앱이 물을 때: 지금 보는 영상·위치 (메인 스레드에서) */
    fun nowBundle(): Bundle {
        val b = Bundle()
        val pl = p ?: return b
        val m = pl.currentMediaItem ?: return b
        if (pl.playbackState == Player.STATE_IDLE && !pl.playWhenReady && activeAt == 0L) return b
        b.putString("id", m.mediaId)
        b.putString("vid", vidOf(m).json().toString())
        b.putLong("pos", pl.currentPosition)
        b.putBoolean("playing", pl.isPlaying || (pl.playWhenReady && pl.playbackState == Player.STATE_BUFFERING))
        b.putBoolean("screen", surfaces > 0)
        b.putLong("ago", if (activeAt > 0) System.currentTimeMillis() - activeAt else Long.MAX_VALUE)
        return b
    }

    fun post(r: () -> Unit) {
        main.post(r)
    }
}
