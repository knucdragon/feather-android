package com.featherx.browser

import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.net.Uri

/** 메뉴의 작은 기능들 — 번역 · 다운로드 · 글자 크기 · 홈 화면에 추가 · 읽기 목록 · Tor */
object Features {
    private const val TOR = "org.torproject.torbrowser"

    /** 구글 번역으로 이 페이지 보기 (한국어로) */
    fun translate(a: MainActivity, t: Tab) {
        if (!Urls.isHttp(t.url)) return
        a.go(t, "https://translate.google.com/translate?sl=auto&tl=ko&u=" + Urls.encode(t.url))
    }

    fun downloads(a: MainActivity) {
        try {
            a.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            a.toast("다운로드 목록을 열 앱이 없음 — 파일 앱의 '다운로드' 폴더에 있음")
        }
    }

    /** 이 사이트 글자 크기 (사이트마다 기억) */
    fun zoomDialog(a: MainActivity, t: Tab) {
        val host = Urls.hostOf(t.url) ?: return
        val steps = intArrayOf(85, 100, 115, 130, 150)
        val names = arrayOf("작게 85%", "보통 100%", "크게 115%", "아주 크게 130%", "가장 크게 150%")
        val cur = steps.indexOfFirst { it == a.prefs.zoomFor(host) }
        AlertDialog.Builder(a).setTitle("${host.removePrefix("www.")} 글자 크기")
            .setSingleChoiceItems(names, cur) { d, i ->
                a.prefs.setZoom(host, steps[i])
                t.view?.settings?.textZoom = steps[i]
                d.dismiss()
            }.setNegativeButton("닫기", null).show()
    }

    /** 홈 화면에 바로 가기 (누르면 깃털에서 그 페이지) */
    fun addToHome(a: MainActivity, t: Tab) {
        val sm = a.getSystemService(ShortcutManager::class.java)
        if (sm == null || !sm.isRequestPinShortcutSupported) {
            a.toast("이 홈 화면은 바로 가기 추가를 지원하지 않음")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(t.url), a, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_SHORTCUT, true)
        val title = Ntp.shortTitle(t.title.ifEmpty { Urls.defaultTitle(t.url) }).ifEmpty { "깃털" }
        val icon = t.icon?.let { Icon.createWithBitmap(square(it)) } ?: Icon.createWithBitmap(letterIcon(a, title, Urls.hostOf(t.url) ?: ""))
        val info = ShortcutInfo.Builder(a, "page-" + t.url.hashCode())
            .setShortLabel(title.take(24))
            .setLongLabel(t.title.ifEmpty { title }.take(48))
            .setIcon(icon)
            .setIntent(intent)
            .build()
        try {
            sm.requestPinShortcut(info, null)
        } catch (_: Exception) {
            a.toast("바로 가기를 만들지 못함")
        }
    }

    private fun square(b: Bitmap): Bitmap {
        val s = 192
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(0xFFFFFFFF.toInt())
        val inner = (s * 0.62f).toInt()
        val src = Bitmap.createScaledBitmap(b, inner, inner, true)
        c.drawBitmap(src, ((s - inner) / 2).toFloat(), ((s - inner) / 2).toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun letterIcon(a: MainActivity, title: String, host: String): Bitmap {
        val s = 192
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val color = try { android.graphics.Color.parseColor(Ntp.letterColor(host)) } catch (_: Exception) { a.getColor(R.color.accent) }
        c.drawColor(color)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFFFFFFF.toInt()
        p.textSize = s * 0.46f
        p.textAlign = Paint.Align.CENTER
        a.fontSemi?.let { p.typeface = it }
        val letter = Ntp.letter(title, "https://$host")
        c.drawText(letter, s / 2f, s / 2f - (p.descent() + p.ascent()) / 2, p)
        return out
    }

    /** 읽기 목록(나중에 읽기)에 추가 */
    fun addReading(a: MainActivity, t: Tab) {
        if (!Urls.isHttp(t.url)) return
        if (a.reading.find(t.url) != null) return a.toast("이미 읽기 목록에 있음")
        a.reading.add(t.title.ifEmpty { Urls.defaultTitle(t.url) }, t.url)
        a.saveReading()
        a.toast("읽기 목록에 추가함")
    }

    fun torInstalled(a: MainActivity) = try {
        a.packageManager.getPackageInfo(TOR, 0)
        true
    } catch (_: Exception) {
        false
    }

    /** Tor 브라우저로 이 주소 열기 (깃털에 Tor를 넣지 않고 설치된 앱에 넘김) */
    fun openTor(a: MainActivity, url: String) {
        try {
            a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(TOR))
        } catch (_: Exception) {
            a.toast("Tor 브라우저를 열지 못함")
        }
    }
}
