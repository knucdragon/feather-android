package com.featherx.browser

import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** 비밀 탭·앱 잠금 — 앱을 떠났다가 돌아오면 지문·얼굴·화면 잠금으로 풀어야 보임 */
object Secret {
    private var coverView: View? = null
    private var appCover: View? = null
    private var asking = false

    /** 폰에 화면 잠금(지문·PIN 등)이 설정돼 있는지 */
    fun canLock(a: MainActivity) = a.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** 앱 전체를 가리고 본인 확인 (화면 잠금이 없는 폰이면 풂) */
    fun lockApp(a: MainActivity) {
        if (!canLock(a)) { a.appLocked = false; return }
        if (appCover?.context !== a) appCover = null
        if (appCover == null) {
            val f = FrameLayout(a)
            f.setBackgroundColor(a.getColor(R.color.page))
            f.isClickable = true
            val col = LinearLayout(a)
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER_HORIZONTAL
            val t = TextView(a)
            t.text = "🔒  깃털이 잠겨 있음"
            t.textSize = 18f
            t.typeface = a.fontSemi
            t.setTextColor(a.getColor(R.color.text))
            col.addView(t)
            val b = TextView(a)
            b.text = "잠금 풀기"
            b.textSize = 15f
            b.typeface = a.fontSemi
            b.setTextColor(0xFFFFFFFF.toInt())
            b.background = a.getDrawable(R.drawable.pill_bg)
            b.gravity = Gravity.CENTER
            b.setPadding(a.dp(24), 0, a.dp(24), 0)
            b.setOnClickListener { askApp(a) }
            col.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, a.dp(42)).apply { topMargin = a.dp(18) })
            f.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            (a.window.decorView as ViewGroup).addView(f, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            appCover = f
        }
        askApp(a)
    }

    private fun askApp(a: MainActivity) = ask(a, "깃털 잠금 풀기", "깃털을 쓰려면 본인 확인이 필요함") {
        a.appLocked = false
        appCover?.let { (it.parent as? ViewGroup)?.removeView(it) }
        appCover = null
    }

    /** 지문·얼굴·화면 잠금으로 본인 확인 — 확인 창을 못 띄우면 그냥 풂 */
    private fun ask(a: MainActivity, title: String, sub: String, ok: () -> Unit) {
        if (asking) return
        asking = true
        val b = BiometricPrompt.Builder(a).setTitle(title).setSubtitle(sub)
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        try {
            b.build().authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    asking = false
                    ok()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    asking = false
                }
            })
        } catch (_: Exception) {
            asking = false
            ok()
        }
    }

    /** 지금 보이는 비밀 탭을 가림 */
    fun cover(a: MainActivity) {
        if (coverView?.context !== a) coverView = null
        if (coverView != null) return
        val f = FrameLayout(a)
        f.setBackgroundColor(a.getColor(R.color.secret_bar))
        f.isClickable = true
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        val t = TextView(a)
        t.text = "🔒  비밀 탭이 잠겨 있음"
        t.textSize = 18f
        t.typeface = a.fontSemi
        t.setTextColor(a.getColor(R.color.secret_text))
        col.addView(t)
        val b = TextView(a)
        b.text = "잠금 풀기"
        b.textSize = 15f
        b.typeface = a.fontSemi
        b.setTextColor(0xFFFFFFFF.toInt())
        b.background = a.getDrawable(R.drawable.pill_bg)
        b.gravity = Gravity.CENTER
        b.setPadding(a.dp(24), 0, a.dp(24), 0)
        b.setOnClickListener { unlock(a) {} }
        col.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, a.dp(42)).apply { topMargin = a.dp(18) })
        val n = TextView(a)
        n.text = "일반 탭 보기"
        n.textSize = 14f
        n.setTextColor(a.getColor(R.color.secret_text))
        n.setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
        n.setOnClickListener {
            val normal = a.tabs.lastOrNull { !it.secret }
            remove(a)
            if (normal != null) a.activate(normal) else a.openTab(Urls.NEWTAB, secret = false)
        }
        col.addView(n)
        f.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        a.content.addView(f, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        coverView = f
        a.bar.view.bringToFront()
        unlock(a) {}
    }

    private fun remove(a: MainActivity) {
        coverView?.let { a.content.removeView(it) }
        coverView = null
    }

    /** 잠금 풀기 — 화면 잠금이 없는 폰이면 그냥 풂 */
    fun unlock(a: MainActivity, then: () -> Unit) {
        if (!a.locked) { remove(a); then(); return }
        val km = a.getSystemService(KeyguardManager::class.java)
        if (km == null || !km.isDeviceSecure) {
            a.locked = false
            remove(a)
            then()
            return
        }
        ask(a, "비밀 탭 잠금 풀기", "깃털 비밀 탭을 보려면 본인 확인이 필요함") {
            a.locked = false
            remove(a)
            then()
        }
    }
}
