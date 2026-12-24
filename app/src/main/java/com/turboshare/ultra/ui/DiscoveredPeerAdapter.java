package com.turboshare.ultra.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.turboshare.ultra.R;
import com.turboshare.ultra.model.DiscoveredPeer;

import java.util.ArrayList;
import java.util.List;

/**
 * محول عرض الأجهزة القريبة المكتشفة على الرادار اللحظي.
 */
public class DiscoveredPeerAdapter extends RecyclerView.Adapter<DiscoveredPeerAdapter.PeerViewHolder> {

    public interface PeerClickListener {
        void onSendToPeerClicked(DiscoveredPeer peer);
    }

    private final List<DiscoveredPeer> peers = new ArrayList<>();
    private final PeerClickListener listener;

    public DiscoveredPeerAdapter(PeerClickListener listener) {
        this.listener = listener;
    }

    public void submitPeers(List<DiscoveredPeer> list) {
        peers.clear();
        if (list != null) {
            peers.addAll(list);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public PeerViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_discovered_peer, parent, false);
        return new PeerViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull PeerViewHolder holder, int position) {
        DiscoveredPeer peer = peers.get(position);
        holder.tvName.setText("📱 " + peer.getDeviceName());
        holder.tvMeta.setText(peer.getIpAddress()
                + " • " + peer.getMaxParallelStreams() + " قنوات متوازية • "
                + peer.getLinkSpeedMbps() + " Mbps");

        holder.btnSend.setOnClickListener(v -> {
            if (listener != null) {
                listener.onSendToPeerClicked(peer);
            }
        });
    }

    @Override
    public int getItemCount() {
        return peers.size();
    }

    static class PeerViewHolder extends RecyclerView.ViewHolder {
        final TextView tvName;
        final TextView tvMeta;
        final TextView btnSend;

        PeerViewHolder(@NonNull View itemView) {
            super(itemView);
            tvName = itemView.findViewById(R.id.tvPeerDeviceName);
            tvMeta = itemView.findViewById(R.id.tvPeerAddressMeta);
            btnSend = itemView.findViewById(R.id.btnSendToDiscoveredPeer);
        }
    }
}
