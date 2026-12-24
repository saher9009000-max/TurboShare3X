package com.turboshare.ultra.model;

import android.net.Uri;

/**
 * عنصر قابل للنقل الفائق (تطبيق APK، صورة، أغنية/ملف صوتي، مستند PDF، أو ملف ضخم بعدة جيجابايت).
 */
public class ShareableItem {

    private final String uniqueKey;
    private final String title;
    private final String subtitle;
    private final String fileName;
    private final String filePath;
    private final Uri contentUri;
    private final long sizeBytes;
    private final String mimeType;
    private final ContentCategory category;
    private final String packageName;
    private final long lastModifiedMs;

    public ShareableItem(
            String uniqueKey,
            String title,
            String subtitle,
            String fileName,
            String filePath,
            Uri contentUri,
            long sizeBytes,
            String mimeType,
            ContentCategory category,
            String packageName,
            long lastModifiedMs
    ) {
        this.uniqueKey = uniqueKey;
        this.title = title != null ? title : "";
        this.subtitle = subtitle != null ? subtitle : "";
        this.fileName = fileName != null ? fileName : "file.bin";
        this.filePath = filePath;
        this.contentUri = contentUri;
        this.sizeBytes = Math.max(0L, sizeBytes);
        this.mimeType = mimeType != null ? mimeType : "application/octet-stream";
        this.category = category != null ? category : ContentCategory.ALL_FILES;
        this.packageName = packageName;
        this.lastModifiedMs = lastModifiedMs;
    }

    public String getUniqueKey() {
        return uniqueKey;
    }

    public String getTitle() {
        return title;
    }

    public String getSubtitle() {
        return subtitle;
    }

    public String getFileName() {
        return fileName;
    }

    public String getFilePath() {
        return filePath;
    }

    public Uri getContentUri() {
        return contentUri;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getMimeType() {
        return mimeType;
    }

    public ContentCategory getCategory() {
        return category;
    }

    public String getPackageName() {
        return packageName;
    }

    public long getLastModifiedMs() {
        return lastModifiedMs;
    }
}
