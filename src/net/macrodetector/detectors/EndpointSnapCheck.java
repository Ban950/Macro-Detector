package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.provenance.PinnedConstants;
import net.macrodetector.telemetry.GcdLatticeEstimator;
import net.macrodetector.telemetry.PlayerTrack;
import net.macrodetector.telemetry.TurnSegment;

public final class EndpointSnapCheck implements MacroCheck {
    private static final int MIN_TURN_STEPS = 5;

    @Override
    public String id() {
        return "rotation.endpoint_snap";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        if (track.isNetworkQuantized()) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION);
        }
        List<TurnSegment> turns = track.extractTurnSegments(0.35, 12.0, MIN_TURN_STEPS);
        if (turns.size() < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION);
        }

        List<Double> endpoints = new ArrayList<>();
        List<Double> interiors = new ArrayList<>();
        int turnsWithData = 0;
        for (TurnSegment seg : turns) {
            double[] ys = seg.yawSteps();
            double[] ps = seg.pitchSteps();
            int n = ys.length;
            if (n < MIN_TURN_STEPS) {
                continue;
            }
            int before = endpoints.size();
            addSignificant(endpoints, Math.abs(seg.totalDeltaYaw()), 0.35);
            addSignificant(endpoints, Math.abs(seg.totalDeltaPitch()), 0.35);
            for (int i = 1; i < n - 1; i++) {
                addSignificant(interiors, Math.abs(ys[i]), 0.02);
                addSignificant(interiors, Math.abs(ps[i]), 0.02);
            }
            if (endpoints.size() > before) {
                turnsWithData++;
            }
        }

        if (endpoints.size() < 4 || interiors.size() < 4 || turnsWithData < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION);
        }

        double[] ep = toArray(endpoints);
        double[] ip = toArray(interiors);
        double step = GcdLatticeEstimator.estimateStep(ep, 0.35);
        if (!GcdLatticeEstimator.isValidVanillaStep(step)) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION);
        }

        double tol = Math.min(
            config.profileBLatticeResidualTolDeg,
            Math.max(0.0025, step * PinnedConstants.PROFILE_B_LATTICE_DEGREES_PER_STEP_FACTOR * 0.60)
        );
        double endResidual = GcdLatticeEstimator.meanResidual(ep, step);
        double intResidual = GcdLatticeEstimator.meanResidual(ip, step);
        double endConformity = GcdLatticeEstimator.conformity(ep, step, tol);
        double intConformity = GcdLatticeEstimator.conformity(ip, step, tol);
        double interiorOffLattice = 1.0 - intConformity;

        if (endResidual > tol || endConformity < 0.80) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION);
        }
        if (intConformity > 0.55 || interiorOffLattice < 0.45) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION);
        }
        if (intResidual < Math.max(step * 0.18, endResidual * 2.5)) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION);
        }

        double score = endConformity * 34.0
            + interiorOffLattice * 34.0
            + MathUtil.clamp(ep.length / 8.0, 0.0, 1.0) * 16.0
            + MathUtil.clamp(turnsWithData / 3.0, 0.0, 1.0) * 16.0;
        double confidence = MathUtil.clamp(0.52 + ep.length * 0.03 + interiorOffLattice * 0.18, 0.0, 0.97);
        String evidence = String.format(
            Locale.ROOT,
            "unquantized lattice step=%.4fdeg, land=%d/%d(res=%.4f), interiorOff=%.0f%%(res=%.4f, n=%d)",
            step, Math.round(endConformity * ep.length), ep.length, endResidual,
            interiorOffLattice * 100.0, intResidual, ip.length
        );
        return CheckHit.primary(
            id(), MacroFamily.PROFILE_B, MacroCategory.ROTATION,
            score, confidence, evidence, "rotation.endpoint_snap"
        );
    }

    private static void addSignificant(List<Double> out, double value, double min) {
        if (value >= min) {
            out.add(value);
        }
    }

    private static double[] toArray(List<Double> list) {
        double[] arr = new double[list.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = list.get(i);
        }
        return arr;
    }
}
