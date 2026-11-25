package com.featherx.browser

/**
 * 구글 계정 화면 판별 (PC google.rs와 같은 규칙)
 * - 안드로이드 내장 엔진(WebView)은 구글이 계정 로그인을 막음 → Gmail은 Gmail 앱, 로그인은 맞춤 탭(크롬 화면)으로
 * - 엔진 신원을 속이는 방식(UA 위장)은 쓰지 않음
 */
enum class GoogleNav { NONE, SERVICE, SERVICE_SIGNIN, THIRD_PARTY_OAUTH }

object GoogleRoute {
    private val ALWAYS_SIGNED_IN = setOf("mail.google.com", "calendar.google.com", "chat.google.com")
    private val SIGNIN_PATHS = listOf("/servicelogin", "/v3/signin", "/signin", "/accountchooser", "/interactivelogin", "/addsession", "/v2/signin", "/embedded/setup")

    fun classify(url: String): GoogleNav {
        val host = Urls.hostOf(url) ?: return GoogleNav.NONE
        if (host in ALWAYS_SIGNED_IN) return GoogleNav.SERVICE
        if (host != "accounts.google.com") return GoogleNav.NONE
        val (path, query) = pathQuery(url)
        if (path.startsWith("/o/oauth2") || path.startsWith("/signin/oauth") || path.contains("/oauth")) return GoogleNav.THIRD_PARTY_OAUTH
        if (SIGNIN_PATHS.any { path.startsWith(it) }) {
            // 사용자가 누르지 않은 자동 로그인 확인(passive)은 그대로 통과
            if (Urls.queryGet(query, "passive") != null) return GoogleNav.NONE
            Urls.queryGet(query, "continue")?.let { c ->
                val l = c.lowercase()
                if (l.contains("/o/oauth2") || l.contains("/signin/oauth")) return GoogleNav.THIRD_PARTY_OAUTH
            }
            if (query.contains("client_id=")) return GoogleNav.THIRD_PARTY_OAUTH
            return GoogleNav.SERVICE_SIGNIN
        }
        return GoogleNav.NONE
    }

    /** 구글이 로그인을 막은 화면인지 (주소로) — "안전하지 않은 브라우저", disallowed_useragent */
    fun isBlockedPage(url: String): Boolean {
        if (Urls.hostOf(url) != "accounts.google.com") return false
        val (path, query) = pathQuery(url)
        if (path.contains("rejected") || url.lowercase().contains("disallowed_useragent")) return true
        if (path.startsWith("/signin/oauth/error")) {
            val e = Urls.queryGet(query, "authError") ?: return false
            return b64Text(e)?.contains("disallowed_useragent") == true
        }
        return false
    }

    /** 막힌 화면에서 원래 가려던 구글 주소 (continue) */
    fun blockedContinue(url: String): String? {
        val (_, query) = pathQuery(url)
        val c = Urls.queryGet(query, "continue") ?: return null
        val h = Urls.hostOf(c) ?: return null
        return if (c.startsWith("https://") && (h == "google.com" || h.endsWith(".google.com"))) c else null
    }

    /** 화면 글자로 한 번 더 확인 — true/false */
    const val BLOCKED_TEXT_JS = "(function(){var t=((document.body&&document.body.innerText)||'').slice(0,20000);" +
        "return (/may not be secure|안전하지 않을 수 있/i.test(t)&&/browser|브라우저/i.test(t))||/disallowed_useragent/.test(t);})()"

    private fun pathQuery(url: String): Pair<String, String> {
        val afterHost = url.split('/', limit = 4).getOrElse(3) { "" }
        val q = afterHost.indexOf('?')
        val rawPath = if (q >= 0) afterHost.substring(0, q) else afterHost
        val query = if (q >= 0) afterHost.substring(q + 1).substringBefore('#') else ""
        return Pair("/" + rawPath.substringBefore('#').lowercase(), query)
    }

    private fun b64Text(s: String): String? {
        var t = s.trimEnd('=').map { when (it) { '-' -> '+'; '_' -> '/'; else -> it } }.joinToString("")
        t = t.substring(0, t.length / 4 * 4)
        return try {
            String(java.util.Base64.getDecoder().decode(t), Charsets.ISO_8859_1)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
