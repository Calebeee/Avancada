package com.example.avancada.estimation;

import com.example.avancada.domain.VibrationSample;
import java.util.List;
import java.util.Locale;

public class SpectralAnomalyDetector {

    public static final int FFT_SIZE = 64; // Potência de 2 (3,2 s a 20 Hz)
    private static final double SAMPLING_FREQ_HZ = 20.0;
    private static final double ALPHA_EWMA = 0.08;

    // Buffers pré-alocados em memória constante O(1)
    private final double[] real = new double[FFT_SIZE];
    private final double[] imag = new double[FFT_SIZE];

    private double baselineSpectralEnergy = 0.5;
    private double baselineEnergyVar = 0.1;
    private boolean initialized = false;
    private boolean learningFrozen = false;

    private double lastDominantFreqHz = 0.0;
    private double lastSpectralEnergy = 0.0;
    private boolean lastSpectralAnomaly = false;

    public synchronized void processWindow(List<VibrationSample> samples, boolean grossErrorActive) {
        if (samples == null || samples.size() < FFT_SIZE) {
            return;
        }

        int offset = samples.size() - FFT_SIZE;
        double mean = 0.0;
        for (int i = 0; i < FFT_SIZE; i++) {
            mean += samples.get(offset + i).getMagnitude();
        }
        mean /= FFT_SIZE;

        // Remove componente DC (1g) e aplica janela de Hann
        for (int i = 0; i < FFT_SIZE; i++) {
            double hann = 0.5 * (1.0 - Math.cos(2.0 * Math.PI * i / (FFT_SIZE - 1)));
            real[i] = (samples.get(offset + i).getMagnitude() - mean) * hann;
            imag[i] = 0.0;
        }

        fftRadix2(real, imag);

        double energy = 0.0;
        double maxMag = -1.0;
        int peakBin = 1;

        // Avalia bins positivos (1 até Nyquist = 32 -> 0,3125 Hz a 10 Hz)
        for (int k = 1; k < FFT_SIZE / 2; k++) {
            double mag = Math.hypot(real[k], imag[k]);
            energy += mag * mag;
            if (mag > maxMag) {
                maxMag = mag;
                peakBin = k;
            }
        }

        lastSpectralEnergy = energy / (FFT_SIZE / 2.0);
        lastDominantFreqHz = peakBin * (SAMPLING_FREQ_HZ / FFT_SIZE);

        if (!initialized) {
            baselineSpectralEnergy = Math.max(lastSpectralEnergy, 0.05);
            baselineEnergyVar = 0.05;
            initialized = true;
            lastSpectralAnomaly = false;
            return;
        }

        double stdEnergy = Math.sqrt(Math.max(baselineEnergyVar, 1e-4));
        boolean energySpike = lastSpectralEnergy > (baselineSpectralEnergy + 3.5 * stdEnergy);
        lastSpectralAnomaly = grossErrorActive || energySpike;

        // Congela atualização online se houver anomalia ou erro grosseiro
        learningFrozen = lastSpectralAnomaly;
        if (!learningFrozen) {
            double diff = lastSpectralEnergy - baselineSpectralEnergy;
            baselineSpectralEnergy += ALPHA_EWMA * diff;
            baselineEnergyVar = (1.0 - ALPHA_EWMA) * (baselineEnergyVar + ALPHA_EWMA * diff * diff);
        }
    }

    private void fftRadix2(double[] re, double[] im) {
        int n = re.length;
        int j = 0;
        for (int i = 0; i < n; i++) {
            if (i < j) {
                double tr = re[i]; re[i] = re[j]; re[j] = tr;
                double ti = im[i]; im[i] = im[j]; im[j] = ti;
            }
            int m = n >> 1;
            while (m >= 1 && j >= m) {
                j -= m;
                m >>= 1;
            }
            j += m;
        }

        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2.0 * Math.PI / len;
            double wlenRe = Math.cos(ang);
            double wlenIm = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double wRe = 1.0;
                double wIm = 0.0;
                for (int k = 0; k < len / 2; k++) {
                    double uRe = re[i + k];
                    double uIm = im[i + k];
                    double vRe = re[i + k + len / 2] * wRe - im[i + k + len / 2] * wIm;
                    double vIm = re[i + k + len / 2] * wIm + im[i + k + len / 2] * wRe;
                    re[i + k] = uRe + vRe;
                    im[i + k] = uIm + vIm;
                    re[i + k + len / 2] = uRe - vRe;
                    im[i + k + len / 2] = uIm - vIm;
                    double nextWRe = wRe * wlenRe - wIm * wlenIm;
                    wIm = wRe * wlenIm + wIm * wlenRe;
                    wRe = nextWRe;
                }
            }
        }
    }

    public synchronized String formatSpectralSummary() {
        String state = learningFrozen ? "CONGELADO" : "APRENDENDO";
        return String.format(Locale.US,
                "Pico FFT: %.2f Hz | Energia: %.3f | Modelo: %s",
                lastDominantFreqHz, lastSpectralEnergy, state);
    }

    public synchronized boolean isSpectralAnomaly() {
        return lastSpectralAnomaly;
    }

    public synchronized double getLastDominantFreqHz() {
        return lastDominantFreqHz;
    }

    public synchronized double getLastSpectralEnergy() {
        return lastSpectralEnergy;
    }
}