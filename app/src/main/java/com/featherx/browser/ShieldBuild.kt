package com.featherx.browser

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 방패 데이터 만들기 (기기에서 목록 자동 갱신) — tools/build_shield.py와 똑같은 규칙·출력 형식
 * 단위 테스트(ShieldBuildTest)가 파이썬 출력과 바이트 단위로 같은지 확인함
 * 안드로이드 API를 쓰지 않음
 */
object ShieldBuild {
    class ListDef(val id: String, val urls: List<String>)

    /** 목록 받을 주소 (앞이 안 되면 뒤) — PC 깃털 LISTS와 같은 곳 + 성가심·SNS·강력 차단 */
    val LISTS: Map<String, ListDef> = listOf(
        ListDef("ubo-filters", listOf("https://ublockorigin.github.io/uAssets/filters/filters.txt", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt")),
        ListDef("ubo-quick-fixes", listOf("https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/quick-fixes.txt")),
        ListDef("ubo-unbreak", listOf("https://ublockorigin.github.io/uAssets/filters/unbreak.txt", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt")),
        ListDef("easylist", listOf("https://easylist.to/easylist/easylist.txt", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/thirdparties/easylist/easylist.txt")),
        ListDef("adguard-base", listOf("https://filters.adtidy.org/extension/ublock/filters/2.txt", "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/platforms/extension/ublock/filters/2.txt")),
        ListDef("ko", listOf("https://cdn.jsdelivr.net/npm/@filteringdev/filterslists-ko@latest/dist/filterslist-uBlockOrigin-unified.txt", "https://unpkg.com/@filteringdev/filterslists-ko@latest/dist/filterslist-uBlockOrigin-unified.txt")),
        ListDef("ubo-privacy", listOf("https://ublockorigin.github.io/uAssets/filters/privacy.txt", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt")),
        ListDef("easyprivacy", listOf("https://easylist.to/easylist/easyprivacy.txt", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/thirdparties/easylist/easyprivacy.txt")),
        ListDef("ubo-badware", listOf("https://ublockorigin.github.io/uAssets/filters/badware.txt", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/badware.txt")),
        ListDef("pgl", listOf("https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext")),
        ListDef("ubo-cookies", listOf("https://ublockorigin.github.io/uAssets/filters/annoyances-cookies.txt", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-cookies.txt")),
        ListDef("ubo-annoyances", listOf("https://ublockorigin.github.io/uAssets/filters/annoyances-others.txt", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-others.txt")),
        ListDef("adguard-cookies", listOf("https://filters.adtidy.org/extension/ublock/filters/18.txt", "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/platforms/extension/ublock/filters/18.txt")),
        ListDef("adguard-appbanners", listOf("https://filters.adtidy.org/extension/ublock/filters/20.txt", "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/platforms/extension/ublock/filters/20.txt")),
        ListDef("adguard-social", listOf("https://filters.adtidy.org/extension/ublock/filters/4.txt", "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/platforms/extension/ublock/filters/4.txt")),
        ListDef("adguard-tracking", listOf("https://filters.adtidy.org/extension/ublock/filters/3.txt", "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/platforms/extension/ublock/filters/3.txt")),
        ListDef("hagezi-pro-mini", listOf("https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/pro.mini.txt", "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/pro.mini.txt")),
        ListDef("hagezi-tif", listOf("https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/tif.mini.txt", "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/tif.mini.txt")),
    ).associateBy { it.id }

    val GROUPS: Map<String, List<String>> = linkedMapOf(
        "ads" to listOf("ubo-filters", "ubo-quick-fixes", "ubo-unbreak", "easylist", "adguard-base", "ko", "ubo-privacy", "easyprivacy", "ubo-badware", "pgl"),
        "annoy" to listOf("ubo-cookies", "ubo-annoyances", "adguard-cookies", "adguard-appbanners"),
        "social" to listOf("adguard-social"),
        "strict" to listOf("adguard-tracking", "hagezi-pro-mini"),
        "bad" to listOf("ubo-badware", "hagezi-tif"),
    )
    private val TRUSTED = setOf("ubo-filters", "ubo-quick-fixes", "ubo-unbreak", "ubo-privacy", "ubo-badware", "ubo-cookies", "ubo-annoyances")
    private val GENERIC_FROM = setOf("ko", "ubo-cookies", "ubo-annoyances", "adguard-cookies", "adguard-appbanners", "adguard-social")
    private const val GENERIC_MAX = 6000

    /** 스크립트릿을 넣을 주요 사이트 (등록 도메인) — build_shield.py SCRIPT_SITES와 같게 */
    val SCRIPT_SITES = listOf(
        "youtube.com", "youtube-nocookie.com", "youtubekids.com", "naver.com", "daum.net", "kakao.com", "tistory.com", "namu.wiki",
        "dcinside.com", "fmkorea.com", "ruliweb.com", "inven.co.kr", "theqoo.net", "clien.net", "ppomppu.co.kr", "instiz.net",
        "nate.com", "zum.com", "chosun.com", "joongang.co.kr", "donga.com", "hani.co.kr", "khan.co.kr", "mk.co.kr", "hankyung.com",
        "yna.co.kr", "coupang.com", "11st.co.kr", "gmarket.co.kr", "twitch.tv", "reddit.com", "x.com", "twitter.com", "facebook.com",
        "instagram.com",
    )

    /** 웹뷰 스크립트 적용 범위 (사이트마다 그 도메인과 하위 도메인) */
    fun scriptOrigins(): Set<String> = SCRIPT_SITES.flatMap { listOf("https://$it", "https://*.$it") }.toSet()

    private val HOST_RE = Regex("^[a-z0-9.-]+$")
    private val LABEL_RE = Regex("^[a-z0-9-]+$")
    private val SIMPLE_SEL = Regex("^[#.][A-Za-z0-9_-]+$")
    private val COSM_RE = Regex("^([^#$@]*)#(@?)#([^#].*)$")
    private val EXC_RE = Regex("^@@\\|\\|([a-z0-9.-]+)[/^:?]")
    private val OK_OPTS = setOf("third-party", "3p", "important", "all", "doc", "document")
    private val PARAM_RE = Regex("^[A-Za-z0-9_.\\-\\[\\]]+$")
    private val SKIP_PAT_RE = Regex("^[A-Za-z0-9.\\-_/*^?=&%~:]+$")
    private val SKIP_HOST_RE = Regex("^[a-z0-9.-]+")
    private val RP_OPTS = setOf("removeparam", "domain", "from", "doc", "document", "important", "1p", "first-party", "3p", "third-party")
    private val SKIP_OPTS = setOf("urlskip", "doc", "document", "important")
    private val SKIP_STEPS = setOf("-base64", "-safebase64", "-uricomponent", "+https")
    private val BAD_OPTS = setOf("doc", "document", "all", "important")
    private val HIDE_ONLY = setOf("generichide", "ghide", "elemhide", "ehide", "specifichide", "shide")
    private val PROC = listOf(
        ":has-text(", ":upward(", ":xpath(", ":matches-css", ":min-text-length(", ":watch-attr(", ":remove(",
        ":style(", ":matches-path(", ":matches-attr(", ":matches-prop(", ":others(", ":remove-attr(", ":remove-class(",
        ":-abp-", ":contains(", ":if(", ":if-not(", ":matches-media(", ":shadow", ":nth-ancestor(", ":matches-css-",
    )

    // 경로 규칙(||host/경로): 자원 종류는 따지지 않음 — build_shield.py와 같게
    private val TYPES = setOf(
        "script", "image", "xhr", "xmlhttprequest", "stylesheet", "css", "subdocument", "frame", "media", "font", "object",
        "ping", "other", "websocket", "fetch", "beacon", "all",
    )
    private val P3 = setOf("third-party", "3p", "~first-party", "~1p")
    private val P1 = setOf("first-party", "1p", "~third-party", "~3p")
    private val HOST_PFX = Regex("^[a-z0-9.-]+")
    private val PATH_RE = Regex("^[a-z0-9.\\-_/*^?=&%~:;,+!@'()\\[\\]]+\\|?$")
    private val PROC_ALIAS = listOf(":-abp-contains(" to ":has-text(", ":contains(" to ":has-text(", ":-abp-has(" to ":has(")
    private val PROC_BAD = listOf(
        ":xpath(", ":style(", ":remove-attr(", ":remove-class(", ":watch-attr(", ":matches-attr(", ":matches-prop(", ":others(",
        ":if(", ":if-not(", ":matches-media(", ":shadow", ":nth-ancestor(", ":-abp-properties(", ":-abp-",
    )
    private val PROC_OPS = listOf(":has-text(", ":matches-css(", ":matches-css-before(", ":matches-css-after(", ":upward(", ":min-text-length(", ":matches-path(", ":remove(")
    private val EXT_RE = Regex("^([^#$@]*)#(@?)(\\?|\\$|\\$\\?)#(.+)$")
    private val STYLE_RE = Regex("^(.*?)\\s*\\{([^{}]*)\\}\\s*$")
    private val DECL_RE = Regex("^[a-z-]+\\s*:\\s*[^;{}\\\\<>@]+(;\\s*[a-z-]+\\s*:\\s*[^;{}\\\\<>@]+)*$")
    private val REMOVE_TRUE = Regex("remove\\s*:\\s*true")
    private val DISPLAY_NONE = Regex("display\\s*:\\s*none(\\s*!\\s*important)?")

    /** '||host/경로\$옵션' · '@@||…' → (host, '종류+깃발\t사이트\t경로') — 못 쓰면 null */
    fun pathRule(line: String): Pair<String, String>? {
        val exc = line.startsWith("@@")
        val body = if (exc) line.substring(2) else line
        if (!body.startsWith("||")) return null
        val d = body.indexOf('$')
        val pat = if (d < 0) body.substring(2) else body.substring(2, d)
        val opts = if (d < 0) "" else body.substring(d + 1)
        val low = pat.lowercase()
        val m = HOST_PFX.find(low) ?: return null
        val host = m.value
        val rest = low.substring(host.length)
        if (!goodHost(host) || rest.isEmpty() || rest[0] !in "/^" || rest.length > 300 || !PATH_RE.matches(rest)) return null
        val party = java.util.TreeSet<Char>()
        var imp = false
        var doms: String? = null
        for (raw in opts.split(',')) {
            val o = pyStrip(raw).lowercase()
            if (o.isEmpty()) continue
            val n = o.substringBefore('=')
            val v = if (o.contains('=')) o.substringAfter('=') else ""
            when {
                n in TYPES -> {}
                n in P3 -> party.add('3')
                n in P1 -> party.add('1')
                n == "important" -> imp = true
                (n == "domain" || n == "from") && v.isNotEmpty() -> doms = v
                else -> return null
            }
        }
        if (party.size > 1) return null
        if (!exc && (rest == "^" || rest == "^|") && opts.isNotBlank()) {
            val names = opts.split(',').map { pyStrip(it).lowercase().substringBefore('=') }.filter { it.isNotEmpty() }.toSet()
            if (names.any { it in TYPES && it != "all" }) return null
        }
        var dl = "*"
        if (doms != null) {
            val ds = doms!!.split('|').map { pyStrip(it) }.filter { it.isNotEmpty() }
            if (ds.isEmpty() || ds.any { !goodHost(if (it.startsWith("~")) it.substring(1) else it) }) return null
            dl = ds.toSet().sortedWith(BYTES).joinToString("|")
        }
        val flags = party.joinToString("") + (if (imp && !exc) "i" else "")
        return host to ((if (exc) "a" else "b") + flags + "\t" + dl + "\t" + rest)
    }

    fun isProc(sel: String) = PROC_OPS.any { sel.contains(it) }

    /** 확장 숨김 → 'h\t선택자'(숨김) · 'r\t선택자'(지우기) · 's\t선택자\t스타일' (못 쓰면 null, 단순 CSS 숨김은 "css") */
    fun procLine(selIn: String, style: String? = null): String? {
        var sel = selIn
        for ((a, b) in PROC_ALIAS) sel = sel.replace(a, b)
        sel = pyStrip(sel)
        if (sel.isEmpty() || PROC_BAD.any { sel.contains(it) } || sel.contains('\t') || sel.length > 500) return null
        var kind = "h"
        if (style != null) {
            val st = pyStrip(pyStrip(style).trimEnd(';'))
            if (REMOVE_TRUE.matches(st)) kind = "r"
            else if (!DISPLAY_NONE.matches(st)) {
                val low = st.lowercase()
                if (isProc(sel) || sel.contains(":remove(") || !DECL_RE.matches(st) || low.contains("url(") || low.contains("expression") || st.length > 200) return null
                return "s\t$sel\t$st"
            }
        }
        if (sel.endsWith(":remove()")) { sel = sel.dropLast(9); kind = "r" }
        if (sel.contains(":remove(") || sel.isEmpty()) return null
        if (kind == "h" && !isProc(sel)) return "css"
        return "$kind\t$sel"
    }

    fun goodHost(h: String) = h.isNotEmpty() && HOST_RE.matches(h) && h.contains('.') && !h.startsWith('.') && !h.endsWith('.') && !h.contains("..")

    private fun pyStrip(s: String) = s.trim()

    /** "||host^$opts" → (host, opts) 또는 null */
    fun parseNet(line: String): Pair<String, List<String>>? {
        if (!line.startsWith("||")) return null
        val rest = line.substring(2)
        val d = rest.indexOf('$')
        var body = if (d < 0) rest else rest.substring(0, d)
        val opts = if (d < 0) "" else rest.substring(d + 1)
        if (body.endsWith("^|")) body = body.dropLast(1)
        if (!body.endsWith("^")) return null
        val host = body.dropLast(1).lowercase()
        if (!goodHost(host)) return null
        val o = if (opts.isEmpty()) emptyList() else opts.split(',').map { pyStrip(it).lowercase() }.filter { it.isNotEmpty() }
        return host to o
    }

    fun scriptSite(d: String): Boolean {
        if (d.endsWith(".*")) {
            val last = d.dropLast(2).substringAfterLast('.')
            return SCRIPT_SITES.any { it.substringBefore('.') == last }
        }
        return SCRIPT_SITES.any { d == it || d.endsWith(".$it") }
    }

    /** 묶음 하나 (ads·annoy·social·strict·bad) — bad는 본 문서까지 막는 위험 사이트 호스트만 */
    class Group(private val bad: Boolean = false) {
        val block = HashSet<String>()
        val block3p = HashSet<String>()
        val allow = HashSet<String>()
        val pageAllow = HashSet<String>()
        val allowOn = HashSet<String>()
        val cosm = HashMap<String, HashSet<String>>()
        val cosmExc = HashMap<String, HashSet<String>>()
        val generic = HashSet<String>()
        val genericExc = HashSet<String>()
        /** 링크 정리 규칙 줄 (p 꼬리표 · s 사이트 꼬리표 · x 예외 · u 건너뛰기) */
        val links = HashSet<String>()
        /** 호스트 → 경로 규칙 줄 */
        val paths = HashMap<String, HashSet<String>>()
        /** \$badfilter로 끈 규칙 */
        val badBlock = HashSet<String>()
        val badBlock3p = HashSet<String>()
        val badPaths = HashSet<Pair<String, String>>()
        /** 확장 숨김 (사이트 → 줄) */
        val proc = HashMap<String, HashSet<String>>()
        val procExc = HashMap<String, HashSet<String>>()
        val procGexc = HashSet<String>()

        private fun addPath(pr: Pair<String, String>?) {
            if (pr != null) paths.getOrPut(pr.first) { HashSet() }.add(pr.second)
        }

        /** '규칙\$badfilter' = 다른 목록의 같은 규칙을 끔 (같은 묶음 안에서) */
        private fun badfilter(line: String) {
            val i = line.indexOf('$')
            val body = line.substring(0, i)
            val opts = line.substring(i + 1)
            val all = opts.split(',').filter { pyStrip(it).isNotEmpty() }
            val rest = all.filter { pyStrip(it).lowercase() != "badfilter" }
            if (rest.size + 1 != all.size) return
            val orig = body + (if (rest.isNotEmpty()) "$" + rest.joinToString(",") else "")
            if (!orig.startsWith("@@")) {
                val r = parseNet(orig)
                if (r != null) {
                    val names = r.second.map { it.substringBefore('=') }.toSet()
                    if (OK_OPTS.containsAll(names)) {
                        (if ("third-party" in names || "3p" in names) badBlock3p else badBlock).add(r.first)
                        return
                    }
                }
            }
            pathRule(orig)?.let { badPaths.add(it) }
        }

        private fun procRule(doms: String, exc: Boolean, pl: String) {
            val ds = doms.split(',').map { pyStrip(it).lowercase() }.filter { it.isNotEmpty() }
            if (ds.any { it.startsWith("~") }) return
            if (ds.isEmpty()) {
                if (exc) procGexc.add(pl)
                return // 모든 사이트용 확장 숨김은 쓰지 않음 (느려질 수 있음)
            }
            for (d in ds) {
                if (d.endsWith(".*")) {
                    val b = d.dropLast(2)
                    if (!goodHost("$b.x") && !LABEL_RE.matches(b)) continue
                } else if (!goodHost(d)) continue
                (if (exc) procExc else proc).getOrPut(d) { HashSet() }.add(pl)
            }
        }

        /** \$removeparam / \$urlskip 규칙 → links 줄 (쓸 수 없는 것은 건너뜀) */
        private fun linkRule(line: String) {
            val exc = line.startsWith("@@")
            val body = if (exc) line.substring(2) else line
            val d = body.indexOf('$')
            val pat = body.substring(0, d)
            val opts = body.substring(d + 1).split(',').map { pyStrip(it) }.filter { it.isNotEmpty() }
            val names = opts.map { it.substringBefore('=').lowercase() }.toSet()
            val rp = opts.firstOrNull { it.lowercase().startsWith("removeparam=") }
            if (rp != null) {
                val v = rp.substring(12)
                if (!PARAM_RE.matches(v) || !RP_OPTS.containsAll(names)) return
                var host = ""
                if (pat != "" && pat != "*") {
                    if (!pat.startsWith("||")) return
                    host = pat.substring(2).lowercase().removeSuffix("^")
                    if (!goodHost(host)) return
                }
                val dom = opts.firstOrNull { it.lowercase().startsWith("domain=") || it.lowercase().startsWith("from=") }?.substringAfter('=')
                var targets = if (host.isNotEmpty()) listOf(host) else emptyList()
                if (dom != null) {
                    val ds = dom.split('|').map { pyStrip(it).lowercase() }.filter { it.isNotEmpty() }
                    if (host.isNotEmpty() || ds.isEmpty() || ds.any { it.startsWith("~") }) return
                    targets = ds.filter { goodHost(it) }
                    if (targets.isEmpty()) return
                }
                val p = v.lowercase()
                if (exc) for (t in targets.ifEmpty { listOf("*") }) links.add("x\t$t\t$p")
                else if (targets.isEmpty()) links.add("p\t$p")
                else for (t in targets) links.add("s\t$t\t$p")
                return
            }
            if ("removeparam" in names) {
                // 값 없는 예외(@@||host^\$removeparam) = 그 사이트에서는 꼬리표를 지우지 않음
                if (exc && pat.startsWith("||") && RP_OPTS.containsAll(names)) {
                    val host = pat.substring(2).lowercase().removeSuffix("^")
                    if (goodHost(host)) links.add("x\t$host\t*")
                }
                return
            }
            val us = opts.firstOrNull { it.lowercase().startsWith("urlskip=") }
            if (us == null || exc || !SKIP_OPTS.containsAll(names) || !pat.startsWith("||")) return
            val st = pyStrip(us.substring(8))
            val steps = if (st.isEmpty()) emptyList() else st.split(Regex("\\s+"))
            if (steps.isEmpty() || !steps[0].startsWith("?") || !PARAM_RE.matches(steps[0].substring(1)) || steps.drop(1).any { it !in SKIP_STEPS }) return
            val p = pat.substring(2)
            val m = SKIP_HOST_RE.find(p)
            if (!SKIP_PAT_RE.matches(p) || m == null || !goodHost(m.value)) return
            links.add("u\t$p\t" + steps.joinToString(" "))
        }

        fun feed(lid: String, raw: String, sl: Scriptlets?) {
            var line = pyStrip(raw)
            if (line.isEmpty() || line.startsWith("!") || (line.startsWith("[") && line.endsWith("]"))) return
            if (bad) {
                val exc = line.startsWith("@@")
                val r = parseNet(if (exc) line.substring(2) else line) ?: return
                if (!BAD_OPTS.containsAll(r.second.map { it.substringBefore('=') }.toSet())) return
                (if (exc) allow else block).add(r.first)
                return
            }
            val dl = line.indexOf('$')
            if (dl >= 0 && (line.indexOf("removeparam", dl) >= 0 || line.indexOf("urlskip=", dl) >= 0)) {
                linkRule(line)
                return
            }
            if (lid == "pgl" && (line.startsWith("127.0.0.1 ") || line.startsWith("0.0.0.0 "))) {
                val p = line.split(Regex("\\s+"))
                if (p.size > 1 && goodHost(p[1].lowercase())) block.add(p[1].lowercase())
                return
            }
            if (dl >= 0 && line.substring(dl).lowercase().contains("badfilter")) {
                badfilter(line)
                return
            }

            val em = if (!line.startsWith("||") && !line.startsWith("@@")) EXT_RE.find(line) else null
            if (em != null) {
                val doms = em.groupValues[1]
                val exc = em.groupValues[2]
                val mark = em.groupValues[3]
                var rest = em.groupValues[4]
                if (mark == "?") {
                    // ABP·AdGuard 확장 숨김 → 같은 ## 규칙으로
                    for ((a, b) in PROC_ALIAS) rest = rest.replace(a, b)
                    line = "$doms#$exc#$rest"
                } else {
                    val sm = STYLE_RE.find(rest) ?: return
                    val pl = procLine(sm.groupValues[1], sm.groupValues[2]) ?: return
                    if (pl == "css") line = "$doms#$exc#" + pyStrip(sm.groupValues[1])
                    else {
                        procRule(doms, exc.isNotEmpty(), pl)
                        return
                    }
                }
            }
            val m = COSM_RE.find(line)
            if (m != null && !line.startsWith("||") && !line.startsWith("@@")) {
                val doms = m.groupValues[1]
                val exc = m.groupValues[2].isNotEmpty()
                val sel = pyStrip(m.groupValues[3])
                val ds = doms.split(',').map { pyStrip(it).lowercase() }.filter { it.isNotEmpty() }
                if (sel.startsWith("+js(") && sel.endsWith(")")) {
                    sl?.add(lid, ds, exc, sel.substring(4, sel.length - 1))
                    return
                }
                if (sel.startsWith("+js") || sel.startsWith("^") || sel.startsWith("%")) return
                if (PROC.any { sel.contains(it) }) {
                    val pl = procLine(sel)
                    if (pl != null && pl != "css") procRule(doms, exc, pl)
                    return
                }
                if (sel.contains('{') || sel.contains('}') || sel.length > 400) return
                if (ds.any { it.startsWith("~") }) return
                if (ds.isEmpty()) {
                    if (exc) genericExc.add(sel) else if (lid in GENERIC_FROM) generic.add(sel)
                    return
                }
                for (d in ds) {
                    if (d.endsWith(".*")) {
                        val b = d.dropLast(2)
                        if (!goodHost("$b.x") && !LABEL_RE.matches(b)) continue
                    } else if (!goodHost(d)) continue
                    (if (exc) cosmExc else cosm).getOrPut(d) { HashSet() }.add(sel)
                    if (exc) genericExc.add(sel)
                }
                return
            }
            if (line.contains('#') && (line.contains("#$#") || line.contains("#?#") || line.contains("#@$#") || line.contains("#@?#"))) return
            if (line.startsWith("@@")) {
                addPath(pathRule(line))
                val r = if (line.substring(2).startsWith("||")) parseNet(line.substring(2)) else null
                val exact = r != null
                val host: String
                val opts: List<String>
                if (r == null) {
                    val low = line.lowercase()
                    val m2 = EXC_RE.find(low) ?: return
                    if (!goodHost(m2.groupValues[1])) return
                    host = m2.groupValues[1]
                    val d = low.indexOf('$')
                    opts = if (d < 0) emptyList() else low.substring(d + 1).split(',').map { pyStrip(it) }.filter { it.isNotEmpty() }
                } else {
                    host = r.first
                    opts = r.second
                }
                val names = opts.map { it.substringBefore('=') }.toSet()
                if (names.isNotEmpty() && HIDE_ONLY.containsAll(names)) return
                val dom = opts.firstOrNull { it.startsWith("domain=") || it.startsWith("from=") }?.substringAfter('=')
                if (names.any { it == "document" || it == "doc" || it == "all" } && dom == null) {
                    if (exact) pageAllow.add(host)
                    return
                }
                if (dom != null) {
                    for (x in dom.split('|')) {
                        val d = pyStrip(x)
                        if (d.isNotEmpty() && !d.startsWith("~") && goodHost(d)) allowOn.add("$host|$d")
                    }
                } else allow.add(host)
                return
            }
            val r = parseNet(line)
            val names = r?.second?.map { it.substringBefore('=') }?.toSet() ?: emptySet()
            if (r == null || !OK_OPTS.containsAll(names)) {
                addPath(pathRule(line))
                return
            }
            if ("third-party" in names || "3p" in names) block3p.add(r.first) else block.add(r.first)
        }

        /** <이름>.net.fbs / <이름>.cosm.fbs 쓰기 */
        fun write(dir: File, name: String) {
            block.removeAll(badBlock)
            block3p.removeAll(badBlock3p)
            for ((h, ln) in badPaths) paths[h]?.remove(ln)
            val b3 = block3p - block
            val gen = generic.filter { it !in genericExc && SIMPLE_SEL.matches(it) }.sortedWith(BYTES).take(GENERIC_MAX)
            val c = HashMap<String, List<String>>()
            for ((d, sels) in cosm) {
                val ex = cosmExc[d]
                val v = if (ex == null) sels.toList() else sels.filter { it !in ex }
                if (v.isNotEmpty()) c[d] = v
            }
            if (gen.isNotEmpty()) c["*"] = gen
            val secs = listOf(block, b3, allow, allowOn, pageAllow).map { s -> s.map { Shield.hash(it) }.distinct().sorted().toLongArray() }
            val nb = ByteBuffer.allocate(24 + secs.sumOf { it.size } * 8).order(ByteOrder.LITTLE_ENDIAN)
            nb.put("FBS1".toByteArray())
            secs.forEach { nb.putInt(it.size) }
            secs.forEach { a -> a.forEach { nb.putLong(it) } }
            FileOutputStream(File(dir, "$name.net.fbs")).use { it.write(nb.array()) }
            if (links.isNotEmpty()) File(dir, "$name.links.txt").writeText(links.sortedWith(BYTES).joinToString("\n") + "\n")
            if (bad) return

            writeFbc(File(dir, "$name.cosm.fbs"), c)
            writeFbc(File(dir, "$name.path.fbs"), paths)
            val pr = HashMap<String, List<String>>()
            for ((d, ls) in proc) {
                val ex = procExc[d]
                val v = ls.filter { (ex == null || it !in ex) && it !in procGexc }
                if (v.isNotEmpty()) pr[d] = v
            }
            writeFbc(File(dir, "$name.proc.fbs"), pr)
        }
    }

    /** 키(정렬) → 줄 묶음 표 (FBC1: 앱에서 메모리 매핑해 이진 탐색) — build_shield.py write_fbc와 같게 */
    fun writeFbc(f: File, d: Map<String, Collection<String>>) {
        val keys = d.keys.filter { d[it]!!.isNotEmpty() }.sortedWith(BYTES)
        val blobs = keys.map { k -> k.toByteArray() + byteArrayOf(0) + d[k]!!.sortedWith(BYTES).joinToString("\n").toByteArray() }
        val head = 8 + 4 * (blobs.size + 1)
        val cb = ByteBuffer.allocate(head + blobs.sumOf { it.size }).order(ByteOrder.LITTLE_ENDIAN)
        cb.put("FBC1".toByteArray())
        cb.putInt(blobs.size)
        var pos = head
        for (b in blobs) { cb.putInt(pos); pos += b.size }
        cb.putInt(pos)
        blobs.forEach { cb.put(it) }
        FileOutputStream(f).use { it.write(cb.array()) }
    }

    /** UTF-8 바이트 순 (파이썬 정렬과 같음) */
    val BYTES = Comparator<String> { a, b ->
        val x = a.toByteArray()
        val y = b.toByteArray()
        val n = minOf(x.size, y.size)
        for (i in 0 until n) {
            val d = (x[i].toInt() and 0xFF) - (y[i].toInt() and 0xFF)
            if (d != 0) return@Comparator d
        }
        x.size - y.size
    }

    /** uBO ArglistParser와 같은 규칙 (PC js.rs split_args) */
    fun splitArgs(s: String): List<String> {
        val out = ArrayList<String>()
        val n = s.length
        var i = 0
        if (s.isBlank()) return out
        while (true) {
            while (i < n && s[i].isWhitespace()) i++
            val q = if (i < n) s[i] else null
            if (q == '"' || q == '\'' || q == '`') {
                var j = i + 1
                val arg = StringBuilder()
                var closed = false
                while (j < n) {
                    if (s[j] == '\\' && j + 1 < n && s[j + 1] == q) { arg.append(q); j += 2; continue }
                    if (s[j] == q) { closed = true; break }
                    arg.append(s[j]); j++
                }
                if (closed) {
                    var k = j + 1
                    while (k < n && s[k].isWhitespace()) k++
                    if (k >= n) { out.add(arg.toString()); return out }
                    if (s[k] == ',') { out.add(arg.toString()); i = k + 1; continue }
                }
            }
            var j = i
            val arg = StringBuilder()
            while (j < n) {
                if (s[j] == '\\' && j + 1 < n && s[j + 1] == ',') { arg.append(','); j += 2; continue }
                if (s[j] == ',') break
                arg.append(s[j]); j++
            }
            out.add(arg.toString().trimEnd())
            if (j >= n) return out
            i = j + 1
        }
    }

    /** +js 규칙 모아 주요 사이트용 코드 만들기 (PC js.rs page_code와 같은 실행기) */
    class Scriptlets(db: JSONObject) {
        private class Entry(val fn: String, val code: String, val deps: List<String>, val trusted: Boolean)
        private val entries = HashMap<String, Entry>()
        private val aliases = HashMap<String, String>()
        val calls = LinkedHashMap<String, ArrayList<List<String>>>()
        val excs = LinkedHashMap<String, ArrayList<List<String>>>()

        init {
            db.optJSONObject("entries")?.let { e ->
                for (k in e.keys()) {
                    val o = e.getJSONObject(k)
                    val deps = o.optJSONArray("deps")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
                    entries[k] = Entry(o.optString("fn", ""), o.optString("code", ""), deps, o.optBoolean("trusted", false))
                }
            }
            db.optJSONObject("aliases")?.let { a -> for (k in a.keys()) aliases[k] = a.getString(k) }
        }

        fun resolve(tok: String): String? {
            var n = tok.trim()
            if (!n.endsWith(".js")) n += ".js"
            n = aliases[n] ?: n
            return if (entries[n]?.fn?.isNotEmpty() == true) n else null
        }

        fun add(lid: String, dsAll: List<String>, exc: Boolean, inner: String) {
            if (dsAll.isEmpty() || dsAll.any { it.startsWith("~") }) return
            val ds = dsAll.filter { scriptSite(it) }
            if (ds.isEmpty()) return
            val args = splitArgs(inner)
            if (args.isEmpty()) {
                if (exc) for (d in ds) excs.getOrPut(d) { ArrayList() }.let { if (emptyList<String>() !in it) it.add(emptyList()) }
                return
            }
            val name = resolve(args[0]) ?: return
            if (entries[name]!!.trusted && lid !in TRUSTED && !exc) return
            val call = listOf(name) + args.drop(1)
            for (d in ds) {
                val tgt = (if (exc) excs else calls).getOrPut(d) { ArrayList() }
                if (call !in tgt) tgt.add(call)
            }
        }

        fun code(): String {
            val hosts = calls.filter { it.value.isNotEmpty() }.keys.sorted()
            if (hosts.isEmpty()) return ""
            val names = ArrayList<String>()
            val index = HashMap<String, Int>()
            val t = StringBuilder("{")
            hosts.forEachIndexed { hi, h ->
                if (hi > 0) t.append(',')
                t.append(jstr(h)).append(":[")
                calls[h]!!.forEachIndexed { ci, c ->
                    val fi = index.getOrPut(c[0]) { names.add(c[0]); names.size - 1 }
                    if (ci > 0) t.append(',')
                    t.append('[').append(fi)
                    c.drop(1).forEach { t.append(',').append(jstr(it)) }
                    t.append(']')
                }
                t.append(']')
            }
            t.append('}')
            val x = StringBuilder("{")
            var first = true
            for (h in excs.keys.sorted()) {
                val e = excs[h]!!
                if (e.isEmpty()) continue
                if (!first) x.append(',')
                first = false
                x.append(jstr(h)).append(":[")
                e.forEachIndexed { i, c ->
                    if (i > 0) x.append(',')
                    if (c.isEmpty()) x.append("\"*\"") else x.append('[').append(c.joinToString(",") { jstr(it) }).append(']')
                }
                x.append(']')
            }
            x.append('}')
            val seen = HashSet<String>()
            val out = ArrayList<Pair<String, String>>()
            val todo = ArrayList(names)
            while (todo.isNotEmpty()) {
                val n = todo.removeAt(todo.size - 1)
                val e = entries[n] ?: continue
                if (!seen.add(e.fn)) continue
                out.add(e.fn to e.code)
                todo.addAll(e.deps)
            }
            out.sortWith(compareBy<Pair<String, String>>({ it.first }, { it.second }))
            val funcs = out.joinToString("\n\n") { it.second }
            val fns = names.joinToString(",") { entries[it]!!.fn }
            return "(function(){'use strict';\nconst G={d:new Set(),x:new Set()};\nconst scriptletGlobals={warOrigin:''};\n" + funcs +
                "\nconst F=[" + fns + "];const N=" + names.joinToString(",", "[", "]") { jstr(it) } + ";\nconst T=" + t + ";\nconst X=" + x +
                ";\n" + RUNNER + "\n})();\n"
        }
    }

    /** 파이썬 json.dumps(ensure_ascii=False)와 같은 문자열 표기 */
    fun jstr(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (ch.code < 0x20) sb.append(String.format("\\u%04x", ch.code)) else sb.append(ch)
            }
        }
        return sb.append('"').toString()
    }

    private const val RUNNER = "let hn=location.hostname;\n" +
        "if(!hn&&location.ancestorOrigins&&location.ancestorOrigins.length){try{hn=new URL(location.ancestorOrigins[0]).hostname;}catch(e){}}\n" +
        "if(!hn)return;\n" +
        "const ks=[];for(let h=hn;;){ks.push(h);const p=h.indexOf('.');if(p<0)break;h=h.slice(p+1);}\n" +
        "const es=[];for(const k of ks){let x=k;for(;;){const p=x.lastIndexOf('.');if(p<0)break;x=x.slice(0,p);es.push(x+'.*');}}\n" +
        "const all=ks.concat(es);\n" +
        "for(const k of all){const e=X[k];if(e)for(const c of e)G.x.add(c==='*'?'*':JSON.stringify(c));}\n" +
        "if(G.x.has('*'))return;\n" +
        "for(const k of all){const a=T[k];if(!a)continue;for(const c of a){const nm=N[c[0]];const ar=c.slice(1);const key=JSON.stringify([nm].concat(ar));\n" +
        "if(G.d.has(key)||G.x.has(key))continue;G.d.add(key);try{F[c[0]](...ar);}catch(e){}}}"

    /**
     * 묶음 하나 만들기 — lines(목록 id)가 줄을 차례로 넘겨줌. 못 받은 목록이 있으면 false (그 묶음은 이전 것을 계속 씀)
     * sl은 ads 묶음에서만 (스크립트릿)
     */
    fun buildGroup(dir: File, name: String, ids: List<String>, sl: Scriptlets?, lines: (String, (String) -> Unit) -> Boolean): Boolean {
        val g = Group(bad = name == "bad")
        for (id in ids) {
            if (!lines(id) { g.feed(id, it, sl) }) return false
        }
        g.write(dir, name)
        return true
    }
}
