package com.turboshare.ultra;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Build;

import com.turboshare.ultra.data.TransferDatabaseHelper;
import com.turboshare.ultra.util.ThemePreferences;

/**
 * تهيئة تطبيق توربو شير 3X وتطبيق الوضع الليلي/النهاري المحفوظ وإنشاء قنوات الإشعارات.
 */
public class TurboShareApp extends Application {

    public static final String CHANNEL_TRANSFER_ID = "turboshare_3x_transfer_channel";

    @Override
    public void onCreate() {
        super.onCreate();
        ThemePreferences.applySavedTheme(this);
        TransferDatabaseHelper.getInstance(this).getReadableDatabase();
        createNotificationChannels();
    }

    private void createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_TRANSFER_ID,
                    "نقل توربو شير 3X المتوازي",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("يعرض السرعة الحية وتقدم قنوات النقل المتوازية واستقبال الملفات");
            nm.createNotificationChannel(channel);
        }
    }
}
