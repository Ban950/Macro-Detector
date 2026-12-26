package net.macrodetector.detectors;

import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.provenance.PinnedConstants;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

public final class PostTeleportRealignmentCheck implements MacroCheck {
    @Override
    public String id() {
        return "movement.realignment";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.PostTpJitterEvent> jitters = track.eventTrack().postTpJitters();
        int matchedJitters = 0;
        double bestIntervalCv = 1.0;
        double avgIntervalTicks = 0.0;
        double firstMax = PinnedConstants.PROFILE_A_POSTTP_INIT_JITTER + 1.3;
        double subsequentMax = PinnedConstants.PROFILE_A_POSTTP_STEP_JITTER + 1.6;
        for (EventTrack.PostTpJitterEvent j : jitters) {
            if (j.stepCount() >= 3
                && j.avgIntervalTicks() >= 3.5 && j.avgIntervalTicks() <= 10.5
                && j.intervalCv() <= 0.22
                && j.firstStepMaxAxis() <= firstMax
                && j.subsequentMaxAxis() <= subsequentMax) {
                matchedJitters++;
                if (j.intervalCv() < bestIntervalCv) {
                    bestIntervalCv = j.intervalCv();
                    avgIntervalTicks = j.avgIntervalTicks();
                }
            }
        }
        if (matchedJitters == 0) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.ROTATION);
        }
        double score = Math.min(96.0, 58.0 + matchedJitters * 16.0
            + MathUtil.clamp((0.22 - bestIntervalCv) / 0.22, 0.0, 1.0) * 18.0);
        double confidence = MathUtil.clamp(0.55 + matchedJitters * 0.16, 0.0, 0.95);
        String evidence = String.format(
            Locale.ROOT,
            "postTpJitter=%d(int=%.1ft,cv=%.2f)",
            matchedJitters, avgIntervalTicks, bestIntervalCv
        );
        return CheckHit.primary(id(), MacroFamily.PROFILE_A, MacroCategory.ROTATION, score, confidence, evidence,
            "movement.realignment");
    }
}
