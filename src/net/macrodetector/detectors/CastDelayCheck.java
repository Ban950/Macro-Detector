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

public final class CastDelayCheck implements MacroCheck {
    @Override
    public String id() {
        return "fishing.cast_delay";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.FishingCycle> cycles = track.eventTrack().fishingCycles();
        int withRecast = 0;
        int castWindow = 0;
        for (EventTrack.FishingCycle c : cycles) {
            if (c.recastTicks() >= 1) {
                withRecast++;

                if (c.recastTicks() >= 4 && c.recastTicks() <= 6) {
                    castWindow++;
                }
            }
        }
        if (withRecast < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.FISHING);
        }

        int fishWiggles = 0;
        int aimJitterHits = 0;
        for (EventTrack.WiggleEvent w : track.eventTrack().wiggleEvents()) {
            if (!w.hasFishingHook()) {
                continue;
            }
            fishWiggles++;
            double dp = Math.abs(w.deltaPitch());
            if (dp >= 0.25 && dp <= PinnedConstants.PROFILE_B_FISHING_AIM_JITTER) {
                aimJitterHits++;
            }
        }

        double castRatio = (double) castWindow / withRecast;
        if (castRatio < 0.60) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.FISHING);
        }
        double jitterRatio = fishWiggles > 0 ? (double) aimJitterHits / fishWiggles : 0.0;

        double score = castRatio * 45.0
            + MathUtil.clamp(withRecast / 5.0, 0.0, 1.0) * 25.0
            + (fishWiggles > 0 ? jitterRatio * 20.0 : 0.0)
            + 10.0;
        double confidence = MathUtil.clamp(0.42 + withRecast * 0.05 + castRatio * 0.15, 0.0, 0.85);
        String evidence = String.format(
            Locale.ROOT,
            "[aux] 250ms cast-delay recasts=%d/%d, aimJitter<=%.0fdeg=%d/%d",
            castWindow, withRecast, PinnedConstants.PROFILE_B_FISHING_AIM_JITTER, aimJitterHits, fishWiggles
        );
        return CheckHit.auxiliary(
            id(), MacroFamily.PROFILE_B, MacroCategory.FISHING,
            score, confidence, evidence, "fishing.cast_delay"
        );
    }
}
