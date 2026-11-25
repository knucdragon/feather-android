package com.featherx.browser

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import java.io.File

/** 홈 화면 검색 위젯 — 누르면 새 탭 주소창, 🕶️는 새 비밀 탭 */
class SearchWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_search)
        rv.setOnClickPendingIntent(R.id.w_search, launch(ctx, 1, MainActivity.EXTRA_FOCUS))
        rv.setOnClickPendingIntent(R.id.w_secret, launch(ctx, 2, MainActivity.EXTRA_SECRET))
        mgr.updateAppWidget(ids, rv)
    }

    private fun launch(ctx: Context, code: Int, extra: String) = PendingIntent.getActivity(
        ctx, code, Intent(ctx, MainActivity::class.java).setAction("com.featherx.browser.WIDGET$code").putExtra(extra, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** 홈 화면 즐겨찾기 위젯 — 즐겨찾기(없으면 첫 화면 바로 가기) 앞의 4곳 */
class LinksWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_links)
        val links = links(ctx)
        val slots = intArrayOf(R.id.w_l1, R.id.w_l2, R.id.w_l3, R.id.w_l4)
        slots.forEachIndexed { i, id ->
            val l = links.getOrNull(i)
            if (l == null) {
                rv.setTextViewText(id, "")
                rv.setOnClickPendingIntent(id, null)
            } else {
                rv.setTextViewText(id, Ntp.shortTitle(l.first).ifEmpty { Urls.defaultTitle(l.second) })
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(l.second), ctx, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_SHORTCUT, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                rv.setOnClickPendingIntent(id, PendingIntent.getActivity(ctx, 10 + i, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
        }
        mgr.updateAppWidget(ids, rv)
    }

    private fun links(ctx: Context): List<Pair<String, String>> {
        fun read(n: String) = try { File(ctx.filesDir, n).takeIf { it.isFile }?.readText() } catch (_: Exception) { null }
        val bm = Bookmarks.parse(read("bookmarks.json")).items.map { it.title to it.url }
        if (bm.isNotEmpty()) return bm.take(4)
        return Ntp.parse(read("ntp.json")).tiles.map { it.title to it.url }.take(4)
    }

    companion object {
        /** 즐겨찾기가 바뀌면 위젯도 새로 */
        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, LinksWidget::class.java))
            if (ids.isEmpty()) return
            ctx.sendBroadcast(Intent(ctx, LinksWidget::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids))
        }
    }
}
