package net.macrodetector.detectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroCategory;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.model.TickSample;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

/**
 * 1:1 source-verified detector for Kinematic 4.1.17-beta Garden Farming scripts:
 * - Supports all 14 verified Kinematic crop (yawOffsetFromCardinal, pitch) profiles.
 * - Uses circular yaw mean & stdDev to eliminate +/-180 deg wrap artifacts.
 * - Legit-Farmer FP Guard: locked yaw/pitch + straight movement + continuous swing ALONE
 *   never flags (legit Hypixel Garden players lift their mouse / use keybinds). Requires at
 *   least one Kinematic-specific dynamic invariant: RowDirectionChangeHelper tight pause windows,
 *   Cocoa sneak-on-row-switch, OrganicKeyReleaseHelper 0-5t release-repress dips, or
 *   SqueakyMousematController 0.05x realignment.
 */
public final class FarmingLaneLockCheck implements MacroCheck {
    // 14 verified Kinematic 4.1.17-beta crop profiles: {name, yawOffsetFromCardinalDeg, pitchCenterDeg, pitchTolDeg}
    private record CropProfile(String name, double yawOffsetDeg, double pitchDeg, double pitchTolDeg) {}

    private static final CropProfile[] CROP_PROFILES = {
        new CropProfile("wart/cactus-0",      0.0,    0.0,  3.5),
        new CropProfile("wart-8",             0.0,    8.0,  3.0),
        new CropProfile("cocoa",              0.0,  -45.0,  3.5),
        new CropProfile("cobble",             0.0,  -90.0,  3.0),
        new CropProfile("melon-compact",      0.0,  -59.0,  3.0),
        new CropProfile("melon-normal-stem",  0.0,   28.0,  3.5),
        new CropProfile("melon-normal-fruit", 0.0,   38.0,  4.5),
        new CropProfile("cane/flower-45",    45.0,    0.0,  3.5),
        new CropProfile("cane/flower-m45",  -45.0,    0.0,  3.5),
        new CropProfile("mushroom-30",       30.0,    0.0,  3.5),
        new CropProfile("mushroom-m30",     -30.0,    0.0,  3.5),
        new CropProfile("melon2-35/40",      35.0,   40.0,  4.5),
        new CropProfile("wart-26.57",       -26.57, -26.57, 4.0),
        new CropProfile("mushroom2-6.7",      0.0,    6.7,  2.5),
        new CropProfile("echo-22",            0.0,   22.5,  3.5)
    };

    @Override
    public String id() {
        return "farming.lane_lock";
    }

    /**
     * Checks whether (meanYaw, meanPitch) matches any of Kinematic 4.1.17-beta's verified crop profiles.
     */
    public static boolean matchesKinematicCropProfile(double meanYaw, double meanPitch, boolean quantized, double yawTol) {
        for (CropProfile cp : CROP_PROFILES) {
            double yErr = MathUtil.cardinalOffsetYawError(meanYaw, cp.yawOffsetDeg());
            double pErr = Math.abs(meanPitch - cp.pitchDeg());
            double pTol = quantized ? cp.pitchTolDeg() + 1.0 : cp.pitchTolDeg();
            if (yErr <= yawTol && pErr <= pTol) {
                return true;
            }
        }
        return false;
    }

    @Override
    public CheckHit evaluate(PlayerTrack track, DetectorConfig config) {
        int n = track.size();
        if (n < 80) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.FARMING);
        }

        boolean quantized = track.isNetworkQuantized();
        double yawTol = quantized ? Math.max(2.2, config.kinematicCardinalYawToleranceDeg + 0.8) : config.kinematicCardinalYawToleranceDeg + 0.6;

        double[] yaws = new double[n];
        double[] pitches = new double[n];
        int movingTicks = 0;
        int axisAlignedTicks = 0;
        int swingingTicks = 0;

        for (int i = 0; i < n; i++) {
            TickSample s = track.get(i);
            yaws[i] = TickSample.wrapDegreesDouble(s.yaw());
            pitches[i] = s.pitch();
            if (s.swinging()) {
                swingingTicks++;
            }
            double ax = Math.abs(s.vx());
            double az = Math.abs(s.vz());
            double speed = Math.hypot(ax, az);
            if (speed >= 0.08) {
                movingTicks++;
                boolean pureX = ax >= 0.08 && az <= ax * 0.14;
                boolean pureZ = az >= 0.08 && ax <= az * 0.14;
                boolean diag45 = ax >= 0.08 && az >= 0.08 && Math.abs(ax - az) <= Math.max(ax, az) * 0.25;
                if (pureX || pureZ || diag45) {
                    axisAlignedTicks++;
                }
            }
        }

        if (movingTicks < 60) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.FARMING);
        }

        double meanYaw = MathUtil.circularMeanDeg(yaws);
        double yawStd = MathUtil.circularStdDevDeg(yaws);
        double meanPitch = MathUtil.mean(pitches);
        double pitchStd = MathUtil.stdDev(pitches);
        double axisRatio = (double) axisAlignedTicks / movingTicks;
        double swingRatio = (double) swingingTicks / n;

        if (axisRatio < 0.78 || yawStd > 2.5 || pitchStd > 2.5) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.FARMING);
        }

        // Match against all verified Kinematic crop target angle profiles
        CropProfile matchedProfile = null;
        double bestAngleErr = Double.MAX_VALUE;
        for (CropProfile cp : CROP_PROFILES) {
            double yErr = MathUtil.cardinalOffsetYawError(meanYaw, cp.yawOffsetDeg());
            double pErr = Math.abs(meanPitch - cp.pitchDeg());
            double pTol = quantized ? cp.pitchTolDeg() + 1.0 : cp.pitchTolDeg();
            if (yErr <= yawTol && pErr <= pTol) {
                double tot = yErr + pErr;
                if (tot < bestAngleErr) {
                    bestAngleErr = tot;
                    matchedProfile = cp;
                }
            }
        }
        if (matchedProfile == null) {
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.FARMING);
        }

        // Legit-Farmer FP Guard: REQUIRE Kinematic-specific farming dynamics
        List<EventTrack.RowReversalEvent> reversals = track.eventTrack().rowReversals();
        List<Integer> reversalPauses = new ArrayList<>(reversals.size());
        List<Long> rowGaps = new ArrayList<>();
        int sneakRowSwitches = 0;
        int organicDipSwitches = 0;
        int maxPause = 0;
        for (int i = 0; i < reversals.size(); i++) {
            EventTrack.RowReversalEvent r = reversals.get(i);
            reversalPauses.add(r.pauseTicks());
            if (r.pauseTicks() > maxPause) maxPause = r.pauseTicks();
            if (r.hadSneakPulse()) sneakRowSwitches++;
            if (r.hadOrganicSwingDip()) organicDipSwitches++;
            if (i > 0) {
                rowGaps.add(r.tick() - reversals.get(i - 1).tick());
            }
        }

        // Fast 0..2t human A<->D keybind reversals ({0, 1, 1, 2}) are normal for legit Garden farmers.
        // Mechanical pauses require either a robotic non-zero dwell (>= 2.0t avg, CV <= 0.16, std <= 0.55)
        // OR >= 4 frame-perfect identical 0-tick reversals with uniform row lengths (rowGapCv <= 0.04).
        double pauseMean = MathUtil.meanList(reversalPauses);
        double pauseStd = MathUtil.stdDevList(reversalPauses);
        double pauseCv = MathUtil.coefficientOfVariation(reversalPauses);
        double rowGapCv = rowGaps.size() >= 2 ? MathUtil.coefficientOfVariation(rowGaps) : 1.0;

        boolean roboticNonZeroDwell = reversals.size() >= 3
            && pauseMean >= 2.0 && pauseCv <= 0.12 && pauseStd <= 0.35 && rowGapCv <= 0.05;
        boolean framePerfectZeroDwell = reversals.size() >= 4
            && maxPause == 0 && rowGapCv <= 0.04;
        boolean tightRowPauses = roboticNonZeroDwell || framePerfectZeroDwell;
        boolean hasCocoaSneak = sneakRowSwitches >= 2;
        boolean hasOrganicKeyDip = organicDipSwitches >= 2;
        boolean hasMousematRealign = !track.eventTrack().realignmentEvents().isEmpty();

        if (!tightRowPauses && !hasCocoaSneak && !hasOrganicKeyDip && !hasMousematRealign) {
            // Legit Hypixel Garden keybind farmer (mouse lifted / straight rows / human variable turnarounds)
            return CheckHit.none(id(), MacroFamily.KINEMATIC, MacroCategory.FARMING);
        }

        double score = 0.0;
        score += MathUtil.clamp((2.2 - yawStd) / 2.2, 0.0, 1.0) * 20.0;
        score += MathUtil.clamp((2.2 - pitchStd) / 2.2, 0.0, 1.0) * 16.0;
        score += MathUtil.clamp((axisRatio - 0.72) / 0.28, 0.0, 1.0) * 16.0;
        score += Math.min(1.0, swingRatio / 0.65) * 10.0;
        if (tightRowPauses) score += 22.0;
        if (hasCocoaSneak) score += 14.0;
        if (hasOrganicKeyDip) score += 16.0;
        if (hasMousematRealign) score += 16.0;
        // Non-cardinal exact Kinematic crop angle (e.g. -26.57, +35/40, +/-30, +/-45) adds specificity
        if (Math.abs(matchedProfile.yawOffsetDeg()) > 1.0 || Math.abs(matchedProfile.pitchDeg()) > 10.0) {
            score += 8.0;
        }
        score = Math.min(100.0, score);

        int dynamicCount = (tightRowPauses ? 1 : 0) + (hasCocoaSneak ? 1 : 0)
            + (hasOrganicKeyDip ? 1 : 0) + (hasMousematRealign ? 1 : 0);
        double confidence = MathUtil.clamp(
            0.52 + reversals.size() * 0.09 + dynamicCount * 0.10,
            0.0, 0.96
        );
        String evidence = String.format(
            Locale.ROOT,
            "crop=%s, yawStd=%.2f, rev=%d(sneak=%d,orgDip=%d,mat=%d)",
            matchedProfile.name(), yawStd, reversals.size(),
            sneakRowSwitches, organicDipSwitches, track.eventTrack().realignmentEvents().size()
        );
        return new CheckHit(id(), MacroFamily.KINEMATIC, MacroCategory.FARMING, score, confidence, evidence);
    }
}
