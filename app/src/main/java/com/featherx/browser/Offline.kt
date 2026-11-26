package com.featherx.browser

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrintManager
import java.io.File
import java.io.FileNotFoundException

/**
 * 페이지 통째로 저장 (인터넷 없이 읽기) · PDF로 저장·인쇄
 * - 저장본은 읽기 목록 항목과 짝 (files/offline/<항목 id>.mht) — '다 읽음'을 누르면 같이 지움
 * - 저장본은 웹 엔진이 스크립트를 돌리지 않는 보관 형식(MHTML)이라 안전함
 */
object Offline {
    private val ID = Regex("^[A-Za-z0-9_-]{1,40}$")

    fun dir(ctx: Context) = File(ctx.filesDir, "offline")

    fun file(ctx: Context, id: String): File? = if (ID.matches(id)) File(dir(ctx), "$id.mht") else null

    fun has(ctx: Context, id: String) = file(ctx, id)?.isFile == true

    fun size(ctx: Context, id: String) = file(ctx, id)?.length() ?: 0L

    fun uri(ctx: Context, id: String): Uri = Uri.parse("content://${ctx.packageName}.offline/$id.mht")

    fun isOffline(ctx: Context, url: String) = url.startsWith("content://${ctx.packageName}.offline/")

    /** 지금 페이지를 읽기 목록에 넣고 통째로 저장 */
    fun save(a: MainActivity, t: Tab) {
        val v = t.view ?: return
        if (!Urls.isHttp(t.url) || t.secret) return a.toast("이 페이지는 저장할 수 없음")
        val item = a.reading.find(t.url) ?: a.reading.add(t.title.ifEmpty { Urls.defaultTitle(t.url) }, t.url) ?: return a.toast("저장하지 못함")
        a.saveReading()
        val f = file(a, item.id) ?: return
        f.parentFile?.mkdirs()
        a.toast("저장하는 중…")
        v.saveWebArchive(f.absolutePath, false) { path ->
            if (path == null || !f.isFile || f.length() == 0L) {
                f.delete()
                a.toast("저장하지 못함 (이 페이지는 통째로 저장이 안 됨)")
            } else {
                a.toast("저장함 (%.1fMB) — 읽기 목록에서 인터넷 없이 열 수 있음".format(f.length() / 1_048_576.0))
                a.sendToPages("reading", PageHost.readingJson(a))
            }
        }
    }

    /** 저장본 열기 — 그 탭만 잠깐 앱 안 파일을 열 수 있게 하고, 다른 페이지로 가면 다시 닫음 */
    fun open(a: MainActivity, t: Tab, id: String) {
        if (!has(a, id)) return a.toast("저장본이 없음")
        val v = t.view ?: return
        v.settings.allowContentAccess = true
        v.loadUrl(uri(a, id).toString())
    }

    fun remove(ctx: Context, id: String) {
        file(ctx, id)?.delete()
    }

    /** 읽기 목록에 없는 저장본 정리 (목록에서 지운 뒤 남은 것) */
    fun prune(a: MainActivity) {
        val keep = a.reading.items.map { "${it.id}.mht" }.toSet()
        dir(a).listFiles()?.forEach { if (it.name !in keep) it.delete() }
    }

    /** PDF로 저장·인쇄 — 안드로이드 인쇄 화면 ('PDF로 저장'을 고르면 파일로) */
    fun print(a: MainActivity, t: Tab) {
        val v = t.view ?: return
        val name = Downloads.clean(t.title.ifEmpty { Urls.defaultTitle(t.url) }).take(80)
        try {
            val pm = a.getSystemService(Context.PRINT_SERVICE) as PrintManager
            pm.print(name, v.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
        } catch (_: Exception) {
            a.toast("인쇄 화면을 열지 못함")
        }
    }
}

/** 저장본(MHTML)을 웹 엔진에 넘기는 통로 — 읽기만, files/offline/<id>.mht만, 밖에 공개 안 함 */
class OfflinePages : ContentProvider() {
    override fun onCreate() = true

    private fun file(uri: Uri): File? {
        val ctx = context ?: return null
        if (uri.pathSegments.size != 1) return null
        val id = uri.lastPathSegment?.removeSuffix(".mht") ?: return null
        return Offline.file(ctx, id)?.takeIf { it.isFile }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("읽기만 가능")
        val f = file(uri) ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "multipart/related"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
