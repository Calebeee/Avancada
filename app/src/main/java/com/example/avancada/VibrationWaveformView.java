package com.example.avancada;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;
import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class VibrationWaveformView extends View {

    public static class Point {
        public final long timestampMs;
        public final double magnitude;
        public final double peerMagnitude;
        public final boolean isFault;

        public Point(long timestampMs, double magnitude, double peerMagnitude, boolean isFault) {
            this.timestampMs = timestampMs;
            this.magnitude = magnitude;
            this.peerMagnitude = peerMagnitude;
            this.isFault = isFault;
        }
    }

    private final List<Point> points = new ArrayList<>();
    private double threshold3Sigma = 0.45;
    private int totalFaultCount = 0;
    private static final double CENTER_G = 9.80665;

    private final Paint refLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thresholdPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint normalWavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint peerWavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint faultSegmentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint faultDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint legendLocalPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint legendPeerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint faultBadgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path normalPath = new Path();
    private final Path peerPath = new Path();

    public VibrationWaveformView(Context context) {
        super(context);
        init();
    }

    public VibrationWaveformView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public VibrationWaveformView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        refLinePaint.setColor(Color.parseColor("#30363D"));
        refLinePaint.setStrokeWidth(2f);
        refLinePaint.setStyle(Paint.Style.STROKE);
        refLinePaint.setPathEffect(new DashPathEffect(new float[]{12f, 8f}, 0f));

        thresholdPaint.setColor(Color.parseColor("#21262D"));
        thresholdPaint.setStrokeWidth(1.5f);
        thresholdPaint.setStyle(Paint.Style.STROKE);
        thresholdPaint.setPathEffect(new DashPathEffect(new float[]{6f, 6f}, 0f));

        // Onda Nó Local (Verde)
        normalWavePaint.setColor(Color.parseColor("#3FB950"));
        normalWavePaint.setStrokeWidth(3.5f);
        normalWavePaint.setStyle(Paint.Style.STROKE);
        normalWavePaint.setStrokeJoin(Paint.Join.ROUND);

        // Onda Nó Par / 2º Celular (Azul Ciano)
        peerWavePaint.setColor(Color.parseColor("#38BDF8"));
        peerWavePaint.setStrokeWidth(2.8f);
        peerWavePaint.setStyle(Paint.Style.STROKE);
        peerWavePaint.setStrokeJoin(Paint.Join.ROUND);

        faultSegmentPaint.setColor(Color.parseColor("#F85149"));
        faultSegmentPaint.setStrokeWidth(4.5f);
        faultSegmentPaint.setStyle(Paint.Style.STROKE);

        faultDotPaint.setColor(Color.parseColor("#F85149"));
        faultDotPaint.setStyle(Paint.Style.FILL);

        labelPaint.setColor(Color.parseColor("#8B949E"));
        labelPaint.setTextSize(21f);

        legendLocalPaint.setColor(Color.parseColor("#3FB950"));
        legendLocalPaint.setTextSize(21f);
        legendLocalPaint.setFakeBoldText(true);

        legendPeerPaint.setColor(Color.parseColor("#38BDF8"));
        legendPeerPaint.setTextSize(21f);
        legendPeerPaint.setFakeBoldText(true);

        faultBadgePaint.setColor(Color.parseColor("#F85149"));
        faultBadgePaint.setTextSize(22f);
        faultBadgePaint.setFakeBoldText(true);
    }

    public void setSessionTimeline(List<Point> timelinePoints, double current3Sigma, int totalFaults) {
        points.clear();
        if (timelinePoints != null) {
            points.addAll(timelinePoints);
        }
        this.threshold3Sigma = Math.max(0.1, current3Sigma);
        this.totalFaultCount = totalFaults;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float padTop = 36f;
        float padBottom = 30f;
        float usableH = h - padTop - padBottom;
        float centerY = padTop + usableH / 2f;

        // Escala vertical automática considerando ambos os nós
        double maxSpan = Math.max(threshold3Sigma * 2.2, 2.0);
        for (Point p : points) {
            double devLocal = Math.abs(p.magnitude - CENTER_G);
            double devPeer = Math.abs(p.peerMagnitude - CENTER_G);
            double maxDev = Math.max(devLocal, devPeer);
            if (maxDev * 1.15 > maxSpan) {
                maxSpan = Math.min(maxDev * 1.15, 14.0);
            }
        }

        // Linha central 1g e faixas +-3sigma
        canvas.drawLine(0, centerY, w, centerY, refLinePaint);
        float dyThresh = (float) ((threshold3Sigma / maxSpan) * (usableH / 2f));
        if (centerY - dyThresh > padTop) {
            canvas.drawLine(0, centerY - dyThresh, w, centerY - dyThresh, thresholdPaint);
            canvas.drawLine(0, centerY + dyThresh, w, centerY + dyThresh, thresholdPaint);
        }

        // Legenda superior (Nó Local vs Nó Par + Contador de Falhas)
        canvas.drawText("— Nó Local", 12f, 24f, legendLocalPaint);
        canvas.drawText("— Nó Par (UDP)", 135f, 24f, legendPeerPaint);

        if (totalFaultCount > 0) {
            String badge = String.format(Locale.US, "● Falhas: %d", totalFaultCount);
            canvas.drawText(badge, w - 155f, 24f, faultBadgePaint);
        } else {
            canvas.drawText("● 0 falhas", w - 115f, 24f, labelPaint);
        }

        canvas.drawText("1g (9.81)", 12f, centerY - 8f, labelPaint);

        if (points.size() < 2) {
            canvas.drawText("Aguardando histórico...", w / 2f - 105f, centerY + 32f, labelPaint);
            return;
        }

        normalPath.reset();
        peerPath.reset();
        float stepX = w / (float) (points.size() - 1);

        for (int i = 0; i < points.size(); i++) {
            Point p = points.get(i);
            float x = i * stepX;

            double deltaLocal = p.magnitude - CENTER_G;
            float normLocal = (float) Math.max(-1.0, Math.min(1.0, deltaLocal / maxSpan));
            float yLocal = centerY - normLocal * (usableH / 2f);

            double deltaPeer = p.peerMagnitude - CENTER_G;
            float normPeer = (float) Math.max(-1.0, Math.min(1.0, deltaPeer / maxSpan));
            float yPeer = centerY - normPeer * (usableH / 2f);

            if (i == 0) {
                normalPath.moveTo(x, yLocal);
                peerPath.moveTo(x, yPeer);
            } else {
                normalPath.lineTo(x, yLocal);
                peerPath.lineTo(x, yPeer);
            }
        }

        // Desenha primeiro a onda azul do Nó Par, depois a verde do Nó Local e por cima as falhas vermelhas
        canvas.drawPath(peerPath, peerWavePaint);
        canvas.drawPath(normalPath, normalWavePaint);

        for (int i = 1; i < points.size(); i++) {
            Point prev = points.get(i - 1);
            Point curr = points.get(i);
            if (curr.isFault || prev.isFault) {
                float x1 = (i - 1) * stepX;
                float y1 = centerY - (float) Math.max(-1.0, Math.min(1.0, (prev.magnitude - CENTER_G) / maxSpan)) * (usableH / 2f);
                float x2 = i * stepX;
                float y2 = centerY - (float) Math.max(-1.0, Math.min(1.0, (curr.magnitude - CENTER_G) / maxSpan)) * (usableH / 2f);
                canvas.drawLine(x1, y1, x2, y2, faultSegmentPaint);
            }
            if (curr.isFault) {
                float x2 = i * stepX;
                float y2 = centerY - (float) Math.max(-1.0, Math.min(1.0, (curr.magnitude - CENTER_G) / maxSpan)) * (usableH / 2f);
                canvas.drawCircle(x2, y2, 6.5f, faultDotPaint);
            }
        }

        long durationSec = Math.max(0L, (points.get(points.size() - 1).timestampMs - points.get(0).timestampMs) / 1000L);
        canvas.drawText("0s", 12f, h - 8f, labelPaint);
        String endLabel = durationSec + "s";
        canvas.drawText(endLabel, w - (endLabel.length() * 14f) - 12f, h - 8f, labelPaint);
    }
}