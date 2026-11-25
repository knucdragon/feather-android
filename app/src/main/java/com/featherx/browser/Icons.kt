package com.featherx.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** 첫 화면 바로 가기 아이콘 — 바로 가기에 있는 사이트만, 큰 아이콘(apple-touch-icon)을 우선 */
object Icons {
    private const val SIZE = 96

    private fun tileHost(a: MainActivity, pageUrl: String): String? {
        val h = Urls.hostOf(pageUrl)?.removePrefix("www.") ?: return null
        if (!InternalPages.safeHost(h)) return null
        return if (a.ntp.tiles.any { Urls.hostOf(it.url)?.removePrefix("www.") == h }) h else null
    }

    private fun file(a: MainActivity, host: String) = File(File(a.filesDir, "icons").apply { mkdirs() }, "$host.png")

    /** 웹뷰가 준 작은 아이콘 — 저장된 게 없을 때만 */
    fun maybeSave(a: MainActivity, pageUrl: String, icon: Bitmap) {
        val host = tileHost(a, pageUrl) ?: return
        val f = file(a, host)
        if (f.exists() || icon.width < 16) return
        val copy = icon.copy(Bitmap.Config.ARGB_8888, false) ?: return
        a.io.execute {
            write(f, copy)
            a.ui.post { PageHost.broadcastNtp(a) }
        }
    }

    /** 큰 아이콘 주소를 받으면 내려받아 바꿈 (최대 512KB) */
    fun maybeFetch(a: MainActivity, pageUrl: String, iconUrl: String) {
        val host = tileHost(a, pageUrl) ?: return
        if (!iconUrl.startsWith("https://")) return
        val f = file(a, host)
        a.net.execute {
            try {
                if (f.exists()) {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.path, o)
                    if (o.outWidth >= 64) return@execute
                }
                val c = URL(iconUrl).openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 5000
                c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", a.defaultUa)
                val bytes = c.inputStream.use { inp ->
                    val buf = java.io.ByteArrayOutputStream()
                    val b = ByteArray(8192)
                    while (true) {
                        val n = inp.read(b)
                        if (n < 0) break
                        buf.write(b, 0, n)
                        if (buf.size() > 512 * 1024) return@execute
                    }
                    buf.toByteArray()
                }
                c.disconnect()
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@execute
                val scaled = if (bmp.width > SIZE) Bitmap.createScaledBitmap(bmp, SIZE, SIZE * bmp.height / maxOf(1, bmp.width), true) else bmp
                write(f, scaled)
                a.ui.post { PageHost.broadcastNtp(a) }
            } catch (_: Exception) {
            }
        }
    }

    private fun write(f: File, b: Bitmap) {
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        tmp.renameTo(f)
    }
}
