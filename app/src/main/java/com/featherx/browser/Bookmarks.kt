package com.featherx.browser

import org.json.JSONArray
import org.json.JSONObject

/** 즐겨찾기 — 폴더 이름이 빈 것은 '즐겨찾기' 맨 위 목록 */
class Bookmarks {
    data class Item(val id: String, var title: String, var url: String, var folder: String)

    val items = mutableListOf<Item>()

    fun folders(): List<String> = items.map { it.folder }.filter { it.isNotEmpty() }.distinct()

    fun find(url: String): Item? {
        val k = key(url)
        return items.firstOrNull { key(it.url) == k }
    }

    fun add(title: String, url: String, folder: String = ""): Item? {
        if (!Ntp.validUrl(url)) return null
        find(url)?.let { return it }
        var i = items.size + 1
        while (items.any { it.id == "b$i" }) i++
        val it = Item("b$i", Ntp.cleanTitle(title).ifEmpty { Urls.defaultTitle(url) }, url, folder.trim().take(60))
        items.add(it)
        return it
    }

    fun update(id: String, title: String, url: String, folder: String): Boolean {
        if (!Ntp.validUrl(url)) return false
        val it = items.firstOrNull { b -> b.id == id } ?: return false
        it.title = Ntp.cleanTitle(title).ifEmpty { Urls.defaultTitle(url) }
        it.url = url
        it.folder = folder.trim().take(60)
        return true
    }

    fun remove(id: String) = items.removeAll { it.id == id }

    /** 같은 폴더 안에서 위·아래로 */
    fun move(id: String, delta: Int) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        val f = items[i].folder
        var j = i
        while (true) {
            j += if (delta < 0) -1 else 1
            if (j !in items.indices) return
            if (items[j].folder == f) break
        }
        val t = items[i]; items[i] = items[j]; items[j] = t
    }

    fun toJson(): String = JSONArray().apply {
        items.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("url", it.url).put("folder", it.folder)) }
    }.toString()

    companion object {
        fun key(url: String) = url.trimEnd('/')

        fun parse(s: String?): Bookmarks {
            val b = Bookmarks()
            if (s.isNullOrEmpty()) return b
            try {
                val a = JSONArray(s)
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val url = o.optString("url")
                    if (Ntp.validUrl(url)) b.items.add(Item(o.optString("id").ifEmpty { "b${i + 1}" }, o.optString("title"), url, o.optString("folder")))
                }
            } catch (_: Exception) {
            }
            return b
        }
    }
}
