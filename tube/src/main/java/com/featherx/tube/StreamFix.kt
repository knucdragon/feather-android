package com.featherx.tube

import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * 받는 도중 유튜브가 재생 주소를 거절(403)할 때 — 재생기에 오류를 올리지 않고 새 주소로 바꿔 그 자리부터 이어 받음
 * - 2026년 가을부터 유튜브가 일부 접속에 '앞 1분쯤만 주는 주소'를 섞어 줌 (다시 물으면 대개 멀쩡한 주소가 옴)
 * - 같은 형식 번호·같은 바이트 수인 주소로만 바꿈 → 같은 파일이라 이어 붙여도 소리가 안 깨짐
 * - 앞서 받아 둔 소리(20~45초)를 트는 동안 바꾸므로 끊기지 않음
 * - 그래도 안 되면 재생기 오류로 올라가 Hub가 HLS 통로로 바꿈
 */
object StreamFix {
    private class Ref(val id: String, val itag: Int, val len: Long, val drc: Boolean)
    private class State {
        /** 새로 받은 정보 (없으면 처음 주소 그대로) */
        @Volatile var info: StreamInfo? = null
        @Volatile var gaveUpAt = 0L
    }

    const val TRIES = 5
    private const val REST = 30_000L

    private val refs = object : LinkedHashMap<String, Ref>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Ref>?): Boolean = size > 200
    }
    private val states = object : LinkedHashMap<String, State>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, State>?): Boolean = size > 60
    }

    /** 시험용: 처음 받은 주소는 이 바이트 뒤로 막힌 것처럼 (0이면 끔, AutoTest만 바꿈) */
    @Volatile var testCap = 0L

    /** 재생할 주소를 적어 둠 (바이트 수를 모르면 바꿔 이어 붙일 수 없어 적지 않음) */
    fun remember(id: String, s: Stream) {
        val t = s.itagItem ?: return
        if (!s.isUrl || t.contentLength <= 0) return
        synchronized(refs) { refs[s.content] = Ref(id, t.id, t.contentLength, t.isDrc == true) }
        // 새 주소로 다시 시작하는 것이면 앞서 바꿔 둔 것은 잊음
        synchronized(states) { states[id]?.let { if (it.info?.let { i -> owns(i, s.content) } != true) states.remove(id) } }
    }

    private fun all(i: StreamInfo): List<Stream> = i.audioStreams.orEmpty() + i.videoOnlyStreams.orEmpty() + i.videoStreams.orEmpty()
    private fun owns(i: StreamInfo, url: String) = all(i).any { it.isUrl && it.content == url }

    private fun find(i: StreamInfo, r: Ref): String? = all(i).firstOrNull {
        val t = it.itagItem
        it.isUrl && t != null && t.id == r.itag && t.contentLength == r.len && (t.isDrc == true) == r.drc
    }?.content

    private fun ref(url: String): Ref? = synchronized(refs) { refs[url] }

    /** 지금 쓸 주소 (바꿔 둔 것이 있으면 그것) */
    fun current(url: String): String {
        val r = ref(url) ?: return url
        val i = synchronized(states) { states[r.id] }?.info ?: return url
        return find(i, r) ?: url
    }

    /** 거절당한 주소 대신 쓸 새 주소 — 없으면 null (받는 스레드에서만) */
    fun renew(url: String, failed: String, n: Int): String? {
        val r = ref(url) ?: return null
        val st = synchronized(states) { states.getOrPut(r.id) { State() } }
        synchronized(st) {
            // 영상·소리가 함께 막혔을 때 다른 쪽이 이미 새로 받았으면 그것부터
            val now = st.info?.let { find(it, r) }
            if (now != null && now != failed) return now
            if (System.currentTimeMillis() - st.gaveUpAt < REST) return null
            if (n > 1) Thread.sleep(250L * (n - 1))
            AltPlayer.forgetVisitor()
            val i = try {
                Yt.info(r.id, fresh = true)
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Throwable) {
                PlayLog.add("재생 주소 거절(403) → 새 주소를 못 받음: ${e.javaClass.simpleName}")
                return null
            }
            val u = find(i, r)
            if (u == null) {
                PlayLog.add("재생 주소 거절(403) → 새 주소에 같은 형식이 없음")
                return null
            }
            st.info = i
            PlayLog.add("재생 주소 거절(403) → 새 주소로 바꿔 이어 받음 ($n/$TRIES)")
            return u
        }
    }

    /** 여러 번 바꿔도 거절당함 — 잠깐은 다시 묻지 않음 */
    fun gaveUp(url: String) {
        val r = ref(url) ?: return
        synchronized(states) { states.getOrPut(r.id) { State() } }.gaveUpAt = System.currentTimeMillis()
    }
}
