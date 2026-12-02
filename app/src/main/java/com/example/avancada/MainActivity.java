package com.example.avancada;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import com.example.avancada.concurrency.CloudBackupManager;
import com.example.avancada.concurrency.MultiNodeFusionCoordinator;
import com.example.avancada.concurrency.RealTimeProfiler;
import com.example.avancada.concurrency.VibrationAcquisitionService;
import com.example.avancada.domain.VibrationSample;
import com.example.avancada.estimation.BaselineCalibrator;
import com.example.avancada.estimation.GrossErrorDetector;
import com.example.avancada.estimation.LocalDiagnosticAgent;
import com.example.avancada.estimation.NoiseCharacterizer;
import com.example.avancada.estimation.SpectralAnomalyDetector;
import com.example.avancada.estimation.VibrationReconciler;
import com.example.avancada.validation.FaultInjector;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final double GRAVITY_MS2 = 9.80665;
    private static final int MAX_SESSION_POINTS = 1800;

    private TextView tvStatus, tvSampleCount, tvCalibrationInfo;
    private TextView tvResidualBefore, tvResidualAfter, tvGrossErrorStatus;
    private TextView tvSpectralSummary, tvRealTimeMetrics, tvMultiNodeStatus, tvCloudSyncStatus;
    private VibrationWaveformView waveformView;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final BaselineCalibrator baselineCalibrator = new BaselineCalibrator();
    private final GrossErrorDetector detector = new GrossErrorDetector(3.0);
    private final VibrationReconciler reconciler = new VibrationReconciler(new NoiseCharacterizer(), detector);
    private final FaultInjector faultInjector = new FaultInjector(42L);

    private final RealTimeProfiler rtProfiler = new RealTimeProfiler();
    private final SpectralAnomalyDetector spectralDetector = new SpectralAnomalyDetector();
    private final LocalDiagnosticAgent diagnosticAgent = new LocalDiagnosticAgent();
    private final MultiNodeFusionCoordinator fusionCoordinator = new MultiNodeFusionCoordinator();
    private CloudBackupManager cloudBackupManager;

    private final List<VibrationWaveformView.Point> sessionTimeline = new ArrayList<>();
    private long lastProcessedTimestampMs = 0L;
    private int totalSessionFaults = 0;
    private long lastAutoBackupCount = 0L;

    private boolean injectFaultPending = false;
    private long holdAlertUntilMs = 0L;

    private final Runnable uiUpdater = new Runnable() {
        @Override
        public void run() {
            updateDashboard();
            uiHandler.postDelayed(this, 200L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        cloudBackupManager = new CloudBackupManager(this);

        tvStatus = findViewById(R.id.tvStatus);
        tvSampleCount = findViewById(R.id.tvSampleCount);
        tvCalibrationInfo = findViewById(R.id.tvCalibrationInfo);
        tvResidualBefore = findViewById(R.id.tvResidualBefore);
        tvResidualAfter = findViewById(R.id.tvResidualAfter);
        tvGrossErrorStatus = findViewById(R.id.tvGrossErrorStatus);
        tvSpectralSummary = findViewById(R.id.tvSpectralSummary);
        tvRealTimeMetrics = findViewById(R.id.tvRealTimeMetrics);
        tvMultiNodeStatus = findViewById(R.id.tvMultiNodeStatus);
        tvCloudSyncStatus = findViewById(R.id.tvCloudSyncStatus);
        waveformView = findViewById(R.id.waveformView);

        Button btnStart = findViewById(R.id.btnStartService);
        Button btnCalibrate = findViewById(R.id.btnCalibrateBaseline);
        Button btnInject = findViewById(R.id.btnInjectFault);
        Button btnCloudSync = findViewById(R.id.btnCloudSyncNow);
        Button btnStop = findViewById(R.id.btnStopService);

        requestNotificationPermissionIfNeeded();

        btnStart.setOnClickListener(v -> {
            sessionTimeline.clear();
            lastProcessedTimestampMs = 0L;
            totalSessionFaults = 0;
            lastAutoBackupCount = 0L;

            Intent intent = new Intent(this, VibrationAcquisitionService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
            tvStatus.setText("● ADQUIRINDO EM 1º PLANO (50 ms)");
            tvStatus.setTextColor(Color.parseColor("#3FB950"));
        });

        btnCalibrate.setOnClickListener(v -> {
            List<VibrationSample> window = VibrationAcquisitionService.getLatestSamplesSnapshot(100);
            if (window.size() < 20) {
                Toast.makeText(this, "Aguarde pelo menos 20 amostras para calibrar a máquina.", Toast.LENGTH_SHORT).show();
                return;
            }
            double newSigma = baselineCalibrator.calibrateFromWindow(window);
            tvCalibrationInfo.setText(String.format(Locale.US,
                    "Calibração Máquina: σ_op = %.3f m/s² | Limiar 3σ = %.3f m/s²",
                    newSigma, 3.0 * newSigma));
            Toast.makeText(this, "Baseline da máquina calibrado com sucesso!", Toast.LENGTH_SHORT).show();
        });

        btnInject.setOnClickListener(v -> {
            injectFaultPending = true;
            holdAlertUntilMs = System.currentTimeMillis() + 2000L;
            fusionCoordinator.broadcastStateAsync(System.currentTimeMillis(), 15.8, true);
        });

        btnCloudSync.setOnClickListener(v -> {
            triggerCloudBackup();
            Toast.makeText(this, "Backup enviado para fila assíncrona na nuvem!", Toast.LENGTH_SHORT).show();
        });

        btnStop.setOnClickListener(v -> {
            triggerCloudBackup();
            stopService(new Intent(this, VibrationAcquisitionService.class));
            tvStatus.setText("■ SERVIÇO PARADO");
            tvStatus.setTextColor(Color.parseColor("#8B949E"));
        });

        uiHandler.post(uiUpdater);
    }

    private void updateDashboard() {
        long t0 = System.nanoTime();

        long total = VibrationAcquisitionService.getTotalAcquiredCount();
        tvSampleCount.setText(String.format(Locale.US, "%,d", total));

        List<VibrationSample> recentBatch = VibrationAcquisitionService.getLatestSamplesSnapshot(64);
        if (recentBatch.isEmpty()) {
            tvCloudSyncStatus.setText(cloudBackupManager.getLastSyncStatus());
            return;
        }

        double activeSigma = baselineCalibrator.getCalibratedStdDev();
        double activeThreshold3Sigma = 3.0 * activeSigma;
        double currentPeerMag = fusionCoordinator.getPeerNodeMagnitude();

        VibrationSample latestEvaluated = null;

        for (int i = 0; i < recentBatch.size(); i++) {
            VibrationSample s = recentBatch.get(i);
            if (s.getTimestampMs() <= lastProcessedTimestampMs) {
                continue;
            }
            lastProcessedTimestampMs = s.getTimestampMs();

            if (injectFaultPending && i == recentBatch.size() - 1) {
                List<VibrationSample> single = new ArrayList<>(1);
                single.add(s);
                s = faultInjector.injectJumpFault(single, 6.0, 1.0).get(0);
                injectFaultPending = false;
            }

            double dev = Math.abs(s.getMagnitude() - GRAVITY_MS2);
            boolean isFault = dev > activeThreshold3Sigma;
            if (isFault) {
                totalSessionFaults++;
            }

            if (sessionTimeline.size() >= MAX_SESSION_POINTS) {
                sessionTimeline.remove(0);
            }
            sessionTimeline.add(new VibrationWaveformView.Point(
                    s.getTimestampMs(), s.getMagnitude(), currentPeerMag, isFault));
            latestEvaluated = s;
        }

        waveformView.setSessionTimeline(sessionTimeline, activeThreshold3Sigma, totalSessionFaults);

        if (latestEvaluated == null) {
            latestEvaluated = recentBatch.get(recentBatch.size() - 1);
        }

        VibrationSample calibratedSample = new VibrationSample(
                latestEvaluated.getTimestampMs(),
                latestEvaluated.getAx(),
                latestEvaluated.getAy(),
                latestEvaluated.getAz(),
                activeSigma
        );

        double resBefore = detector.computeRawResidual(calibratedSample);
        boolean grossError = detector.isGrossError(calibratedSample) || (System.currentTimeMillis() < holdAlertUntilMs);
        VibrationSample reconciled = reconciler.reconcile(calibratedSample, true);

        spectralDetector.processWindow(recentBatch, grossError);

        LocalDiagnosticAgent.DiagnosisState diagnosis = diagnosticAgent.classify(
                resBefore,
                activeThreshold3Sigma,
                grossError,
                spectralDetector.isSpectralAnomaly(),
                spectralDetector.getLastDominantFreqHz()
        );

        fusionCoordinator.broadcastStateAsync(
                latestEvaluated.getTimestampMs(),
                latestEvaluated.getMagnitude(),
                grossError
        );

        tvResidualBefore.setText(String.format(Locale.US, "Resíduo Bruto (Antes): %.4f m/s²", resBefore));

        if (grossError || reconciled == null) {
            tvResidualAfter.setText("Resíduo Reconciliado: AMOSTRA REJEITADA");
            tvResidualAfter.setTextColor(Color.parseColor("#F85149"));
        } else {
            double resAfter = detector.computeRawResidual(reconciled);
            tvResidualAfter.setText(String.format(Locale.US, "Resíduo Reconciliado (Depois): %.6f m/s²", resAfter));
            tvResidualAfter.setTextColor(Color.parseColor("#3FB950"));
        }

        tvGrossErrorStatus.setText(diagnosis.label);
        tvGrossErrorStatus.setTextColor(diagnosis.isFault ? Color.parseColor("#F85149") : Color.parseColor("#3FB950"));

        if (total - lastAutoBackupCount >= 200) {
            lastAutoBackupCount = total;
            triggerCloudBackup();
        }

        rtProfiler.recordCycleExecutionNs(System.nanoTime() - t0);

        tvSpectralSummary.setText(spectralDetector.formatSpectralSummary());
        tvSpectralSummary.setTextColor(spectralDetector.isSpectralAnomaly() ? Color.parseColor("#F85149") : Color.parseColor("#58A6FF"));

        tvRealTimeMetrics.setText(rtProfiler.formatSummary());
        tvRealTimeMetrics.setTextColor(rtProfiler.isSchedulable() ? Color.parseColor("#3FB950") : Color.parseColor("#F85149"));

        tvMultiNodeStatus.setText(fusionCoordinator.formatFusionSummary(grossError));
        tvMultiNodeStatus.setTextColor(fusionCoordinator.isDistributedConsensusFault(grossError) ? Color.parseColor("#F85149") : Color.parseColor("#D29922"));

        tvCloudSyncStatus.setText(cloudBackupManager.getLastSyncStatus());
    }

    private void triggerCloudBackup() {
        cloudBackupManager.enqueueSessionSnapshotAsync(
                VibrationAcquisitionService.getTotalAcquiredCount(),
                totalSessionFaults,
                baselineCalibrator.getCalibratedStdDev(),
                spectralDetector.getLastDominantFreqHz(),
                tvGrossErrorStatus.getText().toString()
        );
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
            }
        }
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(uiUpdater);
        fusionCoordinator.shutdown();
        if (cloudBackupManager != null) {
            cloudBackupManager.shutdown();
        }
        super.onDestroy();
    }
}