package com.featherx.browser

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil

/** 내려받기 — 안드로이드 다운로드 관리자에 맡김 (알림·이어받기는 시스템이) */
object Downloads {
    fun start(a: MainActivity, url: String, ua: String?, contentDisposition: String?, mime: String?) {
        if (!Urls.isHttp(url)) {
            a.toast("이 파일은 아직 내려받을 수 없음 (blob·data 주소)")
            return
        }
        val name = fileName(url, contentDisposition, mime)
        try {
            val r = DownloadManager.Request(Uri.parse(url))
            CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }
            if (!ua.isNullOrEmpty()) r.addRequestHeader("User-Agent", ua)
            a.active?.url?.takeIf { Urls.isHttp(it) }?.let { r.addRequestHeader("Referer", it) }
            if (!mime.isNullOrEmpty()) r.setMimeType(mime)
            r.setTitle(name)
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            (a.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(r)
            a.toast("내려받는 중: $name")
        } catch (e: Exception) {
            a.toast("내려받지 못함")
        }
    }

    /** 한글 파일 이름(filename*=UTF-8'') 먼저, 없으면 안드로이드 추측 */
    fun fileName(url: String, cd: String?, mime: String?): String {
        var name: String? = null
        if (cd != null) {
            Regex("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;]+)").find(cd)?.let { name = Urls.decode(it.groupValues[1].trim().replace("+", "%2B")) }
            if (name == null) Regex("filename\\s*=\\s*\"?([^\";]+)\"?").find(cd)?.let { name = it.groupValues[1].trim() }
        }
        if (name.isNullOrBlank()) name = URLUtil.guessFileName(url, cd, mime)
        return clean(name ?: "download")
    }

    fun clean(n: String): String {
        val c = n.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().trimStart('.')
        return c.take(150).ifEmpty { "download" }
    }
}
