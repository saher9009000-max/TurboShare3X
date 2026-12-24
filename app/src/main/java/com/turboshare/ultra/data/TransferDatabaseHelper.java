package com.turboshare.ultra.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.turboshare.ultra.model.TransferRecord;

import java.util.ArrayList;
import java.util.List;

/**
 * قاعدة بيانات SQLite لحفظ سجل الملفات المرسلة والمستلمة وإحصاءات السرعة القصوى المحققة.
 */
public class TransferDatabaseHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "turboshare_3x_history.db";
    private static final int DB_VERSION = 1;

    private static volatile TransferDatabaseHelper instance;

    public static synchronized TransferDatabaseHelper getInstance(Context context) {
        if (instance == null) {
            instance = new TransferDatabaseHelper(context.getApplicationContext());
        }
        return instance;
    }

    private TransferDatabaseHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE transfer_records ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "file_name TEXT NOT NULL, "
                + "category_code TEXT NOT NULL, "
                + "size_bytes INTEGER NOT NULL, "
                + "speed_bps INTEGER NOT NULL, "
                + "direction TEXT NOT NULL, "
                + "peer_name TEXT NOT NULL, "
                + "saved_path TEXT, "
                + "status TEXT NOT NULL, "
                + "timestamp_ms INTEGER NOT NULL"
                + ")");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    }

    public long insertRecord(
            String fileName,
            String categoryCode,
            long sizeBytes,
            long speedBytesPerSec,
            String direction,
            String peerName,
            String savedPath,
            String status
    ) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("file_name", fileName != null ? fileName : "file");
        cv.put("category_code", categoryCode != null ? categoryCode : "ALL_FILES");
        cv.put("size_bytes", Math.max(0L, sizeBytes));
        cv.put("speed_bps", Math.max(0L, speedBytesPerSec));
        cv.put("direction", direction != null ? direction : TransferRecord.DIR_RECEIVED);
        cv.put("peer_name", peerName != null ? peerName : "جهاز قريب");
        cv.put("saved_path", savedPath != null ? savedPath : "");
        cv.put("status", status != null ? status : TransferRecord.STATUS_COMPLETED);
        cv.put("timestamp_ms", System.currentTimeMillis());
        return db.insert("transfer_records", null, cv);
    }

    public List<TransferRecord> getRecords(String directionFilter) {
        List<TransferRecord> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String sel = (directionFilter == null || directionFilter.isEmpty()) ? null : "direction = ?";
        String[] args = sel == null ? null : new String[]{directionFilter};

        try (Cursor c = db.query("transfer_records", null, sel, args, null, null, "id DESC", "250")) {
            while (c.moveToNext()) {
                list.add(new TransferRecord(
                        c.getLong(c.getColumnIndexOrThrow("id")),
                        c.getString(c.getColumnIndexOrThrow("file_name")),
                        c.getString(c.getColumnIndexOrThrow("category_code")),
                        c.getLong(c.getColumnIndexOrThrow("size_bytes")),
                        c.getLong(c.getColumnIndexOrThrow("speed_bps")),
                        c.getString(c.getColumnIndexOrThrow("direction")),
                        c.getString(c.getColumnIndexOrThrow("peer_name")),
                        c.getString(c.getColumnIndexOrThrow("saved_path")),
                        c.getString(c.getColumnIndexOrThrow("status")),
                        c.getLong(c.getColumnIndexOrThrow("timestamp_ms"))
                ));
            }
        }
        return list;
    }

    public long getTotalTransferredBytes() {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT COALESCE(SUM(size_bytes), 0) FROM transfer_records WHERE status = 'COMPLETED'",
                null
        )) {
            if (c.moveToFirst()) {
                return c.getLong(0);
            }
        }
        return 0L;
    }

    public long getPeakRecordedSpeedBps() {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT COALESCE(MAX(speed_bps), 0) FROM transfer_records",
                null
        )) {
            if (c.moveToFirst()) {
                return c.getLong(0);
            }
        }
        return 0L;
    }

    public void clearAllHistory() {
        getWritableDatabase().delete("transfer_records", null, null);
    }
}
