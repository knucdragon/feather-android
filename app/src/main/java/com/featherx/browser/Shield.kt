package com.featherx.browser

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer

/**
 * 깃털 방패(안드로이드) — 광고·추적 차단
 * - net: 차단 호스트 해시 표 (tools/build_shield.py가 PC판과 같은 목록으로 만듦)
 * - cosm: 사이트별 화면 숨김 선택자
 * 두 파일 모두 APK에서 메모리 매핑으로 바로 읽음 → 자바 힙을 거의 쓰지 않고, 한 번 찾는 데 수 마이크로초
 */
class Shield(net: ByteBuffer?, private val cosm: ByteBuffer?, private val path: ByteBuffer? = null, private val proc: ByteBuffer? = null) {
    private val block: LongBuffer?
    private val block3p: LongBuffer?
    private val allow: LongBuffer?
    private val allowOn: LongBuffer?
    private val pageAllow: LongBuffer?

    init {
        var secs: List<LongBuffer?> = List(5) { null }
        if (net != null && net.capacity() >= 24 && net.get(0) == 'F'.code.toByte() && net.get(3) == '1'.code.toByte()) {
            val b = net.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val counts = IntArray(5) { b.getInt(4 + it * 4) }
            var off = 24
            secs = counts.map { c ->
                val s = b.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                s.position(off); s.limit(off + c * 8)
                off += c * 8
                s.slice().order(ByteOrder.LITTLE_ENDIAN).asLongBuffer()
            }
        }
        block = secs[0]; block3p = secs[1]; allow = secs[2]; allowOn = secs[3]; pageAllow = secs[4]
    }

    val ready get() = block != null

    /** 이 페이지(사이트)에서는 차단하지 않음 (목록의 페이지 예외) */
    fun pageAllowed(pageHost: String?): Boolean = pageHost != null && suffixes(pageHost).any { has(pageAllow, hash(it)) }

    /**
     * 요청 하나에 대한 계산 (주소 쪼개기·해시·같은 사이트인지)을 한 번만 — 묶음 5개가 같은 일을 되풀이하지 않게
     * 웹 엔진의 요청 스레드에서 요청마다 불리므로 가볍게
     */
    class Query(val reqHost: String, val pageHost: String?) {
        val sx: List<String> = suffixes(reqHost)
        val hs = LongArray(sx.size) { hash(sx[it]) }
        private var thirdV = -1
        /** 다른 사이트에서 온 요청인지 (필요할 때만 계산) */
        val third: Boolean
            get() {
                if (thirdV < 0) thirdV = if (pageHost != null && Urls.site(reqHost) != Urls.site(pageHost)) 1 else 0
                return thirdV == 1
            }
        private var psV: List<String>? = null
        val ps: List<String> get() = psV ?: suffixes(pageHost ?: "").also { psV = it }
        /** 요청 주소 (경로 규칙용) — 호스트 뒤 부분은 경로 규칙이 있는 호스트일 때만 만듦 */
        var url: String = ""
        private var restV: String? = null
        val rest: String get() = restV ?: restOf(url).also { restV = it }
    }

    /** 경로 규칙 한 줄 ('b3i\t*\t/ads/' 꼴) */
    class PathRule(line: String) {
        val block: Boolean
        val party: Char
        val important: Boolean
        val pos: Array<String>?
        val neg: Array<String>?
        val pat: String
        init {
            val a = line.indexOf('\t')
            val b = line.indexOf('\t', a + 1)
            val f = line.substring(0, a)
            block = f[0] == 'b'
            party = if (f.contains('3')) '3' else if (f.contains('1')) '1' else ' '
            important = f.contains('i')
            val d = line.substring(a + 1, b)
            if (d == "*") { pos = null; neg = null } else {
                val ds = d.split('|')
                pos = ds.filter { !it.startsWith("~") }.toTypedArray().takeIf { it.isNotEmpty() }
                neg = ds.filter { it.startsWith("~") }.map { it.substring(1) }.toTypedArray().takeIf { it.isNotEmpty() }
            }
            pat = line.substring(b + 1)
        }

        fun applies(q: Query): Boolean {
            when (party) {
                '3' -> if (q.pageHost == null || !q.third) return false
                '1' -> if (q.pageHost != null && q.third) return false
            }
            if (pos != null || neg != null) {
                if (q.pageHost == null) return pos == null
                val ps = q.ps
                if (pos != null && pos.none { it in ps }) return false
                if (neg != null && neg.any { it in ps }) return false
            }
            return true
        }
    }

    // 호스트 → 경로 규칙 (자주 묻는 호스트만 잠깐 기억, 없는 호스트도 기억해 다시 찾지 않음)
    private val pathCache = object : LinkedHashMap<String, List<PathRule>>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<PathRule>>?) = size > 256
    }

    private fun pathRules(host: String): List<PathRule> {
        val p = path ?: return emptyList()
        synchronized(pathCache) { pathCache[host]?.let { return it } }
        val v = lookup(p, host)?.split('\n')?.filter { it.isNotEmpty() }?.mapNotNull { try { PathRule(it) } catch (_: Exception) { null } } ?: emptyList()
        synchronized(pathCache) { pathCache[host] = v }
        return v
    }

    /**
     * 경로 규칙으로 막을지 (||host/경로) — 호스트 규칙으로 못 막은 요청만
     * 이 묶음의 경로 예외(@@)가 맞으면 막지 않음 ('예외보다 우선(important)' 규칙은 그래도 막음)
     */
    fun pathBlock(q: Query): Boolean {
        if (path == null) return false
        var rs: ArrayList<PathRule>? = null
        for (s in q.sx) {
            val r = pathRules(s)
            if (r.isNotEmpty()) (rs ?: ArrayList<PathRule>().also { rs = it }).addAll(r)
        }
        val all = rs ?: return false
        var hit = false
        for (r in all) {
            if (r.block && r.applies(q) && match(r.pat, q.rest)) {
                if (r.important) return true
                hit = true
            }
        }
        if (!hit) return false
        for (r in all) if (!r.block && r.applies(q) && match(r.pat, q.rest)) return false
        return true
    }

    /** 이 사이트의 확장 숨김 규칙 줄 ('h|r\t선택자' · 's\t선택자\t스타일') */
    fun procRules(pageHost: String, out: MutableList<String>) {
        val c = proc ?: return
        for (k in cosmKeys(pageHost)) {
            val v = lookup(c, k) ?: continue
            for (l in v.split('\n')) if (l.isNotEmpty()) out.add(l)
        }
    }

    /** 요청을 막을지 — 본 문서(주 프레임)는 부르지 않음 */
    fun shouldBlock(reqHost: String, pageHost: String?, strict: Boolean = false): Boolean = shouldBlock(Query(reqHost, pageHost), strict)

    fun shouldBlock(q: Query, strict: Boolean = false): Boolean {
        if (block == null) return false
        var hit = anyHas(block, q.hs)
        // 강력 차단: '다른 사이트에서만' 규칙을 같은 사이트 요청에도
        if (!hit && q.pageHost != null && (strict || q.third)) hit = anyHas(block3p, q.hs)
        if (!hit) return false
        if (anyHas(allow, q.hs)) return false
        if (q.pageHost != null && allowOn != null && allowOn.limit() > 0) {
            for (s in q.sx) for (p in q.ps) if (has(allowOn, hash("$s|$p"))) return false
        }
        return true
    }

    /** 목록에 오른 호스트인지 (위험 사이트 표: 자신·상위 도메인이 차단에 있고 예외가 아님) */
    fun listed(host: String): Boolean {
        if (block == null) return false
        val sx = suffixes(host)
        return sx.any { has(block, hash(it)) } && sx.none { has(allow, hash(it)) }
    }

    /** 이 사이트에 넣을 숨김 CSS (없으면 null) */
    fun css(pageHost: String, sb: StringBuilder = StringBuilder()): String? {
        val c = cosm ?: return null
        val keys = cosmKeys(pageHost)
        val start = sb.length
        for (k in keys + "*") {
            val sels = lookup(c, k) ?: continue
            for (sel in sels.split('\n')) if (sel.isNotEmpty()) sb.append(sel).append("{display:none!important}\n")
        }
        return if (sb.length == start) null else sb.toString()
    }

    private fun lookup(c: ByteBuffer, key: String): String? {
        val b = c.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (b.capacity() < 8 || b.get(0) != 'F'.code.toByte()) return null
        val n = b.getInt(4)
        val target = key.toByteArray(Charsets.UTF_8)
        var lo = 0
        var hi = n - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val start = b.getInt(8 + mid * 4)
            val end = b.getInt(8 + (mid + 1) * 4)
            val cmp = compareKey(b, start, end, target)
            if (cmp == 0) {
                var p = start
                while (p < end && b.get(p) != 0.toByte()) p++
                val bytes = ByteArray(end - p - 1)
                for (i in bytes.indices) bytes[i] = b.get(p + 1 + i)
                return String(bytes, Charsets.UTF_8)
            }
            if (cmp < 0) lo = mid + 1 else hi = mid - 1
        }
        return null
    }

    /** 항목 키(0으로 끝남)와 찾는 키를 바이트 순으로 비교 */
    private fun compareKey(b: ByteBuffer, start: Int, end: Int, t: ByteArray): Int {
        var i = 0
        while (true) {
            val p = start + i
            val kb = if (p < end) b.get(p).toInt() and 0xFF else 0
            val tb = if (i < t.size) t[i].toInt() and 0xFF else 0
            if (kb == 0 && i >= t.size) return 0
            if (kb == 0) return -1
            if (i >= t.size) return 1
            if (kb != tb) return kb - tb
            i++
        }
    }

    companion object {
        /** FNV-1a 64 (UTF-8 바이트) — 주소는 거의 다 영문(퓨니코드)이라 바이트 배열을 만들지 않고 바로 셈 */
        fun hash(s: String): Long {
            var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
            for (i in s.indices) {
                val c = s[i].code
                if (c >= 0x80) return hashUtf8(s)
                h = (h xor c.toLong()) * 0x100000001b3L
            }
            return h
        }

        private fun hashUtf8(s: String): Long {
            var h = -0x340d631b7bdddcdbL
            for (b in s.toByteArray(Charsets.UTF_8)) {
                h = (h xor (b.toLong() and 0xFF)) * 0x100000001b3L
            }
            return h
        }

        private fun anyHas(buf: LongBuffer?, hs: LongArray): Boolean {
            if (buf == null) return false
            for (h in hs) if (has(buf, h)) return true
            return false
        }

        private fun has(buf: LongBuffer?, v: Long): Boolean {
            if (buf == null) return false
            var lo = 0
            var hi = buf.limit() - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val x = buf.get(mid)
                if (x < v) lo = mid + 1 else if (x > v) hi = mid - 1 else return true
            }
            return false
        }

        /** 요청 주소에서 호스트 뒤 부분 (경로·물음표 뒤, 소문자) */
        fun restOf(url: String): String {
            val s = url.indexOf("://")
            if (s < 0) return "/"
            var i = s + 3
            while (i < url.length && url[i] != '/' && url[i] != '?' && url[i] != '#') i++
            var e = url.indexOf('#', i)
            if (e < 0) e = url.length
            val r = url.substring(i, e).lowercase()
            return if (r.isEmpty()) "/" else r
        }

        /** uBO 경로 무늬: '*' 아무 글자들 · '^' 구분 글자(또는 끝) · 끝의 '|' 끝 고정 · 앞은 호스트 바로 뒤에 붙음 */
        fun match(patIn: String, s: String): Boolean {
            val end = patIn.endsWith("|")
            val p = if (end) patIn.dropLast(1) else patIn
            var pi = 0
            var si = 0
            var star = -1
            var mark = 0
            while (si < s.length) {
                if (pi < p.length && p[pi] == '*') { star = pi++; mark = si; continue }
                if (pi < p.length && (if (p[pi] == '^') isSep(s[si]) else p[pi] == s[si])) { pi++; si++; continue }
                if (pi >= p.length && !end) return true
                if (star >= 0) { pi = star + 1; si = ++mark; continue }
                return false
            }
            while (pi < p.length && (p[pi] == '*' || p[pi] == '^')) pi++
            return pi == p.length
        }

        private fun isSep(c: Char) = !(c in 'a'..'z' || c in '0'..'9' || c in 'A'..'Z' || c == '_' || c == '-' || c == '.' || c == '%')

        /** "a.b.example.co.kr" → [a.b.example.co.kr, b.example.co.kr, example.co.kr, co.kr] (최소 두 마디) */
        fun suffixes(host: String): List<String> {
            val out = ArrayList<String>(6)
            var h = host.lowercase().trimEnd('.')
            while (true) {
                out.add(h)
                val i = h.indexOf('.')
                if (i < 0) break
                h = h.substring(i + 1)
                if (!h.contains('.')) break
            }
            return out
        }

        /** 화면 숨김 키: 호스트·상위 도메인 + "google.*" 같은 전체 이름 (PC engine.js와 같은 방식) */
        fun cosmKeys(host: String): List<String> {
            val ks = ArrayList<String>()
            var h = host.lowercase()
            while (true) {
                ks.add(h)
                val p = h.indexOf('.')
                if (p < 0) break
                h = h.substring(p + 1)
            }
            val es = ArrayList<String>()
            for (k in ks) {
                var x = k
                while (true) {
                    val p = x.lastIndexOf('.')
                    if (p < 0) break
                    x = x.substring(0, p)
                    es.add("$x.*")
                }
            }
            return ks + es
        }
    }
}

/**
 * 방패 묶음 — ads(광고·추적) · annoy(쿠키 동의창·앱으로 보기 띠) · social(SNS 버튼) · strict(강력 차단)
 * 기기에서 새로 만든 표(filesDir/shield)가 APK에 든 것보다 새것이면 그것을 씀
 */
class ShieldSet(
    val ads: Shield,
    private val annoy: Shield?,
    private val social: Shield?,
    private val strict: Shield?,
    /** 내 차단 목록 (사용자가 더한 목록 주소, 기기에서만) */
    private val custom: Shield?,
    /** 주요 사이트용 스크립트릿 읽기 (150KB — 처음 쓸 때 한 번, 시작 화면을 늦추지 않게) */
    private val scriptSrc: () -> String?,
    /** 위험 사이트(피싱·악성) 표 */
    private val bad: Shield?,
    /** 링크 정리 규칙 (ads + annoy) */
    val links: LinkRules?,
    val stamp: Long,
    val fromDevice: Boolean,
) {
    class Opts(val annoy: Boolean, val social: Boolean, val strict: Boolean)

    /** 주요 사이트용 스크립트릿 (없으면 null) */
    val script: String? by lazy { try { scriptSrc() } catch (_: Exception) { null }?.takeIf { it.isNotEmpty() } }

    fun pageAllowed(pageHost: String?) = ads.pageAllowed(pageHost)

    /** 피싱·악성 사이트 목록에 있는지 */
    fun dangerous(host: String): Boolean = bad?.listed(host) == true

    val badReady get() = bad?.ready == true

    fun shouldBlock(reqHost: String, pageHost: String?, o: Opts, url: String = ""): Boolean {
        val q = Shield.Query(reqHost, pageHost)
        q.url = url
        if (ads.shouldBlock(q, o.strict) ||
            (o.strict && strict?.shouldBlock(q, true) == true) ||
            (o.annoy && annoy?.shouldBlock(q) == true) ||
            (o.social && social?.shouldBlock(q) == true) ||
            custom?.shouldBlock(q) == true
        ) return true
        if (url.isEmpty()) return false
        // 호스트로 못 막은 것: 경로 규칙 (||host/ads/ 등 — 한국 사이트 광고는 대개 자기 도메인 경로에 있음)
        return ads.pathBlock(q) ||
            (o.strict && strict?.pathBlock(q) == true) ||
            (o.annoy && annoy?.pathBlock(q) == true) ||
            (o.social && social?.pathBlock(q) == true) ||
            custom?.pathBlock(q) == true
    }

    /** 이 사이트에 돌릴 확장 숨김 규칙 (없으면 빈 목록) */
    fun procRules(pageHost: String, o: Opts): List<String> {
        val out = ArrayList<String>()
        ads.procRules(pageHost, out)
        if (o.annoy) annoy?.procRules(pageHost, out)
        if (o.social) social?.procRules(pageHost, out)
        if (o.strict) strict?.procRules(pageHost, out)
        custom?.procRules(pageHost, out)
        return out.distinct()
    }

    fun css(pageHost: String, o: Opts, extra: List<String>): String? {
        val sb = StringBuilder()
        ads.css(pageHost, sb)
        if (o.annoy) annoy?.css(pageHost, sb)
        if (o.social) social?.css(pageHost, sb)
        custom?.css(pageHost, sb)
        for (sel in extra) sb.append(sel).append("{display:none!important}\n")
        return if (sb.isEmpty()) null else sb.toString()
    }

    companion object {
        val GROUPS = listOf("ads", "annoy", "social", "strict", "bad", "custom")

        fun load(assets: android.content.res.AssetManager, files: java.io.File): ShieldSet {
            val dir = java.io.File(files, ShieldJob.DIR)
            val apkStamp = try { assets.open("shield/stamp").use { String(it.readBytes()).trim().toLong() } } catch (_: Exception) { 0L }
            val devStamp = try { java.io.File(dir, "stamp").readText().trim().toLong() } catch (_: Exception) { 0L }
            val useDev = devStamp > apkStamp
            fun mapFile(f: java.io.File): ByteBuffer? = try {
                java.io.FileInputStream(f).channel.use { it.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, it.size()) }
            } catch (_: Exception) {
                null
            }
            fun mapAsset(name: String): ByteBuffer? = try {
                assets.openFd(name).use { fd ->
                    java.io.FileInputStream(fd.fileDescriptor).channel.use { ch -> ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength) }
                }
            } catch (_: Exception) {
                null
            }
            fun part(g: String, kind: String): ByteBuffer? {
                val f = java.io.File(dir, "$g.$kind.fbs")
                return if (useDev && f.isFile) mapFile(f) ?: mapAsset("shield/$g.$kind.fbs") else mapAsset("shield/$g.$kind.fbs") ?: if (f.isFile) mapFile(f) else null
            }
            fun group(g: String): Shield? {
                val n = part(g, "net")
                val c = part(g, "cosm")
                return if (n == null && c == null) null else Shield(n, c, part(g, "path"), part(g, "proc"))
            }
            val script = {
                val f = java.io.File(dir, "sl.js")
                if (useDev && f.isFile) f.readText() else assets.open("shield/sl.js").use { String(it.readBytes(), Charsets.UTF_8) }
            }
            fun text(name: String): String? = try {
                val f = java.io.File(dir, name)
                if (useDev && f.isFile) f.readText() else assets.open("shield/$name").use { String(it.readBytes(), Charsets.UTF_8) }
            } catch (_: Exception) {
                null
            }
            val customLinks = try { java.io.File(dir, "custom.links.txt").takeIf { it.isFile }?.readText() } catch (_: Exception) { null }
            val links = listOfNotNull(text("ads.links.txt"), text("annoy.links.txt"), customLinks).joinToString("\n").takeIf { it.isNotBlank() }?.let { LinkRules(it) }
            // 위험 사이트 표는 매일 따로 갱신 → 기기 파일이 APK보다 새것이면 그것을
            val badDev = java.io.File(dir, "bad.net.fbs")
            val bad = (if (badDev.isFile && badDev.lastModified() > apkStamp) mapFile(badDev) else null) ?: mapAsset("shield/bad.net.fbs")
            return ShieldSet(
                group("ads") ?: Shield(null, null), group("annoy"), group("social"), group("strict"), group("custom"), script,
                bad?.let { Shield(it, null) }, links, maxOf(apkStamp, devStamp), useDev,
            )
        }
    }
}
