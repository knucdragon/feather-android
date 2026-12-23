package com.featherx.tube

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView

/** 아래에서 올라오는 작은 판 (유튜브 플레이어 ⚙ 메뉴처럼) */
object Sheet {
    fun open(a: android.app.Activity, title: String?, build: (LinearLayout, Dialog) -> Unit): Dialog {
        val d = Dialog(a)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col = Ui.lin(a).apply { setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 18)) }
        col.addView(View(a).apply { background = Ui.rect(Ui.line, Ui.dp(a, 3).toFloat()) }, Ui.lp(Ui.dp(a, 40), Ui.dp(a, 5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = Ui.dp(a, 6) })
        if (title != null) col.addView(Ui.tv(a, title, 18f, Ui.fg, Ui.title(a)).apply { setPadding(Ui.dp(a, 20), Ui.dp(a, 8), Ui.dp(a, 20), Ui.dp(a, 6)) })
        build(col, d)
        val sc = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(col) }
        sc.background = GradientDrawable().apply {
            setColor(Ui.bg)
            val r = Ui.dp(a, 20).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        d.setContentView(sc)
        d.window?.let { w ->
            val dm = a.resources.displayMetrics
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            // 가로(전체 화면·오토)는 가운데 좁게
            val width = if (dm.widthPixels > dm.heightPixels) minOf(dm.widthPixels, Ui.dp(a, 560)) else ViewGroup.LayoutParams.MATCH_PARENT
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            w.attributes = w.attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        d.show()
        return d
    }

    /** 한 줄: 그림 · 이름 · (오른쪽) 지금 값 */
    fun row(a: android.app.Activity, col: LinearLayout, emoji: String, title: String, value: String, onClick: () -> Unit) {
        val r = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(a, 20), Ui.dp(a, 13), Ui.dp(a, 20), Ui.dp(a, 13)) }
        r.addView(Ui.emo(a, emoji, 19f), Ui.lp(Ui.dp(a, 28), -2))
        r.addView(Ui.tv(a, title, 15.5f, Ui.fg, Ui.semi(a), 1), Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 12) })
        r.addView(Ui.tv(a, value, 14f, Ui.fg2, null, 1).apply { gravity = Gravity.END }, Ui.lp(-2, -2).apply { marginStart = Ui.dp(a, 8) })
        Ui.press(r, null, 0f)
        r.setOnClickListener { onClick() }
        col.addView(r)
    }

    /** 하나 고르기 (지금 값에 ✓) */
    fun pick(a: android.app.Activity, title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
        open(a, title) { col, d ->
            options.forEachIndexed { n, label ->
                val r = Ui.lin(a, false, Gravity.CENTER_VERTICAL).apply { setPadding(Ui.dp(a, 20), Ui.dp(a, 13), Ui.dp(a, 20), Ui.dp(a, 13)) }
                r.addView(Ui.tv(a, if (n == selected) "✓" else "", 16f, Ui.BLUE, Ui.semi(a)).apply { gravity = Gravity.CENTER }, Ui.lp(Ui.dp(a, 28), -2))
                r.addView(Ui.tv(a, label, 15.5f, if (n == selected) Ui.fg else Ui.fg2, if (n == selected) Ui.semi(a) else Ui.reg(a), 1), Ui.lp(0, -2, 1f).apply { marginStart = Ui.dp(a, 8) })
                Ui.press(r, null, 0f)
                r.setOnClickListener {
                    d.dismiss()
                    onPick(n)
                }
                col.addView(r)
            }
        }
    }
}
