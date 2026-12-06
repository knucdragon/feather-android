package com.featherx.tube

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * 구독 가져오기·내보내기 (로그인 없이)
 * - 구글 테이크아웃: 내 유튜브 구독 목록 (zip 통째로 또는 그 안의 구독정보 csv)
 * - NewPipe 구독 내보내기 json (깃털 튜브 내보내기도 같은 모양 → NewPipe·다른 폰 깃털 튜브와 주고받기)
 */
object SubsIO {
    private val UC = Regex("UC[A-Za-z0-9_-]{22}")

    fun parse(bytes: ByteArray): List<Chan> {
        val head = bytes.take(4).toByteArray()
        if (head.size >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return zip(bytes)
        val text = String(bytes, Charsets.UTF_8).removePrefix("﻿").trim()
        if (text.startsWith("{") || text.startsWith("[")) return json(text)
        return csv(text)
    }

    private fun zip(bytes: ByteArray): List<Chan> {
        val out = ArrayList<Chan>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val n = e.name.lowercase()
                if (!e.isDirectory && (n.endsWith(".csv") || n.endsWith(".json"))) {
                    val data = z.readBytes()
                    // 구독 목록 파일만 (테이크아웃 안의 다른 csv는 건너뜀)
                    if (n.contains("subscri") || n.contains("구독") || n.endsWith(".json")) {
                        out += try { parse(data) } catch (_: Exception) { emptyList() }
                    }
                }
            }
        }
        return out.distinctBy { it.url }
    }

    private fun json(text: String): List<Chan> {
        val arr: JSONArray = if (text.startsWith("[")) JSONArray(text) else JSONObject(text).optJSONArray("subscriptions") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.has("service_id") && o.optInt("service_id", 0) != 0) return@mapNotNull null
            val url = o.optString("url").ifEmpty { o.optString("u") }
            val id = UC.find(url)?.value
            val name = o.optString("name").ifEmpty { o.optString("n") }
            when {
                id != null -> Chan("https://www.youtube.com/channel/$id", name, o.optString("a"))
                url.contains("youtube.com") -> Chan(url, name, o.optString("a"))
                else -> null
            }
        }
    }

    private fun csv(text: String): List<Chan> = text.lineSequence().mapNotNull { line ->
        val cols = split(line)
        val id = cols.firstNotNullOfOrNull { UC.find(it)?.value } ?: return@mapNotNull null
        val name = cols.lastOrNull { it.isNotBlank() && !it.contains("youtube.com") && !UC.matches(it.trim()) }?.trim() ?: ""
        Chan("https://www.youtube.com/channel/$id", name)
    }.distinctBy { it.url }.toList()

    /** 따옴표를 지키는 쉼표 나누기 */
    private fun split(line: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var q = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && q && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == ',' && !q -> { out.add(sb.toString()); sb.setLength(0) }
                else -> sb.append(ch)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }

    /** NewPipe와 같은 모양으로 내보내기 */
    fun export(subs: List<Chan>): String {
        val arr = JSONArray()
        subs.forEach { c -> arr.put(JSONObject().put("service_id", 0).put("url", c.url).put("name", c.name).put("a", c.avatar)) }
        return JSONObject().put("app_version", "gittube").put("app_version_int", 1).put("subscriptions", arr).toString(2)
    }
}
