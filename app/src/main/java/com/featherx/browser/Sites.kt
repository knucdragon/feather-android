package com.featherx.browser

import android.app.AlertDialog
import android.webkit.CookieManager
import android.webkit.WebStorage

/** 사이트 설정 — 방패·스크립트·PC 버전·쿠키 잊기·숨긴 요소 (사이트 = 등록 도메인 기준, 방패는 호스트 기준) */
object Sites {
    fun showInfo(a: MainActivity, t: Tab) {
        val host = Urls.hostOf(t.url) ?: return
        val site = Urls.site(host)
        val p = a.prefs
        val secure = t.url.startsWith("https://")
        val hiddenN = a.hidden[site]?.size ?: 0
        val labels = arrayOf(
            "🛡️ 광고·추적 차단 (${t.blocked.get()}개 막음)",
            "📜 스크립트 허용",
            "🖥️ 항상 PC 버전",
            "🍪 탭을 모두 닫으면 이 사이트 쿠키 지우기",
        )
        val on = booleanArrayOf(p.shield && host !in p.shieldOff, site !in p.jsOff, site in p.desktopSites, site in p.forget)
        val start = on.copyOf()
        val title = (if (secure) "🔒 " else "⚠️ ") + host.removePrefix("www.")
        val b = AlertDialog.Builder(a).setTitle(title)
            .setMultiChoiceItems(labels, on) { _, i, v -> on[i] = v }
            .setPositiveButton("적용") { _, _ ->
                if (on.contentEquals(start)) return@setPositiveButton
                if (on[0] != start[0] && p.shield) p.shieldOff = if (on[0]) p.shieldOff - host else p.shieldOff + host
                if (on[1] != start[1]) p.jsOff = if (on[1]) p.jsOff - site else p.jsOff + site
                if (on[2] != start[2]) p.desktopSites = if (on[2]) p.desktopSites + site else p.desktopSites - site
                if (on[3] != start[3]) p.forget = if (on[3]) p.forget + site else p.forget - site
                a.tabs.forEach { Inject.apply(a, it) }
                a.siteSettings(t, t.url)
                t.view?.reload()
            }
            .setNegativeButton("닫기", null)
        if (hiddenN > 0) b.setNeutralButton("숨긴 요소 ${hiddenN}개 되살리기") { _, _ ->
            a.hidden.remove(site)
            a.saveHidden()
            t.view?.reload()
        }
        b.show()
        if (!secure) a.toast("보안 연결이 아님 — 비밀번호·카드 번호를 넣지 마세요")
    }

    /** 사이트 쿠키·저장소 지우기 (안드로이드 쿠키 관리자는 사이트별 지우기가 없어 이름마다 만료시킴) */
    fun forget(site: String) {
        val cm = CookieManager.getInstance()
        for (h in listOf(site, "www.$site", "m.$site")) {
            for (scheme in listOf("https://", "http://")) {
                val url = "$scheme$h/"
                val raw = cm.getCookie(url) ?: continue
                for (part in raw.split(';')) {
                    val name = part.substringBefore('=').trim()
                    if (name.isEmpty()) continue
                    cm.setCookie(url, "$name=; Max-Age=0; Path=/")
                    cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=.$site")
                }
                try { WebStorage.getInstance().deleteOrigin("$scheme$h") } catch (_: Exception) {}
            }
        }
        cm.flush()
    }
}
