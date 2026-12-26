package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.model.TickSample;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

public final class CombatSwingCadenceCheck implements MacroCheck {
    @Override
    public String id() {
        return "combat.swing_cadence";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.SwingEdge> edges = track.eventTrack().swingEdges();
        List<Integer> burstGaps = new ArrayList<>();
        int countFast1t = 0;
        int countLag1t = 0;
        int count2 = 0;
        int count3 = 0;
        int count4 = 0;
        int count567 = 0;
        int count8plus = 0;

        for (EventTrack.SwingEdge e : edges) {
            int g = e.gapTicks();
            if (g < 1 || g > 12) {
                continue;
            }
            burstGaps.add(g);
            if (g == 1) {
                if (e.gapMs() >= 55L) countLag1t++;
                else countFast1t++;
            }
            else if (g == 2) count2++;
            else if (g == 3) count3++;
            else if (g == 4) count4++;
            else if (g <= 7) count567++;
            else count8plus++;
        }

        double cadenceScore = 0.0;
        double in234Frac = 0.0;
        double oneTickFrac = 0.0;
        int nEdges = burstGaps.size();

        if (nEdges >= 14) {
            int count1 = countFast1t + countLag1t;
            double fastOneTickFrac = (double) countFast1t / nEdges;
            oneTickFrac = (double) count1 / nEdges;
            in234Frac = (double) (count2 + count3 + count4) / nEdges;
            double inValidBulkFrac = (double) (countLag1t + count2 + count3 + count4) / nEdges;
            double tail567Frac = (double) count567 / nEdges;
            double highFrac = (double) count8plus / nEdges;

            boolean underLowTps = countLag1t >= 1 && countFast1t == 0;
            boolean allBucketsPresent = count2 >= 2 && count3 >= 2
                && (count4 >= 2 || (underLowTps && count4 >= 1));
            double minBucket = underLowTps
                ? Math.min(count2, count3)
                : Math.min(count2, Math.min(count3, count4));
            double maxBucket = Math.max(count2, Math.max(count3, count4));
            double balanceRatio = maxBucket > 0 ? (minBucket / maxBucket) : 0.0;

            double minBalance = underLowTps ? 0.25 : 0.40;
            if (fastOneTickFrac <= 0.04
                && oneTickFrac <= 0.14
                && inValidBulkFrac >= 0.88
                && tail567Frac <= 0.08
                && highFrac <= 0.04
                && allBucketsPresent
                && balanceRatio >= minBalance) {
                cadenceScore += MathUtil.clamp((0.04 - fastOneTickFrac) / 0.04, 0.0, 1.0) * 28.0;
                cadenceScore += MathUtil.clamp((inValidBulkFrac - 0.82) / 0.16, 0.0, 1.0) * 38.0;
                cadenceScore += 18.0;
                cadenceScore += MathUtil.clamp(balanceRatio / 0.65, 0.0, 1.0) * 16.0;

                if (count567 >= 1 && tail567Frac <= 0.06) {
                    cadenceScore = Math.min(100.0, cadenceScore + 6.0);
                }
            }
        }

        int targetSamples = 0;
        int clampedSamples = 0;
        double absYawErrSum = 0.0;
        int yawErrCount = 0;
        List<Long> refreshIntervalsMs = new ArrayList<>();
        double prevH = Double.NaN;
        double prevYawErr = Double.NaN;
        long lastRefreshMs = -1L;

        int ringN = track.size();
        for (int i = 0; i < ringN; i++) {
            TickSample s = track.get(i);
            if (!s.hasCombatTarget() || Double.isNaN(s.targetAimHeightFrac())) {
                continue;
            }
            targetSamples++;
            if (!Double.isNaN(s.targetYawErrDeg())) {
                absYawErrSum += Math.abs(s.targetYawErrDeg());
                yawErrCount++;
            }
            double h = s.targetAimHeightFrac();
            if (h >= 0.15 && h <= 0.87) {
                clampedSamples++;
            }
            if (!Double.isNaN(prevH) && !Double.isNaN(prevYawErr)) {
                double dh = Math.abs(h - prevH);
                double dy = Math.abs(s.targetYawErrDeg() - prevYawErr);

                if (dh >= 0.06 || dy >= 2.2) {
                    if (lastRefreshMs > 0) {
                        long dtMs = s.timestampMs() - lastRefreshMs;
                        if (dtMs >= 350L && dtMs <= 1400L) {
                            refreshIntervalsMs.add(dtMs);
                        }
                    }
                    lastRefreshMs = s.timestampMs();
                }
            } else {
                lastRefreshMs = s.timestampMs();
            }
            prevH = h;
            prevYawErr = s.targetYawErrDeg();
        }

        double aimPointScore = 0.0;
        double clampRatio = targetSamples > 0 ? (double) clampedSamples / targetSamples : 0.0;
        double avgRefreshMs = refreshIntervalsMs.isEmpty() ? 0.0 : MathUtil.meanList(refreshIntervalsMs);
        if (targetSamples >= 15 && clampRatio >= 0.88 && refreshIntervalsMs.size() >= 3) {

            if (avgRefreshMs >= 620.0 && avgRefreshMs <= 1020.0) {
                int inAr1Band = 0;
                for (long dt : refreshIntervalsMs) {
                    if (dt >= 450L && dt <= 1180L) {
                        inAr1Band++;
                    }
                }
                double bandRatio = (double) inAr1Band / refreshIntervalsMs.size();
                if (bandRatio >= 0.80) {
                    aimPointScore = Math.min(90.0, 45.0 + clampRatio * 20.0 + bandRatio * 25.0);
                }
            }
        }

        double avgAbsYawErr = yawErrCount > 0 ? (absYawErrSum / yawErrCount) : 0.0;
        if (cadenceScore > 0.0 && aimPointScore == 0.0 && yawErrCount >= 15 && avgAbsYawErr > 8.0) {
            cadenceScore = 0.0;
        }

        if (cadenceScore <= 0.0 && aimPointScore <= 0.0) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.COMBAT);
        }

        double score;
        if (cadenceScore > 0.0 && aimPointScore > 0.0) {
            score = Math.min(100.0, Math.max(cadenceScore, aimPointScore) + 14.0);
        } else {
            score = Math.max(cadenceScore, aimPointScore);
        }

        double confidence = MathUtil.clamp(
            0.50 + Math.min(0.32, nEdges * 0.012) + (aimPointScore > 0.0 ? 0.14 : 0.0),
            0.0, 0.96
        );
        String evidence = String.format(
            Locale.ROOT,
            "swings=%d(1t=%.0f%%,234t=%.0f%%,567t=%d), aimClamp=%.0f%%(ref=%.0fms)",
            nEdges, oneTickFrac * 100.0, in234Frac * 100.0, count567,
            clampRatio * 100.0, avgRefreshMs
        );
        return CheckHit.primary(id(), MacroFamily.PROFILE_A, MacroCategory.COMBAT, score, confidence, evidence, "combat.swing_cadence");
    }
}
