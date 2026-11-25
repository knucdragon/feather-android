package com.featherx.browser

import android.os.Bundle
import android.webkit.WebMessagePort
import android.webkit.WebView
import java.util.concurrent.atomic.AtomicInteger

/** 탭 하나 — 잠든 탭은 view 없이 주소·상태만 들고 있어 메모리를 거의 쓰지 않음 */
class Tab(val id: Int) {
    var view: WebView? = null
    var url = ""
    var title = ""
    /** 잠재울 때 저장한 뒤로·앞으로 기록 */
    var state: Bundle? = null
    var lastUsed = 0L
    /** 다른 앱이 연 탭 — 뒤로 가기로 닫히면 그 앱으로 돌아감 */
    var fromApp = false
    /** 팝업으로 열린 탭의 원래 탭 */
    var parentId = 0
    var desktop = false
    var progress = 100
    var loading = false
    var typedNext = false

    /** 아래 값들은 요청 가로채기(다른 스레드)에서 읽음 */
    @Volatile var pageHost: String? = null
    @Volatile var internal = false
    @Volatile var shieldOn = true
    val blocked = AtomicInteger()

    /** 내부 화면과 주고받는 통로 */
    var port: WebMessagePort? = null

    /** 구글 로그인 시도 — 막히면 맞춤 탭에서 이어서 열 주소 */
    var googleUrl: String? = null
    var googleFrom: String? = null
    var googleKind = GoogleNav.NONE
    var googleWarned = false

    val live get() = view != null
}
