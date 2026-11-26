package com.featherx.browser

import org.json.JSONArray

/**
 * 확장 숨김 실행기 (assets/shield/proc.js) — uBO 절차형 숨김의 작은 부분집합
 * 글자(:has-text)·계산된 스타일(:matches-css)로 찾아야 하는 광고 (예: 클래스 이름을 매번 바꾸는 사이트의 파워링크)
 */
object Proc {
    @Volatile private var engine: String? = null

    fun script(a: MainActivity, rules: List<String>): String? {
        val e = engine ?: try {
            a.assets.open("shield/proc.js").use { String(it.readBytes(), Charsets.UTF_8) }.also { engine = it }
        } catch (_: Exception) {
            return null
        }
        return "(" + e.trim() + ")(" + JSONArray(rules).toString() + ");"
    }
}
