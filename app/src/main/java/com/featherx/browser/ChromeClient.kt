package com.featherx.browser

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

/** 탭 하나의 창 관련 처리 — 제목·진행률, 새 창, 전체 화면 동영상, 파일 올리기, 위치·카메라 권한, 바로 가기 아이콘 */
class ChromeClient(private val a: MainActivity, private val t: Tab) : WebChromeClient() {

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        t.progress = newProgress
        if (newProgress >= 100) t.loading = false
        a.updateProgress(t)
    }

    override fun onReceivedTitle(view: WebView, title: String?) {
        val ttl = title?.takeIf { it.isNotBlank() && !it.startsWith("https://feather.internal") } ?: return
        t.title = ttl
        val url = t.url
        if (HistoryDb.recordable(url)) a.io.execute { try { a.history.setTitle(url, ttl) } catch (_: Exception) {} }
    }

    /** 바로 가기 아이콘 — 첫 화면에 있는 사이트만 저장 */
    override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
        if (icon != null) {
            t.icon = if (icon.width > 96) android.graphics.Bitmap.createScaledBitmap(icon, 96, 96 * icon.height / maxOf(1, icon.width), true) else icon
            Icons.maybeSave(a, t.url, icon)
        }
    }

    override fun onReceivedTouchIconUrl(view: WebView, url: String?, precomposed: Boolean) {
        if (url != null) Icons.maybeFetch(a, t.url, url)
    }

    /** 새 창(target=_blank·window.open) → 새 탭. 사용자가 누르지 않은 팝업은 막음 */
    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
        if (!isUserGesture) {
            a.toast("팝업을 막음")
            return false
        }
        val nt = a.newTab("")
        nt.parentId = t.id
        // 로그인 팝업은 여는 탭과 같은 프로필이어야 함 — 비밀 탭의 팝업이 일반 쿠키로 열리거나 웹 엔진이 거부하지 않게
        nt.secret = t.secret
        nt.openerId = t.id
        nt.title = "새 탭"
        val i = a.tabs.indexOf(t)
        a.tabs.add(if (i < 0) a.tabs.size else i + 1, nt)
        val nv = a.makeView(nt)
        nt.view = nv
        val transport = resultMsg.obj as WebView.WebViewTransport
        transport.webView = nv
        resultMsg.sendToTarget()
        a.activate(nt)
        return true
    }

    override fun onCloseWindow(window: WebView) {
        a.tabOf(window)?.let { a.closeTab(it) }
    }

    // ── 전체 화면 동영상 ────────────────────────────
    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        if (a.customView != null) {
            callback.onCustomViewHidden()
            return
        }
        a.customView = view
        a.customCallback = callback
        a.enterFullscreen(view)
    }

    override fun onHideCustomView() {
        hideCustom(a)
    }

    // ── 파일 올리기 ─────────────────────────────────
    override fun onShowFileChooser(webView: WebView, filePathCallback: ValueCallback<Array<Uri>>, fileChooserParams: FileChooserParams): Boolean {
        a.fileCallback?.onReceiveValue(null)
        a.fileCallback = filePathCallback
        return try {
            val i = fileChooserParams.createIntent()
            if (fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, true)
            @Suppress("DEPRECATION")
            a.startActivityForResult(i, MainActivity.REQ_FILE)
            true
        } catch (_: Exception) {
            a.fileCallback = null
            false
        }
    }

    // ── 권한 (위치·카메라·마이크) — 사이트가 요청할 때마다 물어봄 ──
    override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
        val host = Uri.parse(origin).host ?: origin
        val b = AlertDialog.Builder(a).setTitle(host).setMessage("이 사이트가 내 위치를 쓰려고 함")
            .setPositiveButton("허용") { _, _ ->
                need(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) { ok -> callback.invoke(origin, ok, false) }
            }
            .setNegativeButton("거부") { _, _ -> callback.invoke(origin, false, false) }
            .setOnCancelListener { callback.invoke(origin, false, false) }
        if (a.showSafe(b) == null) callback.invoke(origin, false, false)
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        val res = request.resources.filter { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
        if (res.isEmpty()) {
            request.deny()
            return
        }
        val what = res.joinToString("·") { if (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE) "카메라" else "마이크" }
        val perms = res.map { if (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE) Manifest.permission.CAMERA else Manifest.permission.RECORD_AUDIO }.toTypedArray()
        val b = AlertDialog.Builder(a).setTitle(request.origin.host ?: "").setMessage("이 사이트가 ${what}를 쓰려고 함")
            .setPositiveButton("허용") { _, _ -> need(perms) { ok -> if (ok) request.grant(res.toTypedArray()) else request.deny() } }
            .setNegativeButton("거부") { _, _ -> request.deny() }
            .setOnCancelListener { request.deny() }
        if (a.showSafe(b) == null) request.deny()
    }

    private fun need(perms: Array<String>, done: (Boolean) -> Unit) {
        if (perms.all { a.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) return done(true)
        a.permissionDone = done
        a.requestPermissions(perms, MainActivity.REQ_PERM)
    }

    companion object {
        fun hideCustom(a: MainActivity) {
            val v = a.customView ?: return
            a.exitFullscreen(v)
            a.customView = null
            a.customCallback?.onCustomViewHidden()
            a.customCallback = null
        }
    }
}
