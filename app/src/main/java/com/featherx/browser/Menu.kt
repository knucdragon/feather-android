package com.featherx.browser

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 메뉴 — 막대 쪽에서 올라오는 판
 * 맨 위 줄: 앞으로 · 새로 고침 · 즐겨찾기 · 공유 · 첫 화면 (막대에서 뺀 버튼)
 * 아래: 두 줄씩 놓은 기능 (페이지에 따라 달라짐)
 */
object Menu {
    private var sheet: View? = null

    fun close(a: MainActivity): Boolean {
        if (sheet?.context !== a) sheet = null
        val s = sheet ?: return false
        a.overlay.removeView(s)
        sheet = null
        if (a.overlay.childCount == 0) a.overlay.visibility = View.GONE
        return true
    }

    fun show(a: MainActivity) {
        if (close(a)) return
        val t = a.active ?: return
        a.hideKeyboard()
        val web = Urls.isHttp(t.url)
        val top = a.prefs.barPos == "top"
        Summary.checkLater(a) // 일주일에 한 번, 뒤에서 (기기 안 AI 요약을 쓸 수 있는지)

        val scrim = FrameLayout(a)
        scrim.setBackgroundColor(a.getColor(R.color.scrim))
        scrim.setOnClickListener { close(a) }

        val card = LinearLayout(a)
        card.orientation = LinearLayout.VERTICAL
        card.background = a.getDrawable(R.drawable.sheet_bg)
        card.elevation = a.dp(8).toFloat()
        card.setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8))
        card.isClickable = true

        // 맨 위 줄
        val quick = LinearLayout(a)
        quick.orientation = LinearLayout.HORIZONTAL
        fun q(icon: Int, label: String, enabled: Boolean = true, f: () -> Unit) {
            val b = ImageButton(a)
            b.setImageResource(icon)
            b.background = a.getDrawable(a.selectableBorderless())
            b.contentDescription = label
            b.alpha = if (enabled) 1f else 0.35f
            b.setOnClickListener { if (enabled) { close(a); f() } }
            b.setOnLongClickListener { a.toast(label); true }
            quick.addView(b, LinearLayout.LayoutParams(0, a.dp(48), 1f))
        }
        val v = t.view
        q(R.drawable.ic_forward, "앞으로", v?.canGoForward() == true) { a.barAction("forward") }
        q(R.drawable.ic_refresh, "새로 고침", web) { v?.reload() }
        q(if (a.bookmarks.find(t.url) != null) R.drawable.ic_star_on else R.drawable.ic_star, "즐겨찾기 추가", web) { a.toggleBookmark(t) }
        q(R.drawable.ic_share, "공유", web) { a.share(t) }
        q(R.drawable.ic_home, "첫 화면") { a.go(t, Urls.NEWTAB) }
        card.addView(quick)
        card.addView(line(a))

        val items = ArrayList<Pair<String, () -> Unit>>()
        fun item(label: String, f: () -> Unit) = items.add(label to f)
        item("🗂️ 새 탭") { a.openTab(Urls.NEWTAB) }
        item("🕶️ 새 비밀 탭") { a.openSecretTab() }
        item("⭐ 즐겨찾기") { a.go(t, "${Urls.INTERNAL}/bookmarks") }
        item("🕘 방문 기록") { a.go(t, "${Urls.INTERNAL}/history") }
        item("📚 읽기 목록") { a.go(t, "${Urls.INTERNAL}/reading") }
        item("⬇️ 다운로드") { Features.downloads(a) }
        if (a.closed.isNotEmpty()) item("↩️ 닫은 탭 다시 열기") { a.reopenClosed() }
        if (web) {
            if (a.saverOn && t.imagesSite != t.pageHost?.let { Urls.site(it) }) item("🖼️ 이미지 보기") { a.showImages(t) }
            item("🔍 페이지에서 찾기") { a.openFind() }
            if (Summary.shown(a)) item("✨ AI 요약") { Summary.run(a, t) }
            item("📖 읽기 모드") { Reader.open(a, t) }
            item("🔊 읽어 주기") { Reader.open(a, t, speak = true) }
            item("🌐 번역") { Features.translate(a, t) }
            item((if (t.desktop) "✅ " else "🖥️ ") + "PC 버전") { a.toggleDesktop(t) }
            item("⏩ 재생 속도") { Video.speedDialog(a, t) }
            item("✂️ 요소 숨기기") { Picker.start(a, t) }
            item("🅰️ 글자 크기") { Features.zoomDialog(a, t) }
            item("📌 홈 화면에 추가") { Features.addToHome(a, t) }
            item("📚 읽기 목록에 추가") { Features.addReading(a, t) }
            if (!t.secret) item("📥 오프라인 저장") { Offline.save(a, t) }
            item("🖨️ PDF 저장·인쇄") { Offline.print(a, t) }
            item("🔳 QR 코드") { Qr.show(a, t) }
            item("🔗 깨끗한 링크 복사") { a.copy(LinkClean.clean(t.url)) }
            item("🛡️ 사이트 설정 · ${t.blocked.get()}개 막음") { a.showSiteInfo() }
            if (t.pageHost == "m.youtube.com") item("🩺 유튜브 진단 복사") { ytDiag(a, t) }
            item("🧭 다른 브라우저로 열기") { External.openCustomTab(a, t.url, a.getColor(R.color.bar)) }
            if (Features.torInstalled(a)) item("🧅 Tor 브라우저로 열기") { Features.openTor(a, t.url) }
        }
        if (!t.secret) item(if (t.pinned) "📍 탭 고정 풀기" else "📍 탭 고정") { a.togglePin(t) }
        // 지난번 비정상 종료 기록 (최근 2주) — 붙여 주면 원인을 정확히 찾음
        Crash.report(a)?.let { r -> item("🩺 오류 기록 복사") { a.copy(r); a.toast("오류 기록을 복사했어요 — Claude 대화창에 붙여넣어 주세요") } }
        item("🔥 모두 지우기") { a.fire() }
        item("⚙️ 설정") { a.go(t, "${Urls.INTERNAL}/settings") }
        item("⏻ 종료") { a.exitApp() }

        val list = LinearLayout(a)
        list.orientation = LinearLayout.VERTICAL
        var row: LinearLayout? = null
        items.forEachIndexed { i, (label, f) ->
            if (i % 2 == 0) {
                row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
                list.addView(row)
            }
            val tv = TextView(a)
            tv.text = label
            tv.typeface = a.fontRegular
            tv.textSize = 14.5f
            tv.setTextColor(a.getColor(R.color.text))
            tv.gravity = Gravity.CENTER_VERTICAL
            tv.isSingleLine = true
            tv.ellipsize = android.text.TextUtils.TruncateAt.END
            tv.setPadding(a.dp(12), 0, a.dp(8), 0)
            tv.background = a.getDrawable(a.selectable())
            tv.setOnClickListener { close(a); f() }
            row!!.addView(tv, LinearLayout.LayoutParams(0, a.dp(46), 1f))
        }
        if (items.size % 2 == 1) row?.addView(View(a), LinearLayout.LayoutParams(0, a.dp(46), 1f))
        val scroll = ScrollView(a)
        scroll.addView(list)
        val maxH = (a.resources.displayMetrics.heightPixels * 0.62f).toInt()
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.post { if (scroll.height > maxH) scroll.layoutParams = scroll.layoutParams.apply { height = maxH } }

        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, if (top) Gravity.TOP else Gravity.BOTTOM)
        lp.setMargins(a.dp(8), a.dp(8), a.dp(8), if (top) 0 else (if (a.bar.overlay) a.dp(56) else a.dp(8)))
        scrim.addView(card, lp)
        a.overlay.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        a.overlay.visibility = View.VISIBLE
        a.overlay.bringToFront()
        a.bar.show()
        a.bar.view.bringToFront()
        sheet = scrim
    }

    /** 유튜브 가짜 로딩 진단 — 페이지가 모아 둔 기록(영상 ID·제목 없이 별칭·시각·상태만)을 클립보드로 */
    private fun ytDiag(a: MainActivity, t: Tab) {
        val v = t.view ?: return
        v.evaluateJavascript("(function(){try{var s=document[Symbol.for('fbyt')];return s&&s.dump?s.dump():'';}catch(e){return '';}})()") { r ->
            val s = try { org.json.JSONArray("[$r]").optString(0, "") } catch (_: Exception) { "" }
            if (s.isBlank()) {
                a.toast("진단 기록이 없어요 — 광고 차단을 켠 채로 유튜브 영상을 한 번 열어 주세요")
            } else {
                a.copy(s)
                a.toast("유튜브 진단을 복사했어요 — Claude 대화창에 붙여넣어 주세요")
            }
        }
    }

    private fun line(a: MainActivity) = View(a).apply {
        setBackgroundColor(a.getColor(R.color.line))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { setMargins(0, a.dp(4), 0, a.dp(4)) }
    }
}
