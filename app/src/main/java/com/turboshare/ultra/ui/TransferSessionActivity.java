package com.turboshare.ultra.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.turboshare.ultra.R;
import com.turboshare.ultra.engine.ParallelZeroCopyEngine;
import com.turboshare.ultra.engine.PeerDiscoveryManager;
import com.turboshare.ultra.engine.SelectionBasket;
import com.turboshare.ultra.engine.TurboTransferService;
import com.turboshare.ultra.engine.WifiDirectHelper;
import com.turboshare.ultra.model.DiscoveredPeer;
import com.turboshare.ultra.model.ShareableItem;
import com.turboshare.ultra.util.FileFormatUtils;
import com.turboshare.ultra.util.ThemePreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * غرفة الرادار والعداد الحي للقنوات المتوازية (8 قنوات Zero-Copy DMA) ونقطة Wi-Fi Direct 5GHz.
 */
public class TransferSessionActivity extends AppCompatActivity
        implements ParallelZeroCopyEngine.TransferTelemetryListener,
        PeerDiscoveryManager.PeerListListener,
        DiscoveredPeerAdapter.PeerClickListener {

    private TextView tvSessionModeHeader;
    private TextView tvMyDeviceAddressBanner;
    private TextView tvDirectHotspotCredentials;

    private TextView tvLiveSpeedBig;
    private TextView tvPeakAndEta;
    private TextView tvMultiplierChip;
    private TextView tvActiveTransferFile;
    private ProgressBar progressOverallBatch;
    private LinearLayout containerChannelBars;
    private Button btnCancelTransfer;

    private TextView tvSearchingPeersHint;
    private EditText etManualTargetIp;

    private DiscoveredPeerAdapter peerAdapter;
    private WifiDirectHelper wifiDirectHelper;
    private final List<ProgressBar> channelProgressBars = new ArrayList<>();

    private TurboTransferService boundService;
    private boolean isBound = false;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            TurboTransferService.LocalBinder localBinder = (TurboTransferService.LocalBinder) service;
            boundService = localBinder.getService();
            isBound = true;
            boundService.setUiTelemetryListener(TransferSessionActivity.this);
            boundService.setPeerListListener(TransferSessionActivity.this);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            isBound = false;
            boundService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemePreferences.applySavedTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_transfer_session);

        wifiDirectHelper = new WifiDirectHelper(this);
        bindViews();
        rebuildDynamicChannelBars(ThemePreferences.getParallelStreamsCount(this));

        Intent svc = new Intent(this, TurboTransferService.class);
        ContextCompat.startForegroundService(this, svc);
        bindService(svc, serviceConnection, Context.BIND_AUTO_CREATE);
    }

    private void bindViews() {
        tvSessionModeHeader = findViewById(R.id.tvSessionModeHeader);
        tvMyDeviceAddressBanner = findViewById(R.id.tvMyDeviceAddressBanner);
        tvDirectHotspotCredentials = findViewById(R.id.tvDirectHotspotCredentials);

        tvLiveSpeedBig = findViewById(R.id.tvLiveSpeedBig);
        tvPeakAndEta = findViewById(R.id.tvPeakAndEta);
        tvMultiplierChip = findViewById(R.id.tvMultiplierChip);
        tvActiveTransferFile = findViewById(R.id.tvActiveTransferFile);
        progressOverallBatch = findViewById(R.id.progressOverallBatch);
        containerChannelBars = findViewById(R.id.containerChannelBars);
        btnCancelTransfer = findViewById(R.id.btnCancelTransfer);

        tvSearchingPeersHint = findViewById(R.id.tvSearchingPeersHint);
        etManualTargetIp = findViewById(R.id.etManualTargetIp);

        boolean sendMode = getIntent() != null && getIntent().getBooleanExtra("send_mode", false);
        int selectedCount = SelectionBasket.getInstance().getCount();
        if (sendMode && selectedCount > 0) {
            tvSessionModeHeader.setText("إرسال " + selectedCount
                    + " عنصر (" + FileFormatUtils.formatSize(SelectionBasket.getInstance().getTotalBytes()) + ") بسرعة 3X");
        } else {
            tvSessionModeHeader.setText("رادار الاستلام والإرسال الفائق 3X");
        }

        String myIp = FileFormatUtils.getBestLocalIpv4Address();
        tvMyDeviceAddressBanner.setText("عنوان جهازك على الشبكة: " + myIp
                + " • اسمك: " + ThemePreferences.getDeviceNickname(this));

        findViewById(R.id.btnCreateDirect5Ghz).setOnClickListener(v -> {
            tvDirectHotspotCredentials.setVisibility(View.VISIBLE);
            tvDirectHotspotCredentials.setText("جارٍ تهيئة نقطة اتصال Wi-Fi Direct 5GHz المباشرة...");
            wifiDirectHelper.startAutonomous5GhzGroup(new WifiDirectHelper.DirectHotspotCallback() {
                @Override
                public void onDirectGroupReady(String ssid, String passphrase, String ownerIp) {
                    runOnUiThread(() -> tvDirectHotspotCredentials.setText(
                            "✅ نقطة 5GHz المباشرة جاهزة!\nالشبكة: " + ssid
                                    + "\nكلمة المرور: " + passphrase
                                    + "\nعنوان المالك: " + ownerIp
                    ));
                }

                @Override
                public void onDirectGroupError(String reasonArabic) {
                    runOnUiThread(() -> tvDirectHotspotCredentials.setText("ℹ️ " + reasonArabic));
                }
            });
        });

        btnCancelTransfer.setOnClickListener(v -> {
            if (boundService != null) {
                boundService.cancelCurrentSession();
            }
            btnCancelTransfer.setVisibility(View.GONE);
        });

        RecyclerView rvPeers = findViewById(R.id.rvDiscoveredPeers);
        rvPeers.setLayoutManager(new LinearLayoutManager(this));
        peerAdapter = new DiscoveredPeerAdapter(this);
        rvPeers.setAdapter(peerAdapter);

        findViewById(R.id.btnSendToManualIp).setOnClickListener(v -> {
            String ip = etManualTargetIp.getText().toString().trim();
            if (ip.isEmpty()) {
                Toast.makeText(this, "أدخل عنوان IP الخاص بالهاتف المستلم أولاً", Toast.LENGTH_SHORT).show();
                return;
            }
            triggerOutgoingTransfer(ip, ParallelZeroCopyEngine.CONTROL_PORT);
        });
    }

    private void rebuildDynamicChannelBars(int count) {
        containerChannelBars.removeAllViews();
        channelProgressBars.clear();
        int safeCount = Math.max(1, Math.min(8, count));

        for (int i = 0; i < safeCount; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            rowLp.topMargin = 8;
            row.setLayoutParams(rowLp);

            TextView label = new TextView(this);
            label.setText("قناة #" + (i + 1));
            label.setTextSize(11.5f);
            label.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    130,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            label.setLayoutParams(labelLp);

            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(0);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    0,
                    16,
                    1f
            );
            bar.setLayoutParams(barLp);

            row.addView(label);
            row.addView(bar);
            containerChannelBars.addView(row);
            channelProgressBars.add(bar);
        }
    }

    @Override
    public void onSendToPeerClicked(DiscoveredPeer peer) {
        triggerOutgoingTransfer(peer.getIpAddress(), peer.getControlPort());
    }

    private void triggerOutgoingTransfer(String targetIp, int controlPort) {
        List<ShareableItem> items = SelectionBasket.getInstance().snapshotItems();
        if (items.isEmpty()) {
            Toast.makeText(
                    this,
                    "سلة الإرسال فارغة! ارجع للشاشة الرئيسية وحدد التطبيقات أو الملفات المراد إرسالها",
                    Toast.LENGTH_LONG
            ).show();
            return;
        }
        if (boundService == null) {
            Toast.makeText(this, "خدمة النقل قيد التجهيز، حاول بعد لحظة", Toast.LENGTH_SHORT).show();
            return;
        }
        boundService.startOutgoingBatch(targetIp, controlPort, items);
    }

    @Override
    public void onPeersUpdated(List<DiscoveredPeer> activePeers) {
        runOnUiThread(() -> {
            peerAdapter.submitPeers(activePeers);
            tvSearchingPeersHint.setText(activePeers.isEmpty()
                    ? "جارٍ مسح الشبكة و Wi-Fi Direct بحثاً عن هواتف فاتحة لتوربو شير 3X..."
                    : "تم العثور على " + activePeers.size() + " أجهزة جاهزة للنقل الفوري 3X:");
        });
    }

    @Override
    public void onSessionStarted(String peerName, boolean isSending, int totalFiles, long totalBytes, int activeStreams) {
        runOnUiThread(() -> {
            rebuildDynamicChannelBars(activeStreams);
            btnCancelTransfer.setVisibility(View.VISIBLE);
            progressOverallBatch.setProgress(0);
            tvActiveTransferFile.setText((isSending ? "بدء الإرسال إلى " : "بدء الاستلام من ")
                    + peerName + " (" + totalFiles + " ملفات)");
        });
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
        runOnUiThread(() -> {
            tvLiveSpeedBig.setText(FileFormatUtils.formatSpeed(currentSpeedBps));
            tvMultiplierChip.setText(FileFormatUtils.formatMultiplierVsLegacy(currentSpeedBps));

            long remaining = Math.max(0L, totalBytes - transferredBytes);
            tvPeakAndEta.setText("الذروة: " + FileFormatUtils.formatSpeed(peakSpeedBps)
                    + " • " + FileFormatUtils.formatEtaSeconds(remaining, currentSpeedBps));

            int overallPct = totalBytes > 0 ? (int) ((transferredBytes * 100L) / totalBytes) : 0;
            progressOverallBatch.setProgress(overallPct);
            tvActiveTransferFile.setText(currentFileName
                    + " (" + currentFileIndex + "/" + totalFiles + ") — "
                    + FileFormatUtils.formatSize(transferredBytes) + " / " + FileFormatUtils.formatSize(totalBytes));

            if (perChannelPercent != null) {
                for (int i = 0; i < Math.min(perChannelPercent.length, channelProgressBars.size()); i++) {
                    channelProgressBars.get(i).setProgress(perChannelPercent[i]);
                }
            }
        });
    }

    @Override
    public void onFileCompleted(String fileName, long fileSize, long avgSpeedBps, boolean isSending) {
        // يُحدَّث الإجمالي لحظياً في onLiveTelemetry و onSessionCompleted
    }

    @Override
    public void onSessionCompleted(int completedFiles, long totalBytes, long peakSpeedBps) {
        runOnUiThread(() -> {
            btnCancelTransfer.setVisibility(View.GONE);
            progressOverallBatch.setProgress(100);
            for (ProgressBar bar : channelProgressBars) {
                bar.setProgress(100);
            }
            tvLiveSpeedBig.setText(FileFormatUtils.formatSpeed(peakSpeedBps));
            tvPeakAndEta.setText("✅ اكتمل نقل " + completedFiles
                    + " ملفات (" + FileFormatUtils.formatSize(totalBytes) + ") بنجاح!");
            SelectionBasket.getInstance().clear();
            Toast.makeText(this, "اكتمل النقل الفائق 3X بنجاح!", Toast.LENGTH_LONG).show();
        });
    }

    @Override
    public void onSessionError(String errorArabic) {
        runOnUiThread(() -> {
            btnCancelTransfer.setVisibility(View.GONE);
            tvPeakAndEta.setText("⚠️ " + errorArabic);
            Toast.makeText(this, errorArabic, Toast.LENGTH_LONG).show();
        });
    }

    @Override
    protected void onDestroy() {
        if (isBound && boundService != null) {
            boundService.setUiTelemetryListener(null);
            boundService.setPeerListListener(null);
            unbindService(serviceConnection);
            isBound = false;
        }
        super.onDestroy();
    }
}
