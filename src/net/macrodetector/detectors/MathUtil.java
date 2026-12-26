package net.macrodetector.detectors;

import java.util.Arrays;
import java.util.List;
import net.macrodetector.model.TickSample;
import net.macrodetector.provenance.PinnedConstants;

public final class MathUtil {
    private MathUtil() {
    }

    public static double mean(double[] arr) {
        if (arr.length == 0) {
            return 0.0;
        }
        double sum = 0.0;
        for (double v : arr) {
            sum += v;
        }
        return sum / arr.length;
    }

    public static double meanList(List<? extends Number> list) {
        if (list.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (Number n : list) {
            sum += n.doubleValue();
        }
        return sum / list.size();
    }

    public static double median(double[] arr) {
        if (arr.length == 0) {
            return 0.0;
        }
        double[] copy = Arrays.copyOf(arr, arr.length);
        Arrays.sort(copy);
        int mid = copy.length / 2;
        return (copy.length % 2 == 1) ? copy[mid] : 0.5 * (copy[mid - 1] + copy[mid]);
    }

    public static double medianList(List<? extends Number> list) {
        if (list.isEmpty()) {
            return 0.0;
        }
        double[] arr = new double[list.size()];
        for (int i = 0; i < list.size(); i++) {
            arr[i] = list.get(i).doubleValue();
        }
        return median(arr);
    }

    public static double stdDev(double[] arr) {
        if (arr.length < 2) {
            return 0.0;
        }
        double m = mean(arr);
        double sq = 0.0;
        for (double v : arr) {
            double d = v - m;
            sq += d * d;
        }
        return Math.sqrt(sq / arr.length);
    }

    public static double stdDevList(List<? extends Number> list) {
        if (list.size() < 2) {
            return 0.0;
        }
        double m = meanList(list);
        double sq = 0.0;
        for (Number n : list) {
            double d = n.doubleValue() - m;
            sq += d * d;
        }
        return Math.sqrt(sq / list.size());
    }

    public static double coefficientOfVariation(List<? extends Number> list) {
        double m = meanList(list);
        if (Math.abs(m) < 1e-6) {
            return 1.0;
        }
        return stdDevList(list) / Math.abs(m);
    }

    public static double circularMeanDeg(double[] degs) {
        if (degs.length == 0) {
            return 0.0;
        }
        double sumCos = 0.0;
        double sumSin = 0.0;
        for (double d : degs) {
            double r = Math.toRadians(d);
            sumCos += Math.cos(r);
            sumSin += Math.sin(r);
        }
        return Math.toDegrees(Math.atan2(sumSin, sumCos));
    }

    public static double circularStdDevDeg(double[] degs) {
        if (degs.length < 2) {
            return 0.0;
        }
        double mean = circularMeanDeg(degs);
        double sq = 0.0;
        for (double d : degs) {
            double diff = TickSample.deltaYawDouble(mean, d);
            sq += diff * diff;
        }
        return Math.sqrt(sq / degs.length);
    }

    public static double pearson(double[] a, double[] b) {
        int n = Math.min(a.length, b.length);
        if (n < 3) {
            return 0.0;
        }
        double ma = 0.0;
        double mb = 0.0;
        for (int i = 0; i < n; i++) {
            ma += a[i];
            mb += b[i];
        }
        ma /= n;
        mb /= n;
        double num = 0.0;
        double da = 0.0;
        double db = 0.0;
        for (int i = 0; i < n; i++) {
            double xa = a[i] - ma;
            double xb = b[i] - mb;
            num += xa * xb;
            da += xa * xa;
            db += xb * xb;
        }
        double denom = Math.sqrt(da * db);
        if (denom < 1e-9) {
            return 0.0;
        }
        return num / denom;
    }

    public static double motionAcc(double remainingDeg, boolean isYaw, double aof, double aa) {
        double maxAngle = isYaw ? PinnedConstants.PROFILE_A_ROTATION_MAX_SPAN : 90.0;
        double p = 1.0 - clamp(remainingDeg / maxAngle, 0.0, 1.0);
        double clampedMax = clamp(maxAngle, PinnedConstants.PROFILE_A_ROTATION_CLAMP_LO, PinnedConstants.PROFILE_A_ROTATION_CLAMP_HI);
        return aa * (clampedMax / 180.0) * Math.sin(Math.PI * p) - aof * p + PinnedConstants.PROFILE_A_ROTATION_CURVE_OFFSET;
    }

    public static double cardinalYawError(float yaw) {
        double wrapped = ((yaw % 360.0) + 360.0) % 360.0;
        double mod90 = wrapped % 90.0;
        return Math.min(mod90, 90.0 - mod90);
    }

    public static double cardinalOffsetYawError(double yaw, double offsetDeg) {
        double best = 180.0;
        for (int c = -180; c <= 90; c += 90) {
            double target = TickSample.wrapDegreesDouble(c + offsetDeg);
            double err = Math.abs(TickSample.deltaYawDouble(yaw, target));
            if (err < best) {
                best = err;
            }
        }
        return best;
    }

    public static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public static double[] lookVector(float yawDeg, float pitchDeg) {
        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(pitchDeg);
        double cosPitch = Math.cos(pitchRad);
        double lx = -Math.sin(yawRad) * cosPitch;
        double ly = -Math.sin(pitchRad);
        double lz = Math.cos(yawRad) * cosPitch;
        return new double[]{lx, ly, lz};
    }

    public static double estimateGcd(double[] positiveDeltas) {
        double g = 0.0;
        for (double v : positiveDeltas) {
            if (v < 0.008) {
                continue;
            }
            g = (g == 0.0) ? v : approxGcd(g, v);
        }
        return g;
    }

    private static double approxGcd(double a, double b) {
        double x = Math.max(a, b);
        double y = Math.min(a, b);
        for (int i = 0; i < 20 && y > 0.004; i++) {
            double r = x % y;
            x = y;
            y = r;
        }
        return x;
    }

    public static double minecraftGcdConformity(double[] positiveDeltas) {
        double g = estimateGcd(positiveDeltas);

        if (g < 0.008 || g > 1.05) {
            return 0.0;
        }
        int total = 0;
        int matched = 0;
        for (double v : positiveDeltas) {
            if (v < 0.008) {
                continue;
            }
            total++;
            double nearest = Math.round(v / g) * g;
            if (Math.abs(v - nearest) <= Math.max(0.005, g * 0.06)) {
                matched++;
            }
        }
        return total > 0 ? (double) matched / total : 0.0;
    }

    public static double ksUniformStat(List<? extends Number> values, double minBound, double maxBound) {
        int n = values.size();
        if (n < 3 || maxBound <= minBound) {
            return 1.0;
        }
        double[] sorted = new double[n];
        for (int i = 0; i < n; i++) {
            sorted[i] = values.get(i).doubleValue();
        }
        Arrays.sort(sorted);
        double range = maxBound - minBound;
        double maxD = 0.0;
        for (int i = 0; i < n; i++) {
            double cdf = clamp((sorted[i] - minBound) / range, 0.0, 1.0);
            double empHi = (double) (i + 1) / n;
            double empLo = (double) i / n;
            double d = Math.max(Math.abs(empHi - cdf), Math.abs(cdf - empLo));
            if (d > maxD) {
                maxD = d;
            }
        }
        return maxD;
    }
}
