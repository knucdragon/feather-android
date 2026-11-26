package com.featherx.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 링크 정리 · HTTPS 올리기 · 검색 엔진 · 즐겨찾기 HTML · 읽어 주기 나누기 */
class FeatureTest {
    @Test
    fun stripTrackers() {
        assertEquals("https://a.com/p?id=3", LinkClean.clean("https://a.com/p?id=3&utm_source=x&fbclid=abc"))
        assertEquals("https://a.com/p#top", LinkClean.clean("https://a.com/p?gclid=1#top"))
        assertEquals("https://a.com/p?si=keep", LinkClean.clean("https://a.com/p?si=keep"))
        assertEquals("https://www.youtube.com/watch?v=x", LinkClean.clean("https://www.youtube.com/watch?v=x&si=abc&pp=y"))
        assertEquals("https://a.com/", LinkClean.clean("https://a.com/"))
        assertEquals("https://www.coupang.com/vp/products/1?itemId=2", LinkClean.clean("https://www.coupang.com/vp/products/1?itemId=2&src=1&wTime=5"))
    }

    @Test
    fun bounceAndAmp() {
        assertEquals("https://example.com/a?b=1", LinkClean.clean("https://www.google.com/url?q=https%3A%2F%2Fexample.com%2Fa%3Fb%3D1&sa=D"))
        assertEquals("https://example.com/x", LinkClean.clean("https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2Fx%3Ffbclid%3D1&h=AT"))
        assertEquals("https://example.com/news/1", LinkClean.clean("https://www.google.com/amp/s/example.com/news/1"))
        assertEquals("https://example.com/news/1", LinkClean.clean("https://example-com.cdn.ampproject.org/c/s/example.com/news/1"))
        assertEquals("https://www.youtube.com/watch?v=1", LinkClean.clean("https://www.youtube.com/redirect?q=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D1"))
        assertNull(LinkClean.unbounce("https://www.google.com/search?q=hello"))
    }

    @Test
    fun httpsRules() {
        assertTrue(Https.upgradable("example.com"))
        assertFalse(Https.upgradable("192.168.0.1"))
        assertFalse(Https.upgradable("localhost"))
        assertFalse(Https.upgradable("printer"))
        assertFalse(Https.upgradable("nas.local"))
        assertFalse(Https.upgradable("[::1]"))
    }

    @Test
    fun customEngines() {
        val list = Engines.parse("""[{"name":"쿠팡","kw":"c","url":"https://www.coupang.com/np/search?q=%s"},{"name":"나쁨","kw":"x","url":"http://a/%s"}]""")
        assertEquals(1, list.size)
        assertEquals("https://www.coupang.com/np/search?q=%EC%86%8C%EA%B8%88%EB%B9%B5", Omnibox.resolve("c 소금빵", Engine.NAVER, list))
        assertFalse(CustomEngine.valid("a", "y", "https://a.com/?q=%s")) // 기본 키워드와 겹침
        assertTrue(Engines.toJson(list).contains("coupang"))
    }

    @Test
    fun bookmarkHtml() {
        val html = BookmarkIo.toHtml(listOf(Triple("네이버 & 뉴스", "https://naver.com/", ""), Triple("업무", "https://work.example.com/", "회사")))
        val back = BookmarkIo.parse(html)
        assertEquals(listOf(Triple("네이버 & 뉴스", "https://naver.com/", ""), Triple("업무", "https://work.example.com/", "회사")), back)
        val chrome = "<DL><p><DT><H3>Bookmarks bar</H3><DL><p><DT><A HREF=\"https://a.com/\" ADD_DATE=\"1\">A&#39;s</A><DT><H3>Dev</H3><DL><p>" +
            "<DT><A HREF=\"https://b.com/\">B</A></DL><p></DL><p><DT><A HREF=\"javascript:x\">bad</A></DL>"
        assertEquals(listOf(Triple("A's", "https://a.com/", ""), Triple("B", "https://b.com/", "Dev")), BookmarkIo.parse(chrome))
    }

    @Test
    fun speechChunks() {
        val text = "가나다라마바사. ".repeat(400)
        val parts = Speaker.chunks(text, 500)
        assertTrue(parts.all { it.length <= 500 })
        assertEquals(text.replace(" ", ""), parts.joinToString("").replace(" ", ""))
    }

    @Test
    fun suggestParse() {
        assertEquals(listOf("깃털", "깃털 브라우저"), Suggest.parse("""["깃",["깃털","깃털 브라우저"]]"""))
        assertEquals(listOf("깃털"), Suggest.parse("""{"query":["깃"],"items":[[["깃털"]]]}"""))
    }

    @Test
    fun ytCss() {
        assertEquals("", Inject.ytCss(false, false))
        assertTrue(Inject.ytCss(true, false).contains("ytm-reel-shelf-renderer"))
    }

    @Test
    fun idnDisplay() {
        assertEquals("한국.kr", Urls.display("https://xn--3e0b707e.kr/"))
        assertEquals("깃털.example.com", Urls.display("https://www.xn--7k0by67d.example.com/a"))
        // 키릴 문자로 흉내 낸 주소는 그대로 (xn--)
        assertEquals("xn--80ak6aa92e.com", Urls.display("https://xn--80ak6aa92e.com/"))
        assertTrue(Urls.warnUrl("https://bad.com/a?b=1").startsWith("https://feather.internal/warn?u=https%3A%2F%2Fbad.com"))
    }

    @Test
    fun ssoHosts() {
        assertTrue(Sites.ssoHost("accounts.google.com"))
        assertTrue(Sites.ssoHost("stdpay.inicis.com"))
        assertTrue(Sites.ssoHost("nid.naver.com"))
        assertFalse(Sites.ssoHost("www.naver.com"))
        assertFalse(Sites.ssoHost("evilinicis.com"))
    }

    @Test
    fun customListUrls() {
        assertEquals(listOf("https://a.com/l.txt"), ShieldJob.customUrls("https://a.com/l.txt\nhttp://b.com/x\n\n https://a.com/l.txt "))
    }

    @Test
    fun updateInfo() {
        val base = "https://firebasestorage.googleapis.com/v0/b/feather-updates-b6447/o/feather%2Ffeather-0.3.1.5.apk?alt=media&token=x"
        val j = "{\"versionCode\":301005,\"versionName\":\"0.3.1.5\",\"url\":\"$base\",\"size\":10,\"sha256\":\"ab\",\"notes\":\"고침\"}"
        val u = Updater.parse(j, 300)!!
        assertEquals("0.3.1.5", u.name)
        assertEquals(10L, u.size)
        assertNull(Updater.parse(j, 301005)) // 같은 버전
        assertNull(Updater.parse(j.replace("firebasestorage.googleapis.com", "evil.example.com"), 300)) // 다른 곳 주소
        assertNull(Updater.parse("not json", 300))
    }

    /** QR: 판·길이를 바꿔 가며 만들어 /tmp/qr 에 남김 (OpenCV로 읽어 확인) + 판 고르기·용량 */
    @Test
    fun qrEncode() {
        assertEquals(16, Qr.dataCodewords(1))
        assertEquals(28, Qr.dataCodewords(2))
        assertEquals(2334, Qr.dataCodewords(40)) // 바이트로는 2331자
        val dir = java.io.File("/tmp/qr").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val base = "https://www.example.co.kr/뉴스/기사?id=12345&ref=feather-"
        val lens = listOf(1, 10, 14, 20, 26, 40, 60, 90, 130, 200, 300, 450, 700, 1000, 1500, 2300)
        for ((k, n) in lens.withIndex()) {
            val text = (base + "x".repeat(maxOf(0, n))).take(maxOf(1, n))
            val m = Qr.encode(text, forceMask = if (k % 3 == 0) k % 8 else -1)!!
            val sb = StringBuilder()
            for (row in m) { for (c in row) sb.append(if (c) '1' else '0'); sb.append('\n') }
            java.io.File(dir, "q$k.txt").writeText(sb.toString())
            java.io.File(dir, "q$k.src").writeBytes(text.toByteArray(Charsets.UTF_8))
        }
        // 판마다 한 개씩 (가장 긴 글), 무늬 8가지 돌아가며 + 1판은 무늬 8가지 모두
        var idx = 100
        for (ver in 1..40) {
            val cap = Qr.dataCodewords(ver) - (if (ver <= 9) 2 else 3)
            val text = ("https://example.com/p?q=" + "a1B2-_.~".repeat(400)).take(cap)
            val m = Qr.encode(text, forceMask = ver % 8)!!
            assertEquals("판 $ver", ver * 4 + 17, m.size)
            val sb = StringBuilder()
            for (row in m) { for (c in row) sb.append(if (c) '1' else '0'); sb.append('\n') }
            java.io.File(dir, "q${idx}.txt").writeText(sb.toString())
            java.io.File(dir, "q${idx}.src").writeBytes(text.toByteArray(Charsets.UTF_8))
            idx++
        }
        for (k in 0 until 8) {
            val m = Qr.encode("https://naver.com", forceMask = k)!!
            val sb = StringBuilder()
            for (row in m) { for (c in row) sb.append(if (c) '1' else '0'); sb.append('\n') }
            java.io.File(dir, "q${200 + k}.txt").writeText(sb.toString())
            java.io.File(dir, "q${200 + k}.src").writeText("https://naver.com")
        }
        assertTrue(Qr.encode("a".repeat(2400)) == null)
    }
}
