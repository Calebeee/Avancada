package com.example.avancada.estimation;

import com.example.avancada.domain.VibrationSample;
import java.util.List;

public class BaselineCalibrator {

    private static final double GRAVITY_MS2 = 9.80665;
    private static final double MIN_OPERATIONAL_STD_DEV = 0.15;

    private volatile double calibratedStdDev = MIN_OPERATIONAL_STD_DEV;
    private volatile double baselineMeanMagnitude = GRAVITY_MS2;
    private volatile boolean calibrated = false;

    public synchronized double calibrateFromWindow(List<VibrationSample> window) {
        if (window == null || window.size() < 10) {
            return calibratedStdDev;
        }

        double sumMag = 0.0;
        for (VibrationSample s : window) {
            sumMag += s.getMagnitude();
        }
        double mean = sumMag / window.size();

        double sumSqDiff = 0.0;
        for (VibrationSample s : window) {
            double diff = s.getMagnitude() - mean;
            sumSqDiff += diff * diff;
        }

        double sampleStdDev = Math.sqrt(sumSqDiff / (window.size() - 1));
        this.baselineMeanMagnitude = mean;
        this.calibratedStdDev = Math.max(sampleStdDev, MIN_OPERATIONAL_STD_DEV);
        this.calibrated = true;
        return this.calibratedStdDev;
    }

    public synchronized void resetToStaticDefault() {
        this.baselineMeanMagnitude = GRAVITY_MS2;
        this.calibratedStdDev = MIN_OPERATIONAL_STD_DEV;
        this.calibrated = false;
    }

    public double getCalibratedStdDev() {
        return calibratedStdDev;
    }

    public double getBaselineMeanMagnitude() {
        return baselineMeanMagnitude;
    }

    public boolean isCalibrated() {
        return calibrated;
    }
}