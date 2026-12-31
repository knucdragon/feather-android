package com.featherx.tube

import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

/**
 * 어린이용 영상(동요·핑크퐁·뽀로로 등) 재생 정보 — 두 번째 통로
 * - NewPipe가 쓰는 visionOS 통로는 '어린이용'으로 지정된 영상을 주지 않음 (UNPLAYABLE)
 * - 그럴 때만 IOS_PRODUCER 통로(yt-dlp도 같은 방식, 자바스크립트 풀이·PO 토큰 불필요)로 다시 물음
 * - H.264·AAC 형식만 나옴 → 음악은 AAC(itag 140)로 재생
 * - 안드로이드 전용 기능을 쓰지 않음 (PC에서 같은 코드로 시험)
 */
object AltPlayer {
    const val NAME = "IOS_PRODUCER"
    private const val CLIENT_ID = "92"
    private const val VERSION = "0.147.945"
    const val UA = "com.google.ios.youtubeproducer/$VERSION (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    private const val API = "https://www.youtube.com/youtubei/v1/"

    /** 이 통로로만 열리는 영상 (다음부터는 바로 이쪽으로) */
    private val known = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 300
    }

    fun knows(id: String): Boolean = synchronized(known) { known[id] == true }

    /** 이 통로로 다시 물어볼 만한 실패인지 (어린이용·형식 없음 등). 인터넷 끊김·비공개·유료·지역 제한·봇 확인은 아님 */
    fun worth(e: Throwable): Boolean = when (e) {
        is PrivateContentException, is PaidContentException, is GeographicRestrictionException,
        is YoutubeMusicPremiumContentException, is AccountTerminatedException, is SignInConfirmNotBotException -> false
        is ContentNotAvailableException -> true
        is ExtractionException -> e.message?.contains("player response is not valid") == true
        else -> false
    }

    /** 재생 주소 URL이 이 통로에서 나온 것인지 (받을 때 같은 이름표를 씀) */
    fun isOurs(url: String): Boolean = url.contains("&c=$NAME") || url.contains("?c=$NAME")

    @Volatile private var visitor: String? = null
    @Volatile private var visitorAt = 0L

    fun forgetVisitor() {
        visitor = null
    }

    private fun headers(vis: String?): Map<String, List<String>> = buildMap {
        put("User-Agent", listOf(UA))
        put("X-YouTube-Client-Name", listOf(CLIENT_ID))
        put("X-YouTube-Client-Version", listOf(VERSION))
        put("Origin", listOf("https://www.youtube.com"))
        if (!vis.isNullOrEmpty()) put("X-Goog-Visitor-Id", listOf(vis))
    }

    private fun context(vis: String?): JSONObject {
        val c = JSONObject()
            .put("clientName", NAME).put("clientVersion", VERSION)
            .put("deviceMake", "Apple").put("deviceModel", "iPhone16,2")
            .put("osName", "iPhone").put("osVersion", "18.3.2.22D82")
            .put("hl", "ko").put("gl", "KR").put("utcOffsetMinutes", 0)
        if (!vis.isNullOrEmpty()) c.put("visitorData", vis)
        return JSONObject().put("client", c)
            .put("request", JSONObject().put("internalExperimentFlags", JSONArray()).put("useSsl", true))
            .put("user", JSONObject().put("lockedSafetyMode", false))
    }

    private fun post(ep: String, body: JSONObject, vis: String?): JSONObject {
        val r = NewPipe.getDownloader().postWithContentTypeJson(
            "$API$ep?prettyPrint=false", headers(vis), body.toString().toByteArray(Charsets.UTF_8),
        )
        if (r.responseCode() >= 400) throw ExtractionException("$NAME $ep HTTP ${r.responseCode()}")
        return JSONObject(r.responseBody())
    }

    /** 방문자 정보 (30분 기억) — 없어도 묻기는 함 */
    private fun visitorData(): String? {
        val now = System.currentTimeMillis()
        visitor?.let { if (now - visitorAt < 30 * 60_000L) return it }
        return try {
            post("visitor_id", JSONObject().put("context", context(null)), null)
                .optJSONObject("responseContext")?.optString("visitorData")?.takeIf { it.isNotEmpty() }
                ?.also { visitor = it; visitorAt = now }
        } catch (_: Throwable) {
            null
        }
    }

    /** 이 통로로 재생 정보를 받아 NewPipe와 같은 모양(StreamInfo)으로 */
    fun info(id: String): StreamInfo {
        val vis = visitorData()
        val cpn = YoutubeParsingHelper.generateContentPlaybackNonce()
        val body = JSONObject()
            .put("context", context(vis))
            .put("videoId", id)
            .put("cpn", cpn)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .put("playbackContext", JSONObject().put("contentPlaybackContext", JSONObject().put("html5Preference", "HTML5_PREF_WANTS")))
        val j = post("player", body, vis)
        val ps = j.optJSONObject("playabilityStatus") ?: JSONObject()
        val status = ps.optString("status")
        if (!status.equals("OK", ignoreCase = true)) {
            val reason = ps.optString("reason")
            if (status.equals("LOGIN_REQUIRED", true)) throw SignInConfirmNotBotException("$NAME $status: $reason")
            throw ContentNotAvailableException("$NAME $status: $reason")
        }
        val d = j.optJSONObject("videoDetails") ?: JSONObject()
        if (d.optString("videoId").let { it.isNotEmpty() && it != id }) throw ExtractionException("$NAME player response is not valid")
        val type = if (d.optBoolean("isLive")) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM
        val url = "https://www.youtube.com/watch?v=$id"
        val info = StreamInfo(ServiceList.YouTube.serviceId, url, url, type, id, d.optString("title"), 0)
        info.duration = d.optString("lengthSeconds").toLongOrNull() ?: -1
        info.uploaderName = d.optString("author")
        d.optString("channelId").takeIf { it.isNotEmpty() }?.let { info.uploaderUrl = "https://www.youtube.com/channel/$it" }
        info.viewCount = d.optString("viewCount").toLongOrNull() ?: -1
        info.description = Description.of(d.optString("shortDescription"), Description.Type.PLAIN_TEXT)
        info.thumbnails = images(d.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))

        val sd = j.optJSONObject("streamingData") ?: JSONObject()
        sd.optString("hlsManifestUrl").takeIf { it.isNotEmpty() }?.let { info.hlsUrl = it }
        val audio = ArrayList<AudioStream>()
        val video = ArrayList<VideoStream>()
        val videoOnly = ArrayList<VideoStream>()
        fun each(arr: JSONArray?, f: (JSONObject, ItagItem) -> Unit) {
            if (arr == null) return
            for (k in 0 until arr.length()) {
                val o = arr.optJSONObject(k) ?: continue
                if (o.optString("url").isEmpty()) continue // 이 통로는 암호 풀이가 필요 없음 (있으면 건너뜀)
                val it = try { ItagItem.getItag(o.optInt("itag")) } catch (_: Throwable) { continue }
                try { f(o, fill(it, o)) } catch (_: Throwable) { }
            }
        }
        each(sd.optJSONArray("formats")) { o, it ->
            if (it.itagType == ItagItem.ItagType.VIDEO) video += videoStream(o, it, cpn, false, type)
        }
        each(sd.optJSONArray("adaptiveFormats")) { o, it ->
            when (it.itagType) {
                ItagItem.ItagType.AUDIO -> audio += audioStream(o, it, cpn, type)
                ItagItem.ItagType.VIDEO_ONLY -> videoOnly += videoStream(o, it, cpn, true, type)
                else -> {}
            }
        }
        info.audioStreams = audio
        info.videoStreams = video
        info.videoOnlyStreams = videoOnly
        if (audio.isEmpty() && video.isEmpty() && info.hlsUrl.isNullOrEmpty()) {
            throw ContentNotAvailableException("$NAME: 재생 형식 없음")
        }
        synchronized(known) { known[id] = true }
        return info
    }

    private fun images(arr: JSONArray?): List<Image> {
        if (arr == null) return emptyList()
        val out = ArrayList<Image>()
        for (k in 0 until arr.length()) {
            val o = arr.optJSONObject(k) ?: continue
            val u = o.optString("url").takeIf { it.isNotEmpty() } ?: continue
            val h = o.optInt("height", -1)
            out += Image(u, h, o.optInt("width", -1), Image.ResolutionLevel.fromHeight(h))
        }
        return out
    }

    /** NewPipe(YoutubeStreamExtractor)와 같은 방식으로 형식 정보를 채움 — DASH 정보 만들 때 필요 */
    private fun fill(it: ItagItem, o: JSONObject): ItagItem {
        val init = o.optJSONObject("initRange")
        val index = o.optJSONObject("indexRange")
        val mime = o.optString("mimeType")
        it.bitrate = o.optInt("bitrate")
        it.width = o.optInt("width")
        it.height = o.optInt("height")
        it.initStart = init?.optString("start")?.toIntOrNull() ?: -1
        it.initEnd = init?.optString("end")?.toIntOrNull() ?: -1
        it.indexStart = index?.optString("start")?.toIntOrNull() ?: -1
        it.indexEnd = index?.optString("end")?.toIntOrNull() ?: -1
        it.quality = o.optString("quality")
        it.codec = if (mime.contains("codecs")) mime.split("\"").getOrNull(1) ?: "" else ""
        it.setIsDrc(o.optBoolean("isDrc", false))
        it.lastModified = o.optString("lastModified").toLongOrNull() ?: -1
        o.optString("xtags").takeIf { x -> x.isNotEmpty() }?.let { x -> it.xtags = x }
        if (it.itagType == ItagItem.ItagType.AUDIO) {
            it.sampleRate = o.optString("audioSampleRate").toIntOrNull() ?: ItagItem.SAMPLE_RATE_UNKNOWN
            it.audioChannels = o.optInt("audioChannels", 2)
        } else {
            it.fps = o.optInt("fps", ItagItem.FPS_NOT_APPLICABLE_OR_UNKNOWN)
        }
        it.contentLength = o.optString("contentLength").toLongOrNull() ?: ItagItem.CONTENT_LENGTH_UNKNOWN
        it.approxDurationMs = o.optString("approxDurationMs").toLongOrNull() ?: ItagItem.APPROX_DURATION_MS_UNKNOWN
        return it
    }

    private fun otf(o: JSONObject) = o.optString("type").equals("FORMAT_STREAM_TYPE_OTF", ignoreCase = true)

    private fun audioStream(o: JSONObject, it: ItagItem, cpn: String, type: StreamType): AudioStream {
        val isUrl = type == StreamType.VIDEO_STREAM && !otf(o)
        val b = AudioStream.Builder()
            .setId(it.id.toString())
            .setContent(o.optString("url") + "&cpn=" + cpn, isUrl)
            .setMediaFormat(it.mediaFormat)
            .setAverageBitrate(it.averageBitrate)
            .setItagItem(it)
        if (!isUrl) b.setDeliveryMethod(DeliveryMethod.DASH)
        return b.build()
    }

    private fun videoStream(o: JSONObject, it: ItagItem, cpn: String, only: Boolean, type: StreamType): VideoStream {
        val isUrl = type == StreamType.VIDEO_STREAM && !otf(o)
        val b = VideoStream.Builder()
            .setId(it.id.toString())
            .setContent(o.optString("url") + "&cpn=" + cpn, isUrl)
            .setMediaFormat(it.mediaFormat)
            .setIsVideoOnly(only)
            .setItagItem(it)
            .setResolution(it.resolutionString ?: "")
        if (!isUrl) b.setDeliveryMethod(DeliveryMethod.DASH)
        return b.build()
    }
}
