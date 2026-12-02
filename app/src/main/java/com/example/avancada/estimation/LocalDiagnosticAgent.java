package com.example.avancada.estimation;

public class LocalDiagnosticAgent {

    public enum DiagnosisState {
        NORMAL("OPERAÇÃO NOMINAL (1g ESTÁVEL)", false),
        SPECTRAL_WARNING("ALERTA ESPECTRAL (DESBALANCEAMENTO)", true),
        GROSS_IMPACT("ERRO GROSSEIRO / IMPACTO REJEITADO", true),
        CRITICAL_COMPOUND("FALHA CRÍTICA COMPOSTA (TEMPO + FFT)", true);

        public final String label;
        public final boolean isFault;

        DiagnosisState(String label, boolean isFault) {
            this.label = label;
            this.isFault = isFault;
        }
    }

    private boolean fallbackActive = false;

    /**
     * Combina inferência espectral + resíduo 3σ com fallback determinístico (RuleEngine).
     */
    public synchronized DiagnosisState classify(double rawResidual, double threshold3Sigma,
                                                boolean grossError, boolean spectralAnomaly,
                                                double dominantFreqHz) {
        // Verificação de sanidade do modelo (Fallback RuleEngine)
        if (Double.isNaN(rawResidual) || Double.isNaN(dominantFreqHz) || threshold3Sigma <= 0.0) {
            fallbackActive = true;
            return (rawResidual > 0.45) ? DiagnosisState.GROSS_IMPACT : DiagnosisState.NORMAL;
        }

        fallbackActive = false;

        if (grossError && spectralAnomaly) {
            return DiagnosisState.CRITICAL_COMPOUND;
        }
        if (grossError) {
            return DiagnosisState.GROSS_IMPACT;
        }
        if (spectralAnomaly) {
            return DiagnosisState.SPECTRAL_WARNING;
        }
        return DiagnosisState.NORMAL;
    }

    public synchronized boolean isFallbackActive() {
        return fallbackActive;
    }
}
