package com.featherx.browser

import android.app.AlertDialog
import android.webkit.WebView
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient

/** 페이지가 응답하지 않을 때 — 기다리기 또는 렌더러를 끝내고 다시 불러오기 (앱이 통째로 멈추지 않게) */
class Hang(private val a: MainActivity, private val t: Tab) : WebViewRenderProcessClient() {
    override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) {
        if (t !== a.active || t.view !== view || t.hangDialog?.isShowing == true || a.isFinishing) return
        t.hangDialog = AlertDialog.Builder(a).setTitle("페이지가 응답하지 않음")
            .setMessage("${Urls.display(t.url)} 페이지가 멈춘 듯함 — 조금 더 기다리거나, 페이지를 끝내고 다시 불러올 수 있음")
            .setPositiveButton("기다리기", null)
            .setNegativeButton("다시 불러오기") { _, _ -> if (renderer?.terminate() != true) view.reload() }
            .setOnDismissListener { t.hangDialog = null }
            .show()
    }

    override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) {
        t.hangDialog?.dismiss()
    }
}
