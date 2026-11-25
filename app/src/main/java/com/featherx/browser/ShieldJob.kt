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
 * 광고 차단 목록 자동 갱신 — 일주일에 한 번, 와이파이·충전 중일 때 따로 떨어진 프로세스(:shield)에서
 * 목록을 받아 기기에서 표를 새로 만듦 (브라우저 메모리를 쓰지 않고, 끝나면 프로세스가 사라짐)
 */
class ShieldJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            val ok = try {
                update(applicationContext)
            } catch (_: Throwable) {
                false
            }
            jobFinished(params, !ok && params.jobId == PERIODIC)
        }.apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        const val PERIODIC = 41
        const val NOW = 42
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
            var adsOk = false
            for (g in want) {
                val ids = ShieldBuild.GROUPS[g] ?: continue
                val ok = ShieldBuild.buildGroup(tmp, g, ids, if (g == "ads") sl else null) { id, sink -> fetch(id, sink) }
                if (g == "ads") adsOk = ok
            }
            if (adsOk && sl != null) File(tmp, "sl.js").writeText(sl.code())
            tmp.listFiles()?.forEach { f -> f.renameTo(File(dir, f.name)) }
            tmp.deleteRecursively()
            if (adsOk) stampFile(ctx).writeText(System.currentTimeMillis().toString())
            return adsOk
        }

        /** 목록 하나 받기 — 줄마다 sink로. 같은 폴더의 !#include 파일도 이어서 (깊이 2까지) */
        private fun fetch(id: String, sink: (String) -> Unit): Boolean {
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
