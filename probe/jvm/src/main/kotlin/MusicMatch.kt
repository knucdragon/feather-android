package com.featherx.tube

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.pow

/**
 * 깃털뮤직 노래 맞추기 — 순수 계산 (안드로이드 기능을 안 써서 컴퓨터에서 바로 시험함)
 * 1. pick: 유튜브 뮤직 검색 결과에서 차트 곡과 같은 곡 고르기
 *    (1시간 반복·커버·라이브·노래방·다른 노래를 거르고, 길이가 맞는 원곡을 고름)
 * 2. group: 여러 차트에서 같은 곡 묶기 (제목·가수가 한글/영어로 달라도)
 * 3. points: 깃털뮤직 종합차트 점수
 */
object Match {
    private val NON = Regex("[^\\p{L}\\p{N}]+")
    private val PAREN = Regex("[(\\[（【［]([^)\\]）】］]*)[)\\]）】］]")
    /** 괄호 안이 이런 말이면 다른 이름이 아니라 군더더기 */
    private val NOISE = Regex("(?i)^\\s*(feat|ft\\.|featuring|prod|produced|narr|from |inst|sped|slowed|remaster|explicit|clean|bonus|with )")
    private val TAIL = Regex("(?i)\\s[-–]\\s(from|remaster|feat|live|radio edit|single version|original|bonus|prod).*$")
    private val SPLIT = Regex("\\s*(?:,|&|/|、|＆|\\s[xX×]\\s|\\s(?:feat\\.?|ft\\.|featuring|with|and)\\s)\\s*")

    fun norm(s: String): String = NON.replace(Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(), "")

    /** 제목 열쇠: 괄호 밖 본제목, 괄호 안 다른 이름(영문 제목 등), 둘 다 붙인 것 — (feat.)·(Prod.) 따위는 뺌 */
    fun titleKeys(t: String): Set<String> {
        val s = TAIL.replace(t.replace('\u00a0', ' '), "")
        val inner = ArrayList<String>()
        val main = PAREN.replace(s) { m ->
            val x = m.groupValues[1]
            if (!NOISE.containsMatchIn(x)) inner += x
            " "
        }
        val out = LinkedHashSet<String>()
        norm(main).takeIf { it.isNotEmpty() }?.let { out += it }
        inner.forEach { x -> norm(x).takeIf { it.length >= 2 }?.let { out += it } }
        if (inner.isNotEmpty()) norm(main + " " + inner.joinToString(" ")).takeIf { it.isNotEmpty() }?.let { out += it }
        if (out.isEmpty()) norm(s).takeIf { it.isNotEmpty() }?.let { out += it }
        return out
    }

    /** 가수 열쇠: 여러 명은 , & / x feat 로 나누고 '아일릿(ILLIT)'은 둘 다 ('(여자)아이들'처럼 앞 괄호는 이름 일부) */
    fun artistKeys(a: String): Set<String> {
        val s = a.replace('\u00a0', ' ')
            .replace(Regex("(?i)\\s*-\\s*topic\\s*$"), "")
            .replace(Regex("(?i)\\s*(vevo|official)\\s*$"), "")
        val out = LinkedHashSet<String>()
        for (part in s.split(SPLIT)) {
            val p = part.trim()
            if (p.isEmpty()) continue
            val main = PAREN.replace(p) { m ->
                if (m.range.first > 0) norm(m.groupValues[1]).takeIf { it.isNotEmpty() }?.let { out += it }
                if (m.range.first == 0) m.groupValues[1] else " "
            }
            norm(main).takeIf { it.isNotEmpty() }?.let { out += it }
        }
        return out
    }

    /** 두 글자씩 겹치는 정도 (0~1) */
    fun dice(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0
        val m = HashMap<String, Int>()
        for (i in 0 until a.length - 1) {
            val k = a.substring(i, i + 2)
            m[k] = (m[k] ?: 0) + 1
        }
        var hit = 0
        for (i in 0 until b.length - 1) {
            val k = b.substring(i, i + 2)
            val n = m[k] ?: 0
            if (n > 0) {
                hit++
                m[k] = n - 1
            }
        }
        return 2.0 * hit / (a.length + b.length - 2)
    }

    fun titleSim(a: Set<String>, b: Set<String>): Double {
        var best = 0.0
        for (x in a) for (y in b) {
            if (x == y) return 1.0
            val s = if (x.length <= y.length) x else y
            val l = if (s === x) y else x
            if (s.length >= 2 && l.contains(s)) best = maxOf(best, 0.5 + 0.5 * s.length / l.length)
            best = maxOf(best, dice(x, y))
        }
        return best
    }

    fun artistSim(a: Set<String>, b: Set<String>): Double {
        var best = 0.0
        for (x in a) for (y in b) {
            if (x == y) return 1.0
            val s = if (x.length <= y.length) x else y
            val l = if (s === x) y else x
            if (s.length >= 3 && l.contains(s)) best = maxOf(best, 0.85)
            if (dice(x, y) >= 0.75) best = maxOf(best, 0.8)
            // 한글 이름 ↔ 영문 이름 (스포티파이는 '최유리'를 'Choi Yu Ree', '한로로'를 'HANRORO'로 씀)
            val (h, e) = when {
                hasHangul(x) && !hasHangul(y) -> x to y
                hasHangul(y) && !hasHangul(x) -> y to x
                else -> continue
            }
            for (r in roman(h)) {
                if (r == e) return 1.0
                if (dice(r, e) >= 0.75) best = maxOf(best, 0.85)
                val sk = skeleton(r)
                if (sk.length >= 3 && sk == skeleton(e)) best = maxOf(best, 0.8)
            }
        }
        return best
    }

    // ── 한글 → 로마자 (국어의 로마자 표기법, 글자 단위 — 이름 맞추기용) ──
    private val CHO = arrayOf("g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h")
    private val JUNG = arrayOf("a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i")
    private val JONG = arrayOf("", "k", "k", "k", "n", "n", "n", "t", "l", "k", "m", "l", "l", "l", "p", "l", "m", "p", "p", "t", "t", "ng", "t", "t", "k", "t", "p", "t")
    /** 흔한 성의 다른 표기 (이→lee, 박→park …) */
    private val SURNAME = mapOf(
        '이' to listOf("lee", "yi", "rhee"), '박' to listOf("park"), '김' to listOf("kim"), '최' to listOf("choi"), '정' to listOf("jung", "jeong"),
        '조' to listOf("cho", "jo"), '강' to listOf("kang"), '윤' to listOf("yoon"), '장' to listOf("jang", "chang"), '임' to listOf("lim", "im"),
        '오' to listOf("oh"), '신' to listOf("shin"), '권' to listOf("kwon"), '황' to listOf("hwang"), '안' to listOf("ahn"), '유' to listOf("yoo", "yu"),
        '노' to listOf("roh", "noh"), '전' to listOf("jeon", "jun"), '문' to listOf("moon"), '손' to listOf("son"), '우' to listOf("woo"), '류' to listOf("ryu", "yoo"),
        '송' to listOf("song"), '홍' to listOf("hong"), '서' to listOf("seo", "suh"), '한' to listOf("han"), '백' to listOf("baek", "paik"), '허' to listOf("heo", "huh"),
        '성' to listOf("sung", "seong"), '차' to listOf("cha"), '주' to listOf("joo", "ju"), '구' to listOf("koo", "gu"), '민' to listOf("min"), '진' to listOf("jin"),
    )

    fun hasHangul(s: String): Boolean = s.any { it in '가'..'힣' }

    fun roman(s: String): List<String> {
        val b = StringBuilder()
        for (c in s) {
            if (c in '가'..'힣') {
                val n = c - '가'
                b.append(CHO[n / 588]).append(JUNG[n % 588 / 28]).append(JONG[n % 28])
            } else {
                b.append(c)
            }
        }
        val base = b.toString()
        val out = arrayListOf(base)
        val first = s.firstOrNull()
        if (first != null && first in '가'..'힣' && s.length in 2..4) {
            val rest = roman(s.substring(1)).first()
            SURNAME[first]?.forEach { out += it + rest }
        }
        return out
    }

    /** 자음 뼈대 ('choeyuri'·'choiyuree' → 'chyr') */
    private fun skeleton(s: String): String = s.filter { it !in "aeiouwy" && it in 'a'..'z' }

    // ── 1. 유튜브 뮤직 검색 결과 고르기 ──
    class Cand(val title: String, val artist: String, val dur: Long, val album: String = "")
    class Pick(val index: Int, val score: Int, val why: String)

    /** (거를 말, 깎을 점수) — 찾는 곡 제목에 없는데 후보에만 있으면 깎음 */
    private val BAD: List<Pair<Regex, Int>> = listOf(
        Regex("(?i)\\d+\\s*(시간|hours?|hrs?)(?![a-z])|\\bone\\s*hour|연속\\s*(듣기|재생)|반복|무한|\\bloop(ed|ing)?\\b") to 100,
        Regex("(?i)playlist|플레이리스트|플리|모음|medley|메들리|full\\s*album|teaser|티저|reaction|리액션|dance\\s*practice|안무|교차편집|stage\\s*mix") to 70,
        Regex("(?i)\\b(inst\\.?|instrumental|karaoke|mr|backing\\s*track)\\b|노래방|반주|멜로디\\s*제거") to 60,
        Regex("(?i)\\bcover\\b|커버|\\bai\\b|원곡") to 60,
        Regex("(?i)\\b(remix|sped\\s*up|speed\\s*up|slowed|reverb|nightcore|8d|lo-?fi|mashup)\\b|리믹스") to 50,
        Regex("(?i)\\b(piano|guitar|acoustic|orchestra|music\\s*box|lullaby|bass)\\b|피아노|어쿠스틱|오르골|자장가|악보") to 45,
        Regex("(?i)\\blive\\b|라이브|직캠|fancam|무대|\\bstage\\b|콘서트|concert|@") to 40,
        Regex("(?i)\\b(english|eng|chinese|japanese|jp|cn|spanish|korean)\\s*(ver|version)") to 35,
        Regex("(?i)\\bver\\.?\\b|version|버전") to 15,
        Regex("(?i)\\blyrics?\\b|가사|해석|sub\\b|traducida|和訳") to 12,
    )

    private fun penalty(want: String, got: String): Int {
        var p = 0
        for ((re, v) in BAD) if (re.containsMatchIn(got) && !re.containsMatchIn(want)) p += v
        return p
    }

    /** 길이 점수: 아는 길이와 맞으면 더하고, 한 시간짜리·너무 짧은 것은 크게 깎음 */
    private fun durScore(got: Long, want: Long): Int {
        if (got <= 0) return 0
        if (got > 900 && (want <= 0 || want < 900)) return -100
        if (got < 45 && (want <= 0 || want >= 45)) return -60
        if (want > 0) {
            val d = abs(got - want)
            return when {
                d <= 3 -> 25
                d <= 8 -> 12
                d <= 20 -> 0
                d <= 45 -> -20
                else -> -60
            }
        }
        return if (got > 600) -30 else 5
    }

    /**
     * 차트 곡(제목·가수·아는 길이)에 맞는 후보 고르기 — 맞는 게 없으면 index = -1
     * 점수 = 제목 55 + 가수 35 + 길이(±) − 거를 말 − 순서 2
     * 받아들임: 50점 이상이고 제목이 절반 넘게 같거나, 제목이 영어/한글로 달라도 가수와 길이(±3초)가 맞을 때
     */
    fun pick(title: String, artist: String, wantDur: Long, cands: List<Cand>): Pick {
        val tk = titleKeys(title)
        val ak = artistKeys(artist)
        var best = Pick(-1, Int.MIN_VALUE, "후보 없음")
        cands.forEachIndexed { i, c ->
            val ts = titleSim(tk, titleKeys(c.title))
            val asim = if (ak.isEmpty()) 0.5 else artistSim(ak, artistKeys(c.artist))
            val ds = durScore(c.dur, wantDur)
            // 거를 말은 후보 제목에서만 (앨범 이름 'I.O.I : LOOP' 같은 것에 걸리지 않게)
            val pen = penalty("$title $artist", c.title)
            val durMatch = wantDur > 0 && c.dur > 0 && abs(c.dur - wantDur) <= 3
            val s = (55 * ts + 35 * asim).toInt() + ds - pen - 2 * i
            val ok = s >= 50 && (ts >= 0.5 || (asim >= 0.8 && durMatch))
            if (ok && s > best.score) best = Pick(i, s, "제목 ${"%.2f".format(ts)} 가수 ${"%.2f".format(asim)} 길이 ${c.dur}s(${ds}) 감점 $pen")
        }
        return best
    }

    /**
     * 동영상 제목 다듬기 (유튜브 차트에 노래 대신 뮤직비디오·방송 영상이 오를 때)
     * '🎤진영&최유리 - 생각을 멈추다 보면 | 들어봐!…' → ('생각을 멈추다 보면', '진영&최유리')
     */
    fun videoTitle(title: String, channel: String): Pair<String, String> {
        if (!Regex("\\s[-–]\\s|\\[|[|｜]|(?i)\\bm/?v\\b|official").containsMatchIn(title)) return title to channel
        var t = title.replace(Regex("^[^\\p{L}\\p{N}\\[(]+"), "")
        t = t.replace(Regex("(?i)\\[(mv|m/v|official[^]]*|special[^]]*|가사[^]]*|lyrics?[^]]*|4k|hd|live[^]]*)]"), " ")
            .replace(Regex("(?i)\\((official[^)]*|m/?v|music video|lyrics?[^)]*|audio|visualizer)\\)"), " ")
            .replace(Regex("(?i)\\b(official (music )?video|official audio)\\b"), " ")
            .replace(Regex("\\s*[|｜].*$"), "")
            .trim()
        var a = channel
        val dash = Regex("\\s[-–]\\s").find(t)
        if (dash != null && dash.range.first in 1..40) {
            a = t.substring(0, dash.range.first).trim()
            t = t.substring(dash.range.last + 1).trim()
        }
        return t.replace(Regex("\\s+"), " ").trim().ifEmpty { title } to a
    }

    // ── 2. 여러 차트에서 같은 곡 묶기 ──
    class Item(val src: String, val rank: Int, val title: String, val artist: String, val dur: Long, val tag: Any? = null) {
        val tk = titleKeys(title)
        val ak = artistKeys(artist)
    }

    class Group {
        val items = LinkedHashMap<String, Item>()
        val tk = LinkedHashSet<String>()
        val ak = LinkedHashSet<String>()
        var dur = -1L
        var score = 0.0
    }

    /**
     * lists: 차트별 곡 목록 (국내 차트를 앞에 — 한글 제목·가수 이름이 먼저 자리 잡게)
     * 같은 곡으로 보는 경우
     *  ① 제목 열쇠가 같고 가수도 같음
     *  ② 제목 열쇠가 같고, 그 제목인 곡이 하나뿐 (가수 이름만 한글/영어로 다를 때)
     *  ③ 가수가 같고 길이가 ±2초 (제목만 한글/영어로 다를 때 — '체포하겠어'·'You're Under Arrest')
     */
    fun group(lists: List<List<Item>>): List<Group> {
        val groups = ArrayList<Group>()
        val byTitle = HashMap<String, ArrayList<Group>>()
        for (list in lists) {
            // 같은 차트 안에서 제목이 겹치면 ②를 쓰지 않음
            val dup = HashMap<String, Int>()
            list.forEach { it.tk.forEach { k -> dup[k] = (dup[k] ?: 0) + 1 } }
            for (item in list) {
                fun free(g: Group) = !g.items.containsKey(item.src)
                val same = item.tk.flatMap { byTitle[it].orEmpty() }.distinct()
                val match = same.filter { artistSim(item.ak, it.ak) >= 0.8 }
                // 같은 차트에 같은 곡이 두 번 (유튜브 차트의 다른 영상) → 하나만 셈
                if (match.isNotEmpty() && match.none { free(it) }) continue
                var g = match.firstOrNull { free(it) }
                if (g == null) {
                    val strong = item.tk.filter { it.length >= 3 && (dup[it] ?: 0) <= 1 }
                    val one = strong.flatMap { byTitle[it].orEmpty() }.distinct()
                    if (one.size == 1 && free(one[0])) g = one[0]
                }
                // ③은 한쪽 제목만 한글일 때만 (같은 가수의 한글 제목 두 곡이 길이가 비슷해 묶이지 않게)
                if (g == null && item.dur > 0) {
                    val hangul = item.tk.any { hasHangul(it) }
                    g = groups.firstOrNull {
                        free(it) && it.dur > 0 && abs(it.dur - item.dur) <= 2 && it.tk.any { k -> hasHangul(k) } != hangul &&
                            artistSim(item.ak, it.ak) >= 0.8
                    }
                }
                if (g == null) {
                    g = Group()
                    groups += g
                }
                g.items[item.src] = item
                g.tk += item.tk
                g.ak += item.ak
                if (g.dur <= 0 && item.dur > 0) g.dur = item.dur
                item.tk.forEach { k -> byTitle.getOrPut(k) { ArrayList() }.let { l -> if (l.none { it === g }) l += g } }
            }
        }
        return groups
    }

    // ── 3. 깃털뮤직 종합차트 점수 ──
    /** 순위 → 점수: 100 × 순위^-0.45 (1위 100, 2위 73, 10위 35, 50위 17, 100위 13) — 스포티파이 한국 일간 재생 수가 순위에 따라 줄어드는 비율 */
    const val ALPHA = 0.45

    fun points(rank: Int): Double = if (rank <= 0) 0.0 else 100.0 * rank.toDouble().pow(-ALPHA)

    /** 차트별 무게 = 월간 이용자 수(만 명, 와이즈앱·리테일 2026.10 · 플로·벅스·애플 뮤직은 추정) */
    val USERS: Map<String, Double> = linkedMapOf(
        "youtube" to 917.0,
        "spotify" to 727.0,
        "melon" to 585.0,
        "genie" to 233.0,
        "flo" to 170.0,
        "apple" to 30.0,
        "bugs" to 27.0,
    )

    /**
     * 종합 점수 = Σ(차트 무게 × 그 차트 순위 점수) ÷ Σ(불러온 차트 무게) → 0~100
     * (못 불러온 차트는 빼고 나머지로 나눔 — 점수 크기가 그대로)
     */
    fun score(groups: List<Group>, loaded: Set<String>): List<Group> {
        val total = USERS.filterKeys { it in loaded }.values.sum().takeIf { it > 0 } ?: return groups
        groups.forEach { g ->
            g.score = g.items.values.sumOf { (USERS[it.src] ?: 0.0) * points(it.rank) } / total
        }
        return groups.sortedWith(compareByDescending<Group> { it.score }.thenByDescending { it.items.size })
    }
}
