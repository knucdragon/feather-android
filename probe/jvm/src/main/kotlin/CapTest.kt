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
    /** how: q=주소에 range(앱의 DASH), h=Range 머리말(앱의 통째 받기), get=GET+Range */
    fun probe(u: String, ua: String, from: Long, n: Int, how: String): String = try {
        val c = URL(if (how == "q") "$u&range=$from-${from + n - 1}&rn=1" else "$u&rn=1").openConnection() as HttpURLConnection
        if (how != "q") c.setRequestProperty("Range", "bytes=$from-${from + n - 1}")
        c.setRequestProperty("User-Agent", ua); c.connectTimeout = 10000; c.readTimeout = 10000
        if (how != "get") { c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(byteArrayOf(0x78, 0)) } }
        val k = c.responseCode
        val b = if (k < 400) c.inputStream.use { it.readBytes().size } else 0
        c.disconnect(); if (b == n) "$k" else "$k(${b}B)"
    } catch (e: Exception) { "ERR" }
    val ids = listOf("dQw4w9WgXcQ", "kJQP7kiw5Fk", "9bZkp7q19f0", "JGwWNGJdvx8", "fJ9rUzIMcZQ", "OPf0YbXqDm0", "hT_nvWreIhg", "YQHsXMglC9A", "RgKAFK5djSk", "CevxZvSJLk8")
    for (round in 1..5) for (id in ids) {
        val r = runCatching { StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id") }
        r.onFailure { p("$round $id 실패 ${it.javaClass.simpleName}") }
        r.onSuccess { i ->
            val flag = i.audioStreams.any { it.content.contains("52227522") }
            for (a in listOfNotNull(i.audioStreams.firstOrNull { it.itagItem?.id == 251 }, i.audioStreams.firstOrNull { it.itagItem?.id == 140 })) {
                val u = a.content
                val ua = YoutubeParsingHelper.getVisionOsUserAgent(null)
                val len = a.itagItem!!.contentLength
                val sb2 = StringBuilder()
                for (how in listOf("q", "h", "get")) {
                    sb2.append(" $how:")
                    for (f in listOf(0.0, 0.25, 0.4, 0.9)) sb2.append(" " + probe(u, ua, (len * f).toLong(), 65536, how))
                }
                p("$round $id itag=${a.itagItem?.id} len=$len 표시=$flag$sb2")
            }
        }
        Thread.sleep(300)
    }
}
