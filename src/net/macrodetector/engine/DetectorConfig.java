package net.macrodetector.engine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DetectorConfig {
    private static final Pattern KV_PATTERN = Pattern.compile(
        "\"([a-zA-Z0-9_]+)\"\\s*:\\s*(?:\"([^\"]*)\"|(-?[0-9]+(?:\\.[0-9]+)?|true|false|null))"
    );

    public boolean enabled = true;
    public boolean hudEnabled = true;
    public boolean espEnabled = true;
    public boolean tracerEnabled = true;
    public boolean chatAlertsEnabled = true;
    public boolean trackSelf = false;
    public boolean ignoreNpcs = true;
    public boolean debugMode = false;
    public int hudCorner = 0; // 0=Top-Left, 1=Top-Right, 2=Bottom-Left, 3=Bottom-Right
    public String watchedPlayer = "";

    public double alertThreshold = 65.0;
    public double hudDisplayThreshold = 40.0;
    public int alertCooldownTicks = 200; // 10 seconds
    public int evaluationIntervalTicks = 10; // 0.5 seconds
    public int staleTrackExpiryTicks = 400; // 20 seconds
    public double maxTrackRangeBlocks = 96.0;

    // Temporal score decay: full weight up to 4 min (4800t), smoothly decaying down to 0.25 at 10 min (12000t)
    public long decayFullWeightTicks = 4800L;
    public long decayMaxHorizonTicks = 12000L;

    // Kinematic source-derived calibration constants (RotationController, MouseWiggleController, YawRealignFailsafe)
    public double kinematicCardinalYawToleranceDeg = 1.5;
    public double kinematicCurveCorrelationMin = 0.80;
    public double kinematicMaxSpeedPerTickDeg = 48.0;

    // Heuristic profile calibration constants (heuristic until Heuristic source/JAR is provided)
    public double heuristicBezierCorrelationMin = 0.85;
    public int heuristicTurnDurationMinTicks = 4;
    public int heuristicTurnDurationMaxTicks = 12;
    public double heuristicVeinHopMaxCv = 0.20;
    public int heuristicEtherwarpToMineMaxTicks = 4;

    public void save(Path file) throws IOException {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        String json = toJson();
        Files.writeString(file, json, StandardCharsets.UTF_8);
    }

    public boolean load(Path file) throws IOException {
        if (!Files.exists(file)) {
            return false;
        }
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        applyJson(raw);
        return true;
    }

    public String toJson() {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        appendBool(sb, "enabled", enabled, true);
        appendBool(sb, "hudEnabled", hudEnabled, true);
        appendBool(sb, "espEnabled", espEnabled, true);
        appendBool(sb, "tracerEnabled", tracerEnabled, true);
        appendBool(sb, "chatAlertsEnabled", chatAlertsEnabled, true);
        appendBool(sb, "trackSelf", trackSelf, true);
        appendBool(sb, "ignoreNpcs", ignoreNpcs, true);
        appendBool(sb, "debugMode", debugMode, true);
        appendInt(sb, "hudCorner", hudCorner, true);
        appendStr(sb, "watchedPlayer", watchedPlayer == null ? "" : watchedPlayer, true);
        appendDouble(sb, "alertThreshold", alertThreshold, true);
        appendDouble(sb, "hudDisplayThreshold", hudDisplayThreshold, true);
        appendInt(sb, "alertCooldownTicks", alertCooldownTicks, true);
        appendInt(sb, "evaluationIntervalTicks", evaluationIntervalTicks, true);
        appendInt(sb, "staleTrackExpiryTicks", staleTrackExpiryTicks, true);
        appendDouble(sb, "maxTrackRangeBlocks", maxTrackRangeBlocks, true);
        appendLong(sb, "decayFullWeightTicks", decayFullWeightTicks, true);
        appendLong(sb, "decayMaxHorizonTicks", decayMaxHorizonTicks, true);
        appendDouble(sb, "kinematicCardinalYawToleranceDeg", kinematicCardinalYawToleranceDeg, true);
        appendDouble(sb, "kinematicCurveCorrelationMin", kinematicCurveCorrelationMin, true);
        appendDouble(sb, "kinematicMaxSpeedPerTickDeg", kinematicMaxSpeedPerTickDeg, true);
        appendDouble(sb, "heuristicBezierCorrelationMin", heuristicBezierCorrelationMin, true);
        appendInt(sb, "heuristicTurnDurationMinTicks", heuristicTurnDurationMinTicks, true);
        appendInt(sb, "heuristicTurnDurationMaxTicks", heuristicTurnDurationMaxTicks, true);
        appendDouble(sb, "heuristicVeinHopMaxCv", heuristicVeinHopMaxCv, true);
        appendInt(sb, "heuristicEtherwarpToMineMaxTicks", heuristicEtherwarpToMineMaxTicks, false);
        sb.append("}\n");
        return sb.toString();
    }

    public void applyJson(String raw) {
        Map<String, String> kv = new HashMap<>();
        Matcher m = KV_PATTERN.matcher(raw);
        while (m.find()) {
            String key = m.group(1);
            String val = m.group(2) != null ? m.group(2) : m.group(3);
            if (val != null) {
                kv.put(key, val);
            }
        }
        enabled = parseBool(kv, "enabled", enabled);
        hudEnabled = parseBool(kv, "hudEnabled", hudEnabled);
        espEnabled = parseBool(kv, "espEnabled", espEnabled);
        tracerEnabled = parseBool(kv, "tracerEnabled", tracerEnabled);
        chatAlertsEnabled = parseBool(kv, "chatAlertsEnabled", chatAlertsEnabled);
        trackSelf = parseBool(kv, "trackSelf", trackSelf);
        ignoreNpcs = parseBool(kv, "ignoreNpcs", ignoreNpcs);
        debugMode = parseBool(kv, "debugMode", debugMode);
        hudCorner = (int) clamp(parseInt(kv, "hudCorner", hudCorner), 0, 3);
        if (kv.containsKey("watchedPlayer")) {
            watchedPlayer = kv.get("watchedPlayer");
        }
        alertThreshold = clamp(parseDouble(kv, "alertThreshold", alertThreshold), 20.0, 99.0);
        hudDisplayThreshold = clamp(parseDouble(kv, "hudDisplayThreshold", hudDisplayThreshold), 5.0, 95.0);
        alertCooldownTicks = (int) clamp(parseInt(kv, "alertCooldownTicks", alertCooldownTicks), 20, 6000);
        evaluationIntervalTicks = (int) clamp(parseInt(kv, "evaluationIntervalTicks", evaluationIntervalTicks), 2, 100);
        staleTrackExpiryTicks = (int) clamp(parseInt(kv, "staleTrackExpiryTicks", staleTrackExpiryTicks), 100, 12000);
        maxTrackRangeBlocks = clamp(parseDouble(kv, "maxTrackRangeBlocks", maxTrackRangeBlocks), 16.0, 256.0);
        decayFullWeightTicks = Math.max(600L, parseLong(kv, "decayFullWeightTicks", decayFullWeightTicks));
        decayMaxHorizonTicks = Math.max(decayFullWeightTicks + 600L, parseLong(kv, "decayMaxHorizonTicks", decayMaxHorizonTicks));
        kinematicCardinalYawToleranceDeg = clamp(parseDouble(kv, "kinematicCardinalYawToleranceDeg", kinematicCardinalYawToleranceDeg), 0.2, 5.0);
        kinematicCurveCorrelationMin = clamp(parseDouble(kv, "kinematicCurveCorrelationMin", kinematicCurveCorrelationMin), 0.5, 0.99);
        kinematicMaxSpeedPerTickDeg = clamp(parseDouble(kv, "kinematicMaxSpeedPerTickDeg", kinematicMaxSpeedPerTickDeg), 10.0, 180.0);
        heuristicBezierCorrelationMin = clamp(parseDouble(kv, "heuristicBezierCorrelationMin", heuristicBezierCorrelationMin), 0.5, 0.99);
        heuristicTurnDurationMinTicks = (int) clamp(parseInt(kv, "heuristicTurnDurationMinTicks", heuristicTurnDurationMinTicks), 3, 20);
        heuristicTurnDurationMaxTicks = (int) clamp(parseInt(kv, "heuristicTurnDurationMaxTicks", heuristicTurnDurationMaxTicks), 5, 40);
        heuristicVeinHopMaxCv = clamp(parseDouble(kv, "heuristicVeinHopMaxCv", heuristicVeinHopMaxCv), 0.05, 0.5);
        heuristicEtherwarpToMineMaxTicks = (int) clamp(parseInt(kv, "heuristicEtherwarpToMineMaxTicks", heuristicEtherwarpToMineMaxTicks), 1, 10);
    }

    public void resetDefaults() {
        enabled = true;
        hudEnabled = true;
        espEnabled = true;
        tracerEnabled = true;
        chatAlertsEnabled = true;
        trackSelf = false;
        ignoreNpcs = true;
        debugMode = false;
        hudCorner = 0;
        alertThreshold = 65.0;
        hudDisplayThreshold = 40.0;
        alertCooldownTicks = 200;
        maxTrackRangeBlocks = 96.0;
    }

    private static void appendBool(StringBuilder sb, String k, boolean v, boolean comma) {
        sb.append("  \"").append(k).append("\": ").append(v).append(comma ? ",\n" : "\n");
    }

    private static void appendInt(StringBuilder sb, String k, int v, boolean comma) {
        sb.append("  \"").append(k).append("\": ").append(v).append(comma ? ",\n" : "\n");
    }

    private static void appendLong(StringBuilder sb, String k, long v, boolean comma) {
        sb.append("  \"").append(k).append("\": ").append(v).append(comma ? ",\n" : "\n");
    }

    private static void appendDouble(StringBuilder sb, String k, double v, boolean comma) {
        sb.append("  \"").append(k).append("\": ").append(String.format(Locale.ROOT, "%.4f", v)).append(comma ? ",\n" : "\n");
    }

    private static void appendStr(StringBuilder sb, String k, String v, boolean comma) {
        String esc = v.replace("\\", "\\\\").replace("\"", "\\\"");
        sb.append("  \"").append(k).append("\": \"").append(esc).append("\"").append(comma ? ",\n" : "\n");
    }

    private static boolean parseBool(Map<String, String> kv, String k, boolean def) {
        String s = kv.get(k);
        if ("true".equalsIgnoreCase(s)) return true;
        if ("false".equalsIgnoreCase(s)) return false;
        return def;
    }

    private static int parseInt(Map<String, String> kv, String k, int def) {
        String s = kv.get(k);
        if (s == null) return def;
        try {
            return (int) Math.round(Double.parseDouble(s));
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private static long parseLong(Map<String, String> kv, String k, long def) {
        String s = kv.get(k);
        if (s == null) return def;
        try {
            return Math.round(Double.parseDouble(s));
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private static double parseDouble(Map<String, String> kv, String k, double def) {
        String s = kv.get(k);
        if (s == null) return def;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
