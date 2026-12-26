package net.macrodetector.model;

import java.util.List;
import java.util.UUID;

public record PlayerAssessment(
    UUID uuid,
    String playerName,
    double kinematicScore,
    double heuristicScore,
    double overallScore,
    MacroFamily primaryFamily,
    MacroCategory primaryCategory,
    List<CheckHit> hits,
    int sampleCount,
    long evaluatedTick
) {
    public enum AlertTier {
        CLEAN("CLEAN"),
        WATCH("WATCH"),
        SUSPECT("SUSPECT"),
        CONFIRMED("CONFIRMED");

        private final String tag;

        AlertTier(String tag) {
            this.tag = tag;
        }

        public String tag() {
            return this.tag;
        }
    }

    public AlertTier tier() {
        if (this.overallScore >= 85.0) return AlertTier.CONFIRMED;
        if (this.overallScore >= 65.0) return AlertTier.SUSPECT;
        if (this.overallScore >= 40.0) return AlertTier.WATCH;
        return AlertTier.CLEAN;
    }

    public boolean isFlagged(double threshold) {
        return this.overallScore >= threshold;
    }

    public String topEvidence() {
        if (this.hits.isEmpty()) {
            return "none";
        }
        return this.hits.get(0).checkId() + ": " + this.hits.get(0).evidence();
    }

    /**
     * Clean, client-agnostic behavioral flag label for chat alerts, HUD, and ESP tags
     * (e.g. "Etherwarp", "Rotation", "Fishing", "AntiAFK", "FarmingLane").
     */
    public String primaryFlag() {
        if (this.hits.isEmpty()) {
            return this.primaryCategory.label();
        }
        return switch (this.hits.get(0).checkId()) {
            case "rotation.kinematics" -> "Rotation";
            case "rotation.bezier" -> "SmoothAim";
            case "wiggle.anti_afk" -> "MouseWiggle";
            case "farming.lane_lock" -> "FarmingLane";
            case "farming.cadence" -> "FarmingCadence";
            case "heal.lookdown_snap" -> "AutoHeal";
            case "etherwarp.cadence" -> "Etherwarp";
            case "fishing.bite_cadence" -> "Fishing";
            case "combat.swing_cadence" -> "CombatCadence";
            case "sneak.quantization" -> "SneakTiming";
            case "movement.realignment" -> "Realignment";
            case "timing.uniform_delay" -> "UniformDelay";
            case "movement.anti_afk" -> "AntiAFK";
            case "mining.vein_hop" -> "MiningVeinHop";
            case "combat.target_lock" -> "TargetLock";
            default -> this.primaryCategory.label();
        };
    }

    /**
     * Plain-text chat alert string: "[+] Player <name> might be macroing (<FLAG>)".
     */
    public String formatPlainAlert() {
        return "[+] Player " + this.playerName + " might be macroing (" + primaryFlag() + ")";
    }

    /**
     * Color-formatted Minecraft chat alert string.
     */
    public String formatChatAlert() {
        return "§a[+] §fPlayer §e" + this.playerName + " §fmight be macroing §c(" + primaryFlag() + ")";
    }
}
