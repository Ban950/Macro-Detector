package net.macrodetector.detectors;

import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

/**
 * 1:1 source-verified detector for Kinematic 4.1.17-beta:
 * 1. PostTeleportRotationGuard:
 *    Session-constant updateIntervalMs in [200, 500]ms (4-10 ticks) with +/-7.5 deg initial
 *    box jitter decaying to +/-4.0 deg subsequent box jitter after server teleports.
 * 2. SqueakyMousematController:
 *    0.05x speed ("a-d" factor in RotationController) 2-stage monotonic realignment with
 *    8-12t (stage 1) / 10-14t (stage 2) dead-still pauses.
 */
public final class PostTeleportRealignmentCheck implements MacroCheck {
    @Override
    public String id() {
        return "movement.realignment";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.PostTpJitterEvent> jitters = track.eventTrack().postTpJitters();
        List<EventTrack.RealignmentEvent> realigns = track.eventTrack().realignmentEvents();

        int matchedJitters = 0;
        double bestIntervalCv = 1.0;
        double avgIntervalTicks = 0.0;
        for (EventTrack.PostTpJitterEvent j : jitters) {
            // Session-constant interval in [200, 500]ms -> [3.5, 10.5] ticks, low CV <= 0.20,
            // initial offset <= 8.8 deg (+/-7.5 + quantization), subsequent <= 5.5 deg (+/-4.0 + quantization)
            if (j.stepCount() >= 3
                && j.avgIntervalTicks() >= 3.5 && j.avgIntervalTicks() <= 10.5
                && j.intervalCv() <= 0.22
                && j.firstStepMaxAxis() <= 8.8
                && j.subsequentMaxAxis() <= 5.6) {
                matchedJitters++;
                if (j.intervalCv() < bestIntervalCv) {
                    bestIntervalCv = j.intervalCv();
                    avgIntervalTicks = j.avgIntervalTicks();
                }
            }
        }

        int matchedMousemat = 0;
        for (EventTrack.RealignmentEvent r : realigns) {
            if (r.pauseTicks() >= 7 && r.pauseTicks() <= 15
                && r.stage1AvgSpeed() <= 1.40
                && r.stage2AvgSpeed() <= 1.40
                && r.stage2TotalDeg() <= 3.0) {
                matchedMousemat++;
            }
        }

        if (matchedJitters == 0 && matchedMousemat == 0) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.ROTATION);
        }

        double jitterScore = 0.0;
        if (matchedJitters > 0) {
            jitterScore = Math.min(96.0, 58.0 + matchedJitters * 16.0 + MathUtil.clamp((0.22 - bestIntervalCv) / 0.22, 0.0, 1.0) * 18.0);
        }

        double mousematScore = 0.0;
        if (matchedMousemat > 0) {
            mousematScore = Math.min(92.0, 58.0 + matchedMousemat * 16.0);
        }

        double score = Math.max(jitterScore, mousematScore);
        if (matchedJitters > 0 && matchedMousemat > 0) {
            score = Math.min(100.0, score + 12.0);
        }

        // A single ambiguous event gets moderate confidence; 2+ events get high confidence
        int totalEvents = matchedJitters + matchedMousemat;
        double confidence = MathUtil.clamp(0.55 + totalEvents * 0.16, 0.0, 0.95);
        String evidence = String.format(
            Locale.ROOT,
            "postTpJitter=%d(int=%.1ft,cv=%.2f), mousemat0.05x=%d",
            matchedJitters, avgIntervalTicks, bestIntervalCv, matchedMousemat
        );
        return new CheckHit(id(), MacroFamily.KINEMATIC, MacroCategory.ROTATION, score, confidence, evidence);
    }
}
