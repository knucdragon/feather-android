package com.featherx.browser

import android.annotation.SuppressLint
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import kotlin.math.abs

/** 탭 목록 — 찾기, 옆으로 밀어 닫기, 길게 눌러 복제·다른 탭 닫기, 최근 닫은 탭 */
object Tabs {
    var query = ""
    private var search: EditText? = null
    private var list: LinearLayout? = null

    fun render(a: MainActivity, host: LinearLayout, title: TextView) {
        title.text = "탭 ${a.tabs.size}개"
        if (search?.context !== a) { search = null; list = null }
        val s = search ?: EditText(a).also { e ->
            e.hint = "탭 찾기"
            e.textSize = 15f
            e.typeface = a.fontRegular
            e.setSingleLine()
            e.background = a.getDrawable(R.drawable.omni_bg)
            e.setPadding(a.dp(16), 0, a.dp(12), 0)
            e.setTextColor(a.getColor(R.color.text))
            e.setHintTextColor(a.getColor(R.color.text3))
            e.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(x: Editable?) {
                    query = x?.toString()?.trim() ?: ""
                    list?.let { fill(a, it) }
                }
            })
            search = e
        }
        val l = list ?: LinearLayout(a).also { it.orientation = LinearLayout.VERTICAL; list = it }
        if (s.parent !== host || l.parent !== host) {
            (s.parent as? ViewGroup)?.removeView(s)
            (l.parent as? ViewGroup)?.removeView(l)
            host.removeAllViews()
            host.addView(s, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(40)).apply { topMargin = a.dp(4) })
            host.addView(l)
        }
        if (s.text.toString() != query) s.setText(query)
        s.visibility = if (a.tabs.size > 3) View.VISIBLE else View.GONE
        fill(a, l)
    }

    private fun fill(a: MainActivity, l: LinearLayout) {
        l.removeAllViews()
        val q = query
        val shown = a.tabs.filter { q.isEmpty() || it.title.contains(q, true) || it.url.contains(q, true) }.sortedByDescending { it.pinned }
        for (t in shown) l.addView(card(a, t))
        if (shown.isEmpty()) l.addView(label(a, if (q.isEmpty()) "열린 탭이 없음" else "'$q'에 맞는 탭이 없음"))
        if (q.isEmpty() && a.closed.isNotEmpty()) {
            l.addView(label(a, "최근 닫은 탭"))
            for (c in a.closed.take(5)) {
                val row = TextView(a)
                row.text = "↩️  " + c.title.ifEmpty { Urls.display(c.url) }
                row.typeface = a.fontRegular
                row.textSize = 14f
                row.setTextColor(a.getColor(R.color.text2))
                row.isSingleLine = true
                row.ellipsize = android.text.TextUtils.TruncateAt.END
                row.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10))
                row.background = a.getDrawable(a.selectable())
                row.setOnClickListener { a.reopenClosed(c) }
                l.addView(row)
            }
        }
    }

    private fun label(a: MainActivity, text: String) = TextView(a).apply {
        this.text = text
        typeface = a.fontSemi
        textSize = 13f
        setTextColor(a.getColor(R.color.text3))
        setPadding(a.dp(8), a.dp(18), a.dp(8), a.dp(4))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun card(a: MainActivity, t: Tab): View {
        val card = LinearLayout(a)
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        card.background = a.getDrawable(if (t === a.active) R.drawable.card_on_bg else R.drawable.card_bg)
        card.setPadding(a.dp(16), a.dp(12), a.dp(4), a.dp(12))
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        val title = TextView(a)
        title.text = (if (t.pinned) "📍 " else "") + (if (t.secret) "🕶️ " else "") + t.title.ifEmpty { "새 탭" }
        title.typeface = a.fontSemi
        title.textSize = 15f
        title.setTextColor(a.getColor(R.color.text))
        title.isSingleLine = true
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        val sub = TextView(a)
        sub.text = (Urls.display(t.url).ifEmpty { "첫 화면" }) + (if (!t.live && t !== a.active) " · 잠듦" else "") + (if (t.secret) " · 비밀 탭" else "")
        sub.typeface = a.fontRegular
        sub.textSize = 12.5f
        sub.setTextColor(a.getColor(R.color.text3))
        sub.isSingleLine = true
        sub.ellipsize = android.text.TextUtils.TruncateAt.END
        col.addView(title)
        col.addView(sub)
        card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val x = ImageButton(a)
        x.setImageResource(R.drawable.ic_close)
        x.background = a.getDrawable(a.selectableBorderless())
        x.contentDescription = "탭 닫기"
        x.setOnClickListener { a.closeTab(t) }
        // 고정한 탭은 닫기 단추 대신 길게 눌러 '고정 풀기'
        if (t.pinned) {
            x.setImageResource(R.drawable.ic_pin)
            x.contentDescription = "고정한 탭 (누르면 고정 풀기)"
            x.setOnClickListener { a.togglePin(t) }
        }
        card.addView(x, LinearLayout.LayoutParams(a.dp(44), a.dp(44)))
        card.setOnClickListener { a.hideTabs(); a.activate(t) }
        card.setOnLongClickListener { v ->
            val pm = PopupMenu(a, v)
            pm.menu.add(0, 1, 0, "탭 복제")
            if (!t.secret) pm.menu.add(0, 4, 1, if (t.pinned) "고정 풀기" else "탭 고정")
            if (a.tabs.size > 1) pm.menu.add(0, 2, 2, "다른 탭 모두 닫기 (고정 탭 빼고)")
            pm.menu.add(0, 3, 3, "탭 닫기")
            pm.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> { a.hideTabs(); a.openTab(t.url, parent = t, secret = t.secret) }
                    2 -> a.tabs.filter { it !== t && !it.pinned }.forEach { a.closeTab(it) }
                    3 -> a.closeTab(t)
                    4 -> a.togglePin(t)
                }
                true
            }
            pm.show()
            true
        }
        // 옆으로 밀어 닫기
        val slop = ViewConfiguration.get(a).scaledTouchSlop
        var x0 = 0f
        var y0 = 0f
        var drag = false
        card.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = ev.rawX; y0 = ev.rawY; drag = false; false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - x0
                    if (!drag && abs(dx) > slop * 2 && abs(dx) > abs(ev.rawY - y0) * 2) {
                        drag = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        v.cancelLongPress()
                        v.isPressed = false
                    }
                    if (drag) { v.translationX = dx; v.alpha = 1f - minOf(0.7f, abs(dx) / v.width) }
                    drag
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!drag) return@setOnTouchListener false
                    drag = false
                    val dx = ev.rawX - x0
                    if (ev.actionMasked == MotionEvent.ACTION_UP && abs(dx) > v.width / 3f && t.pinned) {
                        a.toast("고정한 탭 — 길게 눌러 고정을 풀고 닫음")
                        v.animate().translationX(0f).alpha(1f).setDuration(120).start()
                    } else if (ev.actionMasked == MotionEvent.ACTION_UP && abs(dx) > v.width / 3f) {
                        v.animate().translationX(if (dx > 0) v.width.toFloat() else -v.width.toFloat()).alpha(0f).setDuration(120)
                            .withEndAction { a.closeTab(t) }.start()
                    } else v.animate().translationX(0f).alpha(1f).setDuration(120).start()
                    true
                }
                else -> drag
            }
        }
        card.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dp(8) }
        return card
    }
}
