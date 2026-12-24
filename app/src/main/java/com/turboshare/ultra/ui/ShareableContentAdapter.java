package com.turboshare.ultra.ui;

import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.cardview.widget.CardView;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.turboshare.ultra.R;
import com.turboshare.ultra.data.DeviceContentRepository;
import com.turboshare.ultra.engine.SelectionBasket;
import com.turboshare.ultra.model.ContentCategory;
import com.turboshare.ultra.model.ShareableItem;
import com.turboshare.ultra.util.FileFormatUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * محول العرض السريع للتطبيقات والصور والصوتيات وملفات PDF والأحجام الكبيرة مع تحميل الأيقونات والمصغرات بالخلفية.
 */
public class ShareableContentAdapter extends RecyclerView.Adapter<ShareableContentAdapter.ItemViewHolder> {

    public interface ItemClickListener {
        void onItemToggled(ShareableItem item, boolean isSelected);
    }

    private final List<ShareableItem> visibleItems = new ArrayList<>();
    private final DeviceContentRepository repository;
    private final ItemClickListener listener;
    private final ExecutorService thumbLoader = Executors.newFixedThreadPool(3);

    public ShareableContentAdapter(DeviceContentRepository repository, ItemClickListener listener) {
        this.repository = repository;
        this.listener = listener;
    }

    public void submitList(List<ShareableItem> items) {
        visibleItems.clear();
        if (items != null) {
            visibleItems.addAll(items);
        }
        notifyDataSetChanged();
    }

    public List<ShareableItem> getCurrentItems() {
        return new ArrayList<>(visibleItems);
    }

    @NonNull
    @Override
    public ItemViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_shareable_content, parent, false);
        return new ItemViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ItemViewHolder holder, int position) {
        ShareableItem item = visibleItems.get(position);
        holder.boundKey = item.getUniqueKey();

        holder.tvTitle.setText(item.getTitle());
        holder.tvSubtitle.setText(item.getSubtitle());
        holder.tvSizeBadge.setText(FileFormatUtils.formatSize(item.getSizeBytes()));

        boolean selected = SelectionBasket.getInstance().isSelected(item.getUniqueKey());
        holder.cbSelected.setChecked(selected);
        int cardBgColor = ContextCompat.getColor(
                holder.itemView.getContext(),
                selected ? R.color.brand_primary_soft : R.color.bg_surface
        );
        holder.cardRow.setCardBackgroundColor(cardBgColor);

        bindCategoryPlaceholderAndAsyncThumb(holder, item);

        holder.itemView.setOnClickListener(v -> {
            boolean nowSelected = SelectionBasket.getInstance().toggleItem(item);
            notifyItemChanged(holder.getBindingAdapterPosition());
            if (listener != null) {
                listener.onItemToggled(item, nowSelected);
            }
        });
    }

    private void bindCategoryPlaceholderAndAsyncThumb(ItemViewHolder holder, ShareableItem item) {
        ContentCategory cat = item.getCategory();
        holder.ivThumb.setPadding(12, 12, 12, 12);

        if (cat == ContentCategory.APPS && item.getPackageName() != null) {
            Drawable cached = repository.getCachedAppIcon(item.getPackageName());
            if (cached != null) {
                holder.ivThumb.setPadding(4, 4, 4, 4);
                holder.ivThumb.setImageDrawable(cached);
            } else {
                holder.ivThumb.setImageResource(R.drawable.ic_cat_apps);
                final String expectedKey = item.getUniqueKey();
                thumbLoader.execute(() -> {
                    Drawable loaded = repository.getCachedAppIcon(item.getPackageName());
                    if (loaded != null && expectedKey.equals(holder.boundKey)) {
                        holder.ivThumb.post(() -> {
                            if (expectedKey.equals(holder.boundKey)) {
                                holder.ivThumb.setPadding(4, 4, 4, 4);
                                holder.ivThumb.setImageDrawable(loaded);
                            }
                        });
                    }
                });
            }
        } else if (cat == ContentCategory.PHOTOS && item.getContentUri() != null) {
            holder.ivThumb.setImageResource(R.drawable.ic_cat_photos);
            final String expectedKey = item.getUniqueKey();
            thumbLoader.execute(() -> {
                Bitmap bmp = repository.getCachedPhotoThumbnail(item.getContentUri());
                if (bmp != null && expectedKey.equals(holder.boundKey)) {
                    holder.ivThumb.post(() -> {
                        if (expectedKey.equals(holder.boundKey)) {
                            holder.ivThumb.setPadding(0, 0, 0, 0);
                            holder.ivThumb.setImageBitmap(bmp);
                        }
                    });
                }
            });
        } else if (cat == ContentCategory.AUDIO) {
            holder.ivThumb.setImageResource(R.drawable.ic_cat_audio);
        } else if (cat == ContentCategory.PDF) {
            holder.ivThumb.setImageResource(R.drawable.ic_cat_pdf);
        } else {
            holder.ivThumb.setImageResource(R.drawable.ic_cat_large);
        }
    }

    @Override
    public int getItemCount() {
        return visibleItems.size();
    }

    static class ItemViewHolder extends RecyclerView.ViewHolder {
        final CardView cardRow;
        final ImageView ivThumb;
        final TextView tvTitle;
        final TextView tvSubtitle;
        final TextView tvSizeBadge;
        final CheckBox cbSelected;
        String boundKey;

        ItemViewHolder(@NonNull View itemView) {
            super(itemView);
            cardRow = itemView.findViewById(R.id.cardContentRow);
            ivThumb = itemView.findViewById(R.id.ivItemThumb);
            tvTitle = itemView.findViewById(R.id.tvItemTitle);
            tvSubtitle = itemView.findViewById(R.id.tvItemSubtitle);
            tvSizeBadge = itemView.findViewById(R.id.tvItemSizeBadge);
            cbSelected = itemView.findViewById(R.id.cbItemSelected);
        }
    }
}
