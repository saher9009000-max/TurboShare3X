package com.turboshare.ultra.model;

/**
 * سجل لعملية نقل ملف مرسل أو مستلم مع السرعة المحققة ومسار الحفظ المحلي.
 */
public class TransferRecord {

    public static final String DIR_SENT = "SENT";
    public static final String DIR_RECEIVED = "RECEIVED";

    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_FAILED = "FAILED";

    private final long id;
    private final String fileName;
    private final String categoryCode;
    private final long sizeBytes;
    private final long speedBytesPerSec;
    private final String direction;
    private final String peerName;
    private final String savedPath;
    private final String status;
    private final long timestampMillis;

    public TransferRecord(
            long id,
            String fileName,
            String categoryCode,
            long sizeBytes,
            long speedBytesPerSec,
            String direction,
            String peerName,
            String savedPath,
            String status,
            long timestampMillis
    ) {
        this.id = id;
        this.fileName = fileName;
        this.categoryCode = categoryCode;
        this.sizeBytes = sizeBytes;
        this.speedBytesPerSec = speedBytesPerSec;
        this.direction = direction;
        this.peerName = peerName;
        this.savedPath = savedPath;
        this.status = status;
        this.timestampMillis = timestampMillis;
    }

    public long getId() {
        return id;
    }

    public String getFileName() {
        return fileName;
    }

    public String getCategoryCode() {
        return categoryCode;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public long getSpeedBytesPerSec() {
        return speedBytesPerSec;
    }

    public String getDirection() {
        return direction;
    }

    public String getPeerName() {
        return peerName;
    }

    public String getSavedPath() {
        return savedPath;
    }

    public String getStatus() {
        return status;
    }

    public long getTimestampMillis() {
        return timestampMillis;
    }
}
