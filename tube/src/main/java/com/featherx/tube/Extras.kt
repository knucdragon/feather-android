package com.featherx.tube

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 건너뛰기 — SponsorBlock (사용자들이 모아 공개한 구간: 광고·인트로·구독 요청 등)
 * 영상 ID를 그대로 보내지 않고 해시 앞 4글자로 묻고 받아서 고름 (어떤 영상을 보는지 서버가 모름)
 */
object Sb {
    class Seg(val start: Long, val end: Long, val cat: String, val uuid: String)

    /** 구간 종류 (보여 줄 이름) */
    val CATS = listOf(
        "sponsor" to "광고(유료 홍보)",
        "selfpromo" to "자기 홍보",
        "interaction" to "구독·좋아요 요청",
        "intro" to "인트로",
        "outro" to "엔딩",
        "preview" to "미리보기·요약",
        "filler" to "잡담",
        "music_offtopic" to "음악 아닌 부분",
    )

    fun name(cat: String) = CATS.firstOrNull { it.first == cat }?.second ?: "구간"

    /** 진행 막대에 칠할 색 */
    fun color(cat: String): Int = when (cat) {
        "sponsor" -> 0xFF00D400.toInt()
        "selfpromo" -> 0xFFFFFF00.toInt()
        "interaction" -> 0xFFCC00FF.toInt()
        "intro" -> 0xFF00FFFF.toInt()
        "outro" -> 0xFF0202ED.toInt()
        "preview" -> 0xFF008FD6.toInt()
        "filler" -> 0xFF7300FF.toInt()
        else -> 0xFFFF9900.toInt()
    }

    private val cache = ConcurrentHashMap<String, List<Seg>>()

    fun cached(id: String): List<Seg>? = cache[id]

    private fun url(id: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }.take(4)
        val cats = JSONArray(CATS.map { it.first }).toString()
        return "https://sponsor.ajay.app/api/skipSegments/$hash?categories=" + URLEncoder.encode(cats, "UTF-8") +
            "&actionTypes=" + URLEncoder.encode("[\"skip\"]", "UTF-8")
    }

    /** 시험용: 같은 해시 앞자리 영상이 몇 개 왔는지 (서버에 닿는지 확인) */
    fun probe(id: String): String = try {
        val t = Net.text(url(id))
        if (t == null) "no-response" else "videos=${JSONArray(t).length()} bytes=${t.length}"
    } catch (e: Exception) {
        "error ${e.message}"
    }

    /** 구간 받기 (다른 스레드에서) — 없으면 빈 목록 (인터넷이 안 돼 못 받았으면 기억하지 않고 다음에 다시) */
    fun load(id: String): List<Seg> {
        cache[id]?.let { return it }
        val out = ArrayList<Seg>()
        try {
            val t = Net.text(url(id))
            // 구간이 하나도 없는 해시는 서버가 404를 줌 → 인터넷이 될 때만 '없음'으로 기억
            if (t == null && !Net.online()) return out
            val a = JSONArray(t ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                if (o.optString("videoID") != id) continue
                val segs = o.optJSONArray("segments") ?: continue
                for (j in 0 until segs.length()) {
                    val s = segs.optJSONObject(j) ?: continue
                    val r = s.optJSONArray("segment") ?: continue
                    val st = (r.optDouble(0, -1.0) * 1000).toLong()
                    val en = (r.optDouble(1, -1.0) * 1000).toLong()
                    if (st < 0 || en <= st + 500) continue
                    out += Seg(st, en, s.optString("category"), s.optString("UUID"))
                }
            }
        } catch (_: Exception) {
        }
        val l = out.sortedBy { it.start }
        cache[id] = l
        return l
    }
}

/**
 * 많이 다시 본 구간 그래프 (유튜브 'Most replayed')
 * 재생 정보 라이브러리가 주지 않아서 유튜브 영상 페이지 정보(next)를 한 번 더 받아 풂 — 플레이어를 처음 건드릴 때만
 */
object Replays {
    /** 구간별 세기 (0~1) — 영상 길이를 고르게 나눈 순서대로, 없으면 빈 배열 */
    class Heat(val starts: LongArray, val ends: LongArray, val score: FloatArray)

    private val cache = ConcurrentHashMap<String, Heat>()
    private val EMPTY = Heat(LongArray(0), LongArray(0), FloatArray(0))

    fun cached(id: String): Heat? = cache[id]

    fun load(id: String): Heat {
        cache[id]?.let { return it }
        val ver = try { YoutubeParsingHelper.getClientVersion() } catch (_: Throwable) { null } ?: "2.20251204.01.00"
        val body = JSONObject()
            .put("context", JSONObject().put("client", JSONObject().put("clientName", "WEB").put("clientVersion", ver).put("hl", "ko").put("gl", "KR")))
            .put("videoId", id)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .toString()
        val text = Net.postJson(
            "https://www.youtube.com/youtubei/v1/next?prettyPrint=false",
            body,
            mapOf("X-YouTube-Client-Name" to "1", "X-YouTube-Client-Version" to ver, "Origin" to "https://www.youtube.com", "Referer" to "https://www.youtube.com/"),
        )
        val m = try { text?.let { parse(JSONObject(it)) } } catch (_: Throwable) { null } ?: EMPTY
        // 받지 못했을 때(null)는 다음에 다시 물어봄, 그래프가 없는 영상은 기억
        if (text != null) cache[id] = m
        return m
    }

    private fun parse(root: JSONObject): Heat? {
        val st = ArrayList<Long>()
        val en = ArrayList<Long>()
        val sc = ArrayList<Float>()
        // 새 형식: macroMarkersListEntity.markersList (markerType HEATMAP) / 옛 형식: heatMarkerRenderer 여러 개
        var done = false
        fun walk(x: Any?, depth: Int) {
            if (depth > 40 || done) return
            when (x) {
                is JSONObject -> {
                    val ml = x.optJSONObject("markersList")
                    if (ml != null && ml.optString("markerType").contains("HEATMAP")) {
                        val ms = ml.optJSONArray("markers")
                        if (ms != null) for (i in 0 until ms.length()) {
                            val o = ms.optJSONObject(i) ?: continue
                            val s = o.optString("startMillis").toLongOrNull() ?: continue
                            val d = o.optString("durationMillis").toLongOrNull() ?: continue
                            st += s
                            en += s + d
                            sc += o.optDouble("intensityScoreNormalized", 0.0).toFloat()
                        }
                        if (st.isNotEmpty()) {
                            done = true
                            return
                        }
                    }
                    val hm = x.optJSONObject("heatMarkerRenderer")
                    if (hm != null) {
                        val s = hm.optString("timeRangeStartMillis").toLongOrNull() ?: hm.optLong("timeRangeStartMillis", -1)
                        val d = hm.optString("markerDurationMillis").toLongOrNull() ?: hm.optLong("markerDurationMillis", -1)
                        if (s >= 0 && d > 0) {
                            st += s
                            en += s + d
                            sc += hm.optDouble("heatMarkerIntensityScoreNormalized", 0.0).toFloat()
                        }
                        return
                    }
                    val keys = x.keys()
                    while (keys.hasNext()) walk(x.opt(keys.next()), depth + 1)
                }
                is JSONArray -> for (i in 0 until x.length()) walk(x.opt(i), depth + 1)
            }
        }
        walk(root, 0)
        if (st.isEmpty()) return null
        val order = st.indices.sortedBy { st[it] }
        return Heat(LongArray(order.size) { st[order[it]] }, LongArray(order.size) { en[order[it]] }, FloatArray(order.size) { sc[order[it]].coerceIn(0f, 1f) })
    }
}

/**
 * 소리 다듬기 — 안드로이드 기본 소리 처리기(DynamicsProcessing, 안드로이드 9+)를 플레이어 소리에만 붙임
 * - 목소리 또렷하게: 웅웅대는 저음은 조금 줄이고 말소리 대역(1~4kHz)을 키움
 * - 소리 크기 고르게: 큰 소리는 눌러 주고 작은 소리는 올림 (+ 찢어지지 않게 막음)
 * 기기에 처리기가 없으면 설정을 숨김
 */
object AudioFx {
    /** 이퀄라이저 미리 맞춤 (150Hz·1k·4k·20k 아래 구간별 dB) */
    val EQ = linkedMapOf(
        "bass" to floatArrayOf(6f, 1f, 0f, 0f),
        "vocal" to floatArrayOf(-2f, 1f, 4f, 1f),
        "treble" to floatArrayOf(0f, 0f, 2f, 5f),
        "night" to floatArrayOf(-2f, 0f, -2f, -4f),
        "car" to floatArrayOf(4f, 0f, 2f, 3f),
    )
    val EQ_NAMES = linkedMapOf("off" to "기본", "bass" to "저음 강조", "vocal" to "목소리 또렷", "treble" to "고음 선명", "night" to "밤에 부드럽게", "car" to "차에서")

    private var dp: DynamicsProcessing? = null
    private var session = 0

    val supported: Boolean by lazy {
        try {
            AudioEffect.queryEffects()?.any { it.type == AudioEffect.EFFECT_TYPE_DYNAMICS_PROCESSING } == true
        } catch (_: Throwable) {
            false
        }
    }

    /** 마지막으로 켜다가 실패했는지 (진단용) */
    var failed: String? = null
        private set

    /** 지금 붙어 있는 설정 (세션·목소리·고르게) — 같으면 다시 붙이지 않음 (소리가 끊기지 않게) */
    private var appliedKey = ""

    fun attach(sessionId: Int) {
        if (sessionId == session && dp != null) return
        session = sessionId
        apply()
    }

    fun release() {
        try { dp?.release() } catch (_: Throwable) {}
        dp = null
        appliedKey = ""
    }

    /** 플레이어를 닫음 → 처리기도 떼고 세션을 잊음 */
    fun detach() {
        release()
        session = 0
    }

    /** 시험용: 이 세션에 처리기를 만들 수 있는지 (바로 풂) */
    fun probe(sessionId: Int): String = try {
        val cfg = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, true, 4, true, 1, false, 0, true).build()
        DynamicsProcessing(0, sessionId, cfg).release()
        "ok"
    } catch (t: Throwable) {
        "${t.javaClass.simpleName}: ${t.message}"
    }

    /** 설정대로 다시 붙임 (메인 스레드) */
    fun apply() {
        val voice = Prefs.voice
        val stable = Prefs.stableVol
        // 깃털뮤직 이퀄라이저 (깃털 튜브는 늘 끔)
        val eqName = if (BuildConfig.MUSIC) Prefs.eq else "off"
        val key = "$session/$voice/$stable/$eqName"
        if (dp != null && key == appliedKey) return
        release()
        if ((!voice && !stable && eqName == "off") || session <= 0 || !supported) return
        try {
            val cut = floatArrayOf(150f, 1000f, 4000f, 20000f)
            val gain = when {
                eqName != "off" -> EQ[eqName] ?: floatArrayOf(0f, 0f, 0f, 0f)
                voice -> floatArrayOf(-4f, 0f, 5f, 1.5f)
                else -> floatArrayOf(0f, 0f, 0f, 0f)
            }
            val eq = DynamicsProcessing.Eq(true, true, cut.size)
            for (i in cut.indices) eq.setBand(i, DynamicsProcessing.EqBand(true, cut[i], gain[i]))
            val mbc = DynamicsProcessing.Mbc(true, stable, 1)
            // 압축: -28dB 넘는 소리는 1/3.5로, 대신 전체를 +8dB (작은 소리가 커짐)
            mbc.setBand(0, DynamicsProcessing.MbcBand(stable, 20000f, 5f, 200f, 3.5f, -28f, 6f, -90f, 1f, 0f, if (stable) 8f else 0f))
            val lim = DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1.5f, 0f)
            val cfg = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2, true, cut.size, true, 1, false, 0, true,
            )
                .setPreEqAllChannelsTo(eq)
                .setMbcAllChannelsTo(mbc)
                .setLimiterAllChannelsTo(lim)
                .build()
            dp = DynamicsProcessing(0, session, cfg).apply { enabled = true }
            appliedKey = key
            failed = null
        } catch (t: Throwable) {
            dp = null
            failed = "${t.javaClass.simpleName}: ${t.message}"
        }
    }
}
