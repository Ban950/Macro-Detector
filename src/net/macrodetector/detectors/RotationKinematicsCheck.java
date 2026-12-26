package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;
import net.macrodetector.telemetry.TurnSegment;

/**
 * 1:1 source-verified detector for Kinematic 4.1.17-beta RotationController:
 * - Acceleration curve: acc(rem) = AA * (clamp(maxAngle, 30, 130) / 180) * sin(pi * p) - AOF * p + 1.2
 *   across all 4 verified (AOF, AA) profiles: (1.0, 3.0), (0.5, 3.0), (1.15, 3.0), Voidgloom (0.2, 4.0).
 * - Excludes final snapToGcdTarget tick from Pearson r, dual-axis ratio, and K_session gain math.
 * - Verifies exact dual-axis ratio: (|dY_i| / |dP_i|) / ((remY_i * acc_yaw) / (remP_i * acc_pitch)) ~= 1.0.
 * - Verifies cross-turn session gain constancy K_session = |d_i| / (norm_i * acc_i) over the 10-min EventTrack.
 * - Verifies Minecraft mouse sensitivity GCD conformity when !isNetworkQuantized().
 */
public final class RotationKinematicsCheck implements MacroCheck {
    private static final String[] PROFILE_NAMES = {"default", "fast", "slow", "voidgloom"};

    @Override
    public String id() {
        return "rotation.kinematics";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        boolean quantized = track.isNetworkQuantized();
        double overshootLimit = quantized ? 1.60 : 0.35;

        // Combine long-horizon EventTrack turn summaries with any current ring-buffer turns
        List<EventTrack.TurnSummary> allTurns = new ArrayList<>(track.eventTrack().turnSummaries());
        Set<Long> seenStarts = new HashSet<>();
        for (EventTrack.TurnSummary ts : allTurns) {
            seenStarts.add(ts.startTick());
        }
        List<TurnSegment> ringTurns = track.extractTurnSegments(0.35, 12.0, 4);
        for (TurnSegment seg : ringTurns) {
            if (!seenStarts.contains(seg.startTick())) {
                EventTrack.TurnSummary sum = EventTrack.analyzeTurn(
                    seg.startTick(), seg.endTick(),
                    seg.yawSteps(), seg.pitchSteps(),
                    seg.totalDeltaYaw(), seg.totalDeltaPitch(),
                    quantized
                );
                allTurns.add(new EventTrack.TurnSummary(
                    sum.startTick(), sum.endTick(), sum.lengthTicks(),
                    sum.totalDeltaYaw(), sum.totalDeltaPitch(),
                    sum.bestProfileIdx(), sum.interiorCorr(), sum.interiorFitErr(),
                    sum.dualAxisRatioErr(), sum.kSessionEstimate(),
                    seg.monotonicYaw() && seg.monotonicPitch(),
                    seg.overshootDeg(), sum.startSpeedRatio(), sum.gcdConformity()
                ));
            }
        }

        if (allTurns.size() < 2) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.ROTATION);
        }

        double fitErrLimit = quantized ? 0.24 : 0.14;
        double dualErrLimit = quantized ? 0.34 : 0.18;
        double corrFloor = quantized ? Math.min(0.70, config.kinematicCurveCorrelationMin - 0.10) : config.kinematicCurveCorrelationMin;

        int monotonicZeroOvershoot = 0;
        List<EventTrack.TurnSummary> matchedList = new ArrayList<>();

        for (EventTrack.TurnSummary t : allTurns) {
            boolean cleanLock = t.monotonic() && t.overshootDeg() <= overshootLimit;
            if (cleanLock) {
                monotonicZeroOvershoot++;
            }
            if (!cleanLock) {
                continue;
            }
            // Reject symmetric zero-start Bezier S-curves (Heuristic starts near 0; Kinematic starts at acc(0) >= 1.2)
            if (t.lengthTicks() >= 5 && t.startSpeedRatio() < 0.34 && t.interiorFitErr() > 0.14) {
                continue;
            }
            // Feasible Kinematic K_session range: 0.35634 * 24 * user * rnd * sc_offset (~8.55 default)
            if (t.kSessionEstimate() < 2.2 || t.kSessionEstimate() > 36.0) {
                continue;
            }

            boolean dualOk = t.dualAxisRatioErr() < 0.0 || t.dualAxisRatioErr() <= dualErrLimit;
            boolean curveOk = t.interiorFitErr() <= fitErrLimit
                && (t.interiorCorr() >= corrFloor || t.interiorFitErr() <= (quantized ? 0.15 : 0.08));

            if (curveOk && dualOk) {
                matchedList.add(t);
            }
        }

        if (matchedList.size() < 2) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.ROTATION);
        }

        // Outlier-resistant dominant K_session cluster extraction:
        // sessionSpeedMultiplier is static final per JVM, but occasional GhostHealingTask (a-h 2.0x)
        // or MouseWiggle (wi 0.7..0.9x) turns shift K temporarily and must not erase the dominant cluster.
        double maxKCv = quantized ? 0.24 : 0.15;
        double clusterBand = maxKCv * 1.45;
        List<EventTrack.TurnSummary> bestCluster = List.of();
        double bestClusterCv = Double.MAX_VALUE;
        for (EventTrack.TurnSummary seed : matchedList) {
            double kCenter = seed.kSessionEstimate();
            List<EventTrack.TurnSummary> cand = new ArrayList<>();
            List<Double> candK = new ArrayList<>();
            for (EventTrack.TurnSummary t : matchedList) {
                if (Math.abs(t.kSessionEstimate() - kCenter) / Math.max(1e-6, kCenter) <= clusterBand) {
                    cand.add(t);
                    candK.add(t.kSessionEstimate());
                }
            }
            if (cand.size() >= 2) {
                double cv = MathUtil.coefficientOfVariation(candK);
                if (cand.size() > bestCluster.size() || (cand.size() == bestCluster.size() && cv < bestClusterCv)) {
                    bestCluster = cand;
                    bestClusterCv = cv;
                }
            }
        }

        int minClusterSize = Math.max(2, (int) Math.ceil(matchedList.size() * 0.60));
        if (bestCluster.size() < minClusterSize || bestClusterCv > maxKCv) {
            // If K_session varies widely across turns (e.g., fixed-duration Bezier or human speed), reject
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.ROTATION);
        }

        int matchedTurns = bestCluster.size();
        double fitQualitySum = 0.0;
        double corrSum = 0.0;
        double dualQualitySum = 0.0;
        int dualCount = 0;
        double gcdSum = 0.0;
        int gcdCount = 0;
        int[] profileCounts = new int[4];
        List<Double> matchedK = new ArrayList<>(matchedTurns);

        for (EventTrack.TurnSummary t : bestCluster) {
            profileCounts[t.bestProfileIdx()]++;
            matchedK.add(t.kSessionEstimate());
            fitQualitySum += MathUtil.clamp(1.0 - (t.interiorFitErr() / fitErrLimit), 0.0, 1.0);
            corrSum += Math.max(0.0, t.interiorCorr());
            if (t.dualAxisRatioErr() >= 0.0) {
                dualCount++;
                dualQualitySum += MathUtil.clamp(1.0 - (t.dualAxisRatioErr() / dualErrLimit), 0.0, 1.0);
            }
            if (!quantized && t.gcdConformity() > 0.0) {
                gcdCount++;
                gcdSum += t.gcdConformity();
            }
        }

        double kCv = bestClusterCv;
        double kMedian = MathUtil.medianList(matchedK);

        double matchRatio = (double) matchedTurns / allTurns.size();
        double avgFit = fitQualitySum / matchedTurns;
        double avgCorr = corrSum / matchedTurns;
        double avgDual = dualCount > 0 ? (dualQualitySum / dualCount) : 0.55;
        double monoRatio = (double) monotonicZeroOvershoot / allTurns.size();
        double kConstancy = MathUtil.clamp((maxKCv - kCv) / maxKCv, 0.0, 1.0);

        double score = 0.0;
        score += avgFit * 32.0;
        score += kConstancy * 28.0;
        score += avgDual * 18.0;
        score += MathUtil.clamp(matchRatio, 0.0, 1.0) * 12.0;
        score += MathUtil.clamp(monoRatio, 0.0, 1.0) * 10.0;

        // Unquantized Minecraft mouse GCD confirmation
        double avgGcd = gcdCount > 0 ? gcdSum / gcdCount : -1.0;
        if (!quantized && avgGcd >= 0.0) {
            if (avgGcd >= 0.85) {
                score = Math.min(100.0, score + 6.0);
            } else if (avgGcd < 0.45) {
                // Non-GCD unquantized deltas cannot come from RotationController.quantizedSpeed
                score *= 0.65;
            }
        }

        int dominantProf = 0;
        for (int i = 1; i < profileCounts.length; i++) {
            if (profileCounts[i] > profileCounts[dominantProf]) {
                dominantProf = i;
            }
        }

        double confidence = MathUtil.clamp(0.50 + matchedTurns * 0.12 + kConstancy * 0.12, 0.0, 0.97);
        String evidence = String.format(
            Locale.ROOT,
            "turns=%d/%d [%s], K=%.2f(CV=%.2f), r=%.2f, dual=%.2f%s",
            matchedTurns, allTurns.size(), PROFILE_NAMES[dominantProf],
            kMedian, kCv, avgCorr, avgDual,
            (!quantized && avgGcd >= 0.0) ? String.format(Locale.ROOT, ", gcd=%.0f%%", avgGcd * 100.0) : ""
        );
        return new CheckHit(id(), MacroFamily.KINEMATIC, MacroCategory.ROTATION, score, confidence, evidence);
    }
}
