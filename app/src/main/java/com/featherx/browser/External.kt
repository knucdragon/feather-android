package com.featherx.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Browser

/** 다른 앱으로 넘기기 — 앱 실행 주소(intent:·카카오톡·결제 앱), Gmail 앱, 맞춤 탭(크롬 화면) */
object External {
    private const val GMAIL = "com.google.android.gm"
    private const val CALENDAR = "com.google.android.calendar"
    private const val CT_SERVICE = "android.support.customtabs.action.CustomTabsService"

    /**
     * http·https 말고 다른 주소를 눌렀을 때 — 앱 열기 (결제·본인 인증·카카오톡 등 한국 사이트에 꼭 필요)
     * @return true면 처리함 (웹뷰에서 불러오지 않음), fallback은 앱이 없을 때 대신 열 주소를 돌려줌
     */
    fun openScheme(a: Activity, url: String, fromUser: Boolean, ask: Boolean = false, fallback: (String) -> Unit): Boolean {
        val prefs = (a as? MainActivity)?.prefs
        // 사용자가 누르지 않았는데 다른 앱을 열려고 하면 먼저 물어봄 (설정)
        if (ask && prefs?.askApp == true && !url.startsWith("market:", true) && isApp(url)) {
            if (a.isFinishing || a.isDestroyed) return true
            try {
                android.app.AlertDialog.Builder(a).setMessage("이 페이지가 다른 앱을 열려고 함 — 열까요?")
                    .setPositiveButton("열기") { _, _ -> openScheme(a, url, true, false, fallback) }
                    .setNegativeButton("취소", null).show()
            } catch (_: Exception) {
            }
            return true
        }
        val lower = url.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("about:") ||
            lower.startsWith("data:") || lower.startsWith("blob:") || lower.startsWith("javascript:")
        ) return false
        if (lower.startsWith("file:") || lower.startsWith("content:")) return true // 기기 파일은 열지 않음
        if (lower.startsWith("intent:")) {
            val intent = try {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            } catch (_: Exception) {
                return true
            }
            // 웹 페이지가 앱 내부 화면을 직접 부르지 못하게 (크롬과 같은 처리)
            intent.addCategory(Intent.CATEGORY_BROWSABLE)
            intent.component = null
            intent.selector = null
            intent.putExtra(Browser.EXTRA_APPLICATION_ID, a.packageName)
            if (intent.`package` == a.packageName) return true
            val fb = intent.getStringExtra("browser_fallback_url")
            return try {
                a.startActivity(intent)
                true
            } catch (_: ActivityNotFoundException) {
                when {
                    fb != null && (fb.startsWith("https://") || fb.startsWith("http://")) -> fallback(fb)
                    intent.`package` != null && fromUser -> market(a, intent.`package`!!)
                }
                true
            } catch (_: Exception) {
                true // 보안 예외·잘못된 앱 실행 주소 등 — 앱이 꺼지지 않게
            }
        }
        if (lower.startsWith("market:")) {
            // 앱 스토어로 몰래 넘기기 막기 — 사용자가 누른 것만
            if (fromUser || prefs?.blockAppRedirect == false) tryStart(a, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            return true
        }
        // tel:, mailto:, sms:, kakaotalk:, ispmobile: 등 — 사용자가 누른 것만
        if (fromUser) {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
            i.component = null
            i.selector = null
            tryStart(a, i)
        }
        return true
    }

    /** 앱으로 넘기는 주소인지 (전화·메일 등 기본 기능은 빼고) */
    private fun isApp(url: String): Boolean {
        val l = url.lowercase()
        return !(l.startsWith("http") || l.startsWith("about:") || l.startsWith("data:") || l.startsWith("blob:") || l.startsWith("javascript:") ||
            l.startsWith("file:") || l.startsWith("content:") || l.startsWith("tel:") || l.startsWith("mailto:") || l.startsWith("sms:"))
    }

    private fun market(a: Activity, pkg: String) {
        tryStart(a, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
    }

    private fun tryStart(a: Activity, i: Intent): Boolean = try {
        a.startActivity(i)
        true
    } catch (_: Exception) {
        false
    }

    fun gmailInstalled(a: Activity) = installed(a, GMAIL)

    /** Gmail 앱 열기 (계정 전환은 Gmail 앱이 함) */
    fun openGmail(a: Activity): Boolean {
        val i = a.packageManager.getLaunchIntentForPackage(GMAIL) ?: return false
        return tryStart(a, i)
    }

    fun openCalendar(a: Activity): Boolean {
        val i = a.packageManager.getLaunchIntentForPackage(CALENDAR) ?: return false
        return tryStart(a, i)
    }

    private fun installed(a: Activity, pkg: String) = try {
        a.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * 맞춤 탭 — 크롬(없으면 다른 정식 브라우저) 화면을 깃털 위에 띄움
     * 구글 로그인처럼 앱 안 웹 화면(WebView)에서는 막히는 곳에 씀. 깃털 자신은 고르지 않음
     */
    fun openCustomTab(a: Activity, url: String, toolbarColor: Int): Boolean {
        val pkg = customTabsPackage(a) ?: return openOtherBrowser(a, url)
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        i.setPackage(pkg)
        val extras = Bundle()
        extras.putBinder("android.support.customtabs.extra.SESSION", null)
        i.putExtras(extras)
        i.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", toolbarColor)
        i.putExtra("android.support.customtabs.extra.SHARE_STATE", 1)
        return tryStart(a, i) || openOtherBrowser(a, url)
    }

    private fun customTabsPackage(a: Activity): String? {
        val pm = a.packageManager
        val svc = pm.queryIntentServices(Intent(CT_SERVICE), 0).map { it.serviceInfo.packageName }.filter { it != a.packageName }
        val prefer = listOf("com.android.chrome", "com.sec.android.app.sbrowser", "com.microsoft.emmx", "com.chrome.beta")
        return prefer.firstOrNull { it in svc } ?: svc.firstOrNull()
    }

    /** 맞춤 탭을 못 쓰면 깃털이 아닌 다른 브라우저로 */
    private fun openOtherBrowser(a: Activity, url: String): Boolean {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        val other = a.packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)
            .firstOrNull { it.activityInfo.packageName != a.packageName } ?: return false
        view.component = ComponentName(other.activityInfo.packageName, other.activityInfo.name)
        return tryStart(a, view)
    }
}
