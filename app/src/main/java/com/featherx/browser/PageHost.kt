package com.featherx.browser

import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 내부 화면(새 탭·즐겨찾기·방문 기록·설정)이 보낸 메시지 처리 — PC 깃털과 같은 메시지 이름 */
object PageHost {
    fun onMessage(a: MainActivity, t: Tab, raw: String) {
        val m = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }
        val s = { k: String -> m.optString(k, "") }
        when (s("t")) {
            // ── 새 탭 ──
            "ntp.get" -> a.send(t, ntpJson(a))
            "open.text" -> Omnibox.resolve(s("text"), a.prefs.engine)?.let { a.go(t, it, typed = true) }
            "ntp.open", "open" -> {
                val url = s("url")
                if (!Ntp.validUrl(url)) return
                if (m.optBoolean("newTab")) a.openTab(url, background = m.optBoolean("background"), parent = t)
                else a.go(t, url, typed = true)
            }
            "ntp.add" -> {
                val url = Ntp.normalizeInput(s("url"))
                if (url == null) return a.send(t, JSONObject().put("t", "ntp.error").put("text", "주소 형식이 맞지 않음 (예: naver.com)"))
                if (a.ntp.add(s("title"), url) == null) return a.send(t, JSONObject().put("t", "ntp.error").put("text", "바로 가기는 ${Ntp.MAX_TILES}개까지"))
                ntpChanged(a)
            }
            "ntp.edit" -> {
                val url = Ntp.normalizeInput(s("url"))
                if (url == null || !a.ntp.edit(s("id"), s("title"), url)) return a.send(t, JSONObject().put("t", "ntp.error").put("text", "주소 형식이 맞지 않음"))
                ntpChanged(a)
            }
            "ntp.remove" -> {
                a.ntpUndo = a.ntp.remove(s("id"))
                ntpChanged(a)
            }
            "ntp.undo" -> {
                a.ntpUndo?.let { (tile, at) -> a.ntp.restore(tile, at) }
                a.ntpUndo = null
                ntpChanged(a)
            }
            "ntp.move" -> if (a.ntp.moveTo(s("id"), m.optInt("index"))) ntpChanged(a, broadcastToSender = false, sender = t)
            "ntp.fill" -> a.io.execute {
                val cands = try {
                    a.history.top(300).map { Triple(it.url, it.title, it.visits + it.typed * 3) }
                } catch (_: Exception) {
                    emptyList()
                }
                a.ui.post {
                    val n = a.ntp.fillFrom(cands, 12)
                    if (n > 0) ntpChanged(a)
                    a.send(t, JSONObject().put("t", "ntp.toast").put("text", if (n > 0) "자주 가는 사이트 ${n}개를 추가함" else "더 추가할 자주 가는 사이트가 없음"))
                }
            }
            "ntp.bg" -> when (s("kind")) {
                "gradient", "none" -> {
                    a.ntp.bg = s("kind")
                    ntpChanged(a)
                }
                "pick" -> try {
                    @Suppress("DEPRECATION")
                    a.startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), MainActivity.REQ_BG)
                } catch (_: Exception) {
                    a.toast("그림을 고를 앱이 없음")
                }
            }
            "mail.open", "mail.choose" -> a.openMail()

            // ── 방문 기록 ──
            "hist.query" -> {
                val q = s("q").take(200)
                val limit = m.optInt("limit", 300).coerceIn(1, 5000)
                a.io.execute {
                    val rows = try { a.history.query(q, limit + 1) } catch (_: Exception) { emptyList() }
                    val items = JSONArray()
                    rows.take(limit).forEach { e ->
                        items.put(JSONObject().put("url", e.url).put("title", e.title).put("time", e.time).put("visits", e.visits))
                    }
                    val o = JSONObject().put("t", "hist.list").put("items", items).put("more", rows.size > limit).put("q", q)
                    a.ui.post { a.send(t, o) }
                }
            }
            "hist.remove" -> {
                val url = s("url")
                a.io.execute { try { a.history.remove(url) } catch (_: Exception) {} }
            }
            "hist.clear" -> {
                a.io.execute { try { a.history.clear() } catch (_: Exception) {} }
                a.send(t, JSONObject().put("t", "toast").put("text", "방문 기록을 모두 지움"))
            }

            // ── 즐겨찾기 ──
            "bm.list" -> a.send(t, bmJson(a))
            "bm.add" -> {
                val url = Ntp.normalizeInput(s("url"))
                if (url == null) return a.send(t, JSONObject().put("t", "toast").put("text", "주소 형식이 맞지 않음"))
                a.bookmarks.add(s("title"), url, s("folder"))
                bmChanged(a)
            }
            "bm.update" -> {
                val url = Ntp.normalizeInput(s("url"))
                if (url == null || !a.bookmarks.update(s("id"), s("title"), url, s("folder"))) return a.send(t, JSONObject().put("t", "toast").put("text", "주소 형식이 맞지 않음"))
                bmChanged(a)
            }
            "bm.remove" -> {
                a.bookmarks.remove(s("id"))
                bmChanged(a)
            }
            "bm.move" -> {
                a.bookmarks.move(s("id"), m.optInt("delta"))
                bmChanged(a)
            }

            // ── 설정 ──
            "settings.get" -> a.send(t, settingsJson(a))
            "settings.set" -> {
                val err = setSetting(a, s("key"), s("value"))
                if (err != null) a.send(t, JSONObject().put("t", "toast").put("text", err))
                a.sendToPages("settings", settingsJson(a))
            }
            "browser.default" -> a.requestDefaultBrowser()
            "data.clear" -> {
                val what = m.optJSONArray("what")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList()
                a.clearData(what)
                a.send(t, JSONObject().put("t", "toast").put("text", "지움"))
            }
        }
    }

    // ── 새 탭 ──
    fun ntpJson(a: MainActivity): JSONObject {
        val iconDir = File(a.filesDir, "icons")
        val tiles = JSONArray()
        for (tile in a.ntp.tiles) {
            val host = Urls.hostOf(tile.url)?.removePrefix("www.") ?: ""
            val icon = if (InternalPages.safeHost(host) && File(iconDir, "$host.png").isFile) "/ntp/icon/$host.png?v=${File(iconDir, "$host.png").lastModified() / 1000}" else ""
            tiles.put(
                JSONObject().put("id", tile.id).put("title", tile.title).put("url", tile.url).put("host", host).put("icon", icon)
                    .put("letter", Ntp.letter(tile.title, tile.url)).put("color", Ntp.letterColor(host)),
            )
        }
        val bgFile = File(a.filesDir, "ntp-bg")
        val bg = if (a.ntp.bg == "image" && bgFile.isFile) JSONObject().put("kind", "image").put("url", "/ntp/bg?v=${bgFile.lastModified() / 1000}")
        else JSONObject().put("kind", if (a.ntp.bg == "none") "none" else "gradient")
        return JSONObject().put("t", "ntp").put("tiles", tiles).put("bg", bg).put("max", Ntp.MAX_TILES).put("engine", a.prefs.engine.label)
            .put("mailAccounts", JSONArray()).put("mailDefault", "").put("canImport", false)
    }

    fun broadcastNtp(a: MainActivity) = a.sendToPages("newtab", ntpJson(a))

    private fun ntpChanged(a: MainActivity, broadcastToSender: Boolean = true, sender: Tab? = null) {
        a.saveNtp()
        val o = ntpJson(a)
        a.tabs.filter { it.port != null && Urls.internalPage(it.url) == "newtab" && (broadcastToSender || it !== sender) }.forEach { a.send(it, o) }
    }

    fun setBackground(a: MainActivity, uri: Uri) {
        a.io.execute {
            try {
                val dst = File(a.filesDir, "ntp-bg")
                val tmp = File(a.filesDir, "ntp-bg.tmp")
                var size = 0L
                a.contentResolver.openInputStream(uri)?.use { inp ->
                    tmp.outputStream().use { out ->
                        val b = ByteArray(65536)
                        while (true) {
                            val n = inp.read(b)
                            if (n < 0) break
                            size += n
                            if (size > 15L * 1024 * 1024) throw IllegalStateException("too big")
                            out.write(b, 0, n)
                        }
                    }
                }
                tmp.renameTo(dst)
                a.ui.post {
                    a.ntp.bg = "image"
                    ntpChanged(a)
                }
            } catch (_: Exception) {
                a.ui.post { a.toast("그림을 넣지 못함 (15MB까지)") }
            }
        }
    }

    // ── 즐겨찾기 ──
    fun bmJson(a: MainActivity): JSONObject {
        val items = JSONArray()
        a.bookmarks.items.forEach { items.put(JSONObject().put("id", it.id).put("title", it.title).put("url", it.url).put("folder", it.folder)) }
        return JSONObject().put("t", "bm.list").put("items", items).put("folders", JSONArray(a.bookmarks.folders()))
            .put("barVisible", true).put("importable", JSONObject()).put("rootLabel", "즐겨찾기")
            .put("emptyHint", "아직 즐겨찾기가 없음 — 메뉴 ⋮ › ☆ 즐겨찾기에 추가")
    }

    private fun bmChanged(a: MainActivity) {
        a.saveBookmarks()
        a.sendToPages("bookmarks", bmJson(a))
    }

    // ── 설정 ──
    fun settingsJson(a: MainActivity): JSONObject {
        val p = a.prefs
        val s = JSONObject().put("engine", p.engine.id).put("startup", p.startup).put("shield", p.shield).put("sleep_min", p.sleepMin)
            .put("text_zoom", p.textZoom).put("web_dark", p.webDark).put("gmail_app", p.gmailApp).put("mail_url", p.mailUrl)
        val version = try {
            a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }
        val engine = WebView.getCurrentWebViewPackage()?.versionName ?: ""
        val running = a.tabs.sumOf { it.blocked.get() }
        return JSONObject().put("t", "settings").put("s", s).put("version", version).put("engine", engine)
            .put("isDefault", a.isDefaultBrowser()).put("gmailInstalled", External.gmailInstalled(a))
            .put("blockedTotal", p.blockedTotal + running).put("shieldOff", JSONArray(p.shieldOff.sorted()))
    }

    /** 설정 바꾸기 — 잘못된 값이면 안내 글을 돌려줌 */
    private fun setSetting(a: MainActivity, key: String, value: String): String? {
        val p = a.prefs
        when (key) {
            "engine" -> {
                p.engine = Engine.of(value)
                broadcastNtp(a)
            }
            "startup" -> if (value == "restore" || value == "newtab") p.startup = value
            "shield" -> {
                p.shield = value == "true"
                a.tabs.forEach { it.shieldOn = p.shield && it.pageHost != null }
            }
            "sleep_min" -> value.toIntOrNull()?.takeIf { it in setOf(0, 5, 10, 30) }?.let { p.sleepMin = it }
            "text_zoom" -> value.toIntOrNull()?.takeIf { it in setOf(85, 100, 115, 130) }?.let { z ->
                p.textZoom = z
                a.tabs.forEach { it.view?.settings?.textZoom = z }
            }
            "web_dark" -> {
                p.webDark = value == "true"
                a.tabs.forEach { t -> t.view?.let { a.applyDark(it) } }
            }
            "gmail_app" -> p.gmailApp = value == "true"
            "mail_url" -> {
                val u = Ntp.normalizeInput(value) ?: return "주소 형식이 맞지 않음"
                if (!u.startsWith("https://")) return "https:// 주소만 쓸 수 있음"
                p.mailUrl = u
                return "저장함"
            }
            "shield_off" -> p.shieldOff = emptySet()
        }
        return null
    }
}
