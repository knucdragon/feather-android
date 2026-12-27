package com.featherx.tube

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * 깃털뮤직 실시간 라디오 — 방송사가 웹·앱에 내주는 공식 재생 주소(HLS)를 그대로 틂
 * 주소에 붙은 열쇠가 몇 시간 뒤 만료되는 방송(KBS·MBC·SBS·EBS)은 틀 때마다 새로 받음
 * 재생 목록에서는 Vid(id = "radio:방송ID", live = true)로 다룸 — 차트 곡처럼 섞어 담지 않음
 */
object Radio {
    const val PREFIX = "radio:"
    /** 방송 그림 (앱이 직접 그림 — 방송사 로고를 쓰지 않음) */
    const val ART = "radio-art:"

    /** 주소 받는 방법 */
    private const val FIXED = 0
    private const val KBS = 1
    private const val MBC = 2
    private const val SBS = 3
    private const val EBS = 4

    class Station(
        val id: String,
        /** 그림에 크게 쓰는 방송사 이름 */
        val brand: String,
        /** 그림 아래 줄 (채널 이름) */
        val ch: String,
        /** 목록 제목 */
        val name: String,
        val sub: String,
        val group: String,
        val color: Int,
        private val how: Int,
        private val key: String,
    ) {
        internal fun url(): String = when (how) {
            FIXED -> key
            KBS -> kbs(key)
            MBC -> mbc(key)
            SBS -> get("https://apis.sbs.co.kr/play-api/1.0/livestream/$key?protocol=hls&ssl=Y").trim()
            EBS -> ebs()
            else -> ""
        }
    }

    const val G_TBN = "🚗 교통방송"
    const val G_KBS = "📡 KBS"
    const val G_MBC = "📡 MBC"
    const val G_SBS = "📡 SBS"
    const val G_ETC = "📻 그 밖의 방송"
    val GROUPS = listOf(G_TBN, G_KBS, G_MBC, G_SBS, G_ETC)

    private const val C_TBN = 0xFF1E8E5A.toInt()
    private const val C_KBS = 0xFF1F5FBF.toInt()
    private const val C_MBC = 0xFF3B3F8F.toInt()
    private const val C_SBS = 0xFFD35400.toInt()
    private const val C_ETC = 0xFF6B4BA8.toInt()

    private fun tbn(key: String, area: String) = Station(
        "tbn-$key", "TBN", area, "TBN $area 교통방송", "교통 정보 · 음악", G_TBN, C_TBN, FIXED,
        "https://www.tbn.it.kr/$key/myStream/playlist.m3u8",
    )

    val ALL: List<Station> = listOf(
        // 대구·경북·경인을 앞에
        tbn("daegu", "대구"), tbn("kyungbuk", "경북"), tbn("gyeongin", "경인"),
        tbn("busan", "부산"), tbn("ulsan", "울산"), tbn("gyeongnam", "경남"), tbn("gwangju", "광주"),
        tbn("jeonbuk", "전북"), tbn("daejeon", "대전"), tbn("chungbuk", "충북"), tbn("chungnam", "충남"),
        tbn("gangwon", "강원"), tbn("jeju", "제주"),
        Station("kbs-1r", "KBS", "1라디오", "KBS 1라디오", "뉴스 · 시사", G_KBS, C_KBS, KBS, "21"),
        Station("kbs-2r", "KBS", "해피FM", "KBS 2라디오 해피FM", "가요 · 생활 정보", G_KBS, C_KBS, KBS, "22"),
        Station("kbs-1fm", "KBS", "클래식FM", "KBS 1FM", "클래식", G_KBS, C_KBS, KBS, "24"),
        Station("kbs-2fm", "KBS", "쿨FM", "KBS 2FM 쿨FM", "가요 · 팝", G_KBS, C_KBS, KBS, "25"),
        Station("kbs-3r", "KBS", "3라디오", "KBS 3라디오", "사랑의소리", G_KBS, C_KBS, KBS, "23"),
        Station("kbs-hm", "KBS", "한민족", "KBS 한민족방송", "해외 동포 방송", G_KBS, C_KBS, KBS, "26"),
        Station("mbc-sfm", "MBC", "표준FM", "MBC 표준FM", "시사 · 가요", G_MBC, C_MBC, MBC, "sfm"),
        Station("mbc-fm4u", "MBC", "FM4U", "MBC FM4U", "음악", G_MBC, C_MBC, MBC, "mfm"),
        Station("mbc-chm", "MBC", "올댓뮤직", "MBC 올댓뮤직", "음악 전문", G_MBC, C_MBC, MBC, "chm"),
        Station(
            "dgmbc-sfm", "대구MBC", "표준FM", "대구MBC 표준FM", "대구 · 경북", G_MBC, C_MBC, FIXED,
            "https://5ee1ec6f32118.streamlock.net/amradio/am/playlist.m3u8",
        ),
        Station(
            "dgmbc-fm4u", "대구MBC", "FM4U", "대구MBC FM4U", "대구 · 경북", G_MBC, C_MBC, FIXED,
            "https://5ee1ec6f32118.streamlock.net/fmradio/fm/playlist.m3u8",
        ),
        Station("sbs-power", "SBS", "파워FM", "SBS 파워FM", "가요 · 팝", G_SBS, C_SBS, SBS, "powerpc/powerfm"),
        Station("sbs-love", "SBS", "러브FM", "SBS 러브FM", "시사 · 생활", G_SBS, C_SBS, SBS, "lovepc/lovefm"),
        Station("sbs-gorilla", "SBS", "고릴라M", "SBS 고릴라M", "음악 전문", G_SBS, C_SBS, SBS, "sbsdmbpc/sbsdmb"),
        Station(
            "cbs-sfm", "CBS", "표준FM", "CBS 표준FM", "시사 · 교양", G_ETC, C_ETC, FIXED,
            "https://m-aac.cbs.co.kr/mweb_cbs981/_definst_/cbs981.stream/playlist.m3u8",
        ),
        Station(
            "cbs-mfm", "CBS", "음악FM", "CBS 음악FM", "음악", G_ETC, C_ETC, FIXED,
            "https://m-aac.cbs.co.kr/mweb_cbs939/_definst_/cbs939.stream/playlist.m3u8",
        ),
        Station(
            "cbs-daegu", "대구CBS", "표준FM", "대구CBS 표준FM", "대구 · 경북", G_ETC, C_ETC, FIXED,
            "https://m-aac.cbs.co.kr/daegu/_definst_/daegu.stream/playlist.m3u8",
        ),
        Station("ebs-fm", "EBS", "FM", "EBS FM", "교육 · 어학", G_ETC, C_ETC, EBS, ""),
        Station(
            "ytn", "YTN", "라디오", "YTN 라디오", "뉴스", G_ETC, C_ETC, FIXED,
            "https://radiolive.ytn.co.kr/radio/_definst_/20211118_fmlive/playlist.m3u8",
        ),
        Station(
            "gugak", "국악", "방송", "국악방송", "국악", G_ETC, C_ETC, FIXED,
            "https://mgugaklive.nowcdn.co.kr/gugakradio/gugakradio.stream/playlist.m3u8",
        ),
        Station(
            "tbs", "TBS", "FM", "TBS FM", "교통 · 생활", G_ETC, C_ETC, FIXED,
            "https://cdnfm.tbs.seoul.kr/tbs/_definst_/tbs_fm_web_360.smil/playlist.m3u8",
        ),
        Station(
            "ifm", "iFM", "경인방송", "경인방송 iFM", "가요 · 생활", G_ETC, C_ETC, FIXED,
            "https://stream.ifm.kr/live/aod1/playlist.m3u8",
        ),
        Station(
            "bbs", "BBS", "불교방송", "BBS 불교방송", "불교", G_ETC, C_ETC, FIXED,
            "https://bbslive.clouducs.com/bbsradio-mlive/radio.stream/playlist.m3u8",
        ),
        Station(
            "febc", "FEBC", "극동방송", "극동방송", "기독교", G_ETC, C_ETC, FIXED,
            "https://mlive3.febc.net/live5/seoulfm/playlist.m3u8",
        ),
        Station(
            "febc-daegu", "FEBC", "대구", "대구극동방송", "기독교 · 대구", G_ETC, C_ETC, FIXED,
            "https://mlive3.febc.net/live5/daegulive/playlist.m3u8",
        ),
    )

    private val byId = ALL.associateBy { it.id }

    fun isRadio(id: String?): Boolean = id?.startsWith(PREFIX) == true
    fun isRadio(v: Vid?): Boolean = isRadio(v?.id)
    /** 'radio:방송ID' (오토 목록의 'radio:방송ID@fav'처럼 어느 칸에서 골랐는지 붙은 것도) */
    fun of(id: String): Station? = if (!id.startsWith(PREFIX)) null else byId[id.removePrefix(PREFIX).substringBefore('@')]

    fun vid(s: Station): Vid = Vid(id = PREFIX + s.id, title = s.name, channel = s.sub, thumb = ART + s.id, live = true)
    fun vids(group: String? = null): List<Vid> = ALL.filter { group == null || it.group == group }.map { vid(it) }

    /**
     * 말로 찾기 ("KBS 1라디오 틀어 줘", "대구 교통방송", "파워FM") — 방송 이름이 들어 있을 때만 (노래 검색과 헷갈리지 않게)
     * 가장 길게 맞은 방송
     */
    fun match(q: String): Station? {
        val n = norm(q)
        if (n.isEmpty()) return null
        return ALL.flatMap { s -> names(s).map { it to s } }
            .filter { (k, _) -> k.length >= 3 && n.contains(k) }
            .maxByOrNull { it.first.length }?.second
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun names(s: Station): List<String> {
        val l = arrayListOf(norm(s.name), norm(s.brand + s.ch))
        if (s.group == G_TBN) l += listOf(norm(s.ch + "교통방송"), norm("tbn" + s.ch))
        if (s.brand == "KBS" || s.brand == "MBC" || s.brand == "SBS") l += norm(s.ch)
        return l.filter { it.length >= 3 }
    }

    // ── 즐겨찾기 (넣은 순서, '맨 앞으로'로 바꿈) — 폰·오토 라디오 탭 맨 위 ──
    private const val K_FAV = "m_radio_fav"

    private fun favIds(): List<String> = Prefs.str(K_FAV).split(',').filter { byId.containsKey(it) }

    fun favs(): List<Station> = favIds().mapNotNull { byId[it] }

    fun isFav(id: String): Boolean = of(id)?.let { it.id in favIds() } == true

    /** 넣었으면 true (오토 목록도 바로 바뀜) */
    fun toggleFav(id: String): Boolean {
        val s = of(id) ?: return false
        val l = favIds()
        val on = s.id !in l
        Prefs.putStr(K_FAV, (if (on) l + s.id else l - s.id).joinToString(","))
        PlayLog.add(if (on) "라디오 즐겨찾기 넣음: ${s.name}" else "라디오 즐겨찾기 뺌: ${s.name}")
        PlaybackService.refresh?.invoke()
        return on
    }

    fun favFirst(id: String) {
        val s = of(id) ?: return
        Prefs.putStr(K_FAV, (listOf(s.id) + (favIds() - s.id)).joinToString(","))
        PlaybackService.refresh?.invoke()
    }

    // ── 최근 들은 방송 (여섯 개까지, 최근 것부터) ──
    private const val K_RECENT = "m_radio_recent"

    fun recent(): List<Station> = Prefs.str(K_RECENT).split(',').mapNotNull { byId[it] }

    fun touch(id: String) {
        val s = of(id) ?: return
        val cur = Prefs.str(K_RECENT)
        val l = (listOf(s.id) + cur.split(',').filter { it.isNotEmpty() && it != s.id }).take(6).joinToString(",")
        if (l != cur) Prefs.putStr(K_RECENT, l)
    }

    // ── 재생 주소 받기 (바탕 스레드 — 인터넷) ──
    /** 플레이어가 틀 때마다 부름. 못 받으면 IOException (인터넷 문제는 그 예외 그대로) */
    fun resolve(id: String): String {
        val s = of(id) ?: throw IOException("모르는 방송: $id")
        val u = s.url()
        if (!u.startsWith("https://")) throw IOException("방송 주소를 받지 못함: ${s.id}")
        PlayLog.add("라디오 ${s.name} 주소 받음")
        return u
    }

    private fun get(url: String): String {
        val c = Net.open(url, 10_000)
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    }

    /** KBS: 채널 정보에서 라디오용 주소 (보이는 라디오·영상 주소는 건너뜀) */
    private fun kbs(code: String): String {
        val a = JSONObject(get("https://cfpwwwapi.kbs.co.kr/api/v1/landing/live/channel_code/$code")).optJSONArray("channel_item") ?: JSONArray()
        val urls = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .map { it.optString("media_type") to it.optString("service_url") }
            .filter { (_, u) -> u.startsWith("https://") && u.contains(".m3u8") }
        return (urls.firstOrNull { it.first == "radio" } ?: urls.firstOrNull())?.second ?: ""
    }

    /** MBC: 미니(웹 플레이어)가 쓰는 주소 — 주소만 오거나 __aacplay({...}) 형태 */
    private fun mbc(ch: String): String {
        val b = get("https://sminiplay.imbc.com/aacplay.ashx?channel=$ch&protocol=M3U8&agent=webapp&callback=__aacplay").trim()
        if (b.startsWith("https://")) return b
        val j = b.substringAfter('(', "").substringBeforeLast(')', "")
        return if (j.isEmpty()) "" else JSONObject(j).optString("AACLiveURL")
    }

    /** EBS: 온에어 페이지에 박힌 FM 주소 */
    private fun ebs(): String {
        val b = get("https://www.ebs.co.kr/onair?channelCodeString=radio")
        return Regex("""https://liveotu\.ebs\.co\.kr/fm/[^\s"'<>\\]+""").find(b)?.value?.replace("&amp;", "&") ?: ""
    }

    // ── 방송 그림: 방송사 색 바탕에 이름 (오토 목록·재생 화면 공용) ──
    fun art(c: Context, id: String, size: Int): Bitmap? {
        val s = byId[id.removePrefix(ART).substringBefore('?')] ?: return null
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        val r = size / 8f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), lighter(s.color), s.color, android.graphics.Shader.TileMode.CLAMP)
        }
        cv.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), r, r, bg)
        val emo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Ui.emoji(c)
            textSize = size * 0.16f
        }
        cv.drawText(if (s.group == G_TBN) "🚗" else "📻", size * 0.09f, size * 0.24f, emo)
        // LIVE는 왼쪽 위 그림 옆 (오른쪽 위는 폰 화면의 즐겨찾기 별 자리)
        val live = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = 210
            typeface = Ui.title(c)
            textSize = size * 0.085f
        }
        cv.drawText("LIVE", size * 0.29f, size * 0.205f, live)
        val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Ui.title(c)
            textAlign = Paint.Align.CENTER
            textSize = size * (if (s.brand.length <= 3) 0.25f else if (s.brand.length <= 4) 0.2f else 0.16f)
        }
        cv.drawText(s.brand, size / 2f, size * 0.6f, big)
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = 235
            typeface = Ui.titleM(c)
            textAlign = Paint.Align.CENTER
            textSize = size * (if (s.ch.length <= 4) 0.13f else 0.11f)
        }
        cv.drawText(s.ch, size / 2f, size * 0.8f, small)
        return b
    }

    private fun lighter(c: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        hsv[2] = minOf(1f, hsv[2] * 1.35f)
        hsv[1] = hsv[1] * 0.85f
        return Color.HSVToColor(hsv)
    }
}
