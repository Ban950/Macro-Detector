package net.macrodetector.ui;

import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.macrodetector.engine.DetectionEngine;
import net.macrodetector.model.CheckHit;
import net.macrodetector.model.PlayerAssessment;
import net.macrodetector.telemetry.EventTrack;
import net.macrodetector.telemetry.PlayerTrack;

public final class DetectorHudElement implements HudElement {
    private static final int COLOR_BG = 0xAA0D1117;
    private static final int COLOR_HEADER = 0xFF58A6FF;
    private static final int COLOR_ACCENT = 0xFF79C0FF;
    private static final int COLOR_MUTED = 0xFF8B949E;
    private static final int COLOR_HIGH = 0xFFFF5555;
    private static final int COLOR_MED = 0xFFFFAA00;
    private static final int COLOR_LOW = 0xFFFFFF55;
    private static final int COLOR_CLEAN = 0xFF56D364;

    private final DetectionEngine engine;

    public DetectorHudElement(DetectionEngine engine) {
        this.engine = engine;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        if (!this.engine.config().enabled || !this.engine.config().hudEnabled) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }

        Font font = mc.font;
        List<PlayerAssessment> flagged = this.engine.flaggedAssessments(this.engine.config().hudDisplayThreshold);

        int lineH = font.lineHeight + 2;
        String header = String.format(
            Locale.ROOT,
            "Macro Detector | tracked:%d flagged:%d",
            this.engine.trackedCount(),
            flagged.size()
        );

        int maxRows = Math.min(flagged.size(), 6);
        int width = font.width(header);
        String[] rows = new String[maxRows];
        int[] colors = new int[maxRows];

        for (int i = 0; i < maxRows; i++) {
            PlayerAssessment a = flagged.get(i);
            String row = String.format(
                Locale.ROOT,
                "[%s] %s %.0f%% (%s)",
                a.tier().tag(),
                a.playerName(),
                a.overallScore(),
                a.primaryFlag()
            );
            rows[i] = row;
            width = Math.max(width, font.width(row));
            colors[i] = colorForScore(a.overallScore());
        }

        int totalLines = 1 + Math.max(1, maxRows);
        int boxHeight = totalLines * lineH + 6;
        int boxWidth = width + 10;

        int corner = this.engine.config().hudCorner;
        int x = (corner == 1 || corner == 3) ? Math.max(6, graphics.guiWidth() - boxWidth - 6) : 6;
        int y = (corner == 2 || corner == 3) ? Math.max(6, graphics.guiHeight() - boxHeight - 10) : 6;

        graphics.fill(x - 4, y - 3, x + width + 6, y + boxHeight, COLOR_BG);
        graphics.text(font, header, x, y, COLOR_HEADER, true);

        if (maxRows == 0) {
            graphics.text(font, "No macro signatures above threshold", x, y + lineH, COLOR_MUTED, false);
        } else {
            for (int i = 0; i < maxRows; i++) {
                graphics.text(font, rows[i], x, y + (i + 1) * lineH, colors[i], true);
            }
        }

        String watchName = this.engine.config().watchedPlayer;
        if (watchName != null && !watchName.isBlank()) {
            int watchY = (corner == 2 || corner == 3) ? Math.max(6, y - (lineH * 6 + 14)) : (y + boxHeight + 6);
            renderWatchPanel(graphics, font, x, watchY, lineH, watchName);
        }
    }

    private void renderWatchPanel(
        GuiGraphicsExtractor graphics,
        Font font,
        int x,
        int y,
        int lineH,
        String watchName
    ) {
        PlayerAssessment a = this.engine.findAssessmentByName(watchName);
        PlayerTrack track = this.engine.findTrackByName(watchName);
        if (a == null && track == null) {
            String msg = "Watch: " + watchName + " (not in range)";
            int w = font.width(msg);
            graphics.fill(x - 4, y - 3, x + w + 6, y + lineH + 4, COLOR_BG);
            graphics.text(font, msg, x, y, COLOR_MUTED, false);
            return;
        }

        String title;
        int titleColor;
        if (a != null) {
            title = String.format(
                Locale.ROOT,
                "Watch: %s [%s %.0f%%] (%s)",
                a.playerName(), a.tier().tag(), a.overallScore(), a.primaryFlag()
            );
            titleColor = colorForScore(a.overallScore());
        } else {
            title = "Watch: " + track.playerName() + " (collecting...)";
            titleColor = COLOR_ACCENT;
        }

        String statsLine = "";
        if (track != null) {
            EventTrack et = track.eventTrack();
            statsLine = String.format(
                Locale.ROOT,
                "smp:%d q:%s | trn:%d wig:%d swg:%d snk:%d fsh:%d wrp:%d",
                track.size(),
                track.isNetworkQuantized() ? "1.4" : "raw",
                et.turnSummaries().size(),
                et.wiggleEvents().size(),
                et.swingEdges().size(),
                et.sneakPulses().size(),
                et.fishingCycles().size(),
                et.teleportEvents().size()
            );
        }

        int hitCount = a != null ? Math.min(4, a.hits().size()) : 0;
        String[] hitLines = new String[hitCount];
        int width = Math.max(font.width(title), font.width(statsLine));
        for (int i = 0; i < hitCount; i++) {
            CheckHit h = a.hits().get(i);
            hitLines[i] = String.format(
                Locale.ROOT,
                "%s%s %.0f%% %s",
                h.checkId(), h.auxiliary() ? "[aux]" : "", h.score(), h.evidence()
            );
            width = Math.max(width, font.width(hitLines[i]));
        }

        int lines = 1 + (statsLine.isEmpty() ? 0 : 1) + hitCount;
        int boxH = lines * lineH + 6;
        graphics.fill(x - 4, y - 3, x + width + 6, y + boxH, COLOR_BG);

        int rowY = y;
        graphics.text(font, title, x, rowY, titleColor, true);
        rowY += lineH;
        if (!statsLine.isEmpty()) {
            graphics.text(font, statsLine, x, rowY, COLOR_ACCENT, false);
            rowY += lineH;
        }
        for (int i = 0; i < hitCount; i++) {
            graphics.text(font, hitLines[i], x, rowY, COLOR_MUTED, false);
            rowY += lineH;
        }
    }

    private static int colorForScore(double score) {
        if (score >= 85.0) return COLOR_HIGH;
        if (score >= 65.0) return COLOR_MED;
        if (score >= 40.0) return COLOR_LOW;
        return COLOR_CLEAN;
    }
}
