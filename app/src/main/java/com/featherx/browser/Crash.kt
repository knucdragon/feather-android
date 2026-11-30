package com.featherx.browser

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 비정상 종료 기록 — 다음에 켤 때 알려 주고 메뉴 '🩺 오류 기록 복사'로 내보냄 (원인을 정확히 찾으려고)
 * - 앱 오류(자바): 꺼지기 직전 오류 내용(스택)을 파일로 남김
 * - 웹 엔진 내부 오류(네이티브)·응답 없음(ANR)·화면에 있는데 강제 종료: 안드로이드 11+ 종료 사유 기록에서 읽음
 * - 개인정보: 사이트는 이름(호스트)까지만, 비밀 탭은 남기지 않음, 입력 내용·쿠키·주소 뒷부분은 남기지 않음
 */
object Crash {
    private const val PENDING = "crash.txt"
    private const val REPORT = "crash-report.txt"
    private const val SEEN = "crash_exit_seen"
    /** 보고서를 메뉴에 보여 주는 기간 */
    private const val KEEP_MS = 14L * 24 * 3600 * 1000

    /** 지금 보고 있는 사이트 (호스트만, 비밀 탭이면 null) — 오류 기록에 함께 남김 */
    @Volatile var host: String? = null

    fun install(ctx: Context) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is Recorder) return
        Thread.setDefaultUncaughtExceptionHandler(Recorder(ctx.applicationContext, prev))
    }

    private class Recorder(val ctx: Context, val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(th: Thread, e: Throwable) {
            try {
                File(ctx.filesDir, PENDING).writeText(
                    entry(System.currentTimeMillis(), "앱 오류 (스레드 ${th.name})", host, Log.getStackTraceString(e).take(12_000)),
                )
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(th, e)
        }
    }

    /** 보고서 한 칸 */
    fun entry(at: Long, kind: String, site: String?, body: String): String =
        "■ ${stamp(at)} · $kind · 사이트 ${site ?: "-"}\n${body.trimEnd()}\n"

    private fun stamp(at: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA).format(Date(at))

    /** 종료 사유 → 보고할 이름 (정상 종료·사용자가 끈 것·뒤에 있을 때 정리된 것은 null) */
    fun exitKind(reason: Int, importance: Int): String? {
        val shown = importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
        return when (reason) {
            4 -> "앱 오류" // REASON_CRASH
            5 -> "웹 엔진·시스템 내부 오류(네이티브)" // REASON_CRASH_NATIVE
            6 -> "응답 없음(ANR)" // REASON_ANR
            7 -> "시작 실패" // REASON_INITIALIZATION_FAILURE
            9 -> "자원 과다 사용으로 종료" // REASON_EXCESSIVE_RESOURCE_USAGE
            3 -> if (shown) "메모리 부족으로 강제 종료" else null // REASON_LOW_MEMORY
            2 -> if (shown) "강제 종료(신호)" else null // REASON_SIGNALED
            12 -> if (shown) "웹 엔진이 바뀌어 종료" else null // REASON_DEPENDENCY_DIED (웹뷰 업데이트 등)
            13 -> if (shown) "시스템이 종료" else null // REASON_OTHER
            else -> null
        }
    }

    /**
     * 켤 때 한 번: 지난 실행의 비정상 종료를 모아 보고서로 저장 → 새로 생겼으면 true
     * (종료 사유 조회는 시스템 호출이라 뒤 스레드에서)
     */
    fun collect(ctx: Context): Boolean {
        val sp = ctx.getSharedPreferences("feather", Context.MODE_PRIVATE)
        val seen = sp.getLong(SEEN, 0L)
        var newest = seen
        val parts = ArrayList<String>()
        val pending = File(ctx.filesDir, PENDING)
        val java = try { pending.takeIf { it.isFile }?.readText() } catch (_: Exception) { null }
        if (java != null) parts.add(java)
        if (Build.VERSION.SDK_INT >= 30) {
            val am = ctx.getSystemService(ActivityManager::class.java)
            val infos = try { am?.getHistoricalProcessExitReasons(ctx.packageName, 0, 8) } catch (_: Exception) { null } ?: emptyList()
            for (i in infos) {
                if (i.timestamp <= seen) continue
                newest = maxOf(newest, i.timestamp)
                // 자바 오류는 위 파일에 스택까지 있음 — 같은 일을 두 번 적지 않음
                if (i.reason == ApplicationExitInfo.REASON_CRASH && java != null) continue
                val kind = exitKind(i.reason, i.importance) ?: continue
                val b = StringBuilder()
                i.description?.takeIf { it.isNotBlank() }?.let { b.append("설명: ").append(it.take(400)).append('\n') }
                b.append("상태 ").append(i.status).append(" · 메모리 ").append(i.pss / 1024).append("MB(pss) ").append(i.rss / 1024).append("MB(rss)")
                if (i.reason == ApplicationExitInfo.REASON_ANR) anrTrace(i)?.let { b.append('\n').append(it) }
                parts.add(entry(i.timestamp, kind, null, b.toString()))
            }
        } else if (java != null) {
            newest = System.currentTimeMillis()
        }
        if (newest != seen) sp.edit().putLong(SEEN, newest).apply()
        try { pending.delete() } catch (_: Exception) {}
        if (parts.isEmpty()) return false
        val text = header(ctx) + "\n" + parts.joinToString("\n")
        return try {
            File(ctx.filesDir, REPORT).writeText(text.take(40_000))
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 응답 없음: 주 스레드 부분만 (전체 기록은 매우 김) */
    private fun anrTrace(i: ApplicationExitInfo): String? = try {
        i.traceInputStream?.bufferedReader()?.use { r ->
            val lines = r.readLines()
            val s = lines.indexOfFirst { it.startsWith("\"main\"") }
            if (s < 0) null else lines.drop(s).takeWhile { it.isNotBlank() }.take(60).joinToString("\n")
        }
    } catch (_: Exception) {
        null
    }

    private fun header(ctx: Context): String {
        val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "?" }
        val wv = try { androidx.webkit.WebViewCompat.getCurrentWebViewPackage(ctx)?.let { "${it.packageName} ${it.versionName}" } } catch (_: Throwable) { null }
        return "깃털 오류 기록\n앱 $ver · 안드로이드 ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}) · ${Build.MODEL} · 웹 엔진 ${wv ?: "?"}\n"
    }

    /** 메뉴에 보여 줄 보고서 (최근 것만) */
    fun report(ctx: Context): String? {
        val f = File(ctx.filesDir, REPORT)
        if (!f.isFile || System.currentTimeMillis() - f.lastModified() > KEEP_MS) return null
        return try { f.readText() } catch (_: Exception) { null }
    }
}
