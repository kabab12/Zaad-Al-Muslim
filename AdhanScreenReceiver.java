package com.zadalmuslim.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * عند وقت الأذان: يشغّل صوت الأذان عبر الخدمة الأصلية (بلا أي لوحة على الشاشة).
 * وعند إعادة التشغيل أو تغيّر الوقت: يعيد ضبط المنبّه التالي من القائمة المحفوظة.
 */
public class AdhanScreenReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent in) {
        try {
            if (in != null && AdhanScreen.ACTION_FIRE.equals(in.getAction())) {
                int idx = in.getIntExtra(AdhanScreen.EXTRA_IDX, -1);
                long ms = in.getLongExtra("ms", 0);
                long d = System.currentTimeMillis() - ms;
                // الأذان لا يُشغَّل إلا في وقته نفسه (حتى 90 ثانية تأخيرًا كحدّ أقصى)
                if (idx >= 0 && d > -5000 && d < 90 * 1000L) {
                    startService(c, cfg(c), idx, ms);
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            AdhanScreen.schedule(c);
        } catch (Throwable ignored) {
        }
    }

    private static org.json.JSONObject cfg(Context c) {
        try {
            return new org.json.JSONObject(AdhanScreen.prefs(c).getString("cfg", "{}"));
        } catch (Throwable t) {
            return null;
        }
    }

    /** الأذان من الخدمة الأصلية (مجرى صوت المنبّه) إن كان المؤذن مضمّنًا */
    private static boolean startService(Context c, org.json.JSONObject cfg, int idx, long ms) {
        try {
            if (cfg == null || cfg.optInt("ok", 0) == 0) return false;
            String m = cfg.optString("m", "noreen");
            if (m.length() == 0 || !m.matches("[a-z0-9_]+")) m = "noreen";
            if (c.getResources().getIdentifier("adhan_" + m, "raw", c.getPackageName()) == 0) return false;
            float vol = (float) cfg.optDouble("vol", 1.0);
            AdhanService.start(c, idx, ms, m, vol);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
