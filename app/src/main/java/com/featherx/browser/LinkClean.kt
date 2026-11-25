package com.featherx.browser

/**
 * 링크 정리 — 추적용 꼬리표 지우기, AMP·중간 거쳐 가기(바운스) 건너뛰기
 * 안드로이드 API를 쓰지 않아 단위 테스트 가능. 바뀌지 않으면 같은 문자열을 돌려줌
 */
object LinkClean {
    /** 어느 사이트에서나 지우는 추적 꼬리표 (광고 클릭 표시·메일 추적 등, 페이지 내용과 무관) */
    private val PARAMS = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "gclsrc", "msclkid", "mc_eid", "mc_cid", "_hsenc", "_hsmi", "__hssc", "__hstc",
        "__hsfp", "hsctatracking", "igshid", "igsh", "yclid", "ymclid", "twclid", "ttclid", "li_fat_id", "mkt_tok", "oly_anon_id", "oly_enc_id",
        "rb_clickid", "s_cid", "vero_conv", "vero_id", "wickedid", "_openstat", "ml_subscriber", "ml_subscriber_hash", "epik", "srsltid",
        "ss_email_id", "bsft_clkid", "bsft_uid", "guce_referrer", "guce_referrer_sig", "si", "spm",
    )

    /** 사이트별 추적 꼬리표 */
    private val SITE_PARAMS = mapOf(
        "youtube.com" to setOf("si", "pp", "feature"),
        "youtu.be" to setOf("si", "feature"),
        "instagram.com" to setOf("igshid", "igsh", "img_index"),
        "twitter.com" to setOf("s", "t", "ref_src", "ref_url"),
        "x.com" to setOf("s", "t", "ref_src", "ref_url"),
        "amazon.com" to setOf("ref_", "pd_rd_r", "pd_rd_w", "pd_rd_wg", "pf_rd_p", "pf_rd_r", "content-id"),
        "coupang.com" to setOf("src", "spec", "addtag", "ctag", "lptag", "itime", "wpcid", "wtime"),
        "tiktok.com" to setOf("is_from_webapp", "sender_device", "sender_web_id", "_r", "_t"),
        "facebook.com" to setOf("mibextid", "rdid", "share_url"),
    )

    /** 이 꼬리표는 'si'처럼 짧아 다른 사이트에서는 의미가 있을 수 있음 → 사이트 표에 있을 때만 지움 */
    private val SITE_ONLY = setOf("si", "spm", "s", "t", "feature", "pp", "src", "spec")

    /** 중간에 거쳐 가는 주소 → 실제 목적지가 담긴 꼬리표 */
    private val BOUNCE = listOf(
        Triple("google.com", "/url", listOf("q", "url")),
        Triple("l.facebook.com", "/l.php", listOf("u")),
        Triple("lm.facebook.com", "/l.php", listOf("u")),
        Triple("l.messenger.com", "/l.php", listOf("u")),
        Triple("l.instagram.com", "/", listOf("u")),
        Triple("youtube.com", "/redirect", listOf("q")),
        Triple("out.reddit.com", "/", listOf("url")),
        Triple("steamcommunity.com", "/linkfilter/", listOf("url", "u")),
        Triple("vk.com", "/away.php", listOf("to")),
        Triple("t.umblr.com", "/redirect", listOf("z")),
        Triple("href.li", "/", listOf("")),
        Triple("link.naver.com", "/bridge", listOf("url")),
        Triple("outlink.naver.com", "/", listOf("url")),
    )

    /** 주소를 정리 — 바운스·AMP를 풀고 추적 꼬리표를 지움 */
    fun clean(url: String): String {
        if (!Urls.isHttp(url)) return url
        var u = url
        for (i in 0 until 3) {
            val next = unbounce(u) ?: deAmp(u) ?: break
            if (next == u || !Urls.isHttp(next)) break
            u = next
        }
        return strip(u)
    }

    /** 중간 거쳐 가기 주소면 목적지 (아니면 null) */
    fun unbounce(url: String): String? {
        val host = Urls.hostOf(url) ?: return null
        val parts = split(url) ?: return null
        val (_, path, query) = parts
        for ((h, p, keys) in BOUNCE) {
            if (!(host == h || host.endsWith(".$h") || (h == "google.com" && Urls.site(host).startsWith("google.")))) continue
            if (!(path == p || (p.endsWith("/") && path.startsWith(p)) || (p == "/" && path.isEmpty()))) continue
            if (keys == listOf("")) {
                val q = query ?: return null
                val d = Urls.decode(q)
                return d.takeIf { Urls.isHttp(it) }
            }
            for (k in keys) {
                val v = query?.let { Urls.queryGet(it, k) } ?: continue
                if (Urls.isHttp(v)) return v
            }
        }
        return null
    }

    /** 구글 AMP 주소면 원래 주소 (아니면 null) */
    fun deAmp(url: String): String? {
        val host = Urls.hostOf(url) ?: return null
        val (_, path, query) = split(url) ?: return null
        val qs = if (query != null) "?$query" else ""
        // https://www.google.com/amp/s/example.com/a → https://example.com/a
        if (Urls.site(host).startsWith("google.") && path.startsWith("/amp/")) {
            val rest = path.removePrefix("/amp/")
            return if (rest.startsWith("s/")) "https://" + rest.removePrefix("s/") + qs else "http://$rest$qs"
        }
        // https://example-com.cdn.ampproject.org/c/s/example.com/a → https://example.com/a
        if (host.endsWith(".cdn.ampproject.org") || host == "cdn.ampproject.org") {
            val m = Regex("^/[a-z]/(s/)?(.+)$").find(path) ?: return null
            return (if (m.groupValues[1].isNotEmpty()) "https://" else "http://") + m.groupValues[2] + qs
        }
        return null
    }

    /** 추적 꼬리표 지우기 (#뒤 조각은 그대로) */
    fun strip(url: String): String {
        val q = url.indexOf('?')
        if (q < 0) return url
        val hash = url.indexOf('#', q)
        val query = if (hash < 0) url.substring(q + 1) else url.substring(q + 1, hash)
        val frag = if (hash < 0) "" else url.substring(hash)
        val host = Urls.hostOf(url) ?: return url
        val site = Urls.site(host)
        val extra = SITE_PARAMS[site] ?: (if (site.startsWith("amazon.")) SITE_PARAMS["amazon.com"] else null) ?: emptySet()
        val keep = ArrayList<String>()
        var changed = false
        for (part in query.split('&')) {
            if (part.isEmpty()) { changed = true; continue }
            val k = Urls.decode(part.substringBefore('=')).lowercase()
            val drop = (k in PARAMS && k !in SITE_ONLY) || k in extra || k.startsWith("utm_") || (k.startsWith("pf_rd_") && site.startsWith("amazon"))
            if (drop) changed = true else keep.add(part)
        }
        if (!changed) return url
        val base = url.substring(0, q)
        return if (keep.isEmpty()) base + frag else base + "?" + keep.joinToString("&") + frag
    }

    /** (scheme://host, 경로, 쿼리) */
    private fun split(url: String): Triple<String, String, String?>? {
        val sep = url.indexOf("://")
        if (sep < 0) return null
        val start = sep + 3
        var end = url.length
        for (ch in charArrayOf('/', '?', '#')) {
            val i = url.indexOf(ch, start)
            if (i in 0 until end) end = i
        }
        val rest = url.substring(end)
        val hash = rest.indexOf('#')
        val noFrag = if (hash < 0) rest else rest.substring(0, hash)
        val qi = noFrag.indexOf('?')
        val path = if (qi < 0) noFrag else noFrag.substring(0, qi)
        val query = if (qi < 0) null else noFrag.substring(qi + 1)
        return Triple(url.substring(0, end), path, query)
    }
}
