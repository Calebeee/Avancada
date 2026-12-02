package com.example.avancada.concurrency;

import java.util.Locale;

public class RealTimeProfiler {

    private static final double PERIOD_MS = 50.0; // 20 Hz
    private static final double LIU_LAYLAND_BOUND_N = 0.6931; // ln(2)

    private long sampleCount = 0L;
    private double sumExecMs = 0.0;
    private double worstCaseExecMs = 0.0;
    private double lastExecMs = 0.0;

    public synchronized void recordCycleExecutionNs(long durationNs) {
        double execMs = durationNs / 1_000_000.0;
        lastExecMs = execMs;
        sumExecMs += execMs;
        sampleCount++;
        if (execMs > worstCaseExecMs) {
            worstCaseExecMs = execMs;
        }
    }

    public synchronized double getMeanExecMs() {
        return sampleCount == 0 ? 0.0 : (sumExecMs / sampleCount);
    }

    public synchronized double getWorstCaseExecMs() {
        return worstCaseExecMs;
    }

    public synchronized double getLastExecMs() {
        return lastExecMs;
    }

    public synchronized double getCpuUtilization() {
        return worstCaseExecMs / PERIOD_MS;
    }

    public synchronized boolean isSchedulable() {
        return getCpuUtilization() <= LIU_LAYLAND_BOUND_N;
    }

    public synchronized String formatSummary() {
        double uPct = getCpuUtilization() * 100.0;
        String status = isSchedulable() ? "ESCALONÁVEL" : "SOBRECARGA";
        return String.format(Locale.US,
                "Ci médio: %.2f ms | WCET: %.2f ms | U: %.1f%% (%s)",
                getMeanExecMs(), worstCaseExecMs, uPct, status);
    }
}