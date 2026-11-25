package com.featherx.browser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import java.lang.ref.WeakReference

/** 뒤에서 재생 — 앱을 내려도 영상·소리가 이어지도록 알림을 띄워 둠 (설정에서 켰을 때만) */
class MediaService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            activity?.get()?.let { a -> a.ui.post { pauseAll(a) } }
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(NotificationChannel(CHANNEL, "뒤에서 재생", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, MediaService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle("깃털 — 뒤에서 재생 중")
            .setContentText(intent?.getStringExtra("title")?.take(80) ?: "")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "멈춤", stop).build())
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(1, n)
        } catch (_: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "media"
        private const val STOP = "com.featherx.browser.MEDIA_STOP"
        private var activity: WeakReference<MainActivity>? = null
        private var running = false

        fun start(a: MainActivity, title: String) {
            activity = WeakReference(a)
            try {
                a.startForegroundService(Intent(a, MediaService::class.java).putExtra("title", title))
                running = true
            } catch (_: Exception) {
            }
        }

        fun stop(ctx: Context) {
            if (!running) return
            running = false
            try {
                ctx.stopService(Intent(ctx, MediaService::class.java))
            } catch (_: Exception) {
            }
        }

        private fun pauseAll(a: MainActivity) {
            a.tabs.forEach { t ->
                t.view?.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.pause();})", null)
                t.mediaPlaying = false
            }
        }
    }
}
