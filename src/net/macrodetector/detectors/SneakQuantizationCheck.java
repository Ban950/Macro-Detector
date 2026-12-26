package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.provenance.PinnedConstants;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

public final class SneakQuantizationCheck implements MacroCheck {
    @Override
    public String id() {
        return "sneak.timer_window";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.SneakPulse> allPulses = track.eventTrack().sneakPulses();
        List<EventTrack.SneakPulse> pulses = new ArrayList<>();
        for (EventTrack.SneakPulse p : allPulses) {
            if (!p.hadTeleportDuringSneak() && p.durationTicks() >= 16) {
                pulses.add(p);
            }
        }
        if (pulses.size() < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.SNEAK);
        }
        int minTicks = (int) Math.round(PinnedConstants.PROFILE_A_SNEAK_INTERVAL_MIN);
        int maxTicksExclusive = (int) Math.round(PinnedConstants.PROFILE_A_SNEAK_INTERVAL_MAX);
        int matched = 0;
        Set<Integer> distinctDurations = new HashSet<>();
        for (EventTrack.SneakPulse p : pulses) {
            int d = p.durationTicks();
            if (d >= minTicks && d < maxTicksExclusive) {
                matched++;
                distinctDurations.add(d);
            }
        }
        double frac = (double) matched / pulses.size();
        if (matched < 2 || frac < 0.80) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.SNEAK);
        }

        if (matched >= 3 && distinctDurations.size() < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_A, MacroCategory.SNEAK);
        }
        double score = Math.min(82.0, 46.0 + matched * 9.0 + Math.min(distinctDurations.size(), 5) * 2.0);
        double confidence = MathUtil.clamp(0.42 + matched * 0.10 + distinctDurations.size() * 0.02, 0.0, 0.85);
        String evidence = String.format(
            Locale.ROOT,
            "[aux] sneak20-29t: dur=%d/%d, distinct=%d",
            matched, pulses.size(), distinctDurations.size()
        );
        return CheckHit.auxiliary(id(), MacroFamily.PROFILE_A, MacroCategory.SNEAK, score, confidence, evidence,
            "sneak.timed_window");
    }
}
