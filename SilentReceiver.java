package com.zadalmuslim.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * يستقبل منبّهات بداية/نهاية الصمت (الأساسي والاحتياطيّان والحارس)، وكذلك إعادة تشغيل الهاتف وتحديث التطبيق
 * وتغيّر الوقت أو المنطقة الزمنية أو إذن المنبّهات الدقيقة، ثم يصالح الحالة ويضبط المنبّه التالي.
 * يعمل العمل في خيط مستقل مع goAsync كي لا يُحجب الخيط الرئيسي أثناء انتظار تأكيد النظام لوضع «عدم الإزعاج».
 */
public class SilentReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(final Context context, Intent intent) {
        final String why = AndroidSilent.whyFor(intent != null ? intent.getAction() : null,
                intent != null ? intent.getStringExtra("k") : null);
        PendingResult pr = null;
        try {
            pr = goAsync();
        } catch (Throwable ignored) {
        }
        final PendingResult fpr = pr;
        if (fpr == null) {
            try {
                AndroidSilent.reconcile(context, why);
            } catch (Throwable ignored) {
            }
            return;
        }
        try {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        AndroidSilent.reconcile(context, why);
                    } catch (Throwable ignored) {
                    } finally {
                        try {
                            fpr.finish();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }).start();
        } catch (Throwable t) {
            try {
                AndroidSilent.reconcile(context, why);
            } catch (Throwable ignored) {
            }
            try {
                fpr.finish();
            } catch (Throwable ignored) {
            }
        }
    }
}
