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
class Shield(net: ByteBuffer?, private val cosm: ByteBuffer?) {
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

    /** 요청을 막을지 — 본 문서(주 프레임)는 부르지 않음 */
    fun shouldBlock(reqHost: String, pageHost: String?): Boolean {
        if (block == null) return false
        val sx = suffixes(reqHost)
        var hit = sx.any { has(block, hash(it)) }
        if (!hit && pageHost != null && Urls.site(reqHost) != Urls.site(pageHost)) hit = sx.any { has(block3p, hash(it)) }
        if (!hit) return false
        if (sx.any { has(allow, hash(it)) }) return false
        if (pageHost != null) {
            val ps = suffixes(pageHost)
            for (s in sx) for (p in ps) if (has(allowOn, hash("$s|$p"))) return false
        }
        return true
    }

    /** 이 사이트에 넣을 숨김 CSS (없으면 null) */
    fun css(pageHost: String): String? {
        val c = cosm ?: return null
        val keys = cosmKeys(pageHost)
        val sb = StringBuilder()
        for (k in keys + "*") {
            val sels = lookup(c, k) ?: continue
            for (sel in sels.split('\n')) if (sel.isNotEmpty()) sb.append(sel).append("{display:none!important}\n")
        }
        return if (sb.isEmpty()) null else sb.toString()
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
        fun hash(s: String): Long {
            var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
            for (b in s.toByteArray(Charsets.UTF_8)) {
                h = (h xor (b.toLong() and 0xFF)) * 0x100000001b3L
            }
            return h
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
