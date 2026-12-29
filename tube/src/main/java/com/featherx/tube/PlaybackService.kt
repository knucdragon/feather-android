package com.featherx.tube

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture

/**
 * 재생 서비스 — 알림·잠금 화면·블루투스 버튼, 그리고 안드로이드 오토 '미디어' 화면(1단계)
 * 오토 목록: 최근 본 영상 / 구독 새 영상 / 이어서 볼 영상 + 음성·글자 검색
 * 오토 화면에서 고른 영상은 화면이 없으면 소리만 받음 (데이터 절약, 폰이나 오토 영상 화면을 열면 영상까지)
 */
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private val main = Handler(Looper.getMainLooper())

    /** 오토 목록에 보여 준 영상 (고른 영상부터 목록 끝까지 이어서 재생하려고) */
    private val shown = HashMap<String, List<Vid>>()
    private val searches = HashMap<String, List<Vid>>()

    override fun onCreate() {
        super.onCreate()
        val pl = Hub.player(this)
        // 알림을 누르면 앱 화면으로 (깃털뮤직은 음악 화면 — 클래스를 직접 부르지 않아 다른 앱엔 들어가지 않음)
        val screen = if (BuildConfig.MUSIC) Intent().setClassName(this, "com.featherx.tube.MusicActivity") else Intent(this, MainActivity::class.java)
        val open = PendingIntent.getActivity(
            this, 0,
            screen.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("expand", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // 깃털뮤직: 알림·블루투스·오토의 ⏮⏭·셔플·반복을 깃털뮤직 재생 순서대로
        val sp: Player = if (BuildConfig.MUSIC) Mq.sessionPlayer(pl) else pl
        session = MediaLibrarySession.Builder(this, sp, Cb()).setSessionActivity(open).build()
        if (BuildConfig.MUSIC) {
            AutoMusic.init(this)
            // 키즈 모드를 켜고 끄면 오토 탭·재생 화면 버튼도 바로 바뀌게
            refresh = {
                main.post {
                    session?.let { s ->
                        listOf(ROOT, "m_home", "m_charts", "m_genre", "m_radio", "m_kidsrec", "m_lib", "m_mode").forEach { s.notifyChildrenChanged(it, 1, null) }
                        setModeButton()
                    }
                }
            }
            // 오토에 연결·해제되면 재생 화면 버튼(좋아요·싫어요·담기·키즈 모드)을 붙이고 뗌 (폰만 쓸 때는 잠금 화면에 안 보이게)
            // 곡이 바뀌거나 좋아요를 누르면 버튼 모양도 (♡ → ♥)
            CarState.listeners += carChanged
            Mq.listeners += carChanged
            Prefs.listeners += carChanged
            // 라디오 지금 방송을 새로 받으면 오토 라디오 칸의 부제(지금 방송)도
            RadioNow.listeners += showsChanged
            // 라디오에서 나온 곡이 늘면 오토 라디오 탭 '🎵 라디오에서 나온 곡'도
            RadioSong.histListeners += onairChanged
            if (CarState.connected) setModeButton()
        }
        // 오토 목록(최근 본 영상·구독)이 짝 앱에서 바꾼 것까지 맞게
        if (!BuildConfig.MUSIC) Yt.io.execute { Sync.pull(this) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0 || p.playbackState == Player.STATE_ENDED) stopSelf()
    }

    private val carChanged: () -> Unit = { main.post { setModeButton() } }
    private val showsChanged: () -> Unit = {
        main.post { session?.let { s -> (listOf("m_radio") + Radio.GROUPS.indices.map { "rg:$it" }).forEach { s.notifyChildrenChanged(it, 1, null) } } }
    }
    private val onairChanged: () -> Unit = {
        main.post { session?.let { s -> listOf("m_radio", AutoMusic.ONAIR).forEach { s.notifyChildrenChanged(it, 1, null) } } }
    }
    private var buttonsSig: String? = null

    /** 깃털뮤직: 오토 재생 화면 버튼을 지금 상태대로 (오토 연결 중에만, 바뀐 게 없으면 안 보냄) */
    private fun setModeButton(force: Boolean = false) {
        val s = session ?: return
        val sig = AutoMusic.carSig()
        if (!force && sig == buttonsSig) return
        buttonsSig = sig
        val bs = AutoMusic.carButtons()
        s.setMediaButtonPreferences(bs)
        // 기록: 오토가 실제로 보는 버튼 (안드로이드 미디어 세션의 custom actions)
        main.postDelayed({
            val acts = try {
                android.media.session.MediaController(this, s.platformToken).playbackState?.customActions?.joinToString { it.name } ?: "-"
            } catch (e: Throwable) {
                e.javaClass.simpleName
            }
            PlayLog.add("오토 버튼 ${bs.joinToString(" · ") { it.displayName }.ifEmpty { "없음" }} → 세션 [$acts]")
        }, 600)
    }

    override fun onDestroy() {
        refresh = null
        CarState.listeners -= carChanged
        Mq.listeners -= carChanged
        Prefs.listeners -= carChanged
        RadioNow.listeners -= showsChanged
        RadioSong.histListeners -= onairChanged
        session?.let {
            it.player.release()
            it.release()
        }
        session = null
        Hub.released()
        super.onDestroy()
    }

    private fun folder(id: String, title: String, sub: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(sub)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build(),
        )
        .build()

    private fun audioOnlyNow() = Hub.surfaces == 0

    private fun items(l: List<Vid>): ImmutableList<MediaItem> = ImmutableList.copyOf(l.map { Hub.item(it, audioOnlyNow()) })

    private fun find(id: String): Vid? {
        if (BuildConfig.MUSIC) Radio.of(id)?.let { return Radio.vid(it) }
        shown.values.forEach { l -> l.firstOrNull { it.id == id }?.let { return it } }
        searches.values.forEach { l -> l.firstOrNull { it.id == id }?.let { return it } }
        return Prefs.history().firstOrNull { it.id == id } ?: if (BuildConfig.MUSIC) Prefs.liked().firstOrNull { it.id == id } else null
    }

    /**
     * 깃털뮤직 오토 목록 (AutoMusic): 🏠 홈 · 🏆 차트 · 🎼 장르 · 📚 보관함 (키즈 모드면 동요만)
     * 차트·믹스처럼 인터넷이 드는 목록은 백그라운드에서
     */
    private fun musicChildren(parentId: String, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (parentId == ROOT) return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(AutoMusic.root()), params))
        val audio = audioOnlyNow()
        return later {
            val p = try { AutoMusic.children(parentId, audio) } catch (_: Throwable) { null }
            main.post { p?.lists?.forEach { (k, v) -> shown[k] = v } }
            LibraryResult.ofItemList(ImmutableList.copyOf(p?.items.orEmpty()), params)
        }
    }

    /** 깃털뮤직: 고른 곡부터 그 목록 끝까지 (셔플이면 섞어서) — 플레이어엔 첫 곡만, 나머지는 재생 순서가 이어 붙임 */
    private fun musicSet(mediaItems: MutableList<MediaItem>, startIndex: Int): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val q = mediaItems.firstOrNull()?.requestMetadata?.searchQuery
        // "깃털뮤직에서 KBS 1라디오 틀어 줘" — 방송 이름이면 그 방송 (키즈 모드 아닐 때)
        val st = if (mediaItems.size == 1 && !q.isNullOrBlank() && !Prefs.mKids) Radio.match(q) else null
        if (st != null) return startFrom { Radio.vids(st.group).let { l -> l to l.indexOfFirst { it.id == Radio.PREFIX + st.id } } }
        if (mediaItems.size == 1 && !q.isNullOrBlank()) {
            val f = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            Yt.io.execute {
                val l = try { Yt.music(q).take(25) } catch (_: Throwable) { emptyList() }
                main.post {
                    searches[q] = l
                    if (l.isEmpty()) f.setException(IllegalStateException("no result"))
                    else f.set(MediaSession.MediaItemsWithStartPosition(Mq.prepare(l, 0), 0, C.TIME_UNSET))
                }
            }
            return f
        }
        // 오토 라디오 탭의 ⭐ 즐겨찾기·🕘 최근 칸 ('radio:방송@fav'): 그 칸끼리 ⏮⏭
        val rid = mediaItems.singleOrNull()?.mediaId
        if (rid != null && Radio.isRadio(rid) && '@' in rid) {
            val canon = rid.substringBefore('@')
            val l = shown["radio:" + rid.substringAfter('@')]?.takeIf { l -> l.any { it.id == canon } }
                ?: Radio.of(canon)?.let { Radio.vids(it.group) }.orEmpty()
            return startFrom { l to l.indexOfFirst { it.id == canon }.coerceAtLeast(0) }
        }
        // '🧸 키즈 모드' 탭: 바꾸고(모든 탭이 동요로) 바로 그 모드의 빠른 선곡을 이어서
        if (mediaItems.size == 1 && mediaItems[0].mediaId == AutoMusic.MODE) {
            AutoMusic.setKids(!Prefs.mKids)
            return startFrom { AutoMusic.startList() to 0 }
        }
        // 목록 맨 위 '🔀 섞어 듣기'
        if (mediaItems.size == 1 && mediaItems[0].mediaId.startsWith("shuffle:")) {
            val l = shown[mediaItems[0].mediaId.removePrefix("shuffle:")].orEmpty()
            if (l.isEmpty()) return Futures.immediateFailedFuture(IllegalArgumentException("no list"))
            return startFrom { l.shuffled() to 0 }
        }
        if (mediaItems.size == 1) {
            val id = mediaItems[0].mediaId
            // 방송사 묶음 폴더에서 고른 방송(구글 어시스턴트 등도) → 그 방송사 묶음으로 (즐겨찾기 목록과 섞이지 않게 먼저)
            Radio.of(id)?.let { s -> return startFrom { Radio.vids(s.group).let { l -> l to l.indexOfFirst { it.id == id } } } }
            val list = (shown.values + searches.values).firstOrNull { l -> l.any { it.id == id } }
            if (list != null) return startFrom { list to list.indexOfFirst { it.id == id } }
        }
        val vids = mediaItems.mapNotNull { m -> (find(m.mediaId) ?: Vid(m.mediaId, m.mediaMetadata.title?.toString() ?: "")).takeIf { it.id.length == 11 || Radio.isRadio(it.id) } }
        if (vids.isEmpty()) return Futures.immediateFailedFuture(IllegalArgumentException("no song"))
        return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(Mq.prepare(vids, startIndex.coerceIn(0, vids.size - 1)), 0, C.TIME_UNSET))
    }

    /**
     * 깃털뮤직: 목록의 idx 곡부터 — 차트 곡처럼 아직 유튜브에서 안 찾은 곡('?노래 가수')이면 먼저 찾고 넣음
     * (안 찾은 채로 넣으면 첫 곡이 '재생할 수 없는 곡'이 됨) 못 찾으면 다음 곡(다섯 곡까지)
     */
    private fun startFrom(pick: () -> Pair<List<Vid>, Int>): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val f = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        Yt.fast.execute {
            try {
                val (list, idx) = pick()
                val l = list.toMutableList()
                var k = idx.coerceIn(0, maxOf(0, l.size - 1))
                var ok = l.isNotEmpty()
                if (ok && Resolve.pending(l[k])) {
                    ok = false
                    val end = minOf(l.size, k + 5)
                    while (k < end) {
                        val r = try { Resolve.find(l[k]) } catch (_: Throwable) { null }
                        if (r != null) {
                            l[k] = r
                            ok = true
                            break
                        }
                        k++
                    }
                }
                main.post {
                    if (!ok) f.setException(IllegalStateException("no song"))
                    else f.set(MediaSession.MediaItemsWithStartPosition(Mq.prepare(l, k), 0, C.TIME_UNSET))
                }
            } catch (e: Throwable) {
                f.setException(e)
            }
        }
        return f
    }

    private fun <T> later(work: () -> T): ListenableFuture<T> {
        val f = SettableFuture.create<T>()
        Yt.io.execute {
            try {
                f.set(work())
            } catch (e: Throwable) {
                f.setException(e)
            }
        }
        return f
    }

    private inner class Cb : MediaLibrarySession.Callback {
        /**
         * 목록 구독은 늘 받아 줌 — 기본값은 onGetItem으로 폴더를 확인하는데, 폴더(탭)는 거기서 못 찾아 구독이 거절됨
         * → 키즈 모드를 바꿔도 오토가 탭을 다시 받지 않았음
         */
        override fun onSubscribe(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            if (browser.controllerVersion != MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION) {
                session.notifyChildrenChanged(browser, parentId, Int.MAX_VALUE, params)
            }
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        /** 깃털뮤직: 재생 화면 '키즈 모드' 버튼 명령을 받을 수 있게 */
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (!BuildConfig.MUSIC) return super.onConnect(session, controller)
            val cmds = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(CMD_KIDS, Bundle.EMPTY))
                .add(SessionCommand(CMD_LIKE, Bundle.EMPTY))
                .add(SessionCommand(CMD_DISLIKE, Bundle.EMPTY))
                .add(SessionCommand(CMD_ADD, Bundle.EMPTY))
                .add(SessionCommand(CMD_FAV, Bundle.EMPTY))
                .add(SessionCommand(CMD_FIND, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(cmds)
                .setMediaButtonPreferences(AutoMusic.carButtons())
                .build()
        }

        /** 재생 화면 '키즈 모드' 버튼: 켜면 바로 동요, 끄면 지금 곡은 그대로 두고 목록만 */
        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (!BuildConfig.MUSIC) return super.onCustomCommand(session, controller, customCommand, args)
            val ok = Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            val v = Mq.current()
            when (customCommand.customAction) {
                CMD_KIDS -> {}
                // ♡ 좋아요: 담고 비슷한 곡 세 곡을 바로 뒤에 (다시 누르면 취소)
                CMD_LIKE -> {
                    if (v != null && !Radio.isRadio(v) && !Resolve.pending(v)) {
                        val on = Prefs.toggleLike(v)
                        PlayLog.add(if (on) "오토 좋아요: ${v.title}" else "오토 좋아요 취소: ${v.title}")
                        if (on) {
                            Taste.liked(v)
                            Mq.curate(v)
                        }
                    }
                    setModeButton(true)
                    return ok
                }
                // 👎 싫어요: 넘기고 그 곡·비슷한 추천은 다시 안 나오게
                CMD_DISLIKE -> {
                    if (v != null && !Radio.isRadio(v) && !Resolve.pending(v)) Mq.dislike(v)
                    setModeButton(true)
                    return ok
                }
                // ＋ 담기: '🚗 차에서 담은 곡' (다시 누르면 뺌)
                CMD_ADD -> {
                    if (v != null && !Radio.isRadio(v) && !Resolve.pending(v)) {
                        val p = Prefs.ensurePlist(AutoMusic.CAR_PL, AutoMusic.CAR_PL_NAME)
                        if (p.songs.any { it.id == v.id }) Prefs.removeFromPlist(p.id, v.id) else Prefs.addToPlist(p.id, v)
                        PlayLog.add("오토 담기: ${v.title} → ${p.name}")
                    }
                    setModeButton(true)
                    return ok
                }
                // 🔍 라디오 곡 찾기 (듣고 있는 소리로)
                CMD_FIND -> {
                    RadioTap.find(v?.id)
                    return ok
                }
                // ☆ 라디오 즐겨찾기
                CMD_FAV -> {
                    if (v != null && Radio.isRadio(v)) Radio.toggleFav(v.id)
                    setModeButton(true)
                    return ok
                }
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            val on = !Prefs.mKids
            AutoMusic.setKids(on)
            if (on) {
                Yt.io.execute {
                    val l = AutoMusic.startList()
                    main.post { if (l.isNotEmpty()) Mq.start(l, 0, src = "kids") }
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val extras = Bundle().apply {
                // 오토: 폴더는 목록, 영상은 큰 썸네일 격자 + 검색 가능
                putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
                putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 2)
                putBoolean("android.media.browse.SEARCH_SUPPORTED", true)
            }
            // 오토가 보여 줄 수 있는 탭 수 (깃털뮤직: 4개면 장르를 차트 탭 안으로)
            params?.extras?.getInt(androidx.media3.session.MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 0)?.takeIf { it > 0 }?.let { AutoMusic.rootLimit = it }
            val root = folder(ROOT, Brand.name, "")
            return Futures.immediateFuture(LibraryResult.ofItem(root, LibraryParams.Builder().setExtras(extras).build()))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (page > 0) return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(), params))
            if (BuildConfig.MUSIC) return musicChildren(parentId, params)
            return when (parentId) {
                ROOT -> Futures.immediateFuture(
                    LibraryResult.ofItemList(
                        ImmutableList.of(
                            folder(RECENT, "🕘 최근 본 영상", "이어서 보기"),
                            folder(SUBS, "📺 구독 새 영상", "구독한 채널의 새 영상"),
                            folder(NEXT, "✨ 이어서 볼 영상", "마지막으로 본 영상과 비슷한 영상"),
                            folder(LATER, "💾 나중에 볼 동영상", "영상 화면에서 [저장]한 영상"),
                        ),
                        params,
                    ),
                )
                RECENT -> {
                    val l = Prefs.history().take(40)
                    shown[RECENT] = l
                    Futures.immediateFuture(LibraryResult.ofItemList(items(l), params))
                }
                SUBS -> later {
                    val l = Yt.feed(Prefs.subs()).take(60)
                    main.post { shown[SUBS] = l }
                    LibraryResult.ofItemList(items(l), params)
                }
                NEXT -> later {
                    val last = Prefs.history().firstOrNull()
                    val l = if (last == null) emptyList() else Yt.related(Yt.info(last.id)).take(30)
                    main.post { shown[NEXT] = l }
                    LibraryResult.ofItemList(items(l), params)
                }
                LATER -> {
                    val l = Prefs.later().take(60)
                    shown[LATER] = l
                    Futures.immediateFuture(LibraryResult.ofItemList(items(l), params))
                }
                else -> Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(), params))
            }
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val v = find(mediaId) ?: return Futures.immediateFuture(LibraryResult.ofError(-3))
            return Futures.immediateFuture(LibraryResult.ofItem(Hub.item(v, audioOnlyNow()), null))
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            Yt.io.execute {
                val l = try { if (BuildConfig.MUSIC) Yt.music(query).take(30) else Yt.search(query).take(30) } catch (_: Throwable) { emptyList() }
                main.post {
                    searches.clear()
                    searches[query] = l
                    session.notifySearchResultChanged(browser, query, l.size, params)
                }
            }
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (page > 0) return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(), params))
            searches[query]?.let { return Futures.immediateFuture(LibraryResult.ofItemList(items(it), params)) }
            return later {
                val l = if (BuildConfig.MUSIC) Yt.music(query).take(30) else Yt.search(query).take(30)
                main.post { searches[query] = l }
                LibraryResult.ofItemList(items(l), params)
            }
        }

        /** 오토(또는 블루투스 등)에서 고른 영상 → 깃털 튜브 재생 항목으로 */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            // 깃털뮤직: 재생 목록 끝에 붙임 (플레이어엔 넣지 않고 재생 순서에)
            if (BuildConfig.MUSIC) {
                val vids = mediaItems.mapNotNull { m -> (find(m.mediaId) ?: Vid(m.mediaId, m.mediaMetadata.title?.toString() ?: "")).takeIf { it.id.length == 11 } }
                main.post { vids.forEach { Mq.add(it) } }
                return Futures.immediateFuture(ArrayList())
            }
            val out = mediaItems.mapNotNull { m ->
                if (m.localConfiguration != null) m
                else (find(m.mediaId) ?: Vid(m.mediaId, m.mediaMetadata.title?.toString() ?: "")).takeIf { it.id.length == 11 }?.let { Hub.item(it, audioOnlyNow()) }
            }.toMutableList()
            return Futures.immediateFuture(out)
        }

        /** 목록에서 하나를 고르면 그 아래 영상들도 이어서 */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            if (BuildConfig.MUSIC) return musicSet(mediaItems, startIndex)
            // "OK 구글, 깃털 튜브에서 ○○ 틀어 줘" — 검색해서 첫 영상부터
            val q = mediaItems.firstOrNull()?.requestMetadata?.searchQuery
            // 오토·블루투스에서 새로 고른 영상: 폰에서 직접 골랐던 화질은 풀고 자동으로
            Hub.manualHeight = 0
            if (mediaItems.size == 1 && !q.isNullOrBlank()) {
                return later {
                    val l = Yt.search(q).take(25)
                    main.post { searches[q] = l }
                    MediaSession.MediaItemsWithStartPosition(items(l), 0, C.TIME_UNSET)
                }
            }
            if (mediaItems.size == 1 && mediaItems[0].localConfiguration == null) {
                val id = mediaItems[0].mediaId
                val list = (shown.values + searches.values).firstOrNull { l -> l.any { it.id == id } }
                if (list != null) {
                    val idx = list.indexOfFirst { it.id == id }
                    val tail = list.subList(idx, minOf(list.size, idx + 25))
                    // 보다 만 영상은 그 자리부터 (폰과 같게)
                    return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items(tail), 0, resumeAt(id, C.TIME_UNSET)))
                }
            }
            val out = mediaItems.mapNotNull { m ->
                if (m.localConfiguration != null) m
                else (find(m.mediaId) ?: Vid(m.mediaId, m.mediaMetadata.title?.toString() ?: "")).takeIf { it.id.length == 11 }?.let { Hub.item(it, audioOnlyNow()) }
            }
            val start = startIndex.coerceIn(0, maxOf(0, out.size - 1))
            val pos = out.getOrNull(start)?.let { resumeAt(it.mediaId, startPositionMs) } ?: startPositionMs
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(out, start, pos))
        }

        /** 시작 위치를 따로 주지 않았으면 이어 보기 위치 */
        private fun resumeAt(id: String, given: Long): Long =
            if (given != C.TIME_UNSET && given > 0) given else Prefs.posOf(id).takeIf { it > 0 } ?: given
    }

    companion object {
        const val ROOT = "root"
        const val LATER = "later"
        const val RECENT = "recent"
        const val SUBS = "subs"
        const val NEXT = "next"
        const val M_LIKED = "m_liked"
        const val M_LISTS = "m_lists"

        /** 깃털뮤직: 키즈 모드를 바꾸면 오토 목록을 다시 받게 */
        @Volatile var refresh: (() -> Unit)? = null

        /** 오토 재생 화면 '키즈 모드' 버튼 */
        const val CMD_KIDS = "com.featherx.music.KIDS"
        const val CMD_LIKE = "com.featherx.music.LIKE"
        const val CMD_DISLIKE = "com.featherx.music.DISLIKE"
        const val CMD_ADD = "com.featherx.music.ADD"
        const val CMD_FAV = "com.featherx.music.FAV"
        const val CMD_FIND = "com.featherx.music.FIND"
    }
}
