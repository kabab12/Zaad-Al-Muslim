package com.zadalmuslim.app;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;

/**
 * الصامت أثناء الصلاة — جدولة أصلية (لا تعتمد على مؤقّت الصفحة).
 *
 * الصفحة تُرسل قائمة نوافذ الصمت [[بداية_مللي, نهاية_مللي, "الاسم"], ...] للأيام القادمة عبر schedule().
 * ثم يتولى النظام الباقي: منبّه دقيق (AlarmManager) عند كل بداية/نهاية ← SilentReceiver ← reconcile().
 * reconcile() دالة «مصالحة»: تنظر إلى الوقت الحالي وتضبط الحالة الصحيحة (تفعيل أو فك)، فتصلح نفسها
 * إن فات منبّه أو أُعيد تشغيل الهاتف أو تغيّر الوقت، ولا يعلق الهاتف في الصمت.
 *
 * واجهة الصفحة (window.AndroidSilent):
 *   has() / ask()          إذن «الوصول إلى عدم الإزعاج»
 *   schedule(json)         يحفظ النوافذ ويصالح فورًا ويضبط المنبّه التالي
 *   reconcile()            مصالحة فورية
 *   start() / end()        للتجربة اليدوية فقط
 */
public class AndroidSilent {
    static final String PREFS = "zad_silent";
    static final String K_RINGER = "ringer";    // وضع الرنين (صامت/اهتزاز/عادي) قبل بدء الصمت
    static final String K_LASTEND = "lastend";  // وقت آخر فكٍّ ناجح (للتحقق بعده أن الهاتف لم يبقَ صامتًا)
    static final String K_PREV = "prev";        // وضع الهاتف قبل أن نغيّره، -1 = لا شيء محفوظ
    static final String K_OURS = "ours";        // الوضع الذي ضبطناه نحن
    static final String K_FOREIGN = "foreign";  // كان المستخدم نفسه في وضع مساوٍ أو أشد: لا نلمسه
    static final String K_WIN = "win";          // نوافذ الصمت (JSON)
    static final String K_ACTIVE = "active";    // هل نحن الآن داخل نافذة فعّلناها
    static final String K_TRIES = "tries";      // عدد محاولات الفك الفاشلة المتتالية
    static final String K_SET = "setours";      // ضبطنا «المنبّهات فقط» ولم نتأكد بعد من الاستعادة
    static final String K_LASTWS = "lastws";    // بداية آخر نافذة فعّلناها (لا نعيد تفعيلها إن ألغاها المستخدم يدويًا)
    static final String ACTION_TICK = "com.zadalmuslim.app.SILENT_TICK";
    static final int REQ_TICK = 7301;
    static final String CH_MSG = "zad_silent_msg";   // قناة رسالة بدء الصمت وانتهائه (هادئة بلا صوت)
    static final int NID_MSG = 7311;
    static final int REQ_TICK2 = 7304;   // منبّه احتياطي ١ (بعد الحدّ بـ٢٥ ثانية)
    static final int REQ_TICK3 = 7305;   // منبّه احتياطي ٢ (بعد الحدّ بدقيقة ونصف)
    static final int REQ_GUARD = 7306;   // حارس: يفحص كل دقيقتين ما دام الصمت قائمًا أو قبيل بدايته
    static final String K_SUSPECT = "suspect";   // وقت آخر فكٍّ فاشل (يُستعمل لتمييز «العالق» عن «اختيار المستخدم»)
    static final String K_STRIES = "stries";     // محاولات التفعيل التي لم يؤكّدها النظام
    static final String K_PLAN = "plan";         // موعد الحدّ الذي ضُبط له المنبّه الأخير (لقياس التأخر)
    static final String K_LOG = "log";           // سجل الأحداث (آخر 40 سطرًا)
    static final String K_LAGMAX = "lagmax";     // أكبر تأخر سُجّل للمنبّه (مللي)
    static final String K_DONE = "done";         // بدايات النوافذ التي عولجت (للكشف عن الفائت)
    static final String K_MISS_UPTO = "missupto";
    static final String K_MISS_N = "missn";      // فائت لم يُبلَّغ به بعد
    static final String K_MISS_TOT = "misstot";
    static final String K_MISS_LAST = "misslast";
    static final String K_ACCSINCE = "accsince"; // منذ متى والإذن ممنوح (لا نحاسب على ما فات قبله)
    static final String W_A = "منبّه";
    static final String W_B = "احتياطي١";
    static final String W_C = "احتياطي٢";
    static final String W_G = "حارس";

    /** آيات وأحاديث في فضل الصلاة: {النص، المصدر}. تُعرض مع إشعار تفعيل الصمت وفكّه */
    private static final String[][] MSG_GEN = {
        {"إِنَّ الصَّلَاةَ تَنْهَىٰ عَنِ الْفَحْشَاءِ وَالْمُنكَرِ", "سورة العنكبوت: 45"},
        {"حَافِظُوا عَلَى الصَّلَوَاتِ وَالصَّلَاةِ الْوُسْطَىٰ وَقُومُوا لِلَّهِ قَانِتِينَ", "سورة البقرة: 238"},
        {"قَدْ أَفْلَحَ الْمُؤْمِنُونَ * الَّذِينَ هُمْ فِي صَلَاتِهِمْ خَاشِعُونَ", "سورة المؤمنون: 1-2"},
        {"إِنَّ الصَّلَاةَ كَانَتْ عَلَى الْمُؤْمِنِينَ كِتَابًا مَّوْقُوتًا", "سورة النساء: 103"},
        {"وَاسْتَعِينُوا بِالصَّبْرِ وَالصَّلَاةِ وَإِنَّهَا لَكَبِيرَةٌ إِلَّا عَلَى الْخَاشِعِينَ", "سورة البقرة: 45"},
        {"وَأَقِمِ الصَّلَاةَ لِذِكْرِي", "سورة طه: 14"},
        {"وَأْمُرْ أَهْلَكَ بِالصَّلَاةِ وَاصْطَبِرْ عَلَيْهَا", "سورة طه: 132"},
        {"أَرَأَيْتُمْ لَوْ أَنَّ نَهَرًا بِبَابِ أَحَدِكُمْ يَغْتَسِلُ فِيهِ كُلَّ يَوْمٍ خَمْسًا، مَا تَقُولُ ذَلِكَ يُبْقِي مِنْ دَرَنِهِ؟ قَالُوا: لَا يُبْقِي مِنْ دَرَنِهِ شَيْئًا. قَالَ: فَذَلِكَ مَثَلُ الصَّلَوَاتِ الْخَمْسِ، يَمْحُو اللَّهُ بِهِنَّ الْخَطَايَا", "متفق عليه"},
        {"الصَّلَوَاتُ الْخَمْسُ، وَالْجُمُعَةُ إِلَى الْجُمُعَةِ، وَرَمَضَانُ إِلَى رَمَضَانَ، مُكَفِّرَاتٌ مَا بَيْنَهُنَّ إِذَا اجْتَنَبَ الْكَبَائِرَ", "رواه مسلم"},
        {"أَقْرَبُ مَا يَكُونُ الْعَبْدُ مِنْ رَبِّهِ وَهُوَ سَاجِدٌ، فَأَكْثِرُوا الدُّعَاءَ", "رواه مسلم"},
        {"إِنَّ أَوَّلَ مَا يُحَاسَبُ بِهِ الْعَبْدُ يَوْمَ الْقِيَامَةِ مِنْ عَمَلِهِ صَلَاتُهُ، فَإِنْ صَلُحَتْ فَقَدْ أَفْلَحَ وَأَنْجَحَ", "رواه الترمذي والنسائي"},
        {"الصَّلَاةُ نُورٌ", "رواه مسلم"},
        {"جُعِلَتْ قُرَّةُ عَيْنِي فِي الصَّلَاةِ", "رواه النسائي وأحمد"},
        {"سُئِلَ النَّبِيُّ ﷺ: أَيُّ الْعَمَلِ أَحَبُّ إِلَى اللَّهِ؟ قَالَ: الصَّلَاةُ عَلَى وَقْتِهَا", "متفق عليه"}
    };
    private static final String[] M_FAJR1 = {"رَكْعَتَا الْفَجْرِ خَيْرٌ مِنَ الدُّنْيَا وَمَا فِيهَا", "رواه مسلم"};
    private static final String[] M_FAJR2 = {"مَنْ صَلَّى الصُّبْحَ فَهُوَ فِي ذِمَّةِ اللَّهِ", "رواه مسلم"};
    private static final String[] M_BURDAYN = {"مَنْ صَلَّى الْبَرْدَيْنِ دَخَلَ الْجَنَّةَ", "متفق عليه"};
    private static final String[] M_JUMUA = {"يَا أَيُّهَا الَّذِينَ آمَنُوا إِذَا نُودِيَ لِلصَّلَاةِ مِن يَوْمِ الْجُمُعَةِ فَاسْعَوْا إِلَىٰ ذِكْرِ اللَّهِ وَذَرُوا الْبَيْعَ", "سورة الجمعة: 9"};

    private final Context ctx;

    public AndroidSilent(Context c) {
        this.ctx = c.getApplicationContext();
    }

    /* ---------------- أدوات ---------------- */

    private static NotificationManager nm(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean hasAccess(Context c) {
        try {
            return Build.VERSION.SDK_INT >= 23 && nm(c).isNotificationPolicyAccessGranted();
        } catch (Throwable t) {
            return false;
        }
    }

    private static JSONArray windows(SharedPreferences sp) {
        try {
            return new JSONArray(sp.getString(K_WIN, "[]"));
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    /** النافذة الجارية الآن {بداية، نهاية} أو null */
    private static long[] current(SharedPreferences sp, long now) {
        long[] best = null;
        JSONArray a = windows(sp);
        for (int i = 0; i < a.length(); i++) {
            JSONArray w = a.optJSONArray(i);
            if (w == null) continue;
            long s = w.optLong(0, 0L);
            long e = w.optLong(1, 0L);
            if (s <= now && now < e) {
                if (best == null || e > best[1]) best = new long[]{s, e};
            }
        }
        return best;
    }

    /** أقرب حدّ قادم (بداية نافذة أو نهايتها) بعد now، أو -1 */
    private static long nextBoundary(SharedPreferences sp, long now) {
        long next = -1L;
        JSONArray a = windows(sp);
        for (int i = 0; i < a.length(); i++) {
            JSONArray w = a.optJSONArray(i);
            if (w == null) continue;
            long s = w.optLong(0, 0L);
            long e = w.optLong(1, 0L);
            long b = -1L;
            if (s > now) b = s;
            else if (e > now) b = e;
            if (b > 0 && (next < 0 || b < next)) next = b;
        }
        return next;
    }

    private static PendingIntent tickIntent(Context c, int req, String kind) {
        Intent i = new Intent(c, SilentReceiver.class);
        i.setAction(ACTION_TICK);
        i.putExtra("k", kind);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) fl |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, req, i, fl);
    }

    /** سبب الاستيقاظ بصيغة تُكتب في السجل */
    static String whyFor(String act, String k) {
        if (act == null) return "؟";
        if (ACTION_TICK.equals(act)) {
            if ("b".equals(k)) return W_B;
            if ("c".equals(k)) return W_C;
            if ("g".equals(k)) return W_G;
            return W_A;
        }
        if (act.endsWith("BOOT_COMPLETED") || act.endsWith("QUICKBOOT_POWERON")) return "إقلاع";
        if (act.endsWith("TIME_SET")) return "تغيّر الوقت";
        if (act.endsWith("TIMEZONE_CHANGED")) return "تغيّر المنطقة";
        if (act.endsWith("MY_PACKAGE_REPLACED")) return "تحديث";
        return "إذن-منبّه";
    }

    /* ---------------- رسالة بدء الصمت وانتهائه ---------------- */

    /** اسم النافذة التي بدأت عند ws (الفجر/الظهر/…/الجمعة) أو «الصلاة» إن لم تُوجد */
    private static String windowName(SharedPreferences sp, long ws) {
        try {
            JSONArray a = windows(sp);
            for (int i = 0; i < a.length(); i++) {
                JSONArray w = a.optJSONArray(i);
                if (w != null && w.optLong(0, 0L) == ws) {
                    String n = w.optString(2, "");
                    if (n.length() > 0) return n;
                }
            }
        } catch (Throwable ignored) {
        }
        return "الصلاة";
    }

    /** يختار آية أو حديثًا بالتناوب (يتغيّر بتغيّر وقت الصلاة)، وللفجر والعصر والجمعة نصوص تخصّها */
    private static String[] pick(String name, long ws, int shift) {
        java.util.ArrayList<String[]> l = new java.util.ArrayList<String[]>();
        for (String[] x : MSG_GEN) l.add(x);
        if ("الفجر".equals(name)) {
            l.add(M_FAJR1);
            l.add(M_FAJR2);
            l.add(M_BURDAYN);
        } else if ("العصر".equals(name)) {
            l.add(M_BURDAYN);
        } else if ("الجمعة".equals(name)) {
            l.add(M_JUMUA);
        }
        int n = l.size();
        int idx = (int) (((ws / 60000L) + shift) % n);
        if (idx < 0) idx += n;
        return l.get(idx);
    }

    /** إشعار هادئ (بلا صوت): عند التفعيل «تم تفعيل الوضع الصامت لأداء صلاة …» وعند الفك «انتهى وقت الصمت»، مع آية أو حديث في فضل الصلاة */
    private static void announce(Context c, SharedPreferences sp, long ws, boolean start, boolean foreign) {
        try {
            NotificationManager m = nm(c);
            if (m == null) return;
            String name = windowName(sp, ws);
            String[] q = pick(name, ws, start ? 0 : 1);
            String title;
            if (start) {
                title = foreign ? ("حان وقت صلاة " + name + " — هاتفك صامت أصلًا")
                        : ("تم تفعيل الوضع الصامت لأداء صلاة " + name);
            } else {
                title = foreign ? ("انتهى وقت صلاة " + name + " — تقبّل الله طاعتك")
                        : "انتهى وقت الصمت وعاد هاتفك لوضعه — تقبّل الله صلاتك";
            }
            String body = q[0] + "\n— " + q[1];
            if (Build.VERSION.SDK_INT >= 26 && m.getNotificationChannel(CH_MSG) == null) {
                NotificationChannel ch = new NotificationChannel(CH_MSG, "رسالة الوضع الصامت للصلاة",
                        NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                ch.setSound(null, null);
                m.createNotificationChannel(ch);
            }
            int icon = c.getResources().getIdentifier("ic_stat_zad", "drawable", c.getPackageName());
            if (icon == 0) icon = android.R.drawable.ic_lock_silent_mode;
            int fl = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) fl |= PendingIntent.FLAG_IMMUTABLE;
            NotificationCompat.Builder b = new NotificationCompat.Builder(c, CH_MSG)
                    .setSmallIcon(icon)
                    .setContentTitle(title)
                    .setContentText(q[0])
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC);
            Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
            if (open != null) b.setContentIntent(PendingIntent.getActivity(c, REQ_TICK + 2, open, fl));
            m.notify(NID_MSG, b.build());   // المعرّف نفسه: رسالة الفك تحلّ محل رسالة البدء
        } catch (Throwable ignored) {
        }
    }

    /* ---------------- سجل الأحداث (للتشخيص) ---------------- */

    static synchronized void log(Context c, String msg) {
        try {
            SharedPreferences sp = prefs(c);
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US);
            String old = sp.getString(K_LOG, "");
            String[] parts = old.length() == 0 ? new String[0] : old.split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = Math.max(0, parts.length - 39); i < parts.length; i++) sb.append(parts[i]).append('\n');
            sb.append(f.format(new java.util.Date())).append("  ").append(msg);
            sp.edit().putString(K_LOG, sb.toString()).commit();
        } catch (Throwable ignored) {
        }
    }

    private static boolean isDone(SharedPreferences sp, long start) {
        String d = "," + sp.getString(K_DONE, "") + ",";
        return d.contains("," + start + ",");
    }

    private static void markDone(SharedPreferences sp, long start) {
        try {
            String cur = sp.getString(K_DONE, "");
            String[] p = cur.length() == 0 ? new String[0] : cur.split(",");
            StringBuilder sb = new StringBuilder();
            for (int i = Math.max(0, p.length - 29); i < p.length; i++) sb.append(p[i]).append(',');
            sb.append(start);
            sp.edit().putString(K_DONE, sb.toString()).commit();
        } catch (Throwable ignored) {
        }
    }

    private static void clearState(SharedPreferences s) {
        s.edit().remove(K_PREV).remove(K_OURS).remove(K_FOREIGN).remove(K_TRIES).remove(K_SET).remove(K_STRIES).commit();
    }

    /* ---------------- التفعيل والفك ---------------- */

    /** ينتظر قليلًا (حتى ~1.2 ثانية) ليأخذ النظام الأمر، ويُرجع القراءة الأخيرة */
    private static int waitFilter(NotificationManager m, int want) {
        int cur = m.getCurrentInterruptionFilter();
        for (int i = 0; i < 8 && cur != want; i++) {
            try {
                Thread.sleep(150);
            } catch (Throwable ignored) {
            }
            cur = m.getCurrentInterruptionFilter();
        }
        return cur;
    }

    /**
     * بعد فك عدم الإزعاج: بعض الهواتف (شاومي/سامسونج/أوبو) تُبقي «وضع الرنين» صامتًا حتى بعد عودة الفلتر،
     * فيبدو أن الصمت لم يُفكّ. إن كان الرنين «عاديًا» قبل الصمت وصار الآن «صامتًا» نعيده «عاديًا».
     */
    private static void restoreRinger(Context c, SharedPreferences s) {
        try {
            int was = s.getInt(K_RINGER, -1);
            if (was != AudioManager.RINGER_MODE_NORMAL) return;
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (am.getRingerMode() == AudioManager.RINGER_MODE_SILENT) {
                am.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
                log(c, "أُعيد وضع الرنين إلى «عادي» بعد الصمت");
            }
        } catch (Throwable ignored) {
        }
    }

    static boolean startNow(Context c) {
        try {
            if (!hasAccess(c)) return false;
            NotificationManager m = nm(c);
            int cur = m.getCurrentInterruptionFilter();
            int ours = NotificationManager.INTERRUPTION_FILTER_ALARMS;
            SharedPreferences s = prefs(c);
            if (s.getInt(K_PREV, -1) == -1) {
                // «المنبّهات فقط» التي ضبطناها نحن ولم نتأكد من استعادتها (أو فشل فكّها حديثًا) عالقة وليست اختيار المستخدم.
                // كان هذا سبب «لا يُفكّ» الدائم: فكٌّ فاشل ثم نافذة جديدة تحسب الحالة العالقة «ملك المستخدم» فلا تفكّها أبدًا.
                long sus = s.getLong(K_SUSPECT, 0L);
                boolean suspect = sus > 0L && System.currentTimeMillis() - sus < 6L * 3600000L;
                boolean stuck = (cur == ours) && (s.getBoolean(K_SET, false) || suspect);
                // لو كان المستخدم أصلًا في «المنبّهات فقط» أو «صمت تام» فلا نغيّر شيئًا ولا نستعيد شيئًا
                boolean foreign = !stuck && (cur == ours || cur == NotificationManager.INTERRUPTION_FILTER_NONE);
                int keep = (cur == NotificationManager.INTERRUPTION_FILTER_UNKNOWN || stuck)
                        ? NotificationManager.INTERRUPTION_FILTER_ALL : cur;
                s.edit().putInt(K_PREV, keep).putBoolean(K_FOREIGN, foreign).remove(K_SUSPECT).commit();
                try {
                    AudioManager am0 = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                    if (am0 != null) s.edit().putInt(K_RINGER, am0.getRingerMode()).commit();
                } catch (Throwable ignored) {
                }
                if (stuck) log(c, "كان الهاتف عالقًا في الصمت من قبل؛ سيُفكّ في نهاية هذه النافذة");
            }
            s.edit().putInt(K_OURS, ours).commit();
            if (s.getBoolean(K_FOREIGN, false)) return true;
            if (cur != ours) {
                s.edit().putBoolean(K_SET, true).commit();
                m.setInterruptionFilter(ours);
                int after = waitFilter(m, ours);
                if (after != ours) {
                    // النظام لم يُظهر الوضع المطلوب: نعيد المحاولة بعد 30 ثانية (حتى 3 مرات) ثم نقبل
                    // لأن بعض الهواتف (شاومي/سامسونج) تُرجع قراءة مختلفة رغم أن الأمر نُفّذ
                    int tr = s.getInt(K_STRIES, 0) + 1;
                    s.edit().putInt(K_STRIES, tr).commit();
                    log(c, "الأمر لم يُقرأ كما ضُبط (القراءة " + after + ") المحاولة " + tr);
                    if (tr < 3) return false;
                }
                s.edit().remove(K_STRIES).commit();
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean endNow(Context c) {
        SharedPreferences s = prefs(c);
        int prev = s.getInt(K_PREV, -1);
        boolean foreign = s.getBoolean(K_FOREIGN, false);
        if (prev == -1 || foreign) {
            clearState(s);
            return true;
        }
        try {
            if (!hasAccess(c)) {
                // لا إذن فلا فائدة من إعادة المحاولة؛ نمسح الحالة حتى لا ندور للأبد
                clearState(s);
                return false;
            }
            NotificationManager m = nm(c);
            int ours = NotificationManager.INTERRUPTION_FILTER_ALARMS;
            int tries = s.getInt(K_TRIES, 0) + 1;
            // نُرسل الأمر دائمًا ثم نتحقق، فإن لم يأخذه النظام أعدنا المحاولة
            m.setInterruptionFilter(prev);
            int cur = waitFilter(m, prev);
            if (cur == ours && tries >= 2) {
                // ما زال عالقًا بعد محاولة سابقة: نعيد «الكل» صراحةً
                m.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
                cur = waitFilter(m, NotificationManager.INTERRUPTION_FILTER_ALL);
            }
            boolean stuck = (cur == ours);
            if (!stuck) {
                restoreRinger(c, s);
                clearState(s);
                s.edit().remove(K_SUSPECT).putLong(K_LASTEND, System.currentTimeMillis()).commit();
                return true;
            }
            if (tries >= 5) {
                // استسلمنا بعد 5 محاولات لكن نتذكّر أن الحالة «عالقة» كي لا نعدّها اختيار المستخدم لاحقًا
                clearState(s);
                s.edit().putLong(K_SUSPECT, System.currentTimeMillis()).commit();
                log(c, "⚠ تعذّر فك الصمت بعد 5 محاولات؛ سنكرّر المحاولة");
                return true;
            }
            // لم يُفكّ: نُبقي الحالة ونعيد المحاولة بعد 30 ثانية (حتى 5 مرات)
            s.edit().putInt(K_TRIES, tries).commit();
            log(c, "الفك لم يثبت (المحاولة " + tries + ")");
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /* ---------------- المصالحة والمنبّه ---------------- */

    static synchronized void reconcile(Context ctx) {
        reconcile(ctx, "تطبيق");
    }

    static synchronized void reconcile(Context ctx, String why) {
        Context c = ctx.getApplicationContext();
        SharedPreferences sp = prefs(c);
        long now = System.currentTimeMillis();

        // قياس تأخر المنبّه عن موعده المقرّر (دليل على أن النظام يؤخّر التطبيق)
        long plan = sp.getLong(K_PLAN, 0L);
        if (plan > 0L && now >= plan && (W_A.equals(why) || W_B.equals(why) || W_C.equals(why))) {
            long lag = now - plan;
            if (lag > sp.getLong(K_LAGMAX, 0L)) sp.edit().putLong(K_LAGMAX, lag).commit();
            if (lag > 15000L || !W_A.equals(why)) {
                log(c, "تأخر المنبّه " + (lag / 1000L) + " ث عن موعده [" + why + "]");
            }
        }

        // منذ متى والإذن ممنوح؟ لا نحاسب على نوافذ سبقت منحه
        boolean acc = hasAccess(c);
        long since = sp.getLong(K_ACCSINCE, 0L);
        if (acc && since == 0L) sp.edit().putLong(K_ACCSINCE, now).commit();
        else if (!acc && since != 0L) sp.edit().remove(K_ACCSINCE).commit();

        long[] w = current(sp, now);
        boolean active = sp.getBoolean(K_ACTIVE, false);
        boolean stale = sp.getInt(K_PREV, -1) != -1;   // حالة محفوظة لم تُفكّ (مثلًا بعد فشل سابق)
        boolean retry = false;
        if (w != null) {
            long lastWs = sp.getLong(K_LASTWS, -1L);
            if (!active && lastWs != w[0]) {
                // داخل نافذة: نفعّل مرة واحدة فقط لكل نافذة (فإن ألغاه المستخدم يدويًا لا نعيده)
                if (startNow(c)) {
                    sp.edit().putBoolean(K_ACTIVE, true).putLong(K_LASTWS, w[0]).commit();
                    markDone(sp, w[0]);
                    long late = now - w[0];
                    log(c, "بدأ الصمت: " + windowName(sp, w[0]) + (late > 20000L ? (" (متأخر " + (late / 1000L) + " ث)") : "") + " [" + why + "]");
                    announce(c, sp, w[0], true, sp.getBoolean(K_FOREIGN, false));
                } else {
                    retry = hasAccess(c);   // فشل عابر: نعيد المحاولة بعد قليل داخل النافذة نفسها
                    log(c, "تعذّر البدء" + (retry ? "؛ إعادة بعد 30 ث" : " (لا إذن)") + " [" + why + "]");
                }
            } else if (active && lastWs != w[0]) {
                // بدأت نافذة جديدة والصمت قائم من سابقتها (فاتنا فكّها): نكمل ونفكّ في نهاية الجديدة
                sp.edit().putLong(K_LASTWS, w[0]).commit();
                markDone(sp, w[0]);
                log(c, "بدأت نافذة جديدة والصمت قائم من السابقة [" + why + "]");
            }
        } else if (active || stale) {
            // خارج أي نافذة: نفكّ، ولو لم يكن «نشطًا» لكن بقيت حالة محفوظة (كان هذا سبب بقاء الهاتف صامتًا)
            boolean foreignNow = sp.getBoolean(K_FOREIGN, false);
            long lastWs = sp.getLong(K_LASTWS, -1L);
            if (endNow(c)) {
                sp.edit().putBoolean(K_ACTIVE, false).commit();
                log(c, "انتهى الصمت وعاد الوضع [" + why + "]");
                if (active) announce(c, sp, lastWs, false, foreignNow);
            } else {
                retry = hasAccess(c);
            }
        } else {
            // لا نافذة ولا حالة محفوظة: نتحقق من «عالق» سابق (فكٌّ فشل قبل قليل) ونحاول مجددًا
            long sus = sp.getLong(K_SUSPECT, 0L);
            long lend = sp.getLong(K_LASTEND, 0L);
            if (lend > 0L && acc && now - lend < 15L * 60000L) {
                // تحقق بعد الفك: إن عاد النظام إلى «المنبّهات فقط» خلال 15 دقيقة من فكّنا فهو عالق، نفكّه مرة أخرى
                NotificationManager m2 = nm(c);
                if (m2.getCurrentInterruptionFilter() == NotificationManager.INTERRUPTION_FILTER_ALARMS) {
                    m2.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
                    waitFilter(m2, NotificationManager.INTERRUPTION_FILTER_ALL);
                    restoreRinger(c, sp);
                    log(c, "تحقق بعد الفك: كان الهاتف عاد صامتًا فأُعيد فكّه [" + why + "]");
                    retry = true;
                }
            }
            if (sus > 0L && acc) {
                NotificationManager m = nm(c);
                if (m.getCurrentInterruptionFilter() == NotificationManager.INTERRUPTION_FILTER_ALARMS) {
                    m.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
                    int cur = waitFilter(m, NotificationManager.INTERRUPTION_FILTER_ALL);
                    if (cur != NotificationManager.INTERRUPTION_FILTER_ALARMS) {
                        sp.edit().remove(K_SUSPECT).commit();
                        log(c, "تم فك الصمت العالق [" + why + "]");
                    } else if (now - sus < 30L * 60000L) {
                        retry = true;
                    }
                } else {
                    sp.edit().remove(K_SUSPECT).commit();
                }
            }
        }

        detectMissed(c, sp, now);
        boolean busy = sp.getBoolean(K_ACTIVE, false) || sp.getInt(K_PREV, -1) != -1;
        arm(c, sp, now, retry, busy);
    }

    /** نافذة انتهى وقتها دون أن تُفعَّل (والإذن ممنوح) ← نسجّلها لنبلّغ المستخدم بسبب محتمل */
    private static void detectMissed(Context c, SharedPreferences sp, long now) {
        try {
            if (!hasAccess(c)) return;
            long upto = sp.getLong(K_MISS_UPTO, 0L);
            long top = upto;
            long accSince = sp.getLong(K_ACCSINCE, now);
            int found = 0;
            String lastName = null;
            JSONArray a = windows(sp);
            for (int i = 0; i < a.length(); i++) {
                JSONArray w = a.optJSONArray(i);
                if (w == null) continue;
                long s = w.optLong(0, 0L);
                long e = w.optLong(1, 0L);
                if (e <= upto || e > now - 5000L) continue;
                if (e > top) top = e;
                if (e < now - 12L * 3600000L) continue;   // قديمة جدًا: لا نبلّغ عنها
                if (s < accSince) continue;               // سبقت منح الإذن
                if (!isDone(sp, s)) {
                    found++;
                    lastName = windowName(sp, s);
                }
            }
            SharedPreferences.Editor ed = sp.edit();
            if (top != upto) ed.putLong(K_MISS_UPTO, top);
            if (found > 0) {
                ed.putInt(K_MISS_N, sp.getInt(K_MISS_N, 0) + found)
                        .putInt(K_MISS_TOT, sp.getInt(K_MISS_TOT, 0) + found)
                        .putString(K_MISS_LAST, lastName);
            }
            ed.commit();
            if (found > 0) log(c, "⚠ فاتت نافذة صمت لم تُفعَّل: " + lastName);
        } catch (Throwable ignored) {
        }
    }

    private static PendingIntent showIntent(Context c) {
        Intent i = new Intent(c, MainActivity.class);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) fl |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(c, REQ_TICK + 1, i, fl);
    }

    /** منبّه الساعة: دقيق إلى الثانية ويعمل في Doze ولا يحتاج إذن «المنبّهات الدقيقة» */
    private static void setClock(AlarmManager am, Context c, long at, PendingIntent pi) {
        try {
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showIntent(c)), pi);
        } catch (Throwable t) {
            setExactSafe(am, at, pi);
        }
    }

    private static void setExactSafe(AlarmManager am, long at, PendingIntent pi) {
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Throwable t) {
            try {
                am.set(AlarmManager.RTC_WAKEUP, at, pi);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void setIdleSafe(AlarmManager am, long at, PendingIntent pi) {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * تسليح الحدّ القادم بثلاث طبقات، وأيّها استيقظ أولًا صالح الحالة (المصالحة آمنة التكرار):
     *   أ) منبّه الساعة عند الحدّ تمامًا (الأدق والأقوى ضد Doze)
     *   ب) منبّه دقيق احتياطي بعده بـ25 ثانية
     *   ج) منبّه احتياطي ثانٍ بعده بدقيقة ونصف
     * وحارس يفحص كل دقيقتين ما دام الصمت قائمًا (فإن ضاع منبّه الفك أُصلح خلال دقيقتين لا بقاء الهاتف صامتًا)،
     * وكل 5 دقائق في العشرين دقيقة التي تسبق بداية النافذة.
     */
    private static void arm(Context c, SharedPreferences sp, long now, boolean retry, boolean busy) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pa = tickIntent(c, REQ_TICK, "a");
        PendingIntent pb = tickIntent(c, REQ_TICK2, "b");
        PendingIntent pc = tickIntent(c, REQ_TICK3, "c");
        PendingIntent pg = tickIntent(c, REQ_GUARD, "g");
        try {
            am.cancel(pa);
            am.cancel(pb);
            am.cancel(pc);
            am.cancel(pg);
        } catch (Throwable ignored) {
        }
        long next = nextBoundary(sp, now);
        sp.edit().putLong(K_PLAN, next > 0L ? next : 0L).commit();
        if (next > 0L) {
            long at = next + 300L;   // بعد الحدّ بجزء من الثانية ليكون now >= الحدّ عند الاستيقاظ
            setClock(am, c, at, pa);
            setExactSafe(am, at + 25000L, pb);
            setIdleSafe(am, at + 90000L, pc);
        }
        if (retry) {
            setExactSafe(am, now + 30000L, pg);
        } else if (busy) {
            setIdleSafe(am, now + 120000L, pg);
        } else if (now - sp.getLong(K_LASTEND, 0L) < 15L * 60000L) {
            setExactSafe(am, now + 60000L, pg);
        } else if (next > 0L && next - now <= 20L * 60000L) {
            setIdleSafe(am, now + 300000L, pg);
        }
    }

    /* ---------------- واجهة الصفحة ---------------- */

    @JavascriptInterface
    public boolean has() {
        return hasAccess(ctx);
    }

    @JavascriptInterface
    public boolean ask() {
        try {
            Intent i = new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @JavascriptInterface
    public boolean schedule(String json) {
        try {
            JSONArray a = new JSONArray(json == null ? "[]" : json);
            SharedPreferences sp = prefs(ctx);
            long now = System.currentTimeMillis();
            java.util.HashSet<Long> old = new java.util.HashSet<Long>();
            JSONArray o = windows(sp);
            for (int i = 0; i < o.length(); i++) {
                JSONArray w = o.optJSONArray(i);
                if (w != null) old.add(w.optLong(0, 0L));
            }
            sp.edit().putString(K_WIN, a.toString()).commit();
            // نافذة جديدة انتهت أصلًا لحظة وصول الجدولة ليست «فائتة»
            for (int i = 0; i < a.length(); i++) {
                JSONArray w = a.optJSONArray(i);
                if (w == null) continue;
                long st = w.optLong(0, 0L);
                long en = w.optLong(1, 0L);
                if (en <= now && !old.contains(st)) markDone(sp, st);
            }
            log(ctx, "وصلت الجدولة: " + a.length() + " نافذة");
            reconcile(ctx, "جدولة");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @JavascriptInterface
    public void reconcile() {
        try {
            reconcile(ctx, "تطبيق");
        } catch (Throwable ignored) {
        }
    }

    /** «فك الصمت الآن»: يعيد الصوت فورًا ويمسح أي حالة عالقة (للطوارئ إن علق الهاتف في الصمت) */
    @JavascriptInterface
    public boolean release() {
        try {
            prefs(ctx).edit().remove(K_PREV).remove(K_OURS).remove(K_FOREIGN).remove(K_TRIES).remove(K_SET)
                    .remove(K_SUSPECT).remove(K_STRIES).putBoolean(K_ACTIVE, false).commit();
            if (!hasAccess(ctx)) return false;
            nm(ctx).setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
            log(ctx, "فك يدوي من المستخدم");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** «نافذة فاتت»: نص «العدد|الاسم» أو فارغ إن لم يفت شيء منذ آخر إبلاغ */
    @JavascriptInterface
    public String missedInfo() {
        try {
            SharedPreferences sp = prefs(ctx);
            int n = sp.getInt(K_MISS_N, 0);
            if (n <= 0) return "";
            return n + "|" + sp.getString(K_MISS_LAST, "الصلاة");
        } catch (Throwable t) {
            return "";
        }
    }

    @JavascriptInterface
    public void ackMissed() {
        try {
            prefs(ctx).edit().putInt(K_MISS_N, 0).commit();
        } catch (Throwable ignored) {
        }
    }

    /** نص تشخيصي عن حالة الجدولة مع آخر الأحداث */
    @JavascriptInterface
    public String status() {
        StringBuilder sb = new StringBuilder();
        try {
            SharedPreferences sp = prefs(ctx);
            long now = System.currentTimeMillis();
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US);
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            boolean exact = Build.VERSION.SDK_INT < 31 || (am != null && am.canScheduleExactAlarms());
            sb.append("إذن عدم الإزعاج: ").append(hasAccess(ctx) ? "ممنوح" : "غير ممنوح").append("\n");
            sb.append("المنبّهات الدقيقة: ").append(exact ? "مسموحة" : "غير مسموحة (نعتمد منبّه الساعة)").append("\n");
            try {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                boolean ig = Build.VERSION.SDK_INT >= 23 && pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
                sb.append("الاستثناء من توفير البطارية: ").append(ig ? "ممنوح" : "غير ممنوح (قد يؤخّر النظام التطبيق)").append("\n");
            } catch (Throwable ignored) {
            }
            sb.append("وضع الهاتف الآن (رقم): ").append(hasAccess(ctx) ? nm(ctx).getCurrentInterruptionFilter() : -1).append("\n");
            sb.append("نشط: ").append(sp.getBoolean(K_ACTIVE, false)).append(" | محفوظ سابقًا: ").append(sp.getInt(K_PREV, -1)).append("\n");
            sb.append("عدد نوافذ الصمت المجدولة: ").append(windows(sp).length()).append("\n");
            long nb = nextBoundary(sp, now);
            sb.append("أقرب حدّ قادم: ").append(nb > 0 ? f.format(new java.util.Date(nb)) : "لا يوجد").append("\n");
            sb.append("أكبر تأخر مسجّل للمنبّه: ").append(sp.getLong(K_LAGMAX, 0L) / 1000L).append(" ث\n");
            sb.append("نوافذ فاتت ولم تُفعَّل: ").append(sp.getInt(K_MISS_TOT, 0)).append("\n");
            sb.append("الآن: ").append(f.format(new java.util.Date(now)));
            String lg = sp.getString(K_LOG, "");
            if (lg.length() > 0) {
                String[] p = lg.split("\n");
                sb.append("\n\n— آخر الأحداث —");
                for (int i = Math.max(0, p.length - 14); i < p.length; i++) sb.append("\n").append(p[i]);
            }
        } catch (Throwable t) {
            sb.append("خطأ: ").append(t);
        }
        return sb.toString();
    }

    /** للتجربة اليدوية فقط (زر «جرّب») */
    @JavascriptInterface
    public boolean start() {
        return startNow(ctx);
    }

    @JavascriptInterface
    public boolean end() {
        return endNow(ctx);
    }
}
