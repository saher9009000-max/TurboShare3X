package com.turboshare.ultra.ui;

import android.os.Bundle;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;

import com.turboshare.ultra.R;
import com.turboshare.ultra.util.ThemePreferences;

/**
 * شاشة ضبط محرك النقل المتوازي (عدد قنوات TCP من 2 إلى 8، وحجم شريحة الذاكرة من 1MB إلى 8MB).
 */
public class EngineSettingsActivity extends AppCompatActivity {

    private EditText etSettingsDeviceName;
    private TextView tvStreamsCountLabel;
    private SeekBar seekParallelStreams;
    private TextView tvChunkSizeLabel;
    private SeekBar seekChunkSizeMb;
    private SwitchCompat switchLowLatencyWifi;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemePreferences.applySavedTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_engine_settings);

        etSettingsDeviceName = findViewById(R.id.etSettingsDeviceName);
        tvStreamsCountLabel = findViewById(R.id.tvStreamsCountLabel);
        seekParallelStreams = findViewById(R.id.seekParallelStreams);
        tvChunkSizeLabel = findViewById(R.id.tvChunkSizeLabel);
        seekChunkSizeMb = findViewById(R.id.seekChunkSizeMb);
        switchLowLatencyWifi = findViewById(R.id.switchLowLatencyWifi);

        etSettingsDeviceName.setText(ThemePreferences.getDeviceNickname(this));

        int currentStreams = ThemePreferences.getParallelStreamsCount(this); // 2..8
        seekParallelStreams.setProgress(currentStreams - 2);
        updateStreamsLabel(currentStreams);

        int currentChunkMb = ThemePreferences.getChunkSizeMb(this); // 1..8
        seekChunkSizeMb.setProgress(currentChunkMb - 1);
        updateChunkLabel(currentChunkMb);

        switchLowLatencyWifi.setChecked(ThemePreferences.isLowLatencyWifiEnabled(this));

        seekParallelStreams.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateStreamsLabel(progress + 2);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        seekChunkSizeMb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateChunkLabel(progress + 1);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        findViewById(R.id.btnSaveEngineSettings).setOnClickListener(v -> {
            ThemePreferences.setDeviceNickname(this, etSettingsDeviceName.getText().toString());
            ThemePreferences.setParallelStreamsCount(this, seekParallelStreams.getProgress() + 2);
            ThemePreferences.setChunkSizeMb(this, seekChunkSizeMb.getProgress() + 1);
            ThemePreferences.setLowLatencyWifiEnabled(this, switchLowLatencyWifi.isChecked());

            Toast.makeText(this, "تم حفظ إعدادات محرك السرعة المتوازي 3X بنجاح ⚡", Toast.LENGTH_SHORT).show();
            finish();
        });
    }

    private void updateStreamsLabel(int streams) {
        tvStreamsCountLabel.setText("عدد قنوات النقل المتوازية: " + streams + " قنوات TCP Zero-Copy");
    }

    private void updateChunkLabel(int mb) {
        tvChunkSizeLabel.setText("حجم الشريحة الواحدة (Stripe Size): " + mb + " MB");
    }
}
