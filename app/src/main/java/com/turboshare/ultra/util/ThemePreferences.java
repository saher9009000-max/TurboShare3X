package com.turboshare.ultra.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.appcompat.app.AppCompatDelegate;

import java.util.UUID;

/**
 * إدارة الوضع الليلي (Dark Mode) الفوري وإعدادات محرك النقل المتوازي الفائق السرعة.
 */
public final class ThemePreferences {

    private static final String PREFS_NAME = "turboshare_3x_prefs";
    private static final String KEY_DARK_MODE = "dark_mode_enabled";
    private static final String KEY_DEVICE_ID = "unique_device_id";
    private static final String KEY_DEVICE_NICKNAME = "device_nickname";
    private static final String KEY_PARALLEL_STREAMS = "parallel_streams_count";
    private static final String KEY_CHUNK_SIZE_MB = "stripe_chunk_size_mb";
    private static final String KEY_LOW_LATENCY_WIFI = "low_latency_wifi_lock";

    private ThemePreferences() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isDarkModeEnabled(Context context) {
        return prefs(context).getBoolean(KEY_DARK_MODE, true);
    }

    public static void setDarkModeEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_DARK_MODE, enabled).apply();
        applyThemeMode(enabled);
    }

    public static boolean toggleDarkMode(Context context) {
        boolean next = !isDarkModeEnabled(context);
        setDarkModeEnabled(context, next);
        return next;
    }

    public static void applySavedTheme(Context context) {
        applyThemeMode(isDarkModeEnabled(context));
    }

    private static void applyThemeMode(boolean dark) {
        AppCompatDelegate.setDefaultNightMode(
                dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO
        );
    }

    public static String getDeviceId(Context context) {
        SharedPreferences sp = prefs(context);
        String id = sp.getString(KEY_DEVICE_ID, null);
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString().substring(0, 8);
            sp.edit().putString(KEY_DEVICE_ID, id).apply();
        }
        return id;
    }

    public static String getDeviceNickname(Context context) {
        String defaultName = Build.MANUFACTURER + " " + Build.MODEL;
        String saved = prefs(context).getString(KEY_DEVICE_NICKNAME, defaultName);
        return (saved == null || saved.trim().isEmpty()) ? defaultName : saved.trim();
    }

    public static void setDeviceNickname(Context context, String nickname) {
        if (nickname != null && !nickname.trim().isEmpty()) {
            prefs(context).edit().putString(KEY_DEVICE_NICKNAME, nickname.trim()).apply();
        }
    }

    public static int getParallelStreamsCount(Context context) {
        int count = prefs(context).getInt(KEY_PARALLEL_STREAMS, 6);
        return Math.max(2, Math.min(8, count));
    }

    public static void setParallelStreamsCount(Context context, int count) {
        prefs(context).edit().putInt(KEY_PARALLEL_STREAMS, Math.max(2, Math.min(8, count))).apply();
    }

    public static int getChunkSizeMb(Context context) {
        int mb = prefs(context).getInt(KEY_CHUNK_SIZE_MB, 4);
        return Math.max(1, Math.min(8, mb));
    }

    public static void setChunkSizeMb(Context context, int mb) {
        prefs(context).edit().putInt(KEY_CHUNK_SIZE_MB, Math.max(1, Math.min(8, mb))).apply();
    }

    public static boolean isLowLatencyWifiEnabled(Context context) {
        return prefs(context).getBoolean(KEY_LOW_LATENCY_WIFI, true);
    }

    public static void setLowLatencyWifiEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_LOW_LATENCY_WIFI, enabled).apply();
    }
}
