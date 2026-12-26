package net.macrodetector.telemetry;

public final class GcdLatticeEstimator {
    public static final double MIN_VALID_STEP_DEG = 0.00144;
    public static final double MAX_VALID_STEP_DEG = 0.09216;

    private GcdLatticeEstimator() {
    }

    public static double estimateStep(double[] deltas, double minDelta) {
        double seedA = 0.0;
        double seedB = 0.0;
        for (double d : deltas) {
            double v = Math.abs(d);
            if (v < minDelta) {
                continue;
            }
            if (seedA == 0.0) {
                seedA = v;
            } else {
                seedB = v;
                break;
            }
        }
        if (seedB == 0.0) {
            return seedA;
        }
        double g = approxGcd(seedA, seedB);
        for (int iter = 0; iter < 6 && g > 0.0; iter++) {
            double num = 0.0;
            double den = 0.0;
            boolean usable = true;
            for (double d : deltas) {
                double v = Math.abs(d);
                if (v < minDelta) {
                    continue;
                }
                long k = Math.round(v / g);
                if (k <= 0) {
                    usable = false;
                    break;
                }
                num += k * v;
                den += (double) k * k;
            }
            if (!usable || den <= 0.0) {
                break;
            }
            double next = num / den;
            if (Math.abs(next - g) < 1e-12) {
                g = next;
                break;
            }
            g = next;
        }
        return g;
    }

    private static double approxGcd(double a, double b) {
        double x = Math.max(a, b);
        double y = Math.min(a, b);
        for (int i = 0; i < 24 && y > 0.0004; i++) {
            double r = x - Math.floor(x / y) * y;
            if (r < 0.0002) {
                return y;
            }
            x = y;
            y = r;
        }
        return Math.min(x, y > 0.0004 ? y : x);
    }

    public static double conformity(double[] deltas, double step, double tolerance) {
        if (step <= 0.0) {
            return 0.0;
        }
        int total = 0;
        int matched = 0;
        for (double d : deltas) {
            double v = Math.abs(d);
            if (v < 0.001) {
                continue;
            }
            total++;
            double rem = Math.abs(v - Math.round(v / step) * step);
            if (rem <= tolerance) {
                matched++;
            }
        }
        return total > 0 ? (double) matched / total : 0.0;
    }

    public static double meanResidual(double[] deltas, double step) {
        if (step <= 0.0) {
            return Double.POSITIVE_INFINITY;
        }
        double sum = 0.0;
        int total = 0;
        for (double d : deltas) {
            double v = Math.abs(d);
            if (v < 0.001) {
                continue;
            }
            total++;
            sum += Math.abs(v - Math.round(v / step) * step);
        }
        return total > 0 ? sum / total : Double.POSITIVE_INFINITY;
    }

    public static boolean isValidVanillaStep(double step) {
        return step >= MIN_VALID_STEP_DEG * 0.95 && step <= MAX_VALID_STEP_DEG * 1.05;
    }
}
