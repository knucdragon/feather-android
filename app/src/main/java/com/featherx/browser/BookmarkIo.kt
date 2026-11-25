package com.featherx.browser

import android.content.Intent
import android.net.Uri

/** 즐겨찾기 내보내기·가져오기 — 다른 브라우저와 같은 HTML 형식 (Netscape Bookmark File) */
object BookmarkIo {
    fun pickExport(a: MainActivity) {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/html")
            .putExtra(Intent.EXTRA_TITLE, "feather-bookmarks.html")
        try {
            @Suppress("DEPRECATION")
            a.startActivityForResult(i, MainActivity.REQ_EXPORT)
        } catch (_: Exception) {
            a.toast("파일을 저장할 앱이 없음")
        }
    }

    fun pickImport(a: MainActivity) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/html")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/html", "application/octet-stream", "text/plain"))
        try {
            @Suppress("DEPRECATION")
            a.startActivityForResult(i, MainActivity.REQ_IMPORT)
        } catch (_: Exception) {
            a.toast("파일을 고를 앱이 없음")
        }
    }

    fun export(a: MainActivity, uri: Uri) {
        val html = toHtml(a.bookmarks.items.map { Triple(it.title, it.url, it.folder) })
        a.io.execute {
            val ok = try {
                a.contentResolver.openOutputStream(uri)?.use { it.write(html.toByteArray(Charsets.UTF_8)) } != null
            } catch (_: Exception) {
                false
            }
            a.ui.post { a.toast(if (ok) "즐겨찾기 ${a.bookmarks.items.size}개를 내보냄" else "내보내지 못함") }
        }
    }

    fun import(a: MainActivity, uri: Uri) {
        a.io.execute {
            val text = try {
                a.contentResolver.openInputStream(uri)?.use { s ->
                    val b = s.readBytes()
                    if (b.size > 8 * 1024 * 1024) null else String(b, Charsets.UTF_8)
                }
            } catch (_: Exception) {
                null
            }
            val items = text?.let { parse(it) } ?: emptyList()
            a.ui.post {
                var n = 0
                for ((title, url, folder) in items) {
                    if (a.bookmarks.find(url) == null && a.bookmarks.add(title, url, folder) != null) n++
                }
                a.saveBookmarks()
                a.sendToPages("bookmarks", PageHost.bmJson(a))
                a.toast(if (items.isEmpty()) "가져올 즐겨찾기를 찾지 못함" else "즐겨찾기 ${n}개를 가져옴")
            }
        }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun toHtml(items: List<Triple<String, String, String>>): String {
        val sb = StringBuilder("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
        val byFolder = items.groupBy { it.third }
        byFolder[""]?.forEach { sb.append("    <DT><A HREF=\"").append(esc(it.second)).append("\">").append(esc(it.first)).append("</A>\n") }
        for ((f, list) in byFolder) {
            if (f.isEmpty()) continue
            sb.append("    <DT><H3>").append(esc(f)).append("</H3>\n    <DL><p>\n")
            list.forEach { sb.append("        <DT><A HREF=\"").append(esc(it.second)).append("\">").append(esc(it.first)).append("</A>\n") }
            sb.append("    </DL><p>\n")
        }
        return sb.append("</DL><p>\n").toString()
    }

    /** (제목, 주소, 폴더) — 한 단계 폴더까지 (더 깊은 폴더는 맨 위 폴더 이름으로) */
    fun parse(html: String): List<Triple<String, String, String>> {
        val out = ArrayList<Triple<String, String, String>>()
        val tok = Regex("(?is)<h3[^>]*>(.*?)</h3>|<a\\s[^>]*href\\s*=\\s*\"([^\"]*)\"[^>]*>(.*?)</a>|</dl>")
        val stack = ArrayList<String>()
        var pendingFolder: String? = null
        for (m in tok.findAll(html)) {
            val v = m.value.lowercase()
            when {
                v.startsWith("<h3") -> { pendingFolder = text(m.groupValues[1]); stack.add(pendingFolder ?: "") }
                v.startsWith("</dl") -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                else -> {
                    val url = text(m.groupValues[2])
                    if (!Ntp.validUrl(url)) continue
                    val title = text(m.groupValues[3]).ifEmpty { Urls.defaultTitle(url) }
                    val folder = stack.firstOrNull { it.isNotEmpty() && it.lowercase() !in TOP } ?: ""
                    out.add(Triple(title.take(200), url, folder.take(60)))
                }
            }
        }
        return out
    }

    /** 다른 브라우저의 맨 위 폴더 이름은 폴더로 치지 않음 */
    private val TOP = setOf("bookmarks bar", "bookmarks toolbar", "즐겨찾기 표시줄", "북마크바", "북마크 바", "other bookmarks", "기타 북마크", "mobile bookmarks", "모바일 북마크", "즐겨찾기", "bookmarks menu")

    /** 태그를 빼고 HTML 문자 참조(&amp; &#39; 등)를 풂 */
    fun text(s: String): String {
        val noTags = s.replace(Regex("<[^>]*>"), "")
        return Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos|nbsp);").replace(noTags) { m ->
            val e = m.groupValues[1]
            when {
                e.startsWith("#x") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
                e == "amp" -> "&"
                e == "lt" -> "<"
                e == "gt" -> ">"
                e == "quot" -> "\""
                e == "apos" -> "'"
                else -> " "
            }
        }.trim()
    }
}
