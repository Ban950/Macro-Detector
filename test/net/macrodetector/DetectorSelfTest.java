package net.macrodetector;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import net.macrodetector.detectors.MathUtil;
import net.macrodetector.engine.DetectionEngine;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.EvidenceTier;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.model.PlayerAssessment;
import net.macrodetector.model.TickSample;
import net.macrodetector.telemetry.SwingPacketTracker;

public final class DetectorSelfTest {
    private static final double NET_STEP = 360.0 / 256.0;

    public static void main(String[] args) {
        int passed = 0;
        int failed = 0;

        if (testMotionRotationCurve(false)) passed++; else failed++;
        if (testMotionRotationCurve(true)) passed++; else failed++;
        if (testMotionRotationWithOutlierHealTurn()) passed++; else failed++;
        if (testMotionLongHorizonMouseWiggle(false)) passed++; else failed++;
        if (testMotionLongHorizonMouseWiggle(true)) passed++; else failed++;
        if (testMotionCobble50To1Wiggle()) passed++; else failed++;
        if (testMotionGhostHealingAndHyperion90(false)) passed++; else failed++;
        if (testMotionGhostHealingAndHyperion90(true)) passed++; else failed++;
        if (testMotionGhostHealSlowDescent8Ticks()) passed++; else failed++;
        if (testSwingPacketTrackerRawEdges()) passed++; else failed++;
        if (testMotionContinuousSneakEtherwarp()) passed++; else failed++;
        if (testMotionPathEtherwarpUnsneaked()) passed++; else failed++;
        if (testMotionFishingArmorStand345t()) passed++; else failed++;
        if (testMotionFishingFallbackHookDyWithCastFall()) passed++; else failed++;
        if (testMotionAutoKillerAndAimPoint()) passed++; else failed++;
        if (testMotionAutoKillerUnder17TpsLag()) passed++; else failed++;
        if (testMotionZealot30tSneak()) passed++; else failed++;
        if (testMotionDelayTimerUniformAnd2xSpike()) passed++; else failed++;
        if (testMotionNonCardinalCropAndRowAim()) passed++; else failed++;
        if (testMotionPostTpJitterAndAntiAfkMovement()) passed++; else failed++;
        if (testMotionAutoFlyerAndAutoWalker()) passed++; else failed++;
        if (testAuxiliaryCorroborationBoost()) passed++; else failed++;

        if (testLegitSmoothstepMining()) passed++; else failed++;
        if (testLegitConstantAngleFarming()) passed++; else failed++;

        if (testLegitHumanGeneral()) passed++; else failed++;
        if (testLegitHypixelGardenKeybindFarmer()) passed++; else failed++;
        if (testLegitGardenFarmerFastTurnarounds()) passed++; else failed++;
        if (testLegitWeaponSwapAngleNoReturn()) passed++; else failed++;
        if (testLegitHighCpsPvpJitterClicker()) passed++; else failed++;
        if (testLegitPvpThrottled3tSwings()) passed++; else failed++;
        if (testLegitHumanFisher()) passed++; else failed++;
        if (testLegitGemstoneMiner()) passed++; else failed++;
        if (testLegitNorthFacingWrapPlayer()) passed++; else failed++;
        if (testStandaloneAuxiliaryNoSoloAlert()) passed++; else failed++;

        System.out.printf(Locale.ROOT, "%n=== SUMMARY: %d passed, %d failed ===%n", passed, failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static float maybeQuantize(float angle, boolean remoteQuantized) {
        if (!remoteQuantized) {
            return angle;
        }
        return (float) (Math.round(angle / NET_STEP) * NET_STEP);
    }

    private static boolean testMotionRotationCurve(boolean remoteQuantized) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        float gcd = 0.15f;
        double comp = MathUtil.clamp(0.35634039526 / gcd, 0.1, 24.0);
        double sessionRnd = 0.992;
        double baseScale = comp * 1.0 * sessionRnd * 24.0;

        float yaw = 0.0f;
        float pitch = 0.0f;
        long t = 1;

        float[][] targets = {
            {72.0f, -22.0f},
            {168.0f, 18.0f},
            {210.0f, -12.0f},
            {102.0f, 24.0f}
        };

        for (int idx = 0; idx < targets.length; idx++) {
            float targetYaw = targets[idx][0];
            float targetPitch = targets[idx][1];
            double aof = (idx == 3) ? 0.2 : 1.0;
            double aa = (idx == 3) ? 4.0 : 3.0;

            for (int step = 0; step < 25; step++) {
                double dYaw = TickSample.deltaYaw(yaw, targetYaw);
                double remY = Math.abs(dYaw);
                double remP = Math.abs(targetPitch - pitch);
                double tot = remY + remP;
                if (tot < gcd) {
                    break;
                }
                double accY = MathUtil.motionAcc(remY, true, aof, aa);
                double accP = MathUtil.motionAcc(remP, false, aof, aa);
                double rawY = accY * (remY / tot) * baseScale;
                double rawP = accP * (remP / tot) * baseScale;
                float qY = gcd * Math.max(1, (int) Math.round(rawY));
                float qP = gcd * Math.max(1, (int) Math.round(rawP));

                if (qY >= remY) {
                    int stepsY = Math.round((float) remY / gcd);
                    yaw += (dYaw >= 0 ? 1 : -1) * stepsY * gcd;
                } else {
                    yaw += (dYaw >= 0 ? qY : -qY);
                }
                if (qP >= remP) {
                    int stepsP = Math.round((float) remP / gcd);
                    pitch += (targetPitch >= pitch ? 1 : -1) * stepsP * gcd;
                } else {
                    pitch += (targetPitch >= pitch ? qP : -qP);
                }

                engine.recordSample(id, "MotionRot", new TickSample(
                    t, t * 50L, 0, 70, 0, 0, 0, 0,
                    maybeQuantize(yaw, remoteQuantized),
                    maybeQuantize(pitch, remoteQuantized),
                    true, false, false, false, 0,
                    "minecraft:diamond_sword", false, 0, 0
                ));
                t++;
                if (qY >= remY && qP >= remP) {
                    break;
                }
            }

            for (int w = 0; w < 8; w++) {
                engine.recordSample(id, "MotionRot", new TickSample(
                    t, t * 50L, 0, 70, 0, 0, 0, 0,
                    maybeQuantize(yaw, remoteQuantized),
                    maybeQuantize(pitch, remoteQuantized),
                    true, false, false, false, 0,
                    "minecraft:diamond_sword", false, 0, 0
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean quantCheck = engine.getTrack(id).isNetworkQuantized() == remoteQuantized;
        double minScore = remoteQuantized ? 60.0 : 70.0;
        boolean ok = quantCheck && a.motionScore() >= minScore
            && a.primaryFamily() == MacroFamily.PROFILE_A
            && a.profileAMechanismCount() == 1 && !a.isFlagged(65.0);
        printResult("MotionRotation(" + (remoteQuantized ? "1.406q" : "full") + ")", a, ok,
            "expected single-mech PROFILE_A >= " + minScore + "% unflagged & quant=" + remoteQuantized);
        return ok;
    }

    private static boolean testMotionLongHorizonMouseWiggle(boolean remoteQuantized) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(13L);
        float baseYaw = 90.0f;
        float basePitch = 0.0f;
        double cumY = 0.0;
        double cumP = 0.0;
        double halfY = 2.0;
        double halfP = 1.5;
        int nextWiggle = 200;
        int ticksSince = 0;

        for (long t = 1; t <= 1450; t++) {
            ticksSince++;
            if (ticksSince >= nextWiggle) {
                ticksSince = 0;
                nextWiggle = 200 + rng.nextInt(75);
                double sy = (0.4 + rng.nextDouble() * 0.6) * halfY;
                double sp = (0.4 + rng.nextDouble() * 0.6) * halfP;
                if (cumY > halfY) sy = -Math.abs(sy);
                else if (cumY < -halfY) sy = Math.abs(sy);
                else if (rng.nextBoolean()) sy = -sy;

                if (cumP > halfP) sp = -Math.abs(sp);
                else if (cumP < -halfP) sp = Math.abs(sp);
                else if (rng.nextBoolean()) sp = -sp;

                cumY += sy;
                cumP += sp;
            }
            float y = maybeQuantize(baseYaw + (float) cumY, remoteQuantized);
            float p = maybeQuantize(basePitch + (float) cumP, remoteQuantized);
            engine.recordSample(id, "MotionWiggle", new TickSample(
                t, t * 50L, 0, 70, t * 0.2, 0, 0, 0.2,
                y, p, true, false, false, true, (int) (t % 6),
                "minecraft:golden_hoe", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 1450);
        boolean ok = a.motionScore() >= 65.0 && a.primaryFamily() == MacroFamily.PROFILE_A;
        printResult("MotionWiggleLong(" + (remoteQuantized ? "1.406q" : "full") + ")", a, ok, "expected MOTION >= 65% over 1450t");
        return ok;
    }

    private static boolean testMotionCobble50To1Wiggle() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(29L);
        double cumY = 0.0;
        double cumP = 0.0;
        int nextWiggle = 210;
        int ticksSince = 0;

        for (long t = 1; t <= 1050; t++) {
            ticksSince++;
            if (ticksSince >= nextWiggle) {
                ticksSince = 0;
                nextWiggle = 200 + rng.nextInt(75);
                double sy = rng.nextDouble() * 0.05;
                double sp = (0.35 + rng.nextDouble() * 0.65) * 2.5;
                if (cumY > 0.05) sy = -sy; else if (cumY < -0.05) sy = Math.abs(sy); else if (rng.nextBoolean()) sy = -sy;
                if (cumP > 2.5) sp = -sp; else if (cumP < -2.5) sp = Math.abs(sp); else if (rng.nextBoolean()) sp = -sp;
                cumY += sy;
                cumP += sp;
            }
            engine.recordSample(id, "MotionCobble", new TickSample(
                t, t * 50L, 0, 70, 0, 0, 0, 0,
                (float) (0.0 + cumY), (float) MathUtil.clamp(-85.0 + cumP, -90.0, 90.0),
                true, false, false, true, (int) (t % 6),
                "minecraft:golden_pickaxe", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 1050);
        boolean ok = a.motionScore() >= 65.0 && a.primaryFamily() == MacroFamily.PROFILE_A;
        printResult("MotionCobble50:1Wiggle", a, ok, "expected MOTION >= 65%");
        return ok;
    }

    private static boolean testMotionGhostHealingAndHyperion90(boolean remoteQuantized) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        long t = 1;

        for (int i = 0; i < 10; i++) {
            engine.recordSample(id, "MotionGhostHeal", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0,
                maybeQuantize(30f, remoteQuantized), maybeQuantize(10f, remoteQuantized),
                true, false, false, false, 0, "minecraft:diamond_sword", false, 0, 0
            ));
            t++;
        }

        float[] pitches = {28f, 56f, 79.4f, 79.4f, 79.4f, 60f, 45f, 45f, 45f};
        for (int k = 0; k < pitches.length; k++) {
            String item = (k <= 4) ? "minecraft:iron_sword" : "minecraft:diamond_sword";
            boolean click = (k == 2 || k == 4);
            if (k == 3) {
                z += 3.0;
            }
            engine.recordSample(id, "MotionGhostHeal", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0,
                maybeQuantize(34f, remoteQuantized), maybeQuantize(pitches[k], remoteQuantized),
                true, false, false, click, click ? 0 : 2, click, item,
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }

        long[] clickTicks = {t + 2, t + 6, t + 9, t + 13, t + 17, t + 20};
        long endT = t + 24;
        while (t <= endT) {
            boolean edge = false;
            for (long ct : clickTicks) {
                if (t == ct) edge = true;
            }
            engine.recordSample(id, "MotionGhostHeal", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0,
                maybeQuantize(35f, remoteQuantized), maybeQuantize(90.0f, remoteQuantized),
                true, false, false, edge, edge ? 0 : 3, edge, "minecraft:iron_sword",
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.motionScore() >= 65.0 && a.primaryFamily() == MacroFamily.PROFILE_A;
        printResult("MotionGhostHeal(" + (remoteQuantized ? "1.406q" : "full") + ")", a, ok, "expected MOTION >= 65%");
        return ok;
    }

    private static boolean testMotionContinuousSneakEtherwarp() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        float yaw = 0f, pitch = 0f;
        long t = 1;

        float[][] targets = {{65f, -12f}, {135f, 8f}, {205f, -10f}};
        for (float[] tgt : targets) {

            float sy = yaw;
            float sp = pitch;
            for (int k = 1; k <= 12; k++) {
                double frac = k / 12.0;
                yaw = (float) (sy + TickSample.deltaYaw(sy, tgt[0]) * frac);
                pitch = (float) (sp + (tgt[1] - sp) * frac);
                engine.recordSample(id, "MotionEW", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0, yaw, pitch,
                    true, true, false, false, 0, "minecraft:diamond_shovel", false, 0, 0
                ));
                t++;
            }

            for (int w = 0; w < 3; w++) {
                engine.recordSample(id, "MotionEW", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0, yaw, pitch,
                    true, true, false, false, 0, "minecraft:diamond_shovel", false, 0, 0
                ));
                t++;
            }
            double[] look = MathUtil.lookVector(yaw, pitch);
            x += look[0] * 16.0;
            y += look[1] * 16.0;
            z += look[2] * 16.0;

            engine.recordSample(id, "MotionEW", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0, yaw, pitch,
                true, true, false, false, 0, "minecraft:diamond_shovel", false, 0, 0
            ));
            t++;
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.motionScore() >= 65.0 && a.primaryFamily() == MacroFamily.PROFILE_A;
        printResult("MotionContinuousSneakEW", a, ok, "expected MOTION >= 65% (continuous 15t+ sneak)");
        return ok;
    }

    private static boolean testMotionPathEtherwarpUnsneaked() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        long t = 1;
        int[] gaps = {6, 7, 5, 6, 7};

        for (int g : gaps) {
            for (int w = 0; w < g - 1; w++) {
                engine.recordSample(id, "MotionPathEW", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0.22, 0f, 0f,
                    true, false, true, false, 0, "minecraft:diamond_shovel", false, 0, 0
                ));
                z += 0.22;
                t++;
            }
            z += 9.0;
            engine.recordSample(id, "MotionPathEW", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 9.0, 0f, 0f,
                true, false, true, false, 0, "minecraft:diamond_shovel", false, 0, 0
            ));
            t++;
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.motionScore() >= 65.0 && a.primaryFamily() == MacroFamily.PROFILE_A;
        printResult("MotionPathEtherwarp", a, ok, "expected MOTION >= 65%");
        return ok;
    }

    private static boolean testMotionFishingArmorStand345t() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long t = 1;
        int[] delays = {3, 5, 4, 3, 5, 4};

        for (int d : delays) {
            for (int w = 0; w < 30; w++) {
                engine.recordSample(id, "MotionFisher", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, 63.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }

            for (int b = 0; b < d; b++) {
                engine.recordSample(id, "MotionFisher", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, 63.0, 0.0, true, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }

            for (int r = 0; r < 7; r++) {
                engine.recordSample(id, "MotionFisher", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, r == 0, 0, r == 0, "minecraft:fishing_rod",
                    false, 0.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = hitTier(a, "fishing.bite_cadence") == EvidenceTier.AUXILIARY_EXACT
            && a.overallScore() == 0.0 && !a.isFlagged(65.0);
        printResult("MotionFishingStand!!!", a, ok, "expected aux hit visible & unflagged 0%");
        return ok;
    }

    private static boolean testMotionAutoKillerAndAimPoint() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(99L);

        long lastAttackMs = 0L;
        int nextDelayMs = 50;
        double refreshIntervalMs = 650.0;
        long lastRefreshMs = 0L;
        double aimH = 0.50;
        double aimYawErr = 1.0;

        for (long t = 1; t <= 220; t++) {
            long nowMs = t * 50L;
            boolean swingEdge = false;
            if (nowMs - lastAttackMs > nextDelayMs) {
                swingEdge = true;
                lastAttackMs = nowMs;
                nextDelayMs = rng.nextInt(150) + 50;
                if (rng.nextDouble() < 0.02) {
                    nextDelayMs += rng.nextInt(150);
                }
            }

            if (nowMs - lastRefreshMs > refreshIntervalMs) {
                lastRefreshMs = nowMs;
                refreshIntervalMs = 0.2 * refreshIntervalMs + (400.0 + rng.nextDouble() * 500.0);
                aimH = 0.24 + rng.nextDouble() * 0.54;
                aimYawErr = -5.0 + rng.nextDouble() * 10.0;
            }
            engine.recordSample(id, "MotionAutoKiller", new TickSample(
                t, nowMs, 0, 70, 0, 0, 0, 0, 20f, 5f,
                true, false, true, swingEdge, swingEdge ? 0 : 2, swingEdge,
                "minecraft:diamond_sword", false, 0, 0, false,
                true, aimH, aimYawErr, 3.2
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 220);
        boolean ok = a.motionScore() >= 70.0 && a.primaryFamily() == MacroFamily.PROFILE_A;
        printResult("MotionAutoKiller+AimPt", a, ok, "expected MOTION >= 70%");
        return ok;
    }

    private static boolean testMotionZealot30tSneak() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();

        for (long t = 1; t <= 380; t++) {
            boolean sneaking = (t >= 30 && t < 60)
                || (t >= 120 && t < 150)
                || (t >= 210 && t < 270)
                || (t >= 330 && t < 360);
            engine.recordSample(id, "MotionZealot", new TickSample(
                t, t * 50L, t * 0.15, 70, 0, 0.15, 0, 0, 90f, 0f,
                true, sneaking, !sneaking, false, 0, "minecraft:diamond_sword", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 380);
        boolean ok = !hasHit(a, "sneak.timer_window") && a.overallScore() == 0.0 && !a.isFlagged(65.0);
        printResult("MotionZealot30tReject", a, ok, "expected 30t sneak rejected (pinned 20-29t)");
        return ok;
    }

    private static boolean testMotionDelayTimerUniformAnd2xSpike() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(77L);
        long lastClickMs = 0L;
        long targetMs = 240L + rng.nextInt(90);
        int clicks = 0;

        for (long t = 1; t <= 260; t++) {
            long nowMs = t * 50L;
            boolean edge = false;
            if (nowMs - lastClickMs >= targetMs) {
                edge = true;
                clicks++;
                lastClickMs = nowMs;
                targetMs = 240L + rng.nextInt(90);

                if (clicks == 10) {
                    targetMs *= 2L;
                }
            }
            engine.recordSample(id, "MotionDelayTimer", new TickSample(
                t, nowMs, 0, 70, 0, 0, 0, 0, 0f, 90.0f,
                true, false, false, edge, edge ? 0 : 2, edge,
                "minecraft:iron_sword", false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 260);
        boolean ok = hitTier(a, "timing.uniform_delay") == EvidenceTier.DIAGNOSTIC
            && hasHit(a, "heal.angle_snap") && a.motionScore() >= 65.0
            && a.profileAMechanismCount() == 1 && !a.isFlagged(65.0);
        printResult("MotionDelayTimer+2x", a, ok, "expected diag timing.uniform_delay + single-mech heal, unflagged");
        return ok;
    }

    private static boolean testMotionNonCardinalCropAndRowAim() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        float yaw = 35.0f;
        float pitch = 40.0f;
        int dir = 1;

        for (long t = 1; t <= 240; t++) {

            boolean pause = (t % 50 == 49);
            if (t % 50 == 0) {
                dir = -dir;
            }
            boolean organicDip = (t % 50 == 48 || t % 50 == 49);
            double vz = pause ? 0.0 : (dir * 0.26);
            z += vz;

            if (t >= 160 && t <= 165) {
                yaw += 0.35f;
            } else if (t >= 176 && t <= 179) {
                yaw -= 0.35f;
            }

            engine.recordSample(id, "MotionCrop35", new TickSample(
                t, t * 50L, x, y, z, 0, 0, vz,
                yaw, pitch, true, false, false, !organicDip, (int) (t % 6),
                "minecraft:golden_axe", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 240);
        boolean ok = hitTier(a, "farming.lane_lock") == EvidenceTier.DIAGNOSTIC
            && a.overallScore() == 0.0 && !a.isFlagged(65.0);
        printResult("MotionCrop35+RowAim", a, ok, "expected diagnostic farming.lane_lock & unflagged 0%");
        return ok;
    }

    private static boolean testMotionPostTpJitterAndAntiAfkMovement() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        float yaw = 0f, pitch = 0f;
        long t = 1;

        engine.recordSample(id, "MotionAntiAfk", new TickSample(
            t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
        ));
        x += 12.0;
        engine.recordSample(id, "MotionAntiAfk", new TickSample(
            t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
        ));
        float[][] jitterSteps = {{6.2f, -4.8f}, {-3.1f, 2.4f}, {2.9f, -1.9f}, {-2.6f, 2.1f}};
        for (float[] js : jitterSteps) {
            yaw += js[0];
            pitch += js[1];
            engine.recordSample(id, "MotionAntiAfk", new TickSample(
                t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
            ));
            for (int w = 0; w < 5; w++) {
                engine.recordSample(id, "MotionAntiAfk", new TickSample(
                    t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
                ));
            }
        }

        yaw = 0f;
        pitch = 0f;
        for (int k = 0; k < 4; k++) {
            for (int idle = 0; idle < 22; idle++) {
                engine.recordSample(id, "MotionAntiAfk", new TickSample(
                    t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
                ));
            }
            double vx = (k % 2 == 0) ? 0.22 : -0.22;
            for (int s = 0; s < 5; s++) {
                x += vx;
                engine.recordSample(id, "MotionAntiAfk", new TickSample(
                    t++, t * 50L, x, y, z, vx, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
                ));
            }
        }
        for (int idle = 0; idle < 12; idle++) {
            engine.recordSample(id, "MotionAntiAfk", new TickSample(
                t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean hasPostTp = hitTier(a, "movement.realignment") == EvidenceTier.PRIMARY_EXACT;
        boolean hasAntiAfk = hitTier(a, "movement.anti_afk") == EvidenceTier.DIAGNOSTIC;
        boolean ok = hasPostTp && hasAntiAfk && a.motionScore() >= 60.0
            && a.profileAMechanismCount() == 1 && !a.isFlagged(65.0);
        printResult("MotionPostTp+AntiAfk", a, ok, "expected single-mech postTp + diag antiAfk, unflagged");
        return ok;
    }

    private static boolean testMotionAutoFlyerAndAutoWalker() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        long t = 1;

        for (int k = 0; k < 3; k++) {
            engine.recordSample(id, "MotionFlyWalk", new TickSample(
                t++, t * 50L, x, y, z, 0, 0, 0, 0f, 0f, true, false, false, false, 0, "air", false, 0, 0
            ));

            y += 0.42;
            engine.recordSample(id, "MotionFlyWalk", new TickSample(
                t++, t * 50L, x, y, z, 0, 0.42, 0, 0f, 0f, false, false, false, false, 0, "air", false, 0, 0
            ));

            double vy = 0.42;
            for (int g = 0; g < 3; g++) {
                vy = (vy - 0.08) * 0.98;
                y += vy;
                engine.recordSample(id, "MotionFlyWalk", new TickSample(
                    t++, t * 50L, x, y, z, 0, vy, 0, 0f, 0f, false, false, false, false, 0, "air", false, 0, 0
                ));
            }

            y += 0.05;
            engine.recordSample(id, "MotionFlyWalk", new TickSample(
                t++, t * 50L, x, y, z, 0, 0.05, 0, 0f, 0f, false, false, false, false, 0, "air", false, 0, 0
            ));

            engine.recordSample(id, "MotionFlyWalk", new TickSample(
                t++, t * 50L, x, 70, z, 0, 0, 0, 0f, 0f, true, false, false, false, 0, "air", false, 0, 0
            ));
            y = 70;
        }

        for (int r = 0; r < 3; r++) {
            engine.recordSample(id, "MotionFlyWalk", new TickSample(
                t++, t * 50L, x, 71.0, z, 0.25, 0.10, 0, 0f, 0f, false, false, true, false, 0, "air", false, 0, 0
            ));
            engine.recordSample(id, "MotionFlyWalk", new TickSample(
                t++, t * 50L, x, 71.0, z, -0.22, 0.02, 0, 0f, 0f, false, false, true, false, 0, "air", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean hasFlyer = engine.getTrack(id).eventTrack().takeoffEvents().size() >= 3;
        boolean hasAirRev = engine.getTrack(id).eventTrack().airReversals().size() >= 3;
        boolean ok = hasFlyer && hasAirRev
            && hitTier(a, "movement.anti_afk") == EvidenceTier.DIAGNOSTIC
            && a.overallScore() == 0.0 && !a.isFlagged(65.0);
        printResult("MotionFlyer+AirRev", a, ok, "expected flyer>=3 & airRev>=3 & diag antiAfk, unflagged");
        return ok;
    }

    private static boolean testAuxiliaryCorroborationBoost() {
        DetectionEngine baseEng = new DetectionEngine(new DetectorConfig());
        DetectionEngine auxEng = new DetectionEngine(new DetectorConfig());
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();

        double z = 0;
        long t = 1;
        int[] gaps = {6, 7, 5};
        for (int g : gaps) {
            for (int w = 0; w < g - 1; w++) {
                TickSample s = new TickSample(
                    t, t * 50L, 0, 70, z, 0, 0, 0.2, 0f, 0f, true, false, true, false, 0, "minecraft:diamond_shovel", false, 0, 0
                );
                baseEng.recordSample(id1, "Base", s);
                auxEng.recordSample(id2, "WithAux", s);
                z += 0.2;
                t++;
            }
            z += 9.0;
            TickSample tp = new TickSample(
                t, t * 50L, 0, 70, z, 0, 0, 9.0, 0f, 0f, true, false, true, false, 0, "minecraft:diamond_shovel", false, 0, 0
            );
            baseEng.recordSample(id1, "Base", tp);
            auxEng.recordSample(id2, "WithAux", tp);
            t++;
        }

        for (int i = 0; i < 120; i++) {
            boolean sneaking = (i >= 10 && i < 30) || (i >= 50 && i < 75);
            TickSample s1 = new TickSample(
                t, t * 50L, 0, 70, z, 0, 0, 0, 0f, 0f, true, false, false, false, 0, "minecraft:iron_axe", false, 0, 0
            );
            TickSample s2 = new TickSample(
                t, t * 50L, 0, 70, z, 0, 0, 0, 0f, 0f, true, sneaking, false, false, 0, "minecraft:iron_axe", false, 0, 0
            );
            baseEng.recordSample(id1, "Base", s1);
            auxEng.recordSample(id2, "WithAux", s2);
            t++;
        }

        PlayerAssessment aBase = baseEng.evaluateTrack(baseEng.getTrack(id1), t);
        PlayerAssessment aAux = auxEng.evaluateTrack(auxEng.getTrack(id2), t);
        boolean ok = aBase.motionScore() > 0.0 && aAux.motionScore() > aBase.motionScore();
        printResult("AuxCorroborationBoost", aAux, ok,
            String.format(Locale.ROOT, "expected aux(%.1f%%) > base(%.1f%%)", aAux.motionScore(), aBase.motionScore()));
        return ok;
    }

    private static boolean testLegitSmoothstepMining() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 100, y = 40, z = 100;
        float yaw = 0.0f;
        float pitch = 10.0f;
        long t = 1;

        float[][] blockTargets = {
            {28f, -8f}, {56f, 14f}, {18f, -12f}, {-22f, 18f}, {15f, -5f}
        };

        for (float[] tgt : blockTargets) {
            float startYaw = yaw;
            float startPitch = pitch;
            double dYaw = tgt[0] - startYaw;
            double dPitch = tgt[1] - startPitch;
            int dur = 6;
            for (int s = 1; s <= dur; s++) {
                double u = (double) s / dur;
                double ease = 3.0 * u * u - 2.0 * u * u * u;
                yaw = (float) (startYaw + dYaw * ease);
                pitch = (float) (startPitch + dPitch * ease);
                engine.recordSample(id, "SecondaryMiner", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, true, (int) (t % 6),
                    "minecraft:prismarine_shard", false, 0, 0
                ));
                t++;
            }
            for (int m = 0; m < 14; m++) {
                engine.recordSample(id, "SecondaryMiner", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, true, (int) (t % 6),
                    "minecraft:prismarine_shard", false, 0, 0
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = !a.isFlagged(65.0) && a.overallScore() < 40.0;
        printResult("LegitSmoothstepMining", a, ok, "expected unflagged score < 40%");
        return ok;
    }

    private static boolean testLegitConstantAngleFarming() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        int dir = 1;
        for (int t = 1; t <= 160; t++) {
            if (t % 45 == 0) {
                dir = -dir;
            }
            double vx = (t % 45 == 44) ? 0.0 : (dir * 0.25);
            double vz = (t % 45 == 44) ? 0.0 : (dir * 0.12);
            x += vx;
            z += vz;
            engine.recordSample(id, "SecondaryFarmer", new TickSample(
                t, t * 50L, x, y, z, vx, 0.0, vz,
                45.0f, 12.0f, true, false, false, true, t % 6,
                "minecraft:golden_axe", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 160);
        boolean ok = !a.isFlagged(65.0) && a.overallScore() < 40.0;
        printResult("LegitConstantAngleFarm", a, ok, "expected unflagged score < 40%");
        return ok;
    }

    private static boolean testLegitHumanGeneral() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(42L);
        double x = 0, y = 70, z = 0;
        float yaw = 15.0f, pitch = 5.0f;

        for (int t = 1; t <= 240; t++) {
            double angle = Math.toRadians(yaw + Math.sin(t * 0.08) * 18.0);
            double speed = (t % 37 < 4) ? 0.0 : (0.16 + rng.nextDouble() * 0.09);
            double vx = -Math.sin(angle) * speed;
            double vz = Math.cos(angle) * speed;
            x += vx;
            z += vz;

            yaw += (float) ((rng.nextGaussian() * 3.8) + Math.sin(t * 0.17) * 2.5);
            pitch = (float) Math.max(-60.0, Math.min(60.0, pitch + rng.nextGaussian() * 1.9));
            boolean swinging = rng.nextDouble() < 0.25;

            engine.recordSample(id, "LegitGeneral", new TickSample(
                t, t * 50L, x, y, z, vx, 0.0, vz,
                yaw, pitch, true, false, speed > 0.2, swinging, swinging ? 1 : 0,
                "minecraft:diamond_pickaxe", false, 0.0, 0.0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 240);
        boolean ok = a.overallScore() < 25.0;
        printResult("LegitHumanGeneral", a, ok, "expected overall < 25% (0 FP)");
        return ok;
    }

    private static boolean testLegitHypixelGardenKeybindFarmer() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        int dir = 1;

        int[] rowLengths = {62, 58, 65, 55};
        int[] humanPauses = {3, 12, 6, 16};
        long t = 1;

        for (int r = 0; r < rowLengths.length; r++) {
            for (int k = 0; k < rowLengths[r]; k++) {
                double vz = dir * 0.28;
                z += vz;
                engine.recordSample(id, "LegitGardenFarmer", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, vz,
                    90.0f, 0.0f, true, false, false, true, (int) (t % 6),
                    "minecraft:golden_hoe", false, 0, 0
                ));
                t++;
            }
            for (int p = 0; p < humanPauses[r]; p++) {
                engine.recordSample(id, "LegitGardenFarmer", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0,
                    90.0f, 0.0f, true, false, false, true, (int) (t % 6),
                    "minecraft:golden_hoe", false, 0, 0
                ));
                t++;
            }
            dir = -dir;
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.overallScore() < 25.0;
        printResult("LegitGardenKeybindFarmer", a, ok, "expected overall < 25% (0 FP)");
        return ok;
    }

    private static boolean testLegitHighCpsPvpJitterClicker() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(123L);
        float yaw = 0f, pitch = 8f;
        long nextClickTick = 2;

        for (long t = 1; t <= 220; t++) {
            boolean edge = (t >= nextClickTick);
            if (edge) {

                double u = rng.nextDouble();
                int gap = u < 0.45 ? 1 : (u < 0.85 ? 2 : 3);
                nextClickTick = t + gap;
            }
            yaw += (float) (rng.nextGaussian() * 2.6);
            pitch = (float) MathUtil.clamp(pitch + rng.nextGaussian() * 1.4, -30, 35);
            double aimH = MathUtil.clamp(0.75 + rng.nextGaussian() * 0.18, 0.0, 1.15);

            engine.recordSample(id, "LegitPvpJitter", new TickSample(
                t, t * 50L, 0, 70, 0, 0.12, 0, 0.15, yaw, pitch,
                true, false, true, edge, edge ? 0 : 1, edge,
                "minecraft:diamond_sword", false, 0, 0, false,
                true, aimH, rng.nextGaussian() * 6.0, 2.8
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 220);
        boolean ok = a.overallScore() < 25.0;
        printResult("LegitPvpJitterClicker", a, ok, "expected overall < 25% (0 FP)");
        return ok;
    }

    private static boolean testLegitHumanFisher() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(55L);
        long t = 1;
        int[] humanReactions = {7, 13, 9, 16, 8, 14};
        int[] humanRecasts = {10, 22, 14, 31, 12, 19};

        for (int c = 0; c < humanReactions.length; c++) {
            for (int w = 0; w < 25; w++) {
                float y = 45f + (float) (rng.nextGaussian() * 0.6);
                float p = 20f + (float) (rng.nextGaussian() * 0.4);
                engine.recordSample(id, "LegitFisher", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, y, p,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, 63.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            for (int b = 0; b < humanReactions[c]; b++) {
                engine.recordSample(id, "LegitFisher", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, 63.0, 0.0, true, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            for (int r = 0; r < humanRecasts[c]; r++) {
                engine.recordSample(id, "LegitFisher", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f + (float) (rng.nextGaussian() * 1.2), 20f,
                    true, false, false, r == 0, 0, r == 0, "minecraft:fishing_rod",
                    false, 0.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.overallScore() < 25.0;
        printResult("LegitHumanFisher", a, ok, "expected overall < 25% (0 FP)");
        return ok;
    }

    private static boolean testLegitGemstoneMiner() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(88L);
        float yaw = 0f, pitch = 5f;
        long t = 1;
        float[][] blocks = {{24f, -6f}, {52f, 12f}, {15f, -15f}, {-18f, 16f}, {20f, -4f}};
        int[] humanBreakTicks = {11, 24, 15, 31, 18};

        for (int b = 0; b < blocks.length; b++) {

            float tgtY = blocks[b][0];
            float tgtP = blocks[b][1];
            float overY = tgtY + (tgtY >= yaw ? 3.8f : -3.8f);
            float overP = tgtP + (tgtP >= pitch ? 2.6f : -2.6f);
            int dur = 4 + rng.nextInt(5);
            float sy = yaw, sp = pitch;
            for (int k = 1; k <= dur; k++) {
                double f = (double) k / dur;
                yaw = (float) (sy + (overY - sy) * f + rng.nextGaussian() * 0.9);
                pitch = (float) (sp + (overP - sp) * f + rng.nextGaussian() * 0.7);
                engine.recordSample(id, "LegitMiner", new TickSample(
                    t, t * 50L, 100, 40, 100, 0, 0, 0, yaw, pitch,
                    true, false, false, true, (int) (t % 6), "minecraft:prismarine_shard", false, 0, 0
                ));
                t++;
            }

            yaw = (overY + tgtY) * 0.5f;
            pitch = (overP + tgtP) * 0.5f;
            engine.recordSample(id, "LegitMiner", new TickSample(
                t++, t * 50L, 100, 40, 100, 0, 0, 0, yaw, pitch,
                true, false, false, true, (int) (t % 6), "minecraft:prismarine_shard", false, 0, 0
            ));
            yaw = tgtY;
            pitch = tgtP;
            for (int m = 0; m < humanBreakTicks[b]; m++) {
                yaw += (float) (rng.nextGaussian() * 0.35);
                pitch += (float) (rng.nextGaussian() * 0.25);
                engine.recordSample(id, "LegitMiner", new TickSample(
                    t, t * 50L, 100, 40, 100, 0, 0, 0, yaw, pitch,
                    true, false, false, true, (int) (t % 6), "minecraft:prismarine_shard", false, 0, 0
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.overallScore() < 25.0;
        printResult("LegitGemstoneMiner", a, ok, "expected overall < 25% (0 FP)");
        return ok;
    }

    private static boolean testLegitNorthFacingWrapPlayer() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(314L);
        double[] yaws = new double[180];
        double z = 0;

        for (int t = 1; t <= 180; t++) {
            float yaw = TickSample.wrapDegrees(180.0f + (float) (Math.sin(t * 0.15) * 1.4 + rng.nextGaussian() * 0.4));
            yaws[t - 1] = yaw;
            double vz = -0.22;
            z += vz;
            engine.recordSample(id, "LegitNorthWrap", new TickSample(
                t, t * 50L, 0, 70, z, 0, 0, vz,
                yaw, 2.0f + (float) (rng.nextGaussian() * 0.4),
                true, false, true, true, t % 6,
                "minecraft:golden_hoe", false, 0, 0
            ));
        }

        double circStd = MathUtil.circularStdDevDeg(yaws);
        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 180);
        boolean ok = circStd < 2.5 && a.overallScore() < 25.0;
        printResult("LegitNorthWrap(+/-180)", a, ok, String.format(Locale.ROOT, "expected overall < 25%% & circStd(%.2f) < 2.5", circStd));
        return ok;
    }

    private static boolean testStandaloneAuxiliaryNoSoloAlert() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();

        for (long t = 1; t <= 180; t++) {
            boolean sneaking = (t >= 20 && t < 40) || (t >= 90 && t < 115);
            engine.recordSample(id, "AuxOnlyPlayer", new TickSample(
                t, t * 50L, t * 0.1, 70, 0, 0.1, 0, 0, 45f, 10f,
                true, sneaking, false, false, 0, "minecraft:iron_axe", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 180);
        boolean hasAuxHit = false;
        for (CheckHit h : a.hits()) {
            if (h.auxiliary() && h.checkId().equals("sneak.timer_window")) {
                hasAuxHit = true;
            }
        }
        boolean ok = hasAuxHit && a.overallScore() == 0.0;
        printResult("StandaloneAuxNoSoloAlert", a, ok, "expected aux hit visible & overall == 0.0%");
        return ok;
    }

    private static boolean testMotionRotationWithOutlierHealTurn() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        float gcd = 0.15f;
        double comp = MathUtil.clamp(0.35634039526 / gcd, 0.1, 24.0);
        double baseScale = comp * 0.992 * 24.0;
        float yaw = 0f, pitch = 0f;
        long t = 1;

        float[][] targets = {
            {70f, -20f},
            {155f, -35f},
            {295f, 82f},
            {205f, -10f},
            {100f, 18f}
        };
        for (int idx = 0; idx < targets.length; idx++) {
            double scale = (idx == 2) ? baseScale * 1.85 : baseScale;
            double aof = (idx == 2) ? 0.5 : 1.0;
            for (int step = 0; step < 25; step++) {
                double dY = TickSample.deltaYaw(yaw, targets[idx][0]);
                double remY = Math.abs(dY);
                double remP = Math.abs(targets[idx][1] - pitch);
                double tot = remY + remP;
                if (tot < gcd) break;
                double accY = MathUtil.motionAcc(remY, true, aof, 3.0);
                double accP = MathUtil.motionAcc(remP, false, aof, 3.0);
                float qY = gcd * Math.max(1, (int) Math.round(accY * (remY / tot) * scale));
                float qP = gcd * Math.max(1, (int) Math.round(accP * (remP / tot) * scale));
                if (qY >= remY) yaw += (dY >= 0 ? 1 : -1) * Math.round((float) remY / gcd) * gcd;
                else yaw += (dY >= 0 ? qY : -qY);
                if (qP >= remP) pitch += (targets[idx][1] >= pitch ? 1 : -1) * Math.round((float) remP / gcd) * gcd;
                else pitch += (targets[idx][1] >= pitch ? qP : -qP);
                engine.recordSample(id, "MotionRotOutlier", new TickSample(
                    t, t * 50L, 0, 70, 0, 0, 0, 0, yaw, pitch,
                    true, false, false, false, 0, "minecraft:diamond_sword", false, 0, 0
                ));
                t++;
                if (qY >= remY && qP >= remP) break;
            }
            for (int w = 0; w < 8; w++) {
                engine.recordSample(id, "MotionRotOutlier", new TickSample(
                    t, t * 50L, 0, 70, 0, 0, 0, 0, yaw, pitch,
                    true, false, false, false, 0, "minecraft:diamond_sword", false, 0, 0
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = hasHit(a, "rotation.curve_fit")
            && engine.getTrack(id).eventTrack().turnSummaries().size() >= 5
            && a.motionScore() >= 70.0;
        printResult("MotionRot+OutlierHeal", a, ok, "expected 5 turns (1 outlier K) & MOTION >= 70%");
        return ok;
    }

    private static boolean testMotionFishingFallbackHookDyWithCastFall() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long t = 1;
        int[] delays = {4, 6, 5, 4, 5};

        for (int d : delays) {
            double hookY = 66.0;

            for (int f = 0; f < 5; f++) {
                hookY -= 0.40;
                engine.recordSample(id, "MotionFishFallback", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, hookY, -0.40, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }

            for (int w = 0; w < 25; w++) {
                engine.recordSample(id, "MotionFishFallback", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, hookY, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }

            for (int b = 0; b < d; b++) {
                double dy = (b == 0) ? -0.18 : 0.0;
                engine.recordSample(id, "MotionFishFallback", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, hookY + dy, dy, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }

            for (int r = 0; r < 6; r++) {
                engine.recordSample(id, "MotionFishFallback", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, r == 0, 0, r == 0, "minecraft:fishing_rod",
                    false, 0.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = hitTier(a, "fishing.bite_cadence") == EvidenceTier.AUXILIARY_EXACT
            && a.overallScore() == 0.0 && !a.isFlagged(65.0);
        printResult("MotionFishHookDyFall", a, ok, "expected aux fishing.bite_cadence visible & unflagged");
        return ok;
    }

    private static boolean testMotionAutoKillerUnder17TpsLag() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(101L);
        long lastAttackMs = 0L;
        int nextDelayMs = 50;

        for (long t = 1; t <= 220; t++) {
            long nowMs = t * 59L;
            boolean swingEdge = false;
            if (nowMs - lastAttackMs > nextDelayMs) {
                swingEdge = true;
                lastAttackMs = nowMs;
                nextDelayMs = rng.nextInt(150) + 50;
                if (rng.nextDouble() < 0.02) {
                    nextDelayMs += rng.nextInt(150);
                }
            }
            engine.recordSample(id, "MotionAutoKill17TPS", new TickSample(
                t, nowMs, 0, 70, 0, 0, 0, 0, 20f, 5f,
                true, false, true, swingEdge, swingEdge ? 0 : 2, swingEdge,
                "minecraft:diamond_sword", false, 0, 0, false,
                false, Double.NaN, Double.NaN, Double.NaN
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 220);
        boolean ok = hasHit(a, "combat.swing_cadence") && a.motionScore() >= 65.0;
        printResult("MotionAutoKiller17TPS", a, ok, "expected combat_aim_cadence >= 65% under 17 TPS");
        return ok;
    }

    private static boolean testLegitGardenFarmerFastTurnarounds() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double z = 0;
        int dir = 1;
        int[] rowLengths = {58, 63, 54, 61, 57};
        int[] fastHumanPauses = {0, 1, 1, 2, 0};
        long t = 1;

        for (int r = 0; r < rowLengths.length; r++) {
            for (int k = 0; k < rowLengths[r]; k++) {
                double vz = dir * 0.28;
                z += vz;
                engine.recordSample(id, "LegitFastGarden", new TickSample(
                    t, t * 50L, 0, 70, z, 0, 0, vz,
                    90.0f, 0.0f, true, false, false, true, (int) (t % 6),
                    "minecraft:golden_hoe", false, 0, 0
                ));
                t++;
            }
            for (int p = 0; p < fastHumanPauses[r]; p++) {
                engine.recordSample(id, "LegitFastGarden", new TickSample(
                    t, t * 50L, 0, 70, z, 0, 0, 0,
                    90.0f, 0.0f, true, false, false, true, (int) (t % 6),
                    "minecraft:golden_hoe", false, 0, 0
                ));
                t++;
            }
            dir = -dir;
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.overallScore() < 25.0;
        printResult("LegitGardenFastTurns", a, ok, "expected overall < 25% (0 FP)");
        return ok;
    }

    private static boolean testLegitWeaponSwapAngleNoReturn() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long t = 1;
        for (int i = 0; i < 10; i++) {
            engine.recordSample(id, "LegitSwapAngle", new TickSample(
                t, t * 50L, 0, 70, 0, 0, 0, 0, 30f, 10f,
                true, false, false, false, 0, "minecraft:diamond_pickaxe", false, 0, 0
            ));
            t++;
        }
        float[] pitches = {35f, 56f, 78f, 78f, 76f, 74f, 72f, 70f};
        for (int k = 0; k < pitches.length; k++) {
            boolean swing = (k == 2 || k == 3);
            engine.recordSample(id, "LegitSwapAngle", new TickSample(
                t, t * 50L, 0, 70, 0, 0, 0, 0, 32f, pitches[k],
                true, false, false, swing, swing ? 0 : 2, swing, "minecraft:diamond_sword",
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.overallScore() < 25.0;
        printResult("LegitSwapAngleNoRet", a, ok, "expected overall < 25% (0 FP)");
        return ok;
    }

    private static boolean testLegitPvpThrottled3tSwings() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        int[] throttledGaps = {3, 3, 4, 3, 3, 4, 3, 3, 5, 3, 4, 3, 3, 4, 3, 3, 4, 3, 4, 3};
        long t = 1;
        for (int g : throttledGaps) {
            for (int w = 0; w < g; w++) {
                boolean edge = (w == 0);
                engine.recordSample(id, "LegitThrottledPvP", new TickSample(
                    t, t * 50L, 0, 70, 0, 0.1, 0, 0.1, 10f, 5f,
                    true, false, true, edge, edge ? 0 : 2, edge,
                    "minecraft:diamond_sword", false, 0, 0, false,
                    false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.overallScore() < 25.0;
        printResult("LegitPvpThrottled3t", a, ok, "expected overall < 25% (0 FP)");
        return ok;
    }

    private static boolean testMotionGhostHealSlowDescent8Ticks() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double z = 0;
        long t = 1;
        for (int i = 0; i < 8; i++) {
            engine.recordSample(id, "MotionSlowHeal", new TickSample(
                t, t * 50L, 0, 70, z, 0, 0, 0, 20f, -15f,
                true, false, false, false, 0, "minecraft:diamond_sword", false, 0, 0
            ));
            t++;
        }

        float[] descent = {-5f, 8f, 22f, 36f, 49f, 61f, 72f, 81f, 81f, 65f, 50f};
        for (int k = 0; k < descent.length; k++) {
            String item = (k <= 8) ? "minecraft:iron_sword" : "minecraft:diamond_sword";
            boolean click = (k == 7);
            if (k == 8) z += 3.0;
            engine.recordSample(id, "MotionSlowHeal", new TickSample(
                t, t * 50L, 0, 70, z, 0, 0, 0, 24f, descent[k],
                true, false, false, click, click ? 0 : 2, click, item,
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }
        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = hasHit(a, "heal.angle_snap") && a.motionScore() >= 55.0;
        printResult("MotionGhostHealSlow8t", a, ok, "expected heal.angle_snap on 8t descent");
        return ok;
    }

    private static boolean testSwingPacketTrackerRawEdges() {
        SwingPacketTracker.clear();
        SwingPacketTracker.recordSwing(42);
        SwingPacketTracker.recordSwing(99);
        boolean first42 = SwingPacketTracker.consumeSwung(42);
        boolean second42 = SwingPacketTracker.consumeSwung(42);
        SwingPacketTracker.clear();
        boolean afterClear99 = SwingPacketTracker.consumeSwung(99);
        boolean ok = first42 && !second42 && !afterClear99;
        System.out.printf(
            Locale.ROOT,
            "[%s] %-28s first42=%s second42=%s afterClear99=%s%n",
            ok ? "PASS" : "FAIL", "SwingPacketTracker", first42, second42, afterClear99
        );
        return ok;
    }

    private static boolean hasHit(PlayerAssessment a, String checkId) {
        return hitTier(a, checkId) != null;
    }

    private static EvidenceTier hitTier(PlayerAssessment a, String checkId) {
        for (CheckHit h : a.hits()) {
            if (h.checkId().equals(checkId)) {
                return h.tier();
            }
        }
        return null;
    }

    private static void printResult(String name, PlayerAssessment a, boolean ok, String expectation) {
        System.out.printf(
            Locale.ROOT,
            "[%s] %-28s overall=%5.1f%% motion=%5.1f%% secondary=%5.1f%% family=%-8s (%s) -> %s%n",
            ok ? "PASS" : "FAIL",
            name,
            a.overallScore(),
            a.motionScore(),
            a.secondaryScore(),
            a.primaryFamily().displayName(),
            expectation,
            a.topEvidence()
        );
    }
}
