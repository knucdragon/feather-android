package com.featherx.tube

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * 메인 화면 '이 음악 뭐지?' — 주변에서 들리는 음악을 마이크로 듣고 [SongFinder]로 찾음
 * - 화면이 떠 있고 버튼을 누른 동안만 마이크를 씀 (길어야 24초), 소리는 메모리에만 두고 끝나면 버림
 * - 6초·12초·18초·24초에 한 번씩 물어봄 → 큰 소리면 6초쯤, 작은 소리면 더 듣고
 */
class MicFinder(private val ctx: Context, private val cb: Callback) {
    interface Callback {
        /** 소리 크기 0~1 (메인 스레드) */
        fun level(v: Float)
        fun found(h: SongFinder.Hit)
        fun failed(msg: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val ask = Executors.newSingleThreadExecutor(PlayLog.threads("mic-find"))
    @Volatile private var live = true

    fun start() {
        Thread({ listen() }, "mic-listen").start()
    }

    /** 그만 (메인 스레드) — 뒤늦게 온 답은 버림 */
    fun stop() {
        live = false
        ask.shutdownNow()
    }

    private fun end(f: () -> Unit) {
        main.post {
            if (!live) return@post
            stop()
            f()
        }
    }

    @SuppressLint("MissingPermission") // 부르는 쪽(MusicActivity.findAround)에서 허락을 받고 시작함
    private fun open(): AudioRecord? {
        val raw = ctx.getSystemService(AudioManager::class.java)?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val min = AudioRecord.getMinBufferSize(SongFinder.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        // 통화용 잡음 제거는 음악까지 지우므로 손대지 않은 소리부터
        for (src in listOfNotNull(MediaRecorder.AudioSource.UNPROCESSED.takeIf { raw }, MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
            var r: AudioRecord? = null
            try {
                r = AudioRecord(src, SongFinder.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SongFinder.RATE))
                if (r.state == AudioRecord.STATE_INITIALIZED) {
                    r.startRecording()
                    if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) return r
                }
            } catch (_: Throwable) {
            }
            r?.release()
        }
        return null
    }

    private fun listen() {
        val rec = open()
        if (rec == null) {
            end { cb.failed("마이크를 쓸 수 없어요. 통화나 녹음 중인지 확인해 주세요") }
            return
        }
        val all = ShortArray(SongFinder.RATE * LAST)
        val buf = ShortArray(SongFinder.RATE / 10)
        var n = 0
        var top = 0
        var turn = 1
        try {
            while (live && n < all.size) {
                val k = rec.read(buf, 0, minOf(buf.size, all.size - n))
                if (k <= 0) {
                    end { cb.failed("마이크 소리가 끊겼어요. 다시 눌러 주세요") }
                    return
                }
                System.arraycopy(buf, 0, all, n, k)
                n += k
                var p = 0
                for (i in 0 until k) p = maxOf(p, abs(buf[i].toInt()))
                top = maxOf(top, p)
                val lv = kotlin.math.sqrt(p / 32768f)
                main.post { if (live) cb.level(lv) }
                if (n >= turn * STEP * SongFinder.RATE) {
                    val last = turn * STEP >= LAST
                    // 완전한 무음 = 마이크가 막혀 있음 (다른 앱이 쓰는 중·빠른 설정에서 마이크 끔)
                    if (top == 0) {
                        end { cb.failed("마이크 소리가 들어오지 않아요. 마이크가 꺼져 있는지 확인해 주세요") }
                        return
                    }
                    query(all.copyOfRange(maxOf(0, n - SongFinder.RATE * SongFinder.SECONDS), n), last)
                    turn++
                }
            }
        } finally {
            try {
                rec.stop()
            } catch (_: Throwable) {
            }
            rec.release()
        }
    }

    private fun query(pcm: ShortArray, last: Boolean) {
        try {
            ask.execute {
                if (!live) return@execute
                try {
                    val h = SongFinder.ask(pcm)
                    if (h != null) {
                        PlayLog.add("주변 음악 찾음: ${h.title} · ${h.artist}")
                        end { cb.found(h) }
                    } else if (last) {
                        PlayLog.add("주변 음악 못 찾음")
                        end { cb.failed("못 찾았어요. 소리 나는 쪽으로 폰을 가까이 대고 다시 눌러 주세요") }
                    }
                } catch (e: Throwable) {
                    if (!live) return@execute
                    PlayLog.add("주변 음악 찾기 안 됨: ${e.javaClass.simpleName} ${e.message.orEmpty().take(60)}")
                    if (!Net.online()) end { cb.failed("인터넷 연결을 확인해 주세요") }
                    else if (last) end { cb.failed("지금은 음악 찾기가 안 돼요. 잠시 뒤 다시 눌러 주세요") }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    private companion object {
        const val STEP = 6
        const val LAST = 24
    }
}
