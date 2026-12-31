import com.featherx.tube.AltPlayer
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** 1분쯤에서 막히는 재생 주소: 얼마나 자주, 어떤 표시가 있고, 다시 물으면 풀리는지 (앱과 같은 받기 방식) */
fun capMain(out: File) {
    NewPipe.init(Dl, Localization("ko", "KR"), ContentCountry("KR"))
    val sb = StringBuilder()
    fun p(s: String) { println(s); sb.append(s).append('\n'); File(out, "cap.txt").writeText(sb.toString()) }
    fun code(u: String, ua: String, from: Long): String = try {
        val c = URL("$u&range=$from-${from + 4095}&rn=1").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("User-Agent", ua)
        c.connectTimeout = 10000; c.readTimeout = 10000
        c.outputStream.use { it.write(byteArrayOf(0x78, 0)) }
        c.responseCode.toString().also { c.disconnect() }
    } catch (e: Exception) { "ERR" }
    val ids = LinkedHashMap<String, String>()
    for (q in listOf("KNI さくらんぼ", "KNI 사쿠란보", "아이유 Celebrity")) {
        try {
            val s = SearchInfo.getInfo(ServiceList.YouTube, ServiceList.YouTube.searchQHFactory.fromQuery(q, listOf("music_songs"), ""))
            s.relatedItems.filter { it.infoType == InfoItem.InfoType.STREAM }.take(3).forEachIndexed { k, i ->
                p("찾기 [$q] ${i.name} / ${(i as org.schabi.newpipe.extractor.stream.StreamInfoItem).uploaderName} ${i.duration}s ${i.url}")
                if (k == 0) Regex("v=([\\w-]{11})").find(i.url)?.let { ids[it.groupValues[1]] = i.name }
            }
        } catch (e: Throwable) { p("찾기 실패 $q $e") }
    }
    ids["dQw4w9WgXcQ"] = "일반"; ids["761ae_KDg_Q"] = "어린이용(두 번째 통로)"
    for (round in 1..7) for ((id, name) in ids) {
        val t0 = System.currentTimeMillis()
        val alt = id == "761ae_KDg_Q"
        val r = runCatching { if (alt) AltPlayer.info(id) else StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id") }
        val ms = System.currentTimeMillis() - t0
        r.onFailure { p("$round $id 실패 ${ms}ms ${it.javaClass.simpleName} ${it.message?.take(80)}") }
        r.onSuccess { i ->
            val a = i.audioStreams.maxByOrNull { it.averageBitrate } ?: return@onSuccess p("$round $id 소리 없음")
            val u = a.content
            val ua = if (alt) AltPlayer.UA else if (YoutubeParsingHelper.isVisionOsStreamingUrl(u)) YoutubeParsingHelper.getVisionOsUserAgent(null) else "Mozilla/5.0"
            val len = a.itagItem!!.contentLength
            val fexp = Regex("[?&]fexp=([^&]*)").find(u)?.groupValues?.get(1).orEmpty()
            val codes = listOf(0.0, 0.2, 0.35, 0.6, 0.95).joinToString(" ") { f -> "${(f * 100).toInt()}%=" + code(u, ua, (len * f).toLong()) }
            p("$round $id ${name.take(12)} ${ms}ms c=${Regex("[?&]c=([^&]*)").find(u)?.groupValues?.get(1)} 52227522=${u.contains("52227522")} $codes hls=${!i.hlsUrl.isNullOrEmpty()} fexp=$fexp")
        }
        Thread.sleep(700)
    }
}
