package net.macrodetector.telemetry;

public record TurnSegment(
    long startTick,
    long endTick,
    float startYaw,
    float startPitch,
    float endYaw,
    float endPitch,
    double totalDeltaYaw,
    double totalDeltaPitch,
    double[] yawSteps,
    double[] pitchSteps,
    boolean monotonicYaw,
    boolean monotonicPitch,
    double overshootDeg
) {
    public int lengthTicks() {
        return this.yawSteps.length;
    }

    public double totalAngularDistance() {
        return Math.hypot(this.totalDeltaYaw, this.totalDeltaPitch);
    }

    public double totalL1Distance() {
        return Math.abs(this.totalDeltaYaw) + Math.abs(this.totalDeltaPitch);
    }
}
