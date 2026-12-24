package com.featherx.tube

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ThreadFactory

/**
 * 재생 기록 (진단용) — '노래가 중간에 멈춰요' 같은 일이 왜 생겼는지 남김
 * - 멈춤 이유(누가 멈췄는지: 버튼·블루투스·다른 앱 소리·이어폰 빠짐·잠자기 타이머), 버퍼링, 오류, 소리 출력 바뀜
 * - 앱이 꺼진 이유(안드로이드가 알려 주는 것: 메모리 부족·앱 오류·업데이트·절전 등)
 * - 파일에 남겨 앱이 꺼져도 다음에 볼 수 있음, 최근 150줄만 (가볍게)
 */
object PlayLog {
    private const val KEEP = 150
    private var file: File? = null
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)

    /** 앱 시작 때 — 읽기·'꺼진 이유' 묻기는 바탕에서 (시작을 늦추지 않게) */
    fun init(c: Context) {
        val f = File(c.filesDir, "playlog.txt")
        file = f
        Thread({
            try {
                val old = if (f.exists()) f.readLines().takeLast(KEEP) else emptyList()
                synchronized(lines) {
                    old.asReversed().forEach { lines.addFirst(it) }
                    while (lines.size > KEEP) lines.removeFirst()
                }
            } catch (_: Throwable) {
            }
            add("앱 시작 · ${BuildConfig.VERSION_NAME}")
            exitReasons(c)
        }, "tube-log").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }.start()
    }

    fun add(msg: String) {
        android.util.Log.i("tube-log", msg)
        val line = "${fmt.format(Date())} $msg"
        val f = file
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > KEEP) lines.removeFirst()
            if (f != null) {
                try {
                    // 넘치면 통째로 다시 씀, 아니면 한 줄만 덧붙임
                    if (f.length() > 24_000) f.writeText(lines.joinToString("\n", postfix = "\n")) else f.appendText(line + "\n")
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun text(last: Int = 80): String = synchronized(lines) { lines.toList().takeLast(last).joinToString("\n") }

    /** '진단 정보 복사' 내용 (두 앱 공통) — 받는 사람이 원인을 바로 볼 수 있게 */
    fun report(c: Context, crash: String?): String = buildString {
        append(Brand.name).append(' ').append(BuildConfig.VERSION_NAME)
        append(" · 안드로이드 ").append(Build.VERSION.RELEASE).append(" · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        if (!BuildConfig.MUSIC) append(Brand.peerName).append(if (Sync.peerInstalled(c)) " 있음" else " 없음").append('\n')
        append("오토 연결: ").append(CarState.connected).append(" · 소리: ").append(AudioOut.route().third).append('\n')
        // 배터리 설정: '제한'이면 화면을 끈 뒤 재생이 끊길 수 있음
        try {
            val pm = c.getSystemService(android.os.PowerManager::class.java)
            append("배터리 최적화 제외: ").append(pm?.isIgnoringBatteryOptimizations(c.packageName))
            if (Build.VERSION.SDK_INT >= 28) {
                val am = c.getSystemService(ActivityManager::class.java)
                append(" · 백그라운드 제한: ").append(am?.isBackgroundRestricted)
            }
            append('\n')
        } catch (_: Throwable) {
        }
        append("마지막 재생 오류: ").append(Hub.lastError ?: "없음").append('\n')
        crash?.let { append("\n[앱 꺼짐 기록]\n").append(it.take(3000)).append('\n') }
        append("\n[재생 기록]\n").append(text(80))
    }

    private fun time(ms: Long) = fmt.format(Date(ms))

    /** 안드로이드가 남긴 '앱이 꺼진 이유' (안드로이드 11+) — 처음 보는 것만 */
    private fun exitReasons(c: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            val am = c.getSystemService(ActivityManager::class.java) ?: return
            val sp = c.getSharedPreferences("playlog", Context.MODE_PRIVATE)
            val seen = sp.getLong("exit_seen", 0)
            val l = am.getHistoricalProcessExitReasons(c.packageName, 0, 5).filter { it.timestamp > seen }.sortedBy { it.timestamp }
            for (e in l) {
                add("지난번 앱 꺼짐 ${time(e.timestamp)} · ${reason(e.reason)} · 그때 ${importance(e.importance)}" + (e.description?.let { " · ${it.take(80)}" } ?: ""))
            }
            l.lastOrNull()?.let { sp.edit().putLong("exit_seen", it.timestamp).apply() }
        } catch (_: Throwable) {
        }
    }

    private fun reason(r: Int) = when (r) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> "메모리 부족으로 안드로이드가 끔"
        ApplicationExitInfo.REASON_CRASH -> "앱 오류"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "앱 오류(네이티브)"
        ApplicationExitInfo.REASON_ANR -> "응답 없음(ANR)"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "사용자가 끔(강제 종료·최근 앱 지우기)"
        ApplicationExitInfo.REASON_USER_STOPPED -> "사용자가 멈춤"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "앱 업데이트"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "연결된 앱이 꺼짐"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "자원을 많이 써서 안드로이드가 끔"
        ApplicationExitInfo.REASON_SIGNALED -> "시스템 신호로 꺼짐(절전·메모리 정리 등)"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "권한 바뀜"
        ApplicationExitInfo.REASON_EXIT_SELF -> "앱이 스스로 끝냄"
        ApplicationExitInfo.REASON_FREEZER -> "안드로이드가 얼려 둔 뒤 끔"
        ApplicationExitInfo.REASON_OTHER -> "기타(시스템)"
        else -> "이유 $r"
    }

    private fun importance(i: Int) = when {
        i <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "화면에 보이는 중"
        i <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "뒤에서 재생 중"
        i <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "뒤에서 소리 내는 중"
        else -> "쉬는 중"
    }

    // ── 플레이어 이벤트 ──
    private var bufAt = 0L

    fun attach(pl: Player) {
        pl.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val at = clock(pl.currentPosition)
                if (playWhenReady) {
                    add("▶ 재생 $at · ${pwr(reason, true)}")
                } else {
                    add("⏸ 멈춤 $at · ${pwr(reason, false)}")
                }
            }

            override fun onPlaybackSuppressionReasonChanged(r: Int) {
                when (r) {
                    Player.PLAYBACK_SUPPRESSION_REASON_NONE -> add("소리 다시 나옴")
                    Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS -> add("소리 잠깐 멈춤 · 전화·알림·내비 안내 등 다른 소리")
                    Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT -> add("소리 잠깐 멈춤 · 나갈 곳(기기)이 맞지 않음")
                    else -> add("소리 잠깐 멈춤 · 이유 $r")
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> if (pl.playWhenReady) {
                        bufAt = System.currentTimeMillis()
                        add("⏳ 받는 중(버퍼링) ${clock(pl.currentPosition)}")
                    }
                    Player.STATE_READY -> if (bufAt > 0) {
                        add("받기 끝 · ${(System.currentTimeMillis() - bufAt) / 100 / 10.0}초 기다림")
                        bufAt = 0
                    }
                    Player.STATE_ENDED -> add("⏹ 목록 끝")
                    Player.STATE_IDLE -> {}
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val c = generateSequence<Throwable>(error) { it.cause }.drop(1).take(4).joinToString(" ← ") { "${it.javaClass.simpleName}: ${it.message?.take(60)}" }
                add("⚠️ 오류 ${clock(pl.currentPosition)} · ${error.errorCodeName} · $c")
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                val why = when (reason) {
                    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> "다 듣고 다음 곡"
                    Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> "넘김"
                    Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "반복"
                    else -> "목록 바뀜"
                }
                add("♪ ${mediaItem?.mediaMetadata?.title?.toString()?.take(24) ?: "-"} · $why")
            }
        })
    }

    /** 누가 멈췄는지 — '사용자 요청'이면 부른 곳을 찾아봄 (알림·블루투스 버튼인지, 앱 안의 어느 기능인지) */
    private fun pwr(reason: Int, on: Boolean): String = when (reason) {
        Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> caller(on)
        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "다른 앱이 소리를 가져감(영상·통화·다른 음악 앱)"
        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "이어폰·블루투스 연결이 끊김"
        Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "다른 기기에서 멈춤"
        Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "곡 끝에서 멈춤(잠자기 타이머)"
        Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "소리 막힘이 너무 길어 멈춤"
        else -> "이유 $reason"
    }

    private fun caller(on: Boolean): String {
        val st = Thread.currentThread().stackTrace
        if (st.any { it.className.startsWith("androidx.media3.session") }) {
            return if (on) "알림·잠금화면·블루투스·오토 버튼" else "알림·잠금화면·블루투스(이어폰·사운드바 버튼 포함)·오토 버튼"
        }
        // 앱 안에서 부른 곳 (가까운 것부터 셋) — 줄이기 과정에서 합쳐진 이름 없는 함수는 건너뜀
        val mine = st.filter {
            it.className.startsWith("com.featherx.tube") && !it.className.startsWith("com.featherx.tube.PlayLog") &&
                !it.className.contains("ExternalSynthetic") && !it.className.contains("\$\$Lambda")
        }.map { "${it.className.substringAfterLast('.').substringBefore('$')}.${it.methodName}:${it.lineNumber}" }.distinct().take(3)
        return if (mine.isEmpty()) "앱" else "앱 · " + mine.joinToString(" ← ")
    }

    private fun clock(ms: Long): String {
        if (ms < 0) return "0:00"
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    // ── 뒤에서 도는 작업이 앱을 끄지 않게 ──
    /** 뒤 작업 스레드: 처리 못 한 오류가 나도 앱(재생)을 끄지 않고 기록만 */
    fun threads(name: String, priority: Int = Thread.NORM_PRIORITY): ThreadFactory = ThreadFactory { r ->
        Thread(r, name).apply {
            isDaemon = true
            this.priority = priority
            setUncaughtExceptionHandler { t, e -> bgError(t, e) }
        }
    }

    fun bgError(t: Thread, e: Throwable) {
        val at = e.stackTrace.firstOrNull { it.className.startsWith("com.featherx.tube") }
        add("뒤 작업 오류(앱은 계속) ${t.name} · ${e.javaClass.simpleName}: ${e.message?.take(80)}" + (at?.let { " @${it.fileName}:${it.lineNumber}" } ?: ""))
    }
}
