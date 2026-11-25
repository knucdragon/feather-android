package com.featherx.browser

import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** 새 버전 정보 (update.json — GitHub에서 빌드할 때마다 자동 갱신) */
class UpdateInfo(val code: Long, val name: String, val url: String, val size: Long, val sha256: String?, val notes: String)

/**
 * 앱 안 업데이트 (우리아이 앨범과 같은 방식, 플레이 스토어 대신)
 * - 와이파이에서 6시간마다 새 버전을 확인해 미리 받아 둠 (따로 떨어진 프로세스)
 * - 앱을 열면 '새 버전이 있어요' 창 → [업데이트하기]를 누르면 앱이 직접 설치
 *   (안드로이드 12 이상은 깃털이 직접 깐 뒤부터 확인 창 없이, 휴대폰이 확인을 요구하면 '업데이트' 한 번 더)
 * - 처음 브라우저·파일 앱으로 깔았거나 앱이 직접 설치하다 막히면 휴대폰 기본 설치 화면으로 (우리아이 앨범과 같은 대안)
 * - 삼성 '자동 차단기'처럼 휴대폰이 막으면 무엇을 끄면 되는지 알려 줌
 * 설치 파일·버전 정보는 추측할 수 없는 열쇠가 붙은 주소에만 있음 (주소는 이 앱 안에만)
 */
object Updater {
    private const val BUCKET = "feather-updates-b6447"
    /** 버전 정보 주소의 고정 열쇠 — CI(tools/publish_update.py)와 같은 값 */
    private const val INFO_TOKEN = "09d1a0af-4de9-4079-ae8f-2f2fb455cf30"
    const val INFO_URL = "https://firebasestorage.googleapis.com/v0/b/$BUCKET/o/feather%2Fupdate.json?alt=media&token=$INFO_TOKEN"
    private val ALLOWED_PREFIX = "https://firebasestorage.googleapis.com/v0/b/$BUCKET/o/feather%2F"

    private const val ACTION_STATUS = "com.featherx.browser.UPDATE_STATUS"
    const val JOB = 44
    const val ID_UPDATED = 2001
    const val ID_CONFIRM = 2002
    private const val CHANNEL = "update"

    /** 설치 단계 오류 (창에 표시) */
    @Volatile var installError: String? = null
    /** 창에 오류 알리기 — system: 다음엔 휴대폰 설치 화면으로 */
    @Volatile var onError: ((String, Boolean) -> Unit)? = null

    /** 확인·받기 전용 스레드 (검색어 추천·아이콘 받기를 막지 않게) */
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "feather-update").apply { priority = Thread.NORM_PRIORITY - 1 } }

    fun currentCode(ctx: Context): Long = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode } catch (_: Exception) { 0L }
    fun currentName(ctx: Context): String = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (_: Exception) { "" }

    /** 새 버전이 있으면 그 정보 (없거나 못 받으면 null) — 다른 스레드에서 */
    fun check(ctx: Context): UpdateInfo? {
        val c = try { URL(INFO_URL).openConnection() as HttpURLConnection } catch (_: Exception) { return null }
        return try {
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.useCaches = false
            c.setRequestProperty("Cache-Control", "no-cache")
            if (c.responseCode != 200) return null
            parse(c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }, currentCode(ctx))
        } catch (_: Exception) {
            null
        } finally {
            c.disconnect()
        }
    }

    /** update.json 읽기 — 지금보다 새 버전이고 주소가 우리 저장소일 때만 */
    fun parse(json: String, current: Long): UpdateInfo? {
        val o = try { JSONObject(json) } catch (_: Exception) { return null }
        val code = o.optLong("versionCode", 0)
        val url = o.optString("url")
        if (code <= current || !url.startsWith(ALLOWED_PREFIX)) return null
        return UpdateInfo(code, o.optString("versionName"), url, o.optLong("size", 0), o.optString("sha256").ifEmpty { null }, o.optString("notes"))
    }

    // ── 예약 ──

    /** 6시간마다 와이파이에서 확인·미리 받기 */
    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(JOB) != null) return
        js.schedule(
            JobInfo.Builder(JOB, ComponentName(ctx, UpdateJob::class.java))
                .setPeriodic(6L * 3600 * 1000)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPersisted(false)
                .build(),
        )
    }

    // ── 받기 ──

    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates").apply { mkdirs() }
    private fun fileFor(ctx: Context, u: UpdateInfo) = File(dir(ctx), "${u.code}.apk")

    /** 다 받아 둔(검증 끝난) 파일 */
    fun ready(ctx: Context, u: UpdateInfo): File? = fileFor(ctx, u).takeIf { it.isFile && verify(it, u) }

    /** 받기 (이미 받아 둔 게 있으면 그대로) — progress: 0~100 (다른 스레드에서 부름) */
    fun download(ctx: Context, u: UpdateInfo, progress: (Int) -> Unit = {}): File {
        ready(ctx, u)?.let { return it }
        val target = fileFor(ctx, u)
        dir(ctx).listFiles()?.filter { it != target }?.forEach { it.delete() }
        val part = File(dir(ctx), "${u.code}.part")
        val c = URL(u.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            if (c.responseCode != 200) error("새 버전을 받지 못함 (${c.responseCode})")
            val total = if (c.contentLengthLong > 0) c.contentLengthLong else u.size
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                        if (pct != shown) { shown = pct; progress(pct) }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        part.renameTo(target)
        if (!verify(target, u)) {
            target.delete()
            error("받은 파일이 손상됨 — 다시 눌러 주세요")
        }
        return target
    }

    private fun verify(f: File, u: UpdateInfo): Boolean {
        if (u.size > 0 && f.length() != u.size) return false
        val want = u.sha256?.lowercase() ?: return true
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) } == want
    }

    // ── 설치 ──

    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** 설치: 조건이 맞으면 확인 창 없이 바로, 아니면 휴대폰이 '업데이트할까요?'를 물음 (다른 스레드에서) */
    @Synchronized fun install(ctx: Context, f: File) {
        installError = null
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(f.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("base.apk", 0, f.length()).use { out ->
                f.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val i = Intent(ctx, UpdateStatus::class.java).setAction(ACTION_STATUS)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(PendingIntent.getBroadcast(ctx, id, i, flags).intentSender)
        }
    }

    /** 지금 깔린 깃털을 깃털이 직접 설치했는지 (그래야 확인 창 없이 바로 바뀜 — 처음 브라우저·파일 앱으로 깔았으면 아님) */
    fun installedByMe(ctx: Context): Boolean = try {
        val src = if (Build.VERSION.SDK_INT >= 30) ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
        else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
        src == ctx.packageName
    } catch (_: Exception) {
        false
    }

    /**
     * 휴대폰 기본 설치 화면으로 업데이트 (브라우저에서 받아 설치할 때와 같은 화면 → [업데이트])
     * 한 번 이렇게 깔면 설치한 앱이 깃털로 바뀌어, 다음부터는 확인 없이 바로 바뀔 수 있음
     */
    fun installWithSystem(a: MainActivity, f: File) {
        installError = null
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(UpdateFiles.uri(a, f), UpdateFiles.MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
        // 결과를 받으려면 새 작업(NEW_TASK)으로 띄우지 않음
        a.startActivityForResult(i, MainActivity.REQ_INSTALL)
    }

    /** 휴대폰 설치 화면에서 돌아옴 — 여기까지 왔으면 설치가 끝나지 않은 것 (끝나면 앱이 새로 뜸) */
    fun onSystemResult(a: MainActivity, code: Int) {
        val text = when (code) {
            android.app.Activity.RESULT_FIRST_USER -> "휴대폰이 설치를 막음"
            else -> "설치를 끝내지 않음 — 다시 누르면 설치 화면이 다시 뜸"
        } + blockHint()
        installError = text
        onError?.invoke(text, true) ?: a.toast(text)
    }

    /** 삼성 휴대폰: '자동 차단기'가 켜져 있으면 공식 스토어 밖 앱은 업데이트도 막힘 */
    val samsung get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    fun blockHint() = if (samsung) "\n\n삼성 휴대폰은 '자동 차단기'가 켜져 있으면 막힘. [보안 설정] › 자동 차단기를 잠시 끄고 다시 누름 (업데이트 뒤 다시 켜도 됨)" else ""

    fun openSecurity(ctx: Context) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun channel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)
            ?.createNotificationChannel(NotificationChannel(CHANNEL, "업데이트", NotificationManager.IMPORTANCE_DEFAULT).apply { setShowBadge(false) })
    }

    fun canNotify(ctx: Context) =
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun notify(ctx: Context, id: Int, title: String, text: String, intent: PendingIntent) {
        if (!canNotify(ctx)) return
        channel(ctx)
        val n = Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_launcher_mono).setContentTitle(title).setContentText(text)
            .setAutoCancel(true).setContentIntent(intent).build()
        ctx.getSystemService(NotificationManager::class.java)?.notify(id, n)
    }

    fun openAppIntent(ctx: Context, req: Int): PendingIntent =
        PendingIntent.getActivity(ctx, req, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

    // ── 화면 ──

    private var shownFor = 0L
    private var lastCheck = 0L
    private var dialog: AlertDialog? = null
    /** '이 출처 허용'을 켜러 간 사이 (돌아오면 이어서 설치) */
    private var waitingPermission: UpdateInfo? = null

    /** 앱을 열 때 확인 (30분에 한 번) — 새 버전이면 '새 버전이 있어요' 창 */
    fun checkOnStart(a: MainActivity) {
        val now = System.currentTimeMillis()
        waitingPermission?.let { u ->
            waitingPermission = null
            if (canInstall(a)) { showDialog(a, u, start = true); return }
        }
        if (now - lastCheck < 30 * 60_000L) return
        lastCheck = now
        pool.execute {
            val u = check(a) ?: return@execute
            a.ui.post { if (u.code != shownFor && !a.isFinishing) showDialog(a, u) }
        }
    }

    /** 설정 › 업데이트 확인 */
    fun checkNow(a: MainActivity) {
        pool.execute {
            val u = check(a)
            a.ui.post {
                if (u == null) a.toast("지금이 최신 버전임 (${currentName(a)})")
                else showDialog(a, u)
            }
        }
    }

    fun showDialog(a: MainActivity, u: UpdateInfo, start: Boolean = false) {
        if (dialog?.isShowing == true) return
        shownFor = u.code
        val pad = a.dp(22)
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, a.dp(6), pad, 0)
        val title = TextView(a)
        title.text = "깃털 ${u.name}"
        title.textSize = 15f
        title.typeface = a.fontSemi
        title.setTextColor(a.getColor(R.color.text))
        box.addView(title)
        if (u.notes.isNotBlank()) {
            val notes = TextView(a)
            notes.text = u.notes
            notes.textSize = 14f
            notes.typeface = a.fontRegular
            notes.setTextColor(a.getColor(R.color.text2))
            notes.setPadding(0, a.dp(4), 0, 0)
            box.addView(notes)
        }
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 100
        bar.visibility = android.view.View.GONE
        box.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, a.dp(18)).apply { topMargin = a.dp(12) })
        val msg = TextView(a)
        msg.textSize = 13f
        msg.typeface = a.fontRegular
        msg.setTextColor(a.getColor(R.color.text3))
        msg.gravity = Gravity.START
        msg.setPadding(0, a.dp(8), 0, 0)
        val size = if (u.size > 0) " (%.1fMB)".format(u.size / 1_048_576.0) else ""
        // 깃털이 직접 깐 적이 없으면(처음 브라우저·파일 앱으로 설치) 휴대폰 설치 화면을 거침
        var useSystem = !installedByMe(a)
        msg.text = if (useSystem) "[업데이트하기] → 휴대폰 설치 화면에서 [업데이트]를 누름$size. 앱이 잠깐 닫혔다가 새 버전으로 바뀌고, 열린 탭은 그대로 남음"
        else "[업데이트하기]를 누르면 앱이 잠깐 닫혔다가 새 버전으로 바뀜$size. 열린 탭은 그대로 남음"
        box.addView(msg)

        val d = AlertDialog.Builder(a).setTitle("🎁 새 버전이 있어요").setView(box)
            .setPositiveButton("업데이트하기", null)
            .setNegativeButton("나중에", null)
            .setNeutralButton("보안 설정", null)
            .create()
        d.setOnShowListener {
            val ok = d.getButton(AlertDialog.BUTTON_POSITIVE)
            val later = d.getButton(AlertDialog.BUTTON_NEGATIVE)
            val sec = d.getButton(AlertDialog.BUTTON_NEUTRAL)
            sec.visibility = android.view.View.GONE
            sec.setOnClickListener { openSecurity(a) }
            var step = 0 // 설치를 누를 때마다 하나씩 — 늦게 온 '멈춤 확인'이 새 시도를 건드리지 않게
            fun fail(text: String, system: Boolean) = a.ui.post {
                step++
                bar.visibility = android.view.View.GONE
                msg.setTextColor(a.getColor(R.color.danger))
                msg.text = text
                if (system) useSystem = true
                ok.isEnabled = true
                ok.text = if (useSystem) "📦 휴대폰 설치 화면으로" else "다시 하기"
                later.isEnabled = true
                if (system && samsung) sec.visibility = android.view.View.VISIBLE
                d.setCancelable(true)
            }
            onError = { e, system -> fail(e, system) }
            fun run() {
                if (!canInstall(a)) {
                    waitingPermission = u
                    msg.text = "처음 한 번만: '이 출처 허용'을 켜고 돌아오면 이어서 설치함"
                    openInstallPermission(a)
                    d.dismiss()
                    return
                }
                val my = ++step
                val system = useSystem
                ok.isEnabled = false
                later.isEnabled = false
                d.setCancelable(false)
                bar.visibility = android.view.View.VISIBLE
                bar.progress = 0
                msg.setTextColor(a.getColor(R.color.text3))
                msg.text = "받는 중 0%"
                a.saveSessionNow() // 설치하면 앱이 닫히므로 탭을 먼저 저장
                pool.execute {
                    try {
                        val f = download(a.applicationContext, u) { p -> a.ui.post { bar.progress = p; msg.text = "받는 중 $p%" } }
                        if (system) {
                            a.ui.post {
                                bar.progress = 100
                                msg.text = "휴대폰 설치 화면에서 [업데이트]를 누름 (Play 프로텍트 확인 창이 뜨면 안내대로 검사한 뒤 설치)"
                                ok.text = "설치하는 중…"
                                try { installWithSystem(a, f) } catch (e: Exception) { fail("휴대폰 설치 화면을 열지 못함" + blockHint(), true) }
                            }
                        } else {
                            a.ui.post { bar.progress = 100; msg.text = "설치하는 중… 앱이 잠깐 닫혔다가 새 버전으로 바뀜"; ok.text = "설치하는 중…" }
                            install(a.applicationContext, f)
                            // 휴대폰이 아무 답도 없이 멈추면(일부 기종·보안 앱) 설치 화면으로 이어서
                            a.ui.postDelayed({
                                if (step == my && dialog === d && d.isShowing) fail("업데이트가 멈춘 것 같음 — 아래 [휴대폰 설치 화면으로]를 누름" + blockHint(), true)
                            }, 30_000)
                        }
                    } catch (e: Exception) {
                        fail(e.message ?: "업데이트하지 못함", false)
                    }
                }
            }
            ok.setOnClickListener { run() }
            if (start) run()
        }
        d.setOnDismissListener { if (dialog === d) { dialog = null; onError = null } }
        dialog = d
        d.show()
    }
}

/** 새 버전 확인·미리 받기 (와이파이, 따로 떨어진 프로세스) — 설치는 사용자가 [업데이트하기]를 눌렀을 때 */
class UpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            val ok = try {
                Updater.check(applicationContext)?.let { Updater.download(applicationContext, it) }
                true
            } catch (_: Throwable) {
                false
            }
            jobFinished(params, !ok)
        }.apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}

/** 설치 결과: 확인이 필요하면 확인 창(앱을 보는 중) 또는 알림 */
class UpdateStatus : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (val st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent = (
                    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    ) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ok = try { ctx.startActivity(confirm); true } catch (_: Exception) { false }
                if (!ok) {
                    val pi = PendingIntent.getActivity(ctx, Updater.ID_CONFIRM, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    Updater.notify(ctx, Updater.ID_CONFIRM, "깃털 새 버전이 준비됨", "눌러서 업데이트 마무리하기", pi)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            // 어떤 실패든 휴대폰 설치 화면으로 이어서 할 수 있게 (앱이 직접 설치하다 막히는 기종이 있음)
            PackageInstaller.STATUS_FAILURE_ABORTED -> report("업데이트가 중간에 멈춤 — 아래 [휴대폰 설치 화면으로]를 누름")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> report("휴대폰 보안 기능이 설치를 막음" + Updater.blockHint())
            else -> {
                val m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.take(120)
                report("업데이트하지 못함 — 아래 [휴대폰 설치 화면으로]를 누름 (코드 $st${m?.let { ": $it" } ?: ""})" + Updater.blockHint())
            }
        }
    }

    private fun report(text: String) {
        Updater.installError = text
        Updater.onError?.invoke(text, true)
    }
}

/** 업데이트가 끝나면 '눌러서 열기' 알림 (설치하는 동안 앱이 닫히므로) */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        ctx.getSystemService(NotificationManager::class.java)?.cancel(Updater.ID_CONFIRM)
        File(ctx.cacheDir, "updates").deleteRecursively()
        Updater.notify(ctx, Updater.ID_UPDATED, "깃털 ${Updater.currentName(ctx)}로 업데이트함", "눌러서 열기", Updater.openAppIntent(ctx, Updater.ID_UPDATED))
    }
}
