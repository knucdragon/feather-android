package com.featherx.tube

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * 깃털뮤직 차트 새로 받기 시점 — 순수 계산 (컴퓨터에서 바로 시험)
 * 사이트가 순위를 바꾸는 때
 * - 멜론·지니·FLO·벅스: 매시 정각
 * - 스포티파이 한국 일간: 하루 단위(UTC)로 집계해 다음 날 UTC 22시 전에 발표 → 한국에서는 하루 반쯤 늦게
 * - 애플 뮤직: 매일 태평양 시각 0시 (한국 오후 4~5시)
 * - 유튜브 뮤직: 매주 일요일 태평양 시각 낮 12시 (한국 월요일 새벽)
 * 앱이 열려 있을 때 차트를 볼 때만 확인함 (뒤에서 몰래 받지 않음)
 */
object ChartClock {
    const val AUTO = 0
    const val HOURLY = 1
    const val DAILY = 2
    const val MANUAL = 3

    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN
    private const val DAY = 24 * HOUR
    val KST: ZoneId = ZoneId.of("Asia/Seoul")
    private val PT: ZoneId = ZoneId.of("America/Los_Angeles")
    private val EVERY_HOUR = setOf("melon", "genie", "flo", "bugs")
    /** 일간 차트: 키즈 모드 동요(멜론 '어린이/태교'·지니 '동요/태교')·멜론 장르(mg…) — 전날 것을 다음 날 낮에 올림 */
    private val DAY_CHARTS: Set<String> = object : AbstractSet<String>() {
        override val size = 0
        override fun iterator(): Iterator<String> = emptyList<String>().iterator()
        override fun contains(element: String) = element == "kmelon" || element == "kgenie" || element.startsWith("mg")
    }

    /**
     * 새로 받을 때인지
     * @param fetched 마지막으로 받은 때 (ms, 0 = 받은 적 없음)
     * @param basis 차트에 적힌 기준 시각 (ms, 0 = 모름)
     * @param saver 모바일 데이터에서 아끼기가 켜져 있고 지금 모바일 데이터인지
     */
    fun due(kind: String, mode: Int, saver: Boolean, fetched: Long, basis: Long, now: Long): Boolean {
        if (fetched <= 0) return true
        val since = now - fetched
        // 폰 시계를 뒤로 돌렸으면 다시 받음
        if (since < 0) return mode != MANUAL
        return when (mode) {
            MANUAL -> false
            HOURLY -> since >= (if (saver) 3 * HOUR else HOUR)
            DAILY -> kstDay(now) != kstDay(fetched)
            else -> {
                if (saver && since < 3 * HOUR) return false
                // 사이트가 늦게 올려 같은 순위가 오면 15분 뒤 다시
                if (since < 15 * MIN) return false
                when (kind) {
                    in EVERY_HOUR -> {
                        val b = if (basis > 0) basis else floorHour(fetched)
                        now >= b + HOUR + 5 * MIN
                    }
                    "spotify" -> if (basis > 0) basis < spotifyLatest(now) && since >= HOUR else since >= 6 * HOUR
                    "apple" -> ptDay(now - 30 * MIN) != ptDay(fetched - 30 * MIN)
                    "youtube" -> fetched < youtubeLatest(now)
                    // 어제 것까지 받았으면 날짜가 바뀔 때까지 쉼, 그보다 묵었으면 3시간마다 다시 봄
                    in DAY_CHARTS -> if (basis > 0 && basis >= kstMidnight(now) - DAY) since >= DAY else since >= 3 * HOUR
                    else -> since >= 30 * MIN
                }
            }
        }
    }

    private fun kstMidnight(t: Long): Long = kstDay(t).atStartOfDay(KST).toInstant().toEpochMilli()

    private fun kstDay(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(KST).toLocalDate()
    private fun ptDay(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(PT).toLocalDate()
    private fun floorHour(t: Long): Long = t - Math.floorMod(t, HOUR)

    /** 지금쯤 나와 있을 스포티파이 일간 차트 날짜 (UTC 0시, ms) — 하루치를 다음 날 UTC 22시 전에 올림 */
    fun spotifyLatest(now: Long): Long =
        Instant.ofEpochMilli(now - 22 * HOUR).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** 가장 최근 유튜브 주간 차트 갱신 (일요일 태평양 시각 12시 + 여유 30분, ms) */
    fun youtubeLatest(now: Long): Long {
        val t = Instant.ofEpochMilli(now).atZone(PT)
        var b = t.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)).truncatedTo(ChronoUnit.DAYS).withHour(12).withMinute(30)
        if (b.isAfter(t)) b = b.minusWeeks(1)
        return b.toInstant().toEpochMilli()
    }

    /** 애플 뮤직 차트가 바뀐 때 (마지막으로 받기 전 태평양 시각 0시, ms) */
    fun appleBasis(fetched: Long): Long = Instant.ofEpochMilli(fetched).atZone(PT).toLocalDate().atStartOfDay(PT).toInstant().toEpochMilli()

    /** 한국 시각 'yyyy.MM.dd'·'HH' → ms */
    fun kst(y: Int, m: Int, d: Int, h: Int): Long = try {
        ZonedDateTime.of(y, m, d, h, 0, 0, 0, KST).toInstant().toEpochMilli()
    } catch (_: Exception) {
        0L
    }

    /** UTC 날짜 → ms */
    fun utcDay(y: Int, m: Int, d: Int): Long = try {
        LocalDate.of(y, m, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    } catch (_: Exception) {
        0L
    }

    /** 화면에 보일 기준 ('22:00 기준', '12월 21일 집계', '12월 22일 주간') */
    fun basisText(kind: String, basis: Long, fetched: Long, now: Long): String {
        if (fetched <= 0) return ""
        return when (kind) {
            in EVERY_HOUR -> {
                val b = Instant.ofEpochMilli(if (basis > 0) basis else floorHour(fetched)).atZone(KST)
                val today = kstDay(now) == b.toLocalDate()
                (if (today) "" else "${b.monthValue}월 ${b.dayOfMonth}일 ") + "%02d:00 기준".format(b.hour)
            }
            "spotify" -> if (basis > 0) Instant.ofEpochMilli(basis).atZone(ZoneOffset.UTC).let { "${it.monthValue}월 ${it.dayOfMonth}일 집계" } else ""
            "apple" -> ptDay(fetched - 30 * MIN).let { "${it.monthValue}월 ${it.dayOfMonth}일 갱신" }
            "youtube" -> Instant.ofEpochMilli(youtubeLatest(fetched)).atZone(KST).let { "${it.monthValue}월 ${it.dayOfMonth}일 주간" }
            in DAY_CHARTS -> if (basis > 0) Instant.ofEpochMilli(basis).atZone(KST).let { "${it.monthValue}월 ${it.dayOfMonth}일 일간" } else ""
            else -> ""
        }
    }

    /** 종합 화면용 짧은 기준 ('22시', '12/21', '12/21 주간') */
    fun shortText(kind: String, basis: Long, fetched: Long, now: Long): String {
        if (fetched <= 0) return "–"
        return when (kind) {
            in EVERY_HOUR -> {
                val b = Instant.ofEpochMilli(if (basis > 0) basis else floorHour(fetched)).atZone(KST)
                (if (kstDay(now) == b.toLocalDate()) "" else "${b.monthValue}/${b.dayOfMonth} ") + "${b.hour}시"
            }
            "spotify" -> if (basis > 0) Instant.ofEpochMilli(basis).atZone(ZoneOffset.UTC).let { "${it.monthValue}/${it.dayOfMonth}" } else "–"
            "apple" -> ptDay(fetched - 30 * MIN).let { "${it.monthValue}/${it.dayOfMonth}" }
            "youtube" -> Instant.ofEpochMilli(youtubeLatest(fetched)).atZone(KST).let { "${it.monthValue}/${it.dayOfMonth} 주간" }
            in DAY_CHARTS -> if (basis > 0) Instant.ofEpochMilli(basis).atZone(KST).let { "${it.monthValue}/${it.dayOfMonth}" } else "–"
            else -> ""
        }
    }

    /** 받은 지 얼마나 ('방금', '3분 전', '2시간 전', '어제') */
    fun ago(fetched: Long, now: Long): String {
        if (fetched <= 0) return ""
        val s = (now - fetched).coerceAtLeast(0)
        return when {
            s < MIN -> "방금 받음"
            s < HOUR -> "${s / MIN}분 전 받음"
            s < DAY -> "${s / HOUR}시간 전 받음"
            else -> "${s / DAY}일 전 받음"
        }
    }

    /** 아직 새 순위가 없을 때 알릴 말 */
    fun nextText(kind: String): String = when (kind) {
        in EVERY_HOUR -> "매시 정각에 바뀌어요"
        "spotify" -> "하루 한 번 바뀌어요 (한국 시각으로 하루 반쯤 늦게 나와요)"
        "apple" -> "매일 오후 4~5시쯤 바뀌어요"
        "youtube" -> "매주 월요일 새벽에 바뀌어요"
        in DAY_CHARTS -> "하루 한 번 바뀌어요 (전날 순위를 다음 날 올려요)"
        else -> ""
    }
}
