package net.macrodetector;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.loader.api.FabricLoader;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.InterpolationHandler;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.macrodetector.engine.DetectionEngine;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.mixin.LivingEntityAccessor;
import net.macrodetector.model.PlayerAssessment;
import net.macrodetector.model.TickSample;
import net.macrodetector.telemetry.PacketTelemetryTracker;
import net.macrodetector.ui.DetectorCommands;
import net.macrodetector.ui.DetectorEspRenderer;
import net.macrodetector.ui.DetectorHudElement;

public final class MacroDetectorMod implements ClientModInitializer {
    public static final String MOD_ID = "macro-detector";

    private static DetectionEngine activeEngine;

    private final DetectorConfig config = new DetectorConfig();
    private final DetectionEngine engine = new DetectionEngine(this.config);

    public static DetectionEngine getEngine() {
        return activeEngine;
    }
    private final Map<UUID, double[]> prevPos = new HashMap<>();
    private final Map<UUID, Double> prevHookY = new HashMap<>();
    private final Map<UUID, boolean[]> prevSwingState = new HashMap<>();
    private final Map<UUID, Integer> prevSwingTime = new HashMap<>();
    private long tickCounter = 0L;

    public static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve("macro-detector").resolve("config.json");
    }

    @Override
    public void onInitializeClient() {
        activeEngine = this.engine;
        try {
            Path cfg = configPath();
            if (!this.config.load(cfg)) {
                this.config.save(cfg);
            }
        } catch (IOException ignored) {
            // Fall back to defaults if config directory is read-only
        }

        KeyMapping toggleHudKey = new KeyMapping(
            "key." + MOD_ID + ".toggle_hud",
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_M,
            KeyMapping.Category.MISC
        );
        KeyMappingHelper.registerKeyMapping(toggleHudKey);

        HudElementRegistry.addLast(
            Identifier.fromNamespaceAndPath(MOD_ID, "detector_hud"),
            new DetectorHudElement(this.engine)
        );

        DetectorEspRenderer espRenderer = new DetectorEspRenderer(this.engine);
        LevelExtractionEvents.END_EXTRACTION.register(espRenderer::onEndExtraction);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            DetectorCommands.register(dispatcher, this.engine)
        );

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggleHudKey.consumeClick()) {
                this.config.hudEnabled = !this.config.hudEnabled;
            }
            onClientTick(client);
        });
    }

    private void onClientTick(Minecraft client) {
        if (!this.config.enabled) {
            return;
        }
        ClientLevel level = client.level;
        if (level == null || client.player == null) {
            this.prevPos.clear();
            this.prevHookY.clear();
            this.prevSwingState.clear();
            this.prevSwingTime.clear();
            PacketTelemetryTracker.clear();
            return;
        }

        this.tickCounter++;
        long nowMs = System.currentTimeMillis();
        double maxRangeSq = this.config.maxTrackRangeBlocks * this.config.maxTrackRangeBlocks;

        for (AbstractClientPlayer player : level.players()) {
            if (!this.config.trackSelf && player == client.player) {
                continue;
            }
            UUID uuid = player.getUUID();
            // Hypixel NPCs / Watchdog bots typically use UUID version 2; real Mojang accounts are version 4
            if (this.config.ignoreNpcs && uuid.version() != 4) {
                continue;
            }

            // Consume raw per-entity packet frame (swings, head yaw, pitch, teleports)
            PacketTelemetryTracker.EntityPacketFrame pkt = PacketTelemetryTracker.consumeFrame(player.getId());

            // Capture raw un-lerped server position and angles on RemotePlayer (fixes MC 26.2 3-tick interpolation smear)
            double x;
            double y;
            double z;
            float rawYaw;
            float rawPitch;
            if (player instanceof RemotePlayer) {
                InterpolationHandler interp = player.getInterpolation();
                Vec3 rawPos = interp.position();
                x = rawPos.x;
                y = rawPos.y;
                z = rawPos.z;
                rawPitch = pkt.hasPitch() ? pkt.pitch() : interp.xRot();
                if (pkt.hasHeadYaw()) {
                    rawYaw = pkt.headYaw();
                } else {
                    LivingEntityAccessor acc = (LivingEntityAccessor) player;
                    rawYaw = acc.md$getLerpHeadSteps() > 0
                        ? (float) acc.md$getLerpYHeadRot()
                        : player.getYHeadRot();
                }
            } else {
                x = player.getX();
                y = player.getY();
                z = player.getZ();
                rawYaw = player.getYHeadRot();
                rawPitch = player.getXRot();
            }

            double dxSelf = x - client.player.getX();
            double dySelf = y - client.player.getY();
            double dzSelf = z - client.player.getZ();
            if ((dxSelf * dxSelf + dySelf * dySelf + dzSelf * dzSelf) > maxRangeSq) {
                continue;
            }

            double[] last = this.prevPos.put(uuid, new double[]{x, y, z});
            double vx = last != null ? x - last[0] : 0.0;
            double vy = last != null ? y - last[1] : 0.0;
            double vz = last != null ? z - last[2] : 0.0;

            // Fishing hook + "!!!" ArmorStand within 0.8m (Kinematic FishingBiteDetector 1:1 signal)
            FishingHook hook = player.fishing;
            boolean hasHook = hook != null;
            double hookY = hasHook ? hook.getY() : 0.0;
            double hookDy = 0.0;
            boolean biteArmorStandPresent = false;
            if (hasHook) {
                Double oldHookY = this.prevHookY.put(uuid, hookY);
                if (oldHookY != null) {
                    hookDy = hookY - oldHookY;
                }
                AABB searchBox = hook.getBoundingBox().inflate(0.8, 0.8, 0.8);
                List<ArmorStand> stands = level.getEntitiesOfClass(ArmorStand.class, searchBox);
                for (ArmorStand stand : stands) {
                    if (stand != hook.getHookedIn()) {
                        String stripped = stripFormatting(stand.getName().getString());
                        if ("!!!".equals(stripped)) {
                            biteArmorStandPresent = true;
                            break;
                        }
                    }
                }
            } else {
                this.prevHookY.remove(uuid);
            }

            // Explicit swing-start edge tracking:
            // Prefer raw packet/swing hook (captures 1t/2t swings dropped by LivingEntity.swing() duration/2 throttle)
            boolean rawPacketSwing = pkt.swung();
            boolean curSwinging = player.swinging;
            int curSwingTime = player.swingTime;
            boolean[] prevSwArr = this.prevSwingState.put(uuid, new boolean[]{curSwinging});
            Integer prevSwTimeObj = this.prevSwingTime.put(uuid, curSwingTime);
            boolean prevSw = prevSwArr != null && prevSwArr[0];
            int prevSwT = prevSwTimeObj != null ? prevSwTimeObj : 0;
            boolean swingStart = rawPacketSwing
                || (!prevSw && curSwinging)
                || (curSwinging && curSwingTime < prevSwT);

            // Nearest combat LivingEntity within 8.0m during combat swings (for TrackedEntityAimPoint)
            boolean hasCombatTarget = false;
            double targetAimHeightFrac = Double.NaN;
            double targetYawErrDeg = Double.NaN;
            double targetDist = Double.NaN;
            if (curSwinging || swingStart) {
                AABB combatBox = new AABB(x - 8.0, y - 4.0, z - 8.0, x + 8.0, y + 6.0, z + 8.0);
                List<LivingEntity> nearby = level.getEntitiesOfClass(
                    LivingEntity.class,
                    combatBox,
                    e -> e != player && !(e instanceof ArmorStand) && e.isAlive()
                );
                LivingEntity bestTarget = null;
                double bestScore = Double.MAX_VALUE;
                double eyeY = y + (player.isShiftKeyDown() ? 1.27 : 1.62);
                for (LivingEntity cand : nearby) {
                    double d = Math.sqrt(
                        (cand.getX() - x) * (cand.getX() - x)
                        + (cand.getY() - y) * (cand.getY() - y)
                        + (cand.getZ() - z) * (cand.getZ() - z)
                    );
                    if (d > 8.0 || d < 0.25) {
                        continue;
                    }
                    double desiredYaw = Math.toDegrees(Math.atan2(-(cand.getX() - x), cand.getZ() - z));
                    double yawErr = Math.abs(TickSample.deltaYawDouble(rawYaw, desiredYaw));
                    if (yawErr > 55.0) {
                        continue;
                    }
                    double rankScore = d + yawErr * 0.15;
                    if (rankScore < bestScore) {
                        bestScore = rankScore;
                        bestTarget = cand;
                    }
                }
                if (bestTarget != null) {
                    double dx = bestTarget.getX() - x;
                    double dz = bestTarget.getZ() - z;
                    double horizDist = Math.hypot(dx, dz);
                    double desiredYaw = Math.toDegrees(Math.atan2(-dx, dz));
                    double aimY = eyeY - horizDist * Math.tan(Math.toRadians(rawPitch));
                    double bbH = Math.max(0.2, bestTarget.getBbHeight());
                    hasCombatTarget = true;
                    targetAimHeightFrac = (aimY - bestTarget.getY()) / bbH;
                    targetYawErrDeg = TickSample.deltaYawDouble(desiredYaw, rawYaw);
                    targetDist = Math.sqrt(dx * dx + (bestTarget.getY() - y) * (bestTarget.getY() - y) + dz * dz);
                }
            }

            String heldId = player.getMainHandItem().isEmpty()
                ? "air"
                : player.getMainHandItem().getItem().toString();

            TickSample sample = new TickSample(
                this.tickCounter,
                nowMs,
                x, y, z,
                vx, vy, vz,
                rawYaw,
                rawPitch,
                player.onGround(),
                player.isShiftKeyDown(),
                player.isSprinting(),
                curSwinging,
                curSwingTime,
                swingStart,
                heldId,
                hasHook,
                hookY,
                hookDy,
                biteArmorStandPresent,
                hasCombatTarget,
                targetAimHeightFrac,
                targetYawErrDeg,
                targetDist
            );
            this.engine.recordSample(uuid, player.getScoreboardName(), sample);
        }

        // Clear any unconsumed entity IDs (e.g., out-of-range mobs/players) each tick
        PacketTelemetryTracker.clear();

        if (this.tickCounter % this.config.evaluationIntervalTicks == 0) {
            this.engine.pruneStale(this.tickCounter);
            // Prune stale per-player tick caches alongside DetectionEngine to prevent map leaks
            this.prevPos.keySet().removeIf(id -> this.engine.getTrack(id) == null);
            this.prevHookY.keySet().removeIf(id -> this.engine.getTrack(id) == null);
            this.prevSwingState.keySet().removeIf(id -> this.engine.getTrack(id) == null);
            this.prevSwingTime.keySet().removeIf(id -> this.engine.getTrack(id) == null);
            List<PlayerAssessment> alerts = this.engine.evaluateAll(this.tickCounter);
            if (this.config.chatAlertsEnabled && !alerts.isEmpty()) {
                for (PlayerAssessment a : alerts) {
                    // overlay = false writes directly into the Minecraft chat box (not the action bar)
                    client.gui.chatListener().handleSystemMessage(Component.literal(a.formatChatAlert()), false);
                }
            }
        }
    }

    private static String stripFormatting(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00A7' && i + 1 < s.length()) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }
}
