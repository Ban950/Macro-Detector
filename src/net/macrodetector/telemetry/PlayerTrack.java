package net.macrodetector.telemetry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.macrodetector.model.TickSample;

public final class PlayerTrack {
    public static final int DEFAULT_CAPACITY = 600; // 30 seconds high-frequency ring buffer at 20 TPS

    private final UUID uuid;
    private String playerName;
    private final TickSample[] ring;
    private final EventTrack eventTrack = new EventTrack();
    private int head;
    private int count;
    private long lastSeenTick;
    private long lastAlertTick = Long.MIN_VALUE;

    public PlayerTrack(UUID uuid, String playerName, int capacity) {
        this.uuid = uuid;
        this.playerName = playerName;
        this.ring = new TickSample[Math.max(60, capacity)];
    }

    public PlayerTrack(UUID uuid, String playerName) {
        this(uuid, playerName, DEFAULT_CAPACITY);
    }

    public UUID uuid() {
        return this.uuid;
    }

    public String playerName() {
        return this.playerName;
    }

    public void setPlayerName(String playerName) {
        this.playerName = playerName;
    }

    public long lastSeenTick() {
        return this.lastSeenTick;
    }

    public long lastAlertTick() {
        return this.lastAlertTick;
    }

    public void markAlerted(long tick) {
        this.lastAlertTick = tick;
    }

    public int size() {
        return this.count;
    }

    public EventTrack eventTrack() {
        return this.eventTrack;
    }

    public void clear() {
        this.head = 0;
        this.count = 0;
        this.eventTrack.clear();
    }

    public void add(TickSample sample) {
        TickSample prev = latest();
        this.ring[this.head] = sample;
        this.head = (this.head + 1) % this.ring.length;
        if (this.count < this.ring.length) {
            this.count++;
        }
        this.lastSeenTick = sample.tick();
        this.eventTrack.onSample(prev, sample, isNetworkQuantized());
    }

    public TickSample get(int chronologicalIndex) {
        if (chronologicalIndex < 0 || chronologicalIndex >= this.count) {
            throw new IndexOutOfBoundsException(chronologicalIndex);
        }
        int start = (this.head - this.count + this.ring.length) % this.ring.length;
        return this.ring[(start + chronologicalIndex) % this.ring.length];
    }

    public TickSample latest() {
        if (this.count == 0) {
            return null;
        }
        return this.ring[(this.head - 1 + this.ring.length) % this.ring.length];
    }

    public List<TickSample> snapshot() {
        List<TickSample> list = new ArrayList<>(this.count);
        for (int i = 0; i < this.count; i++) {
            list.add(get(i));
        }
        return list;
    }

    /**
     * Remote players in Minecraft transmit yaw/pitch over the network quantized
     * to 360 / 256 = 1.40625 degrees per byte in standard movement/rotate-head packets.
     * With the MC 26.2 InterpolationHandler + LivingEntityAccessor Mixin reading raw
     * un-lerped server angles, remote deltas and absolute values sit cleanly on 1.40625 deg steps.
     */
    public boolean isNetworkQuantized() {
        if (this.count < 8) {
            return true;
        }
        final double step = 360.0 / 256.0; // 1.40625 deg
        int checked = 0;
        int quantized = 0;
        for (int i = 1; i < this.count; i++) {
            TickSample prev = get(i - 1);
            TickSample cur = get(i);
            double dy = Math.abs(TickSample.deltaYaw(prev.yaw(), cur.yaw()));
            double dp = Math.abs(cur.pitch() - prev.pitch());
            if (dy > 0.05) {
                checked++;
                double rem = Math.abs(dy - Math.round(dy / step) * step);
                if (rem < 0.025) {
                    quantized++;
                }
            }
            if (dp > 0.05) {
                checked++;
                double rem = Math.abs(dp - Math.round(dp / step) * step);
                if (rem < 0.025) {
                    quantized++;
                }
            }
            if (checked >= 40) {
                break;
            }
        }
        if (checked >= 4) {
            return ((double) quantized / checked) >= 0.82;
        }
        // Fallback: check absolute angles if player rarely rotates
        int absChecked = 0;
        int absQuantized = 0;
        int stride = Math.max(1, this.count / 20);
        for (int i = 0; i < this.count; i += stride) {
            TickSample s = get(i);
            double ry = Math.abs(s.yaw() - Math.round(s.yaw() / step) * step);
            double rp = Math.abs(s.pitch() - Math.round(s.pitch() / step) * step);
            absChecked += 2;
            if (ry < 0.025) absQuantized++;
            if (rp < 0.025) absQuantized++;
        }
        return absChecked > 0 && ((double) absQuantized / absChecked) >= 0.85;
    }

    /**
     * Segments continuous multi-tick head turns out of the 600-tick ring buffer.
     */
    public List<TurnSegment> extractTurnSegments(double minStepDeg, double minTotalDeg, int minTicks) {
        List<TurnSegment> segments = new ArrayList<>();
        if (this.count < minTicks + 2) {
            return segments;
        }

        List<Double> curYawSteps = new ArrayList<>();
        List<Double> curPitchSteps = new ArrayList<>();
        int startIdx = -1;
        int idleGap = 0;

        for (int i = 1; i < this.count; i++) {
            TickSample prev = get(i - 1);
            TickSample cur = get(i);
            if (cur.tick() - prev.tick() > 2) {
                flushSegment(segments, startIdx, i - 1, curYawSteps, curPitchSteps, minTotalDeg, minTicks);
                startIdx = -1;
                curYawSteps.clear();
                curPitchSteps.clear();
                idleGap = 0;
                continue;
            }

            double dy = TickSample.deltaYaw(prev.yaw(), cur.yaw());
            double dp = cur.pitch() - prev.pitch();
            double mag = Math.hypot(dy, dp);

            if (mag >= minStepDeg) {
                if (startIdx < 0) {
                    startIdx = i - 1;
                } else if (idleGap == 1 && !curYawSteps.isEmpty()) {
                    double prevY = curYawSteps.get(curYawSteps.size() - 1);
                    double prevP = curPitchSteps.get(curPitchSteps.size() - 1);
                    boolean sameY = Math.abs(prevY) < 0.25 || (prevY * dy >= 0.0);
                    boolean sameP = Math.abs(prevP) < 0.25 || (prevP * dp >= 0.0);
                    if (sameY && sameP) {
                        curYawSteps.add(dy * 0.5);
                        curPitchSteps.add(dp * 0.5);
                        curYawSteps.add(dy * 0.5);
                        curPitchSteps.add(dp * 0.5);
                        idleGap = 0;
                        continue;
                    }
                }
                curYawSteps.add(dy);
                curPitchSteps.add(dp);
                idleGap = 0;
            } else if (startIdx >= 0) {
                idleGap++;
                if (idleGap >= 2) {
                    flushSegment(segments, startIdx, i - idleGap, curYawSteps, curPitchSteps, minTotalDeg, minTicks);
                    startIdx = -1;
                    curYawSteps.clear();
                    curPitchSteps.clear();
                    idleGap = 0;
                }
            }
        }

        if (startIdx >= 0) {
            flushSegment(segments, startIdx, this.count - 1, curYawSteps, curPitchSteps, minTotalDeg, minTicks);
        }
        return segments;
    }

    private void flushSegment(
        List<TurnSegment> out,
        int startIdx,
        int endIdx,
        List<Double> yawStepsList,
        List<Double> pitchStepsList,
        double minTotalDeg,
        int minTicks
    ) {
        int n = yawStepsList.size();
        if (startIdx < 0 || n < minTicks) {
            return;
        }
        double[] ys = new double[n];
        double[] ps = new double[n];
        double sumY = 0.0;
        double sumP = 0.0;
        for (int i = 0; i < n; i++) {
            ys[i] = yawStepsList.get(i);
            ps[i] = pitchStepsList.get(i);
            sumY += ys[i];
            sumP += ps[i];
        }
        if (Math.hypot(sumY, sumP) < minTotalDeg) {
            return;
        }

        int yawDir = sumY >= 0 ? 1 : -1;
        int pitchDir = sumP >= 0 ? 1 : -1;
        boolean monoY = true;
        boolean monoP = true;
        for (int i = 0; i < n; i++) {
            if (Math.abs(ys[i]) > 0.35 && (ys[i] * yawDir) < -0.25) {
                monoY = false;
            }
            if (Math.abs(ps[i]) > 0.35 && (ps[i] * pitchDir) < -0.25) {
                monoP = false;
            }
        }

        double overshoot = 0.0;
        int checkEnd = Math.min(this.count - 1, endIdx + 4);
        TickSample settled = get(endIdx);
        for (int j = endIdx + 1; j <= checkEnd; j++) {
            TickSample after = get(j);
            double revY = TickSample.deltaYaw(settled.yaw(), after.yaw()) * (-yawDir);
            double revP = (after.pitch() - settled.pitch()) * (-pitchDir);
            if (revY > 0.0) {
                overshoot = Math.max(overshoot, revY);
            }
            if (revP > 0.0) {
                overshoot = Math.max(overshoot, revP);
            }
        }

        TickSample s0 = get(startIdx);
        TickSample s1 = get(endIdx);
        out.add(new TurnSegment(
            s0.tick(),
            s1.tick(),
            s0.yaw(),
            s0.pitch(),
            s1.yaw(),
            s1.pitch(),
            sumY,
            sumP,
            ys,
            ps,
            monoY,
            monoP,
            overshoot
        ));
    }
}
