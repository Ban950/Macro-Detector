package net.macrodetector.telemetry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import net.macrodetector.model.TickSample;

/**
 * Tracks long-horizon movement invariants: lateral anti-AFK strafe nudges,
 * double-space flight takeoff timing, mid-air velocity reversals, and farming row reversals.
 */
final class MovementEventTracker {
    private static final int MAX_EVENTS = 256;

    private final Deque<EventTrack.StrafeNudge> strafeNudges = new ArrayDeque<>();
    private final Deque<EventTrack.TakeoffEvent> takeoffs = new ArrayDeque<>();
    private final Deque<EventTrack.AirReversalEvent> airReversals = new ArrayDeque<>();
    private final Deque<EventTrack.RowReversalEvent> rowReversals = new ArrayDeque<>();

    private int stationaryTicks = 0;
    private boolean inStrafe = false;
    private long strafeStartTick = -1;
    private int strafeDuration = 0;
    private double strafeLateralSum = 0.0;
    private boolean strafeSneaking = false;
    private long lastStrafeTick = -1;

    private long lastJumpTick = -1;
    private long lastJumpMs = -1;
    private boolean armedForTakeoff = false;

    private int prevAxisSign = 0;
    private long lastRowReversalTick = -100;
    private int rowZeroVelStreak = 0;

    void clear() {
        strafeNudges.clear();
        takeoffs.clear();
        airReversals.clear();
        rowReversals.clear();
        stationaryTicks = 0;
        inStrafe = false;
        lastStrafeTick = -1;
        lastJumpTick = -1;
        armedForTakeoff = false;
        prevAxisSign = 0;
        lastRowReversalTick = -100;
        rowZeroVelStreak = 0;
    }

    void onContinuousNonTeleport(TickSample prev, TickSample cur, ActionEventTracker actions) {
        updateStrafe(cur);
        updateFlightAndAir(prev, cur);
        updateRowReversal(cur, actions);
    }

    void retroTagRowReversalOrganicDip(long tick, int dipTicks) {
        if (rowReversals.isEmpty()) return;
        EventTrack.RowReversalEvent last = rowReversals.peekLast();
        if (!last.hadOrganicSwingDip() && (tick - last.tick()) <= 8) {
            rowReversals.pollLast();
            rowReversals.addLast(new EventTrack.RowReversalEvent(
                last.tick(), last.pauseTicks(), last.hadSneakPulse(), true, dipTicks
            ));
        }
    }

    private void updateStrafe(TickSample cur) {
        double speed = cur.horizontalSpeed();
        if (speed < 0.03) {
            if (inStrafe) {
                if (strafeDuration >= 2 && strafeDuration <= 28 && Math.abs(strafeLateralSum) >= 0.15) {
                    int sign = strafeLateralSum < 0 ? -1 : 1;
                    long gap = lastStrafeTick >= 0 ? (strafeStartTick - lastStrafeTick) : -1L;
                    addBounded(strafeNudges, new EventTrack.StrafeNudge(
                        strafeStartTick, strafeDuration, sign, strafeSneaking, gap
                    ));
                    lastStrafeTick = strafeStartTick;
                }
                inStrafe = false;
                strafeDuration = 0;
                strafeLateralSum = 0.0;
                strafeSneaking = false;
            }
            stationaryTicks++;
        } else {
            double yawRad = Math.toRadians(cur.yaw());
            double fwdX = -Math.sin(yawRad);
            double fwdZ = Math.cos(yawRad);
            double rightX = -Math.cos(yawRad);
            double rightZ = -Math.sin(yawRad);
            double fwdProj = cur.vx() * fwdX + cur.vz() * fwdZ;
            double rightProj = cur.vx() * rightX + cur.vz() * rightZ;
            boolean predominantlyLateral = Math.abs(rightProj) >= 0.04 && Math.abs(rightProj) > Math.abs(fwdProj) * 1.4;

            if (!inStrafe && stationaryTicks >= 15 && predominantlyLateral) {
                inStrafe = true;
                strafeStartTick = cur.tick();
                strafeDuration = 1;
                strafeLateralSum = rightProj;
                strafeSneaking = cur.sneaking();
                stationaryTicks = 0;
            } else if (inStrafe) {
                if (predominantlyLateral) {
                    strafeDuration++;
                    strafeLateralSum += rightProj;
                    if (cur.sneaking()) strafeSneaking = true;
                    if (strafeDuration > 30) inStrafe = false;
                } else {
                    inStrafe = false;
                }
            } else {
                stationaryTicks = 0;
            }
        }
    }

    private void updateFlightAndAir(TickSample prev, TickSample cur) {
        if (prev.onGround() && !cur.onGround() && cur.vy() > 0.25) {
            lastJumpTick = cur.tick();
            lastJumpMs = cur.timestampMs();
            armedForTakeoff = true;
        } else if (armedForTakeoff) {
            long dtTicks = cur.tick() - lastJumpTick;
            if (cur.onGround() || dtTicks > 8) {
                armedForTakeoff = false;
            } else if (dtTicks >= 2 && dtTicks <= 7) {
                double expectedGravityVy = (prev.vy() - 0.08) * 0.98;
                boolean snappedToHover = Math.abs(cur.vy()) <= 0.08 && Math.abs(expectedGravityVy) >= 0.07;
                boolean upwardFlightBoost = cur.vy() > expectedGravityVy + 0.06 && Math.abs(cur.vy()) < 0.35;
                if (snappedToHover || upwardFlightBoost) {
                    addBounded(takeoffs, new EventTrack.TakeoffEvent(cur.tick(), cur.timestampMs() - lastJumpMs, (int) dtTicks));
                    armedForTakeoff = false;
                }
            }
        }

        if (!prev.onGround() && !cur.onGround()) {
            double spPrev = prev.horizontalSpeed();
            double spCur = cur.horizontalSpeed();
            if (spPrev >= 0.14 && spCur >= 0.10) {
                double dot = (prev.vx() * cur.vx() + prev.vz() * cur.vz()) / (spPrev * spCur);
                double yawDelta = Math.abs(TickSample.deltaYaw(prev.yaw(), cur.yaw()));
                if (dot < -0.75 && yawDelta < 15.0) {
                    addBounded(airReversals, new EventTrack.AirReversalEvent(cur.tick(), dot, yawDelta));
                }
            }
        }
    }

    private void updateRowReversal(TickSample cur, ActionEventTracker actions) {
        double ax = Math.abs(cur.vx());
        double az = Math.abs(cur.vz());
        double speed = Math.hypot(ax, az);
        if (speed >= 0.08) {
            boolean pureX = ax >= 0.08 && az <= ax * 0.12;
            boolean pureZ = az >= 0.08 && ax <= az * 0.12;
            if (pureX || pureZ) {
                int curSign = pureX ? (cur.vx() > 0 ? 1 : -1) : (cur.vz() > 0 ? 2 : -2);
                if (prevAxisSign != 0 && curSign == -prevAxisSign && (cur.tick() - lastRowReversalTick) >= 10) {
                    boolean hadSneak = (cur.tick() - actions.lastSneakSeenTick()) <= 8;
                    boolean hadDip = (cur.tick() - actions.recentOrganicDipTick()) <= 10;
                    addBounded(rowReversals, new EventTrack.RowReversalEvent(
                        cur.tick(), rowZeroVelStreak, hadSneak, hadDip,
                        hadDip ? actions.recentOrganicDipTicks() : 0
                    ));
                    lastRowReversalTick = cur.tick();
                }
                prevAxisSign = curSign;
            }
            rowZeroVelStreak = 0;
        } else {
            rowZeroVelStreak++;
        }
    }

    void pruneOld(long cutoffTick) {
        while (!strafeNudges.isEmpty() && strafeNudges.peekFirst().tick() < cutoffTick) strafeNudges.pollFirst();
        while (!takeoffs.isEmpty() && takeoffs.peekFirst().tick() < cutoffTick) takeoffs.pollFirst();
        while (!airReversals.isEmpty() && airReversals.peekFirst().tick() < cutoffTick) airReversals.pollFirst();
        while (!rowReversals.isEmpty() && rowReversals.peekFirst().tick() < cutoffTick) rowReversals.pollFirst();
    }

    List<EventTrack.StrafeNudge> strafeNudges() { return new ArrayList<>(strafeNudges); }
    List<EventTrack.TakeoffEvent> takeoffEvents() { return new ArrayList<>(takeoffs); }
    List<EventTrack.AirReversalEvent> airReversals() { return new ArrayList<>(airReversals); }
    List<EventTrack.RowReversalEvent> rowReversals() { return new ArrayList<>(rowReversals); }

    int count() { return strafeNudges.size() + takeoffs.size() + airReversals.size() + rowReversals.size(); }

    long latestTick() {
        long latest = -1L;
        if (!strafeNudges.isEmpty()) latest = Math.max(latest, strafeNudges.peekLast().tick());
        if (!takeoffs.isEmpty()) latest = Math.max(latest, takeoffs.peekLast().tick());
        if (!airReversals.isEmpty()) latest = Math.max(latest, airReversals.peekLast().tick());
        if (!rowReversals.isEmpty()) latest = Math.max(latest, rowReversals.peekLast().tick());
        return latest;
    }

    private static <T> void addBounded(Deque<T> q, T item) {
        if (q.size() >= MAX_EVENTS) q.pollFirst();
        q.addLast(item);
    }
}
