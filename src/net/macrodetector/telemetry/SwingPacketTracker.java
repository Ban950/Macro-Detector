package net.macrodetector.telemetry;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Captures raw swing packets (ClientboundAnimatePacket for RemotePlayers and LocalPlayer.swing
 * for trackSelf) BEFORE LivingEntity.swing() drops swings arriving within swingTime < duration / 2.
 * Without this, 1-tick and 2-tick swing edges (AutoKiller's 2t bucket & legit PvP 1t/2t clicks)
 * are silently discarded by Minecraft's client animation throttle.
 */
public final class SwingPacketTracker {
    private static final Set<Integer> SWUNG_ENTITY_IDS = ConcurrentHashMap.newKeySet();

    private SwingPacketTracker() {
    }

    public static void recordSwing(int entityId) {
        SWUNG_ENTITY_IDS.add(entityId);
    }

    public static boolean consumeSwung(int entityId) {
        return SWUNG_ENTITY_IDS.remove(entityId);
    }

    public static void clear() {
        SWUNG_ENTITY_IDS.clear();
    }
}
