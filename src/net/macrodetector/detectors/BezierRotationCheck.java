package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.telemetry.PlayerTrack;
import net.macrodetector.telemetry.TurnSegment;

/**
 * Behavioral detector for Heuristic's smooth cubic-Bezier / ease-in-out S-curve rotation engine:
 * - Symmetric bell-shaped angular velocity v(t) proportional to 6*t*(1-t) or sin^2(pi*t).
 * - Requires ease-in start AND ease-out end taper (cleanly separating Heuristic S-curves from
 *   Kinematic's fast-start acc(0) >= 1.2 curve and from noisy human flicks).
 * - Requires n >= 4 ticks to avoid trivial 3-point Pearson r=1.0 false positives.
 */
public final class BezierRotationCheck implements MacroCheck {
    @Override
    public String id() {
        return "rotation.bezier";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        int minTicks = Math.max(4, config.heuristicTurnDurationMinTicks);
        List<TurnSegment> turns = track.extractTurnSegments(0.35, 12.0, minTicks);
        if (turns.size() < 2) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.ROTATION);
        }

        boolean quantized = track.isNetworkQuantized();
        double overshootLimit = quantized ? 1.55 : 0.35;
        double corrFloor = quantized ? Math.max(0.76, config.heuristicBezierCorrelationMin - 0.08) : config.heuristicBezierCorrelationMin;

        int matched = 0;
        double corrSum = 0.0;
        double symSum = 0.0;
        List<Integer> durations = new ArrayList<>();

        for (TurnSegment turn : turns) {
            int n = turn.lengthTicks();
            if (n < 4 || n > config.heuristicTurnDurationMaxTicks + 6) {
                continue;
            }
            if (!turn.monotonicYaw() || !turn.monotonicPitch() || turn.overshootDeg() > overshootLimit) {
                continue;
            }

            double[] speed = new double[n];
            double[] bezierBell = new double[n];
            double[] sinSqBell = new double[n];
            double maxSpeed = 0.0;
            for (int i = 0; i < n; i++) {
                speed[i] = Math.hypot(turn.yawSteps()[i], turn.pitchSteps()[i]);
                if (speed[i] > maxSpeed) {
                    maxSpeed = speed[i];
                }
                double t = (i + 0.5) / n;
                bezierBell[i] = 6.0 * t * (1.0 - t);
                double s = Math.sin(Math.PI * t);
                sinSqBell[i] = s * s;
            }
            if (maxSpeed < 1.0) {
                continue;
            }

            // True ease-in-out S-curve must taper at BOTH start and end (separates from Kinematic fast-start)
            double startRatio = speed[0] / maxSpeed;
            double endRatio = speed[n - 1] / maxSpeed;
            double taperLimit = quantized ? 0.78 : 0.68;
            if (startRatio > taperLimit || endRatio > taperLimit) {
                continue;
            }

            double c1 = MathUtil.pearson(speed, bezierBell);
            double c2 = MathUtil.pearson(speed, sinSqBell);
            double best = Math.max(c1, c2);

            double firstHalf = 0.0;
            double secondHalf = 0.0;
            int half = n / 2;
            for (int i = 0; i < half; i++) {
                firstHalf += speed[i];
                secondHalf += speed[n - 1 - i];
            }
            double symmetry = (firstHalf + secondHalf) > 1e-6
                ? 1.0 - Math.abs(firstHalf - secondHalf) / (firstHalf + secondHalf)
                : 0.0;

            if (best >= corrFloor && symmetry >= 0.74) {
                matched++;
                corrSum += best;
                symSum += symmetry;
                durations.add(n);
            }
        }

        if (matched < 2) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.ROTATION);
        }

        double durCv = durations.size() >= 2 ? MathUtil.coefficientOfVariation(durations) : 0.4;
        // Require either >= 3 matched Bezier turns OR 2 turns with tight duration clustering
        if (matched == 2 && durCv > 0.22) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.ROTATION);
        }

        double avgCorr = corrSum / matched;
        double avgSym = symSum / matched;
        double matchRatio = (double) matched / turns.size();

        double score = 0.0;
        score += MathUtil.clamp((avgCorr - 0.74) / 0.25, 0.0, 1.0) * 40.0;
        score += MathUtil.clamp((avgSym - 0.68) / 0.32, 0.0, 1.0) * 20.0;
        score += MathUtil.clamp(matchRatio, 0.0, 1.0) * 20.0;
        score += MathUtil.clamp((0.32 - durCv) / 0.32, 0.0, 1.0) * 20.0;

        double confidence = MathUtil.clamp(0.45 + matched * 0.14, 0.0, 0.95);
        String evidence = String.format(
            Locale.ROOT,
            "[heuristic] bezier=%d/%d, r=%.2f, sym=%.2f, durCV=%.2f",
            matched, turns.size(), avgCorr, avgSym, durCv
        );
        return new CheckHit(id(), MacroFamily.HEURISTIC, MacroCategory.ROTATION, score, confidence, evidence);
    }
}
