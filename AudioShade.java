package com.zadalmuslim.app;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.webkit.JavascriptInterface;

import androidx.core.app.NotificationCompat;

/**
 * إشعار «⏹ إيقاف» في الستارة أثناء تشغيل القرآن أو أذكار حصن المسلم.
 * الضغط عليه (أو سحبه) يوقف الصوت نهائيًا من داخل الصفحة دون فتح التطبيق.
 * الصفحة تستدعي window.ZadShade.show(عنوان) و hide().
 */
public class AudioShade {
    static final String CH = "zad_audio_stop";
    static final int NID = 7203;
    static final String ACTION_STOP = "com.zadalmuslim.app.STOP_AUDIO";
    static final String ACTION_PAUSE = "com.zadalmuslim.app.PAUSE_AUDIO";
    static final String ACTION_PLAY = "com.zadalmuslim.app.PLAY_AUDIO";
    static final String ACTION_PREV = "com.zadalmuslim.app.PREV_AUDIO";
    static final String ACTION_NEXT = "com.zadalmuslim.app.NEXT_AUDIO";

    /** حالة الإشعار الحالية: يُحدَّث زر «إيقاف مؤقت» ↔ «تشغيل» عند تغيّرها */
    static volatile boolean sPaused = false;
    static volatile boolean sShown = false;
    static volatile String sTitle = "";

    private final Context ctx;

    public AudioShade(Context c) {
        this.ctx = c.getApplicationContext();
    }

    @JavascriptInterface
    public void show(String title) {
        post(ctx, title);
    }

    /** تتأكد الصفحة دوريًا: إن اختفى الإشعار (قتلته الخدمة/النظام) أُعيد إظهاره فورًا. */
    @JavascriptInterface
    public void ensure(String title) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            boolean there = false;
            if (nm != null && Build.VERSION.SDK_INT >= 23) {
                for (android.service.notification.StatusBarNotification s : nm.getActiveNotifications()) {
                    if (s.getId() == NID) { there = true; break; }
                }
            } else {
                there = true;
            }
            if (!there) post(ctx, title);
        } catch (Throwable ignored) {
        }
    }

    /** تأخذ الصفحة الأمر المعلّق (play/prev/next) الذي وصل والتطبيق مغلق */
    @JavascriptInterface
    public String takeCmd() {
        String c = MainActivity.sPendingCmd;
        MainActivity.sPendingCmd = "";
        return c == null ? "" : c;
    }

    @JavascriptInterface
    public void hide() {
        cancel(ctx);
    }

    /** الصفحة تخبرنا بالحالة الفعلية (متوقف/يعمل) ليتبدّل زر الإيقاف المؤقت والتشغيل في الستارة. */
    @JavascriptInterface
    public void setPaused(boolean p) {
        setPausedState(ctx, p);
    }

    /** الصفحة تخبرنا أن الصوت يعمل فعلًا: نمسك قفل CPU جزئيًا (يمنع نوم المعالج والشاشة مطفأة)، ونفلته عند الإيقاف. */
    @JavascriptInterface
    public void setPlaying(boolean on) {
        wake(ctx, on);
    }

    private static android.os.PowerManager.WakeLock sWl;
    private static android.net.wifi.WifiManager.WifiLock sWf;

    static synchronized void wake(Context c, boolean on) {
        try {
            if (on) {
                if (sWl == null) {
                    android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
                    if (pm == null) return;
                    sWl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "zad:audio");
                    sWl.setReferenceCounted(false);
                }
                if (!sWl.isHeld()) sWl.acquire(6L * 60L * 60L * 1000L);
            } else if (sWl != null && sWl.isHeld()) {
                sWl.release();
            }
        } catch (Throwable ignored) {
        }
        // قفل واي‑فاي: يمنع النظام من إبطاء/إيقاف الواي‑فاي أثناء التشغيل والشاشة مطفأة، فلا ينقطع البث
        try {
            if (on) {
                if (sWf == null) {
                    android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                            c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                    if (wm != null) {
                        sWf = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "zad:audio-wifi");
                        sWf.setReferenceCounted(false);
                    }
                }
                if (sWf != null && !sWf.isHeld()) sWf.acquire();
            } else if (sWf != null && sWf.isHeld()) {
                sWf.release();
            }
        } catch (Throwable ignored) {
        }
    }

    static void setPausedState(Context c, boolean p) {
        if (sPaused == p) return;
        sPaused = p;
        refresh(c);
    }

    /** يحدّث الإشعار القائم (هو نفسه إشعار الخدمة الأمامية) دون إعادة إظهاره إن كان مخفيًا. */
    static void refresh(Context c) {
        try {
            if (!sShown) return;
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            android.app.Notification n = build(c, sTitle);
            if (nm != null && n != null) nm.notify(NID, n);
        } catch (Throwable ignored) {
        }
    }

    /** زر يفتح التطبيق وينفّذ الأمر (يُستعمل حين تكون الصفحة غير حيّة فلا يعمل البث) */
    private static PendingIntent cmdAct(Context c, String cmd, int req, int fl) {
        Intent i = new Intent(c, MainActivity.class).setAction("com.zadalmuslim.app.CMD_" + cmd)
                .putExtra("zadcmd", cmd)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, req, i, fl);
    }

    private static PendingIntent act(Context c, String action, int req, int fl) {
        Intent i = new Intent(c, AudioStopReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(c, req, i, fl);
    }

    /** يبني إشعار التحكم (السابق / إيقاف مؤقت-تشغيل / التالي / إيقاف) ويُنشئ القناة. */
    static android.app.Notification build(Context c, String title) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return null;
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
                NotificationChannel ch = new NotificationChannel(CH, "إيقاف التشغيل الصوتي",
                        NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            int icon = c.getResources().getIdentifier("ic_stat_zad", "drawable", c.getPackageName());
            if (icon == 0) icon = android.R.drawable.ic_media_pause;

            int fl = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) fl |= PendingIntent.FLAG_IMMUTABLE;

            PendingIntent stopPi = act(c, ACTION_STOP, 7204, fl);
            boolean alive = MainActivity.isAlive();
            PendingIntent prevPi = alive ? act(c, ACTION_PREV, 7206, fl) : cmdAct(c, "prev", 7216, fl);
            PendingIntent nextPi = alive ? act(c, ACTION_NEXT, 7207, fl) : cmdAct(c, "next", 7217, fl);
            PendingIntent ppPi = alive ? act(c, sPaused ? ACTION_PLAY : ACTION_PAUSE, 7208, fl)
                    : cmdAct(c, "play", 7218, fl);

            String t = (title == null || title.length() == 0) ? "زاد المسلم" : title;
            // إشعار مثبّت (لا يُسحب) بنمط الوسائط: أزرار «تشغيل/إيقاف مؤقت» و«التالي» و«إيقاف» تظهر حتى والإشعار مطوي
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(c, CH)
                    : new android.app.Notification.Builder(c);
            b.setSmallIcon(icon)
                    .setContentTitle(t)
                    .setContentText(sPaused ? "متوقف مؤقتًا" : "جارٍ التشغيل")
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setCategory(android.app.Notification.CATEGORY_TRANSPORT)
                    .setVisibility(android.app.Notification.VISIBILITY_PUBLIC)
                    .setDeleteIntent(stopPi)
                    .addAction(android.R.drawable.ic_media_previous, "السابق", prevPi)
                    .addAction(sPaused ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause,
                            sPaused ? "تشغيل" : "إيقاف مؤقت", ppPi)
                    .addAction(android.R.drawable.ic_media_next, "التالي", nextPi)
                    .addAction(android.R.drawable.ic_menu_close_clear_cancel, "إيقاف", stopPi);
            if (Build.VERSION.SDK_INT < 26) b.setPriority(android.app.Notification.PRIORITY_LOW);
            b.setStyle(new android.app.Notification.MediaStyle().setShowActionsInCompactView(1, 2, 3));

            Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
            if (open != null) {
                b.setContentIntent(PendingIntent.getActivity(c, 7205, open, fl));
            }
            return b.build();
        } catch (Throwable t) {
            return null;
        }
    }

    static void notifyPlain(Context c, String title) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            android.app.Notification n = build(c, title);
            if (nm != null && n != null) nm.notify(NID, n);
        } catch (Throwable ignored) {
        }
    }

    /** يُظهر الإشعار عبر خدمة أمامية (تُبقي التطبيق حيًّا والزر يعمل دون فتحه)، وإن تعذّر فإشعار عادي. */
    static void post(Context c, String title) {
        sTitle = title == null ? "" : title;
        sShown = true;
        try {
            Intent si = new Intent(c, KeepService.class);
            si.putExtra("t", title);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(si);
            else c.startService(si);
            return;
        } catch (Throwable ignored) {
        }
        notifyPlain(c, title);
    }

    static void cancel(Context c) {
        sShown = false;
        sPaused = false;
        wake(c, false);
        try { c.stopService(new Intent(c, KeepService.class)); } catch (Throwable ignored) { }
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NID);
        } catch (Throwable ignored) {
        }
    }
}
