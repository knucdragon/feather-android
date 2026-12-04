package com.featherx.tubeprobe;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * 안드로이드 오토 흉내 (에뮬레이터 테스트용). 셸 권한으로 실행함.
 * 실제 안드로이드 오토처럼 미디어 소리 전체를 가상 장치(REMOTE_SUBMIX)로 가로채서 읽어 감.
 * CLASSPATH=&lt;apk&gt; app_process /system/bin com.featherx.tubeprobe.FakeAndroidAuto
 */
public final class FakeAndroidAuto {
    private static final String TAG = "FAKEAA";

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Class<?> ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> ruleBuilderCls = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Class<?> mixCls = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> mixBuilderCls = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Class<?> policyCls = Class.forName("android.media.audiopolicy.AudioPolicy");
        Class<?> policyBuilderCls = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");

        int matchUsage = ruleCls.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null);
        int loopBack = mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null);

        Object rb = ruleBuilderCls.getConstructor().newInstance();
        Method addMixRule = ruleBuilderCls.getMethod("addMixRule", int.class, Object.class);
        for (int usage : new int[]{AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME,
                AudioAttributes.USAGE_UNKNOWN}) {
            addMixRule.invoke(rb, matchUsage, new AudioAttributes.Builder().setUsage(usage).build());
        }
        Object rule = ruleBuilderCls.getMethod("build").invoke(rb);
        AudioFormat fmt = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build();
        Object mb = mixBuilderCls.getConstructor(ruleCls).newInstance(rule);
        mixBuilderCls.getMethod("setFormat", AudioFormat.class).invoke(mb, fmt);
        mixBuilderCls.getMethod("setRouteFlags", int.class).invoke(mb, loopBack);
        Object mix = mixBuilderCls.getMethod("build").invoke(mb);

        Object pb = policyBuilderCls.getConstructor(Context.class).newInstance((Context) null);
        policyBuilderCls.getMethod("addMix", mixCls).invoke(pb, mix);
        policyBuilderCls.getMethod("setLooper", Looper.class).invoke(pb, Looper.getMainLooper());
        Object policy = policyBuilderCls.getMethod("build").invoke(pb);

        Method reg = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", policyCls);
        reg.setAccessible(true);
        int res = (Integer) reg.invoke(null, policy);
        Log.i(TAG, "registered result=" + res);
        System.out.println("FAKEAA registered result=" + res);

        // 실제 오토처럼 가로챈 소리를 읽어 감. 읽는 쪽이 있어야 가로채기가 켜지므로 될 때까지 다시 시도함
        AudioRecord rec = null;
        for (int i = 0; i < 20 && rec == null; i++) {
            try {
                AudioRecord r = (AudioRecord) policyCls.getMethod("createAudioRecordSink", mixCls).invoke(policy, mix);
                if (r != null && r.getState() == AudioRecord.STATE_INITIALIZED) {
                    r.startRecording();
                    if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                        rec = r;
                        break;
                    }
                }
                if (r != null) r.release();
            } catch (Throwable t) {
                Log.w(TAG, "sink attempt " + i + " failed", t);
            }
            Thread.sleep(500);
        }
        if (rec == null) {
            Log.w(TAG, "sink failed");
            System.out.println("FAKEAA sink failed");
        } else {
            Log.i(TAG, "sink recording state=" + rec.getRecordingState());
            System.out.println("FAKEAA sink ok");
            final AudioRecord sink = rec;
            Thread t = new Thread(() -> {
                byte[] buf = new byte[9600];
                long total = 0;
                long last = System.currentTimeMillis();
                while (true) {
                    int n = sink.read(buf, 0, buf.length);
                    if (n > 0) total += n;
                    if (System.currentTimeMillis() - last > 5000) {
                        last = System.currentTimeMillis();
                        Log.i(TAG, "sink bytes=" + total);
                    }
                    if (n < 0) {
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                }
            }, "sink");
            t.setDaemon(true);
            t.start();
        }
        Looper.loop();
    }
}
