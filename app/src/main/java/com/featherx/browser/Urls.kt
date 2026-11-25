package com.featherx.browser

/** 주소 다루기 (PC 깃털 omnibox.rs·util.rs와 같은 규칙) — 안드로이드 API를 쓰지 않아 단위 테스트 가능 */
object Urls {
    const val INTERNAL_HOST = "feather.internal"
    const val INTERNAL = "https://feather.internal"
    const val NEWTAB = "$INTERNAL/newtab"

    fun encode(s: String): String {
        val sb = StringBuilder(s.length * 3)
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            if (c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code) {
                sb.append(c.toChar())
            } else {
                sb.append('%').append(HEX[c shr 4]).append(HEX[c and 15])
            }
        }
        return sb.toString()
    }

    /** 쿼리 문자열 디코딩 ('+'는 공백) */
    fun decode(s: String): String {
        val out = java.io.ByteArrayOutputStream(s.length)
        var i = 0
        val b = s.toByteArray(Charsets.UTF_8)
        while (i < b.size) {
            val c = b[i].toInt()
            if (c == '+'.code) {
                out.write(' '.code); i++
            } else if (c == '%'.code && i + 2 < b.size) {
                val h = hexVal(b[i + 1].toInt()); val l = hexVal(b[i + 2].toInt())
                if (h >= 0 && l >= 0) { out.write(h * 16 + l); i += 3 } else { out.write(c); i++ }
            } else {
                out.write(c); i++
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    fun queryGet(q: String, key: String): String? {
        for (part in q.split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            val k = decode(if (eq < 0) part else part.substring(0, eq))
            if (k == key) return if (eq < 0) "" else decode(part.substring(eq + 1))
        }
        return null
    }

    /** "https://Nid.Naver.com:443/login" → "nid.naver.com" (http·https만) */
    fun hostOf(url: String): String? {
        val sep = url.indexOf("://")
        if (sep <= 0) return null
        val scheme = url.substring(0, sep).lowercase()
        if (scheme != "https" && scheme != "http") return null
        val rest = url.substring(sep + 3)
        var end = rest.length
        for (ch in charArrayOf('/', '?', '#')) {
            val i = rest.indexOf(ch)
            if (i in 0 until end) end = i
        }
        var auth = rest.substring(0, end)
        val at = auth.lastIndexOf('@')
        if (at >= 0) auth = auth.substring(at + 1)
        if (auth.startsWith("[")) {
            val close = auth.indexOf(']')
            return if (close > 0) auth.substring(0, close + 1).lowercase() else null
        }
        val colon = auth.indexOf(':')
        if (colon >= 0) auth = auth.substring(0, colon)
        return auth.lowercase().ifEmpty { null }
    }

    fun isHttp(url: String): Boolean {
        val l = url.take(8).lowercase()
        return l.startsWith("https://") || l.startsWith("http://")
    }

    fun isInternal(url: String): Boolean {
        if (!url.startsWith(INTERNAL)) return false
        if (url.length == INTERNAL.length) return true
        val c = url[INTERNAL.length]
        return c == '/' || c == '?' || c == '#'
    }

    /** "https://feather.internal/history#x" → "history" */
    fun internalPage(url: String): String? {
        if (!isInternal(url)) return null
        var rest = url.substring(INTERNAL.length).trimStart('/')
        val end = rest.indexOfFirst { it == '?' || it == '#' }
        if (end >= 0) rest = rest.substring(0, end)
        return rest.trimEnd('/')
    }

    /** 주소창에 평소 보여 줄 글 — 사이트 이름 위주로 짧게 (누르면 전체 주소) */
    fun display(url: String): String {
        internalPage(url)?.let { p -> return if (p.isEmpty() || p == "newtab") "" else "feather://$p" }
        if (url.isEmpty() || url == "about:blank") return ""
        val h = hostOf(url) ?: return url
        val shown = unicodeHost(h).removePrefix("www.")
        return if (url.startsWith("http://", ignoreCase = true)) "http://$shown" else shown
    }

    /**
     * 국제 도메인(xn--)을 읽을 수 있는 글자로 — 한글·영문·숫자로만 된 마디만 (비슷한 글자로 속이는 주소를 막으려고 나머지는 그대로)
     */
    fun unicodeHost(h: String): String {
        if (!h.contains("xn--")) return h
        return h.split('.').joinToString(".") { label ->
            if (!label.startsWith("xn--")) return@joinToString label
            val u = try { java.net.IDN.toUnicode(label, java.net.IDN.ALLOW_UNASSIGNED) } catch (_: Exception) { return@joinToString label }
            if (u.isNotEmpty() && u.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it in '\uAC00'..'\uD7A3' }) u else label
        }
    }

    /** 위험 사이트 경고 화면 주소 */
    fun warnUrl(url: String) = "${INTERNAL}/warn?u=" + encode(url)

    /** 주소창을 눌렀을 때 보여 줄 전체 주소 */
    fun editable(url: String): String {
        internalPage(url)?.let { p -> return if (p.isEmpty() || p == "newtab") "" else "feather://$p" }
        return if (url == "about:blank") "" else url
    }

    /** 같은 사이트인지 대략 판단할 때 쓰는 등록 도메인 ("news.naver.com" → "naver.com", "a.co.kr" 계열 처리) */
    fun site(host: String): String {
        // 요청마다 불리므로 쪼개지 않고 끝에서부터 점 위치만 찾음 (결과는 split 방식과 같음)
        val last = host.lastIndexOf('.')
        if (last < 0) return host
        val second = if (last > 0) host.lastIndexOf('.', last - 1) else -1
        if (second < 0) return host
        val twoLevel = host.length - last - 1 == 2 && host.substring(second + 1, last) in TWO_LEVEL
        if (!twoLevel) return host.substring(second + 1)
        val third = if (second > 0) host.lastIndexOf('.', second - 1) else -1
        return if (third < 0) host else host.substring(third + 1)
    }

    /** 사이트 이름 기본값 ("www.naver.com" → "naver", "korea.go.kr" → "korea") — PC ntp.rs default_title */
    fun defaultTitle(url: String): String {
        val h = (hostOf(url) ?: url).removePrefix("www.")
        val parts = h.split('.')
        val n = parts.size
        val cut = when {
            n >= 3 && parts[n - 1].length == 2 && parts[n - 2] in TWO_LEVEL -> n - 2
            n >= 2 -> n - 1
            else -> n
        }
        val t = parts.subList(0, maxOf(1, cut)).joinToString(".")
        return t.ifEmpty { h }
    }

    private val TWO_LEVEL = setOf("co", "or", "go", "ac", "ne", "re", "pe", "com", "net", "org", "edu", "gov", "mil", "kg", "es", "hs", "ms", "sc")
    private val HEX = "0123456789ABCDEF".toCharArray()
    private fun hexVal(c: Int): Int = when (c) {
        in '0'.code..'9'.code -> c - '0'.code
        in 'a'.code..'f'.code -> c - 'a'.code + 10
        in 'A'.code..'F'.code -> c - 'A'.code + 10
        else -> -1
    }
}

/** 검색 엔진 — PC와 같은 네 곳 (기본 네이버) */
enum class Engine(val id: String, val label: String, private val base: String) {
    NAVER("naver", "네이버", "https://search.naver.com/search.naver?query="),
    GOOGLE("google", "구글", "https://www.google.com/search?q="),
    DAUM("daum", "다음", "https://search.daum.net/search?q="),
    BING("bing", "Bing", "https://www.bing.com/search?q=");

    fun searchUrl(q: String) = base + Urls.encode(q)

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: NAVER
    }
}

/** 주소창 해석 — PC omnibox.rs resolve_input과 같은 규칙 */
object Omnibox {
    /** "y 검색어"처럼 글자 하나 + 띄어쓰기 + 검색어 */
    val KEYWORDS = listOf(
        Triple("n", "네이버", "https://search.naver.com/search.naver?query="),
        Triple("g", "구글", "https://www.google.com/search?q="),
        Triple("y", "유튜브", "https://www.youtube.com/results?search_query="),
        Triple("m", "네이버 지도", "https://map.naver.com/p/search/"),
        Triple("d", "네이버 영어사전", "https://en.dict.naver.com/#/search?range=all&query="),
        Triple("p", "파파고 번역", "https://papago.naver.com/?sk=auto&tk=ko&st="),
        Triple("s", "네이버 쇼핑", "https://search.shopping.naver.com/search/all?query="),
        Triple("w", "위키백과", "https://ko.wikipedia.org/w/index.php?search="),
    )

    /** 검색 키워드 → (이름, 검색어, 이동 주소) — 사용자가 더한 엔진의 키워드도 */
    fun keyword(input: String, customs: List<CustomEngine> = emptyList()): Triple<String, String, String>? {
        val t = input.trimStart()
        val sp = t.indexOf(' ')
        if (sp <= 0) return null
        val q = t.substring(sp + 1).trim()
        if (q.isEmpty()) return null
        val k = t.substring(0, sp).lowercase()
        customs.firstOrNull { it.keyword.isNotEmpty() && it.keyword == k }?.let { return Triple(it.name, q, it.url(q)) }
        val kw = KEYWORDS.firstOrNull { it.first == k } ?: return null
        val enc = Urls.encode(q).replace("/", "%2F")
        return Triple(kw.second, q, kw.third + enc)
    }

    fun resolve(input: String, engine: Engine, customs: List<CustomEngine> = emptyList()): String? {
        val t = input.trim()
        if (t.isEmpty()) return null
        val lower = t.lowercase()
        if (lower.startsWith("feather://")) {
            var rest = lower.removePrefix("feather://").removePrefix("internal/").trimEnd('/')
            if (rest.isEmpty() || rest == "internal") rest = "newtab"
            return "${Urls.INTERNAL}/$rest"
        }
        // javascript: 는 주소창에서 실행하지 않음 (붙여넣기 사기 방지) → 검색어로
        if (lower.startsWith("javascript:")) return engine.searchUrl(t)
        if (SCHEMES.any { lower.startsWith(it) }) return t
        keyword(t, customs)?.let { return it.third }
        if (t.any { it.isWhitespace() }) return engine.searchUrl(t)
        asHostUrl(t)?.let { return it }
        return engine.searchUrl(t)
    }

    private val SCHEMES = listOf("http://", "https://", "about:", "data:", "mailto:", "tel:", "intent:", "market:")

    /** "naver.com", "localhost:8080/a", "192.168.0.1" → 주소 */
    private fun asHostUrl(t: String): String? {
        val cut = t.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val hostport = if (cut >= 0) t.substring(0, cut) else t
        var host = hostport
        var port: String? = null
        val colon = hostport.lastIndexOf(':')
        if (colon >= 0) {
            val p = hostport.substring(colon + 1)
            if (p.isEmpty() || !p.all { it.isDigit() }) return null
            host = hostport.substring(0, colon); port = p
        }
        if (host.isEmpty()) return null
        val hl = host.lowercase()
        if (hl == "localhost" || isIpv4(hl)) return "http://$t"
        if (!host.contains('.')) return if (port != null) "http://$t" else null
        val labels = host.split('.')
        if (labels.any { it.isEmpty() }) return null
        if (!labels.all { l -> l.all { it.isLetterOrDigit() || it == '-' } }) return null
        val tld = labels.last()
        val tldOk = (tld.length >= 2 && tld.all { it.isLetter() }) || tld.lowercase().startsWith("xn--")
        if (!tldOk) return null
        return "https://$t"
    }

    private fun isIpv4(h: String): Boolean {
        val p = h.split('.')
        return p.size == 4 && p.all { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) && it.toInt() <= 255 }
    }
}

/** 사용자가 더한 검색 엔진 — 주소의 %s 자리에 검색어 */
class CustomEngine(val name: String, val keyword: String, val template: String) {
    fun url(q: String) = template.replace("%s", Urls.encode(q))

    companion object {
        /** 이름·주소 확인 (https 주소, %s 하나 이상, 키워드는 영문·숫자 1~8자) */
        fun valid(name: String, kw: String, template: String) = name.isNotBlank() && name.length <= 20 &&
            template.startsWith("https://") && template.contains("%s") && template.length <= 500 &&
            (kw.isEmpty() || (kw.length <= 8 && kw.all { it.isLetterOrDigit() && it.code < 128 } && Omnibox.KEYWORDS.none { it.first == kw }))
    }
}

/** 빠른 검색 엔진 목록 (주소창 칩) */
object Engines {
    /** 기본 칩 (이름, 주소 틀) */
    val QUICK = listOf(
        "네이버" to "https://search.naver.com/search.naver?query=%s",
        "구글" to "https://www.google.com/search?q=%s",
        "유튜브" to "https://www.youtube.com/results?search_query=%s",
        "나무위키" to "https://namu.wiki/Search?q=%s",
        "다음" to "https://search.daum.net/search?q=%s",
        "Bing" to "https://www.bing.com/search?q=%s",
    )

    fun parse(json: String): List<CustomEngine> = try {
        val a = org.json.JSONArray(json)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val e = CustomEngine(o.optString("name"), o.optString("kw").lowercase(), o.optString("url"))
            if (CustomEngine.valid(e.name, e.keyword, e.template)) e else null
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun toJson(list: List<CustomEngine>): String = org.json.JSONArray().apply {
        list.forEach { put(org.json.JSONObject().put("name", it.name).put("kw", it.keyword).put("url", it.template)) }
    }.toString()
}

/** HTTPS로 올려도 되는 사이트인지 (IP·localhost·내부망 이름은 건드리지 않음) */
object Https {
    private val LOCAL_TLD = setOf("local", "lan", "home", "internal", "intranet", "corp", "localdomain", "test", "invalid", "arpa")

    fun upgradable(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h.isEmpty() || !h.contains('.') || h.startsWith("[") || h == "localhost" || h.endsWith(".localhost")) return false
        if (h.split('.').all { p -> p.isNotEmpty() && p.all(Char::isDigit) }) return false
        return h.substringAfterLast('.') !in LOCAL_TLD
    }
}
