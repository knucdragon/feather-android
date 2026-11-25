package com.featherx.browser

import android.app.AlertDialog
import android.webkit.CookieManager
import android.webkit.WebStorage

/** 사이트 설정 — 방패·스크립트·PC 버전·쿠키 잊기·제3자 쿠키·숨긴 요소·데이터 지우기 (사이트 = 등록 도메인 기준, 방패는 호스트 기준) */
object Sites {
    /** 로그인·결제 창 — 제3자 쿠키를 막아도 여기서는 받음 (로그인 유지·결제 확인에 필요) */
    private val SSO = listOf(
        "accounts.google.com", "appleid.apple.com", "idmsa.apple.com", "login.microsoftonline.com", "login.live.com", "login.microsoft.com",
        "nid.naver.com", "accounts.kakao.com", "kauth.kakao.com", "logins.daum.net", "auth.toss.im", "paypal.com", "stripe.com",
        "inicis.com", "kcp.co.kr", "tosspayments.com", "nicepay.co.kr", "kakaopay.com", "payco.com", "pay.naver.com", "danalpay.com",
        "ksnet.co.kr", "kicc.co.kr", "easypay.co.kr", "settlebank.co.kr", "okta.com", "auth0.com",
    )

    fun ssoHost(host: String): Boolean = SSO.any { host == it || host.endsWith(".$it") }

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
            "🔓 제3자 쿠키 허용 (로그인·결제가 안 될 때)",
        ) + (if (hiddenN > 0) arrayOf("🙈 내가 숨긴 요소 ${hiddenN}개 계속 숨기기") else emptyArray())
        val on = booleanArrayOf(p.shield && host !in p.shieldOff, site !in p.jsOff, site in p.desktopSites, site in p.forget, !p.block3pCookies || site in p.cookieOk) +
            (if (hiddenN > 0) booleanArrayOf(true) else BooleanArray(0))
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
                if (on[4] != start[4]) p.cookieOk = if (on[4]) p.cookieOk + site else p.cookieOk - site
                if (hiddenN > 0 && !on[5]) {
                    a.hidden.remove(site)
                    a.saveHidden()
                }
                a.tabs.forEach { Inject.apply(a, it) }
                a.siteSettings(t, t.url)
                t.view?.reload()
            }
            .setNegativeButton("닫기", null)
        b.setNeutralButton("데이터 지우기") { _, _ ->
            AlertDialog.Builder(a).setTitle("🧹 ${site} 데이터 지우기")
                .setMessage("이 사이트의 쿠키·저장소를 지움 — 이 사이트에서 로그인이 풀림")
                .setPositiveButton("지우기") { _, _ ->
                    forget(site, host)
                    a.toast("$site 데이터를 지움")
                    t.view?.reload()
                }
                .setNegativeButton("취소", null).show()
        }
        b.show()
        if (!secure) a.toast("보안 연결이 아님 — 비밀번호·카드 번호를 넣지 마세요")
    }

    /** 사이트 쿠키·저장소 지우기 (안드로이드 쿠키 관리자는 사이트별 지우기가 없어 이름마다 만료시킴) */
    fun forget(site: String, host: String? = null) {
        val cm = CookieManager.getInstance()
        for (h in listOfNotNull(site, "www.$site", "m.$site", host).distinct()) {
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
