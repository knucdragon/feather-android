import com.featherx.tube.AltPlayer
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** 앱의 AltPlayer(어린이용 영상 두 번째 통로)를 실제 유튜브에 그대로 돌려 봄 */
fun fetch(u: String, ua: String): String = try {
    val c = URL("$u&range=0-65535&rn=0").openConnection() as HttpURLConnection
    c.requestMethod = "POST"; c.doOutput = true
    c.setRequestProperty("User-Agent", ua)
    c.outputStream.use { it.write(byteArrayOf(0x78, 0)) }
    val code = c.responseCode
    val n = try { c.inputStream.use { it.readBytes().size } } catch (_: Exception) { -1 }
    c.disconnect()
    "$code ${n}B"
} catch (e: Exception) { "ERR $e" }

fun altMain(out: File) {
    NewPipe.init(Dl, Localization("ko", "KR"), ContentCountry("KR"))
    val sb = StringBuilder()
    fun p(s: String) { println(s); sb.append(s).append('\n') }
    val ids = linkedMapOf(
        "dQw4w9WgXcQ" to "일반", "kJQP7kiw5Fk" to "일반2", "XqZsoesa55w" to "Baby Shark(어린이용)",
        "761ae_KDg_Q" to "아기상어 상어가족(어린이용)", "FxdW-jNFQ4U" to "아기상어 ATV(어린이용)",
    )
    for ((id, name) in ids) {
        p("\n== $id $name")
        val first = runCatching { StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id") }
        first.onSuccess { p("  NewPipe OK audio=${it.audioStreams.size} vonly=${it.videoOnlyStreams.size}") }
            .onFailure { p("  NewPipe 실패 ${it.javaClass.simpleName}: ${it.message?.take(90)} → 두 번째 통로 대상=${AltPlayer.worth(it)}") }
        val r = runCatching { AltPlayer.info(id) }
        r.onFailure { p("  Alt 실패 ${it.javaClass.simpleName}: ${it.message?.take(120)}") }
        r.onSuccess { i ->
            p("  Alt OK '${i.name.take(40)}' ${i.uploaderName} ${i.duration}s 그림=${i.thumbnails.size} 설명=${i.description?.content?.length}")
            p("   audio " + i.audioStreams.joinToString { "${it.itagItem?.id}/${it.format}/${it.averageBitrate}k/${it.deliveryMethod}/url=${it.isUrl}" })
            p("   vonly " + i.videoOnlyStreams.joinToString { "${it.itagItem?.id}/${it.resolution}" })
            p("   muxed " + i.videoStreams.joinToString { "${it.itagItem?.id}/${it.resolution}" })
            val a = i.audioStreams.maxByOrNull { it.averageBitrate }
            if (a != null) {
                p("   isOurs=${AltPlayer.isOurs(a.content)} 받기(앱 방식 POST+range, 같은 이름표) ${fetch(a.content, AltPlayer.UA)}")
                val m = runCatching { YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(a.content, a.itagItem!!, i.duration) }
                p("   DASH 정보 ${m.map { "OK ${it.length}자" }.getOrElse { "실패 $it" }}")
            }
        }
        Thread.sleep(800)
    }
    File(out, "alt.txt").writeText(sb.toString())
}
