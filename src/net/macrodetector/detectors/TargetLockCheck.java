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
import net.macrodetector.telemetry.TurnSegment;

/**
 * Behavioral detector for Heuristic Foraging, Pest, and Slayer/Combat macros:
 * - Rapid multi-target lock-on switching (>= 20 deg turns, >= 3 ticks) with monotonic zero-overshoot convergence.
 * - Low-variance inter-snap intervals immediately followed by swing bursts.
 * - Yields when turns fit Kinematic's RotationController curve to prevent cross-family contamination.
 */
public final class TargetLockCheck implements MacroCheck {
    @Override
    public String id() {
        return "combat.target_lock";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        int n = track.size();
        if (n < 60) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.FORAGING);
        }

        // Yield if turns clearly match Kinematic's fast-start RotationController (prevent cross-family FP)
        int kinematicCurveMatches = 0;
        for (EventTrack.TurnSummary ts : track.eventTrack().turnSummaries()) {
            if (ts.monotonic() && ts.startSpeedRatio() >= 0.45 && ts.interiorFitErr() <= 0.16) {
                kinematicCurveMatches++;
            }
        }
        if (kinematicCurveMatches >= 2) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.FORAGING);
        }

        List<TurnSegment> bigSnaps = track.extractTurnSegments(1.0, 20.0, 3);
        if (bigSnaps.size() < 4) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.FORAGING);
        }

        boolean quantized = track.isNetworkQuantized();
        double overshootLimit = quantized ? 1.55 : 0.35;

        int cleanLockSwings = 0;
        List<Long> snapIntervals = new ArrayList<>();

        for (int i = 0; i < bigSnaps.size(); i++) {
            TurnSegment seg = bigSnaps.get(i);
            if (!seg.monotonicYaw() || !seg.monotonicPitch() || seg.overshootDeg() > overshootLimit) {
                continue;
            }
            boolean swungAtEnd = false;
            for (int k = 0; k < n; k++) {
                TickSample s = track.get(k);
                if (s.tick() >= seg.endTick() && s.tick() <= seg.endTick() + 3 && s.swinging()) {
                    swungAtEnd = true;
                    break;
                }
            }
            if (swungAtEnd) {
                cleanLockSwings++;
                if (i > 0) {
                    long gap = seg.startTick() - bigSnaps.get(i - 1).endTick();
                    if (gap >= 2 && gap <= 120) {
                        snapIntervals.add(gap);
                    }
                }
            }
        }

        if (cleanLockSwings < 4 || snapIntervals.size() < 3) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.FORAGING);
        }

        double lockRatio = (double) cleanLockSwings / bigSnaps.size();
        double gapCv = MathUtil.coefficientOfVariation(snapIntervals);
        if (lockRatio < 0.78 || gapCv > 0.28) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.FORAGING);
        }

        double score = 0.0;
        score += MathUtil.clamp((lockRatio - 0.70) / 0.30, 0.0, 1.0) * 40.0;
        score += Math.min(1.0, cleanLockSwings / 6.0) * 30.0;
        score += MathUtil.clamp((0.32 - gapCv) / 0.28, 0.0, 1.0) * 30.0;

        double confidence = MathUtil.clamp(0.45 + cleanLockSwings * 0.10, 0.0, 0.93);
        String evidence = String.format(
            Locale.ROOT,
            "[heuristic] lockSwings=%d/%d, gapCV=%.2f",
            cleanLockSwings, bigSnaps.size(), gapCv
        );
        return new CheckHit(id(), MacroFamily.HEURISTIC, MacroCategory.FORAGING, score, confidence, evidence);
    }
}
