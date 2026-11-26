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
            "ntp.get" -> a.send(t, ntpJson(a, t))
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
            "ntp.hover" -> s("url").takeIf { Urls.isHttp(it) }?.let { Suggest.preconnect(a, it); Suggest.prefetch(a, it) }

            // ── 읽기 모드 ──
            "reader.get" -> a.send(t, Reader.json(t))
            "reader.speak" -> t.reader?.let { a.speaker.speak(it.optString("text"), it.optString("lang")) }
            "reader.stop" -> a.speaker.stop()
            "reader.zoom" -> m.optInt("value").takeIf { it in 80..200 }?.let { a.prefs.p.edit().putInt("reader_zoom", it).apply() }

            // ── 읽기 목록 ──
            "rl.list" -> a.send(t, readingJson(a))
            "rl.offline" -> Offline.open(a, t, s("id"))
            "rl.remove" -> {
                Offline.remove(a, s("id"))
                a.reading.remove(s("id"))
                a.saveReading()
                a.sendToPages("reading", readingJson(a))
            }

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
            "autofill.open" -> Autofill.open(a)
            "settings.set" -> {
                val err = setSetting(a, s("key"), s("value"))
                if (err != null) a.send(t, JSONObject().put("t", "toast").put("text", err))
                a.sendToPages("settings", settingsJson(a))
            }
            "browser.default" -> a.requestDefaultBrowser()
            "update.check" -> Updater.checkNow(a)
            "shield.update" -> {
                ShieldJob.runNow(a)
                a.send(t, JSONObject().put("t", "toast").put("text", "목록을 받아 새로 만드는 중 (1~2분)"))
                watchUpdate(a, a.shield?.stamp ?: 0L, 0)
            }
            "shield.custom" -> {
                val bad = ArrayList<String>()
                val ok = s("value").lines().map { it.trim() }.filter { it.isNotEmpty() }.filter { u ->
                    (u.startsWith("https://") && Urls.hostOf(u) != null && u.length < 400).also { if (!it) bad.add(u) }
                }.distinct().take(10)
                a.prefs.customLists = ok.joinToString("\n")
                if (ok.isNotEmpty()) { ShieldJob.runNow(a); watchUpdate(a, a.shield?.stamp ?: 0L, 0) } else ShieldJob.dropCustom(a)
                a.send(t, JSONObject().put("t", "toast").put("text", if (bad.isNotEmpty()) "https 주소가 아닌 줄은 뺌" else if (ok.isEmpty()) "내 차단 목록을 비움" else "목록을 받아 새로 만드는 중"))
                a.sendToPages("settings", settingsJson(a))
            }
            // ── 위험 사이트 경고 화면 ──
            "warn.leave" -> a.leaveWarn(t)
            "warn.go" -> {
                val url = s("url")
                val host = Urls.hostOf(url)
                if (host != null && Urls.isHttp(url)) {
                    t.badOk.add(host)
                    a.go(t, url)
                }
            }
            "bm.export" -> BookmarkIo.pickExport(a)
            "bm.import" -> BookmarkIo.pickImport(a)
            "engine.add" -> {
                val name = s("name").trim()
                val kw = s("kw").trim().lowercase()
                val url = s("url").trim()
                if (!CustomEngine.valid(name, kw, url)) return a.send(t, JSONObject().put("t", "toast").put("text", "이름·주소를 확인해 주세요 (https 주소에 검색어 자리 %s, 키워드는 영문·숫자 8자까지)"))
                val list = Engines.custom(a.prefs).filter { it.name != name } + CustomEngine(name, kw, url)
                a.prefs.customEngines = Engines.toJson(list.take(12))
                a.sendToPages("settings", settingsJson(a))
            }
            "engine.remove" -> {
                a.prefs.customEngines = Engines.toJson(Engines.custom(a.prefs).filter { it.name != s("name") })
                a.sendToPages("settings", settingsJson(a))
            }
            "site.clear" -> {
                val p = a.prefs
                when (s("list")) {
                    "js_off" -> p.jsOff = emptySet()
                    "desktop_sites" -> p.desktopSites = emptySet()
                    "forget" -> p.forget = emptySet()
                    "http_ok" -> p.httpOk = emptySet()
                    "site_zoom" -> p.siteZoom = emptySet()
                    "hidden" -> { a.hidden.clear(); a.saveHidden() }
                    "cookie_ok" -> p.cookieOk = emptySet()
                }
                a.sendToPages("settings", settingsJson(a))
            }
            "data.clear" -> {
                val what = m.optJSONArray("what")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList()
                a.clearData(what)
                a.send(t, JSONObject().put("t", "toast").put("text", "지움"))
            }
        }
    }

    // ── 새 탭 ──
    fun ntpJson(a: MainActivity, tab: Tab? = null): JSONObject {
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
        val blocked = a.prefs.blockedTotal + a.tabs.sumOf { it.blocked.get() }
        // 막은 요청 하나에 평균 약 25KB·50ms를 아낀 것으로 어림 (광고·추적 스크립트·그림)
        val stats = JSONObject().put("blocked", blocked).put("ms", blocked * 50).put("bytes", blocked * 25_000)
            .put("consent", a.prefs.consentTotal).put("lcp", if (a.prefs.lcpN >= 5) a.prefs.lcpSum / a.prefs.lcpN else 0)
        return JSONObject().put("t", "ntp").put("tiles", tiles).put("bg", bg).put("max", Ntp.MAX_TILES).put("engine", a.prefs.engine.label)
            .put("mailAccounts", JSONArray()).put("mailDefault", "").put("canImport", false).put("stats", stats)
            .put("secret", tab?.secret == true)
    }

    /** 목록 갱신이 끝나면 알려 줌 (5초마다, 3분까지) */
    private fun watchUpdate(a: MainActivity, before: Long, n: Int) {
        if (n > 36) return a.sendToPages("settings", JSONObject().put("t", "toast").put("text", "아직 끝나지 않음 — 인터넷 연결을 확인해 주세요"))
        a.ui.postDelayed({
            a.checkShieldUpdate()
            a.ui.postDelayed({
                val st = a.shield?.stamp ?: 0L
                if (st > before) {
                    a.sendToPages("settings", settingsJson(a))
                    a.sendToPages("settings", JSONObject().put("t", "toast").put("text", "차단 목록을 새로 만듦"))
                } else watchUpdate(a, before, n + 1)
            }, 1000)
        }, 4000)
    }

    fun readingJson(a: MainActivity): JSONObject {
        val items = JSONArray()
        a.reading.items.forEach { items.put(JSONObject().put("id", it.id).put("title", it.title).put("url", it.url).put("offline", Offline.size(a, it.id))) }
        return JSONObject().put("t", "rl.list").put("items", items)
    }

    fun broadcastNtp(a: MainActivity) = a.tabs.filter { it.port != null && Urls.internalPage(it.url) == "newtab" }.forEach { a.send(it, ntpJson(a, it)) }

    private fun ntpChanged(a: MainActivity, broadcastToSender: Boolean = true, sender: Tab? = null) {
        a.saveNtp()
        a.tabs.filter { it.port != null && Urls.internalPage(it.url) == "newtab" && (broadcastToSender || it !== sender) }.forEach { a.send(it, ntpJson(a, it)) }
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
    /** 설정 화면에 보낼 값 (켜고 끄는 것은 모두 "true"/"false") */
    fun settingsJson(a: MainActivity): JSONObject {
        val p = a.prefs
        val s = JSONObject().put("engine", p.engineId).put("startup", p.startup).put("shield", p.shield).put("sleep_min", p.sleepMin)
            .put("text_zoom", p.textZoom).put("web_dark", p.webDark).put("gmail_app", p.gmailApp).put("mail_url", p.mailUrl)
        for ((k, v) in BOOLS) s.put(k, v.get(p))
        s.put("bar_pos", p.barPos).put("bar_button", p.barButton).put("auto_close_days", p.autoCloseDays).put("clear_what", JSONArray(p.clearWhat.toList()))
            .put("fire_after", p.fireAfter).put("custom_lists", p.customLists).put("saver", p.saver)
        val version = try {
            a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }
        val engine = WebView.getCurrentWebViewPackage()?.versionName ?: ""
        val running = a.tabs.sumOf { it.blocked.get() }
        val sh = a.shield
        val engines = JSONArray()
        Engines.custom(p).forEach { engines.put(JSONObject().put("name", it.name).put("kw", it.keyword).put("url", it.template)) }
        val lists = JSONObject().put("js_off", JSONArray(p.jsOff.sorted())).put("desktop_sites", JSONArray(p.desktopSites.sorted()))
            .put("forget", JSONArray(p.forget.sorted())).put("http_ok", JSONArray(p.httpOk.sorted())).put("site_zoom", JSONArray(p.siteZoom.sorted()))
            .put("hidden", JSONArray(a.hidden.filter { it.value.isNotEmpty() }.map { "${it.key} (${it.value.size})" }.sorted()))
            .put("cookie_ok", JSONArray(p.cookieOk.sorted()))
        val buttons = JSONArray()
        Bar.BUTTONS.forEach { (k, v) -> buttons.put(JSONObject().put("id", k).put("label", v.second)) }
        return JSONObject().put("t", "settings").put("s", s).put("version", version).put("engine", engine)
            .put("isDefault", a.isDefaultBrowser()).put("gmailInstalled", External.gmailInstalled(a)).put("autofill", Autofill.json(a))
            .put("blockedTotal", p.blockedTotal + running).put("shieldOff", JSONArray(p.shieldOff.sorted())).put("consentTotal", p.consentTotal)
            .put("shieldStamp", sh?.stamp ?: 0L).put("shieldDevice", sh?.fromDevice == true)
            .put("engines", engines).put("lists", lists).put("buttons", buttons)
            .put("can", JSONObject().put("secret", Wk.profiles).put("scripts", Wk.docStart).put("pip", true))
    }

    /** 켜기·끄기 설정 (키 → 값 읽기·쓰기) */
    private class B(val get: (Prefs) -> Boolean, val set: (Prefs, Boolean) -> Unit)

    private val BOOLS: Map<String, B> = linkedMapOf(
        "bar_hide" to B({ it.barHide }, { p, v -> p.barHide = v }),
        "annoy" to B({ it.annoy }, { p, v -> p.annoy = v }),
        "social" to B({ it.social }, { p, v -> p.social = v }),
        "strict" to B({ it.strict }, { p, v -> p.strict = v }),
        "yt_shorts" to B({ it.ytShorts }, { p, v -> p.ytShorts = v }),
        "yt_related" to B({ it.ytRelated }, { p, v -> p.ytRelated = v }),
        "auto_update" to B({ it.autoUpdate }, { p, v -> p.autoUpdate = v }),
        "link_clean" to B({ it.linkClean }, { p, v -> p.linkClean = v }),
        "https_up" to B({ it.httpsUp }, { p, v -> p.httpsUp = v }),
        "gpc" to B({ it.gpc }, { p, v -> p.gpc = v }),
        "safe_browsing" to B({ it.safeBrowsing }, { p, v -> p.safeBrowsing = v }),
        "block_3p_cookies" to B({ it.block3pCookies }, { p, v -> p.block3pCookies = v }),
        "bad_sites" to B({ it.badSites }, { p, v -> p.badSites = v }),
        "cookie_auto" to B({ it.cookieAuto }, { p, v -> p.cookieAuto = v }),
        "one_tap" to B({ it.oneTap }, { p, v -> p.oneTap = v }),
        "app_lock" to B({ it.appLock }, { p, v -> p.appLock = v }),
        "prefetch" to B({ it.prefetch }, { p, v -> p.prefetch = v }),
        "speculate" to B({ it.speculate }, { p, v -> p.speculate = v }),
        "block_app_redirect" to B({ it.blockAppRedirect }, { p, v -> p.blockAppRedirect = v }),
        "ask_app" to B({ it.askApp }, { p, v -> p.askApp = v }),
        "secret_lock" to B({ it.secretLock }, { p, v -> p.secretLock = v }),
        "clear_on_exit" to B({ it.clearOnExit }, { p, v -> p.clearOnExit = v }),
        "pip" to B({ it.pip }, { p, v -> p.pip = v }),
        "bg_play" to B({ it.bgPlay }, { p, v -> p.bgPlay = v }),
        "video_gestures" to B({ it.videoGestures }, { p, v -> p.videoGestures = v }),
        "suggest" to B({ it.suggest }, { p, v -> p.suggest = v }),
        "full_url" to B({ it.fullUrl }, { p, v -> p.fullUrl = v }),
        "force_zoom" to B({ it.forceZoom }, { p, v -> p.forceZoom = v }),
        "hide_status" to B({ it.hideStatus }, { p, v -> p.hideStatus = v }),
        "pull_refresh" to B({ it.pullRefresh }, { p, v -> p.pullRefresh = v }),
        "scroll_buttons" to B({ it.scrollButtons }, { p, v -> p.scrollButtons = v }),
    )

    /** 설정 바꾸기 — 잘못된 값이면 안내 글을 돌려줌 */
    private fun setSetting(a: MainActivity, key: String, value: String): String? {
        val p = a.prefs
        BOOLS[key]?.let { b ->
            val v = value == "true"
            b.set(p, v)
            afterBool(a, key, v)
            return null
        }
        when (key) {
            "engine" -> {
                p.engine = Engine.of(value)
                broadcastNtp(a)
            }
            "startup" -> if (value == "restore" || value == "newtab") p.startup = value
            "shield" -> {
                p.shield = value == "true"
                a.tabs.forEach { it.shieldOn = p.shield && it.pageHost != null; Inject.apply(a, it) }
            }
            "sleep_min" -> value.toIntOrNull()?.takeIf { it in setOf(0, 5, 10, 30) }?.let { p.sleepMin = it }
            "text_zoom" -> value.toIntOrNull()?.takeIf { it in setOf(85, 100, 115, 130) }?.let { z ->
                p.textZoom = z
                a.tabs.forEach { t -> t.view?.settings?.textZoom = p.zoomFor(Urls.hostOf(t.url)) }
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
            "shield_off" -> { p.shieldOff = emptySet(); a.tabs.forEach { Inject.apply(a, it) } }
            "bar_pos" -> if (value == "top" || value == "bottom") { p.barPos = value; a.placeBar() }
            "bar_button" -> if (value in Bar.BUTTONS) { p.barButton = value; a.bar.setButton(value); a.updateUrlBar() }
            "auto_close_days" -> value.toIntOrNull()?.takeIf { it in setOf(0, 1, 7, 30) }?.let { p.autoCloseDays = it }
            "fire_after" -> value.toIntOrNull()?.takeIf { it in setOf(0, 5, 15, 60) }?.let { p.fireAfter = it }
            "saver" -> if (value in setOf("off", "metered", "on")) { p.saver = value; a.watchNetwork(); a.applySaver() }
            "clear_what" -> p.clearWhat = value.split(',').filter { it in setOf("history", "cache", "cookies", "tabs") }.toSet()
        }
        return null
    }

    /** 켜고 끈 뒤 바로 반영할 것 */
    private fun afterBool(a: MainActivity, key: String, v: Boolean) {
        val p = a.prefs
        when (key) {
            "annoy", "social", "strict" -> {
                a.shieldOpts = p.shieldOpts()
                // 기기에 아직 없는 묶음(SNS·강력 차단)은 지금 받아 만듦
                if (v && (key != "annoy")) ShieldJob.runNow(a)
                if (key == "strict") a.tabs.forEach { Inject.apply(a, it) } // 지문 수집 흐리기
                a.tabs.forEach { it.view?.reload() }
            }
            "bar_hide" -> a.placeBar()
            "auto_update" -> ShieldJob.schedule(a, v)
            "gpc" -> { Wk.gpcHeader(v); if (a.tabs.any { it.secret }) Wk.gpcHeader(v, Wk.SECRET); a.tabs.forEach { Inject.apply(a, it) } }
            "yt_shorts", "yt_related", "prefetch", "force_zoom", "link_clean", "cookie_auto", "one_tap" -> a.tabs.forEach { Inject.apply(a, it) }
            "speculate" -> a.tabs.forEach { t -> t.view?.let { a.applySaverTo(t, it) } }
            "app_lock" -> if (v && !Secret.canLock(a)) { p.appLock = false; a.toast("화면 잠금(지문·PIN)을 먼저 설정해 주세요") }
            "bg_play" -> {
                a.tabs.forEach { Inject.apply(a, it) }
                if (v && android.os.Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), MainActivity.REQ_NOTIFY)
                }
                // 켜면 지금 열린 페이지에도 바로 (끄면 다음에 여는 페이지부터)
                if (v) a.tabs.forEach { it.view?.evaluateJavascript(Inject.BG_PLAY, null) }
                a.toast(if (v) "켰어요 — 화면을 꺼도 소리가 이어짐" else "다음에 여는 페이지부터 꺼짐")
            }
            "safe_browsing" -> a.tabs.forEach { it.view?.settings?.safeBrowsingEnabled = v }
            "block_3p_cookies" -> a.tabs.forEach { t -> a.thirdPartyCookies(t, t.url) }
            "full_url" -> a.updateUrlBar()
            "hide_status" -> if (!v) a.statusBarFollow(false)
        }
    }
}
