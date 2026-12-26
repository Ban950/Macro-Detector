package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

public final class MouseWiggleCheck implements MacroCheck {
    @Override
    public String id() {
        return "wiggle.anti_afk";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.WiggleEvent> events = track.eventTrack().wiggleEvents();
        if (events.size() < 3) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.WIGGLE);
        }

        boolean quantized = track.isNetworkQuantized();
        double runningY = 0.0;
        double runningP = 0.0;
        double maxAbsY = 0.0;
        double maxAbsP = 0.0;
        double totalPathY = 0.0;
        double totalPathP = 0.0;
        int boundaryOpportunities = 0;
        int boundaryReversals = 0;

        int farmCobbleIntervalHits = 0;
        int fishingIntervalHits = 0;
        int cobblePitchOnlyHits = 0;
        List<Integer> plateaus = new ArrayList<>(events.size());

        double boundaryThreshY = quantized ? 1.2 : 0.35;
        double boundaryThreshP = quantized ? 1.2 : 0.35;

        for (int i = 0; i < events.size(); i++) {
            EventTrack.WiggleEvent e = events.get(i);
            plateaus.add(e.plateauTicksBefore());
            if (e.plateauTicksBefore() >= 185 && e.plateauTicksBefore() <= 290) {
                farmCobbleIntervalHits++;
            }
            if (e.hasFishingHook() && e.plateauTicksBefore() >= 380 && e.plateauTicksBefore() <= 6100) {
                fishingIntervalHits++;
            }

            double dy = e.deltaYaw();
            double dp = e.deltaPitch();
            if (Math.abs(dp) >= 0.6 && Math.abs(dy) <= (quantized ? 1.45 : 0.25)) {
                cobblePitchOnlyHits++;
            }

            if (i > 0) {
                if (Math.abs(runningY) > boundaryThreshY && Math.abs(dy) > 0.05) {
                    boundaryOpportunities++;
                    if (runningY * dy < 0.0) {
                        boundaryReversals++;
                    }
                }
                if (Math.abs(runningP) > boundaryThreshP && Math.abs(dp) > 0.05) {
                    boundaryOpportunities++;
                    if (runningP * dp < 0.0) {
                        boundaryReversals++;
                    }
                }
            }

            runningY += dy;
            runningP += dp;
            maxAbsY = Math.max(maxAbsY, Math.abs(runningY));
            maxAbsP = Math.max(maxAbsP, Math.abs(runningP));
            totalPathY += Math.abs(dy);
            totalPathP += Math.abs(dp);
        }

        double totalPath = totalPathY + totalPathP;
        if (totalPath < 1.5 || maxAbsY > 9.0 || maxAbsP > 9.0) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.WIGGLE);
        }

        double netDrift = Math.hypot(runningY, runningP);
        double reversionRatio = 1.0 - MathUtil.clamp(netDrift / totalPath, 0.0, 1.0);
        double reversalRate = boundaryOpportunities > 0
            ? (double) boundaryReversals / boundaryOpportunities
            : 0.0;
        double plateauCv = MathUtil.coefficientOfVariation(plateaus);

        boolean realFarmInterval = farmCobbleIntervalHits >= Math.max(2, events.size() - 1);
        boolean realFishInterval = fishingIntervalHits >= 2;
        boolean cobbleProfile = cobblePitchOnlyHits >= Math.max(3, (int) Math.ceil(events.size() * 0.75))
            && totalPathP >= totalPathY * 5.0;

        if (reversionRatio < 0.62) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.WIGGLE);
        }
        if (!realFarmInterval && !realFishInterval && !cobbleProfile) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.WIGGLE);
        }
        if (boundaryOpportunities >= 2 && reversalRate < 0.50) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.WIGGLE);
        }

        double score = 0.0;
        score += MathUtil.clamp((reversionRatio - 0.55) / 0.40, 0.0, 1.0) * 40.0;
        score += MathUtil.clamp(reversalRate / 0.70, 0.0, 1.0) * 25.0;
        if (realFarmInterval) {
            score += 22.0;
        } else if (realFishInterval) {
            score += 20.0;
        } else {
            score += MathUtil.clamp((0.55 - plateauCv) / 0.45, 0.0, 1.0) * 20.0;
        }
        if (cobbleProfile) {
            score = Math.min(100.0, score + 18.0);
        } else {
            score += Math.min(15.0, events.size() * 3.0);
        }

        double confidence = MathUtil.clamp(
            0.48 + events.size() * 0.09 + (realFarmInterval || realFishInterval || cobbleProfile ? 0.14 : 0.0),
            0.0, 0.96
        );
        String regime = cobbleProfile ? "cobble-50:1"
            : (realFarmInterval ? "200-275t" : (realFishInterval ? "fish-400-6000t" : "short"));
        String evidence = String.format(
            Locale.ROOT,
            "wiggles=%d [%s], revert=%.0f%%, flip=%.0f%%, drift=%.2fdeg",
            events.size(), regime, reversionRatio * 100.0, reversalRate * 100.0, netDrift
        );
        return CheckHit.primary(id(), MacroFamily.PROFILE_A, MacroCategory.WIGGLE, score, confidence, evidence, "wiggle.anti_afk");
    }
}
