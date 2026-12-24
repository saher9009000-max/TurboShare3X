package com.turboshare.ultra.model;

/**
 * يمثل جهازاً قريباً مكتشفاً على الرادار الفوري أو Wi-Fi Direct جاهزاً لاستقبال الملفات بسرعة 3X.
 */
public class DiscoveredPeer {

    private final String deviceId;
    private final String deviceName;
    private final String ipAddress;
    private final int controlPort;
    private final int maxParallelStreams;
    private final int linkSpeedMbps;
    private final long lastSeenMillis;

    public DiscoveredPeer(
            String deviceId,
            String deviceName,
            String ipAddress,
            int controlPort,
            int maxParallelStreams,
            int linkSpeedMbps,
            long lastSeenMillis
    ) {
        this.deviceId = deviceId;
        this.deviceName = deviceName;
        this.ipAddress = ipAddress;
        this.controlPort = controlPort;
        this.maxParallelStreams = maxParallelStreams;
        this.linkSpeedMbps = linkSpeedMbps;
        this.lastSeenMillis = lastSeenMillis;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public String getDeviceName() {
        return deviceName;
    }

    public String getIpAddress() {
        return ipAddress;
    }

    public int getControlPort() {
        return controlPort;
    }

    public int getMaxParallelStreams() {
        return maxParallelStreams;
    }

    public int getLinkSpeedMbps() {
        return linkSpeedMbps;
    }

    public long getLastSeenMillis() {
        return lastSeenMillis;
    }
}
