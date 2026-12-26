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

/**
 * 1:1 source-verified detector for Kinematic 4.1.17-beta Sneak Pulse Quantization:
 * 1. Zealot1Script.updateRandomSneakToggle() (PRIMARY):
 *    1500ms (30-tick) polling gate -> sneak hold durations are exact multiples of 30 ticks (30t, 60t, ...)
 *    and inter-sneak start gaps are exact k * 30 ticks.
 * 2. ForagingSneakTimer (AUXILIARY corroborator — active in 40% of sessions):
 *    remainingSneakDurationTicks = nextInt(1, 30) * 20 -> exact k * 20-tick sneak holds.
 *    Emits CheckHit.auxiliary(...) so it shows in /md inspect and boosts corroborated Kinematic alerts
 *    without solo-flagging legit players.
 */
public final class SneakQuantizationCheck implements MacroCheck {
    @Override
    public String id() {
        return "sneak.quantization";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.SneakPulse> allPulses = track.eventTrack().sneakPulses();
        // Exclude etherwarp sneak holds
        List<EventTrack.SneakPulse> pulses = new ArrayList<>();
        for (EventTrack.SneakPulse p : allPulses) {
            if (!p.hadTeleportDuringSneak() && p.durationTicks() >= 16) {
                pulses.add(p);
            }
        }
        if (pulses.size() < 2) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.SNEAK);
        }

        // 1. Zealot1Script: exact 30-tick (1500ms) pulse & k * 30-tick inter-start quantization (PRIMARY)
        int zealotDurMatches = 0;
        int zealot30Exact = 0;
        int zealotGapTotal = 0;
        int zealotGapMatches = 0;

        for (EventTrack.SneakPulse p : pulses) {
            int d = p.durationTicks();
            if (d >= 27) {
                int nearest30 = (int) Math.round(d / 30.0) * 30;
                if (nearest30 >= 30 && Math.abs(d - nearest30) <= 2) {
                    zealotDurMatches++;
                    if (nearest30 == 30) {
                        zealot30Exact++;
                    }
                }
            }
            if (p.gapFromPrevStartTicks() >= 28) {
                zealotGapTotal++;
                long g = p.gapFromPrevStartTicks();
                long nearestGap30 = Math.round(g / 30.0) * 30L;
                if (nearestGap30 >= 60 && Math.abs(g - nearestGap30) <= 2) {
                    zealotGapMatches++;
                }
            }
        }

        if (pulses.size() >= 3) {
            double durFrac = (double) zealotDurMatches / pulses.size();
            double gapFrac = zealotGapTotal > 0 ? (double) zealotGapMatches / zealotGapTotal : 0.0;
            if (durFrac >= 0.80 && (zealotGapTotal == 0 || gapFrac >= 0.75)) {
                double score = 0.0;
                score += durFrac * 45.0;
                score += (zealotGapTotal > 0 ? gapFrac : 0.7) * 35.0;
                score += Math.min(1.0, zealot30Exact / 2.0) * 20.0;
                double confidence = MathUtil.clamp(0.55 + pulses.size() * 0.11, 0.0, 0.96);
                String evidence = String.format(
                    Locale.ROOT,
                    "zealot30t: dur=%d/%d, gap=%d/%d (30t_mode=%d)",
                    zealotDurMatches, pulses.size(), zealotGapMatches, zealotGapTotal, zealot30Exact
                );
                return new CheckHit(id(), MacroFamily.KINEMATIC, MacroCategory.SNEAK, score, confidence, evidence, false);
            }
        }

        // 2. ForagingSneakTimer: exact k * 20-tick holds (AUXILIARY corroborator)
        int foraging20Matches = 0;
        for (EventTrack.SneakPulse p : pulses) {
            int d = p.durationTicks();
            if (d >= 19 && d <= 620) {
                int nearest20 = (int) Math.round(d / 20.0) * 20;
                if (nearest20 >= 20 && Math.abs(d - nearest20) <= 1) {
                    foraging20Matches++;
                }
            }
        }

        double frac20 = (double) foraging20Matches / pulses.size();
        if (foraging20Matches >= 2 && frac20 >= 0.85) {
            double score = Math.min(82.0, 50.0 + foraging20Matches * 10.0);
            double confidence = MathUtil.clamp(0.45 + foraging20Matches * 0.12, 0.0, 0.85);
            String evidence = String.format(
                Locale.ROOT,
                "[aux] foraging20t: dur=%d/%d exact k*20t",
                foraging20Matches, pulses.size()
            );
            return CheckHit.auxiliary(id(), MacroFamily.KINEMATIC, MacroCategory.SNEAK, score, confidence, evidence);
        }

        return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.SNEAK);
    }
}
