package com.featherx.tube

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.io.File
import java.io.FileNotFoundException
import java.io.PrintWriter
import java.io.StringWriter
import java.security.MessageDigest

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val w = StringWriter()
                e.printStackTrace(PrintWriter(w))
                File(filesDir, "crash.txt").writeText("${System.currentTimeMillis()} ${t.name}\n$w")
                PlayLog.add("앱 오류로 꺼짐 ${t.name} · ${e.javaClass.simpleName}: ${e.message?.take(80)}")
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(t, e)
        }
        PlayLog.init(this)
        Prefs.init(this)
        Sync.init(this)
        Ui.init(this)
        Yt.init(this)
        Net.init(this)
        if (BuildConfig.MUSIC) Mq.init(this)
        // 썸네일·채널 그림·RSS를 폰에 잠깐 기억 (다시 열 때 바로 뜨고 데이터를 아낌) — 시작을 늦추지 않게 바탕에서
        Thread {
            try {
                android.net.http.HttpResponseCache.install(File(cacheDir, "http"), 40L shl 20)
            } catch (_: Throwable) {
            }
        }.apply { priority = Thread.MIN_PRIORITY }.start()
        // 유튜브에 한국어·한국으로 물음 (제목·'3일 전' 같은 글이 한국어로)
        NewPipe.init(NpDownloader, Localization("ko", "KR"), ContentCountry("KR"))
        CarState.start(this)
        AppUpdate.init(this)
    }

    fun crashLog(): String? = File(filesDir, "crash.txt").takeIf { it.exists() }?.readText()
    fun clearCrash() {
        File(filesDir, "crash.txt").delete()
    }
}

/**
 * 오토 목록 썸네일: 오토는 인터넷 주소 그림을 못 열어서 앱이 받아 파일로 건넴
 * 유튜브 그림 서버 주소만 받음 (다른 주소는 거절)
 */
class ArtProvider : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String = if (uri.getQueryParameter("u")?.startsWith(Radio.ART) == true) "image/png" else "image/jpeg"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val src = uri.getQueryParameter("u") ?: throw FileNotFoundException()
        if (src.startsWith(Radio.ART)) return radioArt(src)
        // 큰 그림이 없으면(예: hq720이 없는 옛 영상) 대신 받을 그림
        val alt = uri.getQueryParameter("f")
        check(src)
        if (alt != null && !alt.startsWith(Radio.ART)) check(alt)
        val dir = File(context!!.cacheDir, "art").apply { mkdirs() }
        val f = File(dir, sha1(src) + ".jpg")
        if (!f.exists() || f.length() == 0L) {
            val bytes = Net.bytes(src, 2 shl 20)
                ?: alt?.takeIf { it.startsWith(Radio.ART) }?.let { return radioArt(it) }
                ?: alt?.let { Net.bytes(it, 2 shl 20) } ?: throw FileNotFoundException(src)
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(f)
            trim(dir)
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun check(src: String) {
        val host = Uri.parse(src).host ?: throw FileNotFoundException()
        if (!src.startsWith("https://") || ALLOWED.none { host == it || host.endsWith(".$it") }) throw FileNotFoundException(host)
    }

    /** 깃털뮤직 라디오 방송 그림 — 앱이 그려 파일로 (버전마다 새로) */
    private fun radioArt(src: String): ParcelFileDescriptor {
        val c = context ?: throw FileNotFoundException()
        val dir = File(c.cacheDir, "art").apply { mkdirs() }
        val f = File(dir, "radio-${BuildConfig.VERSION_CODE}-" + src.removePrefix(Radio.ART).filter { it.isLetterOrDigit() || it == '-' } + ".png")
        if (!f.exists() || f.length() == 0L) {
            // 오토 재생 화면에 크게 나와도 흐리지 않게
            val b = Radio.art(c, src, 640) ?: throw FileNotFoundException(src)
            val tmp = File(dir, f.name + ".tmp")
            tmp.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            b.recycle()
            tmp.renameTo(f)
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun trim(dir: File) {
        val fs = dir.listFiles() ?: return
        if (fs.size < 400) return
        fs.sortedBy { it.lastModified() }.take(fs.size - 300).forEach { it.delete() }
    }

    companion object {
        /** 깃털 튜브·카튜브가 따로 가짐 (같은 주소면 둘을 같이 못 깖) */
        val AUTH = BuildConfig.APPLICATION_ID + ".art"
        private val ALLOWED = listOf(
            "ytimg.com", "ggpht.com", "googleusercontent.com", "melon.co.kr", "genie.co.kr", "music-flo.com", "bugsm.co.kr", "mzstatic.com",
            // 라디오 프로그램 그림 (방송사 공식 편성 정보)
            "kbs.co.kr", "imbc.com", "sbs.co.kr", "cbs.co.kr", "ebs.co.kr", "febc.net",
        )

        fun uri(url: String, fallback: String? = null): Uri = Uri.Builder().scheme("content").authority(AUTH).path("a").appendQueryParameter("u", url)
            .apply { if (fallback != null) appendQueryParameter("f", fallback) }.build()

        private fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
