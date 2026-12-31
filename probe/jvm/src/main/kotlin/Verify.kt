import com.featherx.tube.Match
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/** 앱과 같은 방식으로 유튜브에 묻는 통로 (Net.kt NpDownloader와 같음) */
object Dl : Downloader() {
    override fun execute(request: Request): Response {
        val c = URL(request.url()).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000; c.useCaches = false
            c.requestMethod = request.httpMethod(); c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0")
            request.headers()?.forEach { (k, vs) -> if (k != null && vs != null) vs.forEachIndexed { n, v -> if (n == 0) c.setRequestProperty(k, v) else c.addRequestProperty(k, v) } }
            val body = request.dataToSend()
            if (body != null) { c.doOutput = true; c.setFixedLengthStreamingMode(body.size); c.outputStream.use { it.write(body) } }
            val code = c.responseCode
            val raw = try { if (code >= 400) c.errorStream else c.inputStream } catch (_: Exception) { null }
            val s = if (raw != null && "gzip".equals(c.contentEncoding, true)) GZIPInputStream(raw) else raw
            val text = s?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            val h = HashMap<String, List<String>>(); c.headerFields?.forEach { (k, v) -> if (k != null && v != null) h[k] = v }
            return Response(code, c.responseMessage ?: "", h, text, c.url.toString())
        } finally { c.disconnect() }
    }
}

class Hit(val id: String, val title: String, val artist: String, val dur: Long)

fun search(q: String, filter: String): List<Hit> = try {
    val yt = ServiceList.YouTube
    SearchInfo.getInfo(yt, yt.searchQHFactory.fromQuery(q, listOf(filter), "")).relatedItems.orEmpty()
        .filterIsInstance<StreamInfoItem>()
        .filter { it.streamType?.name?.contains("LIVE") != true }
        .mapNotNull { s -> Regex("[?&]v=([\\w-]{11})").find(s.url)?.groupValues?.get(1)?.let { Hit(it, s.name ?: "", s.uploaderName ?: "", s.duration) } }
        .filter { filter != "videos" || !it.title.contains("#shorts") }
} catch (e: Exception) { System.err.println("검색 실패 $q: $e"); emptyList() }

fun main(args: Array<String>) {
    if (args.firstOrNull() == "alt") { altMain(File(args[1])); return }
    if (args.firstOrNull() == "cap") { capMain(File(args[1])); return }
    NewPipe.init(Dl, Localization("ko", "KR"), ContentCountry("KR"))
    val tsv = File(args[0])
    val out = File(args[1])
    val lists = LinkedHashMap<String, MutableList<Match.Item>>()
    tsv.forEachLine { l ->
        val c = l.split("\t")
        if (c.size < 5) return@forEachLine
        val (t, a) = if (c[0] == "youtube") Match.videoTitle(c[2], c[3]) else c[2] to c[3]
        lists.getOrPut(c[0]) { ArrayList() } += Match.Item(c[0], c[1].toInt(), t, a, c[4].toLong())
    }
    val order = listOf("melon", "genie", "flo", "bugs", "apple", "spotify", "youtube")
    val groups = Match.score(Match.group(order.mapNotNull { lists[it] }), lists.keys).take(100)
    val show = listOf("melon", "genie", "flo", "bugs", "apple", "spotify", "youtube")
    val sb = StringBuilder("# 깃털 종합 TOP100 곡 찾기 검증 (앱과 같은 Match.pick · NewPipe 유튜브 뮤직 검색, 한국)\n\n")
    sb.append("불러온 차트: ${lists.keys.joinToString()} · 곡 수 ${lists.mapValues { it.value.size }}\n\n")
    sb.append("| 순위 | 점수 | 차트 곡 | 기대 길이 | 고른 곡 | 길이 | 판정 |\n|---|---|---|---|---|---|---|\n")
    var ok = 0; var warn = 0; var miss = 0; var direct = 0
    groups.forEachIndexed { i, g ->
        val first = show.firstNotNullOf { g.items[it] }
        val ranks = order.filter { g.items[it] != null }.joinToString(" ") { "${it.take(2)}${g.items[it]!!.rank}" }
        val dur = listOf("flo", "spotify").firstNotNullOfOrNull { k -> g.items[k]?.dur?.takeIf { it > 0 } } ?: -1L
        if (g.items.size == 1 && g.items.containsKey("youtube")) {
            direct++
            sb.append("| ${i + 1} | ${"%.1f".format(g.score)} | ${first.title} / ${first.artist} ($ranks) | - | 유튜브 차트 영상 그대로 | ${first.dur} | 바로 |\n")
            return@forEachIndexed
        }
        val q = "${first.title} ${first.artist}".trim()
        var kind = "노래"
        var hits = search(q, "music_songs").take(10)
        var p = Match.pick(first.title, first.artist, dur, hits.map { Match.Cand(it.title, it.artist, it.dur) })
        if (p.index < 0) {
            kind = "동영상"
            hits = search(q, "videos").take(10)
            p = Match.pick(first.title, first.artist, dur, hits.map { v -> Match.videoTitle(v.title, v.artist).let { (t, a) -> Match.Cand(t, a, v.dur, v.title) } })
        }
        val h = hits.getOrNull(p.index)
        val verdict = when {
            h == null -> { miss++; "❌ 못 찾음" }
            h.dur > 600 || (dur > 0 && kotlin.math.abs(h.dur - dur) > 10) -> { warn++; "⚠️ 확인 (길이)" }
            Match.titleSim(Match.titleKeys(first.title), Match.titleKeys(h.title)) < 0.6 && !(dur > 0 && kotlin.math.abs(h.dur - dur) <= 3) -> { warn++; "⚠️ 확인 (제목)" }
            Match.titleSim(Match.titleKeys(first.title), Match.titleKeys(h.title)) < 0.6 -> { ok++; "✅ 영어/한글 제목·길이 같음" }
            else -> { ok++; "✅" }
        }
        val firstHit = hits.firstOrNull()?.let { if (h != null && it.id == h.id) "" else " (검색 1위: ${it.title} / ${it.artist} ${it.dur}s)" } ?: ""
        sb.append("| ${i + 1} | ${"%.1f".format(g.score)} | ${first.title} / ${first.artist} ($ranks) | ${if (dur > 0) "${dur}s" else "-"} | ${h?.let { "$kind ${it.id} ${it.title} / ${it.artist}" } ?: "-"}$firstHit | ${h?.dur ?: "-"} | $verdict ${p.why} |\n")
        Thread.sleep(250)
    }
    sb.insert(0, "맞음 $ok · 확인 필요 $warn · 못 찾음 $miss · 유튜브 영상 그대로 $direct\n\n")
    out.writeText(sb.toString())
    println(sb.substring(0, minOf(sb.length, 400)))
}
