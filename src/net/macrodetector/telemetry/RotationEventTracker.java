package net.macrodetector.telemetry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import net.macrodetector.detectors.MathUtil;
import net.macrodetector.model.TickSample;

/**
 * Tracks long-horizon rotation events: multi-tick turns (with 1-tick packet-drop healing),
 * post-turn overshoot, periodic micro-wiggles, slow 2-stage realignments, and post-teleport box jitter.
 */
final class RotationEventTracker {
    private static final int MAX_EVENTS = 256;

    private final Deque<EventTrack.TurnSummary> turns = new ArrayDeque<>();
    private final Deque<EventTrack.WiggleEvent> wiggles = new ArrayDeque<>();
    private final Deque<EventTrack.RealignmentEvent> realignments = new ArrayDeque<>();
    private final Deque<EventTrack.PostTpJitterEvent> postTpJitters = new ArrayDeque<>();

    private boolean inTurn = false;
    private long turnStartTick = -1;
    private final List<Double> turnYawSteps = new ArrayList<>();
    private final List<Double> turnPitchSteps = new ArrayList<>();
    private int turnIdleGap = 0;

    private long pendingOvershootEndTick = -1;
    private float pendingSettledYaw;
    private float pendingSettledPitch;
    private int pendingYawDir;
    private int pendingPitchDir;
    private double pendingOvershootDeg;
    private EventTrack.TurnSummary pendingTurnBase;

    private int stillPlateauTicks = 0;
    private boolean inWiggle = false;
    private long wiggleStartTick = -1;
    private int wigglePlateauBefore = 0;
    private double wiggleAccDy = 0.0;
    private double wiggleAccDp = 0.0;
    private double wigglePathMag = 0.0;
    private int wiggleTicks = 0;

    private boolean hasSlowStage1 = false;
    private long slowStage1EndTick = -1;
    private double slowStage1AvgSpeed = 0.0;

    private long lastTeleportTick = -100;
    private final List<Long> postTpStepTicks = new ArrayList<>();
    private final List<Double> postTpStepMaxAxis = new ArrayList<>();
    private boolean inPostTpStep = false;
    private double postTpStepDy = 0.0;
    private double postTpStepDp = 0.0;
    private long postTpStepStartTick = -1;

    void clear() {
        turns.clear();
        wiggles.clear();
        realignments.clear();
        postTpJitters.clear();
        inTurn = false;
        turnYawSteps.clear();
        turnPitchSteps.clear();
        turnIdleGap = 0;
        pendingTurnBase = null;
        stillPlateauTicks = 0;
        inWiggle = false;
        wigglePathMag = 0.0;
        hasSlowStage1 = false;
        lastTeleportTick = -100;
        postTpStepTicks.clear();
        postTpStepMaxAxis.clear();
        inPostTpStep = false;
    }

    void onTeleport(long tick) {
        flushPostTpJitter();
        lastTeleportTick = tick;
        postTpStepTicks.clear();
        postTpStepMaxAxis.clear();
        inPostTpStep = false;
    }

    void onGap(TickSample prev, boolean quantized) {
        flushActiveTurn(prev, quantized);
        inWiggle = false;
        stillPlateauTicks = 0;
    }

    void onContinuousSample(TickSample prev, TickSample cur, boolean quantized) {
        double dy = TickSample.deltaYaw(prev.yaw(), cur.yaw());
        double dp = cur.pitch() - prev.pitch();
        double mag = Math.hypot(dy, dp);

        updatePendingOvershoot(cur);
        updateTurn(prev, cur, dy, dp, mag, quantized);
        updateWiggleAndRealignment(cur, dy, dp, mag);
        updatePostTpJitter(cur, dy, dp, mag);
    }

    private void updatePendingOvershoot(TickSample cur) {
        if (pendingTurnBase == null) return;
        long dt = cur.tick() - pendingOvershootEndTick;
        if (dt >= 1 && dt <= 4) {
            double revY = TickSample.deltaYaw(pendingSettledYaw, cur.yaw()) * (-pendingYawDir);
            double revP = (cur.pitch() - pendingSettledPitch) * (-pendingPitchDir);
            if (revY > 0.0) pendingOvershootDeg = Math.max(pendingOvershootDeg, revY);
            if (revP > 0.0) pendingOvershootDeg = Math.max(pendingOvershootDeg, revP);
        }
        if (dt >= 4) {
            addBounded(turns, withOvershoot(pendingTurnBase, pendingOvershootDeg));
            pendingTurnBase = null;
        }
    }

    private void updateTurn(TickSample prev, TickSample cur, double dy, double dp, double mag, boolean quantized) {
        if (mag >= 0.35) {
            if (!inTurn) {
                inTurn = true;
                turnStartTick = prev.tick();
                turnYawSteps.clear();
                turnPitchSteps.clear();
            } else if (turnIdleGap == 1 && !turnYawSteps.isEmpty()) {
                double prevY = turnYawSteps.get(turnYawSteps.size() - 1);
                double prevP = turnPitchSteps.get(turnPitchSteps.size() - 1);
                boolean sameY = Math.abs(prevY) < 0.25 || (prevY * dy >= 0.0);
                boolean sameP = Math.abs(prevP) < 0.25 || (prevP * dp >= 0.0);
                if (sameY && sameP) {
                    turnYawSteps.add(dy * 0.5);
                    turnPitchSteps.add(dp * 0.5);
                    turnYawSteps.add(dy * 0.5);
                    turnPitchSteps.add(dp * 0.5);
                    turnIdleGap = 0;
                    return;
                }
            }
            turnYawSteps.add(dy);
            turnPitchSteps.add(dp);
            turnIdleGap = 0;
        } else if (inTurn) {
            turnIdleGap++;
            if (turnIdleGap >= 2) {
                flushActiveTurn(prev, quantized);
            }
        }
    }

    private void flushActiveTurn(TickSample settled, boolean quantized) {
        if (!inTurn) return;
        int n = turnYawSteps.size();
        if (n >= 4 && settled != null) {
            double[] ys = new double[n];
            double[] ps = new double[n];
            double sumY = 0.0, sumP = 0.0;
            for (int i = 0; i < n; i++) {
                ys[i] = turnYawSteps.get(i);
                ps[i] = turnPitchSteps.get(i);
                sumY += ys[i];
                sumP += ps[i];
            }
            if (Math.hypot(sumY, sumP) >= 12.0) {
                EventTrack.TurnSummary base = TurnAnalyzer.analyzeTurn(
                    turnStartTick, settled.tick() - Math.max(0, turnIdleGap - 1),
                    ys, ps, sumY, sumP, quantized
                );
                if (pendingTurnBase != null) addBounded(turns, pendingTurnBase);
                pendingTurnBase = base;
                pendingOvershootEndTick = base.endTick();
                pendingSettledYaw = settled.yaw();
                pendingSettledPitch = settled.pitch();
                pendingYawDir = sumY >= 0 ? 1 : -1;
                pendingPitchDir = sumP >= 0 ? 1 : -1;
                pendingOvershootDeg = 0.0;
            }
        }
        inTurn = false;
        turnYawSteps.clear();
        turnPitchSteps.clear();
        turnIdleGap = 0;
    }

    private void updateWiggleAndRealignment(TickSample cur, double dy, double dp, double mag) {
        if (mag < 0.04) {
            if (inWiggle) {
                double totalMag = Math.hypot(wiggleAccDy, wiggleAccDp);
                double avgSpeed = wiggleTicks > 0 ? totalMag / wiggleTicks : 0.0;
                if (wigglePlateauBefore >= 12 && totalMag >= 0.08 && totalMag <= 8.5 && wiggleTicks <= 8) {
                    addBounded(wiggles, new EventTrack.WiggleEvent(
                        wiggleStartTick, cur.tick() - 1, wigglePlateauBefore,
                        wiggleAccDy, wiggleAccDp, wiggleTicks, cur.pitch(), cur.hasFishingHook()
                    ));
                }
                double straightness = wigglePathMag > 1e-6 ? (totalMag / wigglePathMag) : 0.0;
                boolean monotonicSlowSlide = !cur.hasFishingHook()
                    && straightness >= 0.96 && avgSpeed >= 0.06 && avgSpeed <= 1.38;
                if (monotonicSlowSlide && totalMag <= 18.0) {
                    if (hasSlowStage1) {
                        long pause = wiggleStartTick - slowStage1EndTick;
                        if (pause >= 7 && pause <= 16 && wiggleTicks >= 2 && totalMag >= 0.35 && totalMag <= 3.2) {
                            addBounded(realignments, new EventTrack.RealignmentEvent(
                                cur.tick(), (int) pause, slowStage1AvgSpeed, totalMag, avgSpeed
                            ));
                            hasSlowStage1 = false;
                        } else if (wiggleTicks >= 4 && totalMag >= 1.8) {
                            slowStage1EndTick = cur.tick() - 1;
                            slowStage1AvgSpeed = avgSpeed;
                        } else {
                            hasSlowStage1 = false;
                        }
                    } else if (wiggleTicks >= 4 && totalMag >= 1.8) {
                        hasSlowStage1 = true;
                        slowStage1EndTick = cur.tick() - 1;
                        slowStage1AvgSpeed = avgSpeed;
                    }
                } else if (totalMag > 18.0) {
                    hasSlowStage1 = false;
                }
                resetWiggle();
            }
            stillPlateauTicks++;
            if (hasSlowStage1 && (cur.tick() - slowStage1EndTick) > 20) hasSlowStage1 = false;
        } else {
            if (!inWiggle) {
                inWiggle = true;
                wiggleStartTick = cur.tick();
                wigglePlateauBefore = stillPlateauTicks;
                stillPlateauTicks = 0;
                wiggleAccDy = 0.0;
                wiggleAccDp = 0.0;
                wigglePathMag = 0.0;
                wiggleTicks = 0;
            }
            wiggleAccDy += dy;
            wiggleAccDp += dp;
            wigglePathMag += mag;
            wiggleTicks++;
            if (Math.hypot(wiggleAccDy, wiggleAccDp) > 20.0) {
                hasSlowStage1 = false;
                resetWiggle();
            }
        }
    }

    private void resetWiggle() {
        inWiggle = false;
        wiggleAccDy = 0.0;
        wiggleAccDp = 0.0;
        wigglePathMag = 0.0;
        wiggleTicks = 0;
    }

    private void updatePostTpJitter(TickSample cur, double dy, double dp, double mag) {
        long sinceTp = cur.tick() - lastTeleportTick;
        if (sinceTp < 1 || sinceTp > 70) {
            if (!postTpStepTicks.isEmpty()) flushPostTpJitter();
            return;
        }
        if (mag >= 0.5) {
            if (!inPostTpStep) {
                inPostTpStep = true;
                postTpStepStartTick = cur.tick();
                postTpStepDy = 0.0;
                postTpStepDp = 0.0;
            }
            postTpStepDy += dy;
            postTpStepDp += dp;
        } else if (inPostTpStep) {
            double maxAxis = Math.max(Math.abs(postTpStepDy), Math.abs(postTpStepDp));
            if (maxAxis >= 0.8 && maxAxis <= 9.5) {
                postTpStepTicks.add(postTpStepStartTick);
                postTpStepMaxAxis.add(maxAxis);
            }
            inPostTpStep = false;
        }
    }

    private void flushPostTpJitter() {
        if (inPostTpStep) {
            double maxAxis = Math.max(Math.abs(postTpStepDy), Math.abs(postTpStepDp));
            if (maxAxis >= 0.8 && maxAxis <= 9.5) {
                postTpStepTicks.add(postTpStepStartTick);
                postTpStepMaxAxis.add(maxAxis);
            }
            inPostTpStep = false;
        }
        EventTrack.PostTpJitterEvent ev = buildPendingPostTpJitter();
        if (ev != null) addBounded(postTpJitters, ev);
        postTpStepTicks.clear();
        postTpStepMaxAxis.clear();
    }

    private EventTrack.PostTpJitterEvent buildPendingPostTpJitter() {
        if (postTpStepTicks.size() < 3) return null;
        List<Long> intervals = new ArrayList<>();
        for (int i = 1; i < postTpStepTicks.size(); i++) {
            long gap = postTpStepTicks.get(i) - postTpStepTicks.get(i - 1);
            if (gap >= 3 && gap <= 14) intervals.add(gap);
        }
        if (intervals.size() < 2) return null;
        double subMax = 0.0;
        for (int i = 1; i < postTpStepMaxAxis.size(); i++) {
            subMax = Math.max(subMax, postTpStepMaxAxis.get(i));
        }
        return new EventTrack.PostTpJitterEvent(
            lastTeleportTick, postTpStepTicks.size(),
            MathUtil.meanList(intervals), MathUtil.coefficientOfVariation(intervals),
            postTpStepMaxAxis.get(0), subMax
        );
    }

    void pruneOld(long cutoffTick) {
        while (!turns.isEmpty() && turns.peekFirst().endTick() < cutoffTick) turns.pollFirst();
        while (!wiggles.isEmpty() && wiggles.peekFirst().endTick() < cutoffTick) wiggles.pollFirst();
        while (!realignments.isEmpty() && realignments.peekFirst().tick() < cutoffTick) realignments.pollFirst();
        while (!postTpJitters.isEmpty() && postTpJitters.peekFirst().teleportTick() < cutoffTick) postTpJitters.pollFirst();
    }

    List<EventTrack.TurnSummary> turnSummaries() {
        List<EventTrack.TurnSummary> out = new ArrayList<>(turns.size() + (pendingTurnBase != null ? 1 : 0));
        out.addAll(turns);
        if (pendingTurnBase != null) out.add(withOvershoot(pendingTurnBase, pendingOvershootDeg));
        return out;
    }

    List<EventTrack.WiggleEvent> wiggleEvents() { return new ArrayList<>(wiggles); }
    List<EventTrack.RealignmentEvent> realignmentEvents() { return new ArrayList<>(realignments); }

    List<EventTrack.PostTpJitterEvent> postTpJitters() {
        List<EventTrack.PostTpJitterEvent> out = new ArrayList<>(postTpJitters);
        EventTrack.PostTpJitterEvent active = buildPendingPostTpJitter();
        if (active != null) out.add(active);
        return out;
    }

    int count() { return turns.size() + wiggles.size() + realignments.size() + postTpJitters.size(); }

    long latestTick() {
        long latest = -1L;
        if (!turns.isEmpty()) latest = Math.max(latest, turns.peekLast().endTick());
        if (pendingTurnBase != null) latest = Math.max(latest, pendingTurnBase.endTick());
        if (!wiggles.isEmpty()) latest = Math.max(latest, wiggles.peekLast().endTick());
        if (!realignments.isEmpty()) latest = Math.max(latest, realignments.peekLast().tick());
        if (!postTpJitters.isEmpty()) latest = Math.max(latest, postTpJitters.peekLast().teleportTick());
        return latest;
    }

    private static EventTrack.TurnSummary withOvershoot(EventTrack.TurnSummary base, double overshoot) {
        return new EventTrack.TurnSummary(
            base.startTick(), base.endTick(), base.lengthTicks(),
            base.totalDeltaYaw(), base.totalDeltaPitch(), base.bestProfileIdx(),
            base.interiorCorr(), base.interiorFitErr(), base.dualAxisRatioErr(),
            base.kSessionEstimate(), base.monotonic(), overshoot,
            base.startSpeedRatio(), base.gcdConformity()
        );
    }

    private static <T> void addBounded(Deque<T> q, T item) {
        if (q.size() >= MAX_EVENTS) q.pollFirst();
        q.addLast(item);
    }
}
