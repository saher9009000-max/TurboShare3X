package com.turboshare.ultra.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.turboshare.ultra.R;
import com.turboshare.ultra.model.TransferRecord;
import com.turboshare.ultra.util.FileFormatUtils;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * محول عرض سجل الملفات والتطبيقات المستلمة والمرسلة مع زر الفتح المباشر وتثبيت APK.
 */
public class TransferHistoryAdapter extends RecyclerView.Adapter<TransferHistoryAdapter.RecordViewHolder> {

    public interface RecordOpenListener {
        void onOpenFileClicked(TransferRecord record);
    }

    private final List<TransferRecord> records = new ArrayList<>();
    private final RecordOpenListener listener;
    private final SimpleDateFormat dateFmt =
            new SimpleDateFormat("yyyy-MM-dd • hh:mm a", new Locale("ar"));

    public TransferHistoryAdapter(RecordOpenListener listener) {
        this.listener = listener;
    }

    public void submitRecords(List<TransferRecord> list) {
        records.clear();
        if (list != null) {
            records.addAll(list);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public RecordViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_transfer_record, parent, false);
        return new RecordViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecordViewHolder holder, int position) {
        TransferRecord r = records.get(position);
        boolean isReceived = TransferRecord.DIR_RECEIVED.equalsIgnoreCase(r.getDirection());

        holder.tvFileName.setText(r.getFileName());
        holder.tvMeta.setText(
                (isReceived ? "📥 مستلم • " : "📤 مرسل • ")
                        + FileFormatUtils.formatSize(r.getSizeBytes())
                        + " • " + FileFormatUtils.formatSpeed(r.getSpeedBytesPerSec())
        );
        holder.tvPeerTime.setText(
                (isReceived ? "من: " : "إلى: ") + r.getPeerName()
                        + " • " + dateFmt.format(new Date(r.getTimestampMillis()))
        );

        boolean fileExists = r.getSavedPath() != null
                && !r.getSavedPath().isEmpty()
                && new File(r.getSavedPath()).exists();

        if (fileExists) {
            holder.btnOpen.setVisibility(View.VISIBLE);
            boolean isApk = r.getFileName().toLowerCase(Locale.US).endsWith(".apk");
            holder.btnOpen.setText(isApk ? "تثبيت APK" : "فتح الملف");
            holder.btnOpen.setOnClickListener(v -> {
                if (listener != null) {
                    listener.onOpenFileClicked(r);
                }
            });
        } else {
            holder.btnOpen.setVisibility(View.GONE);
        }
    }

    @Override
    public int getItemCount() {
        return records.size();
    }

    static class RecordViewHolder extends RecyclerView.ViewHolder {
        final TextView tvFileName;
        final TextView tvMeta;
        final TextView tvPeerTime;
        final TextView btnOpen;

        RecordViewHolder(@NonNull View itemView) {
            super(itemView);
            tvFileName = itemView.findViewById(R.id.tvRecordFileName);
            tvMeta = itemView.findViewById(R.id.tvRecordMeta);
            tvPeerTime = itemView.findViewById(R.id.tvRecordPeerAndTime);
            btnOpen = itemView.findViewById(R.id.btnOpenReceivedFile);
        }
    }
}
