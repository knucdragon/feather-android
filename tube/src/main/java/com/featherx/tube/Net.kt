package com.featherx.tube

import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/** 인터넷 받기 (앱 기본 부품만 — 따로 라이브러리를 넣지 않음) */
object Net {
    /** 재생 정보를 물을 때 쓰는 PC 브라우저 이름 (NewPipe와 같은 방식) */
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

    private var app: android.content.Context? = null
    /** 앱 문맥 (그림을 직접 그릴 때 글꼴용) */
    val ctx: android.content.Context? get() = app

    fun init(c: android.content.Context) {
        app = c.applicationContext
    }

    /** 인터넷이 되는지 (모르면 된다고 봄) */
    fun online(): Boolean = try {
        val cm = app?.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        cm == null || caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    } catch (_: Throwable) {
        true
    }

    /** 와이파이처럼 데이터 요금이 안 드는 망인지 (모르면 아니라고 봄) */
    fun unmetered(): Boolean = try {
        val cm = app?.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    } catch (_: Throwable) {
        false
    }

    fun open(url: String, timeout: Int = 15_000): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeout
            readTimeout = timeout + 10_000
            setRequestProperty("User-Agent", UA)
        }

    fun bytes(url: String, limit: Int = 8 shl 20): ByteArray? = try {
        val c = open(url)
        try {
            if (c.responseCode !in 200..299) null
            else c.inputStream.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > limit) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            c.disconnect()
        }
    } catch (_: Exception) {
        null
    }

    fun text(url: String): String? = bytes(url, 2 shl 20)?.toString(Charsets.UTF_8)

    /** JSON 보내고 글로 받기 (실패하면 null) */
    fun postJson(url: String, body: String, headers: Map<String, String> = emptyMap(), limit: Int = 6 shl 20): String? = try {
        val c = open(url)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (c.responseCode !in 200..299) null
            else c.inputStream.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > limit) return null
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }
        } finally {
            c.disconnect()
        }
    } catch (_: Exception) {
        null
    }
}

/** NewPipe Extractor가 유튜브에 물을 때 쓰는 통로 */
object NpDownloader : Downloader() {
    override fun execute(request: Request): Response {
        val c = URL(request.url()).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            // 재생 정보·RSS는 늘 새로 (폰에 기억하는 건 썸네일 같은 그림만)
            c.useCaches = false
            c.requestMethod = request.httpMethod()
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", Net.UA)
            request.headers()?.forEach { (k, vs) ->
                if (k != null && vs != null) vs.forEachIndexed { n, v -> if (n == 0) c.setRequestProperty(k, v) else c.addRequestProperty(k, v) }
            }
            val body = request.dataToSend()
            if (body != null) {
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            if (code == 429) throw ReCaptchaException("reCaptcha Challenge requested", request.url())
            val raw: InputStream? = try { if (code >= 400) c.errorStream else c.inputStream } catch (_: Exception) { null }
            val stream = if (raw != null && "gzip".equals(c.contentEncoding, ignoreCase = true)) GZIPInputStream(raw) else raw
            val text = stream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            val headers = HashMap<String, List<String>>()
            c.headerFields?.forEach { (k, v) -> if (k != null && v != null) headers[k] = v }
            return Response(code, c.responseMessage ?: "", headers, text, c.url.toString())
        } finally {
            c.disconnect()
        }
    }
}
