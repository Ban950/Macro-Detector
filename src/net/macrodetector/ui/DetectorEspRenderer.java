package net.macrodetector.ui;

import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.macrodetector.engine.DetectionEngine;
import net.macrodetector.engine.DetectorConfig;
import net.macrodetector.model.PlayerAssessment;
import org.joml.Vector3fc;

/**
 * Native MC 26.2 through-walls ESP box, tracer line, and floating tag renderer for flagged macroers.
 * Driven from LevelExtractionEvents.END_EXTRACTION inside Minecraft's main-thread Gizmos collector.
 */
public final class DetectorEspRenderer {
    // ARGB colors
    private static final int STROKE_CONFIRMED = 0xFFFF2B2B; // Bright red (>= 85%)
    private static final int FILL_CONFIRMED   = 0x38FF2B2B;
    private static final int STROKE_SUSPECT   = 0xFFFF9500; // Orange (>= alertThreshold)
    private static final int FILL_SUSPECT     = 0x30FF9500;
    private static final int STROKE_WATCHED   = 0xFFFFFF44; // Yellow (/md watch pinned player)
    private static final int FILL_WATCHED     = 0x24FFFF44;

    private final DetectionEngine engine;

    public DetectorEspRenderer(DetectionEngine engine) {
        this.engine = engine;
    }

    public void onEndExtraction(LevelExtractionContext ctx) {
        DetectorConfig cfg = this.engine.config();
        if (!cfg.enabled || (!cfg.espEnabled && !cfg.tracerEnabled)) {
            return;
        }
        ClientLevel level = ctx.level();
        Minecraft mc = Minecraft.getInstance();
        if (level == null || mc.player == null) {
            return;
        }

        Camera camera = ctx.camera();
        Vec3 camPos = camera.position();
        Vector3fc fwd = camera.forwardVector();
        // Anchor tracer slightly ahead of the camera along the look vector so it never clips the near plane
        Vec3 tracerOrigin = new Vec3(
            camPos.x + fwd.x() * 0.25,
            camPos.y + fwd.y() * 0.25,
            camPos.z + fwd.z() * 0.25
        );

        float partial = ctx.deltaTracker().getGameTimeDeltaPartialTick(false);
        String watched = cfg.watchedPlayer != null ? cfg.watchedPlayer : "";

        for (AbstractClientPlayer player : level.players()) {
            boolean isSelf = (player == mc.player);
            if (isSelf && !cfg.trackSelf) {
                continue;
            }

            PlayerAssessment a = this.engine.getAssessment(player.getUUID());
            boolean isFlagged = a != null && a.isFlagged(cfg.alertThreshold);
            boolean isWatched = !watched.isBlank() && player.getScoreboardName().equalsIgnoreCase(watched);

            if (!isFlagged && !isWatched) {
                continue;
            }

            int strokeColor;
            int fillColor;
            if (isFlagged && a.overallScore() >= 85.0) {
                strokeColor = STROKE_CONFIRMED;
                fillColor = FILL_CONFIRMED;
            } else if (isFlagged) {
                strokeColor = STROKE_SUSPECT;
                fillColor = FILL_SUSPECT;
            } else {
                strokeColor = STROKE_WATCHED;
                fillColor = FILL_WATCHED;
            }

            Vec3 pos = player.getPosition(partial);
            double halfW = player.getBbWidth() * 0.5 + 0.05;
            double height = player.getBbHeight() + 0.05;
            AABB box = new AABB(
                pos.x - halfW, pos.y, pos.z - halfW,
                pos.x + halfW, pos.y + height, pos.z + halfW
            );

            try {
                if (cfg.espEnabled) {
                    Gizmos.cuboid(box, GizmoStyle.strokeAndFill(strokeColor, 2.5f, fillColor)).setAlwaysOnTop();

                    String label = isFlagged
                        ? String.format(Locale.ROOT, "[+] %s %.0f%% (%s)", player.getScoreboardName(), a.overallScore(), a.primaryFlag())
                        : String.format(Locale.ROOT, "[WATCH] %s %.0f%%", player.getScoreboardName(), a != null ? a.overallScore() : 0.0);
                    Vec3 labelPos = new Vec3(pos.x, pos.y + height + 0.45, pos.z);
                    Gizmos.billboardText(label, labelPos, TextGizmo.Style.forColorAndCentered(strokeColor)).setAlwaysOnTop();
                }

                if (cfg.tracerEnabled && !isSelf) {
                    Vec3 targetCenter = new Vec3(pos.x, pos.y + player.getBbHeight() * 0.5, pos.z);
                    Gizmos.line(tracerOrigin, targetCenter, strokeColor, 2.0f).setAlwaysOnTop();
                }
            } catch (IllegalStateException ignored) {
                // Defensive guard if extraction runs outside an active Gizmos collector
                return;
            }
        }
    }
}
