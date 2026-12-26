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
 * 1:1 source-verified detector for Kinematic 4.1.17-beta AntiAfkController, AutoWalker, and AutoFlyer:
 * 1. AntiAfkController: left-first (RelativeDirection.LEFT when accum == 0) alternating lateral strafes
 *    at fixed base interval T (+/- 50% jitter) with constant hold duration.
 * 2. AutoWalker: mid-air full-input horizontal velocity reversals (dot < -0.75 while !onGround, yaw static).
 * 3. AutoFlyer: session-static takeoffJumpDelayMs = nextInt(140, 220) double-space flight takeoff cadence.
 */
public final class AntiAfkMovementCheck implements MacroCheck {
    @Override
    public String id() {
        return "movement.anti_afk";
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        // 1. AntiAfkController left-first alternating strafes
        List<EventTrack.StrafeNudge> strafes = track.eventTrack().strafeNudges();
        double antiAfkScore = 0.0;
        boolean leftFirst = false;
        int alternatingPairs = 0;

        if (strafes.size() >= 3) {
            leftFirst = strafes.get(0).lateralSign() == -1;
            List<Integer> durs = new ArrayList<>(strafes.size());
            List<Long> gaps = new ArrayList<>();
            for (int i = 0; i < strafes.size(); i++) {
                EventTrack.StrafeNudge s = strafes.get(i);
                durs.add(s.durationTicks());
                if (i > 0) {
                    if (s.lateralSign() == -strafes.get(i - 1).lateralSign()) {
                        alternatingPairs++;
                    }
                    if (s.gapFromPrevTicks() > 0) {
                        gaps.add(s.gapFromPrevTicks());
                    }
                }
            }
            double altFrac = (double) alternatingPairs / (strafes.size() - 1);
            double durCv = MathUtil.coefficientOfVariation(durs);
            double gapCv = gaps.size() >= 2 ? MathUtil.coefficientOfVariation(gaps) : 0.35;

            // AntiAfkController holds for exact antiAfkHoldDurationTicks (very low durCV) and alternates L-R-L-R
            if (altFrac >= 0.80 && durCv <= 0.25 && gapCv <= 0.55 && (leftFirst || strafes.size() >= 4)) {
                antiAfkScore = 0.0;
                antiAfkScore += altFrac * 40.0;
                antiAfkScore += MathUtil.clamp((0.28 - durCv) / 0.28, 0.0, 1.0) * 35.0;
                antiAfkScore += leftFirst ? 15.0 : 5.0;
                antiAfkScore += Math.min(10.0, strafes.size() * 2.5);
            }
        }

        // 2. AutoWalker mid-air full-input reversals
        List<EventTrack.AirReversalEvent> airRevs = track.eventTrack().airReversals();
        double airRevScore = 0.0;
        if (airRevs.size() >= 3) {
            airRevScore = Math.min(88.0, 52.0 + airRevs.size() * 10.0);
        }

        // 3. AutoFlyer session-static 140-220ms double-space takeoff cadence
        List<EventTrack.TakeoffEvent> takeoffs = track.eventTrack().takeoffEvents();
        double flyerScore = 0.0;
        int validTakeoffs = 0;
        long minDelay = Long.MAX_VALUE;
        long maxDelay = Long.MIN_VALUE;
        for (EventTrack.TakeoffEvent t : takeoffs) {
            if (t.delayMs() >= 115L && t.delayMs() <= 260L) {
                validTakeoffs++;
                if (t.delayMs() < minDelay) minDelay = t.delayMs();
                if (t.delayMs() > maxDelay) maxDelay = t.delayMs();
            }
        }
        if (validTakeoffs >= 3 && (maxDelay - minDelay) <= 55L) {
            flyerScore = Math.min(92.0, 62.0 + validTakeoffs * 8.0 + ((maxDelay - minDelay) <= 25L ? 10.0 : 0.0));
        }

        double score = Math.max(antiAfkScore, Math.max(airRevScore, flyerScore));
        if (score <= 0.0) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.MOVEMENT);
        }

        int triggeredBranches = (antiAfkScore > 0 ? 1 : 0) + (airRevScore > 0 ? 1 : 0) + (flyerScore > 0 ? 1 : 0);
        if (triggeredBranches >= 2) {
            score = Math.min(100.0, score + 10.0);
        }

        double confidence = MathUtil.clamp(
            0.52 + Math.max(strafes.size(), Math.max(airRevs.size(), validTakeoffs)) * 0.09,
            0.0, 0.94
        );
        String evidence = String.format(
            Locale.ROOT,
            "antiAfk=%d(L1=%s,alt=%d), airRev=%d, flyerTakeoff=%d(span=%dms)",
            strafes.size(), leftFirst, alternatingPairs, airRevs.size(),
            validTakeoffs, validTakeoffs >= 2 ? (maxDelay - minDelay) : 0L
        );
        return new CheckHit(id(), MacroFamily.KINEMATIC, MacroCategory.MOVEMENT, score, confidence, evidence);
    }
}
