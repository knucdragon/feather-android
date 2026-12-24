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
 * am start -n com.featherx.tubeprobe/.BrowseProbe → 로그 'tube-browse'
 */
public final class BrowseProbe extends Activity {
    private static final String TAG = "tube-browse";
    private final Handler h = new Handler(Looper.getMainLooper());
    private MediaBrowserCompat browser;
    private MediaControllerCompat controller;
    private int rootLoads = 0;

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
        h.postDelayed(this::finish, 120_000);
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
                + " 버튼=[" + acts + "] 탭 받은 횟수=" + rootLoads);
    }

    @Override
    protected void onDestroy() {
        if (browser != null) browser.disconnect();
        super.onDestroy();
    }
}
