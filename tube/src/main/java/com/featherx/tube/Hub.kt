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
        AudioOut.detach()
        p = null
    }

    private fun create(ctx: Context): ExoPlayer {
        appCtx = ctx
        val pl = ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(TubeSourceFactory(ctx))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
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
                mediaItem?.let { Prefs.addHistory(vidOf(it)) }
                // 소리만 받던 항목(오토 목록에서 넣은 것 등)으로 넘어갔는데 화면에서 보는 중이면 영상까지
                if (mediaItem != null && isAudioOnly(mediaItem) && surfaces > 0 && !audioOnlyMode) main.post { upgradeToVideo() }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                activeAt = System.currentTimeMillis()
                main.removeCallbacks(saver)
                if (isPlaying) main.postDelayed(saver, 10_000) else savePos()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) pl.currentMediaItem?.let { Prefs.clearPos(it.mediaId) }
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
        applyVideo(pl)
        applyText(pl)
        return pl
    }

    fun noteError(id: String, e: Throwable) {
        lastError = "[$id] ${e.javaClass.simpleName}: ${e.message}"
    }

    // ── 미디어 항목 ──
    /** @param fresh 같은 영상이라도 새로 풀게 (화질·자막을 바꿨을 때) */
    fun item(v: Vid, audioOnly: Boolean = false, fresh: Boolean = false): MediaItem {
        val extras = Bundle().apply {
            putString("cu", v.channelUrl)
            putString("th", v.thumb)
            putString("a", v.avatar)
            putLong("d", v.duration)
            putLong("v", v.views)
            putString("dt", v.date)
        }
        val art = v.thumb.ifEmpty { Yt.thumb(v.id) }
        return MediaItem.Builder()
            .setMediaId(v.id)
            .setUri("tube://${v.id}?m=${if (audioOnly) "a" else "av"}" + if (fresh) "&r=${System.nanoTime()}" else "")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(v.title)
                    .setArtist(v.channel)
                    .setDisplayTitle(v.title)
                    .setSubtitle(v.channel)
                    .setArtworkUri(ArtProvider.uri(art))
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO)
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

    /** 지금 바로 재생 (뒤에 이어 볼 영상들) */
    fun play(ctx: Context, v: Vid, next: List<Vid> = emptyList(), startMs: Long = 0) {
        val pl = player(ctx)
        val items = ArrayList<MediaItem>()
        items.add(item(v))
        next.filter { it.id != v.id }.take(1).mapTo(items) { item(it) }
        pl.setMediaItems(items, 0, if (startMs > 0) startMs else C.TIME_UNSET)
        pl.prepare()
        pl.play()
    }

    /** 자동재생: 지금 영상이 마지막이면 다음 동영상 하나를 뒤에 붙임 */
    fun ensureNext(nowId: String, next: Vid?) {
        val pl = p ?: return
        if (next == null || !Prefs.autoplay) return
        if (pl.currentMediaItem?.mediaId != nowId) return
        val idx = pl.currentMediaItemIndex
        val audio = isAudioOnly(pl.currentMediaItem)
        if (idx == pl.mediaItemCount - 1) pl.addMediaItem(item(next, audio))
        else if (idx + 2 == pl.mediaItemCount) {
            // 뒤에 붙은 영상이 다르거나, 소리만/영상 방식이 지금 영상과 다르면 바꿈
            val after = pl.getMediaItemAt(idx + 1)
            if (after.mediaId != next.id || isAudioOnly(after) != audio) pl.replaceMediaItem(idx + 1, item(next, audio))
        }
    }

    /** 자동재생을 끄면 뒤에 붙은 영상을 뺌 */
    fun trimNext() {
        val pl = p ?: return
        val idx = pl.currentMediaItemIndex
        if (idx >= 0 && idx + 1 < pl.mediaItemCount) pl.removeMediaItems(idx + 1, pl.mediaItemCount)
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
            pl.replaceMediaItem(idx + 1, item(vidOf(pl.getMediaItemAt(idx + 1)), false))
        }
        val m = pl.currentMediaItem ?: return
        if (!isAudioOnly(m)) return
        val pos = pl.currentPosition
        val v = vidOf(m)
        pl.replaceMediaItem(idx, item(v, false))
        pl.seekTo(idx, pos)
        pl.prepare()
    }

    /** 지금 영상을 그 자리에서 다시 풀어 붙임 (화질·자막을 바꿨을 때, 뒤에 붙은 영상도) */
    fun reload() {
        val pl = p ?: return
        val m = pl.currentMediaItem ?: return
        val idx = pl.currentMediaItemIndex
        val pos = pl.currentPosition
        if (idx + 1 < pl.mediaItemCount) {
            val n = pl.getMediaItemAt(idx + 1)
            pl.replaceMediaItem(idx + 1, item(vidOf(n), isAudioOnly(n), true))
        }
        pl.replaceMediaItem(idx, item(vidOf(m), isAudioOnly(m), true))
        pl.seekTo(idx, pos)
        pl.prepare()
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

    /** 화면이 가려지면 (예: 출발해서 오토가 깃튜브를 가림) 남은 화면이 영상을 이어받음 */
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
