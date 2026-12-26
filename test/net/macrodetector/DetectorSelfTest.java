package net.macrodetector;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import net.macrodetector.detectors.MathUtil;
import net.macrodetector.engine.DetectionEngine;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.MacroFamily;
import net.macrodetector.model.PlayerAssessment;
import net.macrodetector.model.TickSample;
import net.macrodetector.telemetry.SwingPacketTracker;

public final class DetectorSelfTest {
    private static final double NET_STEP = 360.0 / 256.0; // 1.40625 deg MC protocol byte quantization

    public static void main(String[] args) {
        int passed = 0;
        int failed = 0;

        // === True Positives: 1:1 Kinematic 4.1.17-beta (Full Precision & 1.40625 deg Remote-Quantized) ===
        if (testKinematicRotationCurve(false)) passed++; else failed++;
        if (testKinematicRotationCurve(true)) passed++; else failed++;
        if (testKinematicRotationWithOutlierHealTurn()) passed++; else failed++;
        if (testKinematicLongHorizonMouseWiggle(false)) passed++; else failed++;
        if (testKinematicLongHorizonMouseWiggle(true)) passed++; else failed++;
        if (testKinematicCobble50To1Wiggle()) passed++; else failed++;
        if (testKinematicGhostHealingAndHyperion90(false)) passed++; else failed++;
        if (testKinematicGhostHealingAndHyperion90(true)) passed++; else failed++;
        if (testKinematicGhostHealSlowDescent8Ticks()) passed++; else failed++;
        if (testSwingPacketTrackerRawEdges()) passed++; else failed++;
        if (testKinematicContinuousSneakEtherwarp()) passed++; else failed++;
        if (testKinematicPathEtherwarpUnsneaked()) passed++; else failed++;
        if (testKinematicFishingArmorStand345t()) passed++; else failed++;
        if (testKinematicFishingFallbackHookDyWithCastFall()) passed++; else failed++;
        if (testKinematicAutoKillerAndAimPoint()) passed++; else failed++;
        if (testKinematicAutoKillerUnder17TpsLag()) passed++; else failed++;
        if (testKinematicZealot30tSneak()) passed++; else failed++;
        if (testKinematicDelayTimerUniformAnd2xSpike()) passed++; else failed++;
        if (testKinematicNonCardinalCropAndMousemat()) passed++; else failed++;
        if (testKinematicPostTpJitterAndAntiAfkMovement()) passed++; else failed++;
        if (testKinematicAutoFlyerAndAutoWalker()) passed++; else failed++;
        if (testAuxiliaryCorroborationBoost()) passed++; else failed++;

        // === Heuristic Heuristic True Positives ===
        if (testHeuristicGemstoneMiner()) passed++; else failed++;
        if (testHeuristicAngledFarmer()) passed++; else failed++;

        // === Adversarial Legit-Player Zero-False-Positive Tests ===
        if (testLegitHumanGeneral()) passed++; else failed++;
        if (testLegitHypixelGardenKeybindFarmer()) passed++; else failed++;
        if (testLegitGardenFarmerFastTurnarounds()) passed++; else failed++;
        if (testLegitWeaponSwapLookDownNoReturn()) passed++; else failed++;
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

    /**
     * Exact Kinematic 4.1.17-beta RotationController simulation with real MC mouse GCD,
     * sessionSpeedMultiplier, final snapToGcdTarget tick, and both default & Voidgloom profiles.
     */
    private static boolean testKinematicRotationCurve(boolean remoteQuantized) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        float gcd = 0.15f; // MC 50% sensitivity GCD (~0.15 deg)
        double comp = MathUtil.clamp(0.35634039526 / gcd, 0.1, 24.0);
        double sessionRnd = 0.992; // static final Random.nextDouble(0.97, 1.02)
        double baseScale = comp * 1.0 * sessionRnd * 24.0;

        float yaw = 0.0f;
        float pitch = 0.0f;
        long t = 1;

        // 4 turns of widely differing magnitudes (35..110 deg) to verify cross-turn K_session constancy
        float[][] targets = {
            {72.0f, -22.0f},
            {168.0f, 18.0f},
            {210.0f, -12.0f},
            {102.0f, 24.0f}
        };

        for (int idx = 0; idx < targets.length; idx++) {
            float targetYaw = targets[idx][0];
            float targetPitch = targets[idx][1];
            double aof = (idx == 3) ? 0.2 : 1.0; // include Voidgloom (0.2, 4.0) on turn 4
            double aa = (idx == 3) ? 4.0 : 3.0;

            for (int step = 0; step < 25; step++) {
                double dYaw = TickSample.deltaYaw(yaw, targetYaw);
                double remY = Math.abs(dYaw);
                double remP = Math.abs(targetPitch - pitch);
                double tot = remY + remP;
                if (tot < gcd) {
                    break;
                }
                double accY = MathUtil.kinematicAcc(remY, true, aof, aa);
                double accP = MathUtil.kinematicAcc(remP, false, aof, aa);
                double rawY = accY * (remY / tot) * baseScale;
                double rawP = accP * (remP / tot) * baseScale;
                float qY = gcd * Math.max(1, (int) Math.round(rawY));
                float qP = gcd * Math.max(1, (int) Math.round(rawP));

                // Final tick executes snapToGcdTarget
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

                engine.recordSample(id, "KinematicRot", new TickSample(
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
            // Idle 8 ticks between turns
            for (int w = 0; w < 8; w++) {
                engine.recordSample(id, "KinematicRot", new TickSample(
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
        boolean ok = quantCheck && a.kinematicScore() >= 70.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicRotation(" + (remoteQuantized ? "1.406q" : "full") + ")", a, ok, "expected KINEMATIC >= 70% & quant=" + remoteQuantized);
        return ok;
    }

    /**
     * Long-horizon (1400 ticks = 70s, > 600-tick ring buffer) MouseWiggleController with real 200-275t intervals.
     */
    private static boolean testKinematicLongHorizonMouseWiggle(boolean remoteQuantized) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(13L);
        float baseYaw = 90.0f;
        float basePitch = 0.0f;
        double cumY = 0.0;
        double cumP = 0.0;
        double halfY = 2.0; // yawRange=4.0
        double halfP = 1.5; // pitchRange=3.0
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
            engine.recordSample(id, "KinematicWiggle", new TickSample(
                t, t * 50L, 0, 70, t * 0.2, 0, 0, 0.2,
                y, p, true, false, false, true, (int) (t % 6),
                "minecraft:golden_hoe", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 1450);
        boolean ok = a.kinematicScore() >= 65.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicWiggleLong(" + (remoteQuantized ? "1.406q" : "full") + ")", a, ok, "expected KINEMATIC >= 65% over 1450t");
        return ok;
    }

    /**
     * CobblestoneScript 50:1 (0.1 deg yaw, 5.0 deg pitch) MouseWiggle profile at -90 pitch.
     */
    private static boolean testKinematicCobble50To1Wiggle() {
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
            engine.recordSample(id, "KinematicCobble", new TickSample(
                t, t * 50L, 0, 70, 0, 0, 0, 0,
                (float) (0.0 + cumY), (float) MathUtil.clamp(-85.0 + cumP, -90.0, 90.0),
                true, false, false, true, (int) (t % 6),
                "minecraft:golden_pickaxe", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 1050);
        boolean ok = a.kinematicScore() >= 65.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicCobble50:1Wiggle", a, ok, "expected KINEMATIC >= 65%");
        return ok;
    }

    /**
     * GhostHealingTask [75, 85) with pre-pitch weapon swap, Hyperion TP, NO return to pre-heal angle,
     * PLUS GhostAutokillingHyperionTask 90.0 deg look-down + DelayTimer right-click bursts.
     */
    private static boolean testKinematicGhostHealingAndHyperion90(boolean remoteQuantized) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        long t = 1;

        // Baseline walking
        for (int i = 0; i < 10; i++) {
            engine.recordSample(id, "KinematicGhostHeal", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0,
                maybeQuantize(30f, remoteQuantized), maybeQuantize(10f, remoteQuantized),
                true, false, false, false, 0, "minecraft:diamond_sword", false, 0, 0
            ));
            t++;
        }

        // GhostHealingTask: pre-pitch weapon swap -> fast ramp to 79.4 deg (with +4 deg yaw jitter) -> TP -> slot restore (stays at 45 deg, NO exact return!)
        float[] pitches = {28f, 56f, 79.4f, 79.4f, 79.4f, 60f, 45f, 45f, 45f};
        for (int k = 0; k < pitches.length; k++) {
            String item = (k <= 4) ? "minecraft:iron_sword" : "minecraft:diamond_sword";
            boolean click = (k == 2 || k == 4); // 2-stack heal
            if (k == 3) {
                z += 3.0; // Hyperion short teleport
            }
            engine.recordSample(id, "KinematicGhostHeal", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0,
                maybeQuantize(34f, remoteQuantized), maybeQuantize(pitches[k], remoteQuantized),
                true, false, false, click, click ? 0 : 2, click, item,
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }

        // GhostAutokillingHyperionTask: exact 90.0 deg look-down + 5 FAST DelayTimer (140-210ms) clicks
        long[] clickTicks = {t + 2, t + 6, t + 9, t + 13, t + 17, t + 20};
        long endT = t + 24;
        while (t <= endT) {
            boolean edge = false;
            for (long ct : clickTicks) {
                if (t == ct) edge = true;
            }
            engine.recordSample(id, "KinematicGhostHeal", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0,
                maybeQuantize(35f, remoteQuantized), maybeQuantize(90.0f, remoteQuantized),
                true, false, false, edge, edge ? 0 : 3, edge, "minecraft:iron_sword",
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.kinematicScore() >= 65.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicGhostHeal(" + (remoteQuantized ? "1.406q" : "full") + ")", a, ok, "expected KINEMATIC >= 65%");
        return ok;
    }

    /**
     * Real EtherwarpController: holds Sneak CONTINUOUSLY across TURNING -> TELEPORT chains (14-20+ ticks),
     * verifying the v1 sneakTicks <= 6 bug is fixed.
     */
    private static boolean testKinematicContinuousSneakEtherwarp() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        float yaw = 0f, pitch = 0f;
        long t = 1;

        float[][] targets = {{65f, -12f}, {135f, 8f}, {205f, -10f}};
        for (float[] tgt : targets) {
            // Turn for 12 ticks WHILE ALREADY SNEAKING continuously!
            float sy = yaw;
            float sp = pitch;
            for (int k = 1; k <= 12; k++) {
                double frac = k / 12.0;
                yaw = (float) (sy + TickSample.deltaYaw(sy, tgt[0]) * frac);
                pitch = (float) (sp + (tgt[1] - sp) * frac);
                engine.recordSample(id, "KinematicEW", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0, yaw, pitch,
                    true, true, false, false, 0, "minecraft:diamond_shovel", false, 0, 0
                ));
                t++;
            }
            // Hold sneak 3 more ticks (15+ total continuous sneak ticks!) then teleport 16 blocks along look vector
            for (int w = 0; w < 3; w++) {
                engine.recordSample(id, "KinematicEW", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0, yaw, pitch,
                    true, true, false, false, 0, "minecraft:diamond_shovel", false, 0, 0
                ));
                t++;
            }
            double[] look = MathUtil.lookVector(yaw, pitch);
            x += look[0] * 16.0;
            y += look[1] * 16.0;
            z += look[2] * 16.0;
            // Sneak stays held after teleport into next TURNING state!
            engine.recordSample(id, "KinematicEW", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0, yaw, pitch,
                true, true, false, false, 0, "minecraft:diamond_shovel", false, 0, 0
            ));
            t++;
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.kinematicScore() >= 65.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicContinuousSneakEW", a, ok, "expected KINEMATIC >= 65% (continuous 15t+ sneak)");
        return ok;
    }

    /**
     * Unsneaked PathEtherwarpController (normal 240-360ms cadence).
     */
    private static boolean testKinematicPathEtherwarpUnsneaked() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        long t = 1;
        int[] gaps = {6, 7, 5, 6, 7}; // 250-350ms (DelayTimer 240-360ms)

        for (int g : gaps) {
            for (int w = 0; w < g - 1; w++) {
                engine.recordSample(id, "KinematicPathEW", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0.22, 0f, 0f,
                    true, false, true, false, 0, "minecraft:diamond_shovel", false, 0, 0
                ));
                z += 0.22;
                t++;
            }
            z += 9.0; // collinear unsneaked AOTV teleport along yaw=0 (+Z)
            engine.recordSample(id, "KinematicPathEW", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 9.0, 0f, 0f,
                true, false, true, false, 0, "minecraft:diamond_shovel", false, 0, 0
            ));
            t++;
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.kinematicScore() >= 65.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicPathEtherwarp", a, ok, "expected KINEMATIC >= 65%");
        return ok;
    }

    /**
     * FishingBiteDetector "!!!" ArmorStand -> {3, 4, 5}t flat uniform reel delay across 6 catches.
     */
    private static boolean testKinematicFishingArmorStand345t() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long t = 1;
        int[] delays = {3, 5, 4, 3, 5, 4};

        for (int d : delays) {
            for (int w = 0; w < 30; w++) {
                engine.recordSample(id, "KinematicFisher", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, 63.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            // "!!!" ArmorStand appears for d ticks, then reel!
            for (int b = 0; b < d; b++) {
                engine.recordSample(id, "KinematicFisher", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, 63.0, 0.0, true, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            // Reel + recast 6-8 ticks later
            for (int r = 0; r < 7; r++) {
                engine.recordSample(id, "KinematicFisher", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, r == 0, 0, r == 0, "minecraft:fishing_rod",
                    false, 0.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.kinematicScore() >= 65.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicFishingStand!!!", a, ok, "expected KINEMATIC >= 65%");
        return ok;
    }

    /**
     * AutoKiller discrete {2, 3, 4}t swing edges (0% 1t, ~2% 5-7t) + TrackedEntityAimPoint AR(1) 812.5ms & height clamp.
     */
    private static boolean testKinematicAutoKillerAndAimPoint() {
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
            // AR(1) refresh: I_n = 0.2 * I_{n-1} + U(400, 900)
            if (nowMs - lastRefreshMs > refreshIntervalMs) {
                lastRefreshMs = nowMs;
                refreshIntervalMs = 0.2 * refreshIntervalMs + (400.0 + rng.nextDouble() * 500.0);
                aimH = 0.24 + rng.nextDouble() * 0.54; // clamped inside [0.22, 0.81]
                aimYawErr = -5.0 + rng.nextDouble() * 10.0;
            }
            engine.recordSample(id, "KinematicAutoKiller", new TickSample(
                t, nowMs, 0, 70, 0, 0, 0, 0, 20f, 5f,
                true, false, true, swingEdge, swingEdge ? 0 : 2, swingEdge,
                "minecraft:diamond_sword", false, 0, 0, false,
                true, aimH, aimYawErr, 3.2
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 220);
        boolean ok = a.kinematicScore() >= 70.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicAutoKiller+AimPt", a, ok, "expected KINEMATIC >= 70%");
        return ok;
    }

    /**
     * Zealot1Script exact 30-tick (1500ms) sneak pulses & k*30t inter-sneak start gaps.
     */
    private static boolean testKinematicZealot30tSneak() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        // Sneak windows: [30..59] (30t), [120..149] (30t, gap=90t), [210..269] (60t, gap=90t), [330..359] (30t, gap=120t)
        for (long t = 1; t <= 380; t++) {
            boolean sneaking = (t >= 30 && t < 60)
                || (t >= 120 && t < 150)
                || (t >= 210 && t < 270)
                || (t >= 330 && t < 360);
            engine.recordSample(id, "KinematicZealot", new TickSample(
                t, t * 50L, t * 0.15, 70, 0, 0.15, 0, 0, 90f, 0f,
                true, sneaking, !sneaking, false, 0, "minecraft:diamond_sword", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 380);
        boolean ok = a.kinematicScore() >= 70.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicZealot30tSneak", a, ok, "expected KINEMATIC >= 70%");
        return ok;
    }

    /**
     * DelayTimer(240, 330, true) uniform intervals + exact (long) truncation 2x spike.
     */
    private static boolean testKinematicDelayTimerUniformAnd2xSpike() {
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
                // Inject one exact 2x truncation spike on click 10
                if (clicks == 10) {
                    targetMs *= 2L;
                }
            }
            engine.recordSample(id, "KinematicDelayTimer", new TickSample(
                t, nowMs, 0, 70, 0, 0, 0, 0, 0f, 90.0f,
                true, false, false, edge, edge ? 0 : 2, edge,
                "minecraft:iron_sword", false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 260);
        boolean ok = a.kinematicScore() >= 65.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicDelayTimer+2x", a, ok, "expected KINEMATIC >= 65%");
        return ok;
    }

    /**
     * Non-cardinal Kinematic crop (PumpkinMelonScript2 +35 yaw / 40 pitch) + OrganicKeyReleaseHelper 2t dips
     * + SqueakyMousematController 0.05x 2-stage realignment.
     */
    private static boolean testKinematicNonCardinalCropAndMousemat() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        float yaw = 35.0f;
        float pitch = 40.0f;
        int dir = 1;

        for (long t = 1; t <= 240; t++) {
            // Reversal every 50 ticks with tight 1t zero-vel pause + 2t OrganicKeyReleaseHelper swing dip
            boolean pause = (t % 50 == 49);
            if (t % 50 == 0) {
                dir = -dir;
            }
            boolean organicDip = (t % 50 == 48 || t % 50 == 49);
            double vz = pause ? 0.0 : (dir * 0.26);
            z += vz;

            // SqueakyMousemat 0.05x 2-stage realignment at ticks 160..165 -> 10t pause -> 176..179
            if (t >= 160 && t <= 165) {
                yaw += 0.35f;
            } else if (t >= 176 && t <= 179) {
                yaw -= 0.35f;
            }

            engine.recordSample(id, "KinematicCrop35", new TickSample(
                t, t * 50L, x, y, z, 0, 0, vz,
                yaw, pitch, true, false, false, !organicDip, (int) (t % 6),
                "minecraft:golden_axe", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 240);
        boolean ok = a.kinematicScore() >= 70.0 && a.heuristicScore() < 25.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicCrop35+Mousemat", a, ok, "expected KINEMATIC >= 70% & HEURISTIC < 25%");
        return ok;
    }

    /**
     * PostTeleportRotationGuard box jitter + AntiAfkController left-first alternating strafes
     * + AutoFlyer session-static 175ms double-space takeoff.
     */
    private static boolean testKinematicPostTpJitterAndAntiAfkMovement() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        float yaw = 0f, pitch = 0f;
        long t = 1;

        // 1. Server teleport followed by PostTeleportRotationGuard every 6 ticks: initial +/-7.5, then +/-4.0
        engine.recordSample(id, "KinematicAntiAfk", new TickSample(
            t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
        ));
        x += 12.0; // server teleport
        engine.recordSample(id, "KinematicAntiAfk", new TickSample(
            t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
        ));
        float[][] jitterSteps = {{6.2f, -4.8f}, {-3.1f, 2.4f}, {2.9f, -1.9f}, {-2.6f, 2.1f}};
        for (float[] js : jitterSteps) {
            yaw += js[0];
            pitch += js[1];
            engine.recordSample(id, "KinematicAntiAfk", new TickSample(
                t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
            ));
            for (int w = 0; w < 5; w++) {
                engine.recordSample(id, "KinematicAntiAfk", new TickSample(
                    t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
                ));
            }
        }

        // 2. AntiAfkController left-first alternating strafes (yaw=0 -> LEFT is +X, RIGHT is -X)
        yaw = 0f;
        pitch = 0f;
        for (int k = 0; k < 4; k++) {
            for (int idle = 0; idle < 22; idle++) {
                engine.recordSample(id, "KinematicAntiAfk", new TickSample(
                    t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
                ));
            }
            double vx = (k % 2 == 0) ? 0.22 : -0.22; // LEFT (+X when yaw=0), then RIGHT (-X)
            for (int s = 0; s < 5; s++) {
                x += vx;
                engine.recordSample(id, "KinematicAntiAfk", new TickSample(
                    t++, t * 50L, x, y, z, vx, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
                ));
            }
        }
        for (int idle = 0; idle < 12; idle++) {
            engine.recordSample(id, "KinematicAntiAfk", new TickSample(
                t++, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, false, 0, "air", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean hasPostTp = hasHit(a, "movement.realignment");
        boolean hasAntiAfk = hasHit(a, "movement.anti_afk");
        boolean ok = hasPostTp && hasAntiAfk && a.kinematicScore() >= 70.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicPostTp+AntiAfk", a, ok, "expected postTp & antiAfk & KINEMATIC >= 70%");
        return ok;
    }

    /**
     * AutoFlyer session-static 175ms double-space takeoffs + AutoWalker mid-air full-input reversals.
     */
    private static boolean testKinematicAutoFlyerAndAutoWalker() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        long t = 1;

        // 3 session-static AutoFlyer takeoffs (jump vy=0.42 -> hover vy=0.05 exactly 4 ticks = 200ms later)
        for (int k = 0; k < 3; k++) {
            engine.recordSample(id, "KinematicFlyWalk", new TickSample(
                t++, t * 50L, x, y, z, 0, 0, 0, 0f, 0f, true, false, false, false, 0, "air", false, 0, 0
            ));
            // Jump tick
            y += 0.42;
            engine.recordSample(id, "KinematicFlyWalk", new TickSample(
                t++, t * 50L, x, y, z, 0, 0.42, 0, 0f, 0f, false, false, false, false, 0, "air", false, 0, 0
            ));
            // 3 ticks of normal gravity fall
            double vy = 0.42;
            for (int g = 0; g < 3; g++) {
                vy = (vy - 0.08) * 0.98;
                y += vy;
                engine.recordSample(id, "KinematicFlyWalk", new TickSample(
                    t++, t * 50L, x, y, z, 0, vy, 0, 0f, 0f, false, false, false, false, 0, "air", false, 0, 0
                ));
            }
            // Tick +4 (200ms): flight double-space activates -> vy snaps to 0.05 hover
            y += 0.05;
            engine.recordSample(id, "KinematicFlyWalk", new TickSample(
                t++, t * 50L, x, y, z, 0, 0.05, 0, 0f, 0f, false, false, false, false, 0, "air", false, 0, 0
            ));
            // Land back on ground
            engine.recordSample(id, "KinematicFlyWalk", new TickSample(
                t++, t * 50L, x, 70, z, 0, 0, 0, 0f, 0f, true, false, false, false, 0, "air", false, 0, 0
            ));
            y = 70;
        }

        // 3 AutoWalker mid-air full-input reversals (vx flips +0.25 -> -0.25 while airborne with yaw constant)
        for (int r = 0; r < 3; r++) {
            engine.recordSample(id, "KinematicFlyWalk", new TickSample(
                t++, t * 50L, x, 71.0, z, 0.25, 0.10, 0, 0f, 0f, false, false, true, false, 0, "air", false, 0, 0
            ));
            engine.recordSample(id, "KinematicFlyWalk", new TickSample(
                t++, t * 50L, x, 71.0, z, -0.22, 0.02, 0, 0f, 0f, false, false, true, false, 0, "air", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean hasFlyer = engine.getTrack(id).eventTrack().takeoffEvents().size() >= 3;
        boolean hasAirRev = engine.getTrack(id).eventTrack().airReversals().size() >= 3;
        boolean ok = hasFlyer && hasAirRev && a.kinematicScore() >= 70.0 && a.primaryFamily() == MacroFamily.KINEMATIC;
        printResult("KinematicFlyer+AirRev", a, ok, "expected flyer>=3 & airRev>=3 & KINEMATIC >= 70%");
        return ok;
    }

    /**
     * Verifies auxiliary ForagingSneakTimer (k*20t) boosts a corroborated primary Kinematic detection.
     */
    private static boolean testAuxiliaryCorroborationBoost() {
        DetectionEngine baseEng = new DetectionEngine(new DetectorConfig());
        DetectionEngine auxEng = new DetectionEngine(new DetectorConfig());
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();

        // Feed identical 3-warp PathEtherwarp sequence (primary hit) to both engines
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
        // Append two exact 20t / 40t ForagingSneakTimer holds ONLY to auxEng
        for (int i = 0; i < 120; i++) {
            boolean sneaking = (i >= 10 && i < 30) || (i >= 50 && i < 90);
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
        boolean ok = aBase.kinematicScore() > 0.0 && aAux.kinematicScore() > aBase.kinematicScore();
        printResult("AuxCorroborationBoost", aAux, ok,
            String.format(Locale.ROOT, "expected aux(%.1f%%) > base(%.1f%%)", aAux.kinematicScore(), aBase.kinematicScore()));
        return ok;
    }

    private static boolean testHeuristicGemstoneMiner() {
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
                engine.recordSample(id, "HeuristicMiner", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, true, (int) (t % 6),
                    "minecraft:prismarine_shard", false, 0, 0
                ));
                t++;
            }
            for (int m = 0; m < 14; m++) {
                engine.recordSample(id, "HeuristicMiner", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0, yaw, pitch, true, false, false, true, (int) (t % 6),
                    "minecraft:prismarine_shard", false, 0, 0
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.heuristicScore() >= 70.0 && a.primaryFamily() == MacroFamily.HEURISTIC;
        printResult("HeuristicGemstoneMiner", a, ok, "expected HEURISTIC >= 70%");
        return ok;
    }

    private static boolean testHeuristicAngledFarmer() {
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
            engine.recordSample(id, "HeuristicFarmer", new TickSample(
                t, t * 50L, x, y, z, vx, 0.0, vz,
                45.0f, 12.0f, true, false, false, true, t % 6,
                "minecraft:golden_axe", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 160);
        boolean ok = a.heuristicScore() >= 60.0 && a.primaryFamily() == MacroFamily.HEURISTIC;
        printResult("HeuristicAngledFarmer", a, ok, "expected HEURISTIC >= 60%");
        return ok;
    }

    // =========================================================================
    // ADVERSARIAL LEGIT-PLAYER ZERO-FALSE-POSITIVE SUITE
    // =========================================================================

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

    /**
     * Adversarial Legit Hypixel Garden Keybind Farmer:
     * Locked cardinal yaw (90.0 deg), locked pitch (0.0 deg), mouse lifted off pad,
     * straight axis movement, continuous left-click hold, and human-variable row turnarounds.
     */
    private static boolean testLegitHypixelGardenKeybindFarmer() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        int dir = 1;
        // Human turnaround pauses at row ends: 3t, 12t, 6t, 16t (high human CV)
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

    /**
     * Adversarial Legit High-CPS PvP Jitter-Clicker (11-15 CPS -> heavy 1-tick & 2-tick swing edges,
     * natural Gaussian jitter aim with overshoots).
     */
    private static boolean testLegitHighCpsPvpJitterClicker() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(123L);
        float yaw = 0f, pitch = 8f;
        long nextClickTick = 2;

        for (long t = 1; t <= 220; t++) {
            boolean edge = (t >= nextClickTick);
            if (edge) {
                // 11-15 CPS jitter-click: ~45% 1-tick, ~40% 2-tick, ~15% 3-tick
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

    /**
     * Adversarial Legit Human Fisher: human reaction times 7..17 ticks (350..850ms) & variable recast gaps.
     */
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

    /**
     * Adversarial Legit Gemstone Miner: stationary swinging between panes with human overshoots & variable break times.
     */
    private static boolean testLegitGemstoneMiner() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(88L);
        float yaw = 0f, pitch = 5f;
        long t = 1;
        float[][] blocks = {{24f, -6f}, {52f, 12f}, {15f, -15f}, {-18f, 16f}, {20f, -4f}};
        int[] humanBreakTicks = {11, 24, 15, 31, 18};

        for (int b = 0; b < blocks.length; b++) {
            // Human swipe with overshoot by ~3.5 deg then micro-correction back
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
            // Pull back from overshoot over 2 ticks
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

    /**
     * Adversarial Legit North-Facing (+/-180 deg Wrap) Player:
     * Walks North with yaw oscillating across +178.5 <-> -178.5 deg.
     * Verifies circular yaw stdDev works and ZERO checks false-flag.
     */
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

    /**
     * Standalone auxiliary check (ForagingSneakTimer k*20t holds without any primary Kinematic hit):
     * Must appear in hits() for /md inspect while contributing 0% to overall alert score!
     */
    private static boolean testStandaloneAuxiliaryNoSoloAlert() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        // Two exact 20t / 40t sneak pulses, otherwise idle/normal walking
        for (long t = 1; t <= 180; t++) {
            boolean sneaking = (t >= 20 && t < 40) || (t >= 90 && t < 130);
            engine.recordSample(id, "AuxOnlyPlayer", new TickSample(
                t, t * 50L, t * 0.1, 70, 0, 0.1, 0, 0, 45f, 10f,
                true, sneaking, false, false, 0, "minecraft:iron_axe", false, 0, 0
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 180);
        boolean hasAuxHit = false;
        for (CheckHit h : a.hits()) {
            if (h.auxiliary() && h.checkId().equals("sneak.quantization")) {
                hasAuxHit = true;
            }
        }
        boolean ok = hasAuxHit && a.overallScore() == 0.0;
        printResult("StandaloneAuxNoSoloAlert", a, ok, "expected aux hit visible & overall == 0.0%");
        return ok;
    }

    /**
     * Regression: 4 normal Kinematic RotationController turns (K~8.55) + 1 GhostHealingTask look-down turn (a-h ramps K~14.5).
     * A single outlier-K turn must not wipe out cross-turn K_session detection.
     */
    private static boolean testKinematicRotationWithOutlierHealTurn() {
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
            {295f, 82f},   // Large 5+ tick GhostHealingTask outlier with 1.85x a-h boost (K ~ 15.8)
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
                double accY = MathUtil.kinematicAcc(remY, true, aof, 3.0);
                double accP = MathUtil.kinematicAcc(remP, false, aof, 3.0);
                float qY = gcd * Math.max(1, (int) Math.round(accY * (remY / tot) * scale));
                float qP = gcd * Math.max(1, (int) Math.round(accP * (remP / tot) * scale));
                if (qY >= remY) yaw += (dY >= 0 ? 1 : -1) * Math.round((float) remY / gcd) * gcd;
                else yaw += (dY >= 0 ? qY : -qY);
                if (qP >= remP) pitch += (targets[idx][1] >= pitch ? 1 : -1) * Math.round((float) remP / gcd) * gcd;
                else pitch += (targets[idx][1] >= pitch ? qP : -qP);
                engine.recordSample(id, "KinematicRotOutlier", new TickSample(
                    t, t * 50L, 0, 70, 0, 0, 0, 0, yaw, pitch,
                    true, false, false, false, 0, "minecraft:diamond_sword", false, 0, 0
                ));
                t++;
                if (qY >= remY && qP >= remP) break;
            }
            for (int w = 0; w < 8; w++) {
                engine.recordSample(id, "KinematicRotOutlier", new TickSample(
                    t, t * 50L, 0, 70, 0, 0, 0, 0, yaw, pitch,
                    true, false, false, false, 0, "minecraft:diamond_sword", false, 0, 0
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = hasHit(a, "rotation.kinematics")
            && engine.getTrack(id).eventTrack().turnSummaries().size() >= 5
            && a.kinematicScore() >= 70.0;
        printResult("KinematicRot+OutlierHeal", a, ok, "expected 5 turns (1 outlier K) & KINEMATIC >= 70%");
        return ok;
    }

    /**
     * Regression: FishingBiteDetector hookDy fallback when bobber falls through air on cast (hookDy = -0.35),
     * settles in water, then dips on bite with default Kinematic {4, 5, 6}t window (1t scheduler + 3t delay + nextInt(3)).
     */
    private static boolean testKinematicFishingFallbackHookDyWithCastFall() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long t = 1;
        int[] delays = {4, 6, 5, 4, 5};

        for (int d : delays) {
            double hookY = 66.0;
            // 5 ticks of cast arc falling into water (hookDy = -0.40) -> MUST NOT falsely latch activeBiteTick!
            for (int f = 0; f < 5; f++) {
                hookY -= 0.40;
                engine.recordSample(id, "KinematicFishFallback", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, hookY, -0.40, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            // 25 ticks settled in water (hookDy ~ 0)
            for (int w = 0; w < 25; w++) {
                engine.recordSample(id, "KinematicFishFallback", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, hookY, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            // Real bite dip (hookDy = -0.18), then d ticks later reel
            for (int b = 0; b < d; b++) {
                double dy = (b == 0) ? -0.18 : 0.0;
                engine.recordSample(id, "KinematicFishFallback", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, hookY + dy, dy, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            // Reel + recast 6 ticks later
            for (int r = 0; r < 6; r++) {
                engine.recordSample(id, "KinematicFishFallback", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f,
                    true, false, false, r == 0, 0, r == 0, "minecraft:fishing_rod",
                    false, 0.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = hasHit(a, "fishing.bite_cadence") && a.kinematicScore() >= 65.0;
        printResult("KinematicFishHookDyFall", a, ok, "expected kinematic.fishing_cadence >= 65%");
        return ok;
    }

    /**
     * Regression: AutoKiller running under 17 TPS server lag (59ms/tick) produces ~6-7% 1-tick (59ms) gaps
     * while preserving strict >50ms lower bound and {2,3,4}t bulk.
     */
    private static boolean testKinematicAutoKillerUnder17TpsLag() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        Random rng = new Random(101L);
        long lastAttackMs = 0L;
        int nextDelayMs = 50;

        for (long t = 1; t <= 220; t++) {
            long nowMs = t * 59L; // ~16.95 TPS server lag
            boolean swingEdge = false;
            if (nowMs - lastAttackMs > nextDelayMs) {
                swingEdge = true;
                lastAttackMs = nowMs;
                nextDelayMs = rng.nextInt(150) + 50;
                if (rng.nextDouble() < 0.02) {
                    nextDelayMs += rng.nextInt(150);
                }
            }
            engine.recordSample(id, "KinematicAutoKill17TPS", new TickSample(
                t, nowMs, 0, 70, 0, 0, 0, 0, 20f, 5f,
                true, false, true, swingEdge, swingEdge ? 0 : 2, swingEdge,
                "minecraft:diamond_sword", false, 0, 0, false,
                false, Double.NaN, Double.NaN, Double.NaN
            ));
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), 220);
        boolean ok = hasHit(a, "combat.swing_cadence") && a.kinematicScore() >= 65.0;
        printResult("KinematicAutoKiller17TPS", a, ok, "expected combat_aim_cadence >= 65% under 17 TPS");
        return ok;
    }

    /**
     * Adversarial Legit Regression: Fast-turnaround Hypixel Garden keybind farmer.
     * Lifts mouse (locked yaw=90, pitch=0), holds left-click, switches A <-> D fast at row ends ({0, 1, 1, 2}t pauses).
     * Must NOT false-flag Kinematic OR Heuristic!
     */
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

    /**
     * Adversarial Legit Regression: Player swaps pickaxe -> sword, looks down to 78 deg,
     * swings at a mob below, and KEEPS holding sword (no slot restore, no pitch return).
     * Must NOT false-flag LookDownHealSnapCheck!
     */
    private static boolean testLegitWeaponSwapLookDownNoReturn() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long t = 1;
        for (int i = 0; i < 10; i++) {
            engine.recordSample(id, "LegitSwapLookDown", new TickSample(
                t, t * 50L, 0, 70, 0, 0, 0, 0, 30f, 10f,
                true, false, false, false, 0, "minecraft:diamond_pickaxe", false, 0, 0
            ));
            t++;
        }
        float[] pitches = {35f, 56f, 78f, 78f, 76f, 74f, 72f, 70f};
        for (int k = 0; k < pitches.length; k++) {
            boolean swing = (k == 2 || k == 3);
            engine.recordSample(id, "LegitSwapLookDown", new TickSample(
                t, t * 50L, 0, 70, 0, 0, 0, 0, 32f, pitches[k],
                true, false, false, swing, swing ? 0 : 2, swing, "minecraft:diamond_sword",
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }

        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = a.overallScore() < 25.0;
        printResult("LegitSwapLookDownNoRet", a, ok, "expected overall < 25% (0 FP)");
        return ok;
    }

    /**
     * Adversarial Legit Regression: 7-8 CPS PvP player on a server whose LivingEntity.swing()
     * throttles <3t swings -> observed gaps are 0% 1t, 0% 2t, 65% 3t, 30% 4t, 5% 5t.
     * Must NOT false-flag CombatSwingCadenceCheck!
     */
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

    /**
     * Regression: GhostHealingTask slow 8-tick look-down from -15 deg to 81 deg with pre-pitch swap
     * and slot restore back to original combat weapon (no pitch return).
     */
    private static boolean testKinematicGhostHealSlowDescent8Ticks() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double z = 0;
        long t = 1;
        for (int i = 0; i < 8; i++) {
            engine.recordSample(id, "KinematicSlowHeal", new TickSample(
                t, t * 50L, 0, 70, z, 0, 0, 0, 20f, -15f,
                true, false, false, false, 0, "minecraft:diamond_sword", false, 0, 0
            ));
            t++;
        }
        // Pre-pitch swap to iron_sword, 8-tick monotonic descent from -15 to 81 deg, Hyperion TP, restore diamond_sword
        float[] descent = {-5f, 8f, 22f, 36f, 49f, 61f, 72f, 81f, 81f, 65f, 50f};
        for (int k = 0; k < descent.length; k++) {
            String item = (k <= 8) ? "minecraft:iron_sword" : "minecraft:diamond_sword";
            boolean click = (k == 7);
            if (k == 8) z += 3.0;
            engine.recordSample(id, "KinematicSlowHeal", new TickSample(
                t, t * 50L, 0, 70, z, 0, 0, 0, 24f, descent[k],
                true, false, false, click, click ? 0 : 2, click, item,
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }
        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), t);
        boolean ok = hasHit(a, "heal.lookdown_snap") && a.kinematicScore() >= 55.0;
        printResult("KinematicGhostHealSlow8t", a, ok, "expected kinematic.autoheal_snap on 8t descent");
        return ok;
    }

    /**
     * Verifies SwingPacketTracker per-tick record/consume/clear semantics used by ClientPacketListenerMixin
     * and LocalPlayerMixin.
     */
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
        for (CheckHit h : a.hits()) {
            if (h.checkId().equals(checkId)) {
                return true;
            }
        }
        return false;
    }

    private static void printResult(String name, PlayerAssessment a, boolean ok, String expectation) {
        System.out.printf(
            Locale.ROOT,
            "[%s] %-28s overall=%5.1f%% kinematic=%5.1f%% heuristic=%5.1f%% family=%-8s (%s) -> %s%n",
            ok ? "PASS" : "FAIL",
            name,
            a.overallScore(),
            a.kinematicScore(),
            a.heuristicScore(),
            a.primaryFamily().displayName(),
            expectation,
            a.topEvidence()
        );
    }
}
