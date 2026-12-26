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

public final class FishingBiteCadenceCheck implements MacroCheck {
    @Override
    public String id() {
        return "fishing.bite_cadence";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.FishingCycle> cycles = track.eventTrack().fishingCycles();
        if (cycles.size() < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.FISHING);
        }

        List<Integer> armorStandReactions = new ArrayList<>();
        List<Integer> allReactions = new ArrayList<>();
        List<Integer> recasts = new ArrayList<>();
        int lock90Count = 0;

        for (EventTrack.FishingCycle c : cycles) {
            if (c.reactionTicks() >= 1 && c.reactionTicks() <= 20) {
                allReactions.add(c.reactionTicks());
                if (c.usedArmorStand()) {
                    armorStandReactions.add(c.reactionTicks());
                }
            }
            if (c.recastTicks() >= 1 && c.recastTicks() <= 60) {
                recasts.add(c.recastTicks());
            }
            if (c.pitchAtReel() >= 88.0f) {
                lock90Count++;
            }
        }

        List<Integer> reactions = armorStandReactions.size() >= 3 ? armorStandReactions : allReactions;
        boolean usingArmorStand = armorStandReactions.size() >= 3;
        if (reactions.size() < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.FISHING);
        }

        int minR = Integer.MAX_VALUE;
        int maxR = Integer.MIN_VALUE;
        int inDefaultWindow = 0;
        for (int r : reactions) {
            if (r < minR) minR = r;
            if (r > maxR) maxR = r;

            if (r >= 3 && r <= 6) inDefaultWindow++;
        }
        int span = maxR - minR;
        double avgReact = MathUtil.meanList(reactions);
        double reactCv = MathUtil.coefficientOfVariation(reactions);
        double recastCv = recasts.size() >= 2 ? MathUtil.coefficientOfVariation(recasts) : 0.5;

        if (span > 4) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.FISHING);
        }
        boolean tightRecast = recasts.size() >= 2 && recastCv <= 0.18;
        boolean sustainedExactSpan = reactions.size() >= 8 && span <= 2;
        boolean superhumanFast = reactions.size() >= 4 && span <= 2 && avgReact <= 4.2;
        boolean pitchLocked = lock90Count >= 2 && span <= 2;
        if (!tightRecast && !sustainedExactSpan && !superhumanFast && !pitchLocked) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.FISHING);
        }
        if (span > 3 && !tightRecast) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.FISHING);
        }
        if (reactions.size() < 3 && (span > 2 || !tightRecast)) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.FISHING);
        }

        double score = 0.0;

        if (span <= 2) {
            score += 40.0;
        } else if (span == 3) {
            score += 30.0;
        } else {
            score += 16.0;
        }

        score += MathUtil.clamp((8.5 - avgReact) / 4.5, 0.0, 1.0) * 25.0;
        score += MathUtil.clamp((0.35 - recastCv) / 0.35, 0.0, 1.0) * 20.0;

        if (usingArmorStand) {
            score += 12.0;
            if ((double) inDefaultWindow / reactions.size() >= 0.85) {
                score = Math.min(100.0, score + 8.0);
            }
        } else if ((double) inDefaultWindow / reactions.size() >= 0.85 && span <= 2) {
            score = Math.min(100.0, score + 8.0);
        }
        if (lock90Count >= 2) {
            score = Math.min(100.0, score + 6.0);
        }

        double confidence = MathUtil.clamp(
            0.48 + reactions.size() * 0.11 + (usingArmorStand ? 0.10 : 0.0),
            0.0, 0.96
        );
        String evidence = String.format(
            Locale.ROOT,
            "src=%s, reels=%d, span=%dt[%d..%d], avg=%.1ft, recastCV=%.2f",
            usingArmorStand ? "stand!!!" : "hookDy",
            reactions.size(), span, minR, maxR, avgReact, recastCv
        );
        return CheckHit.auxiliary(id(), MacroFamily.PROFILE_A, MacroCategory.FISHING, score, confidence, evidence, "fishing.bite_cadence");
    }
}
