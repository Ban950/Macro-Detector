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

/**
 * 1:1 source-verified detector for Kinematic 4.1.17-beta AutoKiller & TrackedEntityAimPoint:
 * 1. AutoKiller.tryAttackTarget discrete swing-edge distribution:
 *    nextAttackDelayMs = random.nextInt(150) + 50 (+ random.nextInt(150) with p=0.02), checked via strictly `>`.
 *    At 20 TPS (50ms/tick): 0% 1-tick gaps, ~98% uniformly in {2, 3, 4} ticks, ~2% in {5, 6, 7} ticks.
 *    Cleanly separates from legit high-CPS PvP jitter-clickers (heavy 1-tick gaps) and slow human clickers (5+ gaps).
 * 2. TrackedEntityAimPoint + EntityAimPointTracker:
 *    - Target height clamp [minHeightFraction in [0.18, 0.26], maxHeightFraction in [0.78, 0.84]].
 *    - AR(1) aim-offset refresh interval: I_n = 0.2 * I_{n-1} + U(400, 900)ms -> stationary mean 812.5ms (10-23t).
 */
public final class CombatSwingCadenceCheck implements MacroCheck {
    @Override
    public String id() {
        return "combat.swing_cadence";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.SwingEdge> edges = track.eventTrack().swingEdges();
        List<Integer> burstGaps = new ArrayList<>();
        int countFast1t = 0; // true 20 TPS 1-tick click (< 55ms)
        int countLag1t = 0;  // low-TPS 1-tick click (>= 55ms, e.g. 17 TPS where 50..58ms triggers on tick 1)
        int count2 = 0;
        int count3 = 0;
        int count4 = 0;
        int count567 = 0;
        int count8plus = 0;

        for (EventTrack.SwingEdge e : edges) {
            int g = e.gapTicks();
            if (g < 1 || g > 12) {
                continue; // ignore inter-engagement pauses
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

            // Require ALL THREE buckets {2, 3, 4} to be populated (specifically count2 >= 2!)
            // so a legit 7-8 CPS PvP player whose <3t swings were throttled to 3t by LivingEntity.swing()
            // (count2 == 0, count3 > 0, count4 > 0) can NEVER false-flag.
            boolean underLowTps = countLag1t >= 1 && countFast1t == 0;
            boolean allBucketsPresent = count2 >= 2 && count3 >= 2
                && (count4 >= 2 || (underLowTps && count4 >= 1));
            double minBucket = underLowTps
                ? Math.min(count2, count3)
                : Math.min(count2, Math.min(count3, count4));
            double maxBucket = Math.max(count2, Math.max(count3, count4));
            double balanceRatio = maxBucket > 0 ? (minBucket / maxBucket) : 0.0;

            // AutoKiller exact signature:
            // nextInt(150) + 50 (+ nextInt(150) with p=0.02) -> uniform 1/3-1/3-1/3 across {2,3,4}t at 20 TPS.
            // Require balanced {2,3,4} flatness (balanceRatio >= 0.40 at 20 TPS, >= 0.25 under low TPS)
            // and tight tail567 <= 0.08 so unimodal log-normal 7-9 CPS human clickers do not false-flag.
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
                // Bonus if observed rare 2% tail in {5,6,7}
                if (count567 >= 1 && tail567Frac <= 0.06) {
                    cadenceScore = Math.min(100.0, cadenceScore + 6.0);
                }
            }
        }

        // 2. TrackedEntityAimPoint AR(1) 812.5ms refresh & height clamp [0.18..0.26, 0.78..0.84]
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
                // Detect discrete aim-offset refresh step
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
            // AR(1) stationary mean is 812.5ms (range ~500-1125ms)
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

        // When combat target telemetry is available, AutoKiller aims via TrackedEntityAimPoint
        // (tight yaw tracking <= 8.0 deg avg error); noisy legit PvP clicking with wide aim scatter
        // and no TrackedEntityAimPoint AR(1) signature should not false-flag on swing cadence alone.
        double avgAbsYawErr = yawErrCount > 0 ? (absYawErrSum / yawErrCount) : 0.0;
        if (cadenceScore > 0.0 && aimPointScore == 0.0 && yawErrCount >= 15 && avgAbsYawErr > 8.0) {
            cadenceScore = 0.0;
        }

        if (cadenceScore <= 0.0 && aimPointScore <= 0.0) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.COMBAT);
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
        return new CheckHit(id(), MacroFamily.KINEMATIC, MacroCategory.COMBAT, score, confidence, evidence);
    }
}
