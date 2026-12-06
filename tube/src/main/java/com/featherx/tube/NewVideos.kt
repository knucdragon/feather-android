package com.featherx.tube

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * 구독 채널 새 영상
 * - 새 영상 = 채널을 구독한 뒤에 올라왔고, [모두 봤어요] 뒤에 올라왔고, 아직 안 본 영상
 * - 3시간마다(인터넷 될 때) 구독 채널을 둘러보고 새 영상이 있으면 알림 (설정에서 끄기)
 */
object NewVideos {
    private const val CH = "new_videos"
    private const val NOTI_ID = 7001
    const val JOB_ID = 7002

    /** 목록에서 새 영상만 */
    fun of(feed: List<Vid>): List<Vid> {
        if (feed.isEmpty()) return emptyList()
        val seen = Prefs.history().map { it.id }.toHashSet()
        val cleared = Prefs.newClearedAt
        val subs = Prefs.subs()
        return feed.filter { v ->
            v.at > 0 && v.at > cleared && v.id !in seen && v.at > Prefs.sinceOf(v.channelUrl, subs)
        }
    }

    /** 지금 알고 있는 새 영상 수 (탭 숫자) */
    fun count(): Int = Yt.feedCached()?.let { of(it).size } ?: 0

    fun markAllSeen() {
        Prefs.newClearedAt = System.currentTimeMillis()
    }

    // ── 알림 ──
    fun canNotify(c: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun notifyNew(c: Context, feed: List<Vid>) {
        if (!Prefs.newAlert || !canNotify(c)) return
        val already = Prefs.notified
        val fresh = of(feed).filter { it.id !in already }
        if (fresh.isEmpty()) return
        Prefs.notified = (already + fresh.map { it.id }).toList().takeLast(400).toSet()
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CH, "구독 채널 새 영상", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            c, 3,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("open", "subs_new"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val all = of(feed)
        val b = Notification.Builder(c, CH)
            .setSmallIcon(R.drawable.ic_subs)
            .setColor(Ui.RED)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setNumber(all.size)
        if (fresh.size == 1) {
            val v = fresh[0]
            b.setContentTitle("${v.channel.ifEmpty { "구독 채널" }} 새 영상").setContentText(v.title)
                .setStyle(Notification.BigTextStyle().bigText(v.title))
        } else {
            val style = Notification.InboxStyle()
            fresh.take(6).forEach { style.addLine("${it.channel} · ${it.title}") }
            if (fresh.size > 6) style.setSummaryText("외 ${fresh.size - 6}개")
            b.setContentTitle("구독 채널 새 영상 ${fresh.size}개").setContentText(fresh.joinToString(", ") { it.channel }.take(80)).setStyle(style)
        }
        try {
            nm.notify(NOTI_ID, b.build())
        } catch (_: SecurityException) {
        }
    }

    fun clearNotification(c: Context) {
        c.getSystemService(NotificationManager::class.java)?.cancel(NOTI_ID)
    }

    /** 주기 확인 켜기·끄기 (구독이 있고 알림을 켰을 때만) */
    fun schedule(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        // 알림은 깃털 튜브만 (카튜브까지 보내면 두 번 옴)
        if (Brand.car || !Prefs.newAlert || Prefs.subs().isEmpty()) {
            js.cancel(JOB_ID)
            return
        }
        if (js.getPendingJob(JOB_ID) != null) return
        try {
            js.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(c, FeedJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(3 * 60 * 60 * 1000L)
                    .setPersisted(true)
                    .build(),
            )
        } catch (_: Exception) {
        }
    }
}

/** 3시간마다 구독 채널 새 영상 확인 */
class FeedJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (!Prefs.newAlert || Prefs.subs().isEmpty()) return false
        Yt.io.execute {
            try {
                NewVideos.notifyNew(this, Yt.feed(Prefs.subs(), fresh = true))
            } catch (_: Throwable) {
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}
