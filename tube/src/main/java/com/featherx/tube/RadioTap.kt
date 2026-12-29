package com.featherx.tube

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * 라디오 '곡 찾기' — 듣고 있는 방송 소리 최근 12초를 [SongFinder]로 물어봄 (마이크를 쓰지 않음)
 * - 곡 정보를 안 주는 방송(KBS·CBS·EBS·교통방송 등)을 듣는 동안만 소리를 메모리에 12초 남김(400KB), 파일로 남기지 않음
 * - 버튼을 누를 때만 물어봄. 못 찾으면 8초 더 듣고 한 번 더
 */
@OptIn(UnstableApi::class)
object RadioTap : TeeAudioProcessor.AudioBufferSink {
    private const val SIZE = SongFinder.RATE * SongFinder.SECONDS
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor(PlayLog.threads("song-find"))

    // ── 소리 모으기 (소리 스레드에서 들어옴) ──
    private val lock = Any()
    private var ring: ShortArray? = null
    private var count = 0L
    @Volatile private var on: String? = null
    private var rate = 0
    private var channels = 0
    private var pcm16 = false
    private var acc = 0.0
    private var filled = 0.0

    /** 재생 엔진: 소리가 지나가는 길에 엿듣는 칸 하나 (소리는 그대로) */
    fun renderers(ctx: Context): DefaultRenderersFactory = object : DefaultRenderersFactory(ctx) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(TeeAudioProcessor(RadioTap)))
                .build()
    }

    /** 곡 찾기를 쓰는 방송인지 (MBC·SBS는 방송사가 곡 정보를 주므로 아님) */
    fun usable(id: String?): Boolean = BuildConfig.MUSIC && id != null && Radio.isRadio(id) && !RadioSong.known(id)

    /** 듣고 있는 방송 (멈추면 null) — 바뀌면 모은 소리를 버림 */
    fun watch(id: String?) {
        val sid = id?.substringBefore('@')?.takeIf { usable(it) }
        if (sid == on) return
        synchronized(lock) {
            on = sid
            count = 0
            acc = 0.0
            filled = 0.0
            ring = if (sid != null) ShortArray(SIZE) else null
        }
        if (askFor != null && askFor != sid) finish(null)
    }

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        synchronized(lock) {
            rate = sampleRateHz
            channels = channelCount
            pcm16 = encoding == C.ENCODING_PCM_16BIT
            count = 0
            acc = 0.0
            filled = 0.0
        }
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (on == null) return
        synchronized(lock) {
            val r = ring ?: return
            if (!pcm16 || channels <= 0 || rate < SongFinder.RATE) return
            // 16kHz 한 줄로: 나오는 한 칸에 겹치는 만큼씩 평균
            val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val part = SongFinder.RATE.toDouble() / rate
            while (b.remaining() >= channels) {
                var s = 0
                for (k in 0 until channels) s += b.get()
                val v = s.toDouble() / channels
                val room = 1.0 - filled
                if (part < room) {
                    acc += v * part
                    filled += part
                } else {
                    acc += v * room
                    r[(count % SIZE).toInt()] = acc.toInt().coerceIn(-32768, 32767).toShort()
                    count++
                    filled = part - room
                    acc = v * filled
                }
            }
        }
    }

    private fun take(): ShortArray = synchronized(lock) {
        val r = ring ?: return ShortArray(0)
        val n = minOf(count, SIZE.toLong()).toInt()
        ShortArray(n) { r[((count - n + it) % SIZE).toInt()] }
    }

    // ── 찾기 (메인 스레드에서 부름) ──
    private var askFor: String? = null
    private var gen = 0
    private var note: String? = null
    private var noteFor: String? = null
    private val clearNote = Runnable {
        note = null
        RadioSong.fire()
    }

    /** 찾는 중인지 */
    fun busy(id: String?): Boolean = askFor != null && askFor == id?.substringBefore('@')

    /** 재생 화면·오토에 잠깐 보여 줄 말 (없으면 null) */
    fun status(id: String?): String? = when {
        busy(id) -> "곡을 찾는 중이에요…"
        note != null && noteFor == id?.substringBefore('@') -> note
        else -> null
    }

    fun find(id: String?) {
        val sid = id?.substringBefore('@') ?: return
        if (!usable(sid) || askFor != null) return
        main.removeCallbacks(clearNote)
        note = null
        noteFor = sid
        if (on != sid) {
            finish("방송을 튼 뒤 눌러 주세요")
            return
        }
        askFor = sid
        val g = ++gen
        RadioSong.fire()
        whenHeard(g, 9, System.currentTimeMillis() + 25_000) { attempt(g, sid, 1) }
    }

    /** 소리가 [sec]초 모일 때까지 기다림 (막 틀었을 때) */
    private fun whenHeard(g: Int, sec: Int, until: Long, then: () -> Unit) {
        if (g != gen || askFor == null) return
        when {
            synchronized(lock) { count } >= sec * SongFinder.RATE -> then()
            System.currentTimeMillis() > until -> finish("소리를 듣지 못했어요. 다시 눌러 주세요")
            else -> main.postDelayed({ whenHeard(g, sec, until, then) }, 500)
        }
    }

    private fun attempt(g: Int, sid: String, turn: Int, refused: Int = 0) {
        io.execute {
            var err: Throwable? = null
            val hit = try {
                SongFinder.ask(take())
            } catch (e: Throwable) {
                err = e
                null
            }
            main.post {
                if (g != gen || askFor != sid) return@post
                val e = err
                when {
                    hit != null -> {
                        PlayLog.add("라디오 곡 찾음: $sid · ${hit.title} · ${hit.artist}")
                        askFor = null
                        RadioSong.found(sid, hit)
                    }
                    // 샤잠이 '요청이 많다'고 하면 조금 쉬었다 다시 (세 번까지)
                    e is SongFinder.Busy && refused < 3 ->
                        main.postDelayed({ if (g == gen && askFor == sid) attempt(g, sid, turn, refused + 1) }, 3_000L + refused * 2_000L)
                    e != null -> {
                        PlayLog.add("라디오 곡 찾기 안 됨: ${e.javaClass.simpleName} ${e.message.orEmpty().take(60)}")
                        finish(if (Net.online()) "지금은 곡 찾기가 안 돼요. 잠시 뒤 다시 눌러 주세요" else "인터넷 연결을 확인해 주세요")
                    }
                    turn < 2 -> main.postDelayed({ if (g == gen && askFor == sid) attempt(g, sid, turn + 1, refused) }, 8_000)
                    else -> {
                        PlayLog.add("라디오 곡 못 찾음: $sid")
                        finish("못 찾았어요. 노래가 나올 때 다시 눌러 주세요")
                    }
                }
            }
        }
    }

    private fun finish(msg: String?) {
        askFor = null
        gen++
        note = msg
        main.removeCallbacks(clearNote)
        if (msg != null) main.postDelayed(clearNote, 7_000)
        RadioSong.fire()
    }
}
