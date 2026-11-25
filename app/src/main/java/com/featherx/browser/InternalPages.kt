package com.featherx.browser

import android.content.res.AssetManager
import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream

/**
 * 깃털 내부 화면(https://feather.internal/…) — 인터넷에 나가지 않고 앱 안 파일로 바로 응답
 * PC 깃털의 새 탭·즐겨찾기·방문 기록 화면을 그대로 쓰고, 폰용 손질(android.css·android.js)만 덧붙임
 */
class InternalPages(private val assets: AssetManager, private val files: File) {
    private val htmlCache = HashMap<String, ByteArray>()

    fun serve(uri: Uri): WebResourceResponse {
        val path = uri.path ?: "/"
        return when {
            path == "/" || path == "/newtab" -> html("ui/pages/newtab.html")
            path == "/bookmarks" -> html("ui/pages/bookmarks.html")
            path == "/history" -> html("ui/pages/history.html")
            path == "/settings" -> html("ui/android/settings.html")
            path == "/reader" -> html("ui/android/reader.html", READER_HEADERS)
            path == "/reading" -> html("ui/android/reading.html")
            path == "/warn" -> html("ui/android/warn.html")
            path == "/common.css" -> asset("ui/common.css", "text/css")
            path == "/pages.css" -> asset("ui/pages/pages.css", "text/css")
            path == "/pages.js" -> asset("ui/pages/pages.js", "text/javascript")
            path == "/android.css" -> asset("ui/android/android.css", "text/css")
            path == "/android.js" -> asset("ui/android/android.js", "text/javascript")
            path == "/bridge.js" -> asset("ui/android/bridge.js", "text/javascript")
            path == "/feather.svg" -> asset("ui/feather.svg", "image/svg+xml")
            path.startsWith("/fonts/") && FONT.matches(path.substring(7)) -> asset("ui/fonts/" + path.substring(7), "font/woff2", cache = true)
            path.startsWith("/ntp/icon/") -> icon(path.substring(10))
            path == "/ntp/bg" -> file(File(files, "ntp-bg"), "image/jpeg")
            else -> notFound()
        }
    }

    private fun html(name: String, headers: Map<String, String> = HTML_HEADERS): WebResourceResponse {
        val body = synchronized(htmlCache) {
            htmlCache.getOrPut(name) {
                var s = assets.open(name).use { String(it.readBytes(), Charsets.UTF_8) }
                s = s.replace(
                    "</head>",
                    "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, viewport-fit=cover\">\n" +
                        "<link rel=\"stylesheet\" href=\"/android.css\">\n</head>",
                )
                s = s.replace(
                    "<script src=\"/pages.js\"></script>",
                    "<script src=\"/bridge.js\"></script>\n<script src=\"/pages.js\"></script>\n<script src=\"/android.js\"></script>",
                )
                s.toByteArray(Charsets.UTF_8)
            }
        }
        return WebResourceResponse("text/html", "utf-8", 200, "OK", headers, ByteArrayInputStream(body))
    }

    private fun asset(name: String, mime: String, cache: Boolean = false): WebResourceResponse = try {
        val headers = if (cache) CACHE_HEADERS else NO_CACHE
        WebResourceResponse(mime, if (mime.startsWith("text")) "utf-8" else null, 200, "OK", headers, assets.open(name))
    } catch (_: Exception) {
        notFound()
    }

    private fun icon(name: String): WebResourceResponse {
        if (!name.endsWith(".png")) return notFound()
        val host = name.removeSuffix(".png")
        if (!safeHost(host)) return notFound()
        return file(File(File(files, "icons"), "$host.png"), "image/png")
    }

    private fun file(f: File, mime: String): WebResourceResponse =
        if (f.isFile) WebResourceResponse(mime, null, 200, "OK", NO_CACHE, FileInputStream(f)) else notFound()

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", NO_CACHE, ByteArrayInputStream(ByteArray(0)))

    companion object {
        private val FONT = Regex("^Pretendard-(Regular|SemiBold|Bold)\\.woff2$")
        private val NO_CACHE = mapOf("Cache-Control" to "no-store")
        private val CACHE_HEADERS = mapOf("Cache-Control" to "max-age=31536000, immutable")
        private val HTML_HEADERS = mapOf(
            "Cache-Control" to "no-store",
            "Content-Security-Policy" to "default-src 'self'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; script-src 'self'; connect-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
            "X-Content-Type-Options" to "nosniff",
        )
        /** 읽기 모드: 글 속 그림은 https로 보여 주되 스크립트·틀은 여전히 막음 */
        private val READER_HEADERS = HTML_HEADERS + ("Content-Security-Policy" to
            "default-src 'self'; img-src 'self' data: https:; style-src 'self' 'unsafe-inline'; script-src 'self'; connect-src 'none'; media-src 'none'; frame-src 'none'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")

        fun safeHost(h: String) = h.isNotEmpty() && h.length <= 253 && h.all { it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '-' } &&
            !h.startsWith('.') && !h.contains("..")
    }
}
