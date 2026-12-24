package com.turboshare.ultra.ui;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.cardview.widget.CardView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.turboshare.ultra.R;
import com.turboshare.ultra.data.DeviceContentRepository;
import com.turboshare.ultra.data.TransferDatabaseHelper;
import com.turboshare.ultra.engine.SelectionBasket;
import com.turboshare.ultra.engine.TurboTransferService;
import com.turboshare.ultra.model.ContentCategory;
import com.turboshare.ultra.model.ShareableItem;
import com.turboshare.ultra.util.FileFormatUtils;
import com.turboshare.ultra.util.ThemePreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * الشاشة الرئيسية العصرية لتطبيق توربو شير 3X:
 * - قائمة جانبية كاملة (DrawerLayout) مع معلومات الشبكة والتخزين والسرعة القياسية.
 * - زر دارك مود (Dark Mode) فوري في الترويسة وفي القائمة الجانبية.
 * - تصفح فوري لـ: التطبيقات (APK)، الصور، الصوت والأغاني، ملفات PDF، والأحجام الكبيرة (+GB).
 * - سلة تحديد متعددة الأقسام للانطلاق الفوري إلى رادار النقل المتوازي 3X.
 */
public class MainActivity extends AppCompatActivity implements SelectionBasket.BasketChangeListener {

    private static final int REQ_MEDIA_PERMS = 501;
    private static final int REQ_PICK_LARGE_DOCS = 502;

    private DrawerLayout drawerLayout;
    private TextView tvHeaderSpeedSub;
    private ImageView ivDarkModeIcon;
    private TextView tvDarkModeLabel;
    private SwitchCompat switchDrawerDarkMode;

    private TextView tvDrawerDeviceName;
    private TextView tvDrawerIpAndWifi;
    private TextView tvDrawerStorageSummary;
    private TextView tvDrawerTotalTransferred;

    private TextView tabCatApps;
    private TextView tabCatPhotos;
    private TextView tabCatAudio;
    private TextView tabCatPdf;
    private TextView tabCatLarge;
    private TextView tabCatAllFiles;

    private EditText etSearchContent;
    private View bannerStoragePermission;
    private SwipeRefreshLayout swipeRefreshContent;
    private TextView tvEmptyCategoryState;

    private CardView cardSelectionDock;
    private TextView tvDockSelectionCount;
    private TextView tvDockSelectionSize;

    private DeviceContentRepository repository;
    private ShareableContentAdapter adapter;
    private final ExecutorService loadExecutor = Executors.newSingleThreadExecutor();

    private ContentCategory activeCategory = ContentCategory.APPS;
    private List<ShareableItem> loadedCategoryItems = new ArrayList<>();
    private boolean suppressDarkSwitchCallback = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemePreferences.applySavedTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        repository = new DeviceContentRepository(this);
        bindViews();
        startTurboBackgroundService();
        requestRequiredRuntimePermissions();
        handleIncomingExternalShareIntent(getIntent());

        SelectionBasket.getInstance().addListener(this);
        selectCategoryTab(ContentCategory.APPS);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshHeaderAndDrawerInfo();
        updateStoragePermissionBanner();
        onBasketChanged(SelectionBasket.getInstance().getCount(), SelectionBasket.getInstance().getTotalBytes());
    }

    private void bindViews() {
        drawerLayout = findViewById(R.id.drawerLayout);
        tvHeaderSpeedSub = findViewById(R.id.tvHeaderSpeedSub);
        ivDarkModeIcon = findViewById(R.id.ivDarkModeIcon);
        tvDarkModeLabel = findViewById(R.id.tvDarkModeLabel);
        switchDrawerDarkMode = findViewById(R.id.switchDrawerDarkMode);

        tvDrawerDeviceName = findViewById(R.id.tvDrawerDeviceName);
        tvDrawerIpAndWifi = findViewById(R.id.tvDrawerIpAndWifi);
        tvDrawerStorageSummary = findViewById(R.id.tvDrawerStorageSummary);
        tvDrawerTotalTransferred = findViewById(R.id.tvDrawerTotalTransferred);

        // فتح القائمة الجانبية
        findViewById(R.id.btnOpenDrawer).setOnClickListener(v ->
                drawerLayout.openDrawer(GravityCompat.START));

        // زر الدارك مود الفوري في الشريط العلوي
        findViewById(R.id.btnToggleDarkMode).setOnClickListener(v -> {
            ThemePreferences.toggleDarkMode(this);
        });

        // مفتاح الدارك مود داخل القائمة الجانبية
        syncDarkModeControls();
        switchDrawerDarkMode.setOnCheckedChangeListener((btn, isChecked) -> {
            if (!suppressDarkSwitchCallback) {
                ThemePreferences.setDarkModeEnabled(this, isChecked);
            }
        });

        // أزرار الهيرو العصرية
        findViewById(R.id.btnHeroSend).setOnClickListener(v -> {
            if (SelectionBasket.getInstance().getCount() == 0) {
                Toast.makeText(
                        this,
                        "اختر تطبيقاً أو ملفاً واحداً على الأقل من القائمة أدناه للإرسال الفائق!",
                        Toast.LENGTH_SHORT
                ).show();
            } else {
                openRadarSession(true);
            }
        });

        findViewById(R.id.btnHeroReceive).setOnClickListener(v -> openRadarSession(false));

        findViewById(R.id.btnPickAnyLargeFile).setOnClickListener(v -> launchSystemMultiFilePicker());
        findViewById(R.id.btnQuickWebBridge).setOnClickListener(v ->
                startActivity(new Intent(this, WebBridgeActivity.class)));

        // التبويبات الستة
        tabCatApps = findViewById(R.id.tabCatApps);
        tabCatPhotos = findViewById(R.id.tabCatPhotos);
        tabCatAudio = findViewById(R.id.tabCatAudio);
        tabCatPdf = findViewById(R.id.tabCatPdf);
        tabCatLarge = findViewById(R.id.tabCatLarge);
        tabCatAllFiles = findViewById(R.id.tabCatAllFiles);

        tabCatApps.setOnClickListener(v -> selectCategoryTab(ContentCategory.APPS));
        tabCatPhotos.setOnClickListener(v -> selectCategoryTab(ContentCategory.PHOTOS));
        tabCatAudio.setOnClickListener(v -> selectCategoryTab(ContentCategory.AUDIO));
        tabCatPdf.setOnClickListener(v -> selectCategoryTab(ContentCategory.PDF));
        tabCatLarge.setOnClickListener(v -> selectCategoryTab(ContentCategory.LARGE_FILES));
        tabCatAllFiles.setOnClickListener(v -> selectCategoryTab(ContentCategory.ALL_FILES));

        // البحث وتحديد الكل
        etSearchContent = findViewById(R.id.etSearchContent);
        etSearchContent.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                applySearchFilter();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        findViewById(R.id.btnSelectAllVisible).setOnClickListener(v -> {
            List<ShareableItem> current = adapter.getCurrentItems();
            if (!current.isEmpty()) {
                SelectionBasket.getInstance().selectAll(current);
                adapter.notifyDataSetChanged();
            }
        });

        bannerStoragePermission = findViewById(R.id.bannerStoragePermission);
        findViewById(R.id.btnGrantAllFilesAccess).setOnClickListener(v -> requestManageAllFilesPermission());

        swipeRefreshContent = findViewById(R.id.swipeRefreshContent);
        swipeRefreshContent.setOnRefreshListener(this::reloadActiveCategoryAsync);
        tvEmptyCategoryState = findViewById(R.id.tvEmptyCategoryState);

        RecyclerView rv = findViewById(R.id.rvShareableItems);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ShareableContentAdapter(repository, (item, isSelected) -> {
            // التحديث يتم عبر مستمع السلة المركزي
        });
        rv.setAdapter(adapter);

        // الشريط العائم السفلي
        cardSelectionDock = findViewById(R.id.cardSelectionDock);
        tvDockSelectionCount = findViewById(R.id.tvDockSelectionCount);
        tvDockSelectionSize = findViewById(R.id.tvDockSelectionSize);

        findViewById(R.id.btnDockClear).setOnClickListener(v -> {
            SelectionBasket.getInstance().clear();
            adapter.notifyDataSetChanged();
        });
        findViewById(R.id.btnDockSendNow).setOnClickListener(v -> openRadarSession(true));

        // أزرار القائمة الجانبية
        findViewById(R.id.navItemHome).setOnClickListener(v -> drawerLayout.closeDrawers());
        findViewById(R.id.navItemRadar).setOnClickListener(v -> {
            drawerLayout.closeDrawers();
            openRadarSession(SelectionBasket.getInstance().getCount() > 0);
        });
        findViewById(R.id.navItemHistory).setOnClickListener(v -> {
            drawerLayout.closeDrawers();
            startActivity(new Intent(this, HistoryActivity.class));
        });
        findViewById(R.id.navItemWebBridge).setOnClickListener(v -> {
            drawerLayout.closeDrawers();
            startActivity(new Intent(this, WebBridgeActivity.class));
        });
        findViewById(R.id.navItemEngineSettings).setOnClickListener(v -> {
            drawerLayout.closeDrawers();
            startActivity(new Intent(this, EngineSettingsActivity.class));
        });
    }

    private void syncDarkModeControls() {
        boolean dark = ThemePreferences.isDarkModeEnabled(this);
        suppressDarkSwitchCallback = true;
        switchDrawerDarkMode.setChecked(dark);
        suppressDarkSwitchCallback = false;

        ivDarkModeIcon.setImageResource(dark ? R.drawable.ic_light_mode : R.drawable.ic_dark_mode);
        tvDarkModeLabel.setText(dark ? "وضع نهاري" : "دارك مود");
    }

    private void refreshHeaderAndDrawerInfo() {
        syncDarkModeControls();
        int streams = ThemePreferences.getParallelStreamsCount(this);
        int chunkMb = ThemePreferences.getChunkSizeMb(this);
        String ip = FileFormatUtils.getBestLocalIpv4Address();
        int linkMbps = FileFormatUtils.getWifiLinkSpeedMbps(this);

        tvHeaderSpeedSub.setText(streams + " قنوات متوازية (" + chunkMb + "MB) • " + ip);
        tvDrawerDeviceName.setText("📱 " + ThemePreferences.getDeviceNickname(this));
        tvDrawerIpAndWifi.setText("الشبكة: " + ip + " • سرعة الربط: " + linkMbps + " Mbps");
        tvDrawerStorageSummary.setText(FileFormatUtils.getStorageSummaryArabic());

        TransferDatabaseHelper db = TransferDatabaseHelper.getInstance(this);
        long totalBytes = db.getTotalTransferredBytes();
        long peakSpeed = db.getPeakRecordedSpeedBps();
        tvDrawerTotalTransferred.setText(
                "المنقول: " + FileFormatUtils.formatSize(totalBytes)
                        + " • أعلى سرعة: " + FileFormatUtils.formatSpeed(peakSpeed)
        );
    }

    private void selectCategoryTab(ContentCategory category) {
        this.activeCategory = category;
        styleTabPill(tabCatApps, category == ContentCategory.APPS);
        styleTabPill(tabCatPhotos, category == ContentCategory.PHOTOS);
        styleTabPill(tabCatAudio, category == ContentCategory.AUDIO);
        styleTabPill(tabCatPdf, category == ContentCategory.PDF);
        styleTabPill(tabCatLarge, category == ContentCategory.LARGE_FILES);
        styleTabPill(tabCatAllFiles, category == ContentCategory.ALL_FILES);

        updateStoragePermissionBanner();
        reloadActiveCategoryAsync();
    }

    private void styleTabPill(TextView tab, boolean selected) {
        if (selected) {
            tab.setBackgroundResource(R.drawable.bg_btn_send_turbo);
            tab.setTextColor(0xFFFFFFFF);
        } else {
            tab.setBackgroundResource(R.drawable.bg_surface_pill);
            tab.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        }
    }

    private void reloadActiveCategoryAsync() {
        swipeRefreshContent.setRefreshing(true);
        final ContentCategory targetCat = this.activeCategory;
        loadExecutor.execute(() -> {
            List<ShareableItem> items = repository.loadCategory(targetCat);
            runOnUiThread(() -> {
                if (targetCat == activeCategory) {
                    loadedCategoryItems = items;
                    applySearchFilter();
                    swipeRefreshContent.setRefreshing(false);
                }
            });
        });
    }

    private void applySearchFilter() {
        String query = etSearchContent.getText() != null
                ? etSearchContent.getText().toString().trim().toLowerCase(Locale.US)
                : "";
        List<ShareableItem> filtered;
        if (query.isEmpty()) {
            filtered = new ArrayList<>(loadedCategoryItems);
        } else {
            filtered = new ArrayList<>();
            for (ShareableItem item : loadedCategoryItems) {
                if (item.getTitle().toLowerCase(Locale.US).contains(query)
                        || item.getSubtitle().toLowerCase(Locale.US).contains(query)
                        || item.getFileName().toLowerCase(Locale.US).contains(query)) {
                    filtered.add(item);
                }
            }
        }
        adapter.submitList(filtered);
        tvEmptyCategoryState.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onBasketChanged(int count, long totalBytes) {
        runOnUiThread(() -> {
            if (count <= 0) {
                cardSelectionDock.setVisibility(View.GONE);
            } else {
                cardSelectionDock.setVisibility(View.VISIBLE);
                int streams = ThemePreferences.getParallelStreamsCount(this);
                tvDockSelectionCount.setText("تم تحديد " + count + " عنصر للنقل الفائق");
                tvDockSelectionSize.setText("الإجمالي: " + FileFormatUtils.formatSize(totalBytes)
                        + " • عبر " + streams + " قنوات متوازية");
            }
        });
    }

    private void openRadarSession(boolean sendMode) {
        Intent intent = new Intent(this, TransferSessionActivity.class);
        intent.putExtra("send_mode", sendMode);
        startActivity(intent);
    }

    @SuppressWarnings("deprecation")
    private void launchSystemMultiFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_PICK_LARGE_DOCS);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_LARGE_DOCS && resultCode == RESULT_OK && data != null) {
            int added = 0;
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri uri = clip.getItemAt(i).getUri();
                    ShareableItem item = repository.resolveFromDocumentUri(uri);
                    if (item != null) {
                        SelectionBasket.getInstance().addItem(item);
                        added++;
                    }
                }
            } else if (data.getData() != null) {
                ShareableItem item = repository.resolveFromDocumentUri(data.getData());
                if (item != null) {
                    SelectionBasket.getInstance().addItem(item);
                    added++;
                }
            }
            if (added > 0) {
                Toast.makeText(this, "تمت إضافة " + added + " ملفات إلى سلة النقل الفائق 3X", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void handleIncomingExternalShareIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) {
                ShareableItem item = repository.resolveFromDocumentUri(uri);
                if (item != null) {
                    SelectionBasket.getInstance().addItem(item);
                    openRadarSession(true);
                }
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (uris != null && !uris.isEmpty()) {
                for (Uri u : uris) {
                    ShareableItem item = repository.resolveFromDocumentUri(u);
                    if (item != null) {
                        SelectionBasket.getInstance().addItem(item);
                    }
                }
                openRadarSession(true);
            }
        }
    }

    private void startTurboBackgroundService() {
        Intent svc = new Intent(this, TurboTransferService.class);
        ContextCompat.startForegroundService(this, svc);
    }

    private void updateStoragePermissionBanner() {
        boolean needsAllFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && !Environment.isExternalStorageManager()
                && (activeCategory == ContentCategory.PDF
                || activeCategory == ContentCategory.LARGE_FILES
                || activeCategory == ContentCategory.ALL_FILES);
        bannerStoragePermission.setVisibility(needsAllFiles ? View.VISIBLE : View.GONE);
    }

    private void requestManageAllFilesPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        }
    }

    private void requestRequiredRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            addPermIfMissing(needed, Manifest.permission.READ_MEDIA_IMAGES);
            addPermIfMissing(needed, Manifest.permission.READ_MEDIA_AUDIO);
            addPermIfMissing(needed, Manifest.permission.READ_MEDIA_VIDEO);
            addPermIfMissing(needed, Manifest.permission.NEARBY_WIFI_DEVICES);
            addPermIfMissing(needed, Manifest.permission.POST_NOTIFICATIONS);
        } else {
            addPermIfMissing(needed, Manifest.permission.READ_EXTERNAL_STORAGE);
            addPermIfMissing(needed, Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (!needed.isEmpty()) {
            ActivityCompat.requestPermissions(
                    this,
                    needed.toArray(new String[0]),
                    REQ_MEDIA_PERMS
            );
        }
    }

    private void addPermIfMissing(List<String> list, String perm) {
        if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
            list.add(perm);
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            @NonNull String[] permissions,
            @NonNull int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MEDIA_PERMS) {
            reloadActiveCategoryAsync();
        }
    }

    @Override
    protected void onDestroy() {
        SelectionBasket.getInstance().removeListener(this);
        loadExecutor.shutdownNow();
        super.onDestroy();
    }
}
