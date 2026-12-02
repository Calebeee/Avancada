package com.example.avancada.concurrency;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class MultiNodeFusionCoordinator {

    private static final String SHARED_SECRET = "GAT108_EDGE_SECRET_KEY_2026";
    private static final int UDP_PORT = 9876;

    private final String localNodeId = "NODE_" + UUID.randomUUID().toString().substring(0, 4).toUpperCase(Locale.US);
    private final ExecutorService netExecutor = Executors.newFixedThreadPool(2);

    private volatile boolean peerNodeFaultConfirmed = false;
    private volatile double peerNodeMagnitude = 9.80665;
    private volatile long lastPeerPacketMs = 0L;
    private volatile int verifiedPackets = 0;
    private volatile boolean running = true;
    private DatagramSocket rxSocket;

    public MultiNodeFusionCoordinator() {
        startUdpListener();
    }

    private void startUdpListener() {
        netExecutor.execute(() -> {
            try {
                rxSocket = new DatagramSocket(UDP_PORT);
                rxSocket.setBroadcast(true);
                byte[] buf = new byte[512];
                while (running && !rxSocket.isClosed()) {
                    DatagramPacket packet = new DatagramPacket(buf, buf.length);
                    rxSocket.receive(packet);
                    String msg = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                    if (!msg.startsWith(localNodeId + "|")) {
                        receiveAndVerifyPacket(msg);
                    }
                }
            } catch (Exception ignored) {
            }
        });
    }

    public void broadcastStateAsync(long timestampMs, double magnitude, boolean localFault) {
        final String signedPacket = buildSignedTelemetryPacket(localNodeId, timestampMs, magnitude, localFault);
        netExecutor.execute(() -> {
            try (DatagramSocket txSocket = new DatagramSocket()) {
                txSocket.setBroadcast(true);
                byte[] data = signedPacket.getBytes(StandardCharsets.UTF_8);
                DatagramPacket packet = new DatagramPacket(
                        data, data.length, InetAddress.getByName("255.255.255.255"), UDP_PORT);
                txSocket.send(packet);
            } catch (Exception ignored) {
            }
        });

        // Se nenhum segundo celular respondeu nos últimos 3 segundos, usa par simulado local
        if (System.currentTimeMillis() - lastPeerPacketMs > 3000L) {
            setSimulatedPeerFault(localFault, timestampMs, magnitude);
        }
    }

    public String buildSignedTelemetryPacket(String nodeId, long timestampMs, double magnitude, boolean localFault) {
        String payload = String.format(Locale.US, "%s|%d|%.4f|%b", nodeId, timestampMs, magnitude, localFault);
        String hmac = computeHmacSha256(payload);
        return payload + "|" + hmac;
    }

    public synchronized boolean receiveAndVerifyPacket(String signedPacket) {
        if (signedPacket == null) return false;
        int lastSep = signedPacket.lastIndexOf('|');
        if (lastSep <= 0) return false;

        String payload = signedPacket.substring(0, lastSep);
        String receivedHmac = signedPacket.substring(lastSep + 1);
        String expectedHmac = computeHmacSha256(payload);

        if (!expectedHmac.equals(receivedHmac)) {
            return false;
        }

        String[] parts = payload.split("\\|");
        if (parts.length == 4) {
            try {
                peerNodeMagnitude = Double.parseDouble(parts[2]);
            } catch (NumberFormatException ignored) {
            }
            peerNodeFaultConfirmed = Boolean.parseBoolean(parts[3]);
            if (!"NODE_B_PEER".equals(parts[0])) {
                lastPeerPacketMs = System.currentTimeMillis();
            }
            verifiedPackets++;
            return true;
        }
        return false;
    }

    public synchronized void setSimulatedPeerFault(boolean faultActive, long timestampMs, double magnitude) {
        String pkt = buildSignedTelemetryPacket("NODE_B_PEER", timestampMs, magnitude, faultActive);
        receiveAndVerifyPacket(pkt);
    }

    public synchronized double getPeerNodeMagnitude() {
        return peerNodeMagnitude;
    }

    public synchronized boolean isDistributedConsensusFault(boolean localFault) {
        return localFault && peerNodeFaultConfirmed;
    }

    public double computeAmdahlSpeedup(int numNodes) {
        double p = 0.75;
        return 1.0 / ((1.0 - p) + (p / Math.max(1, numNodes)));
    }

    public synchronized String formatFusionSummary(boolean localFault) {
        boolean realPeerActive = (System.currentTimeMillis() - lastPeerPacketMs) <= 3000L;
        String mode = realPeerActive ? "WiFi-UDP" : "Simulado";
        String consensus = isDistributedConsensusFault(localFault) ? "CONSENSO: FALHA" : "CONSENSO: OK";
        return String.format(Locale.US,
                "Multi-Nó [%s] (%d pkts) | %s | Amdahl(2x): %.2fx",
                mode, verifiedPackets, consensus, computeAmdahlSpeedup(2));
    }

    public void shutdown() {
        running = false;
        if (rxSocket != null && !rxSocket.isClosed()) {
            rxSocket.close();
        }
        netExecutor.shutdownNow();
    }

    private String computeHmacSha256(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            SecretKeySpec keySpec = new SecretKeySpec(SHARED_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            mac.init(keySpec);
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(raw.length * 2);
            for (byte b : raw) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "HMAC_ERR";
        }
    }
}