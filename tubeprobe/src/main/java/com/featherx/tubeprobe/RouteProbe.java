package com.featherx.tubeprobe;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Looper;

/**
 * 셸 권한으로 실행: CLASSPATH=<apk> app_process /system/bin com.featherx.tubeprobe.RouteProbe
 * 미디어 소리를 (1) 그냥 (2) 폰 스피커를 고른 채로 내 보고 실제로 나간 기기 종류를 출력
 * 오토 흉내가 켜져 있으면 기대값: none=25(REMOTE_SUBMIX, 차로 감), preferred=2(스피커, 고른 기기)
 * → 깃튜브가 이어폰을 고르면 오토가 연결돼 있어도 이어폰으로 나간다는 뜻
 */
public final class RouteProbe {
    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        AudioDeviceInfo[] outs = (AudioDeviceInfo[]) AudioManager.class
                .getMethod("getDevicesStatic", int.class).invoke(null, AudioManager.GET_DEVICES_OUTPUTS);
        AudioDeviceInfo spk = null;
        for (AudioDeviceInfo d : outs) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) spk = d;
        }
        int none = route(null);
        int pref = route(spk);
        System.out.println("PROBE none=" + none + " preferred=" + pref + " speaker=" + (spk != null));
        System.out.flush();
        System.exit(0);
    }

    private static int route(AudioDeviceInfo pref) throws Exception {
        int rate = 48000;
        short[] silence = new short[rate * 2 * 2];
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(silence.length * 2)
                .build();
        if (pref != null) t.setPreferredDevice(pref);
        int type = -1;
        try {
            t.write(silence, 0, silence.length);
            t.play();
            for (int i = 0; i < 16 && type == -1; i++) {
                Thread.sleep(100);
                AudioDeviceInfo d = t.getRoutedDevice();
                if (d != null) type = d.getType();
            }
        } finally {
            t.release();
        }
        return type;
    }
}
