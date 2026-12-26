package net.macrodetector.telemetry;

import java.util.ArrayList;
import java.util.List;
import net.macrodetector.detectors.MathUtil;

/**
 * Stateless kinematic rotation turn analyzer.
 * Evaluates interior non-snap ticks against sinusoidal acceleration-deceleration curves,
 * dual-axis coupling ratios, cross-turn session gain stability, and mouse GCD conformity.
 */
public final class TurnAnalyzer {
    public static final double[][] CURVE_PROFILES = {
        {1.0, 3.0},
        {0.5, 3.0},
        {1.15, 3.0},
        {0.2, 4.0}
    };

    private TurnAnalyzer() {
    }

    public static EventTrack.TurnSummary analyzeTurn(
        long startTick,
        long endTick,
        double[] ys,
        double[] ps,
        double sumY,
        double sumP,
        boolean quantized
    ) {
        int n = ys.length;
        int yawDir = sumY >= 0 ? 1 : -1;
        int pitchDir = sumP >= 0 ? 1 : -1;
        boolean mono = true;
        for (int i = 0; i < n; i++) {
            if (Math.abs(ys[i]) > 0.35 && (ys[i] * yawDir) < -0.25) {
                mono = false;
            }
            if (Math.abs(ps[i]) > 0.35 && (ps[i] * pitchDir) < -0.25) {
                mono = false;
            }
        }

        // Exclude final snap tick (index n - 1) from interior curve fit
        int m = Math.max(3, n - 1);
        double[] actualSpeed = new double[m];
        double[] remYArr = new double[m];
        double[] remPArr = new double[m];
        double remY = Math.abs(sumY);
        double remP = Math.abs(sumP);
        double maxInteriorSpeed = 0.0;

        for (int i = 0; i < m; i++) {
            remYArr[i] = remY;
            remPArr[i] = remP;
            actualSpeed[i] = Math.hypot(ys[i], ps[i]);
            if (actualSpeed[i] > maxInteriorSpeed) {
                maxInteriorSpeed = actualSpeed[i];
            }
            remY = Math.max(0.0, remY - Math.abs(ys[i]));
            remP = Math.max(0.0, remP - Math.abs(ps[i]));
        }
        double startSpeedRatio = maxInteriorSpeed > 1e-6 ? actualSpeed[0] / maxInteriorSpeed : 0.0;

        int bestProfileIdx = 0;
        double bestScore = -1e9;
        double bestCorr = -1.0;
        double bestFitErr = 1.0;
        double bestDualErr = 1.0;
        double bestK = 0.0;

        double dualMinAxis = quantized ? 1.35 : 0.45;

        for (int pIdx = 0; pIdx < CURVE_PROFILES.length; pIdx++) {
            double aof = CURVE_PROFILES[pIdx][0];
            double aa = CURVE_PROFILES[pIdx][1];

            double[] predSpeed = new double[m];
            List<Double> kSamples = new ArrayList<>(m);
            List<Double> dualRatioErrs = new ArrayList<>(m);

            for (int i = 0; i < m; i++) {
                double ry = remYArr[i];
                double rp = remPArr[i];
                double tot = ry + rp;
                double accY = MathUtil.kinematicAcc(ry, true, aof, aa);
                double accP = MathUtil.kinematicAcc(rp, false, aof, aa);
                double ny = tot > 1e-6 ? ry / tot : 0.0;
                double np = tot > 1e-6 ? rp / tot : 0.0;
                double py = ny * accY;
                double pp = np * accP;
                predSpeed[i] = Math.hypot(py, pp);

                if (predSpeed[i] > 0.08 && actualSpeed[i] > 0.35) {
                    kSamples.add(actualSpeed[i] / predSpeed[i]);
                }

                double ay = Math.abs(ys[i]);
                double ap = Math.abs(ps[i]);
                if (ay >= dualMinAxis && ap >= dualMinAxis && ry >= 1.5 && rp >= 1.5 && accP > 0.1) {
                    double expectedRatio = (ry * accY) / (rp * accP);
                    if (expectedRatio > 0.05 && expectedRatio < 20.0) {
                        double obsRatio = ay / ap;
                        dualRatioErrs.add(Math.abs((obsRatio / expectedRatio) - 1.0));
                    }
                }
            }

            double corr = MathUtil.pearson(actualSpeed, predSpeed);
            double kMed = kSamples.isEmpty() ? 0.0 : MathUtil.medianList(kSamples);

            double absErrSum = 0.0;
            double actSum = 0.0;
            for (int i = 0; i < m; i++) {
                absErrSum += Math.abs(actualSpeed[i] - kMed * predSpeed[i]);
                actSum += actualSpeed[i];
            }
            double fitErr = actSum > 1e-6 ? absErrSum / actSum : 1.0;
            double dualErr = dualRatioErrs.isEmpty() ? -1.0 : MathUtil.meanList(dualRatioErrs);

            double rank = (1.0 - MathUtil.clamp(fitErr, 0.0, 1.0)) * 2.0
                + MathUtil.clamp(corr, -1.0, 1.0)
                - (dualErr >= 0.0 ? MathUtil.clamp(dualErr, 0.0, 1.0) * 0.8 : 0.0);
            if (rank > bestScore) {
                bestScore = rank;
                bestProfileIdx = pIdx;
                bestCorr = corr;
                bestFitErr = fitErr;
                bestDualErr = dualErr;
                bestK = kMed;
            }
        }

        double gcdConf = 0.0;
        double[] posDeltas = new double[n * 2];
        int idx = 0;
        for (int i = 0; i < n; i++) {
            if (Math.abs(ys[i]) > 0.008) posDeltas[idx++] = Math.abs(ys[i]);
            if (Math.abs(ps[i]) > 0.008) posDeltas[idx++] = Math.abs(ps[i]);
        }
        if (idx >= 4) {
            double[] trimmed = new double[idx];
            System.arraycopy(posDeltas, 0, trimmed, 0, idx);
            gcdConf = MathUtil.minecraftGcdConformity(trimmed);
        }

        return new EventTrack.TurnSummary(
            startTick, endTick, n, sumY, sumP, bestProfileIdx,
            bestCorr, bestFitErr, bestDualErr, bestK, mono, 0.0,
            startSpeedRatio, gcdConf
        );
    }
}
