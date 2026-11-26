package com.featherx.browser

import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.google.mlkit.genai.common.DownloadCallback
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.StreamingCallback
import com.google.mlkit.genai.summarization.Summarization
import com.google.mlkit.genai.summarization.SummarizationRequest
import com.google.mlkit.genai.summarization.Summarizer
import com.google.mlkit.genai.summarization.SummarizerOptions

/**
 * 기기 안 AI 요약 (ML Kit GenAI · 제미나이 나노) — 글이 휴대폰 밖으로 나가지 않음
 * - 지원하는 휴대폰(갤럭시 S25·S26 등)에서만 메뉴에 보임, 한국어·영어·일본어 글
 * - 지원 확인은 일주일에 한 번만 (AI 엔진에 붙는 비용을 앱을 열 때마다 내지 않게)
 * - 앱을 켤 때는 아무것도 하지 않음 — 메뉴를 처음 열 때 뒤에서 확인
 */
object Summary {
    private const val KEY = "ai_sum"
    private const val WEEK = 7 * 86_400_000L
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "feather-ai").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val clients = HashMap<Int, Summarizer>()
    @Volatile private var checking = false

    /** 메뉴에 보일지 (지난 확인 결과) */
    fun shown(a: MainActivity): Boolean = a.prefs.p.getString(KEY, "")?.startsWith("ok") == true

    /** 일주일에 한 번 뒤에서 지원 확인 — 결과는 다음에 메뉴를 열 때 반영 */
    fun checkLater(a: MainActivity) {
        val p = a.prefs.p
        val at = p.getLong("${KEY}_at", 0)
        if (checking || System.currentTimeMillis() - at < WEEK) return
        if (android.os.Build.VERSION.SDK_INT < 31) {
            p.edit().putString(KEY, "no").putLong("${KEY}_at", System.currentTimeMillis()).apply()
            return
        }
        checking = true
        val ctx = a.applicationContext
        pool.execute {
            val st = try {
                client(ctx, SummarizerOptions.Language.KOREAN).checkFeatureStatus().get()
            } catch (_: Throwable) {
                FeatureStatus.UNAVAILABLE
            }
            val ok = st == FeatureStatus.AVAILABLE || st == FeatureStatus.DOWNLOADABLE || st == FeatureStatus.DOWNLOADING
            p.edit().putString(KEY, if (ok) "ok" else "no").putLong("${KEY}_at", System.currentTimeMillis()).apply()
            checking = false
        }
    }

    @Synchronized
    private fun client(ctx: android.content.Context, lang: Int): Summarizer {
        clients[lang]?.let { return it }
        // 앱 시작 때 하던 ML Kit 준비를 처음 쓸 때로 미룸 (매니페스트에서 MlKitInitProvider를 뺌)
        com.google.mlkit.common.sdkinternal.MlKitContext.initializeIfNeeded(ctx.applicationContext)
        val opts = SummarizerOptions.builder(ctx)
            .setInputType(SummarizerOptions.InputType.ARTICLE)
            .setOutputType(SummarizerOptions.OutputType.THREE_BULLETS)
            .setLanguage(lang)
            .setLongInputAutoTruncationEnabled(true)
            .build()
        return Summarization.getClient(opts).also { clients[lang] = it }
    }

    /** 글의 언어 — 한글·가나·영문 글자 수로 (지원 안 하는 언어면 null) */
    fun language(text: String): Int? {
        var ko = 0
        var ja = 0
        var en = 0
        var other = 0
        val n = minOf(text.length, 4000)
        for (i in 0 until n) {
            val c = text[i]
            when {
                c in '가'..'힣' || c in 'ㄱ'..'ㆎ' -> ko++
                c in '぀'..'ヿ' -> ja++
                c in 'a'..'z' || c in 'A'..'Z' -> en++
                c in '一'..'鿿' -> other++ // 한자 (일본어 글이면 가나가 같이 나옴)
                Character.isLetter(c) -> other++
            }
        }
        return when {
            ko >= 30 && ko * 3 >= ja + other -> SummarizerOptions.Language.KOREAN
            ja >= 30 -> SummarizerOptions.Language.JAPANESE
            en >= 150 && en > other * 2 -> SummarizerOptions.Language.ENGLISH
            else -> null
        }
    }

    /** 이 페이지 요약 — 본문은 읽기 모드와 같은 방법으로 뽑음 */
    fun run(a: MainActivity, t: Tab) {
        Reader.extract(a, t) { o ->
            val text = o?.optString("text")?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            if (text.length < 400) return@extract a.toast("요약할 만큼 긴 글이 없음")
            val lang = language(text) ?: return@extract a.toast("한국어·영어·일본어 글만 요약할 수 있음")
            show(a, o?.optString("title").orEmpty().ifEmpty { t.title }, text, lang)
        }
    }

    private fun show(a: MainActivity, title: String, text: String, lang: Int) {
        val pad = a.dp(22)
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, a.dp(6), pad, a.dp(4))
        val head = TextView(a)
        head.text = title
        head.textSize = 14f
        head.typeface = a.fontSemi
        head.setTextColor(a.getColor(R.color.text2))
        head.maxLines = 2
        box.addView(head)
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal)
        bar.isIndeterminate = true
        box.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, a.dp(14)).apply { topMargin = a.dp(10) })
        val out = TextView(a)
        out.textSize = 15.5f
        out.typeface = a.fontRegular
        out.setTextColor(a.getColor(R.color.text))
        out.setLineSpacing(a.dp(4).toFloat(), 1f)
        out.setTextIsSelectable(true)
        out.setPadding(0, a.dp(10), 0, 0)
        out.text = "요약하는 중…"
        box.addView(out)
        val note = TextView(a)
        note.textSize = 12f
        note.typeface = a.fontRegular
        note.setTextColor(a.getColor(R.color.text3))
        note.setPadding(0, a.dp(10), 0, 0)
        note.text = "휴대폰 안에서 요약함 — 글이 밖으로 나가지 않음. AI 요약은 틀릴 수 있음"
        box.addView(note)
        val scroll = ScrollView(a)
        scroll.addView(box)
        var closed = false
        val d = AlertDialog.Builder(a).setTitle("✨ AI 요약").setView(scroll)
            .setPositiveButton("닫기", null)
            .setNeutralButton("복사", null)
            .create()
        d.setOnDismissListener { closed = true }
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { a.copy(out.text.toString()) }
        }
        d.show()

        val sb = StringBuilder()
        fun fail(msg: String) { a.ui.post { if (!closed) { bar.visibility = android.view.View.GONE; out.text = msg } } }
        fun pretty(s: String) = s.lines().filter { it.isNotBlank() }.joinToString("\n\n") { "• " + it.trim().removePrefix("*").removePrefix("-").trim() }
        val ctx = a.applicationContext
        pool.execute {
            try {
                val c = client(ctx, lang)
                var st = c.checkFeatureStatus().get()
                if (st == FeatureStatus.UNAVAILABLE) return@execute fail("이 휴대폰에서는 AI 요약을 쓸 수 없음")
                if (st == FeatureStatus.DOWNLOADABLE || st == FeatureStatus.DOWNLOADING) {
                    a.ui.post { if (!closed) out.text = "처음 한 번만 AI 모델을 받는 중… (와이파이 권장)" }
                    var total = 0L
                    c.downloadFeature(object : DownloadCallback {
                        override fun onDownloadStarted(bytesToDownload: Long) { total = bytesToDownload }
                        override fun onDownloadProgress(totalBytesDownloaded: Long) {
                            if (total > 0) a.ui.post {
                                if (!closed) { bar.isIndeterminate = false; bar.progress = (totalBytesDownloaded * 100 / total).toInt() }
                            }
                        }
                        override fun onDownloadCompleted() {}
                        override fun onDownloadFailed(e: GenAiException) {}
                    }).get()
                    st = c.checkFeatureStatus().get()
                    if (st != FeatureStatus.AVAILABLE) return@execute fail("AI 모델을 받지 못함 — 잠시 뒤 다시 해 봄")
                    a.ui.post { if (!closed) { bar.isIndeterminate = true; out.text = "요약하는 중…" } }
                }
                if (closed) return@execute
                val req = SummarizationRequest.builder(text.take(12_000)).build()
                val res = c.runInference(req, StreamingCallback { piece ->
                    synchronized(sb) { sb.append(piece) }
                    val now = synchronized(sb) { sb.toString() }
                    a.ui.post { if (!closed) out.text = pretty(now) }
                }).get()
                val final = res.summary.ifEmpty { synchronized(sb) { sb.toString() } }
                a.ui.post {
                    if (closed) return@post
                    bar.visibility = android.view.View.GONE
                    out.text = if (final.isBlank()) "요약을 만들지 못함" else pretty(final)
                }
            } catch (e: Throwable) {
                fail("요약하지 못함 — " + (e.cause?.message ?: e.message ?: "알 수 없는 문제").take(120))
            }
        }
    }
}
