package com.turboshare.ultra.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.turboshare.ultra.R;
import com.turboshare.ultra.engine.SelectionBasket;
import com.turboshare.ultra.engine.WebBridgeServer;
import com.turboshare.ultra.util.FileFormatUtils;
import com.turboshare.ultra.util.ThemePreferences;

/**
 * شاشة جسر المتصفح السريع لتبادل الملفات الكبيرة والتطبيقات مع أجهزة الكمبيوتر والآيفون عبر المتصفح.
 */
public class WebBridgeActivity extends AppCompatActivity {

    private static WebBridgeServer sharedBridgeServer;

    private TextView tvWebBridgeStateBadge;
    private TextView tvWebBridgeUrl;
    private TextView tvWebBridgeSharedCount;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemePreferences.applySavedTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_web_bridge);

        if (sharedBridgeServer == null) {
            sharedBridgeServer = new WebBridgeServer(getApplicationContext());
        }
        sharedBridgeServer.setEventListener((fileName, sizeBytes) -> runOnUiThread(() ->
                Toast.makeText(
                        this,
                        "📥 تم استلام الملف عبر جسر المتصفح: " + fileName
                                + " (" + FileFormatUtils.formatSize(sizeBytes) + ")",
                        Toast.LENGTH_LONG
                ).show()
        ));

        if (!sharedBridgeServer.isRunning()) {
            sharedBridgeServer.startServer();
        }

        tvWebBridgeStateBadge = findViewById(R.id.tvWebBridgeStateBadge);
        tvWebBridgeUrl = findViewById(R.id.tvWebBridgeUrl);
        tvWebBridgeSharedCount = findViewById(R.id.tvWebBridgeSharedCount);

        findViewById(R.id.btnCopyBridgeUrl).setOnClickListener(v -> {
            String url = tvWebBridgeUrl.getText().toString();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("TurboShare3X Web URL", url));
                Toast.makeText(this, "تم نسخ الرابط: " + url, Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.btnToggleBridgeServer).setOnClickListener(v -> {
            if (sharedBridgeServer.isRunning()) {
                sharedBridgeServer.stopServer();
            } else {
                sharedBridgeServer.startServer();
            }
            refreshBridgeUi();
        });

        refreshBridgeUi();
    }

    private void refreshBridgeUi() {
        String ip = FileFormatUtils.getBestLocalIpv4Address();
        String url = "http://" + ip + ":" + WebBridgeServer.WEB_BRIDGE_PORT;
        tvWebBridgeUrl.setText(url);

        boolean active = sharedBridgeServer != null && sharedBridgeServer.isRunning();
        tvWebBridgeStateBadge.setText(active ? "الخادم يعمل ونشط الآن ✅" : "الخادم متوقف مؤقتاً ⏸️");

        int count = SelectionBasket.getInstance().getCount();
        long size = SelectionBasket.getInstance().getTotalBytes();
        tvWebBridgeSharedCount.setText(
                "العناصر المحددة حالياً للتحميل من الهاتف: " + count
                        + " (" + FileFormatUtils.formatSize(size) + ")"
        );
    }
}
