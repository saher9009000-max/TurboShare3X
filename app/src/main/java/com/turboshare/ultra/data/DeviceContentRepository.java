package com.turboshare.ultra.data;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.LruCache;
import android.util.Size;
import android.webkit.MimeTypeMap;

import com.turboshare.ultra.model.ContentCategory;
import com.turboshare.ultra.model.ShareableItem;
import com.turboshare.ultra.util.FileFormatUtils;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * المستودع الشامل لقراءة وفهرسة محتويات الهاتف الحقيقية:
 * 1) التطبيقات المثبتة (ملفات APK الجاهزة للإرسال مثل شيرت).
 * 2) الصور ومعرض الكاميرا مع المصغرات السريعة.
 * 3) الصوتيات والأغاني والمقاطع الموسيقية مع اسم الفنان والمدة.
 * 4) ملفات PDF والمستندات الإلكترونية.
 * 5) الملفات ذات الأحجام الكبيرة (+50MB وحتى عدة جيجابايت: فيديوهات 4K، أرشيفات، نسخ احتياطية).
 * 6) مستعرض الملفات العام واستيراد أي ملف ضخم عبر محدد ملفات النظام (SAF).
 */
public class DeviceContentRepository {

    private static final long LARGE_FILE_THRESHOLD_BYTES = 50L * 1024L * 1024L; // 50 MB+

    private final Context appContext;
    private final LruCache<String, Drawable> appIconCache = new LruCache<>(140);
    private final LruCache<String, Bitmap> photoThumbCache = new LruCache<>(120);

    public DeviceContentRepository(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public List<ShareableItem> loadCategory(ContentCategory category) {
        if (category == null) {
            return loadAllRecentFiles();
        }
        switch (category) {
            case APPS:
                return loadInstalledApps();
            case PHOTOS:
                return loadPhotos();
            case AUDIO:
                return loadAudioAndSongs();
            case PDF:
                return loadPdfDocuments();
            case LARGE_FILES:
                return loadLargeFiles();
            case ALL_FILES:
            default:
                return loadAllRecentFiles();
        }
    }

    // ==================== 1. التطبيقات المثبتة (APKs) ====================

    public List<ShareableItem> loadInstalledApps() {
        List<ShareableItem> list = new ArrayList<>();
        PackageManager pm = appContext.getPackageManager();
        List<ApplicationInfo> apps = pm.getInstalledApplications(0);

        for (ApplicationInfo appInfo : apps) {
            boolean isSystemApp = (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    && (appInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
            if (isSystemApp) {
                continue;
            }
            String apkPath = appInfo.publicSourceDir;
            if (apkPath == null) {
                continue;
            }
            File apkFile = new File(apkPath);
            if (!apkFile.exists() || !apkFile.canRead()) {
                continue;
            }

            CharSequence labelCs = pm.getApplicationLabel(appInfo);
            String appName = (labelCs != null && labelCs.length() > 0)
                    ? labelCs.toString().trim()
                    : appInfo.packageName;

            String versionName = "1.0";
            try {
                PackageInfo pInfo = pm.getPackageInfo(appInfo.packageName, 0);
                if (pInfo.versionName != null) {
                    versionName = pInfo.versionName;
                }
            } catch (Exception ignored) {
            }

            String cleanExportName = appName.replaceAll("[\\\\/:*?\"<>|]", "_")
                    + "_v" + versionName + ".apk";
            long size = apkFile.length();

            list.add(new ShareableItem(
                    "app:" + appInfo.packageName,
                    appName,
                    "إصدار " + versionName + " • حزمة APK",
                    cleanExportName,
                    apkPath,
                    null,
                    size,
                    "application/vnd.android.package-archive",
                    ContentCategory.APPS,
                    appInfo.packageName,
                    apkFile.lastModified()
            ));
        }

        Collections.sort(list, (a, b) -> a.getTitle().compareToIgnoreCase(b.getTitle()));
        return list;
    }

    public Drawable getCachedAppIcon(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return null;
        }
        Drawable cached = appIconCache.get(packageName);
        if (cached != null) {
            return cached;
        }
        try {
            Drawable icon = appContext.getPackageManager().getApplicationIcon(packageName);
            if (icon != null) {
                appIconCache.put(packageName, icon);
            }
            return icon;
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== 2. الصور ومعرض الكاميرا ====================

    public List<ShareableItem> loadPhotos() {
        List<ShareableItem> list = new ArrayList<>();
        ContentResolver resolver = appContext.getContentResolver();
        String[] projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.WIDTH,
                MediaStore.Images.Media.HEIGHT,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.DATA
        };

        try (Cursor c = resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                MediaStore.Images.Media.DATE_MODIFIED + " DESC"
        )) {
            if (c != null) {
                int idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID);
                int nameCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME);
                int sizeCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE);
                int mimeCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE);
                int wCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH);
                int hCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT);
                int dateCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED);
                int dataCol = c.getColumnIndex(MediaStore.Images.Media.DATA);

                int count = 0;
                while (c.moveToNext() && count < 400) {
                    long id = c.getLong(idCol);
                    String name = c.getString(nameCol);
                    long size = c.getLong(sizeCol);
                    if (size <= 0) {
                        continue;
                    }
                    String mime = c.getString(mimeCol);
                    int w = c.getInt(wCol);
                    int h = c.getInt(hCol);
                    long modSec = c.getLong(dateCol);
                    String path = dataCol >= 0 ? c.getString(dataCol) : null;
                    Uri uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);

                    String dim = (w > 0 && h > 0) ? (w + "×" + h + " • صورة") : "صورة عالية الدقة";
                    list.add(new ShareableItem(
                            "img:" + id,
                            name != null ? name : ("IMG_" + id + ".jpg"),
                            dim,
                            name != null ? name : ("IMG_" + id + ".jpg"),
                            (path != null && new File(path).canRead()) ? path : null,
                            uri,
                            size,
                            mime != null ? mime : "image/jpeg",
                            ContentCategory.PHOTOS,
                            null,
                            modSec * 1000L
                    ));
                    count++;
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public Bitmap getCachedPhotoThumbnail(Uri uri) {
        if (uri == null) {
            return null;
        }
        String key = uri.toString();
        Bitmap cached = photoThumbCache.get(key);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Bitmap thumb = appContext.getContentResolver().loadThumbnail(uri, new Size(144, 144), null);
                if (thumb != null) {
                    photoThumbCache.put(key, thumb);
                }
                return thumb;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    // ==================== 3. الصوت والأغاني (Audio & Songs) ====================

    public List<ShareableItem> loadAudioAndSongs() {
        List<ShareableItem> list = new ArrayList<>();
        ContentResolver resolver = appContext.getContentResolver();
        String[] projection = new String[]{
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.DATE_MODIFIED,
                MediaStore.Audio.Media.DATA
        };

        try (Cursor c = resolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                MediaStore.Audio.Media.DATE_MODIFIED + " DESC"
        )) {
            if (c != null) {
                int idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                int titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
                int nameCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME);
                int artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
                int durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
                int sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE);
                int mimeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE);
                int dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED);
                int dataCol = c.getColumnIndex(MediaStore.Audio.Media.DATA);

                while (c.moveToNext()) {
                    long id = c.getLong(idCol);
                    long size = c.getLong(sizeCol);
                    if (size <= 0) {
                        continue;
                    }
                    String title = c.getString(titleCol);
                    String fileName = c.getString(nameCol);
                    String artist = c.getString(artistCol);
                    long durationMs = c.getLong(durCol);
                    String mime = c.getString(mimeCol);
                    long modSec = c.getLong(dateCol);
                    String path = dataCol >= 0 ? c.getString(dataCol) : null;

                    if (artist == null || artist.contains("<unknown>")) {
                        artist = "مقطع صوتي";
                    }
                    String sub = artist + " • " + FileFormatUtils.formatDurationMs(durationMs);
                    Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);

                    String safeFileName = (fileName != null && !fileName.isEmpty())
                            ? fileName
                            : ((title != null ? title : "Audio_" + id) + ".mp3");

                    list.add(new ShareableItem(
                            "aud:" + id,
                            (title != null && !title.isEmpty()) ? title : safeFileName,
                            sub,
                            safeFileName,
                            (path != null && new File(path).canRead()) ? path : null,
                            uri,
                            size,
                            mime != null ? mime : "audio/mpeg",
                            ContentCategory.AUDIO,
                            null,
                            modSec * 1000L
                    ));
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    // ==================== 4. ملفات PDF والمستندات ====================

    public List<ShareableItem> loadPdfDocuments() {
        List<ShareableItem> list = new ArrayList<>();
        Set<String> seenNamesAndSizes = new HashSet<>();

        // أ. استعلام MediaStore عن ملفات application/pdf
        Uri filesUri = MediaStore.Files.getContentUri("external");
        String[] projection = new String[]{
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.DATA
        };
        try (Cursor c = appContext.getContentResolver().query(
                filesUri,
                projection,
                MediaStore.Files.FileColumns.MIME_TYPE + " = ?",
                new String[]{"application/pdf"},
                MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC"
        )) {
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    String name = c.getString(1);
                    long size = c.getLong(2);
                    long modSec = c.getLong(3);
                    String path = c.getString(4);
                    if (size <= 0 || name == null) {
                        continue;
                    }
                    seenNamesAndSizes.add(name + "|" + size);
                    Uri uri = ContentUris.withAppendedId(filesUri, id);
                    list.add(new ShareableItem(
                            "pdf:" + id,
                            name,
                            "مستند PDF إلكتروني",
                            name,
                            (path != null && new File(path).canRead()) ? path : null,
                            uri,
                            size,
                            "application/pdf",
                            ContentCategory.PDF,
                            null,
                            modSec * 1000L
                    ));
                }
            }
        } catch (Exception ignored) {
        }

        // ب. مسح مجلدات التنزيلات والمستندات مباشرةً لأي ملفات PDF حديثة
        scanDirectoryForExtension(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                ".pdf",
                ContentCategory.PDF,
                seenNamesAndSizes,
                list,
                2
        );
        scanDirectoryForExtension(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                ".pdf",
                ContentCategory.PDF,
                seenNamesAndSizes,
                list,
                2
        );
        return list;
    }

    // ==================== 5. الأحجام الكبيرة (+50 MB إلى عدة جيجابايت) ====================

    public List<ShareableItem> loadLargeFiles() {
        List<ShareableItem> list = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();

        // أ. الفيديوهات الكبيرة من MediaStore.Video
        String[] vidProj = new String[]{
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.MIME_TYPE,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.DATA
        };
        try (Cursor c = appContext.getContentResolver().query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                vidProj,
                MediaStore.Video.Media.SIZE + " >= ?",
                new String[]{String.valueOf(LARGE_FILE_THRESHOLD_BYTES)},
                MediaStore.Video.Media.SIZE + " DESC"
        )) {
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    String name = c.getString(1);
                    long size = c.getLong(2);
                    long dur = c.getLong(3);
                    String mime = c.getString(4);
                    long modSec = c.getLong(5);
                    String path = c.getString(6);
                    if (name == null) {
                        name = "Video_" + id + ".mp4";
                    }
                    seenKeys.add(name + "|" + size);
                    Uri uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                    list.add(new ShareableItem(
                            "large_vid:" + id,
                            name,
                            "ملف فيديو ضخم • " + FileFormatUtils.formatDurationMs(dur),
                            name,
                            (path != null && new File(path).canRead()) ? path : null,
                            uri,
                            size,
                            mime != null ? mime : "video/mp4",
                            ContentCategory.LARGE_FILES,
                            null,
                            modSec * 1000L
                    ));
                }
            }
        } catch (Exception ignored) {
        }

        // ب. جميع الملفات والأرشيفات الضخمة من MediaStore.Files ومجلد التنزيلات
        Uri filesUri = MediaStore.Files.getContentUri("external");
        String[] fileProj = new String[]{
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.DATA
        };
        try (Cursor c = appContext.getContentResolver().query(
                filesUri,
                fileProj,
                MediaStore.Files.FileColumns.SIZE + " >= ?",
                new String[]{String.valueOf(LARGE_FILE_THRESHOLD_BYTES)},
                MediaStore.Files.FileColumns.SIZE + " DESC"
        )) {
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    String name = c.getString(1);
                    long size = c.getLong(2);
                    String mime = c.getString(3);
                    long modSec = c.getLong(4);
                    String path = c.getString(5);
                    if (name == null || !seenKeys.add(name + "|" + size)) {
                        continue;
                    }
                    Uri uri = ContentUris.withAppendedId(filesUri, id);
                    list.add(new ShareableItem(
                            "large_file:" + id,
                            name,
                            "ملف كبير الحجم (جاهز للتقسيم المتوازي 8 قنوات)",
                            name,
                            (path != null && new File(path).canRead()) ? path : null,
                            uri,
                            size,
                            mime != null ? mime : "application/octet-stream",
                            ContentCategory.LARGE_FILES,
                            null,
                            modSec * 1000L
                    ));
                }
            }
        } catch (Exception ignored) {
        }

        scanLargeFilesInDir(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                seenKeys,
                list,
                2
        );

        Collections.sort(list, Comparator.comparingLong(ShareableItem::getSizeBytes).reversed());
        return list;
    }

    // ==================== 6. كل الملفات واستيراد SAF ====================

    public List<ShareableItem> loadAllRecentFiles() {
        List<ShareableItem> list = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        File[] roots = new File[]{
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                FileFormatUtils.getReceiveDirectory(appContext, null)
        };
        for (File dir : roots) {
            scanDirectoryForExtension(dir, null, ContentCategory.ALL_FILES, seen, list, 2);
        }

        Collections.sort(list, Comparator.comparingLong(ShareableItem::getLastModifiedMs).reversed());
        return list;
    }

    /**
     * يحول أي ملف يختاره المستخدم عبر منتقي ملفات أندرويد (حتى لو كان حجمه 20 جيجابايت) إلى عنصر جاهز للنقل.
     */
    public ShareableItem resolveFromDocumentUri(Uri uri) {
        if (uri == null) {
            return null;
        }
        String displayName = "SelectedFile_" + System.currentTimeMillis();
        long size = 0L;

        try (Cursor c = appContext.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIdx = c.getColumnIndex(OpenableColumns.SIZE);
                if (nameIdx >= 0 && !c.isNull(nameIdx)) {
                    displayName = c.getString(nameIdx);
                }
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                    size = c.getLong(sizeIdx);
                }
            }
        } catch (Exception ignored) {
        }

        String mime = appContext.getContentResolver().getType(uri);
        if (mime == null) {
            mime = guessMimeFromName(displayName);
        }
        ContentCategory cat = ContentCategory.fromFileName(displayName, size);

        return new ShareableItem(
                "saf:" + uri.toString(),
                displayName,
                cat.getArabicTitle() + " • تم اختياره من التخزين",
                displayName,
                null,
                uri,
                size,
                mime,
                cat,
                null,
                System.currentTimeMillis()
        );
    }

    private void scanDirectoryForExtension(
            File dir,
            String requiredExtLower,
            ContentCategory defaultCategory,
            Set<String> seenKeys,
            List<ShareableItem> outList,
            int depthRemaining
    ) {
        if (dir == null || !dir.exists() || !dir.canRead() || depthRemaining < 0) {
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (f.isHidden()) {
                continue;
            }
            if (f.isDirectory()) {
                scanDirectoryForExtension(f, requiredExtLower, defaultCategory, seenKeys, outList, depthRemaining - 1);
            } else if (f.isFile() && f.length() > 0) {
                String name = f.getName();
                if (requiredExtLower != null && !name.toLowerCase(Locale.US).endsWith(requiredExtLower)) {
                    continue;
                }
                String dedupKey = name + "|" + f.length();
                if (!seenKeys.add(dedupKey)) {
                    continue;
                }
                ContentCategory cat = requiredExtLower != null
                        ? defaultCategory
                        : ContentCategory.fromFileName(name, f.length());
                outList.add(new ShareableItem(
                        "file:" + f.getAbsolutePath(),
                        name,
                        dir.getName() + " • " + cat.getArabicTitle(),
                        name,
                        f.getAbsolutePath(),
                        null,
                        f.length(),
                        guessMimeFromName(name),
                        cat,
                        null,
                        f.lastModified()
                ));
            }
        }
    }

    private void scanLargeFilesInDir(
            File dir,
            Set<String> seenKeys,
            List<ShareableItem> outList,
            int depthRemaining
    ) {
        if (dir == null || !dir.exists() || !dir.canRead() || depthRemaining < 0) {
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (f.isDirectory() && !f.isHidden()) {
                scanLargeFilesInDir(f, seenKeys, outList, depthRemaining - 1);
            } else if (f.isFile() && f.length() >= LARGE_FILE_THRESHOLD_BYTES) {
                String dedup = f.getName() + "|" + f.length();
                if (seenKeys.add(dedup)) {
                    outList.add(new ShareableItem(
                            "large_fs:" + f.getAbsolutePath(),
                            f.getName(),
                            "ملف ضخم في " + dir.getName(),
                            f.getName(),
                            f.getAbsolutePath(),
                            null,
                            f.length(),
                            guessMimeFromName(f.getName()),
                            ContentCategory.LARGE_FILES,
                            null,
                            f.lastModified()
                    ));
                }
            }
        }
    }

    public static String guessMimeFromName(String name) {
        if (name != null) {
            int dot = name.lastIndexOf('.');
            if (dot >= 0 && dot < name.length() - 1) {
                String ext = name.substring(dot + 1).toLowerCase(Locale.US);
                if ("apk".equals(ext)) {
                    return "application/vnd.android.package-archive";
                }
                String mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (mapped != null) {
                    return mapped;
                }
            }
        }
        return "application/octet-stream";
    }
}
