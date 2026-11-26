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
import android.os.Build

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

/**
 * 비밀번호 자동 입력 — 깃털은 비밀번호를 따로 저장하지 않음
 * 웹 페이지의 로그인 칸은 안드로이드 자동 입력에 열려 있어 휴대폰의 자동 입력 서비스(구글·삼성 패스 등)가 채움
 * 지문 확인은 그 서비스 설정을 따름 — 여기서는 상태를 보여 주고 휴대폰 설정으로 안내만 함
 */
object Autofill {
    private val KNOWN = mapOf(
        "com.google.android.gms" to "Google",
        "com.samsung.android.samsungpass" to "삼성 패스",
        "com.samsung.android.samsungpassautofill" to "삼성 패스",
        "com.x8bit.bitwarden" to "Bitwarden",
        "com.agilebits.onepassword" to "1Password",
        "com.lastpass.lpandroid" to "LastPass",
        "proton.android.pass" to "Proton Pass",
        "com.dashlane" to "Dashlane",
        "com.kunzisoft.keepass.free" to "KeePassDX",
        "com.kunzisoft.keepass.libre" to "KeePassDX",
    )

    /** 설정 화면에 보낼 상태: 지원 여부·켜짐·서비스 이름 */
    fun json(ctx: android.content.Context): org.json.JSONObject {
        val o = org.json.JSONObject()
        val am = try { ctx.getSystemService(android.view.autofill.AutofillManager::class.java) } catch (_: Exception) { null }
        val supported = try { am?.isAutofillSupported == true } catch (_: Exception) { false }
        o.put("supported", supported)
        if (am == null || !supported) return o
        o.put("on", try { am.isEnabled } catch (_: Exception) { false })
        val pkg = try { am.autofillServiceComponentName?.packageName } catch (_: Exception) { null }
        if (pkg != null) o.put("service", name(ctx, pkg))
        return o
    }

    private fun name(ctx: android.content.Context, pkg: String): String = KNOWN[pkg] ?: try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }

    /** 휴대폰의 '비밀번호·패스키·자동 입력' 설정 (안드로이드 14 이상), 아니면 설정 첫 화면과 길 안내 */
    fun open(a: MainActivity) {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                a.startActivity(Intent(android.provider.Settings.ACTION_CREDENTIAL_PROVIDER))
                return
            } catch (_: Exception) {
            }
        }
        try {
            a.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            a.toast("설정 › 일반(또는 시스템) › 비밀번호 및 자동 입력에서 고름")
        } catch (_: Exception) {
            a.toast("휴대폰 설정을 열지 못함")
        }
    }
}

