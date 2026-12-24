package com.turboshare.ultra.engine;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.turboshare.ultra.R;
import com.turboshare.ultra.TurboShareApp;
import com.turboshare.ultra.model.DiscoveredPeer;
import com.turboshare.ultra.model.ShareableItem;
import com.turboshare.ultra.ui.TransferSessionActivity;
import com.turboshare.ultra.util.FileFormatUtils;
import com.turboshare.ultra.util.ThemePreferences;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * خدمة المقدمة (Foreground Service) لنقل واستقبال الملفات الكبيرة والتطبيقات بأقصى تردد لبطاقة Wi-Fi
 * مع قفل WIFI_MODE_FULL_LOW_LATENCY ومنع خمول المعالج أثناء النقل.
 */
public class TurboTransferService extends Service
        implements ParallelZeroCopyEngine.TransferTelemetryListener {

    private static final int NOTIF_ID = 9301;

    public class LocalBinder extends Binder {
        public TurboTransferService getService() {
            return TurboTransferService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final ExecutorService sendExecutor = Executors.newSingleThreadExecutor();

    private ParallelZeroCopyEngine transferEngine;
    private PeerDiscoveryManager discoveryManager;
    private WifiManager.WifiLock wifiLock;
    private PowerManager.WakeLock cpuWakeLock;

    private volatile ParallelZeroCopyEngine.TransferTelemetryListener uiTelemetryListener;

    @Override
    public void onCreate() {
        super.onCreate();
        transferEngine = new ParallelZeroCopyEngine(this);
        transferEngine.setTelemetryListener(this);
        transferEngine.startReceiverServers();

        discoveryManager = new PeerDiscoveryManager(this);
        discoveryManager.startRadar();

        acquireRadioPerformanceLocks();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification notif = buildStatusNotification(
                "رادار توربو شير 3X نشط",
                "جاهز لإرسال واستقبال الملفات عبر القنوات المتوازية"
        );
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, notif);
        }
        return START_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    public void setUiTelemetryListener(ParallelZeroCopyEngine.TransferTelemetryListener listener) {
        this.uiTelemetryListener = listener;
    }

    public void setPeerListListener(PeerDiscoveryManager.PeerListListener listener) {
        if (discoveryManager != null) {
            discoveryManager.setPeerListListener(listener);
            if (listener != null) {
                listener.onPeersUpdated(discoveryManager.getActivePeersSnapshot());
            }
        }
    }

    public List<DiscoveredPeer> getDiscoveredPeers() {
        return discoveryManager != null ? discoveryManager.getActivePeersSnapshot() : java.util.Collections.emptyList();
    }

    public void startOutgoingBatch(String peerIp, int controlPort, List<ShareableItem> items) {
        sendExecutor.execute(() -> transferEngine.sendBatchToPeer(peerIp, controlPort, items));
    }

    public void cancelCurrentSession() {
        if (transferEngine != null) {
            transferEngine.cancelCurrentTransfer();
        }
    }

    // ==================== ترحيل قياسات السرعة الحية للواجهة والإشعار ====================

    @Override
    public void onSessionStarted(String peerName, boolean isSending, int totalFiles, long totalBytes, int activeStreams) {
        updateNotification(
                (isSending ? "إرسال 3X إلى " : "استلام 3X من ") + peerName,
                "عدد الملفات: " + totalFiles + " • الحجم: " + FileFormatUtils.formatSize(totalBytes)
                        + " (" + activeStreams + " قنوات)"
        );
        ParallelZeroCopyEngine.TransferTelemetryListener ui = uiTelemetryListener;
        if (ui != null) {
            ui.onSessionStarted(peerName, isSending, totalFiles, totalBytes, activeStreams);
        }
    }

    @Override
    public void onLiveTelemetry(
            String currentFileName,
            int currentFileIndex,
            int totalFiles,
            long transferredBytes,
            long totalBytes,
            long currentSpeedBps,
            long peakSpeedBps,
            int[] perChannelPercent
    ) {
        int overallPct = totalBytes > 0 ? (int) ((transferredBytes * 100L) / totalBytes) : 0;
        updateNotification(
                FileFormatUtils.formatSpeed(currentSpeedBps) + " • " + overallPct + "%",
                currentFileName + " (" + currentFileIndex + "/" + totalFiles + ")"
        );
        ParallelZeroCopyEngine.TransferTelemetryListener ui = uiTelemetryListener;
        if (ui != null) {
            ui.onLiveTelemetry(
                    currentFileName,
                    currentFileIndex,
                    totalFiles,
                    transferredBytes,
                    totalBytes,
                    currentSpeedBps,
                    peakSpeedBps,
                    perChannelPercent
            );
        }
    }

    @Override
    public void onFileCompleted(String fileName, long fileSize, long avgSpeedBps, boolean isSending) {
        ParallelZeroCopyEngine.TransferTelemetryListener ui = uiTelemetryListener;
        if (ui != null) {
            ui.onFileCompleted(fileName, fileSize, avgSpeedBps, isSending);
        }
    }

    @Override
    public void onSessionCompleted(int completedFiles, long totalBytes, long peakSpeedBps) {
        updateNotification(
                "اكتمل النقل الفائق بنجاح ⚡",
                completedFiles + " ملفات (" + FileFormatUtils.formatSize(totalBytes)
                        + ") • الذروة: " + FileFormatUtils.formatSpeed(peakSpeedBps)
        );
        ParallelZeroCopyEngine.TransferTelemetryListener ui = uiTelemetryListener;
        if (ui != null) {
            ui.onSessionCompleted(completedFiles, totalBytes, peakSpeedBps);
        }
    }

    @Override
    public void onSessionError(String errorArabic) {
        updateNotification("تنبيه في جلسة النقل", errorArabic);
        ParallelZeroCopyEngine.TransferTelemetryListener ui = uiTelemetryListener;
        if (ui != null) {
            ui.onSessionError(errorArabic);
        }
    }

    @SuppressWarnings("deprecation")
    private void acquireRadioPerformanceLocks() {
        try {
            if (ThemePreferences.isLowLatencyWifiEnabled(this)) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                            ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                            : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                    wifiLock = wm.createWifiLock(mode, "TurboShare3X:UltraLowLatencyWifi");
                    wifiLock.setReferenceCounted(false);
                    wifiLock.acquire();
                }
            }
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TurboShare3X:CpuTransferLock");
                cpuWakeLock.setReferenceCounted(false);
                cpuWakeLock.acquire(30L * 60L * 1000L);
            }
        } catch (Exception ignored) {
        }
    }

    private void releaseRadioPerformanceLocks() {
        try {
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
        } catch (Exception ignored) {
        }
        try {
            if (cpuWakeLock != null && cpuWakeLock.isHeld()) {
                cpuWakeLock.release();
            }
        } catch (Exception ignored) {
        }
    }

    private void updateNotification(String title, String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildStatusNotification(title, text));
        }
    }

    private Notification buildStatusNotification(String title, String text) {
        Intent openIntent = new Intent(this, TransferSessionActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        return new NotificationCompat.Builder(this, TurboShareApp.CHANNEL_TRANSFER_ID)
                .setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    @Override
    public void onDestroy() {
        if (discoveryManager != null) {
            discoveryManager.stopRadar();
        }
        if (transferEngine != null) {
            transferEngine.stopReceiverServers();
        }
        sendExecutor.shutdownNow();
        releaseRadioPerformanceLocks();
        super.onDestroy();
    }
}
