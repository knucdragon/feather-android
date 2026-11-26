package com.featherx.browser

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 광고 차단 목록 자동 갱신 — 따로 떨어진 프로세스(:shield)에서 목록을 받아 기기에서 표를 새로 만듦
 * (브라우저 메모리를 쓰지 않고, 끝나면 프로세스가 사라짐)
 * - 매주(와이파이·충전 중): 모든 묶음 + 내 차단 목록
 * - 매일(와이파이): 위험 사이트 표 + uBO 긴급 수정(quick-fixes) 스크립트릿 — 빨리 바뀌는 것만
 */
class ShieldJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            val ok = try {
                if (params.jobId == DAILY) daily(applicationContext) else update(applicationContext)
            } catch (_: Throwable) {
                false
            }
            jobFinished(params, !ok && (params.jobId == PERIODIC || params.jobId == DAILY))
        }.apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        const val PERIODIC = 41
        const val NOW = 42
        const val DAILY = 43
        const val DIR = "shield"

        /** 매주 갱신 예약 (켜져 있을 때) — 이미 있으면 그대로 */
        fun schedule(ctx: Context, on: Boolean) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (!on) { js.cancel(PERIODIC); return }
            if (js.getPendingJob(PERIODIC) != null) return
            val info = JobInfo.Builder(PERIODIC, ComponentName(ctx, ShieldJob::class.java))
                .setPeriodic(7L * 24 * 3600 * 1000)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresCharging(true)
                .setPersisted(false)
                .build()
            js.schedule(info)
        }

        /** 매일 갱신 예약 (위험 사이트·긴급 수정) — 와이파이일 때 */
        fun scheduleDaily(ctx: Context, on: Boolean) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (!on) { js.cancel(DAILY); return }
            if (js.getPendingJob(DAILY) != null) return
            js.schedule(
                JobInfo.Builder(DAILY, ComponentName(ctx, ShieldJob::class.java))
                    .setPeriodic(24L * 3600 * 1000)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setPersisted(false)
                    .build(),
            )
        }

        /** 내 차단 목록을 비우면 그 표를 지움 */
        fun dropCustom(ctx: Context) {
            val dir = File(ctx.filesDir, DIR)
            listOf("custom.net.fbs", "custom.cosm.fbs", "custom.path.fbs", "custom.proc.fbs", "custom.links.txt").forEach { File(dir, it).delete() }
            File(dir, "daily").writeText(System.currentTimeMillis().toString())
        }

        /** 마지막으로 바뀐 때 (매주 도장·매일 도장 중 늦은 것) — 앱이 다시 읽을지 판단 */
        fun changedAt(ctx: Context): Long {
            val dir = File(ctx.filesDir, DIR)
            fun read(n: String) = try { File(dir, n).readText().trim().toLong() } catch (_: Exception) { 0L }
            return maxOf(read("stamp"), read("daily"))
        }

        /** 지금 갱신 (설정 화면·강력 차단 켤 때) — 인터넷만 되면 */
        fun runNow(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            js.schedule(
                JobInfo.Builder(NOW, ComponentName(ctx, ShieldJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setOverrideDeadline(60_000)
                    .build(),
            )
        }

        fun stampFile(ctx: Context) = File(File(ctx.filesDir, DIR), "stamp")

        /** 받아서 만들기 — 광고 묶음을 못 만들면 false (이전 표를 계속 씀) */
        fun update(ctx: Context): Boolean {
            val p = ctx.getSharedPreferences("feather", Context.MODE_PRIVATE)
            val dir = File(ctx.filesDir, DIR).apply { mkdirs() }
            val tmp = File(ctx.filesDir, "$DIR.tmp")
            tmp.deleteRecursively()
            tmp.mkdirs()
            val sl = try {
                ShieldBuild.Scriptlets(JSONObject(ctx.assets.open("shield/scriptlets.json").use { String(it.readBytes(), Charsets.UTF_8) }))
            } catch (_: Exception) {
                null
            }
            val want = ArrayList<String>()
            want += "ads"
            if (p.getBoolean("annoy", true)) want += "annoy"
            if (p.getBoolean("social", false)) want += "social"
            if (p.getBoolean("strict", false)) want += "strict"
            if (p.getBoolean("bad_sites", true)) want += "bad"
            val custom = customUrls(p.getString("custom_lists", "") ?: "")
            if (custom.isNotEmpty()) want += "custom"
            var adsOk = false
            val jsDir = File(tmp, "js").apply { mkdirs() }
            for (g in want) {
                val ids = if (g == "custom") custom else ShieldBuild.GROUPS[g] ?: continue
                val cache = if (g == "ads") HashMap<String, StringBuilder>() else null
                val ok = ShieldBuild.buildGroup(tmp, g, ids, if (g == "ads") sl else null) { id, sink ->
                    fetch(id) { line ->
                        if (cache != null && line.contains("+js(")) cache.getOrPut(id) { StringBuilder() }.append(line).append('\n')
                        sink(line)
                    }
                }
                if (g == "ads") {
                    adsOk = ok
                    // 매일 긴급 수정을 받을 때 스크립트릿만 다시 만들려고 목록별 +js 줄을 남겨 둠
                    if (ok) cache?.forEach { (id, sb) -> File(jsDir, "$id.txt").writeText(sb.toString()) }
                }
            }
            if (adsOk && sl != null) File(tmp, "sl.js").writeText(sl.code())
            if (!adsOk) jsDir.deleteRecursively()
            if (custom.isEmpty()) listOf("custom.net.fbs", "custom.cosm.fbs", "custom.path.fbs", "custom.proc.fbs", "custom.links.txt").forEach { File(dir, it).delete() }
            tmp.listFiles()?.forEach { f ->
                val dst = File(dir, f.name)
                if (f.isDirectory) dst.deleteRecursively()
                f.renameTo(dst)
            }
            tmp.deleteRecursively()
            if (adsOk) stampFile(ctx).writeText(System.currentTimeMillis().toString())
            return adsOk
        }

        /** 내 차단 목록 주소 (https만, 10개까지) */
        fun customUrls(raw: String): List<String> =
            raw.lines().map { it.trim() }.filter { it.startsWith("https://") && it.length < 400 }.distinct().take(10)

        /** 매일: 위험 사이트 표 + 긴급 수정 스크립트릿 */
        fun daily(ctx: Context): Boolean {
            val p = ctx.getSharedPreferences("feather", Context.MODE_PRIVATE)
            val dir = File(ctx.filesDir, DIR).apply { mkdirs() }
            var changed = false
            if (p.getBoolean("bad_sites", true)) {
                val tmp = File(ctx.filesDir, "$DIR.dtmp")
                tmp.deleteRecursively()
                tmp.mkdirs()
                if (ShieldBuild.buildGroup(tmp, "bad", ShieldBuild.GROUPS["bad"]!!, null) { id, sink -> fetch(id, sink) }) {
                    changed = File(tmp, "bad.net.fbs").renameTo(File(dir, "bad.net.fbs")) || changed
                }
                tmp.deleteRecursively()
            }
            // 기기에서 만든 표가 있을 때만 (APK 표를 쓰는 중이면 기기 스크립트릿은 쓰이지 않음)
            val jsDir = File(dir, "js")
            if (jsDir.isDirectory && File(dir, "sl.js").isFile) {
                val sl = try {
                    ShieldBuild.Scriptlets(JSONObject(ctx.assets.open("shield/scriptlets.json").use { String(it.readBytes(), Charsets.UTF_8) }))
                } catch (_: Exception) {
                    null
                }
                val qf = StringBuilder()
                if (sl != null && fetch("ubo-quick-fixes") { if (it.contains("+js(")) qf.append(it).append('\n') }) {
                    File(jsDir, "ubo-quick-fixes.txt").writeText(qf.toString())
                    val g = ShieldBuild.Group()
                    for (id in ShieldBuild.GROUPS["ads"]!!) {
                        val f = File(jsDir, "$id.txt")
                        if (f.isFile) f.forEachLine { g.feed(id, it, sl) }
                    }
                    val code = sl.code()
                    if (code.isNotEmpty()) {
                        val t = File(dir, "sl.js.tmp")
                        t.writeText(code)
                        changed = t.renameTo(File(dir, "sl.js")) || changed
                    }
                }
            }
            if (changed) File(dir, "daily").writeText(System.currentTimeMillis().toString())
            return changed
        }

        /** 목록 하나 받기 — 줄마다 sink로. 같은 폴더의 !#include 파일도 이어서 (깊이 2까지) */
        private fun fetch(id: String, sink: (String) -> Unit): Boolean {
            if (id.startsWith("https://")) return stream(id, sink, 0) // 내 차단 목록
            val def = ShieldBuild.LISTS[id] ?: return false
            for (u in def.urls) {
                if (stream(u, sink, 0)) return true
            }
            return false
        }

        private fun stream(url: String, sink: (String) -> Unit, depth: Int): Boolean {
            val c = try {
                URL(url).openConnection() as HttpURLConnection
            } catch (_: Exception) {
                return false
            }
            return try {
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", "FeatherBrowser-Android")
                if (c.responseCode != 200) return false
                c.inputStream.bufferedReader(Charsets.UTF_8).useLines { seq ->
                    for (line in seq) {
                        if (line.startsWith("!#include ")) {
                            val name = line.substring(10).trim()
                            if (depth < 2 && safeInclude(name)) stream(url.substringBeforeLast('/') + "/" + name, sink, depth + 1)
                        } else sink(line)
                    }
                }
                true
            } catch (_: Exception) {
                false
            } finally {
                c.disconnect()
            }
        }

        fun safeInclude(name: String) = name.isNotEmpty() && !name.contains("://") && !name.startsWith("/") && !name.contains("..") && !name.contains('\\')
    }
}
