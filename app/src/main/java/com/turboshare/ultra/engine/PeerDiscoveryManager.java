package com.turboshare.ultra.engine;

import android.content.Context;
import android.net.wifi.WifiManager;

import com.turboshare.ultra.model.DiscoveredPeer;
import com.turboshare.ultra.util.FileFormatUtils;
import com.turboshare.ultra.util.ThemePreferences;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * رادار الاكتشاف اللحظي للأجهزة القريبة عبر UDP Broadcast + Wi-Fi Direct Group Owner Beacon.
 */
public class PeerDiscoveryManager {

    public static final int DISCOVERY_UDP_PORT = 49331;
    private static final String BEACON_PREFIX = "TS3X_PEER|";
    private static final long PEER_EXPIRY_MS = 7500L;

    public interface PeerListListener {
        void onPeersUpdated(List<DiscoveredPeer> activePeers);
    }

    private final Context appContext;
    private final Map<String, DiscoveredPeer> peersById = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);

    private DatagramSocket udpSocket;
    private ScheduledExecutorService beaconScheduler;
    private WifiManager.MulticastLock multicastLock;
    private volatile PeerListListener peerListener;

    public PeerDiscoveryManager(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public void setPeerListListener(PeerListListener listener) {
        this.peerListener = listener;
    }

    public synchronized void startRadar() {
        if (running.getAndSet(true)) {
            return;
        }
        acquireMulticastLock();

        try {
            udpSocket = new DatagramSocket(null);
            udpSocket.setReuseAddress(true);
            udpSocket.setBroadcast(true);
            udpSocket.bind(new InetSocketAddress(DISCOVERY_UDP_PORT));
        } catch (Exception e) {
            running.set(false);
            return;
        }

        Thread listenerThread = new Thread(this::listenLoop, "TS3X-UdpRadarListener");
        listenerThread.setDaemon(true);
        listenerThread.start();

        beaconScheduler = Executors.newSingleThreadScheduledExecutor();
        beaconScheduler.scheduleWithFixedDelay(this::broadcastPresenceAndPrune, 100L, 1300L, TimeUnit.MILLISECONDS);
    }

    public synchronized void stopRadar() {
        running.set(false);
        if (beaconScheduler != null) {
            beaconScheduler.shutdownNow();
            beaconScheduler = null;
        }
        if (udpSocket != null) {
            try {
                udpSocket.close();
            } catch (Exception ignored) {
            }
            udpSocket = null;
        }
        releaseMulticastLock();
    }

    public List<DiscoveredPeer> getActivePeersSnapshot() {
        return new ArrayList<>(peersById.values());
    }

    private void listenLoop() {
        byte[] buf = new byte[1024];
        String myId = ThemePreferences.getDeviceId(appContext);

        while (running.get() && udpSocket != null && !udpSocket.isClosed()) {
            try {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                udpSocket.receive(packet);
                String msg = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                if (!msg.startsWith(BEACON_PREFIX)) {
                    continue;
                }
                String[] parts = msg.split("\\|");
                if (parts.length < 6) {
                    continue;
                }
                String peerId = parts[1];
                if (myId.equals(peerId)) {
                    continue;
                }
                String peerName = parts[2];
                int controlPort = Integer.parseInt(parts[3]);
                int streams = Integer.parseInt(parts[4]);
                int linkMbps = Integer.parseInt(parts[5]);
                String senderIp = packet.getAddress().getHostAddress();

                DiscoveredPeer peer = new DiscoveredPeer(
                        peerId,
                        peerName,
                        senderIp,
                        controlPort,
                        streams,
                        linkMbps,
                        System.currentTimeMillis()
                );
                peersById.put(peerId, peer);
                notifyPeersChanged();
            } catch (Exception ignored) {
            }
        }
    }

    private void broadcastPresenceAndPrune() {
        if (!running.get() || udpSocket == null || udpSocket.isClosed()) {
            return;
        }

        String myId = ThemePreferences.getDeviceId(appContext);
        String myName = ThemePreferences.getDeviceNickname(appContext).replace("|", " ");
        int streams = ThemePreferences.getParallelStreamsCount(appContext);
        int linkMbps = FileFormatUtils.getWifiLinkSpeedMbps(appContext);

        String payload = BEACON_PREFIX
                + myId + "|"
                + myName + "|"
                + ParallelZeroCopyEngine.CONTROL_PORT + "|"
                + streams + "|"
                + linkMbps;

        byte[] data = payload.getBytes(StandardCharsets.UTF_8);

        // إرسال حزمة الاكتشاف إلى جميع عناوين Broadcast للشبكات النشطة + عنوان مالك مجموعة Wi-Fi Direct القياسي
        List<InetAddress> targets = collectBroadcastAddresses();
        for (InetAddress target : targets) {
            try {
                DatagramPacket packet = new DatagramPacket(data, data.length, target, DISCOVERY_UDP_PORT);
                udpSocket.send(packet);
            } catch (Exception ignored) {
            }
        }

        // تنظيف الأجهزة التي غادرت نطاق الشبكة
        long now = System.currentTimeMillis();
        boolean removedAny = peersById.entrySet().removeIf(
                entry -> (now - entry.getValue().getLastSeenMillis()) > PEER_EXPIRY_MS
        );
        if (removedAny) {
            notifyPeersChanged();
        }
    }

    private List<InetAddress> collectBroadcastAddresses() {
        List<InetAddress> list = new ArrayList<>();
        try {
            list.add(InetAddress.getByName("255.255.255.255"));
            list.add(InetAddress.getByName("192.168.49.1"));
            list.add(InetAddress.getByName("192.168.49.255"));
            list.add(InetAddress.getByName("192.168.43.1"));
            list.add(InetAddress.getByName("192.168.43.255"));

            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                    InetAddress bcast = ia.getBroadcast();
                    if (bcast != null && !list.contains(bcast)) {
                        list.add(bcast);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private void notifyPeersChanged() {
        PeerListListener l = peerListener;
        if (l != null) {
            l.onPeersUpdated(getActivePeersSnapshot());
        }
    }

    private void acquireMulticastLock() {
        try {
            WifiManager wm = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                multicastLock = wm.createMulticastLock("TurboShare3X:RadarMulticastLock");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Exception ignored) {
        }
    }

    private void releaseMulticastLock() {
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Exception ignored) {
        }
        multicastLock = null;
    }
}
