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
        val base = "https://firebasestorage.googleapis.com/v0/b/baby-album-b6447.firebasestorage.app/o/feather%2Ffeather-0.3.1.5.apk?alt=media&token=x"
        val j = "{\"versionCode\":301005,\"versionName\":\"0.3.1.5\",\"url\":\"$base\",\"size\":10,\"sha256\":\"ab\",\"notes\":\"고침\"}"
        val u = Updater.parse(j, 300)!!
        assertEquals("0.3.1.5", u.name)
        assertEquals(10L, u.size)
        assertNull(Updater.parse(j, 301005)) // 같은 버전
        assertNull(Updater.parse(j.replace("firebasestorage.googleapis.com", "evil.example.com"), 300)) // 다른 곳 주소
        assertNull(Updater.parse("not json", 300))
    }
}
