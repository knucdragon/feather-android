package com.featherx.tube

import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** 설정 (아래에서 올라오는 판) — 토스 설정 화면처럼 그림·제목·설명·스위치 */
object Settings {
    /** 스위치 색: 켜짐 토스 파랑 */
    fun tint(sw: Switch) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.WHITE))
        sw.trackTintList = ColorStateList(states, intArrayOf(Ui.BLUE, if (Ui.dark) 0xFF4E5968.toInt() else 0xFFD1D6DB.toInt()))
    }

    fun show(a: MainActivity) {
        val d = Dialog(a)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col = Ui.lin(a).apply { setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 24)) }
        val grab = View(a).apply { background = Ui.rect(Ui.line, Ui.dp(a, 3).toFloat()) }
        col.addView(grab, Ui.lp(Ui.dp(a, 40), Ui.dp(a, 5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = Ui.dp(a, 6) })
        col.addView(Ui.tv(a, "설정", 21f, Ui.fg, Ui.title(a)).apply { setPadding(Ui.dp(a, 20), Ui.dp(a, 10), 0, Ui.dp(a, 6)) })

        // 지금 소리 나가는 곳
        val (e, _, long) = AudioOut.route()
        val now = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply {
            background = Ui.rect(Ui.blueSoft, Ui.dp(a, 14).toFloat())
            setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12))
            addView(Ui.emo(a, e, 20f))
            addView(Ui.tv(a, long, 13.5f, Ui.fg, Ui.semi(a), 2), Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 10) })
        }
        col.addView(now, Ui.lp(-1, -2).apply { setMargins(Ui.dp(a, 16), Ui.dp(a, 6), Ui.dp(a, 16), Ui.dp(a, 8)) })

        group(a, col, "소리")
        toggle(a, col, "🎧", "이어폰으로 먼저", "이어폰을 연결하면 소리를 이어폰으로 보내요. 안드로이드 오토에 연결돼 있어도요.", Prefs.earphone) {
            Prefs.earphone = it
            AudioOut.apply()
        }
        toggle(a, col, "🚗", "이어폰 빼면 차로 이어서", "오토 연결 중 이어폰을 빼면 멈추지 않고 차 스피커로 이어서 들려줘요.", Prefs.carContinue) {
            Prefs.carContinue = it
            AudioOut.apply()
        }
        if (Prefs.excludedBt.isNotEmpty()) {
            row(a, col, "🚫", "이어폰에서 뺀 블루투스 ${Prefs.excludedBt.size}개", "차량처럼 보이는 기기는 이어폰으로 치지 않아요. 눌러서 다시 넣기") {
                Prefs.excludedBt = emptySet()
                Prefs.seenBt = emptySet()
                AudioOut.apply()
                a.snack("다시 넣었어요. 차량 기기는 다음 연결 때 다시 빠져요", "👌")
                d.dismiss()
            }
        }

        group(a, col, "재생")
        toggle(a, col, "▶️", "${Brand.name} 플레이어", "이어폰 우선·안드로이드 오토·광고 없는 재생. 끄면 유튜브 웹 플레이어로 봐요.", Prefs.nativePlayer) { Prefs.nativePlayer = it }
        toggle(a, col, "⏭️", "자동재생", "영상이 끝나면 다음 동영상을 이어서 틀어요.", Prefs.autoplay) {
            Prefs.autoplay = it
            if (!it) Hub.trimNext()
            // 영상 화면의 자동재생 스위치도 같이 (켜면 다음 영상을 바로 붙임)
            a.watch.autoplayChanged()
        }
        toggle(a, col, "🌙", "화면 꺼도 계속 재생", "앱을 내리거나 화면을 꺼도 소리는 계속 나와요.", Prefs.bgPlay) { Prefs.bgPlay = it }
        val qLabel = Ui.tv(a, "${Prefs.quality}p", 14f, Ui.BLUE, Ui.semi(a))
        row(a, col, "📺", "최고 화질", "이 화질까지 받아요 (화면보다 크면 줄여서)", qLabel) {
            val qs = intArrayOf(2160, 1440, 1080, 720, 480, 360)
            AlertDialog.Builder(a).setTitle("최고 화질")
                .setSingleChoiceItems(qs.map { "${it}p" }.toTypedArray(), qs.indexOf(Prefs.quality).coerceAtLeast(0)) { dlg, n ->
                    Prefs.quality = qs[n]
                    qLabel.text = "${qs[n]}p"
                    dlg.dismiss()
                }.show()
        }
        toggle(a, col, "📶", "모바일 데이터에선 720p까지", "와이파이가 아닐 때 데이터를 아껴요. 화질을 직접 고른 영상은 그 화질로 봐요.", Prefs.saver) { Prefs.saver = it }
        val holdLabel = Ui.tv(a, holdText(), 14f, Ui.BLUE, Ui.semi(a))
        row(a, col, "👆", "길게 눌러 빠르게", "영상을 길게 누르는 동안 이 배속으로 봐요", holdLabel) {
            val opts = listOf(1.5f, 2f, 2.5f, 3f, 4f)
            AlertDialog.Builder(a).setTitle("길게 눌러 빠르게")
                .setSingleChoiceItems(opts.map { holdText(it) }.toTypedArray(), opts.indexOfFirst { Math.abs(it - Prefs.holdSpeed) < 0.01f }) { dlg, n ->
                    Prefs.holdSpeed = opts[n]
                    holdLabel.text = holdText()
                    dlg.dismiss()
                }.show()
        }
        toggle(a, col, "🪟", "작은 플레이어를 떠 있는 창으로", "끌어서 옮기고 두 손가락으로 크기를 바꿔요. 끄면 아래 막대로 보여요.", Prefs.miniFloat) {
            Prefs.miniFloat = it
            a.miniStyleChanged()
        }
        if (AudioFx.supported) {
            toggle(a, col, "🎙️", "목소리 또렷하게", "말소리 대역을 키우고 웅웅대는 저음을 줄여요. 차·이어폰에서 대사가 잘 들려요.", Prefs.voice) {
                Prefs.voice = it
                AudioFx.apply()
            }
            toggle(a, col, "🔉", "소리 크기 고르게", "갑자기 커지는 소리는 줄이고 작은 소리는 키워요.", Prefs.stableVol) {
                Prefs.stableVol = it
                AudioFx.apply()
            }
        }

        group(a, col, "건너뛰기 (SponsorBlock)")
        toggle(a, col, "⏭️", "광고·인트로 자동으로 건너뛰기", "영상 속 유료 광고·구독 요청 같은 구간을 다른 사용자들이 표시해 둔 대로 건너뛰어요. 건너뛸 때 [되돌리기]가 떠요.", Prefs.sb) {
            Prefs.sb = it
            // 켰는데 고른 종류가 없으면 처음 값(광고·자기 홍보·구독 요청)으로
            if (it && Prefs.sbCats.isEmpty()) Prefs.sbCats = setOf("sponsor", "selfpromo", "interaction")
            Hub.refreshSegs()
        }
        row(a, col, "🎯", "건너뛸 구간 고르기", Prefs.sbCats.joinToString(" · ") { Sb.name(it) }.ifEmpty { "없음" }) { d.dismiss(); sbPick(a) }

        group(a, col, "구독 (로그인 없이 이 폰에)")
        if (!Brand.car) toggle(a, col, "🔔", "새 영상 알림", "구독한 채널에 새 영상이 올라오면 3시간 안에 알려 드려요. [구독] 탭 '새 영상'에도 모여요.", Prefs.newAlert) {
            Prefs.newAlert = it
            if (it) a.onSubscribed() else NewVideos.schedule(a)
        }
        row(a, col, "📥", "유튜브 구독 목록 가져오기", "구글 테이크아웃으로 받은 내 구독 목록, NewPipe 구독 파일") { d.dismiss(); a.importGuide() }
        row(a, col, "📤", "구독 목록 내보내기", "다른 폰 깃털 튜브·NewPipe로 옮길 파일 (${Prefs.subs().size}개)") { d.dismiss(); a.exportSubs() }

        group(a, col, "광고·화면")
        toggle(a, col, "🛡️", "광고 차단", "홈·검색의 광고 칸을 숨기고, 쇼츠·웹 플레이어도 광고 없이 (깃털 방패)", Prefs.adBlock) {
            Prefs.adBlock = it
            a.reloadWeb()
        }

        group(a, col, "안드로이드 오토")
        toggle(a, col, "🛋️", "동승자 모드", "오토에 연결되면 폰 깃털 튜브를 동승자용으로 바꿔요. 영상을 열면 바로 전체 화면, 재생 버튼은 크게, 보던 중 이어폰이 빠지면 멈춰요.", Prefs.passenger) {
            Prefs.passenger = it
            a.updatePassenger()
        }
        val peerOn = Sync.peerInstalled(a)
        row(
            a, col, "🔗", "${Brand.peerName}와 같이 쓰기",
            if (peerOn) "구독·기록·설정을 같이 써요. 한쪽에서 보던 영상은 다른 쪽에서 이어 봐요."
            else if (Brand.car) "깃털 튜브가 없어요. 깃털 튜브를 깔면 구독·기록을 같이 써요."
            else "카튜브를 깔면 차를 세웠을 때 오토 화면에 영상을 띄워요.",
        ) { carHelp(a) }
        row(a, col, "🚗", "오토에서 쓰는 법", "주차 중 영상(카튜브) · 달리는 중 소리(깃털 튜브) · 동승자") { carHelp(a) }

        group(a, col, "정보")
        row(a, col, "🔄", "업데이트", AppUpdate.status()) {
            d.dismiss()
            AppUpdate.menu(a) { a.snack(it, "🔄") }
        }
        val app = a.application as App
        row(a, col, "🧾", "진단 정보 복사", "문제가 있을 때 이 내용을 보내 주세요") {
            val info = buildString {
                append(Brand.name).append(' ').append(try { a.packageManager.getPackageInfo(a.packageName, 0).versionName } catch (_: Exception) { "?" })
                append(" · 안드로이드 ").append(android.os.Build.VERSION.RELEASE).append(" · ").append(android.os.Build.MODEL).append('\n')
                append(Brand.peerName).append(if (Sync.peerInstalled(a)) " 있음" else " 없음").append('\n')
                append("오토 연결: ").append(CarState.connected).append(" · 소리: ").append(AudioOut.route().third).append('\n')
                append("마지막 재생 오류: ").append(Hub.lastError ?: "없음").append('\n')
                app.crashLog()?.let { append("\n[앱 꺼짐 기록]\n").append(it.take(4000)) }
            }
            (a.getSystemService(ClipboardManager::class.java))?.setPrimaryClip(ClipData.newPlainText("${Brand.name} 진단", info))
            app.clearCrash()
            a.snack("복사했어요", "📋")
        }
        val ver = try { a.packageManager.getPackageInfo(a.packageName, 0).versionName } catch (_: Exception) { "" }
        col.addView(Ui.tv(a, "${Brand.name} $ver · 깃털x\n유튜브 재생 정보: NewPipe Extractor (GPL-3.0)", 11.5f, Ui.fg3, null).apply {
            setPadding(Ui.dp(a, 20), Ui.dp(a, 16), Ui.dp(a, 20), 0)
            setLineSpacing(0f, 1.3f)
        })

        val sc = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(col) }
        sc.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Ui.bg)
            val r = Ui.dp(a, 22).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        d.setContentView(sc)
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, (a.resources.displayMetrics.heightPixels * 0.86f).toInt())
            w.setGravity(Gravity.BOTTOM)
            w.attributes = w.attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        d.show()
    }

    private fun group(a: MainActivity, col: LinearLayout, title: String) {
        col.addView(Ui.tv(a, title, 13f, Ui.fg2, Ui.semi(a)).apply { setPadding(Ui.dp(a, 20), Ui.dp(a, 18), 0, Ui.dp(a, 4)) })
    }

    private fun base(a: MainActivity, emoji: String, title: String, sub: String): LinearLayout {
        val r = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(a, 20), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12)) }
        r.addView(Ui.emo(a, emoji, 20f), Ui.lp(Ui.dp(a, 28), -2))
        val t = Ui.lin(a)
        t.addView(Ui.tv(a, title, 15.5f, Ui.fg, Ui.semi(a)))
        t.addView(Ui.tv(a, sub, 12.5f, Ui.fg2, null).apply { setPadding(0, Ui.dp(a, 3), 0, 0); setLineSpacing(0f, 1.2f) })
        r.addView(t, Ui.lp(0, -2, 1f).apply { setMargins(Ui.dp(a, 12), 0, Ui.dp(a, 10), 0) })
        return r
    }

    private fun toggle(a: MainActivity, col: LinearLayout, emoji: String, title: String, sub: String, on: Boolean, set: (Boolean) -> Unit) {
        val r = base(a, emoji, title, sub)
        val sw = Switch(a)
        sw.isChecked = on
        tint(sw)
        sw.setOnCheckedChangeListener { _, v -> set(v) }
        r.addView(sw)
        Ui.press(r, null, 0f)
        r.setOnClickListener { sw.toggle() }
        col.addView(r)
    }

    private fun row(a: MainActivity, col: LinearLayout, emoji: String, title: String, sub: String, right: View? = null, onClick: () -> Unit) {
        val r = base(a, emoji, title, sub)
        right?.let { r.addView(it) }
        Ui.press(r, null, 0f)
        r.setOnClickListener { onClick() }
        col.addView(r)
    }

    private fun holdText(f: Float = Prefs.holdSpeed): String = (if (f == f.toInt().toFloat()) f.toInt().toString() else f.toString()) + "배속"

    /** 자동으로 건너뛸 구간 고르기 */
    fun sbPick(a: MainActivity) {
        val cats = Sb.CATS
        val sel = BooleanArray(cats.size) { cats[it].first in Prefs.sbCats }
        AlertDialog.Builder(a)
            .setTitle("자동으로 건너뛸 구간")
            .setMultiChoiceItems(cats.map { it.second }.toTypedArray(), sel) { _, i, on -> sel[i] = on }
            .setPositiveButton("저장") { _, _ ->
                val chosen = cats.indices.filter { sel[it] }.map { cats[it].first }.toSet()
                Prefs.sbCats = chosen
                Prefs.sb = chosen.isNotEmpty()
                Hub.refreshSegs()
                a.snack(if (chosen.isEmpty()) "건너뛰기를 껐어요" else "${chosen.size}가지 구간을 건너뛰어요", "⏭️")
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 안드로이드 오토에서 쓰는 법 (깃털 튜브·카튜브) */
    fun carHelp(a: MainActivity) {
        val text = """
            🚗 앱 두 개로 나눠 써요
            · 깃털 튜브: 폰에서 보는 앱. 달리는 중엔 오토 미디어 화면에서 소리로 들어요.
            · 카튜브: 차를 세우면 오토 화면(내비 화면)에 영상을 띄우는 앱.
            · 구독·기록·설정은 둘이 같이 써요. 카튜브를 열면 깃털 튜브에서 듣던 영상을 그 자리부터 이어서 틀어요.

            🅰️ 먼저 한 번만 (오토 개발자 설정)
            1. 휴대폰 설정 → 연결된 기기 → Android Auto
            2. 맨 아래 '버전'을 10번 눌러 개발자 모드 켜기
            3. 오른쪽 위 ⋮ → 개발자 설정 → '알 수 없는 출처' 켜기
            4. 오토 설정 → 런처 맞춤설정에서 카튜브 켜기

            🎬 주차 중 영상 · 카튜브
            차를 세운 상태에서 오토 화면의 카튜브를 눌러요 (폰 안드로이드 15 이상). 출발하면 오토가 화면을 가리고 소리는 이어져요.

            🎧 달리는 중 소리 · 깃털 튜브
            오토 미디어 화면에서 깃털 튜브를 고르면 최근 본 영상·구독 새 영상·이어서 볼 영상과 검색이 나와요.

            🛋️ 동승자 · 이동 중
            달리는 동안 오토 화면(운전석에서 보이는 화면)은 영상을 가려요. 동승자가 폰에서 깃털 튜브를 열면 카튜브에서 보던 영상을 이어서 봐요. 오토에 연결되면 폰 깃털 튜브가 동승자 모드로 바뀌어요.

            🔈 이어폰
            이어폰을 연결하면 오토에 연결돼 있어도 깃털 튜브·카튜브 소리만 이어폰으로 나와요. 내비 소리는 그대로 차로 나가요. 동승자가 보던 중 이어폰이 빠지면 차 스피커로 넘기지 않고 멈춰요.
        """.trimIndent()
        val tv = Ui.tv(a, text, 14f, Ui.fg, null).apply {
            setLineSpacing(0f, 1.35f)
            setPadding(Ui.dp(a, 22), Ui.dp(a, 12), Ui.dp(a, 22), Ui.dp(a, 8))
        }
        AlertDialog.Builder(a)
            .setTitle("안드로이드 오토에서 쓰기")
            .setView(ScrollView(a).apply { addView(tv) })
            .setPositiveButton("확인", null)
            .show()
    }
}
