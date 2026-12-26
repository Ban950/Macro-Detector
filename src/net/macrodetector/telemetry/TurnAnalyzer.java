package net.macrodetector.telemetry;

import java.util.ArrayList;
import java.util.List;
import net.macrodetector.detectors.MathUtil;
import net.macrodetector.provenance.PinnedConstants;

public final class TurnAnalyzer {

    public static final double[][] CURVE_PROFILES = {
        {1.0, 3.0},
        {0.5, 3.0},
        {1.15, 3.0}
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
                double accY = MathUtil.motionAcc(ry, true, aof, aa);
                double accP = MathUtil.motionAcc(rp, false, aof, aa);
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

        double[] curve = fitVelocityBell(ys, ps);
        return new EventTrack.TurnSummary(
            startTick, endTick, n, sumY, sumP, bestProfileIdx,
            bestCorr, bestFitErr, bestDualErr, bestK, mono, 0.0,
            startSpeedRatio, gcdConf,
            curve[0], curve[1], curve[2]
        );
    }

    public static double[] fitVelocityBell(double[] ys, double[] ps) {
        int n = ys.length;
        int m = Math.max(3, n - 1);
        double[] obs = new double[m];
        double total = 0.0;
        for (int i = 0; i < m; i++) {
            obs[i] = Math.hypot(ys[i], ps[i]);
            total += obs[i];
        }
        if (total < 1e-6) {
            return new double[]{0.0, 1.0, 0.0};
        }
        double bestCorr = -1.0;
        double bestErr = 1.0;
        double bestPeak = 0.0;
        double mSec = m * 0.05;
        double twoPi = Math.sqrt(PinnedConstants.PROFILE_B_BELL_VELOCITY_TWO_PI);
        for (double sigma = 0.10; sigma <= 0.5001; sigma += 0.025) {
            double peak = 1.0 / (1.0 + Math.exp(PinnedConstants.PROFILE_B_BELL_Z * sigma));
            for (double a = Math.max(0.10, mSec * 0.85); a <= mSec * 1.35 + 1e-9; a += 0.02) {
                double cached = a / (2.0 * Math.sinh(PinnedConstants.PROFILE_B_BELL_Z * sigma));
                if (cached <= 1e-9) {
                    continue;
                }
                double next = -cached * Math.exp(-PinnedConstants.PROFILE_B_BELL_Z * sigma);
                double[] pred = new double[m];
                for (int i = 0; i < m; i++) {
                    double t = (i + 0.5) * 0.05;
                    if (t >= a) {
                        pred[i] = 0.0;
                        continue;
                    }
                    double value = t - next;
                    if (value <= 1e-9) {
                        pred[i] = 0.0;
                        continue;
                    }
                    double y = (Math.log(value) - Math.log(cached)) / sigma;
                    pred[i] = Math.exp(PinnedConstants.PROFILE_B_BELL_VELOCITY_EXP * y * y)
                        / (twoPi * sigma * value) / PinnedConstants.PROFILE_B_BELL_VELOCITY_SCALE;
                }
                double dot = 0.0;
                double denom = 0.0;
                for (int i = 0; i < m; i++) {
                    dot += obs[i] * pred[i];
                    denom += pred[i] * pred[i];
                }
                if (denom < 1e-12) {
                    continue;
                }
                double scale = dot / denom;
                double absErr = 0.0;
                for (int i = 0; i < m; i++) {
                    absErr += Math.abs(obs[i] - scale * pred[i]);
                }
                double fitErr = absErr / total;
                double corr = MathUtil.pearson(obs, pred);
                if (corr > bestCorr || (corr == bestCorr && fitErr < bestErr)) {
                    bestCorr = corr;
                    bestErr = fitErr;
                    bestPeak = peak;
                }
            }
        }
        return new double[]{Math.max(0.0, bestCorr), bestErr, bestPeak};
    }
}
