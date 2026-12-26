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

public final class RowDelayCheck implements MacroCheck {
    @Override
    public String id() {
        return "farming.row_delay";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        List<EventTrack.RowReversalEvent> reversals = track.eventTrack().rowReversals();
        if (reversals.size() < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.FARMING);
        }
        int loTicks = (int) Math.round(PinnedConstants.PROFILE_B_FARMING_DELAY_LO_MS / 50.0) - 1;
        int hiTicks = (int) Math.round(PinnedConstants.PROFILE_B_FARMING_DELAY_HI_MS / 50.0) + 1;
        int matched = 0;
        int clean = 0;
        for (EventTrack.RowReversalEvent r : reversals) {
            if (r.pauseTicks() >= loTicks && r.pauseTicks() <= hiTicks) {
                matched++;
                if (!r.hadSneakPulse() && !r.hadOrganicSwingDip()) {
                    clean++;
                }
            }
        }
        double ratio = (double) matched / reversals.size();
        if (matched < 2 || ratio < 0.60 || clean < 2) {
            return CheckHit.none(id(), MacroFamily.PROFILE_B, MacroCategory.FARMING);
        }
        double score = ratio * 45.0
            + MathUtil.clamp(matched / 5.0, 0.0, 1.0) * 25.0
            + ((double) clean / matched) * 20.0;
        double confidence = MathUtil.clamp(0.40 + matched * 0.06 + ratio * 0.12, 0.0, 0.85);
        String evidence = String.format(
            Locale.ROOT,
            "[aux] farm row pauses=%d/%d in 300-600ms (clean=%d, dispatch=%.0fms)",
            matched, reversals.size(), clean, PinnedConstants.PROFILE_B_FARMING_DISPATCH_MS
        );
        return CheckHit.auxiliary(
            id(), MacroFamily.PROFILE_B, MacroCategory.FARMING,
            score, confidence, evidence, "farming.row_delay"
        );
    }
}
