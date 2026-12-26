package net.macrodetector;

import java.nio.file.Files;
import java.nio.file.Path;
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
import net.macrodetector.telemetry.PacketTelemetryTracker;

public final class MonteCarloVerificationTest {
    private static final int SEEDS = 100;
    private static final double QUANT_STEP = 360.0 / 256.0;

    public static void main(String[] args) throws Exception {
        int failures = 0;

        System.out.println("=== UNIT INFRASTRUCTURE CHECKS ===");
        if (!testConfigRoundTrip()) failures++;
        if (!testAlertFormat()) failures++;
        if (!testTemporalDecay()) failures++;
        if (!testPacketTelemetryTracker()) failures++;
        if (!testFlagRuleComposite()) failures++;
        if (!testVelocityBellFixture()) failures++;
        if (!testEndpointLatticeFixture()) failures++;
        if (!testVelocityBellRejections()) failures++;

        System.out.println("\n=== MONTE-CARLO TRUE POSITIVE SUITE (100 seeds/archetype) ===");
        failures += runTpSuite("MC_Motion_Rot_Full", 95.0, MacroFamily.PROFILE_A, MonteCarloVerificationTest::simMotionRotFull);
        failures += runTpSuite("MC_Motion_Rot_1.406q_10%Drop", 85.0, MacroFamily.PROFILE_A, MonteCarloVerificationTest::simMotionRotQuantDrop);
        failures += runTpSuite("MC_Motion_Wiggle_1.406q", 90.0, MacroFamily.PROFILE_A, MonteCarloVerificationTest::simMotionWiggle);
        failures += runTpSuite("MC_Motion_GhostHeal_1.406q", 90.0, MacroFamily.PROFILE_A, MonteCarloVerificationTest::simMotionGhostHeal);
        failures += runTpSuite("MC_Motion_Etherwarp_Chain", 90.0, MacroFamily.PROFILE_A, MonteCarloVerificationTest::simMotionEtherwarp);
        failures += runAuxSuite("MC_Aux_Fishing_Cadence", 90.0, "fishing.bite_cadence", EvidenceTier.AUXILIARY_EXACT, MonteCarloVerificationTest::simMotionFishing);
        failures += runTpSuite("MC_Motion_AutoKiller_17-20TPS", 90.0, MacroFamily.PROFILE_A, MonteCarloVerificationTest::simMotionAutoKiller);
        failures += runAuxSuite("MC_Aux_Sneak_Window", 90.0, "sneak.timer_window", EvidenceTier.AUXILIARY_EXACT, MonteCarloVerificationTest::simMotionZealot);
        failures += runTpSuite("MC_Motion_DelayTimer_Jitter", 90.0, MacroFamily.PROFILE_A, MonteCarloVerificationTest::simMotionDelayTimer);
        failures += runAuxSuite("MC_Diag_Farming_Lane", 90.0, "farming.lane_lock", EvidenceTier.DIAGNOSTIC, MonteCarloVerificationTest::simMotionFarming);

        System.out.println("\n=== MONTE-CARLO ADVERSARIAL LEGIT SUITE (100 seeds/archetype, target 0.0% FP) ===");
        failures += runFpSuite("MC_Legit_General_Explore", 1.0, MonteCarloVerificationTest::simLegitGeneral);
        failures += runFpSuite("MC_Legit_Garden_Keybind", 1.0, MonteCarloVerificationTest::simLegitGarden);
        failures += runFpSuite("MC_Legit_PvP_Clicker_6-14CPS", 1.0, MonteCarloVerificationTest::simLegitPvp);
        failures += runFpSuite("MC_Legit_Fisher_Human", 1.0, MonteCarloVerificationTest::simLegitFisher);
        failures += runFpSuite("MC_Legit_Gemstone_RubyMiner", 1.0, MonteCarloVerificationTest::simLegitMiner);
        failures += runFpSuite("MC_Legit_Manual_Etherwarp", 1.0, MonteCarloVerificationTest::simLegitEtherwarp);
        failures += runFpSuite("MC_Legit_Forager_Zealot", 1.0, MonteCarloVerificationTest::simLegitForagerZealot);

        System.out.printf(Locale.ROOT, "%n=== MONTE-CARLO TOTAL: %s (%d suite failures across 2,000 sessions) ===%n",
            failures == 0 ? "ALL PASSED" : "FAILED", failures);
        if (failures > 0) {
            System.exit(1);
        }
    }

    @FunctionalInterface
    private interface SessionSim {
        PlayerAssessment run(Random rng);
    }

    private static int runTpSuite(String name, double minTprPct, MacroFamily expectedFamily, SessionSim sim) {
        int flagged = 0;
        int rightFamily = 0;
        double scoreSum = 0.0;
        double minScore = 100.0;
        String sampleFail = "";

        for (int s = 0; s < SEEDS; s++) {
            PlayerAssessment a = sim.run(new Random(1000L + s * 31L));
            scoreSum += a.overallScore();
            minScore = Math.min(minScore, a.overallScore());
            if (a.overallScore() >= 65.0) {
                flagged++;
                if (a.primaryFamily() == expectedFamily || a.primaryFamily() == MacroFamily.SHARED) {
                    rightFamily++;
                }
            } else if (sampleFail.isEmpty()) {
                sampleFail = String.format(Locale.ROOT, "seed=%d score=%.1f%% fam=%s top=%s",
                    s, a.overallScore(), a.primaryFamily(), a.topEvidence());
            }
        }
        double tpr = (100.0 * flagged) / SEEDS;
        double famPct = flagged > 0 ? (100.0 * rightFamily) / flagged : 0.0;
        boolean pass = tpr >= minTprPct && famPct >= 90.0;
        System.out.printf(
            Locale.ROOT,
            "[%s] %-32s TPR=%5.1f%% (min %.0f%%) | FamAcc=%5.1f%% | avg=%5.1f%% min=%5.1f%% %s%n",
            pass ? "PASS" : "FAIL", name, tpr, minTprPct, famPct, scoreSum / SEEDS, minScore,
            pass ? "" : ("| ex: " + sampleFail)
        );
        return pass ? 0 : 1;
    }

    private static int runFpSuite(String name, double maxFprPct, SessionSim sim) {
        int flagged = 0;
        int watched = 0;
        double maxScore = 0.0;
        String worstCase = "";

        for (int s = 0; s < SEEDS; s++) {
            PlayerAssessment a = sim.run(new Random(9000L + s * 37L));
            if (a.overallScore() > maxScore) {
                maxScore = a.overallScore();
                worstCase = String.format(Locale.ROOT, "seed=%d score=%.1f%% %s", s, a.overallScore(), a.topEvidence());
            }
            if (a.overallScore() >= 65.0) {
                flagged++;
            } else if (a.overallScore() >= 40.0) {
                watched++;
            }
        }
        double fpr = (100.0 * flagged) / SEEDS;
        boolean pass = fpr <= maxFprPct;
        System.out.printf(
            Locale.ROOT,
            "[%s] %-32s FPR=%5.1f%% (max %.0f%%) | watch=%2d | max=%5.1f%% %s%n",
            pass ? "PASS" : "FAIL", name, fpr, maxFprPct, watched, maxScore,
            maxScore > 0.0 ? ("| worst: " + worstCase) : ""
        );
        return pass ? 0 : 1;
    }

    private static int runAuxSuite(String name, double minRatePct, String checkId, EvidenceTier expectedTier, SessionSim sim) {
        int hits = 0;
        int unflagged = 0;
        double maxScore = 0.0;
        for (int s = 0; s < SEEDS; s++) {
            PlayerAssessment a = sim.run(new Random(1000L + s * 31L));
            maxScore = Math.max(maxScore, a.overallScore());
            for (CheckHit h : a.hits()) {
                if (h.checkId().equals(checkId) && h.tier() == expectedTier) {
                    hits++;
                    break;
                }
            }
            if (!a.isFlagged(65.0)) {
                unflagged++;
            }
        }
        double rate = (100.0 * hits) / SEEDS;
        boolean pass = rate >= minRatePct && unflagged == SEEDS;
        System.out.printf(
            Locale.ROOT,
            "[%s] %-32s HIT=%5.1f%% (min %.0f%%) | tier=%s | unflagged=%d/%d | max=%5.1f%%%n",
            pass ? "PASS" : "FAIL", name, rate, minRatePct, expectedTier, unflagged, SEEDS, maxScore
        );
        return pass ? 0 : 1;
    }

    private static boolean testConfigRoundTrip() throws Exception {
        Path tmp = Files.createTempFile("md-cfg-", ".json");
        try {
            DetectorConfig c1 = new DetectorConfig();
            c1.alertThreshold = 72.5;
            c1.trackSelf = true;
            c1.espEnabled = false;
            c1.tracerEnabled = true;
            c1.watchedPlayer = "TestPlayer_01";
            c1.debugMode = true;
            c1.profileBCurveCorrelationMin = 0.86;
            c1.save(tmp);

            DetectorConfig c2 = new DetectorConfig();
            boolean loaded = c2.load(tmp);
            boolean ok = loaded
                && Math.abs(c2.alertThreshold - 72.5) < 0.01
                && c2.trackSelf
                && !c2.espEnabled
                && c2.tracerEnabled
                && "TestPlayer_01".equals(c2.watchedPlayer)
                && c2.debugMode
                && Math.abs(c2.profileBCurveCorrelationMin - 0.86) < 0.001;
            System.out.printf(Locale.ROOT, "[%s] ConfigJsonRoundTrip          threshold=%.1f esp=%s tracer=%s watch=%s%n",
                ok ? "PASS" : "FAIL", c2.alertThreshold, c2.espEnabled, c2.tracerEnabled, c2.watchedPlayer);
            return ok;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static boolean testAlertFormat() {
        var hit = new net.macrodetector.model.CheckHit(
            "etherwarp.cadence", MacroFamily.PROFILE_A,
            net.macrodetector.model.MacroCategory.ETHERWARP, 92.0, 0.95, "mode=chain-sneak", false
        );
        PlayerAssessment a = new PlayerAssessment(
            UUID.randomUUID(), "Zame8_", 92.0, 0.0, 92.0,
            MacroFamily.PROFILE_A, net.macrodetector.model.MacroCategory.ETHERWARP,
            java.util.List.of(hit), 200, 200L, true, "x", 1, 0
        );
        String plain = a.formatPlainAlert();
        String expected = "[+] Player Zame8_ might be macroing (Etherwarp)";
        boolean ok = expected.equals(plain)
            && a.formatChatAlert().replaceAll("§.", "").equals(expected)
            && !plain.toLowerCase(Locale.ROOT).contains("motion")
            && !plain.toLowerCase(Locale.ROOT).contains("secondary");
        System.out.printf(Locale.ROOT, "[%s] ChatAlertFormat              %s%n", ok ? "PASS" : "FAIL", plain);
        return ok;
    }

    private static boolean testTemporalDecay() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long endTick = recordRotationFixture(engine, id, "DecayTest", new Random(4242L), false, 0.0);
        PlayerAssessment fresh = engine.evaluateTrack(engine.getTrack(id), endTick);
        PlayerAssessment mid = engine.evaluateTrack(engine.getTrack(id), endTick + 8400L);
        PlayerAssessment old = engine.evaluateTrack(engine.getTrack(id), endTick + 12500L);
        boolean ok = fresh.overallScore() >= 85.0
            && mid.overallScore() < fresh.overallScore() * 0.70
            && old.overallScore() <= fresh.overallScore() * 0.30;
        System.out.printf(Locale.ROOT, "[%s] TemporalScoreDecay           fresh=%.1f%% mid(7m)=%.1f%% old(10m+)=%.1f%%%n",
            ok ? "PASS" : "FAIL", fresh.overallScore(), mid.overallScore(), old.overallScore());
        return ok;
    }

    private static boolean testPacketTelemetryTracker() {
        PacketTelemetryTracker.clear();
        PacketTelemetryTracker.recordSwing(7);
        PacketTelemetryTracker.recordHeadYaw(7, 91.40625f);
        PacketTelemetryTracker.recordMoveRotation(7, 14.0625f);
        PacketTelemetryTracker.recordTeleport(8, 180.0f, -15.0f);

        var f7 = PacketTelemetryTracker.consumeFrame(7);
        var f7Again = PacketTelemetryTracker.consumeFrame(7);
        var f8 = PacketTelemetryTracker.consumeFrame(8);
        boolean ok = f7.swung() && f7.hasHeadYaw() && f7.hasPitch()
            && Math.abs(f7.headYaw() - 91.40625f) < 0.001f
            && f7.rotPacketCount() == 2
            && !f7Again.swung() && !f7Again.hasHeadYaw()
            && f8.serverTeleported() && Math.abs(f8.pitch() + 15.0f) < 0.001f;
        System.out.printf(Locale.ROOT, "[%s] PacketTelemetryTracker       f7rot=%d f8tp=%s%n",
            ok ? "PASS" : "FAIL", f7.rotPacketCount(), f8.serverTeleported());
        PacketTelemetryTracker.clear();
        return ok;
    }

    private static float quantize(float deg) {
        return (float) (Math.round(deg / QUANT_STEP) * QUANT_STEP);
    }

    private static TickSample sample(
        long t, double x, double y, double z, double vx, double vy, double vz,
        float yaw, float pitch, boolean onGround, boolean sneaking, boolean sprinting,
        boolean swinging, boolean swingStart
    ) {
        return new TickSample(
            t, t * 50L, x, y, z, vx, vy, vz, yaw, pitch, onGround, sneaking, sprinting,
            swinging, swinging ? 1 : 0, swingStart, "minecraft:diamond_pickaxe",
            false, 0.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
        );
    }

    private static PlayerAssessment simMotionRotFull(Random rng) {
        return simMotionRot(rng, false, 0.0);
    }

    private static PlayerAssessment simMotionRotQuantDrop(Random rng) {
        return simMotionRot(rng, true, 0.10);
    }

    private static PlayerAssessment simMotionRot(Random rng, boolean quantized, double dropProb) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long endTick = recordRotationFixture(engine, id, "T_Rot", rng, quantized, dropProb);
        return engine.evaluateTrack(engine.getTrack(id), endTick);
    }

    private static long recordRotationFixture(DetectionEngine engine, UUID id, String name, Random rng, boolean quantized, double dropProb) {
        double sens = 0.35 + rng.nextDouble() * 0.45;
        double f = sens * 0.6 + 0.2;
        double gcd = f * f * f * 8.0 * 0.15;
        double comp = MathUtil.clamp(0.35634039526 / gcd, 0.1, 24.0);
        double user = 0.8 + rng.nextDouble() * 0.5;
        double rnd = 0.85 + rng.nextDouble() * 0.30;
        double[][] profiles = {{1.0, 3.0}, {0.5, 3.0}, {1.15, 3.0}, {0.2, 4.0}};
        double[] prof = profiles[rng.nextInt(profiles.length)];

        float yaw = -120f + rng.nextFloat() * 240f;
        float pitch = -20f + rng.nextFloat() * 40f;
        float lastSentYaw = quantized ? quantize(yaw) : yaw;
        float lastSentPitch = quantized ? quantize(pitch) : pitch;
        long t = 1;

        for (int turnIdx = 0; turnIdx < 5; turnIdx++) {

            for (int w = 0; w < 8; w++) {
                engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, lastSentYaw, lastSentPitch, true, false, false, false, false));
            }
            float targetYaw = TickSample.wrapDegrees(yaw + (rng.nextBoolean() ? 1 : -1) * (45f + rng.nextFloat() * 90f));
            float targetPitch = (float) MathUtil.clamp(pitch + (rng.nextBoolean() ? 1 : -1) * (15f + rng.nextFloat() * 35f), -75.0, 75.0);

            boolean droppedLast = false;
            for (int step = 0; step < 30; step++) {
                double dYaw = TickSample.deltaYaw(yaw, targetYaw);
                double remY = Math.abs(dYaw);
                double dPitch = targetPitch - pitch;
                double remP = Math.abs(dPitch);
                double tot = remY + remP;
                if (tot < gcd) break;

                double accY = MathUtil.motionAcc(remY, true, prof[0], prof[1]);
                double accP = MathUtil.motionAcc(remP, false, prof[0], prof[1]);
                double rawY = accY * (remY / tot) * comp * user * rnd * 24.0;
                double rawP = accP * (remP / tot) * comp * user * rnd * 24.0;
                double stepY = gcd * Math.max(1L, Math.round(rawY));
                double stepP = gcd * Math.max(1L, Math.round(rawP));

                if (stepY < remY) {
                    yaw = TickSample.wrapDegrees((float) (yaw + (dYaw >= 0 ? stepY : -stepY)));
                } else {
                    yaw = targetYaw;
                }
                if (stepP < remP) {
                    pitch = (float) (pitch + (dPitch >= 0 ? stepP : -stepP));
                } else {
                    pitch = targetPitch;
                }

                boolean dropNow = quantized && dropProb > 0.0 && !droppedLast && step > 0 && rng.nextDouble() < dropProb;
                if (!dropNow) {
                    lastSentYaw = quantized ? quantize(yaw) : yaw;
                    lastSentPitch = quantized ? quantize(pitch) : pitch;
                    droppedLast = false;
                } else {
                    droppedLast = true;
                }
                engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, lastSentYaw, lastSentPitch, true, false, false, false, false));
                if (remY <= stepY && remP <= stepP) break;
            }

            lastSentYaw = quantized ? quantize(yaw) : yaw;
            lastSentPitch = quantized ? quantize(pitch) : pitch;
            engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, lastSentYaw, lastSentPitch, true, false, false, false, false));
        }
        for (int w = 0; w < 6; w++) {
            engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, lastSentYaw, lastSentPitch, true, false, false, false, false));
        }
        return t;
    }

    private static PlayerAssessment simMotionWiggle(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        float baseYaw = 90.0f;
        float basePitch = 0.0f;
        double accY = 0.0, accP = 0.0;
        double halfY = 1.4, halfP = 1.4;
        long t = 1;
        long nextWiggle = 200 + rng.nextInt(76);
        float yaw = quantize(baseYaw);
        float pitch = quantize(basePitch);

        for (int i = 0; i < 1550; i++) {
            if (t == nextWiggle) {
                double sy = 0.9 + rng.nextDouble() * 1.4;
                double sp = 0.9 + rng.nextDouble() * 1.4;
                if (accY > halfY) sy = -Math.abs(sy);
                else if (accY < -halfY) sy = Math.abs(sy);
                else if (rng.nextBoolean()) sy = -sy;

                if (accP > halfP) sp = -Math.abs(sp);
                else if (accP < -halfP) sp = Math.abs(sp);
                else if (rng.nextBoolean()) sp = -sp;

                accY += sy;
                accP += sp;
                yaw = quantize((float) (baseYaw + accY));
                pitch = quantize((float) (basePitch + accP));
                nextWiggle = t + 200 + rng.nextInt(76);
            }
            engine.recordSample(id, "T_Wig", sample(t++, 0, 70, i * 0.25, 0, 0, 0.25, yaw, pitch, true, false, false, true, i % 6 == 0));
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simMotionGhostHeal(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long t = 1;
        float baseYaw = -90f + rng.nextFloat() * 180f;
        float basePitch = -10f + rng.nextFloat() * 20f;
        double x = 0, y = 70, z = 0;

        for (int i = 0; i < 15; i++) {
            engine.recordSample(id, "T_Heal", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0, quantize(baseYaw), quantize(basePitch),
                true, false, false, true, i % 4, i % 4 == 0, "minecraft:diamond_sword",
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }

        float targetPitch = 75.5f + rng.nextFloat() * 8.5f;
        int steps = 4 + rng.nextInt(4);
        for (int s = 1; s <= steps; s++) {
            float p = basePitch + (targetPitch - basePitch) * ((float) s / steps);
            engine.recordSample(id, "T_Heal", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0, quantize(baseYaw), quantize(p),
                true, false, false, false, 0, false, "minecraft:iron_sword",
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }

        engine.recordSample(id, "T_Heal", new TickSample(
            t, t * 50L, x, y, z, 0, 0, 0, quantize(baseYaw), quantize(targetPitch),
            true, false, false, true, 1, true, "minecraft:iron_sword",
            false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
        ));
        t++;

        for (int b = 0; b < 5; b++) {
            int delay = 5 + rng.nextInt(3);
            for (int w = 0; w < delay; w++) {
                boolean sw = (w == 0);
                engine.recordSample(id, "T_Heal", new TickSample(
                    t, t * 50L, x, y, z, 0, 0, 0, quantize(baseYaw), 90.0f,
                    true, false, false, sw, sw ? 1 : 0, sw, "minecraft:iron_sword",
                    false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
        }

        for (int r = 1; r <= 4; r++) {
            float p = 90.0f - (90.0f - basePitch) * (r / 4.0f);
            engine.recordSample(id, "T_Heal", new TickSample(
                t, t * 50L, x, y, z, 0, 0, 0, quantize(baseYaw), quantize(p),
                true, false, false, false, 0, false, "minecraft:diamond_sword",
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simMotionEtherwarp(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        float yaw = 0f, pitch = -5f;
        long t = 1;

        for (int w = 0; w < 4; w++) {
            float targetYaw = TickSample.wrapDegrees(yaw + 50f + rng.nextFloat() * 50f);
            int turnLen = 8 + rng.nextInt(7);
            for (int s = 1; s <= turnLen; s++) {
                float curY = quantize(TickSample.wrapDegrees(yaw + TickSample.deltaYaw(yaw, targetYaw) * (s / (float) turnLen)));
                engine.recordSample(id, "T_EW", sample(t++, x, y, z, 0, 0, 0, curY, quantize(pitch), true, true, false, false, false));
            }
            yaw = quantize(targetYaw);
            double dist = 10.0 + rng.nextDouble() * 18.0;
            double[] look = MathUtil.lookVector(yaw, pitch);
            x += look[0] * dist;
            y += look[1] * dist;
            z += look[2] * dist;
            engine.recordSample(id, "T_EW", sample(t++, x, y, z, 0, 0, 0, yaw, quantize(pitch), true, true, false, false, false));
        }

        for (int i = 0; i < 4; i++) {
            engine.recordSample(id, "T_EW", sample(t++, x, y, z, 0, 0, 0, yaw, quantize(pitch), true, false, false, false, false));
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simMotionFishing(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        boolean useStand = rng.nextBoolean();
        int base = 3 + rng.nextInt(2);
        long t = 1;
        for (int c = 0; c < 6; c++) {

            double hy = 65.0;
            for (int f = 0; f < 5; f++) {
                hy -= 0.35;
                engine.recordSample(id, "T_Fish", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f, true, false, false, false, 0, false,
                    "minecraft:fishing_rod", true, hy, -0.35, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            int wait = 18 + rng.nextInt(15);
            for (int i = 0; i < wait; i++) {
                engine.recordSample(id, "T_Fish", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f, true, false, false, false, 0, false,
                    "minecraft:fishing_rod", true, 63.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            int react = base + rng.nextInt(3);
            for (int r = 0; r < react; r++) {
                boolean standNow = useStand && r >= 0;
                double dy = (!useStand && r == 0) ? -0.18 : 0.0;
                engine.recordSample(id, "T_Fish", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f, true, false, false, false, 0, false,
                    "minecraft:fishing_rod", true, 63.0 + dy, dy, standNow, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            int recastGap = 6 + rng.nextInt(2);
            for (int g = 0; g < recastGap; g++) {
                engine.recordSample(id, "T_Fish", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 45f, 20f, true, false, false, g == 0, g == 0 ? 1 : 0, g == 0,
                    "minecraft:fishing_rod", false, 0.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simMotionAutoKiller(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long msPerTick = 50L + rng.nextInt(10);
        long t = 1;
        long ms = 0L;
        long nextSwingMs = 150L;
        double aimFrac = 0.50;
        double refreshMs = 400.0 + rng.nextDouble() * 500.0;
        long lastRefreshMs = 0L;

        for (int i = 0; i < 240; i++) {
            ms += msPerTick;
            if (ms - lastRefreshMs >= refreshMs) {
                aimFrac = 0.25 + rng.nextDouble() * 0.50;
                refreshMs = 0.2 * refreshMs + (400.0 + rng.nextDouble() * 500.0);
                lastRefreshMs = ms;
            }
            boolean sw = false;
            if (ms >= nextSwingMs) {
                sw = true;
                long delay = rng.nextDouble() < 0.02
                    ? (250L + rng.nextInt(100))
                    : (70L + rng.nextInt(130));
                nextSwingMs = ms + delay;
            }
            engine.recordSample(id, "T_AK", new TickSample(
                t, ms, 0, 70, 0, 0, 0, 0, 30f, 5f, true, false, false, sw, sw ? 1 : 0, sw,
                "minecraft:diamond_sword", false, 0, 0, false, true, aimFrac, 1.5, 3.2
            ));
            t++;
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simMotionZealot(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long t = 1;
        int offset = rng.nextInt(10);
        for (int i = 0; i < 6; i++) {
            int dur = 20 + ((offset + i) % 10);
            for (int k = 0; k < dur; k++) {
                engine.recordSample(id, "T_Zeal", sample(t++, 0, 70, 0, 0, 0, 0, 20f, 0f, true, true, false, false, false));
            }
            int gap = 20 + rng.nextInt(15);
            for (int k = 0; k < gap; k++) {
                engine.recordSample(id, "T_Zeal", sample(t++, 0, 70, 0, 0, 0, 0, 20f, 0f, true, false, false, false, false));
            }
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simMotionDelayTimer(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long t = 1;
        long ms = 0L;
        long nextMs = 300L;
        double spikeProb = 0.015;
        for (int i = 0; i < 420; i++) {
            ms += 50L;
            boolean sw = false;
            if (ms >= nextMs) {
                sw = true;
                long d = 240L + rng.nextInt(90);
                if (rng.nextDouble() < spikeProb) {
                    d *= 2L;
                }
                nextMs = ms + d;
            }
            engine.recordSample(id, "T_DT", new TickSample(
                t, ms, 0, 70, 0, 0, 0, 0, 0f, 90.0f, true, false, false, sw, sw ? 1 : 0, sw,
                "minecraft:iron_sword", false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simMotionFarming(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        float[][] crops = {{90f, 0f}, {180f, 8f}, {0f, -45f}, {125f, 40f}, {45f, 0f}};
        float[] crop = crops[rng.nextInt(crops.length)];
        float yaw = crop[0];
        float pitch = crop[1];
        double x = 0, y = 70, z = 0;
        int dir = 1;
        long t = 1;
        int rowLen = 50 + rng.nextInt(15);

        for (int i = 1; i <= 260; i++) {
            boolean revNow = (i % rowLen == 0);
            if (revNow) dir = -dir;
            boolean pause = (i % rowLen == rowLen - 1);
            boolean organicDip = (i % rowLen == 0 || i % rowLen == 1);
            boolean sneaking = (pitch < -40f) && (i % rowLen == rowLen - 1 || i % rowLen == 0);
            double vz = pause ? 0.0 : dir * 0.28;
            z += vz;
            boolean sw = !organicDip;
            engine.recordSample(id, "T_Farm", new TickSample(
                t, t * 50L, x, y, z, 0, 0, vz,
                quantize(yaw), quantize(pitch), true, sneaking, false,
                sw, sw ? (i % 6) : 0, sw && (i % 6 == 0), "minecraft:golden_hoe",
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simSecondaryCurve(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        float yaw = 0f, pitch = 10f;
        long t = 1;
        int baseDur = 6 + rng.nextInt(3);

        for (int turn = 0; turn < 5; turn++) {
            for (int w = 0; w < 10; w++) {
                engine.recordSample(id, "N_Bez", sample(t++, 0, 70, 0, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, false, false));
            }
            float startY = yaw, startP = pitch;
            double dY = (rng.nextBoolean() ? 1 : -1) * (30.0 + rng.nextDouble() * 40.0);
            double dP = (rng.nextBoolean() ? 1 : -1) * (10.0 + rng.nextDouble() * 20.0);
            int dur = baseDur + (rng.nextDouble() < 0.25 ? 1 : 0);
            for (int s = 1; s <= dur; s++) {
                double u = (double) s / dur;
                double ease = 3.0 * u * u - 2.0 * u * u * u;
                yaw = TickSample.wrapDegrees((float) (startY + dY * ease));
                pitch = (float) MathUtil.clamp(startP + dP * ease, -75.0, 75.0);
                engine.recordSample(id, "N_Bez", sample(t++, 0, 70, 0, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, false, false));
            }
        }
        for (int w = 0; w < 6; w++) {
            engine.recordSample(id, "N_Bez", sample(t++, 0, 70, 0, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, false, false));
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simSecondaryMiner(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 100, y = 40, z = 100;
        float yaw = 0f, pitch = 5f;
        long t = 1;
        int breakTicks = 12 + rng.nextInt(5);

        for (int blk = 0; blk < 6; blk++) {
            float startY = yaw, startP = pitch;
            double dY = (rng.nextBoolean() ? 1 : -1) * (25.0 + rng.nextDouble() * 35.0);
            double dP = (rng.nextBoolean() ? 1 : -1) * (8.0 + rng.nextDouble() * 18.0);
            int dur = 6;
            for (int s = 1; s <= dur; s++) {
                double u = (double) s / dur;
                double ease = 3.0 * u * u - 2.0 * u * u * u;
                yaw = TickSample.wrapDegrees((float) (startY + dY * ease));
                pitch = (float) MathUtil.clamp(startP + dP * ease, -70.0, 70.0);
                engine.recordSample(id, "N_Mine", sample(t++, x, y, z, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, true, s % 5 == 0));
            }
            int dwell = breakTicks + rng.nextInt(2);
            for (int m = 0; m < dwell; m++) {
                engine.recordSample(id, "N_Mine", sample(t++, x, y, z, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, true, m % 5 == 0));
            }
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simSecondaryFarmer(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        float yaw = quantize(rng.nextBoolean() ? 45f : -135f);
        float pitch = quantize(10f + rng.nextFloat() * 15f);
        double x = 0, y = 70, z = 0;
        int dir = 1;
        long t = 1;
        for (int i = 1; i <= 180; i++) {
            if (i % 45 == 0) dir = -dir;
            boolean pause = (i % 45 >= 42);
            double vx = pause ? 0.0 : dir * 0.24;
            double vz = pause ? 0.0 : dir * 0.14;
            x += vx;
            z += vz;
            engine.recordSample(id, "N_Farm", sample(t++, x, y, z, vx, 0, vz, yaw, pitch, true, false, false, true, i % 5 == 0));
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simLegitGeneral(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        float yaw = rng.nextFloat() * 360f - 180f;
        float pitch = rng.nextFloat() * 40f - 20f;
        for (int t = 1; t <= 260; t++) {
            double ang = Math.toRadians(yaw + Math.sin(t * 0.07) * 20.0);
            double sp = (rng.nextDouble() < 0.12) ? 0.0 : (0.14 + rng.nextDouble() * 0.12);
            double vx = -Math.sin(ang) * sp;
            double vz = Math.cos(ang) * sp;
            x += vx;
            z += vz;
            yaw = TickSample.wrapDegrees((float) (yaw + rng.nextGaussian() * 4.5 + Math.sin(t * 0.15) * 3.0));
            pitch = (float) MathUtil.clamp(pitch + rng.nextGaussian() * 2.2, -70.0, 70.0);
            boolean sw = rng.nextDouble() < 0.25;
            engine.recordSample(id, "LegitGen", sample(t, x, y, z, vx, 0, vz, quantize(yaw), quantize(pitch), true, rng.nextDouble() < 0.05, sp > 0.2, sw, sw));
        }
        return engine.evaluateTrack(engine.getTrack(id), 260);
    }

    private static PlayerAssessment simLegitGarden(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        float[] cardinals = {0f, 90f, -90f, 180f};
        float yaw = cardinals[rng.nextInt(cardinals.length)];
        float pitch = rng.nextBoolean() ? 0f : 5f;
        double x = 0, y = 70, z = 0;
        int dir = 1;
        long t = 1;
        int nextRev = 42 + rng.nextInt(18);
        int pauseRem = 0;
        for (int i = 1; i <= 280; i++) {
            if (i == nextRev) {
                dir = -dir;
                pauseRem = rng.nextInt(4);
                nextRev = i + 40 + rng.nextInt(25);
            }
            double vz = pauseRem > 0 ? 0.0 : dir * 0.28;
            if (pauseRem > 0) pauseRem--;
            z += vz;

            float curY = (rng.nextDouble() < 0.01) ? TickSample.wrapDegrees(yaw + (float) (rng.nextGaussian() * 0.6)) : yaw;
            engine.recordSample(id, "LegitGarden", sample(t++, x, y, z, 0, 0, vz, quantize(curY), quantize(pitch), true, false, false, true, i % 6 == 0));
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simLegitPvp(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        boolean throttled = rng.nextBoolean();
        double cps = 6.5 + rng.nextDouble() * 7.5;
        long t = 1;
        long ms = 0L;
        long nextClick = 100L;
        int ticksSinceSwing = 10;
        float yaw = 0f, pitch = 5f;

        for (int i = 0; i < 240; i++) {
            ms += 50L;
            ticksSinceSwing++;
            yaw = TickSample.wrapDegrees((float) (yaw + rng.nextGaussian() * 5.0));
            pitch = (float) MathUtil.clamp(pitch + rng.nextGaussian() * 2.8, -50.0, 50.0);
            boolean sw = false;
            if (ms >= nextClick) {
                if (!throttled || ticksSinceSwing >= 3) {
                    sw = true;
                    ticksSinceSwing = 0;
                }
                double meanMs = 1000.0 / cps;
                long gap = Math.max(40L, (long) (meanMs * Math.exp(rng.nextGaussian() * 0.35)));
                nextClick = ms + gap;
            }
            engine.recordSample(id, "LegitPvP", new TickSample(
                t, ms, 0, 70, 0, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, true, sw, sw ? 1 : 0, sw,
                "minecraft:diamond_sword", false, 0, 0, false, true, 0.1 + rng.nextDouble() * 0.9, rng.nextGaussian() * 14.0, 3.0
            ));
            t++;
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simLegitFisher(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        long t = 1;
        for (int c = 0; c < 6; c++) {
            int wait = 20 + rng.nextInt(30);
            for (int i = 0; i < wait; i++) {
                engine.recordSample(id, "LegitFish", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, quantize(30f + (float) (rng.nextGaussian() * 0.5)), 20f,
                    true, false, false, false, 0, false, "minecraft:fishing_rod",
                    true, 63.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }

            int react = Math.max(4, Math.min(13, (int) Math.round(Math.exp(Math.log(6.5) + rng.nextGaussian() * 0.35))));
            for (int r = 0; r < react; r++) {
                engine.recordSample(id, "LegitFish", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 30f, 20f, true, false, false, false, 0, false,
                    "minecraft:fishing_rod", true, 63.0, r == 0 ? -0.15 : 0.0, true, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            int recast = 7 + rng.nextInt(18);
            for (int g = 0; g < recast; g++) {
                engine.recordSample(id, "LegitFish", new TickSample(
                    t, t * 50L, 10, 64, 10, 0, 0, 0, 30f, 20f, true, false, false, g == 0, g == 0 ? 1 : 0, g == 0,
                    "minecraft:fishing_rod", false, 0.0, 0.0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simLegitMiner(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 50, y = 40, z = 50;
        float yaw = 0f, pitch = 10f;
        long t = 1;
        for (int blk = 0; blk < 7; blk++) {

            double dY = (rng.nextBoolean() ? 1 : -1) * (18.0 + rng.nextDouble() * 45.0);
            double dP = (rng.nextBoolean() ? 1 : -1) * (6.0 + rng.nextDouble() * 20.0);
            int dur = 3 + rng.nextInt(6);
            double oversh = 2.0 + rng.nextDouble() * 4.5;
            for (int s = 1; s <= dur; s++) {
                double frac = (double) s / dur + rng.nextGaussian() * 0.08;
                yaw = TickSample.wrapDegrees((float) (yaw + dY / dur + rng.nextGaussian() * 1.5));
                pitch = (float) MathUtil.clamp(pitch + dP / dur + rng.nextGaussian() * 1.0, -75.0, 75.0);
                engine.recordSample(id, "LegitMine", sample(t++, x, y, z, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, true, s % 6 == 0));
            }

            yaw = TickSample.wrapDegrees((float) (yaw - Math.signum(dY) * oversh));
            engine.recordSample(id, "LegitMine", sample(t++, x, y, z, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, true, false));
            int breakDur = 9 + rng.nextInt(12);
            for (int m = 0; m < breakDur; m++) {
                yaw = TickSample.wrapDegrees((float) (yaw + rng.nextGaussian() * 0.4));
                engine.recordSample(id, "LegitMine", sample(t++, x, y, z, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, true, m % 6 == 0));
            }
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simLegitEtherwarp(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        float yaw = 0f, pitch = 0f;
        long t = 1;
        for (int w = 0; w < 4; w++) {

            int walkTicks = 15 + rng.nextInt(30);
            for (int i = 0; i < walkTicks; i++) {
                yaw = TickSample.wrapDegrees((float) (yaw + rng.nextGaussian() * 6.0));
                pitch = (float) MathUtil.clamp(pitch + rng.nextGaussian() * 2.5, -50.0, 50.0);
                double vx = 0.18 * rng.nextDouble();
                x += vx;
                engine.recordSample(id, "LegitEW", sample(t++, x, y, z, vx, 0, 0, quantize(yaw), quantize(pitch), true, false, true, false, false));
            }

            int sn = 2 + rng.nextInt(8);
            for (int s = 0; s < sn; s++) {
                engine.recordSample(id, "LegitEW", sample(t++, x, y, z, 0, 0, 0, quantize(yaw), quantize(pitch), true, true, false, false, false));
            }
            double dist = 8.0 + rng.nextDouble() * 14.0;
            double[] look = MathUtil.lookVector(yaw, pitch);
            x += look[0] * dist;
            y += look[1] * dist;
            z += look[2] * dist;
            engine.recordSample(id, "LegitEW", sample(t++, x, y, z, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, false, false));
            int pause = 7 + rng.nextInt(12);
            for (int p = 0; p < pause; p++) {
                engine.recordSample(id, "LegitEW", sample(t++, x, y, z, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, false, false));
            }
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static PlayerAssessment simLegitForagerZealot(Random rng) {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double x = 0, y = 70, z = 0;
        float yaw = rng.nextFloat() * 360f - 180f;
        float pitch = 5f;
        long t = 1;
        boolean sneaking = false;
        int nextSneakToggle = 15 + rng.nextInt(45);
        for (int i = 1; i <= 350; i++) {
            if (i == nextSneakToggle) {
                sneaking = !sneaking;
                nextSneakToggle = i + (sneaking ? (7 + rng.nextInt(28)) : (18 + rng.nextInt(55)));
            }
            yaw = TickSample.wrapDegrees((float) (yaw + rng.nextGaussian() * 7.5));
            pitch = (float) MathUtil.clamp(pitch + rng.nextGaussian() * 3.0, -60.0, 65.0);
            boolean sw = rng.nextDouble() < 0.30;
            engine.recordSample(id, "LegitFZ", sample(t++, x, y, z, 0.15, 0, 0.10, quantize(yaw), quantize(pitch), true, sneaking, !sneaking, sw, sw));
        }
        return engine.evaluateTrack(engine.getTrack(id), t);
    }

    private static long recordHealFixture(DetectionEngine engine, UUID id, String name, long startTick, float baseYaw, float basePitch) {
        long t = startTick;
        for (int h = 0; h < 2; h++) {
            for (int i = 0; i < 12; i++) {
                engine.recordSample(id, name, new TickSample(
                    t, t * 50L, 0, 70, 0, 0, 0, 0, baseYaw, basePitch,
                    true, false, false, i % 4 == 0, i % 4 == 0 ? 1 : 0, i % 4 == 0, "minecraft:diamond_sword",
                    false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            float targetPitch = 80.0f;
            int steps = 5;
            for (int s = 1; s <= steps; s++) {
                float p = basePitch + (targetPitch - basePitch) * ((float) s / steps);
                engine.recordSample(id, name, new TickSample(
                    t, t * 50L, 0, 70, 0, 0, 0, 0, baseYaw, p,
                    true, false, false, false, 0, false, "minecraft:iron_sword",
                    false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            engine.recordSample(id, name, new TickSample(
                t, t * 50L, 0, 70, 0, 0, 0, 0, baseYaw, targetPitch,
                true, false, false, true, 1, true, "minecraft:iron_sword",
                false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
            ));
            t++;
            for (int r = 1; r <= 4; r++) {
                float p = targetPitch + (basePitch - targetPitch) * (r / 4.0f);
                engine.recordSample(id, name, new TickSample(
                    t, t * 50L, 0, 70, 0, 0, 0, 0, baseYaw, p,
                    true, false, false, false, 0, false, "minecraft:diamond_sword",
                    false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
            for (int w = 0; w < 8; w++) {
                engine.recordSample(id, name, new TickSample(
                    t, t * 50L, 0, 70, 0, 0, 0, 0, baseYaw, basePitch,
                    true, false, false, false, 0, false, "minecraft:diamond_sword",
                    false, 0, 0, false, false, Double.NaN, Double.NaN, Double.NaN
                ));
                t++;
            }
        }
        return t;
    }

    private static boolean testFlagRuleComposite() {
        DetectionEngine singleEngine = new DetectionEngine(new DetectorConfig());
        UUID singleId = UUID.randomUUID();
        long singleEnd = recordRotationFixture(singleEngine, singleId, "SinglePrimary", new Random(777L), false, 0.0);
        PlayerAssessment single = singleEngine.evaluateTrack(singleEngine.getTrack(singleId), singleEnd);
        boolean singleOk = !single.isFlagged(65.0)
            && single.overallScore() >= 80.0
            && single.profileAMechanismCount() == 1;

        DetectionEngine compEngine = new DetectionEngine(new DetectorConfig());
        UUID compId = UUID.randomUUID();
        long compEnd = recordRotationFixture(compEngine, compId, "TwoPrimary", new Random(778L), false, 0.0);
        compEnd = recordHealFixture(compEngine, compId, "TwoPrimary", compEnd, 90.0f, 5.0f);
        PlayerAssessment comp = compEngine.evaluateTrack(compEngine.getTrack(compId), compEnd);
        boolean compOk = comp.isFlagged(65.0)
            && comp.overallScore() >= 65.0
            && comp.profileAMechanismCount() >= 2
            && !comp.flagReason().isEmpty();
        boolean ok = singleOk && compOk;
        System.out.printf(
            Locale.ROOT,
            "[%s] FlagRuleSingleVsComposite    single=%.1f%%(mechs=%d,flag=%s) comp=%.1f%%(mechs=%d,flag=%s)%n",
            ok ? "PASS" : "FAIL", single.overallScore(), single.profileAMechanismCount(), single.isFlagged(65.0),
            comp.overallScore(), comp.profileAMechanismCount(), comp.isFlagged(65.0)
        );
        return ok;
    }

    private static long recordBellTurns(DetectionEngine engine, UUID id, String name, Random rng, boolean quantized, double[] sigmas) {
        long t = 1;
        float yaw = 0f;
        float pitch = 0f;
        double z = 2.5758293035489;
        for (int k = 0; k < sigmas.length; k++) {
            for (int w = 0; w < 10; w++) {
                engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, quantized ? quantize(yaw) : yaw, pitch, true, false, false, false, false));
            }
            double sigma = sigmas[k];
            int n = 12 + (k % 2) * 2;
            int m = n - 1;
            double duration = m * 0.05;
            double cached = duration / (2.0 * Math.sinh(z * sigma));
            double next = -cached * Math.exp(-z * sigma);
            double[] v = new double[m];
            double sum = 0.0;
            for (int i = 0; i < m; i++) {
                double tt = (i + 0.5) * 0.05;
                double value = tt - next;
                double y = (Math.log(value) - Math.log(cached)) / sigma;
                v[i] = Math.exp(-0.5 * y * y) / (Math.sqrt(2.0 * Math.PI) * sigma * value) / 0.99;
                sum += v[i];
            }
            double totalDeg = 85.0 + 20.0 * (k % 3);
            double dir = (k % 2 == 0) ? 1.0 : -1.0;
            for (int i = 0; i < m; i++) {
                yaw = TickSample.wrapDegrees((float) (yaw + dir * totalDeg * (v[i] / sum)));
                engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, quantized ? quantize(yaw) : yaw, pitch, true, false, false, false, false));
            }
            yaw = TickSample.wrapDegrees((float) (yaw + dir * 1.2));
            engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, quantized ? quantize(yaw) : yaw, pitch, true, false, false, false, false));
            for (int w = 0; w < 8; w++) {
                engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, quantized ? quantize(yaw) : yaw, pitch, true, false, false, false, false));
            }
        }
        return t;
    }

    private static boolean testVelocityBellFixture() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double[] sigmas = {0.15, 0.22, 0.28, 0.34};
        long end = recordBellTurns(engine, id, "CurveBell", new Random(31337L), false, sigmas);
        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), end);
        boolean hit = false;
        for (CheckHit h : a.hits()) {
            if (h.checkId().equals("rotation.curve_profile") && h.tier() == EvidenceTier.PRIMARY_EXACT) {
                hit = true;
            }
        }
        boolean ok = hit && a.secondaryScore() >= 50.0 && !a.isFlagged(65.0);
        System.out.printf(Locale.ROOT, "[%s] VelocityBellFixture      score=%.1f%% hit=%s top=%s%n",
            ok ? "PASS" : "FAIL", a.overallScore(), hit, a.topEvidence());
        return ok;
    }

    private static long recordLatticeTurns(DetectionEngine engine, UUID id, String name, Random rng, double step, int[] multiples, boolean quantized) {
        long t = 1;
        float yaw = 0f;
        float pitch = 0f;
        for (int k = 0; k < multiples.length; k++) {
            for (int w = 0; w < 10; w++) {
                engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, quantized ? quantize(yaw) : yaw, pitch, true, false, false, false, false));
            }
            double total = multiples[k] * step;
            int n = 8;
            double[] steps = new double[n];
            double acc = 0.0;
            for (int i = 0; i < n - 1; i++) {
                int whole = 8 + rng.nextInt(20);
                double frac = 0.30 + rng.nextDouble() * 0.40;
                double s = (whole + frac) * step;
                steps[i] = s;
                acc += s;
            }
            steps[n - 1] = total - acc;
            if (steps[n - 1] < step * 4.0) {
                steps[n - 1] = step * 4.0;
            }
            for (int i = 0; i < n; i++) {
                yaw = TickSample.wrapDegrees((float) (yaw + steps[i]));
                engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, quantized ? quantize(yaw) : yaw, pitch, true, false, false, false, false));
            }
            for (int w = 0; w < 8; w++) {
                engine.recordSample(id, name, sample(t++, 0, 70, 0, 0, 0, 0, quantized ? quantize(yaw) : yaw, pitch, true, false, false, false, false));
            }
        }
        return t;
    }

    private static boolean testEndpointLatticeFixture() {
        DetectionEngine engine = new DetectionEngine(new DetectorConfig());
        UUID id = UUID.randomUUID();
        double step = 0.075;
        int[] mult = {203, 211, 223, 229};
        long end = recordLatticeTurns(engine, id, "Lattice", new Random(5150L), step, mult, false);
        PlayerAssessment a = engine.evaluateTrack(engine.getTrack(id), end);
        boolean hit = false;
        for (CheckHit h : a.hits()) {
            if (h.checkId().equals("rotation.endpoint_snap") && h.tier() == EvidenceTier.PRIMARY_EXACT) {
                hit = true;
            }
        }
        boolean ok = hit && a.secondaryScore() >= 50.0 && !a.isFlagged(65.0);
        System.out.printf(Locale.ROOT, "[%s] EndpointLatticeFixture      score=%.1f%% hit=%s top=%s%n",
            ok ? "PASS" : "FAIL", a.overallScore(), hit, a.topEvidence());
        return ok;
    }

    private static boolean testVelocityBellRejections() {
        DetectionEngine humanEngine = new DetectionEngine(new DetectorConfig());
        UUID humanId = UUID.randomUUID();
        float yaw = 0f, pitch = 10f;
        long t = 1;
        for (int turn = 0; turn < 6; turn++) {
            for (int w = 0; w < 10; w++) {
                humanEngine.recordSample(humanId, "HumanEase", sample(t++, 0, 70, 0, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, false, false));
            }
            float startY = yaw, startP = pitch;
            double dY = (turn % 2 == 0 ? 1 : -1) * (55.0 + turn * 7.0);
            double dP = (turn % 2 == 0 ? -1 : 1) * (12.0 + turn * 2.0);
            int dur = 8 + (turn % 3);
            for (int s = 1; s <= dur; s++) {
                double u = (double) s / dur;
                double ease = 3.0 * u * u - 2.0 * u * u * u;
                yaw = TickSample.wrapDegrees((float) (startY + dY * ease));
                pitch = (float) MathUtil.clamp(startP + dP * ease, -70.0, 70.0);
                humanEngine.recordSample(humanId, "HumanEase", sample(t++, 0, 70, 0, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, false, false));
            }
        }
        for (int w = 0; w < 8; w++) {
            humanEngine.recordSample(humanId, "HumanEase", sample(t++, 0, 70, 0, 0, 0, 0, quantize(yaw), quantize(pitch), true, false, false, false, false));
        }
        PlayerAssessment human = humanEngine.evaluateTrack(humanEngine.getTrack(humanId), t);
        boolean humanNoCurve = true;
        boolean humanNoLattice = true;
        for (CheckHit h : human.hits()) {
            if (h.checkId().equals("rotation.curve_profile")) humanNoCurve = false;
            if (h.checkId().equals("rotation.endpoint_snap")) humanNoLattice = false;
        }

        DetectionEngine qEngine = new DetectionEngine(new DetectorConfig());
        UUID qId = UUID.randomUUID();
        long qEnd = recordLatticeTurns(qEngine, qId, "LatticeQ", new Random(5151L), 0.075, new int[]{203, 211, 223, 229}, true);
        PlayerAssessment q = qEngine.evaluateTrack(qEngine.getTrack(qId), qEnd);
        boolean qNoLattice = true;
        for (CheckHit h : q.hits()) {
            if (h.checkId().equals("rotation.endpoint_snap")) qNoLattice = false;
        }

        boolean ok = humanNoCurve && humanNoLattice && qNoLattice
            && human.overallScore() < 40.0 && q.overallScore() < 40.0 && !q.isFlagged(65.0);
        System.out.printf(Locale.ROOT, "[%s] VelocityBellRejections          human=%.1f%%(A=%.1f,B=%.1f,curve=%s,top=%s) quantized=%.1f%%(lattice=%s)%n",
            ok ? "PASS" : "FAIL", human.overallScore(), human.profileAScore(), human.profileBScore(),
            humanNoCurve, human.topEvidence(), q.overallScore(), qNoLattice);
        return ok;
    }
}
