package net.macrodetector.telemetry;

import java.util.List;
import net.macrodetector.model.TickSample;

/**
 * Rolling long-horizon (10-minute / 12,000-tick) behavioral event coordinator attached to each PlayerTrack.
 * Delegates tracking to focused RotationEventTracker, ActionEventTracker, and MovementEventTracker modules.
 */
public final class EventTrack {
    public static final long MAX_HORIZON_TICKS = 12_000L;

    public record TurnSummary(
        long startTick,
        long endTick,
        int lengthTicks,
        double totalDeltaYaw,
        double totalDeltaPitch,
        int bestProfileIdx,
        double interiorCorr,
        double interiorFitErr,
        double dualAxisRatioErr,
        double kSessionEstimate,
        boolean monotonic,
        double overshootDeg,
        double startSpeedRatio,
        double gcdConformity
    ) {}

    public record WiggleEvent(
        long startTick,
        long endTick,
        int plateauTicksBefore,
        double deltaYaw,
        double deltaPitch,
        int durationTicks,
        float endPitch,
        boolean hasFishingHook
    ) {}

    public record SneakPulse(
        long startTick,
        long endTick,
        int durationTicks,
        long gapFromPrevStartTicks,
        boolean hadTeleportDuringSneak
    ) {}

    public record FishingCycle(
        long biteTick,
        long reelTick,
        long recastTick,
        int reactionTicks,
        int recastTicks,
        boolean usedArmorStand,
        float pitchAtReel
    ) {}

    public record SwingEdge(
        long tick,
        long timestampMs,
        int gapTicks,
        long gapMs,
        boolean fromContinuousHold,
        String heldItemId,
        float pitch,
        boolean hasCombatTarget,
        double targetAimHeightFrac,
        double targetYawErrDeg,
        double targetDist
    ) {}

    public record TeleportEvent(
        long tick,
        long timestampMs,
        double dist,
        double lookDot,
        int sneakTicksBefore,
        boolean sneakHeldAtTp,
        boolean sneakHeldAfter,
        long gapFromPrevTpMs,
        float pitchBefore,
        float yawBefore,
        int nextTurnDelayTicks
    ) {}

    public record StrafeNudge(
        long tick,
        int durationTicks,
        int lateralSign,
        boolean sneaking,
        long gapFromPrevTicks
    ) {}

    public record TakeoffEvent(long tick, long delayMs, int delayTicks) {}

    public record AirReversalEvent(long tick, double velocityDot, double yawDeltaDeg) {}

    public record RealignmentEvent(
        long tick,
        int pauseTicks,
        double stage1AvgSpeed,
        double stage2TotalDeg,
        double stage2AvgSpeed
    ) {}

    public record RowReversalEvent(
        long tick,
        int pauseTicks,
        boolean hadSneakPulse,
        boolean hadOrganicSwingDip,
        int organicDipTicks
    ) {}

    public record PostTpJitterEvent(
        long teleportTick,
        int stepCount,
        double avgIntervalTicks,
        double intervalCv,
        double firstStepMaxAxis,
        double subsequentMaxAxis
    ) {}

    private final RotationEventTracker rotation = new RotationEventTracker();
    private final ActionEventTracker actions = new ActionEventTracker();
    private final MovementEventTracker movement = new MovementEventTracker();

    public void clear() {
        rotation.clear();
        actions.clear();
        movement.clear();
    }

    public void onSample(TickSample prev, TickSample cur, boolean quantized) {
        if (cur == null) return;
        if (prev == null) {
            actions.onFirstSample(cur);
            return;
        }

        long tickGap = cur.tick() - prev.tick();
        boolean continuous = tickGap >= 1 && tickGap <= 2;

        boolean teleported = actions.onSample(prev, cur, continuous, movement);
        if (teleported) {
            rotation.onTeleport(cur.tick());
        }

        if (continuous) {
            rotation.onContinuousSample(prev, cur, quantized);
        } else {
            rotation.onGap(prev, quantized);
        }

        if (continuous && !teleported) {
            movement.onContinuousNonTeleport(prev, cur, actions);
        }

        if (cur.tick() % 40 == 0) {
            long cutoff = cur.tick() - MAX_HORIZON_TICKS;
            rotation.pruneOld(cutoff);
            actions.pruneOld(cutoff);
            movement.pruneOld(cutoff);
        }
    }

    public static TurnSummary analyzeTurn(
        long startTick,
        long endTick,
        double[] ys,
        double[] ps,
        double sumY,
        double sumP,
        boolean quantized
    ) {
        return TurnAnalyzer.analyzeTurn(startTick, endTick, ys, ps, sumY, sumP, quantized);
    }

    public List<TurnSummary> turnSummaries() { return rotation.turnSummaries(); }
    public List<WiggleEvent> wiggleEvents() { return rotation.wiggleEvents(); }
    public List<RealignmentEvent> realignmentEvents() { return rotation.realignmentEvents(); }
    public List<PostTpJitterEvent> postTpJitters() { return rotation.postTpJitters(); }

    public List<SneakPulse> sneakPulses() { return actions.sneakPulses(); }
    public List<FishingCycle> fishingCycles() { return actions.fishingCycles(); }
    public List<SwingEdge> swingEdges() { return actions.swingEdges(); }
    public List<TeleportEvent> teleportEvents() { return actions.teleportEvents(); }

    public List<StrafeNudge> strafeNudges() { return movement.strafeNudges(); }
    public List<TakeoffEvent> takeoffEvents() { return movement.takeoffEvents(); }
    public List<AirReversalEvent> airReversals() { return movement.airReversals(); }
    public List<RowReversalEvent> rowReversals() { return movement.rowReversals(); }

    public int totalEventsRecorded() {
        return rotation.count() + actions.count() + movement.count();
    }

    public long latestEventTick() {
        return Math.max(rotation.latestTick(), Math.max(actions.latestTick(), movement.latestTick()));
    }
}
