package com.zadalmuslim.app;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.service.notification.StatusBarNotification;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;

/**
 * جدولة الأذان الأصلية — لا تعتمد على الصفحة.
 *
 * الصفحة ترسل قائمة [[مللي, رقم_الصلاة], ...] للأيام القادمة عبر set().
 * نضبط منبّهًا دقيقًا للأذان التالي فقط ← AdhanScreenReceiver ← تشغّل الخدمة الأصلية صوت الأذان.
 *
 * واجهة الصفحة (window.AdhanScreen): set(json) / cfg(json) / hasRaw(m) / stopSound()
 */
public class AdhanScreen {
    static final String PREFS = "zad_adhscr";
    static final String K_LIST = "list";
    static final String ACTION_FIRE = "com.zadalmuslim.app.ADHAN_SCREEN";
    static final String EXTRA_IDX = "zad_adhan";
    static final int REQ_ALARM = 7401;

    private final Context ctx;

    public AdhanScreen(Context c) {
        this.ctx = c.getApplicationContext();
    }

    @JavascriptInterface
    public void set(String json) {
        try {
            new JSONArray(json == null ? "[]" : json);
            prefs(ctx).edit().putString(K_LIST, json == null ? "[]" : json).apply();
            schedule(ctx);
        } catch (Throwable ignored) {
        }
    }

    /** إعداد الأذان من الصفحة: {m: المؤذن, vol: الصوت 0..1, ok: تشغيل الأذان من الخدمة الأصلية 0/1} */
    @JavascriptInterface
    public void cfg(String json) {
        try {
            new org.json.JSONObject(json == null ? "{}" : json);
            prefs(ctx).edit().putString("cfg", json == null ? "{}" : json).apply();
        } catch (Throwable ignored) {
        }
    }

    /** هل صوت هذا المؤذن مضمّن كمورد خام داخل التطبيق (تشغّله الخدمة الأصلية)؟ */
    @JavascriptInterface
    public boolean hasRaw(String m) {
        try {
            if (m == null || !m.matches("[a-z0-9_]+")) return false;
            return ctx.getResources().getIdentifier("adhan_" + m, "raw", ctx.getPackageName()) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** يوقف صوت الأذان: الخدمة الأصلية، وأي إشعار أذان بصوت قناة (زر «إيقاف الأذان»). */
    @JavascriptInterface
    public void stopSound() {
        try {
            AdhanService.stop(ctx);
        } catch (Throwable ignored) {
        }
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 23) {
                for (StatusBarNotification n : nm.getActiveNotifications()) {
                    String ch = Build.VERSION.SDK_INT >= 26 && n.getNotification() != null
                            ? n.getNotification().getChannelId() : null;
                    if (ch != null && ch.startsWith("zad_adhan_")) nm.cancel(n.getTag(), n.getId());
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** يضبط منبّهًا دقيقًا لأقرب أذان قادم من القائمة المحفوظة. */
    static void schedule(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            Intent it = new Intent(c, AdhanScreenReceiver.class).setAction(ACTION_FIRE);
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            long now = System.currentTimeMillis();
            long best = 0;
            int idx = -1;
            JSONArray a = new JSONArray(prefs(c).getString(K_LIST, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONArray e = a.getJSONArray(i);
                long ms = e.getLong(0);
                if (ms > now + 1000 && (best == 0 || ms < best)) {
                    best = ms;
                    idx = e.getInt(1);
                }
            }
            if (best == 0) {
                PendingIntent old = PendingIntent.getBroadcast(c, REQ_ALARM, it, fl);
                am.cancel(old);
                return;
            }
            it.putExtra(EXTRA_IDX, idx).putExtra("ms", best);
            PendingIntent pi = PendingIntent.getBroadcast(c, REQ_ALARM, it, fl);
            // منبّه الساعة (setAlarmClock): دقيق إلى الثانية ويعمل في وضع Doze ولا يحتاج إذن «المنبّهات الدقيقة»،
            // فيصل اللوحة في لحظة الأذان لا بعدها. إن تعذّر نرجع للمنبّهات الدقيقة العادية.
            boolean done = false;
            try {
                Intent show = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                PendingIntent showPi = PendingIntent.getActivity(c, REQ_ALARM + 1, show, fl);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(best, showPi), pi);
                done = true;
            } catch (Throwable ignored) {
            }
            if (!done) {
                boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
                if (Build.VERSION.SDK_INT >= 23) {
                    if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, best, pi);
                    else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, best, pi);
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, best, pi);
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
