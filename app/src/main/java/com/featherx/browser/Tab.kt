package com.featherx.browser

import android.os.Bundle
import android.webkit.WebMessagePort
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/** 탭 하나 — 잠든 탭은 view 없이 주소·상태만 들고 있어 메모리를 거의 쓰지 않음 */
class Tab(val id: Int) {
    var view: WebView? = null
    var url = ""
    var title = ""
    /** 잠재울 때 저장한 뒤로·앞으로 기록 */
    var state: Bundle? = null
    var lastUsed = 0L
    /** 마지막으로 본 때 (벽시계, 오래된 탭 자동 닫기용) */
    var seenAt = System.currentTimeMillis()
    /** 다른 앱이 연 탭 — 뒤로 가기로 닫히면 그 앱으로 돌아감 */
    var fromApp = false
    /** 팝업으로 열린 탭의 원래 탭 */
    var parentId = 0
    /** window.open으로 이 탭을 연 탭 (로그인 팝업 — 결과를 여는 탭에 돌려줌) */
    var openerId = 0
    var desktop = false
    var progress = 100
    var loading = false
    var typedNext = false
    /** 비밀 탭 — 따로 떨어진 쿠키·저장소, 기록·세션을 남기지 않음 */
    var secret = false
    /** 고정한 탭 — 목록 맨 위, 밀어 닫기·오래된 탭 자동 닫기·'다른 탭 모두 닫기'에서 빠짐 */
    var pinned = false
    /** 데이터 절약 중에도 이미지를 보기로 한 사이트 (이 탭에서만) */
    @Volatile var imagesSite: String? = null

    /** 아래 값들은 요청 가로채기(다른 스레드)에서 읽음 */
    @Volatile var pageHost: String? = null
    @Volatile var internal = false
    @Volatile var shieldOn = true
    val blocked = AtomicInteger()

    /** 내부 화면과 주고받는 통로 */
    var port: WebMessagePort? = null
    /** 문서 시작 스크립트 (설정이 바뀌면 다시 걺) */
    val scripts = ArrayList<ScriptHandler>()

    /** 구글 로그인 시도 — 막히면 맞춤 탭에서 이어서 열 주소 */
    var googleUrl: String? = null
    var googleFrom: String? = null
    var googleKind = GoogleNav.NONE
    var googleWarned = false

    /** HTTPS로 바꿔 연 사이트 (안 되면 http로 되돌림) */
    var upgradedHost: String? = null
    var upgradedAt = 0L
    /** 뒤로·앞으로 간 직후 — 사용자가 누르지 않은 다른 사이트 이동(뒤로 가기 가로채기)을 막음 */
    var guardUntil = 0L
    var guardHost: String? = null
    /** 영상·소리 재생 중 (뒤에서 재생용) */
    @Volatile var mediaPlaying = false
    /** 재생 속도 (1이면 그대로) */
    var rate = 1f
    /** 사이트 아이콘 (홈 화면 바로 가기용, 작게) */
    var icon: android.graphics.Bitmap? = null
    /** 읽기 모드 글 */
    var reader: JSONObject? = null
    /** 깃털 전용 실행 공간 (페이지 스크립트와 떨어진 곳, 지원 안 하면 null) */
    var world: androidx.webkit.JavaScriptExecutionWorld? = null
    /** 이 페이지의 쿠키 동의창을 거절함 */
    var consentDone = false
    /** 위험 사이트 경고를 보고도 열기로 한 호스트 (이 탭에서만) */
    val badOk: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** 렌더러가 응답하지 않음 알림 창 */
    var hangDialog: android.app.AlertDialog? = null

    val live get() = view != null
}

/** 닫은 탭 (되살리기용) */
class ClosedTab(val url: String, val title: String, val state: Bundle?, val index: Int)
