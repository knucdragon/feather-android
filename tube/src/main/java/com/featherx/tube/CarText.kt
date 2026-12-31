package com.featherx.tube

/**
 * 오토 재생 화면 글자 바꿔치기 (깃털뮤직) — 큰 글씨·작은 글씨만 앱이 채울 수 있음
 * 재생 항목은 그대로 두고 오토·알림이 읽는 정보만 바꿈 ([Mq.sessionPlayer]) → 소리에 영향 없음, 폰 화면·기록에도 안 섞임
 * 글자는 깃털뮤직 CarNow가 채움 (메인 스레드에서만)
 */
object CarText {
    /** 이 곡에만 (곡이 막 바뀐 순간 앞 곡 글자가 남지 않게) */
    var forId: String? = null
        private set
    var title: String? = null
        private set
    var sub: String? = null
        private set
    var onChange: (() -> Unit)? = null

    fun set(id: String?, t: String?, s: String?) {
        if (id == forId && t == title && s == sub) return
        forId = id
        title = t
        sub = s
        onChange?.invoke()
    }

    fun on(id: String?): Boolean = id != null && id == forId && (title != null || sub != null)
}
