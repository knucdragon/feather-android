package com.featherx.browser

import android.app.AlertDialog
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.WebView

/** 링크·그림을 길게 누르면 나오는 메뉴 */
object LinkMenu {
    fun show(a: MainActivity, v: WebView): Boolean {
        val hit = v.hitTestResult
        val extra = hit.extra ?: return false
        return when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> { linkMenu(a, extra, null); true }
            WebView.HitTestResult.IMAGE_TYPE -> { imageMenu(a, extra); true }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                // 그림 링크: 링크 주소는 따로 물어봐야 받을 수 있음
                val h = Handler(Looper.getMainLooper()) { msg ->
                    val href = msg.data?.getString("url")
                    if (!href.isNullOrEmpty()) linkMenu(a, href, extra) else imageMenu(a, extra)
                    true
                }
                v.requestFocusNodeHref(Message.obtain(h))
                true
            }
            else -> false
        }
    }

    private fun linkMenu(a: MainActivity, url: String, image: String?) {
        if (!Urls.isHttp(url)) return
        val items = mutableListOf("새 탭에서 열기", "뒤에서 열기", "비밀 탭에서 열기", "링크 복사", "깨끗한 링크 복사", "링크 공유", "읽기 목록에 추가")
        if (image != null) items += "그림 저장"
        AlertDialog.Builder(a).setTitle(url.removePrefix("https://").take(120))
            .setItems(items.toTypedArray()) { _, i ->
                when (items[i]) {
                    "새 탭에서 열기" -> a.openTab(if (a.prefs.linkClean) LinkClean.clean(url) else url, parent = a.active)
                    "뒤에서 열기" -> a.openTab(if (a.prefs.linkClean) LinkClean.clean(url) else url, background = true, parent = a.active)
                    "비밀 탭에서 열기" -> a.openSecretTab(url)
                    "링크 복사" -> a.copy(url)
                    "깨끗한 링크 복사" -> a.copy(LinkClean.clean(url))
                    "읽기 목록에 추가" -> {
                        if (a.reading.find(url) == null) { a.reading.add(Urls.defaultTitle(url), url); a.saveReading() }
                        a.toast("읽기 목록에 추가함")
                    }
                    "링크 공유" -> a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, if (a.prefs.linkClean) LinkClean.clean(url) else url), "공유"))
                    "그림 저장" -> image?.let { Downloads.start(a, it, a.defaultUa, null, null) }
                }
            }.show()
    }

    private fun imageMenu(a: MainActivity, src: String) {
        if (!Urls.isHttp(src)) return
        val items = arrayOf("그림 저장", "새 탭에서 그림 보기", "그림 주소 복사")
        AlertDialog.Builder(a).setItems(items) { _, i ->
            when (i) {
                0 -> Downloads.start(a, src, a.defaultUa, null, null)
                1 -> a.openTab(src, parent = a.active)
                2 -> a.copy(src)
            }
        }.show()
    }
}
