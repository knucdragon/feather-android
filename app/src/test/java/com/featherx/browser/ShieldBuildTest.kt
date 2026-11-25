package com.featherx.browser

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

/** 기기에서 만드는 방패 표가 tools/build_shield.py 출력과 바이트 단위로 같은지 */
class ShieldBuildTest {
    private val res = File("src/test/resources/shield")

    private fun build(out: File): ShieldBuild.Scriptlets {
        val sl = ShieldBuild.Scriptlets(JSONObject(File("src/main/assets/shield/scriptlets.json").readText()))
        for (g in listOf("ads", "annoy")) {
            val ids = ShieldBuild.GROUPS[g]!!.filter { File(res, "lists/$it.txt").isFile }
            ShieldBuild.buildGroup(out, g, ids, if (g == "ads") sl else null) { id, sink ->
                File(res, "lists/$id.txt").readLines().forEach(sink)
                true
            }
        }
        return sl
    }

    @Test
    fun sameAsPython() {
        val out = File.createTempFile("shield", "").apply { delete(); mkdirs() }
        val sl = build(out)
        for (f in listOf("ads.net.fbs", "ads.cosm.fbs", "annoy.net.fbs", "annoy.cosm.fbs")) {
            assertArrayEquals(f, File(res, "expected/$f").readBytes(), File(out, f).readBytes())
        }
        assertEquals(File(res, "expected/sl.js").readText(), sl.code())
    }

    @Test
    fun builtTableWorks() {
        val out = File.createTempFile("shield", "").apply { delete(); mkdirs() }
        build(out)
        val s = Shield(ByteBuffer.wrap(File(out, "ads.net.fbs").readBytes()), ByteBuffer.wrap(File(out, "ads.cosm.fbs").readBytes()))
        assertTrue(s.shouldBlock("ads.example.com", "news.site.com"))
        assertFalse(s.shouldBlock("ads.example.com", "www.example.com")) // 제3자 규칙은 같은 사이트에서 안 막음
        assertTrue(s.shouldBlock("ads.example.com", "www.example.com", strict = true)) // 강력 차단은 막음
        assertFalse(s.shouldBlock("bad.example.com", "a.com")) // 자원 종류 조건 규칙은 건너뜀
        assertTrue(s.pageAllowed("page.example.com"))
        assertFalse(s.pageAllowed("path.example.com"))
        // "~사이트"가 붙은 숨김 규칙은 통째로 건너뜀 (보수적으로)
        assertFalse((s.css("www.example.com") ?: "").contains(".ad{"))
        assertTrue((s.css("www.google.co.kr") ?: "").contains(".ads{display:none"))
    }

    @Test
    fun splitArgs() {
        assertEquals(listOf("set", "a", "1"), ShieldBuild.splitArgs("set, a, 1"))
        assertEquals(listOf("x", "a, b", "c"), ShieldBuild.splitArgs("x, \"a, b\", c"))
        assertEquals(listOf("x", "a,b"), ShieldBuild.splitArgs("x, a\\,b"))
        assertEquals(listOf("nano-stb", "", "1000"), ShieldBuild.splitArgs("nano-stb, , 1000"))
        assertEquals(emptyList<String>(), ShieldBuild.splitArgs("  "))
    }

    @Test
    fun scriptSitesAndIncludes() {
        assertTrue(ShieldBuild.scriptSite("m.youtube.com"))
        assertTrue(ShieldBuild.scriptSite("youtube.*"))
        assertTrue(ShieldBuild.scriptSite("news.naver.com"))
        assertFalse(ShieldBuild.scriptSite("example.com"))
        assertTrue(ShieldBuild.scriptOrigins().contains("https://*.youtube.com"))
        assertTrue(ShieldJob.safeInclude("filters-2024.txt"))
        assertFalse(ShieldJob.safeInclude("../x.txt"))
        assertFalse(ShieldJob.safeInclude("https://evil/x.txt"))
    }

    @Test
    fun jsonStrings() {
        assertEquals("\"a\\\"b\\\\c\\n/\"", ShieldBuild.jstr("a\"b\\c\n/"))
        assertEquals("\"\\u0001한\"", ShieldBuild.jstr("\u0001한"))
    }
}
