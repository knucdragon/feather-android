package com.featherx.browser

import android.content.Context
import android.content.SharedPreferences

/** 설정 (안드로이드 SharedPreferences) */
class Prefs(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("feather", Context.MODE_PRIVATE)

    var engine: Engine
        get() = Engine.of(p.getString("engine", "naver"))
        set(v) = p.edit().putString("engine", v.id).apply()
    /** restore: 지난 탭 이어서 · newtab: 새 탭으로 시작 */
    var startup: String
        get() = p.getString("startup", "restore") ?: "restore"
        set(v) = p.edit().putString("startup", v).apply()
    var webDark: Boolean
        get() = p.getBoolean("web_dark", false)
        set(v) = p.edit().putBoolean("web_dark", v).apply()
    var textZoom: Int
        get() = p.getInt("text_zoom", 100)
        set(v) = p.edit().putInt("text_zoom", v).apply()
    var shield: Boolean
        get() = p.getBoolean("shield", true)
        set(v) = p.edit().putBoolean("shield", v).apply()
    /** 안 보는 탭을 잠재울 시간(분), 0이면 잠재우지 않음 */
    var sleepMin: Int
        get() = p.getInt("sleep_min", 10)
        set(v) = p.edit().putInt("sleep_min", v).apply()
    var mailUrl: String
        get() = p.getString("mail_url", DEFAULT_MAIL) ?: DEFAULT_MAIL
        set(v) = p.edit().putString("mail_url", v).apply()
    /** 회사 메일을 Gmail 앱으로 (설치돼 있을 때) */
    var gmailApp: Boolean
        get() = p.getBoolean("gmail_app", true)
        set(v) = p.edit().putBoolean("gmail_app", v).apply()
    var blockedTotal: Long
        get() = p.getLong("blocked_total", 0)
        set(v) = p.edit().putLong("blocked_total", v).apply()
    /** 차단을 끈 사이트 */
    var shieldOff: Set<String>
        get() = p.getStringSet("shield_off", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("shield_off", HashSet(v)).apply()

    companion object {
        const val DEFAULT_MAIL = "https://mail.google.com/"
    }
}
