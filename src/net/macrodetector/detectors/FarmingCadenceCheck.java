package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.model.TickSample;
import net.macrodetector.telemetry.PlayerTrack;

/**
 * [HEURISTIC PROFILE - pending Heuristic source/JAR]
 * Behavioral detector for Heuristic Garden / crop farming macros:
 * - Uses circular yaw stdDev (fixing +/-180 deg North-facing wrap bug).
 * - Requires locked aim AND mechanically tight row-end turnaround dwells (low CV) so legit
 *   Hypixel Garden keybind farmers (locked mouse + straight rows + human variable turnarounds)
 *   do not false-flag.
 */
public final class FarmingCadenceCheck implements MacroCheck {
    @Override
    public String id() {
        return "farming.cadence";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        int n = track.size();
        if (n < 90) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.FARMING);
        }

        double[] yaws = new double[n];
        double[] pitches = new double[n];
        int movingTicks = 0;
        int swingingTicks = 0;
        List<Integer> turnaroundDwells = new ArrayList<>();
        List<Integer> turnaroundTicks = new ArrayList<>();
        double prevVx = 0.0;
        double prevVz = 0.0;
        int pauseStreak = 0;
        int lastTurnaround = -20;

        for (int i = 0; i < n; i++) {
            TickSample s = track.get(i);
            yaws[i] = TickSample.wrapDegreesDouble(s.yaw());
            pitches[i] = s.pitch();
            if (s.swinging()) {
                swingingTicks++;
            }
            double speed = s.horizontalSpeed();
            if (speed >= 0.08) {
                movingTicks++;
                if ((prevVx != 0.0 || prevVz != 0.0) && (i - lastTurnaround) >= 12) {
                    double dot = (s.vx() * prevVx + s.vz() * prevVz)
                        / (speed * Math.hypot(prevVx, prevVz));
                    if (dot < -0.85) {
                        turnaroundDwells.add(pauseStreak);
                        turnaroundTicks.add(i);
                        lastTurnaround = i;
                    }
                }
                prevVx = s.vx();
                prevVz = s.vz();
                pauseStreak = 0;
            } else {
                pauseStreak++;
            }
        }

        if (movingTicks < 70) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.FARMING);
        }

        // Circular stdDev avoids +/-180 deg wrap explosion on North-facing players
        double meanYaw = MathUtil.circularMeanDeg(yaws);
        double yawStd = MathUtil.circularStdDevDeg(yaws);
        double meanPitch = MathUtil.mean(pitches);
        double pitchStd = MathUtil.stdDev(pitches);
        double swingRatio = (double) swingingTicks / n;

        double avgCardinalErr = 0.0;
        for (int i = 0; i < n; i++) {
            avgCardinalErr += MathUtil.cardinalYawError(track.get(i).yaw());
        }
        avgCardinalErr /= n;

        int minDwell = Integer.MAX_VALUE;
        int maxDwell = Integer.MIN_VALUE;
        for (int d : turnaroundDwells) {
            if (d < minDwell) minDwell = d;
            if (d > maxDwell) maxDwell = d;
        }
        List<Integer> rowGaps = new ArrayList<>();
        for (int i = 1; i < turnaroundTicks.size(); i++) {
            rowGaps.add(turnaroundTicks.get(i) - turnaroundTicks.get(i - 1));
        }
        double dwellMean = MathUtil.meanList(turnaroundDwells);
        double dwellStd = MathUtil.stdDevList(turnaroundDwells);
        double dwellCv = MathUtil.coefficientOfVariation(turnaroundDwells);
        double rowGapCv = rowGaps.size() >= 2 ? MathUtil.coefficientOfVariation(rowGaps) : 1.0;

        boolean lockedAim = yawStd < 0.85 && pitchStd < 0.65 && swingRatio >= 0.50;
        // Fast human 0..3t A<->D turnarounds must not trigger; require robotic dwell
        // (mean >= 2.2t, ultra-low CV/std AND uniform row cadence) OR frame-perfect identical dwell across >= 3 uniform rows.
        boolean tightTurnarounds = turnaroundDwells.size() >= 3
            && ((dwellMean >= 2.2 && dwellCv <= 0.14 && dwellStd <= 0.45 && rowGapCv <= 0.10)
                || (minDwell == maxDwell && rowGapCv <= 0.04));

        // Legit-farmer FP guard: NEVER flag on lockedAim alone without robotic low-CV turnarounds
        if (!lockedAim || !tightTurnarounds) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.FARMING);
        }

        // Yield to Kinematic when a verified Kinematic crop profile + Kinematic farming dynamics already matched
        // (prevents Heuristic cross-contamination on non-cardinal Kinematic crops like +35/40 or -26.57)
        boolean quantized = track.isNetworkQuantized();
        double yawTol = quantized ? Math.max(2.2, config.kinematicCardinalYawToleranceDeg + 0.8) : config.kinematicCardinalYawToleranceDeg + 0.6;
        int organicDips = 0;
        int cocoaSneaks = 0;
        for (var rev : track.eventTrack().rowReversals()) {
            if (rev.hadOrganicSwingDip()) organicDips++;
            if (rev.hadSneakPulse()) cocoaSneaks++;
        }
        boolean hasKinematicDynamics = !track.eventTrack().realignmentEvents().isEmpty()
            || organicDips >= 2 || cocoaSneaks >= 2;
        if (hasKinematicDynamics && FarmingLaneLockCheck.matchesKinematicCropProfile(meanYaw, meanPitch, quantized, yawTol)) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.FARMING);
        }

        double score = 0.0;
        score += MathUtil.clamp((0.90 - yawStd) / 0.90, 0.0, 1.0) * 26.0;
        score += MathUtil.clamp((0.70 - pitchStd) / 0.70, 0.0, 1.0) * 22.0;
        score += Math.min(1.0, swingRatio / 0.70) * 18.0;
        score += 24.0; // tight robotic turnarounds
        if (avgCardinalErr > 3.0) {
            // Non-cardinal angled farming lock (e.g. 45 deg cane/melon) strengthens Heuristic heuristic
            score = Math.min(100.0, score + 10.0);
        }

        double confidence = MathUtil.clamp(0.45 + turnaroundDwells.size() * 0.14 + (movingTicks / 400.0) * 0.18, 0.0, 0.90);
        String evidence = String.format(
            Locale.ROOT,
            "[heuristic] yawStd=%.2f, pitchStd=%.2f, turns=%d, swing=%.0f%%",
            yawStd, pitchStd, turnaroundDwells.size(), swingRatio * 100.0
        );
        return new CheckHit(id(), MacroFamily.HEURISTIC, MacroCategory.FARMING, score, confidence, evidence);
    }
}
