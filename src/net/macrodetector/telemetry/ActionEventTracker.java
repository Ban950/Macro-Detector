package net.macrodetector.telemetry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import net.macrodetector.detectors.MathUtil;
import net.macrodetector.model.TickSample;

/**
 * Tracks discrete player action events: swing-start edges, organic key dips,
 * collinear teleports, sneak hold/gap pulses, and fishing bite/reel/recast cycles.
 */
final class ActionEventTracker {
    private static final int MAX_EVENTS = 256;

    private final Deque<EventTrack.SwingEdge> swingEdges = new ArrayDeque<>();
    private final Deque<EventTrack.TeleportEvent> teleports = new ArrayDeque<>();
    private final Deque<EventTrack.SneakPulse> sneakPulses = new ArrayDeque<>();
    private final Deque<EventTrack.FishingCycle> fishingCycles = new ArrayDeque<>();

    private long lastSwingEdgeTick = -1;
    private long lastSwingEdgeMs = -1;
    private int swingOffStreak = 0;
    private int recentOrganicDipTicks = 0;
    private long recentOrganicDipTick = -100;

    private long lastTeleportMs = -1;
    private EventTrack.TeleportEvent pendingTp = null;

    private boolean wasSneaking = false;
    private long curSneakStartTick = -1;
    private long lastSneakStartTick = -1;
    private int curSneakDuration = 0;
    private boolean sneakHadTeleport = false;
    private long lastSneakSeenTick = -100;

    private long activeBiteTick = -1;
    private boolean activeBiteArmorStand = false;
    private int hookSettledTicks = 0;
    private long lastReelTick = -1;
    private int pendingReelReaction = -1;
    private boolean pendingReelArmorStand = false;
    private float pendingReelPitch = 0.0f;
    private boolean prevArmorStandPresent = false;

    void clear() {
        swingEdges.clear();
        teleports.clear();
        sneakPulses.clear();
        fishingCycles.clear();
        lastSwingEdgeTick = -1;
        lastSwingEdgeMs = -1;
        swingOffStreak = 0;
        recentOrganicDipTicks = 0;
        recentOrganicDipTick = -100;
        lastTeleportMs = -1;
        pendingTp = null;
        wasSneaking = false;
        curSneakStartTick = -1;
        lastSneakStartTick = -1;
        curSneakDuration = 0;
        sneakHadTeleport = false;
        lastSneakSeenTick = -100;
        activeBiteTick = -1;
        activeBiteArmorStand = false;
        hookSettledTicks = 0;
        lastReelTick = -1;
        pendingReelReaction = -1;
        prevArmorStandPresent = false;
    }

    void onFirstSample(TickSample cur) {
        if (cur.sneaking()) {
            lastSneakSeenTick = cur.tick();
            wasSneaking = true;
            curSneakStartTick = cur.tick();
            curSneakDuration = 1;
        }
        prevArmorStandPresent = cur.biteArmorStandPresent();
        if (cur.swingStart() || cur.swinging()) {
            recordSwingEdge(cur, false);
        }
    }

    /**
     * Updates swing, teleport, sneak, and fishing trackers. Returns true if a teleport occurred this tick.
     */
    boolean onSample(TickSample prev, TickSample cur, boolean continuous, MovementEventTracker movement) {
        if (cur.sneaking()) {
            lastSneakSeenTick = cur.tick();
        }

        // 1. Swing-start edge & short organic dip detection
        boolean discreteStart = cur.swingStart() || (!prev.swinging() && cur.swinging());
        boolean continuousWrap = !discreteStart && (cur.swinging() && cur.swingTime() < prev.swingTime());
        if (discreteStart || continuousWrap) {
            recordSwingEdge(cur, continuousWrap);
        }
        if (!cur.swinging()) {
            swingOffStreak++;
        } else {
            if (swingOffStreak >= 1 && swingOffStreak <= 5) {
                recentOrganicDipTicks = swingOffStreak;
                recentOrganicDipTick = cur.tick();
                movement.retroTagRowReversalOrganicDip(cur.tick(), swingOffStreak);
            }
            swingOffStreak = 0;
        }

        // 2. Teleport detection (4.5..62 blocks)
        boolean teleportedThisTick = false;
        if (continuous) {
            double dist = cur.stepDistanceFrom(prev);
            if (dist >= 4.5 && dist <= 62.0) {
                teleportedThisTick = true;
                double dx = (cur.x() - prev.x()) / dist;
                double dy = (cur.y() - prev.y()) / dist;
                double dz = (cur.z() - prev.z()) / dist;
                double[] look = MathUtil.lookVector(prev.yaw(), prev.pitch());
                double dot = dx * look[0] + dy * look[1] + dz * look[2];
                long gapMs = lastTeleportMs > 0 ? Math.max(0L, cur.timestampMs() - lastTeleportMs) : -1L;

                if (wasSneaking) sneakHadTeleport = true;
                finalizePendingTp(false, -1);
                pendingTp = new EventTrack.TeleportEvent(
                    cur.tick(), cur.timestampMs(), dist, dot,
                    wasSneaking ? curSneakDuration : 0,
                    wasSneaking, cur.sneaking(), gapMs,
                    prev.pitch(), prev.yaw(), -1
                );
                lastTeleportMs = cur.timestampMs();
            }
        }

        // 3. Pending teleport post-check
        if (pendingTp != null && cur.tick() > pendingTp.tick()) {
            long ticksAfter = cur.tick() - pendingTp.tick();
            double angStep = Math.hypot(TickSample.deltaYaw(prev.yaw(), cur.yaw()), cur.pitch() - prev.pitch());
            boolean sneakAfter = ticksAfter == 1 ? cur.sneaking() : pendingTp.sneakHeldAfter();
            if (angStep >= 1.4 && pendingTp.nextTurnDelayTicks() < 0) {
                finalizePendingTp(sneakAfter, (int) ticksAfter);
            } else if (ticksAfter >= 6) {
                finalizePendingTp(sneakAfter, pendingTp.nextTurnDelayTicks());
            } else if (ticksAfter == 1) {
                pendingTp = new EventTrack.TeleportEvent(
                    pendingTp.tick(), pendingTp.timestampMs(), pendingTp.dist(), pendingTp.lookDot(),
                    pendingTp.sneakTicksBefore(), pendingTp.sneakHeldAtTp(), cur.sneaking(),
                    pendingTp.gapFromPrevTpMs(), pendingTp.pitchBefore(), pendingTp.yawBefore(),
                    pendingTp.nextTurnDelayTicks()
                );
            }
        }

        // 4. Sneak pulse tracking
        if (cur.sneaking()) {
            if (!wasSneaking) {
                curSneakStartTick = cur.tick();
                curSneakDuration = 1;
                sneakHadTeleport = teleportedThisTick;
            } else {
                curSneakDuration++;
                if (teleportedThisTick) sneakHadTeleport = true;
            }
        } else if (wasSneaking) {
            long gapStart = lastSneakStartTick >= 0 ? (curSneakStartTick - lastSneakStartTick) : -1L;
            addBounded(sneakPulses, new EventTrack.SneakPulse(
                curSneakStartTick, prev.tick(), curSneakDuration, gapStart, sneakHadTeleport
            ));
            lastSneakStartTick = curSneakStartTick;
            curSneakStartTick = -1;
            curSneakDuration = 0;
            sneakHadTeleport = false;
        }
        wasSneaking = cur.sneaking();

        // 5. Fishing bite & reel tracking
        updateFishing(prev, cur);
        return teleportedThisTick;
    }

    private void recordSwingEdge(TickSample cur, boolean fromContinuousHold) {
        int gapTicks = lastSwingEdgeTick >= 0 ? (int) (cur.tick() - lastSwingEdgeTick) : -1;
        long gapMs = lastSwingEdgeMs >= 0 ? (cur.timestampMs() - lastSwingEdgeMs) : -1L;
        addBounded(swingEdges, new EventTrack.SwingEdge(
            cur.tick(), cur.timestampMs(), gapTicks, gapMs,
            fromContinuousHold, cur.heldItemId(), cur.pitch(),
            cur.hasCombatTarget(), cur.targetAimHeightFrac(),
            cur.targetYawErrDeg(), cur.targetDist()
        ));
        lastSwingEdgeTick = cur.tick();
        lastSwingEdgeMs = cur.timestampMs();
    }

    private void finalizePendingTp(boolean sneakAfter, int nextTurnDelay) {
        if (pendingTp == null) return;
        EventTrack.TeleportEvent tp = pendingTp;
        if (tp.nextTurnDelayTicks() < 0 && nextTurnDelay >= 0) {
            tp = new EventTrack.TeleportEvent(
                tp.tick(), tp.timestampMs(), tp.dist(), tp.lookDot(),
                tp.sneakTicksBefore(), tp.sneakHeldAtTp(), sneakAfter,
                tp.gapFromPrevTpMs(), tp.pitchBefore(), tp.yawBefore(), nextTurnDelay
            );
        }
        addBounded(teleports, tp);
        pendingTp = null;
    }

    private void updateFishing(TickSample prev, TickSample cur) {
        if (cur.hasFishingHook()) {
            if (!prev.hasFishingHook()) hookSettledTicks = 0;
            if (Math.abs(cur.hookDy()) < 0.05) {
                hookSettledTicks++;
            } else if (hookSettledTicks < 8) {
                hookSettledTicks = 0;
            }
            if (cur.biteArmorStandPresent() && !prevArmorStandPresent) {
                activeBiteTick = cur.tick();
                activeBiteArmorStand = true;
            } else if (hookSettledTicks >= 8 && cur.hookDy() < -0.06) {
                if (activeBiteTick < 0 || (!activeBiteArmorStand && (cur.tick() - activeBiteTick) > 25)) {
                    activeBiteTick = cur.tick();
                    activeBiteArmorStand = false;
                }
            }
        } else {
            hookSettledTicks = 0;
        }
        prevArmorStandPresent = cur.biteArmorStandPresent();

        if (prev.hasFishingHook() && !cur.hasFishingHook()) {
            if (activeBiteTick >= 0) {
                long delta = cur.tick() - activeBiteTick;
                pendingReelReaction = (delta >= 1 && delta <= 25) ? (int) delta : -1;
                pendingReelArmorStand = activeBiteArmorStand;
                pendingReelPitch = cur.pitch();
                lastReelTick = cur.tick();
                activeBiteTick = -1;
                activeBiteArmorStand = false;
            } else {
                lastReelTick = cur.tick();
                pendingReelReaction = -1;
            }
        }

        if (!prev.hasFishingHook() && cur.hasFishingHook()) {
            activeBiteTick = -1;
            activeBiteArmorStand = false;
            hookSettledTicks = 0;
            if (lastReelTick >= 0) {
                long gap = cur.tick() - lastReelTick;
                int recast = (gap >= 1 && gap <= 80) ? (int) gap : -1;
                if (pendingReelReaction > 0 || recast > 0) {
                    addBounded(fishingCycles, new EventTrack.FishingCycle(
                        pendingReelReaction > 0 ? lastReelTick - pendingReelReaction : -1,
                        lastReelTick, cur.tick(), pendingReelReaction, recast,
                        pendingReelArmorStand, pendingReelPitch
                    ));
                }
                lastReelTick = -1;
                pendingReelReaction = -1;
            }
        }
    }

    long lastSneakSeenTick() { return lastSneakSeenTick; }
    long recentOrganicDipTick() { return recentOrganicDipTick; }
    int recentOrganicDipTicks() { return recentOrganicDipTicks; }

    void pruneOld(long cutoffTick) {
        while (!sneakPulses.isEmpty() && sneakPulses.peekFirst().endTick() < cutoffTick) sneakPulses.pollFirst();
        while (!fishingCycles.isEmpty() && fishingCycles.peekFirst().reelTick() < cutoffTick) fishingCycles.pollFirst();
        while (!swingEdges.isEmpty() && swingEdges.peekFirst().tick() < cutoffTick) swingEdges.pollFirst();
        while (!teleports.isEmpty() && teleports.peekFirst().tick() < cutoffTick) teleports.pollFirst();
    }

    List<EventTrack.SneakPulse> sneakPulses() { return new ArrayList<>(sneakPulses); }
    List<EventTrack.SwingEdge> swingEdges() { return new ArrayList<>(swingEdges); }

    List<EventTrack.FishingCycle> fishingCycles() {
        List<EventTrack.FishingCycle> out = new ArrayList<>(fishingCycles.size() + (pendingReelReaction > 0 && lastReelTick >= 0 ? 1 : 0));
        out.addAll(fishingCycles);
        if (pendingReelReaction > 0 && lastReelTick >= 0) {
            out.add(new EventTrack.FishingCycle(
                lastReelTick - pendingReelReaction, lastReelTick, -1L,
                pendingReelReaction, -1, pendingReelArmorStand, pendingReelPitch
            ));
        }
        return out;
    }

    List<EventTrack.TeleportEvent> teleportEvents() {
        List<EventTrack.TeleportEvent> out = new ArrayList<>(teleports.size() + (pendingTp != null ? 1 : 0));
        out.addAll(teleports);
        if (pendingTp != null) out.add(pendingTp);
        return out;
    }

    int count() { return sneakPulses.size() + fishingCycles.size() + swingEdges.size() + teleports.size(); }

    long latestTick() {
        long latest = -1L;
        if (!sneakPulses.isEmpty()) latest = Math.max(latest, sneakPulses.peekLast().endTick());
        if (!fishingCycles.isEmpty()) latest = Math.max(latest, fishingCycles.peekLast().reelTick());
        if (pendingReelReaction > 0 && lastReelTick >= 0) latest = Math.max(latest, lastReelTick);
        if (!swingEdges.isEmpty()) latest = Math.max(latest, swingEdges.peekLast().tick());
        if (!teleports.isEmpty()) latest = Math.max(latest, teleports.peekLast().tick());
        if (pendingTp != null) latest = Math.max(latest, pendingTp.tick());
        return latest;
    }

    private static <T> void addBounded(Deque<T> q, T item) {
        if (q.size() >= MAX_EVENTS) q.pollFirst();
        q.addLast(item);
    }
}
