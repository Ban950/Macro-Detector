package net.macrodetector.model;

import java.util.List;
import java.util.UUID;

public record PlayerAssessment(
    UUID uuid,
    String playerName,
    double profileAScore,
    double profileBScore,
    double overallScore,
    MacroFamily primaryFamily,
    MacroCategory primaryCategory,
    List<CheckHit> hits,
    int sampleCount,
    long evaluatedTick,
    boolean flagged,
    String flagReason,
    int profileAMechanismCount,
    int profileBMechanismCount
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

    public double motionScore() {
        return this.profileAScore;
    }

    public double secondaryScore() {
        return this.profileBScore;
    }

    public AlertTier tier() {
        if (this.overallScore >= 85.0) return AlertTier.CONFIRMED;
        if (this.overallScore >= 65.0) return AlertTier.SUSPECT;
        if (this.overallScore >= 40.0) return AlertTier.WATCH;
        return AlertTier.CLEAN;
    }

    public boolean isFlagged(double threshold) {
        return (this.profileAMechanismCount >= 2 && this.profileAScore >= threshold)
            || (this.profileBMechanismCount >= 2 && this.profileBScore >= threshold);
    }

    public String topEvidence() {
        if (this.hits.isEmpty()) {
            return "none";
        }
        return this.hits.get(0).checkId() + ": " + this.hits.get(0).evidence();
    }

    public String primaryFlag() {
        if (this.hits.isEmpty()) {
            return this.primaryCategory.label();
        }
        return switch (this.hits.get(0).checkId()) {
            case "rotation.curve_fit" -> "Rotation";
            case "rotation.curve_profile" -> "CurveAim";
            case "rotation.endpoint_snap" -> "LatticeSnap";
            case "wiggle.anti_afk" -> "MouseWiggle";
            case "farming.lane_lock" -> "FarmingLane";
            case "heal.angle_snap" -> "HealSnap";
            case "etherwarp.cadence" -> "Etherwarp";
            case "fishing.bite_cadence" -> "Fishing";
            case "combat.swing_cadence" -> "CombatCadence";
            case "sneak.timer_window" -> "SneakTiming";
            case "movement.realignment" -> "Realignment";
            case "timing.uniform_delay" -> "UniformDelay";
            case "movement.anti_afk" -> "AntiAFK";
            case "timing.warp_delay" -> "WarpTiming";
            case "fishing.cast_delay" -> "CastDelay";
            case "farming.row_delay" -> "RowDelay";
            default -> this.primaryCategory.label();
        };
    }

    public String formatPlainAlert() {
        return "[+] Player " + this.playerName + " might be macroing (" + primaryFlag() + ")";
    }

    public String formatChatAlert() {
        return "§a[+] §fPlayer §e" + this.playerName + " §fmight be macroing §c(" + primaryFlag() + ")";
    }
}
