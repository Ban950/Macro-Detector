package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.provenance.PinnedConstants;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

public final class WarpDelayCheck implements MacroCheck {
    private static final double[] CANDIDATE_PINGS_MS = {0.0, 50.0, 100.0, 150.0, 200.0};

    @Override
    public String id() {
        return "timing.warp_delay";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.TeleportEvent> tps = track.eventTrack().teleportEvents();
        if (tps.size() < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.DELAY_TIMER);
        }
        List<Integer> postWarpTurnDelays = new ArrayList<>();
        for (EventTrack.TeleportEvent tp : tps) {
            if (tp.lookDot() < 0.85 || tp.dist() < 4.5 || tp.dist() > 62.0) {
                continue;
            }
            if (tp.nextTurnDelayTicks() >= 1) {
                postWarpTurnDelays.add(tp.nextTurnDelayTicks());
            }
        }
        if (postWarpTurnDelays.size() < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.DELAY_TIMER);
        }

        int bestMatches = 0;
        double bestExpected = 0.0;
        double bestPing = -1.0;
        for (double ping : CANDIDATE_PINGS_MS) {
            double base = ping > 0.0 ? ping : PinnedConstants.PROFILE_B_TIMING_DIST_CLAMP;
            double distance = base + PinnedConstants.PROFILE_B_TIMING_DISTANCE_BASE;
            double expected = Math.ceil(distance / PinnedConstants.PROFILE_B_TIMING_FACTOR_BASE) + 1.0;
            int matches = 0;
            for (int d : postWarpTurnDelays) {
                if (Math.abs(d - expected) <= 0.51) {
                    matches++;
                }
            }
            if (matches > bestMatches) {
                bestMatches = matches;
                bestExpected = expected;
                bestPing = ping;
            }
        }

        double ratio = (double) bestMatches / postWarpTurnDelays.size();
        if (bestMatches < 2 || ratio < 0.60) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.DELAY_TIMER);
        }

        double score = MathUtil.clamp(bestMatches / 5.0, 0.0, 1.0) * 35.0 + ratio * 35.0 + 15.0;
        double confidence = MathUtil.clamp(0.42 + bestMatches * 0.08 + ratio * 0.10, 0.0, 0.85);
        String evidence = String.format(
            Locale.ROOT,
            "[aux] timing computeCount=%.0ft on %d/%d etherwarps (ping=%s, distBase=%.0fms)",
            bestExpected, bestMatches, postWarpTurnDelays.size(),
            bestPing <= 0.0 ? "fallback100ms" : String.format(Locale.ROOT, "%.0fms", bestPing),
            PinnedConstants.PROFILE_B_TIMING_DISTANCE_BASE
        );
        return CheckHit.auxiliary(
            id(), MacroFamily.PROFILE_B, MacroCategory.DELAY_TIMER,
            score, confidence, evidence, "timing.warp_delay"
        );
    }
}
