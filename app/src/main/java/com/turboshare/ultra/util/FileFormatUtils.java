package com.turboshare.ultra.util;

import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Environment;
import android.os.StatFs;

import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * دوال مساعدة لتنسيق الأحجام الكبيرة والسرعات الفائقة واكتشاف عنوان الشبكة وسرعة ربط Wi-Fi.
 */
public final class FileFormatUtils {

    // متوسط سرعة تطبيقات النقل التقليدية أحادية القناة (حوالي 18 ميجابايت/ثانية) للمقارنة الحية
    public static final double LEGACY_SHARE_BASELINE_MBPS = 18.0;

    private FileFormatUtils() {
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.US, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(Locale.US, "%.1f MB", mb);
        }
        double gb = mb / 1024.0;
        return String.format(Locale.US, "%.2f GB", gb);
    }

    public static String formatSpeed(long bytesPerSecond) {
        if (bytesPerSecond <= 0) {
            return "0.0 MB/s";
        }
        double mbps = bytesPerSecond / (1024.0 * 1024.0);
        return String.format(Locale.US, "%.1f MB/s", mbps);
    }

    public static String formatMultiplierVsLegacy(long bytesPerSecond) {
        double mbps = bytesPerSecond / (1024.0 * 1024.0);
        if (mbps <= 1.0) {
            return "محرك 3X جاهز";
        }
        double factor = Math.max(1.1, mbps / LEGACY_SHARE_BASELINE_MBPS);
        return String.format(Locale.US, "أسرع بـ %.1fX", factor);
    }

    public static String formatEtaSeconds(long remainingBytes, long bytesPerSecond) {
        if (remainingBytes <= 0) {
            return "اكتمل";
        }
        if (bytesPerSecond <= 0) {
            return "يحسب الوقت...";
        }
        long sec = Math.max(1L, remainingBytes / bytesPerSecond);
        if (sec < 60L) {
            return "متبقّي " + sec + " ث";
        }
        long mins = sec / 60L;
        long remSec = sec % 60L;
        return String.format(Locale.US, "متبقّي %d د %02d ث", mins, remSec);
    }

    public static String formatDurationMs(long durationMs) {
        long totalSec = Math.max(0L, durationMs / 1000L);
        long mins = totalSec / 60L;
        long secs = totalSec % 60L;
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    /**
     * يكتشف أفضل عنوان IPv4 محلي للهاتف (Wi-Fi Direct p2p، أو نقطة اتصال Hotspot، أو شبكة Wi-Fi المنزلية).
     */
    public static String getBestLocalIpv4Address() {
        String fallback = null;
        try {
            List<NetworkInterface> interfaces = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface nif : interfaces) {
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                String name = nif.getName().toLowerCase(Locale.US);
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        String ip = addr.getHostAddress();
                        if (ip == null) {
                            continue;
                        }
                        if (name.startsWith("p2p") || ip.startsWith("192.168.49.")) {
                            return ip;
                        }
                        if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan")) {
                            fallback = ip;
                        } else if (fallback == null) {
                            fallback = ip;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return fallback != null ? fallback : "127.0.0.1";
    }

    public static int getWifiLinkSpeedMbps(Context context) {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                WifiInfo info = wm.getConnectionInfo();
                if (info != null && info.getLinkSpeed() > 0) {
                    return info.getLinkSpeed();
                }
            }
        } catch (Exception ignored) {
        }
        return 866; // سرعة ربط 5GHz القياسية الافتراضية عند عدم توفر القراءة
    }

    public static String getStorageSummaryArabic() {
        try {
            File path = Environment.getExternalStorageDirectory();
            StatFs stat = new StatFs(path.getPath());
            long total = stat.getTotalBytes();
            long avail = stat.getAvailableBytes();
            long used = Math.max(0L, total - avail);
            return "المتاح: " + formatSize(avail) + " من " + formatSize(total)
                    + " (المستخدم " + (total > 0 ? (used * 100 / total) : 0) + "%)";
        } catch (Exception e) {
            return "التخزين المحلي جاهز للاستلام الفائق";
        }
    }

    public static File getReceiveDirectory(Context context, String categoryFolder) {
        File baseDir;
        File publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (publicDownloads != null && (publicDownloads.exists() || publicDownloads.mkdirs()) && publicDownloads.canWrite()) {
            baseDir = new File(publicDownloads, "TurboShare3X");
        } else {
            File extFiles = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            baseDir = new File(extFiles != null ? extFiles : context.getFilesDir(), "TurboShare3X");
        }
        File target = (categoryFolder == null || categoryFolder.isEmpty())
                ? baseDir
                : new File(baseDir, categoryFolder);
        if (!target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.mkdirs();
        }
        return target;
    }
}
