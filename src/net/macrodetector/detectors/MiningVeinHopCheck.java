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
import net.macrodetector.telemetry.TurnSegment;

/**
 * Behavioral detector for Heuristic's Mithril / Gemstone / Glacite / Powder mining macros:
 * - Sustained swinging while stationary or etherwarping between route nodes.
 * - Rapid sequential monotonic target locks onto distinct block faces with ultra-low
 *   inter-break pause variance (tight vein-hop cadence).
 * - Hardened against legit constant-mining-speed ruby/jade miners by requiring high
 *   clean-hop monotonicity (>= 80%), tight dwell CV (<= 0.20, or <= 0.26 with collinear
 *   AOTV-to-mine jumps), and >= 5 hops (or >= 2 collinear AOTV-to-mine cycles).
 */
public final class MiningVeinHopCheck implements MacroCheck {
    @Override
    public String id() {
        return "mining.vein_hop";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        int n = track.size();
        if (n < 80) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.MINING);
        }

        int swingingTicks = 0;
        int stationarySwingingTicks = 0;
        int fastWarpToMineCount = 0;

        for (int i = 1; i < n; i++) {
            TickSample prev = track.get(i - 1);
            TickSample cur = track.get(i);
            if (cur.swinging()) {
                swingingTicks++;
                if (cur.horizontalSpeed() < 0.04) {
                    stationarySwingingTicks++;
                }
            }
            // Detect collinear AOTV/etherwarp jump immediately followed by mining swing
            double jump = cur.stepDistanceFrom(prev);
            if (jump >= 4.5 && jump <= 62.0) {
                double dx = (cur.x() - prev.x()) / jump;
                double dy = (cur.y() - prev.y()) / jump;
                double dz = (cur.z() - prev.z()) / jump;
                double[] look = MathUtil.lookVector(prev.yaw(), prev.pitch());
                double dot = dx * look[0] + dy * look[1] + dz * look[2];
                if (dot >= 0.82) {
                    for (int f = 1; f <= config.heuristicEtherwarpToMineMaxTicks && (i + f) < n; f++) {
                        if (track.get(i + f).swinging()) {
                            fastWarpToMineCount++;
                            break;
                        }
                    }
                }
            }
        }

        double swingRatio = (double) swingingTicks / n;
        if (swingRatio < 0.45) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.MINING);
        }

        // Extract block-to-block target switches (vein hops; require >= 3 ticks to avoid 2t micro-flick noise)
        List<TurnSegment> hops = track.extractTurnSegments(0.5, 10.0, 3);
        if (hops.size() < 4 && !(hops.size() >= 3 && fastWarpToMineCount >= 2)) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.MINING);
        }

        boolean quantized = track.isNetworkQuantized();
        double overshootLimit = quantized ? 1.55 : 0.35;

        int cleanHops = 0;
        List<Long> interHopDwells = new ArrayList<>();
        for (int i = 0; i < hops.size(); i++) {
            TurnSegment h = hops.get(i);
            if (h.monotonicYaw() && h.monotonicPitch() && h.overshootDeg() <= overshootLimit) {
                cleanHops++;
            }
            if (i > 0) {
                long dwell = h.startTick() - hops.get(i - 1).endTick();
                if (dwell >= 2 && dwell <= 80) {
                    interHopDwells.add(dwell);
                }
            }
        }

        if (interHopDwells.size() < 3) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.MINING);
        }

        double cleanRatio = (double) cleanHops / hops.size();
        double dwellCv = MathUtil.coefficientOfVariation(interHopDwells);
        double stationaryRatio = swingingTicks > 0 ? (double) stationarySwingingTicks / swingingTicks : 0.0;

        boolean tightDwell = dwellCv <= config.heuristicVeinHopMaxCv && hops.size() >= 5;
        boolean warpCycle = fastWarpToMineCount >= 2 && dwellCv <= 0.28;
        if (cleanRatio < 0.80 || (!tightDwell && !warpCycle)) {
            return CheckHit.none(id(), MacroFamily.HEURISTIC, MacroCategory.MINING);
        }

        double score = 0.0;
        score += MathUtil.clamp((cleanRatio - 0.72) / 0.28, 0.0, 1.0) * 35.0;
        score += MathUtil.clamp((0.30 - dwellCv) / 0.25, 0.0, 1.0) * 35.0;
        score += MathUtil.clamp(stationaryRatio, 0.0, 1.0) * 15.0;
        score += Math.min(1.0, fastWarpToMineCount / 2.0) * 15.0;

        double confidence = MathUtil.clamp(0.48 + cleanHops * 0.08 + fastWarpToMineCount * 0.10, 0.0, 0.95);
        String evidence = String.format(
            Locale.ROOT,
            "[heuristic] hops=%d/%d clean, dwellCV=%.2f, swing=%.0f%%, warpMine=%d",
            cleanHops, hops.size(), dwellCv, swingRatio * 100.0, fastWarpToMineCount
        );
        return new CheckHit(id(), MacroFamily.HEURISTIC, MacroCategory.MINING, score, confidence, evidence);
    }
}
