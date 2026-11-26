package com.featherx.browser

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil

/** 내려받기 — 안드로이드 다운로드 관리자에 맡김 (알림·이어받기는 시스템이) */
object Downloads {
    fun start(a: MainActivity, url: String, ua: String?, contentDisposition: String?, mime: String?, sure: Boolean = false) {
        if (!Urls.isHttp(url)) {
            a.toast("이 파일은 아직 내려받을 수 없음 (blob·data 주소)")
            return
        }
        val name = fileName(url, contentDisposition, mime)
        // 앱 설치 파일은 받기 전에 한 번 더 — 택배·부고·청첩장·기관 사칭 문자로 악성 앱을 깔게 하는 스미싱 대응
        if (!sure && isApk(name, mime)) {
            apkWarning(a, url, name) { start(a, url, ua, contentDisposition, mime, sure = true) }
            return
        }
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

    /** 안드로이드 앱 설치 파일 (APK·묶음 APK) */
    fun isApk(name: String, mime: String?): Boolean {
        val n = name.lowercase()
        return mime.equals(UpdateFiles.MIME, true) || n.endsWith(".apk") || n.endsWith(".apks") || n.endsWith(".xapk") || n.endsWith(".apkm")
    }

    private fun apkWarning(a: MainActivity, url: String, name: String, go: () -> Unit) {
        val host = Urls.hostOf(url)?.let { Urls.unicodeHost(it) } ?: ""
        val msg = "$name\n출처: $host\n\n" +
            "• 공공기관·은행·택배사·병원·카드사는 문자나 웹페이지로 앱 설치를 요구하지 않음\n" +
            "• 모르는 곳에서 받은 앱은 문자·연락처·사진을 빼가거나 휴대폰을 원격으로 조종할 수 있음\n" +
            "• 의심되면 받지 말고 118(한국인터넷진흥원)에 물어봄"
        android.app.AlertDialog.Builder(a)
            .setTitle("⚠️ 앱 설치 파일(APK)")
            .setMessage(msg)
            .setNegativeButton("받지 않음", null)
            .setPositiveButton("믿는 곳이라 받기") { _, _ -> go() }
            .show()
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
