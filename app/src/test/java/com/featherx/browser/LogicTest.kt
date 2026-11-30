package com.featherx.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class UrlsTest {
    @Test
    fun resolveLikePc() {
        val n = Engine.NAVER
        assertEquals("https://naver.com", Omnibox.resolve("naver.com", n))
        assertEquals("https://search.naver.com/search.naver?query=%EA%B9%83%ED%84%B8", Omnibox.resolve("깃털", n))
        assertEquals("https://search.naver.com/search.naver?query=a%20b", Omnibox.resolve("a b", n))
        assertEquals("http://localhost:8080/x", Omnibox.resolve("localhost:8080/x", n))
        assertEquals("http://192.168.0.1", Omnibox.resolve("192.168.0.1", n))
        assertEquals("https://www.youtube.com/results?search_query=%EC%9D%8C%EC%95%85", Omnibox.resolve("y 음악", n))
        assertEquals("https://feather.internal/settings", Omnibox.resolve("feather://settings", n))
        assertEquals("https://feather.internal/newtab", Omnibox.resolve("feather://", n))
        assertTrue(Omnibox.resolve("javascript:alert(1)", n)!!.startsWith("https://search.naver.com/"))
        assertEquals("https://www.google.com/search?q=1.5", Omnibox.resolve("1.5", Engine.GOOGLE))
        assertEquals("https://한국.kr", Omnibox.resolve("한국.kr", n))
        assertEquals("intent://x#Intent;end", Omnibox.resolve("intent://x#Intent;end", n))
    }

    @Test
    fun hostsAndDisplay() {
        assertEquals("nid.naver.com", Urls.hostOf("https://user:pw@Nid.Naver.com:443/login?x"))
        assertNull(Urls.hostOf("intent://x"))
        assertEquals("naver.com", Urls.display("https://www.naver.com/abc"))
        assertEquals("http://example.com", Urls.display("http://example.com/"))
        assertEquals("", Urls.display(Urls.NEWTAB))
        assertEquals("feather://history", Urls.display("https://feather.internal/history"))
        assertTrue(Urls.isInternal("https://feather.internal"))
        assertFalse(Urls.isInternal("https://feather.internal.evil.com/"))
        assertEquals("history", Urls.internalPage("https://feather.internal/history#x"))
        assertEquals("naver.com", Urls.site("news.naver.com"))
        assertEquals("example.co.kr", Urls.site("a.b.example.co.kr"))
        assertEquals("naver", Urls.defaultTitle("https://www.naver.com/"))
        assertEquals("korea", Urls.defaultTitle("https://www.korea.go.kr/"))
        assertEquals("a b+c", Urls.decode("a+b%2Bc"))
        assertEquals("%EA%B0%80-_.~", Urls.encode("가-_.~"))
        assertEquals("x y", Urls.queryGet("a=1&b=x+y", "b"))
    }
}

class GoogleRouteTest {
    @Test
    fun classify() {
        assertEquals(GoogleNav.SERVICE, GoogleRoute.classify("https://mail.google.com/mail/u/0/"))
        assertEquals(GoogleNav.SERVICE_SIGNIN, GoogleRoute.classify("https://accounts.google.com/ServiceLogin?service=mail"))
        assertEquals(GoogleNav.THIRD_PARTY_OAUTH, GoogleRoute.classify("https://accounts.google.com/o/oauth2/v2/auth?client_id=x"))
        assertEquals(GoogleNav.THIRD_PARTY_OAUTH, GoogleRoute.classify("https://accounts.google.com/v3/signin/identifier?continue=https%3A%2F%2Faccounts.google.com%2Fo%2Foauth2%2Fauth"))
        assertEquals(GoogleNav.NONE, GoogleRoute.classify("https://accounts.google.com/ServiceLogin?passive=1209600"))
        assertEquals(GoogleNav.NONE, GoogleRoute.classify("https://www.google.com/search?q=x"))
    }

    @Test
    fun blocked() {
        assertTrue(GoogleRoute.isBlockedPage("https://accounts.google.com/v3/signin/rejected?continue=https%3A%2F%2Fmail.google.com%2Fmail%2F"))
        assertTrue(GoogleRoute.isBlockedPage("https://accounts.google.com/signin/oauth/error?error=disallowed_useragent"))
        val code = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("\n\u0014disallowed_useragent\u0012x".toByteArray())
        assertTrue(GoogleRoute.isBlockedPage("https://accounts.google.com/signin/oauth/error/v2?authError=$code&client_id=x"))
        assertFalse(GoogleRoute.isBlockedPage("https://accounts.google.com/v3/signin/identifier"))
        assertFalse(GoogleRoute.isBlockedPage("https://example.com/rejected"))
        assertEquals("https://mail.google.com/mail/", GoogleRoute.blockedContinue("https://accounts.google.com/v3/signin/rejected?continue=https%3A%2F%2Fmail.google.com%2Fmail%2F"))
        assertNull(GoogleRoute.blockedContinue("https://accounts.google.com/v3/signin/rejected?continue=https%3A%2F%2Fevil.example%2F"))
    }
}

class NtpTest {
    @Test
    fun tilesLikePc() {
        val n = Ntp()
        assertEquals("t1", n.add("", "https://www.naver.com/"))
        n.add("나라장터", "https://www.g2b.go.kr/")
        assertEquals("naver", n.tiles[0].title)
        assertTrue(n.moveTo("t2", 0))
        assertEquals("나라장터", n.tiles[0].title)
        val (t, at) = n.remove("t2")!!
        n.restore(t, at)
        assertEquals("t2", n.tiles[0].id)
        val again = Ntp.parse(n.toJson())
        assertEquals(2, again.tiles.size)
        assertEquals("https://naver.com/", Ntp.normalizeInput("naver.com"))
        assertNull(Ntp.normalizeInput("a b"))
        assertEquals("네", Ntp.letter("네이버", "https://naver.com/"))
        assertEquals("I", Ntp.letter("", "https://iris.go.kr/"))
        assertEquals(Ntp.letterColor("naver.com"), Ntp.letterColor("naver.com"))
        assertEquals("나라장터", Ntp.shortTitle("나라장터 : 국가종합전자조달"))
        val filled = n.fillFrom(listOf(Triple("https://news.naver.com/x", "뉴스", 9), Triple("https://www.iris.go.kr/", "IRIS", 5), Triple("https://one.example/", "x", 1)), 10)
        assertEquals(2, filled) // 같은 사이트(naver.com 아님: news.naver.com은 다른 호스트) · 점수 1은 제외
    }

    @Test
    fun bookmarks() {
        val b = Bookmarks()
        b.add("A", "https://a.example/")
        b.add("B", "https://b.example/", "일")
        b.add("C", "https://c.example/")
        assertEquals(listOf("일"), b.folders())
        b.move("b3", -1)
        assertEquals("b3", b.items[0].id) // 같은 폴더('') 안에서만 자리 바꿈
        assertTrue(b.find("https://a.example") != null)
        assertEquals(3, Bookmarks.parse(b.toJson()).items.size)
    }
}

class ShieldTest {
    private fun net(block: List<String>, b3p: List<String>, allow: List<String>, allowOn: List<String>, page: List<String>): ByteBuffer {
        val secs = listOf(block, b3p, allow, allowOn, page).map { l -> l.map { Shield.hash(it) }.sorted() }
        val bb = ByteBuffer.allocate(24 + secs.sumOf { it.size } * 8).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("FBS1".toByteArray())
        secs.forEach { bb.putInt(it.size) }
        secs.forEach { s -> s.forEach { bb.putLong(it) } }
        bb.flip()
        return bb
    }

    private fun cosm(map: Map<String, List<String>>): ByteBuffer {
        val keys = map.keys.sortedWith { x, y -> compareBytes(x.toByteArray(), y.toByteArray()) }
        val blobs = keys.map { (it.toByteArray() + byteArrayOf(0) + map[it]!!.joinToString("\n").toByteArray()) }
        val head = 8 + 4 * (blobs.size + 1)
        val bb = ByteBuffer.allocate(head + blobs.sumOf { it.size }).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("FBC1".toByteArray())
        bb.putInt(blobs.size)
        var pos = head
        blobs.forEach { bb.putInt(pos); pos += it.size }
        bb.putInt(pos)
        blobs.forEach { bb.put(it) }
        bb.flip()
        return bb
    }

    private fun compareBytes(x: ByteArray, y: ByteArray): Int {
        for (i in 0 until minOf(x.size, y.size)) {
            val d = (x[i].toInt() and 0xFF) - (y[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return x.size - y.size
    }

    @Test
    fun sameHashAsBuilder() {
        // tools/build_shield.py h64와 같은 값
        assertEquals(-2554661609801288243L, Shield.hash("doubleclick.net"))
        assertEquals(-5885720565773299934L, Shield.hash("naver.com"))
        assertEquals(-1790549080812318858L, Shield.hash("a|b"))
    }

    @Test
    fun blocking() {
        val s = Shield(net(listOf("doubleclick.net", "ads.example.com"), listOf("tracker.example"), listOf("ok.doubleclick.net"), listOf("pub.ads.example.com|news.example.org"), listOf("bank.example")), null)
        assertTrue(s.ready)
        assertTrue(s.shouldBlock("ad.doubleclick.net", "naver.com"))
        assertFalse(s.shouldBlock("ok.doubleclick.net", "naver.com")) // 예외
        assertFalse(s.shouldBlock("naver.com", "naver.com"))
        assertTrue(s.shouldBlock("tracker.example", "naver.com")) // 제3자
        assertFalse(s.shouldBlock("cdn.tracker.example", "www.tracker.example")) // 같은 사이트
        assertTrue(s.shouldBlock("pub.ads.example.com", "other.org"))
        assertFalse(s.shouldBlock("pub.ads.example.com", "www.news.example.org")) // 그 사이트에서만 허용
        assertTrue(s.pageAllowed("www.bank.example"))
        assertFalse(s.pageAllowed("naver.com"))
        assertEquals(listOf("a.b.example.co.kr", "b.example.co.kr", "example.co.kr", "co.kr"), Shield.suffixes("a.b.example.co.kr"))
    }

    /** 빨라진 site()·hash()가 예전 방식(split·UTF-8 바이트)과 같은 답인지 */
    @Test
    fun fastPathsSameAsBefore() {
        val two = setOf("co", "or", "go", "ac", "ne", "re", "pe", "com", "net", "org", "edu", "gov", "mil", "kg", "es", "hs", "ms", "sc")
        fun oldSite(host: String): String {
            val p = host.split('.')
            val n = p.size
            if (n <= 2) return host
            val keep = if (p[n - 1].length == 2 && p[n - 2] in two) 3 else 2
            return p.subList(maxOf(0, n - keep), n).joinToString(".")
        }
        fun oldHash(s: String): Long {
            var h = -0x340d631b7bdddcdbL
            for (b in s.toByteArray(Charsets.UTF_8)) h = (h xor (b.toLong() and 0xFF)) * 0x100000001b3L
            return h
        }
        val hosts = listOf(
            "", ".", "..", "com", ".com", "a.b", "a.b.c", "news.naver.com", "a.b.example.co.kr", "example.co.kr", "co.kr", "x.co.kr",
            "a.go.kr", "www.korea.go.kr", "a..b", "a.b.c.", ".b.c", "abc.com.au", "x.y.z.net.uk", "1.2.3.4", "a.co", "b.ac.kr.", "localhost",
            "한글.한국", "www.네이버.com", "ab.c.d.e.f.g.h", "co.co.co", "ac.ac.ac.ac",
        )
        for (h in hosts) assertEquals("site($h)", oldSite(h), Urls.site(h))
        for (h in hosts + listOf("a|b", "pub.ads.example.com|news.example.org", "é", "日本.jp")) assertEquals("hash($h)", oldHash(h), Shield.hash(h))
        // 요청 하나 계산을 묶음끼리 나눠 써도 같은 결과
        val s = Shield(net(listOf("doubleclick.net"), listOf("tracker.example"), emptyList(), listOf("ad.doubleclick.net|news.example.org"), emptyList()), null)
        val q = Shield.Query("ad.doubleclick.net", "www.news.example.org")
        assertFalse(s.shouldBlock(q))
        assertFalse(s.shouldBlock(q, true))
        val q2 = Shield.Query("cdn.tracker.example", "www.tracker.example")
        assertFalse(s.shouldBlock(q2))
        assertTrue(s.shouldBlock(q2, true)) // 강력 차단은 같은 사이트에도
    }

    /** uBO 경로 무늬 맞추기 */
    @Test
    fun pathPattern() {
        assertTrue(Shield.match("/ads/", "/ads/x.js"))
        assertFalse(Shield.match("/ads/", "/x/ads/x.js")) // 호스트 바로 뒤에 붙음
        assertTrue(Shield.match("/*/ads/", "/x/ads/x.js"))
        assertTrue(Shield.match("/a.js|", "/a.js"))
        assertFalse(Shield.match("/a.js|", "/a.js?v=1"))
        assertTrue(Shield.match("/a.js^", "/a.js?v=1"))
        assertTrue(Shield.match("/a.js^", "/a.js"))
        assertFalse(Shield.match("/a.js^", "/a.jsx"))
        assertTrue(Shield.match("^", "/"))
        assertTrue(Shield.match("/m/*/naver_power_link.", "/m/tpl/v3/naver_power_link.js"))
        assertFalse(Shield.match("/m/*/naver_power_link.", "/m/tpl/v3/naver_power_linkx"))
        assertTrue(Shield.match("/p*q*r", "/pxxqyyrzz"))
        assertFalse(Shield.match("/p*q*r|", "/pxxqyyrzz"))
        assertEquals("/a/b?c=1", Shield.restOf("https://Host.com/A/b?c=1#frag"))
        assertEquals("/", Shield.restOf("https://host.com"))
        assertEquals("?q", Shield.restOf("https://host.com?q"))
    }

    @Test
    fun cosmetic() {
        val s = Shield(null, cosm(mapOf("news.example.com" to listOf(".ad", "#banner"), "google.*" to listOf(".g-ad"), "*" to listOf(".ad_area"))))
        val css = s.css("news.example.com")!!
        assertTrue(css.contains(".ad{display:none!important}") && css.contains("#banner{") && css.contains(".ad_area{"))
        assertTrue(s.css("www.google.co.kr")!!.contains(".g-ad{"))
        assertEquals(".ad_area{display:none!important}\n", s.css("other.example"))
        assertTrue(Shield.cosmKeys("www.google.co.kr").contains("google.*"))
    }
}

class CrashTest {
    @Test
    fun exitKinds() {
        val fg = 100 // IMPORTANCE_FOREGROUND
        val bg = 400 // IMPORTANCE_CACHED 근처 (뒤에 있을 때)
        assertEquals("앱 오류", Crash.exitKind(4, bg))
        assertEquals("웹 엔진·시스템 내부 오류(네이티브)", Crash.exitKind(5, bg))
        assertEquals("응답 없음(ANR)", Crash.exitKind(6, fg))
        // 화면에 있을 때 메모리 부족으로 꺼진 것만 알림 (뒤에서 정리된 것은 정상)
        assertEquals("메모리 부족으로 강제 종료", Crash.exitKind(3, fg))
        assertNull(Crash.exitKind(3, bg))
        // 스스로 종료·사용자가 끈 것·업데이트는 알리지 않음
        assertNull(Crash.exitKind(1, fg))
        assertNull(Crash.exitKind(10, fg))
        assertNull(Crash.exitKind(16, fg))
    }

    @Test
    fun entryFormat() {
        val e = Crash.entry(0L, "앱 오류", "nid.naver.com", "java.lang.IllegalStateException: x\n\tat a.b(C.kt:1)\n\n")
        assertTrue(e.startsWith("■ "))
        assertTrue(e.contains("· 앱 오류 · 사이트 nid.naver.com\n"))
        assertTrue(e.endsWith("(C.kt:1)\n"))
        assertTrue(Crash.entry(0L, "응답 없음(ANR)", null, "x").contains("사이트 -"))
    }
}
