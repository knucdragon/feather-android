package com.featherx.tube

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.zip.CRC32
import kotlin.math.cos
import kotlin.math.ln

/**
 * 소리로 곡 찾기 — 샤잠 앱이 쓰는 서버에 소리의 '지문'만 보내 곡을 받음
 * - 비공식 통로: 공개된 개발 문서가 없어 샤잠 쪽이 바꾸거나 막으면 못 찾게 됨 (앱의 다른 기능에는 영향 없음)
 * - 소리 자체는 보내지 않음. 지문 만드는 순서는 공개 프로젝트 ShazamIO(MIT)를 따름
 */
object SongFinder {
    const val RATE = 16_000
    const val SECONDS = 12

    class Hit(val title: String, val artist: String, val image: String?, val offsetMs: Long)

    /** 요청이 많다고 잠깐 거절함 (HTTP 429) */
    class Busy : IOException("HTTP 429")

    private class Peak(val pass: Int, val mag: Int, val bin: Int)

    // ── 지문 ──
    private val window = DoubleArray(2048) { 0.5 - 0.5 * cos(2 * Math.PI * (it + 1) / 2049.0) }
    private val cosT = DoubleArray(1024) { cos(2 * Math.PI * it / 2048) }
    private val sinT = DoubleArray(1024) { -kotlin.math.sin(2 * Math.PI * it / 2048) }
    private val rev = IntArray(2048) { Integer.reverse(it) ushr 21 }

    private fun power(ring: ShortArray, start: Int, re: DoubleArray, im: DoubleArray): FloatArray {
        for (i in 0 until 2048) {
            re[rev[i]] = ring[(start + i) and 2047] * window[i]
            im[i] = 0.0
        }
        var len = 2
        while (len <= 2048) {
            val half = len / 2
            val step = 2048 / len
            var i = 0
            while (i < 2048) {
                for (k in 0 until half) {
                    val c = cosT[k * step]
                    val s = sinT[k * step]
                    val b = i + k + half
                    val xr = re[b] * c - im[b] * s
                    val xi = re[b] * s + im[b] * c
                    re[b] = re[i + k] - xr
                    im[b] = im[i + k] - xi
                    re[i + k] += xr
                    im[i + k] += xi
                }
                i += len
            }
            len *= 2
        }
        return FloatArray(1025) { maxOf((re[it] * re[it] + im[it] * im[it]) / (1 shl 17), 1e-10).toFloat() }
    }

    private val NEAR = intArrayOf(-10, -7, -4, -3, 1, 2, 5, 8)
    private val FAR = intArrayOf(-53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249)

    private fun mag(v: Float): Double = ln(maxOf(1.0 / 64, v.toDouble())) * 1477.3 + 6144

    /** 16kHz 한 줄(모노) 소리 → 지문 (12초까지) */
    fun signature(pcm: ShortArray): ByteArray {
        val n = minOf(pcm.size, RATE * SECONDS) / 128 * 128
        val ring = ShortArray(2048)
        val re = DoubleArray(2048)
        val im = DoubleArray(2048)
        val fft = Array(256) { FloatArray(1025) }
        val spread = Array(256) { FloatArray(1025) }
        val bands = Array(3) { ArrayList<Peak>() }
        for (t in 0 until n / 128) {
            for (i in 0 until 128) ring[(t * 128 + i) and 2047] = pcm[t * 128 + i]
            val cur = power(ring, ((t + 1) * 128) and 2047, re, im)
            fft[t and 255] = cur
            // 옆 칸·앞 시간으로 번지게
            val sp = FloatArray(1025) { if (it < 1022) maxOf(cur[it], cur[it + 1], cur[it + 2]) else cur[it] }
            val a = spread[(t - 1) and 255]
            val b = spread[(t - 3) and 255]
            val c = spread[(t - 6) and 255]
            for (i in 0 until 1025) {
                a[i] = maxOf(a[i], sp[i])
                b[i] = maxOf(b[i], a[i])
                c[i] = maxOf(c[i], b[i])
            }
            spread[t and 255] = sp
            val pos = t + 1
            if (pos < 46) continue
            // 둘레보다 큰 봉우리만
            val f = fft[(pos - 46) and 255]
            val g = spread[(pos - 49) and 255]
            for (x in 10 until 1015) {
                val v = f[x]
                if (v < 1f / 64 || v < g[x - 1]) continue
                if (NEAR.any { v <= g[x + it] } || FAR.any { v <= spread[(pos + it) and 255][x - 1] }) continue
                val m = mag(v)
                val before = mag(f[x - 1])
                val after = mag(f[x + 1])
                val d = m * 2 - before - after
                if (d <= 0) continue
                val bin = x * 64 + (after - before) * 32 / d
                val hz = bin * (RATE / 2.0 / 1024 / 64)
                val k = when {
                    hz > 250 && hz < 520 -> 0
                    hz > 520 && hz < 1450 -> 1
                    hz > 1450 && hz < 3500 -> 2
                    else -> continue
                }
                bands[k] += Peak(pos - 46, m.toInt().coerceIn(0, 65535), bin.toInt())
            }
        }
        return encode(bands, n)
    }

    private fun ByteArrayOutputStream.le(v: Long, bytes: Int) {
        for (i in 0 until bytes) write((v ushr (8 * i)).toInt() and 255)
    }

    private fun encode(bands: Array<ArrayList<Peak>>, samples: Int): ByteArray {
        val body = ByteArrayOutputStream()
        bands.forEachIndexed { k, l ->
            if (l.isEmpty()) return@forEachIndexed
            val b = ByteArrayOutputStream()
            var last = 0
            for (p in l) {
                if (p.pass - last >= 255) {
                    b.write(255)
                    b.le(p.pass.toLong(), 4)
                    last = p.pass
                }
                b.write(p.pass - last)
                b.le(p.mag.toLong(), 2)
                b.le(p.bin.toLong(), 2)
                last = p.pass
            }
            body.le(0x60030040L + k, 4)
            body.le(b.size().toLong(), 4)
            b.writeTo(body)
            repeat((4 - b.size() % 4) % 4) { body.write(0) }
        }
        val size = body.size() + 8L
        val rest = ByteArrayOutputStream()
        rest.le(size, 4)
        rest.le(0x94119C00L, 4)
        rest.le(0, 12)
        rest.le(3L shl 27, 4)
        rest.le(0, 8)
        rest.le((samples + RATE * 0.24).toLong(), 4)
        rest.le((15L shl 19) + 0x40000, 4)
        rest.le(0x40000000L, 4)
        rest.le(size, 4)
        body.writeTo(rest)
        val r = rest.toByteArray()
        val out = ByteArrayOutputStream()
        out.le(0xCAFE2580L, 4)
        out.le(CRC32().apply { update(r) }.value, 4)
        out.write(r)
        return out.toByteArray()
    }

    // ── 묻기 (바탕 스레드) ──
    /** 못 찾으면 null, 인터넷 문제·막힘이면 IOException */
    fun ask(pcm: ShortArray): Hit? {
        val n = minOf(pcm.size, RATE * SECONDS) / 128 * 128
        val uri = "data:audio/vnd.shazam.sig;base64," + Base64.getEncoder().encodeToString(signature(pcm))
        val now = System.currentTimeMillis()
        val body = """{"timezone":"Asia/Seoul","signature":{"uri":"$uri","samplems":${n * 1000L / RATE}},"timestamp":$now,"context":{},"geolocation":{}}"""
        fun id() = UUID.randomUUID().toString().uppercase()
        val c = Net.open(
            "https://amp.shazam.com/discovery/v5/ko-KR/KR/android/-/tag/${id()}/${id()}?sync=true&webv3=true&sampling=true" +
                "&connected=&shazamapiversion=v3&sharehub=true&hubv5minorversion=v5.1&hidelb=true&video=v3",
            10_000,
        )
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            System.getProperty("http.agent")?.let { c.setRequestProperty("User-Agent", it) }
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", "*/*")
            c.setRequestProperty("Accept-Language", "ko-KR")
            c.setRequestProperty("X-Shazam-Platform", "IPHONE")
            c.setRequestProperty("X-Shazam-AppVersion", "14.1.0")
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            if (code == 429) throw Busy()
            if (code !in 200..299) throw IOException("HTTP $code")
            return parse(c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) })
        } finally {
            c.disconnect()
        }
    }

    internal fun parse(s: String): Hit? {
        val j = JSONObject(s)
        val t = j.optJSONObject("track") ?: return null
        val title = t.optString("title").trim()
        // 틀린 답 거르기: 진짜 같은 곡이면 빠르기 차이를 시간으로 잰 값과 음높이로 잰 값이 거의 같음 (맞는 답 0.002 이하, 틀린 답 0.03쯤 — 2026.12.31)
        val ms = j.optJSONArray("matches")
        if (ms != null && ms.length() > 0) {
            var best = Double.MAX_VALUE
            for (i in 0 until ms.length()) {
                val m = ms.optJSONObject(i) ?: continue
                best = minOf(best, kotlin.math.abs(m.optDouble("timeskew", 0.0) - m.optDouble("frequencyskew", 0.0)))
            }
            if (best > 0.008) {
                PlayLog.add("곡 찾기: 틀린 답 같아 버림 · $title (어긋남 ${"%.4f".format(best)})")
                return null
            }
        }
        if (title.isEmpty()) return null
        val img = t.optJSONObject("images")?.optString("coverart")?.takeIf { it.startsWith("https://") }
        val off = j.optJSONArray("matches")?.optJSONObject(0)?.optDouble("offset", 0.0) ?: 0.0
        return Hit(title.take(100), t.optString("subtitle").trim().take(100), img, if (off.isNaN()) 0L else (off * 1000).toLong())
    }
}
