package com.featherx.tube

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** 앱 이름·짝 앱 (깃털 튜브 = 폰 앱, 카튜브 = 오토 화면 앱, 깃털뮤직 = 소리만 듣는 음악 앱 — 짝 앱 없음) */
object Brand {
    val car: Boolean get() = BuildConfig.CAR
    val music: Boolean get() = BuildConfig.MUSIC
    val name: String get() = if (music) "깃털뮤직" else if (car) "카튜브" else "깃털 튜브"
    val peerName: String get() = if (car) "깃털 튜브" else "카튜브"
    val peerPkg: String get() = if (car) "com.featherx.tube" else "com.featherx.tube.car"
}

/**
 * 깃털 튜브 ↔ 카튜브 맞추기
 * - 구독·기록·설정: 바꾼 쪽이 짝 앱에 바로 보내고, 화면을 열 때 짝 앱 것이 더 새것이면 받아 옴
 * - 보던 영상: 화면을 연 앱이 짝 앱에서 재생 중인 영상을 그 자리부터 이어 받음
 * 짝 앱이 없으면 아무것도 안 함
 */
object Sync {
    private val io = Executors.newSingleThreadScheduledExecutor()
    private var pending: ScheduledFuture<*>? = null
    private lateinit var app: Context

    fun init(c: Context) {
        app = c.applicationContext
    }

    private fun <T> peer(c: Context, f: (android.content.ContentProviderClient) -> T?): T? {
        // 깃털뮤직은 따로 씀 (깃털 튜브에 음악 기록·설정을 보내지 않음)
        if (BuildConfig.MUSIC) return null
        val client = try {
            c.contentResolver.acquireUnstableContentProviderClient("${Brand.peerPkg}.sync")
        } catch (_: Throwable) {
            null
        } ?: return null
        return try {
            f(client)
        } catch (_: Throwable) {
            null
        } finally {
            try { client.close() } catch (_: Throwable) {}
        }
    }

    fun peerInstalled(c: Context): Boolean = if (BuildConfig.MUSIC) false else try {
        c.packageManager.getPackageInfo(Brand.peerPkg, 0)
        true
    } catch (_: Exception) {
        false
    }

    /** 이쪽 구독·기록·설정이 바뀜 → 잠깐 모았다가 짝 앱에 보냄 */
    fun changed() {
        if (BuildConfig.MUSIC || !::app.isInitialized) return
        pending?.cancel(false)
        pending = io.schedule({ push(app) }, 800, TimeUnit.MILLISECONDS)
    }

    private fun push(c: Context) {
        val b = Prefs.snapshot()
        peer(c) { it.call("put", null, b) }
    }

    /** 짝 앱 것이 더 새것이면 받아 옴 (화면 열 때, 바탕 스레드에서) @return 받아 왔으면 true */
    fun pull(c: Context): Boolean {
        val b = peer(c) { it.call("get", null, null) } ?: return false
        return Prefs.applyRemote(b.getLong("at"), b.getString("data") ?: return false)
    }

    /** 짝 앱에서 지금 보는 영상 (바탕 스레드에서) */
    fun peerNow(c: Context): Now? {
        val b = peer(c) { it.call("now", null, null) } ?: return null
        val id = b.getString("id") ?: return null
        val v = Vid.of(org.json.JSONObject(b.getString("vid") ?: "{}")) ?: Vid(id, "")
        return Now(v, b.getLong("pos"), b.getBoolean("playing"), b.getBoolean("screen"), b.getLong("ago"))
    }

    fun peerPause(c: Context) {
        peer(c) { it.call("pause", null, null) }
    }

    /**
     * @param screen 짝 앱 화면이 지금 보이는지
     * @param ago 마지막으로 재생·멈춤이 바뀐 뒤 지난 시간 (ms)
     */
    class Now(val vid: Vid, val pos: Long, val playing: Boolean, val screen: Boolean, val ago: Long)
}

/** 짝 앱(같은 키로 서명)만 부를 수 있는 창구 — 셸(adb)은 읽기만 (시험용) */
class SyncProvider : ContentProvider() {
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val uid = Binder.getCallingUid()
        val sameKey = uid == Process.myUid() || ctx.packageManager.checkSignatures(Process.myUid(), uid) == PackageManager.SIGNATURE_MATCH
        val shell = uid == 2000 // 셸(adb)
        if (!sameKey && !(shell && (method == "get" || method == "now"))) throw SecurityException("not allowed")
        Prefs.init(ctx)
        return when (method) {
            "get" -> Prefs.snapshot()
            "put" -> Bundle().apply {
                putBoolean("ok", extras != null && Prefs.applyRemote(extras.getLong("at"), extras.getString("data") ?: ""))
            }
            "now" -> onMain { Hub.nowBundle() }
            "pause" -> {
                main.post { Hub.peek()?.pause() }
                Bundle()
            }
            else -> null
        }
    }

    /** 플레이어는 메인 스레드에서만 만짐 → 잠깐 기다려 받음 */
    private fun onMain(f: () -> Bundle?): Bundle? {
        if (Looper.myLooper() == Looper.getMainLooper()) return f()
        var r: Bundle? = null
        val l = CountDownLatch(1)
        main.post {
            try { r = f() } finally { l.countDown() }
        }
        l.await(1500, TimeUnit.MILLISECONDS)
        return r
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
