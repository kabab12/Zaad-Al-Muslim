package com.zadalmuslim.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** أزرار الستارة (السابق / إيقاف مؤقت / تشغيل / التالي / إيقاف): تعمل دون فتح التطبيق. */
public class AudioStopReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && DlService.ACTION_STOP.equals(intent.getAction())) {
            try { DlService.stop(context); } catch (Throwable ignored) { }
            try { MainActivity.evalJs("window.__zadDlStop&&window.__zadDlStop()"); } catch (Throwable ignored) { }
            return;
        }
        String a = intent == null ? null : intent.getAction();
        // أزرار التحكم: تُنفَّذ في الصفحة دون فتح التطبيق، ويتبدّل الزر فورًا ثم تؤكّد الصفحة الحالة الفعلية
        if (AudioShade.ACTION_PAUSE.equals(a)) {
            AudioShade.setPausedState(context, true);
            try { MainActivity.evalJs("window.__zadPause&&window.__zadPause()"); } catch (Throwable ignored) { }
            return;
        }
        if (AudioShade.ACTION_PLAY.equals(a)) {
            AudioShade.setPausedState(context, false);
            try { MainActivity.evalJs("window.__zadPlay&&window.__zadPlay()"); } catch (Throwable ignored) { }
            return;
        }
        if (AudioShade.ACTION_PREV.equals(a)) {
            try { MainActivity.evalJs("window.__zadPrev&&window.__zadPrev()"); } catch (Throwable ignored) { }
            return;
        }
        if (AudioShade.ACTION_NEXT.equals(a)) {
            try { MainActivity.evalJs("window.__zadNext&&window.__zadNext()"); } catch (Throwable ignored) { }
            return;
        }
        try {
            AudioShade.cancel(context);
        } catch (Throwable ignored) {
        }
        try {
            MainActivity.stopAudioFromShade();
        } catch (Throwable ignored) {
        }
    }
}
