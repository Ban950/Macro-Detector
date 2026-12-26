package net.macrodetector.telemetry;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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
