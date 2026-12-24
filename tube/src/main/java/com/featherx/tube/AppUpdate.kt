package com.featherx.tube

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * 스스로 업데이트 (깃털 튜브·카튜브·깃털뮤직 공통)
 * 1. 앱 화면을 열면 10초 뒤, 6시간에 한 번 깃털x 모바일 사이트의 update.json만 확인 (1KB 남짓)
 * 2. 새 판이 있으면 와이파이에서 받아 두고 크기·sha256·패키지 이름·판 번호를 확인
 * 3. 앱을 내리고 쉴 때(재생 안 함·오토 연결 안 됨) 설치 — 안드로이드 12+는 '스스로 업데이트'라 확인 창 없이
 *    (폰이 확인 창을 요구하면 다음에 앱을 열 때 '바꾸기' 한 번)
 * 앱이 꺼져 있을 때 뒤에서 확인하거나 받는 일은 없음
 */
object AppUpdate {
    private const val MANIFEST = "https://knucdragon.github.io/featherx-mobile/update.json"
    private const val EVERY = 6 * 3_600_000L
    /** 멈춘 뒤 이만큼 지나야 바꿈 (잠깐 멈춘 노래를 끊지 않게) */
    private const val IDLE = 10 * 60_000L
    private const val TAG = "tube-update"
    const val ACTION_STATUS = "com.featherx.tube.UPDATE_STATUS"

    private lateinit var app: Application
    private val sp by lazy { app.getSharedPreferences("update", Context.MODE_PRIVATE) }
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor(PlayLog.threads("tube-update", Thread.MIN_PRIORITY))

    /** 시험용 (셸만 보낼 수 있는 UpdateTest로만 바뀜) */
    @Volatile private var testManifest: String? = null
    @Volatile private var idleMs = IDLE

    private var visible = 0
    @Volatile private var installing = false
    /** 폰이 확인 창을 요구할 때 받은 창 (앱이 보일 때 띄움) */
    @Volatile private var confirm: Intent? = null

    /** 화면 알림 (말, 그림 글자, 누르는 글자, 누르면) — 지금 보이는 화면이 넣음 */
    private var ui: ((String, String, String?, (() -> Unit)?) -> Unit)? = null

    class Info(val code: Long, val ver: String, val size: Long, val sha: String, val urls: List<String>, val notes: List<String>)

    fun init(a: Application) {
        app = a
        a.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(x: Activity) {
                visible++
                main.removeCallbacks(idleCheck)
                // 화면을 열 때만 확인 (여는 속도에 영향 없게 10초 뒤)
                main.removeCallbacks(autoCheck)
                main.postDelayed(autoCheck, 10_000)
            }

            override fun onActivityStopped(x: Activity) {
                visible = (visible - 1).coerceAtLeast(0)
                if (visible == 0) later(3_000)
            }

            override fun onActivityCreated(x: Activity, b: Bundle?) {}
            override fun onActivityResumed(x: Activity) {}
            override fun onActivityPaused(x: Activity) {}
            override fun onActivitySaveInstanceState(x: Activity, b: Bundle) {}
            override fun onActivityDestroyed(x: Activity) {}
        })
    }

    private val autoCheck = Runnable { io.execute { check(force = false) } }

    private fun log(m: String) = android.util.Log.i(TAG, m)

    private fun current(): Long = try {
        app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode
    } catch (_: Exception) {
        Long.MAX_VALUE
    }

    fun versionName(): String = try {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    } catch (_: Exception) {
        ""
    }

    /** 자동 업데이트 (기본 켬) */
    var auto: Boolean
        get() = sp.getBoolean("auto", true)
        set(v) {
            sp.edit().putBoolean("auto", v).apply()
        }

    /** '이 앱에서 설치 허용'이 켜져 있는지 */
    fun allowed(): Boolean = try { app.packageManager.canRequestPackageInstalls() } catch (_: Exception) { false }

    private fun apk() = File(File(app.cacheDir, "update"), "next.apk")

    /** 받아서 확인까지 마친 새 판 */
    fun ready(): Info? {
        val code = sp.getLong("r_code", 0)
        if (code <= current()) return null
        val f = apk()
        if (!f.exists() || f.length() != sp.getLong("r_size", -1)) return null
        val notes = sp.getString("r_notes", "").orEmpty().split('\n').filter { it.isNotEmpty() }
        return Info(code, sp.getString("r_ver", "").orEmpty(), f.length(), sp.getString("r_sha", "").orEmpty(), emptyList(), notes)
    }

    /** 새 판이 있다는 것만 알고 아직 안 받은 것 (모바일 데이터라서) */
    fun waiting(): String? = sp.getString("w_ver", null)?.takeIf { sp.getLong("w_code", 0) > current() }

    /** 설정 화면 한 줄 */
    fun status(): String {
        val r = ready()
        return when {
            installing -> "새 판으로 바꾸는 중…"
            r != null -> "새 판 ${r.ver} 받아 둠 · 쉴 때 바꿔요"
            waiting() != null -> "새 판 ${waiting()} 있음 · 와이파이에서 받아요"
            !auto -> "자동 업데이트 꺼짐 · 지금 ${versionName()}"
            !allowed() -> "'설치 허용'을 한 번 켜 주세요"
            else -> "최신 판 ${versionName()}" + checkedText()
        }
    }

    private fun checkedText(): String {
        val at = sp.getLong("checked", 0)
        if (at <= 0) return ""
        val m = (System.currentTimeMillis() - at) / 60_000
        return " · " + when {
            m < 1 -> "방금 확인"
            m < 60 -> "${m}분 전 확인"
            m < 24 * 60 -> "${m / 60}시간 전 확인"
            else -> "${m / (24 * 60)}일 전 확인"
        }
    }

    /** 이미 바뀐 판·지난 기록 정리 */
    private fun cleanup() {
        val cur = current()
        val e = sp.edit()
        val r = sp.getLong("r_code", 0)
        if (r in 1..cur) {
            // 이 앱이 스스로 바꾼 판이면 기억 (다음에 열 때 '새 판으로 바꿨어요')
            if (r == cur) e.putLong("done", r).putString("done_notes", sp.getString("r_notes", "").orEmpty())
            apk().delete()
            e.remove("r_code").remove("r_ver").remove("r_size").remove("r_sha").remove("r_notes").remove("need_confirm")
        }
        if (sp.getLong("w_code", 0) in 1..cur) e.remove("w_code").remove("w_ver")
        e.apply()
        File(File(app.cacheDir, "update"), "next.part").delete()
    }

    /**
     * 새 판 확인·받기 (바탕 스레드) — force면 6시간이 안 지났거나 모바일 데이터여도 받음
     * @return 화면에 알릴 말 (자동 확인이면 빈 말)
     */
    @Synchronized
    fun check(force: Boolean): String {
        if (!force) {
            if (!auto) return ""
            // 6시간에 한 번 — 다만 모바일 데이터라 미뤄 둔 새 판은 와이파이가 되면 바로 받음
            val recent = System.currentTimeMillis() - sp.getLong("checked", 0) < EVERY
            if (recent && !(waiting() != null && Net.unmetered())) return ""
        }
        cleanup()
        val url = testManifest ?: MANIFEST
        val body = text(url)
        if (body == null) {
            log("목록 못 받음 $url")
            return "버전 목록을 받지 못했어요"
        }
        sp.edit().putLong("checked", System.currentTimeMillis()).apply()
        val info = try { parse(body) } catch (e: Exception) {
            log("목록 풀이 실패 $e")
            null
        }
        if (info == null) {
            log("새 판 없음 (지금 ${versionName()})")
            return "최신 판이에요 (${versionName()})"
        }
        if (ready()?.code == info.code) {
            later(0)
            return "새 판 ${info.ver}을 받아 뒀어요"
        }
        if (!force && !Net.unmetered()) {
            sp.edit().putLong("w_code", info.code).putString("w_ver", info.ver).apply()
            log("새 판 ${info.ver} — 와이파이에서 받음")
            return ""
        }
        log("새 판 ${info.ver} 받는 중 (${info.size / 1024}KB)")
        if (!download(info)) return "새 판을 받지 못했어요"
        log("새 판 ${info.ver} 받음·확인 끝")
        later(0)
        return "새 판 ${info.ver}을 받았어요" + if (visible > 0) " · 앱을 내리고 쉴 때 바꿔요" else ""
    }

    private fun okUrl(u: String) = u.startsWith("https://") || (testManifest != null && u.startsWith("http://127.0.0.1:"))

    private fun parse(body: String): Info? {
        val o = JSONObject(body).optJSONObject("apps")?.optJSONObject(app.packageName) ?: return null
        val code = o.optLong("code")
        if (code <= current() || code == sp.getLong("bad", 0)) return null
        val sha = o.optString("sha256").lowercase()
        val size = o.optLong("size")
        if (!Regex("[0-9a-f]{64}").matches(sha) || size <= 0 || size > (200L shl 20)) return null
        val urls = ArrayList<String>()
        o.optString("url").takeIf { it.isNotEmpty() && okUrl(it) }?.let { urls += it }
        o.optString("drive").takeIf { Regex("[A-Za-z0-9_-]{20,100}").matches(it) }?.let { id ->
            urls += "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
            urls += "https://drive.google.com/uc?export=download&id=$id&confirm=t"
        }
        if (urls.isEmpty()) return null
        val notes = o.optJSONArray("notes")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
        return Info(code, o.optString("ver"), size, sha, urls, notes)
    }

    private fun conn(u: String, timeout: Int): HttpURLConnection =
        (URL(u).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeout
            readTimeout = timeout + 30_000
            useCaches = false
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", Net.UA)
        }

    /** 버전 목록 (작은 글, 기억해 둔 것 말고 늘 새로) */
    private fun text(u: String): String? {
        if (!okUrl(u)) return null
        return try {
            val c = conn(u, 15_000)
            try {
                if (c.responseCode !in 200..299) null
                else c.inputStream.use { s -> String(s.readBytes().let { if (it.size > 256 * 1024) return null else it }, Charsets.UTF_8) }
            } finally {
                c.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    /** 새 판 받기 → 크기·sha256·패키지 이름·판 번호가 맞을 때만 남김 */
    private fun download(info: Info): Boolean {
        val dir = File(app.cacheDir, "update").apply { mkdirs() }
        val part = File(dir, "next.part")
        for (u in info.urls) {
            try {
                val c = conn(u, 20_000)
                try {
                    if (c.responseCode !in 200..299) {
                        log("받기 ${c.responseCode} ${u.substringBefore('?')}")
                        continue
                    }
                    val md = MessageDigest.getInstance("SHA-256")
                    var total = 0L
                    c.inputStream.use { inp ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = inp.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > info.size) break
                                md.update(buf, 0, n)
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    val sha = md.digest().joinToString("") { "%02x".format(it) }
                    if (total != info.size || sha != info.sha) {
                        log("확인 실패 ${u.substringBefore('?')}: $total/${info.size}B")
                        part.delete()
                        continue
                    }
                    val pi = app.packageManager.getPackageArchiveInfo(part.path, 0)
                    if (pi == null || pi.packageName != app.packageName || pi.longVersionCode != info.code) {
                        log("다른 앱·판이라 버림: ${pi?.packageName} ${pi?.longVersionCode}")
                        part.delete()
                        continue
                    }
                    val f = apk()
                    f.delete()
                    if (!part.renameTo(f)) {
                        part.delete()
                        return false
                    }
                    sp.edit()
                        .putLong("r_code", info.code).putString("r_ver", info.ver).putLong("r_size", info.size)
                        .putString("r_sha", info.sha).putString("r_notes", info.notes.joinToString("\n"))
                        .remove("w_code").remove("w_ver").remove("need_confirm").remove("fail_at")
                        .apply()
                    return true
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                log("받기 실패 ${u.substringBefore('?')}: $e")
            }
        }
        part.delete()
        return false
    }

    // ── 쉴 때 바꾸기 ──
    private val idleCheck = Runnable { idleNow() }

    private fun later(ms: Long) {
        main.removeCallbacks(idleCheck)
        main.postDelayed(idleCheck, ms)
    }

    /** 재생이 멈추면 (Hub) — 화면이 없으면 쉬는 시간이 지난 뒤 다시 봄 */
    fun onPaused() {
        if (visible == 0) later(idleMs + 1_000)
    }

    /** 화면 스레드: 지금 쉬는 중이면 설치 */
    private fun idleNow() {
        if (visible > 0 || installing || ready() == null || !auto) return
        // 폰이 확인 창을 요구한 판은 앱을 열 때 '바꾸기'로만
        if (sp.getBoolean("need_confirm", false)) return
        if (CarState.connected) return
        if (System.currentTimeMillis() - sp.getLong("fail_at", 0) < EVERY) return
        val p = Hub.peek()
        if (busyNow()) return
        if (p != null && p.currentMediaItem != null) {
            val rest = Hub.activeAt + idleMs - System.currentTimeMillis()
            if (Hub.activeAt > 0 && rest > 0) {
                later(rest + 1_000)
                return
            }
        }
        io.execute { install(user = false) }
    }

    /**
     * 재생 중인지 (메인 스레드) — 전화·알림 소리로 잠깐 멈춘 것(재생 대기)도 재생 중으로 봄
     * 업데이트가 깔리면 앱이 꺼져 노래가 끊기므로
     */
    private fun busyNow(): Boolean {
        val p = Hub.peek() ?: return false
        if (p.currentMediaItem == null) return false
        return p.isPlaying || (p.playWhenReady && (p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_READY))
    }

    /** 설치를 맡기기 바로 전에 한 번 더: 그새 화면을 열었거나 다시 틀었으면 그만둠 (바탕 스레드에서 부름) */
    private fun stillIdle(): Boolean {
        var ok = false
        val l = java.util.concurrent.CountDownLatch(1)
        main.post {
            try { ok = visible == 0 && !busyNow() && !CarState.connected } finally { l.countDown() }
        }
        return l.await(2, java.util.concurrent.TimeUnit.SECONDS) && ok
    }

    /** 지금 바꾸기 (설정에서 누름 — 앱이 잠깐 꺼짐) */
    fun installNow(a: Activity) {
        if (!allowed()) {
            openAllow(a)
            return
        }
        confirm?.let { c ->
            confirm = null
            try {
                a.startActivity(c.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {
            }
        }
        io.execute { install(user = true) }
    }

    private fun install(user: Boolean) {
        val r = ready() ?: return
        if (installing) return
        if (!allowed()) {
            log("설치 허용이 꺼져 있어 못 바꿈")
            return
        }
        installing = true
        main.postDelayed({ installing = false }, 120_000)
        sp.edit().putBoolean("manual", user).apply()
        try {
            val pi = app.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(app.packageName)
                setSize(r.size)
                // 스스로 업데이트: 확인 창 없이 (안드로이드 12+, 안 되면 STATUS_PENDING_USER_ACTION)
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (!user && !stillIdle()) {
                installing = false
                return
            }
            val id = pi.createSession(params)
            var aborted = false
            pi.openSession(id).use { s ->
                s.openWrite("base.apk", 0, r.size).use { out ->
                    apk().inputStream().use { it.copyTo(out, 64 * 1024) }
                    s.fsync(out)
                }
                if (!user && !stillIdle()) {
                    aborted = true
                } else {
                    val i = Intent(app, UpdateReceiver::class.java).setAction(ACTION_STATUS)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    s.commit(PendingIntent.getBroadcast(app, 7, i, flags).intentSender)
                }
            }
            if (aborted) {
                try { pi.abandonSession(id) } catch (_: Exception) {}
                installing = false
                log("설치 직전에 다시 재생·화면 → 다음에 쉴 때")
                return
            }
            log("설치 맡김 ${r.ver} (${if (user) "직접" else "쉴 때"})")
            PlayLog.add("업데이트 설치 맡김 ${r.ver} (${if (user) "직접" else "쉴 때"}) — 곧 앱이 바뀌며 꺼짐")
        } catch (e: Exception) {
            installing = false
            sp.edit().putLong("fail_at", System.currentTimeMillis()).apply()
            log("설치 맡기기 실패 $e")
        }
    }

    /** 설치 결과 (UpdateReceiver) — 성공하면 보통 앱이 바뀌며 꺼져서 여기 안 옴 */
    fun onStatus(i: Intent) {
        val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        log("설치 결과 $st ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}")
        installing = false
        when (st) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val c = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else i.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm = c
                sp.edit().putBoolean("need_confirm", true).apply()
                // 지금 화면이 보이면 바로 확인 창, 아니면 다음에 열 때 '바꾸기'
                main.post {
                    val cc = confirm
                    if (visible > 0 && cc != null) {
                        confirm = null
                        try { app.startActivity(cc.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> cleanup()
            PackageInstaller.STATUS_FAILURE_ABORTED -> sp.edit().putLong("fail_at", System.currentTimeMillis()).apply()
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INVALID -> {
                // 이 판은 이 폰에 못 깖 — 다음 판까지 다시 받지 않음
                sp.edit().putLong("bad", sp.getLong("r_code", 0)).putLong("fail_at", System.currentTimeMillis()).apply()
                apk().delete()
            }
            else -> sp.edit().putLong("fail_at", System.currentTimeMillis()).apply()
        }
    }

    /** 새 판으로 바뀐 직후 (MY_PACKAGE_REPLACED) — 직접 바꾼 경우만 알림으로 '눌러서 열기' */
    fun onReplaced(c: Context) {
        val manual = sp.getBoolean("manual", false)
        sp.edit().remove("manual").apply()
        val cur = current()
        if (!manual || (sp.getLong("r_code", 0) != cur && sp.getLong("done", 0) != cur)) return
        try {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel("update", "업데이트", NotificationManager.IMPORTANCE_LOW))
            val open = c.packageManager.getLaunchIntentForPackage(c.packageName) ?: return
            val pi = PendingIntent.getActivity(c, 8, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(
                7,
                android.app.Notification.Builder(c, "update")
                    .setSmallIcon(R.drawable.ic_launcher_mono)
                    .setContentTitle("${Brand.name} 새 판으로 바꿨어요")
                    .setContentText("${versionName()} · 눌러서 열기")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build(),
            )
        } catch (_: Exception) {
        }
    }

    // ── 화면 알림 ──
    /** 화면이 보일 때 (onStart) — 바뀐 판 알림·설치 허용 안내·확인 필요 */
    fun attach(a: Activity, show: (String, String, String?, (() -> Unit)?) -> Unit) {
        ui = show
        main.removeCallbacks(prompt)
        promptFor = a
        main.postDelayed(prompt, 2_500)
    }

    fun detach() {
        ui = null
        promptFor = null
        main.removeCallbacks(prompt)
    }

    private var promptFor: Activity? = null

    private val prompt = Runnable {
        val show = ui ?: return@Runnable
        val a = promptFor ?: return@Runnable
        val now = System.currentTimeMillis()
        // 1) 스스로 새 판으로 바뀐 뒤 처음
        val cur = versionName()
        val seen = sp.getString("seen", "").orEmpty()
        if (seen != cur) {
            val code = current()
            val mine = sp.getLong("r_code", 0) == code || sp.getLong("done", 0) == code
            val notes = (if (sp.getLong("done", 0) == code) sp.getString("done_notes", "") else sp.getString("r_notes", "")).orEmpty().split('\n').filter { it.isNotEmpty() }
            sp.edit().putString("seen", cur).remove("done").remove("done_notes").apply()
            if (seen.isNotEmpty() && mine) {
                io.execute { cleanup() }
                show("새 판으로 바꿨어요 · $cur" + (if (notes.isNotEmpty()) "\n" + notes.take(2).joinToString(" · ") else ""), "✨", null, null)
                return@Runnable
            }
        }
        // 2) 폰이 확인 창을 요구함
        val r = ready()
        if (r != null && sp.getBoolean("need_confirm", false)) {
            show("새 판 ${r.ver}이 준비됐어요", "🔄", "바꾸기") { installNow(a) }
            return@Runnable
        }
        // 3) 설치 허용: 처음 한 번, 그 뒤엔 새 판이 있을 때 하루 한 번
        if (auto && !allowed()) {
            val asked = sp.getLong("asked", 0)
            if (asked == 0L || ((r != null || waiting() != null) && now - asked > 24 * 3_600_000L)) {
                sp.edit().putLong("asked", now).apply()
                show("자동 업데이트: '이 앱에서 설치 허용'을 한 번만 켜 주세요", "🔄", "켜기") { openAllow(a) }
            }
        }
    }

    fun openAllow(a: Activity) {
        try {
            a.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
        } catch (_: Exception) {
        }
    }

    /** 설정 화면의 '업데이트' (세 앱 공통) */
    fun menu(a: Activity, toast: (String) -> Unit) {
        Sheet.open(a, "🔄 업데이트 · ${Brand.name} ${versionName()}") { c, d ->
            Sheet.row(a, c, "🔄", "자동 업데이트", if (auto) "켬" else "끔") {
                d.dismiss()
                auto = !auto
                toast(if (auto) "새 판이 나오면 알아서 바꿔요" else "자동 업데이트를 껐어요")
            }
            if (!allowed()) {
                Sheet.row(a, c, "🔓", "설치 허용 켜기", "한 번만") {
                    d.dismiss()
                    openAllow(a)
                }
            }
            val r = ready()
            if (r != null) {
                Sheet.row(a, c, "⬆️", "지금 바꾸기 (앱이 잠깐 꺼져요)", r.ver) {
                    d.dismiss()
                    installNow(a)
                }
            } else {
                Sheet.row(a, c, "🔍", "지금 확인하기", checkedText().removePrefix(" · ").ifEmpty { "확인 전" }) {
                    d.dismiss()
                    toast("새 판을 확인하는 중…")
                    io.execute {
                        val m = check(force = true)
                        main.post { if (m.isNotEmpty()) toast(m) }
                    }
                }
            }
            c.addView(
                Ui.tv(a, status() + "\n앱을 열 때 6시간에 한 번 확인해요 · 새 판은 와이파이에서 받아 두었다가 앱을 내리고 재생을 멈춘 뒤 바꿔요", 12f, Ui.fg3).apply {
                    setPadding(Ui.dp(a, 20), Ui.dp(a, 10), Ui.dp(a, 20), Ui.dp(a, 4))
                    setLineSpacing(0f, 1.25f)
                },
            )
        }
    }

    /** 시험용 (UpdateTest) — 버전 목록 주소를 바꿔 바로 확인·받기, 쉬는 시간을 짧게 */
    fun test(manifest: String?, idle: Long) {
        if (manifest != null && !(manifest.startsWith("https://") || manifest.startsWith("http://127.0.0.1:"))) return
        testManifest = manifest
        idleMs = idle.coerceIn(0, IDLE)
        io.execute {
            log("시험 확인: " + check(force = true))
            main.post { if (visible == 0) later(500) }
        }
    }
}

/** 설치 결과·새 판으로 바뀜 (밖에서 못 보냄) */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            AppUpdate.ACTION_STATUS -> AppUpdate.onStatus(i)
            Intent.ACTION_MY_PACKAGE_REPLACED -> AppUpdate.onReplaced(c)
        }
    }
}

/** 시험용: 셸(에뮬레이터 시험)만 보낼 수 있음 — 버전 목록 주소를 바꿔 자동 업데이트를 바로 해 봄 */
class UpdateTest : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != "com.featherx.tube.TEST_UPDATE") return
        AppUpdate.test(i.getStringExtra("manifest"), i.getLongExtra("idle", 3_000L))
    }
}
