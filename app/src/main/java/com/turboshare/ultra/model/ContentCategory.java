package com.turboshare.ultra.model;

/**
 * تصنيفات المحتوى المدعومة في توربو شير 3X: التطبيقات، الصور، الصوت والأغاني، ملفات PDF، والأحجام الكبيرة.
 */
public enum ContentCategory {
    APPS("APPS", "التطبيقات", "Apps"),
    PHOTOS("PHOTOS", "الصور", "Photos"),
    AUDIO("AUDIO", "الصوت والأغاني", "Music"),
    PDF("PDF", "ملفات PDF", "Documents"),
    LARGE_FILES("LARGE_FILES", "الأحجام الكبيرة", "LargeFiles"),
    ALL_FILES("ALL_FILES", "كل الملفات", "Files");

    private final String code;
    private final String arabicTitle;
    private final String folderName;

    ContentCategory(String code, String arabicTitle, String folderName) {
        this.code = code;
        this.arabicTitle = arabicTitle;
        this.folderName = folderName;
    }

    public String getCode() {
        return code;
    }

    public String getArabicTitle() {
        return arabicTitle;
    }

    public String getFolderName() {
        return folderName;
    }

    public static ContentCategory fromFileName(String name, long sizeBytes) {
        String lower = name != null ? name.toLowerCase() : "";
        if (lower.endsWith(".apk") || lower.endsWith(".apks") || lower.endsWith(".xapk")) {
            return APPS;
        }
        if (lower.endsWith(".pdf")) {
            return PDF;
        }
        if (lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".flac")
                || lower.endsWith(".m4a") || lower.endsWith(".aac") || lower.endsWith(".ogg")) {
            return AUDIO;
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".heic") || lower.endsWith(".gif")) {
            return PHOTOS;
        }
        if (sizeBytes >= 50L * 1024L * 1024L) {
            return LARGE_FILES;
        }
        return ALL_FILES;
    }
}
