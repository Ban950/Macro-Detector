package net.macrodetector.model;

public record TickSample(
    long tick,
    long timestampMs,
    double x,
    double y,
    double z,
    double vx,
    double vy,
    double vz,
    float yaw,
    float pitch,
    boolean onGround,
    boolean sneaking,
    boolean sprinting,
    boolean swinging,
    int swingTime,
    boolean swingStart,
    String heldItemId,
    boolean hasFishingHook,
    double hookY,
    double hookDy,
    boolean biteArmorStandPresent,
    boolean hasCombatTarget,
    double targetAimHeightFrac,
    double targetYawErrDeg,
    double targetDist
) {
    /**
     * Convenience constructor when world-auxiliary fields (bite stand, combat target) are absent.
     */
    public TickSample(
        long tick,
        long timestampMs,
        double x,
        double y,
        double z,
        double vx,
        double vy,
        double vz,
        float yaw,
        float pitch,
        boolean onGround,
        boolean sneaking,
        boolean sprinting,
        boolean swinging,
        int swingTime,
        String heldItemId,
        boolean hasFishingHook,
        double hookY,
        double hookDy
    ) {
        this(
            tick, timestampMs, x, y, z, vx, vy, vz, yaw, pitch,
            onGround, sneaking, sprinting, swinging, swingTime, false,
            heldItemId, hasFishingHook, hookY, hookDy,
            false, false, Double.NaN, Double.NaN, Double.NaN
        );
    }

    public double horizontalSpeed() {
        return Math.hypot(this.vx, this.vz);
    }

    public double stepDistanceFrom(TickSample prev) {
        double dx = this.x - prev.x;
        double dy = this.y - prev.y;
        double dz = this.z - prev.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public static float wrapDegrees(float angle) {
        float a = angle % 360.0f;
        if (a >= 180.0f) {
            a -= 360.0f;
        }
        if (a < -180.0f) {
            a += 360.0f;
        }
        return a;
    }

    public static double wrapDegreesDouble(double angle) {
        double a = angle % 360.0;
        if (a >= 180.0) {
            a -= 360.0;
        }
        if (a < -180.0) {
            a += 360.0;
        }
        return a;
    }

    public static float deltaYaw(float from, float to) {
        return wrapDegrees(to - from);
    }

    public static double deltaYawDouble(double from, double to) {
        return wrapDegreesDouble(to - from);
    }
}
