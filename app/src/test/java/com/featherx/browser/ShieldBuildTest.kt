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
        for (g in listOf("ads", "annoy", "bad")) {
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
        for (f in listOf("ads.net.fbs", "ads.cosm.fbs", "annoy.net.fbs", "annoy.cosm.fbs", "bad.net.fbs", "ads.links.txt", "annoy.links.txt", "ads.path.fbs", "ads.proc.fbs", "annoy.path.fbs", "annoy.proc.fbs")) {
            assertArrayEquals(f, File(res, "expected/$f").readBytes(), File(out, f).readBytes())
        }
        assertFalse(File(out, "bad.cosm.fbs").exists())
        assertFalse(File(out, "bad.path.fbs").exists())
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

    /** 경로 규칙(||host/경로) · \$badfilter · 확장 숨김 */
    @Test
    fun pathsAndProcedural() {
        val out = File.createTempFile("shield", "").apply { delete(); mkdirs() }
        build(out)
        fun buf(n: String) = ByteBuffer.wrap(File(out, n).readBytes())
        val s = Shield(buf("ads.net.fbs"), buf("ads.cosm.fbs"), buf("ads.path.fbs"), buf("ads.proc.fbs"))
        val set = ShieldSet(s, null, null, null, null, { null }, null, null, 0L, false)
        val o = ShieldSet.Opts(false, false, false)
        fun blocked(url: String, page: String?) = set.shouldBlock(Urls.hostOf(url)!!, page, o, url)
        assertTrue(blocked("https://static.example.kr/modules/ad/v2/power_link.js?x=1", "m.example.kr"))
        assertFalse(blocked("https://static.example.kr/modules/news/v2/list.js", "m.example.kr"))
        assertTrue(blocked("https://img.example.kr/images/ad/b.png", "m.example.kr"))
        assertFalse(blocked("https://img.example.kr/images/ad/ok/b.png", "m.example.kr")) // 경로 예외
        assertTrue(blocked("https://cdn.example.kr/track.js", "www.news.example.kr")) // 그 사이트에서만
        assertFalse(blocked("https://cdn.example.kr/track.js", "other.kr"))
        assertTrue(blocked("https://cdn.example.kr/pix/1.gif", "other.kr")) // 다른 사이트에서만
        assertFalse(blocked("https://cdn.example.kr/pix/1.gif", "www.example.kr"))
        assertFalse(blocked("https://cdn.example.kr/pix/ok/1.gif", "other.kr")) // 예외 (~bad 아닌 곳)
        assertTrue(blocked("https://cdn.example.kr/pix/ok/1.gif", "bad.kr"))
        assertTrue(blocked("https://cdn.example.kr/imp/a.js", "other.kr")) // important는 예외보다 우선
        assertFalse(blocked("https://cdn.example.kr/old/a.js", "other.kr")) // badfilter로 꺼짐
        assertTrue(blocked("https://cdn.example.kr/end.js", "other.kr"))
        assertFalse(blocked("https://cdn.example.kr/end.js?v=2", "other.kr")) // 끝 고정
        assertFalse(blocked("https://cdn.example.kr/red/a.js", "other.kr")) // 리다이렉트 규칙은 건너뜀
        assertFalse(blocked("https://cdn.example.kr/notype/a.png", "other.kr")) // ~종류는 건너뜀
        assertFalse(blocked("https://cdn.example.kr/any.js", "x.example.kr")) // 호스트 전체+종류 조건은 넓히지 않음
        assertTrue(blocked("https://typed.example.kr/a", "y.example.kr"))
        assertFalse(blocked("https://typed.example.kr/a", "z.example.kr"))
        assertFalse(s.shouldBlock("whole.example.kr", "a.kr")) // \$badfilter로 호스트 규칙도 꺼짐
        val pr = set.procRules("m.example.kr", o)
        assertEquals(listOf("h\t.box:has-text(광고)", "r\t.gone", "r\t.pl2:has-text(쿠팡)", "r\tbody div[style] > *[class*=\" \"]:matches-css(padding: /5px/)", "s\tbody\toverflow: auto !important"), pr)
        assertTrue((s.css("m.example.kr") ?: "").contains(".plain{display:none"))
        assertTrue(set.procRules("other.kr", o).isEmpty())
    }

    @Test
    fun badSitesAndLinks() {
        val out = File.createTempFile("shield", "").apply { delete(); mkdirs() }
        build(out)
        val bad = Shield(ByteBuffer.wrap(File(out, "bad.net.fbs").readBytes()), null)
        assertTrue(bad.listed("phish.example.com"))
        assertTrue(bad.listed("login.phish.example.com")) // 하위 도메인도
        assertFalse(bad.listed("safe.phish.example.com")) // 예외
        assertTrue(bad.listed("malware.example.org"))
        assertTrue(bad.listed("evil.example.net"))
        assertTrue(bad.listed("scam.example.biz")) // HaGeZi
        assertFalse(bad.listed("cond.example.com")) // 조건 붙은 규칙은 건너뜀
        assertFalse(bad.listed("script.example.com")) // 본 문서를 막지 않는 규칙
        assertFalse(bad.listed("example.com"))

        val r = LinkRules(File(out, "ads.links.txt").readText())
        LinkClean.rules = r
        try {
            assertEquals("https://a.com/p?x=1", LinkClean.strip("https://a.com/p?x=1&ref_tk=9"))
            assertEquals("https://keep.example.com/p?ref_tk=9", LinkClean.strip("https://keep.example.com/p?ref_tk=9")) // 예외 사이트
            assertEquals("https://shop.example.com/i", LinkClean.strip("https://shop.example.com/i?aff=3"))
            assertEquals("https://other.com/i?aff=3", LinkClean.strip("https://other.com/i?aff=3"))
            assertEquals("https://a.example.com/", LinkClean.strip("https://a.example.com/?campid=1"))
            assertEquals("https://www.example.org/?fbclid=1", LinkClean.strip("https://www.example.org/?fbclid=1")) // 값 없는 예외 = 모두
            assertEquals("https://dest.com/x", LinkClean.clean("https://go.example.net/out?to=https%3A%2F%2Fdest.com%2Fx"))
            val b64 = java.util.Base64.getEncoder().encodeToString("https://dest.com/y".toByteArray())
            assertEquals("https://dest.com/y", LinkClean.clean("https://jump.example.net/abc/r?u=$b64"))
            assertEquals("https://jump.example.net/abc/q?u=$b64", LinkClean.clean("https://jump.example.net/abc/q?u=$b64")) // 패턴이 안 맞음
        } finally {
            LinkClean.rules = null
        }
    }

    @Test
    fun skipPattern() {
        val re = LinkRules.toRegex("jump.example.net/*/r^")
        assertTrue(re.containsMatchIn("https://jump.example.net/a/b/r?u=1"))
        assertTrue(re.containsMatchIn("https://x.jump.example.net/a/r"))
        assertFalse(re.containsMatchIn("https://notjump.example.net/a/r?u=1"))
        assertFalse(re.containsMatchIn("https://jump.example.net/a/rx?u=1"))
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
