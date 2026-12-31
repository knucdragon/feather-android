package com.featherx.tubeprobe;

import android.app.Activity;
import android.content.ComponentName;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaControllerCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.List;

/**
 * 안드로이드 오토 흉내 (목록·키즈 모드 시험) — 오토처럼 MediaBrowserCompat으로 깃털뮤직 재생 서비스에 붙음
 * 1) 탭(뿌리) 받기 — 탭 4개까지 보여 준다고 알림
 * 2) 맨 끝 탭(키즈 모드) 열기 → 큰 타일 'mode:kids' 누름(playFromMediaId)
 * 3) 탭이 다시 오는지(구독 알림) · 동요 탭으로 바뀌었는지 · 재생 화면 버튼
 * 4) 다시 눌러 원래대로
 * 5) 라디오 탭 → 방송사 묶음 → KBS 1라디오 재생 → 다음 방송 → 말로 찾기('SBS 파워FM')
 * 6) ⭐ 즐겨찾기 칸(폰에서 넣은 TBN 대구·경북)에서 틀고 ⏭ → 즐겨찾기끼리 넘어가는지
 * 7) SBS 파워FM·KBS 1라디오·MBC 표준FM 40초씩 듣기 — 2초마다 상태, 끊긴(재생 아님) 횟수
 * am start -n com.featherx.tubeprobe/.BrowseProbe → 로그 'tube-browse'
 */
public final class BrowseProbe extends Activity {
    private static final String TAG = "tube-browse";
    private final Handler h = new Handler(Looper.getMainLooper());
    private MediaBrowserCompat browser;
    private MediaControllerCompat controller;
    private int rootLoads = 0;
    private int gaps = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Bundle hints = new Bundle();
        hints.putInt("androidx.media.MediaBrowserCompat.Extras.KEY_ROOT_CHILDREN_LIMIT", 4);
        browser = new MediaBrowserCompat(this, new ComponentName("com.featherx.music", "com.featherx.tube.PlaybackService"),
                new MediaBrowserCompat.ConnectionCallback() {
                    @Override
                    public void onConnected() {
                        Log.i(TAG, "연결됨 root=" + browser.getRoot());
                        controller = new MediaControllerCompat(BrowseProbe.this, browser.getSessionToken());
                        browser.subscribe(browser.getRoot(), rootCb);
                        h.postDelayed(BrowseProbe.this::openModeTab, 4000);
                    }

                    @Override
                    public void onConnectionFailed() {
                        Log.i(TAG, "연결 실패");
                    }
                }, hints);
        browser.connect();
        h.postDelayed(this::finish, 375_000);
    }

    private final MediaBrowserCompat.SubscriptionCallback rootCb = new MediaBrowserCompat.SubscriptionCallback() {
        @Override
        public void onChildrenLoaded(String parentId, List<MediaBrowserCompat.MediaItem> children) {
            rootLoads++;
            StringBuilder sb = new StringBuilder();
            for (MediaBrowserCompat.MediaItem i : children) sb.append(i.getDescription().getTitle()).append(" | ");
            Log.i(TAG, "탭 받음 #" + rootLoads + ": " + sb);
        }
    };

    private void openModeTab() {
        browser.subscribe("m_mode", new MediaBrowserCompat.SubscriptionCallback() {
            @Override
            public void onChildrenLoaded(String parentId, List<MediaBrowserCompat.MediaItem> children) {
                StringBuilder sb = new StringBuilder();
                for (MediaBrowserCompat.MediaItem i : children) sb.append(i.getMediaId()).append("=").append(i.getDescription().getTitle()).append(" | ");
                Log.i(TAG, "키즈 탭 안: " + sb);
            }
        });
        h.postDelayed(() -> {
            Log.i(TAG, "누름: mode:kids (1)");
            controller.getTransportControls().playFromMediaId("mode:kids", null);
        }, 2000);
        h.postDelayed(() -> state("켠 뒤"), 25_000);
        h.postDelayed(() -> {
            Log.i(TAG, "누름: mode:kids (2)");
            controller.getTransportControls().playFromMediaId("mode:kids", null);
        }, 30_000);
        h.postDelayed(() -> state("끈 뒤"), 50_000);
        // 재생 화면 버튼 (오토 연결 흉내 중): ♡ 좋아요 → ♥로 바뀌는지, 👎 싫어요 → 다음 곡으로 넘어가는지
        h.postDelayed(() -> {
            Log.i(TAG, "누름: 좋아요 버튼");
            controller.getTransportControls().sendCustomAction("com.featherx.music.LIKE", null);
        }, 51_000);
        h.postDelayed(() -> state("좋아요 뒤"), 53_000);
        h.postDelayed(() -> {
            Log.i(TAG, "누름: 싫어요 버튼");
            controller.getTransportControls().sendCustomAction("com.featherx.music.DISLIKE", null);
        }, 54_000);
        h.postDelayed(() -> state("싫어요 뒤"), 56_500);
        // 가사 보기: 큰 글씨가 지금 부르는 가사로 바뀌고 위치는 그대로 이어지는지 → 다시 눌러 끄기
        h.postDelayed(() -> {
            Log.i(TAG, "누름: 가사 보기 버튼");
            controller.getTransportControls().sendCustomAction("com.featherx.music.LYRIC", null);
        }, 58_000);
        for (int i = 1; i <= 13; i++) {
            final int n = i;
            h.postDelayed(() -> state("가사 켬 " + (n * 3) + "초"), 58_000 + n * 3000L);
        }
        h.postDelayed(() -> {
            Log.i(TAG, "누름: 가사 끄기 버튼");
            controller.getTransportControls().sendCustomAction("com.featherx.music.LYRIC", null);
        }, 99_000);
        h.postDelayed(() -> state("가사 끈 뒤"), 101_000);
        h.postDelayed(this::radio, 103_000);
    }

    private void list(String id) {
        browser.subscribe(id, new MediaBrowserCompat.SubscriptionCallback() {
            @Override
            public void onChildrenLoaded(String parentId, List<MediaBrowserCompat.MediaItem> children) {
                StringBuilder sb = new StringBuilder();
                for (MediaBrowserCompat.MediaItem i : children) {
                    sb.append(i.getMediaId()).append("=").append(i.getDescription().getTitle());
                    if (i.getDescription().getSubtitle() != null) sb.append("(").append(i.getDescription().getSubtitle()).append(")");
                    if (i.getDescription().getIconUri() != null) sb.append("[그림]");
                    sb.append(" | ");
                }
                Log.i(TAG, parentId + " 안 " + children.size() + "개: " + sb);
            }
        });
    }

    private void radio() {
        list("m_radio");
        h.postDelayed(() -> list("rg:0"), 2000);
        h.postDelayed(() -> list("rg:1"), 3000);
        h.postDelayed(() -> {
            Log.i(TAG, "누름: radio:kbs-1r");
            controller.getTransportControls().playFromMediaId("radio:kbs-1r", null);
        }, 5000);
        h.postDelayed(() -> state("라디오 10초"), 15_000);
        h.postDelayed(() -> state("라디오 20초"), 25_000);
        h.postDelayed(() -> {
            Log.i(TAG, "누름: 다음 방송");
            controller.getTransportControls().skipToNext();
        }, 27_000);
        h.postDelayed(() -> state("다음 방송"), 42_000);
        h.postDelayed(() -> {
            Log.i(TAG, "말로 찾기: SBS 파워FM 틀어 줘");
            controller.getTransportControls().playFromSearch("SBS 파워FM 틀어 줘", null);
        }, 44_000);
        h.postDelayed(() -> state("말로 찾은 방송"), 60_000);
        h.postDelayed(() -> list("m_radio"), 62_000);
        h.postDelayed(() -> {
            Log.i(TAG, "누름: radio:tbn-daegu@fav (즐겨찾기 칸)");
            controller.getTransportControls().playFromMediaId("radio:tbn-daegu@fav", null);
        }, 64_000);
        h.postDelayed(() -> state("즐겨찾기 칸"), 76_000);
        h.postDelayed(() -> {
            Log.i(TAG, "누름: 다음 (즐겨찾기끼리)");
            controller.getTransportControls().skipToNext();
        }, 78_000);
        h.postDelayed(() -> state("즐겨찾기 다음"), 90_000);
        h.postDelayed(() -> {
            Log.i(TAG, "누름: 즐겨찾기 버튼 (라디오)");
            controller.getTransportControls().sendCustomAction("com.featherx.music.FAV", null);
        }, 91_000);
        h.postDelayed(() -> state("즐겨찾기 버튼 뒤"), 93_000);
        // 지금 나오는 곡: SBS·MBC (곡=곡 이름, 부제=가수 · 프로그램 — 말하는 중이면 프로그램)
        String[] ids = {"radio:cbs-mfm", "radio:kbs-1r", "radio:mbc-fm4u"};
        for (int i = 0; i < ids.length; i++) listen(ids[i], 94_000L + i * 44_000L);
        long end = 94_000L + ids.length * 44_000L;
        h.postDelayed(() -> {
            controller.getTransportControls().pause();
            state("멈춤");
        }, end);
        // 오토 라디오 탭 '🎵 라디오에서 나온 곡'
        h.postDelayed(() -> list("m_radio"), end + 2000);
        h.postDelayed(() -> list("m_onair"), end + 4000);
    }

    /** 한 방송을 40초 듣고 2초마다 상태 (시작 6초 뒤부터 재생이 아니면 끊김으로 셈) */
    private void listen(String id, long at) {
        h.postDelayed(() -> {
            Log.i(TAG, "40초 듣기: " + id);
            gaps = 0;
            controller.getTransportControls().playFromMediaId(id, null);
            for (int k = 1; k <= 20; k++) {
                final int n = k;
                h.postDelayed(() -> {
                    PlaybackStateCompat st = controller.getPlaybackState();
                    int code = st == null ? -1 : st.getState();
                    if (n > 3 && code != PlaybackStateCompat.STATE_PLAYING) gaps++;
                    Log.i(TAG, "  " + id + " " + (n * 2) + "초: 상태=" + code + " 위치=" + (st == null ? -1 : st.getPosition() / 1000) + "초");
                    if (n == 6 && id.contains("cbs")) controller.getTransportControls().sendCustomAction("com.featherx.music.FIND", null);
                    if (n == 7 || n == 10 || n == 20) state("  " + id + " " + (n * 2) + "초 지금 곡");
                    if (n == 20) Log.i(TAG, "40초 듣기 끝 " + id + ": 시작 6초 뒤부터 재생 아닌 순간 " + gaps + "번");
                }, n * 2000L);
            }
        }, at);
    }

    private void state(String when) {
        PlaybackStateCompat s = controller.getPlaybackState();
        MediaMetadataCompat m = controller.getMetadata();
        StringBuilder acts = new StringBuilder();
        if (s != null && s.getCustomActions() != null) {
            for (PlaybackStateCompat.CustomAction a : s.getCustomActions()) acts.append(a.getName()).append(" ");
        }
        Log.i(TAG, when + ": 상태=" + (s == null ? "-" : s.getState() + " " + s.getErrorMessage())
                + " 곡=" + (m == null ? "-" : m.getString(MediaMetadataCompat.METADATA_KEY_TITLE))
                + " 부제=" + (m == null ? "-" : m.getString(MediaMetadataCompat.METADATA_KEY_ARTIST))
                + " 그림=" + (m == null ? "-" : String.valueOf(m.getString(MediaMetadataCompat.METADATA_KEY_ART_URI)).replaceAll(".*u=", "").replaceAll("%2F", "/").replaceAll("%3A", ":"))
                + " 위치=" + (s == null ? "-" : (s.getPosition() / 1000) + "초")
                + " 버튼=[" + acts + "] 탭 받은 횟수=" + rootLoads);
    }

    @Override
    protected void onDestroy() {
        if (browser != null) browser.disconnect();
        super.onDestroy();
    }
}
