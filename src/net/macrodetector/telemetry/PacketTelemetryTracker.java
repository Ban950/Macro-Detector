package net.macrodetector.telemetry;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe per-entity raw packet telemetry buffer populated from ClientPacketListenerMixin
 * (main thread, post-PacketUtils.ensureRunningOnSameThread) and LocalPlayerMixin.
 *
 * Captures:
 * 1. Raw pre-throttle swing packets (before LivingEntity.swing() duration/2 throttle drops 1t/2t swings).
 * 2. Raw server-sent head yaw and pitch packets (counting packets per tick to detect packet drops vs bursts).
 * 3. Explicit server teleport/position-sync packets (distinguishing real etherwarps/teleports from lag).
 */
public final class PacketTelemetryTracker {
    public record EntityPacketFrame(
        boolean swung,
        boolean hasHeadYaw,
        float headYaw,
        boolean hasPitch,
        float pitch,
        int rotPacketCount,
        boolean serverTeleported
    ) {
        public static final EntityPacketFrame EMPTY =
            new EntityPacketFrame(false, false, 0.0f, false, 0.0f, 0, false);
    }

    private static final class MutableFrame {
        boolean swung;
        boolean hasHeadYaw;
        float headYaw;
        boolean hasPitch;
        float pitch;
        int rotPacketCount;
        boolean serverTeleported;
    }

    private static final Map<Integer, MutableFrame> FRAMES = new ConcurrentHashMap<>();

    private PacketTelemetryTracker() {
    }

    public static void recordSwing(int entityId) {
        SwingPacketTracker.recordSwing(entityId);
        FRAMES.compute(entityId, (id, f) -> {
            MutableFrame cur = f != null ? f : new MutableFrame();
            cur.swung = true;
            return cur;
        });
    }

    public static void recordHeadYaw(int entityId, float yHeadRot) {
        FRAMES.compute(entityId, (id, f) -> {
            MutableFrame cur = f != null ? f : new MutableFrame();
            cur.hasHeadYaw = true;
            cur.headYaw = yHeadRot;
            cur.rotPacketCount++;
            return cur;
        });
    }

    public static void recordMoveRotation(int entityId, float xRot) {
        FRAMES.compute(entityId, (id, f) -> {
            MutableFrame cur = f != null ? f : new MutableFrame();
            cur.hasPitch = true;
            cur.pitch = xRot;
            cur.rotPacketCount++;
            return cur;
        });
    }

    public static void recordTeleport(int entityId, float yRot, float xRot) {
        FRAMES.compute(entityId, (id, f) -> {
            MutableFrame cur = f != null ? f : new MutableFrame();
            cur.serverTeleported = true;
            cur.hasHeadYaw = true;
            cur.headYaw = yRot;
            cur.hasPitch = true;
            cur.pitch = xRot;
            cur.rotPacketCount++;
            return cur;
        });
    }

    public static EntityPacketFrame consumeFrame(int entityId) {
        boolean legacySwing = SwingPacketTracker.consumeSwung(entityId);
        MutableFrame f = FRAMES.remove(entityId);
        if (f == null) {
            return legacySwing
                ? new EntityPacketFrame(true, false, 0.0f, false, 0.0f, 0, false)
                : EntityPacketFrame.EMPTY;
        }
        return new EntityPacketFrame(
            f.swung || legacySwing,
            f.hasHeadYaw,
            f.headYaw,
            f.hasPitch,
            f.pitch,
            f.rotPacketCount,
            f.serverTeleported
        );
    }

    public static void clear() {
        FRAMES.clear();
        SwingPacketTracker.clear();
    }
}
