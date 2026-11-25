package com.featherx.browser

import org.json.JSONArray
import org.json.JSONObject

/** 첫 화면 바로 가기 (PC ntp.rs와 같은 규칙·같은 저장 형식) */
class Ntp {
    data class Tile(val id: String, var title: String, var url: String)

    val tiles = mutableListOf<Tile>()
    var bg = "gradient"
    var bgFile = ""
    var seeded = false

    fun toJson(): String = JSONObject().apply {
        put("tiles", JSONArray().apply { tiles.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("url", it.url)) } })
        put("bg", bg); put("bg_file", bgFile); put("seeded", seeded)
    }.toString()

    private fun newId(): String {
        var i = tiles.size + 1
        while (true) {
            val id = "t$i"
            if (tiles.none { it.id == id }) return id
            i++
        }
    }

    fun add(title: String, url: String): String? {
        if (!validUrl(url) || tiles.size >= MAX_TILES) return null
        val id = newId()
        tiles.add(Tile(id, if (title.isBlank()) Urls.defaultTitle(url) else cleanTitle(title), url))
        return id
    }

    fun edit(id: String, title: String, url: String): Boolean {
        if (!validUrl(url)) return false
        val t = tiles.firstOrNull { it.id == id } ?: return false
        t.title = if (title.isBlank()) Urls.defaultTitle(url) else cleanTitle(title)
        t.url = url
        return true
    }

    fun remove(id: String): Pair<Tile, Int>? {
        val i = tiles.indexOfFirst { it.id == id }
        if (i < 0) return null
        return Pair(tiles.removeAt(i), i)
    }

    fun restore(t: Tile, at: Int) {
        if (tiles.any { it.id == t.id }) return
        tiles.add(at.coerceIn(0, tiles.size), t)
    }

    fun moveTo(id: String, to: Int): Boolean {
        val i = tiles.indexOfFirst { it.id == id }
        if (i < 0) return false
        val t = tiles.removeAt(i)
        tiles.add(to.coerceIn(0, tiles.size), t)
        return true
    }

    /** 자주 가는 사이트로 채우기 — (주소, 제목, 점수) 점수 높은 순, 사이트당 하나 */
    fun fillFrom(cands: List<Triple<String, String, Int>>, max: Int): Int {
        val hosts = tiles.mapNotNull { Urls.hostOf(it.url)?.removePrefix("www.") }.toMutableSet()
        var added = 0
        for ((url, title, score) in cands.sortedByDescending { it.third }) {
            if (added >= max || tiles.size >= MAX_TILES) break
            if (score < 2 || !validUrl(url)) continue
            val h = Urls.hostOf(url)?.removePrefix("www.") ?: continue
            if (!hosts.add(h)) continue
            val scheme = url.substringBefore("://")
            val root = "$scheme://${Urls.hostOf(url)}/"
            val name = if (url == root && title.isNotBlank()) shortTitle(title) else Urls.defaultTitle(root)
            tiles.add(Tile(newId(), name, root))
            added++
        }
        return added
    }

    companion object {
        const val MAX_TILES = 120
        private val COLORS = arrayOf("#3182F6", "#E8590C", "#2B8A3E", "#7048E8", "#C2255C", "#0B7285", "#5F3DC4", "#D9480F", "#1971C2", "#5C940D")

        fun parse(s: String?): Ntp {
            val n = Ntp()
            if (s.isNullOrEmpty()) return n
            try {
                val o = JSONObject(s)
                val a = o.optJSONArray("tiles") ?: JSONArray()
                for (i in 0 until a.length()) {
                    val t = a.optJSONObject(i) ?: continue
                    val url = t.optString("url")
                    if (validUrl(url)) n.tiles.add(Tile(t.optString("id").ifEmpty { "t${i + 1}" }, t.optString("title"), url))
                }
                n.bg = o.optString("bg", "gradient")
                n.bgFile = o.optString("bg_file", "")
                n.seeded = o.optBoolean("seeded", false)
            } catch (_: Exception) {
            }
            return n
        }

        fun validUrl(url: String) = (url.startsWith("https://") || url.startsWith("http://")) && url.length <= 2048 &&
            url.none { it == '\r' || it == '\n' || it == '"' || it == '<' || it == '>' || it == ' ' }

        /** 바로 가기 주소 입력 다듬기 ("naver.com" → "https://naver.com/") */
        fun normalizeInput(input: String): String? {
            val t = input.trim()
            if (t.isEmpty() || t.contains(' ')) return null
            var u = if (t.startsWith("https://") || t.startsWith("http://")) t else "https://$t"
            val rest = u.substringAfter("://")
            val host = rest.split('/', '?', '#').first()
            if (host.isEmpty() || (!host.contains('.') && host != "localhost")) return null
            if (!rest.contains('/')) u = "$u/"
            return if (validUrl(u)) u else null
        }

        fun letterColor(host: String): String {
            var h = 2166136261L
            for (b in host.toByteArray(Charsets.UTF_8)) {
                h = ((h xor (b.toLong() and 0xFF)) * 16777619L) and 0xFFFFFFFFL
            }
            return COLORS[(h % COLORS.size).toInt()]
        }

        fun letter(title: String, url: String): String {
            val c = title.trim().firstOrNull { it.isLetterOrDigit() } ?: Urls.hostOf(url)?.removePrefix("www.")?.firstOrNull() ?: '?'
            return c.uppercase()
        }

        fun cleanTitle(t: String) = t.trim().filter { !it.isISOControl() }.take(60)

        /** 페이지 제목 → 타일 이름 ("나라장터 : 국가종합전자조달" → "나라장터") */
        fun shortTitle(t: String): String {
            val c = cleanTitle(t)
            val cut = c.split(':', '|', '-', '·', '—').first().trim()
            return cut.ifEmpty { c }
        }
    }
}
