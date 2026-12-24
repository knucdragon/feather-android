package com.featherx.tube

import android.app.Application
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.car.app.connection.CarConnection
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale

/**
 * 이어폰 우선 출력 (깃털 이어폰과 같은 목표, 더 간단한 방법)
 * - 깃털 튜브는 소리를 직접 내므로 '이 소리는 이 이어폰으로'를 앱이 직접 정함 (AudioTrack 선호 기기)
 * - 안드로이드 15부터 오디오 정책: 앱이 고른 기기가 오토의 미디어 가로채기 규칙보다 먼저
 *   → 무선 디버깅·권한 서버 없이, 오토가 먼저 연결돼 있어도 이어폰을 꽂으면 바로 이어폰
 * - 이어폰을 빼면 고른 기기가 없어져 원래 길(오토면 차, 아니면 폰)로 돌아감
 */
object AudioOut {
    private var am: AudioManager? = null
    private var player: ExoPlayer? = null
    private val main = Handler(Looper.getMainLooper())

    /** 지금 소리를 보내는 이어폰 (없으면 null) */
    var current: AudioDeviceInfo? = null
        private set
    val listeners = ArrayList<() -> Unit>()

    /** 화면에 짧게 알릴 말 (보이는 화면이 받음) */
    var notice: ((String, String) -> Unit)? = null

    private val cb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            addedDevices?.forEach { learn(it) }
            apply()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val was = current
            apply()
            // 동승자가 보던 중 이어폰이 빠지면 멈춤 (소리가 운전석 쪽 차 스피커로 나가지 않게)
            if (was != null && current == null && removedDevices?.any { it.id == was.id } == true && Hub.passengerWatching()) {
                player?.pause()
                notice?.invoke("이어폰이 빠져서 멈췄어요. 차 스피커로 소리가 나가지 않게요", "⏸️")
            }
        }
    }

    fun attach(ctx: Context, p: ExoPlayer) {
        player = p
        if (am == null) {
            val m = ctx.getSystemService(AudioManager::class.java)
            am = m
            m?.registerAudioDeviceCallback(cb, main)
        }
        apply()
    }

    fun detach() {
        player = null
    }

    private fun isWired(t: Int) = t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
        t == AudioDeviceInfo.TYPE_USB_HEADSET || t == AudioDeviceInfo.TYPE_USB_DEVICE
    private fun isUsb(t: Int) = t == AudioDeviceInfo.TYPE_USB_HEADSET || t == AudioDeviceInfo.TYPE_USB_DEVICE
    private fun isBt(t: Int) = t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == 26 /* TYPE_BLE_HEADSET */

    /** 블루투스 기기 이름표 (주소 끝 두 자리, 없으면 이름) — 깃털 이어폰과 같은 방식 */
    fun btId(d: AudioDeviceInfo): String {
        val a = d.address ?: ""
        if (a.length >= 5 && a[a.length - 3] == ':') return a.substring(a.length - 5).uppercase(Locale.ROOT)
        return "n_" + (d.productName?.toString() ?: "").replace(Regex("[\\s,|]"), "_")
    }

    private val CAR = Regex(
        "(?i)(\\bcar\\b|\\bvw\\b|volkswagen|tiguan|\\bmib|\\bhyundai|\\bkia\\b|genesis|\\bbmw\\b|benz|mercedes|\\baudi\\b|toyota|lexus|" +
            "\\bhonda\\b|\\bford\\b|chevrolet|renault|tesla|volvo|porsche|skoda|\\bseat\\b|cupra|peugeot|jeep|nissan|mazda|subaru|" +
            "land ?rover|jaguar|kgm|ssangyong|my ?car|car ?kit|현대|기아|제네시스|자동차|차량)",
    )

    /** 처음 보는 블루투스 기기가 차처럼 보이면 '이어폰 아님'으로 빼 둠 */
    private fun learn(d: AudioDeviceInfo) {
        if (!isBt(d.type)) return
        val id = btId(d)
        val seen = Prefs.seenBt
        if (id in seen) return
        Prefs.seenBt = seen + id
        if (CAR.containsMatchIn(d.productName?.toString() ?: "")) Prefs.excludedBt = Prefs.excludedBt + id
    }

    private fun pick(): AudioDeviceInfo? {
        if (!Prefs.earphone) return null
        val outs = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: return null
        val ex = Prefs.excludedBt
        return outs.firstOrNull { it.isSink && isWired(it.type) }
            ?: outs.firstOrNull { it.isSink && isBt(it.type) && btId(it) !in ex }
    }

    /** 고른 이어폰을 플레이어에 알림 (이어폰 연결·해제, 설정, 오토 연결이 바뀔 때마다) */
    fun apply() {
        val d = pick()
        if (d?.id != current?.id) PlayLog.add("소리 출력 → " + (d?.let { label(it) } ?: if (CarState.connected) "차" else "폰"))
        current = d
        player?.let {
            it.setPreferredAudioDevice(d)
            // 오토 연결 중에는 이어폰을 빼도 멈추지 않고 차로 이어서 (설정)
            it.setHandleAudioBecomingNoisy(!(CarState.connected && Prefs.carContinue))
        }
        listeners.toList().forEach { it() }
    }

    fun label(d: AudioDeviceInfo?): String {
        if (d == null) return ""
        val t = d.type
        if (isUsb(t)) return "C타입 이어폰"
        if (isWired(t)) return "유선 이어폰"
        val n = d.productName?.toString()?.trim().orEmpty()
        return if (n.isNotEmpty()) n else "블루투스 이어폰"
    }

    /** 지금 소리가 나가는 곳 — (토스페이스 그림, 짧은 말, 긴 말) */
    fun route(): Triple<String, String, String> {
        val d = current
        return when {
            d != null -> Triple("🎧", "이어폰", "이어폰으로 듣고 있어요 · ${label(d)}")
            CarState.connected -> Triple("🚗", "차", "차 스피커로 나오고 있어요 · 이어폰을 연결하면 바로 바뀌어요")
            else -> Triple("📱", "폰", "폰으로 듣고 있어요")
        }
    }
}

/** 안드로이드 오토 연결 여부 (자동차 앱 라이브러리) */
object CarState {
    var connected = false
        private set
    val listeners = ArrayList<() -> Unit>()

    fun start(app: Application) {
        try {
            CarConnection(app).type.observeForever { t -> set(t == CarConnection.CONNECTION_TYPE_PROJECTION) }
        } catch (_: Throwable) {
        }
    }

    fun set(c: Boolean) {
        if (c == connected) return
        connected = c
        AudioOut.apply()
        listeners.toList().forEach { it() }
    }
}

/** 시험용 (셸·시스템만 보낼 수 있음): 오토 연결 흉내 — 에뮬레이터에서 동승자 모드 확인 */
class TestReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        if (intent.action != "com.featherx.tube.TEST_CAR") return
        // 시험용: 건너뛰기 구간·많이 다시 본 구간·소리 다듬기를 실제로 받아 보고 기록만 남김
        val probe = intent.getStringExtra("probe")
        if (probe != null) {
            val sess = Hub.player(context).audioSessionId
            android.util.Log.i("tube-probe", "fx supported=${AudioFx.supported} test=${AudioFx.probe(sess)}")
            Yt.io.execute {
                val segs = Sb.load(probe)
                val heat = Replays.load(probe)
                android.util.Log.i("tube-probe", "sb $probe ${segs.size} ${segs.joinToString { it.cat }} / ${Sb.probe(probe)}")
                android.util.Log.i("tube-probe", "heat $probe ${heat.score.size} max=${heat.score.maxOrNull()}")
            }
            return
        }
        CarState.set(intent.getBooleanExtra("on", true))
    }
}
