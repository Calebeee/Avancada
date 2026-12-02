package com.example.avancada.concurrency;

import android.content.Context;
import java.io.File;
import java.io.FileWriter;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CloudBackupManager {

    // Endpoint de telemetria (substitua pela URL do seu Firebase Realtime DB / Webhook se desejar)
    private static final String CLOUD_ENDPOINT_URL = "https://httpbin.org/post";

    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final File outboxDir;
    private volatile int syncedBatches = 0;
    private volatile String lastSyncStatus = "Nuvem: Aguardando envio";

    public CloudBackupManager(Context context) {
        this.outboxDir = new File(context.getFilesDir(), "cloud_outbox");
        if (!outboxDir.exists()) {
            outboxDir.mkdirs();
        }
    }

    public void enqueueSessionSnapshotAsync(long totalSamples, int totalFaults,
                                            double sigmaOp, double dominantFreqHz,
                                            String diagnosisLabel) {
        final long ts = System.currentTimeMillis();
        final String jsonPayload = String.format(Locale.US,
                "{\"device\":\"GAT108_EDGE_01\",\"timestamp_ms\":%d,\"samples\":%d,\"faults\":%d,\"sigma_op\":%.4f,\"peak_hz\":%.2f,\"status\":\"%s\"}",
                ts, totalSamples, totalFaults, sigmaOp, dominantFreqHz, diagnosisLabel);

        bgExecutor.execute(() -> {
            File localBackup = new File(outboxDir, "backup_" + ts + ".json");
            try (FileWriter fw = new FileWriter(localBackup)) {
                fw.write(jsonPayload);
            } catch (Exception ignored) {
            }

            if (postToCloud(jsonPayload)) {
                syncedBatches++;
                localBackup.delete();
                lastSyncStatus = String.format(Locale.US, "Nuvem: %d lotes sincronizados ✔", syncedBatches);
            } else {
                int pending = outboxDir.listFiles() != null ? outboxDir.listFiles().length : 1;
                lastSyncStatus = String.format(Locale.US, "Nuvem: Offline (%d retidos localmente)", pending);
            }
        });
    }

    private boolean postToCloud(String jsonBody) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(CLOUD_ENDPOINT_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

            byte[] input = jsonBody.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(input, 0, input.length);
            }
            int code = conn.getResponseCode();
            return code >= 200 && code < 300;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public String getLastSyncStatus() {
        return lastSyncStatus;
    }

    public void shutdown() {
        bgExecutor.shutdownNow();
    }
}