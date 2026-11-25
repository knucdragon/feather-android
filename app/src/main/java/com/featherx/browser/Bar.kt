package com.featherx.browser

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.TextView
import kotlin.math.abs

/**
 * 막대 하나 (뒤로 · 주소창 · 고른 버튼 · 탭 · 메뉴)
 * - 아래(기본) 또는 위. 아래일 때는 스크롤하면 숨겨 페이지를 화면 끝까지 씀 (막대를 페이지 위에 겹쳐 띄움)
 * - 주소창을 옆으로 밀면 옆 탭으로, 뒤로를 길게 누르면 방문 목록, 주소창을 길게 누르면 붙여넣고 이동
 */
class Bar(private val a: MainActivity) {
    val view: View = LayoutInflater.from(a).inflate(R.layout.bar, null)
    val url: EditText = view.findViewById(R.id.url)
    val site: ImageButton = view.findViewById(R.id.btn_site)
    /** 방패 배지 — 이 페이지에서 막은 수 */
    val siteCount: android.widget.TextView = view.findViewById(R.id.site_count)

    fun showBlocked(t: Tab) {
        val n = if (t.shieldOn && !t.internal && Urls.isHttp(t.url)) t.blocked.get() else 0
        val text = if (n > 99) "99+" else n.toString()
        if (n <= 0) { if (siteCount.visibility != View.GONE) siteCount.visibility = View.GONE; return }
        if (siteCount.text != text) siteCount.text = text
        if (siteCount.visibility != View.VISIBLE) siteCount.visibility = View.VISIBLE
    }
    val reload: ImageButton = view.findViewById(R.id.btn_reload)
    val back: ImageButton = view.findViewById(R.id.btn_back)
    val custom: ImageButton = view.findViewById(R.id.btn_custom)
    val tabs: View = view.findViewById(R.id.btn_tabs)
    val tabCount: TextView = view.findViewById(R.id.tab_count)
    val menu: View = view.findViewById(R.id.btn_menu)
    private val omni: View = view.findViewById(R.id.omni)
    private val lineTop: View = view.findViewById(R.id.bar_line_top)
    private val lineBottom: View = view.findViewById(R.id.bar_line_bottom)

    /** 겹쳐 띄우기(스크롤하면 숨김) 중인지 */
    var overlay = false
        private set
    private var hidden = 0f
    private var snap: ValueAnimator? = null
    private val heightPx get() = view.height.takeIf { it > 0 } ?: a.dp(49)

    /** 설정대로 막대 놓기 */
    fun place() {
        val p = a.prefs
        val top = p.barPos == "top"
        overlay = !top && p.barHide
        (view.parent as? ViewGroup)?.removeView(view)
        lineTop.visibility = if (top) View.GONE else View.VISIBLE
        lineBottom.visibility = if (top) View.VISIBLE else View.GONE
        hidden = 0f
        view.translationY = 0f
        when {
            top -> a.slotTop.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            overlay -> a.content.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            else -> a.slotBottom.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        setButton(p.barButton)
    }

    /** 페이지 스크롤에 따라 숨기기 (아래로 내리면 숨고, 올리면 나타남) */
    fun onScroll(dy: Int, atTop: Boolean, atBottom: Boolean) {
        if (!overlay || a.isTyping()) return
        snap?.cancel()
        hidden = (hidden + dy).coerceIn(0f, heightPx.toFloat())
        if (atTop || atBottom) hidden = 0f
        view.translationY = hidden
        a.statusBarFollow(hidden >= heightPx)
    }

    /** 손을 떼면 반쯤 걸친 막대를 끝까지 숨기거나 보이기 */
    fun settle() {
        if (!overlay || hidden == 0f || hidden >= heightPx) return
        animateTo(if (hidden > heightPx / 2f) heightPx.toFloat() else 0f)
    }

    fun show() {
        if (hidden == 0f) return
        animateTo(0f)
    }

    private fun animateTo(target: Float) {
        snap?.cancel()
        snap = ValueAnimator.ofFloat(hidden, target).apply {
            duration = 160
            addUpdateListener { v ->
                hidden = v.animatedValue as Float
                view.translationY = hidden
            }
            start()
        }
        a.statusBarFollow(target > 0f)
    }

    /** 비밀 탭이면 막대를 보라빛으로 */
    fun tint(secret: Boolean) {
        val bar = a.getColor(if (secret) R.color.secret_bar else R.color.bar)
        val om = a.getColor(if (secret) R.color.secret_omni else R.color.omni)
        view.setBackgroundColor(bar)
        omni.backgroundTintList = ColorStateList.valueOf(om)
        url.setTextColor(a.getColor(if (secret) R.color.secret_text else R.color.text))
        val ic = ColorStateList.valueOf(a.getColor(if (secret) R.color.secret_text else R.color.icon))
        listOf(site, reload, back, custom, menu as ImageButton).forEach { it.imageTintList = ic }
        tabCount.setTextColor(ic)
        a.window.statusBarColor = bar
        a.window.navigationBarColor = bar
    }

    fun setButton(kind: String) {
        val (icon, label) = BUTTONS[kind] ?: (0 to "")
        if (icon == 0) {
            custom.visibility = View.GONE
            return
        }
        custom.visibility = View.VISIBLE
        custom.setImageResource(icon)
        custom.contentDescription = label
    }

    @SuppressLint("ClickableViewAccessibility")
    fun bind() {
        custom.setOnClickListener { a.barAction(a.prefs.barButton) }
        // 뒤로 길게: 방문 목록
        back.setOnLongClickListener { showHistory(); true }
        // 주소창 길게(입력 중이 아닐 때): 붙여넣고 이동 · 주소 복사
        url.setOnLongClickListener {
            if (url.hasFocus()) return@setOnLongClickListener false
            val pm = PopupMenu(a, url)
            val clip = a.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(a)?.toString()?.trim()
            if (!clip.isNullOrEmpty()) pm.menu.add(0, 1, 0, "붙여넣고 이동")
            if (a.active?.let { Urls.isHttp(it.url) } == true) pm.menu.add(0, 2, 1, "주소 복사")
            pm.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> clip?.let { a.submitUrl(it) }
                    2 -> a.active?.let { a.copy(it.url) }
                }
                true
            }
            if (pm.menu.size() > 0) pm.show()
            true
        }
        // 주소창을 옆으로 밀어 탭 바꾸기
        val slop = ViewConfiguration.get(a).scaledTouchSlop
        var x0 = 0f
        var y0 = 0f
        var swiping = false
        url.setOnTouchListener { v, ev ->
            if (url.hasFocus()) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = ev.rawX; y0 = ev.rawY; swiping = false; false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - x0
                    val dy = ev.rawY - y0
                    if (!swiping && abs(dx) > slop * 2 && abs(dx) > abs(dy) * 2 && a.tabs.size > 1) {
                        swiping = true
                        val c = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                        v.onTouchEvent(c)
                        c.recycle()
                    }
                    if (swiping) url.translationX = dx * 0.4f
                    swiping
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!swiping) return@setOnTouchListener false
                    swiping = false
                    url.animate().translationX(0f).setDuration(120).start()
                    val dx = ev.rawX - x0
                    if (ev.actionMasked == MotionEvent.ACTION_UP && abs(dx) > a.dp(56)) a.switchTab(if (dx < 0) 1 else -1)
                    true
                }
                else -> swiping
            }
        }
        // 탭 버튼 길게: 새 탭 · 새 비밀 탭 · 이 탭 닫기 · 닫은 탭 다시 열기
        tabs.setOnLongClickListener { v ->
            val pm = PopupMenu(a, v)
            pm.menu.add(0, 1, 0, "새 탭")
            pm.menu.add(0, 2, 1, "새 비밀 탭")
            pm.menu.add(0, 3, 2, "이 탭 닫기")
            if (a.closed.isNotEmpty()) pm.menu.add(0, 4, 3, "닫은 탭 다시 열기")
            pm.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> a.openTab(Urls.NEWTAB)
                    2 -> a.openSecretTab()
                    3 -> a.active?.let { a.closeTab(it) }
                    4 -> a.reopenClosed()
                }
                true
            }
            pm.show()
            true
        }
    }

    /** 뒤로 방문 목록 (최근 것부터 12개) */
    private fun showHistory() {
        val v = a.active?.view ?: return
        val list = v.copyBackForwardList()
        val cur = list.currentIndex
        if (cur <= 0) return
        val pm = PopupMenu(a, back)
        var n = 0
        var i = cur - 1
        while (i >= 0 && n < 12) {
            val item = list.getItemAtIndex(i)
            val title = item.title?.takeIf { it.isNotBlank() && !it.startsWith("http") } ?: Urls.display(item.url).ifEmpty { "첫 화면" }
            pm.menu.add(0, i, n, title.take(60))
            i--
            n++
        }
        pm.setOnMenuItemClickListener { item ->
            a.markNav(a.active)
            v.goBackOrForward(item.itemId - cur)
            true
        }
        pm.show()
    }

    companion object {
        /** 막대에 둘 수 있는 버튼 (아이콘, 이름) */
        val BUTTONS = linkedMapOf(
            "home" to (R.drawable.ic_home to "첫 화면"),
            "newtab" to (R.drawable.ic_add to "새 탭"),
            "secret" to (R.drawable.ic_secret to "새 비밀 탭"),
            "forward" to (R.drawable.ic_forward to "앞으로"),
            "reload" to (R.drawable.ic_refresh to "새로 고침"),
            "bookmark" to (R.drawable.ic_star to "즐겨찾기 추가"),
            "share" to (R.drawable.ic_share to "공유"),
            "reader" to (R.drawable.ic_reader to "읽기 모드"),
            "translate" to (R.drawable.ic_translate to "번역"),
            "find" to (R.drawable.ic_search to "페이지에서 찾기"),
            "none" to (0 to "없음"),
        )
    }
}
