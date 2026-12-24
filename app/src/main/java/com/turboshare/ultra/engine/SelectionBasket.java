package com.turboshare.ultra.engine;

import com.turboshare.ultra.model.ShareableItem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * سلة التحديد المركزية العابرة للتبويبات لتجميع التطبيقات والصور والأغاني وملفات PDF والأحجام الكبيرة في دفعة واحدة.
 */
public final class SelectionBasket {

    public interface BasketChangeListener {
        void onBasketChanged(int count, long totalBytes);
    }

    private static final SelectionBasket INSTANCE = new SelectionBasket();

    private final Map<String, ShareableItem> selectedMap = new LinkedHashMap<>();
    private final List<BasketChangeListener> listeners = new ArrayList<>();

    private SelectionBasket() {
    }

    public static SelectionBasket getInstance() {
        return INSTANCE;
    }

    public synchronized boolean isSelected(String uniqueKey) {
        return uniqueKey != null && selectedMap.containsKey(uniqueKey);
    }

    public synchronized boolean toggleItem(ShareableItem item) {
        if (item == null || item.getUniqueKey() == null) {
            return false;
        }
        boolean nowSelected;
        if (selectedMap.containsKey(item.getUniqueKey())) {
            selectedMap.remove(item.getUniqueKey());
            nowSelected = false;
        } else {
            selectedMap.put(item.getUniqueKey(), item);
            nowSelected = true;
        }
        notifyListenersLocked();
        return nowSelected;
    }

    public synchronized void addItem(ShareableItem item) {
        if (item != null && item.getUniqueKey() != null) {
            selectedMap.put(item.getUniqueKey(), item);
            notifyListenersLocked();
        }
    }

    public synchronized void selectAll(List<ShareableItem> items) {
        if (items == null) {
            return;
        }
        for (ShareableItem item : items) {
            if (item != null && item.getUniqueKey() != null) {
                selectedMap.put(item.getUniqueKey(), item);
            }
        }
        notifyListenersLocked();
    }

    public synchronized void clear() {
        selectedMap.clear();
        notifyListenersLocked();
    }

    public synchronized int getCount() {
        return selectedMap.size();
    }

    public synchronized long getTotalBytes() {
        long sum = 0L;
        for (ShareableItem item : selectedMap.values()) {
            sum += item.getSizeBytes();
        }
        return sum;
    }

    public synchronized List<ShareableItem> snapshotItems() {
        return new ArrayList<>(selectedMap.values());
    }

    public synchronized void addListener(BasketChangeListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public synchronized void removeListener(BasketChangeListener listener) {
        listeners.remove(listener);
    }

    private void notifyListenersLocked() {
        int count = selectedMap.size();
        long total = getTotalBytes();
        for (BasketChangeListener listener : new ArrayList<>(listeners)) {
            listener.onBasketChanged(count, total);
        }
    }
}
