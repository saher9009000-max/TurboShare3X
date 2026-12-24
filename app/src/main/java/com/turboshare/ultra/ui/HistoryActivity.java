package com.turboshare.ultra.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.turboshare.ultra.R;
import com.turboshare.ultra.data.DeviceContentRepository;
import com.turboshare.ultra.data.TransferDatabaseHelper;
import com.turboshare.ultra.model.TransferRecord;
import com.turboshare.ultra.util.FileFormatUtils;
import com.turboshare.ultra.util.ThemePreferences;

import java.io.File;
import java.util.List;

/**
 * شاشة سجل الملفات المستلمة والمرسلة مع إمكانية فتح الصور والأغاني وملفات PDF وتثبيت التطبيقات APK مباشرةً.
 */
public class HistoryActivity extends AppCompatActivity implements TransferHistoryAdapter.RecordOpenListener {

    private TransferDatabaseHelper db;
    private TransferHistoryAdapter adapter;
    private TextView tvHistoryAggregateStats;
    private TextView tvEmptyHistory;

    private TextView tabHistAll;
    private TextView tabHistReceived;
    private TextView tabHistSent;

    private String currentFilter = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemePreferences.applySavedTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_history);

        db = TransferDatabaseHelper.getInstance(this);
        tvHistoryAggregateStats = findViewById(R.id.tvHistoryAggregateStats);
        tvEmptyHistory = findViewById(R.id.tvEmptyHistory);

        tabHistAll = findViewById(R.id.tabHistAll);
        tabHistReceived = findViewById(R.id.tabHistReceived);
        tabHistSent = findViewById(R.id.tabHistSent);

        RecyclerView rv = findViewById(R.id.rvHistoryRecords);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new TransferHistoryAdapter(this);
        rv.setAdapter(adapter);

        tabHistAll.setOnClickListener(v -> applyFilter(null));
        tabHistReceived.setOnClickListener(v -> applyFilter(TransferRecord.DIR_RECEIVED));
        tabHistSent.setOnClickListener(v -> applyFilter(TransferRecord.DIR_SENT));

        findViewById(R.id.btnClearHistory).setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle("مسح سجل النقل")
                        .setMessage("سيتم مسح قائمة السجل فقط دون حذف الملفات المستلمة من ذاكرة الهاتف. متابعة؟")
                        .setPositiveButton("مسح السجل", (d, w) -> {
                            db.clearAllHistory();
                            reloadRecords();
                        })
                        .setNegativeButton("إلغاء", null)
                        .show());

        applyFilter(null);
    }

    private void applyFilter(String direction) {
        this.currentFilter = direction;
        tabHistAll.setBackgroundColor(direction == null ? 0x40FFFFFF : 0x1AFFFFFF);
        tabHistReceived.setBackgroundColor(TransferRecord.DIR_RECEIVED.equals(direction) ? 0x40FFFFFF : 0x1AFFFFFF);
        tabHistSent.setBackgroundColor(TransferRecord.DIR_SENT.equals(direction) ? 0x40FFFFFF : 0x1AFFFFFF);
        reloadRecords();
    }

    private void reloadRecords() {
        List<TransferRecord> records = db.getRecords(currentFilter);
        adapter.submitRecords(records);
        tvEmptyHistory.setVisibility(records.isEmpty() ? View.VISIBLE : View.GONE);

        long totalBytes = db.getTotalTransferredBytes();
        long peakBps = db.getPeakRecordedSpeedBps();
        tvHistoryAggregateStats.setText(
                "إجمالي المنقول: " + FileFormatUtils.formatSize(totalBytes)
                        + " • أعلى سرعة مسجلة: " + FileFormatUtils.formatSpeed(peakBps)
        );
    }

    @Override
    public void onOpenFileClicked(TransferRecord record) {
        try {
            File file = new File(record.getSavedPath());
            if (!file.exists()) {
                Toast.makeText(this, "الملف غير موجود في المسار المحفوظ", Toast.LENGTH_SHORT).show();
                return;
            }
            Uri uri = FileProvider.getUriForFile(
                    this,
                    getPackageName() + ".fileprovider",
                    file
            );
            String mime = DeviceContentRepository.guessMimeFromName(file.getName());
            Intent openIntent = new Intent(Intent.ACTION_VIEW);
            openIntent.setDataAndType(uri, mime);
            openIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(Intent.createChooser(openIntent, "فتح " + file.getName()));
        } catch (Exception e) {
            Toast.makeText(this, "تعذر فتح الملف: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
